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
//! 2026-07-09 14:23:01.123  INFO   expense    create_expense tag_count=2 → ok id=42 (1.2ms)
//! └─────── stamp ────────┘  └lvl┘  └service┘  └──────────────── message ─────────────┘
//! ```

use std::fs::OpenOptions;
use std::io::Write;
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Mutex;
use std::time::Instant;

use crate::error::AppError;

pub struct DebugLog {
    log_path: String,
    /// Marker file whose presence means "debug logging is on".
    flag_path: String,
    enabled: AtomicBool,
    write_lock: Mutex<()>,
}

pub fn safe_date(value: Option<&str>) -> String {
    match value {
        None => "all".into(),
        Some(value) => chrono::NaiveDate::parse_from_str(value, "%Y-%m-%d")
            .map(|date| date.format("%Y-%m-%d").to_string())
            .unwrap_or_else(|_| "invalid".into()),
    }
}

pub fn safe_timestamp(value: &str) -> String {
    chrono::DateTime::parse_from_rfc3339(value)
        .map(|date| date.to_rfc3339_opts(chrono::SecondsFormat::Secs, true))
        .unwrap_or_else(|_| "invalid".into())
}

impl DebugLog {
    /// The on/off state is read from the marker file's presence.
    pub fn new(log_path: String, flag_path: String) -> Self {
        let enabled = Path::new(&flag_path).exists();
        Self {
            log_path,
            flag_path,
            enabled: AtomicBool::new(enabled),
            write_lock: Mutex::new(()),
        }
    }

    pub fn enabled(&self) -> bool {
        self.enabled.load(Ordering::Relaxed)
    }

    /// Enable/disable logging and persist the choice. State changes only after
    /// its marker-file operation succeeds, so memory and disk cannot disagree.
    pub fn set_enabled(&self, on: bool) -> Result<(), AppError> {
        let _guard = self.write_lock.lock().unwrap_or_else(|e| e.into_inner());
        if on {
            std::fs::write(&self.flag_path, b"1")?;
            self.enabled.store(true, Ordering::Relaxed);
            self.write_line("INFO", "log", "set_debug_logging enabled=true outcome=ok");
        } else {
            if let Err(e) = std::fs::remove_file(&self.flag_path) {
                if e.kind() != std::io::ErrorKind::NotFound {
                    if self.enabled() {
                        self.write_line(
                            "ERROR",
                            "log",
                            "set_debug_logging enabled=false outcome=err kind=io",
                        );
                    }
                    return Err(e.into());
                }
            }
            if self.enabled() {
                self.write_line(
                    "INFO",
                    "log",
                    "set_debug_logging enabled=false outcome=ok",
                );
            }
            self.enabled.store(false, Ordering::Relaxed);
        }
        Ok(())
    }

    /// Truncate the log file.
    pub fn clear(&self) -> Result<(), AppError> {
        let _guard = self.write_lock.lock().unwrap_or_else(|e| e.into_inner());
        OpenOptions::new()
            .create(true)
            .write(true)
            .truncate(true)
            .open(&self.log_path)?;
        Ok(())
    }

    pub fn read_bytes(&self) -> Result<Vec<u8>, AppError> {
        let _guard = self.write_lock.lock().unwrap_or_else(|e| e.into_inner());
        match std::fs::read(&self.log_path) {
            Ok(bytes) => Ok(bytes),
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(Vec::new()),
            Err(e) => Err(e.into()),
        }
    }

    pub fn read_string(&self) -> Result<String, AppError> {
        let _guard = self.write_lock.lock().unwrap_or_else(|e| e.into_inner());
        match std::fs::read_to_string(&self.log_path) {
            Ok(text) => Ok(text),
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(String::new()),
            Err(e) => Err(e.into()),
        }
    }

    /// Append one formatted line. A no-op unless logging is enabled; write
    /// failures are ignored (logging must never break a user action).
    pub fn record(&self, level: &str, service: &str, message: &str) {
        let _guard = self.write_lock.lock().unwrap_or_else(|e| e.into_inner());
        if !self.enabled() {
            return;
        }
        self.write_line(level, service, message);
    }

