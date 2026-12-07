//! Starts the built app the way a person would, with the real bundled Java runtime and backend,
//! and checks what it does with the backend: start one, attach to one, avoid a port someone
//! else has, and leave nothing running after `--quit`.
//!
//! Needs `./gradlew desktopResources -PwithFrontend` (in backend/) and a display (CI uses xvfb on
//! Linux). Every run uses a throw-away home folder, a spare port and the usage collectors
//! switched off, so it never reads real usage or starts an agent.
//!
//!     cargo test --features end-to-end --test app_end_to_end

use std::io::{Read, Write};
use std::net::{Ipv4Addr, TcpListener, TcpStream};
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::time::{Duration, Instant};

/// The app to test: the one cargo built, or an installed one named by `GLEANER_E2E_APP` (the
/// installers workflow installs each installer and runs these tests against the result).
fn app() -> PathBuf {
    std::env::var_os("GLEANER_E2E_APP")
        .map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from(env!("CARGO_BIN_EXE_gleaner-dispatch")))
}

fn installed() -> bool {
    std::env::var_os("GLEANER_E2E_APP").is_some()
}

/// The runtime, jar and config: an installed app's resource folder (`GLEANER_E2E_RESOURCES`),
/// or the ones `./gradlew desktopResources` put in desktop/resources.
fn resources() -> PathBuf {
    std::env::var_os("GLEANER_E2E_RESOURCES")
        .map(PathBuf::from)
        .unwrap_or_else(|| Path::new(env!("CARGO_MANIFEST_DIR")).join("resources"))
}

fn free_port() -> u16 {
    TcpListener::bind((Ipv4Addr::LOCALHOST, 0))
        .unwrap()
        .local_addr()
        .unwrap()
        .port()
}

/// The environment every start of the app and backend gets: a throw-away home, collectors off.
fn app_command(home: &Path, port: u16) -> Command {
    let mut command = Command::new(app());
    if !installed() {
        // An installed app must find its own resources; a freshly built one is shown them.
        command.env("GLEANER_DESKTOP_RESOURCES", resources());
    }
    command
        .env("GLEANER_HOME", home)
        .env("GLEANER_PORT", port.to_string())
        .env("GLEANER_COLLECTORS_CLAUDE_ENABLED", "false")
        .env("GLEANER_COLLECTORS_CODEX_ENABLED", "false")
        .env("GLEANER_COLLECTORS_GEMINI_ENABLED", "false")
        .env("GLEANER_DISPATCH_MODE", "dry-run")
        .env_remove("JAVA_TOOL_OPTIONS")
        .env_remove("_JAVA_OPTIONS")
        .stdin(Stdio::null());
    command
}

/// GET a path on 127.0.0.1 with a bare HTTP/1.0 request (no proxy can get in the way).
fn get(port: u16, path: &str) -> Option<String> {
    let mut stream =
        TcpStream::connect_timeout(&(Ipv4Addr::LOCALHOST, port).into(), Duration::from_secs(2))
            .ok()?;
    stream.set_read_timeout(Some(Duration::from_secs(5))).ok()?;
    write!(stream, "GET {path} HTTP/1.0\r\nHost: 127.0.0.1\r\n\r\n").ok()?;
    let mut answer = String::new();
    stream.read_to_string(&mut answer).ok()?;
    let (head, body) = answer.split_once("\r\n\r\n")?;
    head.starts_with("HTTP/1.1 200").then(|| body.to_string())
}

/// POSTs an empty JSON object, saying which kind of client asks (`X-Gleaner-Client`).
fn post(port: u16, path: &str, client: &str) -> bool {
    let Ok(mut stream) =
        TcpStream::connect_timeout(&(Ipv4Addr::LOCALHOST, port).into(), Duration::from_secs(2))
    else {
        return false;
    };
    let _ = stream.set_read_timeout(Some(Duration::from_secs(10)));
    let sent = write!(
        stream,
        "POST {path} HTTP/1.0\r\nHost: 127.0.0.1\r\nX-Gleaner-Client: {client}\r\n\
         Content-Type: application/json\r\nContent-Length: 2\r\n\r\n{{}}"
    );
    let mut answer = String::new();
    sent.is_ok() && stream.read_to_string(&mut answer).is_ok() && answer.starts_with("HTTP/1.1 200")
}

