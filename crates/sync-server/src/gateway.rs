//! The stateless router (`docs/sync-protocol.md` §15): it parses a request, checks its size and
//! shape, counts the per-IP and per-name buckets, and calls the account, name and address roles
//! through a [`Host`]. It holds no state of its own; on Cloudflare it is the Worker, natively it runs
//! in process ([`crate::local`]).
//!
//! Routing (phase 4): a request with a device, reauth or recovery token names its account in
//! `x-akon-account`; a login by name finds the account through the name's directory, and an unknown
//! name gets a stand-in account id derived from the server secret, so its `login_id` and answers
//! look like a real account's. A `login_id` starts with the account id it routes back to.

use rand_core::OsRng;
use serde::de::DeserializeOwned;
use sync::constants::KSF_VERSION;
use sync::invite::InviteCode;
use sync::passphrase::normalize_account_name;
use sync::transport::{HttpRequest, HttpResponse, Method};
use sync::wire::{
    header, path, AppendRequest, Bytes, CommitSnapshotRequest, LoginFinishRequest, LoginStartRequest,
    PassphraseRequest, PassphraseStartRequest, ReauthFinishRequest, ReauthStartRequest, RecoveryFinishRequest,
    RecoveryKeyConfirmRequest, RecoveryKeyRequest, RecoveryStartRequest, RegisterFinishRequest, RegisterStartRequest,
    RegistrationStartResponse, RotateRequest, StageSnapshotRequest, WireError,
};
use uuid::Uuid;

use crate::account::{self, AccountCall, Answer, AuthedCall, Credentials, Env, Existence};
use crate::constants::Limits;
use crate::constants::{MAX_ACCOUNT_NAME_BYTES, MAX_REQUEST_BODY_BYTES, RECOVERY_AUTH_HASH_BYTES, TOKEN_BYTES};
use crate::constants::{REAUTH_TTL_MS, UNAVAILABLE_RETRY_S};
use crate::directory::{name_object, DirectoryAnswer, DirectoryCall, Limit};
use crate::invite::{InviteAnswer, InviteCall, Registration, RegistrationMode, Slot, SlotState};
use crate::limiter::address_object;
use crate::opaque::OpaqueSetup;

/// The roles a host provides: each call runs atomically in the role's own storage. A host failure
/// (an unreachable Durable Object, a storage error) is answered `503 Unavailable`.
#[allow(async_fn_in_trait)]
pub trait Host {
    fn setup(&self) -> &OpaqueSetup;
    /// The host's clock and limits, for the answers the gateway gives without calling an account.
    fn now_ms(&self) -> u64;
    fn limits(&self) -> Limits;
    async fn account(&self, account_id: Uuid, call: AccountCall) -> Result<Result<Answer, WireError>, WireError>;
    /// A call into `object`, one of the name role's fixed set ([`crate::directory::name_object`]).
    async fn directory(
        &self,
        object: &str,
        call: DirectoryCall,
    ) -> Result<Result<DirectoryAnswer, WireError>, WireError>;
    /// A hit into `object`, one of the address role's fixed set ([`crate::limiter::address_object`]).
    async fn limiter(&self, object: &str, address: &str, limit: Limit) -> Result<Result<(), WireError>, WireError>;
    /// Who may create an account (ADR 0031): the host's configured mode. A host that does not say
    /// gets [`Registration::unconfigured`] (the default mode; unchecked only in the test build).
    fn registration(&self) -> Registration {
        Registration::unconfigured()
    }
    /// A call into the registration role's one object ([`crate::invite::INVITE_OBJECT`]). A host
    /// without the role answers `503`, so a checked sign-up fails closed.
    async fn invites(&self, _call: InviteCall) -> Result<Result<InviteAnswer, WireError>, WireError> {
        Err(WireError::Unavailable { retry_after_s: crate::constants::UNAVAILABLE_RETRY_S })
    }
}

/// What the gateway knows about a request besides its bytes.
#[derive(Debug, Clone)]
pub struct Context {
    pub request_id: String,
    /// The client address the platform reports; requests without one share one bucket.
    pub client_ip: Option<String>,
}

