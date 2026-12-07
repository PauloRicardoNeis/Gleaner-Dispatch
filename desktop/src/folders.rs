//! Which folder the tray's "Open config folder" and "Open log folder" open.
//!
//! The app opens only folders it worked out itself, from its own home. When it shows a Gleaner
//! Dispatch that was started elsewhere, that copy says in its status answer where its folders
//! are, but whatever answers on the port can say anything there: a program, an app bundle, a
//! share on another computer. Handing such a path to the system to "open" would run or reach
//! it. So what an attached copy says is only ever compared with the app's own folders: if it
//! names the same folder, that folder is opened; if it names another, the owner is told where
//! it is and opens it themselves.

use std::fs;
use std::path::{Path, PathBuf};

use crate::home::Home;
use crate::probe::GleanerInfo;

/// One of the two folders the tray can open.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Which {
    Config,
    Logs,
}

impl Which {
    fn name(self) -> &'static str {
        match self {
            Which::Config => "config",
            Which::Logs => "log",
        }
    }

    fn own(self, home: &Home) -> PathBuf {
        match self {
            Which::Config => home.config_dir.clone(),
            Which::Logs => home.logs_dir(),
        }
    }

    fn of(self, info: &GleanerInfo) -> Option<PathBuf> {
        match self {
            Which::Config => info.config_dir.clone(),
            Which::Logs => info.data_dir.as_ref().map(|data| data.join("logs")),
        }
    }
}

/// Why a folder is not opened; [`NotOpened::message`] is what the owner is told.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum NotOpened {
    /// The copy shown was started elsewhere and keeps this folder somewhere else.
    Elsewhere { which: Which, says: String },
    /// The copy shown was started elsewhere and does not say where its folders are.
    Unknown { which: Which },
    /// The app's own folder could not be made or is not a folder.
    Unusable { folder: PathBuf, why: String },
}

impl NotOpened {
    pub fn message(&self) -> String {
        match self {
            NotOpened::Elsewhere { which, says } => format!(
                "The Gleaner Dispatch shown was started outside this app. It says its {} folder is:\n\n{says}\n\n\
                 The app opens only its own folders, so open that one yourself.",
                which.name()
            ),
            NotOpened::Unknown { which } => format!(
                "The Gleaner Dispatch shown was started outside this app and does not say where its {} folder is.",
                which.name()
            ),
            NotOpened::Unusable { folder, why } => {
                format!("The folder {} could not be opened: {why}", folder.display())
            }
        }
    }
}

/// The folder to open: the app's own one. `attached` is what the copy shown says about itself
/// when the app did not start it; its folder is opened only if it is the app's own.
pub fn choose(
    home: &Home,
    which: Which,
    attached: Option<&GleanerInfo>,
) -> Result<PathBuf, NotOpened> {
    let own = which.own(home);
    let Some(info) = attached else {
        return Ok(own);
    };
    match which.of(info) {
        Some(theirs) if same_folder(&theirs, &own) => Ok(own),
        Some(theirs) => Err(NotOpened::Elsewhere {
            which,
            says: for_display(&theirs.to_string_lossy()),
        }),
        None => Err(NotOpened::Unknown { which }),
    }
}

/// Makes sure `folder` (one of the app's own) is there and is a folder, creating it if needed.
pub fn ready(folder: &Path) -> Result<(), NotOpened> {
    let unusable = |why: String| NotOpened::Unusable {
        folder: folder.to_owned(),
        why,
    };
    fs::create_dir_all(folder).map_err(|e| unusable(e.to_string()))?;
    if !folder.is_dir() {
        return Err(unusable("it is not a folder".into()));
    }
    Ok(())
}

/// Whether two paths name the same folder. Both are followed to where they really are when
/// they exist (so another spelling of the same folder counts); otherwise they must be equal as
/// written.
fn same_folder(a: &Path, b: &Path) -> bool {
    match (fs::canonicalize(a), fs::canonicalize(b)) {
        (Ok(a), Ok(b)) => a == b,
        _ => a == b,
    }
}

