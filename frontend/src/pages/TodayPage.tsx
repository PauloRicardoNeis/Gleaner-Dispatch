// Today, the home page and the glance page. It answers "what can I spend, and does anything
// need me?": the ripe quota per plan on a three-day timeline, then what needs you, what is
// running or done today, and what runs next. On a phone, "Needs you" comes first.
import { useModel } from "../api/useModel";
import { Notice } from "../components/ui/parts";
import { NeedsYou, RunningAndDone, UpNext } from "./today/WorkColumns";
import { PlanCards, SpendableNow } from "./today/SpendableNow";
import { useIsPhone } from "../components/ui/useIsPhone";
import "./today/today.css";

export function TodayPage() {
  const model = useModel();
  const isPhone = useIsPhone();

  if (model.error != null && model.plans.length === 0) {
    return (
      <main className="t-wrap">
        <Notice tone="rust">Could not reach the backend: {model.error.message}</Notice>
      </main>
    );
  }

  if (isPhone) {
    return (
      <main className="t-wrap">
        <NeedsYou />
        <PlanCards />
        <RunningAndDone />
        <UpNext />
      </main>
    );
  }

  return (
    <main className="t-wrap">
      <SpendableNow />
      <div className="t-cols">
        <NeedsYou />
        <RunningAndDone />
        <UpNext />
      </div>
    </main>
  );
}
