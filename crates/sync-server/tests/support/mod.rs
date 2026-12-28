//! The contract-test harness (`docs/sync-protocol.md` §19.3): the real server ([`LocalHost`], in
//! memory and over SQLite) driven through its HTTP request and response types, and the real app
//! code as the client (`sync::flows`, `sync::transport`, the `store` sync entry points).
#![allow(dead_code, clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing, clippy::missing_panics_doc)]

use std::collections::BTreeMap;

use chrono::{DateTime, Utc};
use opaque_ke::ksf::Identity;
use rand_core::OsRng;
use rusqlite::Connection;
use serde::de::DeserializeOwned;
use store::error::StoreError;
use store::models::NewExpense;
use store::sync::apply::{apply_sealed_page, PullContext, SealedOp, SealedPage};
use store::sync::outbox::Ack;
use sync::crypto::SecretKey;
use sync::envelope::{encode_header, AeadSealer, OpHeader};
use sync::error::SyncError;
use sync::flows::{self, Authenticated, LoginAnswer, RegistrationAnswer, WrapBase, WrapState};
use sync::keys::{read_wrap_version, seal_wrap, EpochKeys, WrapKind, WrapVersion};
use sync::marks::Marks;
use sync::opaque::{registration_finish_with, registration_start_with, ServerKey};
use sync::recovery::RecoveryKey;
use sync::snapshot::Snapshot;
use sync::snapshot_crypto::{seal_snapshot, SnapshotPlace};
use sync::transport::{self, Auth, HttpRequest, HttpResponse, TransportError};
use sync::wire::{
    AppendRequest, AppendResponse, Bytes, CommitSnapshotRequest, CommitSnapshotResponse, DeviceInfo, DevicesResponse,
    HeadResponse, LoginFinishRequest, LoginFinishResponse, LoginIntent, LoginStartRequest, LoginStartResponse,
    PassphraseStartRequest, PullResponse, ReauthFinishRequest, ReauthFinishResponse, ReauthStartRequest,
    RecoveryFinishRequest, RecoveryFinishResponse, RecoveryIntent, RecoveryStartRequest, RecoveryStartResponse,
    RegisterFinishRequest, RegisterFinishResponse, RegisterStartRequest, RegistrationStartResponse, RotateRequest,
    RotateResponse, StageSnapshotRequest, StageSnapshotResponse, WireError,
};
use sync_server::constants::{MAX_BATCH_OPS, PULL_PAGE_MAX};
use sync_server::local::{Backend, LocalHost};
use sync_server::opaque::OpaqueSetup;
use sync_server::Uuid;
use zone::DeviceZone;

/// The server clock at the start of every test: 2026-11-14T03:04:05Z.
pub const T0: &str = "2026-11-14T03:04:05+00:00";
pub const PHONE_IP: &str = "203.0.113.10";
pub const TABLET_IP: &str = "203.0.113.20";
pub const LAPTOP_IP: &str = "203.0.113.30";
pub const OUTSIDER_IP: &str = "198.51.100.66";
pub const PASSPHRASE: &str = "lighthouse keepers count waves at dusk";
pub const NEW_PASSPHRASE: &str = "orchards bloom quietly under a copper moon";
pub const MANILA: &str = "Asia/Manila";

pub fn t0_ms() -> u64 {
    u64::try_from(T0.parse::<DateTime<Utc>>().unwrap().timestamp_millis()).unwrap()
}

/// Every storage the contract suite runs against.
pub fn backends() -> [Backend; 2] {
    [Backend::Memory, Backend::Sqlite]
}

/// The storages of [`backends`], plus the Worker under `wrangler dev` when `AKON_SYNC_WORKER`
/// (`host:port`) and `AKON_SYNC_WORKER_KEY` (its public key in hex) are set: the clock-free
/// contract cases run on all of them (§19.3, gate B L3).
pub fn servers_everywhere() -> Vec<Server> {
    let mut servers: Vec<Server> = backends().into_iter().map(Server::new).collect();
    if let (Ok(address), Ok(hex)) = (std::env::var("AKON_SYNC_WORKER"), std::env::var("AKON_SYNC_WORKER_KEY")) {
        let key: Vec<u8> =
            (0..hex.len()).step_by(2).map(|start| u8::from_str_radix(&hex[start..start + 2], 16).unwrap()).collect();
        servers.push(Server::remote(&address, ServerKey(key.try_into().unwrap())));
    }
    servers
}

/// A Worker under `wrangler dev`, shared by every test of a run: each [`Server`] gives its account
/// names its own suffix and its client addresses fresh values, so the cases never meet each
/// other's accounts or rate buckets.
pub struct Remote {
    pub address: String,
    suffix: String,
    addresses: std::cell::RefCell<BTreeMap<String, String>>,
    /// `AKON_SYNC_INVITE_COMMAND`: a shell command that prints one fresh invite code, for a server
    /// whose registration is `invite` (the self-hosted server, ADR 0031). Every `register/start`
    /// gets a new code; a `register/finish` reuses its name's last one.
    invite_command: Option<String>,
    invites: std::cell::RefCell<BTreeMap<String, String>>,
}

impl Remote {
    fn name(&self, request: &HttpRequest) -> HttpRequest {
        let mut renamed = request.clone();
        if let Ok(serde_json::Value::Object(mut body)) = serde_json::from_slice::<serde_json::Value>(&request.body) {
            if let Some(serde_json::Value::String(name)) = body.get("account_name").cloned() {
                body.insert("account_name".into(), serde_json::Value::String(format!("{name}{}", self.suffix)));
                renamed.body = serde_json::to_vec(&body).unwrap();
            }
        }
        renamed
    }

    /// `request` with an invite code, when the server needs one and the request is a registration.
    fn invited(&self, request: HttpRequest) -> HttpRequest {
        let Some(command) = &self.invite_command else {
            return request;
        };
        let starting = request.path == sync::wire::path::REGISTER_START;
        if !starting && request.path != sync::wire::path::REGISTER_FINISH {
            return request;
        }
        let name = serde_json::from_slice::<serde_json::Value>(&request.body)
            .ok()
            .and_then(|body| body.get("account_name").and_then(|name| name.as_str().map(str::to_string)))
            .unwrap_or_default();
        let mut invites = self.invites.borrow_mut();
        if starting || !invites.contains_key(&name) {
            let output = std::process::Command::new("sh").arg("-c").arg(command).output().unwrap();
            assert!(output.status.success(), "the invite command failed: {}", String::from_utf8_lossy(&output.stderr));
            invites.insert(name.clone(), String::from_utf8(output.stdout).unwrap().trim().to_string());
        }
        let mut invited = request;
        invited.headers.push((sync::wire::header::INVITE.to_string(), invites[&name].clone()));
        invited
    }

