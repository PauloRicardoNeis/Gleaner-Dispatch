import { describe, expect, it } from "vitest";
import type { Executor, Plan, Route, SourceStatus } from "../api/client";
import {
  collectorGroups,
  executorFormValues,
  isEmptyEdit,
  moved,
  planFormValues,
  routeFormValues,
  skillsText,
  toExecutorChanges,
  toPlanChanges,
  toRouteChanges,
} from "./settings";

const plan: Plan = {
  id: "claude-max",
  provider: "anthropic",
  name: "Claude Max 5x",
  monthlyCost: 550,
  currency: "BRL",
  caution: { percentile: 10, startReserve: 20, floor: 10, protectedHours: 6 },
};

describe("toPlanChanges", () => {
  it("sends nothing when the form is as the plan is", () => {
    const result = toPlanChanges(planFormValues(plan), plan);
    expect(result.changes).toEqual({});
    expect(isEmptyEdit(result.changes!)).toBe(true);
  });

  it("sends only the settings that changed", () => {
    const values = { ...planFormValues(plan), name: " Claude Max 20x ", startReserve: 15, protectedHours: 0 };
    expect(toPlanChanges(values, plan).changes).toEqual({
      name: "Claude Max 20x",
      caution: { startReserve: 15, protectedHours: 0 },
    });
  });

  it("lets a plan with no cost keep none, and gives it one when typed", () => {
    const bare: Plan = { id: "google", name: "Google AI", caution: { percentile: 10, startReserve: 20, floor: 10, protectedHours: 0 } };
    expect(toPlanChanges(planFormValues(bare), bare).changes).toEqual({});
    expect(toPlanChanges({ ...planFormValues(bare), monthlyCost: 25, currency: "BRL" }, bare).changes).toEqual({
      monthlyCost: 25,
      currency: "BRL",
    });
  });

  it("says what cannot be saved", () => {
    const values = planFormValues(plan);
    expect(toPlanChanges({ ...values, name: "  " }, plan).error).toBe("The name must not be blank.");
    expect(toPlanChanges({ ...values, monthlyCost: "" }, plan).error).toMatch(/Type a cost per month/);
    expect(toPlanChanges({ ...values, currency: "" }, plan).error).toBe("The currency must not be blank.");
    expect(toPlanChanges({ ...values, percentile: 120 }, plan).error).toBe("The percentile to trust must be a number from 0 to 100.");
    expect(toPlanChanges({ ...values, floor: "" }, plan).error).toBe("The floor at the reset must be a number from 0 to 100.");
    expect(toPlanChanges({ ...values, protectedHours: -1 }, plan).error).toBe("The protected hours must be a number, 0 or more.");
  });
});

const claude: Executor = { id: "claude-code-local", planId: "claude-max", type: "CLAUDE_CODE", location: "local", skills: ["code", "chat"] };
const codex: Executor = { id: "codex-local", planId: "chatgpt-plus", type: "CODEX", location: "local", skills: ["code"], model: "gpt-5" };
const route: Route = { id: "code-default", name: "Code tasks", executors: [claude, codex] };

describe("toRouteChanges", () => {
  it("sends the new order, and the name only when it changed", () => {
    const values = routeFormValues(route);
    expect(toRouteChanges(values, route).changes).toEqual({});
    expect(toRouteChanges({ ...values, executorIds: moved(values.executorIds, 1, -1) }, route).changes).toEqual({
      executorIds: ["codex-local", "claude-code-local"],
    });
    expect(toRouteChanges({ ...values, name: "Code" }, route).changes).toEqual({ name: "Code" });
  });

  it("refuses a route with no executor or no name", () => {
    expect(toRouteChanges({ name: "Code tasks", executorIds: [] }, route).error).toBe("A route needs at least one executor.");
    expect(toRouteChanges({ name: " ", executorIds: ["codex-local"] }, route).error).toBe("The name must not be blank.");
  });
});

describe("moved", () => {
  it("moves one place and stops at the ends", () => {
    expect(moved(["a", "b", "c"], 0, 1)).toEqual(["b", "a", "c"]);
    expect(moved(["a", "b", "c"], 2, -1)).toEqual(["a", "c", "b"]);
    expect(moved(["a", "b", "c"], 0, -1)).toEqual(["a", "b", "c"]);
    expect(moved(["a", "b", "c"], 2, 1)).toEqual(["a", "b", "c"]);
  });
});

describe("toExecutorChanges", () => {
  it("sends what changed; an emptied model goes as an empty text", () => {
    const values = executorFormValues(codex);
    expect(toExecutorChanges(values, codex).changes).toEqual({});
    expect(toExecutorChanges({ planId: "claude-max", skills: ["chat", "code"], model: " " }, codex).changes).toEqual({
      planId: "claude-max",
      skills: ["code", "chat"],
      model: "",
    });
  });

  it("does not take the order boxes were ticked in for a change", () => {
    expect(toExecutorChanges({ planId: "claude-max", skills: ["chat", "code"], model: "" }, claude).changes).toEqual({});
  });

  it("needs a plan", () => {
    expect(toExecutorChanges({ planId: "", skills: [], model: "" }, claude).error).toMatch(/Choose the plan/);
  });
});

describe("skillsText", () => {
  it("names the kinds, and says when there is no limit", () => {
    expect(skillsText(["code", "asset"])).toBe("Code · Files");
    expect(skillsText([])).toBe("Anything");
    expect(skillsText(undefined)).toBe("Anything");
  });
});

describe("collectorGroups", () => {
  it("keeps the backend's order and says which collectors are off", () => {
    const sources: SourceStatus[] = [
      { collector: "claude", source: "cli", state: "WORKING", enabled: true, collectorEnabled: true },
      { collector: "claude", source: "oauth-usage", state: "OFF", enabled: false, collectorEnabled: true },
      { collector: "codex", source: "app-server", state: "OFF", enabled: true, collectorEnabled: false },
    ];
    const groups = collectorGroups(sources);
    expect(groups.map((group) => [group.collector, group.enabled, group.sources.length])).toEqual([
      ["claude", true, 2],
      ["codex", false, 1],
    ]);
  });
});
