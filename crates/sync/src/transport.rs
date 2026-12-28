//! The app's transport seam (`docs/sync-protocol.md` §15), with no I/O: each endpoint is a function
//! that builds the [`HttpRequest`] to send, and [`parse_json`], [`parse_empty`] and
//! [`parse_bytes`] read the [`HttpResponse`] that came back into the answer or the server's
//! [`WireError`]. The HTTP send itself is the host's job (Kotlin in the app, a direct call in the
//! contract tests), so the same requests drive the server in tests and on the device.

use serde::de::DeserializeOwned;
use serde::Serialize;
use uuid::Uuid;

use crate::constants::{MAX_SNAPSHOT_BYTES, PULL_PAGE_MAX_BYTES, SNAPSHOT_CHUNK_BYTES, SNAPSHOT_DOWNLOAD_RESTARTS_MAX};
use crate::envelope::{NONCE_BYTES, TAG_BYTES};

use crate::wire::{
    header, path, AppendRequest, Bytes, CommitSnapshotRequest, CurrentSnapshotResponse, LoginFinishRequest,
    LoginStartRequest, PassphraseRequest, PassphraseStartRequest, ReauthFinishRequest, ReauthStartRequest,
    RecoveryFinishRequest, RecoveryKeyConfirmRequest, RecoveryKeyRequest, RecoveryStartRequest, RegisterFinishRequest,
    RegisterStartRequest, RotateRequest, StageSnapshotRequest, WireError,
};

/// The HTTP methods the endpoints use.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Method {
    Get,
    Post,
    Put,
    Delete,
}

impl Method {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Get => "GET",
            Self::Post => "POST",
            Self::Put => "PUT",
            Self::Delete => "DELETE",
        }
    }

    pub fn parse(text: &str) -> Option<Self> {
        match text {
            "GET" => Some(Self::Get),
            "POST" => Some(Self::Post),
            "PUT" => Some(Self::Put),
            "DELETE" => Some(Self::Delete),
            _ => None,
        }
    }
}

/// One request, relative to the server URL: the path holds the query string, if any.
#[derive(Clone, PartialEq, Eq)]
pub struct HttpRequest {
    pub method: Method,
    pub path: String,
    pub headers: Vec<(String, String)>,
    pub body: Vec<u8>,
}

/// One response.
#[derive(Clone, PartialEq, Eq)]
pub struct HttpResponse {
    pub status: u16,
    pub headers: Vec<(String, String)>,
    pub body: Vec<u8>,
}

impl HttpRequest {
    /// The value of a header (names compare case-insensitively).
    pub fn header(&self, name: &str) -> Option<&str> {
        find_header(&self.headers, name)
    }
}

impl HttpResponse {
    pub fn header(&self, name: &str) -> Option<&str> {
        find_header(&self.headers, name)
    }
}

fn find_header<'a>(headers: &'a [(String, String)], name: &str) -> Option<&'a str> {
    headers.iter().find(|(key, _)| key.eq_ignore_ascii_case(name)).map(|(_, value)| value.as_str())
}

/// Headers never print their values (tokens); bodies print only their length.
impl std::fmt::Debug for HttpRequest {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        let names: Vec<&str> = self.headers.iter().map(|(name, _)| name.as_str()).collect();
        write!(formatter, "{} {} headers {names:?} body <{} bytes>", self.method.as_str(), self.path, self.body.len())
    }
}

impl std::fmt::Debug for HttpResponse {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(formatter, "{} body <{} bytes>", self.status, self.body.len())
    }
}

/// How a request authenticates (§14.6, §15).
#[derive(Clone, Copy)]
pub enum Auth<'a> {
    None,
    /// A device token of `account_id`.
    Device {
        account_id: Uuid,
        device_token: &'a [u8],
    },
    /// A device token plus a fresh `reauth_token` (privileged actions).
    Reauth {
        account_id: Uuid,
        device_token: &'a [u8],
        reauth_token: &'a [u8],
    },
    /// A `recovery_token` of `account_id` (`/recovery/finish`).
    Recovery {
        account_id: Uuid,
        recovery_token: &'a [u8],
    },
}

