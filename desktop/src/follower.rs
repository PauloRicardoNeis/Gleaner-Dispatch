//! Follows the backend's event log and turns new events into notifications, each one once,
//! also across restarts of the app: the id of the last event handled is saved (per backend,
//! by its data folder) in desktop-state.json before its notification is shown.
//!
//! The saved id means something only for the event log it was read from. A backend's log can be
//! replaced under the same data folder (its database deleted or restored while the app stays
//! open), and then ids start again from 1. So the place in the log is trusted only while the
//! backend proves it is the same process as at the last poll (it says its process id). Whenever
//! that is not certain, the place is checked against the log's newest event before reading on,
//! and moved back to it if the log is now shorter than the place.

use std::sync::Arc;

use serde_json::Value;

use crate::api::{Api, ApiError};
use crate::notices::{self, BrokenSources, Lookup, Notice, RunInfo};
use crate::settings::{Settings, StateStore, STATE_FILE};

/// How many events one request asks for; a longer backlog is read over several polls.
pub const PAGE: usize = 200;

/// What the follower needs from a backend. [`Api`] is the real one; tests use a fake.
pub trait EventSource: Lookup {
    /// The answer of `GET /api/status`.
    fn status(&self) -> Result<Value, ApiError>;
    /// The newest event's id, or None when the log is empty.
    fn latest_event_id(&self) -> Result<Option<i64>, ApiError>;
    /// The answer of `GET /api/events?after=<after>&limit=<limit>`.
    fn events_after(&self, after: i64, limit: usize) -> Result<Value, ApiError>;
}

/// The backend followed now, and the place in its event log.
struct Followed {
    /// Its data folder (see [`backend_key`]).
    backend: String,
    /// Its process id at the last poll, when it says it.
    pid: Option<u64>,
    /// The last event handled.
    after: i64,
}

impl Followed {
    /// The place in the log, if `backend` with `pid` is certainly the process it was read from.
    fn place_in(&self, backend: &str, pid: Option<u64>) -> Option<i64> {
        (self.backend == backend && pid.is_some() && self.pid == pid).then_some(self.after)
    }
}

pub struct Follower {
    /// Where the place in each backend's log is remembered across restarts of the app.
    state: Arc<StateStore>,
    /// None until the first poll.
    followed: Option<Followed>,
    broken: BrokenSources,
}

impl Follower {
    pub fn new(state: Arc<StateStore>) -> Self {
        Follower {
            state,
            followed: None,
            broken: BrokenSources::default(),
        }
    }

    /// Reads what happened since the last poll and returns the notifications to show (already
    /// filtered by the owner's choices and cut down if there are many).
    pub fn poll(&mut self, source: &dyn EventSource, settings: &Settings) -> Vec<Notice> {
        match self.try_poll(source, settings) {
            Ok(notices) => notices,
            Err(e) => {
                log::debug!("could not read the event log: {e}");
                Vec::new()
            }
        }
    }

    fn try_poll(
        &mut self,
        source: &dyn EventSource,
        settings: &Settings,
    ) -> Result<Vec<Notice>, ApiError> {
        let status = source.status()?;
        let backend = backend_key(&status);
        let pid = status.get("pid").and_then(Value::as_u64);
        let trusted = self
            .followed
            .as_ref()
            .and_then(|followed| followed.place_in(&backend, pid));
        let after = match trusted {
            Some(after) => after,
            None => self.find_place(source, &backend)?,
        };

        let events = notices::events_after(&source.events_after(after, PAGE)?, after);
        let last = events.last().map_or(after, |event| event.id);
        // Saved before anything is shown: a crash now loses these notifications rather than
        // showing them twice.
        self.save(&backend, last);
        self.followed = Some(Followed {
            backend,
            pid,
            after: last,
        });

        let shown = events
            .iter()
            .filter(|event| self.broken.is_news(event))
            .filter_map(|event| notices::notice_for(event, source))
            .filter(|notice| settings.notifies(notice.kind))
            .collect();
        Ok(notices::limit(shown))
    }