    fn address(&self, ip: &str) -> String {
        let mut addresses = self.addresses.borrow_mut();
        let next = addresses.len();
        addresses
            .entry(ip.to_string())
            .or_insert_with(|| {
                let bytes = random_uuid().into_bytes();
                format!("10.{}.{}.{}", bytes[0], bytes[1], next % 250)
            })
            .clone()
    }
}

/// The server under test and the key the client pins: in process, or a Worker under
/// `wrangler dev` (then `host` is unused and the server keeps its own clock).
pub struct Server {
    pub host: LocalHost,
    pub key: ServerKey,
    pub remote: Option<Remote>,
}

impl Server {
    pub fn new(backend: Backend) -> Self {
        let setup = OpaqueSetup::generate(&mut OsRng);
        let key = ServerKey(setup.public_key());
        Self { host: LocalHost::new(backend, setup, t0_ms()), key, remote: None }
    }

    /// The Worker at `address` (`host:port`, plain HTTP on the loopback) with the pinned `key`.
    pub fn remote(address: &str, key: ServerKey) -> Self {
        let unused = OpaqueSetup::generate(&mut OsRng);
        let suffix: String =
            random_uuid().simple().to_string().chars().filter(char::is_ascii_lowercase).take(6).collect();
        let remote = Remote {
            address: address.to_string(),
            suffix: format!("x{suffix}"),
            addresses: Default::default(),
            invite_command: std::env::var("AKON_SYNC_INVITE_COMMAND").ok(),
            invites: Default::default(),
        };
        Self { host: LocalHost::new(Backend::Memory, unused, t0_ms()), key, remote: Some(remote) }
    }

    pub fn send(&self, request: &HttpRequest, ip: &str) -> HttpResponse {
        match &self.remote {
            Some(worker) => remote::send(&worker.address, &worker.invited(worker.name(request)), &worker.address(ip)),
            None => self.host.send(request, ip),
        }
    }

    pub fn at(&self) -> DateTime<Utc> {
        DateTime::from_timestamp_millis(i64::try_from(self.host.now()).unwrap()).unwrap()
    }
}

/// A minimal HTTP/1.1 client for `wrangler dev` (tests only; no new dependency).
mod remote {
    use std::io::{Read, Write};
    use std::net::TcpStream;

    use sync::transport::{HttpRequest, HttpResponse};
    use sync::wire::header;

    pub fn send(address: &str, request: &HttpRequest, ip: &str) -> HttpResponse {
        let mut head = format!(
            "{} {} HTTP/1.1\r\nhost: {address}\r\nconnection: close\r\n",
            request.method.as_str(),
            request.path
        );
        for (name, value) in &request.headers {
            head.push_str(&format!("{name}: {value}\r\n"));
        }
        head.push_str(&format!("{}: {ip}\r\ncontent-length: {}\r\n\r\n", header::CLIENT_IP, request.body.len()));
        let mut stream = TcpStream::connect(address).unwrap();
        stream.write_all(head.as_bytes()).unwrap();
        stream.write_all(&request.body).unwrap();
        let mut raw = Vec::new();
        let mut buffer = [0u8; 16_384];
        while !complete(&raw) {
            let read = stream.read(&mut buffer).unwrap();
            if read == 0 {
                break;
            }
            raw.extend_from_slice(&buffer[..read]);
        }
        parse(&raw)
    }

    /// Whether `raw` holds a whole response (the Worker may keep the connection open).
    fn complete(raw: &[u8]) -> bool {
        let Some(split) = raw.windows(4).position(|window| window == b"\r\n\r\n") else {
            return false;
        };
        let head = String::from_utf8_lossy(&raw[..split]).to_ascii_lowercase();
        let body = &raw[split + 4..];
        if head.contains("transfer-encoding: chunked") {
            return body.ends_with(b"0\r\n\r\n");
        }
        let length = head
            .split("\r\n")
            .find_map(|line| line.strip_prefix("content-length:"))
            .map_or(0, |value| value.trim().parse::<usize>().unwrap());
        body.len() >= length
    }

    fn parse(raw: &[u8]) -> HttpResponse {
        let split = raw.windows(4).position(|window| window == b"\r\n\r\n").unwrap();
        let head = std::str::from_utf8(&raw[..split]).unwrap();
        let mut lines = head.split("\r\n");
        let status = lines.next().unwrap().split(' ').nth(1).unwrap().parse().unwrap();
        let headers: Vec<(String, String)> = lines
            .filter_map(|line| line.split_once(':'))
            .map(|(name, value)| (name.trim().to_ascii_lowercase(), value.trim().to_string()))
            .collect();
        let rest = &raw[split + 4..];
        let chunked = headers.iter().any(|(name, value)| name == "transfer-encoding" && value.contains("chunked"));
        let body = if chunked { dechunk(rest) } else { rest.to_vec() };
        HttpResponse { status, headers, body }
    }

    fn dechunk(mut rest: &[u8]) -> Vec<u8> {
        let mut body = Vec::new();
        loop {
            let line_end = rest.windows(2).position(|window| window == b"\r\n").unwrap();
            let size_text = std::str::from_utf8(&rest[..line_end]).unwrap();
            let size = usize::from_str_radix(size_text.split(';').next().unwrap().trim(), 16).unwrap();
            if size == 0 {
                return body;
            }
            let start = line_end + 2;
            body.extend_from_slice(&rest[start..start + size]);
            rest = &rest[start + size + 2..];
        }
    }
}

fn wire(error: TransportError) -> WireError {
    match error {
        TransportError::Server(error) => error,
        TransportError::Platform { status, .. } => panic!("the platform answered {status} with no wire error"),
        TransportError::BadMessage => panic!("the server answered something that is neither an answer nor an error"),
    }
}

pub fn call<T: DeserializeOwned>(server: &Server, request: &HttpRequest, ip: &str) -> Result<T, WireError> {
    transport::parse_json(&server.send(request, ip)).map_err(wire)
}

pub fn call_empty(server: &Server, request: &HttpRequest, ip: &str) -> Result<(), WireError> {
    transport::parse_empty(&server.send(request, ip)).map_err(wire)
}

pub fn call_bytes(server: &Server, request: &HttpRequest, ip: &str) -> Result<Vec<u8>, WireError> {
    transport::parse_bytes(&server.send(request, ip)).map_err(wire)
}

pub fn device_info(device_id: Uuid) -> DeviceInfo {
    DeviceInfo { device_id, name: Bytes(vec![0x4e; 48]) }
}

pub fn random_uuid() -> Uuid {
    sync::crypto::random_uuid().unwrap()
}

