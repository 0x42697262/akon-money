//! One account's single writer (`docs/sync-protocol.md` §9, §11, §14, §15): OPAQUE login and
//! registration, devices and tokens, re-auth, the op log with its compare-and-set append and
//! deduplication, snapshots, epochs, rotation and reset, recovery, the recovery-key state, quotas,
//! deletion and the daily copy. Shape only: no body, wrap or snapshot is ever opened.
//!
//! [`handle`] runs one [`AccountCall`]; the host runs it in one transaction and rolls back only on
//! a [`StorageError`](crate::storage::StorageError). Every refusal is decided before the first
//! write, except the rate counters and the slow-down, which a refused request must still move.

use rand_core::CryptoRngCore;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use subtle::ConstantTimeEq;
use sync::constants::KSF_VERSION;
use sync::envelope::{decode_header, HEADER_BYTES, TAG_BYTES};
use sync::flows::{FIRST_EPOCH, FIRST_WRAP_VERSION};
use sync::keys::{read_wrap_version, WrapKind};
use sync::padding::is_bucket;
use sync::passphrase::normalize_account_name;
use sync::wire::{
    Accepted, AppendRequest, AppendResponse, Bytes, CommitSnapshotRequest, CommitSnapshotResponse,
    CurrentSnapshotResponse, DeviceInfo, DeviceListing, DevicesResponse, HeadResponse, LoginFinishRequest,
    LoginFinishResponse, LoginIntent, LoginStartResponse, PassphraseRequest, PassphraseStartRequest, PullResponse,
    PulledOp, ReauthFinishRequest, ReauthFinishResponse, ReauthStartRequest, RecoveryFinishRequest,
    RecoveryFinishResponse, RecoveryIntent, RecoveryKeyConfirmRequest, RecoveryKeyRequest, RecoveryKeyState,
    RecoveryStartResponse, RegisterFinishRequest, RegisterFinishResponse, RegistrationStartResponse, RotateRequest,
    RotateResponse, StageSnapshotRequest, StageSnapshotResponse, WireError,
};
use uuid::Uuid;

use crate::backup::{self, BackupManifest};
use crate::constants::{
    Limits, DELETED_ACCOUNT_NOTICE_DAYS, DEVICE_ACTIVATION_TTL_MS, LAST_SEEN_INTERVAL_MS, LOGIN_ID_NONCE_BYTES,
    LOGIN_RATE, LOGIN_RATE_WINDOW_MS, MAX_BATCH_BYTES, MAX_BATCH_OPS, MAX_CHUNK_BYTES, MAX_DEVICE_NAME_BYTES,
    MAX_ENVELOPE_BYTES, MAX_RESET_EPOCH_JUMP, MAX_WRAP_BYTES, MS_PER_DAY, MS_PER_SECOND, PULL_PAGE_MAX,
    PULL_PAGE_MAX_BYTES, REAUTH_DELAY_MAX_S, REAUTH_FAILS_BEFORE_DELAY, REAUTH_FAILS_WINDOW_MS, REAUTH_RATE,
    REAUTH_RATE_WINDOW_MS, REAUTH_TTL_MS, RECOVERY_AUTH_HASH_BYTES, SERVER_BACKUP_INTERVAL_MS, SERVER_MAX_FORMAT,
    SERVER_MIN_FORMAT, SNAPSHOT_STAGING_TTL_MS, TOKEN_BYTES,
};
use crate::model::{AccountRow, DeviceRow, LoginPurpose, LoginRow, SnapshotRow, StoredOp, TokenGrant, TokenRow};
use crate::opaque::{self, OpaqueSetup};
use crate::rate::{self, seconds_until, Rate};
use crate::storage::{AccountStore, StorageError, Stored};

/// What a role call needs besides its storage: the time, the OPAQUE secret, the limits and a
/// random source. Domain code never reads a clock.
pub struct Env<'env> {
    pub now: u64,
    pub setup: &'env OpaqueSetup,
    pub limits: Limits,
    pub rng: &'env mut dyn CryptoRngCore,
}

/// The tokens of an authenticated request.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct Credentials {
    pub device_token: Option<Bytes>,
    pub reauth_token: Option<Bytes>,
}

/// One call into an account's single writer.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "role_call", rename_all = "snake_case")]
pub enum AccountCall {
    /// Whether this account exists (for the name directory).
    Exists,
    /// The name a live account holds (for a registration that could not create it).
    NameOf,
    /// `register/finish`, after the name was claimed at `claimed_at`: refused once the claim is
    /// `REAUTH_TTL` old, since another registration may then have replaced it (gate B L1).
    Create { request: RegisterFinishRequest, claimed_at: u64 },
    /// Whether a `prior_device_token` belongs to this account; if so, one hit on its bucket.
    PriorToken { token: Bytes },
    /// `login/start` (the gateway has already counted the rate).
    LoginStart { account_name: String, credential_request: Bytes, intent: LoginIntent, prior_token: bool },
    /// `login/finish`; `nonce` is the part of the `login_id` after the account id.
    LoginFinish { nonce: Bytes, request: LoginFinishRequest },
    /// `recovery/start`.
    RecoveryStart { account_name: String, recovery_auth: Bytes, intent: RecoveryIntent },
    /// `recovery/finish`.
    RecoveryFinish { recovery_token: Bytes, request: RecoveryFinishRequest },
    /// `passphrase/start` during a recovery.
    PassphraseStartForRecovery { recovery_token: Bytes, request: PassphraseStartRequest },
    /// Every call authenticated by a device token.
    Authed { credentials: Credentials, call: AuthedCall },
    /// The daily-copy alarm: the manifest of a copy that is due, if any.
    Alarm,
    /// One part of the copy a manifest describes.
    BackupPart { manifest: BackupManifest, index: u32 },
    /// Whether the copy described by the manifest still matches the account (nothing compacted
    /// while the parts were written).
    BackupVerify { manifest: BackupManifest },
    /// The copy's manifest is written: the next copy is due after `SERVER_BACKUP_INTERVAL`.
    BackupDone,
    /// A deleted account's copies are gone from the bucket.
    CopiesDeleted,
}

/// The calls a device token authenticates.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "endpoint", rename_all = "snake_case")]
pub enum AuthedCall {
    ReauthStart { request: ReauthStartRequest },
    ReauthFinish { request: ReauthFinishRequest },
    Head,
    Append { request: AppendRequest },
    Pull { after: u64, limit: u64 },
    Stage { request: StageSnapshotRequest },
    PutChunk { snapshot_id: Uuid, index: u32, bytes: Bytes },
    Commit { snapshot_id: Uuid, request: CommitSnapshotRequest },
    Current,
    GetChunk { snapshot_id: Uuid, index: u32 },
    Devices,
    Revoke { device_id: Uuid },
    PassphraseStart { request: PassphraseStartRequest },
    SetPassphrase { request: PassphraseRequest },
    ReplaceRecoveryKey { request: RecoveryKeyRequest },
    ConfirmRecoveryKey { request: RecoveryKeyConfirmRequest },
    Rotate { request: RotateRequest },
    DeleteAccount,
}

/// Whether an account exists.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Existence {
    Absent,
    Live,
    Deleted,
}

/// What a role call answers.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "answer", rename_all = "snake_case")]
pub enum Answer {
    NoContent,
    Json {
        body: Bytes,
    },
    Octets {
        body: Bytes,
    },
    Existence {
        existence: Existence,
    },
    NameOf {
        account_name: Option<String>,
    },
    PriorToken {
        recognized: bool,
    },
    Backup {
        manifest: Option<BackupManifest>,
    },
    /// The account was deleted and its copies are still in the bucket: delete them, then say so.
    DeleteCopies {
        account_id: Uuid,
    },
    Verified {
        matches: bool,
    },
}

type Outcome = Result<Answer, WireError>;

/// Returns early with the wire error of a refused check.
macro_rules! refuse {
    ($checked:expr) => {
        match $checked {
            Ok(value) => value,
            Err(error) => return Ok(Err(error)),
        }
    };
}

fn json<T: Serialize>(value: &T) -> Outcome {
    serde_json::to_vec(value)
        .map(|body| Answer::Json { body: Bytes(body) })
        .map_err(|_| WireError::Unavailable { retry_after_s: 1 })
}

/// SHA-256 of a token: the only form the server keeps (§14.6).
pub fn token_hash(token: &[u8]) -> Vec<u8> {
    Sha256::digest(token).to_vec()
}

/// A new token of `account_id`, bound to it so the gateway can refuse made-up ones.
fn new_token(env: &mut Env<'_>, account_id: Uuid) -> Stored<[u8; TOKEN_BYTES]> {
    env.setup.bound_token(env.rng, account_id).ok_or(StorageError)
}