/// The address bucket of requests without a client address.
pub const UNKNOWN_ADDRESS: &str = "unknown";

/// One redacted log line: the route, the status and code name, the account and request ids and the
/// sizes; never a body, a token, an OPAQUE message or a wrap (threat model §5.3).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct LogEvent {
    pub route: &'static str,
    pub status: u16,
    pub code: Option<&'static str>,
    pub account_id: Option<Uuid>,
    pub request_id: String,
    pub request_bytes: usize,
    pub response_bytes: usize,
}

impl LogEvent {
    pub fn line(&self) -> String {
        let account = self.account_id.map_or_else(|| "-".to_string(), |id| id.to_string());
        format!(
            "route={} status={} code={} account={account} request={} in={} out={}",
            self.route,
            self.status,
            self.code.unwrap_or("-"),
            self.request_id,
            self.request_bytes,
            self.response_bytes
        )
    }
}

/// Answers one request.
pub async fn route(host: &impl Host, request: &HttpRequest, context: &Context) -> (HttpResponse, LogEvent) {
    let (name, result) = dispatch(host, request, context).await;
    let (status, content_type, body, code, retry) = match result {
        Ok(Answer::NoContent) => (204, None, Vec::new(), None, None),
        Ok(Answer::Json { body }) => (200, Some(header::JSON), body.0, None, None),
        Ok(Answer::Octets { body }) => (200, Some(header::OCTET_STREAM), body.0, None, None),
        Ok(_) => error_parts(&WireError::NotFound),
        Err(error) => error_parts(&error),
    };
    let mut headers = vec![(header::REQUEST_ID.to_string(), context.request_id.clone())];
    if let Some(content_type) = content_type {
        headers.push((header::CONTENT_TYPE.to_string(), content_type.to_string()));
    }
    if let Some(retry) = retry {
        headers.push((header::RETRY_AFTER.to_string(), retry.to_string()));
    }
    let event = LogEvent {
        route: name,
        status,
        code,
        account_id: request.header(header::ACCOUNT).and_then(|text| Uuid::try_parse(text).ok()),
        request_id: context.request_id.clone(),
        request_bytes: request.body.len(),
        response_bytes: body.len(),
    };
    (HttpResponse { status, headers, body }, event)
}

type Parts = (u16, Option<&'static str>, Vec<u8>, Option<&'static str>, Option<u64>);

fn error_parts(error: &WireError) -> Parts {
    let body = serde_json::to_vec(error).unwrap_or_default();
    (error.status(), Some(header::JSON), body, Some(error.code_name()), error.retry_after_s())
}

fn body<T: DeserializeOwned>(request: &HttpRequest) -> Result<T, WireError> {
    serde_json::from_slice(&request.body).map_err(|_| WireError::malformed("body"))
}

fn decode_token(text: &str) -> Result<Bytes, WireError> {
    match Bytes::decode(text) {
        Some(bytes) if bytes.len() == TOKEN_BYTES => Ok(Bytes(bytes)),
        _ => Err(WireError::Unauthenticated),
    }
}

fn account_header(request: &HttpRequest) -> Result<Uuid, WireError> {
    let text = request.header(header::ACCOUNT).ok_or(WireError::Unauthenticated)?;
    Uuid::try_parse(text).map_err(|_| WireError::malformed(header::ACCOUNT))
}

fn bearer(request: &HttpRequest) -> Result<Bytes, WireError> {
    let text = request.header(header::AUTHORIZATION).ok_or(WireError::Unauthenticated)?;
    let token = text.strip_prefix(header::BEARER_PREFIX).ok_or(WireError::Unauthenticated)?;
    decode_token(token)
}

