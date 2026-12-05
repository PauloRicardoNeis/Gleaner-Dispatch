// The "where the settings live" card of the settings page: the hand-edited files, what each one
// holds and when a change takes effect. The paths are the defaults, relative to the repository.
const CONFIG_FILES = [
  {
    path: "config/plans.yaml",
    holds: "Your plans, their usage windows and the caution settings.",
    takesEffect: "After a restart of the backend.",
  },
  {
    path: "config/routes.yaml",
    holds: "Executors and routes: which tool, paid by which plan, may take which task.",
    takesEffect: "On the next tick (every 15 minutes), no restart.",
  },
  {
    path: "config/tasks/*.yaml",
    holds: "One file per task or evergreen template. The Backlog page writes these too.",
    takesEffect: "On the next tick, no restart.",
  },
  {
    path: "backend/src/main/resources/application.yaml",
    holds: "Technical settings: port, tick interval, collectors, forecast thresholds, task defaults.",
    takesEffect: "After a restart of the backend.",
  },
];

export function ConfigFilesCard() {
  return (
    <section className="card">
      <div className="card-header">
        <h2>Where the settings live</h2>
      </div>
      <p className="panel-intro">
        This page is read-only. To change a setting, edit the YAML file in a text editor and save it; the table says
        when the change takes effect. The folder is <code>config/</code> unless the backend was started with{" "}
        <code>GLEANER_CONFIG_DIR</code>. Readings, forecasts and task statuses are in the database file{" "}
        <code>data/gleaner.db</code>.
      </p>
      <div className="table-scroll">
        <table className="table">
          <thead>
            <tr>
              <th>File</th>
              <th>What it holds</th>
              <th>A change takes effect</th>
            </tr>
          </thead>
          <tbody>
            {CONFIG_FILES.map((file) => (
              <tr key={file.path}>
                <td>
                  <code>{file.path}</code>
                </td>
                <td>{file.holds}</td>
                <td>{file.takesEffect}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </section>
  );
}
