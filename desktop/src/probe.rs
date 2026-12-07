//! Who is on a port: nobody, a Gleaner Dispatch, or some other program.
//!
//! A Gleaner Dispatch is recognised by its answer to `GET /api/status`: since this version it
//! says `"app": "gleaner-dispatch"` together with its process id and folders. Older builds,
//! which may still be running from the start-at-sign-in scripts, are recognised by the shape of
//! the answer alone (a `plans` list and a `lastTickAt` field).

use std::io;
use std::net::{Ipv4Addr, SocketAddr, TcpListener, TcpStream};
use std::path::PathBuf;
use std::time::Duration;

use serde_json::Value;

/// What [`identify`] learned about a Gleaner Dispatch from its status answer.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct GleanerInfo {
    pub version: Option<String>,
    /// The backend's process id, when it says it.
    pub pid: Option<u32>,
    pub config_dir: Option<PathBuf>,
    pub data_dir: Option<PathBuf>,
}

/// Who answered on a port.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Occupant {
    /// Nothing listens there.
    Free,
    /// A Gleaner Dispatch answers there.
    Gleaner(GleanerInfo),
    /// Something listens there, but it is not a Gleaner Dispatch (or it did not answer in time).
    Other(String),
}

/// Who a Gleaner Dispatch belongs to, from the shell's point of view.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Owner {
    /// The backend this app started: its process id is our child's.
    Ours,
    /// A Gleaner Dispatch someone else started (by hand, by the service scripts, another app).
    Someone,
}

/// Decides from a status answer's body whether it came from a Gleaner Dispatch.
pub fn identify(body: &str) -> Option<GleanerInfo> {
    let json: Value = serde_json::from_str(body).ok()?;
    let object = json.as_object()?;
    let says_so = object.get("app").and_then(Value::as_str) == Some("gleaner-dispatch");
    let old_shape =
        object.get("plans").map(Value::is_array) == Some(true) && object.contains_key("lastTickAt");
    if !says_so && !old_shape {
        return None;
    }
    let text = |key: &str| object.get(key).and_then(Value::as_str).map(str::to_owned);
    Some(GleanerInfo {
        version: text("version"),
        pid: object
            .get("pid")
            .and_then(Value::as_u64)
            .and_then(|p| u32::try_from(p).ok()),
        config_dir: text("configDir").map(PathBuf::from),
        data_dir: text("dataDir").map(PathBuf::from),
    })
}

/// Whether a Gleaner Dispatch is the one this app started. Only a matching process id counts:
/// a Gleaner that does not say its process id is never taken for ours, so it is never stopped.
pub fn owner(info: &GleanerInfo, our_child: Option<u32>) -> Owner {
    match (info.pid, our_child) {
        (Some(theirs), Some(ours)) if theirs == ours => Owner::Ours,
        _ => Owner::Someone,
    }
}