fn new_uuid(env: &mut Env<'_>) -> Uuid {
    let mut bytes = [0u8; 16];
    env.rng.fill_bytes(&mut bytes);
    uuid::Builder::from_random_bytes(bytes).into_uuid()
}

fn len_u64(bytes: &[u8]) -> u64 {
    u64::try_from(bytes.len()).unwrap_or(u64::MAX)
}

/// The device whose token hash equals `hash`, compared in constant time against every row.
fn find_device(devices: &[DeviceRow], hash: &[u8]) -> Option<DeviceRow> {
    let mut found = None;
    for device in devices {
        if bool::from(device.token_hash.ct_eq(hash)) {
            found = Some(device.clone());
        }
    }
    found
}

fn live_devices(devices: &[DeviceRow], now: u64) -> u32 {
    let count = devices.iter().filter(|device| device.is_live(now) && device.reset_expires_at.is_none()).count();
    u32::try_from(count).unwrap_or(u32::MAX)
}

fn recovery_state(account: &AccountRow) -> RecoveryKeyState {
    RecoveryKeyState {
        wrap_r_version: wrap_version(WrapKind::Recovery, &account.wrap_r),
        wrap_r_created_by: account.wrap_r_created_by,
        recovery_key_confirmed_version: account.recovery_key_confirmed_version,
    }
}

fn wrap_version(kind: WrapKind, blob: &[u8]) -> u32 {
    read_wrap_version(kind, blob).map_or(0, |version| version.version)
}

/// A wrap of the right shape whose version is exactly `expected` (§6 compare-and-set).
fn check_wrap(kind: WrapKind, blob: &[u8], stored: &[u8], field: &str) -> Result<(), WireError> {
    if blob.len() > MAX_WRAP_BYTES {
        return Err(WireError::malformed(field));
    }
    let Some(version) = read_wrap_version(kind, blob) else {
        return Err(WireError::malformed(field));
    };
    let current = wrap_version(kind, stored);
    if Some(version.version) != current.checked_add(1) {
        return Err(WireError::WrapVersionStale { wrap_version: current });
    }
    Ok(())
}

fn check_recovery_hash(hash: &[u8]) -> Result<(), WireError> {
    if hash.len() == RECOVERY_AUTH_HASH_BYTES {
        Ok(())
    } else {
        Err(WireError::malformed("recovery_auth_hash"))
    }
}

/// A new device's id and sealed name: a fresh id of this account and a bounded name.
fn check_new_device(devices: &[DeviceRow], device: &DeviceInfo) -> Result<(), WireError> {
    if device.name.0.len() > MAX_DEVICE_NAME_BYTES || devices.iter().any(|row| row.device_id == device.device_id) {
        return Err(WireError::malformed("device"));
    }
    Ok(())
}

fn new_device_row(device: &DeviceInfo, token: &[u8], now: u64, reset: bool) -> DeviceRow {
    DeviceRow {
        device_id: device.device_id,
        token_hash: token_hash(token),
        name: device.name.0.clone(),
        created_at: now,
        last_seen_at: None,
        revoked_at: None,
        reset_expires_at: reset.then(|| now.saturating_add(REAUTH_TTL_MS)),
        last_device_seq: 0,
        compacted_device_seq: 0,
    }
}

fn issue_token(
    store: &mut impl AccountStore,
    env: &mut Env<'_>,
    account_id: Uuid,
    grant: TokenGrant,
) -> Stored<[u8; TOKEN_BYTES]> {
    let token = new_token(env, account_id)?;
    store.put_token(&TokenRow {
        token_hash: token_hash(&token),
        grant,
        expires_at: env.now.saturating_add(REAUTH_TTL_MS),
    })?;
    Ok(token)
}

fn revoke_all(store: &mut impl AccountStore, devices: &[DeviceRow], keep: Option<Uuid>, now: u64) -> Stored<()> {
    for device in devices.iter().filter(|device| device.revoked_at.is_none() && Some(device.device_id) != keep) {
        store.put_device(&DeviceRow { revoked_at: Some(now), ..device.clone() })?;
    }
    Ok(())
}

/// A failed re-auth (or prior-token login): after `REAUTH_FAILS_BEFORE_DELAY` failures in the
/// hour, each further one waits twice as long as the last, up to `REAUTH_DELAY_MAX_S` (§17).
/// A new OPAQUE record: every login or re-auth started on the old one ends here, so a login begun
/// with the old passphrase before a change, a recovery or a reset can never finish after it.
fn replace_password_file(
    store: &mut impl AccountStore,
    account: &mut AccountRow,
    password_file: Vec<u8>,
    now: u64,
) -> Stored<()> {
    account.password_file = password_file;
    store.delete_logins_before(now.saturating_add(1))
}

/// A new recovery key (`PUT /recovery-key`, a rotation): every recovery token the old one opened
/// ends here, so a recovery begun with the old key before the replacement never finishes after it.
fn end_recovery_tokens(store: &mut impl AccountStore) -> Stored<()> {
    for row in store.tokens()? {
        if matches!(row.grant, TokenGrant::Recover | TokenGrant::Reset) {
            store.delete_token(&row.token_hash)?;
        }
    }
    Ok(())
}

fn record_failure(account: &mut AccountRow, now: u64) {
    if now >= account.auth_failures_since.saturating_add(REAUTH_FAILS_WINDOW_MS) {
        account.auth_failures = 0;
        account.auth_failures_since = now;
    }
    account.auth_failures = account.auth_failures.saturating_add(1);
    if let Some(beyond) = account.auth_failures.checked_sub(REAUTH_FAILS_BEFORE_DELAY.saturating_add(1)) {
        let delay_s = 1u64.checked_shl(beyond).unwrap_or(u64::MAX).min(REAUTH_DELAY_MAX_S);
        account.auth_blocked_until = now.saturating_add(delay_s.saturating_mul(MS_PER_SECOND));
    }
}

fn clear_failures(account: &mut AccountRow) {
    account.auth_failures = 0;
    account.auth_blocked_until = 0;
}

fn check_slowdown(account: &AccountRow, now: u64) -> Result<(), WireError> {
    if now < account.auth_blocked_until {
        return Err(WireError::RateLimited { retry_after_s: seconds_until(now, account.auth_blocked_until) });
    }
    Ok(())
}

/// Expires what has run out: login states, tokens, staged snapshots, unused and reset device rows,
/// old buckets, and a deleted account at the end of its notice.
fn expire(store: &mut impl AccountStore, now: u64) -> Stored<()> {
    let Some(account) = store.account()? else {
        return Ok(());
    };
    if let Some(deleted_at) = account.deleted_at {
        if now >= deleted_at.saturating_add(DELETED_ACCOUNT_NOTICE_DAYS.saturating_mul(MS_PER_DAY)) {
            store.delete_everything()?;
        }
        return Ok(());
    }
    let stale_logins = now.saturating_sub(REAUTH_TTL_MS).saturating_add(1);
    if store.has_logins_before(stale_logins)? {
        store.delete_logins_before(stale_logins)?;
    }
    if store.has_tokens_expired(now)? {
        store.delete_tokens_expired(now)?;
    }
    let stale_buckets = now.saturating_sub(MS_PER_DAY);
    if store.has_buckets_before(stale_buckets)? {
        store.delete_buckets_before(stale_buckets)?;
    }
    for snapshot in store.snapshots()? {
        if !snapshot.committed && now >= snapshot.created_at.saturating_add(SNAPSHOT_STAGING_TTL_MS) {
            store.delete_snapshot(snapshot.snapshot_id)?;
        }
    }
    for device in store.devices()? {
        if device.revoked_at.is_some() {
            continue;
        }
        let unused = device.last_seen_at.is_none() && now >= device.created_at.saturating_add(DEVICE_ACTIVATION_TTL_MS);
        let reset_ran_out = device.reset_expires_at.is_some_and(|expires| now >= expires);
        if unused || reset_ran_out {
            store.put_device(&DeviceRow { revoked_at: Some(now), ..device })?;
        }
    }
    Ok(())
}