// ---------------------------------------------------------------------------------------------
// A cheap session for the shape tests: the app's OPAQUE client code with the identity key
// stretching (the server cannot tell; Argon2id runs only on the client), real wraps.
// ---------------------------------------------------------------------------------------------

#[derive(Debug)]
pub struct Session {
    pub name: String,
    pub account_id: Uuid,
    pub device_id: Uuid,
    pub token: Vec<u8>,
    pub ip: String,
}

impl Session {
    pub fn auth(&self) -> Auth<'_> {
        Auth::Device { account_id: self.account_id, device_token: &self.token }
    }

    pub fn reauthed<'a>(&'a self, reauth: &'a [u8]) -> Auth<'a> {
        Auth::Reauth { account_id: self.account_id, device_token: &self.token, reauth_token: reauth }
    }
}

pub fn test_wraps(account_id: Uuid, epoch: u32, wrap_p: WrapVersion, wrap_r_version: u32) -> (Vec<u8>, Vec<u8>) {
    let data_key = SecretKey::random().unwrap();
    let wrap_key = SecretKey::random().unwrap();
    let passphrase_wrap = seal_wrap(WrapKind::Passphrase, &wrap_key, account_id, epoch, wrap_p, &data_key).unwrap();
    let version = WrapVersion { version: wrap_r_version, generation: 0 };
    let recovery_wrap = seal_wrap(WrapKind::Recovery, &wrap_key, account_id, epoch, version, &data_key).unwrap();
    (passphrase_wrap, recovery_wrap)
}

/// A registration upload for `passphrase` under `name` (identity key stretching).
pub fn cheap_registration(
    server: &Server,
    name: &str,
    passphrase: &str,
    start: impl FnOnce(Vec<u8>) -> Result<RegistrationStartResponse, WireError>,
) -> Result<Vec<u8>, WireError> {
    let (state, request) = registration_start_with::<Identity, _>(&mut OsRng, passphrase.as_bytes()).unwrap();
    let answer = start(request)?;
    let _ = name;
    let registered = registration_finish_with::<Identity, _>(
        &mut OsRng,
        state,
        passphrase.as_bytes(),
        &answer.registration_response.0,
        &server.key,
        None,
    )
    .unwrap();
    Ok(registered.upload)
}

pub fn cheap_sign_up(server: &Server, name: &str, ip: &str) -> Result<Session, WireError> {
    let upload = cheap_registration(server, name, PASSPHRASE, |request| {
        let body = RegisterStartRequest { account_name: name.into(), registration_request: Bytes(request) };
        call(server, &transport::register_start(&body).unwrap(), ip)
    })?;
    let account_id = random_uuid();
    let device_id = random_uuid();
    let (wrap_p, wrap_r) = test_wraps(account_id, 1, WrapVersion { version: 1, generation: 1 }, 1);
    let body = RegisterFinishRequest {
        account_id,
        account_name: name.into(),
        registration_upload: Bytes(upload),
        wrap_p: Bytes(wrap_p),
        wrap_r: Bytes(wrap_r),
        recovery_auth_hash: Bytes(vec![0x11; 32]),
        ksf_version: 1,
        device: device_info(device_id),
    };
    let answer: RegisterFinishResponse = call(server, &transport::register_finish(&body).unwrap(), ip)?;
    Ok(Session { name: name.into(), account_id, device_id, token: answer.device_token.0, ip: ip.into() })
}

pub fn cheap_login_start(
    server: &Server,
    name: &str,
    passphrase: &str,
    intent: LoginIntent,
    prior: Option<&[u8]>,
    ip: &str,
) -> Result<(opaque_login::State, LoginStartResponse), WireError> {
    let (state, request) = sync::opaque::login_start_with::<Identity, _>(&mut OsRng, passphrase.as_bytes()).unwrap();
    let body = LoginStartRequest {
        account_name: name.into(),
        credential_request: Bytes(request),
        intent,
        prior_device_token: prior.map(|token| Bytes(token.to_vec())),
    };
    let answer: LoginStartResponse = call(server, &transport::login_start(&body).unwrap(), ip)?;
    Ok((opaque_login::State(state, passphrase.to_string()), answer))
}

pub mod opaque_login {
    pub struct State(pub sync::opaque::LoginState<opaque_ke::ksf::Identity>, pub String);
}

/// The client's `credential_finalization`, or `None` when the client itself refuses (a wrong
/// passphrase fails the client's proof check before anything is sent).
pub fn cheap_finalization(server: &Server, state: opaque_login::State, answer: &LoginStartResponse) -> Option<Vec<u8>> {
    sync::opaque::login_finish_with::<Identity, _>(
        &mut OsRng,
        state.0,
        state.1.as_bytes(),
        &answer.credential_response.0,
        &server.key,
        sync::opaque::OPAQUE_CONTEXT,
        None,
    )
    .ok()
    .map(|done| done.finalization)
}

pub fn cheap_login(
    server: &Server,
    name: &str,
    passphrase: &str,
    intent: LoginIntent,
    prior: Option<&[u8]>,
    ip: &str,
) -> Result<(Session, LoginFinishResponse), WireError> {
    let (state, answer) = cheap_login_start(server, name, passphrase, intent, prior, ip)?;
    let finalization = cheap_finalization(server, state, &answer).unwrap_or_else(|| vec![0; 64]);
    let device_id = random_uuid();
    let body = LoginFinishRequest {
        login_id: answer.login_id,
        credential_finalization: Bytes(finalization),
        device: device_info(device_id),
    };
    let finished: LoginFinishResponse = call(server, &transport::login_finish(&body).unwrap(), ip)?;
    let session = Session {
        name: name.into(),
        account_id: finished.account_id,
        device_id,
        token: finished.device_token.0.clone(),
        ip: ip.into(),
    };
    Ok((session, finished))
}

pub fn cheap_reauth(server: &Server, session: &Session, passphrase: &str) -> Result<ReauthFinishResponse, WireError> {
    let (state, request) = sync::opaque::login_start_with::<Identity, _>(&mut OsRng, passphrase.as_bytes()).unwrap();
    let body = ReauthStartRequest { credential_request: Bytes(request) };
    let answer: LoginStartResponse =
        call(server, &transport::reauth_start(session.auth(), &body).unwrap(), &session.ip)?;
    let finalization = cheap_finalization(server, opaque_login::State(state, passphrase.into()), &answer)
        .unwrap_or_else(|| vec![0; 64]);
    let body = ReauthFinishRequest { login_id: answer.login_id, credential_finalization: Bytes(finalization) };
    call(server, &transport::reauth_finish(session.auth(), &body).unwrap(), &session.ip)
}