/// A program a test started. Killed when the test ends, also when it fails, so a failed test
/// does not leave a copy of the app behind for the next one to hand its start to.
struct Started(Child);

impl Drop for Started {
    fn drop(&mut self) {
        if let Ok(None) = self.0.try_wait() {
            let _ = self.0.kill();
            let _ = self.0.wait();
        }
    }
}

/// What the app and the backend wrote, for a failure message.
fn logs(home: &Path) -> String {
    let backend = std::fs::read_to_string(home.join("data").join("logs").join("backend.log"))
        .unwrap_or_default();
    let tail: Vec<&str> = backend.lines().rev().take(40).collect();
    let tail: Vec<&str> = tail.into_iter().rev().collect();
    format!(
        "--- desktop.log:\n{}\n--- end of backend.log:\n{}",
        desktop_log(home),
        tail.join("\n")
    )
}

/// The backend's process id, once a Gleaner Dispatch answers on the port.
fn wait_for_gleaner(home: &Path, port: u16, limit: Duration) -> u32 {
    let deadline = Instant::now() + limit;
    loop {
        if let Some(body) = get(port, "/api/status") {
            let status: serde_json::Value = serde_json::from_str(&body).expect("JSON");
            assert_eq!(status["app"], "gleaner-dispatch", "{body}");
            return status["pid"].as_u64().unwrap() as u32;
        }
        assert!(
            Instant::now() < deadline,
            "nothing answered on port {port} within {limit:?}\n{}",
            logs(home)
        );
        std::thread::sleep(Duration::from_millis(500));
    }
}

fn quit(home: &Path, port: u16, app: &mut Child) {
    let status = app_command(home, port).arg("--quit").status().unwrap();
    assert!(status.success(), "--quit ended with {status}");
    let deadline = Instant::now() + Duration::from_secs(90);
    while app.try_wait().unwrap().is_none() {
        assert!(
            Instant::now() < deadline,
            "the app did not quit after --quit"
        );
        std::thread::sleep(Duration::from_millis(200));
    }
}

fn wait_until_gone(pid: u32, what: &str) {
    let deadline = Instant::now() + Duration::from_secs(30);
    while alive(pid) {
        assert!(
            Instant::now() < deadline,
            "{what} (process {pid}) is still running"
        );
        std::thread::sleep(Duration::from_millis(200));
    }
}

#[cfg(target_os = "linux")]
fn alive(pid: u32) -> bool {
    match std::fs::read_to_string(format!("/proc/{pid}/stat")) {
        Ok(stat) => !stat
            .rsplit(')')
            .next()
            .unwrap_or("")
            .trim_start()
            .starts_with('Z'),
        Err(_) => false,
    }
}

#[cfg(target_os = "macos")]
fn alive(pid: u32) -> bool {
    let out = Command::new("ps")
        .args(["-o", "stat=", "-p", &pid.to_string()])
        .output()
        .unwrap();
    let state = String::from_utf8_lossy(&out.stdout).trim().to_string();
    !state.is_empty() && !state.starts_with('Z')
}

#[cfg(windows)]
fn alive(pid: u32) -> bool {
    let out = Command::new("tasklist")
        .args(["/FI", &format!("PID eq {pid}"), "/NH", "/FO", "CSV"])
        .output()
        .unwrap();
    String::from_utf8_lossy(&out.stdout).contains(&format!("\"{pid}\""))
}