/// Runs one call against this account (`account_id` is the account the host routed to).
pub fn handle(
    store: &mut impl AccountStore,
    env: &mut Env<'_>,
    account_id: Uuid,
    call: AccountCall,
) -> Stored<Outcome> {
    expire(store, env.now)?;
    match call {
        AccountCall::Exists => {
            let existence = match store.account()? {
                None => Existence::Absent,
                Some(account) if account.deleted_at.is_some() => Existence::Deleted,
                Some(_) => Existence::Live,
            };
            Ok(Ok(Answer::Existence { existence }))
        }
        AccountCall::NameOf => {
            let account_name = store.account()?.filter(|row| row.deleted_at.is_none()).map(|row| row.account_name);
            Ok(Ok(Answer::NameOf { account_name }))
        }
        AccountCall::Create { request, claimed_at } => {
            if env.now >= claimed_at.saturating_add(REAUTH_TTL_MS) {
                return Ok(Err(WireError::AccountNameTaken));
            }
            create(store, env, account_id, &request)
        }
        AccountCall::PriorToken { token } => prior_token(store, env, &token.0),
        AccountCall::LoginStart { account_name, credential_request, intent, prior_token } => {
            login_start(store, env, account_id, &account_name, &credential_request.0, intent, prior_token)
        }
        AccountCall::LoginFinish { nonce, request } => login_finish(store, env, &nonce.0, &request),
        AccountCall::RecoveryStart { account_name, recovery_auth, intent } => {
            recovery_start(store, env, &account_name, &recovery_auth.0, intent)
        }
        AccountCall::RecoveryFinish { recovery_token, request } => {
            recovery_finish(store, env, &recovery_token.0, &request)
        }
        AccountCall::PassphraseStartForRecovery { recovery_token, request } => {
            let grant = store.token(&token_hash(&recovery_token.0))?;
            if !grant.is_some_and(|row| matches!(row.grant, TokenGrant::Recover | TokenGrant::Reset)) {
                return Ok(Err(WireError::Unauthenticated));
            }
            let account = refuse!(live_account(store)?);
            registration_start(env, &account, &request)
        }
        AccountCall::Authed { credentials, call } => authed(store, env, &credentials, call),
        AccountCall::Alarm => backup::alarm(store, env.now, account_id),
        AccountCall::BackupPart { manifest, index } => backup::part(store, &manifest, index),
        AccountCall::BackupVerify { manifest } => backup::verify(store, env.now, &manifest),
        AccountCall::BackupDone => backup::done(store, env.now),
        AccountCall::CopiesDeleted => backup::copies_deleted(store),
    }
}

/// Whether a call may give an account its storage: only `register/finish`. Every other call to an
/// account with no storage is answered by [`handle_absent`], so a host never creates storage (a
/// Durable Object's database) for an account that does not exist (gate A M1).
pub fn creates_account(call: &AccountCall) -> bool {
    matches!(call, AccountCall::Create { .. })
}

/// Answers a call to an account that has no storage, writing nothing anywhere: the same answers an
/// empty account gives (`Unauthenticated`, the dummy OPAQUE record, `RecoveryFailed`, ...).
pub fn handle_absent(env: &mut Env<'_>, account_id: Uuid, call: AccountCall) -> Stored<Outcome> {
    let mut nowhere = crate::memory::MemoryAccount::default();
    handle(&mut nowhere, env, account_id, call)
}

fn live_account(store: &impl AccountStore) -> Stored<Result<AccountRow, WireError>> {
    Ok(match store.account()? {
        Some(account) if account.deleted_at.is_none() => Ok(account),
        Some(_) => Err(WireError::AccountDeleted),
        None => Err(WireError::Unauthenticated),
    })
}

fn create(
    store: &mut impl AccountStore,
    env: &mut Env<'_>,
    account_id: Uuid,
    request: &RegisterFinishRequest,
) -> Stored<Outcome> {
    if request.account_id != account_id || store.account()?.is_some() {
        return Ok(Err(WireError::malformed("account_id")));
    }
    if normalize_account_name(&request.account_name).ok().as_deref() != Some(request.account_name.as_str()) {
        return Ok(Err(WireError::malformed("account_name")));
    }
    if request.ksf_version != KSF_VERSION {
        return Ok(Err(WireError::malformed("ksf_version")));
    }
    for (kind, blob, field) in
        [(WrapKind::Passphrase, &request.wrap_p.0, "wrap_p"), (WrapKind::Recovery, &request.wrap_r.0, "wrap_r")]
    {
        let first = read_wrap_version(kind, blob).is_some_and(|version| version.version == FIRST_WRAP_VERSION);
        if blob.len() > MAX_WRAP_BYTES || !first {
            return Ok(Err(WireError::malformed(field)));
        }
    }
    refuse!(check_recovery_hash(&request.recovery_auth_hash.0));
    refuse!(check_new_device(&[], &request.device));
    let Some(password_file) = opaque::password_file(&request.registration_upload.0) else {
        return Ok(Err(WireError::malformed("registration_upload")));
    };
    let now = env.now;
    store.put_account(&AccountRow {
        account_id,
        account_name: request.account_name.clone(),
        ksf_version: request.ksf_version,
        password_file,
        key_epoch: FIRST_EPOCH,
        head_seq: 0,
        wrap_p: request.wrap_p.0.clone(),
        wrap_r: request.wrap_r.0.clone(),
        wrap_r_created_by: request.device.device_id,
        recovery_key_confirmed_version: 0,
        recovery_auth_hash: request.recovery_auth_hash.0.clone(),
        snapshot_id: None,
        snapshot_base_seq: 0,
        created_at: now,
        deleted_at: None,
        ops_day: now / MS_PER_DAY,
        ops_today: 0,
        auth_failures: 0,
        auth_failures_since: now,
        auth_blocked_until: 0,
        next_backup_at: now.saturating_add(SERVER_BACKUP_INTERVAL_MS),
        copies_deleted: false,
    })?;
    let token = new_token(env, account_id)?;
    store.put_device(&new_device_row(&request.device, &token, now, false))?;
    Ok(json(&RegisterFinishResponse { device_token: Bytes(token.to_vec()), key_epoch: FIRST_EPOCH }))
}

fn prior_token(store: &mut impl AccountStore, env: &mut Env<'_>, token: &[u8]) -> Stored<Outcome> {
    let live = matches!(store.account()?, Some(account) if account.deleted_at.is_none());
    let found = if live { find_device(&store.devices()?, &token_hash(token)) } else { None };
    let Some(device) = found else {
        return Ok(Ok(Answer::PriorToken { recognized: false }));
    };
    let rate = Rate { limit: LOGIN_RATE, window_ms: LOGIN_RATE_WINDOW_MS };
    refuse!(rate::hit(store, &format!("prior:{}", device.device_id), rate, env.now)?);
    Ok(Ok(Answer::PriorToken { recognized: true }))
}

fn login_id(env: &Env<'_>, account_id: Uuid, nonce: &[u8], stand_in: bool) -> Stored<Bytes> {
    env.setup.login_id(account_id, nonce, stand_in).map(Bytes).ok_or(StorageError)
}

fn login_start(
    store: &mut impl AccountStore,
    env: &mut Env<'_>,
    account_id: Uuid,
    account_name: &str,
    request: &[u8],
    intent: LoginIntent,
    prior_token: bool,
) -> Stored<Outcome> {
    let account = store.account()?.filter(|row| row.deleted_at.is_none() && row.account_name == account_name);
    if let (Some(account), true) = (&account, prior_token) {
        refuse!(check_slowdown(account, env.now));
    }
    let record = account.as_ref().map(|row| row.password_file.as_slice());
    let Some((state, response)) = env.setup.login_start(env.rng, record, account_name, request) else {
        return Ok(Err(WireError::malformed("credential_request")));
    };
    let mut nonce = [0u8; LOGIN_ID_NONCE_BYTES];
    env.rng.fill_bytes(&mut nonce);
    if account.is_some() {
        let purpose = match intent {
            LoginIntent::SignIn => LoginPurpose::SignIn,
            LoginIntent::Reset => LoginPurpose::Reset,
        };
        store.put_login(&LoginRow { nonce: nonce.to_vec(), state, purpose, prior_token, created_at: env.now })?;
    }
    let stand_in = account.is_none();
    let ksf_version = account.map_or(KSF_VERSION, |row| row.ksf_version);
    Ok(json(&LoginStartResponse {
        login_id: login_id(env, account_id, &nonce, stand_in)?,
        credential_response: Bytes(response),
        ksf_version,
    }))
}

/// A login state lives `REAUTH_TTL`: one that old cannot finish (gate B round 2, L3).
fn fresh_login(login: &LoginRow, now: u64) -> bool {
    now < login.created_at.saturating_add(REAUTH_TTL_MS)
}

