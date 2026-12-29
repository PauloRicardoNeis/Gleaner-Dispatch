// Settings: the dispatch mode, the usage collectors, the plans with their caution, the routes and
// executors, and where all of it is kept. Everything here can be changed on the page: plans and
// routes are written into their plain files (which can still be edited by hand, versioned and
// reviewed), the switches are stored in the database. Each section is its own file in settings/.
import { Button } from "@mantine/core";
import { useCollectors, useExecutors, useRoutes, useStatus } from "../api/queries";
import { useModel } from "../api/useModel";
import { useAppActions } from "../components/frame/actions";
import { Kbd, StatusDot } from "../components/ui/parts";
import { PageBar, Panes, StatusBar } from "../components/ui/panes";
import { useIsPhone } from "../components/ui/useIsPhone";
import { modeLabel } from "../lib/dispatch";
import { CONFIG_FILES } from "../lib/settings";
import { CollectorsSection } from "./settings/CollectorsSection";
import { FilesSection } from "./settings/FilesSection";
import { ModeSection } from "./settings/ModeSection";
import { PlansSection } from "./settings/PlansSection";
import { RoutesSection } from "./settings/RoutesSection";
import "./settings/settings.css";

export function SettingsPage() {
  const collectors = useCollectors();
  const status = useStatus();
  const routes = useRoutes();
  const executors = useExecutors();
  const model = useModel();
  const actions = useAppActions();
  const isPhone = useIsPhone();
  const broken = (collectors.data ?? []).filter((source) => source.state === "BROKEN").length;
  const mode = model.dispatch?.mode;

  const sections: { id: string; label: string; count: string; needs?: boolean }[] = [
    { id: "mode", label: "Dispatch mode", count: mode != null ? modeLabel(mode).toLowerCase() : "" },
    { id: "collectors", label: "Usage collectors", count: String(broken), needs: broken > 0 },
    { id: "plans", label: "Plans and caution", count: String(status.data?.plans?.length ?? 0) },
    { id: "routes", label: "Routes and executors", count: String((routes.data?.length ?? 0) + (executors.data?.length ?? 0)) },
    { id: "files", label: "Where the settings live", count: String(CONFIG_FILES.length) },
  ];

  const side = (
    <>
      <div className="g-cap g-side-cap">Sections</div>
      {sections.map((section) => (
        <a key={section.id} href={`#${section.id}`} className="g-filter s-link">
          {section.needs === true && <StatusDot kind="needs" />}
          <b>{section.label}</b>
          <i className="mono">{section.count}</i>
        </a>
      ))}
      <div className="s-why">
        <b>Where a change goes</b>
        Plans and routes are written into their plain files, in place, so your comments stay and the files can still be
        versioned and edited by hand. The switches are kept in the database.
      </div>
    </>
  );

  const main = (
    <div className="s-main">
      <ModeSection />
      <CollectorsSection nowMs={model.nowMs} />
      <PlansSection />
      <RoutesSection />
      <FilesSection />
    </div>
  );

  return (
    <>
      <PageBar title="Settings" summary={broken > 0 ? `${broken} collector${broken > 1 ? "s" : ""} broken` : undefined}>
        <Button variant="default" onClick={() => actions.recordReading()} rightSection={<Kbd>R</Kbd>}>
          Record a reading
        </Button>
      </PageBar>
      {isPhone ? main : <Panes side={side} main={main} />}
      <StatusBar items={broken > 0 ? [<span className="rust">{broken} COLLECTOR{broken > 1 ? "S" : ""} BROKEN</span>] : []} keys="G THEN S SETTINGS · R RECORD A READING" />
    </>
  );
}
