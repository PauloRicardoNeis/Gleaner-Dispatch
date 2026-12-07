// @vitest-environment jsdom
// Page keys act on the page, but never through a dialog that is open over it: on the Backlog,
// A approves the selected task, and with the command search open it must not.
import { act, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { requests, resetDemoBackend } from "../../test/demoApi";
import { renderApp } from "../../test/renderApp";

vi.mock("../../api/client", async (importOriginal) => ({
  ...(await importOriginal<typeof import("../../api/client")>()),
  api: (await import("../../test/demoApi")).demoApiClient,
}));

const APPROVE = "POST /api/tasks/invoice-export-tests/approve";

/** The Backlog with the demo task that waits for review selected. */
async function backlogWithTaskForReview() {
  const view = renderApp("/backlog?task=invoice-export-tests");
  await screen.findByRole("button", { name: /Write tests for the invoice export/ });
  return view;
}

/** Lets a key's handlers and any request they start run to the end. */
function settle() {
  return act(() => new Promise((resolve) => setTimeout(resolve, 50)));
}

describe("page keys", () => {
  beforeEach(resetDemoBackend);

  it("approve the selected task with A when no dialog is open", async () => {
    const { user } = await backlogWithTaskForReview();

    await user.keyboard("a");

    await waitFor(() => expect(requests).toContain(APPROVE));
  });

  it("do not approve when Tab then A is pressed in the command search", async () => {
    const { user } = await backlogWithTaskForReview();
    await user.keyboard("{Control>}k{/Control}");
    const dialog = await screen.findByRole("dialog", { name: "Command search" });

    await user.tab();
    expect(dialog.contains(document.activeElement)).toBe(true);
    await user.keyboard("a");
    await settle();

    expect(requests).not.toContain(APPROVE);
  });

  it("do not act while a dialog is open, wherever the focus is in it", async () => {
    const { user } = await backlogWithTaskForReview();
    await user.keyboard("{Control>}k{/Control}");
    const dialog = await screen.findByRole("dialog", { name: "Command search" });

    act(() => dialog.focus());
    expect(document.activeElement).toBe(dialog);
    await user.keyboard("a");
    await settle();

    expect(requests).not.toContain(APPROVE);
  });

  it("keep the focus in the search field: the results are not a tab stop", async () => {
    const { user } = await backlogWithTaskForReview();
    await user.keyboard("{Control>}k{/Control}");
    const input = await screen.findByRole("combobox", { name: "Search or run a command" });
    const results = screen.getByRole("listbox", { name: "Results" });

    await user.tab();

    expect(results.hasAttribute("tabindex")).toBe(false);
    expect(document.activeElement).toBe(input);
    const active = input.getAttribute("aria-activedescendant");
    expect(active != null && results.contains(document.getElementById(active))).toBe(true);
  });
});
