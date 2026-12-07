//! Which port the backend gets, and whether to start one at all.
//!
//! The rule: use the preferred port (8080, or `GLEANER_PORT`, or the one in the shell's
//! settings). If a Gleaner Dispatch already answers there, attach to it instead of starting a
//! second one. If some other program has the port, pick a free one. If whatever has the port
//! does not say what it is, start nothing: it may be a Gleaner Dispatch that is busy, and a
//! second backend on the same home folder would dispatch the same tasks twice.

use std::io;
use std::net::{Ipv4Addr, TcpListener};

use crate::probe::{GleanerInfo, Occupant};

/// The port when nothing else says otherwise; the same as the backend's own default.
pub const DEFAULT_PORT: u16 = 8080;

/// What the shell does about the backend.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Plan {
    /// Start our own backend on this port.
    Start { port: u16 },
    /// Show the Gleaner Dispatch that already runs on this port, and never stop it.
    Attach { port: u16, info: GleanerInfo },
    /// Start nothing and attach to nothing: who has the port could not be found out.
    Refuse { why: String },
}

/// The preferred port: `GLEANER_PORT` if it is a valid port number, else the settings' one, else 8080.
pub fn preferred(env_port: Option<&str>, settings_port: Option<u16>) -> u16 {
    env_port
        .and_then(|p| p.trim().parse::<u16>().ok())
        .filter(|p| *p != 0)
        .or(settings_port.filter(|p| *p != 0))
        .unwrap_or(DEFAULT_PORT)
}

/// Decides from who is on the preferred port. `find_free` is asked only when another program
/// is known to have the port.
pub fn plan(
    preferred: u16,
    occupant: Occupant,
    find_free: impl FnOnce() -> io::Result<u16>,
) -> io::Result<Plan> {
    match occupant {
        Occupant::Free => Ok(Plan::Start { port: preferred }),
        Occupant::Gleaner(info) => Ok(Plan::Attach {
            port: preferred,
            info,
        }),
        Occupant::Other(_) => Ok(Plan::Start { port: find_free()? }),
        Occupant::Unanswered(why) => Ok(Plan::Refuse { why }),
    }
}

/// A port on 127.0.0.1 that nothing listens on right now, chosen by the system.
///
/// Between this answer and the backend taking the port, another program could take it; the
/// backend then fails to start, and the start-up page says so and offers to try again.
pub fn free_port() -> io::Result<u16> {
    let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0))?;
    Ok(listener.local_addr()?.port())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn never() -> io::Result<u16> {
        panic!("no free port should be needed")
    }

    #[test]
    fn preferred_port_comes_from_the_environment_then_the_settings_then_8080() {
        assert_eq!(preferred(None, None), 8080);
        assert_eq!(preferred(None, Some(9000)), 9000);
        assert_eq!(preferred(Some("8091"), Some(9000)), 8091);
        assert_eq!(preferred(Some(" 8091 "), None), 8091);
        assert_eq!(preferred(Some("not a port"), Some(9000)), 9000);
        assert_eq!(preferred(Some("70000"), None), 8080);
        assert_eq!(preferred(Some("0"), Some(0)), 8080);
    }

    #[test]
    fn a_free_port_is_used() {
        assert_eq!(
            plan(8080, Occupant::Free, never).unwrap(),
            Plan::Start { port: 8080 }
        );
    }

    #[test]
    fn a_gleaner_on_the_port_is_attached_to() {
        let info = GleanerInfo {
            pid: Some(5),
            ..Default::default()
        };
        assert_eq!(
            plan(8080, Occupant::Gleaner(info.clone()), never).unwrap(),
            Plan::Attach { port: 8080, info }
        );
    }

    #[test]
    fn another_program_on_the_port_means_a_free_one_is_picked() {
        assert_eq!(
            plan(8080, Occupant::Other("nginx".into()), || Ok(51234)).unwrap(),
            Plan::Start { port: 51234 }
        );
    }

    #[test]
    fn a_program_that_does_not_say_what_it_is_means_nothing_is_started() {
        assert_eq!(
            plan(
                8080,
                Occupant::Unanswered("no answer in time".into()),
                never
            )
            .unwrap(),
            Plan::Refuse {
                why: "no answer in time".into()
            }
        );
    }

    #[test]
    fn free_port_gives_a_port_nothing_listens_on() {
        let port = free_port().unwrap();
        assert_ne!(port, 0);
        TcpListener::bind((Ipv4Addr::LOCALHOST, port)).expect("the port is free");
    }
}
