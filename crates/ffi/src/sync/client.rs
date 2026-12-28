//! The sync facade (ADR 0029, `docs/sync-protocol.md` §8–§15): one object that runs every account
//! flow and every sync run over the sans-IO transport. Rust builds each request and reads each
//! answer; Kotlin's [`HttpSender`] only carries the bytes, and its [`KeystoreSealer`] seals the
//! identity and marks files. Flows run one at a time; the store's connection is locked only for
//! each database step, so local edits go on during a download (§14.3).

use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, MutexGuard};

use chrono::{DateTime, Utc};
use rusqlite::Connection;
use serde::de::DeserializeOwned;
use store::error::{ErrorCode, StoreError};
use store::sync::account::{self, Account};
use store::sync::apply::{apply_sealed_page, PullContext, SealedOp, SealedPage};
use store::sync::identity::{check_on_open, Identity, IdentityStatus};
use store::sync::identity_file::{commit_flow, write_atomic, IdentityStore};
use store::sync::outbox::{self, Ack};
use store::sync::rejoin::{self, RejoinReport};
use store::sync::{rotation, snapshot as local_snapshot};
use sync::constants::{
    APPEND_RETRY_MAX, MAX_BATCH_BYTES, MAX_BATCH_OPS, MAX_CLOCK_DRIFT_MS, PULL_PAGE_MAX, SNAPSHOT_EVERY_OPS,
    SYNC_BACKOFF_MAX_MS,
};
use sync::crypto::{random_bytes, random_uuid, SecretKey};
use sync::envelope::AeadSealer;
use sync::flows::{
    self, recovery_key_action, Authenticated, LoginAnswer, RecoveryKeyAction, RegistrationAnswer, Unwrapped, WrapBase,
    WrapState, FIRST_EPOCH, FIRST_WRAP_VERSION,
};
use sync::identity::{DeviceToken, IdentityFile, DEVICE_TOKEN_BYTES};
use sync::invite::InviteCode;
use sync::keys::{read_wrap_version, seal_wrap, EpochKeys, WrapKind, WrapVersion};
use sync::marks::Marks;
use sync::opaque::{ServerKey, SERVER_KEY_BYTES};
use sync::recovery::RecoveryKey;
use sync::snapshot::Snapshot;
use sync::snapshot_crypto::{seal_snapshot, SnapshotPlace};
use sync::transport::{self, Auth, HttpRequest, HttpResponse, SnapshotDownload, TransportError};
use sync::wire::{
    AppendRequest, AppendResponse, Bytes, CommitSnapshotRequest, CommitSnapshotResponse, DeviceInfo, DevicesResponse,
    HeadResponse, LoginFinishRequest, LoginFinishResponse, LoginIntent, LoginStartRequest, LoginStartResponse,
    PassphraseRequest, PassphraseStartRequest, PullResponse, ReauthFinishRequest, ReauthFinishResponse,
    ReauthStartRequest, RecoveryFinishRequest, RecoveryFinishResponse, RecoveryIntent, RecoveryKeyConfirmRequest,
    RecoveryKeyRequest, RecoveryKeyState, RecoveryStartRequest, RecoveryStartResponse, RegisterFinishRequest,
    RegisterFinishResponse, RegisterStartRequest, RegistrationStartResponse, RotateRequest, RotateResponse,
    StageSnapshotRequest, StageSnapshotResponse, WireError,
};
use sync::Uuid;
use zone::DeviceZone;

use crate::error::FfiError;
use crate::store_object::Store;
use crate::sync::fail::Fail;
use crate::sync::http::{delivery_failure, incoming, outgoing, HttpSender};
use crate::sync::keystore::{ForeignSealer, KeystoreSealer};
use crate::sync::policy::{secret_text, strength_out};
use crate::sync::records::{
    AutomaticBackupKind, AutomaticBackupOut, DeviceOut, OversizedValueOut, RecoveryKeyNoticeOut, SignInConfirmations,
    SignInOut, SignedUpOut, SyncConfig, SyncRunOut, SyncStateOut, SyncStatusOut,
};

/// The plain file (not secret) that remembers the account name for the flows that need it.
const ACCOUNT_NAME_FILE: &str = "sync-account-name";
/// Automatic backup names (§14.3): `<prefix><date>[-n].db`.
const JOIN_BACKUP_PREFIX: &str = "akon-money-before-sign-in-";
const REJOIN_BACKUP_PREFIX: &str = "akon-money-before-re-join-";
const BACKUP_EXTENSION: &str = ".db";
const BACKUP_DATE_FORMAT: &str = "%Y-%m-%d";
/// The first wait of an append the head moved under, doubled per retry up to `SYNC_BACKOFF_MAX_MS`.
const APPEND_BACKOFF_BASE_MS: u64 = 250;
/// How often a pull may load the current snapshot after `410 CursorCompacted` in one run.
const SNAPSHOT_LOADS_PER_RUN: u32 = 2;
/// How many identity checks a flow makes while finishing an interrupted sign-in first.
const RESUME_ATTEMPTS: u32 = 2;
/// The plain file (not secret) that remembers why background sync stopped until the next sign-in.
const STOPPED_FILE: &str = "sync-stopped";
/// The plain file (not secret) listing the ids of this device's staged first snapshots.
const FIRST_SNAPSHOTS_FILE: &str = "sync-first-snapshots";
/// The kept sign-up backup written before a setting is removed for a sign-up (§8, never pruned).
const SIGN_UP_BACKUP_PREFIX: &str = "akon-money-before-sign-up-";
/// One stop a new sign-in lifts: the tag the stop file holds and its code.
type Stopping = (&'static str, fn() -> ErrorCode);
/// The stops a new sign-in lifts.
const STOPPING_CODES: [Stopping; 4] = [
    ("device-revoked", || ErrorCode::SyncDeviceRevoked),
    ("account-deleted", || ErrorCode::SyncAccountDeleted),
    ("key-epoch-changed", || ErrorCode::SyncKeyEpochChanged),
    ("sign-in-replaces-data", || ErrorCode::SyncSignInReplacesData),
];
/// How often a privileged change is tried when another device replaced the wrap meanwhile.
const WRAP_ATTEMPTS: u32 = 2;

#[allow(clippy::disallowed_methods)]
fn now() -> DateTime<Utc> {
    Utc::now()
}

fn now_ms() -> u64 {
    u64::try_from(now().timestamp_millis()).unwrap_or_default()
}

/// A recovery key shown to the user and not yet confirmed (§14.1); kept only in memory.
struct Shown {
    key: RecoveryKey,
    wrap_r_version: u32,
}

#[derive(Default)]
struct Session {
    shown: Option<Shown>,
    notice: Option<RecoveryKeyNoticeOut>,
}

/// The signed-in identity a sync run uses.
struct Live {
    account: Account,
    file: IdentityFile,
    keys: EpochKeys,
    marks: Marks,
}

impl Live {
    fn auth(&self) -> Auth<'_> {
        Auth::Device { account_id: self.file.account_id, device_token: self.file.device_token.expose() }
    }
}

/// A login's result: the server's answer, the OPAQUE login and the new device's id.
struct LoggedIn {
    finished: LoginFinishResponse,
    authenticated: Authenticated,
    device_id: Uuid,
}

/// What the end of a sign-in or a recovery needs.
struct NewIdentity {
    file: IdentityFile,
    marks: Marks,
    recovery_key: Option<RecoveryKeyState>,
}

/// The parts of a server reset that come before its rotation (§14.5).
struct ResetRotation {
    plan: flows::ResetPlan,
    new: flows::NewPassphrase,
    answer: RegistrationStartResponse,
    device_id: Uuid,
    token: DeviceToken,
    reauth: Vec<u8>,
    expected_epoch: u32,
    wrap_r_version: u32,
    marks: Marks,
}

#[derive(uniffi::Object)]
pub struct SyncClient {
    store: Arc<Store>,
    sealer: ForeignSealer,
    sender: Arc<dyn HttpSender>,
    server_key: ServerKey,
    identity_dir: PathBuf,
    backup_dir: PathBuf,
    zone_id: Mutex<String>,
    session: Mutex<Session>,
}

fn token_of(bytes: &[u8]) -> Result<DeviceToken, Fail> {
    let array: [u8; DEVICE_TOKEN_BYTES] = bytes.try_into().map_err(|_| Fail::Code(ErrorCode::SyncServerFailed))?;
    Ok(DeviceToken::from_bytes(array))
}

fn unnamed_device(device_id: Uuid) -> DeviceInfo {
    DeviceInfo { device_id, name: Bytes(Vec::new()) }
}

fn place_of(account_id: Uuid, current: &sync::wire::CurrentSnapshotResponse) -> SnapshotPlace {
    SnapshotPlace {
        account_id,
        snapshot_id: current.snapshot_id,
        key_epoch: current.key_epoch,
        base_seq: current.base_seq,
    }
}

fn sealed_ops(page: &PullResponse) -> Vec<SealedOp> {
    page.ops.iter().map(|op| SealedOp { seq: op.seq, envelope: op.envelope.0.clone() }).collect()
}

fn count(value: usize) -> u64 {
    u64::try_from(value).unwrap_or(u64::MAX)
}

/// The marks this device holds for its account: the marks file raised to the database copies.
fn marks_for(file_marks: Marks, account: &Account) -> Marks {
    let mut marks = file_marks;
    marks.raise_epoch(account.key_epoch);
    marks.raise_head(account.key_epoch, account.pulled_seq);
    marks.raise_snapshot(account.key_epoch, account.snapshot_base_seq);
    marks
}

fn notice_of(action: RecoveryKeyAction) -> RecoveryKeyNoticeOut {
    match action {
        RecoveryKeyAction::Nothing => RecoveryKeyNoticeOut::None,
        RecoveryKeyAction::ReplaceUnconfirmed => RecoveryKeyNoticeOut::ReplaceUnconfirmed,
        RecoveryKeyAction::NoticeOnly => RecoveryKeyNoticeOut::NeverConfirmed,
    }
}

/// §14.5: a rotation or a reset trusts this device's clock, so it runs only when the clock is
/// within `MAX_CLOCK_DRIFT_MS` of the server's (a hint, not authenticated).
fn check_clock(server_time_ms: u64) -> Result<(), Fail> {
    let local = now_ms();
    if local.abs_diff(server_time_ms) > MAX_CLOCK_DRIFT_MS {
        return Err(Fail::Code(ErrorCode::SyncDeviceClockWrong));
    }
    Ok(())
}