/// The tokens of a device request, each bound to `account_id` (a made-up token is refused here,
/// before any account is called).
fn credentials(setup: &OpaqueSetup, request: &HttpRequest, account_id: Uuid) -> Result<Credentials, WireError> {
    let device_token = bearer(request)?;
    if !setup.is_bound_token(account_id, &device_token.0) {
        return Err(WireError::Unauthenticated);
    }
    let reauth_token = match request.header(header::REAUTH) {
        Some(text) => {
            let token = decode_token(text).map_err(|_| WireError::ReauthRequired)?;
            if !setup.is_bound_token(account_id, &token.0) {
                return Err(WireError::ReauthRequired);
            }
            Some(token)
        }
        None => None,
    };
    Ok(Credentials { device_token: Some(device_token), reauth_token })
}

/// A recovery token, bound to `account_id`.
fn recovery_token(setup: &OpaqueSetup, account_id: Uuid, text: &str) -> Result<Bytes, WireError> {
    let token = decode_token(text)?;
    if !setup.is_bound_token(account_id, &token.0) {
        return Err(WireError::Unauthenticated);
    }
    Ok(token)
}

fn check_name(account_name: &str) -> Result<(), WireError> {
    let normalized = normalize_account_name(account_name).ok();
    if account_name.len() > MAX_ACCOUNT_NAME_BYTES || normalized.as_deref() != Some(account_name) {
        return Err(WireError::malformed("account_name"));
    }
    Ok(())
}

/// The bucket key of the client's address: an IPv4 address as it is, an IPv6 address by its /64
/// prefix (one subscriber gets a whole /64, so a per-address bucket would not limit anything).
fn address(context: &Context) -> String {
    let Some(text) = context.client_ip.as_deref() else {
        return UNKNOWN_ADDRESS.to_string();
    };
    match text.parse::<std::net::IpAddr>() {
        Ok(std::net::IpAddr::V6(v6)) if v6.to_ipv4_mapped().is_none() => {
            let [first, second, third, fourth, ..] = v6.segments();
            format!("{first:x}:{second:x}:{third:x}:{fourth:x}::/64")
        }
        Ok(std::net::IpAddr::V6(v6)) => v6.to_ipv4_mapped().map_or_else(|| text.to_string(), |v4| v4.to_string()),
        Ok(std::net::IpAddr::V4(v4)) => v4.to_string(),
        Err(_) => text.to_string(),
    }
}

/// The request's path segments after `/v1`, and its query.
fn split_path(target: &str) -> (Vec<&str>, Option<&str>) {
    let (path, query) = match target.split_once('?') {
        Some((path, query)) => (path, Some(query)),
        None => (target, None),
    };
    let segments = path.strip_prefix(sync::wire::API_PREFIX).unwrap_or("").split('/').filter(|part| !part.is_empty());
    (segments.collect(), query)
}

fn query_u64(query: Option<&str>, name: &str) -> Result<u64, WireError> {
    query
        .unwrap_or("")
        .split('&')
        .filter_map(|pair| pair.split_once('='))
        .find(|(key, _)| *key == name)
        .and_then(|(_, value)| value.parse().ok())
        .ok_or_else(|| WireError::malformed(name))
}

fn lift(result: Result<Result<Answer, WireError>, WireError>) -> Result<Answer, WireError> {
    result?
}

async fn dispatch(
    host: &impl Host,
    request: &HttpRequest,
    context: &Context,
) -> (&'static str, Result<Answer, WireError>) {
    if request.body.len() > MAX_REQUEST_BODY_BYTES {
        let limit = u64::try_from(MAX_REQUEST_BODY_BYTES).unwrap_or(u64::MAX);
        return ("too-large", Err(WireError::TooLarge { limit }));
    }
    let (segments, query) = split_path(&request.path);
    let method = request.method;
    match (method, segments.as_slice()) {
        (Method::Post, ["register", "start"]) => ("register/start", register_start(host, request, context).await),
        (Method::Post, ["register", "finish"]) => ("register/finish", register_finish(host, request, context).await),
        (Method::Post, ["login", "start"]) => ("login/start", login_start(host, request, context).await),
        (Method::Post, ["login", "finish"]) => ("login/finish", login_finish(host, request).await),
        (Method::Post, ["recovery", "start"]) => ("recovery/start", recovery_start(host, request, context).await),
        (Method::Post, ["recovery", "finish"]) => ("recovery/finish", recovery_finish(host, request).await),
        (Method::Post, ["passphrase", "start"]) if request.header(header::RECOVERY).is_some() => {
            ("passphrase/start", passphrase_start_for_recovery(host, request).await)
        }
        _ => {
            let Some((name, call)) = authed_call(method, &segments, query, request) else {
                return ("unknown", Err(WireError::NotFound));
            };
            (name, authed(host, request, call).await)
        }
    }
}

