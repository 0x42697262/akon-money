//! The Cloudflare host of the sync server (ADR 0029 §5, `docs/sync-protocol.md` §11, §15): a thin
//! adapter, no rules of its own.
//!
//! - The Worker turns a request into `sync::transport::HttpRequest`, runs `sync_server::gateway`
//!   and logs one redacted line per request.
//! - Three SQLite-backed Durable Object classes run the roles, each call in one `transactionSync`:
//!   [`AccountObject`] (one per account that registered), [`NameObject`] and [`AddressObject`]
//!   (each a fixed set of `ROLE_SHARDS` objects that names and client addresses are spread over).
//! - An account's alarm runs every `BACKUP_RETRY_MS`: housekeeping, and once a day the copy of the
//!   account's rows to the private R2 bucket `BACKUPS`.
//!
//! Secrets come only from `wrangler secret put` (`OPAQUE_SERVER_SETUP`); nothing here logs a body,
//! a token, an OPAQUE message or a wrap.

use std::cell::RefCell;
use std::rc::Rc;

use js_sys::{Function, Reflect};
use rand_core::OsRng;
use serde::de::DeserializeOwned;
use serde::{Deserialize, Serialize};
use sync::transport::{HttpRequest, HttpResponse, Method as WireMethod};
use sync::wire::{header, Bytes, WireError};
use sync_server::account::{self, AccountCall, Answer, AuthedCall, Env as RoleEnv};
use sync_server::backup::{self, AccountCaller, CopySink, BACKUP_RETRY_MS};
use sync_server::constants::{Limits, MAX_REQUEST_BODY_BYTES, UNAVAILABLE_RETRY_S};
use sync_server::directory::{self, DirectoryAnswer, DirectoryCall, Limit};
use sync_server::gateway::{self, Context, Host};
use sync_server::invite::{self, InviteAnswer, InviteCall, Registration, INVITE_OBJECT, UNSET_WITHOUT_MINTING};
use sync_server::limiter;
use sync_server::opaque::OpaqueSetup;
use sync_server::sql::{Role, SqlBackend, SqlStore, SqlValue};
use sync_server::storage::{StorageError, Stored};
use uuid::Uuid;
use wasm_bindgen::closure::Closure;
use wasm_bindgen::{JsCast, JsValue};
use worker::{
    console_log, durable_object, event, Date, DurableObject, Env, Headers, Method, Request, RequestInit, Response,
    Result, SqlStorage, SqlStorageValue, State,
};

/// Binding names (wrangler.toml).
const ACCOUNT_BINDING: &str = "ACCOUNT";
const NAME_BINDING: &str = "NAME";
const ADDRESS_BINDING: &str = "ADDRESS";
const INVITE_BINDING: &str = "INVITES";
const BACKUP_BUCKET: &str = "BACKUPS";
const SETUP_SECRET: &str = "OPAQUE_SERVER_SETUP";
/// Optional plain vars that override `Limits`.
const QUOTA_VAR: &str = "ACCOUNT_QUOTA_BYTES";
const OPS_PER_DAY_VAR: &str = "MAX_OPS_PER_DAY";
const DEVICES_VAR: &str = "MAX_DEVICES";
const SNAPSHOT_VAR: &str = "MAX_SNAPSHOT_BYTES";
/// Who may create an account (ADR 0031): `invite` (the default), `first-account` or `closed`.
const REGISTRATION_VAR: &str = "REGISTRATION";
/// Where new Durable Objects are placed (the owner is in the Philippines).
const LOCATION_HINT: &str = "apac";
/// The made-up URL of a call into a Durable Object.
const ROLE_URL: &str = "https://role.internal/call";
/// The header Cloudflare sets with a request's ray id.
const RAY_HEADER: &str = "cf-ray";

fn unavailable() -> WireError {
    WireError::Unavailable { retry_after_s: UNAVAILABLE_RETRY_S }
}

fn now_ms() -> u64 {
    Date::now().as_millis()
}

/// The OPAQUE secret, from `wrangler secret put OPAQUE_SERVER_SETUP` (base64url).
fn setup(env: &Env) -> std::result::Result<OpaqueSetup, WireError> {
    let text = env.secret(SETUP_SECRET).map_err(|_| unavailable())?.to_string();
    Bytes::decode(text.trim()).and_then(|bytes| OpaqueSetup::from_bytes(&bytes)).ok_or_else(unavailable)
}