/// An envelope of the right shape (the server never opens one): header, then a body of the
/// padding class `bucket` plus the tag.
pub fn envelope(session: &Session, op_id: Uuid, device_seq: u64, key_epoch: u32, bucket: usize) -> Vec<u8> {
    let header = OpHeader {
        format_version: 1,
        account_id: session.account_id,
        op_id,
        device_id: session.device_id,
        device_seq,
        key_epoch,
    };
    let body_len = bucket + 16;
    let mut bytes = encode_header(&header, u32::try_from(body_len).unwrap(), &[7; 24]);
    bytes.extend(std::iter::repeat_n(0xab, body_len));
    bytes
}

pub fn append(
    server: &Server,
    session: &Session,
    base_seq: u64,
    envelopes: Vec<Vec<u8>>,
) -> Result<AppendResponse, WireError> {
    let body = AppendRequest { base_seq, envelopes: envelopes.into_iter().map(Bytes).collect() };
    call(server, &transport::append(session.auth(), &body).unwrap(), &session.ip)
}

pub fn head(server: &Server, session: &Session) -> Result<HeadResponse, WireError> {
    call(server, &transport::head(session.auth()), &session.ip)
}

pub fn pull(server: &Server, session: &Session, after: u64) -> Result<PullResponse, WireError> {
    call(server, &transport::pull(session.auth(), after, 1_000), &session.ip)
}

/// Stages a snapshot of `chunks` and uploads them; returns its id.
pub fn upload(
    server: &Server,
    auth: Auth<'_>,
    ip: &str,
    key_epoch: u32,
    base_seq: u64,
    chunks: &[Vec<u8>],
) -> Result<Uuid, WireError> {
    let total_bytes = chunks.iter().map(|chunk| chunk.len() as u64).sum();
    let chunk_count = u32::try_from(chunks.len()).unwrap();
    let body = StageSnapshotRequest { key_epoch, base_seq, chunk_count, total_bytes };
    let staged: StageSnapshotResponse = call(server, &transport::stage_snapshot(auth, &body).unwrap(), ip)?;
    for (index, chunk) in (0u32..).zip(chunks) {
        call_empty(server, &transport::put_chunk(auth, staged.snapshot_id, index, chunk), ip)?;
    }
    Ok(staged.snapshot_id)
}

pub fn commit(
    server: &Server,
    session: &Session,
    snapshot_id: Uuid,
    prev: Option<Uuid>,
) -> Result<CommitSnapshotResponse, WireError> {
    let body = CommitSnapshotRequest { prev_snapshot_id: prev.unwrap_or_else(Uuid::nil) };
    call(server, &transport::commit_snapshot(session.auth(), snapshot_id, &body).unwrap(), &session.ip)
}

// ---------------------------------------------------------------------------------------------
// A real device: Argon2id OPAQUE, real wraps and DK, a real store with the sealed entry points.
// ---------------------------------------------------------------------------------------------

#[derive(Debug)]
pub enum Failure {
    Wire(WireError),
    Store(StoreError),
}

impl Failure {
    pub fn wire(&self) -> Option<&WireError> {
        match self {
            Self::Wire(error) => Some(error),
            Self::Store(_) => None,
        }
    }

    pub fn sync(&self) -> Option<SyncError> {
        match self {
            Self::Store(StoreError::Sync(error)) => Some(*error),
            _ => None,
        }
    }
}

impl From<WireError> for Failure {
    fn from(error: WireError) -> Self {
        Self::Wire(error)
    }
}

impl From<StoreError> for Failure {
    fn from(error: StoreError) -> Self {
        Self::Store(error)
    }
}

impl From<SyncError> for Failure {
    fn from(error: SyncError) -> Self {
        Self::Store(StoreError::Sync(error))
    }
}

pub fn mem() -> Connection {
    let conn = Connection::open_in_memory().unwrap();
    conn.execute_batch("PRAGMA foreign_keys=ON;").unwrap();
    store::db::migrate(&conn, T0.parse().unwrap()).unwrap();
    conn
}

pub fn zone() -> DeviceZone {
    DeviceZone::parse(MANILA).unwrap()
}

pub struct Device {
    pub conn: Connection,
    pub name: String,
    pub account_id: Uuid,
    pub device_id: Uuid,
    pub token: Vec<u8>,
    pub data_keys: BTreeMap<u32, SecretKey>,
    pub marks: Marks,
    pub ip: String,
}

/// What a login returned to the device.
pub struct LoggedIn {
    pub finished: LoginFinishResponse,
    pub authenticated: Authenticated,
    pub device_id: Uuid,
}

pub fn real_login(
    server: &Server,
    name: &str,
    passphrase: &str,
    intent: LoginIntent,
    prior: Option<&[u8]>,
    ip: &str,
) -> Result<LoggedIn, Failure> {
    let (login, request) = flows::login_start(passphrase)?;
    let body = LoginStartRequest {
        account_name: name.into(),
        credential_request: Bytes(request),
        intent,
        prior_device_token: prior.map(|token| Bytes(token.to_vec())),
    };
    let answer: LoginStartResponse = call(server, &transport::login_start(&body).unwrap(), ip)?;
    let login_answer =
        LoginAnswer { credential_response: answer.credential_response.0, ksf_version: answer.ksf_version };
    let (finalization, authenticated) = login.finish(&login_answer, &server.key)?;
    let device_id = random_uuid();
    let body = LoginFinishRequest {
        login_id: answer.login_id,
        credential_finalization: Bytes(finalization),
        device: device_info(device_id),
    };
    let finished: LoginFinishResponse = call(server, &transport::login_finish(&body).unwrap(), ip)?;
    Ok(LoggedIn { finished, authenticated, device_id })
}

