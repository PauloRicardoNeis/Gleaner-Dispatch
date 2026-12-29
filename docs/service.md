# Keeping it running

Gleaner Dispatch only works while its Java process runs: every 15 minutes it reads usage,
forecasts and dispatches, and the dashboard is just a view onto that process. Started by hand
from a terminal, it stops when you close the terminal. This page sets it up to start when you
sign in to your computer and to run without a window, and shows how to stop and remove it again.

The scripts are in `service/`, one folder per system:

| System | What starts it | Files | Tested |
| --- | --- | --- | --- |
| Windows | A scheduled task "at log on", for your user only | `service/windows/` | Yes, except registering the task (see the end of this page) |
| Linux | A systemd user unit | `service/linux/gleaner-dispatch.service` | **No**: a template written from the systemd documentation |
| macOS | A launchd agent | `service/macos/com.gleanerdispatch.plist` | **No**: a template written from the launchd documentation |

If you use the desktop app ([desktop.md](desktop.md)), you do not need these scripts: the app
starts at sign-in itself, by default (tray → **Start at sign-in**). Use one or the other, not both:
to keep these scripts, untick it in the tray. If
both start anyway, whichever reaches the port first runs the backend. When it is the copy these
scripts started, the desktop app shows it ("Attached to the copy on port 8080 (started
elsewhere)" in the tray) and never stops it. When the app's own backend got there first, the
copy started by these scripts cannot use the port and ends; its log says `Port 8080 was already
in use`. Note that the two use different folders by default: these scripts use your clone's
`config/` and `data/`, the app its own home folder (set `GLEANER_HOME` to your clone to make the
app use the clone's too).

All three run the app as **you**, not as a system service: it needs your sign-ins to Claude Code
and Codex, which live in your home folder. None needs administrator rights. And all three start
it only once you have signed in: it does not run while the computer sits at the sign-in screen.

Build the app first (from `backend/`: `./gradlew build -PwithFrontend`, Windows:
`.\gradlew.bat build -PwithFrontend`). The scripts run what is in `backend/build/libs/`.

## Windows

`service\windows\gleaner-service.cmd` does everything. It runs `gleaner-service.ps1` next to it
with Windows PowerShell 5.1, which every Windows 10 and 11 has, without changing PowerShell's
execution policy.

```powershell
service\windows\gleaner-service.cmd install     # start at every sign-in, and start now
service\windows\gleaner-service.cmd status      # is it set up, is it running, where are the logs
service\windows\gleaner-service.cmd stop        # stop it (it starts again at the next sign-in)
service\windows\gleaner-service.cmd start       # start it again without signing out
service\windows\gleaner-service.cmd uninstall   # no longer start it at sign-in, and stop it
```

Run these from the repository's folder, in PowerShell or `cmd`. Add `-WhatIf` to `install`,
`uninstall` or `stop` to see what would be registered, removed or stopped, without changing
anything:

```
> service\windows\gleaner-service.cmd install -WhatIf
Scheduled task:  Gleaner Dispatch
When:            at sign-in of MYPC\you (no administrator rights, runs only while you are signed in)
Runs:            C:\Windows\System32\WindowsPowerShell\v1.0\powershell.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -WindowStyle Hidden -File "C:\...\service\windows\gleaner-service.ps1" start
In folder:       C:\...\Gleaner-Dispatch
App address:     http://127.0.0.1:8080/
Logs:            C:\...\Gleaner-Dispatch\data\logs\gleaner.log, C:\...\Gleaner-Dispatch\data\logs\service.log
What if: Performing the operation "Register the scheduled task" on target "Gleaner Dispatch".
```

### What `start` does

1. **Already running?** If a program already listens on the app's port, it does not start a
   second copy. When that program is this install's Gleaner Dispatch, that is fine and it says so;
   when it is a Gleaner Dispatch started from another folder, or another program altogether, it
   says which one and fails.
2. **Java.** It looks for a Java 21 or newer, in this order: `GLEANER_JAVA_HOME`, `JAVA_HOME`,
   every `java.exe` on the `PATH`, `%USERPROFILE%\.jdks` (where IntelliJ IDEA and Gradle put the
   JDKs they download), and the usual folders under `Program Files` (Eclipse Adoptium, Java,
   Microsoft, BellSoft, Zulu, Amazon Corretto, Semeru). An older Java on the way is skipped, so a
   Java 17 in `JAVA_HOME` for other work does no harm. With none at all it lists what it found and
   says where to get one. `service\windows\find-java.ps1` does this search; `gleaner.cmd` uses it
   too.
3. **The jar.** It takes the newest `gleaner-dispatch-*.jar` in `backend\build\libs\`. Without one
   it says how to build it.
4. **Start.** It runs the jar with `javaw.exe`, the Java that has no console window, from
   `backend\`. It hands the app the full paths of its config and data folders: the repository's
   `config\` and `data\`, or the ones `GLEANER_CONFIG_DIR` and `GLEANER_DATA_DIR` name (a relative
   one counts from `backend\`). `status` shows which folders those are.
5. **Wait.** It waits up to two minutes for `http://127.0.0.1:<port>/api/status` to answer and
   says so. If the app stops instead, it prints the error from the log, for example a mistake in
   `config\plans.yaml`.

The scheduled task runs exactly this `start` at sign-in, from a hidden PowerShell window. A
console window may flash for a moment as you sign in; that is PowerShell starting, not the app.
Since nobody sees that window, everything the script says (no Java 21, port taken, not built) is
also written, with the time, to `service.log` next to the app's log. When the last start failed,
`status` shows the end of that file.

### Stopping

`stop` finds the process that listens on the app's port and checks that it is **this install's**
Gleaner Dispatch: a Java running a jar from this folder's `backend\build\libs\` (started by
`start` or by `.\gleaner.cmd serve`). Only then does it end it, together with every program it
started. A Gleaner Dispatch started from another clone, or by hand with a relative path such as
`java -jar build\libs\...`, is named and left alone; add `-Force` to stop that one too. Another
program on the port is never stopped. `status` uses the same check and says when the Gleaner
Dispatch on the port is not this install's.

