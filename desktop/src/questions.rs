//! What the app asks before it stops the backend it started: on Quit, and before it installs
//! an update. Both end any run in progress, so both say so the same way.
//!
//! `active` is how many runs are in progress, or None when the backend could not be asked:
//! then the owner is told that one may be, because a run nobody could see would otherwise be
//! ended without a word. A backend the app did not start is never stopped, and counts as 0.

/// A question with two buttons.
#[derive(Debug, PartialEq, Eq)]
pub struct Question {
    pub title: &'static str,
    pub message: String,
    /// The words on the button that goes ahead.
    pub yes: &'static str,
    /// The words on the button that does not.
    pub no: &'static str,
    /// True when going ahead ends (or may end) a run: the dialog is shown as a warning.
    pub warns: bool,
}

const WHAT_STOPPING_DOES: &str = "stops the backend, and with it every agent it started: the run \
     ends as failed (\"interrupted\") and its half-done work stays in its worktree.";

/// The sentence about runs in progress, if there may be any.
fn runs(active: Option<usize>) -> Option<String> {
    match active {
        Some(0) => None,
        Some(1) => Some("A run is in progress.".to_string()),
        Some(n) => Some(format!("{n} runs are in progress.")),
        None => {
            Some("The backend did not say whether a run is in progress, so one may be.".to_string())
        }
    }
}

/// What Quit asks, if anything: only when a run is (or may be) in progress.
pub fn quit(active: Option<usize>) -> Option<Question> {
    let first = runs(active)?;
    Some(Question {
        title: "Quit Gleaner Dispatch?",
        message: format!("{first} Quitting {WHAT_STOPPING_DOES}\n\nQuit anyway?"),
        yes: if active.is_some() {
            "Quit and stop the run"
        } else {
            "Quit anyway"
        },
        no: "Keep running",
        warns: true,
    })
}

/// What the app asks before it installs `version`. Always asked: nothing installs silently.
pub fn update(version: &str, active: Option<usize>) -> Question {
    let ready = format!("Gleaner Dispatch {version} is ready.");
    match runs(active) {
        None => Question {
            title: "Update Gleaner Dispatch?",
            message: format!("{ready} Install and restart?"),
            yes: "Install and restart",
            no: "Not now",
            warns: false,
        },
        Some(first) => Question {
            title: "Update Gleaner Dispatch?",
            message: format!(
                "{ready}\n\n{first} Installing {WHAT_STOPPING_DOES}\n\nInstall and restart anyway?"
            ),
            yes: if active.is_some() {
                "Install and stop the run"
            } else {
                "Install anyway"
            },
            no: "Not now",
            warns: true,
        },
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn quit_asks_when_a_run_is_in_progress_or_may_be() {
        assert_eq!(quit(Some(0)), None);

        let one = quit(Some(1)).unwrap();
        assert!(
            one.message.starts_with("A run is in progress."),
            "{}",
            one.message
        );
        assert_eq!(one.yes, "Quit and stop the run");
        assert_eq!(one.no, "Keep running");
        let three = quit(Some(3)).unwrap();
        assert!(
            three.message.starts_with("3 runs are in progress."),
            "{}",
            three.message
        );

        // The backend could not be asked: that is not the same as "no run".
        let unknown = quit(None).unwrap();
        assert!(unknown
            .message
            .contains("did not say whether a run is in progress"));
        assert!(unknown.message.contains("Quitting stops the backend"));
        assert_eq!(unknown.yes, "Quit anyway");
    }

    #[test]
    fn the_update_question_names_the_version_and_any_run_it_would_stop() {
        let idle = update("0.2.0", Some(0));
        assert_eq!(
            idle.message,
            "Gleaner Dispatch 0.2.0 is ready. Install and restart?"
        );
        assert_eq!((idle.yes, idle.no), ("Install and restart", "Not now"));
        assert!(!idle.warns);

        let busy = update("0.2.0", Some(2));
        assert!(busy.message.starts_with("Gleaner Dispatch 0.2.0 is ready."));
        assert!(busy.message.contains("2 runs are in progress."));
        assert!(busy.message.contains("Installing stops the backend"));
        assert_eq!(busy.yes, "Install and stop the run");
        assert!(busy.warns);

        let unknown = update("0.2.0", None);
        assert!(unknown
            .message
            .contains("did not say whether a run is in progress"));
        assert_eq!(unknown.yes, "Install anyway");
    }
}
