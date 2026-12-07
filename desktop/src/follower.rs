//! Follows the backend's event log and turns new events into notifications, each one once,
//! also across restarts of the app: the id of the last event handled is saved (per backend,
//! by its data folder) in desktop-state.json before its notification is shown.

use std::path::PathBuf;

use serde_json::Value;

use crate::api::{Api, ApiError};
use crate::notices::{self, BrokenSources, Lookup, Notice, RunInfo};
use crate::settings::{self, Settings};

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

pub struct Follower {
    /// The home folder, where desktop-state.json is.
    home: PathBuf,
    /// The backend followed now and the last event handled; None until the first poll.
    position: Option<(String, i64)>,
    broken: BrokenSources,
}

impl Follower {
    pub fn new(home: PathBuf) -> Self {
        Follower {
            home,
            position: None,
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
        let backend = backend_key(&source.status()?);
        let after = match &self.position {
            Some((key, after)) if *key == backend => *after,
            _ => {
                // A backend not followed yet in this run of the app (or a different one on
                // the same port): start where the last run of the app left it.
                let saved = settings::load_state(&self.home).event_cursor(&backend);
                let start = notices::start_after(saved, source.latest_event_id()?);
                self.broken = BrokenSources::default();
                log::info!("following the event log of {backend} after event {start}");
                self.save(&backend, start);
                self.position = Some((backend.clone(), start));
                start
            }
        };

        let events = notices::events_after(&source.events_after(after, PAGE)?, after);
        let Some(last) = events.last().map(|event| event.id) else {
            return Ok(Vec::new());
        };
        // Saved before anything is shown: a crash now loses these notifications rather than
        // showing them twice.
        self.save(&backend, last);
        self.position = Some((backend, last));

        let shown = events
            .iter()
            .filter(|event| self.broken.is_news(event))
            .filter_map(|event| notices::notice_for(event, source))
            .filter(|notice| settings.notifies(notice.kind))
            .collect();
        Ok(notices::limit(shown))
    }

    fn save(&self, backend: &str, after: i64) {
        let mut state = settings::load_state(&self.home);
        if state.event_cursor(backend) == Some(after) {
            return;
        }
        state
            .event_cursors
            .insert(backend.to_string(), Value::from(after));
        if let Err(e) = settings::save_state(&self.home, &state) {
            log::warn!("could not save {}: {e}", settings::STATE_FILE);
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
        events: RefCell<Vec<Value>>,
        broken: bool,
    }

    impl FakeBackend {
        fn new(data_dir: &str) -> Self {
            FakeBackend {
                data_dir: data_dir.into(),
                events: RefCell::new(Vec::new()),
                broken: false,
            }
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
            Ok(json!({"app": "gleaner-dispatch", "dataDir": self.data_dir}))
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

        let mut follower = Follower::new(home.clone());
        assert!(follower.poll(&backend, &settings).is_empty(), "history");
        backend.add("run_finished", json!({"runId": 2, "taskId": "t"}));
        backend.add("tick", json!({}));
        let shown = follower.poll(&backend, &settings);
        assert_eq!(titles(&shown), vec!["Run finished"]);
        assert_eq!(shown[0].body, "Tidy the docs");
        assert!(follower.poll(&backend, &settings).is_empty(), "shown once");

        // The app quits; meanwhile a task comes in; the app starts again.
        backend.add("task_needs_review", json!({"taskId": "t"}));
        let mut follower = Follower::new(home.clone());
        assert_eq!(
            titles(&follower.poll(&backend, &settings)),
            vec!["A task waits for your review"]
        );
        let mut follower = Follower::new(home);
        assert!(follower.poll(&backend, &settings).is_empty());
    }

    #[test]
    fn switched_off_kinds_are_skipped_but_still_count_as_handled() {
        let home = tempfile::tempdir().unwrap();
        let backend = FakeBackend::new("d");
        let mut settings = Settings::default();
        settings.set_notifies(Kind::Pause, false);
        let mut follower = Follower::new(home.path().into());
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
        let mut follower = Follower::new(home.path().into());
        follower.poll(&one, &settings);
        one.add("source_failure", json!({}));
        // The app is now pointed at another backend (say, attached to one started by hand).
        assert!(follower.poll(&two, &settings).is_empty());
        two.add("source_failure", json!({}));
        assert_eq!(follower.poll(&two, &settings).len(), 1);
        // Back to the first: what it did meanwhile is shown.
        assert_eq!(follower.poll(&one, &settings).len(), 1);
        let state = settings::load_state(home.path());
        assert_eq!(
            (state.event_cursor("one"), state.event_cursor("two")),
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
        Follower::new(home.path().into()).poll(&backend, &settings);
        let fresh = FakeBackend::new("d");
        fresh.add("source_failure", json!({}));
        let mut follower = Follower::new(home.path().into());
        assert!(follower.poll(&fresh, &settings).is_empty());
        fresh.add("source_recovered", json!({}));
        assert_eq!(
            titles(&follower.poll(&fresh, &settings)),
            vec!["A usage reading works again"]
        );
    }

    #[test]
    fn a_backend_that_does_not_answer_changes_nothing() {
        let home = tempfile::tempdir().unwrap();
        let mut backend = FakeBackend::new("d");
        backend.broken = true;
        let mut follower = Follower::new(home.path().into());
        assert!(follower.poll(&backend, &Settings::default()).is_empty());
        assert!(!home.path().join(settings::STATE_FILE).exists());
    }

    #[test]
    fn a_long_backlog_is_read_a_page_at_a_time() {
        let home = tempfile::tempdir().unwrap();
        let settings = Settings::default();
        let backend = FakeBackend::new("d");
        let mut follower = Follower::new(home.path().into());
        follower.poll(&backend, &settings);
        for _ in 0..(PAGE + 3) {
            backend.add("tick", json!({}));
        }
        backend.add("source_failure", json!({}));
        assert!(follower.poll(&backend, &settings).is_empty());
        assert_eq!(follower.poll(&backend, &settings).len(), 1);
    }
}
