//! The app's home folder: the folder that holds `config/` (plans, routes, tasks) and `data/`
//! (the database, transcripts, logs). The backend finds it through `GLEANER_HOME`.
//!
//! An installed app has no repository around it, so the home is a folder of its own in the
//! system's per-user app data folder. On the first start it gets a copy of the default
//! `config/` that ships with the app. Files that are already there are never overwritten: they
//! are the owner's own settings.

use std::ffi::OsString;
use std::fs;
use std::io;
use std::path::{Path, PathBuf};

/// The name of the home folder inside the system's app data folder.
pub const FOLDER_NAME: &str = "Gleaner Dispatch";

/// Where the backend keeps everything, as the shell needs to know it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Home {
    /// The folder given to the backend as `GLEANER_HOME`.
    pub root: PathBuf,
    /// Where the backend reads `plans.yaml` and the rest.
    pub config_dir: PathBuf,
    /// Where the backend writes its database and the shell writes the backend's log.
    pub data_dir: PathBuf,
    /// True when `GLEANER_HOME` was set before the app started, so the owner chose the folder.
    pub chosen_by_owner: bool,
}

impl Home {
    /// The folder of the shell's own files and the backend's log.
    pub fn logs_dir(&self) -> PathBuf {
        self.data_dir.join("logs")
    }
}

/// The scratch folder of the first-start copy, inside the config folder (see the top of this file).
pub const COPY_IN_PROGRESS: &str = ".first-start-copy";

/// What decides the home, read once at start-up: three environment variables, and the folder
/// the app was started in.
#[derive(Debug, Default, Clone)]
pub struct HomeEnv {
    pub home: Option<OsString>,
    pub config_dir: Option<OsString>,
    pub data_dir: Option<OsString>,
    /// The folder the app was started in. A relative value of the variables above is read
    /// against it, here and nowhere else: the backend runs in another folder (the home), so it
    /// is always given the full paths.
    pub started_in: PathBuf,
}

impl HomeEnv {
    pub fn from_process() -> Self {
        HomeEnv {
            home: std::env::var_os("GLEANER_HOME"),
            config_dir: std::env::var_os("GLEANER_CONFIG_DIR"),
            data_dir: std::env::var_os("GLEANER_DATA_DIR"),
            started_in: std::env::current_dir().unwrap_or_default(),
        }
    }
}

fn non_empty(value: &Option<OsString>) -> Option<PathBuf> {
    value
        .as_ref()
        .filter(|v| !v.to_string_lossy().trim().is_empty())
        .map(PathBuf::from)
}

/// Decides the home: `GLEANER_HOME` when set, otherwise [`FOLDER_NAME`] in `app_data_dir`.
/// `GLEANER_CONFIG_DIR` and `GLEANER_DATA_DIR` move the two folders on their own, exactly as
/// the backend reads them. Every folder comes out as a full path.
pub fn resolve(env: &HomeEnv, app_data_dir: &Path) -> Home {
    let full = |path: PathBuf| env.started_in.join(path);
    let (root, chosen_by_owner) = match non_empty(&env.home) {
        Some(home) => (full(home), true),
        None => (full(app_data_dir.join(FOLDER_NAME)), false),
    };
    Home {
        config_dir: non_empty(&env.config_dir)
            .map(full)
            .unwrap_or_else(|| root.join("config")),
        data_dir: non_empty(&env.data_dir)
            .map(full)
            .unwrap_or_else(|| root.join("data")),
        root,
        chosen_by_owner,
    }
}

/// What [`prepare`] did.
#[derive(Debug, Default, PartialEq, Eq)]
pub struct Prepared {
    /// Files copied from the default config, relative to the config folder.
    pub copied: Vec<PathBuf>,
}

/// Makes the home usable: creates its folders and, when the config folder has no `plans.yaml`
/// yet (the first start), copies the default config into it.
///
/// A config folder that already has a `plans.yaml` is left completely alone, even when files
/// of the default config are missing from it: the owner may have deleted them on purpose. When
/// the folder exists without `plans.yaml`, only the missing files are added. Every copy is made
/// with "create, but only if new", so a file the owner has is never overwritten, even one that
/// appears while this runs.
pub fn prepare(home: &Home, default_config: &Path) -> io::Result<Prepared> {
    fs::create_dir_all(&home.root)?;
    fs::create_dir_all(home.logs_dir())?;
    let mut prepared = Prepared::default();
    if home.config_dir.join("plans.yaml").is_file() {
        return Ok(prepared);
    }
    fs::create_dir_all(&home.config_dir)?;
    copy_missing(
        default_config,
        &home.config_dir,
        Path::new(""),
        &mut prepared.copied,
    )?;
    Ok(prepared)
}

