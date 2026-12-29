//! The shell's own settings and memory, each one small JSON file in the home folder:
//!
//! - `desktop-settings.json`: what the owner chooses (preferred port, which notifications to
//!   show, whether to look for updates by itself). Fine to edit by hand while the app is closed.
//! - `desktop-state.json`: what the app remembers for itself (that it has explained the tray,
//!   and the last event of each backend it has already turned into notifications).
//!
//! Both are written atomically: to a scratch file next to them, flushed to disk, then renamed
//! over the old one, so a crash mid-write leaves the old file whole. Both are read tolerantly: a
//! field that is missing or of the wrong kind takes its default, unknown fields are ignored,
//! and a file that is not JSON at all is kept aside as `<name>.damaged` and replaced by defaults.
//!
//! `desktop-state.json` is changed from more than one thread (the window's, and the one that
//! follows the event log), so it has one owner, [`StateStore`]: every change is a whole
//! "read, alter, write" done in one turn, and no change can undo another.

use std::fs;
use std::io::{self, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Mutex;

use serde_json::{json, Map, Value};

use crate::notices::Kind;

pub const SETTINGS_FILE: &str = "desktop-settings.json";
pub const STATE_FILE: &str = "desktop-state.json";

/// What the owner chooses.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct Settings {
    /// The port to use when `GLEANER_PORT` is not set; None means 8080.
    pub port: Option<u16>,
    /// Kinds of notification switched off in the tray; every kind is on unless listed here.
    pub notifications_off: Vec<Kind>,
    /// The last choice made with the tray's "Start at sign-in", or true once the app switched
    /// it on by default (None: neither yet). The system's own entry decides what happens at
    /// sign-in; see sign_in.rs.
    pub start_at_sign_in: Option<bool>,
    /// True when the owner switched the automatic update check off (`"checkForUpdates":
    /// false`); it is on unless switched off. The tray's "Check for updates…" works either way.
    pub update_checks_off: bool,
}

impl Settings {
    pub fn from_json(object: &Map<String, Value>) -> Self {
        let notifications = object.get("notifications").and_then(Value::as_object);
        Settings {
            port: object
                .get("port")
                .and_then(Value::as_u64)
                .and_then(|p| u16::try_from(p).ok())
                .filter(|p| *p != 0),
            start_at_sign_in: object.get("startAtSignIn").and_then(Value::as_bool),
            update_checks_off: object.get("checkForUpdates").and_then(Value::as_bool)
                == Some(false),
            notifications_off: Kind::ALL
                .into_iter()
                .filter(|kind| {
                    notifications
                        .and_then(|n| n.get(kind.key()))
                        .and_then(Value::as_bool)
                        == Some(false)
                })
                .collect(),
        }
    }

    pub fn to_json(&self) -> Value {
        let notifications: Map<String, Value> = Kind::ALL
            .into_iter()
            .map(|kind| (kind.key().to_string(), Value::Bool(self.notifies(kind))))
            .collect();
        json!({
            "port": self.port,
            "notifications": notifications,
            "startAtSignIn": self.start_at_sign_in,
            "checkForUpdates": self.checks_for_updates(),
        })
    }

    /// Whether the app looks for a newer version by itself.
    pub fn checks_for_updates(&self) -> bool {
        !self.update_checks_off
    }

    pub fn notifies(&self, kind: Kind) -> bool {
        !self.notifications_off.contains(&kind)
    }

    pub fn set_notifies(&mut self, kind: Kind, on: bool) {
        self.notifications_off.retain(|k| *k != kind);
        if !on {
            self.notifications_off.push(kind);
        }
    }
}

/// What the app remembers for itself.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct State {
    /// True once the owner was told that closing the window keeps the app in the tray.
    pub tray_hint_shown: bool,
    /// For each backend (by its data folder), the id of the last event already handled.
    pub event_cursors: Map<String, Value>,
}

impl State {
    pub fn from_json(object: &Map<String, Value>) -> Self {
        State {
            tray_hint_shown: object
                .get("trayHintShown")
                .and_then(Value::as_bool)
                .unwrap_or(false),
            event_cursors: object
                .get("eventCursors")
                .and_then(Value::as_object)
                .map(|cursors| {
                    cursors
                        .iter()
                        .filter(|(_, id)| id.as_i64().is_some())
                        .map(|(k, v)| (k.clone(), v.clone()))
                        .collect()
                })
                .unwrap_or_default(),
        }
    }