/// The batch to append: at most `MAX_BATCH_OPS` envelopes and `MAX_BATCH_BYTES`, never empty while
/// any envelope waits (one op always fits, §8).
fn batch(envelopes: Vec<Vec<u8>>) -> Vec<Vec<u8>> {
    let mut total = 0usize;
    let mut taken = Vec::new();
    for envelope in envelopes {
        let next = total.saturating_add(envelope.len());
        if !taken.is_empty() && next > MAX_BATCH_BYTES {
            break;
        }
        total = next;
        taken.push(envelope);
    }
    taken
}

fn backoff(retry: u32) {
    let exponent = retry.min(u32::BITS.saturating_sub(1));
    let ceiling = APPEND_BACKOFF_BASE_MS.saturating_mul(1u64 << exponent.min(16)).min(SYNC_BACKOFF_MAX_MS);
    let jitter = random_bytes::<8>().map(u64::from_le_bytes).unwrap_or_default();
    let wait = jitter.checked_rem(ceiling.saturating_add(1)).unwrap_or(ceiling);
    std::thread::sleep(std::time::Duration::from_millis(wait));
}

impl SyncClient {
    fn files(&self) -> IdentityStore<'_> {
        IdentityStore::new(&self.identity_dir, &self.sealer)
    }

    fn conn(&self) -> Result<MutexGuard<'_, Connection>, Fail> {
        Ok(self.store.conn()?)
    }

    fn session(&self) -> Result<MutexGuard<'_, Session>, Fail> {
        self.session.lock().map_err(|_| Fail::Code(ErrorCode::ConnectionUnavailable))
    }

    fn zone(&self) -> Result<DeviceZone, Fail> {
        let id = self.zone_id.lock().map_err(|_| Fail::Code(ErrorCode::ConnectionUnavailable))?.clone();
        DeviceZone::parse(&id).ok_or(Fail::Code(ErrorCode::ZoneUnknown { zone_id: id }))
    }

    fn send(&self, request: &HttpRequest) -> Result<HttpResponse, Fail> {
        self.sender.send(outgoing(request)).map(incoming).map_err(|failure| delivery_failure(&failure))
    }

    fn call<T: DeserializeOwned>(&self, request: Result<HttpRequest, TransportError>) -> Result<T, Fail> {
        let response = self.send(&request?)?;
        Ok(transport::parse_json(&response)?)
    }

    fn call_empty(&self, request: Result<HttpRequest, TransportError>) -> Result<(), Fail> {
        let response = self.send(&request?)?;
        Ok(transport::parse_empty(&response)?)
    }

    fn account_name_path(&self) -> PathBuf {
        self.identity_dir.join(ACCOUNT_NAME_FILE)
    }

    fn account_name(&self) -> Option<String> {
        std::fs::read_to_string(self.account_name_path()).ok().filter(|name| !name.is_empty())
    }

    fn save_account_name(&self, name: &str) -> Result<(), Fail> {
        Ok(write_atomic(&self.account_name_path(), name.as_bytes())?)
    }

    fn file_marks(&self, account_id: Uuid) -> Marks {
        self.files().read_marks().file().marks(account_id)
    }

    fn raise_marks(&self, account_id: Uuid, marks: &Marks) -> Result<Marks, Fail> {
        Ok(self.files().raise_marks(account_id, marks)?)
    }

    /// The identity check on open (§8) and the identity file it read.
    fn check(&self) -> Result<(IdentityStatus, Option<IdentityFile>), Fail> {
        let (identity, file) = self.files().read();
        let status = {
            let mut conn = self.conn()?;
            check_on_open(&mut conn, &identity)?
        };
        Ok((status, file))
    }

    fn not_signed_in(status: IdentityStatus) -> Fail {
        match status {
            IdentityStatus::SignedOut => Fail::Code(ErrorCode::SyncNotSignedIn),
            _ => Fail::Code(ErrorCode::SyncIdentityUnknown),
        }
    }

    /// The signed-in identity, finishing an interrupted sign-in first. The identity file's epoch
    /// must be the database's: a device never seals ops under another epoch's key.
    fn live(&self) -> Result<Live, Fail> {
        for _ in 0..RESUME_ATTEMPTS {
            let (status, file) = self.check()?;
            match (status, file) {
                (IdentityStatus::Match, Some(file)) => {
                    let account = account::load(&*self.conn()?)?.ok_or(Fail::Code(ErrorCode::SyncNotSignedIn))?;
                    if file.key_epoch != account.key_epoch {
                        return Err(Fail::Code(ErrorCode::SyncKeyEpochChanged));
                    }
                    let keys = EpochKeys::derive(file.key_epoch, &file.data_key)?;
                    let marks = marks_for(self.file_marks(file.account_id), &account);
                    return Ok(Live { account, file, keys, marks });
                }
                (IdentityStatus::Resume { file_written: true }, Some(file)) => self.resume(file)?,
                (status, _) => return Err(Self::not_signed_in(status)),
            }
        }
        Err(Fail::Code(ErrorCode::SyncIdentityUnknown))
    }

    /// The account and identity file without the epoch check, for a server reset, which repairs a
    /// mismatch between them.
    fn live_for_reset(&self) -> Result<(Account, IdentityFile), Fail> {
        let (status, file) = self.check()?;
        match (status, file) {
            (IdentityStatus::Match, Some(file)) => {
                let account = account::load(&*self.conn()?)?.ok_or(Fail::Code(ErrorCode::SyncNotSignedIn))?;
                Ok((account, file))
            }
            (status, _) => Err(Self::not_signed_in(status)),
        }
    }

    /// §8 resume: the identity file names the pending identity, so step 3 runs (the stage fetched
    /// again with the new token). A token the server no longer knows ends the attempt without
    /// touching the live tables: the pending row, the stage and the new identity file go, and the
    /// user signs in again (the identity is then unknown, never a mismatch).
    fn resume(&self, file: IdentityFile) -> Result<(), Fail> {
        let account = account::load(&*self.conn()?)?;
        let marks = self.file_marks(file.account_id);
        let result = match account {
            Some(account) => self.stage_and_complete(&file, marks_for(marks, &account)).map(|_| ()),
            None => self.join_download(&file, marks, None).map(|_| ()),
        };
        match result {
            Err(Fail::Wire(WireError::Unauthenticated | WireError::DeviceRevoked | WireError::NotFound)) => {
                {
                    let mut conn = self.conn()?;
                    check_on_open(&mut conn, &Identity::Missing)?;
                }
                self.files().delete()?;
                Err(Fail::Code(ErrorCode::SyncIdentityUnknown))
            }
            other => other,
        }
    }

    fn download_snapshot(&self, auth: Auth<'_>, account_id: Uuid) -> Result<(SnapshotPlace, Vec<Vec<u8>>), Fail> {
        let mut download = SnapshotDownload::new();
        loop {
            let response = self.send(&download.request(auth))?;
            if let Some(done) = download.answer(&response)? {
                return Ok((place_of(account_id, &done.current), done.chunks));
            }
        }
    }

    fn context<'zone>(&self, zone: &'zone DeviceZone, at_head: bool) -> PullContext<'zone> {
        PullContext { zone, revoked: Vec::new(), at_head }
    }

    /// Pulls to the head (§9), one transaction per page; `410` loads the current snapshot.
    fn pull_all(&self, live: &mut Live, run: &mut SyncRunOut) -> Result<(), Fail> {
        let zone = self.zone()?;
        let mut loads = 0u32;
        loop {
            let after = account::load(&*self.conn()?)?.ok_or(Fail::Code(ErrorCode::SyncNotSignedIn))?.pulled_seq;
            let response = self.send(&transport::pull(live.auth(), after, PULL_PAGE_MAX))?;
            let page: PullResponse = match transport::parse_json(&response) {
                Ok(page) => page,
                Err(TransportError::Server(WireError::CursorCompacted { .. })) if loads < SNAPSHOT_LOADS_PER_RUN => {
                    loads = loads.saturating_add(1);
                    let (place, chunks) = self.download_snapshot(live.auth(), live.file.account_id)?;
                    let context = self.context(&zone, false);
                    let (report, marks) = {
                        let mut conn = self.conn()?;
                        local_snapshot::load_sealed(
                            &mut conn,
                            &chunks,
                            &place,
                            &live.keys,
                            &live.marks,
                            &context,
                            now(),
                        )?
                    };
                    live.marks = self.raise_marks(live.file.account_id, &marks)?;
                    run.pulled = run.pulled.saturating_add(count(report.applied));
                    continue;
                }
                Err(error) => return Err(error.into()),
            };
            let ops = sealed_ops(&page);
            let sealed = SealedPage { ops: &ops, head_seq: page.head_seq };
            let context = self.context(&zone, !page.more);
            let sealer = AeadSealer::new(live.keys.clone());
            let (report, marks) = {
                let mut conn = self.conn()?;
                apply_sealed_page(&mut conn, &sealed, &sealer, &live.marks, &context, now())?
            };
            live.marks = self.raise_marks(live.file.account_id, &marks)?;
            run.pulled = run.pulled.saturating_add(count(report.applied));
            run.skipped.extend(report.skipped.into_iter().map(store::error::sync_code));
            let moved = account::load(&*self.conn()?)?.is_some_and(|account| account.pulled_seq > after);
            if !page.more {
                return Ok(());
            }
            if !moved {
                return Err(Fail::Code(ErrorCode::SyncServerFailed));
            }
        }
    }

    /// Pushes the outbox (§9): batches in `device_seq` order; a moved head means pull and retry, at
    /// most `APPEND_RETRY_MAX` times with backoff and jitter.
    fn push_all(&self, live: &mut Live, run: &mut SyncRunOut) -> Result<(), Fail> {
        let mut retries = 0u32;
        let mut compacted_for_quota = false;
        loop {
            let sealer = AeadSealer::new(live.keys.clone());
            let (envelopes, base_seq) = {
                let conn = self.conn()?;
                let envelopes = batch(outbox::sealed_pending(&conn, MAX_BATCH_OPS, &sealer)?);
                let base = account::load(&conn)?.ok_or(Fail::Code(ErrorCode::SyncNotSignedIn))?.pulled_seq;
                (envelopes, base)
            };
            if envelopes.is_empty() {
                return Ok(());
            }
            let body = AppendRequest { base_seq, envelopes: envelopes.into_iter().map(Bytes).collect() };
            match self.call::<AppendResponse>(transport::append(live.auth(), &body)) {
                Ok(answer) => {
                    let acks: Vec<Ack> = answer
                        .accepted
                        .iter()
                        .map(|accepted| Ack { op_id: accepted.op_id, seq: accepted.seq })
                        .collect();
                    let mut conn = self.conn()?;
                    outbox::acknowledge(&mut conn, &acks)?;
                    run.pushed = run.pushed.saturating_add(count(acks.len()));
                }
                Err(Fail::Wire(WireError::HeadMoved { .. })) if retries < APPEND_RETRY_MAX => {
                    retries = retries.saturating_add(1);
                    backoff(retries);
                    self.pull_all(live, run)?;
                }
                Err(Fail::Wire(quota @ WireError::QuotaExceeded { .. })) if !compacted_for_quota => {
                    compacted_for_quota = true;
                    match self.compact(live) {
                        Ok(()) => run.snapshot_written = true,
                        Err(Fail::Wire(WireError::SnapshotConflict { .. })) => return Err(Fail::Wire(quota)),
                        Err(error) => return Err(error),
                    }
                }
                Err(error) => return Err(error),
            }
        }
    }

    /// Seals `snapshot` and stages it at its epoch and base (§11); returns the staged id.
    fn stage(&self, auth: Auth<'_>, account_id: Uuid, snapshot: &Snapshot, keys: &EpochKeys) -> Result<Uuid, Fail> {
        let mut place = SnapshotPlace {
            account_id,
            snapshot_id: Uuid::nil(),
            key_epoch: snapshot.key_epoch,
            base_seq: snapshot.base_seq,
        };
        let sizes: Vec<u64> = seal_snapshot(keys, &place, snapshot)?.iter().map(|chunk| count(chunk.len())).collect();
        let body = StageSnapshotRequest {
            key_epoch: snapshot.key_epoch,
            base_seq: snapshot.base_seq,
            chunk_count: u32::try_from(sizes.len())
                .map_err(|_| Fail::Code(ErrorCode::SyncValueTooLarge { kind: sync::kind::EntityKind::Setting }))?,
            total_bytes: sizes.iter().fold(0u64, |total, size| total.saturating_add(*size)),
        };
        let staged: StageSnapshotResponse = self.call(transport::stage_snapshot(auth, &body))?;
        place.snapshot_id = staged.snapshot_id;
        for (index, chunk) in (0u32..).zip(seal_snapshot(keys, &place, snapshot)?) {
            self.call_empty(Ok(transport::put_chunk(auth, staged.snapshot_id, index, &chunk)))?;
        }
        Ok(staged.snapshot_id)
    }

    /// Writes a snapshot of the register and commits it (§11).
    fn compact(&self, live: &Live) -> Result<(), Fail> {
        let (snapshot, previous) = {
            let conn = self.conn()?;
            let snapshot = local_snapshot::build(&conn, false)?;
            let previous = account::load(&conn)?
                .and_then(|account| account.snapshot_id)
                .and_then(|text| Uuid::try_parse(&text).ok())
                .unwrap_or_else(Uuid::nil);
            (snapshot, previous)
        };
        let id = self.stage(live.auth(), live.file.account_id, &snapshot, &live.keys)?;
        let body = CommitSnapshotRequest { prev_snapshot_id: previous };
        let _: CommitSnapshotResponse = self.call(transport::commit_snapshot(live.auth(), id, &body))?;
        let mut conn = self.conn()?;
        local_snapshot::committed(&mut conn, &id.to_string(), &snapshot)?;
        Ok(())
    }

    /// The first snapshot of a sign-up (§14.2). Losing its compare-and-set means another device
    /// completed the account first: this device must join it, which replaces its data, so nothing
    /// happens until the user confirms a sign-in (`SyncSignInReplacesData`).
    ///
    /// Every staged first-snapshot id is remembered before its commit, so a commit that went
    /// through while its answer was lost is recognized later: a conflict naming one of them is this
    /// device's own snapshot and is adopted as committed (gate B round 2, N-M1). Only a snapshot
    /// from another device is a real conflict.
    fn first_snapshot(&self, live: &Live) -> Result<(), Fail> {
        let snapshot = local_snapshot::build(&*self.conn()?, false)?;
        let id = self.stage(live.auth(), live.file.account_id, &snapshot, &live.keys)?;
        self.remember_first_snapshot(id)?;
        let body = CommitSnapshotRequest { prev_snapshot_id: Uuid::nil() };
        match self.call::<CommitSnapshotResponse>(transport::commit_snapshot(live.auth(), id, &body)) {
            Ok(_) => {
                local_snapshot::committed(&mut *self.conn()?, &id.to_string(), &snapshot)?;
                self.forget_first_snapshots()
            }
            Err(Fail::Wire(WireError::SnapshotConflict { snapshot_id: Some(current), base_seq }))
                if self.first_snapshots().contains(&current) =>
            {
                local_snapshot::adopt_committed(&mut *self.conn()?, &current.to_string(), base_seq)?;
                self.forget_first_snapshots()
            }
            Err(Fail::Wire(WireError::SnapshotConflict { .. })) => Err(Fail::Code(ErrorCode::SyncSignInReplacesData)),
            Err(error) => Err(error),
        }
    }

    fn first_snapshots_path(&self) -> PathBuf {
        self.identity_dir.join(FIRST_SNAPSHOTS_FILE)
    }

    /// The ids of this device's staged first snapshots (not secret).
    fn first_snapshots(&self) -> Vec<Uuid> {
        std::fs::read_to_string(self.first_snapshots_path())
            .unwrap_or_default()
            .lines()
            .filter_map(|line| Uuid::try_parse(line.trim()).ok())
            .collect()
    }

    fn remember_first_snapshot(&self, id: Uuid) -> Result<(), Fail> {
        let mut ids = self.first_snapshots();
        ids.push(id);
        let text: String = ids.iter().map(|id| format!("{id}\n")).collect();
        Ok(write_atomic(&self.first_snapshots_path(), text.as_bytes())?)
    }

    fn forget_first_snapshots(&self) -> Result<(), Fail> {
        match std::fs::remove_file(self.first_snapshots_path()) {
            Err(error) if error.kind() != std::io::ErrorKind::NotFound => Err(StoreError::Io(error).into()),
            _ => Ok(()),
        }
    }

    fn stopped_path(&self) -> PathBuf {
        self.identity_dir.join(STOPPED_FILE)
    }

    /// The code that stopped background sync until the user signs in again, if any.
    fn stopped(&self) -> Option<ErrorCode> {
        let text = std::fs::read_to_string(self.stopped_path()).ok()?;
        STOPPING_CODES.iter().find(|(tag, _)| *tag == text.trim()).map(|(_, code)| code())
    }

    /// Remembers a stop that only a new sign-in can lift (§16: a revoked device, a deleted account,
    /// a key epoch this device has no key for, a lost first-snapshot race), so no further request
    /// goes out with the old token.
    fn mark_stopped_on(&self, code: &ErrorCode) -> Result<(), Fail> {
        if let Some((tag, _)) = STOPPING_CODES.iter().find(|(_, stopping)| stopping() == *code) {
            write_atomic(&self.stopped_path(), tag.as_bytes())?;
        }
        Ok(())
    }

    fn clear_stopped(&self) -> Result<(), Fail> {
        self.forget_first_snapshots()?;
        match std::fs::remove_file(self.stopped_path()) {
            Err(error) if error.kind() != std::io::ErrorKind::NotFound => Err(StoreError::Io(error).into()),
            _ => Ok(()),
        }
    }

    fn update_notice(&self, session: &mut Session, state: &RecoveryKeyState) -> Result<(), Fail> {
        let conn = self.conn()?;
        let own = match account::load(&conn)? {
            Some(account) => account::own_ids(&conn, &account)?,
            None => Vec::new(),
        };
        session.notice = Some(notice_of(recovery_key_action(
            state.wrap_r_version,
            state.wrap_r_created_by,
            state.recovery_key_confirmed_version,
            &own,
        )));
        Ok(())
    }

    fn run(&self, session: &mut Session, pull: bool, push: bool) -> Result<SyncRunOut, Fail> {
        if let Some(stopped) = self.stopped() {
            return Err(Fail::Code(stopped));
        }
        let result = self.run_once(session, pull, push);
        if let Err(fail) = &result {
            self.mark_stopped_on(&fail.code())?;
        }
        result
    }

    fn run_once(&self, session: &mut Session, pull: bool, push: bool) -> Result<SyncRunOut, Fail> {
        let mut live = self.live()?;
        let head: HeadResponse = self.call(Ok(transport::head(live.auth())))?;
        if head.key_epoch > live.account.key_epoch {
            return Err(Fail::Code(ErrorCode::SyncKeyEpochChanged));
        }
        if head.key_epoch < live.account.key_epoch {
            return Err(sync::error::SyncError::TamperSuspected { check: sync::error::TamperCheck::Rollback }.into());
        }
        self.update_notice(session, &head.recovery_key)?;
        let mut run = SyncRunOut::default();
        if live.account.snapshot_id.is_none() {
            self.first_snapshot(&live)?;
            run.snapshot_written = true;
        }
        if pull && head.head_seq != live.account.pulled_seq {
            self.pull_all(&mut live, &mut run)?;
        }
        if push && outbox::pending_count(&*self.conn()?)? > 0 {
            self.push_all(&mut live, &mut run)?;
            if pull && run.pushed > 0 {
                self.pull_all(&mut live, &mut run)?;
            }
        }
        let account = account::load(&*self.conn()?)?.ok_or(Fail::Code(ErrorCode::SyncNotSignedIn))?;
        if !run.snapshot_written && account.pulled_seq.saturating_sub(account.snapshot_base_seq) >= SNAPSHOT_EVERY_OPS {
            match self.compact(&live) {
                Ok(()) => run.snapshot_written = true,
                Err(Fail::Wire(WireError::SnapshotConflict { .. })) => {}
                Err(error) => return Err(error),
            }
        }
        Ok(run)
    }

    fn login(&self, name: &str, typed: &str, intent: LoginIntent, prior: Option<Vec<u8>>) -> Result<LoggedIn, Fail> {
        let (login, request) = flows::login_start(typed)?;
        let body = LoginStartRequest {
            account_name: name.to_string(),
            credential_request: Bytes(request),
            intent,
            prior_device_token: prior.map(Bytes),
        };
        let answer: LoginStartResponse = self.call(transport::login_start(&body))?;
        let login_answer =
            LoginAnswer { credential_response: answer.credential_response.0, ksf_version: answer.ksf_version };
        let (finalization, authenticated) = login.finish(&login_answer, &self.server_key)?;
        let device_id = random_uuid()?;
        let body = LoginFinishRequest {
            login_id: answer.login_id,
            credential_finalization: Bytes(finalization),
            device: unnamed_device(device_id),
        };
        let finished: LoginFinishResponse = self.call(transport::login_finish(&body))?;
        Ok(LoggedIn { finished, authenticated, device_id })
    }

    /// A fresh re-auth (§14.4, §14.6): the reauth token, the login and DK, with the marks raised.
    fn reauth(&self, live: &mut Live, typed: &str) -> Result<(ReauthFinishResponse, Authenticated, Unwrapped), Fail> {
        let (login, request) = flows::login_start(typed)?;
        let body = ReauthStartRequest { credential_request: Bytes(request) };
        let answer: LoginStartResponse = self.call(transport::reauth_start(live.auth(), &body))?;
        let login_answer =
            LoginAnswer { credential_response: answer.credential_response.0, ksf_version: answer.ksf_version };
        let (finalization, authenticated) = login.finish(&login_answer, &self.server_key)?;
        let body = ReauthFinishRequest { login_id: answer.login_id, credential_finalization: Bytes(finalization) };
        let finished: ReauthFinishResponse = self.call(transport::reauth_finish(live.auth(), &body))?;
        let wrap = WrapState {
            account_id: live.file.account_id,
            key_epoch: finished.key_epoch,
            wrap_p: finished.wrap_p.0.clone(),
        };
        let unwrapped = authenticated.unwrap_data_key(&wrap, &live.marks)?;
        if unwrapped.key_epoch != live.file.key_epoch {
            return Err(Fail::Code(ErrorCode::SyncKeyEpochChanged));
        }
        live.marks = self.raise_marks(live.file.account_id, &unwrapped.marks)?;
        Ok((finished, authenticated, unwrapped))
    }

    fn backup_name(&self, prefix: &str) -> PathBuf {
        let date = now().format(BACKUP_DATE_FORMAT).to_string();
        let first = self.backup_dir.join(format!("{prefix}{date}{BACKUP_EXTENSION}"));
        if !first.exists() {
            return first;
        }
        (2u32..)
            .map(|number| self.backup_dir.join(format!("{prefix}{date}-{number}{BACKUP_EXTENSION}")))
            .find(|path| !path.exists())
            .unwrap_or(first)
    }

    /// Writes an automatic backup with the existing snapshot code (§14.3); a failure stops the flow.
    fn write_backup(&self, conn: &Connection, prefix: &str) -> Result<String, Fail> {
        std::fs::create_dir_all(&self.backup_dir).map_err(StoreError::Io)?;
        let path = self.backup_name(prefix);
        let text = path.to_str().ok_or(Fail::Code(ErrorCode::FileFailed))?.to_string();
        store::read::backup::snapshot_to_file(conn, &text)?;
        Ok(text)
    }

    fn backups(&self) -> Vec<(PathBuf, AutomaticBackupKind, u64, std::time::SystemTime)> {
        let Ok(entries) = std::fs::read_dir(&self.backup_dir) else {
            return Vec::new();
        };
        let mut found = Vec::new();
        for entry in entries.flatten() {
            let name = entry.file_name().to_string_lossy().to_string();
            let kind = if name.starts_with(JOIN_BACKUP_PREFIX) {
                AutomaticBackupKind::BeforeSignIn
            } else if name.starts_with(SIGN_UP_BACKUP_PREFIX) {
                AutomaticBackupKind::BeforeSignUp
            } else if name.starts_with(REJOIN_BACKUP_PREFIX) {
                AutomaticBackupKind::BeforeRejoin
            } else {
                continue;
            };
            if !name.ends_with(BACKUP_EXTENSION) {
                continue;
            }
            let Ok(metadata) = entry.metadata() else {
                continue;
            };
            let modified = metadata.modified().unwrap_or(std::time::UNIX_EPOCH);
            found.push((entry.path(), kind, metadata.len(), modified));
        }
        found.sort_by_key(|found| std::cmp::Reverse(found.3));
        found
    }

    /// Only re-join backups rotate: the newest `REJOIN_BACKUPS_KEPT`, none older than
    /// `REJOIN_BACKUP_MAX_AGE_DAYS`; join backups are never deleted automatically (§21 D15).
    fn prune_rejoin_backups(&self) -> Result<(), Fail> {
        use sync::constants::{MS_PER_DAY, REJOIN_BACKUPS_KEPT, REJOIN_BACKUP_MAX_AGE_DAYS};
        let max_age = std::time::Duration::from_millis(REJOIN_BACKUP_MAX_AGE_DAYS.saturating_mul(MS_PER_DAY));
        let rejoin: Vec<_> =
            self.backups().into_iter().filter(|(_, kind, _, _)| *kind == AutomaticBackupKind::BeforeRejoin).collect();
        let wall: std::time::SystemTime = now().into();
        for (index, (path, _, _, modified)) in rejoin.iter().enumerate() {
            let old = wall.duration_since(*modified).is_ok_and(|age| age > max_age);
            if index >= REJOIN_BACKUPS_KEPT || old {
                std::fs::remove_file(path).map_err(StoreError::Io)?;
            }
        }
        Ok(())
    }

    /// The join's download and its step 3 (§14.3): the account's snapshot replaces every synced
    /// table under the connection lock, after a second backup if anything was written since the
    /// first one; then the pull goes on from the snapshot.
    fn join_download(
        &self,
        file: &IdentityFile,
        marks: Marks,
        backup: Option<(String, u64)>,
    ) -> Result<Option<String>, Fail> {
        let auth = Auth::Device { account_id: file.account_id, device_token: file.device_token.expose() };
        let (place, chunks) = self.download_snapshot(auth, file.account_id)?;
        let keys = EpochKeys::derive(place.key_epoch, &file.data_key)?;
        if place.key_epoch != file.key_epoch {
            return Err(Fail::Code(ErrorCode::SyncKeyEpochChanged));
        }
        let zone = self.zone()?;
        let context = self.context(&zone, false);
        let raised = {
            let mut conn = self.conn()?;
            let landed = backup.as_ref().is_some_and(|(_, changes)| conn.total_changes() != *changes);
            if landed || (backup.is_none() && account::holds_data(&conn)?) {
                self.write_backup(&conn, JOIN_BACKUP_PREFIX)?;
            }
            let (_, raised) = local_snapshot::join_sealed(
                &mut conn,
                file.account_id,
                file.device_id,
                &chunks,
                &place,
                &keys,
                &marks,
                &context,
                now(),
            )?;
            raised
        };
        self.raise_marks(file.account_id, &raised)?;
        Ok(backup.map(|(path, _)| path))
    }

    /// The re-join's download into the stage and its step 3 (§14.3): live edits go on meanwhile;
    /// the stage is installed under the connection lock with every unpushed state re-pushed.
    fn stage_and_complete(&self, file: &IdentityFile, marks: Marks) -> Result<RejoinReport, Fail> {
        let auth = Auth::Device { account_id: file.account_id, device_token: file.device_token.expose() };
        let keys = EpochKeys::derive(file.key_epoch, &file.data_key)?;
        let (place, chunks) = self.download_snapshot(auth, file.account_id)?;
        let mut marks = {
            let mut conn = self.conn()?;
            rejoin::stage_sealed_snapshot(&mut conn, &chunks, &place, &keys, &marks)?
        };
        loop {
            let after = rejoin::staged_seq(&*self.conn()?)?;
            let page: PullResponse = self.call(Ok(transport::pull(auth, after, PULL_PAGE_MAX)))?;
            let ops = sealed_ops(&page);
            let sealed = SealedPage { ops: &ops, head_seq: page.head_seq };
            let sealer = AeadSealer::new(keys.clone());
            marks = {
                let mut conn = self.conn()?;
                rejoin::stage_sealed_ops(&mut conn, &sealed, &sealer, &marks)?
            };
            if !page.more {
                break;
            }
            if rejoin::staged_seq(&*self.conn()?)? <= after {
                return Err(Fail::Code(ErrorCode::SyncServerFailed));
            }
        }
        let zone = self.zone()?;
        let context = self.context(&zone, true);
        let report = {
            let mut conn = self.conn()?;
            rejoin::complete(&mut conn, &context, now())?
        };
        self.raise_marks(file.account_id, &marks)?;
        Ok(report)
    }

    /// Writes the pending row and the identity file (§8 steps 1 and 2).
    fn begin_identity(&self, file: &IdentityFile) -> Result<u64, Fail> {
        let changes = {
            let mut conn = self.conn()?;
            rejoin::begin(&mut conn, file.account_id, file.device_id)?;
            conn.total_changes()
        };
        self.files().write(file)?;
        self.clear_stopped()?;
        Ok(changes)
    }

    /// The end of a sign-in or a recovery: an empty account is completed from this device (after
    /// its confirmation), the device's own account is re-joined, any other is joined (after its
    /// confirmation and a backup).
    fn finish_sign_in(
        &self,
        session: &mut Session,
        identity: NewIdentity,
        typed_passphrase: &str,
        confirm: SignInConfirmations,
    ) -> Result<SignInOut, Fail> {
        let NewIdentity { file, marks, recovery_key } = identity;
        let auth = Auth::Device { account_id: file.account_id, device_token: file.device_token.expose() };
        let head: HeadResponse = self.call(Ok(transport::head(auth)))?;
        let local = account::load(&*self.conn()?)?;
        let rejoining = local
            .as_ref()
            .is_some_and(|account| account.account_id == file.account_id && account.snapshot_id.is_some());
        if head.snapshot_id.is_none() && head.head_seq == 0 {
            return self.complete_empty(session, file, marks, typed_passphrase, confirm, local.is_some());
        }
        if rejoining {
            {
                let conn = self.conn()?;
                self.write_backup(&conn, REJOIN_BACKUP_PREFIX)?;
            }
            self.prune_rejoin_backups()?;
            self.begin_identity(&file)?;
            let report = self.stage_and_complete(&file, marks)?;
            if let Some(state) = recovery_key {
                self.update_notice(session, &state)?;
            }
            let mut live = self.live()?;
            self.pull_all(&mut live, &mut SyncRunOut::default())?;
            return Ok(SignInOut::Rejoined {
                kept: count(report.kept),
                replaced: count(report.replaced),
                clamped: count(report.clamped),
            });
        }
        let holds = account::holds_data(&*self.conn()?)?;
        if holds && !confirm.replace_local_data {
            return Err(Fail::Code(ErrorCode::SyncSignInReplacesData));
        }
        let first = if holds {
            let conn = self.conn()?;
            Some(self.write_backup(&conn, JOIN_BACKUP_PREFIX)?)
        } else {
            None
        };
        let changes = self.begin_identity(&file)?;
        let backup_path = self.join_download(&file, marks, first.map(|path| (path, changes)))?;
        if let Some(state) = recovery_key {
            self.update_notice(session, &state)?;
        }
        let mut live = self.live()?;
        self.pull_all(&mut live, &mut SyncRunOut::default())?;
        Ok(SignInOut::Joined { backup_path })
    }

    /// §14.2: signing in to an account with no snapshot and an empty log completes the sign-up from
    /// this device's data, after the user's confirmation; its last step is a new recovery key,
    /// since the crashed attempt's key was never confirmed (G4-L2).
    fn complete_empty(
        &self,
        session: &mut Session,
        file: IdentityFile,
        marks: Marks,
        typed_passphrase: &str,
        confirm: SignInConfirmations,
        has_sync_data: bool,
    ) -> Result<SignInOut, Fail> {
        if !confirm.become_account_data {
            return Err(Fail::Code(ErrorCode::SyncAccountEmpty));
        }
        if has_sync_data {
            return Err(Fail::Code(ErrorCode::SyncIdentityUnknown));
        }
        self.local_sign_up(&file)?;
        self.raise_marks(file.account_id, &marks)?;
        let mut live = self.live()?;
        self.first_snapshot(&live)?;
        let (finished, _, unwrapped) = self.reauth(&mut live, typed_passphrase)?;
        let key = self.put_new_recovery_key(&live, &finished, &unwrapped)?;
        let written = key.key.to_written().as_bytes().to_vec();
        session.shown = Some(key);
        Ok(SignInOut::CompletedEmptyAccount { recovery_key: written })
    }

    /// The local part of a sign-up (§14.2 step 5) in the §8 write order; a failure (a value too
    /// large to sync) leaves nothing behind, so the user can trim it and sign in again.
    fn local_sign_up(&self, file: &IdentityFile) -> Result<(), Fail> {
        let files = self.files();
        let mut conn = self.conn()?;
        let result =
            commit_flow(&mut conn, &files, file, |conn| account::sign_up(conn, file.account_id, file.device_id, now()));
        if let Err(error) = result {
            store::sync::identity_file::sign_out(&mut conn, &files)?;
            return Err(error.into());
        }
        Ok(())
    }

    fn put_new_recovery_key(
        &self,
        live: &Live,
        finished: &ReauthFinishResponse,
        unwrapped: &Unwrapped,
    ) -> Result<Shown, Fail> {
        let (request, key) = flows::replace_recovery_key(unwrapped, finished.recovery_key.wrap_r_version)?;
        let auth = Auth::Reauth {
            account_id: live.file.account_id,
            device_token: live.file.device_token.expose(),
            reauth_token: &finished.reauth_token.0,
        };
        let body = RecoveryKeyRequest {
            wrap_r: Bytes(request.wrap_r),
            recovery_auth_hash: Bytes(request.recovery_auth_hash.to_vec()),
        };
        self.call_empty(transport::replace_recovery_key(auth, &body))?;
        Ok(Shown { key, wrap_r_version: request.wrap_r_version })
    }

    fn prior_token(file: Option<&IdentityFile>) -> Option<Vec<u8>> {
        file.map(|file| file.device_token.expose().to_vec())
    }

    /// The reset rotation (§14.5 steps 3–5) on the reset device row.
    fn reset_rotation(
        &self,
        session: &mut Session,
        account: &Account,
        rotation: ResetRotation,
    ) -> Result<Vec<u8>, Fail> {
        let ResetRotation { plan, new, answer, device_id, token, reauth, expected_epoch, wrap_r_version, marks } =
            rotation;
        let account_id = account.account_id;
        let data_key = SecretKey::random()?;
        let base = WrapBase { account_id, key_epoch: plan.new_epoch, data_key: &data_key, replaces: plan.replaces };
        let registration = RegistrationAnswer {
            registration_response: answer.registration_response.0,
            ksf_version: answer.ksf_version,
        };
        let upload = new.finish(&registration, &self.server_key, &base)?;
        let recovery_key = RecoveryKey::generate()?;
        let wrap_r_version = WrapVersion {
            version: wrap_r_version.checked_add(1).ok_or(Fail::Code(ErrorCode::SyncServerFailed))?,
            generation: 0,
        };
        let wrap_r = seal_wrap(
            WrapKind::Recovery,
            &recovery_key.wrap_key()?,
            account_id,
            plan.new_epoch,
            wrap_r_version,
            &data_key,
        )?;
        let file = IdentityFile {
            account_id,
            device_id,
            key_epoch: plan.new_epoch,
            device_token: token.clone(),
            data_key: data_key.clone(),
        };
        {
            let files = self.files();
            let mut conn = self.conn()?;
            commit_flow(&mut conn, &files, &file, |conn| rotation::reset(conn, device_id))?;
            rotation::clamp(&mut conn, now())?;
        }
        let device_auth = Auth::Device { account_id, device_token: token.expose() };
        let head: HeadResponse = self.call(Ok(transport::head(device_auth)))?;
        let snapshot = {
            let conn = self.conn()?;
            let mut snapshot = local_snapshot::build(&conn, true)?;
            snapshot.key_epoch = plan.new_epoch;
            snapshot.base_seq = head.head_seq;
            snapshot
        };
        let keys = EpochKeys::derive(plan.new_epoch, &data_key)?;
        let auth = Auth::Reauth { account_id, device_token: token.expose(), reauth_token: &reauth };
        let snapshot_id = self.stage(auth, account_id, &snapshot, &keys)?;
        let body = RotateRequest {
            expected_epoch,
            new_epoch: plan.new_epoch,
            reset: true,
            epoch_mark: marks.key_epoch,
            wrap_p: Bytes(upload.wrap_p),
            wrap_r: Bytes(wrap_r),
            recovery_auth_hash: Bytes(recovery_key.auth_hash()?.to_vec()),
            snapshot_id,
            registration_upload: Some(Bytes(upload.registration_upload)),
        };
        let _: RotateResponse = self.call(transport::rotate(auth, &body))?;
        {
            let mut conn = self.conn()?;
            rotation::rotated(&mut conn, plan.new_epoch, &snapshot_id.to_string(), head.head_seq)?;
        }
        let mut raised = marks;
        raised.raise_wrap_p(plan.new_epoch, upload.wrap_p_version.version, upload.wrap_p_version.generation);
        raised.raise_snapshot(plan.new_epoch, head.head_seq);
        self.raise_marks(account_id, &raised)?;
        let written = recovery_key.to_written().as_bytes().to_vec();
        session.shown = Some(Shown { key: recovery_key, wrap_r_version: wrap_r_version.version });
        Ok(written)
    }

    fn status_out(&self, session: &Session) -> Result<SyncStatusOut, Fail> {
        let mut state = None;
        for _ in 0..RESUME_ATTEMPTS {
            let (status, file) = self.check()?;
            let has_account = account::load(&*self.conn()?)?.is_some();
            state = Some(match status {
                IdentityStatus::Match => SyncStateOut::SignedIn,
                IdentityStatus::Resume { file_written: true } => SyncStateOut::Resuming,
                IdentityStatus::Resume { file_written: false } => {
                    state = Some(SyncStateOut::IdentityUnknown);
                    continue;
                }
                IdentityStatus::SignedOut => SyncStateOut::SignedOut,
                IdentityStatus::Unknown | IdentityStatus::Mismatch if file.is_some() && !has_account => {
                    SyncStateOut::SignOutUnfinished
                }
                IdentityStatus::Unknown | IdentityStatus::Mismatch => SyncStateOut::IdentityUnknown,
            });
            break;
        }
        let conn = self.conn()?;
        let account = account::load(&conn)?;
        Ok(SyncStatusOut {
            state: state.unwrap_or(SyncStateOut::IdentityUnknown),
            unpushed: outbox::pending_count(&conn)?,
            key_epoch: account.as_ref().map_or(0, |account| account.key_epoch),
            pulled_seq: account.as_ref().map_or(0, |account| account.pulled_seq),
            recovery_key: session.notice.unwrap_or(RecoveryKeyNoticeOut::None),
            account_name: self.account_name(),
            stopped: self.stopped(),
        })
    }
}

