//! Starts and stops real processes through `backend::Backend`, the way the app starts the Java
//! backend, and checks that nothing is left behind.
//!
//! The fake backend is this same test program, started again with `FAKE_ROLE` set: there is
//! no Java and no shell script involved, and it runs the same on Windows, Linux and macOS.
//!
//! - `polite`: starts a child of its own (a stand-in for a coding agent), then waits for its
//!   standard input to close and, like the real backend, stops its child and exits.
//! - `stubborn`: starts a child, then ignores its standard input closing, so only force stops it:
//!   a stand-in for a backend that is frozen or stuck while shutting down.
//!   Both fakes ignore SIGTERM.
//! - `agent`: the stand-in agent; sleeps.
//! - `shell`: a stand-in for the desktop app itself: starts a `polite` or `stubborn` backend and
//!   waits, so a test can kill it the hard way and see what survives.

use std::fs;
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use gleaner_desktop::backend::{Backend, LaunchSpec, Stopped};
use gleaner_desktop::logfile::CappedLog;

fn main() {
    match std::env::var("FAKE_ROLE").ok().as_deref() {
        Some("polite") => fake_backend(true),
        Some("stubborn") => fake_backend(false),
        Some("agent") => loop {
            std::thread::sleep(Duration::from_secs(60));
        },
        Some("shell") => fake_shell(),
        _ => run_tests(),
    }
}

// ---- the fakes ------------------------------------------------------------------------------

// The stubborn fake never collects its agent on purpose: it is killed before it could.
#[allow(clippy::zombie_processes)]
fn fake_backend(polite: bool) {
    let report = PathBuf::from(std::env::var_os("FAKE_REPORT").expect("FAKE_REPORT"));
    // The polite fake leaves SIGTERM alone too, so the tests see the standard-input path
    // on its own. (The real backend also shuts down gracefully on SIGTERM.)
    ignore_sigterm();
    let mut agent = Command::new(std::env::current_exe().unwrap())
        .env("FAKE_ROLE", "agent")
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .spawn()
        .unwrap();
    // The folders it was given, for the_backend_is_given_its_three_folders.
    let given = ["GLEANER_HOME", "GLEANER_CONFIG_DIR", "GLEANER_DATA_DIR"]
        .map(|name| std::env::var(name).unwrap_or_default())
        .join("\n");
    write_atomically(&report.with_extension("env"), &given);
    write_atomically(&report, &format!("{} {}", std::process::id(), agent.id()));
    println!("fake backend ready: ação, café, 日本");
    std::io::stdout().flush().unwrap();
    // Like the real backend's StdinWatch: read until the app closes the pipe.
    let mut sink = Vec::new();
    let _ = std::io::stdin().read_to_end(&mut sink);
    if polite {
        // Like Runner.shutdown(): stop the agents, then end.
        let _ = agent.kill();
        let _ = agent.wait();
        println!("fake backend stopping");
        std::process::exit(0);
    }
    loop {
        std::thread::sleep(Duration::from_secs(60));
    }
}

fn fake_shell() {
    let folder = PathBuf::from(std::env::var_os("FAKE_FOLDER").expect("FAKE_FOLDER"));
    let role = std::env::var("FAKE_BACKEND_ROLE").expect("FAKE_BACKEND_ROLE");
    // Started from a thread that lives as long as this process, as the app does.
    let backend = start(&folder, &role);
    write_atomically(&folder.join("shell-started"), "yes");
    loop {
        std::thread::sleep(Duration::from_secs(60));
        let _ = &backend;
    }
}

#[cfg(unix)]
fn ignore_sigterm() {
    // SAFETY: setting a signal to "ignore" before any other thread exists.
    unsafe {
        libc::signal(libc::SIGTERM, libc::SIG_IGN);
    }
}

#[cfg(windows)]
fn ignore_sigterm() {}

fn write_atomically(path: &Path, text: &str) {
    let partial = path.with_extension("partial");
    fs::write(&partial, text).unwrap();
    fs::rename(&partial, path).unwrap();
}

// ---- helpers --------------------------------------------------------------------------------

fn start(folder: &Path, role: &str) -> Backend {
    let log = Arc::new(Mutex::new(
        CappedLog::open(&folder.join("logs").join("backend.log"), 1 << 20).unwrap(),
    ));
    let spec = LaunchSpec {
        java: std::env::current_exe().unwrap(),
        jar: folder.join("not a real jar.jar"),
        home: folder.to_owned(),
        config_dir: folder.join("config"),
        data_dir: folder.join("data"),
        port: 1,
        log: folder.join("logs").join("backend.log"),
        // Short, so the test of a killed app does not wait long for the watchdog.
        orphan_grace: Duration::from_secs(1),
        extra_env: vec![
            ("FAKE_ROLE".into(), role.into()),
            ("FAKE_REPORT".into(), folder.join("pids").into_os_string()),
        ],
    };
    Backend::start(&spec, log).unwrap()
}