/// A pause made from the command line becomes one notification, and a pause from this app
/// none; after a restart of the app, nothing is told twice.
fn tells_about_a_pause_made_elsewhere_once() {
    let home = home_folder("notify");
    let port = free_port();
    let mut app = Started(app_command(home.path(), port).spawn().unwrap());
    let backend = wait_for_gleaner(home.path(), port, Duration::from_secs(180));
    wait_for_log(home.path(), "following the event log");

    assert!(post(port, "/api/dispatch/pause", "desktop"));
    assert!(post(port, "/api/dispatch/resume", "desktop"));
    assert!(post(port, "/api/dispatch/pause", "cli"));
    wait_for_log(home.path(), "notification: Dispatch paused");
    assert!(post(port, "/api/dispatch/resume", "dashboard"));
    wait_for_log(home.path(), "notification: Dispatch resumed");
    quit(home.path(), port, &mut app.0);
    wait_until_gone(backend, "the backend");

    let mut app = Started(app_command(home.path(), port).spawn().unwrap());
    let backend = wait_for_gleaner(home.path(), port, Duration::from_secs(180));
    // The second start's first read of the event log, plus one more.
    let deadline = Instant::now() + Duration::from_secs(60);
    while desktop_log(home.path())
        .matches("following the event log")
        .count()
        < 2
    {
        assert!(Instant::now() < deadline, "{}", desktop_log(home.path()));
        std::thread::sleep(Duration::from_millis(300));
    }
    std::thread::sleep(Duration::from_secs(20));
    let log = desktop_log(home.path());
    assert_eq!(
        log.matches("notification: Dispatch paused").count(),
        1,
        "{log}"
    );
    assert_eq!(
        log.matches("notification: Dispatch resumed").count(),
        1,
        "{log}"
    );
    quit(home.path(), port, &mut app.0);
    wait_until_gone(backend, "the backend");
    assert_eq!(leftovers(home.path()), Vec::<String>::new());
}

/// Every process whose command line mentions the throw-away home (Linux and macOS: ps; Windows:
/// the backend's command line does not contain the home, so this checks the pid only).
fn leftovers(home: &Path) -> Vec<String> {
    if cfg!(windows) {
        return Vec::new();
    }
    let out = Command::new("ps")
        .args(["-eo", "pid=,args="])
        .output()
        .unwrap();
    let marker = home.file_name().unwrap().to_string_lossy().to_string();
    String::from_utf8_lossy(&out.stdout)
        .lines()
        .filter(|line| line.contains(&marker) && !line.contains(" ps "))
        .map(str::to_owned)
        .collect()
}

fn desktop_log(home: &Path) -> String {
    std::fs::read_to_string(home.join("data").join("logs").join("desktop.log")).unwrap_or_default()
}

fn wait_for_log(home: &Path, needle: &str) {
    let deadline = Instant::now() + Duration::from_secs(60);
    while !desktop_log(home).contains(needle) {
        assert!(
            Instant::now() < deadline,
            "the app's log never said {needle:?}:\n{}",
            desktop_log(home)
        );
        std::thread::sleep(Duration::from_millis(300));
    }
}

fn home_folder(name: &str) -> tempfile::TempDir {
    tempfile::Builder::new()
        .prefix(&format!("gleaner e2e {name} ação "))
        .tempdir()
        .unwrap()
}

// ---- the tests ------------------------------------------------------------------------------

/// First start: the app copies the default config, starts the backend on the bundled runtime,
/// and --quit stops the backend; nothing is left.
fn starts_its_own_backend_and_quit_leaves_nothing() {
    let home = home_folder("start");
    let port = free_port();
    let mut app = Started(app_command(home.path(), port).spawn().unwrap());

    let backend = wait_for_gleaner(home.path(), port, Duration::from_secs(180));
    assert!(
        home.path().join("config").join("plans.yaml").is_file(),
        "the default config was not copied"
    );
    wait_for_log(home.path(), &format!("backend: Running {{ port: {port} }}"));

    quit(home.path(), port, &mut app.0);

    wait_until_gone(backend, "the backend");
    assert!(
        get(port, "/api/status").is_none(),
        "something still answers on port {port}"
    );
    assert_eq!(leftovers(home.path()), Vec::<String>::new());
    let log =
        std::fs::read_to_string(home.path().join("data").join("logs").join("backend.log")).unwrap();
    assert!(log.contains("Started GleanerDispatchApplication"), "{log}");
}