    /// Where to read on in the log of a backend that is not known to be the process of the
    /// last poll: a backend not followed yet in this run of the app, another one on the same
    /// port, the same one restarted, or one that does not say its process id.
    fn find_place(&mut self, source: &dyn EventSource, backend: &str) -> Result<i64, ApiError> {
        let saved = self.state.read().event_cursor(backend);
        let start = notices::start_after(saved, source.latest_event_id()?);
        let replaced = saved.is_some_and(|saved| saved > start);
        let new_here = self
            .followed
            .as_ref()
            .map_or(true, |followed| followed.backend != backend);
        if replaced {
            log::warn!(
                "the event log of {backend} is shorter than the place kept in it ({saved:?}): \
                 its database was replaced"
            );
        }
        if new_here || replaced {
            // What was told about one log's broken readings says nothing about another's.
            self.broken = BrokenSources::default();
            log::info!("following the event log of {backend} after event {start}");
        }
        Ok(start)
    }

    fn save(&self, backend: &str, after: i64) {
        let saved = self.state.update(|state| {
            state
                .event_cursors
                .insert(backend.to_string(), Value::from(after));
        });
        if let Err(e) = saved {
            log::warn!("could not save {STATE_FILE}: {e}");
        }
    }
}

/// Names a backend by its data folder (where its event log lives). Backends from before the
/// desktop app do not say their folder; they all share one name.
fn backend_key(status: &Value) -> String {
    status
        .get("dataDir")
        .and_then(Value::as_str)
        .map(str::to_owned)
        .unwrap_or_else(|| "unknown backend".to_string())
}

impl Lookup for Api {
    fn run(&self, id: i64) -> Option<RunInfo> {
        RunInfo::from_json(&self.get_json(&format!("/api/runs/{id}")).ok()?)
    }

    fn task_title(&self, id: &str) -> Option<String> {
        let task = self
            .get_json(&format!("/api/tasks/{}", notices::encode(id)))
            .ok()?;
        task.get("title")
            .and_then(Value::as_str)
            .filter(|title| !title.trim().is_empty())
            .map(str::to_owned)
    }
}

impl EventSource for Api {
    fn status(&self) -> Result<Value, ApiError> {
        self.get_json("/api/status")
    }

    fn latest_event_id(&self) -> Result<Option<i64>, ApiError> {
        let newest = self.get_json("/api/events?limit=1")?;
        Ok(notices::events_after(&newest, i64::MIN)
            .last()
            .map(|event| event.id))
    }

