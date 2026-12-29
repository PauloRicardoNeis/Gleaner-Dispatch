// The usage collectors: how each source is doing, and a switch for every collector and every
// source. A source that is off is skipped; a collector that is off reads nothing at all.
import { Switch } from "@mantine/core";
import { Fragment } from "react";
import type { SourceStatus } from "../../api/client";
import { useCollectors, useCollectorSwitch } from "../../api/queries";
import { Notice, StatusDot } from "../../components/ui/parts";
import type { DotKind } from "../../lib/model";
import { collectorGroups } from "../../lib/settings";
import { formatAgo, formatDayClock } from "../../lib/time";

type State = NonNullable<SourceStatus["state"]>;

const STATE_DOT: Record<State, DotKind> = { WORKING: "ripe", BROKEN: "needs", ABSENT: "muted", UNKNOWN: "idle", OFF: "muted" };
const STATE_LABEL: Record<State, string> = {
  WORKING: "Working",
  BROKEN: "Broken",
  ABSENT: "Not available",
  UNKNOWN: "Not tried yet",
  OFF: "Switched off",
};

export function CollectorsSection({ nowMs }: { nowMs: number }) {
  const collectors = useCollectors();
  const flip = useCollectorSwitch();
  const sources = collectors.data ?? [];
  const broken = sources.filter((source) => source.state === "BROKEN").length;

  return (
    <section id="collectors">
      <div className="s-head">
        <h2>Usage collectors</h2>
        <span className="muted">Each provider tries its sources from top to bottom on every tick. The first one that answers wins.</span>
        {broken > 0 && <span className="mono rust s-head-right">{broken} broken</span>}
      </div>
      {collectors.isPending && <Notice>Loading the collectors…</Notice>}
      {collectors.isError && <Notice tone="rust">Could not load the collectors: {collectors.error.message}</Notice>}
      {collectors.isSuccess && sources.length === 0 && <Notice>No collector is set up in application.yaml.</Notice>}
      {flip.isError && <Notice tone="rust">Could not move the switch: {flip.error.message}</Notice>}
      {sources.length > 0 && (
        <div className="s-scroll" tabIndex={0}>
          <div className="g-table s-collectors">
            <div className="g-tr g-th">
              <span className="s-c-src">Source</span>
              <span className="s-c-state">State</span>
              <span className="s-c-good">Last good reading</span>
              <span className="s-c-problem">Problem</span>
              <span className="s-c-switch">Use</span>
            </div>
            {collectorGroups(sources).map((group) => (
              <Fragment key={group.collector}>
                <div className="g-day s-group">
                  <span>
                    {group.collector} · {group.enabled ? "tries top to bottom" : "switched off, reads nothing"}
                  </span>
                  <Switch
                    size="xs"
                    checked={group.enabled}
                    disabled={flip.isPending}
                    onChange={(event) => flip.mutate({ collector: group.collector, enabled: event.currentTarget.checked })}
                    aria-label={`Use the ${group.collector} collector`}
                  />
                </div>
                {group.sources.map((source, index) => {
                  const state = source.state ?? "UNKNOWN";
                  return (
                    <div key={`${group.collector}/${source.source}`} className="g-tr" data-off={state === "OFF" || undefined}>
                      <span className="s-c-src">
                        <span className="mono muted">{index + 1}</span> <b>{source.source}</b>
                      </span>
                      <span className="s-c-state" data-broken={state === "BROKEN" || undefined}>
                        <StatusDot kind={STATE_DOT[state]} />
                        {STATE_LABEL[state]}
                      </span>
                      <span className="s-c-good mono" title={source.lastGoodAt ?? undefined}>
                        {source.lastGoodAt != null ? formatDayClock(source.lastGoodAt) : "never"}
                      </span>
                      <span className="s-c-problem muted" title={problemText(source, group.enabled, nowMs)}>
                        {problemText(source, group.enabled, nowMs)}
                      </span>
                      <span className="s-c-switch">
                        <Switch
                          size="xs"
                          checked={source.enabled !== false}
                          disabled={flip.isPending}
                          onChange={(event) =>
                            flip.mutate({ collector: group.collector, source: source.source ?? "", enabled: event.currentTarget.checked })
                          }
                          aria-label={`Use the source ${source.source} of ${group.collector}`}
                        />
                      </span>
                    </div>
                  );
                })}
              </Fragment>
            ))}
          </div>
        </div>
      )}
    </section>
  );
}

function problemText(source: SourceStatus, collectorOn: boolean, nowMs: number): string {
  if (source.state === "OFF") {
    return source.enabled === false ? "skipped; the next source is tried" : collectorOn ? "" : "its collector is switched off";
  }
  if (source.state === "ABSENT") {
    return "no sign-in or tool for it on this computer; skipped quietly";
  }
  if (source.state !== "BROKEN") {
    return "";
  }
  const since = source.brokenSince != null ? `broken since ${formatAgo(source.brokenSince, nowMs)}` : "broken";
  return `${source.lastError ?? since} (${source.failedAttempts ?? 0} failed attempts)`;
}