/// The fake backend's and its agent's process ids, once it has written them.
fn pids(folder: &Path) -> (u32, u32) {
    let text = wait_for_file(&folder.join("pids"));
    let mut parts = text.split_whitespace().map(|p| p.parse::<u32>().unwrap());
    (parts.next().unwrap(), parts.next().unwrap())
}

fn wait_for_file(path: &Path) -> String {
    let deadline = Instant::now() + Duration::from_secs(30);
    loop {
        if let Ok(text) = fs::read_to_string(path) {
            return text;
        }
        assert!(
            Instant::now() < deadline,
            "{} never appeared",
            path.display()
        );
        std::thread::sleep(Duration::from_millis(50));
    }
}

fn wait_until_gone(pid: u32, what: &str) {
    let deadline = Instant::now() + Duration::from_secs(20);
    while alive(pid) {
        assert!(
            Instant::now() < deadline,
            "{what} (process {pid}) is still running"
        );
        std::thread::sleep(Duration::from_millis(100));
    }
}

#[cfg(target_os = "linux")]
fn alive(pid: u32) -> bool {
    // A zombie has ended; it only waits for its parent to collect it.
    match fs::read_to_string(format!("/proc/{pid}/stat")) {
        Ok(stat) => !stat
            .rsplit(')')
            .next()
            .unwrap_or("")
            .trim_start()
            .starts_with('Z'),
        Err(_) => false,
    }
}

#[cfg(all(unix, not(target_os = "linux")))]
fn alive(pid: u32) -> bool {
    // ps shows a zombie as state Z; anything else listed is alive.
    let out = Command::new("ps")
        .args(["-o", "stat=", "-p", &pid.to_string()])
        .output()
        .unwrap();
    let state = String::from_utf8_lossy(&out.stdout);
    let state = state.trim();
    !state.is_empty() && !state.starts_with('Z')
}

#[cfg(windows)]
fn alive(pid: u32) -> bool {
    use windows_sys::Win32::Foundation::{CloseHandle, STILL_ACTIVE};
    use windows_sys::Win32::System::Threading::{
        GetExitCodeProcess, OpenProcess, PROCESS_QUERY_LIMITED_INFORMATION,
    };
    // SAFETY: plain calls; the handle is closed.
    unsafe {
        let handle = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, 0, pid);
        if handle.is_null() {
            return false;
        }
        let mut code = 0u32;
        let ok = GetExitCodeProcess(handle, &mut code);
        CloseHandle(handle);
        ok != 0 && code == STILL_ACTIVE as u32
    }
}

fn kill_hard(child: &mut std::process::Child) {
    // SIGKILL on Unix, TerminateProcess on Windows: the app gets no chance to clean up.
    child.kill().unwrap();
    child.wait().unwrap();
}

// ---- the tests ------------------------------------------------------------------------------

fn a_polite_backend_stops_gently_and_takes_its_agent_along() {
    let tmp = tempfile::Builder::new()
        .prefix("Pasta com espaços e acentuação ")
        .tempdir()
        .unwrap();
    let mut backend = start(tmp.path(), "polite");
    let (pid, agent) = pids(tmp.path());
    assert_eq!(pid, backend.pid());
    assert!(alive(agent));

    assert_eq!(backend.stop(Duration::from_secs(20)), Stopped::Gently);

    wait_until_gone(pid, "the backend");
    wait_until_gone(agent, "its agent");
    let log = fs::read_to_string(tmp.path().join("logs").join("backend.log")).unwrap();
    assert!(
        log.contains("fake backend ready: ação, café, 日本"),
        "{log}"
    );
    assert!(log.contains("fake backend stopping"), "{log}");
    assert_eq!(backend.stop(Duration::from_secs(1)), Stopped::AlreadyGone);
}

fn a_stubborn_backend_is_stopped_by_force_with_everything_it_started() {
    let tmp = tempfile::tempdir().unwrap();
    let mut backend = start(tmp.path(), "stubborn");
    let (pid, agent) = pids(tmp.path());

    assert_eq!(backend.stop(Duration::from_secs(1)), Stopped::Forced);

    wait_until_gone(pid, "the backend");
    wait_until_gone(agent, "its agent");
}

fn a_backend_that_already_ended_is_reported_so() {
    let tmp = tempfile::tempdir().unwrap();
    let mut backend = start(tmp.path(), "polite");
    let (pid, agent) = pids(tmp.path());
    // End it from outside, as a crash would.
    kill_pid(pid);
    wait_until_gone(pid, "the backend");
    // On Windows a process can report its exit code a moment before it counts as ended.
    let deadline = Instant::now() + Duration::from_secs(10);
    while !backend.has_exited() {
        assert!(
            Instant::now() < deadline,
            "the backend never counted as ended"
        );
        std::thread::sleep(Duration::from_millis(50));
    }
    assert_eq!(backend.stop(Duration::from_secs(1)), Stopped::AlreadyGone);
    // Its agent was in the same group or job, so it went with the stop.
    wait_until_gone(agent, "its agent");
}

