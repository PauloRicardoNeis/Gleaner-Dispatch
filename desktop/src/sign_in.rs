//! "Start at sign-in": registers the app with the system so it starts, hidden in the tray, when
//! you sign in. Each system's usual mechanism, for the signed-in user only:
//!
//! - Windows: a value named "Gleaner Dispatch" under
//!   `HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Run`, which Task Manager's
//!   Startup apps page lists and can switch off.
//! - macOS: a launch agent, `~/Library/LaunchAgents/com.gleanerdispatch.desktop.plist`.
//! - Linux: `~/.config/autostart/Gleaner Dispatch.desktop`, which desktops that follow the
//!   freedesktop.org rules (GNOME, KDE, Xfce, ...) start at sign-in.
//!
//! The system's own entry is the only record: the tray's tick box reads it every time the menu
//! is built, so switching it off by hand (in Task Manager, say) shows in the tray too.
//!
//! It is on by default: an installed app registers itself once, when the owner has never chosen
//! (see [`on_by_default`]). After that only the owner changes it.

use std::path::{Path, PathBuf};

use auto_launch::{
    AutoLaunch, AutoLaunchBuilder, LinuxLaunchMode, MacOSLaunchMode, WindowsEnableMode,
};

/// The argument the registered command passes: start in the tray, without opening the window.
pub const HIDDEN: &str = "--hidden";

/// The name of the entry on each system.
pub fn entry_name(identifier: &str) -> String {
    if cfg!(target_os = "macos") {
        // A launch agent's label, which is also its file name, is a reverse domain name.
        identifier.to_string()
    } else {
        "Gleaner Dispatch".to_string()
    }
}

/// The program to register: the app itself, or, when it runs from an AppImage, the AppImage
/// (the app's own path is inside a temporary mount that is gone after it ends).
pub fn program(exe: &Path, appimage: Option<&Path>) -> PathBuf {
    match appimage {
        Some(image) if cfg!(target_os = "linux") && image.is_absolute() => image.to_path_buf(),
        _ => exe.to_path_buf(),
    }
}

/// Whether the app should register itself without being asked. Only when:
///
/// - the owner never chose (`choice` is what desktop-settings.json remembers);
/// - this is an installed app (`installed`) using its standard home. A home named by
///   `GLEANER_HOME` is a test or a special set-up, and the entry would start the app without
///   that variable, so on another home;
/// - the program will still be there at the next sign-in: not on a mounted macOS disk image, nor
///   at the temporary path macOS runs a downloaded app from until it is moved.
pub fn on_by_default(
    choice: Option<bool>,
    installed: bool,
    home_chosen_by_owner: bool,
    program: &Path,
) -> bool {
    let temporary = program.starts_with("/Volumes")
        || program
            .components()
            .any(|part| part.as_os_str() == "AppTranslocation");
    choice.is_none() && installed && !home_chosen_by_owner && !temporary
}

pub struct SignIn(AutoLaunch);

impl SignIn {
    pub fn new(name: &str, program: &Path) -> Result<SignIn, String> {
        let path = program
            .to_str()
            .ok_or_else(|| format!("{} is not valid Unicode", program.display()))?;
        AutoLaunchBuilder::new()
            .set_app_name(name)
            .set_app_path(path)
            .set_args(&[HIDDEN])
            // Never the machine-wide entry, even when the app runs with administrator rights.
            .set_windows_enable_mode(WindowsEnableMode::CurrentUser)
            .set_macos_launch_mode(MacOSLaunchMode::LaunchAgent)
            .set_linux_launch_mode(LinuxLaunchMode::XdgAutostart)
            .build()
            .map(SignIn)
            .map_err(|e| e.to_string())
    }

    /// The program the entry starts.
    pub fn program(&self) -> &Path {
        Path::new(self.0.get_app_path())
    }

    /// The registered entry for this app, or for another copy of it under the same name.
    pub fn is_on(&self) -> Result<bool, String> {
        self.0.is_enabled().map_err(|e| e.to_string())
    }

    /// Registers this copy of the app (replacing an entry another copy made) or removes the
    /// entry. Removing an entry that is not there is fine.
    pub fn set(&self, on: bool) -> Result<(), String> {
        let result = if on {
            self.0.enable()
        } else {
            match self.0.disable() {
                Err(auto_launch::Error::Io(e)) if e.kind() == std::io::ErrorKind::NotFound => {
                    Ok(())
                }
                other => other,
            }
        };
        result.map_err(|e| e.to_string())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn an_appimage_is_registered_instead_of_its_temporary_insides() {
        let exe = Path::new("/tmp/.mount_GleanXy/usr/bin/gleaner-dispatch");
        let image = Path::new("/home/joão/Apps/Gleaner Dispatch.AppImage");
        let chosen = program(exe, Some(image));
        if cfg!(target_os = "linux") {
            assert_eq!(chosen, image);
        } else {
            assert_eq!(chosen, exe);
        }
        assert_eq!(program(exe, None), exe);
        assert_eq!(program(exe, Some(Path::new("relative.AppImage"))), exe);
    }

    #[test]
    fn only_an_installed_app_whose_owner_never_chose_registers_itself() {
        let app = Path::new("/Applications/Gleaner Dispatch.app/Contents/MacOS/gleaner-dispatch");
        assert!(on_by_default(None, true, false, app));
        // The owner's choice stands, either way.
        assert!(!on_by_default(Some(false), true, false, app));
        assert!(!on_by_default(Some(true), true, false, app));
        // A development build, and a home named by GLEANER_HOME.
        assert!(!on_by_default(None, false, false, app));
        assert!(!on_by_default(None, true, true, app));
    }

    #[test]
    fn a_program_in_a_temporary_place_does_not_register_itself() {
        for path in [
            "/Volumes/Gleaner Dispatch/Gleaner Dispatch.app/Contents/MacOS/gleaner-dispatch",
            "/private/var/folders/x/T/AppTranslocation/1-2/d/Gleaner Dispatch.app/Contents/MacOS/gleaner-dispatch",
        ] {
            assert!(!on_by_default(None, true, false, Path::new(path)), "{path}");
        }
    }

    #[test]
    fn the_entry_is_named_for_people_except_where_the_system_wants_an_identifier() {
        let name = entry_name("com.gleanerdispatch.desktop");
        if cfg!(target_os = "macos") {
            assert_eq!(name, "com.gleanerdispatch.desktop");
        } else {
            assert_eq!(name, "Gleaner Dispatch");
        }
    }
}
