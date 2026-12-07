//! Keeps one backend available: decides whether to start one or attach to one that runs
//! already, starts it, waits for it to answer, notices when it ends, and stops it on request.
//!
//! All of it happens on one thread that lives as long as the app. That matters on Linux: the
//! kernel stops the backend when the thread that started it ends (see backend/unix.rs), so the
//! backend must be started from a thread that never ends early.

use std::path::PathBuf;
use std::sync::mpsc::{self, Receiver, RecvTimeoutError, Sender};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use crate::backend::{Backend, LaunchSpec, Stopped};
use crate::home::Home;
use crate::logfile::{self, CappedLog};
use crate::port::{self, Plan};
use crate::probe::{self, GleanerInfo, Occupant, Owner};
use crate::resources::Bundle;

/// Where the backend is.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Phase {
    /// The backend this app started is starting up.
    Starting { port: u16 },
    /// The backend this app started answers.
    Running { port: u16 },
    /// A Gleaner Dispatch someone else started answers; this app shows it and never stops it.
    Attached { port: u16, info: GleanerInfo },
    /// No backend: why, in a sentence for the owner.
    Failed { reason: String },
    /// The backend this app started is being stopped.
    Stopping,
    /// Stopped on purpose (the app is quitting).
    Stopped,
}

impl Phase {
    /// The port of a backend that answers, ours or not.
    pub fn serving_port(&self) -> Option<u16> {
        match self {
            Phase::Running { port } | Phase::Attached { port, .. } => Some(*port),
            _ => None,
        }
    }
}

/// What the supervisor needs to know, fixed at start-up.
pub struct Config {
    pub home: Home,
    /// The bundled runtime and jar, or why they are missing.
    pub bundle: Result<Bundle, String>,
    /// The port to try first.
    pub preferred_port: u16,
    /// How long a backend may take to answer before it counts as failed.
    pub startup_timeout: Duration,
    /// How long a stop waits for the backend to shut down by itself before forcing it.
    pub stop_grace: Duration,
}

impl Config {
    pub fn log_file(&self) -> PathBuf {
        self.home.logs_dir().join(logfile::BACKEND_LOG)
    }
}

enum Command {
    Retry,
    Stop(Sender<()>),
}

/// A handle to the supervisor thread.
#[derive(Clone)]
pub struct Supervisor {
    commands: Sender<Command>,
    phase: Arc<Mutex<Phase>>,
}

const TICK: Duration = Duration::from_millis(500);
const ATTACHED_CHECK: Duration = Duration::from_secs(5);
const PROBE_TIMEOUT: Duration = Duration::from_secs(3);

impl Supervisor {
    /// Starts the supervisor thread, which at once starts or attaches to a backend.
    /// `on_change` is called (on that thread) after every change of phase.
    pub fn start(config: Config, on_change: impl Fn(&Phase) + Send + 'static) -> Supervisor {
        let (commands, inbox) = mpsc::channel();
        let phase = Arc::new(Mutex::new(Phase::Starting {
            port: config.preferred_port,
        }));
        let worker = Worker {
            config,
            inbox,
            phase: phase.clone(),
            on_change: Box::new(on_change),
            backend: None,
        };
        std::thread::Builder::new()
            .name("backend-supervisor".into())
            .spawn(move || worker.run())
            .expect("the supervisor thread");
        Supervisor { commands, phase }
    }

    pub fn phase(&self) -> Phase {
        self.phase
            .lock()
            .map(|p| p.clone())
            .unwrap_or(Phase::Stopped)
    }

    /// Tries again after a failure. Does nothing while a backend runs or starts.
    pub fn retry(&self) {
        let _ = self.commands.send(Command::Retry);
    }

    /// Stops the backend this app started, if any, and waits until it is gone (or `limit` has
    /// passed). An attached backend is left running.
    pub fn stop(&self, limit: Duration) {
        let (done, wait) = mpsc::channel();
        if self.commands.send(Command::Stop(done)).is_ok() {
            let _ = wait.recv_timeout(limit);
        }
    }
}

struct Worker {
    config: Config,
    inbox: Receiver<Command>,
    phase: Arc<Mutex<Phase>>,
    on_change: Box<dyn Fn(&Phase) + Send>,
    backend: Option<(Backend, Instant)>,
}

impl Worker {
    fn run(mut self) {
        self.begin();
        let mut last_attached_check = Instant::now();
        loop {
            match self.inbox.recv_timeout(TICK) {
                Ok(Command::Retry) => {
                    if matches!(self.current(), Phase::Failed { .. }) {
                        self.begin();
                    }
                }
                Ok(Command::Stop(done)) => {
                    self.stop();
                    let _ = done.send(());
                    // After a stop the app is quitting: wait for nothing but more stops.
                    while let Ok(command) = self.inbox.recv() {
                        if let Command::Stop(done) = command {
                            let _ = done.send(());
                        }
                    }
                    return;
                }
                Err(RecvTimeoutError::Disconnected) => {
                    self.stop();
                    return;
                }
                Err(RecvTimeoutError::Timeout) => {}
            }
            match self.current() {
                Phase::Starting { port } => self.check_starting(port),
                Phase::Running { .. } => self.check_running(),
                Phase::Attached { port, .. } if last_attached_check.elapsed() >= ATTACHED_CHECK => {
                    last_attached_check = Instant::now();
                    self.check_attached(port);
                }
                _ => {}
            }
        }
    }

    fn current(&self) -> Phase {
        self.phase
            .lock()
            .map(|p| p.clone())
            .unwrap_or(Phase::Stopped)
    }

