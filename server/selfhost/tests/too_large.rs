//! A body over the request limit, sent to the real `akon-sync serve` over a raw socket: the client
//! must read the `413` the contract promises (`a_body_over_the_request_limit_is_refused_before_it_is_parsed`),
//! not a reset because the server closed with the body unread. One declared far beyond what the
//! server will drain is answered at once, without waiting for its body.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing, clippy::panic)]

mod common;

use std::io::{Read, Write};
use std::net::TcpStream;
use std::time::Duration;

use common::{data_dir, setup, start, Running};
use sync_server::constants::MAX_REQUEST_BODY_BYTES;

const READ_WAIT: Duration = Duration::from_secs(5);
const CHUNK: usize = 1 << 20;

fn started(name: &str) -> Running {
    let dir = data_dir(name);
    setup(&dir);
    start(&dir, &[])
}

fn connect(running: &Running) -> TcpStream {
    let stream = TcpStream::connect(&running.address).unwrap();
    stream.set_read_timeout(Some(READ_WAIT)).unwrap();
    stream
}

fn head(running: &Running, framing: &str) -> String {
    format!(
        "POST {} HTTP/1.1\r\nhost: {}\r\nconnection: close\r\n{framing}\r\n\r\n",
        sync::wire::path::OPS,
        running.address
    )
}

fn status(stream: &mut TcpStream) -> String {
    let mut raw = Vec::new();
    stream.read_to_end(&mut raw).expect("the answer arrives in full");
    String::from_utf8_lossy(&raw).lines().next().unwrap_or_default().to_string()
}

#[test]
fn a_body_over_the_limit_is_read_to_its_end_and_answered_413() {
    let running = started("too-large-declared");
    let size = 3 * MAX_REQUEST_BODY_BYTES;
    let mut stream = connect(&running);
    stream.write_all(head(&running, &format!("content-length: {size}")).as_bytes()).unwrap();
    stream.write_all(&vec![b' '; size]).expect("the server reads the whole body before it answers");
    assert_eq!(status(&mut stream), "HTTP/1.1 413 Payload Too Large");
}

#[test]
fn a_chunked_body_over_the_limit_is_read_to_its_end_and_answered_413() {
    let running = started("too-large-chunked");
    let mut stream = connect(&running);
    stream.write_all(head(&running, "transfer-encoding: chunked").as_bytes()).unwrap();
    let chunk = vec![b' '; CHUNK];
    for _ in 0..(3 * MAX_REQUEST_BODY_BYTES / CHUNK) {
        stream.write_all(format!("{CHUNK:x}\r\n").as_bytes()).unwrap();
        stream.write_all(&chunk).expect("the server reads the whole body before it answers");
        stream.write_all(b"\r\n").unwrap();
    }
    stream.write_all(b"0\r\n\r\n").unwrap();
    assert_eq!(status(&mut stream), "HTTP/1.1 413 Payload Too Large");
}

#[test]
fn a_body_declared_beyond_what_the_server_drains_is_answered_at_once() {
    let running = started("too-large-huge");
    let mut stream = connect(&running);
    let declared = 1u64 << 40;
    stream.write_all(head(&running, &format!("content-length: {declared}")).as_bytes()).unwrap();
    assert_eq!(status(&mut stream), "HTTP/1.1 413 Payload Too Large");
}