fn login_finish(
    store: &mut impl AccountStore,
    env: &mut Env<'_>,
    nonce: &[u8],
    request: &LoginFinishRequest,
) -> Stored<Outcome> {
    let Some(login) = store.login(nonce)?.filter(|login| fresh_login(login, env.now)) else {
        return Ok(Err(WireError::LoginFailed));
    };
    store.delete_login(nonce)?;
    let Ok(mut account) = live_account(store)? else {
        return Ok(Err(WireError::LoginFailed));
    };
    let reset = match login.purpose {
        LoginPurpose::SignIn => false,
        LoginPurpose::Reset => true,
        LoginPurpose::Reauth { .. } => return Ok(Err(WireError::LoginFailed)),
    };
    if !opaque::login_finish(&login.state, &request.credential_finalization.0) {
        if login.prior_token {
            record_failure(&mut account, env.now);
            store.put_account(&account)?;
        }
        return Ok(Err(WireError::LoginFailed));
    }
    if login.prior_token {
        clear_failures(&mut account);
        store.put_account(&account)?;
    }
    let devices = store.devices()?;
    refuse!(check_new_device(&devices, &request.device));
    if !reset && live_devices(&devices, env.now) >= env.limits.max_devices {
        return Ok(Err(WireError::DeviceLimitReached { max: env.limits.max_devices }));
    }
    let token = new_token(env, account.account_id)?;
    store.put_device(&new_device_row(&request.device, &token, env.now, reset))?;
    let reauth_token = if reset {
        let grant = TokenGrant::Reauth { device_id: request.device.device_id };
        Some(Bytes(issue_token(store, env, account.account_id, grant)?.to_vec()))
    } else {
        None
    };
    Ok(json(&LoginFinishResponse {
        account_id: account.account_id,
        device_token: Bytes(token.to_vec()),
        key_epoch: account.key_epoch,
        wrap_p: Bytes(account.wrap_p.clone()),
        recovery_key: recovery_state(&account),
        reauth_token,
    }))
}

fn recovery_start(
    store: &mut impl AccountStore,
    env: &mut Env<'_>,
    account_name: &str,
    recovery_auth: &[u8],
    intent: RecoveryIntent,
) -> Stored<Outcome> {
    let account = store.account()?.filter(|row| row.deleted_at.is_none() && row.account_name == account_name);
    let presented = Sha256::digest(recovery_auth);
    let dummy = env.setup.dummy_recovery_hash();
    let expected = account.as_ref().map_or(dummy.as_slice(), |row| row.recovery_auth_hash.as_slice());
    let matches = bool::from(presented.as_slice().ct_eq(expected));
    let Some(account) = account.filter(|_| matches) else {
        return Ok(Err(WireError::RecoveryFailed));
    };
    let grant = match intent {
        RecoveryIntent::Recover => TokenGrant::Recover,
        RecoveryIntent::Reset => TokenGrant::Reset,
    };
    let token = issue_token(store, env, account.account_id, grant)?;
    let wrap_p = read_wrap_version(WrapKind::Passphrase, &account.wrap_p);
    let (wrap_p_version, wrap_p_generation) = wrap_p.map_or((0, 0), |version| (version.version, version.generation));
    Ok(json(&RecoveryStartResponse {
        recovery_token: Bytes(token.to_vec()),
        account_id: account.account_id,
        wrap_r: Bytes(account.wrap_r.clone()),
        wrap_p_version,
        wrap_p_generation,
        key_epoch: account.key_epoch,
        ksf_version: account.ksf_version,
    }))
}

fn recovery_finish(
    store: &mut impl AccountStore,
    env: &mut Env<'_>,
    token: &[u8],
    request: &RecoveryFinishRequest,
) -> Stored<Outcome> {
    let hash = token_hash(token);
    let grant = match store.token(&hash)? {
        Some(row) if row.expires_at > env.now => row.grant,
        _ => return Ok(Err(WireError::Unauthenticated)),
    };
    let mut account = refuse!(live_account(store)?);
    let devices = store.devices()?;
    refuse!(check_new_device(&devices, &request.device));
    let reset = match grant {
        TokenGrant::Recover => false,
        TokenGrant::Reset => true,
        TokenGrant::Reauth { .. } => return Ok(Err(WireError::Unauthenticated)),
    };
    if !reset {
        let (Some(upload), Some(wrap_p)) = (&request.registration_upload, &request.wrap_p) else {
            return Ok(Err(WireError::malformed("registration_upload")));
        };
        refuse!(check_wrap(WrapKind::Passphrase, &wrap_p.0, &account.wrap_p, "wrap_p"));
        let Some(password_file) = opaque::password_file(&upload.0) else {
            return Ok(Err(WireError::malformed("registration_upload")));
        };
        replace_password_file(store, &mut account, password_file, env.now)?;
        account.wrap_p = wrap_p.0.clone();
        store.put_account(&account)?;
        revoke_all(store, &devices, None, env.now)?;
    }
    store.delete_token(&hash)?;
    let device_token = new_token(env, account.account_id)?;
    store.put_device(&new_device_row(&request.device, &device_token, env.now, reset))?;
    let reauth_token = if reset {
        let grant = TokenGrant::Reauth { device_id: request.device.device_id };
        Some(Bytes(issue_token(store, env, account.account_id, grant)?.to_vec()))
    } else {
        None
    };
    Ok(json(&RecoveryFinishResponse {
        device_token: Bytes(device_token.to_vec()),
        key_epoch: account.key_epoch,
        reauth_token,
    }))
}

fn registration_start(env: &Env<'_>, account: &AccountRow, request: &PassphraseStartRequest) -> Stored<Outcome> {
    let Some(response) = env.setup.registration_response(&account.account_name, &request.registration_request.0) else {
        return Ok(Err(WireError::malformed("registration_request")));
    };
    Ok(json(&RegistrationStartResponse { registration_response: Bytes(response), ksf_version: KSF_VERSION }))
}

/// The caller's account and device, or why the token is refused; the first use activates it.
fn authenticate(
    store: &mut impl AccountStore,
    env: &Env<'_>,
    credentials: &Credentials,
) -> Stored<Result<(AccountRow, DeviceRow), WireError>> {
    let Some(token) = &credentials.device_token else {
        return Ok(Err(WireError::Unauthenticated));
    };
    let Some(account) = store.account()? else {
        return Ok(Err(WireError::Unauthenticated));
    };
    let device = find_device(&store.devices()?, &token_hash(&token.0));
    if account.deleted_at.is_some() {
        return Ok(Err(if device.is_some() { WireError::AccountDeleted } else { WireError::Unauthenticated }));
    }
    let Some(mut device) = device else {
        return Ok(Err(WireError::Unauthenticated));
    };
    if device.revoked_at.is_some() {
        return Ok(Err(WireError::DeviceRevoked));
    }
    if device.last_seen_at.is_none_or(|seen| env.now >= seen.saturating_add(LAST_SEEN_INTERVAL_MS)) {
        device.last_seen_at = Some(env.now);
        store.put_device(&device)?;
    }
    Ok(Ok((account, device)))
}

/// A fresh `reauth_token` of this device (§14.6).
fn reauthenticated(
    store: &impl AccountStore,
    env: &Env<'_>,
    credentials: &Credentials,
    device: &DeviceRow,
) -> Stored<Result<(), WireError>> {
    let Some(token) = &credentials.reauth_token else {
        return Ok(Err(WireError::ReauthRequired));
    };
    let fresh = store
        .token(&token_hash(&token.0))?
        .is_some_and(|row| row.expires_at > env.now && row.grant == TokenGrant::Reauth { device_id: device.device_id });
    Ok(if fresh { Ok(()) } else { Err(WireError::ReauthRequired) })
}

fn authed(
    store: &mut impl AccountStore,
    env: &mut Env<'_>,
    credentials: &Credentials,
    call: AuthedCall,
) -> Stored<Outcome> {
    let (account, device) = refuse!(authenticate(store, env, credentials)?);
    let privileged = match &call {
        AuthedCall::Revoke { device_id } => *device_id != device.device_id,
        AuthedCall::Stage { request } => request.key_epoch > account.key_epoch,
        AuthedCall::PassphraseStart { .. }
        | AuthedCall::SetPassphrase { .. }
        | AuthedCall::ReplaceRecoveryKey { .. }
        | AuthedCall::Rotate { .. }
        | AuthedCall::DeleteAccount => true,
        _ => false,
    };
    if privileged {
        refuse!(reauthenticated(store, env, credentials, &device)?);
    }
    match call {
        AuthedCall::ReauthStart { request } => reauth_start(store, env, &account, &device, &request),
        AuthedCall::ReauthFinish { request } => reauth_finish(store, env, account, &device, &request),
        AuthedCall::Head => Ok(json(&head(&account, env.now))),
        AuthedCall::Append { request } => append(store, env, account, &device, &request),
        AuthedCall::Pull { after, limit } => pull(store, &account, after, limit),
        AuthedCall::Stage { request } => stage(store, env, &account, &device, &request),
        AuthedCall::PutChunk { snapshot_id, index, bytes } => put_chunk(store, &device, snapshot_id, index, &bytes.0),
        AuthedCall::Commit { snapshot_id, request } => commit(store, env, account, &device, snapshot_id, &request),
        AuthedCall::Current => current(store, &account),
        AuthedCall::GetChunk { snapshot_id, index } => {
            if account.snapshot_id != Some(snapshot_id) {
                return Ok(Err(WireError::NotFound));
            }
            Ok(match store.chunk(snapshot_id, index)? {
                Some(bytes) => Ok(Answer::Octets { body: Bytes(bytes) }),
                None => Err(WireError::NotFound),
            })
        }
        AuthedCall::Devices => {
            let devices = store
                .devices()?
                .into_iter()
                .filter(|row| row.is_live(env.now))
                .map(|row| DeviceListing {
                    device_id: row.device_id,
                    name: Bytes(row.name),
                    created_at: row.created_at,
                    last_seen_at: row.last_seen_at,
                    current: row.device_id == device.device_id,
                })
                .collect();
            Ok(json(&DevicesResponse { devices }))
        }
        AuthedCall::Revoke { device_id } => {
            let Some(target) = store.devices()?.into_iter().find(|row| row.device_id == device_id) else {
                return Ok(Err(WireError::NotFound));
            };
            if target.revoked_at.is_none() {
                store.put_device(&DeviceRow { revoked_at: Some(env.now), ..target })?;
            }
            Ok(Ok(Answer::NoContent))
        }
        AuthedCall::PassphraseStart { request } => registration_start(env, &account, &request),
        AuthedCall::SetPassphrase { request } => set_passphrase(store, env, account, &device, &request),
        AuthedCall::ReplaceRecoveryKey { request } => {
            let mut account = account;
            refuse!(check_wrap(WrapKind::Recovery, &request.wrap_r.0, &account.wrap_r, "wrap_r"));
            refuse!(check_recovery_hash(&request.recovery_auth_hash.0));
            account.wrap_r = request.wrap_r.0;
            account.recovery_auth_hash = request.recovery_auth_hash.0;
            account.wrap_r_created_by = device.device_id;
            store.put_account(&account)?;
            end_recovery_tokens(store)?;
            Ok(Ok(Answer::NoContent))
        }
        AuthedCall::ConfirmRecoveryKey { request } => {
            let mut account = account;
            if request.wrap_r_version == wrap_version(WrapKind::Recovery, &account.wrap_r) {
                account.recovery_key_confirmed_version = request.wrap_r_version;
                store.put_account(&account)?;
            }
            Ok(Ok(Answer::NoContent))
        }
        AuthedCall::Rotate { request } => rotate(store, env, account, &device, &request),
        AuthedCall::DeleteAccount => delete_account(store, env, account),
    }
}