#[cfg(unix)]
fn kill_pid(pid: u32) {
    // SAFETY: the pid is our own child's; its status has not been collected yet.
    unsafe {
        libc::kill(pid as libc::pid_t, libc::SIGKILL);
    }
}

#[cfg(windows)]
fn kill_pid(pid: u32) {
    use windows_sys::Win32::Foundation::CloseHandle;
    use windows_sys::Win32::System::Threading::{OpenProcess, TerminateProcess, PROCESS_TERMINATE};
    // SAFETY: plain calls on our own child; the handle is closed.
    unsafe {
        let handle = OpenProcess(PROCESS_TERMINATE, 0, pid);
        assert!(!handle.is_null());
        TerminateProcess(handle, 1);
        CloseHandle(handle);
    }
}

/// The app is killed without any chance to clean up, and the backend behaves: it sees its
/// standard input close and shuts down, taking its agent along. (On Windows the job has ended
/// both before it could.)
fn when_the_app_is_killed_the_backend_and_its_agent_end_too() {
    kill_the_app_with_a_backend("polite");
}

/// The app is killed while the backend is frozen: it does not react to its standard input
/// closing, nor to SIGTERM. Nobody is left to stop it but what the app set up beforehand: on
/// Windows the job, on Linux and macOS the watchdog, which kills the whole group once the time
/// to shut down politely is over.
fn when_the_app_is_killed_a_frozen_backend_and_its_agent_are_ended_by_force() {
    kill_the_app_with_a_backend("stubborn");
}

fn kill_the_app_with_a_backend(role: &str) {
    let tmp = tempfile::tempdir().unwrap();
    let mut shell = Command::new(std::env::current_exe().unwrap())
        .env("FAKE_ROLE", "shell")
        .env("FAKE_BACKEND_ROLE", role)
        .env("FAKE_FOLDER", tmp.path())
        .stdin(Stdio::null())
        .spawn()
        .unwrap();
    wait_for_file(&tmp.path().join("shell-started"));
    let (pid, agent) = pids(tmp.path());

    kill_hard(&mut shell);

    wait_until_gone(pid, "the backend");
    wait_until_gone(agent, "its agent");
}

/// The backend gets the folders it is told, as full paths, whatever the app's own environment
/// says: it runs in another folder than the app, so a relative path would mean another folder.
fn the_backend_is_given_its_three_folders() {
    let tmp = tempfile::tempdir().unwrap();
    let mut backend = start(tmp.path(), "polite");
    let (pid, _) = pids(tmp.path());
    let told = wait_for_file(&tmp.path().join("pids.env"));
    assert_eq!(
        told.lines().collect::<Vec<_>>(),
        vec![
            tmp.path().to_string_lossy().as_ref(),
            tmp.path().join("config").to_string_lossy().as_ref(),
            tmp.path().join("data").to_string_lossy().as_ref(),
        ]
    );
    backend.stop(Duration::from_secs(20));
    wait_until_gone(pid, "the backend");
}

fn run_tests() {
    let tests: &[(&str, fn())] = &[
        (
            "a_polite_backend_stops_gently_and_takes_its_agent_along",
            a_polite_backend_stops_gently_and_takes_its_agent_along,
        ),
        (
            "a_stubborn_backend_is_stopped_by_force_with_everything_it_started",
            a_stubborn_backend_is_stopped_by_force_with_everything_it_started,
        ),
        (
            "a_backend_that_already_ended_is_reported_so",
            a_backend_that_already_ended_is_reported_so,
        ),
        (
            "when_the_app_is_killed_the_backend_and_its_agent_end_too",
            when_the_app_is_killed_the_backend_and_its_agent_end_too,
        ),
        (
            "when_the_app_is_killed_a_frozen_backend_and_its_agent_are_ended_by_force",
            when_the_app_is_killed_a_frozen_backend_and_its_agent_are_ended_by_force,
        ),
        (
            "the_backend_is_given_its_three_folders",
            the_backend_is_given_its_three_folders,
        ),
    ];
    let filter = std::env::args().skip(1).find(|a| !a.starts_with('-'));
    let mut failed = 0;
    for (name, test) in tests {
        if filter.as_deref().is_some_and(|f| !name.contains(f)) {
            continue;
        }
        let started = Instant::now();
        match std::panic::catch_unwind(test) {
            Ok(()) => println!(
                "test {name} ... ok ({:.1}s)",
                started.elapsed().as_secs_f32()
            ),
            Err(_) => {
                println!("test {name} ... FAILED");
                failed += 1;
            }
        }
    }
    if failed > 0 {
        eprintln!("{failed} test(s) failed");
        std::process::exit(1);
    }
}