fn limits(env: &Env) -> Limits {
    let read = |name: &str| env.var(name).ok().and_then(|value| value.to_string().parse::<u64>().ok());
    let defaults = Limits::default();
    Limits {
        account_quota_bytes: read(QUOTA_VAR).unwrap_or(defaults.account_quota_bytes),
        max_ops_per_day: read(OPS_PER_DAY_VAR).unwrap_or(defaults.max_ops_per_day),
        max_devices: read(DEVICES_VAR).and_then(|value| u32::try_from(value).ok()).unwrap_or(defaults.max_devices),
        max_snapshot_bytes: read(SNAPSHOT_VAR).unwrap_or(defaults.max_snapshot_bytes),
    }
}

/// The configured registration mode, read once per request. An unset one is closed: the Worker
/// cannot mint invites yet, so `invite` would ask for codes nobody can make (the owner sets
/// `first-account` for their own sign-up). An unknown value refuses every sign-up and is logged.
fn registration(env: &Env) -> Registration {
    let value = env.var(REGISTRATION_VAR).ok().map(|value| value.to_string());
    let (registration, unknown) = Registration::from_setting(value.as_deref(), UNSET_WITHOUT_MINTING);
    if let Some(error) = unknown {
        console_log!("config {REGISTRATION_VAR}: {error}");
    }
    registration
}

// ---------------------------------------------------------------------------------------------
// The Worker.
// ---------------------------------------------------------------------------------------------

#[event(fetch)]
async fn fetch(request: Request, env: Env, _context: worker::Context) -> Result<Response> {
    let request_id = request.headers().get(RAY_HEADER).ok().flatten().unwrap_or_else(random_id);
    let client_ip = request.headers().get(header::CLIENT_IP).ok().flatten();
    let context = Context { request_id, client_ip };
    let declared = request
        .headers()
        .get("content-length")
        .ok()
        .flatten()
        .and_then(|length| length.parse::<usize>().ok())
        .unwrap_or(0);
    let response = if declared > MAX_REQUEST_BODY_BYTES {
        let limit = u64::try_from(MAX_REQUEST_BODY_BYTES).unwrap_or(u64::MAX);
        error_response(&WireError::TooLarge { limit }, &context)
    } else {
        match (setup(&env), to_http_request(request).await) {
            (Ok(setup), Some(parsed)) => {
                let host = WorkerHost { env: &env, setup };
                let (response, event) = gateway::route(&host, &parsed, &context).await;
                console_log!("{}", event.line());
                response
            }
            (Err(error), _) => error_response(&error, &context),
            (_, None) => error_response(&WireError::NotFound, &context),
        }
    };
    to_worker_response(response)
}

fn random_id() -> String {
    let mut bytes = [0u8; 8];
    rand_core::RngCore::fill_bytes(&mut OsRng, &mut bytes);
    bytes.iter().map(|byte| format!("{byte:02x}")).collect()
}

fn error_response(error: &WireError, context: &Context) -> HttpResponse {
    HttpResponse {
        status: error.status(),
        headers: vec![
            (header::REQUEST_ID.to_string(), context.request_id.clone()),
            (header::CONTENT_TYPE.to_string(), header::JSON.to_string()),
        ],
        body: serde_json::to_vec(error).unwrap_or_default(),
    }
}

async fn to_http_request(mut request: Request) -> Option<HttpRequest> {
    let method = WireMethod::parse(request.method().as_ref())?;
    let url = request.url().ok()?;
    let path = match url.query() {
        Some(query) => format!("{}?{query}", url.path()),
        None => url.path().to_string(),
    };
    let headers = request.headers().entries().collect();
    let body = request.bytes().await.ok()?;
    Some(HttpRequest { method, path, headers, body })
}

fn to_worker_response(response: HttpResponse) -> Result<Response> {
    let headers = Headers::new();
    for (name, value) in &response.headers {
        headers.set(name, value)?;
    }
    let built = if response.body.is_empty() { Response::empty()? } else { Response::from_bytes(response.body)? };
    Ok(built.with_status(response.status).with_headers(headers))
}

/// The gateway's view of the Durable Objects.
struct WorkerHost<'env> {
    env: &'env Env,
    setup: OpaqueSetup,
}

#[derive(Serialize, Deserialize)]
struct AccountEnvelope {
    account_id: Uuid,
    call: AccountCall,
}

#[derive(Serialize, Deserialize)]
struct DirectoryEnvelope {
    call: DirectoryCall,
}

#[derive(Serialize, Deserialize)]
struct InviteEnvelope {
    call: InviteCall,
}

#[derive(Serialize, Deserialize)]
struct LimiterEnvelope {
    address: String,
    limit: Limit,
}

type RoleReply<T> = std::result::Result<std::result::Result<T, WireError>, WireError>;