impl Device {
    pub fn auth(&self) -> Auth<'_> {
        Auth::Device { account_id: self.account_id, device_token: &self.token }
    }

    pub fn epoch(&self) -> u32 {
        store::sync::account::load(&self.conn).unwrap().unwrap().key_epoch
    }

    pub fn pulled_seq(&self) -> u64 {
        store::sync::account::load(&self.conn).unwrap().unwrap().pulled_seq
    }

    pub fn keys(&self, epoch: u32) -> EpochKeys {
        EpochKeys::derive(epoch, &self.data_keys[&epoch]).unwrap()
    }

    /// The register: what convergence compares.
    pub fn register(&self) -> Vec<(String, String, String, i64, String)> {
        let mut statement =
            self.conn.prepare("SELECT kind, id, hlc, deleted, payload FROM sync_entity ORDER BY kind, id").unwrap();
        statement
            .query_map([], |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?, row.get(3)?, row.get(4)?)))
            .unwrap()
            .map(Result::unwrap)
            .collect()
    }

    pub fn expenses(&self) -> i64 {
        self.conn.query_row("SELECT COUNT(*) FROM expenses", [], |row| row.get(0)).unwrap()
    }

    pub fn spend(&mut self, server: &Server, amount: u64) {
        let expense =
            NewExpense { amount_minor: amount, spent_at: "2026-07-07T12:00:00+08:00".into(), ..Default::default() };
        store::write::expenses::create(&mut self.conn, &expense, server.at()).unwrap();
    }

    /// Sign-up (§14.2): the account, then this device's data as the first snapshot.
    pub fn sign_up(server: &Server, name: &str, conn: Connection, ip: &str) -> Result<(Self, RecoveryKey), Failure> {
        let (sign_up, request) = flows::sign_up_start(name, PASSPHRASE)?;
        let body =
            RegisterStartRequest { account_name: sign_up.account_name().into(), registration_request: Bytes(request) };
        let answer: RegistrationStartResponse = call(server, &transport::register_start(&body).unwrap(), ip)?;
        let registration = RegistrationAnswer {
            registration_response: answer.registration_response.0,
            ksf_version: answer.ksf_version,
        };
        let (request, signed) = sign_up.finish(&registration, &server.key)?;
        let body = RegisterFinishRequest {
            account_id: request.account_id,
            account_name: request.account_name.clone(),
            registration_upload: Bytes(request.registration_upload),
            wrap_p: Bytes(request.wrap_p),
            wrap_r: Bytes(request.wrap_r),
            recovery_auth_hash: Bytes(request.recovery_auth_hash.to_vec()),
            ksf_version: request.ksf_version,
            device: device_info(request.device_id),
        };
        let finished: RegisterFinishResponse = call(server, &transport::register_finish(&body).unwrap(), ip)?;
        let mut device = Self {
            conn,
            name: request.account_name,
            account_id: signed.account_id,
            device_id: signed.device_id,
            token: finished.device_token.0,
            data_keys: BTreeMap::from([(1, signed.data_key.clone())]),
            marks: signed.marks,
            ip: ip.into(),
        };
        store::sync::account::sign_up(&mut device.conn, device.account_id, device.device_id, server.at())?;
        device.compact(server)?;
        Ok((device, signed.recovery_key))
    }

    /// Seals and stages `snapshot` at its epoch and base; returns the staged id.
    fn stage(&self, server: &Server, auth: Auth<'_>, snapshot: &Snapshot) -> Result<Uuid, Failure> {
        let keys = self.keys(snapshot.key_epoch);
        let mut place = SnapshotPlace {
            account_id: self.account_id,
            snapshot_id: Uuid::nil(),
            key_epoch: snapshot.key_epoch,
            base_seq: snapshot.base_seq,
        };
        let sizes: Vec<u64> = seal_snapshot(&keys, &place, snapshot)?.iter().map(|chunk| chunk.len() as u64).collect();
        let body = StageSnapshotRequest {
            key_epoch: snapshot.key_epoch,
            base_seq: snapshot.base_seq,
            chunk_count: u32::try_from(sizes.len()).unwrap(),
            total_bytes: sizes.iter().sum(),
        };
        let staged: StageSnapshotResponse = call(server, &transport::stage_snapshot(auth, &body).unwrap(), &self.ip)?;
        place.snapshot_id = staged.snapshot_id;
        for (index, chunk) in (0u32..).zip(seal_snapshot(&keys, &place, snapshot)?) {
            call_empty(server, &transport::put_chunk(auth, staged.snapshot_id, index, &chunk), &self.ip)?;
        }
        Ok(staged.snapshot_id)
    }

    /// Writes a snapshot of the register and commits it (§11).
    pub fn compact(&mut self, server: &Server) -> Result<CommitSnapshotResponse, Failure> {
        let snapshot = store::sync::snapshot::build(&self.conn, false)?;
        let id = self.stage(server, self.auth(), &snapshot)?;
        let prev = store::sync::account::load(&self.conn)?
            .and_then(|account| account.snapshot_id)
            .and_then(|text| Uuid::try_parse(&text).ok())
            .unwrap_or_else(Uuid::nil);
        let body = CommitSnapshotRequest { prev_snapshot_id: prev };
        let committed: CommitSnapshotResponse =
            call(server, &transport::commit_snapshot(self.auth(), id, &body).unwrap(), &self.ip)?;
        store::sync::snapshot::committed(&mut self.conn, &id.to_string(), &snapshot)?;
        Ok(committed)
    }

    /// The current snapshot through the app's download (§11 Loading), which starts over when a
    /// newer snapshot replaces it midway.
    fn current_snapshot(&self, server: &Server) -> Result<(SnapshotPlace, Vec<Vec<u8>>), Failure> {
        let mut download = transport::SnapshotDownload::new();
        let transport::DownloadedSnapshot { current, chunks } = loop {
            let answer = server.send(&download.request(self.auth()), &self.ip);
            if let Some(done) = download.answer(&answer).map_err(wire)? {
                break done;
            }
        };
        let place = SnapshotPlace {
            account_id: self.account_id,
            snapshot_id: current.snapshot_id,
            key_epoch: current.key_epoch,
            base_seq: current.base_seq,
        };
        Ok((place, chunks))
    }

    /// Sign-in on another device (§14.3): a join that replaces this device's (empty) data.
    pub fn join(server: &Server, name: &str, passphrase: &str, ip: &str) -> Result<Self, Failure> {
        let logged = real_login(server, name, passphrase, LoginIntent::SignIn, None, ip)?;
        let wrap = WrapState {
            account_id: logged.finished.account_id,
            key_epoch: logged.finished.key_epoch,
            wrap_p: logged.finished.wrap_p.0.clone(),
        };
        let unwrapped = logged.authenticated.unwrap_data_key(&wrap, &Marks::default())?;
        let mut device = Self {
            conn: mem(),
            name: name.into(),
            account_id: logged.finished.account_id,
            device_id: logged.device_id,
            token: logged.finished.device_token.0,
            data_keys: BTreeMap::from([(unwrapped.key_epoch, unwrapped.data_key.clone())]),
            marks: unwrapped.marks,
            ip: ip.into(),
        };
        let (place, chunks) = device.current_snapshot(server)?;
        let zone = zone();
        let context = PullContext { zone: &zone, revoked: Vec::new(), at_head: false };
        let keys = device.keys(place.key_epoch);
        let (_, marks) = store::sync::snapshot::join_sealed(
            &mut device.conn,
            device.account_id,
            device.device_id,
            &chunks,
            &place,
            &keys,
            &device.marks,
            &context,
            server.at(),
        )?;
        device.marks = marks;
        device.pull(server)?;
        Ok(device)
    }

    pub fn pull(&mut self, server: &Server) -> Result<(), Failure> {
        let zone = zone();
        loop {
            let response =
                server.send(&transport::pull(self.auth(), self.pulled_seq(), PULL_PAGE_MAX as u32), &self.ip);
            let page: PullResponse = match transport::parse_json(&response).map_err(wire) {
                Ok(page) => page,
                Err(WireError::CursorCompacted { .. }) => {
                    let (place, chunks) = self.current_snapshot(server)?;
                    let context = PullContext { zone: &zone, revoked: Vec::new(), at_head: false };
                    let keys = self.keys(place.key_epoch.min(self.epoch()));
                    let (_, marks) = store::sync::snapshot::load_sealed(
                        &mut self.conn,
                        &chunks,
                        &place,
                        &keys,
                        &self.marks,
                        &context,
                        server.at(),
                    )?;
                    self.marks = marks;
                    continue;
                }
                Err(error) => return Err(error.into()),
            };
            let ops: Vec<SealedOp> =
                page.ops.iter().map(|op| SealedOp { seq: op.seq, envelope: op.envelope.0.clone() }).collect();
            let sealed = SealedPage { ops: &ops, head_seq: page.head_seq };
            let context = PullContext { zone: &zone, revoked: Vec::new(), at_head: !page.more };
            let sealer = AeadSealer::new(self.keys(self.epoch()));
            let (_, marks) = apply_sealed_page(&mut self.conn, &sealed, &sealer, &self.marks, &context, server.at())?;
            self.marks = marks;
            if !page.more {
                return Ok(());
            }
        }
    }

    pub fn push(&mut self, server: &Server) -> Result<(), Failure> {
        loop {
            let sealer = AeadSealer::new(self.keys(self.epoch()));
            let envelopes = store::sync::outbox::sealed_pending(&self.conn, MAX_BATCH_OPS, &sealer)?;
            if envelopes.is_empty() {
                return Ok(());
            }
            let body =
                AppendRequest { base_seq: self.pulled_seq(), envelopes: envelopes.into_iter().map(Bytes).collect() };
            match call::<AppendResponse>(server, &transport::append(self.auth(), &body).unwrap(), &self.ip) {
                Ok(answer) => {
                    let acks: Vec<Ack> = answer
                        .accepted
                        .iter()
                        .map(|accepted| Ack { op_id: accepted.op_id, seq: accepted.seq })
                        .collect();
                    store::sync::outbox::acknowledge(&mut self.conn, &acks)?;
                }
                Err(WireError::HeadMoved { .. }) => self.pull(server)?,
                Err(error) => return Err(error.into()),
            }
        }
    }

    pub fn sync(&mut self, server: &Server) -> Result<(), Failure> {
        self.pull(server)?;
        self.push(server)?;
        self.pull(server)
    }

    pub fn head(&self, server: &Server) -> Result<HeadResponse, WireError> {
        call(server, &transport::head(self.auth()), &self.ip)
    }

    pub fn devices(&self, server: &Server) -> Result<DevicesResponse, WireError> {
        call(server, &transport::devices(self.auth()), &self.ip)
    }

    /// A fresh re-auth (§14.4); the reauth token and what the login unlocked.
    pub fn reauth(
        &mut self,
        server: &Server,
        passphrase: &str,
    ) -> Result<(ReauthFinishResponse, Authenticated), Failure> {
        let (login, request) = flows::login_start(passphrase)?;
        let body = ReauthStartRequest { credential_request: Bytes(request) };
        let answer: LoginStartResponse = call(server, &transport::reauth_start(self.auth(), &body).unwrap(), &self.ip)?;
        let login_answer =
            LoginAnswer { credential_response: answer.credential_response.0, ksf_version: answer.ksf_version };
        let (finalization, authenticated) = login.finish(&login_answer, &server.key)?;
        let body = ReauthFinishRequest { login_id: answer.login_id, credential_finalization: Bytes(finalization) };
        let finished: ReauthFinishResponse =
            call(server, &transport::reauth_finish(self.auth(), &body).unwrap(), &self.ip)?;
        let wrap =
            WrapState { account_id: self.account_id, key_epoch: finished.key_epoch, wrap_p: finished.wrap_p.0.clone() };
        let unwrapped = authenticated.unwrap_data_key(&wrap, &self.marks)?;
        self.marks = unwrapped.marks;
        Ok((finished, authenticated))
    }

    pub fn revoke(&mut self, server: &Server, passphrase: &str, device_id: Uuid) -> Result<(), Failure> {
        let (finished, _) = self.reauth(server, passphrase)?;
        let auth = Auth::Reauth {
            account_id: self.account_id,
            device_token: &self.token,
            reauth_token: &finished.reauth_token.0,
        };
        Ok(call_empty(server, &transport::revoke_device(auth, device_id), &self.ip)?)
    }

    /// Key rotation (§14.5): re-auth, revoke the others, sync, a new DK and recovery key, the clamp,
    /// a snapshot at `e + 1` at the head, then `/keys/rotate`.
    pub fn rotate(&mut self, server: &Server, passphrase: &str) -> Result<RecoveryKey, Failure> {
        let (finished, authenticated) = self.reauth(server, passphrase)?;
        let reauth = finished.reauth_token.0.clone();
        for listed in self.devices(server)?.devices.iter().filter(|listed| !listed.current) {
            let auth = Auth::Reauth { account_id: self.account_id, device_token: &self.token, reauth_token: &reauth };
            call_empty(server, &transport::revoke_device(auth, listed.device_id), &self.ip)?;
        }
        self.sync(server)?;
        let wrap =
            WrapState { account_id: self.account_id, key_epoch: finished.key_epoch, wrap_p: finished.wrap_p.0.clone() };
        let unwrapped = authenticated.unwrap_data_key(&wrap, &self.marks)?;
        let (request, rotated) = flows::rotate(&authenticated, &unwrapped, finished.recovery_key.wrap_r_version)?;
        store::sync::rotation::clamp(&mut self.conn, server.at())?;
        let head_seq = self.head(server)?.head_seq;
        let mut snapshot = store::sync::snapshot::build(&self.conn, true)?;
        snapshot.key_epoch = rotated.key_epoch;
        snapshot.base_seq = head_seq;
        self.data_keys.insert(rotated.key_epoch, rotated.data_key.clone());
        let auth = Auth::Reauth { account_id: self.account_id, device_token: &self.token, reauth_token: &reauth };
        let snapshot_id = self.stage(server, auth, &snapshot)?;
        let body = RotateRequest {
            expected_epoch: request.expected_epoch,
            new_epoch: request.new_epoch,
            reset: false,
            epoch_mark: self.marks.key_epoch,
            wrap_p: Bytes(request.wrap_p),
            wrap_r: Bytes(request.wrap_r),
            recovery_auth_hash: Bytes(request.recovery_auth_hash.to_vec()),
            snapshot_id,
            registration_upload: None,
        };
        let _: RotateResponse = call(server, &transport::rotate(auth, &body).unwrap(), &self.ip)?;
        store::sync::rotation::rotated(&mut self.conn, rotated.key_epoch, &snapshot_id.to_string(), head_seq)?;
        self.marks = rotated.marks;
        self.marks.raise_snapshot(rotated.key_epoch, head_seq);
        Ok(rotated.recovery_key)
    }

    /// A server reset from this device (§14.5): a reset login with the passphrase the server knows,
    /// a new registration, a new DK at `max(server epoch, epoch mark) + 1`, the clamp, this register
    /// as the snapshot at the server's head, `/keys/rotate` with `reset: true`.
    pub fn reset(
        &mut self,
        server: &Server,
        login_passphrase: &str,
        new_passphrase: &str,
        keep_confirmed: bool,
    ) -> Result<RecoveryKey, Failure> {
        let logged = real_login(server, &self.name, login_passphrase, LoginIntent::Reset, Some(&self.token), &self.ip)?;
        let restored = read_wrap_version(WrapKind::Passphrase, &logged.finished.wrap_p.0).unwrap();
        let plan = flows::plan_reset(logged.finished.key_epoch, restored, &self.marks)?;
        let (new, request) = flows::new_passphrase_start(new_passphrase, &self.name)?;
        flows::check_reset_passphrase(&plan, &logged.authenticated, new.passphrase(), keep_confirmed)?;
        let reauth = logged.finished.reauth_token.clone().unwrap().0;
        let token = logged.finished.device_token.0.clone();
        let auth = Auth::Reauth { account_id: self.account_id, device_token: &token, reauth_token: &reauth };
        let body = PassphraseStartRequest { registration_request: Bytes(request) };
        let answer: RegistrationStartResponse =
            call(server, &transport::passphrase_start(auth, &body).unwrap(), &self.ip)?;
        let rotation = ResetRotation {
            plan,
            new,
            answer,
            device_id: logged.device_id,
            token,
            reauth,
            expected_epoch: logged.finished.key_epoch,
            wrap_r_version: logged.finished.recovery_key.wrap_r_version,
        };
        self.reset_rotation(server, rotation)
    }

    /// A server reset entered with the recovery key instead of a passphrase login (§14.5 step 1,
    /// §21 L2): `/recovery/start` with `intent: reset`, the new registration through
    /// `/passphrase/start` with the recovery token, `/recovery/finish` with no upload, then the
    /// same reset rotation. A recovery has no login passphrase, so the reused-passphrase rule of
    /// `check_reset_passphrase` does not apply.
    pub fn reset_with_recovery_key(
        &mut self,
        server: &Server,
        recovery_key: &str,
        new_passphrase: &str,
    ) -> Result<RecoveryKey, Failure> {
        let (_, auth_r) = flows::recovery_start(recovery_key)?;
        let body = RecoveryStartRequest {
            account_name: self.name.clone(),
            recovery_auth: Bytes(auth_r.expose().to_vec()),
            intent: RecoveryIntent::Reset,
            prior_device_token: Some(Bytes(self.token.clone())),
        };
        let started: RecoveryStartResponse = call(server, &transport::recovery_start(&body).unwrap(), &self.ip)?;
        let restored = WrapVersion { version: started.wrap_p_version, generation: started.wrap_p_generation };
        let plan = flows::plan_reset(started.key_epoch, restored, &self.marks)?;
        let (new, request) = flows::new_passphrase_start(new_passphrase, &self.name)?;
        let body = PassphraseStartRequest { registration_request: Bytes(request) };
        let answer: RegistrationStartResponse = call(
            server,
            &transport::passphrase_start_for_recovery(self.account_id, &started.recovery_token.0, &body).unwrap(),
            &self.ip,
        )?;
        let device_id = random_uuid();
        let body = RecoveryFinishRequest { registration_upload: None, wrap_p: None, device: device_info(device_id) };
        let auth = Auth::Recovery { account_id: self.account_id, recovery_token: &started.recovery_token.0 };
        let finished: RecoveryFinishResponse =
            call(server, &transport::recovery_finish(auth, &body).unwrap(), &self.ip)?;
        let wrap_r_version = read_wrap_version(WrapKind::Recovery, &started.wrap_r.0).unwrap().version;
        let rotation = ResetRotation {
            plan,
            new,
            answer,
            device_id,
            token: finished.device_token.0,
            reauth: finished.reauth_token.expect("a reset recovery answers a reauth token").0,
            expected_epoch: started.key_epoch,
            wrap_r_version,
        };
        self.reset_rotation(server, rotation)
    }

    /// The reset rotation (§14.5 steps 3–5) on the reset device row `rotation.device_id`.
    fn reset_rotation(&mut self, server: &Server, rotation: ResetRotation) -> Result<RecoveryKey, Failure> {
        let ResetRotation { plan, new, answer, device_id, token, reauth, expected_epoch, wrap_r_version } = rotation;
        let data_key = SecretKey::random().unwrap();
        let base = WrapBase {
            account_id: self.account_id,
            key_epoch: plan.new_epoch,
            data_key: &data_key,
            replaces: plan.replaces,
        };
        let registration = RegistrationAnswer {
            registration_response: answer.registration_response.0,
            ksf_version: answer.ksf_version,
        };
        let upload = new.finish(&registration, &server.key, &base)?;
        let recovery_key = RecoveryKey::generate().unwrap();
        let wrap_r_version = WrapVersion { version: wrap_r_version + 1, generation: 0 };
        let wrap_r = seal_wrap(
            WrapKind::Recovery,
            &recovery_key.wrap_key().unwrap(),
            self.account_id,
            plan.new_epoch,
            wrap_r_version,
            &data_key,
        )
        .unwrap();
        store::sync::rotation::reset(&mut self.conn, device_id)?;
        self.device_id = device_id;
        self.token = token.clone();
        store::sync::rotation::clamp(&mut self.conn, server.at())?;
        let head_seq = self.head(server)?.head_seq;
        let mut snapshot = store::sync::snapshot::build(&self.conn, true)?;
        snapshot.key_epoch = plan.new_epoch;
        snapshot.base_seq = head_seq;
        self.data_keys.insert(plan.new_epoch, data_key);
        let auth = Auth::Reauth { account_id: self.account_id, device_token: &token, reauth_token: &reauth };
        let snapshot_id = self.stage(server, auth, &snapshot)?;
        let body = RotateRequest {
            expected_epoch,
            new_epoch: plan.new_epoch,
            reset: true,
            epoch_mark: self.marks.key_epoch,
            wrap_p: Bytes(upload.wrap_p),
            wrap_r: Bytes(wrap_r),
            recovery_auth_hash: Bytes(recovery_key.auth_hash().unwrap().to_vec()),
            snapshot_id,
            registration_upload: Some(Bytes(upload.registration_upload)),
        };
        let _: RotateResponse = call(server, &transport::rotate(auth, &body).unwrap(), &self.ip)?;
        store::sync::rotation::rotated(&mut self.conn, plan.new_epoch, &snapshot_id.to_string(), head_seq)?;
        self.marks.raise_wrap_p(plan.new_epoch, upload.wrap_p_version.version, upload.wrap_p_version.generation);
        self.marks.raise_snapshot(plan.new_epoch, head_seq);
        Ok(recovery_key)
    }

    /// Re-join (§14.3) with the passphrase, presenting this device's old token as the prior token.
    pub fn rejoin(&mut self, server: &Server, passphrase: &str) -> Result<(), Failure> {
        let logged = real_login(server, &self.name, passphrase, LoginIntent::SignIn, Some(&self.token), &self.ip)?;
        let wrap = WrapState {
            account_id: logged.finished.account_id,
            key_epoch: logged.finished.key_epoch,
            wrap_p: logged.finished.wrap_p.0.clone(),
        };
        let unwrapped = logged.authenticated.unwrap_data_key(&wrap, &self.marks)?;
        self.marks = unwrapped.marks;
        self.data_keys.insert(unwrapped.key_epoch, unwrapped.data_key.clone());
        self.finish_rejoin(server, logged.device_id, logged.finished.device_token.0)
    }

    fn finish_rejoin(&mut self, server: &Server, device_id: Uuid, token: Vec<u8>) -> Result<(), Failure> {
        store::sync::rejoin::begin(&mut self.conn, self.account_id, device_id)?;
        let old_token = std::mem::replace(&mut self.token, token);
        let result = self.stage_and_complete(server);
        if result.is_err() {
            self.token = old_token;
            return result;
        }
        self.device_id = device_id;
        Ok(())
    }

    fn stage_and_complete(&mut self, server: &Server) -> Result<(), Failure> {
        let (place, chunks) = self.current_snapshot(server)?;
        let keys = self.keys(place.key_epoch);
        self.marks = store::sync::rejoin::stage_sealed_snapshot(&mut self.conn, &chunks, &place, &keys, &self.marks)?;
        loop {
            let after = store::sync::rejoin::staged_seq(&self.conn)?;
            let page: PullResponse =
                call(server, &transport::pull(self.auth(), after, PULL_PAGE_MAX as u32), &self.ip)?;
            let ops: Vec<SealedOp> =
                page.ops.iter().map(|op| SealedOp { seq: op.seq, envelope: op.envelope.0.clone() }).collect();
            let sealed = SealedPage { ops: &ops, head_seq: page.head_seq };
            let sealer = AeadSealer::new(keys.clone());
            self.marks = store::sync::rejoin::stage_sealed_ops(&mut self.conn, &sealed, &sealer, &self.marks)?;
            if !page.more {
                break;
            }
        }
        let zone = zone();
        let context = PullContext { zone: &zone, revoked: Vec::new(), at_head: true };
        store::sync::rejoin::complete(&mut self.conn, &context, server.at())?;
        Ok(())
    }

    /// "Forgot the passphrase" (§14.4): the recovery key opens `W_r`, a new registration and `W_p`,
    /// then this device's local part is a re-join.
    pub fn recover(&mut self, server: &Server, recovery_key: &str, new_passphrase: &str) -> Result<(), Failure> {
        let (recovery, auth_r) = flows::recovery_start(recovery_key)?;
        let body = RecoveryStartRequest {
            account_name: self.name.clone(),
            recovery_auth: Bytes(auth_r.expose().to_vec()),
            intent: RecoveryIntent::Recover,
            prior_device_token: Some(Bytes(self.token.clone())),
        };
        let started: RecoveryStartResponse = call(server, &transport::recovery_start(&body).unwrap(), &self.ip)?;
        let state = flows::RecoveryState {
            account_id: started.account_id,
            key_epoch: started.key_epoch,
            wrap_r: started.wrap_r.0.clone(),
            wrap_p_version: started.wrap_p_version,
            wrap_p_generation: started.wrap_p_generation,
        };
        let (data_key, replaces) = recovery.open(&state, &self.marks)?;
        let (new, request) = flows::new_passphrase_start(new_passphrase, &self.name)?;
        let body = PassphraseStartRequest { registration_request: Bytes(request) };
        let answer: RegistrationStartResponse = call(
            server,
            &transport::passphrase_start_for_recovery(self.account_id, &started.recovery_token.0, &body).unwrap(),
            &self.ip,
        )?;
        let base =
            WrapBase { account_id: self.account_id, key_epoch: started.key_epoch, data_key: &data_key, replaces };
        let registration = RegistrationAnswer {
            registration_response: answer.registration_response.0,
            ksf_version: answer.ksf_version,
        };
        let upload = new.finish(&registration, &server.key, &base)?;
        let device_id = random_uuid();
        let body = RecoveryFinishRequest {
            registration_upload: Some(Bytes(upload.registration_upload)),
            wrap_p: Some(Bytes(upload.wrap_p)),
            device: device_info(device_id),
        };
        let auth = Auth::Recovery { account_id: self.account_id, recovery_token: &started.recovery_token.0 };
        let finished: RecoveryFinishResponse =
            call(server, &transport::recovery_finish(auth, &body).unwrap(), &self.ip)?;
        self.marks.raise_wrap_p(started.key_epoch, upload.wrap_p_version.version, upload.wrap_p_version.generation);
        self.data_keys.insert(started.key_epoch, data_key);
        self.finish_rejoin(server, device_id, finished.device_token.0)
    }

    pub fn delete_account(&mut self, server: &Server, passphrase: &str) -> Result<(), Failure> {
        let (finished, _) = self.reauth(server, passphrase)?;
        let auth = Auth::Reauth {
            account_id: self.account_id,
            device_token: &self.token,
            reauth_token: &finished.reauth_token.0,
        };
        Ok(call_empty(server, &transport::delete_account(auth), &self.ip)?)
    }
}

/// The parts of a reset that come before its rotation.
struct ResetRotation {
    plan: flows::ResetPlan,
    new: flows::NewPassphrase,
    answer: RegistrationStartResponse,
    device_id: Uuid,
    token: Vec<u8>,
    reauth: Vec<u8>,
    expected_epoch: u32,
    wrap_r_version: u32,
}

/// Every device's register is the same.
pub fn assert_converged(devices: &[&Device]) {
    let first = devices[0].register();
    assert!(!first.is_empty(), "nothing to converge on");
    for device in &devices[1..] {
        assert_eq!(device.register(), first, "the registers differ");
    }
}