fn reauth_start(
    store: &mut impl AccountStore,
    env: &mut Env<'_>,
    account: &AccountRow,
    device: &DeviceRow,
    request: &ReauthStartRequest,
) -> Stored<Outcome> {
    let rate = Rate { limit: REAUTH_RATE, window_ms: REAUTH_RATE_WINDOW_MS };
    refuse!(rate::hit(store, &format!("reauth:{}", device.device_id), rate, env.now)?);
    refuse!(check_slowdown(account, env.now));
    let record = Some(account.password_file.as_slice());
    let Some((state, response)) =
        env.setup.login_start(env.rng, record, &account.account_name, &request.credential_request.0)
    else {
        return Ok(Err(WireError::malformed("credential_request")));
    };
    let mut nonce = [0u8; LOGIN_ID_NONCE_BYTES];
    env.rng.fill_bytes(&mut nonce);
    let purpose = LoginPurpose::Reauth { device_id: device.device_id };
    store.put_login(&LoginRow { nonce: nonce.to_vec(), state, purpose, prior_token: false, created_at: env.now })?;
    Ok(json(&LoginStartResponse {
        login_id: login_id(env, account.account_id, &nonce, false)?,
        credential_response: Bytes(response),
        ksf_version: account.ksf_version,
    }))
}

fn reauth_finish(
    store: &mut impl AccountStore,
    env: &mut Env<'_>,
    mut account: AccountRow,
    device: &DeviceRow,
    request: &ReauthFinishRequest,
) -> Stored<Outcome> {
    let Some(opened) = env.setup.open_login_id(&request.login_id.0) else {
        return Ok(Err(WireError::LoginFailed));
    };
    if opened.stand_in || opened.account_id != account.account_id {
        return Ok(Err(WireError::LoginFailed));
    }
    let nonce = opened.nonce;
    let Some(login) = store.login(&nonce)?.filter(|login| fresh_login(login, env.now)) else {
        return Ok(Err(WireError::LoginFailed));
    };
    if login.purpose != (LoginPurpose::Reauth { device_id: device.device_id }) {
        return Ok(Err(WireError::LoginFailed));
    }
    store.delete_login(&nonce)?;
    if !opaque::login_finish(&login.state, &request.credential_finalization.0) {
        record_failure(&mut account, env.now);
        store.put_account(&account)?;
        return Ok(Err(WireError::LoginFailed));
    }
    clear_failures(&mut account);
    store.put_account(&account)?;
    let token = issue_token(store, env, account.account_id, TokenGrant::Reauth { device_id: device.device_id })?;
    Ok(json(&ReauthFinishResponse {
        reauth_token: Bytes(token.to_vec()),
        wrap_p: Bytes(account.wrap_p.clone()),
        recovery_key: recovery_state(&account),
        key_epoch: account.key_epoch,
    }))
}

fn head(account: &AccountRow, now: u64) -> HeadResponse {
    HeadResponse {
        head_seq: account.head_seq,
        snapshot_id: account.snapshot_id,
        snapshot_base_seq: account.snapshot_base_seq,
        key_epoch: account.key_epoch,
        min_format: SERVER_MIN_FORMAT,
        max_format: SERVER_MAX_FORMAT,
        recovery_key: recovery_state(account),
        server_time_ms: now,
    }
}

/// Envelope bytes plus the committed snapshot: what counts against `ACCOUNT_QUOTA_BYTES`.
fn usage(store: &impl AccountStore, account: &AccountRow) -> Stored<u64> {
    let snapshot = match account.snapshot_id {
        Some(id) => store.snapshots()?.into_iter().find(|row| row.snapshot_id == id).map_or(0, |row| row.total_bytes),
        None => 0,
    };
    Ok(store.ops_bytes()?.saturating_add(snapshot))
}

/// The §15 checks of one envelope that need no stored state: the account and device of the token,
/// a `device_seq` from 1 (a 0 would otherwise be answered compacted and dropped), the format range, the current epoch, the length and the padding class.
fn check_envelope(
    envelope: &[u8],
    account: &AccountRow,
    device: &DeviceRow,
) -> Result<sync::envelope::OpHeader, WireError> {
    let Some((header, body_len, _)) = decode_header(envelope) else {
        return Err(WireError::malformed("envelopes"));
    };
    if header.account_id != account.account_id || header.device_id != device.device_id || header.device_seq == 0 {
        return Err(WireError::malformed("envelopes"));
    }
    if !(SERVER_MIN_FORMAT..=SERVER_MAX_FORMAT).contains(&header.format_version) {
        return Err(WireError::AppTooOld { min_format: SERVER_MIN_FORMAT });
    }
    if header.key_epoch != account.key_epoch {
        return Err(WireError::KeyEpochStale { key_epoch: account.key_epoch });
    }
    let body_len = usize::try_from(body_len).unwrap_or(usize::MAX);
    if HEADER_BYTES.checked_add(body_len) != Some(envelope.len()) || envelope.len() > MAX_ENVELOPE_BYTES {
        return Err(WireError::malformed("envelopes"));
    }
    if !body_len.checked_sub(TAG_BYTES).is_some_and(is_bucket) {
        return Err(WireError::BadPadding);
    }
    Ok(header)
}

