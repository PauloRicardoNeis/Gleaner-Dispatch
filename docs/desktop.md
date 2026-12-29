# The desktop app

Gleaner Dispatch as an app you install and start like any other: a window that shows the
dashboard, and an icon in the tray (the menu bar on macOS) that stays when the window is closed.
You need nothing else installed, not even Java: the app brings its own.

It is a small shell around the same backend you can run by hand. The shell (in `desktop/`,
written in Rust with [Tauri 2](https://v2.tauri.app/)) knows nothing about tasks or plans. It
does three things:

1. **Runs one backend.** It starts the backend jar on a trimmed Java runtime it carries, or, when
   a Gleaner Dispatch already answers on the port, shows that one instead (see "Next to a copy
   started by hand or by service/" below).
2. **Shows one window**, with the dashboard the backend serves. Nothing else is ever shown in it:
   links to other sites open in your browser.
3. **Keeps one tray icon**, with the few things you want without opening the window.

It talks to the backend only over HTTP on 127.0.0.1, like the dashboard and the command line.

## Where things are

The app keeps its config and data in a folder of its own, its **home**. It is created on the
first start, and the default config (the repository's `config/`, carried inside the app) is
copied into it. Files already there are never overwritten, and once `config/plans.yaml` exists
nothing is copied again, even if you delete an example. A copy that was cut short (a crash, a
power cut) is finished on the next start: while it is under way there is a folder
`config/.first-start-copy`, each file is put in place whole, and the folder goes when the last
file is in.

| System | Home |
| --- | --- |
| Windows | `%APPDATA%\Gleaner Dispatch` (for example `C:\Users\you\AppData\Roaming\Gleaner Dispatch`). The program itself is installed in `%LOCALAPPDATA%\Gleaner Dispatch`; the two are kept apart so an update or uninstall never touches your files. |
| Linux | `~/.local/share/Gleaner Dispatch` (or `$XDG_DATA_HOME/Gleaner Dispatch`) |
| macOS | `~/Library/Application Support/Gleaner Dispatch` |

In the home:

| Path | What |
| --- | --- |
| `config/` | `plans.yaml`, `routes.yaml`, `tasks/`, exactly as in the repository. Edit them here. |
| `data/` | The database, transcripts, worktrees, outbox, as in the repository's `data/`. |
| `data/backend.lock` | Held by the running backend, so a second one cannot use the same data folder (see "Next to a copy started by hand or by service/"). Empty; leave it. |
| `data/logs/backend.log` | Everything the backend prints. Capped at 5 MB; the previous 5 MB are in `backend.log.1`. |
| `data/logs/desktop.log` | What the shell itself decided and what went wrong (1 MB, same rule). |
| `desktop-settings.json` | The shell's settings (see "Settings"). |
| `desktop-state.json` | What the shell remembers for itself. |

**`GLEANER_HOME`** set in your environment wins: the app then uses that folder instead, for
example your clone of the repository. `GLEANER_CONFIG_DIR` and `GLEANER_DATA_DIR` move one folder
each, as they do for the backend. A relative path in any of the three is read against the folder
the app was started in, and the backend is given the full paths. `GLEANER_PORT` sets the port. Any other backend setting can be
given the same way (see "Settings" in [service.md](service.md)), for example
`GLEANER_DISPATCH_MODE=live`; the backend the app starts gets the app's environment.

## The window

- It opens when the app starts, and remembers its size and position.
- While the backend starts, or when it has stopped or failed, the window shows a plain page that
  says what is happening, shows the end of `backend.log`, and offers **Open log folder** and,
  after a failure, **Try again**. It never stays blank.
- Only the backend's own address (`http://127.0.0.1:<port>`) is shown in it. A link to anything
  else on the web opens in your browser; anything that is not a web address is not opened.
- The page in the window gets no access to the app: no Tauri command is exposed to it and no
  permission is granted (the list in `desktop/tauri.conf.json` is empty on purpose).
- **Closing the window does not quit the app.** It keeps running in the tray, so it can go on
  spending leftover quota. The first time, a notification says so.

## The tray

| Item | What it does |
| --- | --- |
| The first line | What runs where: "Running on port 8080", "Attached to the copy on port 8080 (started elsewhere)", "Starting…", or "Not running". |
| Open Gleaner Dispatch | Shows the window. A click on the icon does the same (Windows, macOS). |
| Pause all / Resume dispatch | Switches the dispatcher's "pause everything" on or off. The label shows the real state, read from the backend every 10 seconds and after each click; it is greyed out while no backend answers. |
| Notifications ▸ | One tick box per kind of notification (see "Notifications"). Unticking one stops that kind; the choice is saved in `desktop-settings.json`. |
| Start at sign-in | Ticked by default. When ticked, the app starts when you sign in, hidden in the tray (it runs with `--hidden`, so no window opens). See "Start at sign-in". |
| Open log folder | The app's own folder with `backend.log` and `desktop.log`. When the window shows a copy started elsewhere that keeps its logs in another folder, the folder is not opened: a message says where that copy says it is. The app opens only folders it worked out itself, never a path some program on the port names. |
| Open config folder | The app's own folder with `plans.yaml` (same rule). |
| Check for updates… | Asks now whether a newer version exists, and says what it found, also when it found nothing or could not ask. See "Updates". |
| Check for updates automatically | Ticked: the app checks by itself a minute after it starts and then once a day. The choice is saved in `desktop-settings.json`. |
| Quit Gleaner Dispatch | Stops the backend the app started, then ends the app. See "Quitting". |

## Notifications

The app reads the backend's event log every 15 seconds and shows a system notification for:

| Kind (tray item) | When | A click opens |
| --- | --- | --- |
| When a run finishes | A run ends: "Run finished" (succeeded), "Run failed", or "Run ended: …" (stopped another way), with the task's title. | That run's page. |
| When a task waits for review | A task is added that waits for your review (an agent filed it, or `needs_review` is on). | The Backlog, with that task selected. |
| When a usage reading breaks or recovers | A usage reading starts failing, or works again. A reading that keeps failing is told once while the app runs, not every 15 minutes; if it still fails after the app is started again, it is told once more. | Plans. |
| When dispatch is paused or resumed elsewhere | "Pause everything" was switched from the dashboard, the command line, another program, or by the backend itself. Not when you did it from the tray. | Today. |

Each event is told once, also across restarts: the app saves the last event it has handled in
`desktop-state.json` (one number per backend, by its data folder) before showing anything. The
first time the app meets a backend it starts after that backend's newest event, so old history is
not replayed. What happened while the app was closed is shown when it starts again; if that is
more than four things, you get the three newest and one "N more things happened". If a backend's
database is replaced by a shorter one (deleted, or restored from a copy), the app notices when
that backend comes back, because the newest event is now older than the one it remembers, and
starts after the newest event again.

How the backend says who paused: every request from the app, the dashboard and the command line
carries a header `X-Gleaner-Client: desktop`, `dashboard` or `cli`, and the event log keeps it as
the event's `actor` (anything else counts as `api`). `GET /api/events?after=<id>` lists the events
after an id, oldest first; that is what the app reads.

Text from tasks is shown as plain text: on Linux, where notification services understand a few
HTML tags, `<`, `>` and `&` are escaped; everywhere, line breaks and control characters are
removed and long text is cut.

## Start at sign-in

It is **on by default**: the first time the installed app runs, it registers itself to start when
you sign in, hidden in the tray, and a notification says so. Untick **Start at sign-in** in the
tray to switch it off. This happens once, and also when an older version that never asked is
updated; a choice you already made in the tray is kept. The app does not switch it on by itself:

- in a development build;
- when `GLEANER_HOME` is set (the entry would start the app without it, on the standard home);
- when it runs from the macOS disk image, before you copy it to Applications.

You can still tick it yourself in those cases.

**Start at sign-in** uses each system's own mechanism, for your user only, and needs
no administrator rights:

| System | What the app registers | Where you also see or remove it |
| --- | --- | --- |
| Windows | A value "Gleaner Dispatch" in `HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Run`: `"<path to gleaner-dispatch.exe>" --hidden` | Task Manager → Startup apps |
| macOS | A launch agent `~/Library/LaunchAgents/com.gleanerdispatch.desktop.plist` that runs the app with `--hidden` | System Settings → General → Login Items (macOS 13 and later list it under "Allow in the Background") |
| Linux | `~/.config/autostart/Gleaner Dispatch.desktop` with `Exec=<path> --hidden` (for an AppImage, the AppImage file's own path) | Your desktop's "Startup applications" settings |

The tick shows what the system's entry says, read again every 10 seconds, so removing the entry
elsewhere shows in the tray. The app records your last choice, or that it switched this on by
default, in `desktop-settings.json` (`startAtSignIn`), and from then on never adds the entry back
by itself. If you move the app (an AppImage to
another folder, say), untick and tick again so the entry points at the new place.

Started with `--hidden` while a copy already runs, the app does nothing. Uninstalling the app
does not remove the entry; untick it first (or remove it as in the table). A leftover entry
points at a file that no longer exists and does nothing.

Do not use this together with the scripts in `service/`: see [service.md](service.md).

## Settings

`desktop-settings.json` in the home holds what you choose in the tray, and the port:

```json
{
  "port": 8080,
  "notifications": { "runs": true, "review": true, "sources": true, "pause": true },
  "startAtSignIn": true,
  "checkForUpdates": true
}
```

- `port`: the port to use when `GLEANER_PORT` is not set (default 8080).
- `notifications`: `false` switches a kind off; anything else, or a missing key, leaves it on.
- `startAtSignIn`: your last choice in the tray, or `true` once the app switched it on by default;
  the system's entry decides (see "Start at sign-in"). While it is missing or `null`, the installed
  app switches it on at its next start.
- `checkForUpdates`: `false` stops the automatic check for a newer version; anything else, or a
  missing key, leaves it on. **Check for updates…** in the tray works either way.

You can edit it while the app is closed. The app writes it in one step (to a scratch file that
then replaces it), keeps fields it does not know, and if the file is damaged it is renamed to
`desktop-settings.json.damaged` and the defaults are used. `desktop-state.json` follows the same
rules and holds what the app remembers for itself (that it has explained the tray, and where it
is in each backend's event log); there is no reason to edit it.

## Quitting

Quit stops the backend the app started **together with everything it started**: agents, their
shells, their build tools. First gently (the backend is asked to shut down and stops its own
agents; it gets 25 seconds), then by force. If a run is in progress, the window opens and asks
first, because stopping the backend ends that run: it is marked failed ("interrupted") on the
next start, and its half-done work stays in its worktree. If the backend does not answer the
question whether a run is in progress, the app asks too, and says that it could not find out.

A backend the app did not start (see the next section) is never stopped.

From a terminal, `gleaner-dispatch --quit` (Windows: `gleaner-dispatch.exe --quit`, with its
full path, `"%LOCALAPPDATA%\Gleaner Dispatch\gleaner-dispatch.exe"`, unless you are in that
folder) asks the running app to quit exactly as the tray does, and ends.
`--hidden` starts the app in the tray without opening the window.

**If the app crashes or is killed** (Task Manager, `kill -9`, a power cut aside), the backend does
not keep running on its own:

- On Windows, the backend and everything it starts live in a job object that Windows closes,
  killing all of them, when the app's process ends for any reason.
- On Linux and macOS, the backend runs in a process group of its own, and the app holds a pipe to
  its standard input. When the app's process ends, the system closes the pipe, and the backend
  (started with `GLEANER_EXIT_WHEN_STDIN_CLOSES=true`) shuts down the normal way, stopping its
  agents first. On Linux the kernel also sends the backend SIGTERM when the app dies.
- A backend that is frozen, or stuck while shutting down, notices neither. For that case the
  app starts a small watchdog next to the backend (a `/bin/sh` that leads the backend's process
  group and waits on a pipe from the app). When the app is gone, the watchdog gives the backend
  the same 25 seconds, then sends the whole group SIGTERM and, five seconds later, SIGKILL. After
  a crash you may see it for half a minute as `gleaner-dispatch-watchdog` in the process list.
- What this cannot cover, on Windows: the app being killed in the instant between creating the
  backend's process and putting it in the job (two calls right after each other). The backend
  then stays behind, suspended: it runs nothing and holds no port, but it is listed in Task
  Manager as a `java.exe` until you end it.

Starting the app a second time does not start a second copy: it brings the existing window
forward.

## Next to a copy started by hand or by service/

Install **either** the desktop app **or** the start-at-sign-in scripts in [service.md](service.md),
not both: they would both start at sign-in and race for the port.

If both run anyway, nothing breaks. The app looks at the port first (8080, `GLEANER_PORT`, or its
settings):

- **A Gleaner Dispatch answers there** (started by hand with `./gleaner serve`, by `service/`, or
  from a clone in IntelliJ): the app attaches to it. The window shows that copy's dashboard, the
  tray says "Attached to the copy on port …", Pause works on it, and Quit leaves it running. It
  is recognised by its answer to `GET /api/status`, which names the app and its process id.
- **Another program has the port** (it answers, and not as a Gleaner Dispatch): the app starts its
  own backend on a free port instead.
- **Something has the port but does not say what it is** (it accepts the connection and then does
  not answer, even when asked again for about 25 seconds): the app starts nothing. It may be a
  Gleaner Dispatch that is busy or still starting, and a second one next to it would dispatch
  the same tasks twice. The window says so; **Try again** looks again. If it really is another
  program, give the app another port (`port` in `desktop-settings.json`, or `GLEANER_PORT`).
- **Nothing is there**: the app starts its own backend on that port.

While attached, the app checks every 5 seconds that the copy still answers; it is given up only
after three checks in a row without an answer, or at once when the port is free or taken by
another program.

**One backend per data folder.** Whatever the app sees on the port, the backend itself has the
last word: when it starts it takes the system's lock on `data/backend.lock` and keeps it for as
long as it runs. A second backend pointed at the same data folder, started by the app, by hand
or by `service/`, on any port, cannot take the lock and stops at once with "Another Gleaner
Dispatch already uses the data folder …" (in the app: on the start-up page, at the end of the
log). The system gives the lock back when the backend's process ends, however it ends, so
nothing has to be cleaned up after a crash. A backend built before this lock existed does not
hold it; stop such a copy before starting a new one on the same folder.

If both start at the same moment (both at sign-in), the one that loses the port, or the lock,
ends. If the other already answers on the port, the app attaches to it; its home folder is then
the other copy's, not the app's own. If it does not answer yet, the start-up page says that the
backend stopped; **Try again** then attaches.

## Installers

CI builds the installers on every pull request that touches `desktop/`, `backend/`, `frontend/`
or `config/` (the **Installers** workflow), installs each one on its runner, and runs the
end-to-end tests against the installed app. They are kept for 14 days as artifacts of the run:

| Artifact | Holds | Notes |
| --- | --- | --- |
| `gleaner-dispatch-Windows` | `Gleaner Dispatch_<version>_x64-setup.exe` | Installs for you only, without administrator rights, into `%LOCALAPPDATA%\Gleaner Dispatch`. If the WebView2 runtime is missing (rare on Windows 10 and 11) it downloads and installs it. Not signed: Windows SmartScreen says "Windows protected your PC"; click **More info**, then **Run anyway**. |
| `gleaner-dispatch-Linux` | `Gleaner Dispatch_<version>_amd64.AppImage` and `.deb` | The AppImage runs anywhere after `chmod +x` (it needs FUSE 2: `sudo apt install libfuse2`). The .deb installs with `sudo apt install ./Gleaner*.deb`. Built on Ubuntu 22.04 so it runs on that and newer. |
| `gleaner-dispatch-macOS` | `Gleaner Dispatch_<version>_aarch64.dmg` | Apple silicon only. Not signed or notarised, so the first start is refused: see below. |

**macOS, the first start.** Open the .dmg and drag Gleaner Dispatch to Applications. Opening it
then says it "cannot be opened because Apple cannot check it for malicious software" (or that it
"is damaged"). Either right-click the app in Applications, choose **Open**, and confirm **Open**;
or on macOS 15 and later, open **System Settings → Privacy & Security**, scroll down to the line
about Gleaner Dispatch, and click **Open Anyway**. If it still says "damaged", run
`xattr -dr com.apple.quarantine "/Applications/Gleaner Dispatch.app"` once in Terminal.

## Releases

One command, from a clean `main` that is up to date with GitHub:

```
node scripts/release.mjs patch      # 0.1.0 -> 0.1.1; also minor, major, or a version: 0.2.0
```

It refuses to run with uncommitted changes, on another branch, or when `main` is behind
`origin/main`, and when the tag exists already. Otherwise it says what it will do and asks
(`--yes` skips the question): it writes the new version to `version.json`, commits that as
"Release <version>", tags it `v<version>`, and pushes `main` and the tag together (both or
neither). Nothing else holds the version: `desktop/tauri.conf.json` and the backend's Gradle
build read `version.json`.

The tag starts the **Release** workflow (`.github/workflows/release.yml`):

1. It checks that the tag matches `version.json` and runs the release scripts' tests
   (`node --test scripts/release.test.mjs`).
2. It makes one *draft* release for the tag (a re-run reuses it; a tag whose release is already
   published is refused).
3. It builds the installers on Windows, Linux and macOS, each uploading to that draft. With the
   secret `TAURI_SIGNING_PRIVATE_KEY` (see "Updates"), each build also makes signed update files
   and uploads them with their `.sig` files.
4. Only when **all three** builds succeeded: with the key, it writes `latest.json` from the update
   files in the release (`scripts/updater-json.mjs`), refusing if a system is missing or a
   signature was made for another version, uploads it, and **publishes** the release. So
   `releases/latest/download/latest.json` only ever answers with a complete release. Without the
   key, the release keeps its installers only and stays a draft, the job's summary says so, and
   you publish it by hand; installed copies are not offered it.

If a build fails, nothing is published: the draft stays with what was uploaded. Re-run the failed
jobs from the workflow's page (the same draft is used), or delete the draft and the tag and release
again.

Why `latest.json` is written at the end: `tauri-apps/tauri-action` can make it, but each build
does so for its own system by reading the file already in the release, adding its entry, and
uploading it again. Three builds finishing at the same moment can lose an entry, and the three
also raced to create the draft. So the builds only upload (`includeUpdaterJson: false`, into the
draft made beforehand), and one job writes the whole file once.

## Building it yourself

What must be installed first:

| System | Needs |
| --- | --- |
| All | A JDK 21 (Temurin), Node 22, and Rust (stable, from [rustup](https://rustup.rs/)). |
| Windows | The Microsoft C++ Build Tools ("Desktop development with C++") and WebView2 (already part of Windows 10 and 11). |
| Linux (Debian, Ubuntu) | `sudo apt install libwebkit2gtk-4.1-dev libayatana-appindicator3-dev librsvg2-dev libxdo-dev build-essential` |
| macOS | The Xcode command line tools: `xcode-select --install`. |

Then:

```bash
cd backend
./gradlew desktopResources -PwithFrontend   # Windows: .\gradlew.bat desktopResources -PwithFrontend
cd ../desktop
npm ci                                      # only the Tauri command-line tool
cargo run                                   # the app, from source
```

To build the installers as CI does: `npx tauri build --config tauri.bundle.json` in `desktop/`
(add `--bundles nsis`, `appimage,deb` or `app,dmg`). For the AppImage, set
`LINUXDEPLOY_EXCLUDED_LIBRARIES=libjvm.so` first: the AppImage tool otherwise stops at the bundled
Java's own libraries.

`desktopResources` builds the dashboard, the backend jar and the trimmed Java runtime, and copies
them with the default config into `desktop/resources/` (not in Git). `cargo run` finds them there.

The Java runtime is made with `jlink` from the module list in `desktop/runtime-modules.txt`. A
Spring Boot jar hides how its libraries use Java from `jdeps`, so that list was chosen by hand; the
file says why each module is there. `./gradlew checkDesktopRuntime` starts the jar on the trimmed
runtime with a throw-away home and the usage collectors switched off, checks `GET /api/status`,
and checks that the backend stops when its standard input closes. CI runs it on all three
systems, so a missing module fails a pull request, not your first start.

Tests:

```bash
cd desktop
cargo test                                                   # unit tests, and starting and stopping real processes
cargo test --features end-to-end --test app_end_to_end       # the real app with the real backend (needs a screen)
```

On Linux without a desktop session (a server, CI), run the last one as
`dbus-run-session -- xvfb-run -a cargo test --features end-to-end --test app_end_to_end`: the
single-instance channel goes over the session D-Bus there.

### How the code is laid out

```
desktop/
├─ src/
│  ├─ app.rs          puts the pieces together: window, tray, quitting (the only part that needs Tauri's runtime)
│  ├─ supervisor.rs   one thread that starts, attaches to, watches and stops the backend
│  ├─ backend/        the backend as a child process; process group with a watchdog (unix.rs) or job object (windows.rs)
│  ├─ home.rs         where the home is, and copying the default config on first start
│  ├─ port.rs         which port, and whether to start or attach
│  ├─ probe.rs        who is on a port: nobody, a Gleaner Dispatch (ours or not), another program, or one that does not say
│  ├─ folders.rs      which folder the tray opens, and why never one another program names
│  ├─ navigation.rs   what the window may show
│  ├─ status_page.rs  the page shown while there is no backend
│  ├─ tray.rs         the tray menu and its words
│  ├─ notices.rs      which events become notifications, and their words
│  ├─ follower.rs     reads the event log and remembers where it is
│  ├─ notify.rs       shows a notification and waits for its click
│  ├─ sign_in.rs      the "start at sign-in" entry
│  ├─ updates.rs      whether the updater is on, when to check, whether to ask, what to report
│  ├─ questions.rs    what Quit and an update ask before they stop the backend
│  ├─ api.rs          the few HTTP calls the shell makes
│  ├─ logfile.rs      the capped log files
│  ├─ settings.rs     desktop-settings.json and desktop-state.json
│  └─ resources.rs    finding the bundled runtime, jar and config
├─ tests/             starting and stopping real processes; the real app end to end
├─ icon.svg           the icon; `npm run icons` makes the platform sets in icons/
├─ runtime-modules.txt
└─ tauri.conf.json
```

**One version number.** The project's version is in `version.json` at the top of the repository.
The backend's Gradle build reads it, and so does `desktop/tauri.conf.json`. `desktop/Cargo.toml`
says 0.0.0 on purpose; it is not the app's version.

## Updates

The app updates itself with Tauri's updater, and it is **on**: `desktop/tauri.conf.json` has the
public key and the address under `plugins.updater`:

```json
"plugins": {
  "updater": {
    "pubkey": "<the content of the .key.pub file>",
    "endpoints": ["https://github.com/PauloRicardoNeis/Gleaner-Dispatch/releases/latest/download/latest.json"],
    "requireSignedVersion": true
  }
}
```

**How a check works.** The app downloads `latest.json` from that address (the newest published
release; the repository is public, so no sign-in is needed). It names the newest version and,
per system, an update file with its signature. If that version is newer than the running one,
the app asks:

> Gleaner Dispatch 0.2.0 is ready. Install and restart?

On **Install and restart** it downloads the file and checks its signature against the public key
built into the app; a file whose signature does not match is refused, so whoever controls the
address still cannot push arbitrary programs. Then, as Quit does, it stops the backend it
started (gently, then by force after 25 seconds) and only then lets the installer replace the
app's files, and starts again. If a run is in progress, the question says so first, because
installing ends that run as Quit would ("A run is in progress. Installing stops the backend…",
with **Install and stop the run** / **Not now**); if the backend does not answer whether one is,
the question says that too. A backend the app did not start is left running. Nothing is ever
installed without that yes.

`requireSignedVersion` makes the app refuse an update file whose signature was made for another
version than `latest.json` announces, so an old, genuinely signed file cannot be passed off as
new. The key exists in the installed `tauri-plugin-updater` 2.14.1 (its `Config` has
`require_signed_version`, read as `requireSignedVersion`, default false), and the Tauri CLI
2.13.0 used to build writes the version into every signature (since 2.12.0). The plugin's other
keys, all left at their defaults: `allowDowngrades`, `windows` (`installMode`,
`installerArgs`), and three `dangerous…` switches for plain HTTP and bad certificates.

**When it checks.**

- By itself a minute after the app starts (so it never slows the start), then once a day while
  it runs. A check that fails (no network, no release yet, `latest.json` missing) says nothing:
  it is written to `desktop.log` and tried again an hour later.
- If you answer **Not now**, the automatic check does not ask about that version again until the
  app is started again. A newer version is asked about at once.
- **Check for updates…** in the tray checks now, always asks about a newer version (also one you
  declined), and says when there is nothing new or the check failed.
- To switch the automatic check off, untick **Check for updates automatically** in the tray, or
  set `"checkForUpdates": false` in `desktop-settings.json` (see "Settings").

The timing and the decisions are in `desktop/src/updates.rs` and the questions in
`desktop/src/questions.rs`, both tested without a window; `app.rs` only runs them.

On Windows the update runs the NSIS installer with a progress window and no questions (Tauri's
"passive" mode), which ends the app and starts the new version. On macOS it replaces the .app.
On Linux the AppImage replaces itself; an installed .deb is updated with the new .deb, which
asks for your password (pkexec), since installing a .deb needs root.

**The signing key.** The key pair was made once with
`cd desktop && npx tauri signer generate --ci -p "" -w ~/.tauri/gleaner-dispatch.key`: no
password, so there is none to keep in step with the key. The private key is the repository
secret `TAURI_SIGNING_PRIVATE_KEY`, and the public key from the `.key.pub` file is
`plugins.updater.pubkey` in `desktop/tauri.conf.json`; the two must come from the same pair.
With the secret the Release workflow adds `desktop/tauri.updater.json` to the build, which makes
the signed update files (see "Releases"). A key made with a password also needs the secret
`TAURI_SIGNING_PRIVATE_KEY_PASSWORD`; when that does not open the key, every build fails at
signing. Keep the private key out of the repository and backed up: losing it means
installed copies can no longer be updated, only reinstalled. Without the secrets, releases have
installers only, stay drafts, and are never offered to installed copies.

**The first version with the key must be installed by hand.** Copies installed before it have
no updater switched on (and no key), so they never ask. Install the first release made after
this change from its installer once; from then on each published release is offered.

**What was run.** The checking logic, the questions and the setting are unit-tested
(`updates.rs`, `questions.rs`, `settings.rs`), the plugin's own config type reads the shipped
config, and the code that writes `latest.json` is tested with made-up file names and signatures
(`scripts/release.test.mjs`). **Not run, anywhere:** a real check against GitHub, downloading,
verifying and installing an update, the restart, the question in a real window, the tray items,
the Release workflow's new jobs, and `scripts/release.mjs` itself. None of that can be run until
two releases with update files exist: the first to install by hand, the second to update to.

## Uninstalling

Untick **Start at sign-in** in the tray first, if it is ticked: the uninstaller does not remove
that entry. Then uninstall the app the usual way for your system. Its home folder (config, database, logs) is left
behind on purpose, so a reinstall picks up where you were. Delete it by hand to remove everything
(the paths are in "Where things are").

## First things to try on Windows

1. **Download.** On GitHub, open the pull request "Desktop app: a window and tray around the
   backend", go to **Checks**, click **Installers** in the list on the left, and then
   **Summary**. At the bottom, under **Artifacts**, download `gleaner-dispatch-Windows`. It is a
   zip with one file, `Gleaner Dispatch_0.1.0_x64-setup.exe`. Unzip it.
2. **Install.** Double-click the setup file. SmartScreen probably says "Windows protected your
   PC": click **More info**, then **Run anyway**. The installer asks no administrator question
   (if it does, something is wrong: say so). Click through it; it ends with a box to start the
   app. Leave it ticked and finish.
3. **First start.** A window titled "Gleaner Dispatch" opens with the start-up page ("Starting
   Gleaner Dispatch…", a pulsing dot and the backend's log growing below). Within about 10 to 30
   seconds it turns into the dashboard's Today page. A tray icon (a green square on a dark tile)
   appears; it may be hidden behind the **^** arrow on the taskbar.
   - **If the page says "Gleaner Dispatch is not running"** with "The backend stopped while
     starting": read the log on that page. A line with `Port 8080 was already in use` means
     something else took the port at the last moment: click **Try again**. A line naming a
     missing class or module (`NoClassDefFoundError`, `java.lang.module`) means the trimmed Java
     runtime lacks a module: send me that line.
   - **If the window stays blank or white**, WebView2 is missing or broken: install the
     "Evergreen Bootstrapper" from Microsoft's WebView2 page and start the app again.
4. **Your files.** In the tray menu, click **Open config folder**. Explorer opens
   `C:\Users\<you>\AppData\Roaming\Gleaner Dispatch\config` with `plans.yaml` and
   `routes.yaml` in it. This is the app's own home, separate from your clone of the repository.
   To use your clone's config instead, set `GLEANER_HOME` to the clone's folder (see "Where
   things are") and restart the app.
5. **With your service running.** If you installed `service\windows\gleaner-service.cmd` and it
   is running, the app does not start a second backend: the tray's first line says "Attached to
   the copy on port 8080 (started elsewhere)", and the window shows that copy. Quit leaves it
   running.
6. **Tray.** Right-click the tray icon. The first line says "Running on port 8080". Click **Pause
   all**: within a second the dashboard's top bar shows paused, and the tray item now says
   **Resume dispatch**. Click it again to resume. **Open log folder** shows `backend.log` and
   `desktop.log`.
7. **Close the window** with its X. The window goes away, the tray icon stays, and a Windows
   notification says "Gleaner Dispatch is still running" (only the first time ever; the app
   remembers it in `desktop-state.json`). Click the tray
   icon to bring the window back.
8. **A notification.** Open the dashboard's Today page in your browser at
   `http://127.0.0.1:8080` (not in the app) and pause dispatch there. Within about 15 seconds a
   notification says "Dispatch paused (from the dashboard)". Click it: the app's window comes
   forward on Today. Resume in the browser; another notification says so. Pausing from the
   tray gives no notification, on purpose. If nothing appears, check that Windows' Focus assist
   / Do not disturb is off and that notifications for "Gleaner Dispatch" are allowed in
   Settings → System → Notifications, then look in `desktop.log` for a line
   `notification: Dispatch paused` (the app decided to show it) followed, if it failed, by
   `could not show a notification: …`.
9. **Start at sign-in.** At the first start a notification says the app will start when you sign
   in, and **Start at sign-in** in the tray is ticked. Task Manager → Startup apps lists "Gleaner Dispatch" as Enabled. Sign out and in again: no window opens, the tray
   icon appears, and the tray's first line says it is running. Untick it if you do not want it.
10. **Start it again** from the Start menu while it runs: no second copy starts, the existing
   window comes forward.
11. **Quit** from the tray. The tray icon goes away. In Task Manager (Details tab), no
   `java.exe` from `...\Gleaner Dispatch\runtime` and no `gleaner-dispatch.exe` is left. If a
   `java.exe` stays, note its command line and send it to me.
12. **Uninstall** from Settings → Apps → Gleaner Dispatch. `%APPDATA%\Gleaner Dispatch` (your
    config and data) stays; delete it by hand if you want everything gone.

## What is not done, and what was checked how

"Run in CI" means a GitHub Actions runner ran it; "run by me under xvfb" means it was run in a
Linux cloud sandbox with a virtual screen; "built but never run" means exactly that.

| What | Windows | Linux | macOS |
| --- | --- | --- | --- |
| Backend starts on the trimmed runtime (`checkDesktopRuntime`) | run in CI | run in CI, and by me | run in CI |
| Starting and stopping processes, crash clean-up with fake programs (`backend_process`) | run in CI | run in CI, and by me | run in CI |
| The app starts its backend, attaches, avoids a taken port, `--quit` leaves nothing (`app_end_to_end`) | run in CI (after `--quit` only the backend's own process is looked for, by its id; the search for other leftovers is Linux and macOS only) | run in CI, and by me under xvfb | run in CI |
| A killed app's frozen backend and its agent are ended, with fake programs (`backend_process`: `when_the_app_is_killed_a_frozen_backend_…`) | run on one Windows computer (the job object) | written, not yet run anywhere: its first run is CI's (the watchdog) | written, not yet run anywhere: its first run is CI's (the watchdog) |
| A second backend on a data folder in use refuses to start (`DataDirectoryLockTest`, two real processes) | run on one Windows computer | not yet run: its first run is CI's | not run (the backend's tests run on Linux in CI) |
| The installer installs, and the installed app passes `app_end_to_end` (Installers workflow) | run in CI (NSIS, per-user) | run in CI (.deb all tests; AppImage the start-and-quit test) | run in CI (.dmg copied out) |
| The window shows the dashboard | not looked at | looked at by me under xvfb (a screenshot) | not looked at |
| The tray and its menu | built but never run (no tray on the runners) | built, never seen (no tray under xvfb) | built but never run |
| Notifications decided from the event log, shown once across restarts (`tells_about_a_pause_made_elsewhere_once`; checks the decision in `desktop.log`) | run in CI | run in CI, and by me under xvfb | run in CI |
| A notification actually appears, and a click opens the right page | built but never run | never seen (no notification service under xvfb; the app logs that it could not show it) | built but never run |
| The tray hint notification | built but never run | built but never run | built but never run |
| Start at sign-in: the entry is written and removed, path with spaces and accents (`sign_in` test) | run in CI | run in CI, and by me | run in CI |
| Start at sign-in: on by default, when and when not (`sign_in` unit tests; the first start of an installed app has not been tried) | run on one Windows computer; next in CI | not yet run: its first run is CI's | not yet run: its first run is CI's |
| Start at sign-in: the app really starts at sign-in, hidden | never tried | never tried | never tried |
| Updates: the shipped config is on and read by the plugin; when to check, whether to ask, what to say (`updates`, `questions`, `settings` tests) | run on one Windows computer; next in CI | not yet run: its first run is CI's | not yet run: its first run is CI's |
| Updates: `latest.json` written from a release's files (`scripts/release.test.mjs`, made-up files) | run on one Windows computer (Node) | first run in the Release workflow | first run in the Release workflow |
| Updates: update files built, a real check, download, signature check, install, restart; the question and tray items in a real window | never run (needs two releases with update files) | never run | never run |
| Release: `scripts/release.mjs`, and the Release workflow's draft, `latest.json` and publish jobs | never run (no release made yet) | never run | never run |
| Quit with a run in progress (the question) | built but never run | built but never run | built but never run |
| Killing the real app with a real backend | not tried | not tried (only with fakes) | not tried |
