//! Connections to the real `akon-sync serve` that never finish a request: whatever can reach the
//! port (on the target, every app on the phone shares its loopback) must not keep a connection
//! forever, stop the server by holding its file descriptors, or grow its memory without bound.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing, clippy::panic)]

mod common;

use std::io::{ErrorKind, Read, Write};
use std::net::TcpStream;
use std::time::Duration;

use akon_sync::clock;
use common::{data_dir, resident_bytes, setup, start, start_with_open_files, Running};

const POLL: Duration = Duration::from_millis(250);
const CLOSE_WAIT: Duration = Duration::from_secs(5);
const ANSWER_WAIT: Duration = Duration::from_secs(20);
const UNFINISHED_HEAD_BYTES: usize = 300 * 1024;
const MEMORY_GROWTH_BOUND: u64 = 8 << 20;

fn prepared(name: &str) -> std::path::PathBuf {
    let dir = data_dir(name);
    setup(&dir);
    dir
}

fn connect(running: &Running) -> TcpStream {
    TcpStream::connect(&running.address).unwrap()
}

/// Whether the server has closed `stream` (an answer such as `408` before the close counts too).
fn closed(stream: &mut TcpStream) -> bool {
    stream.set_read_timeout(Some(POLL)).unwrap();
    let mut buffer = [0u8; 1_024];
    loop {
        match stream.read(&mut buffer) {
            Ok(0) => return true,
            Ok(_) => {}
            Err(error) if matches!(error.kind(), ErrorKind::WouldBlock | ErrorKind::TimedOut) => return false,
            Err(_) => return true,
        }
    }
}

/// Feeds `stream` a header line every poll until the server closes it; `false` after `CLOSE_WAIT`.
fn closed_while_trickling(stream: &mut TcpStream, trickle: bool) -> bool {
    let started = clock::start();
    while clock::elapsed(started) < CLOSE_WAIT {
        if trickle && stream.write_all(b"x-slow: 1\r\n").is_err() {
            return true;
        }
        if closed(stream) {
            return true;
        }
    }
    false
}

/// `GET /v1/head` without credentials: `401` when the server answers.
fn status_of_a_valid_request(running: &Running) -> String {
    let mut stream = connect(running);
    stream.set_read_timeout(Some(ANSWER_WAIT)).unwrap();
    let head = format!("GET {} HTTP/1.1\r\nhost: x\r\nconnection: close\r\n\r\n", sync::wire::path::HEAD);
    stream.write_all(head.as_bytes()).unwrap();
    let mut raw = Vec::new();
    let _read = stream.read_to_end(&mut raw);
    String::from_utf8_lossy(&raw).lines().next().unwrap_or("no answer").to_string()
}

#[test]
fn a_connection_that_trickles_its_head_is_closed_after_the_header_timeout() {
    let running = start(&prepared("conn-slowloris"), &["--header-timeout-s", "1"]);
    let mut stream = connect(&running);
    stream.write_all(format!("POST {} HTTP/1.1\r\nhost: x\r\n", sync::wire::path::OPS).as_bytes()).unwrap();
    assert!(closed_while_trickling(&mut stream, true), "still open after {CLOSE_WAIT:?}");
}

#[test]
fn a_connection_that_sends_nothing_is_closed_after_the_header_timeout() {
    let running = start(&prepared("conn-idle"), &["--header-timeout-s", "1"]);
    let mut stream = connect(&running);
    assert!(closed_while_trickling(&mut stream, false), "still open after {CLOSE_WAIT:?}");
}

#[test]
fn a_kept_alive_connection_is_closed_once_it_idles_past_the_header_timeout() {
    let running = start(&prepared("conn-keep-alive"), &["--header-timeout-s", "1"]);
    let mut stream = connect(&running);
    let head = format!("GET {} HTTP/1.1\r\nhost: x\r\n\r\n", sync::wire::path::HEAD);
    stream.write_all(head.as_bytes()).unwrap();
    stream.set_read_timeout(Some(CLOSE_WAIT)).unwrap();
    let mut buffer = [0u8; 4_096];
    let read = stream.read(&mut buffer).unwrap();
    assert!(String::from_utf8_lossy(&buffer[..read]).starts_with("HTTP/1.1 401"));
    assert!(closed_while_trickling(&mut stream, false), "still open after {CLOSE_WAIT:?}");
}

#[test]
fn a_flood_of_idle_connections_does_not_stop_a_valid_request() {
    let running =
        start_with_open_files(&prepared("conn-flood"), &["--max-connections", "16", "--header-timeout-s", "1"], 64);
    let idle: Vec<TcpStream> = (0..80).map(|_| connect(&running)).collect();
    std::thread::sleep(Duration::from_millis(300));
    assert_eq!(status_of_a_valid_request(&running), "HTTP/1.1 401 Unauthorized");
    drop(idle);
}

#[test]
fn unfinished_heads_on_many_connections_keep_the_memory_bounded() {
    let running = start(&prepared("conn-memory"), &["--max-connections", "8", "--header-timeout-s", "5"]);
    std::thread::sleep(Duration::from_millis(300));
    let before = resident_bytes(&running);
    let filler = vec![b'a'; UNFINISHED_HEAD_BYTES];
    let held: Vec<TcpStream> = (0..60)
        .map(|_| {
            let mut stream = connect(&running);
            stream.set_write_timeout(Some(Duration::from_millis(100))).unwrap();
            let _sent = stream
                .write_all(format!("POST {} HTTP/1.1\r\nhost: x\r\nx-fill: ", sync::wire::path::OPS).as_bytes())
                .and_then(|()| stream.write_all(&filler));
            stream
        })
        .collect();
    std::thread::sleep(Duration::from_millis(1_000));
    let after = resident_bytes(&running);
    let grown = after.saturating_sub(before);
    assert!(grown < MEMORY_GROWTH_BOUND, "the server grew by {grown} bytes ({before} → {after})");
    drop(held);
}
