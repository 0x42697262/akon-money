//! The HTTP seam (§15): Rust builds every request and reads every response
//! (`sync::transport`); Kotlin only sends the bytes over TLS and stops reading at
//! `max_response_bytes`.

use store::error::ErrorCode;
use sync::transport::{
    HttpRequest, HttpResponse, Method, TransportError, MAX_CHUNK_RESPONSE_BYTES, MAX_JSON_RESPONSE_BYTES,
};
use sync::wire::{path, WireError};

use crate::sync::fail::Fail;

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct HttpHeaderRecord {
    pub name: String,
    pub value: String,
}

/// One request relative to the server URL (the path holds the query string), and the largest
/// response body Kotlin may read for it.
#[derive(Clone, PartialEq, Eq, uniffi::Record)]
pub struct HttpRequestRecord {
    pub method: String,
    pub path: String,
    pub headers: Vec<HttpHeaderRecord>,
    pub body: Vec<u8>,
    pub max_response_bytes: u64,
}

#[derive(Clone, PartialEq, Eq, uniffi::Record)]
pub struct HttpResponseRecord {
    pub status: u16,
    pub headers: Vec<HttpHeaderRecord>,
    pub body: Vec<u8>,
}

/// Why Kotlin could not deliver a request: no connection, a TLS failure or a timeout
/// (`Unreachable`), or a response body above `max_response_bytes` (`TooLarge`).
#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum HttpFailure {
    #[error("the server could not be reached")]
    Unreachable,
    #[error("the response is larger than allowed")]
    TooLarge,
}

impl From<uniffi::UnexpectedUniFFICallbackError> for HttpFailure {
    fn from(_: uniffi::UnexpectedUniFFICallbackError) -> Self {
        Self::Unreachable
    }
}

/// Implemented in Kotlin: sends one request to the configured server over HTTPS.
#[uniffi::export(with_foreign)]
pub trait HttpSender: Send + Sync {
    fn send(&self, request: HttpRequestRecord) -> Result<HttpResponseRecord, HttpFailure>;
}

fn headers(pairs: &[(String, String)]) -> Vec<HttpHeaderRecord> {
    pairs.iter().map(|(name, value)| HttpHeaderRecord { name: name.clone(), value: value.clone() }).collect()
}

fn is_chunk_download(request: &HttpRequest) -> bool {
    request.method == Method::Get
        && request.path.starts_with(path::SNAPSHOTS)
        && request.path.contains(&format!("/{}/", path::CHUNKS_SEGMENT))
}

/// The record Kotlin sends, with the response cap of its endpoint.
pub(crate) fn outgoing(request: &HttpRequest) -> HttpRequestRecord {
    let cap = if is_chunk_download(request) { MAX_CHUNK_RESPONSE_BYTES } else { MAX_JSON_RESPONSE_BYTES };
    HttpRequestRecord {
        method: request.method.as_str().to_string(),
        path: request.path.clone(),
        headers: headers(&request.headers),
        body: request.body.clone(),
        max_response_bytes: u64::try_from(cap).unwrap_or(u64::MAX),
    }
}

pub(crate) fn incoming(response: HttpResponseRecord) -> HttpResponse {
    HttpResponse {
        status: response.status,
        headers: response.headers.into_iter().map(|header| (header.name, header.value)).collect(),
        body: response.body,
    }
}

pub(crate) fn delivery_failure(failure: &HttpFailure) -> Fail {
    match failure {
        HttpFailure::Unreachable => Fail::Code(ErrorCode::SyncNetworkFailed),
        HttpFailure::TooLarge => Fail::Code(ErrorCode::SyncServerFailed),
    }
}

/// The longest wait a server may ask for (`retry_after_s`, or a `retry-after` header): a day. A
/// broken or hostile server cannot park sync for longer, nor ask for an immediate loop (at least
/// one second).
pub const MAX_RETRY_AFTER_S: u64 = 86_400;

fn retry_after(seconds: u64) -> i64 {
    i64::try_from(seconds.clamp(1, MAX_RETRY_AFTER_S)).unwrap_or(i64::MAX)
}

