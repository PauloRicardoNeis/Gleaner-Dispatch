//! The files the app ships with: a trimmed Java runtime, the backend's jar and the default
//! config. In an installed app they are in its resource folder; while developing, in
//! `desktop/resources/` (filled by `./gradlew desktopResources` in `backend/`).

use std::path::{Path, PathBuf};

/// One folder holding `runtime/`, `backend/gleaner-dispatch.jar` and `config/`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Bundle {
    pub root: PathBuf,
}

impl Bundle {
    pub fn java(&self) -> PathBuf {
        let name = if cfg!(windows) { "java.exe" } else { "java" };
        self.root.join("runtime").join("bin").join(name)
    }

    pub fn jar(&self) -> PathBuf {
        self.root.join("backend").join("gleaner-dispatch.jar")
    }

    pub fn default_config(&self) -> PathBuf {
        self.root.join("config")
    }

    fn complete(&self) -> bool {
        self.java().is_file()
            && self.jar().is_file()
            && self.default_config().join("plans.yaml").is_file()
    }
}

/// The first of `candidates` that holds all three. The error lists where it looked.
pub fn locate(candidates: &[PathBuf]) -> Result<Bundle, String> {
    candidates
        .iter()
        .map(|root| Bundle { root: root.clone() })
        .find(Bundle::complete)
        .ok_or_else(|| {
            let looked: Vec<String> = candidates.iter().map(|p| p.display().to_string()).collect();
            format!(
                "The app's bundled Java runtime and backend were not found (looked in: {}). \
                 Reinstall the app, or when building it yourself run `./gradlew desktopResources -PwithFrontend` in backend/.",
                looked.join("; ")
            )
        })
}

/// Where to look, best first: `GLEANER_DESKTOP_RESOURCES`, the app's resource folder, and in a
/// development build the source tree's `desktop/resources/`.
pub fn candidates(env_override: Option<PathBuf>, resource_dir: Option<PathBuf>) -> Vec<PathBuf> {
    let mut list = Vec::new();
    list.extend(env_override);
    list.extend(resource_dir);
    if cfg!(debug_assertions) {
        list.push(Path::new(env!("CARGO_MANIFEST_DIR")).join("resources"));
    }
    list
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;

    fn fill(root: &Path) {
        fs::create_dir_all(root.join("runtime").join("bin")).unwrap();
        fs::write(Bundle { root: root.into() }.java(), "").unwrap();
        fs::create_dir_all(root.join("backend")).unwrap();
        fs::write(root.join("backend").join("gleaner-dispatch.jar"), "").unwrap();
        fs::create_dir_all(root.join("config")).unwrap();
        fs::write(root.join("config").join("plans.yaml"), "").unwrap();
    }

    #[test]
    fn takes_the_first_complete_folder() {
        let tmp = tempfile::tempdir().unwrap();
        let half = tmp.path().join("half");
        fs::create_dir_all(half.join("backend")).unwrap();
        let full = tmp.path().join("Recursos do app");
        fill(&full);
        let bundle = locate(&[half, full.clone()]).unwrap();
        assert_eq!(bundle.root, full);
        assert!(bundle
            .jar()
            .ends_with(Path::new("backend").join("gleaner-dispatch.jar")));
    }

    #[test]
    fn says_where_it_looked() {
        let error =
            locate(&[PathBuf::from("/nowhere/a"), PathBuf::from("/nowhere/b")]).unwrap_err();
        assert!(
            error.contains("/nowhere/a") && error.contains("/nowhere/b"),
            "{error}"
        );
    }

    #[test]
    fn the_override_comes_first() {
        let list = candidates(Some("/override".into()), Some("/resources".into()));
        assert_eq!(
            &list[..2],
            &[PathBuf::from("/override"), PathBuf::from("/resources")]
        );
    }
}