fn is_retired_setting(key: &str) -> bool {
    sync::constants::RETIRED_SETTING_KEYS.contains(&key)
}

fn parse_device(text: &str) -> Result<Uuid, Fail> {
    sync::ids::parse_canonical(text).ok_or(Fail::Code(ErrorCode::NotFound))
}

fn path_text(path: &Path) -> String {
    path.to_string_lossy().to_string()
}

impl SyncClient {
    /// Sign-up without an invite code (the Rust callers; the app calls `sign_up_with_invite`).
    pub fn sign_up(&self, account_name: String, passphrase: Vec<u8>) -> Result<SignedUpOut, FfiError> {
        self.sign_up_invited(account_name, None, passphrase)
    }

    fn sign_up_invited(
        &self,
        account_name: String,
        invite: Option<InviteCode>,
        passphrase: Vec<u8>,
    ) -> Result<SignedUpOut, FfiError> {
        let mut session = self.session()?;
        let typed = secret_text(passphrase)?;
        let (status, _) = self.check()?;
        if status != IdentityStatus::SignedOut {
            return Err(Self::not_signed_in(IdentityStatus::Unknown).into());
        }
        if let Some((kind, _)) = account::oversized(&*self.conn()?)?.into_iter().next() {
            return Err(FfiError::invalid(ErrorCode::SyncValueTooLarge { kind }));
        }
        let (sign_up, request) = flows::sign_up_start(&account_name, &typed).map_err(Fail::from)?;
        let strength = strength_out(sign_up.assessment.strength);
        let name = sign_up.account_name().to_string();
        let body = RegisterStartRequest { account_name: name.clone(), registration_request: Bytes(request) };
        let answer: RegistrationStartResponse =
            self.call(transport::register_start(&body).map(|built| transport::with_invite(built, invite.as_ref())))?;
        let registration = RegistrationAnswer {
            registration_response: answer.registration_response.0,
            ksf_version: answer.ksf_version,
        };
        let (request, signed) = sign_up.finish(&registration, &self.server_key).map_err(Fail::from)?;
        let body = RegisterFinishRequest {
            account_id: request.account_id,
            account_name: request.account_name.clone(),
            registration_upload: Bytes(request.registration_upload),
            wrap_p: Bytes(request.wrap_p),
            wrap_r: Bytes(request.wrap_r),
            recovery_auth_hash: Bytes(request.recovery_auth_hash.to_vec()),
            ksf_version: request.ksf_version,
            device: unnamed_device(request.device_id),
        };
        let finish = transport::register_finish(&body).map(|built| transport::with_invite(built, invite.as_ref()));
        let finished: RegisterFinishResponse = match self.call(finish) {
            Err(Fail::Wire(WireError::Malformed { field })) if field == "account_id" => {
                Err(Fail::Code(ErrorCode::SyncAlreadyRegistered))
            }
            other => other,
        }?;
        let file = IdentityFile {
            account_id: signed.account_id,
            device_id: signed.device_id,
            key_epoch: FIRST_EPOCH,
            device_token: token_of(&finished.device_token.0)?,
            data_key: signed.data_key.clone(),
        };
        self.save_account_name(&name)?;
        self.local_sign_up(&file)?;
        self.clear_stopped()?;
        self.raise_marks(file.account_id, &signed.marks)?;
        if let Ok(live) = self.live() {
            let _first_snapshot_is_retried_by_the_next_sync = self.first_snapshot(&live);
        }
        let written = signed.recovery_key.to_written().as_bytes().to_vec();
        session.shown = Some(Shown { key: signed.recovery_key, wrap_r_version: FIRST_WRAP_VERSION });
        Ok(SignedUpOut { recovery_key: written, strength })
    }
}