/// Why a response could not be read as the answer.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum TransportError {
    /// The server answered with a wire error (§16).
    Server(WireError),
    /// A non-2xx answer with no wire error and no server meaning (a WAF block, an edge page): its
    /// status and `retry-after`. Non-JSON `429` and `5xx` answers become `RateLimited` and
    /// `Unavailable` instead, so the client backs off (gate B L4).
    Platform { status: u16, retry_after_s: Option<u64> },
    /// A request body could not be encoded, or a response is neither the answer nor a wire error.
    BadMessage,
}

/// The largest JSON answer the server sends (a pull page: `PULL_PAGE_MAX_BYTES` of envelopes in
/// base64url, plus the JSON around them); the app's HTTP client stops reading beyond it.
pub const MAX_JSON_RESPONSE_BYTES: usize = PULL_PAGE_MAX_BYTES / 3 * 4 + JSON_RESPONSE_MARGIN_BYTES;
/// The JSON around a page's envelopes, and the one envelope a page may hold above the cap.
pub const JSON_RESPONSE_MARGIN_BYTES: usize = 1 << 20;
/// The largest snapshot chunk on the wire: a nonce, a full chunk and its tag.
pub const MAX_CHUNK_RESPONSE_BYTES: usize = NONCE_BYTES + SNAPSHOT_CHUNK_BYTES + TAG_BYTES;

fn auth_headers(auth: Auth<'_>) -> Vec<(String, String)> {
    let bearer = |token: &[u8]| {
        (header::AUTHORIZATION.to_string(), format!("{}{}", header::BEARER_PREFIX, Bytes::encode(token)))
    };
    let account = |id: Uuid| (header::ACCOUNT.to_string(), id.to_string());
    match auth {
        Auth::None => Vec::new(),
        Auth::Device { account_id, device_token } => vec![account(account_id), bearer(device_token)],
        Auth::Reauth { account_id, device_token, reauth_token } => {
            vec![account(account_id), bearer(device_token), (header::REAUTH.to_string(), Bytes::encode(reauth_token))]
        }
        Auth::Recovery { account_id, recovery_token } => vec![account(account_id), bearer(recovery_token)],
    }
}

fn request(method: Method, path: String, auth: Auth<'_>) -> HttpRequest {
    HttpRequest { method, path, headers: auth_headers(auth), body: Vec::new() }
}

fn json(method: Method, path: &str, auth: Auth<'_>, body: &impl Serialize) -> Result<HttpRequest, TransportError> {
    let mut built = request(method, path.to_string(), auth);
    built.body = serde_json::to_vec(body).map_err(|_| TransportError::BadMessage)?;
    built.headers.push((header::CONTENT_TYPE.to_string(), header::JSON.to_string()));
    Ok(built)
}

pub fn register_start(body: &RegisterStartRequest) -> Result<HttpRequest, TransportError> {
    json(Method::Post, path::REGISTER_START, Auth::None, body)
}

/// Adds the invite code of a sign-up on a server whose registration is `invite` (§15
/// "Registration"); without a code the request is left as it is.
pub fn with_invite(mut request: HttpRequest, invite: Option<&crate::invite::InviteCode>) -> HttpRequest {
    if let Some(code) = invite {
        request.headers.push((header::INVITE.to_string(), code.canonical().to_string()));
    }
    request
}

pub fn register_finish(body: &RegisterFinishRequest) -> Result<HttpRequest, TransportError> {
    json(Method::Post, path::REGISTER_FINISH, Auth::None, body)
}

pub fn login_start(body: &LoginStartRequest) -> Result<HttpRequest, TransportError> {
    json(Method::Post, path::LOGIN_START, Auth::None, body)
}

pub fn login_finish(body: &LoginFinishRequest) -> Result<HttpRequest, TransportError> {
    json(Method::Post, path::LOGIN_FINISH, Auth::None, body)
}

pub fn recovery_start(body: &RecoveryStartRequest) -> Result<HttpRequest, TransportError> {
    json(Method::Post, path::RECOVERY_START, Auth::None, body)
}

/// `/recovery/finish`, authenticated by the `recovery_token` (`auth` is [`Auth::Recovery`]).
pub fn recovery_finish(auth: Auth<'_>, body: &RecoveryFinishRequest) -> Result<HttpRequest, TransportError> {
    json(Method::Post, path::RECOVERY_FINISH, auth, body)
}