/// A Gleaner Dispatch started by hand already answers on the port: the app shows it instead of
/// starting a second one, and --quit leaves it running.
fn attaches_to_a_backend_started_by_hand_and_never_stops_it() {
    let home = home_folder("attach");
    let port = free_port();
    let java = resources()
        .join("runtime")
        .join("bin")
        .join(if cfg!(windows) { "java.exe" } else { "java" });
    std::fs::create_dir_all(home.path().join("config")).unwrap();
    copy_dir(&resources().join("config"), &home.path().join("config"));
    let mut by_hand = Started(
        Command::new(java)
            .arg("-jar")
            .arg(resources().join("backend").join("gleaner-dispatch.jar"))
            .current_dir(home.path())
            .env("GLEANER_HOME", home.path())
            .env("GLEANER_PORT", port.to_string())
            .env("GLEANER_COLLECTORS_CLAUDE_ENABLED", "false")
            .env("GLEANER_COLLECTORS_CODEX_ENABLED", "false")
            .env("GLEANER_COLLECTORS_GEMINI_ENABLED", "false")
            .env_remove("JAVA_TOOL_OPTIONS")
            .env_remove("_JAVA_OPTIONS")
            // The home's name has accents; see backend::utf8_locale_fix for why Linux needs this.
            .envs(gleaner_desktop::backend::utf8_locale_fix(|n| {
                std::env::var(n).ok()
            }))
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .spawn()
            .unwrap(),
    );
    let pid = wait_for_gleaner(home.path(), port, Duration::from_secs(180));
    assert_eq!(pid, by_hand.0.id());

    let mut app = Started(app_command(home.path(), port).spawn().unwrap());
    wait_for_log(home.path(), "backend: Attached");
    quit(home.path(), port, &mut app.0);

    assert!(alive(pid), "the app stopped a backend it did not start");
    assert_eq!(
        wait_for_gleaner(home.path(), port, Duration::from_secs(5)),
        pid
    );
    by_hand.0.kill().unwrap();
    by_hand.0.wait().unwrap();
}

/// Another program has the port: the app starts its backend on a free one instead.
fn picks_another_port_when_something_else_has_it() {
    let home = home_folder("other");
    let squatter = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
    let port = squatter.local_addr().unwrap().port();
    // Answer every connection with something that is not Gleaner Dispatch.
    std::thread::spawn(move || {
        for stream in squatter.incoming().flatten() {
            let mut stream = stream;
            let mut buffer = [0u8; 1024];
            let _ = stream.read(&mut buffer);
            let _ = stream.write_all(
                b"HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n",
            );
        }
    });
    let mut app = Started(app_command(home.path(), port).spawn().unwrap());
    let deadline = Instant::now() + Duration::from_secs(180);
    let chosen = loop {
        let log = desktop_log(home.path());
        if let Some(line) = log
            .lines()
            .find(|l| l.contains("backend: Running { port: "))
        {
            break line
                .rsplit("port: ")
                .next()
                .unwrap()
                .trim_end_matches(" }")
                .parse::<u16>()
                .unwrap();
        }
        assert!(
            Instant::now() < deadline,
            "the app never ran a backend:\n{log}"
        );
        std::thread::sleep(Duration::from_millis(300));
    };
    assert_ne!(chosen, port);
    let backend = wait_for_gleaner(home.path(), chosen, Duration::from_secs(10));

    quit(home.path(), port, &mut app.0);
    wait_until_gone(backend, "the backend");
    assert_eq!(leftovers(home.path()), Vec::<String>::new());
}

fn copy_dir(from: &Path, to: &Path) {
    for entry in std::fs::read_dir(from).unwrap() {
        let entry = entry.unwrap();
        let target = to.join(entry.file_name());
        if entry.file_type().unwrap().is_dir() {
            std::fs::create_dir_all(&target).unwrap();
            copy_dir(&entry.path(), &target);
        } else {
            std::fs::copy(entry.path(), target).unwrap();
        }
    }
}

fn main() {
    assert!(
        resources()
            .join("backend")
            .join("gleaner-dispatch.jar")
            .is_file(),
        "no bundled backend in {}: run ./gradlew desktopResources -PwithFrontend in backend/ first",
        resources().display()
    );
    println!("testing {}", app().display());
    let tests: &[(&str, fn())] = &[
        (
            "starts_its_own_backend_and_quit_leaves_nothing",
            starts_its_own_backend_and_quit_leaves_nothing,
        ),
        (
            "attaches_to_a_backend_started_by_hand_and_never_stops_it",
            attaches_to_a_backend_started_by_hand_and_never_stops_it,
        ),
        (
            "picks_another_port_when_something_else_has_it",
            picks_another_port_when_something_else_has_it,
        ),
        (
            "tells_about_a_pause_made_elsewhere_once",
            tells_about_a_pause_made_elsewhere_once,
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
