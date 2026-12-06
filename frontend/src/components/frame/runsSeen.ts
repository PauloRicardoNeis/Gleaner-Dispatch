// When the Runs page was last opened, so the navigation can count only failures since then.
import { useSyncExternalStore } from "react";

const KEY = "gleaner.runsSeenAt";
const listeners = new Set<() => void>();

export function markRunsSeen(): void {
  window.localStorage.setItem(KEY, new Date().toISOString());
  listeners.forEach((listener) => listener());
}

export function useRunsSeenAt(): string {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    () => window.localStorage.getItem(KEY) ?? "",
  );
}
