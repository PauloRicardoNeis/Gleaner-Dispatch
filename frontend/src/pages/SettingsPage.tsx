// Settings (read only): how each usage collector is doing, the plans with their caution
// settings, and which files to edit to change any of it. Settings live in plain files so they
// can be versioned and reviewed; this page shows what the app loaded from them.
import { Button, CopyButton } from "@mantine/core";
import { Fragment } from "react";
import type { SourceStatus } from "../api/client";
import { useCollectors, useStatus } from "../api/queries";
import { useModel } from "../api/useModel";
import { useAppActions } from "../components/frame/actions";
import { Kbd, Notice, StatusDot } from "../components/ui/parts";
import { PageBar, Panes, StatusBar } from "../components/ui/panes";
import { formatPercent, windowKindLabel } from "../lib/labels";
import { shortPlanName, type DotKind } from "../lib/model";
import { formatAgo, formatDayClock } from "../lib/time";
import { useIsPhone } from "../components/ui/useIsPhone";
import "./settings/settings.css";

const CONFIG_FILES = [
  { path: "config/plans.yaml", holds: "plans, windows and caution", takesEffect: "after a restart" },
  { path: "config/routes.yaml", holds: "executors and routes", takesEffect: "at the next tick" },
  { path: "config/tasks/*.yaml", holds: "one file per task or evergreen template; the Backlog writes these too", takesEffect: "at the next tick" },
  { path: "backend/src/main/resources/application.yaml", holds: "technical settings: port, tick, dry run or live, task defaults", takesEffect: "after a restart" },
  { path: "data/gleaner.db", holds: "readings, runs and history (a database, not for editing)", takesEffect: "" },
];

const SECTIONS = [
  { id: "collectors", label: "Usage collectors" },
  { id: "plans", label: "Plans and caution" },
  { id: "files", label: "Where the settings live" },
];

export function SettingsPage() {
  const collectors = useCollectors();
  const status = useStatus();
  const model = useModel();
  const actions = useAppActions();
  const isPhone = useIsPhone();
  const broken = (collectors.data ?? []).filter((source) => source.state === "BROKEN").length;
  const plans = status.data?.plans ?? [];
  const counts: Record<string, number> = { collectors: broken, plans: plans.length, files: CONFIG_FILES.length };

  const side = (
    <>
      <div className="g-cap g-side-cap">Sections</div>
      {SECTIONS.map((section) => (
        <a key={section.id} href={`#${section.id}`} className="g-filter s-link">
          {section.id === "collectors" && broken > 0 && <StatusDot kind="needs" />}
          <b>{section.label}</b>
          <i className="mono">{counts[section.id]}</i>
        </a>
      ))}
      <div className="s-why">
        <b>Why read only</b>
        Settings live in plain files, so they can be versioned and reviewed. This page shows what the app loaded from them.
      </div>
    </>
  );

  const main = (
    <div className="s-main">
      <section id="collectors">
        <div className="s-head">
          <h2>Usage collectors</h2>
          <span className="muted">Each provider tries its sources from top to bottom on every tick. The first one that answers wins.</span>
          {broken > 0 && <span className="mono rust s-head-right">{broken} broken</span>}
        </div>
        {collectors.isPending && <Notice>Loading the collectors…</Notice>}
        {collectors.isError && <Notice tone="rust">Could not load the collectors: {collectors.error.message}</Notice>}
        {collectors.isSuccess && collectors.data.length === 0 && <Notice>Nothing to show yet. The first tick, 10 seconds after startup, fills this in.</Notice>}
        {collectors.isSuccess && collectors.data.length > 0 && <Collectors sources={collectors.data} nowMs={model.nowMs} />}
      </section>

      <section id="plans">
        <div className="s-head">
          <h2>Plans and caution</h2>
          <span className="muted">How careful the forecast is with each plan before it calls quota spare.</span>
          <code className="s-file mono s-head-right">config/plans.yaml</code>
        </div>
        <div className="s-scroll" tabIndex={0}>
          <div className="g-table s-plans">
            <div className="g-tr g-th">
              <span className="s-c-plan">Plan</span>
              <span className="s-c-prov">Provider</span>
              <span className="s-c-cost">Cost per month</span>
              <span className="s-c-win">Windows</span>
              <span className="s-c-num">Trusts</span>
              <span className="s-c-num">Reserve at start</span>
              <span className="s-c-num">Floor at reset</span>
              <span className="s-c-num">Protected</span>
            </div>
            {plans.map((plan) => {
              const caution = plan.plan?.caution;
              return (
                <div key={plan.plan?.id} className="g-tr">
                  <span className="s-c-plan">
                    <b>{shortPlanName(plan.plan?.name, plan.plan?.id ?? "")}</b>
                  </span>
                  <span className="s-c-prov muted">{plan.plan?.provider}</span>
                  <span className="s-c-cost mono">
                    {plan.plan?.monthlyCost != null ? `${plan.plan.monthlyCost} ${plan.plan.currency ?? ""}` : "—"}
                  </span>
                  <span className="s-c-win muted" title={(plan.windows ?? []).map((window) => window.windowId).join(", ")}>
                    {(plan.windows ?? []).map((window) => windowKindLabel(window.kind).replace(" window", "")).join(" · ")}
                  </span>
                  <span className="s-c-num mono">p{caution?.percentile ?? 10}</span>
                  <span className="s-c-num mono">{formatPercent(caution?.startReserve ?? 0)}</span>
                  <span className="s-c-num mono">{formatPercent(caution?.floor ?? 0)}</span>
                  <span className="s-c-num mono">{(caution?.protectedHours ?? 0) > 0 ? `last ${caution?.protectedHours} h` : "none"}</span>
                </div>
              );
            })}
          </div>
        </div>
      </section>

      <section id="files">
        <div className="s-head">
          <h2>Where the settings live</h2>
          <span className="muted">Edit these files to change a setting. The folder can be moved with GLEANER_CONFIG_DIR.</span>
        </div>
        <div className="s-scroll" tabIndex={0}>
          <div className="g-table s-files">
            <div className="g-tr g-th">
              <span className="s-c-file">File</span>
              <span className="s-c-holds">What it holds</span>
              <span className="s-c-when">Takes effect</span>
              <span className="s-c-copy" />
            </div>
            {CONFIG_FILES.map((file) => (
              <div key={file.path} className="g-tr">
                <span className="s-c-file mono" title={file.path}>
                  {file.path}
                </span>
                <span className="s-c-holds muted" title={file.holds}>
                  {file.holds}
                </span>
                <span className="s-c-when muted">{file.takesEffect}</span>
                <span className="s-c-copy">
                  <CopyButton value={file.path}>
                    {({ copied, copy }) => (
                      <Button size="compact-xs" variant="default" onClick={copy}>
                        {copied ? "Copied" : "Copy path"}
                      </Button>
                    )}
                  </CopyButton>
                </span>
              </div>
            ))}
          </div>
        </div>
      </section>
    </div>
  );

  return (
    <>
      <PageBar title="Settings" summary={`read only${broken > 0 ? ` · ${broken} collector${broken > 1 ? "s" : ""} broken` : ""}`}>
        <Button variant="default" onClick={() => actions.recordReading()} rightSection={<Kbd>R</Kbd>}>
          Record a reading
        </Button>
      </PageBar>
      {isPhone ? main : <Panes side={side} main={main} />}
      <StatusBar items={broken > 0 ? [<span className="rust">{broken} COLLECTOR{broken > 1 ? "S" : ""} BROKEN</span>] : []} keys="G THEN S SETTINGS · R RECORD A READING" />
    </>
  );
}

