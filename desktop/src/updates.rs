//! Updates: whether the updater is switched on, when the app looks for a newer version by
//! itself, whether to ask about the version it found, and what it tells the owner afterwards.
//! No network and no windows here: app.rs asks Tauri's updater and shows the dialogs.
//!
//! The updater needs two things in tauri.conf.json, `plugins.updater.endpoints` (where the
//! newest version is announced) and `plugins.updater.pubkey` (the key update files are signed
//! with). Without both it is not started and the tray has no update items.
//!
//! Once on, the app checks [`FIRST_CHECK`] after it starts and then every [`EVERY`] while it
//! runs (unless `checkForUpdates` is false in desktop-settings.json), and whenever the owner
//! clicks "Check for updates…". It never installs without asking. A version the owner said no
//! to is not asked about again by the automatic check until the app starts again; the tray
//! item always asks. Nothing here is remembered across starts.

use std::time::{Duration, SystemTime};

use serde_json::Value;

/// How long after the start the first automatic check waits, so it never slows the start.
pub const FIRST_CHECK: Duration = Duration::from_secs(60);
/// How often the automatic check runs after that.
pub const EVERY: Duration = Duration::from_secs(24 * 60 * 60);
/// After an automatic check that failed (offline, say, right after sign-in), the next one is
/// this much later instead of a whole day.
pub const RETRY: Duration = Duration::from_secs(60 * 60);
/// The checking thread looks at the clock at least this often, so a computer that slept, a
/// clock that was changed, or the setting switched back on are noticed soon.
pub const LONGEST_WAIT: Duration = Duration::from_secs(5 * 60);

/// True when tauri.conf.json's `plugins.updater` names at least one address and a public key.
pub fn configured(updater: Option<&Value>) -> bool {
    let Some(updater) = updater.and_then(Value::as_object) else {
        return false;
    };
    let pubkey = updater
        .get("pubkey")
        .and_then(Value::as_str)
        .is_some_and(|key| !key.trim().is_empty());
    let endpoints = updater
        .get("endpoints")
        .and_then(Value::as_array)
        .is_some_and(|list| {
            list.iter()
                .any(|e| e.as_str().is_some_and(|e| !e.trim().is_empty()))
        });
    pubkey && endpoints
}

/// Who started a check.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Trigger {
    /// The app, on its own schedule.
    Automatic,
    /// The owner, with the tray's "Check for updates…".
    Manual,
}

/// What the app remembers about checking while it runs.
#[derive(Debug)]
pub struct Checks {
    started: SystemTime,
    /// When the next automatic check is due.
    next: SystemTime,
    /// The version the owner last said no to, in this run of the app.
    declined: Option<String>,
    /// A check is under way (or its question is open); a second one is not started.
    busy: bool,
}

impl Checks {
    pub fn new(started: SystemTime) -> Self {
        Checks {
            started,
            next: started + FIRST_CHECK,
            declined: None,
            busy: false,
        }
    }

    /// Whether the automatic check should run now. `enabled` is the owner's setting. A next
    /// check further away than [`EVERY`] means the clock was set back; then it is due now.
    pub fn due(&self, now: SystemTime, enabled: bool) -> bool {
        let far_off = self.next.duration_since(now).is_ok_and(|left| left > EVERY);
        enabled && !self.busy && (now >= self.next || far_off)
    }

    /// How long the checking thread sleeps before it asks [`Checks::due`] again.
    pub fn wait(&self, now: SystemTime) -> Duration {
        self.next
            .duration_since(now)
            .unwrap_or(Duration::ZERO)
            .clamp(Duration::from_secs(1), LONGEST_WAIT)
    }

    /// Starts a check, unless one is already under way. Returns whether it may go ahead.
    pub fn begin(&mut self) -> bool {
        !std::mem::replace(&mut self.busy, true)
    }