pub fn reauth_start(auth: Auth<'_>, body: &ReauthStartRequest) -> Result<HttpRequest, TransportError> {
    json(Method::Post, path::REAUTH_START, auth, body)
}

pub fn reauth_finish(auth: Auth<'_>, body: &ReauthFinishRequest) -> Result<HttpRequest, TransportError> {
    json(Method::Post, path::REAUTH_FINISH, auth, body)
}

pub fn head(auth: Auth<'_>) -> HttpRequest {
    request(Method::Get, path::HEAD.to_string(), auth)
}

pub fn append(auth: Auth<'_>, body: &AppendRequest) -> Result<HttpRequest, TransportError> {
    json(Method::Post, path::OPS, auth, body)
}

pub fn pull(auth: Auth<'_>, after: u64, limit: u32) -> HttpRequest {
    let query = format!("{}?{}={after}&{}={limit}", path::OPS, path::QUERY_AFTER, path::QUERY_LIMIT);
    request(Method::Get, query, auth)
}

pub fn stage_snapshot(auth: Auth<'_>, body: &StageSnapshotRequest) -> Result<HttpRequest, TransportError> {
    json(Method::Post, path::SNAPSHOTS, auth, body)
}

pub fn put_chunk(auth: Auth<'_>, snapshot_id: Uuid, index: u32, chunk: &[u8]) -> HttpRequest {
    let mut built = request(Method::Put, chunk_path(snapshot_id, index), auth);
    built.headers.push((header::CONTENT_TYPE.to_string(), header::OCTET_STREAM.to_string()));
    built.body = chunk.to_vec();
    built
}

pub fn commit_snapshot(
    auth: Auth<'_>,
    snapshot_id: Uuid,
    body: &CommitSnapshotRequest,
) -> Result<HttpRequest, TransportError> {
    let target = format!("{}/{snapshot_id}/{}", path::SNAPSHOTS, path::COMMIT_SEGMENT);
    json(Method::Post, &target, auth, body)
}

pub fn current_snapshot(auth: Auth<'_>) -> HttpRequest {
    request(Method::Get, path::SNAPSHOT_CURRENT.to_string(), auth)
}

pub fn get_chunk(auth: Auth<'_>, snapshot_id: Uuid, index: u32) -> HttpRequest {
    request(Method::Get, chunk_path(snapshot_id, index), auth)
}

/// A snapshot download without I/O (§11 Loading): [`Self::request`] is the next request to send,
/// [`Self::answer`] reads its response, until the whole snapshot is there.
#[derive(Debug, Default)]
pub struct SnapshotDownload {
    current: Option<CurrentSnapshotResponse>,
    chunks: Vec<Vec<u8>>,
    restarts: u32,
}

/// A downloaded snapshot: where it sits and its sealed chunks, in order.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DownloadedSnapshot {
    pub current: CurrentSnapshotResponse,
    pub chunks: Vec<Vec<u8>>,
}

impl SnapshotDownload {
    pub fn new() -> Self {
        Self::default()
    }

    /// How often the download started over.
    pub fn restarts(&self) -> u32 {
        self.restarts
    }

    /// The next request: the current snapshot, then each of its chunks in order.
    pub fn request(&self, auth: Auth<'_>) -> HttpRequest {
        match &self.current {
            None => current_snapshot(auth),
            Some(current) => get_chunk(auth, current.snapshot_id, u32::try_from(self.chunks.len()).unwrap_or(u32::MAX)),
        }
    }