    fn events_after(&self, after: i64, limit: usize) -> Result<Value, ApiError> {
        self.get_json(&format!("/api/events?after={after}&limit={limit}"))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::notices::Kind;
    use serde_json::json;
    use std::cell::RefCell;

    /// A backend whose event log is a list in memory.
    struct FakeBackend {
        data_dir: String,
        /// The process id it says; None for a backend from before it said one.
        pid: Option<u64>,
        events: RefCell<Vec<Value>>,
        broken: bool,
    }

    impl FakeBackend {
        fn new(data_dir: &str) -> Self {
            FakeBackend {
                data_dir: data_dir.into(),
                pid: Some(100),
                events: RefCell::new(Vec::new()),
                broken: false,
            }
        }

        fn with_pid(mut self, pid: Option<u64>) -> Self {
            self.pid = pid;
            self
        }

        fn add(&self, kind: &str, extra: Value) {
            let mut events = self.events.borrow_mut();
            let id = events.len() as i64 + 1;
            let mut event = json!({"id": id, "type": kind, "message": format!("event {id}")});
            if let (Some(event), Some(extra)) = (event.as_object_mut(), extra.as_object()) {
                event.extend(extra.clone());
            }
            events.push(event);
        }
    }

    impl Lookup for FakeBackend {
        fn run(&self, _id: i64) -> Option<RunInfo> {
            Some(RunInfo {
                status: "succeeded".into(),
                task_id: Some("t".into()),
            })
        }
        fn task_title(&self, _id: &str) -> Option<String> {
            Some("Tidy the docs".into())
        }
    }

    impl EventSource for FakeBackend {
        fn status(&self) -> Result<Value, ApiError> {
            if self.broken {
                return Err(ApiError("connection refused".into()));
            }
            Ok(json!({"app": "gleaner-dispatch", "dataDir": self.data_dir, "pid": self.pid}))
        }
        fn latest_event_id(&self) -> Result<Option<i64>, ApiError> {
            Ok(self.events.borrow().last().and_then(|e| e["id"].as_i64()))
        }
        fn events_after(&self, after: i64, limit: usize) -> Result<Value, ApiError> {
            let events: Vec<Value> = self
                .events
                .borrow()
                .iter()
                .filter(|e| e["id"].as_i64().unwrap() > after)
                .take(limit)
                .cloned()
                .collect();
            Ok(Value::Array(events))
        }
    }

    fn follower_in(home: &std::path::Path) -> Follower {
        Follower::new(Arc::new(StateStore::new(home)))
    }

    fn cursor(home: &std::path::Path, backend: &str) -> Option<i64> {
        StateStore::new(home).read().event_cursor(backend)
    }

    fn titles(notices: &[Notice]) -> Vec<&str> {
        notices.iter().map(|n| n.title.as_str()).collect()
    }

    #[test]
    fn history_is_skipped_new_events_are_shown_once_also_after_a_restart() {
        let home = tempfile::tempdir().unwrap();
        let home = home.path().join("Área de trabalho");
        let backend = FakeBackend::new("/home/me/Gleaner Dispatch/data");
        let settings = Settings::default();
        backend.add("run_finished", json!({"runId": 1, "taskId": "t"}));
        backend.add("pause", json!({"actor": "cli"}));

        let mut follower = follower_in(&home);
        assert!(follower.poll(&backend, &settings).is_empty(), "history");
        backend.add("run_finished", json!({"runId": 2, "taskId": "t"}));
        backend.add("tick", json!({}));
        let shown = follower.poll(&backend, &settings);
        assert_eq!(titles(&shown), vec!["Run finished"]);
        assert_eq!(shown[0].body, "Tidy the docs");
        assert!(follower.poll(&backend, &settings).is_empty(), "shown once");

        // The app quits; meanwhile a task comes in; the app starts again.
        backend.add("task_needs_review", json!({"taskId": "t"}));
        let mut follower = follower_in(&home);
        assert_eq!(
            titles(&follower.poll(&backend, &settings)),
            vec!["A task waits for your review"]
        );
        let mut follower = follower_in(&home);
        assert!(follower.poll(&backend, &settings).is_empty());
    }

    #[test]
    fn switched_off_kinds_are_skipped_but_still_count_as_handled() {
        let home = tempfile::tempdir().unwrap();
        let backend = FakeBackend::new("d");
        let mut settings = Settings::default();
        settings.set_notifies(Kind::Pause, false);
        let mut follower = follower_in(home.path());
        follower.poll(&backend, &settings);
        backend.add("pause", json!({"actor": "dashboard"}));
        backend.add("source_failure", json!({}));
        assert_eq!(
            titles(&follower.poll(&backend, &settings)),
            vec!["A usage reading broke"]
        );
        settings.set_notifies(Kind::Pause, true);
        assert!(follower.poll(&backend, &settings).is_empty());
    }

    #[test]
    fn each_backend_has_its_own_place_in_its_log() {
        let home = tempfile::tempdir().unwrap();
        let settings = Settings::default();
        let one = FakeBackend::new("one");
        let two = FakeBackend::new("two");
        for _ in 0..5 {
            two.add("tick", json!({}));
        }
        let mut follower = follower_in(home.path());
        follower.poll(&one, &settings);
        one.add("source_failure", json!({}));
        // The app is now pointed at another backend (say, attached to one started by hand).
        assert!(follower.poll(&two, &settings).is_empty());
        two.add("source_failure", json!({}));
        assert_eq!(follower.poll(&two, &settings).len(), 1);
        // Back to the first: what it did meanwhile is shown.
        assert_eq!(follower.poll(&one, &settings).len(), 1);
        assert_eq!(
            (cursor(home.path(), "one"), cursor(home.path(), "two")),
            (Some(1), Some(6))
        );
    }

    #[test]
    fn a_replaced_database_starts_again_from_its_newest_event() {
        let home = tempfile::tempdir().unwrap();
        let settings = Settings::default();
        let backend = FakeBackend::new("d");
        for _ in 0..30 {
            backend.add("tick", json!({}));
        }
        follower_in(home.path()).poll(&backend, &settings);
        let fresh = FakeBackend::new("d");
        fresh.add("source_failure", json!({}));
        let mut follower = follower_in(home.path());
        assert!(follower.poll(&fresh, &settings).is_empty());
        fresh.add("source_recovered", json!({}));
        assert_eq!(
            titles(&follower.poll(&fresh, &settings)),
            vec!["A usage reading works again"]
        );
    }

    /// The app stays open while the backend is restarted on a new, shorter database in the
    /// same data folder: the place kept in the old log must not silence the new one.
    #[test]
    fn a_database_replaced_while_the_app_runs_is_noticed_when_the_backend_comes_back() {
        let home = tempfile::tempdir().unwrap();
        let settings = Settings::default();
        let old = FakeBackend::new("d").with_pid(Some(1));
        let mut follower = follower_in(home.path());
        follower.poll(&old, &settings);
        for _ in 0..30 {
            old.add("tick", json!({}));
        }
        old.add(
            "source_failure",
            json!({"message": "claude/oauth: HTTP 401"}),
        );
        assert_eq!(follower.poll(&old, &settings).len(), 1);
        assert_eq!(cursor(home.path(), "d"), Some(31));

        let fresh = FakeBackend::new("d").with_pid(Some(2));
        fresh.add("tick", json!({}));
        fresh.add("tick", json!({}));
        assert!(follower.poll(&fresh, &settings).is_empty(), "its history");
        assert_eq!(cursor(home.path(), "d"), Some(2), "the place moved back");
        // Its events are told from here on, including a reading the old log had told as broken.
        fresh.add(
            "source_failure",
            json!({"message": "claude/oauth: HTTP 401"}),
        );
        assert_eq!(
            titles(&follower.poll(&fresh, &settings)),
            vec!["A usage reading broke"]
        );
    }

    /// The same backend restarted on the same database is a new process too; nothing is lost
    /// or told twice over the restart.
    #[test]
    fn a_restarted_backend_with_the_same_log_carries_on_where_it_was() {
        let home = tempfile::tempdir().unwrap();
        let settings = Settings::default();
        let mut backend = FakeBackend::new("d").with_pid(Some(1));
        let mut follower = follower_in(home.path());
        follower.poll(&backend, &settings);
        backend.add(
            "source_failure",
            json!({"message": "claude/oauth: HTTP 401"}),
        );
        assert_eq!(follower.poll(&backend, &settings).len(), 1);

        backend.add("pause", json!({"actor": "cli"}));
        backend = backend.with_pid(Some(2));
        assert_eq!(follower.poll(&backend, &settings).len(), 1);
        // A reading that still fails after the restart was told already.
        backend.add(
            "source_failure",
            json!({"message": "claude/oauth: HTTP 401"}),
        );
        assert!(follower.poll(&backend, &settings).is_empty());
    }

    /// A backend from before it said its process id cannot prove it is the same process, so
    /// its log is checked at every poll.
    #[test]
    fn a_backend_that_does_not_say_its_process_id_is_checked_every_time() {
        let home = tempfile::tempdir().unwrap();
        let settings = Settings::default();
        let old = FakeBackend::new("d").with_pid(None);
        for _ in 0..10 {
            old.add("tick", json!({}));
        }
        let mut follower = follower_in(home.path());
        follower.poll(&old, &settings);
        old.add(
            "source_failure",
            json!({"message": "claude/oauth: HTTP 401"}),
        );
        assert_eq!(follower.poll(&old, &settings).len(), 1);
        old.add(
            "source_failure",
            json!({"message": "claude/oauth: HTTP 401"}),
        );
        assert!(follower.poll(&old, &settings).is_empty(), "told already");

        let fresh = FakeBackend::new("d").with_pid(None);
        fresh.add("tick", json!({}));
        assert!(follower.poll(&fresh, &settings).is_empty());
        fresh.add(
            "source_recovered",
            json!({"message": "claude/oauth: working again"}),
        );
        assert_eq!(follower.poll(&fresh, &settings).len(), 1);
    }

    #[test]
    fn a_backend_that_does_not_answer_changes_nothing() {
        let home = tempfile::tempdir().unwrap();
        let mut backend = FakeBackend::new("d");
        backend.broken = true;
        let mut follower = follower_in(home.path());
        assert!(follower.poll(&backend, &Settings::default()).is_empty());
        assert!(!home.path().join(STATE_FILE).exists());
    }

    #[test]
    fn a_long_backlog_is_read_a_page_at_a_time() {
        let home = tempfile::tempdir().unwrap();
        let settings = Settings::default();
        let backend = FakeBackend::new("d");
        let mut follower = follower_in(home.path());
        follower.poll(&backend, &settings);
        for _ in 0..(PAGE + 3) {
            backend.add("tick", json!({}));
        }
        backend.add("source_failure", json!({}));
        assert!(follower.poll(&backend, &settings).is_empty());
        assert_eq!(follower.poll(&backend, &settings).len(), 1);
    }
}