/// The code the user sees for a server answer (§16 "client action").
pub(crate) fn wire_code(error: &WireError) -> ErrorCode {
    match error {
        WireError::Unauthenticated | WireError::DeviceRevoked => ErrorCode::SyncDeviceRevoked,
        WireError::LoginFailed => ErrorCode::SyncLoginFailed,
        WireError::RecoveryFailed => ErrorCode::SyncRecoveryFailed,
        WireError::ReauthRequired => ErrorCode::SyncReauthRequired,
        WireError::KeyEpochStale { .. } => ErrorCode::SyncKeyEpochChanged,
        WireError::DeviceLimitReached { max } => ErrorCode::SyncDeviceLimitReached { max: i64::from(*max) },
        WireError::AccountNameTaken => ErrorCode::SyncAccountNameTaken,
        WireError::InviteInvalid => ErrorCode::SyncInviteInvalid,
        WireError::RegistrationClosed => ErrorCode::SyncRegistrationClosed,
        WireError::AccountDeleted => ErrorCode::SyncAccountDeleted,
        WireError::AppTooOld { .. } => ErrorCode::SyncAppTooOld,
        WireError::RateLimited { retry_after_s } => {
            ErrorCode::SyncRateLimited { retry_after_s: retry_after(*retry_after_s) }
        }
        WireError::QuotaExceeded { .. } => ErrorCode::SyncQuotaExceeded,
        WireError::Unavailable { retry_after_s } => {
            ErrorCode::SyncUnavailable { retry_after_s: retry_after(*retry_after_s) }
        }
        WireError::Malformed { .. }
        | WireError::NotFound
        | WireError::HeadMoved { .. }
        | WireError::DeviceSeqConflict { .. }
        | WireError::SnapshotConflict { .. }
        | WireError::WrapVersionStale { .. }
        | WireError::CursorCompacted { .. }
        | WireError::TooLarge { .. }
        | WireError::DeviceSeqGap { .. }
        | WireError::BadPadding => ErrorCode::SyncServerFailed,
    }
}

/// The code for a response that is neither the answer nor a wire error.
pub(crate) fn transport_code(error: &TransportError) -> ErrorCode {
    match error {
        TransportError::Server(wire) => wire_code(wire),
        TransportError::Platform { .. } | TransportError::BadMessage => ErrorCode::SyncServerFailed,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use sync::transport::{get_chunk, head, Auth};
    use sync::Uuid;

    #[test]
    fn a_chunk_download_may_read_a_whole_chunk_and_every_other_answer_the_json_cap() {
        let chunk = outgoing(&get_chunk(Auth::None, Uuid::nil(), 3));
        assert_eq!(chunk.max_response_bytes, MAX_CHUNK_RESPONSE_BYTES as u64);
        let other = outgoing(&head(Auth::None));
        assert_eq!(other.max_response_bytes, MAX_JSON_RESPONSE_BYTES as u64);
    }

    #[test]
    fn a_server_chosen_wait_is_bounded_to_one_second_up_to_a_day() {
        assert_eq!(
            wire_code(&WireError::RateLimited { retry_after_s: u64::MAX }),
            ErrorCode::SyncRateLimited { retry_after_s: 86_400 }
        );
        assert_eq!(
            wire_code(&WireError::Unavailable { retry_after_s: 0 }),
            ErrorCode::SyncUnavailable { retry_after_s: 1 }
        );
    }

    #[test]
    fn server_answers_reach_the_user_as_the_client_action_of_section_16() {
        assert_eq!(wire_code(&WireError::Unauthenticated), ErrorCode::SyncDeviceRevoked);
        assert_eq!(wire_code(&WireError::KeyEpochStale { key_epoch: 4 }), ErrorCode::SyncKeyEpochChanged);
        assert_eq!(wire_code(&WireError::DeviceLimitReached { max: 6 }), ErrorCode::SyncDeviceLimitReached { max: 6 });
        assert_eq!(
            wire_code(&WireError::RateLimited { retry_after_s: 30 }),
            ErrorCode::SyncRateLimited { retry_after_s: 30 }
        );
        assert_eq!(wire_code(&WireError::BadPadding), ErrorCode::SyncServerFailed);
        assert_eq!(
            transport_code(&TransportError::Platform { status: 403, retry_after_s: None }),
            ErrorCode::SyncServerFailed
        );
    }
}
