//! Linux and macOS: the backend leads a process group of its own.

use std::io;
use std::os::unix::process::CommandExt;
use std::process::{Child, Command};

/// The backend's process group. Its id is the backend's process id.
pub struct Group {
    id: libc::pid_t,
}

pub fn spawn(command: &mut Command) -> io::Result<(Child, Group)> {
    // A new group, led by the backend, so the whole family can be signalled at once and nothing
    // outside it ever is.
    command.process_group(0);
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
    let child = command.spawn()?;
    let id = child.id() as libc::pid_t;
    Ok((child, Group { id }))
}

/// Whether the backend has ended, without collecting its exit status. As long as the status is
/// not collected, its process id, which is also the group's id, cannot be given to anyone else.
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
    // SAFETY: plain system call. The group id is our child's process id, which is still reserved
    // because its exit status has not been collected yet (see has_exited).
    unsafe {
        libc::killpg(group.id, signal);
    }
}