Ending the process takes every program it started with it. That includes an agent in the middle of a run:
the run is cut off, and the next time the app starts it marks that run as failed ("interrupted by
restart") and leaves the task for you to resume. A Java program without a window cannot be asked
politely to close on Windows, so this is the same as ending it in Task Manager. The database
copes with that.

`stop` does not touch the scheduled task: the app starts again when you next sign in. To stop
that too, `uninstall`. It removes the scheduled task first, whatever is on the port, then stops
this install's app the same way as `stop`, and reports both.

### Settings

The scripts read the same environment variables as the app: `GLEANER_PORT` (default 8080),
`GLEANER_CONFIG_DIR`, `GLEANER_DATA_DIR`. The scheduled task runs with your user environment
variables, so set them there, not in one terminal:

```powershell
[Environment]::SetEnvironmentVariable('GLEANER_PORT', '8091', 'User')
```

Any setting in `application.yaml` can be given the same way, in capitals with `_` for `.` and
`-`: `GLEANER_DISPATCH_MODE=live` sets `gleaner.dispatch.mode: live`. Stop and start the app
after changing one (and open a new terminal, which is the only way a terminal sees the change).

## Is it running?

- `service\windows\gleaner-service.cmd status` (Windows), `systemctl --user status gleaner-dispatch`
  (Linux), `launchctl print gui/$(id -u)/com.gleanerdispatch` (macOS).
- `./gleaner status` (Windows: `.\gleaner.cmd status`) asks the app itself and shows its last tick.
- http://localhost:8080/ in a browser.

## Where the log is

| System | Log |
| --- | --- |
| Windows | `data\logs\gleaner.log` (in the data folder). A new file is started each day and at 10 MB; old ones are compressed (`gleaner.log.<date>.<n>.gz`) and kept for 7 days. Next to it, `service.log`: what `start`, `stop`, `install` and `uninstall` said, with the time. |
| Linux | The journal: `journalctl --user -u gleaner-dispatch -f` |
| macOS | `data/logs/gleaner.log`, as set in the plist. It grows without limit; empty it now and then. |

Agent runs have their own transcripts in `data/transcripts/`, as before; the log is the app's own
account of ticks, readings and errors.

## When the computer sleeps

The app sleeps with the computer. While it sleeps it takes **no readings and starts nothing**, and
a running agent is frozen along with it. When the computer wakes up:

- The next tick comes within one tick interval (15 minutes). After a sleep of more than two ticks
  (30 minutes), the forecast counts the last reading as stale and nothing is spendable until a
  fresh one is in, so the app never spends on a guess made before the computer went to sleep.
- The readings it missed are simply missing. A window that reset during the sleep is noticed at
  the first reading afterwards. Usage you had on another device in the meantime shows up in that
  reading; only the shape of the curve in between is lost, which makes the learned burn rate a
  little less sure.
- An agent that was frozen mid-run continues if its connection survived, and otherwise fails like
  any other failed run.

A desktop that never sleeps does not have these gaps. On a laptop, the quota left over at night
is only spent if it is awake and plugged in; the scheduled task on Windows is set to start and
keep running on battery too.

## Updating to a new build

The running app holds its jar open (on Windows it cannot even be overwritten), so stop it first:

```powershell
service\windows\gleaner-service.cmd stop
git pull
cd backend; .\gradlew.bat build -PwithFrontend; cd ..
service\windows\gleaner-service.cmd start
```

On Linux: `systemctl --user stop gleaner-dispatch`, build, `systemctl --user start gleaner-dispatch`.
On macOS: `launchctl bootout gui/$(id -u)/com.gleanerdispatch`, build, then the `bootstrap`
command from the install steps again.

The scheduled task, unit or agent points at the scripts and the folder, not at one jar, so there
is nothing to reinstall when the version number in the jar's name changes. Reinstall only when
you move the repository to another folder.

## Linux (untested)

Nobody has tried this yet. It is written from the systemd documentation; please report what you
had to change.

1. Edit `service/linux/gleaner-dispatch.service`: replace `/path/to/Gleaner-Dispatch` with the
   folder of your clone, and add the folders of `claude`, `codex`, `git` and `gh` to the `PATH`
   line (a user service does not read your shell profile). If your Java 21 is not the one on that
   `PATH`, uncomment `GLEANER_JAVA_HOME`.
2. Install and start it:

   ```bash
   mkdir -p ~/.config/systemd/user
   cp service/linux/gleaner-dispatch.service ~/.config/systemd/user/
   systemctl --user daemon-reload
   systemctl --user enable --now gleaner-dispatch
   ```

3. To remove it:

   ```bash
   systemctl --user disable --now gleaner-dispatch
   rm ~/.config/systemd/user/gleaner-dispatch.service
   systemctl --user daemon-reload
   ```

It runs `./gleaner serve`, which finds a Java 21 (`GLEANER_JAVA_HOME`, `JAVA_HOME`, the `PATH`) and
starts the app from `backend/`. systemd starts it again 30 seconds after a crash, but not after
`systemctl --user stop`. Stopping ends every process it started, agents included.

By default your user services stop when you sign out of your last session. To keep the app
running while you are signed out (on a home server, say), run `loginctl enable-linger` once.

## macOS (untested)

Nobody has tried this yet. It is written from the launchd documentation; please report what you
had to change.

1. Edit `service/macos/com.gleanerdispatch.plist`: replace `/path/to/Gleaner-Dispatch` (three
   times) with the folder of your clone, and add the folders of `claude`, `codex`, `git` and `gh`
   to the `PATH` entry (launchd gives programs a bare `PATH`).
2. Install and start it:

   ```bash
   mkdir -p data/logs
   cp service/macos/com.gleanerdispatch.plist ~/Library/LaunchAgents/
   launchctl bootstrap gui/$(id -u) ~/Library/LaunchAgents/com.gleanerdispatch.plist
   ```

3. To stop it until the next sign-in: `launchctl bootout gui/$(id -u)/com.gleanerdispatch`.
   (`launchctl kill` is not enough: launchd starts it again, as it would after a crash.)
4. To remove it: the `bootout` command above, then
   `rm ~/Library/LaunchAgents/com.gleanerdispatch.plist`.

`./gleaner serve` finds a Java 21 the same way as on Linux, and on macOS also asks
`/usr/libexec/java_home`. On macOS the Claude sign-in is in the Keychain; the first reading may
make macOS ask whether the app may use it.

## What was tested

On Windows 11 with PowerShell 5.1, against a throw-away config and data folder on a spare port:
`start` (finds the Java 21 in `%USERPROFILE%\.jdks` past a Java 17 in `JAVA_HOME`, starts hidden,
answers on `/api/status`), a second `start` (refused), `status`, `stop` (process gone, port free),
`stop` when nothing runs, `start` and `stop` with the port taken by another program (both refuse),
`start` with a broken `plans.yaml` (prints the error), `start` with no Java 21 (written to
`service.log`, shown by `status`), a Java whose folder has no `release` file (found by asking it),
an app started with `.\gleaner.cmd serve` (recognised as this install's and stopped),
`install -WhatIf` and `uninstall -WhatIf`. With a Gleaner Dispatch from another folder running on
port 8080: `status` says it is not this install's, `start` refuses, `stop -WhatIf` and
`uninstall -WhatIf` leave it alone, and only `stop -Force -WhatIf` would stop it.

Not tested: actually registering and removing the scheduled task, and the app starting at a real
sign-in; stopping while an agent is running; the Linux and macOS templates.
