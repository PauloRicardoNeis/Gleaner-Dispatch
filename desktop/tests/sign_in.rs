//! Registers and removes a "start at sign-in" entry for real, under a throw-away name, and
//! checks what the system's entry says. On Linux and macOS the entry is a file in the home
//! folder, so the test points HOME at a temporary folder first; on Windows it is a value in the
//! current user's Run key, named "Gleaner Dispatch test <process id>" and removed at the end
//! (also when the test fails).
//!
//! One test only in this file: it changes HOME for the whole process.

use std::path::{Path, PathBuf};

use gleaner_desktop::sign_in::{SignIn, HIDDEN};

struct Cleanup<'a>(&'a SignIn);

impl Drop for Cleanup<'_> {
    fn drop(&mut self) {
        let _ = self.0.set(false);
    }
}

fn entry_text(name: &str, home: &Path) -> Option<String> {
    if cfg!(windows) {
        let out = std::process::Command::new("reg")
            .args([
                "query",
                r"HKCU\Software\Microsoft\Windows\CurrentVersion\Run",
                "/v",
                name,
            ])
            .output()
            .unwrap();
        return out
            .status
            .success()
            .then(|| String::from_utf8_lossy(&out.stdout).to_string());
    }
    let file: PathBuf = if cfg!(target_os = "macos") {
        home.join("Library")
            .join("LaunchAgents")
            .join(format!("{name}.plist"))
    } else {
        home.join(".config")
            .join("autostart")
            .join(format!("{name}.desktop"))
    };
    std::fs::read_to_string(file).ok()
}

#[test]
fn registers_and_removes_the_entry_with_a_path_that_has_spaces_and_accents() {
    let home = tempfile::Builder::new()
        .prefix("sign in home ")
        .tempdir()
        .unwrap();
    if !cfg!(windows) {
        std::env::set_var("HOME", home.path());
    }
    let name = format!("Gleaner Dispatch test {}", std::process::id());
    let program = home
        .path()
        .join("Programas do João")
        .join("Gleaner Dispatch")
        .join("gleaner-dispatch");
    // macOS refuses to register a program that does not exist; a real home has ~/Library.
    std::fs::create_dir_all(program.parent().unwrap()).unwrap();
    std::fs::write(&program, b"").unwrap();
    std::fs::create_dir_all(home.path().join("Library")).unwrap();
    let sign_in = SignIn::new(&name, &program).unwrap();
    let _cleanup = Cleanup(&sign_in);

    assert!(!sign_in.is_on().unwrap());
    sign_in
        .set(false)
        .expect("removing a missing entry is fine");

    sign_in.set(true).unwrap();
    assert!(sign_in.is_on().unwrap());
    let text = entry_text(&name, home.path()).expect("the system's entry");
    assert!(text.contains("Programas do João"), "{text}");
    assert!(text.contains(HIDDEN), "{text}");
    if cfg!(all(unix, not(target_os = "macos"))) {
        // The path has spaces, so it must be quoted in the Exec line.
        assert!(text.contains("Exec=\""), "{text}");
    }

    sign_in.set(false).unwrap();
    assert!(!sign_in.is_on().unwrap());
    assert_eq!(entry_text(&name, home.path()), None);
}