const STATE_DOT: Record<NonNullable<SourceStatus["state"]>, DotKind> = { WORKING: "ripe", BROKEN: "needs", ABSENT: "muted", UNKNOWN: "idle" };
const STATE_LABEL: Record<NonNullable<SourceStatus["state"]>, string> = { WORKING: "Working", BROKEN: "Broken", ABSENT: "Not available", UNKNOWN: "Not tried yet" };

function Collectors({ sources, nowMs }: { sources: SourceStatus[]; nowMs: number }) {
  const providers: string[] = [];
  for (const source of sources) {
    if (source.collector != null && !providers.includes(source.collector)) {
      providers.push(source.collector);
    }
  }
  return (
    <div className="s-scroll" tabIndex={0}>
      <div className="g-table s-collectors">
        <div className="g-tr g-th">
          <span className="s-c-src">Source</span>
          <span className="s-c-state">State</span>
          <span className="s-c-good">Last good reading</span>
          <span className="s-c-problem">Problem</span>
        </div>
        {providers.map((provider) => (
          <Fragment key={provider}>
            <div className="g-day">{provider} · tries top to bottom</div>
            {sources
              .filter((source) => source.collector === provider)
              .map((source, index) => {
                const state = source.state ?? "UNKNOWN";
                return (
                  <div key={`${provider}/${source.source}`} className="g-tr">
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
                    <span className="s-c-problem muted" title={problemText(source, nowMs)}>
                      {problemText(source, nowMs)}
                    </span>
                  </div>
                );
              })}
          </Fragment>
        ))}
      </div>
    </div>
  );
}

function problemText(source: SourceStatus, nowMs: number): string {
  if (source.state === "ABSENT") {
    return "no sign-in or tool for it on this computer; skipped quietly";
  }
  if (source.state !== "BROKEN") {
    return "";
  }
  const since = source.brokenSince != null ? `broken since ${formatAgo(source.brokenSince, nowMs)}` : "broken";
  return `${source.lastError ?? since} (${source.failedAttempts ?? 0} failed attempts)`;
}
