// The frame around every page: the top bar, the page itself (<Outlet />), the command search and
// the reading form, and the keys that work everywhere:
//   ⌘K / Ctrl+K  command search      G then T, P, B, R, S  go to a page
//   R            record a reading     P                     pause all or resume
import { useCallback, useEffect, useMemo, useState } from "react";
import { Outlet, useLocation, useNavigate } from "react-router";
import { usePauseChange } from "../../api/dispatchQueries";
import { useModel } from "../../api/useModel";
import { AppActionsContext, G_ALONE_EVENT, isTyping, PAGE_KEYS, type AppActions } from "./actions";
import { CommandSearch } from "./CommandSearch";
import { RecordReading } from "./RecordReading";
import { TopBar } from "./TopBar";

/** How long G waits for the page letter. */
const CHORD_MS = 800;

export function AppFrame() {
  const navigate = useNavigate();
  const location = useLocation();
  const model = useModel();
  const pause = usePauseChange();
  const [searchOpen, setSearchOpen] = useState(false);
  const [reading, setReading] = useState<{ open: boolean; planId?: string }>({ open: false });
  const glance = location.pathname === "/";

  const actions = useMemo<AppActions>(
    () => ({
      openSearch: () => setSearchOpen(true),
      recordReading: (planId) => setReading({ open: true, planId }),
    }),
    [],
  );

  const paused = model.dispatch?.paused === true;
  const togglePause = useCallback(() => pause.mutate({ action: paused ? "resume" : "pause" }), [pause, paused]);

  useEffect(() => {
    let chordTimer: number | null = null;
    function endChord(fireAlone: boolean) {
      if (chordTimer != null) {
        window.clearTimeout(chordTimer);
        chordTimer = null;
        if (fireAlone) {
          window.dispatchEvent(new Event(G_ALONE_EVENT));
        }
      }
    }
    function onKey(event: KeyboardEvent) {
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === "k") {
        event.preventDefault();
        setSearchOpen((open) => !open);
        return;
      }
      if (event.metaKey || event.ctrlKey || event.altKey || isTyping(event) || document.querySelector("[role=dialog]")) {
        return;
      }
      const key = event.key.toLowerCase();
      if (chordTimer != null) {
        const page = PAGE_KEYS[key];
        endChord(page == null);
        if (page != null) {
          event.preventDefault();
          navigate(page);
        }
        return;
      }
      if (key === "g" && !event.shiftKey) {
        chordTimer = window.setTimeout(() => endChord(true), CHORD_MS);
        return;
      }
      if (key === "r" && !event.shiftKey) {
        event.preventDefault();
        setReading({ open: true });
      } else if (key === "p" && !event.shiftKey) {
        event.preventDefault();
        togglePause();
      }
    }
    window.addEventListener("keydown", onKey);
    return () => {
      window.removeEventListener("keydown", onKey);
      endChord(false);
    };
  }, [navigate, togglePause]);

  return (
    <AppActionsContext.Provider value={actions}>
      <div className="g-shell" data-glance={glance || undefined}>
        <TopBar glance={glance} />
        <Outlet />
      </div>
      <CommandSearch opened={searchOpen} onClose={() => setSearchOpen(false)} />
      <RecordReading opened={reading.open} planId={reading.planId} onClose={() => setReading({ open: false })} />
    </AppActionsContext.Provider>
  );
}