async fn role_call<B: Serialize, T: DeserializeOwned>(env: &Env, binding: &str, name: &str, body: &B) -> RoleReply<T> {
    let namespace = env.durable_object(binding).map_err(|_| unavailable())?;
    let stub = namespace.get_by_name_with_location_hint(name, LOCATION_HINT).map_err(|_| unavailable())?;
    let text = serde_json::to_string(body).map_err(|_| unavailable())?;
    let mut init = RequestInit::new();
    init.with_method(Method::Post).with_body(Some(JsValue::from_str(&text)));
    let request = Request::new_with_init(ROLE_URL, &init).map_err(|_| unavailable())?;
    let mut response = stub.fetch_with_request(request).await.map_err(|_| unavailable())?;
    let answer = response.text().await.map_err(|_| unavailable())?;
    serde_json::from_str::<RoleReply<T>>(&answer).map_err(|_| unavailable())?
}

impl Host for WorkerHost<'_> {
    fn setup(&self) -> &OpaqueSetup {
        &self.setup
    }

    fn now_ms(&self) -> u64 {
        now_ms()
    }

    fn limits(&self) -> Limits {
        limits(self.env)
    }

    async fn account(&self, account_id: Uuid, call: AccountCall) -> RoleReply<Answer> {
        let name = format!("account:{account_id}");
        role_call(self.env, ACCOUNT_BINDING, &name, &AccountEnvelope { account_id, call }).await
    }

    async fn directory(&self, object: &str, call: DirectoryCall) -> RoleReply<DirectoryAnswer> {
        role_call(self.env, NAME_BINDING, object, &DirectoryEnvelope { call }).await
    }

    fn registration(&self) -> Registration {
        registration(self.env)
    }

    async fn invites(&self, call: InviteCall) -> RoleReply<InviteAnswer> {
        role_call(self.env, INVITE_BINDING, INVITE_OBJECT, &InviteEnvelope { call }).await
    }

    async fn limiter(&self, object: &str, address: &str, limit: Limit) -> RoleReply<()> {
        let body = LimiterEnvelope { address: address.to_string(), limit };
        role_call(self.env, ADDRESS_BINDING, object, &body).await
    }
}

// ---------------------------------------------------------------------------------------------
// The Durable Objects' SQLite and transactions.
// ---------------------------------------------------------------------------------------------

/// A Durable Object's SQLite as the server's `SqlBackend`.
struct DurableSql(SqlStorage);

fn to_storage_value(value: &SqlValue) -> Stored<SqlStorageValue> {
    Ok(match value {
        SqlValue::Null => SqlStorageValue::Null,
        SqlValue::Integer(number) => SqlStorageValue::try_from_i64(*number).map_err(|_| StorageError)?,
        SqlValue::Real(number) => SqlStorageValue::Float(*number),
        SqlValue::Text(text) => SqlStorageValue::String(text.clone()),
        SqlValue::Blob(bytes) => SqlStorageValue::Blob(bytes.clone()),
    })
}

fn from_storage_value(value: SqlStorageValue) -> SqlValue {
    match value {
        SqlStorageValue::Null => SqlValue::Null,
        SqlStorageValue::Boolean(flag) => SqlValue::Integer(i64::from(flag)),
        SqlStorageValue::Integer(number) => SqlValue::Integer(number),
        SqlStorageValue::Float(number) => SqlValue::Real(number),
        SqlStorageValue::String(text) => SqlValue::Text(text),
        SqlStorageValue::Blob(bytes) => SqlValue::Blob(bytes),
    }
}

impl SqlBackend for DurableSql {
    fn execute(&mut self, sql: &str, params: &[SqlValue]) -> Stored<()> {
        let values = params.iter().map(to_storage_value).collect::<Stored<Vec<_>>>()?;
        self.0.exec(sql, values).map(|_| ()).map_err(|_| StorageError)
    }

    fn query(&self, sql: &str, params: &[SqlValue]) -> Stored<Vec<Vec<SqlValue>>> {
        let values = params.iter().map(to_storage_value).collect::<Stored<Vec<_>>>()?;
        let cursor = self.0.exec(sql, values).map_err(|_| StorageError)?;
        cursor
            .raw()
            .map(|row| row.map(|values| values.into_iter().map(from_storage_value).collect()).map_err(|_| StorageError))
            .collect()
    }
}

