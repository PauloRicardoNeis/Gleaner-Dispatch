//! Which backend events become a notification, and what it says. No windows, no network: the
//! backend's answers come in as JSON and through [`Lookup`], so every rule here is tested
//! without a backend.
//!
//! Four kinds, each of which the owner can switch off in the tray:
//! - a run finished (succeeded, failed, or ended another way), with the task's title;
//! - a task waits for the owner's review;
//! - a usage reading broke, or works again;
//! - dispatch was paused or resumed by something other than this app (the dashboard, the
//!   command line, another program through the API, or the backend itself).

use serde_json::{Map, Value};

/// The kinds of notification, in the order the tray lists them.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Kind {
    Runs,
    Review,
    Sources,
    Pause,
}

impl Kind {
    pub const ALL: [Kind; 4] = [Kind::Runs, Kind::Review, Kind::Sources, Kind::Pause];

    /// The key in desktop-settings.json and the tray item's id suffix.
    pub fn key(self) -> &'static str {
        match self {
            Kind::Runs => "runs",
            Kind::Review => "review",
            Kind::Sources => "sources",
            Kind::Pause => "pause",
        }
    }

    pub fn from_key(key: &str) -> Option<Kind> {
        Kind::ALL.into_iter().find(|kind| kind.key() == key)
    }

    /// The tray item's words.
    pub fn label(self) -> &'static str {
        match self {
            Kind::Runs => "When a run finishes",
            Kind::Review => "When a task waits for review",
            Kind::Sources => "When a usage reading breaks or recovers",
            Kind::Pause => "When dispatch is paused or resumed elsewhere",
        }
    }
}

/// One entry of the backend's event log (`GET /api/events`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Event {
    pub id: i64,
    pub kind: String,
    pub message: String,
    pub run_id: Option<i64>,
    pub task_id: Option<String>,
    pub actor: Option<String>,
}

impl Event {
    pub fn from_json(value: &Value) -> Option<Event> {
        let object = value.as_object()?;
        let text = |key: &str| object.get(key).and_then(Value::as_str).map(str::to_owned);
        Some(Event {
            id: object.get("id")?.as_i64()?,
            kind: text("type")?,
            message: text("message").unwrap_or_default(),
            run_id: object.get("runId").and_then(Value::as_i64),
            task_id: text("taskId"),
            actor: text("actor"),
        })
    }
}

/// Reads an event list, keeping only events after `after`, oldest first. Backends from before
/// the `after` parameter ignore it and answer the newest events first; this copes with both.
pub fn events_after(list: &Value, after: i64) -> Vec<Event> {
    let mut events: Vec<Event> = list
        .as_array()
        .map(|items| items.iter().filter_map(Event::from_json).collect())
        .unwrap_or_default();
    events.retain(|event| event.id > after);
    events.sort_by_key(|event| event.id);
    events.dedup_by_key(|event| event.id);
    events
}

/// What a run looks like to a notification.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct RunInfo {
    pub status: String,
    pub task_id: Option<String>,
}

impl RunInfo {
    pub fn from_json(value: &Value) -> Option<RunInfo> {
        let object: &Map<String, Value> = value.as_object()?;
        Some(RunInfo {
            status: object.get("status")?.as_str()?.to_ascii_lowercase(),
            task_id: object
                .get("taskId")
                .and_then(Value::as_str)
                .map(str::to_owned),
        })
    }
}

/// The extra facts a notification needs, asked of the backend when needed.
pub trait Lookup {
    fn run(&self, id: i64) -> Option<RunInfo>;
    fn task_title(&self, id: &str) -> Option<String>;
}

/// A notification to show.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Notice {
    pub kind: Kind,
    pub title: String,
    pub body: String,
    /// The dashboard page a click opens, such as `/runs/12`.
    pub page: String,
}

