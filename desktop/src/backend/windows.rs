//! Windows: the backend and everything it starts live in a job object of their own.

use std::io;
use std::mem::{size_of, zeroed};
use std::os::windows::io::AsRawHandle;
use std::os::windows::process::CommandExt;
use std::process::{Child, Command};
use std::time::Duration;

use windows_sys::Win32::Foundation::{CloseHandle, HANDLE, INVALID_HANDLE_VALUE};
use windows_sys::Win32::System::Diagnostics::ToolHelp::{
    CreateToolhelp32Snapshot, Thread32First, Thread32Next, TH32CS_SNAPTHREAD, THREADENTRY32,
};
use windows_sys::Win32::System::JobObjects::{
    AssignProcessToJobObject, CreateJobObjectW, JobObjectExtendedLimitInformation,
    SetInformationJobObject, TerminateJobObject, JOBOBJECT_EXTENDED_LIMIT_INFORMATION,
    JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE,
};
use windows_sys::Win32::System::Threading::{
    OpenThread, ResumeThread, TerminateProcess, CREATE_NO_WINDOW, CREATE_SUSPENDED,
    THREAD_SUSPEND_RESUME,
};

/// The job that holds the backend and everything it starts. Closing it kills all of them.
pub struct Group {
    job: HANDLE,
}

// The handle is only a number the system gives out; it may be used from any thread.
unsafe impl Send for Group {}
unsafe impl Sync for Group {}

impl Drop for Group {
    fn drop(&mut self) {
        // SAFETY: the handle came from CreateJobObjectW and is closed exactly once. Because of
        // JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE, this ends whatever is still in the job.
        unsafe {
            CloseHandle(self.job);
        }
    }
}

/// Starts the backend in a job of its own. `_orphan_grace` is not needed here: when the app is
/// gone the job ends everything at once.
///
/// One gap is left open on purpose. The backend is created suspended and put in the job by a
/// second call; if the app is killed between the two calls (a few machine instructions), the
/// backend is in no job and stays behind, suspended: it runs no code, starts nothing and holds
/// no port, but it is there until someone ends it. Closing the gap needs the job to be named
/// when the process is created (`PROC_THREAD_ATTRIBUTE_JOB_LIST`), which Rust's `Command`
/// cannot do; it would mean creating the process and its three pipes by hand. The other way,
/// putting the app itself in a kill-on-close job that its children inherit, would also end
/// what the app starts on the owner's behalf when the app quits: a browser opened from a link,
/// or the installer of an update.
pub fn spawn(command: &mut Command, _orphan_grace: Duration) -> io::Result<(Child, Group)> {
    let group = new_job()?;
    // Suspended, so it cannot start anything before it is in the job. No console window.
    command.creation_flags(CREATE_NO_WINDOW | CREATE_SUSPENDED);
    let mut child = command.spawn()?;
    // SAFETY: both handles are valid; the child's handle stays open as long as `child` lives.
    let assigned = unsafe { AssignProcessToJobObject(group.job, child.as_raw_handle() as HANDLE) };
    if assigned == 0 {
        let error = io::Error::last_os_error();
        // SAFETY: our own suspended child.
        unsafe {
            TerminateProcess(child.as_raw_handle() as HANDLE, 1);
        }
        let _ = child.wait();
        return Err(io::Error::other(format!(
            "could not put the backend in a job object: {error}"
        )));
    }
    if let Err(error) = resume(child.id()) {
        // SAFETY: closing the job below kills the child; TerminateJobObject makes it immediate.
        unsafe {
            TerminateJobObject(group.job, 1);
        }
        let _ = child.wait();
        return Err(error);
    }
    Ok((child, group))
}

fn new_job() -> io::Result<Group> {
    // SAFETY: plain calls; the structure is zeroed and then the one flag is set.
    unsafe {
        let job = CreateJobObjectW(std::ptr::null(), std::ptr::null());
        if job.is_null() {
            return Err(io::Error::last_os_error());
        }
        let group = Group { job };
        let mut limits: JOBOBJECT_EXTENDED_LIMIT_INFORMATION = zeroed();
        limits.BasicLimitInformation.LimitFlags = JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE;
        let ok = SetInformationJobObject(
            group.job,
            JobObjectExtendedLimitInformation,
            &limits as *const _ as *const core::ffi::c_void,
            size_of::<JOBOBJECT_EXTENDED_LIMIT_INFORMATION>() as u32,
        );
        if ok == 0 {
            return Err(io::Error::last_os_error());
        }
        Ok(group)
    }
}

/// Lets the threads of a process that was created suspended run. A new process has one.
fn resume(pid: u32) -> io::Result<()> {
    // SAFETY: the snapshot handle is closed below; THREADENTRY32 is sized before use.
    unsafe {
        let snapshot = CreateToolhelp32Snapshot(TH32CS_SNAPTHREAD, 0);
        if snapshot == INVALID_HANDLE_VALUE {
            return Err(io::Error::last_os_error());
        }
        let mut entry: THREADENTRY32 = zeroed();
        entry.dwSize = size_of::<THREADENTRY32>() as u32;
        let mut resumed = 0;
        let mut more = Thread32First(snapshot, &mut entry) != 0;
        while more {
            if entry.th32OwnerProcessID == pid {
                let thread = OpenThread(THREAD_SUSPEND_RESUME, 0, entry.th32ThreadID);
                if !thread.is_null() {
                    if ResumeThread(thread) != u32::MAX {
                        resumed += 1;
                    }
                    CloseHandle(thread);
                }
            }
            more = Thread32Next(snapshot, &mut entry) != 0;
        }
        CloseHandle(snapshot);
        if resumed == 0 {
            return Err(io::Error::other("could not let the backend's process run"));
        }
        Ok(())
    }
}

/// Whether the backend's own process has ended. On Windows its id cannot be reused while this
/// app holds its handle, so collecting the status here is harmless.
pub fn has_exited(child: &mut Child) -> bool {
    !matches!(child.try_wait(), Ok(None))
}

/// Windows cannot ask a program without a window to stop politely, and the gentle way (closing
/// standard input) has already been tried, so this ends the job at once.
pub fn terminate(_child: &mut Child, group: &Group) {
    kill_all(_child, group);
}

/// Ends every process in the job. The job holds only the backend and what it started.
pub fn kill_all(_child: &mut Child, group: &Group) {
    // SAFETY: the job handle is valid until the group is dropped.
    unsafe {
        TerminateJobObject(group.job, 1);
    }
}