    pub fn to_json(&self) -> Value {
        json!({ "trayHintShown": self.tray_hint_shown, "eventCursors": self.event_cursors })
    }

    pub fn event_cursor(&self, backend: &str) -> Option<i64> {
        self.event_cursors.get(backend).and_then(Value::as_i64)
    }
}

/// Reads a JSON object from a file. A missing file gives an empty object; a damaged one is moved
/// aside to `<name>.damaged` (replacing an older one) and also gives an empty object.
pub fn read_object(path: &Path) -> Map<String, Value> {
    let text = match fs::read(path) {
        Ok(bytes) => bytes,
        Err(_) => return Map::new(),
    };
    match serde_json::from_slice::<Value>(&text) {
        Ok(Value::Object(object)) => object,
        _ => {
            let aside = with_suffix(path, ".damaged");
            log::warn!(
                "{} is not a JSON object; it was moved to {} and defaults are used",
                path.display(),
                aside.display()
            );
            let _ = fs::rename(path, aside);
            Map::new()
        }
    }
}

/// Writes JSON to a file atomically, keeping fields this version does not know (written by a
/// newer version, or by hand) as they were.
pub fn write_object(path: &Path, known: &Value) -> io::Result<()> {
    let mut object = read_object_quietly(path);
    if let Value::Object(fields) = known {
        for (key, value) in fields {
            object.insert(key.clone(), value.clone());
        }
    }
    let mut text =
        serde_json::to_string_pretty(&Value::Object(object)).map_err(io::Error::other)?;
    text.push('\n');
    write_atomically(path, text.as_bytes())
}

fn read_object_quietly(path: &Path) -> Map<String, Value> {
    match fs::read(path)
        .ok()
        .and_then(|bytes| serde_json::from_slice::<Value>(&bytes).ok())
    {
        Some(Value::Object(object)) => object,
        _ => Map::new(),
    }
}

pub fn write_atomically(path: &Path, bytes: &[u8]) -> io::Result<()> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent)?;
    }
    // A name of its own for every write, so two writes at once never share a scratch file.
    static WRITES: AtomicU64 = AtomicU64::new(0);
    let scratch = with_suffix(
        path,
        &format!(
            ".{}-{}.tmp",
            std::process::id(),
            WRITES.fetch_add(1, Ordering::Relaxed)
        ),
    );
    let result = (|| {
        let mut file = fs::File::create(&scratch)?;
        file.write_all(bytes)?;
        file.sync_all()?;
        drop(file);
        fs::rename(&scratch, path)
    })();
    if result.is_err() {
        let _ = fs::remove_file(&scratch);
    }
    result
}

fn with_suffix(path: &Path, suffix: &str) -> PathBuf {
    let mut name = path.file_name().unwrap_or_default().to_os_string();
    name.push(suffix);
    path.with_file_name(name)
}

pub fn load_settings(home: &Path) -> Settings {
    Settings::from_json(&read_object(&home.join(SETTINGS_FILE)))
}

pub fn save_settings(home: &Path, settings: &Settings) -> io::Result<()> {
    write_object(&home.join(SETTINGS_FILE), &settings.to_json())
}

/// The one owner of `desktop-state.json`. Shared by everything in the app that remembers
/// something there.
pub struct StateStore {
    path: PathBuf,
    /// Held for the whole of a read or of a "read, alter, write".
    turn: Mutex<()>,
}

impl StateStore {
    /// The store of the state file in `home`.
    pub fn new(home: &Path) -> Self {
        StateStore {
            path: home.join(STATE_FILE),
            turn: Mutex::new(()),
        }
    }

    /// The state as saved now.
    pub fn read(&self) -> State {
        let _turn = self.turn.lock().unwrap_or_else(|e| e.into_inner());
        self.load()
    }