    /// Reads the response to [`Self::request`]: the snapshot once its last chunk is in. A chunk
    /// answered `404` means a commit replaced the snapshot midway (the server deletes the previous
    /// one at once, §11): the download starts over from `/snapshots/current`, up to
    /// `SNAPSHOT_DOWNLOAD_RESTARTS_MAX` times (gate B L6).
    pub fn answer(&mut self, response: &HttpResponse) -> Result<Option<DownloadedSnapshot>, TransportError> {
        if self.current.is_none() {
            let current: CurrentSnapshotResponse = parse_json(response)?;
            if !possible(&current) {
                return Err(TransportError::BadMessage);
            }
            self.current = Some(current);
            self.chunks.clear();
            return self.finished();
        }
        match parse_bytes(response) {
            Ok(chunk) => {
                let total = self.current.map_or(0, |current| current.total_bytes);
                if self.received().saturating_add(len_u64(&chunk)) > total {
                    return Err(TransportError::BadMessage);
                }
                self.chunks.push(chunk);
            }
            Err(TransportError::Server(WireError::NotFound)) if self.restarts < SNAPSHOT_DOWNLOAD_RESTARTS_MAX => {
                self.restarts = self.restarts.saturating_add(1);
                self.current = None;
                self.chunks.clear();
                return Ok(None);
            }
            Err(error) => return Err(error),
        }
        self.finished()
    }

    fn received(&self) -> u64 {
        self.chunks.iter().map(|chunk| len_u64(chunk)).fold(0, u64::saturating_add)
    }

    fn finished(&mut self) -> Result<Option<DownloadedSnapshot>, TransportError> {
        let Some(current) = self.current else {
            return Ok(None);
        };
        if u32::try_from(self.chunks.len()).unwrap_or(u32::MAX) < current.chunk_count {
            return Ok(None);
        }
        if self.received() != current.total_bytes {
            return Err(TransportError::BadMessage);
        }
        Ok(Some(DownloadedSnapshot { current, chunks: std::mem::take(&mut self.chunks) }))
    }
}

fn len_u64(bytes: &[u8]) -> u64 {
    u64::try_from(bytes.len()).unwrap_or(u64::MAX)
}

/// Whether a snapshot of this shape can exist (gate B L4): at least one chunk, no more chunks than
/// bytes, chunks big enough to hold the bytes, and at most `MAX_SNAPSHOT_BYTES`. The chunks must
/// then add up to `total_bytes` exactly, so the download holds at most that much.
fn possible(current: &CurrentSnapshotResponse) -> bool {
    let count = u64::from(current.chunk_count);
    let max_chunk = u64::try_from(MAX_CHUNK_RESPONSE_BYTES).unwrap_or(u64::MAX);
    count > 0
        && count <= current.total_bytes
        && count.saturating_mul(max_chunk) >= current.total_bytes
        && current.total_bytes <= MAX_SNAPSHOT_BYTES
}

fn chunk_path(snapshot_id: Uuid, index: u32) -> String {
    format!("{}/{snapshot_id}/{}/{index}", path::SNAPSHOTS, path::CHUNKS_SEGMENT)
}

pub fn devices(auth: Auth<'_>) -> HttpRequest {
    request(Method::Get, path::DEVICES.to_string(), auth)
}

pub fn revoke_device(auth: Auth<'_>, device_id: Uuid) -> HttpRequest {
    request(Method::Delete, format!("{}/{device_id}", path::DEVICES), auth)
}

/// `/passphrase/start` with a device and reauth token ([`Auth::Reauth`]), or during a recovery with
/// the `recovery_token` ([`passphrase_start_for_recovery`]).
pub fn passphrase_start(auth: Auth<'_>, body: &PassphraseStartRequest) -> Result<HttpRequest, TransportError> {
    json(Method::Post, path::PASSPHRASE_START, auth, body)
}

/// `/passphrase/start` during a recovery: the `recovery_token` goes in its own header (phase 4).
pub fn passphrase_start_for_recovery(
    account_id: Uuid,
    recovery_token: &[u8],
    body: &PassphraseStartRequest,
) -> Result<HttpRequest, TransportError> {
    let mut built = json(Method::Post, path::PASSPHRASE_START, Auth::None, body)?;
    built.headers.push((header::ACCOUNT.to_string(), account_id.to_string()));
    built.headers.push((header::RECOVERY.to_string(), Bytes::encode(recovery_token)));
    Ok(built)
}

pub fn set_passphrase(auth: Auth<'_>, body: &PassphraseRequest) -> Result<HttpRequest, TransportError> {
    json(Method::Put, path::PASSPHRASE, auth, body)
}