#[uniffi::export]
impl SyncClient {
    /// A client for this build's server. A build without a pinned server key has sync "not
    /// configured" (`SyncNotConfigured`); the app then shows a notice and never syncs.
    #[uniffi::constructor]
    pub fn new(
        store: Arc<Store>,
        config: SyncConfig,
        sealer: Arc<dyn KeystoreSealer>,
        sender: Arc<dyn HttpSender>,
    ) -> Result<Self, FfiError> {
        let key: [u8; SERVER_KEY_BYTES] =
            config.server_key.as_slice().try_into().map_err(|_| FfiError::invalid(ErrorCode::SyncNotConfigured))?;
        if config.identity_dir.is_empty() || config.backup_dir.is_empty() {
            return Err(FfiError::invalid(ErrorCode::SyncNotConfigured));
        }
        DeviceZone::parse(&config.zone_id)
            .ok_or_else(|| FfiError::invalid(ErrorCode::ZoneUnknown { zone_id: config.zone_id.clone() }))?;
        Ok(Self {
            store,
            sealer: ForeignSealer(sealer),
            sender,
            server_key: ServerKey(key),
            identity_dir: PathBuf::from(config.identity_dir),
            backup_dir: PathBuf::from(config.backup_dir),
            zone_id: Mutex::new(config.zone_id),
            session: Mutex::new(Session::default()),
        })
    }

