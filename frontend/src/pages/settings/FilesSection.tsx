// Where each setting is kept: the files this page edits (and you can edit by hand), and the
// database, which holds the switches.
import { Button, CopyButton } from "@mantine/core";
import { CONFIG_FILES } from "../../lib/settings";

export function FilesSection() {
  return (
    <section id="files">
      <div className="s-head">
        <h2>Where the settings live</h2>
        <span className="muted">This page writes into these files; you can also edit them by hand. The folder can be moved with GLEANER_CONFIG_DIR.</span>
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
              <span className="s-c-when muted" title={file.takesEffect}>
                {file.takesEffect}
              </span>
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
  );
}