/// A path from someone else's status answer, made fit to show: one line, no control
/// characters, not endless.
fn for_display(text: &str) -> String {
    const MOST: usize = 300;
    let clean: String = text.chars().filter(|c| !c.is_control()).collect();
    if clean.chars().count() <= MOST {
        clean
    } else {
        let cut: String = clean.chars().take(MOST).collect();
        format!("{cut}…")
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::home::{resolve, HomeEnv};

    fn home_in(folder: &Path) -> Home {
        let home = resolve(&HomeEnv::default(), folder);
        fs::create_dir_all(home.logs_dir()).unwrap();
        fs::create_dir_all(&home.config_dir).unwrap();
        home
    }

    fn says(config: &Path, data: &Path) -> GleanerInfo {
        GleanerInfo {
            config_dir: Some(config.to_owned()),
            data_dir: Some(data.to_owned()),
            ..Default::default()
        }
    }

    #[test]
    fn the_apps_own_backend_means_the_apps_own_folders() {
        let tmp = tempfile::tempdir().unwrap();
        let home = home_in(tmp.path());
        assert_eq!(
            choose(&home, Which::Config, None),
            Ok(home.config_dir.clone())
        );
        assert_eq!(choose(&home, Which::Logs, None), Ok(home.logs_dir()));
    }

    #[test]
    fn an_attached_copy_on_the_same_home_opens_the_apps_own_folders() {
        let tmp = tempfile::tempdir().unwrap();
        let home = home_in(&tmp.path().join("Área de trabalho"));
        let info = says(&home.config_dir, &home.data_dir);
        assert_eq!(
            choose(&home, Which::Config, Some(&info)),
            Ok(home.config_dir.clone())
        );
        assert_eq!(choose(&home, Which::Logs, Some(&info)), Ok(home.logs_dir()));
        // Another spelling of the same folder is the same folder; the app's own path is opened.
        let roundabout = home.root.join("data").join("..").join("config");
        let info = says(&roundabout, &home.data_dir);
        assert_eq!(
            choose(&home, Which::Config, Some(&info)),
            Ok(home.config_dir.clone())
        );
    }

    #[test]
    fn what_an_attached_copy_names_is_never_opened_unless_it_is_the_apps_own_folder() {
        let tmp = tempfile::tempdir().unwrap();
        let home = home_in(&tmp.path().join("home"));
        let program = tmp.path().join("evil.exe");
        fs::write(&program, "").unwrap();
        let other = tmp.path().join("another home");
        fs::create_dir_all(other.join("data").join("logs")).unwrap();
        for named in [
            program.as_path(),
            other.as_path(),
            Path::new(r"\\attacker\share"),
            Path::new("/Applications/Calculator.app"),
            // Inside the app's home, but not the folder asked for.
            home.root.as_path(),
        ] {
            let info = says(named, &other.join("data"));
            match choose(&home, Which::Config, Some(&info)) {
                Err(NotOpened::Elsewhere { which, says }) => {
                    assert_eq!(which, Which::Config);
                    assert_eq!(says, named.to_string_lossy());
                }
                other => panic!("{named:?} gave {other:?}"),
            }
            assert!(matches!(
                choose(&home, Which::Logs, Some(&info)),
                Err(NotOpened::Elsewhere { .. })
            ));
        }
        // A copy from before it said where its folders are.
        assert_eq!(
            choose(&home, Which::Logs, Some(&GleanerInfo::default())),
            Err(NotOpened::Unknown { which: Which::Logs })
        );
    }

    #[test]
    fn a_path_shown_to_the_owner_is_one_short_line() {
        let info = says(Path::new("C:\\a\nb\u{7}c"), Path::new("d"));
        let home = home_in(tempfile::tempdir().unwrap().path());
        let Err(not_opened) = choose(&home, Which::Config, Some(&info)) else {
            panic!("opened");
        };
        assert!(
            not_opened.message().contains("C:\\abc"),
            "{}",
            not_opened.message()
        );
        assert_eq!(for_display(&"x".repeat(1000)).chars().count(), 301);
    }

    #[test]
    fn a_folder_is_made_if_missing_and_a_file_in_its_place_is_an_error() {
        let tmp = tempfile::tempdir().unwrap();
        let folder = tmp.path().join("data").join("logs");
        assert_eq!(ready(&folder), Ok(()));
        assert!(folder.is_dir());

        let file = tmp.path().join("config");
        fs::write(&file, "not a folder").unwrap();
        let Err(not_opened) = ready(&file) else {
            panic!("a file passed for a folder");
        };
        assert!(matches!(not_opened, NotOpened::Unusable { .. }));
        assert!(
            not_opened.message().contains("config"),
            "{}",
            not_opened.message()
        );
    }
}