/// Looks at one port of this computer (127.0.0.1) and says who is there.
pub fn probe(port: u16, timeout: Duration) -> Occupant {
    let address = SocketAddr::from((Ipv4Addr::LOCALHOST, port));
    match TcpStream::connect_timeout(&address, timeout) {
        Err(e) if e.kind() == io::ErrorKind::ConnectionRefused => return Occupant::Free,
        // Windows retries a refused connection for about two seconds, so a free port can look
        // like one that does not answer. If the port can be taken, nobody listens on it.
        Err(_) if TcpListener::bind(address).is_ok() => return Occupant::Free,
        Err(e) => return Occupant::Other(format!("could not connect: {e}")),
        Ok(_) => {}
    }
    match crate::api::Api::new(port, timeout).get_text("/api/status") {
        Ok(body) => match identify(&body) {
            Some(info) => Occupant::Gleaner(info),
            None => Occupant::Other("it answers /api/status, but not as Gleaner Dispatch".into()),
        },
        Err(e) => Occupant::Other(format!(
            "it does not answer /api/status as Gleaner Dispatch ({e})"
        )),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_gleaner_says_so() {
        let info = identify(
            r#"{"app":"gleaner-dispatch","version":"0.1.0","pid":4242,
                "configDir":"C:\\Users\\João\\Gleaner Dispatch\\config","dataDir":"/d","lastTickAt":null,"plans":[]}"#,
        )
        .unwrap();
        assert_eq!(info.version.as_deref(), Some("0.1.0"));
        assert_eq!(info.pid, Some(4242));
        assert_eq!(
            info.config_dir,
            Some(PathBuf::from("C:\\Users\\João\\Gleaner Dispatch\\config"))
        );
    }

    #[test]
    fn an_older_gleaner_is_known_by_its_shape() {
        let info =
            identify(r#"{"lastTickAt":"2026-12-01T10:00:00Z","plans":[{"plan":{}}]}"#).unwrap();
        assert_eq!(info, GleanerInfo::default());
    }

    #[test]
    fn anything_else_is_not_a_gleaner() {
        for body in [
            "",
            "<html>It works!</html>",
            "[]",
            r#"{"status":"UP"}"#,
            r#"{"plans":[]}"#,
            r#"{"lastTickAt":null,"plans":"many"}"#,
            r#"{"app":"something-else","plans":{}}"#,
        ] {
            assert_eq!(identify(body), None, "{body}");
        }
    }

    #[test]
    fn only_a_matching_process_id_makes_a_gleaner_ours() {
        let with_pid = GleanerInfo {
            pid: Some(10),
            ..Default::default()
        };
        assert_eq!(owner(&with_pid, Some(10)), Owner::Ours);
        assert_eq!(owner(&with_pid, Some(11)), Owner::Someone);
        assert_eq!(owner(&with_pid, None), Owner::Someone);
        assert_eq!(owner(&GleanerInfo::default(), Some(10)), Owner::Someone);
    }

    #[test]
    fn probing_a_closed_port_finds_it_free() {
        let port = crate::port::free_port().unwrap();
        assert_eq!(probe(port, Duration::from_secs(2)), Occupant::Free);
        // Even with a timeout far too short for Windows to give up on the connection.
        assert_eq!(probe(port, Duration::from_millis(50)), Occupant::Free);
    }

    /// A tiny HTTP server that answers every request with `body`, on a port of its own.
    fn serve(body: &'static str, connections: usize) -> (u16, std::thread::JoinHandle<()>) {
        let listener = std::net::TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
        let port = listener.local_addr().unwrap().port();
        let server = std::thread::spawn(move || {
            use std::io::{Read, Write};
            for _ in 0..connections {
                let (mut stream, _) = listener.accept().unwrap();
                stream
                    .set_read_timeout(Some(Duration::from_secs(2)))
                    .unwrap();
                let mut buffer = [0u8; 2048];
                if stream.read(&mut buffer).unwrap_or(0) == 0 {
                    continue; // the probe's "is the port open" connection
                }
                let answer = format!(
                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                    body.len(),
                    body
                );
                let _ = stream.write_all(answer.as_bytes());
            }
        });
        (port, server)
    }

    #[test]
    fn probing_a_port_with_another_program_finds_something_else() {
        let (port, server) = serve(r#"{"status":"UP"}"#, 2);
        let occupant = probe(port, Duration::from_secs(3));
        server.join().unwrap();
        assert!(matches!(occupant, Occupant::Other(_)), "{occupant:?}");
    }

    #[test]
    fn probing_a_port_with_a_gleaner_finds_it() {
        let (port, server) = serve(
            r#"{"app":"gleaner-dispatch","pid":77,"lastTickAt":null,"plans":[]}"#,
            2,
        );
        let occupant = probe(port, Duration::from_secs(3));
        server.join().unwrap();
        assert_eq!(
            occupant,
            Occupant::Gleaner(GleanerInfo {
                pid: Some(77),
                ..Default::default()
            })
        );
    }
}