fn append(
    store: &mut impl AccountStore,
    env: &mut Env<'_>,
    mut account: AccountRow,
    device: &DeviceRow,
    request: &AppendRequest,
) -> Stored<Outcome> {
    if request.envelopes.len() > MAX_BATCH_OPS {
        return Ok(Err(WireError::TooLarge { limit: u64::try_from(MAX_BATCH_OPS).unwrap_or(u64::MAX) }));
    }
    let batch_bytes = request.envelopes.iter().map(|envelope| envelope.0.len()).fold(0usize, usize::saturating_add);
    if batch_bytes > MAX_BATCH_BYTES {
        return Ok(Err(WireError::TooLarge { limit: u64::try_from(MAX_BATCH_BYTES).unwrap_or(u64::MAX) }));
    }
    let today = env.now / MS_PER_DAY;
    if account.ops_day != today {
        account.ops_day = today;
        account.ops_today = 0;
    }
    let tomorrow = today.saturating_add(1).saturating_mul(MS_PER_DAY);
    let day_full = WireError::RateLimited { retry_after_s: seconds_until(env.now, tomorrow) };
    if account.ops_today >= env.limits.max_ops_per_day {
        return Ok(Err(day_full));
    }
    let mut accepted = Vec::with_capacity(request.envelopes.len());
    let mut fresh = Vec::new();
    let mut expected = device.last_device_seq;
    for envelope in &request.envelopes {
        let header = refuse!(check_envelope(&envelope.0, &account, device));
        if let Some(seq) = store.op_seq(header.op_id)? {
            accepted.push(Accepted { op_id: header.op_id, seq: Some(seq), duplicate: true, compacted: false });
            continue;
        }
        if fresh.iter().any(|(id, _, _): &(Uuid, u64, &[u8])| *id == header.op_id) {
            return Ok(Err(WireError::DeviceSeqConflict { device_seq: header.device_seq }));
        }
        if header.device_seq <= device.compacted_device_seq {
            accepted.push(Accepted { op_id: header.op_id, seq: None, duplicate: true, compacted: true });
            continue;
        }
        if header.device_seq <= expected {
            return Ok(Err(WireError::DeviceSeqConflict { device_seq: header.device_seq }));
        }
        let next = expected.saturating_add(1);
        if header.device_seq != next {
            return Ok(Err(WireError::DeviceSeqGap { expected: next }));
        }
        expected = next;
        fresh.push((header.op_id, header.device_seq, envelope.0.as_slice()));
        accepted.push(Accepted { op_id: header.op_id, seq: None, duplicate: false, compacted: false });
    }
    if fresh.is_empty() {
        return Ok(json(&AppendResponse { accepted, head_seq: account.head_seq }));
    }
    if request.base_seq != account.head_seq {
        return Ok(Err(WireError::HeadMoved { head_seq: account.head_seq }));
    }
    let fresh_count = u64::try_from(fresh.len()).unwrap_or(u64::MAX);
    if account.ops_today.saturating_add(fresh_count) > env.limits.max_ops_per_day {
        return Ok(Err(day_full));
    }
    let fresh_bytes = fresh.iter().map(|(_, _, envelope)| len_u64(envelope)).fold(0u64, u64::saturating_add);
    if usage(store, &account)?.saturating_add(fresh_bytes) > env.limits.account_quota_bytes {
        return Ok(Err(WireError::QuotaExceeded { limit_bytes: env.limits.account_quota_bytes }));
    }
    let mut seq = account.head_seq;
    for (op_id, device_seq, envelope) in &fresh {
        seq = seq.saturating_add(1);
        store.insert_op(&StoredOp {
            seq,
            op_id: *op_id,
            device_id: device.device_id,
            device_seq: *device_seq,
            envelope: envelope.to_vec(),
        })?;
        if let Some(answer) = accepted.iter_mut().find(|answer| answer.op_id == *op_id && !answer.duplicate) {
            answer.seq = Some(seq);
        }
    }
    account.head_seq = seq;
    account.ops_today = account.ops_today.saturating_add(fresh_count);
    store.put_account(&account)?;
    let mut device = device.clone();
    device.last_device_seq = expected;
    store.put_device(&device)?;
    Ok(json(&AppendResponse { accepted, head_seq: account.head_seq }))
}

fn pull(store: &impl AccountStore, account: &AccountRow, after: u64, limit: u64) -> Stored<Outcome> {
    if limit == 0 {
        return Ok(Err(WireError::malformed("limit")));
    }
    if after < account.snapshot_base_seq {
        return Ok(Err(WireError::CursorCompacted {
            snapshot_id: account.snapshot_id,
            base_seq: account.snapshot_base_seq,
        }));
    }
    let limit = usize::try_from(limit).unwrap_or(usize::MAX).min(PULL_PAGE_MAX);
    let (count, _) = page_cut(&store.op_sizes_after(after, limit)?);
    let ops: Vec<PulledOp> = store
        .ops_after(after, count)?
        .into_iter()
        .map(|op| PulledOp { seq: op.seq, envelope: Bytes(op.envelope) })
        .collect();
    let last = ops.last().map_or(after, |op| op.seq);
    Ok(json(&PullResponse { more: last < account.head_seq, ops, head_seq: account.head_seq }))
}

/// How many of the ops with these `(seq, bytes)` fit one page, and the last seq among them: up to
/// `PULL_PAGE_MAX_BYTES`, and at least one op. Decided from the sizes before any envelope is
/// loaded (gate B L7).
pub fn page_cut(sizes: &[(u64, u64)]) -> (usize, Option<u64>) {
    let cap = u64::try_from(PULL_PAGE_MAX_BYTES).unwrap_or(u64::MAX);
    let mut bytes = 0u64;
    let mut count = 0usize;
    let mut last = None;
    for (seq, size) in sizes {
        bytes = bytes.saturating_add(*size);
        if bytes > cap && count > 0 {
            break;
        }
        count = count.saturating_add(1);
        last = Some(*seq);
    }
    (count, last)
}

fn stage(
    store: &mut impl AccountStore,
    env: &mut Env<'_>,
    account: &AccountRow,
    device: &DeviceRow,
    request: &StageSnapshotRequest,
) -> Stored<Outcome> {
    if request.key_epoch < account.key_epoch
        || request.key_epoch > account.key_epoch.saturating_add(MAX_RESET_EPOCH_JUMP)
    {
        return Ok(Err(WireError::KeyEpochStale { key_epoch: account.key_epoch }));
    }
    if request.total_bytes > env.limits.max_snapshot_bytes {
        return Ok(Err(WireError::TooLarge { limit: env.limits.max_snapshot_bytes }));
    }
    let max_chunk = u64::try_from(MAX_CHUNK_BYTES).unwrap_or(u64::MAX);
    let count = u64::from(request.chunk_count);
    if count == 0 || count.saturating_mul(max_chunk) < request.total_bytes || count > request.total_bytes {
        return Ok(Err(WireError::malformed("chunk_count")));
    }
    if request.base_seq > account.head_seq {
        return Ok(Err(WireError::SnapshotConflict {
            snapshot_id: account.snapshot_id,
            base_seq: account.snapshot_base_seq,
        }));
    }
    for staged in store.snapshots()? {
        if !staged.committed && staged.device_id == device.device_id {
            store.delete_snapshot(staged.snapshot_id)?;
        }
    }
    let snapshot_id = new_uuid(env);
    store.put_snapshot(&SnapshotRow {
        snapshot_id,
        device_id: device.device_id,
        key_epoch: request.key_epoch,
        base_seq: request.base_seq,
        chunk_count: request.chunk_count,
        total_bytes: request.total_bytes,
        created_at: env.now,
        committed: false,
    })?;
    Ok(json(&StageSnapshotResponse { snapshot_id }))
}

fn staged_by(store: &impl AccountStore, device: &DeviceRow, snapshot_id: Uuid) -> Stored<Option<SnapshotRow>> {
    Ok(store
        .snapshots()?
        .into_iter()
        .find(|row| row.snapshot_id == snapshot_id && !row.committed && row.device_id == device.device_id))
}

fn put_chunk(
    store: &mut impl AccountStore,
    device: &DeviceRow,
    snapshot_id: Uuid,
    index: u32,
    bytes: &[u8],
) -> Stored<Outcome> {
    let Some(staged) = staged_by(store, device, snapshot_id)? else {
        return Ok(Err(WireError::NotFound));
    };
    if index >= staged.chunk_count {
        return Ok(Err(WireError::malformed("index")));
    }
    if bytes.len() > MAX_CHUNK_BYTES {
        return Ok(Err(WireError::TooLarge { limit: u64::try_from(MAX_CHUNK_BYTES).unwrap_or(u64::MAX) }));
    }
    let others = store
        .chunk_sizes(snapshot_id)?
        .into_iter()
        .filter(|(stored, _)| *stored != index)
        .map(|(_, size)| size)
        .fold(0u64, u64::saturating_add);
    if others.saturating_add(len_u64(bytes)) > staged.total_bytes {
        return Ok(Err(WireError::TooLarge { limit: staged.total_bytes }));
    }
    store.put_chunk(snapshot_id, index, bytes)?;
    Ok(Ok(Answer::NoContent))
}

/// Every chunk is there and they add up to `total_bytes`.
fn complete(store: &impl AccountStore, staged: &SnapshotRow) -> Stored<bool> {
    let sizes = store.chunk_sizes(staged.snapshot_id)?;
    let total = sizes.iter().map(|(_, size)| *size).fold(0u64, u64::saturating_add);
    let count = u32::try_from(sizes.len()).unwrap_or(u32::MAX);
    Ok(count == staged.chunk_count && total == staged.total_bytes)
}

/// Makes `staged` the account's snapshot: deletes the previous one and the ops at or below its
/// `base_seq`, and raises each device's `compacted_device_seq` (§11, §15).
fn install_snapshot(store: &mut impl AccountStore, account: &mut AccountRow, staged: &SnapshotRow) -> Stored<()> {
    let (highest, _) = store.ops_through(staged.base_seq)?;
    for mut device in store.devices()? {
        if let Some((_, seq)) = highest.iter().find(|(id, _)| *id == device.device_id) {
            device.compacted_device_seq = device.compacted_device_seq.max(*seq);
            store.put_device(&device)?;
        }
    }
    store.delete_ops_through(staged.base_seq)?;
    if let Some(previous) = account.snapshot_id {
        store.delete_snapshot(previous)?;
    }
    store.put_snapshot(&SnapshotRow { committed: true, ..staged.clone() })?;
    account.snapshot_id = Some(staged.snapshot_id);
    account.snapshot_base_seq = staged.base_seq;
    store.put_account(account)
}

