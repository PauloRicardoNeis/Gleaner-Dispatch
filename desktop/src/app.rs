//! Puts the pieces together: one backend (supervisor), one window, one tray.
//!
//! The page in the window gets no access to the app at all: no Tauri command is exposed and no
//! capability is granted (tauri.conf.json has an empty list), so neither the dashboard nor the
//! start-up page can call into the shell. The start-up page's buttons are plain links that the
//! shell catches before they load (see navigation.rs).

use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::Duration;

use tauri::webview::NewWindowResponse;
use tauri::{
    AppHandle, Manager, RunEvent, Url, WebviewUrl, WebviewWindowBuilder, WindowEvent, Wry,
};
use tauri_plugin_dialog::{DialogExt, MessageDialogButtons, MessageDialogKind};
use tauri_plugin_opener::OpenerExt;
use tauri_plugin_window_state::StateFlags;

use crate::api::Api;
use crate::args::Args;
use crate::folders::{self, Which};
use crate::follower::Follower;
use crate::home::{self, Home, HomeEnv};
use crate::navigation::{self, Decision, ShellAction};
use crate::settings::{Settings, StateStore};
use crate::sign_in::{self, SignIn};
use crate::supervisor::{Config, Phase, Supervisor};
use crate::tray::{self, Tray};
use crate::{desktop_log, logfile, notify, port, resources, settings, status_page, updates};

const WINDOW: &str = "main";
const API_TIMEOUT: Duration = Duration::from_secs(10);
/// How often the tray asks the backend whether dispatch is paused.
const PAUSE_POLL: Duration = Duration::from_secs(10);
/// How often the backend's event log is read for notifications.
const EVENT_POLL: Duration = Duration::from_secs(15);
/// How long Quit waits for the backend to shut down by itself before forcing it.
const STOP_GRACE: Duration = Duration::from_secs(25);

/// The shell's state, kept by Tauri.
struct Shell {
    home: Home,
    version: String,
    supervisor: OnceLock<Supervisor>,
    tray: OnceLock<Tray<Wry>>,
    /// Whether dispatch is paused, as last read; None when unknown.
    paused: Mutex<Option<bool>>,
    /// desktop-settings.json as last read or saved.
    settings: Mutex<Settings>,
    /// desktop-state.json; everything that remembers something there goes through this.
    state: Arc<StateStore>,
    /// The app's identifier, which names it to the system's notifications.
    identifier: String,
    /// The "start at sign-in" entry; None when this system's entry cannot be managed.
    sign_in: Option<SignIn>,
    /// True when an update address and key are configured, so the updater runs.
    updates: bool,
    quitting: AtomicBool,
    /// Makes each load of the start-up page a new address, so it is really reloaded.
    page_loads: AtomicU64,
}

impl Shell {
    fn phase(&self) -> Phase {
        self.supervisor
            .get()
            .map(Supervisor::phase)
            .unwrap_or(Phase::Starting { port: 0 })
    }

    fn api(&self) -> Option<Api> {
        self.phase()
            .serving_port()
            .map(|port| Api::new(port, API_TIMEOUT))
    }

    fn refresh_tray(&self) {
        if let Some(tray) = self.tray.get() {
            let paused = *self.paused.lock().unwrap();
            tray.show(&tray::labels(&self.phase(), paused));
        }
    }
}

