// The top bar of every page: the Gleaner mark, the navigation with counts of what needs you,
// the command search, the dry-run indicator and Pause all. On a phone the navigation moves into
// a menu and the command search is left out.
import { Burger, Button, Menu } from "@mantine/core";
import { useDisclosure } from "@mantine/hooks";
import { NavLink, useNavigate } from "react-router";
import { usePauseChange } from "../../api/dispatchQueries";
import { useModel } from "../../api/useModel";
import { modeLabel } from "../../lib/dispatch";
import { runResult } from "../../lib/model";
import { Kbd, StatusDot } from "../ui/parts";
import { useAppActions } from "./actions";
import { NAV } from "./nav";
import { useRunsSeenAt } from "./runsSeen";
import { useIsPhone } from "../ui/useIsPhone";


export function TopBar({ glance }: { glance: boolean }) {
  const model = useModel();
  const actions = useAppActions();
  const isPhone = useIsPhone();
  const navigate = useNavigate();
  const [menuOpen, menu] = useDisclosure(false);
  const seenAt = useRunsSeenAt();

  const needsYou = model.tasks.filter((task) => task.lane === "needs").length;
  const newFailures = model.runs.filter(
    (run) => runResult(run) === "failed" && (run.endedAt ?? run.createdAt ?? "") > seenAt,
  ).length;
  const counts: Record<string, number> = { "/backlog": needsYou, "/runs": newFailures };

  return (
    <header className="g-top" data-glance={glance || undefined}>
      <div className="g-top-inner">
        <NavLink to="/" className="g-brand" aria-label="Gleaner, Today">
          <span className="g-brand-mark" />
          Gleaner
        </NavLink>
        {!isPhone && (
          <nav className="g-nav" aria-label="Main">
            {NAV.map((link) => (
              <NavLink key={link.to} to={link.to} end={link.end} className="g-nav-link">
                {link.label}
                {(counts[link.to] ?? 0) > 0 && (
                  <span className="g-nav-count mono" aria-label={`${counts[link.to]} need you`}>
                    {counts[link.to]}
                  </span>
                )}
              </NavLink>
            ))}
          </nav>
        )}
        <span className="g-spacer" />
        {!isPhone && (
          <button type="button" className="g-search" onClick={actions.openSearch}>
            Search or run a command <Kbd>⌘K</Kbd>
          </button>
        )}
        <ModeIndicator />
        <PauseAllButton />
        {isPhone && (
          <Menu opened={menuOpen} onChange={(open) => (open ? menu.open() : menu.close())} position="bottom-end" width={200}>
            <Menu.Target>
              <Burger opened={menuOpen} size="sm" aria-label="Pages" className="g-burger" />
            </Menu.Target>
            <Menu.Dropdown>
              {NAV.map((link) => (
                <Menu.Item key={link.to} onClick={() => navigate(link.to)} rightSection={
                  (counts[link.to] ?? 0) > 0 ? <span className="mono rust">{counts[link.to]}</span> : null
                }>
                  {link.label}
                </Menu.Item>
              ))}
            </Menu.Dropdown>
          </Menu>
        )}
      </div>
    </header>
  );
}

function ModeIndicator() {
  const model = useModel();
  const mode = model.dispatch?.mode;
  if (mode == null) {
    return null;
  }
  return (
    <span className="g-mode" title={mode === "LIVE" ? "Runs spend real quota" : "Nothing runs; the dispatcher only says what it would do"}>
      <StatusDot kind={mode === "LIVE" ? "ripe" : "idle"} />
      {modeLabel(mode)}
    </span>
  );
}

export function PauseAllButton({ fullWidth = false }: { fullWidth?: boolean }) {
  const model = useModel();
  const pause = usePauseChange();
  const paused = model.dispatch?.paused === true;
  return (
    <Button
      variant="default"
      fullWidth={fullWidth}
      loading={pause.isPending}
      onClick={() => pause.mutate({ action: paused ? "resume" : "pause" })}
      className="g-pause"
      data-paused={paused || undefined}
    >
      {paused ? "Resume" : "Pause all"}
    </Button>
  );
}
