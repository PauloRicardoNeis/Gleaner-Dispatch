//! "Check for updates", wired but off.
//!
//! Tauri's updater needs two things that are not in the repository: an address that answers
//! with the newest version (`plugins.updater.endpoints` in tauri.conf.json) and the public key
//! that update files are signed with (`plugins.updater.pubkey`). Until both are there, the
//! updater is not started and the tray has no "Check for updates" item. docs/desktop.md says
//! how to switch it on.

use serde_json::Value;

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

    #[test]
    fn the_shipped_config_has_it_off() {
        let config: Value =
            serde_json::from_str(include_str!("../tauri.conf.json")).expect("tauri.conf.json");
        assert!(!configured(config.pointer("/plugins/updater")));
    }
}
