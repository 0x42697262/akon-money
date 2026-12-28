//! Runs the real `akon-sync` binary for the tests: a data directory under the target's scratch
//! folder, `setup`, `serve` on a free loopback port, and the admin tools.
#![allow(dead_code, clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing, clippy::panic)]

use std::io::{BufRead, BufReader};
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Output, Stdio};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use sync::opaque::ServerKey;

pub const BIN: &str = env!("CARGO_BIN_EXE_akon-sync");
const LISTENING: &str = "akon-sync: listening on ";
const START_WAIT: Duration = Duration::from_secs(30);

/// A fresh data directory for `name`.
pub fn data_dir(name: &str) -> PathBuf {
    let dir = Path::new(env!("CARGO_TARGET_TMPDIR")).join(format!("akon-sync-{name}"));
    if dir.exists() {
        std::fs::remove_dir_all(&dir).unwrap();
    }
    dir
}

const COMMAND_WAIT: Duration = Duration::from_secs(20);
const POLL: Duration = Duration::from_millis(50);

/// Runs `akon-sync` with `args`; one that is still running after `COMMAND_WAIT` (a `serve` that
/// should have refused to start) is killed and reads as a failure.
pub fn akon(args: &[&str]) -> Output {
    let mut child = Command::new(BIN).args(args).stdout(Stdio::piped()).stderr(Stdio::piped()).spawn().unwrap();
    let mut waited = Duration::ZERO;
    while child.try_wait().unwrap().is_none() && waited < COMMAND_WAIT {
        std::thread::sleep(POLL);
        waited += POLL;
    }
    let _killed = child.kill();
    child.wait_with_output().unwrap()
}

pub fn text(output: &Output) -> String {
    String::from_utf8(output.stdout.clone()).unwrap().trim().to_string()
}

pub fn errors(output: &Output) -> String {
    String::from_utf8(output.stderr.clone()).unwrap()
}

pub fn path(dir: &Path) -> &str {
    dir.to_str().unwrap()
}

/// `akon-sync setup`: the pinned key.
pub fn setup(dir: &Path) -> ServerKey {
    let output = akon(&["setup", "--data-dir", path(dir)]);
    assert!(output.status.success(), "{}", errors(&output));
    let hex = text(&output);
    let bytes: Vec<u8> =
        (0..hex.len()).step_by(2).map(|at| u8::from_str_radix(&hex[at..at + 2], 16).unwrap()).collect();
    ServerKey(bytes.try_into().unwrap())
}

/// The shell command that mints one invite on `dir` (for `AKON_SYNC_INVITE_COMMAND`).
pub fn invite_command(dir: &Path) -> String {
    format!("{BIN} invite --data-dir {}", path(dir))
}

pub fn mint(dir: &Path) -> String {
    let output = akon(&["invite", "--data-dir", path(dir)]);
    assert!(output.status.success(), "{}", errors(&output));
    text(&output)
}

/// A running `akon-sync serve`, killed when dropped.
pub struct Running {
    pub child: Child,
    pub address: String,
    pub log: Arc<Mutex<Vec<String>>>,
}

impl Running {
    pub fn log(&self) -> Vec<String> {
        self.log.lock().unwrap().clone()
    }

    /// Kills the server at once (SIGKILL), as a crash or a power cut would.
    pub fn kill(&mut self) {
        let _killed = self.child.kill();
        let _waited = self.child.wait();
    }
}

impl Drop for Running {
    fn drop(&mut self) {
        self.kill();
    }
}

/// Starts `serve` on a free loopback port with `extra` options and waits until it listens.
pub fn start(dir: &Path, extra: &[&str]) -> Running {
    started(Command::new(BIN), dir, extra)
}

/// `start` with at most `files` open file descriptors (systemd's default soft limit is 1024).
pub fn start_with_open_files(dir: &Path, extra: &[&str], files: u32) -> Running {
    let mut command = Command::new("sh");
    command.args(["-c", "ulimit -n \"$0\" && exec \"$@\"", &files.to_string(), BIN]);
    started(command, dir, extra)
}

/// The resident memory of a running process, in bytes.
pub fn resident_bytes(running: &Running) -> u64 {
    let status = std::fs::read_to_string(format!("/proc/{}/status", running.child.id())).unwrap();
    let line = status.lines().find(|line| line.starts_with("VmRSS:")).unwrap();
    let kib: u64 = line.split_whitespace().nth(1).unwrap().parse().unwrap();
    kib * 1024
}

fn started(mut command: Command, dir: &Path, extra: &[&str]) -> Running {
    let mut child = command
        .args(["serve", "--data-dir", path(dir), "--port", "0"])
        .args(extra)
        .stdout(Stdio::null())
        .stderr(Stdio::piped())
        .spawn()
        .unwrap();
    let stderr = child.stderr.take().unwrap();
    let log = Arc::new(Mutex::new(Vec::new()));
    let (sender, receiver) = std::sync::mpsc::channel();
    let lines = Arc::clone(&log);
    std::thread::spawn(move || {
        for line in BufReader::new(stderr).lines().map_while(Result::ok) {
            if let Some(address) = line.strip_prefix(LISTENING) {
                let _sent = sender.send(address.split(' ').next().unwrap_or_default().to_string());
            }
            lines.lock().unwrap().push(line);
        }
    });
    let address =
        receiver.recv_timeout(START_WAIT).unwrap_or_else(|_| panic!("serve did not start: {:?}", log.lock().unwrap()));
    Running { child, address, log }
}
