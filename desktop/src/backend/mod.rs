//! The backend as a child process: starting it, sending its output to the log, and stopping it
//! together with everything it started.
//!
//! Everything the backend starts (coding agents, their shells and build tools) is held in one
//! container that belongs to this app alone, so stopping it can never reach a process that is
//! not ours:
//!
//! - On Linux and macOS, a process group of its own, led by a small watchdog process (see
//!   unix.rs). The group's id is the watchdog's process id, which stays reserved until this app
//!   collects the watchdog's exit status, and it does that only after the last signal to the
//!   group.
//! - On Windows, a job object. The backend is created suspended, put in the job, and only then
//!   let run, so nothing it starts can slip out. The job is set to kill everything in it when
//!   its last handle closes, and this app holds that handle: if the app crashes or is killed,
//!   Windows closes the handle and the backend goes with it.
//!
//! The app also keeps a pipe to the backend's standard input open, and starts the backend with
//! `GLEANER_EXIT_WHEN_STDIN_CLOSES=true`. When the app goes away for any reason the pipe closes
//! and the backend shuts down the normal way, stopping its agents first. On Linux the backend
//! is also asked to stop (SIGTERM) by the kernel when the app dies.
//!
//! A backend that is frozen notices neither. On Windows the job ends it anyway. On Linux and
//! macOS the watchdog does: it outlives the app, and once the app is gone it gives the backend
//! [`LaunchSpec::orphan_grace`] to shut down by itself and then ends the whole group by force.
//!
//! Stopping is gentle first: close the pipe, so the backend shuts down by itself, and wait. Then
//! by force: on Unix SIGTERM and then SIGKILL to the whole group, on Windows ending the job.

#[cfg(unix)]
mod unix;
#[cfg(unix)]
use unix as platform;
#[cfg(windows)]
mod windows;
#[cfg(windows)]
use self::windows as platform;

use std::ffi::OsString;
use std::io::{self, BufRead, BufReader, Read};
use std::path::PathBuf;
use std::process::{Child, ChildStdin, Command, Stdio};
use std::sync::{Arc, Mutex};
use std::thread::JoinHandle;
use std::time::{Duration, Instant};

use crate::logfile::CappedLog;

/// Everything needed to start the backend.
#[derive(Debug, Clone)]
pub struct LaunchSpec {
    /// The `java` program (on Windows `java.exe`) of the bundled runtime.
    pub java: PathBuf,
    /// The backend's jar.
    pub jar: PathBuf,
    /// Becomes `GLEANER_HOME`, and the backend's working folder. Like the two folders below it
    /// must be a full path: the backend reads a relative one against its working folder, which
    /// is not the folder the app was started in.
    pub home: PathBuf,
    /// Becomes `GLEANER_CONFIG_DIR`.
    pub config_dir: PathBuf,
    /// Becomes `GLEANER_DATA_DIR`.
    pub data_dir: PathBuf,
    /// Becomes `GLEANER_PORT`.
    pub port: u16,
    /// Where the backend's output goes.
    pub log: PathBuf,
    /// How long the backend gets to shut down by itself when the app is gone without having
    /// stopped it (it crashed or was killed), before everything it started is ended by force.
    /// Windows needs no time: the job ends all of it at once.
    pub orphan_grace: Duration,
    /// More environment variables for the backend (tests switch the usage collectors off this way).
    pub extra_env: Vec<(OsString, OsString)>,
}

/// How a stop went.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Stopped {
    /// It shut down by itself after its standard input was closed.
    Gently,
    /// It had to be ended by force.
    Forced,
    /// It had already ended before the stop.
    AlreadyGone,
}

/// A running backend that this app started.
pub struct Backend {
    child: Child,
    stdin: Option<ChildStdin>,
    group: platform::Group,
    output: Vec<JoinHandle<()>>,
    stopped: bool,
}

