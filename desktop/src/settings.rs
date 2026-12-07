//! The shell's own settings and memory, each one small JSON file in the home folder:
//!
//! - `desktop-settings.json`: what the owner chooses (preferred port; later notifications and
//!   start at sign-in). Fine to edit by hand while the app is closed.
//! - `desktop-state.json`: what the app remembers for itself (that it has explained the tray).
//!
//! Both are written atomically: to a scratch file next to them, flushed to disk, then renamed
//! over the old one, so a crash mid-write leaves the old file whole. Both are read tolerantly: a
//! field that is missing or of the wrong kind takes its default, unknown fields are ignored,
//! and a file that is not JSON at all is kept aside as `<name>.damaged` and replaced by defaults.

use std::fs;
use std::io::{self, Write};
use std::path::{Path, PathBuf};

use serde_json::{json, Map, Value};

pub const SETTINGS_FILE: &str = "desktop-settings.json";
pub const STATE_FILE: &str = "desktop-state.json";

/// What the owner chooses.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct Settings {
    /// The port to use when `GLEANER_PORT` is not set; None means 8080.
    pub port: Option<u16>,
}

impl Settings {
    pub fn from_json(object: &Map<String, Value>) -> Self {
        Settings {
            port: object
                .get("port")
                .and_then(Value::as_u64)
                .and_then(|p| u16::try_from(p).ok())
                .filter(|p| *p != 0),
        }
    }

    pub fn to_json(&self) -> Value {
        json!({ "port": self.port })
    }
}

/// What the app remembers for itself.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct State {
    /// True once the owner was told that closing the window keeps the app in the tray.
    pub tray_hint_shown: bool,
}

impl State {
    pub fn from_json(object: &Map<String, Value>) -> Self {
        State {
            tray_hint_shown: object
                .get("trayHintShown")
                .and_then(Value::as_bool)
                .unwrap_or(false),
        }
    }

    pub fn to_json(&self) -> Value {
        json!({ "trayHintShown": self.tray_hint_shown })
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
    let scratch = with_suffix(path, &format!(".{}.tmp", std::process::id()));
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

pub fn load_state(home: &Path) -> State {
    State::from_json(&read_object(&home.join(STATE_FILE)))
}

pub fn save_state(home: &Path, state: &State) -> io::Result<()> {
    write_object(&home.join(STATE_FILE), &state.to_json())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_missing_file_gives_defaults() {
        let tmp = tempfile::tempdir().unwrap();
        assert_eq!(load_settings(tmp.path()), Settings::default());
        assert_eq!(load_state(tmp.path()), State::default());
    }

    #[test]
    fn saves_and_loads() {
        let tmp = tempfile::tempdir().unwrap();
        let home = tmp.path().join("Configurações do João");
        save_settings(&home, &Settings { port: Some(8091) }).unwrap();
        save_state(
            &home,
            &State {
                tray_hint_shown: true,
            },
        )
        .unwrap();
        assert_eq!(load_settings(&home), Settings { port: Some(8091) });
        assert!(load_state(&home).tray_hint_shown);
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
        save_settings(tmp.path(), &Settings { port: Some(9000) }).unwrap();
        let saved: Value = serde_json::from_str(&fs::read_to_string(&path).unwrap()).unwrap();
        assert_eq!(saved["port"], 9000);
        assert_eq!(saved["fromTheFuture"]["x"], 1);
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
        save_settings(tmp.path(), &Settings { port: Some(8080) }).unwrap();
        assert_eq!(load_settings(tmp.path()).port, Some(8080));
    }
}