    /// The device's time zone changed (rebase rate dates follow it).
    pub fn set_zone(&self, zone_id: String) -> Result<(), FfiError> {
        DeviceZone::parse(&zone_id)
            .ok_or_else(|| FfiError::invalid(ErrorCode::ZoneUnknown { zone_id: zone_id.clone() }))?;
        *self.zone_id.lock().map_err(|_| FfiError::storage(ErrorCode::ConnectionUnavailable))? = zone_id;
        Ok(())
    }

    /// The identity check on open (§8) and where this device stands. Never destructive except the
    /// mismatch of a database copied from another device.
    pub fn status(&self) -> Result<SyncStatusOut, FfiError> {
        let session = self.session()?;
        Ok(self.status_out(&session)?)
    }

    /// Sign-up (§14.2): the account, this device's data as its first snapshot, and the recovery key
    /// to show once (kept in memory until its last group is typed back). `invite_code` is what the
    /// user typed in the optional invite field (ADR 0031): empty sends none; anything that is not a
    /// code is refused here with `SyncInviteInvalid`, before any request.
    pub fn sign_up_with_invite(
        &self,
        account_name: String,
        invite_code: Vec<u8>,
        passphrase: Vec<u8>,
    ) -> Result<SignedUpOut, FfiError> {
        let typed = secret_text(invite_code)?;
        let invite = if typed.trim().is_empty() {
            None
        } else {
            Some(InviteCode::parse(&typed).ok_or_else(|| FfiError::invalid(ErrorCode::SyncInviteInvalid))?)
        };
        self.sign_up_invited(account_name, invite, passphrase)
    }

