// A page's own keys (J/K move, A approve, S stop a run, ...). Every page registers them here, not
// with Mantine's useHotkeys directly, so they all follow the same rules: they do nothing while a
// dialog is open over the page (a key pressed in the command search must never approve the task
// behind it) or while the focus is in a text field, as with useHotkeys.
import { useHotkeys, type HotkeyItem } from "@mantine/hooks";
import { isDialogOpen } from "./actions";

export type PageKey = HotkeyItem;

export function usePageKeys(keys: PageKey[]): void {
  useHotkeys(
    keys.map(([key, handler, options]): PageKey => [
      key,
      (event) => {
        if (isDialogOpen()) {
          // Left alone: the key belongs to the dialog (Enter on its button, arrows in its list).
          return;
        }
        if (options?.preventDefault ?? true) {
          event.preventDefault();
        }
        handler(event);
      },
      // The default is decided above, after the dialog check, not by useHotkeys before it.
      { ...options, preventDefault: false },
    ]),
  );
}
