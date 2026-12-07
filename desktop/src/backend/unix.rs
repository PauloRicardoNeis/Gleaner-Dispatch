//! Linux and macOS: the backend runs in a process group of its own, led by a watchdog that
//! outlives the app.
//!
//! The group is what lets the app stop the backend together with everything it started. But
//! the app can only do that while it lives. If it is killed, the backend normally notices (its
//! standard input closes; on Linux the kernel also sends it SIGTERM) and shuts down by itself.
//! A backend that is frozen, or stuck while shutting down, notices nothing, and its agents
//! would run on with nobody left to stop them.
//!
//! So the group is led by a watchdog: a `/bin/sh` that waits on a pipe from the app. The app
//! never writes to the pipe; it only holds it open. When the app is gone, however that came
//! about, the system closes the pipe, and the watchdog gives the backend the time it is allowed
//! to shut down by itself, then asks the whole group to stop (SIGTERM), and five seconds later
//! kills what is left of it (SIGKILL), itself included. When the app stops the backend the
//! normal way, the watchdog goes with the rest of the group.
//!
//! The watchdog is a separate program rather than a thread or a forked copy of the app because
//! it has to survive the app, and a forked copy would keep the app's memory, windows and open
//! files alive with it. `/bin/sh`, `sleep` and `kill` are part of every Linux and macOS.

use std::io;
use std::os::unix::process::CommandExt;
use std::process::{Child, ChildStdin, Command, Stdio};
use std::time::Duration;

/// What the watchdog runs. `$1` is the number of seconds the backend gets to shut down by
/// itself once the app is gone. `kill ... 0` signals the watchdog's own process group, which
/// is the backend's. The watchdog ignores SIGTERM, so its own request to stop, and the app's
/// (see [`terminate`]), leave it running to finish the job.
const WATCHDOG: &str = "trap '' TERM
read -r line
sleep \"$1\"
kill -TERM 0
sleep 5
kill -KILL 0
";

/// The backend's process group. Its id is the process id of the watchdog that leads it.
pub struct Group {
    id: libc::pid_t,
    watchdog: Child,
    /// The pipe the watchdog waits on. Held open for as long as the group lives and never
    /// written to: it closes when the app ends, whatever way that happens.
    _alive: Option<ChildStdin>,
}

impl Group {
    fn new(orphan_grace: Duration) -> io::Result<Group> {
        let mut watchdog = Command::new("/bin/sh")
            .arg("-c")
            .arg(WATCHDOG)
            .arg("gleaner-dispatch-watchdog")
            .arg(orphan_grace.as_secs().max(1).to_string())
            .current_dir("/")
            .stdin(Stdio::piped())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            // A new group, led by the watchdog, so the whole family can be signalled at once
            // and nothing outside it ever is.
            .process_group(0)
            .spawn()
            .map_err(|e| {
                io::Error::other(format!(
                    "could not start the watchdog that ends the backend if the app dies (/bin/sh): {e}"
                ))
            })?;
        let alive = watchdog.stdin.take();
        Ok(Group {
            id: watchdog.id() as libc::pid_t,
            watchdog,
            _alive: alive,
        })
    }
}

impl Drop for Group {
    /// Ends whatever is left in the group, the watchdog included, and only then collects the
    /// watchdog's exit status, which frees the group's id for the system to use again.
    fn drop(&mut self) {
        signal(self, libc::SIGKILL);
        let _ = self.watchdog.wait();
    }
}

/// Starts the backend in a new group led by a watchdog (see the top of this file).
/// `orphan_grace` is how long the watchdog lets the backend shut down by itself once the app is
/// gone.
pub fn spawn(command: &mut Command, orphan_grace: Duration) -> io::Result<(Child, Group)> {
    let group = Group::new(orphan_grace)?;
    command.process_group(group.id);
    #[cfg(target_os = "linux")]
    {
        let parent = std::process::id();
        // SAFETY: only async-signal-safe calls (prctl, getppid) between fork and exec.
        unsafe {
            command.pre_exec(move || {
                // When the thread that started the backend ends (it lives as long as the app),
                // the kernel sends the backend SIGTERM: a crashed app does not leave it behind.
                if libc::prctl(
                    libc::PR_SET_PDEATHSIG,
                    libc::SIGTERM as libc::c_ulong,
                    0,
                    0,
                    0,
                ) != 0
                {
                    return Err(io::Error::last_os_error());
                }
                // The app may have died between fork and prctl; then nobody would send it.
                if libc::getppid() as u32 != parent {
                    return Err(io::Error::other(
                        "the app ended while the backend was starting",
                    ));
                }
                Ok(())
            });
        }
    }
    // If this fails, dropping the group ends the watchdog.
    let child = command.spawn()?;
    Ok((child, group))
}

/// Whether the backend has ended, without collecting its exit status, so the same question can
/// be asked again and the status is still there for the final `wait`.
pub fn has_exited(child: &mut Child) -> bool {
    let mut info: libc::siginfo_t = unsafe { std::mem::zeroed() };
    // SAFETY: waitid writes into `info`, which lives on this stack frame.
    let result = unsafe {
        libc::waitid(
            libc::P_PID,
            child.id() as libc::id_t,
            &mut info,
            libc::WEXITED | libc::WNOHANG | libc::WNOWAIT,
        )
    };
    if result != 0 {
        // ECHILD: already collected, so certainly ended.
        return true;
    }
    // si_pid is set by waitid; zero means "still running".
    #[cfg(target_os = "linux")]
    // SAFETY: reading a field waitid filled in.
    let pid = unsafe { info.si_pid() };
    #[cfg(not(target_os = "linux"))]
    let pid = info.si_pid;
    pid != 0
}

/// Asks the whole group to stop (SIGTERM).
pub fn terminate(_child: &mut Child, group: &Group) {
    signal(group, libc::SIGTERM);
}

/// Kills whatever is left in the group (SIGKILL).
pub fn kill_all(_child: &mut Child, group: &Group) {
    signal(group, libc::SIGKILL);
}

fn signal(group: &Group, signal: libc::c_int) {
    // SAFETY: plain system call. The group id is the watchdog's process id, which is still
    // reserved because its exit status has not been collected yet (see Group's drop).
    unsafe {
        libc::killpg(group.id, signal);
    }
}
