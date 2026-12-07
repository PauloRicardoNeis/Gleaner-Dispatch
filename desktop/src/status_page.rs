//! The plain page the window shows whenever there is no backend to show: while it starts, when
//! it failed, while it stops. It says what is happening, shows the end of the backend's log, and
//! offers "Open log folder" and "Try again". Never a blank window.
//!
//! The page has no script and needs none: it reloads itself while something is going on, and
//! its two buttons are links the shell catches (see navigation.rs). Every piece of text on it
//! is escaped, because log lines can contain anything, including text from task files.

use crate::supervisor::Phase;

/// Everything the page shows.
pub struct Page<'a> {
    pub phase: &'a Phase,
    pub log_path: &'a str,
    pub log_lines: &'a [String],
    pub version: &'a str,
}

/// Escapes text for HTML.
pub fn escape(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for c in text.chars() {
        match c {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            '\'' => out.push_str("&#39;"),
            c if c.is_control() && c != '\n' && c != '\t' => out.push('\u{fffd}'),
            c => out.push(c),
        }
    }
    out
}

/// The title, the sentence below it, whether "Try again" makes sense, and how often to reload.
fn wording(phase: &Phase) -> (&'static str, String, bool, Option<u32>) {
    match phase {
        Phase::Starting { port } => (
            "Starting Gleaner Dispatch…",
            format!("The backend is starting on port {port}. This usually takes a few seconds; the first start after installing can take a minute."),
            false,
            Some(1),
        ),
        Phase::Running { port } | Phase::Attached { port, .. } => (
            "Opening the dashboard…",
            format!("The backend answers on port {port}."),
            false,
            Some(1),
        ),
        Phase::Failed { reason } => ("Gleaner Dispatch is not running", reason.clone(), true, None),
        Phase::Stopping => (
            "Stopping Gleaner Dispatch…",
            "Stopping the backend and any agent it started. This can take a few seconds.".into(),
            false,
            Some(1),
        ),
        Phase::Stopped => ("Gleaner Dispatch has stopped", "The backend is not running.".into(), false, None),
    }
}