pub fn run() {
    let args = Args::parse(std::env::args_os());
    let context = tauri::generate_context!();
    let updates = updates::configured(context.config().plugins.0.get("updater"));
    let mut builder = tauri::Builder::default();
    if updates {
        builder = builder.plugin(tauri_plugin_updater::Builder::new().build());
    }
    let app = builder
        // First, so a second start hands its arguments to this copy and ends before anything else.
        .plugin(tauri_plugin_single_instance::init(|app, argv, _cwd| {
            let args = Args::parse(argv);
            if args.quit {
                request_quit(app.clone());
            } else if !args.hidden {
                // A start at sign-in (--hidden) while a copy already runs changes nothing.
                open_window(app);
            }
        }))
        .plugin(
            tauri_plugin_window_state::Builder::default()
                // Size, position and maximised, but not whether it is shown: --hidden decides that.
                .with_state_flags(StateFlags::all() - StateFlags::VISIBLE)
                .build(),
        )
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_dialog::init())
        .register_uri_scheme_protocol(navigation::SCHEME, |context, request| {
            start_up_page(context.app_handle(), request.uri().path())
        })
        .setup(move |app| {
            setup(app.handle(), args, updates);
            Ok(())
        })
        .on_window_event(|window, event| {
            if let WindowEvent::CloseRequested { api, .. } = event {
                let app = window.app_handle();
                if !app.state::<Shell>().quitting.load(Ordering::SeqCst) {
                    // Closing the window keeps the app (and the backend) running in the tray.
                    api.prevent_close();
                    let _ = window.hide();
                    explain_tray_once(app);
                }
            }
        })
        .build(context)
        .expect("the app could not be built");

    app.run(|app, event| match event {
        // The last window went away without Quit: stay in the tray.
        RunEvent::ExitRequested {
            code: None, api, ..
        } if !app.state::<Shell>().quitting.load(Ordering::SeqCst) => {
            api.prevent_exit();
        }
        // However the app ends, the backend it started ends first.
        RunEvent::Exit => {
            if let Some(supervisor) = app.state::<Shell>().supervisor.get() {
                supervisor.stop(STOP_GRACE + Duration::from_secs(15));
            }
        }
        #[cfg(target_os = "macos")]
        RunEvent::Reopen { .. } => open_window(app),
        _ => {}
    });
}

fn setup(app: &AppHandle, args: Args, updates: bool) {
    let version = app.package_info().version.to_string();
    // The roaming data folder on Windows (%APPDATA%), not the local one: the installer puts the
    // program itself in %LOCALAPPDATA%\Gleaner Dispatch, and an uninstall or update must never
    // touch the owner's config and data. On macOS and Linux the two are the same folder.
    let app_data = app
        .path()
        .data_dir()
        .unwrap_or_else(|_| std::env::temp_dir());
    let home = home::resolve(&HomeEnv::from_process(), &app_data);
    let _ = std::fs::create_dir_all(home.logs_dir());
    desktop_log::init(&home.logs_dir());
    log::info!(
        "Gleaner Dispatch desktop {version} starting; home {}",
        home.root.display()
    );

    let settings = settings::load_settings(&home.root);
    app.manage(Shell {
        home: home.clone(),
        version,
        supervisor: OnceLock::new(),
        tray: OnceLock::new(),
        paused: Mutex::new(None),
        settings: Mutex::new(settings.clone()),
        state: Arc::new(StateStore::new(&home.root)),
        identifier: app.config().identifier.clone(),
        sign_in: make_sign_in(app),
        updates,
        quitting: AtomicBool::new(false),
        page_loads: AtomicU64::new(0),
    });

    // Started with --quit and no other copy running: there is nothing to quit.
    if args.quit {
        log::info!("--quit, and no other copy is running");
        app.state::<Shell>().quitting.store(true, Ordering::SeqCst);
        app.exit(0);
        return;
    }

    let candidates = resources::candidates(
        std::env::var_os("GLEANER_DESKTOP_RESOURCES").map(PathBuf::from),
        app.path().resource_dir().ok(),
    );
    let own_home = home.clone();

    let preferred = port::preferred(std::env::var("GLEANER_PORT").ok().as_deref(), settings.port);

    match Tray::build(app, &settings, updates, on_tray_menu, open_window) {
        Ok(tray) => {
            let _ = app.state::<Shell>().tray.set(tray);
        }
        Err(e) => log::error!("the tray icon could not be created: {e}"),
    }
    if !args.hidden {
        open_window(app);
    }

    let config = Config {
        home,
        prepare: Box::new(move || prepare_backend(&candidates, &own_home)),
        preferred_port: preferred,
        startup_timeout: Duration::from_secs(180),
        stop_grace: STOP_GRACE,
    };
    let handle = app.clone();
    let supervisor = Supervisor::start(config, move |phase| on_phase(&handle, phase));
    let _ = app.state::<Shell>().supervisor.set(supervisor);
    app.state::<Shell>().refresh_tray();
    show_sign_in(app);
    start_pause_poll(app.clone());
    start_event_follow(app.clone());
}