async fn authed(
    host: &impl Host,
    request: &HttpRequest,
    call: Result<AuthedCall, WireError>,
) -> Result<Answer, WireError> {
    let account_id = account_header(request)?;
    let credentials = credentials(host.setup(), request, account_id)?;
    let call = call?;
    lift(host.account(account_id, AccountCall::Authed { credentials, call }).await)
}

/// The call a device-token route makes, by method and path; `None` for an unknown route.
fn authed_call(
    method: Method,
    segments: &[&str],
    query: Option<&str>,
    request: &HttpRequest,
) -> Option<(&'static str, Result<AuthedCall, WireError>)> {
    let parsed = match (method, segments) {
        (Method::Post, ["reauth", "start"]) => {
            ("reauth/start", body::<ReauthStartRequest>(request).map(|request| AuthedCall::ReauthStart { request }))
        }
        (Method::Post, ["reauth", "finish"]) => {
            ("reauth/finish", body::<ReauthFinishRequest>(request).map(|request| AuthedCall::ReauthFinish { request }))
        }
        (Method::Get, ["head"]) => ("head", Ok(AuthedCall::Head)),
        (Method::Post, ["ops"]) => {
            ("ops/append", body::<AppendRequest>(request).map(|request| AuthedCall::Append { request }))
        }
        (Method::Get, ["ops"]) => (
            "ops/pull",
            query_u64(query, path::QUERY_AFTER)
                .and_then(|after| query_u64(query, path::QUERY_LIMIT).map(|limit| AuthedCall::Pull { after, limit })),
        ),
        (Method::Post, ["snapshots"]) => {
            ("snapshots/stage", body::<StageSnapshotRequest>(request).map(|request| AuthedCall::Stage { request }))
        }
        (Method::Get, ["snapshots", "current"]) => ("snapshots/current", Ok(AuthedCall::Current)),
        (Method::Put, ["snapshots", id, chunks, index]) if *chunks == path::CHUNKS_SEGMENT => (
            "snapshots/put-chunk",
            snapshot_and_index(id, index).map(|(snapshot_id, index)| AuthedCall::PutChunk {
                snapshot_id,
                index,
                bytes: Bytes(request.body.clone()),
            }),
        ),
        (Method::Get, ["snapshots", id, chunks, index]) if *chunks == path::CHUNKS_SEGMENT => (
            "snapshots/get-chunk",
            snapshot_and_index(id, index).map(|(snapshot_id, index)| AuthedCall::GetChunk { snapshot_id, index }),
        ),
        (Method::Post, ["snapshots", id, commit]) if *commit == path::COMMIT_SEGMENT => (
            "snapshots/commit",
            Uuid::try_parse(id).map_err(|_| WireError::NotFound).and_then(|snapshot_id| {
                body::<CommitSnapshotRequest>(request).map(|request| AuthedCall::Commit { snapshot_id, request })
            }),
        ),
        (Method::Get, ["devices"]) => ("devices/list", Ok(AuthedCall::Devices)),
        (Method::Delete, ["devices", id]) => (
            "devices/revoke",
            Uuid::try_parse(id).map(|device_id| AuthedCall::Revoke { device_id }).map_err(|_| WireError::NotFound),
        ),
        (Method::Post, ["passphrase", "start"]) => (
            "passphrase/start",
            body::<PassphraseStartRequest>(request).map(|request| AuthedCall::PassphraseStart { request }),
        ),
        (Method::Put, ["passphrase"]) => {
            ("passphrase/set", body::<PassphraseRequest>(request).map(|request| AuthedCall::SetPassphrase { request }))
        }
        (Method::Put, ["recovery-key"]) => (
            "recovery-key/replace",
            body::<RecoveryKeyRequest>(request).map(|request| AuthedCall::ReplaceRecoveryKey { request }),
        ),
        (Method::Post, ["recovery-key", "confirm"]) => (
            "recovery-key/confirm",
            body::<RecoveryKeyConfirmRequest>(request).map(|request| AuthedCall::ConfirmRecoveryKey { request }),
        ),
        (Method::Post, ["keys", "rotate"]) => {
            ("keys/rotate", body::<RotateRequest>(request).map(|request| AuthedCall::Rotate { request }))
        }
        (Method::Delete, ["account"]) => ("account/delete", Ok(AuthedCall::DeleteAccount)),
        _ => return None,
    };
    Some(parsed)
}