    /// Ends a check that [`Checks::begin`] let go ahead. Any check that reached the update
    /// address puts the next automatic one a day later; a failed one only an hour later.
    /// A clock set back to before the start counts from now.
    pub fn end(&mut self, now: SystemTime, reached: bool) {
        self.busy = false;
        let now = now.max(self.started);
        self.next = now + if reached { EVERY } else { RETRY };
    }

    /// Whether to ask the owner about `version`: always when they asked for the check, and
    /// otherwise unless they already said no to that version since the app started.
    pub fn should_ask(&self, trigger: Trigger, version: &str) -> bool {
        trigger == Trigger::Manual || self.declined.as_deref() != Some(version)
    }

    /// The owner said no to `version`.
    pub fn decline(&mut self, version: &str) {
        self.declined = Some(version.to_string());
    }
}

/// How a check ended without an update to offer.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Outcome {
    /// The address answered, and this is the newest version.
    UpToDate,
    /// The address could not be reached or its answer not used.
    Failed(String),
}

/// What to tell the owner about a check that found nothing to install, as (title, message).
/// The automatic check says nothing either way; its failures are only logged.
pub fn report(trigger: Trigger, outcome: &Outcome) -> Option<(&'static str, String)> {
    match (trigger, outcome) {
        (Trigger::Automatic, _) => None,
        (Trigger::Manual, Outcome::UpToDate) => Some((
            "No update",
            "This is the newest version of Gleaner Dispatch.".to_string(),
        )),
        (Trigger::Manual, Outcome::Failed(why)) => Some((
            "Could not check for updates",
            format!(
                "The update address did not give an answer the app could use: {why}\n\n\
                 Without a network connection, or before the first release with update files, \
                 this is expected."
            ),
        )),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn off_unless_an_address_and_a_key_are_both_set() {
        assert!(!configured(None));
        assert!(!configured(Some(&json!(null))));
        assert!(!configured(Some(&json!({}))));
        assert!(!configured(Some(&json!({"pubkey": "abc"}))));
        assert!(!configured(Some(
            &json!({"pubkey": "abc", "endpoints": []})
        )));
        assert!(!configured(Some(
            &json!({"pubkey": "abc", "endpoints": [""]})
        )));
        assert!(!configured(Some(
            &json!({"pubkey": " ", "endpoints": ["https://x/latest.json"]})
        )));
        assert!(configured(Some(
            &json!({"pubkey": "abc", "endpoints": ["https://x/latest.json"]})
        )));
    }

    /// The shipped config switches the updater on, with this repository's latest release as
    /// the address, and refuses an update file signed for another version than announced.
    #[test]
    fn the_shipped_config_has_it_on() {
        let config: Value =
            serde_json::from_str(include_str!("../tauri.conf.json")).expect("tauri.conf.json");
        let updater = config.pointer("/plugins/updater");
        assert!(configured(updater));
        let updater = updater.unwrap();
        assert_eq!(
            updater["endpoints"],
            json!(["https://github.com/PauloRicardoNeis/Gleaner-Dispatch/releases/latest/download/latest.json"])
        );
        assert_eq!(updater["requireSignedVersion"], json!(true));
        // Only keys tauri-plugin-updater knows (it ignores others without a word).
        let known = [
            "pubkey",
            "endpoints",
            "requireSignedVersion",
            "allowDowngrades",
            "windows",
            "dangerousInsecureTransportProtocol",
            "dangerousAcceptInvalidCerts",
            "dangerousAcceptInvalidHostnames",
        ];
        for key in updater.as_object().unwrap().keys() {
            assert!(known.contains(&key.as_str()), "unknown updater key {key}");
        }
        // And the plugin itself reads it as meant (it would refuse to start otherwise).
        let parsed: tauri_plugin_updater::Config =
            serde_json::from_value(updater.clone()).expect("the updater's own config type");
        assert!(parsed.require_signed_version);
        assert!(!parsed.allow_downgrades);
        assert_eq!(parsed.endpoints.len(), 1);
    }

    fn at(secs: u64) -> SystemTime {
        SystemTime::UNIX_EPOCH + Duration::from_secs(1_800_000_000 + secs)
    }

    #[test]
    fn the_first_check_comes_a_minute_after_the_start_then_daily() {
        let mut checks = Checks::new(at(0));
        assert!(!checks.due(at(0), true));
        assert!(!checks.due(at(59), true));
        assert!(checks.due(at(60), true));
        assert!(!checks.due(at(60), false), "switched off in the settings");
        assert!(checks.begin());
        assert!(!checks.due(at(61), true), "not while one is under way");
        checks.end(at(70), true);
        assert!(!checks.due(at(70 + 24 * 3600 - 1), true));
        assert!(checks.due(at(70 + 24 * 3600), true));
    }

    #[test]
    fn a_failed_check_is_tried_again_after_an_hour() {
        let mut checks = Checks::new(at(0));
        assert!(checks.begin());
        checks.end(at(60), false);
        assert!(!checks.due(at(60 + 3599), true));
        assert!(checks.due(at(60 + 3600), true));
    }

    #[test]
    fn a_check_by_hand_also_moves_the_next_automatic_one() {
        let mut checks = Checks::new(at(0));
        assert!(checks.begin());
        checks.end(at(30), true);
        assert!(!checks.due(at(60), true));
        assert!(checks.due(at(30 + 24 * 3600), true));
    }

    #[test]
    fn only_one_check_at_a_time() {
        let mut checks = Checks::new(at(0));
        assert!(checks.begin());
        assert!(!checks.begin());
        checks.end(at(1), true);
        assert!(checks.begin());
    }

    #[test]
    fn the_thread_wakes_in_time_and_never_sleeps_long() {
        let checks = Checks::new(at(0));
        assert_eq!(checks.wait(at(0)), FIRST_CHECK);
        assert_eq!(checks.wait(at(50)), Duration::from_secs(10));
        assert_eq!(checks.wait(at(500)), Duration::from_secs(1), "overdue");
        let mut checks = Checks::new(at(0));
        checks.begin();
        checks.end(at(60), true);
        assert_eq!(checks.wait(at(60)), LONGEST_WAIT);
    }

    #[test]
    fn a_clock_set_back_does_not_put_the_next_check_off_for_long() {
        let mut checks = Checks::new(at(1000));
        checks.begin();
        // The clock now says it is before the app started.
        checks.end(at(0), false);
        assert!(!checks.due(at(0), true));
        assert!(checks.due(at(1000) + RETRY, true));

        let mut checks = Checks::new(at(0));
        checks.begin();
        checks.end(at(60), true);
        // Set back by two days after a check: the next one would be three days away.
        let set_back = at(60) - 2 * EVERY;
        assert!(checks.due(set_back, true));
    }

    #[test]
    fn a_version_declined_is_asked_about_again_only_by_hand_or_after_a_restart() {
        let mut checks = Checks::new(at(0));
        assert!(checks.should_ask(Trigger::Automatic, "0.2.0"));
        checks.decline("0.2.0");
        assert!(!checks.should_ask(Trigger::Automatic, "0.2.0"));
        assert!(checks.should_ask(Trigger::Manual, "0.2.0"));
        assert!(checks.should_ask(Trigger::Automatic, "0.3.0"));
        // A new start remembers nothing.
        assert!(Checks::new(at(10)).should_ask(Trigger::Automatic, "0.2.0"));
    }

    #[test]
    fn only_a_check_by_hand_reports_nothing_new_or_a_failure() {
        let failed = Outcome::Failed("404 Not Found".into());
        assert_eq!(report(Trigger::Automatic, &Outcome::UpToDate), None);
        assert_eq!(report(Trigger::Automatic, &failed), None);
        let (title, message) = report(Trigger::Manual, &Outcome::UpToDate).unwrap();
        assert_eq!(title, "No update");
        assert!(message.contains("newest version"));
        let (title, message) = report(Trigger::Manual, &failed).unwrap();
        assert_eq!(title, "Could not check for updates");
        assert!(message.contains("404 Not Found"), "{message}");
    }
}