impl Backend {
    /// Starts the backend. Its output (standard output and error) is appended to the log.
    pub fn start(spec: &LaunchSpec, log: Arc<Mutex<CappedLog>>) -> io::Result<Backend> {
        let mut command = Command::new(&spec.java);
        command
            // The log is UTF-8 whatever the system's console code page is.
            .arg("-Dstdout.encoding=UTF-8")
            .arg("-Dstderr.encoding=UTF-8")
            .arg("-jar")
            .arg(&spec.jar)
            .current_dir(&spec.home)
            // All three, so the backend uses exactly the folders the app prepared, whatever
            // the app's own environment says about them.
            .env("GLEANER_HOME", &spec.home)
            .env("GLEANER_CONFIG_DIR", &spec.config_dir)
            .env("GLEANER_DATA_DIR", &spec.data_dir)
            .env("GLEANER_PORT", spec.port.to_string())
            .env("GLEANER_EXIT_WHEN_STDIN_CLOSES", "true")
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped());
        if let Some((name, value)) = utf8_locale_fix(|name| std::env::var(name).ok()) {
            command.env(name, value);
        }
        for (name, value) in &spec.extra_env {
            command.env(name, value);
        }
        let (mut child, group) = platform::spawn(&mut command, spec.orphan_grace)?;
        let stdin = child.stdin.take();
        let mut output = Vec::new();
        if let Some(out) = child.stdout.take() {
            output.push(copy_lines(out, log.clone(), "stdout"));
        }
        if let Some(err) = child.stderr.take() {
            output.push(copy_lines(err, log, "stderr"));
        }
        Ok(Backend {
            child,
            stdin,
            group,
            output,
            stopped: false,
        })
    }

    pub fn pid(&self) -> u32 {
        self.child.id()
    }

    /// True once the backend's own process has ended.
    pub fn has_exited(&mut self) -> bool {
        platform::has_exited(&mut self.child)
    }

    /// Stops the backend and everything it started: gently, waiting up to `grace`, then by force.
    /// Returns once nothing of it is left. Safe to call more than once.
    pub fn stop(&mut self, grace: Duration) -> Stopped {
        if self.stopped {
            return Stopped::AlreadyGone;
        }
        let result = if self.has_exited() {
            Stopped::AlreadyGone
        } else {
            // Closing standard input asks the backend to shut down by itself (see StdinWatch).
            self.stdin = None;
            if self.wait_for_exit(grace) {
                Stopped::Gently
            } else {
                platform::terminate(&mut self.child, &self.group);
                if !self.wait_for_exit(Duration::from_secs(5)) {
                    log::warn!("the backend did not end after a request to stop; killing it");
                }
                Stopped::Forced
            }
        };
        // Whatever the backend left behind in its group or job goes too. Only now is the
        // backend's exit status collected, which frees its process id.
        platform::kill_all(&mut self.child, &self.group);
        let _ = self.child.wait();
        for handle in self.output.drain(..) {
            let _ = handle.join();
        }
        self.stopped = true;
        result
    }

    fn wait_for_exit(&mut self, limit: Duration) -> bool {
        let deadline = Instant::now() + limit;
        loop {
            if self.has_exited() {
                return true;
            }
            if Instant::now() >= deadline {
                return false;
            }
            std::thread::sleep(Duration::from_millis(100));
        }
    }
}

impl Drop for Backend {
    /// Never leave a backend behind, even when the app ends without a proper stop.
    fn drop(&mut self) {
        if !self.stopped {
            self.stdin = None;
            platform::kill_all(&mut self.child, &self.group);
            let _ = self.child.wait();
        }
    }
}

/// On Linux, Java reads file names in the encoding of the locale. With no UTF-8 locale set (a
/// bare `LANG=C`, common in services and containers), a home folder such as "/home/joão" cannot
/// even be opened. In that case the backend gets `LC_CTYPE=C.UTF-8`, which changes only how
/// characters are read, not the language of messages or the format of dates.
pub fn utf8_locale_fix(
    var: impl Fn(&str) -> Option<String>,
) -> Option<(&'static str, &'static str)> {
    if !cfg!(target_os = "linux") {
        return None;
    }
    // The first of these that is set decides the character encoding.
    let effective = ["LC_ALL", "LC_CTYPE", "LANG"]
        .iter()
        .find_map(|name| var(name).filter(|v| !v.is_empty()));
    let utf8 = effective.is_some_and(|v| {
        let v = v.to_ascii_lowercase();
        v.contains("utf-8") || v.contains("utf8")
    });
    if utf8 {
        None
    } else if var("LC_ALL").is_some_and(|v| !v.is_empty()) {
        // LC_ALL overrides LC_CTYPE, so it is the one to change.
        Some(("LC_ALL", "C.UTF-8"))
    } else {
        Some(("LC_CTYPE", "C.UTF-8"))
    }
}