fn snapshot_and_index(id: &str, index: &str) -> Result<(Uuid, u32), WireError> {
    let snapshot_id = Uuid::try_parse(id).map_err(|_| WireError::NotFound)?;
    let index = index.parse().map_err(|_| WireError::malformed("index"))?;
    Ok((snapshot_id, index))
}

async fn hit_address(host: &impl Host, context: &Context, limit: Limit) -> Result<(), WireError> {
    let address = address(context);
    host.limiter(&address_object(&address), &address, limit).await?
}

async fn hit_name(host: &impl Host, account_name: &str, limit: Limit) -> Result<(), WireError> {
    let call = DirectoryCall::Hit { account_name: account_name.to_string(), limit };
    host.directory(&name_object(account_name), call).await?.map(|_| ())
}

/// The account holding `account_name`, if any.
async fn holder(host: &impl Host, account_name: &str) -> Result<Option<Uuid>, WireError> {
    let call = DirectoryCall::Lookup { account_name: account_name.to_string() };
    match host.directory(&name_object(account_name), call).await?? {
        DirectoryAnswer::Holder { account_id } => Ok(account_id),
        _ => Err(WireError::Unavailable { retry_after_s: 1 }),
    }
}

async fn existence(host: &impl Host, account_id: Uuid) -> Result<Existence, WireError> {
    match host.account(account_id, AccountCall::Exists).await?? {
        Answer::Existence { existence } => Ok(existence),
        _ => Err(WireError::Unavailable { retry_after_s: 1 }),
    }
}

/// The slot a sign-up must redeem under the host's registration mode, or `None` when the test host
/// skips the check. A closed server and a missing or misshapen invite are refused here, before any
/// state is read or counted (ADR 0031).
fn registration_slot(host: &impl Host, request: &HttpRequest) -> Result<Option<Slot>, WireError> {
    match host.registration() {
        Registration::Mode(RegistrationMode::Closed) => Err(WireError::RegistrationClosed),
        Registration::Mode(RegistrationMode::FirstAccount) => Ok(Some(Slot::FirstAccount)),
        Registration::Mode(RegistrationMode::Invite) => {
            let code = request.header(header::INVITE).and_then(InviteCode::parse).ok_or(WireError::InviteInvalid)?;
            Ok(Some(Slot::Invite { code_hash: Bytes(code.hash().to_vec()) }))
        }
        #[cfg(feature = "open-registration-for-tests")]
        Registration::Unchecked => Ok(None),
    }
}