    /// Sign-in with the passphrase (§14.3): a join, a re-join or an empty account's completion.
    /// A join of a device holding data needs `replace_local_data`, an empty account
    /// `become_account_data`; without it nothing local changes and the matching code comes back.
    pub fn sign_in(
        &self,
        account_name: String,
        passphrase: Vec<u8>,
        confirm: SignInConfirmations,
    ) -> Result<SignInOut, FfiError> {
        let mut session = self.session()?;
        let typed = secret_text(passphrase)?;
        let name = sync::passphrase::normalize_account_name(&account_name).map_err(Fail::from)?;
        let (_, old_file) = self.check()?;
        let logged = self.login(&name, &typed, LoginIntent::SignIn, Self::prior_token(old_file.as_ref()))?;
        let account_id = logged.finished.account_id;
        let mut marks = self.file_marks(account_id);
        if let Some(local) = account::load(&*self.conn()?)?.filter(|local| local.account_id == account_id) {
            marks = marks_for(marks, &local);
        }
        let wrap =
            WrapState { account_id, key_epoch: logged.finished.key_epoch, wrap_p: logged.finished.wrap_p.0.clone() };
        let unwrapped = logged.authenticated.unwrap_data_key(&wrap, &marks).map_err(Fail::from)?;
        let file = IdentityFile {
            account_id,
            device_id: logged.device_id,
            key_epoch: unwrapped.key_epoch,
            device_token: token_of(&logged.finished.device_token.0)?,
            data_key: unwrapped.data_key.clone(),
        };
        self.save_account_name(&name)?;
        let identity = NewIdentity { file, marks: unwrapped.marks, recovery_key: Some(logged.finished.recovery_key) };
        let out = self.finish_sign_in(&mut session, identity, &typed, confirm)?;
        self.clear_stopped()?;
        Ok(out)
    }

    /// "Forgot the passphrase" (§14.4): the recovery key opens DK, a new passphrase is registered,
    /// every other device is signed out, and this device re-joins (or joins). The app then
    /// suggests a new recovery key and a key rotation.
    pub fn recover(
        &self,
        account_name: String,
        recovery_key: Vec<u8>,
        new_passphrase: Vec<u8>,
        confirm: SignInConfirmations,
    ) -> Result<SignInOut, FfiError> {
        let mut session = self.session()?;
        let typed_key = secret_text(recovery_key)?;
        let typed_new = secret_text(new_passphrase)?;
        let name = sync::passphrase::normalize_account_name(&account_name).map_err(Fail::from)?;
        let (recovery, auth_r) = flows::recovery_start(&typed_key).map_err(Fail::from)?;
        let (new, request) = flows::new_passphrase_start(&typed_new, &name).map_err(Fail::from)?;
        let (_, old_file) = self.check()?;
        let body = RecoveryStartRequest {
            account_name: name.clone(),
            recovery_auth: Bytes(auth_r.expose().to_vec()),
            intent: RecoveryIntent::Recover,
            prior_device_token: Self::prior_token(old_file.as_ref()).map(Bytes),
        };
        let started: RecoveryStartResponse = self.call(transport::recovery_start(&body))?;
        let account_id = started.account_id;
        let local = account::load(&*self.conn()?)?;
        let rejoining =
            local.as_ref().is_some_and(|local| local.account_id == account_id && local.snapshot_id.is_some());
        if !rejoining && account::holds_data(&*self.conn()?)? && !confirm.replace_local_data {
            return Err(Fail::Code(ErrorCode::SyncSignInReplacesData).into());
        }
        let mut marks = self.file_marks(account_id);
        if let Some(local) = local.filter(|_| rejoining) {
            marks = marks_for(marks, &local);
        }
        let state = flows::RecoveryState {
            account_id,
            key_epoch: started.key_epoch,
            wrap_r: started.wrap_r.0.clone(),
            wrap_p_version: started.wrap_p_version,
            wrap_p_generation: started.wrap_p_generation,
        };
        let (data_key, replaces) = recovery.open(&state, &marks).map_err(Fail::from)?;
        let body = PassphraseStartRequest { registration_request: Bytes(request) };
        let answer: RegistrationStartResponse =
            self.call(transport::passphrase_start_for_recovery(account_id, &started.recovery_token.0, &body))?;
        let base = WrapBase { account_id, key_epoch: started.key_epoch, data_key: &data_key, replaces };
        let registration = RegistrationAnswer {
            registration_response: answer.registration_response.0,
            ksf_version: answer.ksf_version,
        };
        let upload = new.finish(&registration, &self.server_key, &base).map_err(Fail::from)?;
        let device_id = random_uuid().map_err(Fail::from)?;
        let body = RecoveryFinishRequest {
            registration_upload: Some(Bytes(upload.registration_upload)),
            wrap_p: Some(Bytes(upload.wrap_p)),
            device: unnamed_device(device_id),
        };
        let auth = Auth::Recovery { account_id, recovery_token: &started.recovery_token.0 };
        let finished: RecoveryFinishResponse = self.call(transport::recovery_finish(auth, &body))?;
        marks.raise_epoch(started.key_epoch);
        marks.raise_wrap_p(started.key_epoch, upload.wrap_p_version.version, upload.wrap_p_version.generation);
        let file = IdentityFile {
            account_id,
            device_id,
            key_epoch: started.key_epoch,
            device_token: token_of(&finished.device_token.0)?,
            data_key,
        };
        self.save_account_name(&name)?;
        let identity = NewIdentity { file, marks, recovery_key: None };
        let confirmed = SignInConfirmations { replace_local_data: true, ..confirm };
        let out = self.finish_sign_in(&mut session, identity, &typed_new, confirmed)?;
        self.clear_stopped()?;
        Ok(out)
    }

