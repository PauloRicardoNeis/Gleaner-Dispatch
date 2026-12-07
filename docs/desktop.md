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
nothing is copied again, even if you delete an example.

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
| `data/logs/backend.log` | Everything the backend prints. Capped at 5 MB; the previous 5 MB are in `backend.log.1`. |
| `data/logs/desktop.log` | What the shell itself decided and what went wrong (1 MB, same rule). |
| `desktop-settings.json` | The shell's settings (see "Settings"). |
| `desktop-state.json` | What the shell remembers for itself. |

**`GLEANER_HOME`** set in your environment wins: the app then uses that folder instead, for
example your clone of the repository. `GLEANER_CONFIG_DIR` and `GLEANER_DATA_DIR` move one folder
each, as they do for the backend. `GLEANER_PORT` sets the port. Any other backend setting can be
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
| Open log folder | The folder with `backend.log` and `desktop.log` (for an attached copy, that copy's own log folder when it says where it is). |
| Open config folder | The folder with `plans.yaml` (same rule). |
| Quit Gleaner Dispatch | Stops the backend the app started, then ends the app. See "Quitting". |

## Quitting

Quit stops the backend the app started **together with everything it started**: agents, their
shells, their build tools. First gently (the backend is asked to shut down and stops its own
agents; it gets 25 seconds), then by force. If a run is in progress, the window opens and asks
first, because stopping the backend ends that run: it is marked failed ("interrupted") on the
next start, and its half-done work stays in its worktree.

A backend the app did not start (see the next section) is never stopped.

From a terminal, `gleaner-dispatch --quit` (Windows: `"Gleaner Dispatch.exe" --quit`, or the
installed program's path) asks the running app to quit exactly as the tray does, and ends.
`--hidden` starts the app in the tray without opening the window.

**If the app crashes or is killed** (Task Manager, `kill -9`, a power cut aside), the backend does
not keep running on its own:

- On Windows, the backend and everything it starts live in a job object that Windows closes,
  killing all of them, when the app's process ends for any reason.
- On Linux and macOS, the backend runs in a process group of its own, and the app holds a pipe to
  its standard input. When the app's process ends, the system closes the pipe, and the backend
  (started with `GLEANER_EXIT_WHEN_STDIN_CLOSES=true`) shuts down the normal way, stopping its
  agents first. On Linux the kernel also sends the backend SIGTERM when the app dies.
- What this cannot cover: a backend that is frozen (not reading its input) on Linux or macOS when
  the app is killed. It would stay until you stop it.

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
- **Another program has the port**: the app starts its own backend on a free port instead.
- **Nothing is there**: the app starts its own backend on that port.

If both start at the same moment (both at sign-in), the one that loses the port ends, and the app
then attaches to the other. Its home folder is then the other copy's, not the app's own.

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
│  ├─ backend/        the backend as a child process; process group (unix.rs) or job object (windows.rs)
│  ├─ home.rs         where the home is, and copying the default config on first start
│  ├─ port.rs         which port, and whether to start or attach
│  ├─ probe.rs        who is on a port: nobody, a Gleaner Dispatch (ours or not), something else
│  ├─ navigation.rs   what the window may show
│  ├─ status_page.rs  the page shown while there is no backend
│  ├─ tray.rs         the tray menu and its words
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

## Uninstalling

Uninstall the app the usual way for your system. Its home folder (config, database, logs) is left
behind on purpose, so a reinstall picks up where you were. Delete it by hand to remove everything
(the paths are in "Where things are").

## What is not done, and what was checked how

"Run in CI" means a GitHub Actions runner ran it; "run by me under xvfb" means it was run in a
Linux cloud sandbox with a virtual screen; "built but never run" means exactly that.

| What | Windows | Linux | macOS |
| --- | --- | --- | --- |
| Backend starts on the trimmed runtime (`checkDesktopRuntime`) | run in CI | run in CI, and by me | run in CI |
| Starting and stopping processes, crash clean-up with fake programs (`backend_process`) | run in CI | run in CI, and by me | run in CI |
| The app starts its backend, attaches, avoids a taken port, `--quit` leaves nothing (`app_end_to_end`) | run in CI | run in CI, and by me under xvfb | run in CI |
| The window shows the dashboard | not looked at | looked at by me under xvfb (a screenshot) | not looked at |
| The tray and its menu | built but never run (no tray on the runners) | built, never seen (no tray under xvfb) | built but never run |
| The tray hint notification | built but never run | built but never run | built but never run |
| Quit with a run in progress (the question) | built but never run | built but never run | built but never run |
| Killing the real app with a real backend | not tried | not tried (only with fakes) | not tried |