/// Runs `call` inside the Durable Object's `transactionSync`: a storage failure throws, so every
/// write of the call is rolled back; otherwise all of them commit together.
fn atomic<T: 'static>(
    state: &State,
    role: Role,
    call: impl FnOnce(&mut SqlStore<DurableSql>) -> Stored<T> + 'static,
) -> Stored<T> {
    let raw: &JsValue = state.as_raw().as_ref();
    let storage = Reflect::get(raw, &JsValue::from_str("storage")).map_err(|_| StorageError)?;
    let transaction: Function = Reflect::get(&storage, &JsValue::from_str("transactionSync"))
        .map_err(|_| StorageError)?
        .dyn_into()
        .map_err(|_| StorageError)?;
    let sql = state.storage().sql();
    let result: Rc<RefCell<Option<Stored<T>>>> = Rc::new(RefCell::new(None));
    let slot = Rc::clone(&result);
    let body = Closure::once(move || -> std::result::Result<JsValue, JsValue> {
        let outcome = SqlStore::open(DurableSql(sql), role).and_then(|mut store| call(&mut store));
        let failed = outcome.is_err();
        slot.replace(Some(outcome));
        if failed {
            Err(JsValue::from_str("rolled back"))
        } else {
            Ok(JsValue::UNDEFINED)
        }
    });
    let _thrown = transaction.call1(&storage, body.as_ref());
    result.take().unwrap_or(Err(StorageError))
}

// ---------------------------------------------------------------------------------------------
// The Durable Object classes.
// ---------------------------------------------------------------------------------------------

#[durable_object]
pub struct AccountObject {
    state: State,
    env: Env,
}

impl AccountObject {
    /// Whether this object has the account's tables: only from a successful `register/finish`
    /// until the account's row is gone (gate A M1).
    fn has_storage(&self) -> bool {
        let query = "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'account'";
        self.state.storage().sql().exec(query, Vec::new()).is_ok_and(|cursor| cursor.raw().next().is_some())
    }

    /// Drops this object's database and alarm once its account is gone, so nothing of it is kept.
    async fn forget(&self) {
        let storage = self.state.storage();
        let _alarm = storage.delete_alarm().await;
        let _rows = storage.delete_all().await;
    }

    fn run(&self, account_id: Uuid, call: AccountCall) -> RoleReply<Answer> {
        let setup = setup(&self.env)?;
        let limits = limits(&self.env);
        let now = now_ms();
        if !self.has_storage() && !account::creates_account(&call) {
            let mut rng = OsRng;
            let mut env = RoleEnv { now, setup: &setup, limits, rng: &mut rng };
            return account::handle_absent(&mut env, account_id, call).map_err(|_| unavailable());
        }
        atomic(&self.state, Role::Account, move |store| {
            let mut rng = OsRng;
            let mut env = RoleEnv { now, setup: &setup, limits, rng: &mut rng };
            account::handle(store, &mut env, account_id, call)
        })
        .map_err(|_| unavailable())
    }

    async fn schedule_alarm(&self) {
        let storage = self.state.storage();
        if matches!(storage.get_alarm().await, Ok(None)) {
            let at = i64::try_from(now_ms().saturating_add(BACKUP_RETRY_MS)).unwrap_or(i64::MAX);
            let _scheduled = storage.set_alarm(at).await;
        }
    }
}

impl DurableObject for AccountObject {
    fn new(state: State, env: Env) -> Self {
        Self { state, env }
    }

    async fn fetch(&self, mut request: Request) -> Result<Response> {
        let Ok(envelope) = request.json::<AccountEnvelope>().await else {
            return Response::from_json(&RoleReply::<Answer>::Err(unavailable()));
        };
        let deleting = matches!(&envelope.call, AccountCall::Authed { call: AuthedCall::DeleteAccount, .. });
        let account_id = envelope.account_id;
        let reply = self.run(account_id, envelope.call);
        if deleting && matches!(reply, Ok(Ok(Answer::NoContent))) {
            let caller = DurableAccount { object: self, account_id };
            if let Err(error) = backup::run_alarm(&caller, &R2Sink { env: &self.env }).await {
                console_log!("route=account/delete-copies code={}", error.code_name());
            }
        }
        if self.has_storage() {
            if self.account_id().is_none() {
                self.forget().await;
            } else if matches!(reply, Ok(Ok(_))) {
                self.schedule_alarm().await;
            }
        }
        Response::from_json(&reply)
    }

    async fn alarm(&self) -> Result<Response> {
        if !self.has_storage() {
            return Response::empty();
        }
        let Some(account_id) = self.account_id() else {
            self.forget().await;
            return Response::empty();
        };
        let caller = DurableAccount { object: self, account_id };
        let sink = R2Sink { env: &self.env };
        if let Err(error) = backup::run_alarm(&caller, &sink).await {
            console_log!("route=alarm code={}", error.code_name());
        }
        if self.account_id().is_none() {
            self.forget().await;
            return Response::empty();
        }
        let storage = self.state.storage();
        let at = i64::try_from(now_ms().saturating_add(BACKUP_RETRY_MS)).unwrap_or(i64::MAX);
        storage.set_alarm(at).await?;
        Response::empty()
    }
}