/// The notification for an event, if it gets one.
pub fn notice_for(event: &Event, lookup: &dyn Lookup) -> Option<Notice> {
    match event.kind.as_str() {
        "run_finished" => {
            let run = event.run_id.and_then(|id| lookup.run(id));
            let status = run.as_ref().map(|r| r.status.as_str()).unwrap_or("");
            let title = match status {
                "succeeded" => "Run finished".to_string(),
                "failed" => "Run failed".to_string(),
                "" => "Run ended".to_string(),
                other => format!("Run ended: {}", other.replace('_', " ")),
            };
            let task_id = event
                .task_id
                .clone()
                .or_else(|| run.and_then(|r| r.task_id));
            let body = task_id
                .as_deref()
                .and_then(|id| lookup.task_title(id))
                .or(task_id)
                .unwrap_or_else(|| event.message.clone());
            let page = match event.run_id {
                Some(id) => format!("/runs/{id}"),
                None => "/runs".to_string(),
            };
            Some(Notice {
                kind: Kind::Runs,
                title,
                body,
                page,
            })
        }
        "task_needs_review" => {
            let body = event
                .task_id
                .as_deref()
                .and_then(|id| lookup.task_title(id))
                .unwrap_or_else(|| event.message.clone());
            let page = match &event.task_id {
                Some(id) => format!("/backlog?task={}", encode(id)),
                None => "/backlog".to_string(),
            };
            Some(Notice {
                kind: Kind::Review,
                title: "A task waits for your review".to_string(),
                body,
                page,
            })
        }
        "source_failure" | "source_recovered" => Some(Notice {
            kind: Kind::Sources,
            title: if event.kind == "source_failure" {
                "A usage reading broke".to_string()
            } else {
                "A usage reading works again".to_string()
            },
            body: event.message.clone(),
            page: "/plans".to_string(),
        }),
        "pause" | "resume" => {
            // The owner did it in this app and already sees it in the tray.
            if event.actor.as_deref() == Some(crate::api::CLIENT) {
                return None;
            }
            let by = match event.actor.as_deref() {
                Some("dashboard") => "from the dashboard",
                Some("cli") => "from the command line",
                Some(_) => "by a program through the API",
                None => "by Gleaner Dispatch itself",
            };
            Some(Notice {
                kind: Kind::Pause,
                title: if event.kind == "pause" {
                    "Dispatch paused".to_string()
                } else {
                    "Dispatch resumed".to_string()
                },
                body: format!("{} ({by})", event.message),
                page: "/".to_string(),
            })
        }
        _ => None,
    }
}

/// The part of a usage reading's event message that names the reading: "claude/oauth" in
/// "claude/oauth: HTTP 401 ...".
pub fn source_of(message: &str) -> &str {
    message.split(':').next().unwrap_or(message).trim()
}

/// Remembers which usage readings are broken, so a reading that keeps failing is reported once
/// and not on every tick, until it works again.
#[derive(Debug, Default)]
pub struct BrokenSources(std::collections::HashSet<String>);

impl BrokenSources {
    /// False when the notice repeats what the owner was already told.
    pub fn is_news(&mut self, event: &Event) -> bool {
        let source = source_of(&event.message).to_string();
        match event.kind.as_str() {
            "source_failure" => self.0.insert(source),
            "source_recovered" => {
                // A collector that failed as a whole is reported as "claude"; its readings
                // recover one by one as "claude/oauth".
                let collector = source.split('/').next().unwrap_or("").to_string();
                self.0.remove(&collector);
                self.0.remove(&source);
                true
            }
            _ => true,
        }
    }
}

/// Where to start reading the event log. `saved` is the last event already handled for this
/// backend (from an earlier start of the app), `latest` the newest event it has now.
///
/// - First time this backend is seen: start after its newest event, so its history is not
///   replayed as a burst of notifications.
/// - Seen before: carry on after the saved event, so what happened while the app was closed is
///   shown once.
/// - The saved event is newer than anything the backend has (its database was replaced): start
///   after its newest event.
pub fn start_after(saved: Option<i64>, latest: Option<i64>) -> i64 {
    let latest = latest.unwrap_or(0);
    match saved {
        Some(saved) if saved <= latest => saved,
        _ => latest,
    }
}

