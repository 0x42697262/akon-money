//! The HTTP layer: one catch-all handler turns a request into `sync::transport::HttpRequest`, runs
//! `sync_server::gateway::route` under the database lock and turns the answer back. It adds only
//! what a host must: the client address (`cf-connecting-ip` only from a loopback peer, the
//! tunnel's), the request size cap (a body over it is dropped, never parsed), a timeout, a concurrency cap and one
//! log line per request with the method, the route, the status and the duration, never a body, a
//! header value, an account id or an invite.

use std::net::{IpAddr, SocketAddr};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use std::pin::Pin;

use axum::body::{Body, HttpBody};
use axum::extract::{ConnectInfo, Request, State};
use axum::http::{HeaderMap, HeaderName, HeaderValue, StatusCode};
use axum::response::Response;
use axum::Router;
use rand_core::{OsRng, RngCore};
use rusqlite::Connection;
use sync::transport::{HttpRequest, HttpResponse, Method};
use sync::wire::{header, WireError};
use sync_server::constants::{Limits, MAX_REQUEST_BODY_BYTES, UNAVAILABLE_RETRY_S};
use sync_server::gateway::{self, Context};
use sync_server::invite::RegistrationMode;
use sync_server::local::block_on;
use sync_server::opaque::OpaqueSetup;
use tokio::sync::Semaphore;

use crate::clock;
use crate::constants::{REQUEST_ID_BYTES, TOO_LARGE_DRAIN_BYTES};
use crate::host::SelfHost;

/// The route name of a request the gateway never saw.
const ROUTE_TOO_LARGE: &str = "too-large";
const ROUTE_BUSY: &str = "busy";
const ROUTE_TIMEOUT: &str = "timeout";
const ROUTE_UNAVAILABLE: &str = "unavailable";
const ROUTE_UNKNOWN: &str = "unknown";

/// What every request shares.
pub struct Server {
    pub database: Mutex<Connection>,
    pub setup: OpaqueSetup,
    pub limits: Limits,
    pub registration: RegistrationMode,
    pub permits: Semaphore,
    pub timeout: Duration,
}

/// The router: every path goes to the one handler (the gateway knows the routes).
pub fn router(server: Arc<Server>) -> Router {
    Router::new().fallback(handle).with_state(server)
}

/// The client address the rate limits count: `cf-connecting-ip` when the peer is on the loopback
/// (the tunnel on the same host) and the header holds an address; otherwise the peer itself, so a
/// client that reaches the port directly cannot choose its bucket.
pub fn client_address(peer: SocketAddr, forwarded: Option<&str>) -> String {
    let peer_ip = peer.ip().to_canonical();
    if peer_ip.is_loopback() {
        if let Some(address) = forwarded.and_then(|text| text.trim().parse::<IpAddr>().ok()) {
            return address.to_string();
        }
    }
    peer_ip.to_string()
}

fn random_id() -> String {
    let mut bytes = [0u8; REQUEST_ID_BYTES];
    OsRng.fill_bytes(&mut bytes);
    bytes.iter().map(|byte| format!("{byte:02x}")).collect()
}

fn error_answer(error: &WireError, request_id: &str) -> HttpResponse {
    let mut headers = vec![
        (header::REQUEST_ID.to_string(), request_id.to_string()),
        (header::CONTENT_TYPE.to_string(), header::JSON.to_string()),
    ];
    if let Some(retry) = error.retry_after_s() {
        headers.push((header::RETRY_AFTER.to_string(), retry.to_string()));
    }
    HttpResponse { status: error.status(), headers, body: serde_json::to_vec(error).unwrap_or_default() }
}

fn unavailable() -> WireError {
    WireError::Unavailable { retry_after_s: UNAVAILABLE_RETRY_S }
}

fn too_large() -> WireError {
    WireError::TooLarge { limit: u64::try_from(MAX_REQUEST_BODY_BYTES).unwrap_or(u64::MAX) }
}

fn to_response(answer: HttpResponse) -> Response {
    let mut response = Response::new(Body::from(answer.body));
    *response.status_mut() = StatusCode::from_u16(answer.status).unwrap_or(StatusCode::INTERNAL_SERVER_ERROR);
    let headers = response.headers_mut();
    for (name, value) in answer.headers {
        if let (Ok(name), Ok(value)) = (HeaderName::try_from(name), HeaderValue::try_from(value)) {
            headers.append(name, value);
        }
    }
    response
}

fn declared_length(headers: &HeaderMap) -> usize {
    headers
        .get(axum::http::header::CONTENT_LENGTH)
        .and_then(|value| value.to_str().ok())
        .and_then(|text| text.parse::<usize>().ok())
        .unwrap_or(0)
}