impl AccountObject {
    /// The account id this object holds (an alarm carries no request to name it).
    fn account_id(&self) -> Option<Uuid> {
        atomic(&self.state, Role::Account, |store| {
            sync_server::storage::AccountStore::account(store).map(|row| row.map(|row| row.account_id))
        })
        .ok()
        .flatten()
    }
}

struct DurableAccount<'object> {
    object: &'object AccountObject,
    account_id: Uuid,
}

impl AccountCaller for DurableAccount<'_> {
    async fn call(&self, call: AccountCall) -> RoleReply<Answer> {
        self.object.run(self.account_id, call)
    }
}

struct R2Sink<'env> {
    env: &'env Env,
}

impl CopySink for R2Sink<'_> {
    async fn put(&self, name: &str, bytes: Vec<u8>) -> std::result::Result<(), WireError> {
        let bucket = self.env.bucket(BACKUP_BUCKET).map_err(|_| unavailable())?;
        bucket.put(name, bytes).execute().await.map(|_| ()).map_err(|_| unavailable())
    }

    async fn delete_prefix(&self, prefix: &str) -> std::result::Result<(), WireError> {
        let bucket = self.env.bucket(BACKUP_BUCKET).map_err(|_| unavailable())?;
        loop {
            let listed = bucket.list().prefix(prefix.to_string()).execute().await.map_err(|_| unavailable())?;
            let keys: Vec<String> = listed.objects().iter().map(|object| object.key()).collect();
            if keys.is_empty() {
                return Ok(());
            }
            bucket.delete_multiple(keys).await.map_err(|_| unavailable())?;
        }
    }
}

#[durable_object]
pub struct NameObject {
    state: State,
    #[allow(dead_code)]
    env: Env,
}

impl DurableObject for NameObject {
    fn new(state: State, env: Env) -> Self {
        Self { state, env }
    }

    async fn fetch(&self, mut request: Request) -> Result<Response> {
        let Ok(envelope) = request.json::<DirectoryEnvelope>().await else {
            return Response::from_json(&RoleReply::<DirectoryAnswer>::Err(unavailable()));
        };
        let now = now_ms();
        let call = envelope.call;
        let reply: RoleReply<DirectoryAnswer> =
            atomic(&self.state, Role::Directory, move |store| directory::handle(store, now, call))
                .map_err(|_| unavailable());
        Response::from_json(&reply)
    }
}

#[durable_object]
pub struct AddressObject {
    state: State,
    #[allow(dead_code)]
    env: Env,
}

impl DurableObject for AddressObject {
    fn new(state: State, env: Env) -> Self {
        Self { state, env }
    }

    async fn fetch(&self, mut request: Request) -> Result<Response> {
        let Ok(envelope) = request.json::<LimiterEnvelope>().await else {
            return Response::from_json(&RoleReply::<()>::Err(unavailable()));
        };
        let now = now_ms();
        let LimiterEnvelope { address, limit } = envelope;
        let reply: RoleReply<()> =
            atomic(&self.state, Role::Limiter, move |store| limiter::handle(store, now, &address, limit))
                .map_err(|_| unavailable());
        Response::from_json(&reply)
    }
}

/// The registration role's one object (ADR 0031): invites and the first-account slot. Minting an
/// invite has no route on the Worker yet; until it does, only `first-account` and `closed` work here.
#[durable_object]
pub struct InviteObject {
    state: State,
    #[allow(dead_code)]
    env: Env,
}

impl DurableObject for InviteObject {
    fn new(state: State, env: Env) -> Self {
        Self { state, env }
    }

    async fn fetch(&self, mut request: Request) -> Result<Response> {
        let Ok(envelope) = request.json::<InviteEnvelope>().await else {
            return Response::from_json(&RoleReply::<InviteAnswer>::Err(unavailable()));
        };
        let now = now_ms();
        let call = envelope.call;
        if matches!(call, InviteCall::Mint { .. } | InviteCall::List | InviteCall::Revoke { .. }) {
            return Response::from_json(&RoleReply::<InviteAnswer>::Err(unavailable()));
        }
        let reply: RoleReply<InviteAnswer> =
            atomic(&self.state, Role::Invites, move |store| invite::handle(store, now, call))
                .map_err(|_| unavailable());
        Response::from_json(&reply)
    }
}
