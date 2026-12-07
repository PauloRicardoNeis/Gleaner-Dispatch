//! The few calls the shell makes to the backend's HTTP API on 127.0.0.1.
//!
//! The shell knows nothing about tasks or plans; it only asks whether dispatch is paused, pauses
//! or resumes it, and asks whether a run is in progress before quitting. Every request says it
//! comes from the desktop app (`X-Gleaner-Client: desktop`), so the backend can tell its events
//! apart from those of the dashboard or the command line.

use std::time::Duration;

use serde_json::Value;

/// The value of the `X-Gleaner-Client` header on every request the shell makes.
pub const CLIENT: &str = "desktop";

pub struct Api {
    base: String,
    agent: ureq::Agent,
}

#[derive(Debug)]
pub struct ApiError(pub String);

impl std::fmt::Display for ApiError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.0)
    }
}

impl std::error::Error for ApiError {}

impl From<ureq::Error> for ApiError {
    fn from(e: ureq::Error) -> Self {
        ApiError(e.to_string())
    }
}

/// How one request ended, by kind (see [`Api::ask`]).
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Reply {
    /// A complete HTTP answer, whatever its status.
    Answered { status: u16, body: String },
    /// Something answered, but not the way a web server does.
    NotHttp(String),
    /// No complete answer: the time ran out, or the connection broke.
    Silent(String),
}

impl Api {
    pub fn new(port: u16, timeout: Duration) -> Self {
        let agent = ureq::Agent::config_builder()
            .timeout_global(Some(timeout))
            // The backend is on this computer: never send its requests through a proxy, even
            // when HTTPS_PROXY and friends are set for everything else.
            .proxy(None)
            .http_status_as_error(false)
            .build()
            .into();
        Api {
            base: format!("http://127.0.0.1:{port}"),
            agent,
        }
    }

    /// One GET: the answer's status and body, whatever the status.
    fn get(&self, path: &str) -> Result<(u16, String), ureq::Error> {
        let mut response = self
            .agent
            .get(format!("{}{path}", self.base))
            .header("X-Gleaner-Client", CLIENT)
            .call()?;
        let status = response.status().as_u16();
        let body = response
            .body_mut()
            .with_config()
            .limit(4 * 1024 * 1024)
            .read_to_string()?;
        Ok((status, body))
    }

    pub fn get_text(&self, path: &str) -> Result<String, ApiError> {
        let (status, body) = self.get(path)?;
        if !(200..300).contains(&status) {
            return Err(ApiError(format!("HTTP {status} from {path}")));
        }
        Ok(body)
    }

    /// One GET whose outcome is kept apart by kind, for telling who is on a port (probe.rs):
    /// an answer, something that is not HTTP at all, or no answer.
    pub fn ask(&self, path: &str) -> Reply {
        match self.get(path) {
            Ok((status, body)) => Reply::Answered { status, body },
            Err(
                e @ (ureq::Error::Protocol(_)
                | ureq::Error::Http(_)
                | ureq::Error::LargeResponseHeader(..)
                | ureq::Error::BodyExceedsLimit(_)),
            ) => Reply::NotHttp(e.to_string()),
            Err(e) => Reply::Silent(e.to_string()),
        }
    }

    pub fn get_json(&self, path: &str) -> Result<Value, ApiError> {
        let text = self.get_text(path)?;
        serde_json::from_str(&text)
            .map_err(|e| ApiError(format!("{path} did not answer JSON: {e}")))
    }

    pub fn post_json(&self, path: &str, body: &Value) -> Result<Value, ApiError> {
        let mut response = self
            .agent
            .post(format!("{}{path}", self.base))
            .header("X-Gleaner-Client", CLIENT)
            .send_json(body)?;
        let status = response.status();
        let text = response.body_mut().read_to_string()?;
        if !status.is_success() {
            return Err(ApiError(format!(
                "HTTP {} from {path}: {}",
                status.as_u16(),
                text.chars().take(300).collect::<String>()
            )));
        }
        serde_json::from_str(&text)
            .map_err(|e| ApiError(format!("{path} did not answer JSON: {e}")))
    }

    /// True when "pause everything" is on.
    pub fn paused(&self) -> Result<bool, ApiError> {
        paused_from(&self.get_json("/api/dispatch")?)
    }

    /// Switches "pause everything" on or off and returns the new state.
    pub fn set_paused(&self, paused: bool) -> Result<bool, ApiError> {
        let path = if paused {
            "/api/dispatch/pause"
        } else {
            "/api/dispatch/resume"
        };
        let body = if paused {
            serde_json::json!({ "reason": "from the desktop app" })
        } else {
            serde_json::json!({})
        };
        paused_from(&self.post_json(path, &body)?)
    }

    /// How many runs are queued or running right now.
    pub fn active_runs(&self) -> Result<usize, ApiError> {
        Ok(count_active(&self.get_json("/api/runs?limit=200")?))
    }
}

fn paused_from(dispatch: &Value) -> Result<bool, ApiError> {
    dispatch
        .get("paused")
        .and_then(Value::as_bool)
        .ok_or_else(|| ApiError("/api/dispatch did not say whether it is paused".into()))
}

/// Counts runs whose status is queued or running. The run list is newest first, and a run
/// that is still going is always among the newest, so the first 200 are enough.
pub fn count_active(runs: &Value) -> usize {
    runs.as_array()
        .map(|list| {
            list.iter()
                .filter(|run| {
                    matches!(
                        run.get("status").and_then(Value::as_str),
                        Some("queued" | "running" | "QUEUED" | "RUNNING")
                    )
                })
                .count()
        })
        .unwrap_or(0)
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn reads_pause_state() {
        assert!(paused_from(&json!({"paused": true, "mode": "dry-run"})).unwrap());
        assert!(!paused_from(&json!({"paused": false})).unwrap());
        assert!(paused_from(&json!({})).is_err());
    }

    #[test]
    fn counts_queued_and_running_runs_only() {
        let runs = json!([
            {"id": 3, "status": "running"},
            {"id": 2, "status": "queued"},
            {"id": 1, "status": "succeeded"},
            {"id": 0, "status": "failed"}
        ]);
        assert_eq!(count_active(&runs), 2);
        assert_eq!(count_active(&json!([])), 0);
        assert_eq!(count_active(&json!({"error": "x"})), 0);
    }
}
