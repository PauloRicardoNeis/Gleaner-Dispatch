// What any page can ask the frame for: the command search and the "record a reading" form.
import { createContext, useContext } from "react";

export interface AppActions {
  openSearch: () => void;
  /** Opens the reading form, with this plan's window chosen when given. */
  recordReading: (planId?: string) => void;
}

export const AppActionsContext = createContext<AppActions>({
  openSearch: () => undefined,
  recordReading: () => undefined,
});

export function useAppActions(): AppActions {
  return useContext(AppActionsContext);
}

/** Sent on the window when G is pressed alone (no page letter after it): Backlog toggles grouping. */
export const G_ALONE_EVENT = "gleaner:g";

/** Pages by the letter that follows G: G then B opens the Backlog. */
export const PAGE_KEYS: Record<string, string> = { t: "/", p: "/plans", b: "/backlog", r: "/runs", s: "/settings" };

/** True when a key press is meant for a text field, not for a shortcut. */
export function isTyping(event: KeyboardEvent): boolean {
  const target = event.target as HTMLElement | null;
  if (target == null) {
    return false;
  }
  const tag = target.tagName;
  return tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT" || target.isContentEditable;
}

/**
 * True while a dialog (the command search, the reading form) is open over the page. Keys pressed
 * then belong to the dialog, so neither the frame's keys nor a page's keys may act on them.
 */
export function isDialogOpen(): boolean {
  return document.querySelector('[role="dialog"], [role="alertdialog"]') != null;
}