/// What must be in place before the app starts a backend of its own: the bundled runtime and
/// jar, and a home folder with a config. Done again before every start (see `Config::prepare`).
fn prepare_backend(candidates: &[PathBuf], home: &Home) -> Result<resources::Bundle, String> {
    let bundle = resources::locate(candidates)?;
    match home::prepare(home, &bundle.default_config()) {
        Ok(prepared) => {
            if !prepared.copied.is_empty() {
                log::info!(
                    "first start: copied the default config to {}",
                    home.config_dir.display()
                );
            }
            Ok(bundle)
        }
        Err(e) => Err(format!(
            "The home folder {} could not be set up: {e}",
            home.root.display()
        )),
    }
}

/// After every change of the backend's phase: show the right page, update the tray.
fn on_phase(app: &AppHandle, phase: &Phase) {
    let shell = app.state::<Shell>();
    if phase.serving_port().is_none() {
        *shell.paused.lock().unwrap() = None;
    }
    shell.refresh_tray();
    if let Some(window) = app.get_webview_window(WINDOW) {
        let _ = window.navigate(page_for(&shell, phase));
    }
    if phase.serving_port().is_some() {
        let app = app.clone();
        std::thread::spawn(move || read_pause_state(&app));
    }
}

/// The address the window should show in a phase: the dashboard or the start-up page.
fn page_for(shell: &Shell, phase: &Phase) -> Url {
    match phase.serving_port() {
        Some(port) => navigation::backend_page(port, "/"),
        None => {
            let n = shell.page_loads.fetch_add(1, Ordering::SeqCst);
            navigation::shell_page(&format!("/status?n={n}"))
        }
    }
}

fn open_window(app: &AppHandle) {
    if let Some(window) = app.get_webview_window(WINDOW) {
        let _ = window.unminimize();
        let _ = window.show();
        let _ = window.set_focus();
        return;
    }
    let shell = app.state::<Shell>();
    let url = page_for(&shell, &shell.phase());
    let webview_url =
        if url.scheme() == navigation::SCHEME || url.host_str() == Some("gleaner.localhost") {
            WebviewUrl::CustomProtocol(url)
        } else {
            WebviewUrl::External(url)
        };
    let on_navigate = app.clone();
    let on_new_window = app.clone();
    let built = WebviewWindowBuilder::new(app, WINDOW, webview_url)
        .title("Gleaner Dispatch")
        .inner_size(1280.0, 820.0)
        .min_inner_size(720.0, 480.0)
        .on_navigation(move |url| allow_navigation(&on_navigate, url))
        .on_new_window(move |url, _features| {
            // Links that ask for a new window (target="_blank") never get one inside the app.
            if navigation::decide(&url, None) == Decision::OpenOutside {
                open_outside(&on_new_window, &url);
            }
            NewWindowResponse::Deny
        })
        .build();
    match built {
        Ok(window) => {
            let _ = window.set_focus();
        }
        Err(e) => log::error!("the window could not be created: {e}"),
    }
}

fn allow_navigation(app: &AppHandle, url: &Url) -> bool {
    let shell = app.state::<Shell>();
    match navigation::decide(url, shell.phase().serving_port()) {
        Decision::Allow => true,
        Decision::Action(ShellAction::Retry) => {
            if let Some(supervisor) = shell.supervisor.get() {
                supervisor.retry();
            }
            false
        }
        Decision::Action(ShellAction::OpenLogFolder) => {
            open_folder(app, Which::Logs);
            false
        }
        Decision::OpenOutside => {
            open_outside(app, url);
            false
        }
        Decision::Block => {
            log::warn!("blocked a navigation to {}", url.scheme());
            false
        }
    }
}