/// The most notifications shown for one batch of events; the rest are summed up in one more.
pub const MAX_AT_ONCE: usize = 4;

/// Shortens a batch of notices: when there are more than [`MAX_AT_ONCE`], keeps the newest ones
/// and adds one that says how many more there were.
pub fn limit(mut notices: Vec<Notice>) -> Vec<Notice> {
    if notices.len() <= MAX_AT_ONCE {
        return notices;
    }
    let keep = MAX_AT_ONCE - 1;
    let hidden = notices.len() - keep;
    let mut kept = notices.split_off(hidden);
    kept.insert(
        0,
        Notice {
            kind: notices[0].kind,
            title: format!("{hidden} more things happened"),
            body: "Open Gleaner Dispatch to see them.".to_string(),
            page: "/runs".to_string(),
        },
    );
    kept
}

/// Makes text safe and short for a notification: one line of at most `max` characters, without
/// control characters. On Linux, notification servers read a small set of HTML tags in the
/// body (bold, links), so `<`, `>` and `&` are written as entities there; task titles come
/// from task files that agents may write.
pub fn clean(text: &str, max: usize, escape_markup: bool) -> String {
    let flat: String = text
        .chars()
        .map(|c| if c.is_control() { ' ' } else { c })
        .collect();
    let flat = flat.split_whitespace().collect::<Vec<_>>().join(" ");
    let mut short: String = flat.chars().take(max).collect();
    if flat.chars().count() > max {
        short.pop();
        short.push('…');
    }
    if !escape_markup {
        return short;
    }
    short
        .replace('&', "&amp;")
        .replace('<', "&lt;")
        .replace('>', "&gt;")
}