/// The quota at a commit counts the new snapshot in place of the old one and the compacted ops as
/// gone, so a snapshot that frees space always commits (§11).
fn commit_fits(store: &impl AccountStore, env: &Env<'_>, account: &AccountRow, staged: &SnapshotRow) -> Stored<bool> {
    let before = usage(store, account)?;
    let old = match account.snapshot_id {
        Some(id) => store.snapshots()?.into_iter().find(|row| row.snapshot_id == id).map_or(0, |row| row.total_bytes),
        None => 0,
    };
    let (_, compacted) = store.ops_through(staged.base_seq)?;
    let after = before.saturating_sub(old).saturating_sub(compacted).saturating_add(staged.total_bytes);
    Ok(after <= env.limits.account_quota_bytes || after <= before)
}

fn commit(
    store: &mut impl AccountStore,
    env: &mut Env<'_>,
    mut account: AccountRow,
    device: &DeviceRow,
    snapshot_id: Uuid,
    request: &CommitSnapshotRequest,
) -> Stored<Outcome> {
    let Some(staged) = staged_by(store, device, snapshot_id)? else {
        return Ok(Err(WireError::NotFound));
    };
    let current = account.snapshot_id.unwrap_or_else(Uuid::nil);
    let above = account.snapshot_id.is_none() || staged.base_seq > account.snapshot_base_seq;
    let fits_head = staged.base_seq <= account.head_seq;
    if request.prev_snapshot_id != current
        || !above
        || !fits_head
        || staged.key_epoch != account.key_epoch
        || !complete(store, &staged)?
    {
        return Ok(Err(WireError::SnapshotConflict {
            snapshot_id: account.snapshot_id,
            base_seq: account.snapshot_base_seq,
        }));
    }
    if !commit_fits(store, env, &account, &staged)? {
        return Ok(Err(WireError::QuotaExceeded { limit_bytes: env.limits.account_quota_bytes }));
    }
    install_snapshot(store, &mut account, &staged)?;
    Ok(json(&CommitSnapshotResponse { snapshot_id, base_seq: staged.base_seq }))
}

fn current(store: &impl AccountStore, account: &AccountRow) -> Stored<Outcome> {
    let Some(id) = account.snapshot_id else {
        return Ok(Err(WireError::NotFound));
    };
    let Some(row) = store.snapshots()?.into_iter().find(|row| row.snapshot_id == id) else {
        return Ok(Err(WireError::NotFound));
    };
    Ok(json(&CurrentSnapshotResponse {
        snapshot_id: row.snapshot_id,
        key_epoch: row.key_epoch,
        base_seq: row.base_seq,
        chunk_count: row.chunk_count,
        total_bytes: row.total_bytes,
    }))
}

fn set_passphrase(
    store: &mut impl AccountStore,
    env: &mut Env<'_>,
    mut account: AccountRow,
    device: &DeviceRow,
    request: &PassphraseRequest,
) -> Stored<Outcome> {
    refuse!(check_wrap(WrapKind::Passphrase, &request.wrap_p.0, &account.wrap_p, "wrap_p"));
    let Some(password_file) = opaque::password_file(&request.registration_upload.0) else {
        return Ok(Err(WireError::malformed("registration_upload")));
    };
    replace_password_file(store, &mut account, password_file, env.now)?;
    account.wrap_p = request.wrap_p.0.clone();
    store.put_account(&account)?;
    if request.sign_out_others {
        let devices = store.devices()?;
        revoke_all(store, &devices, Some(device.device_id), env.now)?;
    }
    Ok(Ok(Answer::NoContent))
}

fn rotate(
    store: &mut impl AccountStore,
    env: &mut Env<'_>,
    mut account: AccountRow,
    device: &DeviceRow,
    request: &RotateRequest,
) -> Stored<Outcome> {
    if request.expected_epoch != account.key_epoch {
        return Ok(Err(WireError::KeyEpochStale { key_epoch: account.key_epoch }));
    }
    let wanted = if request.reset {
        request.epoch_mark.max(account.key_epoch).checked_add(1)
    } else {
        account.key_epoch.checked_add(1)
    };
    // `stage` already refuses an epoch beyond the jump and a rotation needs a snapshot staged at
    // `new_epoch`, so this check cannot fail today; it stays so the rule holds here on its own
    // (gate B L2, mutant M11).
    let within_jump = request.new_epoch <= account.key_epoch.saturating_add(MAX_RESET_EPOCH_JUMP);
    if wanted != Some(request.new_epoch) || !within_jump {
        return Ok(Err(WireError::malformed("new_epoch")));
    }
    let password_file = if request.reset {
        let Some(upload) = &request.registration_upload else {
            return Ok(Err(WireError::malformed("registration_upload")));
        };
        let Some(file) = opaque::password_file(&upload.0) else {
            return Ok(Err(WireError::malformed("registration_upload")));
        };
        Some(file)
    } else {
        None
    };
    refuse!(check_wrap(WrapKind::Passphrase, &request.wrap_p.0, &account.wrap_p, "wrap_p"));
    refuse!(check_wrap(WrapKind::Recovery, &request.wrap_r.0, &account.wrap_r, "wrap_r"));
    refuse!(check_recovery_hash(&request.recovery_auth_hash.0));
    let Some(staged) = staged_by(store, device, request.snapshot_id)? else {
        return Ok(Err(WireError::NotFound));
    };
    if staged.key_epoch != request.new_epoch || staged.base_seq != account.head_seq || !complete(store, &staged)? {
        return Ok(Err(WireError::SnapshotConflict {
            snapshot_id: account.snapshot_id,
            base_seq: account.snapshot_base_seq,
        }));
    }
    if !commit_fits(store, env, &account, &staged)? {
        return Ok(Err(WireError::QuotaExceeded { limit_bytes: env.limits.account_quota_bytes }));
    }
    account.key_epoch = request.new_epoch;
    account.wrap_p = request.wrap_p.0.clone();
    account.wrap_r = request.wrap_r.0.clone();
    account.recovery_auth_hash = request.recovery_auth_hash.0.clone();
    account.wrap_r_created_by = device.device_id;
    if let Some(file) = password_file {
        replace_password_file(store, &mut account, file, env.now)?;
    }
    install_snapshot(store, &mut account, &staged)?;
    end_recovery_tokens(store)?;
    let devices = store.devices()?;
    revoke_all(store, &devices, Some(device.device_id), env.now)?;
    if let Some(caller) = store.devices()?.into_iter().find(|row| row.device_id == device.device_id) {
        store.put_device(&DeviceRow { reset_expires_at: None, ..caller })?;
    }
    Ok(json(&RotateResponse { key_epoch: account.key_epoch }))
}

/// `DELETE /account`: everything goes but the account id and the device rows (revoked, names
/// dropped), whose token hashes answer `410 AccountDeleted` for `DELETED_ACCOUNT_NOTICE_DAYS`.
fn delete_account(store: &mut impl AccountStore, env: &mut Env<'_>, account: AccountRow) -> Stored<Outcome> {
    let devices = store.devices()?;
    store.delete_everything()?;
    let now = env.now;
    store.put_account(&AccountRow {
        account_id: account.account_id,
        account_name: String::new(),
        ksf_version: 0,
        password_file: Vec::new(),
        key_epoch: account.key_epoch,
        head_seq: 0,
        wrap_p: Vec::new(),
        wrap_r: Vec::new(),
        wrap_r_created_by: Uuid::nil(),
        recovery_key_confirmed_version: 0,
        recovery_auth_hash: Vec::new(),
        snapshot_id: None,
        snapshot_base_seq: 0,
        created_at: account.created_at,
        deleted_at: Some(now),
        ops_day: 0,
        ops_today: 0,
        auth_failures: 0,
        auth_failures_since: 0,
        auth_blocked_until: 0,
        next_backup_at: u64::MAX,
        copies_deleted: false,
    })?;
    for device in devices {
        store.put_device(&DeviceRow {
            name: Vec::new(),
            revoked_at: Some(device.revoked_at.unwrap_or(now)),
            last_device_seq: 0,
            compacted_device_seq: 0,
            ..device
        })?;
    }
    Ok(Ok(Answer::NoContent))
}

#[cfg(test)]
mod tests {
    #![allow(clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

    use rand_core::OsRng;

    use super::*;
    use crate::constants::{MAX_ENVELOPE_BYTES, MS_PER_MINUTE};
    use crate::model::Bucket;
    use crate::storage::BucketStore;
    use crate::watched::Watched;

