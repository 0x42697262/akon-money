//! Opt-in debug log: a plain-text trace file, separate from the SQLite DB,
//! aimed at power users and developers who need to see what the app did.
//!
//! When enabled it records every backend command call — the arguments, the
//! outcome (ok/err), and how long it took. It is **disabled by default** (an
//! absent/empty log costs nothing) and is toggled from Settings; the on/off
//! choice is persisted in a small marker file so it survives restarts.
//!
//! One bounded line per event, no timezone in the stamp:
//! ```text
//! 2026-07-09 14:23:01.123  INFO   expense    create_expense amount=1234 → ok (1.2ms)
//! └─────── stamp ────────┘  └lvl┘  └service┘  └──────────────── message ─────────────┘
//! ```

use std::fmt;
use std::fs::OpenOptions;
use std::io::Write;
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Instant;

use crate::error::AppError;

pub struct DebugLog {
    log_path: String,
    /// Marker file whose presence means "debug logging is on".
    flag_path: String,
    enabled: AtomicBool,
}

impl DebugLog {
    /// The on/off state is read from the marker file's presence.
    pub fn new(log_path: String, flag_path: String) -> Self {
        let enabled = Path::new(&flag_path).exists();
        Self {
            log_path,
            flag_path,
            enabled: AtomicBool::new(enabled),
        }
    }

    /// The log file's location, for size/content/export reads.
    pub fn path(&self) -> &str {
        &self.log_path
    }

    pub fn enabled(&self) -> bool {
        self.enabled.load(Ordering::Relaxed)
    }

    /// Enable/disable logging and persist the choice. When turning **off** we
    /// record the transition before flipping the flag (so the line still
    /// lands); when turning **on** we flip first so the "enabled" line is kept.
    pub fn set_enabled(&self, on: bool) -> Result<(), AppError> {
        if on {
            std::fs::write(&self.flag_path, b"1")?;
            self.enabled.store(true, Ordering::Relaxed);
            self.record("INFO", "log", "debug logging enabled");
        } else {
            self.record("INFO", "log", "debug logging disabled");
            self.enabled.store(false, Ordering::Relaxed);
            if let Err(e) = std::fs::remove_file(&self.flag_path) {
                if e.kind() != std::io::ErrorKind::NotFound {
                    return Err(e.into());
                }
            }
        }
        Ok(())
    }

    /// Truncate the log file.
    pub fn clear(&self) -> Result<(), AppError> {
        OpenOptions::new()
            .create(true)
            .write(true)
            .truncate(true)
            .open(&self.log_path)?;
        Ok(())
    }

    /// Append one formatted line. A no-op unless logging is enabled; write
    /// failures are ignored (logging must never break a user action).
    pub fn record(&self, level: &str, service: &str, message: &str) {
        if !self.enabled() {
            return;
        }
        let line = format_log_line(&now_stamp(), level, service, message);
        if let Ok(mut f) = OpenOptions::new()
            .create(true)
            .append(true)
            .open(&self.log_path)
        {
            let _ = writeln!(f, "{line}");
        }
    }

    /// Run a backend command closure, recording the call, its outcome and how
    /// long it took as a single trace line. `args` is lazy — when logging is
    /// off (the common case) neither it nor any timing/formatting work runs.
    pub fn traced<T, E, F, A>(&self, service: &str, call: &str, args: A, f: F) -> Result<T, E>
    where
        F: FnOnce() -> Result<T, E>,
        A: FnOnce() -> String,
        E: fmt::Display,
    {
        self.traced_detail(service, call, args, f, |_| String::new())
    }

    /// Like [`Self::traced`], but `detail` turns a successful value into extra
    /// context (row/byte counts, etc.) appended after `ok`.
    pub fn traced_detail<T, E, F, A, D>(
        &self,
        service: &str,
        call: &str,
        args: A,
        f: F,
        detail: D,
    ) -> Result<T, E>
    where
        F: FnOnce() -> Result<T, E>,
        A: FnOnce() -> String,
        D: FnOnce(&T) -> String,
        E: fmt::Display,
    {
        if !self.enabled() {
            return f();
        }
        let start = Instant::now();
        let result = f();
        let ms = start.elapsed().as_secs_f64() * 1000.0;
        let (level, outcome) = match &result {
            Ok(value) => {
                let extra = detail(value);
                let outcome = if extra.is_empty() {
                    "ok".to_string()
                } else {
                    format!("ok {extra}")
                };
                ("INFO", outcome)
            }
            Err(e) => ("ERROR", format!("err: {e}")),
        };
        let args = args();
        let space = if args.is_empty() { "" } else { " " };
        self.record(
            level,
            service,
            &format!("{call}{space}{args} → {outcome} ({ms:.1}ms)"),
        );
        result
    }
}

/// Timestamp for a log line: `YYYY-MM-DD HH:MM:SS.mmm`, in the system's local
/// time with no timezone suffix.
fn now_stamp() -> String {
    chrono::Local::now()
        .format("%Y-%m-%d %H:%M:%S%.3f")
        .to_string()
}