    /// The user typed back the last group of the recovery key just shown (§14.1, C2): the server
    /// records it as confirmed and the key leaves memory.
    pub fn confirm_recovery_key(&self, last_group: Vec<u8>) -> Result<(), FfiError> {
        let last_group = secret_text(last_group)?;
        let mut session = self.session()?;
        let shown = session.shown.as_ref().ok_or(FfiError::invalid(ErrorCode::SyncRecoveryKeyUnavailable))?;
        if !shown.key.confirms_last_group(&last_group) {
            return Err(FfiError::invalid(ErrorCode::SyncRecoveryKeyLastGroupWrong));
        }
        let live = self.live()?;
        let body = RecoveryKeyConfirmRequest { wrap_r_version: shown.wrap_r_version };
        self.call_empty(transport::confirm_recovery_key(live.auth(), &body))?;
        session.shown = None;
        session.notice = Some(RecoveryKeyNoticeOut::None);
        Ok(())
    }

    /// Forgets a recovery key shown but not confirmed (the screen was left): it can never be shown
    /// again, so the device that made it asks for a new one (§14.1).
    pub fn forget_shown_recovery_key(&self) -> Result<(), FfiError> {
        self.session()?.shown = None;
        Ok(())
    }

    /// "Replace the recovery key" (§14.4): re-auth, a new key and `W_r`; returns the key to show.
    pub fn replace_recovery_key(&self, passphrase: Vec<u8>) -> Result<Vec<u8>, FfiError> {
        let mut session = self.session()?;
        let typed = secret_text(passphrase)?;
        let shown = self.with_fresh_wrap(|| {
            let mut live = self.live()?;
            let (finished, _, unwrapped) = self.reauth(&mut live, &typed)?;
            self.put_new_recovery_key(&live, &finished, &unwrapped)
        })?;
        let written = shown.key.to_written().as_bytes().to_vec();
        session.shown = Some(shown);
        Ok(written)
    }

    /// Passphrase change (§14.4): re-auth, a new registration and `W_p`; other devices stay signed
    /// in unless `sign_out_others`.
    pub fn change_passphrase(
        &self,
        current_passphrase: Vec<u8>,
        new_passphrase: Vec<u8>,
        sign_out_others: bool,
    ) -> Result<(), FfiError> {
        let _session = self.session()?;
        let current = secret_text(current_passphrase)?;
        let typed_new = secret_text(new_passphrase)?;
        Ok(self.with_fresh_wrap(|| self.change_passphrase_once(&current, &typed_new, sign_out_others))?)
    }

    /// The device's automatic backups and settings: whatever would block a sign-up for being too
    /// large to sync (§8, §21 L13), with the setting key when it is a setting.
    pub fn oversized_values(&self) -> Result<Vec<OversizedValueOut>, FfiError> {
        let conn = self.conn()?;
        Ok(account::oversized(&conn)?
            .into_iter()
            .map(|(kind, setting_key)| {
                let removable = setting_key.as_deref().is_some_and(is_retired_setting);
                OversizedValueOut { kind, setting_key, removable }
            })
            .collect())
    }

    /// Removes a setting no screen reads any more (L13, `RETIRED_SETTING_KEYS`; any other key is
    /// `NotFound` and nothing is written), after a kept sign-up backup; returns the
    /// backup's path.
    pub fn remove_setting_with_backup(&self, key: String) -> Result<String, FfiError> {
        if !is_retired_setting(&key) {
            return Err(Fail::Code(ErrorCode::NotFound).into());
        }
        let mut conn = self.conn()?;
        let path = self.write_backup(&conn, SIGN_UP_BACKUP_PREFIX)?;
        store::write::app_state::remove(&mut conn, &key, now())?;
        Ok(path)
    }

    /// Whether local edits wait to be pushed; the app asks for a sync after a write only then.
    pub fn has_unpushed(&self) -> Result<bool, FfiError> {
        Ok(outbox::pending_count(&*self.conn()?)? > 0)
    }
}

impl SyncClient {
    /// Runs a privileged change again, from a fresh re-auth, when another device replaced the wrap
    /// meanwhile (§16 `WrapVersionStale`: re-read, retry).
    fn with_fresh_wrap<T>(&self, mut change: impl FnMut() -> Result<T, Fail>) -> Result<T, Fail> {
        let mut attempt = 1;
        loop {
            match change() {
                Err(Fail::Wire(WireError::WrapVersionStale { .. })) if attempt < WRAP_ATTEMPTS => {
                    attempt = attempt.saturating_add(1);
                }
                other => return other,
            }
        }
    }

    fn change_passphrase_once(&self, current: &str, typed_new: &str, sign_out_others: bool) -> Result<(), Fail> {
        let name = self.account_name().unwrap_or_default();
        let (new, request) = flows::new_passphrase_start(typed_new, &name)?;
        let mut live = self.live()?;
        let (finished, authenticated, unwrapped) = self.reauth(&mut live, current)?;
        if authenticated.same_passphrase(new.passphrase()) {
            return Err(Fail::Code(ErrorCode::SyncPassphraseUnchanged));
        }
        let auth = Auth::Reauth {
            account_id: live.file.account_id,
            device_token: live.file.device_token.expose(),
            reauth_token: &finished.reauth_token.0,
        };
        let body = PassphraseStartRequest { registration_request: Bytes(request) };
        let answer: RegistrationStartResponse = self.call(transport::passphrase_start(auth, &body))?;
        let base = WrapBase {
            account_id: live.file.account_id,
            key_epoch: unwrapped.key_epoch,
            data_key: &unwrapped.data_key,
            replaces: unwrapped.wrap_p,
        };
        let registration = RegistrationAnswer {
            registration_response: answer.registration_response.0,
            ksf_version: answer.ksf_version,
        };
        let upload = new.finish(&registration, &self.server_key, &base)?;
        let body = PassphraseRequest {
            registration_upload: Bytes(upload.registration_upload),
            wrap_p: Bytes(upload.wrap_p),
            sign_out_others,
        };
        self.call_empty(transport::set_passphrase(auth, &body))?;
        let mut raised = live.marks;
        raised.raise_wrap_p(unwrapped.key_epoch, upload.wrap_p_version.version, upload.wrap_p_version.generation);
        self.raise_marks(live.file.account_id, &raised)?;
        Ok(())
    }
}

#[uniffi::export]
impl SyncClient {
    /// Key rotation (§14.5): the clock check, re-auth, every other device revoked, a sync, a new DK
    /// and recovery key, the clamp, a snapshot at `e + 1` at the head, `/keys/rotate`. Returns the
    /// new recovery key to show and confirm.
    pub fn rotate_keys(&self, passphrase: Vec<u8>) -> Result<Vec<u8>, FfiError> {
        let mut session = self.session()?;
        let typed = secret_text(passphrase)?;
        let mut live = self.live()?;
        let head: HeadResponse = self.call(Ok(transport::head(live.auth())))?;
        check_clock(head.server_time_ms)?;
        let (finished, authenticated, unwrapped) = self.reauth(&mut live, &typed)?;
        let account_id = live.file.account_id;
        let reauth = finished.reauth_token.0.clone();
        let devices: DevicesResponse = self.call(Ok(transport::devices(live.auth())))?;
        for listed in devices.devices.iter().filter(|listed| !listed.current) {
            let auth =
                Auth::Reauth { account_id, device_token: live.file.device_token.expose(), reauth_token: &reauth };
            self.call_empty(Ok(transport::revoke_device(auth, listed.device_id)))?;
        }
        let mut run = SyncRunOut::default();
        self.pull_all(&mut live, &mut run)?;
        self.push_all(&mut live, &mut run)?;
        self.pull_all(&mut live, &mut run)?;
        let (request, rotated) =
            flows::rotate(&authenticated, &unwrapped, finished.recovery_key.wrap_r_version).map_err(Fail::from)?;
        rotation::clamp(&mut *self.conn()?, now())?;
        let head: HeadResponse = self.call(Ok(transport::head(live.auth())))?;
        let snapshot = {
            let conn = self.conn()?;
            let mut snapshot = local_snapshot::build(&conn, true)?;
            snapshot.key_epoch = rotated.key_epoch;
            snapshot.base_seq = head.head_seq;
            snapshot
        };
        let keys = EpochKeys::derive(rotated.key_epoch, &rotated.data_key).map_err(Fail::from)?;
        let auth = Auth::Reauth { account_id, device_token: live.file.device_token.expose(), reauth_token: &reauth };
        let snapshot_id = self.stage(auth, account_id, &snapshot, &keys)?;
        let body = RotateRequest {
            expected_epoch: request.expected_epoch,
            new_epoch: request.new_epoch,
            reset: false,
            epoch_mark: live.marks.key_epoch,
            wrap_p: Bytes(request.wrap_p),
            wrap_r: Bytes(request.wrap_r),
            recovery_auth_hash: Bytes(request.recovery_auth_hash.to_vec()),
            snapshot_id,
            registration_upload: None,
        };
        let _: RotateResponse = self.call(transport::rotate(auth, &body))?;
        rotation::rotated(&mut *self.conn()?, rotated.key_epoch, &snapshot_id.to_string(), head.head_seq)?;
        let file = IdentityFile {
            account_id,
            device_id: live.file.device_id,
            key_epoch: rotated.key_epoch,
            device_token: live.file.device_token.clone(),
            data_key: rotated.data_key.clone(),
        };
        self.files().write(&file)?;
        let mut raised = rotated.marks;
        raised.raise_snapshot(rotated.key_epoch, head.head_seq);
        self.raise_marks(account_id, &raised)?;
        let written = rotated.recovery_key.to_written().as_bytes().to_vec();
        let wrap_r_version = finished.recovery_key.wrap_r_version.saturating_add(1);
        session.shown = Some(Shown { key: rotated.recovery_key, wrap_r_version });
        Ok(written)
    }

    /// The account's live devices (§14.6). Names are not sent in v1 (spec question); the screen
    /// shows dates and which one is this device.
    pub fn devices(&self) -> Result<Vec<DeviceOut>, FfiError> {
        let _session = self.session()?;
        let live = self.live()?;
        let listed: DevicesResponse = self.call(Ok(transport::devices(live.auth())))?;
        Ok(listed
            .devices
            .into_iter()
            .map(|device| DeviceOut {
                device_id: device.device_id.hyphenated().to_string(),
                created_at_ms: device.created_at,
                last_seen_at_ms: device.last_seen_at,
                current: device.current,
            })
            .collect())
    }

