// The side panel of the backlog page: the routes of config/routes.yaml and, for each, the
// executors in the order they are tried. Read-only; the file is edited by hand.
import { useRoutes } from "../api/queries";
import { codeLabel } from "../lib/tasks";
import { ErrorNotice } from "./ErrorNotice";

export function RoutesPanel() {
  const routes = useRoutes();

  return (
    <aside className="card">
      <div className="card-header">
        <h2>Routes</h2>
      </div>
      <p className="muted panel-intro">
        A task names a route; the first executor on it with room takes the task. Edit <code>config/routes.yaml</code>{" "}
        to change them.
      </p>
      {routes.isPending && <p className="muted">Loading routes…</p>}
      {routes.isError && <ErrorNotice what="the routes" error={routes.error} />}
      {routes.isSuccess && routes.data.length === 0 && (
        <p className="empty">No routes yet. Without a route no task is dispatched.</p>
      )}
      {routes.isSuccess &&
        routes.data.map((route) => (
          <section key={route.id} className="route">
            <h3>
              {route.name ?? route.id} <code className="muted">{route.id}</code>
            </h3>
            <ol className="route-executors">
              {(route.executors ?? []).map((executor) => (
                <li key={executor.id}>
                  <code>{executor.id}</code>
                  <span className="muted">
                    {codeLabel(executor.type)} on plan {executor.planId}
                    {executor.model != null && `, model ${executor.model}`}
                    {(executor.skills ?? []).length > 0 && ` · does ${(executor.skills ?? []).join(", ")}`}
                  </span>
                </li>
              ))}
            </ol>
          </section>
        ))}
    </aside>
  );
}
