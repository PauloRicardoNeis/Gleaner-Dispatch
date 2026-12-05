// Settings page (read-only): how each usage collector is doing, the plans with their caution
// settings, and which files to edit to change any of it. Nothing can be changed from here.
import { useStatus } from "../api/queries";
import { CollectorsCard } from "../components/CollectorsCard";
import { ConfigFilesCard } from "../components/ConfigFilesCard";
import { ErrorNotice } from "../components/ErrorNotice";
import { PlansCard } from "../components/PlansCard";

export function SettingsPage() {
  const status = useStatus();

  return (
    <>
      <div className="page-header">
        <h1>Settings</h1>
      </div>
      <div className="stack">
        <CollectorsCard />
        {status.isPending && <p className="muted">Loading…</p>}
        {status.isError && <ErrorNotice what="the plans" error={status.error} />}
        {status.isSuccess && <PlansCard plans={status.data.plans ?? []} />}
        <ConfigFilesCard />
      </div>
    </>
  );
}
