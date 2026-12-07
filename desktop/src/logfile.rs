//! The backend's log, as the shell writes it: everything the backend prints, in one file under
//! `data/logs/`, kept to a fixed size.
//!
//! When the file reaches its cap it is renamed to `<name>.1` (replacing the previous one) and a
//! new file is started, so the two together never take more than twice the cap. If the rename
//! is refused (on Windows, while another program has `<name>.1` open), the file is emptied
//! instead: the cap holds and the new lines are kept, at the price of the older ones.

use std::fs::{self, File, OpenOptions};
use std::io::{self, Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};

/// The name of the backend's log file in the logs folder.
pub const BACKEND_LOG: &str = "backend.log";
/// The default cap of one log file.
pub const DEFAULT_CAP: u64 = 5 * 1024 * 1024;

pub struct CappedLog {
    path: PathBuf,
    cap: u64,
    /// None only for the moment of a rotation.
    file: Option<File>,
    size: u64,
}

impl CappedLog {
    /// Opens the log for appending. A file already over the cap is rotated first.
    pub fn open(path: &Path, cap: u64) -> io::Result<Self> {
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent)?;
        }
        let file = OpenOptions::new().create(true).append(true).open(path)?;
        let size = file.metadata()?.len();
        let mut log = CappedLog {
            path: path.to_owned(),
            cap: cap.max(1024),
            file: Some(file),
            size,
        };
        if log.size >= log.cap {
            log.rotate()?;
        }
        Ok(log)
    }

    /// The previous file, the one a rotation renames the log to.
    pub fn previous(path: &Path) -> PathBuf {
        let mut name = path.file_name().unwrap_or_default().to_os_string();
        name.push(".1");
        path.with_file_name(name)
    }

    /// Writes some bytes, normally whole lines. Rotates first when they would pass the cap.
    pub fn write(&mut self, bytes: &[u8]) -> io::Result<()> {
        if self.size > 0 && self.size + bytes.len() as u64 > self.cap {
            // Whatever happens to the old lines, these new ones are still written below.
            let _ = self.rotate();
        }
        // One write longer than the cap on its own is cut, so one runaway line cannot fill the disk.
        let bytes = &bytes[..bytes.len().min(self.cap as usize)];
        let file = match &mut self.file {
            Some(file) => file,
            None => self.file.insert(
                OpenOptions::new()
                    .create(true)
                    .append(true)
                    .open(&self.path)?,
            ),
        };
        file.write_all(bytes)?;
        file.flush()?;
        self.size += bytes.len() as u64;
        Ok(())
    }

    fn rotate(&mut self) -> io::Result<()> {
        // Windows cannot rename a file that is open, so close it first.
        self.file = None;
        if fs::rename(&self.path, Self::previous(&self.path)).is_err() {
            // Start over in the same file. (Opened for this alone: a file opened for appending
            // cannot be cut short on Windows.)
            let _ = OpenOptions::new()
                .write(true)
                .truncate(true)
                .open(&self.path);
        }
        let file = OpenOptions::new()
            .create(true)
            .append(true)
            .open(&self.path)?;
        self.size = file.metadata()?.len();
        self.file = Some(file);
        Ok(())
    }
}

/// The last `lines` lines of a log (looking into the previous file when the current one is
/// short), with invalid UTF-8 replaced. Reads at most the last 64 kB of each file.
pub fn tail(path: &Path, lines: usize) -> Vec<String> {
    let mut found = tail_of(path, lines);
    if found.len() < lines {
        let mut earlier = tail_of(&CappedLog::previous(path), lines - found.len());
        earlier.append(&mut found);
        found = earlier;
    }
    found
}