/// Percent-encodes text for one part of a URL path or query.
pub fn encode(text: &str) -> String {
    let mut out = String::new();
    for byte in text.bytes() {
        match byte {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                out.push(byte as char)
            }
            _ => out.push_str(&format!("%{byte:02X}")),
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    struct Backend;

    impl Lookup for Backend {
        fn run(&self, id: i64) -> Option<RunInfo> {
            match id {
                1 => Some(RunInfo {
                    status: "succeeded".into(),
                    task_id: Some("review-code".into()),
                }),
                2 => Some(RunInfo {
                    status: "failed".into(),
                    task_id: Some("review-code".into()),
                }),
                3 => Some(RunInfo {
                    status: "interrupted".into(),
                    task_id: None,
                }),
                _ => None,
            }
        }

        fn task_title(&self, id: &str) -> Option<String> {
            (id == "review-code").then(|| "Review yesterday's code".to_string())
        }
    }

    fn event(kind: &str, run_id: Option<i64>, task_id: Option<&str>, actor: Option<&str>) -> Event {
        Event {
            id: 7,
            kind: kind.into(),
            message: "the message".into(),
            run_id,
            task_id: task_id.map(Into::into),
            actor: actor.map(Into::into),
        }
    }

    #[test]
    fn a_finished_run_says_how_it_ended_and_names_the_task() {
        let n = notice_for(
            &event("run_finished", Some(1), Some("review-code"), None),
            &Backend,
        )
        .unwrap();
        assert_eq!(n.kind, Kind::Runs);
        assert_eq!(n.title, "Run finished");
        assert_eq!(n.body, "Review yesterday's code");
        assert_eq!(n.page, "/runs/1");

        let n = notice_for(&event("run_finished", Some(2), None, None), &Backend).unwrap();
        assert_eq!(n.title, "Run failed");
        assert_eq!(
            n.body, "Review yesterday's code",
            "the task comes from the run"
        );

        let n = notice_for(&event("run_finished", Some(3), None, None), &Backend).unwrap();
        assert_eq!(n.title, "Run ended: interrupted");
        assert_eq!(n.body, "the message", "no task: the event's own words");
    }

    #[test]
    fn a_finished_run_the_backend_no_longer_knows_still_gets_a_notice() {
        let n = notice_for(
            &event("run_finished", Some(99), Some("gone"), None),
            &Backend,
        )
        .unwrap();
        assert_eq!(n.title, "Run ended");
        assert_eq!(n.body, "gone");
        assert_eq!(n.page, "/runs/99");
        let n = notice_for(&event("run_finished", None, None, None), &Backend).unwrap();
        assert_eq!(n.page, "/runs");
    }

    #[test]
    fn a_task_waiting_for_review_opens_it_in_the_backlog() {
        let n = notice_for(
            &event("task_needs_review", None, Some("review-code"), None),
            &Backend,
        )
        .unwrap();
        assert_eq!(n.kind, Kind::Review);
        assert_eq!(n.body, "Review yesterday's code");
        assert_eq!(n.page, "/backlog?task=review-code");
        let n = notice_for(
            &event("task_needs_review", None, Some("a b&c"), None),
            &Backend,
        )
        .unwrap();
        assert_eq!(n.page, "/backlog?task=a%20b%26c");
        assert_eq!(n.body, "the message");
    }

    #[test]
    fn usage_readings_open_the_plans_page() {
        let n = notice_for(&event("source_failure", None, None, None), &Backend).unwrap();
        assert_eq!(
            (n.kind, n.title.as_str(), n.page.as_str()),
            (Kind::Sources, "A usage reading broke", "/plans")
        );
        let n = notice_for(&event("source_recovered", None, None, None), &Backend).unwrap();
        assert_eq!(n.title, "A usage reading works again");
    }

    #[test]
    fn pausing_from_this_app_is_not_announced_but_from_anywhere_else_it_is() {
        assert_eq!(
            notice_for(&event("pause", None, None, Some("desktop")), &Backend),
            None
        );
        assert_eq!(
            notice_for(&event("resume", None, None, Some("desktop")), &Backend),
            None
        );
        let n = notice_for(&event("pause", None, None, Some("dashboard")), &Backend).unwrap();
        assert_eq!((n.kind, n.title.as_str()), (Kind::Pause, "Dispatch paused"));
        assert_eq!(n.body, "the message (from the dashboard)");
        let n = notice_for(&event("resume", None, None, Some("cli")), &Backend).unwrap();
        assert_eq!(n.body, "the message (from the command line)");
        let n = notice_for(&event("pause", None, None, Some("api")), &Backend).unwrap();
        assert!(n.body.ends_with("(by a program through the API)"));
        let n = notice_for(&event("pause", None, None, None), &Backend).unwrap();
        assert!(n.body.ends_with("(by Gleaner Dispatch itself)"));
    }

    #[test]
    fn other_events_are_quiet() {
        for kind in [
            "tick",
            "dispatch",
            "run_started",
            "run_stopped",
            "spawn_error",
            "config_error",
        ] {
            assert_eq!(
                notice_for(&event(kind, Some(1), None, None), &Backend),
                None,
                "{kind}"
            );
        }
    }

    #[test]
    fn reads_events_oldest_first_after_a_given_one_whatever_order_they_come_in() {
        let list = json!([
            {"id": 12, "type": "tick", "message": "m", "at": "x"},
            {"id": 10, "type": "pause", "message": "m", "actor": "cli"},
            {"id": 11, "type": "run_finished", "message": "m", "runId": 4, "taskId": "t"},
            {"id": 9, "type": "tick", "message": "m"},
            {"id": "x", "type": "broken"},
            {"id": 12, "type": "tick", "message": "m"}
        ]);
        let events = events_after(&list, 9);
        assert_eq!(
            events.iter().map(|e| e.id).collect::<Vec<_>>(),
            vec![10, 11, 12]
        );
        assert_eq!(events[0].actor.as_deref(), Some("cli"));
        assert_eq!(events[1].run_id, Some(4));
        assert_eq!(events[1].task_id.as_deref(), Some("t"));
        assert!(events_after(&json!({"error": 1}), 0).is_empty());
    }

    #[test]
    fn reads_a_run() {
        let run =
            RunInfo::from_json(&json!({"id": 1, "status": "SUCCEEDED", "taskId": "t"})).unwrap();
        assert_eq!(
            run,
            RunInfo {
                status: "succeeded".into(),
                task_id: Some("t".into())
            }
        );
        assert_eq!(RunInfo::from_json(&json!({"id": 1})), None);
    }

    #[test]
    fn a_reading_that_keeps_failing_is_reported_once_until_it_recovers() {
        let mut broken = BrokenSources::default();
        let failure = |m: &str| Event {
            message: m.into(),
            ..event("source_failure", None, None, None)
        };
        let recovered = |m: &str| Event {
            message: m.into(),
            ..event("source_recovered", None, None, None)
        };
        assert!(broken.is_news(&failure("claude/oauth: HTTP 401")));
        assert!(!broken.is_news(&failure("claude/oauth: HTTP 500")));
        assert!(broken.is_news(&failure("codex: no answer")));
        assert!(broken.is_news(&recovered("claude/oauth: working again")));
        assert!(broken.is_news(&failure("claude/oauth: HTTP 401")));
        assert!(broken.is_news(&recovered("codex/app-server: working again")));
        assert!(broken.is_news(&failure("codex: no answer")));
    }

    #[test]
    fn where_to_start_reading() {
        assert_eq!(start_after(None, Some(40)), 40, "first sight: skip history");
        assert_eq!(start_after(None, None), 0);
        assert_eq!(
            start_after(Some(35), Some(40)),
            35,
            "carry on after a restart"
        );
        assert_eq!(start_after(Some(40), Some(40)), 40);
        assert_eq!(start_after(Some(90), Some(40)), 40, "database replaced");
        assert_eq!(start_after(Some(5), None), 0, "database emptied");
    }

    #[test]
    fn a_burst_is_cut_down_to_a_few_and_a_summary() {
        let notice = |i: usize| Notice {
            kind: Kind::Runs,
            title: format!("n{i}"),
            body: String::new(),
            page: "/".into(),
        };
        assert_eq!(limit((0..4).map(notice).collect()).len(), 4);
        let cut = limit((0..10).map(notice).collect());
        assert_eq!(cut.len(), MAX_AT_ONCE);
        assert_eq!(cut[0].title, "7 more things happened");
        assert_eq!(
            cut.iter()
                .skip(1)
                .map(|n| n.title.as_str())
                .collect::<Vec<_>>(),
            vec!["n7", "n8", "n9"]
        );
    }

    #[test]
    fn notification_text_is_one_short_line_without_markup() {
        assert_eq!(clean("a\nb\t\u{7}c   d", 100, false), "a b c d");
        assert_eq!(
            clean("<a href=x>go</a> & more", 100, true),
            "&lt;a href=x&gt;go&lt;/a&gt; &amp; more"
        );
        assert_eq!(clean("<b>", 100, false), "<b>");
        assert_eq!(clean("ãéîõü çñ 漢字", 100, true), "ãéîõü çñ 漢字");
        assert_eq!(clean("abcdefgh", 5, false), "abcd…");
        assert_eq!(clean("abcde", 5, false), "abcde");
    }

    #[test]
    fn kinds_round_trip_through_their_keys() {
        for kind in Kind::ALL {
            assert_eq!(Kind::from_key(kind.key()), Some(kind));
        }
        assert_eq!(Kind::from_key("nope"), None);
    }
}