/// Whether the slot may be redeemed by `account_id` (or by a new account, when `None`): free, held
/// by this very account (a retry), held by an account that never appeared for `REAUTH_TTL`, or,
/// for the first-account slot only, held by a deleted account. An invite stays used once its
/// account lived.
async fn check_slot(host: &impl Host, slot: &Slot, account_id: Option<Uuid>) -> Result<(), WireError> {
    let state = match host.invites(InviteCall::Look { slot: slot.clone() }).await?? {
        InviteAnswer::State { state } => state,
        _ => return Err(WireError::Unavailable { retry_after_s: UNAVAILABLE_RETRY_S }),
    };
    let (holder, redeemed_at) = match state {
        SlotState::Free => return Ok(()),
        SlotState::Missing => return Err(slot.refusal()),
        SlotState::Held { account_id: holder, redeemed_at } => (holder, redeemed_at),
    };
    if Some(holder) == account_id {
        return Ok(());
    }
    let free = match existence(host, holder).await? {
        Existence::Live => false,
        Existence::Deleted => *slot == Slot::FirstAccount,
        Existence::Absent => host.now_ms() >= redeemed_at.saturating_add(REAUTH_TTL_MS),
    };
    if free {
        Ok(())
    } else {
        Err(slot.refusal())
    }
}

/// Redeems the slot for `account_id`, replacing a holder that is gone by [`check_slot`]'s rule.
async fn redeem(host: &impl Host, slot: &Slot, account_id: Uuid) -> Result<(), WireError> {
    let mut replacing = None;
    let mut holder_deleted = false;
    loop {
        let call = InviteCall::Redeem { slot: slot.clone(), account_id, replacing, holder_deleted };
        match host.invites(call).await?? {
            InviteAnswer::Redeemed => return Ok(()),
            InviteAnswer::Taken { account_id: holder } if replacing.is_none() => {
                match existence(host, holder).await? {
                    Existence::Live => return Err(slot.refusal()),
                    Existence::Deleted if *slot == Slot::FirstAccount => holder_deleted = true,
                    Existence::Deleted => return Err(slot.refusal()),
                    Existence::Absent => {}
                }
                replacing = Some(holder);
            }
            _ => return Err(slot.refusal()),
        }
    }
}

/// After a refused `Create`: hands the slot back unless `account_id` is a live account (a retried
/// registration keeps the invite it used).
async fn release_slot(host: &impl Host, slot: &Slot, account_id: Uuid) -> Result<(), WireError> {
    if existence(host, account_id).await? != Existence::Live {
        host.invites(InviteCall::Release { slot: slot.clone(), account_id }).await??;
    }
    Ok(())
}

/// After a refused redemption: frees the name this registration claimed unless `account_id` is a
/// live account holding exactly this name.
async fn give_back_name(host: &impl Host, account_name: &str, account_id: Uuid) -> Result<(), WireError> {
    let held = match host.account(account_id, AccountCall::NameOf).await?? {
        Answer::NameOf { account_name: held } => held,
        _ => return Err(WireError::Unavailable { retry_after_s: UNAVAILABLE_RETRY_S }),
    };
    if held.as_deref() != Some(account_name) {
        let hand = DirectoryCall::Hand { account_name: account_name.to_string(), from: account_id, to: None };
        host.directory(&name_object(account_name), hand).await??;
    }
    Ok(())
}

async fn register_start(host: &impl Host, request: &HttpRequest, context: &Context) -> Result<Answer, WireError> {
    let parsed: RegisterStartRequest = body(request)?;
    check_name(&parsed.account_name)?;
    let slot = registration_slot(host, request)?;
    hit_address(host, context, Limit::RegisterStart).await?;
    if let Some(slot) = &slot {
        check_slot(host, slot, None).await?;
    }
    if let Some(account_id) = holder(host, &parsed.account_name).await? {
        if existence(host, account_id).await? == Existence::Live {
            return Err(WireError::AccountNameTaken);
        }
    }
    let response = host
        .setup()
        .registration_response(&parsed.account_name, &parsed.registration_request.0)
        .ok_or_else(|| WireError::malformed("registration_request"))?;
    let answer = RegistrationStartResponse { registration_response: Bytes(response), ksf_version: KSF_VERSION };
    let body = serde_json::to_vec(&answer).map_err(|_| WireError::Unavailable { retry_after_s: 1 })?;
    Ok(Answer::Json { body: Bytes(body) })
}

