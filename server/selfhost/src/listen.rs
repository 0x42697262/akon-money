//! The connection layer: hyper's HTTP/1 server with the bounds `axum::serve` does not set. A
//! connection must send each request's head within the header timeout, counted from its opening or
//! from its previous answer (so an idle kept-alive connection closes too); it buffers at most
//! `MAX_HEAD_BYTES` of a head; and at most `max_connections` are open at once, so whatever can
//! reach the port cannot hold the server's file descriptors or grow its memory without bound. One
//! more connection waits in the listen queue until another closes.

use std::future::Future;
use std::net::SocketAddr;
use std::sync::Arc;
use std::time::Duration;

use axum::extract::{ConnectInfo, Request};
use axum::Router;
use hyper::body::Incoming;
use hyper::server::conn::http1;
use hyper_util::rt::{TokioIo, TokioTimer};
use hyper_util::server::graceful::GracefulShutdown;
use tokio::net::TcpListener;
use tokio::sync::Semaphore;
use tower::ServiceExt;

use crate::constants::{ACCEPT_ERROR_PAUSE_MS, MAX_HEAD_BYTES, SHUTDOWN_WAIT_S};

/// The connection bounds of `serve`.
#[derive(Debug, Clone, Copy)]
pub struct Connections {
    pub max: usize,
    pub header_timeout: Duration,
}

/// Answers every connection on `listener` with `app` until `shutdown` completes, then lets the open
/// ones finish for up to `SHUTDOWN_WAIT_S`.
pub async fn serve(listener: TcpListener, app: Router, connections: Connections, shutdown: impl Future<Output = ()>) {
    let places = Arc::new(Semaphore::new(connections.max));
    let graceful = GracefulShutdown::new();
    let mut builder = http1::Builder::new();
    builder.timer(TokioTimer::new()).header_read_timeout(connections.header_timeout).max_buf_size(MAX_HEAD_BYTES);
    tokio::pin!(shutdown);
    loop {
        let place = tokio::select! {
            place = Arc::clone(&places).acquire_owned() => match place {
                Ok(place) => place,
                Err(_) => break,
            },
            () = &mut shutdown => break,
        };
        let (stream, peer) = tokio::select! {
            accepted = listener.accept() => match accepted {
                Ok(pair) => pair,
                Err(error) => {
                    eprintln!("akon-sync: cannot accept a connection: {error}");
                    tokio::time::sleep(Duration::from_millis(ACCEPT_ERROR_PAUSE_MS)).await;
                    continue;
                }
            },
            () = &mut shutdown => break,
        };
        let app = app.clone();
        let service = hyper::service::service_fn(move |mut request: Request<Incoming>| {
            request.extensions_mut().insert(ConnectInfo::<SocketAddr>(peer));
            app.clone().oneshot(request)
        });
        let connection = graceful.watch(builder.serve_connection(TokioIo::new(stream), service));
        tokio::spawn(async move {
            let _ended = connection.await;
            drop(place);
        });
    }
    tokio::select! {
        () = graceful.shutdown() => {}
        () = tokio::time::sleep(Duration::from_secs(SHUTDOWN_WAIT_S)) => {}
    }
}