    /// Removes another device (§14.6): always after the passphrase re-auth. "Lost or stolen" then
    /// calls [`Self::rotate_keys`].
    pub fn revoke_device(&self, passphrase: Vec<u8>, device_id: String) -> Result<(), FfiError> {
        let _session = self.session()?;
        let typed = secret_text(passphrase)?;
        let device = parse_device(&device_id)?;
        let mut live = self.live()?;
        let (finished, _, _) = self.reauth(&mut live, &typed)?;
        let auth = Auth::Reauth {
            account_id: live.file.account_id,
            device_token: live.file.device_token.expose(),
            reauth_token: &finished.reauth_token.0,
        };
        self.call_empty(Ok(transport::revoke_device(auth, device)))?;
        Ok(())
    }

    /// Deletes the account on the server after a re-auth, then signs this device out; the local
    /// data stays.
    pub fn delete_account(&self, passphrase: Vec<u8>) -> Result<(), FfiError> {
        let mut session = self.session()?;
        let typed = secret_text(passphrase)?;
        let mut live = self.live()?;
        let (finished, _, _) = self.reauth(&mut live, &typed)?;
        let auth = Auth::Reauth {
            account_id: live.file.account_id,
            device_token: live.file.device_token.expose(),
            reauth_token: &finished.reauth_token.0,
        };
        self.call_empty(Ok(transport::delete_account(auth)))?;
        let files = self.files();
        store::sync::identity_file::sign_out(&mut *self.conn()?, &files)?;
        self.clear_stopped()?;
        session.shown = None;
        session.notice = None;
        Ok(())
    }

    /// Sign-out (§8): the outbox is pushed first; edits that could not be pushed stay local only,
    /// which needs `discard_unpushed` (the warning). Then this device signs itself out on the
    /// server (best effort), the `sync_*` tables are emptied and the identity file is deleted; the
    /// local data and the marks file stay.
    pub fn sign_out(&self, discard_unpushed: bool) -> Result<(), FfiError> {
        let mut session = self.session()?;
        let (status, _) = self.check()?;
        if status == IdentityStatus::SignedOut {
            return Ok(());
        }
        let mut refusal = Fail::Code(ErrorCode::SyncIdentityUnknown);
        let mut signed_in = None;
        if status == IdentityStatus::Match {
            let mut live = self.live()?;
            if let Err(fail) = self.push_all(&mut live, &mut SyncRunOut::default()) {
                refusal = fail;
            }
            signed_in = Some(live);
        }
        let unpushed = outbox::pending_count(&*self.conn()?)?;
        if unpushed > 0 && !discard_unpushed {
            return Err(refusal.into());
        }
        if let Some(live) = signed_in {
            let _revoked_by_the_server_later_if_unreachable =
                self.call_empty(Ok(transport::revoke_device(live.auth(), live.file.device_id)));
        }
        let files = self.files();
        store::sync::identity_file::sign_out(&mut *self.conn()?, &files)?;
        self.clear_stopped()?;
        session.shown = None;
        session.notice = None;
        Ok(())
    }

    /// One sync run (§9): the head, a pending first snapshot, pull, push, pull, and a snapshot once
    /// enough ops follow the current one.
    pub fn sync_now(&self) -> Result<SyncRunOut, FfiError> {
        let mut session = self.session()?;
        Ok(self.run(&mut session, true, true)?)
    }

    /// Only the pull step of a run.
    pub fn pull(&self) -> Result<SyncRunOut, FfiError> {
        let mut session = self.session()?;
        Ok(self.run(&mut session, true, false)?)
    }

    /// Only the push step of a run.
    pub fn push(&self) -> Result<SyncRunOut, FfiError> {
        let mut session = self.session()?;
        Ok(self.run(&mut session, false, true)?)
    }

    /// "Reset the server copy from this device" (§14.5) after `SyncTamperSuspected { Rollback }`:
    /// a reset login with the passphrase the restored server knows, a new passphrase (a reused one
    /// needs `keep_confirmed`, or is refused below the generation mark), then the reset rotation.
    /// Returns the new recovery key to show and confirm.
    pub fn reset_server(
        &self,
        login_passphrase: Vec<u8>,
        new_passphrase: Vec<u8>,
        keep_confirmed: bool,
    ) -> Result<Vec<u8>, FfiError> {
        let mut session = self.session()?;
        let typed_login = secret_text(login_passphrase)?;
        let typed_new = secret_text(new_passphrase)?;
        let (account, old_file) = self.live_for_reset()?;
        let name = self.account_name().ok_or(Fail::Code(ErrorCode::SyncNotSignedIn))?;
        let marks = marks_for(self.file_marks(account.account_id), &account);
        let logged =
            self.login(&name, &typed_login, LoginIntent::Reset, Some(old_file.device_token.expose().to_vec()))?;
        if logged.finished.account_id != account.account_id {
            return Err(FfiError::invalid(ErrorCode::SyncLoginFailed));
        }
        let restored = read_wrap_version(WrapKind::Passphrase, &logged.finished.wrap_p.0)
            .ok_or(Fail::from(sync::error::SyncError::TamperSuspected { check: sync::error::TamperCheck::Aead }))?;
        let plan = flows::plan_reset(logged.finished.key_epoch, restored, &marks).map_err(Fail::from)?;
        let (new, request) = flows::new_passphrase_start(&typed_new, &name).map_err(Fail::from)?;
        flows::check_reset_passphrase(&plan, &logged.authenticated, new.passphrase(), keep_confirmed)
            .map_err(Fail::from)?;
        let reauth = logged.finished.reauth_token.clone().ok_or(Fail::Code(ErrorCode::SyncServerFailed))?.0;
        let token = token_of(&logged.finished.device_token.0)?;
        let head: HeadResponse = self
            .call(Ok(transport::head(Auth::Device { account_id: account.account_id, device_token: token.expose() })))?;
        check_clock(head.server_time_ms)?;
        let auth = Auth::Reauth { account_id: account.account_id, device_token: token.expose(), reauth_token: &reauth };
        let body = PassphraseStartRequest { registration_request: Bytes(request) };
        let answer: RegistrationStartResponse = self.call(transport::passphrase_start(auth, &body))?;
        let rotation = ResetRotation {
            plan,
            new,
            answer,
            device_id: logged.device_id,
            token,
            reauth,
            expected_epoch: logged.finished.key_epoch,
            wrap_r_version: logged.finished.recovery_key.wrap_r_version,
            marks,
        };
        let key = self.reset_rotation(&mut session, &account, rotation)?;
        self.clear_stopped()?;
        Ok(key)
    }

    /// The server reset entered with the recovery key valid at the restore point (§14.5 step 1,
    /// §21 L2): `/recovery/start` with `intent: reset`, the new registration, `/recovery/finish`
    /// without an upload, then the same reset rotation.
    pub fn reset_server_with_recovery_key(
        &self,
        recovery_key: Vec<u8>,
        new_passphrase: Vec<u8>,
    ) -> Result<Vec<u8>, FfiError> {
        let mut session = self.session()?;
        let typed_key = secret_text(recovery_key)?;
        let typed_new = secret_text(new_passphrase)?;
        let (account, old_file) = self.live_for_reset()?;
        let name = self.account_name().ok_or(Fail::Code(ErrorCode::SyncNotSignedIn))?;
        let marks = marks_for(self.file_marks(account.account_id), &account);
        let (_, auth_r) = flows::recovery_start(&typed_key).map_err(Fail::from)?;
        let body = RecoveryStartRequest {
            account_name: name.clone(),
            recovery_auth: Bytes(auth_r.expose().to_vec()),
            intent: RecoveryIntent::Reset,
            prior_device_token: Some(Bytes(old_file.device_token.expose().to_vec())),
        };
        let started: RecoveryStartResponse = self.call(transport::recovery_start(&body))?;
        if started.account_id != account.account_id {
            return Err(FfiError::invalid(ErrorCode::SyncRecoveryFailed));
        }
        let restored = WrapVersion { version: started.wrap_p_version, generation: started.wrap_p_generation };
        let plan = flows::plan_reset(started.key_epoch, restored, &marks).map_err(Fail::from)?;
        let (new, request) = flows::new_passphrase_start(&typed_new, &name).map_err(Fail::from)?;
        let body = PassphraseStartRequest { registration_request: Bytes(request) };
        let answer: RegistrationStartResponse =
            self.call(transport::passphrase_start_for_recovery(account.account_id, &started.recovery_token.0, &body))?;
        let device_id = random_uuid().map_err(Fail::from)?;
        let body = RecoveryFinishRequest { registration_upload: None, wrap_p: None, device: unnamed_device(device_id) };
        let auth = Auth::Recovery { account_id: account.account_id, recovery_token: &started.recovery_token.0 };
        let finished: RecoveryFinishResponse = self.call(transport::recovery_finish(auth, &body))?;
        let token = token_of(&finished.device_token.0)?;
        let reauth = finished.reauth_token.ok_or(Fail::Code(ErrorCode::SyncServerFailed))?.0;
        let head: HeadResponse = self
            .call(Ok(transport::head(Auth::Device { account_id: account.account_id, device_token: token.expose() })))?;
        check_clock(head.server_time_ms)?;
        let wrap_r_version = read_wrap_version(WrapKind::Recovery, &started.wrap_r.0)
            .ok_or(Fail::from(sync::error::SyncError::TamperSuspected { check: sync::error::TamperCheck::Aead }))?
            .version;
        let rotation = ResetRotation {
            plan,
            new,
            answer,
            device_id,
            token,
            reauth,
            expected_epoch: started.key_epoch,
            wrap_r_version,
            marks,
        };
        let key = self.reset_rotation(&mut session, &account, rotation)?;
        self.clear_stopped()?;
        Ok(key)
    }

    /// The automatic backups in app-private storage, newest first, for the Backup screen.
    pub fn automatic_backups(&self) -> Vec<AutomaticBackupOut> {
        self.backups()
            .into_iter()
            .map(|(path, kind, bytes, _)| AutomaticBackupOut {
                file_name: path.file_name().map(|name| name.to_string_lossy().to_string()).unwrap_or_default(),
                path: path_text(&path),
                kind,
                bytes,
            })
            .collect()
    }

    /// Deletes one automatic backup the user chose (by file name, inside the backup directory).
    pub fn delete_automatic_backup(&self, file_name: String) -> Result<(), FfiError> {
        let found = self
            .backups()
            .into_iter()
            .find(|(path, _, _, _)| path.file_name().is_some_and(|name| name.to_string_lossy() == file_name.as_str()))
            .ok_or(FfiError::invalid(ErrorCode::NotFound))?;
        std::fs::remove_file(found.0).map_err(StoreError::Io)?;
        Ok(())
    }
}