    /// Changes the state: reads what is saved, lets `change` alter it, and saves the result
    /// (unless nothing changed), all in one turn. Returns the state as it is afterwards.
    pub fn update(&self, change: impl FnOnce(&mut State)) -> io::Result<State> {
        let _turn = self.turn.lock().unwrap_or_else(|e| e.into_inner());
        let before = self.load();
        let mut after = before.clone();
        change(&mut after);
        if after != before {
            write_object(&self.path, &after.to_json())?;
        }
        Ok(after)
    }

    fn load(&self) -> State {
        State::from_json(&read_object(&self.path))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_missing_file_gives_defaults() {
        let tmp = tempfile::tempdir().unwrap();
        assert_eq!(load_settings(tmp.path()), Settings::default());
        assert_eq!(StateStore::new(tmp.path()).read(), State::default());
    }

    #[test]
    fn saves_and_loads() {
        let tmp = tempfile::tempdir().unwrap();
        let home = tmp.path().join("Configurações do João");
        save_settings(
            &home,
            &Settings {
                port: Some(8091),
                ..Default::default()
            },
        )
        .unwrap();
        let state = StateStore::new(&home);
        state.update(|s| s.tray_hint_shown = true).unwrap();
        assert_eq!(
            load_settings(&home),
            Settings {
                port: Some(8091),
                ..Default::default()
            }
        );
        assert!(state.read().tray_hint_shown);
        assert!(StateStore::new(&home).read().tray_hint_shown);
        // No scratch files are left.
        assert_eq!(fs::read_dir(&home).unwrap().count(), 2);
    }

    #[test]
    fn wrong_kinds_take_defaults_and_unknown_fields_survive_a_save() {
        let tmp = tempfile::tempdir().unwrap();
        let path = tmp.path().join(SETTINGS_FILE);
        fs::write(&path, r#"{"port": "eighty", "fromTheFuture": {"x": 1}}"#).unwrap();
        let settings = load_settings(tmp.path());
        assert_eq!(settings.port, None);
        save_settings(
            tmp.path(),
            &Settings {
                port: Some(9000),
                ..Default::default()
            },
        )
        .unwrap();
        let saved: Value = serde_json::from_str(&fs::read_to_string(&path).unwrap()).unwrap();
        assert_eq!(saved["port"], 9000);
        assert_eq!(saved["fromTheFuture"]["x"], 1);
    }

    #[test]
    fn notifications_are_on_unless_switched_off() {
        let tmp = tempfile::tempdir().unwrap();
        let mut settings = load_settings(tmp.path());
        assert!(Kind::ALL.into_iter().all(|kind| settings.notifies(kind)));
        settings.set_notifies(Kind::Sources, false);
        settings.set_notifies(Kind::Sources, false);
        settings.set_notifies(Kind::Pause, false);
        settings.set_notifies(Kind::Pause, true);
        save_settings(tmp.path(), &settings).unwrap();
        let loaded = load_settings(tmp.path());
        assert!(!loaded.notifies(Kind::Sources));
        assert!(loaded.notifies(Kind::Pause) && loaded.notifies(Kind::Runs));
        let saved: Value =
            serde_json::from_str(&fs::read_to_string(tmp.path().join(SETTINGS_FILE)).unwrap())
                .unwrap();
        assert_eq!(saved["notifications"]["sources"], false);
        assert_eq!(saved["notifications"]["runs"], true);
        assert_eq!(saved["startAtSignIn"], Value::Null);
        let mut settings = loaded;
        settings.start_at_sign_in = Some(true);
        save_settings(tmp.path(), &settings).unwrap();
        assert_eq!(load_settings(tmp.path()).start_at_sign_in, Some(true));
        // A hand-written "no" in a form other than false leaves the kind on.
        let object = json!({"notifications": {"runs": "no", "review": false}});
        let settings = Settings::from_json(object.as_object().unwrap());
        assert!(settings.notifies(Kind::Runs) && !settings.notifies(Kind::Review));
    }

    #[test]
    fn update_checks_are_on_unless_switched_off() {
        let tmp = tempfile::tempdir().unwrap();
        let settings = load_settings(tmp.path());
        assert!(settings.checks_for_updates());
        save_settings(tmp.path(), &settings).unwrap();
        let saved: Value =
            serde_json::from_str(&fs::read_to_string(tmp.path().join(SETTINGS_FILE)).unwrap())
                .unwrap();
        assert_eq!(saved["checkForUpdates"], true);
        save_settings(
            tmp.path(),
            &Settings {
                update_checks_off: true,
                ..settings
            },
        )
        .unwrap();
        assert!(!load_settings(tmp.path()).checks_for_updates());
        // Only a real false switches it off.
        for (text, on) in [
            (r#"{"checkForUpdates": false}"#, false),
            (r#"{"checkForUpdates": "no"}"#, true),
            (r#"{"checkForUpdates": null}"#, true),
        ] {
            let object = serde_json::from_str::<Value>(text).unwrap();
            let settings = Settings::from_json(object.as_object().unwrap());
            assert_eq!(settings.checks_for_updates(), on, "{text}");
        }
    }

    #[test]
    fn event_cursors_are_kept_per_backend() {
        let tmp = tempfile::tempdir().unwrap();
        let store = StateStore::new(tmp.path());
        assert_eq!(store.read().event_cursor("C:\\Users\\João\\data"), None);
        let after = store
            .update(|state| {
                state
                    .event_cursors
                    .insert("C:\\Users\\João\\data".into(), json!(41));
            })
            .unwrap();
        assert_eq!(after.event_cursor("C:\\Users\\João\\data"), Some(41));
        let loaded = StateStore::new(tmp.path()).read();
        assert_eq!(loaded.event_cursor("C:\\Users\\João\\data"), Some(41));
        assert!(!loaded.tray_hint_shown);
        let object = json!({"eventCursors": {"a": "x", "b": 3}});
        let state = State::from_json(object.as_object().unwrap());
        assert_eq!(
            (state.event_cursor("a"), state.event_cursor("b")),
            (None, Some(3))
        );
    }

    /// The window's thread and the event follower change different fields at the same time;
    /// neither may write back an older copy of the other's field.
    #[test]
    fn changes_from_several_threads_never_undo_each_other() {
        let tmp = tempfile::tempdir().unwrap();
        let store = std::sync::Arc::new(StateStore::new(tmp.path()));
        let threads: Vec<_> = (0..4)
            .map(|t| {
                let store = store.clone();
                std::thread::spawn(move || {
                    for i in 1..=25 {
                        store
                            .update(|state| {
                                state.event_cursors.insert(format!("backend {t}"), json!(i));
                                if t == 0 && i == 10 {
                                    state.tray_hint_shown = true;
                                }
                            })
                            .unwrap();
                    }
                })
            })
            .collect();
        for thread in threads {
            thread.join().unwrap();
        }
        let state = StateStore::new(tmp.path()).read();
        assert!(state.tray_hint_shown);
        for t in 0..4 {
            assert_eq!(state.event_cursor(&format!("backend {t}")), Some(25));
        }
        // No scratch files are left, and nothing was taken for damaged.
        assert_eq!(fs::read_dir(tmp.path()).unwrap().count(), 1);
    }

    #[test]
    fn a_change_that_changes_nothing_writes_nothing() {
        let tmp = tempfile::tempdir().unwrap();
        let store = StateStore::new(tmp.path());
        store.update(|state| state.tray_hint_shown = false).unwrap();
        assert!(!tmp.path().join(STATE_FILE).exists());
    }

    #[test]
    fn an_out_of_range_port_is_ignored() {
        let object = serde_json::from_str::<Value>(r#"{"port": 70000}"#).unwrap();
        assert_eq!(Settings::from_json(object.as_object().unwrap()).port, None);
    }

    #[test]
    fn a_damaged_file_is_kept_aside_and_defaults_are_used() {
        let tmp = tempfile::tempdir().unwrap();
        let path = tmp.path().join(SETTINGS_FILE);
        fs::write(&path, "{\"port\": 80").unwrap();
        assert_eq!(load_settings(tmp.path()), Settings::default());
        assert!(!path.exists());
        assert_eq!(
            fs::read_to_string(tmp.path().join("desktop-settings.json.damaged")).unwrap(),
            "{\"port\": 80"
        );
        save_settings(
            tmp.path(),
            &Settings {
                port: Some(8080),
                ..Default::default()
            },
        )
        .unwrap();
        assert_eq!(load_settings(tmp.path()).port, Some(8080));
    }
}