    fn set(&self, phase: Phase) {
        if let Ok(mut current) = self.phase.lock() {
            if *current == phase {
                return;
            }
            log::info!("backend: {phase:?}");
            *current = phase.clone();
        }
        (self.on_change)(&phase);
    }

    fn fail(&self, reason: String) {
        self.set(Phase::Failed { reason });
    }

    /// Decides between attaching and starting, and starts.
    fn begin(&mut self) {
        let bundle = match &self.config.bundle {
            Ok(bundle) => bundle.clone(),
            Err(reason) => return self.fail(reason.clone()),
        };
        let preferred = self.config.preferred_port;
        self.set(Phase::Starting { port: preferred });
        let occupant = probe::probe(preferred, PROBE_TIMEOUT);
        let plan = match port::plan(preferred, occupant.clone(), port::free_port) {
            Ok(plan) => plan,
            Err(e) => return self.fail(format!("No free port was found on this computer: {e}")),
        };
        match plan {
            Plan::Attach { port, info } => self.set(Phase::Attached { port, info }),
            Plan::Start { port } => {
                if let Occupant::Other(what) = occupant {
                    log::info!(
                        "port {preferred} is taken by another program ({what}); using {port}"
                    );
                }
                self.launch(&bundle, port);
            }
        }
    }

    fn launch(&mut self, bundle: &Bundle, port: u16) {
        let log_path = self.config.log_file();
        let log = match CappedLog::open(&log_path, logfile::DEFAULT_CAP) {
            Ok(log) => Arc::new(Mutex::new(log)),
            Err(e) => {
                return self.fail(format!(
                    "The log file {} could not be opened: {e}",
                    log_path.display()
                ))
            }
        };
        if let Ok(mut log) = log.lock() {
            let _ = log.write(
                format!(
                    "---- Gleaner Dispatch desktop: starting the backend on port {port} ----\n"
                )
                .as_bytes(),
            );
        }
        let spec = LaunchSpec {
            java: bundle.java(),
            jar: bundle.jar(),
            home: self.config.home.root.clone(),
            port,
            log: log_path,
            extra_env: Vec::new(),
        };
        log::info!(
            "starting {} -jar {} ({} bytes)",
            spec.java.display(),
            spec.jar.display(),
            std::fs::metadata(&spec.jar).map(|m| m.len()).unwrap_or(0)
        );
        match Backend::start(&spec, log) {
            Ok(backend) => {
                self.backend = Some((backend, Instant::now()));
                self.set(Phase::Starting { port });
            }
            Err(e) => self.fail(format!(
                "The backend could not be started ({}): {e}",
                spec.java.display()
            )),
        }
    }

    fn check_starting(&mut self, port: u16) {
        let Some((backend, started)) = self.backend.as_mut() else {
            return;
        };
        if backend.has_exited() {
            self.after_exit(port, "The backend stopped while starting.");
            return;
        }
        let pid = backend.pid();
        let started = *started;
        match probe::probe(port, PROBE_TIMEOUT) {
            Occupant::Gleaner(info) if probe::owner(&info, Some(pid)) == Owner::Ours => {
                self.set(Phase::Running { port });
            }
            // Another Gleaner Dispatch took the port in the meantime: ours cannot bind it and
            // will end; then after_exit attaches to the other one.
            _ if started.elapsed() > self.config.startup_timeout => {
                self.stop_backend();
                self.fail(format!(
                    "The backend did not answer within {} seconds, so it was stopped.",
                    self.config.startup_timeout.as_secs()
                ));
            }
            _ => {}
        }
    }

    fn check_running(&mut self) {
        let Some((backend, _)) = self.backend.as_mut() else {
            return;
        };
        if backend.has_exited() {
            let port = self
                .current()
                .serving_port()
                .unwrap_or(self.config.preferred_port);
            self.after_exit(port, "The backend stopped unexpectedly.");
        }
    }

    /// Our backend ended on its own. If that is because another Gleaner Dispatch has the port
    /// (both were started at the same moment, say at sign-in), attach to that one.
    fn after_exit(&mut self, port: u16, reason: &str) {
        self.stop_backend();
        match probe::probe(port, PROBE_TIMEOUT) {
            Occupant::Gleaner(info) => self.set(Phase::Attached { port, info }),
            _ => self.fail(format!("{reason} The end of its log is below.")),
        }
    }

    fn check_attached(&mut self, port: u16) {
        if !matches!(probe::probe(port, PROBE_TIMEOUT), Occupant::Gleaner(_)) {
            self.fail(format!(
                "The Gleaner Dispatch on port {port}, which was started outside this app, stopped answering."
            ));
        }
    }

    fn stop_backend(&mut self) -> Option<Stopped> {
        let (mut backend, _) = self.backend.take()?;
        let how = backend.stop(self.config.stop_grace);
        log::info!("backend stopped: {how:?}");
        Some(how)
    }

    fn stop(&mut self) {
        if self.backend.is_some() {
            self.set(Phase::Stopping);
            self.stop_backend();
        }
        self.set(Phase::Stopped);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_a_backend_that_answers_has_a_port_to_show() {
        assert_eq!(Phase::Running { port: 1 }.serving_port(), Some(1));
        assert_eq!(
            Phase::Attached {
                port: 2,
                info: GleanerInfo::default()
            }
            .serving_port(),
            Some(2)
        );
        assert_eq!(Phase::Starting { port: 3 }.serving_port(), None);
        assert_eq!(
            Phase::Failed {
                reason: String::new()
            }
            .serving_port(),
            None
        );
        assert_eq!(Phase::Stopping.serving_port(), None);
    }
}