/// The body when it fits the request limit. One over it is read on, and dropped, up to
/// `TOO_LARGE_DRAIN_BYTES`, so the client has sent it all and reads the `413` instead of a reset
/// on a connection closed with its body unread; beyond that it is left unread. A body that breaks
/// off is refused the same way.
async fn read_body(mut body: Body, declared: usize) -> Option<Vec<u8>> {
    if declared > TOO_LARGE_DRAIN_BYTES {
        return None;
    }
    let mut kept = Vec::new();
    let mut seen: usize = 0;
    while let Some(frame) = std::future::poll_fn(|context| Pin::new(&mut body).poll_frame(context)).await {
        let Ok(frame) = frame else {
            return None;
        };
        let Ok(chunk) = frame.into_data() else {
            continue;
        };
        seen = seen.saturating_add(chunk.len());
        if seen > TOO_LARGE_DRAIN_BYTES {
            return None;
        }
        if seen <= MAX_REQUEST_BODY_BYTES {
            kept.extend_from_slice(&chunk);
        }
    }
    (seen <= MAX_REQUEST_BODY_BYTES).then_some(kept)
}

async fn handle(
    State(server): State<Arc<Server>>,
    ConnectInfo(peer): ConnectInfo<SocketAddr>,
    request: Request,
) -> Response {
    let started = clock::start();
    let method = request.method().as_str().to_string();
    let request_id = random_id();
    let (answer, route) = match server.permits.try_acquire() {
        Err(_) => (error_answer(&unavailable(), &request_id), ROUTE_BUSY),
        Ok(_permit) => {
            match tokio::time::timeout(server.timeout, answer(Arc::clone(&server), peer, request, &request_id)).await {
                Ok(answered) => answered,
                Err(_) => (error_answer(&unavailable(), &request_id), ROUTE_TIMEOUT),
            }
        }
    };
    let millis = clock::elapsed(started).as_millis();
    eprintln!("method={method} route={route} status={} ms={millis}", answer.status);
    to_response(answer)
}

async fn answer(
    server: Arc<Server>,
    peer: SocketAddr,
    request: Request,
    request_id: &str,
) -> (HttpResponse, &'static str) {
    let (parts, body) = request.into_parts();
    let Some(body) = read_body(body, declared_length(&parts.headers)).await else {
        return (error_answer(&too_large(), request_id), ROUTE_TOO_LARGE);
    };
    let Some(method) = Method::parse(parts.method.as_str()) else {
        return (error_answer(&WireError::NotFound, request_id), ROUTE_UNKNOWN);
    };
    let path =
        parts.uri.path_and_query().map_or_else(|| parts.uri.path().to_string(), |path| path.as_str().to_string());
    let forwarded = parts.headers.get(header::CLIENT_IP).and_then(|value| value.to_str().ok());
    let context = Context { request_id: request_id.to_string(), client_ip: Some(client_address(peer, forwarded)) };
    let headers = parts
        .headers
        .iter()
        .filter_map(|(name, value)| Some((name.as_str().to_string(), value.to_str().ok()?.to_string())))
        .collect();
    let built = HttpRequest { method, path, headers, body };
    let fallback = error_answer(&unavailable(), request_id);
    let routed = tokio::task::spawn_blocking(move || {
        let Ok(connection) = server.database.lock() else {
            return None;
        };
        let host = SelfHost {
            connection: &connection,
            setup: &server.setup,
            limits: server.limits,
            registration: server.registration,
            now: clock::now_ms(),
        };
        Some(block_on(gateway::route(&host, &built, &context)))
    })
    .await;
    match routed {
        Ok(Some((response, event))) => (response, event.route),
        _ => (fallback, ROUTE_UNAVAILABLE),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn peer(text: &str) -> SocketAddr {
        SocketAddr::new(text.parse().unwrap(), 50_000)
    }

    #[test]
    fn the_forwarded_address_is_trusted_only_from_a_loopback_peer() {
        assert_eq!(client_address(peer("127.0.0.1"), Some("203.0.113.7")), "203.0.113.7");
        assert_eq!(client_address(peer("::1"), Some("2001:db8::7")), "2001:db8::7");
        assert_eq!(client_address(peer("::ffff:127.0.0.1"), Some("203.0.113.7")), "203.0.113.7");
        assert_eq!(client_address(peer("198.51.100.9"), Some("203.0.113.7")), "198.51.100.9");
        assert_eq!(client_address(peer("192.168.1.20"), Some("127.0.0.1")), "192.168.1.20");
    }

    #[test]
    fn a_missing_or_malformed_forwarded_address_counts_the_peer() {
        assert_eq!(client_address(peer("127.0.0.1"), None), "127.0.0.1");
        assert_eq!(client_address(peer("127.0.0.1"), Some("not an address")), "127.0.0.1");
        assert_eq!(client_address(peer("127.0.0.1"), Some("203.0.113.7, 10.0.0.1")), "127.0.0.1");
    }
}
