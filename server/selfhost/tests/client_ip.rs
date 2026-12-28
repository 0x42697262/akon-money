//! The client address the rate limits count (ADR 0031): `cf-connecting-ip` is used only when the
//! peer is on the loopback (the tunnel); a client that reaches the port from elsewhere cannot pick
//! its bucket by sending the header. In process, with the peer address set per request.
#![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing, clippy::panic)]

mod common;

use std::net::SocketAddr;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use akon_sync::database::open;
use akon_sync::http::{router, Server};
use axum::body::{to_bytes, Body};
use axum::extract::connect_info::MockConnectInfo;
use axum::http::Request;
use rand_core::OsRng;
use sync::wire::WireError;
use sync_server::constants::{Limits, REGISTER_RATE};
use sync_server::invite::RegistrationMode;
use sync_server::opaque::OpaqueSetup;
use tokio::sync::Semaphore;
use tower::ServiceExt;

const PERMITS: usize = 4;
const TIMEOUT: Duration = Duration::from_secs(10);

fn server(name: &str) -> Arc<Server> {
    let dir = common::data_dir(name);
    std::fs::create_dir_all(&dir).unwrap();
    Arc::new(Server {
        database: Mutex::new(open(&dir.join("sync.db")).unwrap()),
        setup: OpaqueSetup::generate(&mut OsRng),
        limits: Limits::default(),
        registration: RegistrationMode::FirstAccount,
        permits: Semaphore::new(PERMITS),
        timeout: TIMEOUT,
    })
}

/// A `register/start` from `peer` claiming to be `forwarded`; the wire error it gets.
async fn register_start(server: &Arc<Server>, peer: &str, forwarded: &str) -> WireError {
    let app = router(Arc::clone(server)).layer(MockConnectInfo(peer.parse::<SocketAddr>().unwrap()));
    let request = Request::post("/v1/register/start")
        .header("content-type", "application/json")
        .header("cf-connecting-ip", forwarded)
        .body(Body::from(r#"{"account_name":"juan","registration_request":"AAAA"}"#))
        .unwrap();
    let response = app.oneshot(request).await.unwrap();
    let body = to_bytes(response.into_body(), usize::MAX).await.unwrap();
    serde_json::from_slice(&body).unwrap()
}

fn run(test: impl std::future::Future<Output = ()>) {
    tokio::runtime::Builder::new_current_thread().enable_all().build().unwrap().block_on(test);
}

#[test]
fn a_spoofed_forwarded_address_from_a_peer_that_is_not_the_tunnel_is_ignored() {
    run(async {
        let server = server("spoofed");
        for attempt in 0..REGISTER_RATE {
            let answer = register_start(&server, "198.51.100.9:40000", &format!("203.0.113.{attempt}")).await;
            assert!(matches!(answer, WireError::Malformed { .. }), "{answer:?}");
        }
        let limited = register_start(&server, "198.51.100.9:40001", "203.0.113.250").await;
        assert!(matches!(limited, WireError::RateLimited { .. }), "{limited:?}");
    });
}

#[test]
fn the_tunnels_forwarded_address_picks_the_bucket() {
    run(async {
        let server = server("forwarded");
        for attempt in 0..=REGISTER_RATE {
            let answer = register_start(&server, "127.0.0.1:40000", &format!("203.0.113.{attempt}")).await;
            assert!(matches!(answer, WireError::Malformed { .. }), "{answer:?}");
        }
        for _ in 0..REGISTER_RATE {
            register_start(&server, "[::1]:40000", "2001:db8:1:2::7").await;
        }
        let same_subnet = register_start(&server, "[::1]:40000", "2001:db8:1:2::8").await;
        assert!(matches!(same_subnet, WireError::RateLimited { .. }), "IPv6 counts by /64: {same_subnet:?}");
    });
}