pub fn replace_recovery_key(auth: Auth<'_>, body: &RecoveryKeyRequest) -> Result<HttpRequest, TransportError> {
    json(Method::Put, path::RECOVERY_KEY, auth, body)
}

pub fn confirm_recovery_key(auth: Auth<'_>, body: &RecoveryKeyConfirmRequest) -> Result<HttpRequest, TransportError> {
    json(Method::Post, path::RECOVERY_KEY_CONFIRM, auth, body)
}

pub fn rotate(auth: Auth<'_>, body: &RotateRequest) -> Result<HttpRequest, TransportError> {
    json(Method::Post, path::KEYS_ROTATE, auth, body)
}

pub fn delete_account(auth: Auth<'_>) -> HttpRequest {
    request(Method::Delete, path::ACCOUNT.to_string(), auth)
}

/// The status codes the platform answers with when the server is overloaded or away.
const PLATFORM_BUSY: u16 = 429;
const PLATFORM_ERRORS: std::ops::RangeInclusive<u16> = 500..=599;
/// The wait a `429` or `5xx` without `retry-after` asks for.
const DEFAULT_RETRY_AFTER_S: u64 = 1;

fn retry_after(response: &HttpResponse) -> Option<u64> {
    response.header(header::RETRY_AFTER).and_then(|value| value.trim().parse().ok())
}

fn success(response: &HttpResponse, limit: usize) -> Result<(), TransportError> {
    if response.body.len() > limit {
        return Err(TransportError::BadMessage);
    }
    if (200..300).contains(&response.status) {
        return Ok(());
    }
    if let Ok(error) = serde_json::from_slice::<WireError>(&response.body) {
        return Err(if error.status() == response.status {
            TransportError::Server(error)
        } else {
            TransportError::BadMessage
        });
    }
    let wait = retry_after(response);
    let retry_after_s = wait.unwrap_or(DEFAULT_RETRY_AFTER_S).max(DEFAULT_RETRY_AFTER_S);
    Err(match response.status {
        PLATFORM_BUSY => TransportError::Server(WireError::RateLimited { retry_after_s }),
        status if PLATFORM_ERRORS.contains(&status) => TransportError::Server(WireError::Unavailable { retry_after_s }),
        status => TransportError::Platform { status, retry_after_s: wait },
    })
}

/// A JSON answer, or the server's wire error.
pub fn parse_json<T: DeserializeOwned>(response: &HttpResponse) -> Result<T, TransportError> {
    success(response, MAX_JSON_RESPONSE_BYTES)?;
    serde_json::from_slice(&response.body).map_err(|_| TransportError::BadMessage)
}

/// An empty answer (`204`), or the server's wire error.
pub fn parse_empty(response: &HttpResponse) -> Result<(), TransportError> {
    success(response, MAX_JSON_RESPONSE_BYTES)
}

