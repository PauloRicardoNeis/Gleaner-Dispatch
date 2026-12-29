// @vitest-environment jsdom
// The Settings page changes things: a plan's caution, a route's order, an executor's model, the
// collectors' switches and the dispatch mode each send their own request, and the page then
// shows what the backend answered.
import { screen, waitFor, within } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { requests, resetDemoBackend } from "../test/demoApi";
import { renderApp } from "../test/renderApp";

vi.mock("../api/client", async (importOriginal) => ({
  ...(await importOriginal<typeof import("../api/client")>()),
  api: (await import("../test/demoApi")).demoApiClient,
}));

async function settings() {
  const view = renderApp("/settings");
  await screen.findByRole("button", { name: "Edit Claude Max 5x" });
  return view;
}

/** The row of one of the page's tables that holds this text (a plan's name is also in the executors' table). */
function rowOf(table: "collectors" | "plans" | "routes", text: string): HTMLElement {
  const within_ = within(document.querySelector(`.s-${table}`) as HTMLElement);
  return within_.getByText(text).closest(".g-tr") as HTMLElement;
}

describe("the Settings page", () => {
  beforeEach(resetDemoBackend);

  it("edits a plan's caution and shows the new values", async () => {
    const { user } = await settings();

    await user.click(screen.getByRole("button", { name: "Edit Claude Max 5x" }));
    const dialog = await screen.findByRole("dialog", { name: "Edit Claude Max 5x" });
    const floor = within(dialog).getByRole("textbox", { name: "Floor at reset" });
    await user.clear(floor);
    await user.type(floor, "4");
    await user.click(within(dialog).getByRole("button", { name: "Save plan" }));

    await waitFor(() => expect(requests).toContain("PATCH /api/plans/claude-max"));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    await waitFor(() => expect(within(rowOf("plans", "Claude Max 5x")).getByText("4%")).toBeTruthy());
  });

  it("says what is wrong instead of sending a plan that cannot be saved", async () => {
    const { user } = await settings();

    await user.click(screen.getByRole("button", { name: "Edit Claude Max 5x" }));
    const dialog = await screen.findByRole("dialog");
    await user.clear(within(dialog).getByRole("textbox", { name: "Name" }));
    await user.click(within(dialog).getByRole("button", { name: "Save plan" }));

    expect((await within(dialog).findByRole("alert")).textContent).toBe("The name must not be blank.");
    expect(requests.some((request) => request.startsWith("PATCH"))).toBe(false);
  });

  it("changes the order a route tries its executors in", async () => {
    const { user } = await settings();

    await user.click(await screen.findByRole("button", { name: "Edit route Code tasks" }));
    const dialog = await screen.findByRole("dialog");
    await user.click(within(dialog).getByRole("button", { name: "Move claude-code-local up" }));
    await user.click(within(dialog).getByRole("button", { name: "Save route" }));

    await waitFor(() => expect(requests).toContain("PATCH /api/routes/code-default"));
    await waitFor(() => expect(within(rowOf("routes", "Code tasks")).getByText("claude-code-local → codex-local")).toBeTruthy());
  });

  it("gives an executor a model", async () => {
    const { user } = await settings();

    await user.click(await screen.findByRole("button", { name: "Edit executor codex-local" }));
    const dialog = await screen.findByRole("dialog");
    await user.type(within(dialog).getByRole("textbox", { name: "Model" }), "gpt-5");
    await user.click(within(dialog).getByRole("button", { name: "Save executor" }));

    await waitFor(() => expect(requests).toContain("PATCH /api/executors/codex-local"));
    await waitFor(() => expect(within(rowOf("routes", "codex-local")).getByText("gpt-5")).toBeTruthy());
  });

  it("switches a source and a whole collector off", async () => {
    const { user } = await settings();

    await user.click(await screen.findByRole("switch", { name: "Use the source app-server of codex" }));
    await waitFor(() => expect(requests).toContain("PATCH /api/collectors/codex/sources/app-server"));
    await waitFor(() => expect(within(rowOf("collectors", "app-server")).getByText("Switched off")).toBeTruthy());

    await user.click(screen.getByRole("switch", { name: "Use the claude collector" }));
    await waitFor(() => expect(requests).toContain("PATCH /api/collectors/claude"));
    await waitFor(() => expect(within(rowOf("collectors", "oauth-usage")).getByText("its collector is switched off")).toBeTruthy());
  });

  it("asks before switching to live, and switches back without asking", async () => {
    const { user } = await settings();

    await user.click(await screen.findByRole("button", { name: "Switch to live…" }));
    const dialog = await screen.findByRole("dialog", { name: "Switch to live?" });
    expect(requests).not.toContain("POST /api/dispatch/mode");
    await user.click(within(dialog).getByRole("button", { name: "Switch to live" }));

    await waitFor(() => expect(requests).toContain("POST /api/dispatch/mode"));
    const back = await screen.findByRole("button", { name: "Switch to dry run" });
    await user.click(back);
    await screen.findByRole("button", { name: "Switch to live…" });
    expect(requests.filter((request) => request === "POST /api/dispatch/mode")).toHaveLength(2);
  });
});