async fn register_finish(host: &impl Host, request: &HttpRequest, context: &Context) -> Result<Answer, WireError> {
    let parsed: RegisterFinishRequest = body(request)?;
    check_name(&parsed.account_name)?;
    let slot = registration_slot(host, request)?;
    hit_address(host, context, Limit::RegisterFinish).await?;
    if let Some(slot) = &slot {
        check_slot(host, slot, Some(parsed.account_id)).await?;
    }
    // The holder's existence is checked before the replacing claim and again after it: a first
    // registration may create its account in between (just inside its claim's `REAUTH_TTL`), and
    // then the name goes back to it (gate B round 2, L1).
    let mut replacing = None;
    let mut holder_deleted = false;
    let claimed_at = loop {
        let claim = DirectoryCall::Claim {
            account_name: parsed.account_name.clone(),
            account_id: parsed.account_id,
            replacing,
            holder_deleted,
        };
        match host.directory(&name_object(&parsed.account_name), claim).await?? {
            DirectoryAnswer::Claimed { claimed_at } => break claimed_at,
            DirectoryAnswer::Taken { account_id } if replacing.is_none() => {
                match existence(host, account_id).await? {
                    Existence::Live => return Err(WireError::AccountNameTaken),
                    Existence::Deleted => holder_deleted = true,
                    Existence::Absent => {}
                }
                replacing = Some(account_id);
            }
            _ => return Err(WireError::AccountNameTaken),
        }
    };
    if let Some(replaced) = replacing {
        if existence(host, replaced).await? == Existence::Live {
            let hand = DirectoryCall::Hand {
                account_name: parsed.account_name.clone(),
                from: parsed.account_id,
                to: Some(replaced),
            };
            host.directory(&name_object(&parsed.account_name), hand).await??;
            return Err(WireError::AccountNameTaken);
        }
    }
    let account_id = parsed.account_id;
    let account_name = parsed.account_name.clone();
    if let Some(slot) = &slot {
        if let Err(refused) = redeem(host, slot, account_id).await {
            give_back_name(host, &account_name, account_id).await?;
            return Err(refused);
        }
    }
    let created = lift(host.account(account_id, AccountCall::Create { request: parsed, claimed_at }).await);
    if created.is_err() {
        release_unless_held(host, &account_name, account_id).await?;
        if let Some(slot) = &slot {
            release_slot(host, slot, account_id).await?;
        }
    }
    created
}

/// After a refused `Create`: frees the name's claim when `account_id` is a live account that holds
/// another name. That claim would otherwise point this name at that account for good, since a live
/// holder is never replaced (gate A round 2, L3). A retried registration (the account holds this
/// very name) keeps its claim; the claim of an account that does not exist ages out after
/// `REAUTH_TTL` as before.
async fn release_unless_held(host: &impl Host, account_name: &str, account_id: Uuid) -> Result<(), WireError> {
    let held = match host.account(account_id, AccountCall::NameOf).await?? {
        Answer::NameOf { account_name: held } => held,
        _ => return Err(WireError::Unavailable { retry_after_s: 1 }),
    };
    if held.is_some_and(|held| held != account_name) {
        let hand = DirectoryCall::Hand { account_name: account_name.to_string(), from: account_id, to: None };
        host.directory(&name_object(account_name), hand).await??;
    }
    Ok(())
}

/// Counts a login or recovery: in its prior token's own bucket when the account recognizes the
/// token, else in the address's and the name's buckets (§17 `LOGIN_RATE`).
async fn count_login(
    host: &impl Host,
    context: &Context,
    account_name: &str,
    account_id: Uuid,
    prior: Option<&Bytes>,
    limits: &[Limit],
) -> Result<bool, WireError> {
    if let Some(token) = prior {
        if host.setup().is_bound_token(account_id, &token.0) {
            let recognized = host.account(account_id, AccountCall::PriorToken { token: token.clone() }).await??;
            if recognized == (Answer::PriorToken { recognized: true }) {
                return Ok(true);
            }
        }
    }
    for limit in limits {
        hit_address(host, context, *limit).await?;
        hit_name(host, account_name, *limit).await?;
    }
    Ok(false)
}

