//! The connection layer: hyper's HTTP/1 server with the bounds `axum::serve` does not set. A
//! connection must send each request's head within the header timeout, counted from its opening or
//! from its previous answer (so an idle kept-alive connection closes too); it buffers at most
//! `MAX_HEAD_BYTES` of a head; it is closed when it cannot write for the write timeout (a client
//! that pipelines requests and never reads its answers); it finishes its request and closes at the
//! end of its lifetime, and is dropped if that takes longer than `SHUTDOWN_WAIT_S`; and at most
//! `max` are open at once, so whatever can reach the port cannot hold the server's file descriptors,
//! its memory or its places for good. One more connection waits in the listen queue until another
//! closes.

use std::future::Future;
use std::io;
use std::net::SocketAddr;
use std::pin::Pin;
use std::sync::Arc;
use std::task::{Context, Poll};
use std::time::Duration;

use axum::extract::{ConnectInfo, Request};
use axum::Router;
use hyper::body::Incoming;
use hyper::server::conn::http1;
use hyper_util::rt::{TokioIo, TokioTimer};
use tokio::io::{AsyncRead, AsyncWrite, ReadBuf};
use tokio::net::TcpListener;
use tokio::sync::{watch, Semaphore};
use tokio::time::Sleep;
use tower::ServiceExt;

use crate::constants::{ACCEPT_ERROR_PAUSE_MS, MAX_HEAD_BYTES, SHUTDOWN_WAIT_S};

/// The connection bounds of `serve`.
#[derive(Debug, Clone, Copy)]
pub struct Connections {
    pub max: usize,
    pub header_timeout: Duration,
    pub write_timeout: Duration,
    pub lifetime: Duration,
}

/// A stream whose writes fail with `TimedOut` once they have made no progress for `timeout`.
pub struct WriteDeadline<T> {
    inner: T,
    timeout: Duration,
    stalled: Option<Pin<Box<Sleep>>>,
}

impl<T> WriteDeadline<T> {
    pub fn new(inner: T, timeout: Duration) -> Self {
        Self { inner, timeout, stalled: None }
    }

    /// `Pending` while the stall is younger than the timeout, then `TimedOut`.
    fn stalled<R>(&mut self, context: &mut Context<'_>) -> Poll<io::Result<R>> {
        let timeout = self.timeout;
        let sleep = self.stalled.get_or_insert_with(|| Box::pin(tokio::time::sleep(timeout)));
        match sleep.as_mut().poll(context) {
            Poll::Ready(()) => Poll::Ready(Err(io::Error::new(io::ErrorKind::TimedOut, "the client reads no answers"))),
            Poll::Pending => Poll::Pending,
        }
    }

    fn progressed<R>(&mut self, result: Poll<io::Result<R>>, context: &mut Context<'_>) -> Poll<io::Result<R>> {
        match result {
            Poll::Pending => self.stalled(context),
            ready => {
                self.stalled = None;
                ready
            }
        }
    }
}

impl<T: AsyncRead + Unpin> AsyncRead for WriteDeadline<T> {
    fn poll_read(mut self: Pin<&mut Self>, context: &mut Context<'_>, buf: &mut ReadBuf<'_>) -> Poll<io::Result<()>> {
        Pin::new(&mut self.inner).poll_read(context, buf)
    }
}

impl<T: AsyncWrite + Unpin> AsyncWrite for WriteDeadline<T> {
    fn poll_write(mut self: Pin<&mut Self>, context: &mut Context<'_>, buf: &[u8]) -> Poll<io::Result<usize>> {
        let result = Pin::new(&mut self.inner).poll_write(context, buf);
        self.progressed(result, context)
    }

    fn poll_write_vectored(
        mut self: Pin<&mut Self>,
        context: &mut Context<'_>,
        bufs: &[io::IoSlice<'_>],
    ) -> Poll<io::Result<usize>> {
        let result = Pin::new(&mut self.inner).poll_write_vectored(context, bufs);
        self.progressed(result, context)
    }

    fn is_write_vectored(&self) -> bool {
        self.inner.is_write_vectored()
    }

    fn poll_flush(mut self: Pin<&mut Self>, context: &mut Context<'_>) -> Poll<io::Result<()>> {
        let result = Pin::new(&mut self.inner).poll_flush(context);
        self.progressed(result, context)
    }

    fn poll_shutdown(mut self: Pin<&mut Self>, context: &mut Context<'_>) -> Poll<io::Result<()>> {
        let result = Pin::new(&mut self.inner).poll_shutdown(context);
        self.progressed(result, context)
    }
}

/// Answers every connection on `listener` with `app` until `shutdown` completes, then asks the open
/// ones to finish and waits for them for up to `SHUTDOWN_WAIT_S`.
pub async fn serve(listener: TcpListener, app: Router, connections: Connections, shutdown: impl Future<Output = ()>) {
    let places = Arc::new(Semaphore::new(connections.max));
    let (stopping, stop) = watch::channel(false);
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
        let io = TokioIo::new(WriteDeadline::new(stream, connections.write_timeout));
        let connection = builder.serve_connection(io, service);
        let mut stop = stop.clone();
        tokio::spawn(async move {
            tokio::pin!(connection);
            let lifetime = tokio::time::sleep(connections.lifetime);
            tokio::pin!(lifetime);
            tokio::select! {
                _ended = connection.as_mut() => {
                    drop(place);
                    return;
                }
                () = &mut lifetime => {}
                _stopping = stop.changed() => {}
            }
            connection.as_mut().graceful_shutdown();
            let _finished = tokio::time::timeout(Duration::from_secs(SHUTDOWN_WAIT_S), connection).await;
            drop(place);
        });
    }
    let _sent = stopping.send(true);
    let max = u32::try_from(connections.max).unwrap_or(u32::MAX);
    let _drained = tokio::time::timeout(Duration::from_secs(SHUTDOWN_WAIT_S), places.acquire_many(max)).await;
}