fn open_outside(app: &AppHandle, url: &Url) {
    if let Err(e) = app.opener().open_url(url.as_str(), None::<&str>) {
        log::warn!("could not open a link in the browser: {e}");
    }
}

/// Opens one of the app's own folders in the system's file manager, or says why not (see
/// folders.rs for which folder, and why never one that the copy shown merely names).
fn open_folder(app: &AppHandle, which: Which) {
    let shell = app.state::<Shell>();
    let attached = match shell.phase() {
        Phase::Attached { info, .. } => Some(info),
        _ => None,
    };
    let opened = folders::choose(&shell.home, which, attached.as_ref()).and_then(|folder| {
        folders::ready(&folder)?;
        app.opener()
            .open_path(folder.to_string_lossy(), None::<&str>)
            .map_err(|e| folders::NotOpened::Unusable {
                folder,
                why: e.to_string(),
            })
    });
    if let Err(not_opened) = opened {
        log::warn!("a folder was not opened: {not_opened:?}");
        say(app, "Folder not opened", &not_opened.message());
    }
}

/// Shows a message without waiting for it to be closed, so it can be called from the main
/// thread (the tray's menu, a navigation), where waiting would freeze the app.
fn say(app: &AppHandle, title: &str, message: &str) {
    let mut dialog = app.dialog().message(message).title(title);
    if let Some(window) = app.get_webview_window(WINDOW) {
        dialog = dialog.parent(&window);
    }
    dialog.show(|_| {});
}

/// Serves the start-up page (and nothing else) on the shell's own scheme.
fn start_up_page(app: &AppHandle, path: &str) -> tauri::http::Response<Vec<u8>> {
    let builder = tauri::http::Response::builder().header("Cache-Control", "no-store");
    if path != "/" && path != "/status" {
        return builder.status(404).body(Vec::new()).unwrap();
    }
    let shell = app.state::<Shell>();
    let log_path = shell.home.logs_dir().join(logfile::BACKEND_LOG);
    let lines = logfile::tail(&log_path, 40);
    let html = status_page::render(&status_page::Page {
        phase: &shell.phase(),
        log_path: &log_path.to_string_lossy(),
        log_lines: &lines,
        version: &shell.version,
    });
    builder
        .header("Content-Type", "text/html; charset=utf-8")
        .body(html.into_bytes())
        .unwrap()
}

fn on_tray_menu(app: &AppHandle, id: &str) {
    let shell = app.state::<Shell>();
    match id {
        tray::ids::OPEN => open_window(app),
        tray::ids::PAUSE => {
            let app = app.clone();
            std::thread::spawn(move || toggle_pause(&app));
        }
        tray::ids::LOGS => open_folder(app, Which::Logs),
        tray::ids::CONFIG => open_folder(app, Which::Config),
        tray::ids::QUIT => request_quit(app.clone()),
        tray::ids::SIGN_IN => toggle_sign_in(app),
        tray::ids::UPDATES if shell.updates => {
            let app = app.clone();
            std::thread::spawn(move || check_for_updates(&app));
        }
        other => {
            if let Some(kind) = tray::ids::notify_kind(other) {
                toggle_notifications(app, kind);
            }
        }
    }
}