/// The longest piece of the backend's output held in memory and written to the log at once.
/// A longer line is written in pieces of this size, so a backend that prints without ever
/// ending the line cannot use up the app's memory.
const MAX_PIECE: usize = 64 * 1024;

/// Reads the next piece of output: up to and including the end of a line, or `limit` bytes of
/// a line that is longer. False at the end of the stream.
fn read_piece(reader: &mut impl BufRead, piece: &mut Vec<u8>, limit: usize) -> io::Result<bool> {
    piece.clear();
    let read = (&mut *reader).take(limit as u64).read_until(b'\n', piece)?;
    Ok(read > 0)
}

/// Copies a stream into the log, line by line, until it ends.
fn copy_lines(
    stream: impl Read + Send + 'static,
    log: Arc<Mutex<CappedLog>>,
    name: &'static str,
) -> JoinHandle<()> {
    std::thread::Builder::new()
        .name(format!("backend-{name}"))
        .spawn(move || {
            let mut reader = BufReader::new(stream);
            let mut piece = Vec::new();
            while let Ok(true) = read_piece(&mut reader, &mut piece, MAX_PIECE) {
                if let Ok(mut log) = log.lock() {
                    let _ = log.write(&piece);
                }
            }
        })
        .expect("a thread for the backend's output")
}

#[cfg(test)]
mod output_tests {
    use super::read_piece;
    use std::io::BufReader;

    #[test]
    fn output_is_read_a_line_at_a_time_and_a_runaway_line_in_pieces() {
        let mut output = b"first\nsecond \xff line\n".to_vec();
        output.extend(std::iter::repeat(b'x').take(2500));
        output.extend(b"\nlast, without an end");
        // A small buffer, so pieces span several reads of the stream.
        let mut reader = BufReader::with_capacity(64, output.as_slice());
        let mut piece = Vec::new();
        let mut pieces = Vec::new();
        while read_piece(&mut reader, &mut piece, 1000).unwrap() {
            pieces.push(piece.clone());
        }

        assert!(pieces.iter().all(|p| p.len() <= 1000));
        assert_eq!(pieces.concat(), output, "nothing is lost or reordered");
        assert_eq!(pieces[0], b"first\n");
        assert_eq!(pieces[1], b"second \xff line\n");
        assert_eq!(
            pieces[2..].iter().map(Vec::len).collect::<Vec<_>>(),
            vec![1000, 1000, 501, 20]
        );
    }
}

#[cfg(all(test, target_os = "linux"))]
mod tests {
    use super::utf8_locale_fix;

    fn with(vars: &[(&str, &str)]) -> Option<(&'static str, &'static str)> {
        let vars: Vec<(String, String)> = vars
            .iter()
            .map(|(k, v)| (k.to_string(), v.to_string()))
            .collect();
        utf8_locale_fix(move |name| vars.iter().find(|(k, _)| k == name).map(|(_, v)| v.clone()))
    }

    #[test]
    fn a_utf8_locale_is_left_alone() {
        assert_eq!(with(&[("LANG", "pt_BR.UTF-8")]), None);
        assert_eq!(with(&[("LANG", "C"), ("LC_CTYPE", "en_US.utf8")]), None);
        assert_eq!(with(&[("LC_ALL", "C.UTF-8"), ("LANG", "C")]), None);
    }

    #[test]
    fn no_utf8_locale_gets_one_for_characters_only() {
        assert_eq!(with(&[]), Some(("LC_CTYPE", "C.UTF-8")));
        assert_eq!(with(&[("LANG", "C")]), Some(("LC_CTYPE", "C.UTF-8")));
        assert_eq!(
            with(&[("LC_ALL", "POSIX"), ("LANG", "en_US.UTF-8")]),
            Some(("LC_ALL", "C.UTF-8"))
        );
    }
}