/// One aligned, greppable line: `STAMP  LEVEL  SERVICE  MESSAGE`.
fn format_log_line(stamp: &str, level: &str, service: &str, message: &str) -> String {
    format!("{stamp}  {level:<5}  {service:<9}  {message}")
}

/// Just the file name of a path, for tidy log lines (full paths can be long
/// and leak directory structure).
pub fn base_name(path: &str) -> String {
    Path::new(path)
        .file_name()
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_else(|| path.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn tmp(name: &str) -> std::path::PathBuf {
        let stamp = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        std::env::temp_dir().join(format!(
            "akon_money_{}_{}_{}",
            std::process::id(),
            stamp,
            name
        ))
    }

    /// A `DebugLog` backed by temp files.
    fn log(enabled: bool) -> (DebugLog, std::path::PathBuf, std::path::PathBuf) {
        let log_path = tmp("debug.log");
        let flag_path = tmp("debug.on");
        if enabled {
            std::fs::write(&flag_path, b"1").unwrap();
        }
        let log = DebugLog::new(
            log_path.to_string_lossy().into_owned(),
            flag_path.to_string_lossy().into_owned(),
        );
        (log, log_path, flag_path)
    }

    fn cleanup(log_path: std::path::PathBuf, flag_path: std::path::PathBuf) {
        let _ = std::fs::remove_file(log_path);
        let _ = std::fs::remove_file(flag_path);
    }

    #[test]
    fn format_log_line_is_aligned_and_has_no_timezone_suffix() {
        let line = format_log_line(
            "2026-07-09 14:23:01.123",
            "INFO",
            "expense",
            "create_expense → ok",
        );
        assert_eq!(
            line,
            "2026-07-09 14:23:01.123  INFO   expense    create_expense → ok"
        );
        assert!(!line.contains('+'), "no timezone offset in the stamp");
        assert!(!line.contains('Z'), "no zulu marker in the stamp");
    }

    #[test]
    fn now_stamp_has_local_datetime_shape() {
        let stamp = now_stamp();
        // "YYYY-MM-DD HH:MM:SS.mmm" — 23 chars, no offset/Z.
        assert_eq!(stamp.len(), 23, "unexpected stamp: {stamp}");
        assert!(!stamp.contains('+') && !stamp.ends_with('Z'));
    }

    #[test]
    fn record_writes_nothing_when_disabled() {
        let (log, log_path, flag_path) = log(false);
        log.record("INFO", "test", "should not appear");
        assert!(
            std::fs::read_to_string(&log_path).unwrap_or_default().is_empty(),
            "disabled logging must not write"
        );
        cleanup(log_path, flag_path);
    }

    #[test]
    fn record_appends_formatted_line_when_enabled() {
        let (log, log_path, flag_path) = log(true);
        log.record("WARN", "test", "hello world");
        let contents = std::fs::read_to_string(&log_path).unwrap();
        assert!(contents.contains("WARN"));
        assert!(contents.contains("test"));
        assert!(contents.trim_end().ends_with("hello world"));
        assert_eq!(contents.lines().count(), 1);
        cleanup(log_path, flag_path);
    }

    #[test]
    fn traced_records_outcome_and_is_transparent_to_result() {
        let (log, log_path, flag_path) = log(true);
        let ok: Result<i32, String> = log.traced("test", "do_thing", || "n=1".into(), || Ok(42));
        assert_eq!(ok.unwrap(), 42);
        let err: Result<i32, String> =
            log.traced("test", "do_thing", String::new, || Err("boom".into()));
        assert_eq!(err.unwrap_err(), "boom");

        let contents = std::fs::read_to_string(&log_path).unwrap();
        assert!(contents.contains("do_thing n=1 → ok"));
        assert!(contents.contains("do_thing → err: boom"));
        assert!(contents.contains("ERROR"));
        cleanup(log_path, flag_path);
    }

    #[test]
    fn traced_skips_arg_formatting_when_disabled() {
        let (log, log_path, flag_path) = log(false);
        let ok: Result<i32, String> = log.traced(
            "test",
            "do_thing",
            || panic!("args must not be built when logging is off"),
            || Ok(7),
        );
        assert_eq!(ok.unwrap(), 7);
        cleanup(log_path, flag_path);
    }

    #[test]
    fn set_enabled_persists_and_toggles_the_marker() {
        let (log, log_path, flag_path) = log(false);
        assert!(!log.enabled());

        log.set_enabled(true).unwrap();
        assert!(log.enabled());
        assert!(flag_path.exists(), "marker file created when enabled");

        log.set_enabled(false).unwrap();
        assert!(!log.enabled());
        assert!(!flag_path.exists(), "marker file removed when disabled");
        // Turning off is itself recorded (before the flag flips).
        assert!(std::fs::read_to_string(&log_path)
            .unwrap()
            .contains("debug logging disabled"));

        cleanup(log_path, flag_path);
    }

    #[test]
    fn clear_truncates_existing_log() {
        let (log, log_path, flag_path) = log(true);
        std::fs::write(&log_path, "one\ntwo\n").unwrap();

        log.clear().unwrap();

        assert_eq!(std::fs::read_to_string(&log_path).unwrap(), "");
        cleanup(log_path, flag_path);
    }
}