/// Asks the update address for a newer version and, if there is one and the owner agrees,
/// installs it and starts the new version. Only reachable when the updater is configured.
fn check_for_updates(app: &AppHandle) {
    use tauri_plugin_updater::UpdaterExt;
    let checked = tauri::async_runtime::block_on(async {
        app.updater()
            .map_err(|e| e.to_string())?
            .check()
            .await
            .map_err(|e| e.to_string())
    });
    let update = match checked {
        Ok(Some(update)) => update,
        Ok(None) => {
            tell(
                app,
                "No update",
                "This is the newest version of Gleaner Dispatch.",
            );
            return;
        }
        Err(e) => {
            log::warn!("checking for updates failed: {e}");
            tell(app, "Could not check for updates", &e);
            return;
        }
    };
    let question = format!(
        "Gleaner Dispatch {} is available (this is {}). Install it now? The app quits, which \
         stops the backend it started and any run in progress, and starts again.",
        update.version, update.current_version
    );
    if !ask(
        app,
        "Update Gleaner Dispatch?",
        &question,
        "Install and restart",
    ) {
        return;
    }
    let installed = tauri::async_runtime::block_on(update.download_and_install(|_, _| {}, || {}));
    match installed {
        Ok(()) => {
            log::info!("installed version {}; restarting", update.version);
            let shell = app.state::<Shell>();
            shell.quitting.store(true, Ordering::SeqCst);
            if let Some(supervisor) = shell.supervisor.get() {
                supervisor.stop(STOP_GRACE + Duration::from_secs(15));
            }
            app.restart();
        }
        Err(e) => {
            log::warn!("installing the update failed: {e}");
            tell(app, "The update was not installed", &e.to_string());
        }
    }
}

fn tell(app: &AppHandle, title: &str, message: &str) {
    let mut dialog = app.dialog().message(message).title(title);
    if let Some(window) = app.get_webview_window(WINDOW) {
        dialog = dialog.parent(&window);
    }
    dialog.blocking_show();
}

fn ask(app: &AppHandle, title: &str, message: &str, yes: &str) -> bool {
    open_window(app);
    let mut dialog =
        app.dialog()
            .message(message)
            .title(title)
            .buttons(MessageDialogButtons::OkCancelCustom(
                yes.into(),
                "Not now".into(),
            ));
    if let Some(window) = app.get_webview_window(WINDOW) {
        dialog = dialog.parent(&window);
    }
    dialog.blocking_show()
}

fn make_sign_in(app: &AppHandle) -> Option<SignIn> {
    let exe = std::env::current_exe().ok()?;
    // Set by the AppImage runtime to the AppImage file itself (Linux only).
    let appimage = std::env::var_os("APPIMAGE").map(PathBuf::from);
    let program = sign_in::program(&exe, appimage.as_deref());
    match SignIn::new(&sign_in::entry_name(&app.config().identifier), &program) {
        Ok(sign_in) => Some(sign_in),
        Err(e) => {
            log::warn!("start at sign-in is not available: {e}");
            None
        }
    }
}

/// Shows in the tray whether the app starts at sign-in, as the system's entry says now.
fn show_sign_in(app: &AppHandle) {
    let shell = app.state::<Shell>();
    let on = shell.sign_in.as_ref().and_then(|s| s.is_on().ok());
    if let Some(tray) = shell.tray.get() {
        tray.show_sign_in(on);
    }
}

/// Registers the app to start at sign-in (hidden, in the tray), or removes that, and remembers
/// the choice in desktop-settings.json.
fn toggle_sign_in(app: &AppHandle) {
    let shell = app.state::<Shell>();
    if let Some(entry) = &shell.sign_in {
        let on = !entry.is_on().unwrap_or(false);
        match entry.set(on) {
            Ok(()) => {
                log::info!("start at sign-in: {}", if on { "on" } else { "off" });
                let mut settings = shell.settings.lock().unwrap();
                let mut fresh = settings::load_settings(&shell.home.root);
                fresh.start_at_sign_in = Some(on);
                if let Err(e) = settings::save_settings(&shell.home.root, &fresh) {
                    log::warn!("could not save {}: {e}", settings::SETTINGS_FILE);
                }
                *settings = fresh;
            }
            Err(e) => log::warn!("could not change start at sign-in: {e}"),
        }
    }
    show_sign_in(app);
}

