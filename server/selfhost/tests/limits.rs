//! The application-level bounds of `akon-sync serve`, over real HTTP: on a host that does not
//! enforce `MemoryMax` or `TasksMax` (the target container), the concurrency cap and the request
//! timeout are what bound the work in flight, and a request answered `503` on its timeout keeps its
//! place under the cap until its database work has ended.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing, clippy::panic)]

mod common;

use std::io::{Read, Write};
use std::net::TcpStream;
use std::time::Duration;

use akon_sync::clock;

use common::{data_dir, setup, start, Running};

const READ_WAIT: Duration = Duration::from_secs(8);
const FREED_WAIT: Duration = Duration::from_secs(15);

fn started(name: &str, extra: &[&str]) -> (std::path::PathBuf, Running) {
    let dir = data_dir(name);
    setup(&dir);
    let running = start(&dir, extra);
    (dir, running)
}

fn connect(running: &Running) -> TcpStream {
    let stream = TcpStream::connect(&running.address).unwrap();
    stream.set_read_timeout(Some(READ_WAIT)).unwrap();
    stream
}

/// A request whose body never arrives in full: it holds its place under the cap while it waits.
fn stalled_upload(running: &Running) -> TcpStream {
    let mut stream = connect(running);
    let head = format!(
        "POST {} HTTP/1.1\r\nhost: {}\r\nconnection: close\r\ncontent-length: 10\r\n\r\n12345",
        sync::wire::path::OPS,
        running.address
    );
    stream.write_all(head.as_bytes()).unwrap();
    stream
}

/// A sign-up's first request on a `first-account` server: it reaches the database (the
/// per-address registration bucket) before anything else.
fn database_request(running: &Running) -> TcpStream {
    let mut stream = connect(running);
    let body = format!(r#"{{"account_name":"juan","registration_request":"{}"}}"#, "A".repeat(43));
    let text = format!(
        "POST {} HTTP/1.1\r\nhost: {}\r\nconnection: close\r\ncontent-type: application/json\r\ncontent-length: {}\r\n\r\n{body}",
        sync::wire::path::REGISTER_START,
        running.address,
        body.len()
    );
    stream.write_all(text.as_bytes()).unwrap();
    stream
}

fn answer(stream: &mut TcpStream) -> String {
    let mut raw = Vec::new();
    stream.read_to_end(&mut raw).expect("an answer within the read wait");
    String::from_utf8_lossy(&raw).to_ascii_lowercase()
}

/// Whether a request line with `route` reaches the log (read by another thread) within a second.
fn logged(running: &Running, route: &str) -> bool {
    let wanted = format!("route={route} ");
    (0..20).any(|_| {
        let found = running.log().iter().any(|line| line.starts_with("method=") && line.contains(&wanted));
        if !found {
            std::thread::sleep(Duration::from_millis(50));
        }
        found
    })
}

#[test]
fn a_request_over_the_concurrency_cap_is_answered_503_with_a_retry_after() {
    let (_dir, running) = started("limits-cap", &["--max-concurrent-requests", "1"]);
    let _holder = stalled_upload(&running);
    std::thread::sleep(Duration::from_millis(300));
    let reply = answer(&mut database_request(&running));
    assert!(reply.starts_with("http/1.1 503"), "{reply}");
    assert!(reply.contains("\r\nretry-after: "), "{reply}");
    assert!(logged(&running, "busy"), "{:?}", running.log());
}

#[test]
fn a_body_that_stalls_is_answered_503_after_the_request_timeout() {
    let (_dir, running) = started("limits-timeout", &["--request-timeout-s", "1"]);
    let started = clock::start();
    let reply = answer(&mut stalled_upload(&running));
    assert!(reply.starts_with("http/1.1 503"), "{reply}");
    assert!(clock::elapsed(started) < Duration::from_secs(4), "{:?}", clock::elapsed(started));
    assert!(logged(&running, "timeout"), "{:?}", running.log());
}

#[test]
fn a_request_answered_on_its_timeout_keeps_its_place_until_its_database_work_ends() {
    let (dir, running) = started(
        "limits-permit",
        &["--request-timeout-s", "1", "--max-concurrent-requests", "1", "--registration", "first-account"],
    );
    let holder = rusqlite::Connection::open(dir.join("sync.db")).unwrap();
    holder.execute_batch("BEGIN IMMEDIATE").unwrap();
    let first = answer(&mut database_request(&running));
    assert!(first.starts_with("http/1.1 503"), "{first}");
    let second = answer(&mut database_request(&running));
    assert!(second.starts_with("http/1.1 503"), "{second}");
    assert!(logged(&running, "timeout"), "{:?}", running.log());
    assert!(logged(&running, "busy"), "the second request was let in: {:?}", running.log());
    holder.execute_batch("COMMIT").unwrap();
    assert!(answered_once_the_place_is_free(&running), "{:?}", running.log());
}

/// Whether a request gets past the cap within `FREED_WAIT` (the first request's database work ends
/// once the holder commits; how soon depends on the machine, so this polls instead of sleeping).
fn answered_once_the_place_is_free(running: &Running) -> bool {
    let started = clock::start();
    while clock::elapsed(started) < FREED_WAIT {
        if !answer(&mut database_request(running)).starts_with("http/1.1 503") {
            return true;
        }
        std::thread::sleep(Duration::from_millis(100));
    }
    false
}
