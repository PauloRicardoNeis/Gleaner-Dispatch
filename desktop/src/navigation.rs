//! What the window may show. Only two things are ever shown in it: the backend's own pages, and
//! the shell's start-up page. A link to anywhere else opens in the system's browser, and
//! anything that is not a web address (files, scripts, data) is not opened at all.

use tauri::Url;

/// The custom scheme of the shell's start-up page.
pub const SCHEME: &str = "gleaner";

/// What the shell does with a navigation.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Decision {
    /// Show it in the window.
    Allow,
    /// A button on the start-up page; do it and stay.
    Action(ShellAction),
    /// Hand it to the system's browser (or mail program) and stay.
    OpenOutside,
    /// Ignore it.
    Block,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ShellAction {
    Retry,
    OpenLogFolder,
}

/// The address of the shell's start-up page. On Windows and Android, custom schemes are served
/// as `http://<scheme>.localhost`; elsewhere as `<scheme>://localhost`.
pub fn shell_page(path: &str) -> Url {
    let base = if cfg!(any(windows, target_os = "android")) {
        format!("http://{SCHEME}.localhost")
    } else {
        format!("{SCHEME}://localhost")
    };
    Url::parse(&format!("{base}{path}")).expect("a valid address")
}

/// The backend's home page on a port.
pub fn backend_page(port: u16, path: &str) -> Url {
    Url::parse(&format!("http://127.0.0.1:{port}{path}")).expect("a valid address")
}

fn is_shell(url: &Url) -> bool {
    (url.scheme() == SCHEME && url.host_str() == Some("localhost"))
        || (url.scheme() == "http"
            && url.host_str() == Some(&format!("{SCHEME}.localhost"))
            && url.port().is_none())
}

/// Decides about one navigation, given the port of the backend shown now (if any).
pub fn decide(url: &Url, backend_port: Option<u16>) -> Decision {
    if is_shell(url) {
        return match url.path() {
            "/" | "/status" => Decision::Allow,
            "/retry" => Decision::Action(ShellAction::Retry),
            "/open-logs" => Decision::Action(ShellAction::OpenLogFolder),
            _ => Decision::Block,
        };
    }
    if let Some(port) = backend_port {
        let same_origin = url.scheme() == "http"
            && url.host_str() == Some("127.0.0.1")
            // Not `port()`: that is None for the scheme's own port (80), written out or not.
            && url.port_or_known_default() == Some(port)
            && url.username().is_empty()
            && url.password().is_none();
        if same_origin {
            return Decision::Allow;
        }
    }
    match url.scheme() {
        "about" if url.path() == "blank" => Decision::Allow,
        "http" | "https" | "mailto" => Decision::OpenOutside,
        _ => Decision::Block,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn url(text: &str) -> Url {
        Url::parse(text).unwrap()
    }

    #[test]
    fn the_backend_origin_is_shown_and_nothing_else_from_this_computer() {
        assert_eq!(
            decide(&url("http://127.0.0.1:8080/"), Some(8080)),
            Decision::Allow
        );
        assert_eq!(
            decide(&url("http://127.0.0.1:8080/runs/12?x=1#y"), Some(8080)),
            Decision::Allow
        );
        // Another port, host name or scheme is another origin: not shown in the window.
        assert_eq!(
            decide(&url("http://127.0.0.1:8081/"), Some(8080)),
            Decision::OpenOutside
        );
        assert_eq!(
            decide(&url("http://localhost:8080/"), Some(8080)),
            Decision::OpenOutside
        );
        assert_eq!(
            decide(&url("https://127.0.0.1:8080/"), Some(8080)),
            Decision::OpenOutside
        );
        assert_eq!(
            decide(&url("http://user:pw@127.0.0.1:8080/"), Some(8080)),
            Decision::OpenOutside
        );
        // Port 80 is the one a web address leaves out; it is the backend's origin all the same.
        assert_eq!(
            decide(&url("http://127.0.0.1:80/"), Some(80)),
            Decision::Allow
        );
        assert_eq!(
            decide(&url("http://127.0.0.1/runs"), Some(80)),
            Decision::Allow
        );
        assert_eq!(decide(&backend_page(80, "/"), Some(80)), Decision::Allow);
        assert_eq!(
            decide(&url("http://127.0.0.1/"), Some(8080)),
            Decision::OpenOutside
        );
        assert_eq!(
            decide(&url("https://127.0.0.1/"), Some(443)),
            Decision::OpenOutside
        );
        // While no backend is shown, its address is not allowed either.
        assert_eq!(
            decide(&url("http://127.0.0.1:8080/"), None),
            Decision::OpenOutside
        );
    }

    #[test]
    fn web_links_open_in_the_browser_and_everything_else_is_blocked() {
        assert_eq!(
            decide(&url("https://github.com/x/y/pull/3"), Some(8080)),
            Decision::OpenOutside
        );
        assert_eq!(
            decide(&url("mailto:me@example.com"), Some(8080)),
            Decision::OpenOutside
        );
        assert_eq!(
            decide(&url("file:///etc/passwd"), Some(8080)),
            Decision::Block
        );
        assert_eq!(
            decide(&url("javascript:alert(1)"), Some(8080)),
            Decision::Block
        );
        assert_eq!(
            decide(&url("data:text/html,hi"), Some(8080)),
            Decision::Block
        );
        assert_eq!(
            decide(&url("tauri://localhost/"), Some(8080)),
            Decision::Block
        );
        assert_eq!(decide(&url("about:blank"), None), Decision::Allow);
    }

    #[test]
    fn the_start_up_page_and_its_buttons() {
        assert_eq!(decide(&shell_page("/"), None), Decision::Allow);
        assert_eq!(decide(&shell_page("/status?n=3"), None), Decision::Allow);
        assert_eq!(
            decide(&shell_page("/retry"), None),
            Decision::Action(ShellAction::Retry)
        );
        assert_eq!(
            decide(&shell_page("/open-logs"), Some(8080)),
            Decision::Action(ShellAction::OpenLogFolder)
        );
        assert_eq!(decide(&shell_page("/anything-else"), None), Decision::Block);
        // Both spellings are recognised, whatever system this runs on.
        assert_eq!(
            decide(&url("gleaner://localhost/retry"), None),
            Decision::Action(ShellAction::Retry)
        );
        assert_eq!(
            decide(&url("http://gleaner.localhost/retry"), None),
            Decision::Action(ShellAction::Retry)
        );
        assert_eq!(
            decide(&url("http://gleaner.localhost:9999/retry"), None),
            Decision::OpenOutside
        );
    }
}