/// Switches one kind of notification on or off, and remembers it in desktop-settings.json.
fn toggle_notifications(app: &AppHandle, kind: crate::notices::Kind) {
    let shell = app.state::<Shell>();
    let settings = {
        let mut settings = shell.settings.lock().unwrap();
        // Read again first, so a change made by hand while the app runs is not overwritten.
        let mut fresh = settings::load_settings(&shell.home.root);
        let on = !settings.notifies(kind);
        fresh.set_notifies(kind, on);
        *settings = fresh;
        settings.clone()
    };
    if let Err(e) = settings::save_settings(&shell.home.root, &settings) {
        log::warn!("could not save {}: {e}", settings::SETTINGS_FILE);
    }
    if let Some(tray) = shell.tray.get() {
        tray.show_settings(&settings);
    }
}

/// Reads the backend's event log every little while and shows what is new as notifications.
fn start_event_follow(app: AppHandle) {
    std::thread::Builder::new()
        .name("event-follow".into())
        .spawn(move || {
            let mut follower = Follower::new(app.state::<Shell>().state.clone());
            loop {
                let shell = app.state::<Shell>();
                if shell.quitting.load(Ordering::SeqCst) {
                    return;
                }
                if let Some(port) = shell.phase().serving_port() {
                    let settings = shell.settings.lock().unwrap().clone();
                    let api = Api::new(port, API_TIMEOUT);
                    for notice in follower.poll(&api, &settings) {
                        let on_click = app.clone();
                        notify::show(
                            &shell.identifier,
                            &notice.title,
                            &notice.body,
                            Some(Box::new(move || {
                                let app = on_click.clone();
                                let _ = on_click.run_on_main_thread(move || {
                                    open_page(&app, port, &notice.page)
                                });
                            })),
                        );
                    }
                }
                std::thread::sleep(EVENT_POLL);
            }
        })
        .expect("the event follow thread");
}

/// Brings the window forward on a dashboard page, if the backend that page belongs to is
/// still the one shown.
fn open_page(app: &AppHandle, port: u16, page: &str) {
    open_window(app);
    if app.state::<Shell>().phase().serving_port() != Some(port) {
        return;
    }
    if let Some(window) = app.get_webview_window(WINDOW) {
        let _ = window.navigate(navigation::backend_page(port, page));
    }
}

fn toggle_pause(app: &AppHandle) {
    let shell = app.state::<Shell>();
    let (Some(api), Some(paused)) = (shell.api(), *shell.paused.lock().unwrap()) else {
        return;
    };
    match api.set_paused(!paused) {
        Ok(now) => *shell.paused.lock().unwrap() = Some(now),
        Err(e) => {
            log::warn!("pause or resume failed: {e}");
            *shell.paused.lock().unwrap() = api.paused().ok();
        }
    }
    shell.refresh_tray();
}

fn read_pause_state(app: &AppHandle) {
    let shell = app.state::<Shell>();
    let paused = shell.api().and_then(|api| api.paused().ok());
    let changed = {
        let mut current = shell.paused.lock().unwrap();
        let changed = *current != paused;
        *current = paused;
        changed
    };
    if changed {
        shell.refresh_tray();
    }
}

fn start_pause_poll(app: AppHandle) {
    std::thread::Builder::new()
        .name("pause-poll".into())
        .spawn(move || loop {
            std::thread::sleep(PAUSE_POLL);
            if app.state::<Shell>().quitting.load(Ordering::SeqCst) {
                return;
            }
            read_pause_state(&app);
            // The entry can also be removed outside the app (Task Manager, System Settings).
            let handle = app.clone();
            let _ = app.run_on_main_thread(move || show_sign_in(&handle));
        })
        .expect("the pause poll thread");
}