fn copy_missing(
    from: &Path,
    to: &Path,
    relative: &Path,
    copied: &mut Vec<PathBuf>,
) -> io::Result<()> {
    let mut entries: Vec<_> = fs::read_dir(from)?.collect::<Result<_, _>>()?;
    entries.sort_by_key(|e| e.file_name());
    for entry in entries {
        let name = entry.file_name();
        let source = entry.path();
        let target = to.join(&name);
        let kind = entry.file_type()?;
        if kind.is_dir() {
            fs::create_dir_all(&target)?;
            copy_missing(&source, &target, &relative.join(&name), copied)?;
        } else if kind.is_file() && copy_if_new(&source, &target)? {
            copied.push(relative.join(&name));
        }
        // Links and anything else in the default config are not copied: it has none.
    }
    Ok(())
}

/// Copies one file unless the target exists. Returns true when it copied.
fn copy_if_new(source: &Path, target: &Path) -> io::Result<bool> {
    let mut out = match fs::OpenOptions::new()
        .write(true)
        .create_new(true)
        .open(target)
    {
        Ok(file) => file,
        Err(e) if e.kind() == io::ErrorKind::AlreadyExists => return Ok(false),
        Err(e) => return Err(e),
    };
    let mut input = fs::File::open(source)?;
    if let Err(e) = io::copy(&mut input, &mut out).and_then(|_| out.sync_all()) {
        // Leave no half-written file behind: it would block the next attempt.
        drop(out);
        let _ = fs::remove_file(target);
        return Err(e);
    }
    Ok(true)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn default_config(root: &Path) -> PathBuf {
        let config = root.join("bundled config");
        fs::create_dir_all(config.join("tasks").join("examples")).unwrap();
        fs::write(config.join("plans.yaml"), "plans: default\n").unwrap();
        fs::write(config.join("routes.yaml"), "routes: default\n").unwrap();
        fs::write(
            config.join("tasks").join("examples").join("review.yaml"),
            "task: example\n",
        )
        .unwrap();
        config
    }

    fn home_in(folder: &Path) -> Home {
        resolve(&HomeEnv::default(), folder)
    }

    #[test]
    fn home_is_a_named_folder_in_app_data_unless_gleaner_home_is_set() {
        let app_data = Path::new("/users/me/AppData/Roaming");
        let home = resolve(&HomeEnv::default(), app_data);
        assert_eq!(home.root, app_data.join("Gleaner Dispatch"));
        assert_eq!(home.config_dir, home.root.join("config"));
        assert_eq!(home.data_dir, home.root.join("data"));
        assert_eq!(home.logs_dir(), home.root.join("data").join("logs"));
        assert!(!home.chosen_by_owner);

        let env = HomeEnv {
            home: Some("/srv/gleaner".into()),
            ..Default::default()
        };
        let home = resolve(&env, app_data);
        assert_eq!(home.root, PathBuf::from("/srv/gleaner"));
        assert!(home.chosen_by_owner);
    }

    /// The backend runs in the home folder, not where the app was started, so a relative
    /// folder must be made whole here, once, or the two would mean different folders.
    #[test]
    fn relative_folders_are_read_against_the_folder_the_app_was_started_in() {
        let tmp = tempfile::tempdir().unwrap();
        let started_in = tmp.path().join("started here");
        let env = HomeEnv {
            home: Some("profile".into()),
            config_dir: Some(Path::new("..").join("shared config").into_os_string()),
            data_dir: None,
            started_in: started_in.clone(),
        };
        let home = resolve(&env, &tmp.path().join("app data"));
        assert_eq!(home.root, started_in.join("profile"));
        assert_eq!(home.config_dir, started_in.join("..").join("shared config"));
        assert_eq!(home.data_dir, started_in.join("profile").join("data"));
        assert!(home.root.is_absolute() && home.config_dir.is_absolute());

        // A full path stays as it is.
        let elsewhere = tmp.path().join("elsewhere");
        let env = HomeEnv {
            home: Some(elsewhere.clone().into_os_string()),
            started_in,
            ..Default::default()
        };
        assert_eq!(resolve(&env, tmp.path()).root, elsewhere);
    }

    #[test]
    fn blank_variables_count_as_unset_and_folder_variables_move_one_folder() {
        let env = HomeEnv {
            home: Some("  ".into()),
            config_dir: Some("/etc/gleaner".into()),
            ..Default::default()
        };
        let home = resolve(&env, Path::new("/data"));
        assert_eq!(home.root, PathBuf::from("/data/Gleaner Dispatch"));
        assert_eq!(home.config_dir, PathBuf::from("/etc/gleaner"));
        assert_eq!(home.data_dir, PathBuf::from("/data/Gleaner Dispatch/data"));
    }

    #[test]
    fn first_start_copies_the_default_config() {
        let tmp = tempfile::tempdir().unwrap();
        let defaults = default_config(tmp.path());
        let home = home_in(&tmp.path().join("app data"));

        let prepared = prepare(&home, &defaults).unwrap();

        assert_eq!(
            prepared.copied,
            vec![
                PathBuf::from("plans.yaml"),
                PathBuf::from("routes.yaml"),
                Path::new("tasks").join("examples").join("review.yaml"),
            ]
        );
        assert_eq!(
            fs::read_to_string(home.config_dir.join("plans.yaml")).unwrap(),
            "plans: default\n"
        );
        assert!(home.logs_dir().is_dir());
    }

    #[test]
    fn second_start_changes_nothing_even_after_the_owner_deleted_a_file() {
        let tmp = tempfile::tempdir().unwrap();
        let defaults = default_config(tmp.path());
        let home = home_in(&tmp.path().join("app data"));
        prepare(&home, &defaults).unwrap();
        fs::write(home.config_dir.join("plans.yaml"), "plans: mine\n").unwrap();
        fs::remove_file(home.config_dir.join("routes.yaml")).unwrap();

        let prepared = prepare(&home, &defaults).unwrap();

        assert!(prepared.copied.is_empty());
        assert_eq!(
            fs::read_to_string(home.config_dir.join("plans.yaml")).unwrap(),
            "plans: mine\n"
        );
        assert!(!home.config_dir.join("routes.yaml").exists());
    }

    #[test]
    fn existing_files_are_never_overwritten() {
        let tmp = tempfile::tempdir().unwrap();
        let defaults = default_config(tmp.path());
        let home = home_in(&tmp.path().join("app data"));
        // A config folder without plans.yaml, but with the owner's own routes.
        fs::create_dir_all(home.config_dir.join("tasks")).unwrap();
        fs::write(home.config_dir.join("routes.yaml"), "routes: mine\n").unwrap();

        let prepared = prepare(&home, &defaults).unwrap();

        assert_eq!(
            prepared.copied,
            vec![
                PathBuf::from("plans.yaml"),
                Path::new("tasks").join("examples").join("review.yaml")
            ]
        );
        assert_eq!(
            fs::read_to_string(home.config_dir.join("routes.yaml")).unwrap(),
            "routes: mine\n"
        );
    }

    #[test]
    fn works_in_a_folder_with_spaces_and_accents() {
        let tmp = tempfile::tempdir().unwrap();
        let defaults = default_config(&tmp.path().join("Configuração padrão"));
        let app_data = tmp
            .path()
            .join("Usuários")
            .join("João da Silva")
            .join("Área de trabalho");
        let home = home_in(&app_data);

        let prepared = prepare(&home, &defaults).unwrap();

        assert_eq!(prepared.copied.len(), 3);
        assert!(home.root.ends_with("Gleaner Dispatch"));
        assert!(home
            .config_dir
            .join("tasks")
            .join("examples")
            .join("review.yaml")
            .is_file());
        assert!(home.logs_dir().is_dir());
    }

    #[test]
    fn a_missing_default_config_is_an_error_not_a_silent_empty_home() {
        let tmp = tempfile::tempdir().unwrap();
        let home = home_in(tmp.path());
        assert!(prepare(&home, &tmp.path().join("nothing here")).is_err());
    }
}
