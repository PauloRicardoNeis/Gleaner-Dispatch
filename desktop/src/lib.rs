//! Gleaner Dispatch as a desktop app: a small shell around the Java backend.
//!
//! The shell knows nothing about tasks or plans. It manages one child process (the backend),
//! one window (which shows the backend's dashboard) and one tray icon, and talks to the backend
//! only over HTTP. Each concern is a module of its own and, apart from `app` and `tray`, can be
//! tested without a window.

pub mod api;
mod app;
pub mod args;
pub mod backend;
pub mod desktop_log;
pub mod folders;
pub mod follower;
pub mod home;
pub mod logfile;
pub mod navigation;
pub mod notices;
mod notify;
pub mod port;
pub mod probe;
pub mod questions;
pub mod resources;
pub mod settings;
pub mod sign_in;
pub mod status_page;
pub mod supervisor;
pub mod tray;
pub mod updates;

pub use app::run;