    fn write_line(&self, level: &str, service: &str, message: &str) {
        let level = normalize_level(level);
        let service: String = service
            .trim()
            .chars()
            .take(24)
            .map(|c| {
                if c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | ':' | '-') {
                    c.to_ascii_lowercase()
                } else {
                    '_'
                }
            })
            .collect();
        let service = if service.is_empty() { "unknown" } else { &service };
        let message = sanitize(message, 2_048);
        if message.is_empty() {
            return;
        }
        let line = format_log_line(&now_stamp(), level, service, &message);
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
    pub fn traced<T, F, A>(
        &self,
        success_level: &str,
        service: &str,
        call: &str,
        args: A,
        f: F,
    ) -> Result<T, AppError>
    where
        F: FnOnce() -> Result<T, AppError>,
        A: FnOnce() -> String,
    {
        self.traced_detail(success_level, service, call, args, f, |_| String::new())
    }

    /// Like [`Self::traced`], but `detail` turns a successful value into extra
    /// context (row/byte counts, etc.) appended after `ok`.
    pub fn traced_detail<T, F, A, D>(
        &self,
        success_level: &str,
        service: &str,
        call: &str,
        args: A,
        f: F,
        detail: D,
    ) -> Result<T, AppError>
    where
        F: FnOnce() -> Result<T, AppError>,
        A: FnOnce() -> String,
        D: FnOnce(&T) -> String,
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
                (success_level, outcome)
            }
            Err(e) => (e.log_level(), format!("err kind={}", e.kind())),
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

fn normalize_level(level: &str) -> &'static str {
    match level.trim().to_ascii_uppercase().as_str() {
        "DEBUG" => "DEBUG",
        "WARN" => "WARN",
        "ERROR" => "ERROR",
        _ => "INFO",
    }
}

fn sanitize(value: &str, max_chars: usize) -> String {
    value
        .trim()
        .chars()
        .take(max_chars)
        .map(|c| if c.is_control() { ' ' } else { c })
        .collect()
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
    fn date_metadata_is_normalized_without_copying_invalid_input() {
        assert_eq!(safe_date(None), "all");
        assert_eq!(safe_date(Some("2026-07-15")), "2026-07-15");
        assert_eq!(safe_date(Some("private search text")), "invalid");
        assert_eq!(
            safe_timestamp("2026-07-15T10:30:00+08:00"),
            "2026-07-15T10:30:00+08:00"
        );
        assert_eq!(safe_timestamp("private note"), "invalid");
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
        let ok = log.traced("DEBUG", "test", "do_thing", || "n=1".into(), || Ok(42));
        assert_eq!(ok.unwrap(), 42);
        let err: Result<i32, AppError> = log.traced(
            "DEBUG",
            "test",
            "do_thing",
            String::new,
            || Err(AppError::Validation("private value".into())),
        );
        assert!(matches!(err, Err(AppError::Validation(_))));

        let contents = std::fs::read_to_string(&log_path).unwrap();
        assert!(contents.contains("do_thing n=1 → ok"));
        assert!(contents.contains("DEBUG"));
        assert!(contents.contains("do_thing → err kind=validation"));
        assert!(contents.contains("WARN"));
        assert!(!contents.contains("private value"));
        cleanup(log_path, flag_path);
    }

    #[test]
    fn traced_skips_arg_formatting_when_disabled() {
        let (log, log_path, flag_path) = log(false);
        let ok = log.traced(
            "DEBUG",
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
            .contains("set_debug_logging enabled=false outcome=ok"));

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

    #[test]
    fn record_normalizes_level_and_keeps_fields_on_one_bounded_line() {
        let (log, log_path, flag_path) = log(true);
        let long = "x".repeat(3_000);

        log.record("debug", "ui\nforged", &format!("event\r\n{long}"));

        let contents = std::fs::read_to_string(&log_path).unwrap();
        assert_eq!(contents.lines().count(), 1);
        assert!(contents.contains("DEBUG"));
        assert!(contents.contains("ui_forged"));
        assert!(contents.len() < 2_200);
        cleanup(log_path, flag_path);
    }

    #[test]
    fn traced_detail_is_lazy_and_adds_success_metadata() {
        let (log, log_path, flag_path) = log(true);

        let result = log.traced_detail(
            "INFO",
            "test",
            "load_rows",
            String::new,
            || Ok(vec![1, 2, 3]),
            |rows| format!("{} rows", rows.len()),
        );

        assert_eq!(result.unwrap(), vec![1, 2, 3]);
        let contents = std::fs::read_to_string(&log_path).unwrap();
        assert!(contents.contains("load_rows → ok 3 rows"));
        cleanup(log_path, flag_path);
    }
}