/// Answers a call for an unknown name's stand-in account without calling any account: no object
/// and no storage exist for a name nobody holds (gate A M1).
fn stand_in(host: &impl Host, account_id: Uuid, call: AccountCall) -> Result<Answer, WireError> {
    let mut rng = OsRng;
    let mut env = Env { now: host.now_ms(), setup: host.setup(), limits: host.limits(), rng: &mut rng };
    account::handle_absent(&mut env, account_id, call).map_err(|_| WireError::Unavailable { retry_after_s: 1 })?
}

async fn login_start(host: &impl Host, request: &HttpRequest, context: &Context) -> Result<Answer, WireError> {
    let parsed: LoginStartRequest = body(request)?;
    check_name(&parsed.account_name)?;
    let held = holder(host, &parsed.account_name).await?;
    let account_id = held.unwrap_or_else(|| host.setup().dummy_account_id(&parsed.account_name));
    let prior = parsed.prior_device_token.as_ref();
    let recognized = count_login(host, context, &parsed.account_name, account_id, prior, &[Limit::Login]).await?;
    let call = AccountCall::LoginStart {
        account_name: parsed.account_name,
        credential_request: parsed.credential_request,
        intent: parsed.intent,
        prior_token: recognized,
    };
    if held.is_none() {
        return stand_in(host, account_id, call);
    }
    lift(host.account(account_id, call).await)
}

async fn login_finish(host: &impl Host, request: &HttpRequest) -> Result<Answer, WireError> {
    let parsed: LoginFinishRequest = body(request)?;
    let opened = host.setup().open_login_id(&parsed.login_id.0).ok_or(WireError::LoginFailed)?;
    if opened.stand_in {
        return Err(WireError::LoginFailed);
    }
    let call = AccountCall::LoginFinish { nonce: Bytes(opened.nonce), request: parsed };
    lift(host.account(opened.account_id, call).await)
}

async fn recovery_start(host: &impl Host, request: &HttpRequest, context: &Context) -> Result<Answer, WireError> {
    let parsed: RecoveryStartRequest = body(request)?;
    check_name(&parsed.account_name)?;
    if parsed.recovery_auth.0.len() != RECOVERY_AUTH_HASH_BYTES {
        return Err(WireError::malformed("recovery_auth"));
    }
    let held = holder(host, &parsed.account_name).await?;
    let account_id = held.unwrap_or_else(|| host.setup().dummy_account_id(&parsed.account_name));
    let prior = parsed.prior_device_token.as_ref();
    let limits = [Limit::Login, Limit::Recovery];
    count_login(host, context, &parsed.account_name, account_id, prior, &limits).await?;
    let call = AccountCall::RecoveryStart {
        account_name: parsed.account_name,
        recovery_auth: parsed.recovery_auth,
        intent: parsed.intent,
    };
    if held.is_none() {
        return stand_in(host, account_id, call);
    }
    lift(host.account(account_id, call).await)
}

async fn recovery_finish(host: &impl Host, request: &HttpRequest) -> Result<Answer, WireError> {
    let account_id = account_header(request)?;
    let text = request.header(header::AUTHORIZATION).ok_or(WireError::Unauthenticated)?;
    let recovery_token =
        recovery_token(host.setup(), account_id, text.strip_prefix(header::BEARER_PREFIX).unwrap_or(""))?;
    let parsed: RecoveryFinishRequest = body(request)?;
    lift(host.account(account_id, AccountCall::RecoveryFinish { recovery_token, request: parsed }).await)
}

async fn passphrase_start_for_recovery(host: &impl Host, request: &HttpRequest) -> Result<Answer, WireError> {
    let account_id = account_header(request)?;
    let recovery_token = recovery_token(host.setup(), account_id, request.header(header::RECOVERY).unwrap_or(""))?;
    let parsed: PassphraseStartRequest = body(request)?;
    lift(host.account(account_id, AccountCall::PassphraseStartForRecovery { recovery_token, request: parsed }).await)
}
