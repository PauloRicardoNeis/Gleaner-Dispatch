//! The tray icon and its menu. The menu's words come from [`labels`], which needs no tray to
//! test; [`Tray`] only puts them on the real menu items.

use tauri::menu::{Menu, MenuItem, PredefinedMenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIcon, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Runtime};

use crate::supervisor::Phase;

/// Menu item ids.
pub mod ids {
    pub const STATUS: &str = "status";
    pub const OPEN: &str = "open";
    pub const PAUSE: &str = "pause";
    pub const LOGS: &str = "open-logs";
    pub const CONFIG: &str = "open-config";
    pub const QUIT: &str = "quit";
}

/// What the menu says right now.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Labels {
    /// The line that says what runs where.
    pub status: String,
    pub pause: String,
    pub pause_enabled: bool,
    /// The tray icon's tooltip.
    pub tooltip: String,
}

/// The menu's words for a phase and the pause state (None when it is not known yet).
pub fn labels(phase: &Phase, paused: Option<bool>) -> Labels {
    let status = match phase {
        Phase::Starting { port } => format!("Starting on port {port}…"),
        Phase::Running { port } => format!("Running on port {port}"),
        Phase::Attached { port, .. } => {
            format!("Attached to the copy on port {port} (started elsewhere)")
        }
        Phase::Failed { .. } => "Not running: open the window to see why".to_string(),
        Phase::Stopping => "Stopping…".to_string(),
        Phase::Stopped => "Stopped".to_string(),
    };
    let serving = phase.serving_port().is_some();
    let (pause, pause_enabled) = match (serving, paused) {
        (true, Some(true)) => ("Resume dispatch", true),
        (true, Some(false)) => ("Pause all", true),
        _ => ("Pause all", false),
    };
    let tooltip = match (phase, paused) {
        (_, Some(true)) if serving => format!("Gleaner Dispatch: paused. {status}"),
        _ => format!("Gleaner Dispatch: {status}"),
    };
    Labels {
        status,
        pause: pause.to_string(),
        pause_enabled,
        tooltip,
    }
}

/// The real tray and the menu items whose words change.
pub struct Tray<R: Runtime> {
    icon: TrayIcon<R>,
    status: MenuItem<R>,
    pause: MenuItem<R>,
}

impl<R: Runtime> Tray<R> {
    /// Builds the tray. Clicks on menu items and on the icon go to the two handlers.
    pub fn build(
        app: &AppHandle<R>,
        on_menu: impl Fn(&AppHandle<R>, &str) + Send + Sync + 'static,
        on_icon_click: impl Fn(&AppHandle<R>) + Send + Sync + 'static,
    ) -> tauri::Result<Tray<R>> {
        let first = labels(&Phase::Starting { port: 0 }, None);
        let status = MenuItem::with_id(app, ids::STATUS, &first.status, false, None::<&str>)?;
        let pause = MenuItem::with_id(app, ids::PAUSE, &first.pause, false, None::<&str>)?;
        let menu = Menu::with_items(
            app,
            &[
                &status,
                &PredefinedMenuItem::separator(app)?,
                &MenuItem::with_id(app, ids::OPEN, "Open Gleaner Dispatch", true, None::<&str>)?,
                &pause,
                &PredefinedMenuItem::separator(app)?,
                &MenuItem::with_id(app, ids::LOGS, "Open log folder", true, None::<&str>)?,
                &MenuItem::with_id(app, ids::CONFIG, "Open config folder", true, None::<&str>)?,
                &PredefinedMenuItem::separator(app)?,
                &MenuItem::with_id(app, ids::QUIT, "Quit Gleaner Dispatch", true, None::<&str>)?,
            ],
        )?;
        let mut builder = TrayIconBuilder::with_id("main")
            .menu(&menu)
            .tooltip(&first.tooltip)
            .show_menu_on_left_click(false)
            .on_menu_event(move |app, event| on_menu(app, event.id().as_ref()))
            .on_tray_icon_event(move |tray, event| {
                if let TrayIconEvent::Click {
                    button: MouseButton::Left,
                    button_state: MouseButtonState::Up,
                    ..
                } = event
                {
                    on_icon_click(tray.app_handle());
                }
            });
        if let Some(icon) = app.default_window_icon() {
            builder = builder.icon(icon.clone());
        }
        let icon = builder.build(app)?;
        Ok(Tray {
            icon,
            status,
            pause,
        })
    }

    pub fn show(&self, labels: &Labels) {
        let _ = self.status.set_text(&labels.status);
        let _ = self.pause.set_text(&labels.pause);
        let _ = self.pause.set_enabled(labels.pause_enabled);
        let _ = self.icon.set_tooltip(Some(&labels.tooltip));
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::probe::GleanerInfo;

    #[test]
    fn running_shows_the_port_and_the_real_pause_state() {
        let l = labels(&Phase::Running { port: 8080 }, Some(false));
        assert_eq!(l.status, "Running on port 8080");
        assert_eq!((l.pause.as_str(), l.pause_enabled), ("Pause all", true));
        let l = labels(&Phase::Running { port: 8080 }, Some(true));
        assert_eq!(
            (l.pause.as_str(), l.pause_enabled),
            ("Resume dispatch", true)
        );
        assert!(l.tooltip.contains("paused"));
    }

    #[test]
    fn attached_says_so() {
        let l = labels(
            &Phase::Attached {
                port: 8091,
                info: GleanerInfo::default(),
            },
            Some(false),
        );
        assert_eq!(
            l.status,
            "Attached to the copy on port 8091 (started elsewhere)"
        );
        assert!(l.pause_enabled);
    }

    #[test]
    fn pause_is_greyed_out_until_the_state_is_known_and_a_backend_answers() {
        assert!(!labels(&Phase::Running { port: 1 }, None).pause_enabled);
        assert!(!labels(&Phase::Starting { port: 1 }, Some(false)).pause_enabled);
        assert!(!labels(&Phase::Failed { reason: "x".into() }, Some(true)).pause_enabled);
        assert_eq!(
            labels(&Phase::Failed { reason: "x".into() }, None).status,
            "Not running: open the window to see why"
        );
    }
}