/// Quit: stops the backend this app started (with everything it started) and ends the app. If
/// a run is in progress, asks first, in the window, because stopping the backend ends the run.
/// A backend started elsewhere is left running.
fn request_quit(app: AppHandle) {
    std::thread::spawn(move || {
        let shell = app.state::<Shell>();
        if shell.quitting.load(Ordering::SeqCst) {
            return;
        }
        if let Phase::Running { port } = shell.phase() {
            let active = Api::new(port, API_TIMEOUT).active_runs();
            if let Err(e) = &active {
                log::warn!("could not ask whether a run is in progress: {e}");
            }
            if let Some(question) = quit_question(active.ok()) {
                if !confirm_quit(&app, &question) {
                    return;
                }
            }
        }
        if shell.quitting.swap(true, Ordering::SeqCst) {
            return;
        }
        log::info!("quitting");
        if let Some(supervisor) = shell.supervisor.get() {
            supervisor.stop(STOP_GRACE + Duration::from_secs(15));
        }
        app.exit(0);
    });
}

/// What Quit asks before it stops the backend.
#[derive(Debug, PartialEq, Eq)]
struct QuitQuestion {
    message: String,
    /// The words on the button that goes ahead.
    yes: &'static str,
}

/// The question to ask before quitting, if any. `active` is how many runs are in progress, or
/// None when the backend could not be asked: then the owner is asked all the same, because a
/// run that nobody could see would be ended without a word.
fn quit_question(active: Option<usize>) -> Option<QuitQuestion> {
    const WHAT_HAPPENS: &str =
        "Quitting stops the backend, and with it every agent it started: the run ends as \
         failed (\"interrupted\") and its half-done work stays in its worktree.";
    let (first, yes) = match active {
        Some(0) => return None,
        Some(1) => ("A run is in progress.".to_string(), "Quit and stop the run"),
        Some(n) => (
            format!("{n} runs are in progress."),
            "Quit and stop the run",
        ),
        None => (
            "The backend did not say whether a run is in progress, so one may be.".to_string(),
            "Quit anyway",
        ),
    };
    Some(QuitQuestion {
        message: format!("{first} {WHAT_HAPPENS}\n\nQuit anyway?"),
        yes,
    })
}

fn confirm_quit(app: &AppHandle, question: &QuitQuestion) -> bool {
    open_window(app);
    let mut dialog = app
        .dialog()
        .message(question.message.as_str())
        .title("Quit Gleaner Dispatch?")
        .kind(MessageDialogKind::Warning)
        .buttons(MessageDialogButtons::OkCancelCustom(
            question.yes.into(),
            "Keep running".into(),
        ));
    if let Some(window) = app.get_webview_window(WINDOW) {
        dialog = dialog.parent(&window);
    }
    dialog.blocking_show()
}

/// The first time the window is closed, says that the app keeps running in the tray.
fn explain_tray_once(app: &AppHandle) {
    let shell = app.state::<Shell>();
    if shell.state.read().tray_hint_shown {
        return;
    }
    notify::show(
        &shell.identifier,
        "Gleaner Dispatch is still running",
        "Closing the window keeps it running in the tray, so it can keep spending leftover quota. Quit it from the tray icon.",
        None,
    );
    if let Err(e) = shell.state.update(|state| state.tray_hint_shown = true) {
        log::warn!("could not save {}: {e}", settings::STATE_FILE);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn quit_asks_when_a_run_is_in_progress_or_may_be() {
        assert_eq!(quit_question(Some(0)), None);

        let one = quit_question(Some(1)).unwrap();
        assert!(
            one.message.starts_with("A run is in progress."),
            "{}",
            one.message
        );
        assert_eq!(one.yes, "Quit and stop the run");
        let three = quit_question(Some(3)).unwrap();
        assert!(
            three.message.starts_with("3 runs are in progress."),
            "{}",
            three.message
        );

        // The backend could not be asked: that is not the same as "no run".
        let unknown = quit_question(None).unwrap();
        assert!(unknown
            .message
            .contains("did not say whether a run is in progress"));
        assert!(unknown.message.contains("Quitting stops the backend"));
        assert_eq!(unknown.yes, "Quit anyway");
    }
}