fn tail_of(path: &Path, lines: usize) -> Vec<String> {
    const WINDOW: u64 = 64 * 1024;
    let Ok(mut file) = File::open(path) else {
        return Vec::new();
    };
    let Ok(length) = file.metadata().map(|m| m.len()) else {
        return Vec::new();
    };
    let start = length.saturating_sub(WINDOW);
    if file.seek(SeekFrom::Start(start)).is_err() {
        return Vec::new();
    }
    let mut bytes = Vec::new();
    if file.read_to_end(&mut bytes).is_err() {
        return Vec::new();
    }
    let text = String::from_utf8_lossy(&bytes);
    let mut all: Vec<&str> = text.lines().collect();
    if start > 0 && !all.is_empty() {
        all.remove(0); // probably cut in the middle
    }
    let skip = all.len().saturating_sub(lines);
    all[skip..].iter().map(|l| l.to_string()).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn keeps_under_twice_the_cap_and_the_newest_lines() {
        let tmp = tempfile::tempdir().unwrap();
        let path = tmp.path().join("logs").join(BACKEND_LOG);
        let mut log = CappedLog::open(&path, 2048).unwrap();
        for i in 0..1000 {
            log.write(format!("line {i:04} {}\n", "x".repeat(20)).as_bytes())
                .unwrap();
        }
        let current = fs::metadata(&path).unwrap().len();
        let previous = fs::metadata(CappedLog::previous(&path)).unwrap().len();
        assert!(current <= 2048, "{current}");
        assert!(previous <= 2048, "{previous}");
        let last = tail(&path, 3);
        assert_eq!(last.len(), 3);
        assert!(last[2].starts_with("line 0999"), "{last:?}");
        assert!(last[1].starts_with("line 0998"), "{last:?}");
        // Only the two files.
        let names: Vec<_> = fs::read_dir(path.parent().unwrap())
            .unwrap()
            .map(|e| e.unwrap().file_name())
            .collect();
        assert_eq!(names.len(), 2, "{names:?}");
    }

    #[test]
    fn an_oversized_file_from_before_is_rotated_on_open() {
        let tmp = tempfile::tempdir().unwrap();
        let path = tmp.path().join(BACKEND_LOG);
        fs::write(&path, vec![b'a'; 5000]).unwrap();
        let mut log = CappedLog::open(&path, 2048).unwrap();
        log.write(b"fresh\n").unwrap();
        assert_eq!(fs::read_to_string(&path).unwrap(), "fresh\n");
        assert_eq!(
            fs::metadata(CappedLog::previous(&path)).unwrap().len(),
            5000
        );
    }

    #[test]
    fn when_the_previous_file_cannot_be_replaced_no_line_is_dropped_and_the_cap_holds() {
        let tmp = tempfile::tempdir().unwrap();
        let path = tmp.path().join(BACKEND_LOG);
        // A folder that is not empty in the previous file's place: the rename fails everywhere.
        fs::create_dir_all(CappedLog::previous(&path).join("in the way")).unwrap();
        let mut log = CappedLog::open(&path, 2048).unwrap();
        for i in 0..500 {
            log.write(format!("line {i:04} {}\n", "x".repeat(20)).as_bytes())
                .unwrap();
        }
        assert!(fs::metadata(&path).unwrap().len() <= 2048);
        let text = fs::read_to_string(&path).unwrap();
        assert!(
            text.ends_with(&format!("line 0499 {}\n", "x".repeat(20))),
            "{text}"
        );
        // The line that set off each new start is the first line of the new file, not lost.
        assert!(text.starts_with("line 0"), "{text}");
        let first: usize = text[5..9].parse().unwrap();
        let lines = text.lines().count();
        assert_eq!(
            first + lines,
            500,
            "the lines since the last start are all there"
        );
    }

    #[test]
    fn one_huge_write_is_cut_to_the_cap() {
        let tmp = tempfile::tempdir().unwrap();
        let path = tmp.path().join(BACKEND_LOG);
        let mut log = CappedLog::open(&path, 4096).unwrap();
        log.write(&vec![b'z'; 100_000]).unwrap();
        assert_eq!(fs::metadata(&path).unwrap().len(), 4096);
    }

    #[test]
    fn tail_reaches_into_the_previous_file_and_survives_bad_bytes() {
        let tmp = tempfile::tempdir().unwrap();
        let path = tmp.path().join("Registros de execução").join(BACKEND_LOG);
        fs::create_dir_all(path.parent().unwrap()).unwrap();
        fs::write(CappedLog::previous(&path), "old 1\nold 2\n").unwrap();
        fs::write(&path, b"new \xff 1\n").unwrap();
        assert_eq!(
            tail(&path, 2),
            vec!["old 2".to_string(), "new \u{fffd} 1".to_string()]
        );
        assert!(tail(&tmp.path().join("missing.log"), 5).is_empty());
    }
}