/// A binary answer (a snapshot chunk), or the server's wire error.
pub fn parse_bytes(response: &HttpResponse) -> Result<Vec<u8>, TransportError> {
    success(response, MAX_CHUNK_RESPONSE_BYTES)?;
    Ok(response.body.clone())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::wire::{Accepted, AppendResponse, DeviceInfo, LoginIntent};

    const ACCOUNT: Uuid = Uuid::from_u128(0x0a);

    fn response(status: u16, body: &str) -> HttpResponse {
        HttpResponse { status, headers: Vec::new(), body: body.as_bytes().to_vec() }
    }

    #[test]
    fn a_device_request_carries_the_account_and_the_bearer_token_in_base64url() {
        let built = head(Auth::Device { account_id: ACCOUNT, device_token: &[0xfb, 0xff] });
        assert_eq!((built.method, built.path.as_str()), (Method::Get, "/v1/head"));
        assert_eq!(built.header("X-Akon-Account"), Some("00000000-0000-0000-0000-00000000000a"));
        assert_eq!(built.header("authorization"), Some("Bearer -_8"));
        assert_eq!(built.header("x-akon-reauth"), None);
    }

    #[test]
    fn a_privileged_request_adds_the_reauth_token() {
        let auth = Auth::Reauth { account_id: ACCOUNT, device_token: &[1], reauth_token: &[2, 3] };
        let built = revoke_device(auth, Uuid::from_u128(7));
        assert_eq!(
            (built.method, built.path.as_str()),
            (Method::Delete, "/v1/devices/00000000-0000-0000-0000-000000000007")
        );
        assert_eq!(built.header("x-akon-reauth"), Some("AgM"));
    }

    #[test]
    fn bodies_are_json_with_base64url_binary_fields_and_snake_case_intents() {
        let body = LoginStartRequest {
            account_name: "juan".into(),
            credential_request: Bytes(vec![0, 1, 2]),
            intent: LoginIntent::Reset,
            prior_device_token: None,
        };
        let built = login_start(&body).unwrap();
        assert_eq!(built.header("content-type"), Some("application/json"));
        let text = String::from_utf8(built.body).unwrap();
        assert_eq!(text, r#"{"account_name":"juan","credential_request":"AAEC","intent":"reset"}"#);
    }

    #[test]
    fn the_pull_query_and_the_chunk_paths_follow_the_endpoint_table() {
        let auth = Auth::Device { account_id: ACCOUNT, device_token: &[1] };
        assert_eq!(pull(auth, 12, 1_000).path, "/v1/ops?after=12&limit=1000");
        let snapshot = Uuid::from_u128(0x5);
        assert_eq!(
            put_chunk(auth, snapshot, 3, b"x").path,
            "/v1/snapshots/00000000-0000-0000-0000-000000000005/chunks/3"
        );
        let commit = commit_snapshot(auth, snapshot, &CommitSnapshotRequest { prev_snapshot_id: Uuid::nil() }).unwrap();
        assert_eq!(commit.path, "/v1/snapshots/00000000-0000-0000-0000-000000000005/commit");
    }

    #[test]
    fn a_registration_carries_the_invite_code_in_its_canonical_form_and_only_when_given() {
        let body = RegisterStartRequest { account_name: "juan".into(), registration_request: Bytes(vec![1]) };
        let code = crate::invite::InviteCode::parse("abcde-fghjk-mnpqr-stvwx").unwrap();
        let invited = with_invite(register_start(&body).unwrap(), Some(&code));
        assert_eq!(invited.header("x-akon-invite"), Some("ABCDEFGHJKMNPQRSTVWX"));
        assert_eq!(invited.body, register_start(&body).unwrap().body);
        assert_eq!(with_invite(register_start(&body).unwrap(), None).header("x-akon-invite"), None);
    }

    #[test]
    fn a_refused_registration_is_parsed_from_its_403() {
        let parsed = parse_empty(&response(403, r#"{"code":"InviteInvalid"}"#));
        assert_eq!(parsed, Err(TransportError::Server(WireError::InviteInvalid)));
        let parsed = parse_empty(&response(403, r#"{"code":"RegistrationClosed"}"#));
        assert_eq!(parsed, Err(TransportError::Server(WireError::RegistrationClosed)));
        assert_eq!((WireError::InviteInvalid.status(), WireError::RegistrationClosed.status()), (403, 403));
        assert_eq!(WireError::InviteInvalid.code_name(), "InviteInvalid");
        assert_eq!(WireError::RegistrationClosed.code_name(), "RegistrationClosed");
    }

    #[test]
    fn a_success_is_parsed_into_the_answer() {
        let text = r#"{"accepted":[{"op_id":"00000000-0000-0000-0000-000000000001","seq":4,"duplicate":false,"compacted":false}],"head_seq":4}"#;
        let parsed: AppendResponse = parse_json(&response(200, text)).unwrap();
        let op_id = Uuid::from_u128(1);
        assert_eq!(parsed.accepted, vec![Accepted { op_id, seq: Some(4), duplicate: false, compacted: false }]);
    }

    #[test]
    fn a_wire_error_is_parsed_with_its_values_and_must_match_its_status() {
        let parsed = parse_empty(&response(409, r#"{"code":"HeadMoved","head_seq":9}"#));
        assert_eq!(parsed, Err(TransportError::Server(WireError::HeadMoved { head_seq: 9 })));
        let parsed = parse_empty(&response(410, r#"{"code":"AccountDeleted"}"#));
        assert_eq!(parsed, Err(TransportError::Server(WireError::AccountDeleted)));
        assert_eq!(
            parse_empty(&response(500, r#"{"code":"HeadMoved","head_seq":9}"#)),
            Err(TransportError::BadMessage)
        );
        assert_eq!(
            parse_empty(&response(502, "<html>")),
            Err(TransportError::Server(WireError::Unavailable { retry_after_s: 1 }))
        );
    }

    fn with_retry_after(mut answer: HttpResponse, seconds: &str) -> HttpResponse {
        answer.headers.push(("Retry-After".to_string(), seconds.to_string()));
        answer
    }

    #[test]
    fn an_error_the_platform_made_keeps_its_status_and_retry_after() {
        let edge = with_retry_after(response(503, "error code: 1102"), "7");
        assert_eq!(parse_empty(&edge), Err(TransportError::Server(WireError::Unavailable { retry_after_s: 7 })));
        let busy = parse_json::<AppendResponse>(&response(429, "<html>rate limited</html>"));
        assert_eq!(busy, Err(TransportError::Server(WireError::RateLimited { retry_after_s: 1 })));
        let waf = with_retry_after(response(403, "<html>blocked</html>"), "30");
        assert_eq!(parse_bytes(&waf), Err(TransportError::Platform { status: 403, retry_after_s: Some(30) }));
        assert_eq!(parse_empty(&response(404, "")), Err(TransportError::Platform { status: 404, retry_after_s: None }));
    }

    #[test]
    fn answers_larger_than_any_the_server_sends_are_refused() {
        let chunk = HttpResponse { status: 200, headers: Vec::new(), body: vec![0; MAX_CHUNK_RESPONSE_BYTES + 1] };
        assert_eq!(parse_bytes(&chunk), Err(TransportError::BadMessage));
        let page = HttpResponse { status: 200, headers: Vec::new(), body: vec![b' '; MAX_JSON_RESPONSE_BYTES + 1] };
        assert_eq!(parse_json::<serde_json::Value>(&page), Err(TransportError::BadMessage));
        const { assert!(MAX_JSON_RESPONSE_BYTES > crate::constants::PULL_PAGE_MAX_BYTES / 3 * 4) };
    }

    fn current_json(snapshot: u128, chunk_count: u32) -> HttpResponse {
        let body = serde_json::to_string(&CurrentSnapshotResponse {
            snapshot_id: Uuid::from_u128(snapshot),
            key_epoch: 1,
            base_seq: 9,
            chunk_count,
            total_bytes: 3,
        })
        .unwrap();
        response(200, &body)
    }

    const DEVICE: Auth<'static> = Auth::Device { account_id: ACCOUNT, device_token: &[1, 2] };

    #[test]
    fn a_download_asks_for_the_current_snapshot_then_each_chunk_in_order() {
        let mut download = SnapshotDownload::new();
        assert_eq!(download.request(DEVICE).path, "/v1/snapshots/current");
        assert_eq!(download.answer(&current_json(5, 2)), Ok(None));
        assert_eq!(download.request(DEVICE).path, format!("/v1/snapshots/{}/chunks/0", Uuid::from_u128(5)));
        assert_eq!(download.answer(&response(200, "a")), Ok(None));
        assert_eq!(download.request(DEVICE).path, format!("/v1/snapshots/{}/chunks/1", Uuid::from_u128(5)));
        let done = download.answer(&response(200, "bc")).unwrap().unwrap();
        assert_eq!((done.current.snapshot_id, done.chunks), (Uuid::from_u128(5), vec![b"a".to_vec(), b"bc".to_vec()]));
        assert_eq!(download.restarts(), 0);
    }

    #[test]
    fn a_chunk_that_is_gone_restarts_the_download_from_the_current_snapshot() {
        let gone = response(404, r#"{"code":"NotFound"}"#);
        let mut download = SnapshotDownload::new();
        download.answer(&current_json(5, 2)).unwrap();
        download.answer(&response(200, "a")).unwrap();
        assert_eq!(download.answer(&gone), Ok(None), "a commit replaced the snapshot while it downloaded");
        assert_eq!(download.request(DEVICE).path, "/v1/snapshots/current");
        download.answer(&current_json(6, 1)).unwrap();
        let done = download.answer(&response(200, "xyz")).unwrap().unwrap();
        assert_eq!((done.current.snapshot_id, done.chunks), (Uuid::from_u128(6), vec![b"xyz".to_vec()]));
        assert_eq!(download.restarts(), 1);
    }

    #[test]
    fn a_download_that_keeps_losing_its_snapshot_gives_up_after_the_restart_limit() {
        let gone = response(404, r#"{"code":"NotFound"}"#);
        let mut download = SnapshotDownload::new();
        for _ in 0..crate::constants::SNAPSHOT_DOWNLOAD_RESTARTS_MAX {
            download.answer(&current_json(5, 1)).unwrap();
            assert_eq!(download.answer(&gone), Ok(None));
        }
        download.answer(&current_json(5, 1)).unwrap();
        assert_eq!(download.answer(&gone), Err(TransportError::Server(WireError::NotFound)));
        let mut empty = SnapshotDownload::new();
        assert_eq!(empty.answer(&gone), Err(TransportError::Server(WireError::NotFound)), "no snapshot at all");
    }

    fn current_sized(chunk_count: u32, total_bytes: u64) -> HttpResponse {
        let body = serde_json::to_string(&CurrentSnapshotResponse {
            snapshot_id: Uuid::from_u128(5),
            key_epoch: 1,
            base_seq: 9,
            chunk_count,
            total_bytes,
        })
        .unwrap();
        response(200, &body)
    }

    #[test]
    fn a_download_refuses_a_chunk_count_or_size_no_snapshot_can_have() {
        let max = crate::constants::MAX_SNAPSHOT_BYTES;
        for (count, total) in
            [(0, 0), (0, 100), (u32::MAX, 100), (1, max + 1), (1, MAX_CHUNK_RESPONSE_BYTES as u64 + 1)]
        {
            let mut download = SnapshotDownload::new();
            assert_eq!(
                download.answer(&current_sized(count, total)),
                Err(TransportError::BadMessage),
                "{count} {total}"
            );
        }
    }

    #[test]
    fn a_download_refuses_chunks_that_add_up_to_more_or_less_than_the_snapshot() {
        let mut over = SnapshotDownload::new();
        over.answer(&current_sized(2, 100)).unwrap();
        over.answer(&HttpResponse { status: 200, headers: Vec::new(), body: vec![1; 90] }).unwrap();
        let too_much = HttpResponse { status: 200, headers: Vec::new(), body: vec![2; 50] };
        assert_eq!(over.answer(&too_much), Err(TransportError::BadMessage), "the bytes pass total_bytes");
        let mut under = SnapshotDownload::new();
        under.answer(&current_sized(2, 100)).unwrap();
        under.answer(&HttpResponse { status: 200, headers: Vec::new(), body: vec![1; 50] }).unwrap();
        let short = HttpResponse { status: 200, headers: Vec::new(), body: vec![2; 49] };
        assert_eq!(under.answer(&short), Err(TransportError::BadMessage), "the last chunk leaves total_bytes short");
    }

    #[test]
    fn a_chunk_that_passes_the_total_is_refused_before_the_last_chunk_arrives() {
        let mut download = SnapshotDownload::new();
        download.answer(&current_sized(3, 100)).unwrap();
        let oversized = HttpResponse { status: 200, headers: Vec::new(), body: vec![1; 150] };
        assert_eq!(download.answer(&oversized), Err(TransportError::BadMessage), "held before the count is reached");
    }

    #[test]
    fn debug_output_never_shows_a_token_or_a_body() {
        let auth = Auth::Device { account_id: ACCOUNT, device_token: &[0x41; 32] };
        let device = DeviceInfo { device_id: ACCOUNT, name: Bytes(vec![0x42; 40]) };
        let built =
            recovery_finish(auth, &RecoveryFinishRequest { registration_upload: None, wrap_p: None, device }).unwrap();
        let printed = format!("{built:?}");
        assert!(!printed.contains(&Bytes::encode(&[0x41; 32])), "{printed}");
        assert!(!printed.contains("QkJC"), "{printed}");
        assert_eq!(format!("{:?}", Bytes(vec![1, 2, 3])), "<3 bytes>");
    }
}