pub fn render(page: &Page<'_>) -> String {
    let (title, detail, can_retry, refresh) = wording(page.phase);
    let refresh = refresh
        .map(|s| format!(r#"<meta http-equiv="refresh" content="{s}">"#))
        .unwrap_or_default();
    let retry = if can_retry {
        r#"<a class="button primary" href="/retry">Try again</a>"#
    } else {
        ""
    };
    let log = if page.log_lines.is_empty() {
        "<p class=\"muted\">The log is empty so far.</p>".to_string()
    } else {
        format!("<pre>{}</pre>", escape(&page.log_lines.join("\n")))
    };
    let busy = if refresh.is_empty() {
        ""
    } else {
        r#"<span class="pulse" aria-hidden="true"></span>"#
    };
    format!(
        r#"<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'">
{refresh}
<title>Gleaner Dispatch</title>
<style>
  :root {{ color-scheme: dark; }}
  body {{ margin: 0; background: #101211; color: #eceFea; font: 14px/1.5 "IBM Plex Sans", system-ui, sans-serif; }}
  main {{ max-width: 860px; margin: 0 auto; padding: 48px 32px; }}
  .brand {{ display: flex; align-items: center; gap: 10px; font-weight: 700; letter-spacing: .08em; text-transform: uppercase; font-size: 13px; color: #a2a9a2; }}
  .mark {{ width: 11px; height: 11px; border-radius: 3px; background: #a8c09a; box-shadow: 0 0 14px 1px rgba(168,192,154,.6); }}
  h1 {{ font-size: 22px; font-weight: 600; margin: 28px 0 8px; display: flex; align-items: center; gap: 12px; }}
  p {{ margin: 0 0 16px; max-width: 70ch; }}
  .muted {{ color: #a2a9a2; }}
  .actions {{ display: flex; gap: 8px; margin: 20px 0 28px; }}
  .button {{ display: inline-block; padding: 7px 14px; border: 1px solid #2c312e; border-radius: 3px; color: #eceFea; text-decoration: none; background: #1b1e1c; }}
  .button:hover, .button:focus-visible {{ border-color: #a8c09a; outline: none; }}
  .button.primary {{ background: #a8c09a; color: #16210f; border-color: #a8c09a; font-weight: 600; }}
  h2 {{ font-size: 11px; text-transform: uppercase; letter-spacing: .08em; color: #a2a9a2; margin: 0 0 8px; font-weight: 600; }}
  pre {{ background: #151716; border: 1px solid #2c312e; border-radius: 4px; padding: 12px 14px; margin: 0; max-height: 50vh; overflow: auto;
         font: 12px/1.5 "IBM Plex Mono", ui-monospace, monospace; white-space: pre-wrap; word-break: break-word; color: #c9cfc8; }}
  .path {{ font-family: "IBM Plex Mono", ui-monospace, monospace; font-size: 12px; color: #a2a9a2; word-break: break-all; }}
  .pulse {{ width: 9px; height: 9px; border-radius: 50%; background: #a8c09a; animation: pulse 1.6s ease-in-out infinite; }}
  @keyframes pulse {{ 0%, 100% {{ opacity: .25; }} 50% {{ opacity: 1; }} }}
  @media (prefers-reduced-motion: reduce) {{ .pulse {{ animation: none; }} }}
</style>
</head>
<body>
<main>
  <div class="brand"><span class="mark"></span>Gleaner Dispatch <span class="muted">{version}</span></div>
  <h1>{busy}{title}</h1>
  <p>{detail}</p>
  <div class="actions">{retry}<a class="button" href="/open-logs">Open log folder</a></div>
  <h2>End of the backend's log</h2>
  <p class="path">{log_path}</p>
  {log}
</main>
</body>
</html>
"#,
        version = escape(page.version),
        title = escape(title),
        detail = escape(&detail),
        log_path = escape(page.log_path),
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    fn render_phase(phase: &Phase, lines: &[String]) -> String {
        render(&Page {
            phase,
            log_path: "/home/João/Gleaner Dispatch/data/logs/backend.log",
            log_lines: lines,
            version: "0.1.0",
        })
    }

    #[test]
    fn a_failure_offers_both_buttons_and_does_not_reload() {
        let html = render_phase(
            &Phase::Failed {
                reason: "The backend stopped while starting.".into(),
            },
            &[],
        );
        assert!(html.contains("Try again"));
        assert!(html.contains("href=\"/retry\""));
        assert!(html.contains("Open log folder"));
        assert!(!html.contains("http-equiv=\"refresh\""));
        assert!(html.contains("The log is empty so far."));
    }

    #[test]
    fn starting_reloads_and_has_no_retry() {
        let html = render_phase(
            &Phase::Starting { port: 8080 },
            &["Started GleanerDispatchApplication".into()],
        );
        assert!(html.contains("http-equiv=\"refresh\""));
        assert!(html.contains("port 8080"));
        assert!(!html.contains("Try again"));
        assert!(html.contains("Started GleanerDispatchApplication"));
    }

    #[test]
    fn log_lines_and_reasons_cannot_inject_markup() {
        let html = render_phase(
            &Phase::Failed {
                reason: "<img src=x onerror=alert(1)>".into(),
            },
            &["task '<script>alert(1)</script>' & \"more\"\u{7}".into()],
        );
        assert!(!html.contains("<script>alert"));
        assert!(!html.contains("<img src=x"));
        assert!(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"));
        assert!(html.contains("&amp; &quot;more&quot;\u{fffd}"));
        // And the page allows no script at all.
        assert!(html.contains("default-src 'none'"));
    }

    #[test]
    fn paths_with_accents_are_shown_as_they_are() {
        let html = render_phase(&Phase::Stopped, &[]);
        assert!(html.contains("/home/João/Gleaner Dispatch/data/logs/backend.log"));
    }
}