    const NOW: u64 = 1_800_000_000_000;
    const ACCOUNT: Uuid = Uuid::from_u128(0xacc0);
    const DEVICE: Uuid = Uuid::from_u128(0xde71);
    const TOKEN: [u8; TOKEN_BYTES] = [7; TOKEN_BYTES];

    fn account_row(head_seq: u64) -> AccountRow {
        AccountRow {
            account_id: ACCOUNT,
            account_name: "juan".into(),
            ksf_version: KSF_VERSION,
            password_file: Vec::new(),
            key_epoch: FIRST_EPOCH,
            head_seq,
            wrap_p: Vec::new(),
            wrap_r: Vec::new(),
            wrap_r_created_by: DEVICE,
            recovery_key_confirmed_version: 0,
            recovery_auth_hash: vec![0; RECOVERY_AUTH_HASH_BYTES],
            snapshot_id: None,
            snapshot_base_seq: 0,
            created_at: NOW,
            deleted_at: None,
            ops_day: NOW / MS_PER_DAY,
            ops_today: 0,
            auth_failures: 0,
            auth_failures_since: NOW,
            auth_blocked_until: 0,
            next_backup_at: NOW,
            copies_deleted: false,
        }
    }

    fn device_row() -> DeviceRow {
        DeviceRow {
            device_id: DEVICE,
            token_hash: token_hash(&TOKEN),
            name: Vec::new(),
            created_at: NOW,
            last_seen_at: None,
            revoked_at: None,
            reset_expires_at: None,
            last_device_seq: 0,
            compacted_device_seq: 0,
        }
    }

    fn with_large_ops(count: u64) -> Watched {
        let mut store = Watched::default();
        store.put_account(&account_row(count)).unwrap();
        store.put_device(&device_row()).unwrap();
        for seq in 1..=count {
            let op = StoredOp {
                seq,
                op_id: Uuid::from_u128(u128::from(seq)),
                device_id: DEVICE,
                device_seq: seq,
                envelope: vec![0; MAX_ENVELOPE_BYTES],
            };
            store.insert_op(&op).unwrap();
        }
        store.take_writes();
        store.take_loaded();
        store
    }

    #[test]
    fn a_pull_loads_no_more_envelope_bytes_than_its_page_holds() {
        let store = with_large_ops(100);
        let account = store.account().unwrap().unwrap();
        pull(&store, &account, 0, 1_000).unwrap().unwrap();
        let loaded = store.take_loaded();
        assert!(loaded <= PULL_PAGE_MAX_BYTES + MAX_ENVELOPE_BYTES, "{loaded} envelope bytes loaded for one page");
    }

    #[test]
    fn the_daily_copy_plans_its_parts_without_loading_envelopes_and_loads_one_part_at_a_time() {
        let mut store = with_large_ops(100);
        let Answer::Backup { manifest: Some(manifest) } = backup::alarm(&mut store, NOW, ACCOUNT).unwrap().unwrap()
        else {
            panic!("a copy is due");
        };
        assert_eq!(store.take_loaded(), 0, "the manifest needs the sizes only");
        backup::part(&store, &manifest, 1).unwrap().unwrap();
        let loaded = store.take_loaded();
        assert!(loaded <= PULL_PAGE_MAX_BYTES + MAX_ENVELOPE_BYTES, "{loaded} envelope bytes loaded for one part");
    }

    fn login_row(created_at: u64) -> LoginRow {
        LoginRow {
            nonce: vec![9; LOGIN_ID_NONCE_BYTES],
            state: Vec::new(),
            purpose: LoginPurpose::SignIn,
            prior_token: false,
            created_at,
        }
    }

    #[test]
    fn expired_login_states_are_deleted_at_reauth_ttl() {
        let mut store = with_large_ops(0);
        store.put_login(&login_row(NOW)).unwrap();
        expire(&mut store, NOW + REAUTH_TTL_MS - 1).unwrap();
        assert!(store.login(&[9; LOGIN_ID_NONCE_BYTES]).unwrap().is_some(), "still fresh");
        expire(&mut store, NOW + REAUTH_TTL_MS).unwrap();
        assert!(store.login(&[9; LOGIN_ID_NONCE_BYTES]).unwrap().is_none(), "REAUTH_TTL old");
    }

    const PASSWORD: &[u8] = b"lighthouse keepers count waves at dusk";

    /// An account with a real OPAQUE record for [`PASSWORD`] (identity key stretching).
    fn with_record(setup: &OpaqueSetup) -> Watched {
        use opaque_ke::ksf::Identity;
        let mut store = with_large_ops(0);
        let (state, request) = sync::opaque::registration_start_with::<Identity, _>(&mut OsRng, PASSWORD).unwrap();
        let response = setup.registration_response("juan", &request).unwrap();
        let key = sync::opaque::ServerKey(setup.public_key());
        let registered =
            sync::opaque::registration_finish_with::<Identity, _>(&mut OsRng, state, PASSWORD, &response, &key, None)
                .unwrap();
        let account =
            AccountRow { password_file: opaque::password_file(&registered.upload).unwrap(), ..account_row(0) };
        store.put_account(&account).unwrap();
        store
    }

    #[test]
    fn a_login_state_reauth_ttl_old_cannot_finish_even_before_it_is_deleted() {
        use opaque_ke::ksf::Identity;
        let setup = OpaqueSetup::generate(&mut OsRng);
        let key = sync::opaque::ServerKey(setup.public_key());
        let mut rng = OsRng;
        for (age, finishes) in [(REAUTH_TTL_MS - 1, true), (REAUTH_TTL_MS, false)] {
            for reauth in [false, true] {
                let mut store = with_record(&setup);
                let (state, request) = sync::opaque::login_start_with::<Identity, _>(&mut OsRng, PASSWORD).unwrap();
                let mut env = Env { now: NOW, setup: &setup, limits: Limits::default(), rng: &mut rng };
                let account = store.account().unwrap().unwrap();
                let device = device_row();
                let started = if reauth {
                    let request = ReauthStartRequest { credential_request: Bytes(request) };
                    reauth_start(&mut store, &mut env, &account, &device, &request).unwrap()
                } else {
                    login_start(&mut store, &mut env, ACCOUNT, "juan", &request, LoginIntent::SignIn, false).unwrap()
                };
                let Ok(Answer::Json { body }) = started else { panic!("{started:?}") };
                let started: LoginStartResponse = serde_json::from_slice(&body.0).unwrap();
                let done = sync::opaque::login_finish_with::<Identity, _>(
                    &mut OsRng,
                    state,
                    PASSWORD,
                    &started.credential_response.0,
                    &key,
                    sync::opaque::OPAQUE_CONTEXT,
                    None,
                )
                .unwrap();
                let opened = setup.open_login_id(&started.login_id.0).unwrap();
                env.now = NOW + age;
                let finished = if reauth {
                    let request = ReauthFinishRequest {
                        login_id: started.login_id,
                        credential_finalization: Bytes(done.finalization),
                    };
                    reauth_finish(&mut store, &mut env, account, &device, &request).unwrap().map(|_| ())
                } else {
                    let request = LoginFinishRequest {
                        login_id: started.login_id,
                        credential_finalization: Bytes(done.finalization),
                        device: DeviceInfo { device_id: Uuid::from_u128(0xd2), name: Bytes(Vec::new()) },
                    };
                    login_finish(&mut store, &mut env, &opened.nonce, &request).unwrap().map(|_| ())
                };
                assert_eq!(finished.is_ok(), finishes, "reauth {reauth}, {age} ms old: {finished:?}");
            }
        }
    }

    #[test]
    fn a_head_poll_writes_nothing_once_its_device_was_seen() {
        let mut store = with_large_ops(0);
        store
            .put_login(&LoginRow {
                nonce: vec![1; LOGIN_ID_NONCE_BYTES],
                state: Vec::new(),
                purpose: LoginPurpose::SignIn,
                prior_token: false,
                created_at: NOW,
            })
            .unwrap();
        store.put_bucket(&Bucket { key: "reauth:x".into(), window_start: NOW, count: 1 }).unwrap();
        store.take_writes();
        let setup = OpaqueSetup::generate(&mut OsRng);
        let mut rng = OsRng;
        let mut poll = |store: &mut Watched, now: u64| {
            let mut env = Env { now, setup: &setup, limits: Limits::default(), rng: &mut rng };
            let credentials = Credentials { device_token: Some(Bytes(TOKEN.to_vec())), reauth_token: None };
            let call = AccountCall::Authed { credentials, call: AuthedCall::Head };
            handle(store, &mut env, ACCOUNT, call).unwrap().unwrap();
            store.take_writes()
        };
        assert_eq!(poll(&mut store, NOW), 1, "the first use records last_seen_at (DEVICE_ACTIVATION_TTL)");
        assert_eq!(poll(&mut store, NOW), 0, "a poll right after");
        assert_eq!(poll(&mut store, NOW + MS_PER_MINUTE), 0, "a poll a minute later");
    }
}
