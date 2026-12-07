//! Shows a system notification and, if the owner clicks it, calls back.
//!
//! Each notification that waits for a click waits on a thread of its own, because every
//! system's "wait for the click" blocks. At most [`MAX_WAITING`] wait at once; past that a
//! notification is still shown, but a click on it does nothing. Waiting threads end when the
//! notification is clicked or dismissed, or with the app.
//!
//! Where nothing can show notifications (a Linux desktop without a notification service, such
//! as the CI machines), showing fails quietly and is written to the desktop log.

use std::sync::atomic::{AtomicUsize, Ordering};

use crate::notices;

const MAX_WAITING: usize = 8;
const TITLE_CHARS: usize = 80;
const BODY_CHARS: usize = 240;

static WAITING: AtomicUsize = AtomicUsize::new(0);

/// Linux notification services read a few HTML tags in the body; elsewhere text is shown as is.
const ESCAPE_MARKUP: bool = cfg!(all(unix, not(target_os = "macos")));

/// Shows a notification. `identifier` is the app's identifier (com.gleanerdispatch.desktop),
/// which Windows and macOS use to say which app the notification comes from.
pub fn show(
    identifier: &str,
    title: &str,
    body: &str,
    on_click: Option<Box<dyn FnOnce() + Send + 'static>>,
) {
    // The title says what happened without any task text, so it can go in the log.
    log::info!("notification: {title}");
    let mut notification = notify_rust::Notification::new();
    notification
        .appname("Gleaner Dispatch")
        .summary(&notices::clean(title, TITLE_CHARS, false))
        .body(&notices::clean(body, BODY_CHARS, ESCAPE_MARKUP));
    // An installed app has its own identity on Windows (the installer registers it with the
    // Start menu shortcut) and on macOS (its bundle). A development build has neither, and
    // shows its notifications as the system's own, as Tauri's notification plugin does.
    let installed = !cfg!(debug_assertions);
    #[cfg(windows)]
    if installed {
        notification.app_id(identifier);
    }
    #[cfg(target_os = "macos")]
    if installed {
        static ONCE: std::sync::Once = std::sync::Once::new();
        let identifier = identifier.to_string();
        ONCE.call_once(move || {
            let _ = notify_rust::set_application(&identifier);
        });
    }
    #[cfg(all(unix, not(target_os = "macos")))]
    if on_click.is_some() {
        // Most Linux notification services only report a click on the body when the
        // notification offers a "default" action.
        notification.action("default", "Open");
    }
    let _ = (identifier, installed);

    let wait = match on_click {
        Some(on_click) if WAITING.fetch_add(1, Ordering::SeqCst) < MAX_WAITING => Some(on_click),
        Some(_) => {
            WAITING.fetch_sub(1, Ordering::SeqCst);
            None
        }
        None => None,
    };
    let Some(on_click) = wait else {
        if let Err(e) = notification.show() {
            log::warn!("could not show a notification: {e}");
        }
        return;
    };
    let started = std::thread::Builder::new()
        .name("notification".into())
        .spawn(move || {
            match notification.show() {
                Ok(handle) => handle.wait_for_action(|action| {
                    if action != "__closed" {
                        on_click();
                    }
                }),
                Err(e) => log::warn!("could not show a notification: {e}"),
            }
            WAITING.fetch_sub(1, Ordering::SeqCst);
        });
    if let Err(e) = started {
        WAITING.fetch_sub(1, Ordering::SeqCst);
        log::warn!("could not start a notification thread: {e}");
    }
}
