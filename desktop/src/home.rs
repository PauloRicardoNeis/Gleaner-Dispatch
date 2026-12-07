//! The app's home folder: the folder that holds `config/` (plans, routes, tasks) and `data/`
//! (the database, transcripts, logs). The backend finds it through `GLEANER_HOME`.
//!
//! An installed app has no repository around it, so the home is a folder of its own in the
//! system's per-user app data folder. On the first start it gets a copy of the default
//! `config/` that ships with the app. Files that are already there are never overwritten: they
//! are the owner's own settings.
//!
//! The first-start copy is safe against being cut short (a crash, a power cut, a full disk).
//! Each file is first written under a scratch folder inside the config folder and only then put
//! in its place in one step, so a file in the config folder is always whole. And the scratch
//! folder itself is the sign that a copy is under way: it is created before the first file and
//! removed after the last, so the next start sees an unfinished copy and finishes it.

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
/// of the default config are missing from it: the owner may have deleted them on purpose. The
/// one exception is a first-start copy that was cut short, which is finished first. When the
/// folder exists without `plans.yaml`, only the missing files are added. A file the owner has
/// is never overwritten, even one that appears while this runs.
pub fn prepare(home: &Home, default_config: &Path) -> io::Result<Prepared> {
    fs::create_dir_all(&home.root)?;
    fs::create_dir_all(home.logs_dir())?;
    let mut prepared = Prepared::default();
    let scratch = home.config_dir.join(COPY_IN_PROGRESS);
    let unfinished = scratch.is_dir();
    if !unfinished && home.config_dir.join("plans.yaml").is_file() {
        return Ok(prepared);
    }
    // Emptied first: what an earlier, interrupted copy left in it may be half a file.
    if unfinished {
        fs::remove_dir_all(&scratch)?;
    }
    fs::create_dir_all(&scratch)?;
    copy_missing(
        default_config,
        &home.config_dir,
        Path::new(""),
        &scratch,
        &mut prepared.copied,
    )?;
    // Last: from here on the copy counts as done.
    fs::remove_dir_all(&scratch)?;
    Ok(prepared)
}

fn copy_missing(
    from: &Path,
    to: &Path,
    relative: &Path,
    scratch: &Path,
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
            copy_missing(&source, &target, &relative.join(&name), scratch, copied)?;
        } else if kind.is_file() && copy_if_new(&source, &target, scratch)? {
            copied.push(relative.join(&name));
        }
        // Links and anything else in the default config are not copied: it has none.
    }
    Ok(())
}

/// Copies one file unless the target exists. Returns true when it copied. The target is never
/// seen half-written: the copy is made in `scratch` (a folder on the same disk) and then put in
/// place in one step that does not replace a file that is there.
fn copy_if_new(source: &Path, target: &Path, scratch: &Path) -> io::Result<bool> {
    if target.symlink_metadata().is_ok() {
        return Ok(false);
    }
    let whole = scratch.join("file");
    let mut out = fs::File::create(&whole)?;
    io::copy(&mut fs::File::open(source)?, &mut out)?;
    out.sync_all()?;
    drop(out);
    let placed = place_if_new(&whole, target);
    let _ = fs::remove_file(&whole);
    placed
}

/// Gives the finished file `whole` the name `target`, unless something has that name already.
fn place_if_new(whole: &Path, target: &Path) -> io::Result<bool> {
    // A second name for the same file: the one step that fails rather than replace.
    match fs::hard_link(whole, target) {
        Ok(()) => Ok(true),
        Err(e) if e.kind() == io::ErrorKind::AlreadyExists => Ok(false),
        // A disk without hard links (FAT, some network shares): renaming would replace, so look
        // first. Between the look and the rename an owner's file could still appear; on such a
        // disk that cannot be ruled out.
        Err(_) if target.symlink_metadata().is_ok() => Ok(false),
        Err(_) => fs::rename(whole, target).map(|()| true),
    }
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

    /// The app was killed after plans.yaml was in place but before the rest: the scratch folder
    /// is still there, so the next start finishes the copy instead of taking it for done.
    #[test]
    fn a_first_start_copy_that_was_cut_short_is_finished_on_the_next_start() {
        let tmp = tempfile::tempdir().unwrap();
        let defaults = default_config(tmp.path());
        let home = home_in(&tmp.path().join("app data"));
        let scratch = home.config_dir.join(COPY_IN_PROGRESS);
        fs::create_dir_all(&scratch).unwrap();
        fs::write(home.config_dir.join("plans.yaml"), "plans: default\n").unwrap();
        fs::write(scratch.join("file"), "rout").unwrap(); // half of the next file

        let prepared = prepare(&home, &defaults).unwrap();

        assert_eq!(
            prepared.copied,
            vec![
                PathBuf::from("routes.yaml"),
                Path::new("tasks").join("examples").join("review.yaml"),
            ]
        );
        assert_eq!(
            fs::read_to_string(home.config_dir.join("routes.yaml")).unwrap(),
            "routes: default\n"
        );
        assert!(!scratch.exists(), "the copy counts as done");
        // And from then on the config is the owner's: nothing is added again.
        fs::remove_file(home.config_dir.join("routes.yaml")).unwrap();
        assert!(prepare(&home, &defaults).unwrap().copied.is_empty());
        assert!(!home.config_dir.join("routes.yaml").exists());
    }

    /// A copy that fails part-way leaves the sign that it is unfinished, and only whole files.
    #[test]
    fn a_copy_that_fails_leaves_no_half_file_and_is_taken_up_again() {
        let tmp = tempfile::tempdir().unwrap();
        let defaults = default_config(tmp.path());
        let home = home_in(&tmp.path().join("app data"));
        // Something in the way of the tasks folder makes the copy fail after the two files.
        fs::create_dir_all(&home.config_dir).unwrap();
        fs::write(home.config_dir.join("tasks"), "not a folder").unwrap();

        assert!(prepare(&home, &defaults).is_err());

        assert!(home.config_dir.join(COPY_IN_PROGRESS).is_dir());
        assert_eq!(
            fs::read_to_string(home.config_dir.join("plans.yaml")).unwrap(),
            "plans: default\n"
        );
        // The owner clears the way; the next start finishes.
        fs::remove_file(home.config_dir.join("tasks")).unwrap();
        let prepared = prepare(&home, &defaults).unwrap();
        assert_eq!(
            prepared.copied,
            vec![Path::new("tasks").join("examples").join("review.yaml")]
        );
        assert!(!home.config_dir.join(COPY_IN_PROGRESS).exists());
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
