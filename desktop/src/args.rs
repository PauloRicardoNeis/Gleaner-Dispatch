//! The app's command-line flags.
//!
//! - `--hidden`: start in the tray without opening the window (used when it starts at sign-in).
//! - `--quit`: ask the copy that is already running to quit, exactly as its tray's Quit does
//!   (including the question when a run is in progress), then end. When no copy runs, it just
//!   ends. Scripts and CI use it to stop the app cleanly.

use std::ffi::OsString;

#[derive(Debug, Default, Clone, Copy, PartialEq, Eq)]
pub struct Args {
    pub hidden: bool,
    pub quit: bool,
}

impl Args {
    /// Reads the flags from the whole command line (the program's name first). Anything else
    /// is ignored, since the system may add arguments of its own.
    pub fn parse<I: IntoIterator<Item = T>, T: Into<OsString>>(args: I) -> Args {
        let mut parsed = Args::default();
        for arg in args.into_iter().skip(1) {
            match arg.into().to_str() {
                Some("--hidden") => parsed.hidden = true,
                Some("--quit") => parsed.quit = true,
                _ => {}
            }
        }
        parsed
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_known_flags_and_ignores_the_rest() {
        assert_eq!(Args::parse(["app"]), Args::default());
        assert_eq!(
            Args::parse(["app", "--hidden"]),
            Args {
                hidden: true,
                quit: false
            }
        );
        assert_eq!(
            Args::parse(["app", "-psn_0_12345", "--quit"]),
            Args {
                hidden: false,
                quit: true
            }
        );
        // The program's own name never counts, even if it looks like a flag.
        assert_eq!(Args::parse(["--quit"]), Args::default());
    }
}
