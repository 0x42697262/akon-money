//! An in-process [`Host`] for native tests: every role in memory or in its own SQLite database, a
//! settable clock, a private bucket for the daily copy, and a point-in-time checkpoint and restore
//! (what a Durable Object point-in-time restore does to the accounts).

use std::cell::{Cell, RefCell};
use std::collections::BTreeMap;
use std::future::Future;
use std::pin::pin;
use std::task::{Context as TaskContext, Poll, Waker};

use rand_core::OsRng;
use sync::transport::{HttpRequest, HttpResponse};
use sync::wire::WireError;
use uuid::Uuid;

use crate::account::{self, AccountCall, Answer, Env};
use crate::backup::{self, AccountCaller, CopySink};
use crate::constants::{Limits, UNAVAILABLE_RETRY_S};
use crate::directory::{self, DirectoryAnswer, DirectoryCall, Limit};
use crate::gateway::{self, Context, Host, LogEvent};
use crate::invite::{self, InviteAnswer, InviteCall, Registration};
use crate::limiter;
use crate::memory::{self, MemoryAccount, MemoryDirectory, MemoryInvites, MemoryLimiter};
use crate::opaque::OpaqueSetup;
use crate::storage::{AccountStore, DirectoryStore, StorageError, Stored};

/// Where the roles keep their state.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Backend {
    Memory,
    #[cfg(feature = "rusqlite")]
    Sqlite,
}

enum AccountSlot {
    Memory(Box<MemoryAccount>),
    #[cfg(feature = "rusqlite")]
    Sqlite(crate::sql::SqlStore<crate::sqlite::Rusqlite>),
}

enum DirectorySlot {
    Memory(MemoryDirectory),
    #[cfg(feature = "rusqlite")]
    Sqlite(crate::sql::SqlStore<crate::sqlite::Rusqlite>),
}

enum LimiterSlot {
    Memory(MemoryLimiter),
    #[cfg(feature = "rusqlite")]
    Sqlite(crate::sql::SqlStore<crate::sqlite::Rusqlite>),
}

enum InviteSlot {
    Memory(MemoryInvites),
    #[cfg(feature = "rusqlite")]
    Sqlite(crate::sql::SqlStore<crate::sqlite::Rusqlite>),
}

/// A copy of every account and name claim, for a simulated point-in-time restore.
#[derive(Clone, Default)]
pub struct Checkpoint {
    accounts: BTreeMap<Uuid, MemoryAccount>,
    names: BTreeMap<String, MemoryDirectory>,
}

pub struct LocalHost {
    backend: Backend,
    setup: OpaqueSetup,
    pub limits: Limits,
    /// Who may create an account; a test sets a mode to check it.
    pub registration: Registration,
    now: Cell<u64>,
    invites: RefCell<Option<InviteSlot>>,
    accounts: RefCell<BTreeMap<Uuid, AccountSlot>>,
    names: RefCell<BTreeMap<String, DirectorySlot>>,
    addresses: RefCell<BTreeMap<String, LimiterSlot>>,
    /// The private bucket of the daily copy.
    pub bucket: RefCell<BTreeMap<String, Vec<u8>>>,
    /// Every log line the gateway produced.
    pub log: RefCell<Vec<String>>,
    requests: Cell<u64>,
    account_calls: Cell<u64>,
    storage_opened: Cell<u64>,
}

/// Polls a future that never waits (every local role call is immediate) to its end.
pub fn block_on<T>(future: impl Future<Output = T>) -> T {
    let mut context = TaskContext::from_waker(Waker::noop());
    let mut future = pin!(future);
    loop {
        if let Poll::Ready(value) = future.as_mut().poll(&mut context) {
            return value;
        }
    }
}

fn unavailable(_: StorageError) -> WireError {
    WireError::Unavailable { retry_after_s: UNAVAILABLE_RETRY_S }
}

/// Copies every enumerable row of an account (not login states, tokens or buckets, which a
/// restore or a copy drops).
pub fn copy_account(from: &impl AccountStore, to: &mut impl AccountStore) -> Stored<()> {
    to.delete_everything()?;
    let Some(account) = from.account()? else {
        return Ok(());
    };
    to.put_account(&account)?;
    for device in from.devices()? {
        to.put_device(&device)?;
    }
    for op in from.ops_after(0, usize::MAX)? {
        to.insert_op(&op)?;
    }
    for snapshot in from.snapshots()? {
        to.put_snapshot(&snapshot)?;
        for (index, _) in from.chunk_sizes(snapshot.snapshot_id)? {
            if let Some(bytes) = from.chunk(snapshot.snapshot_id, index)? {
                to.put_chunk(snapshot.snapshot_id, index, &bytes)?;
            }
        }
    }
    Ok(())
}

impl LocalHost {
    pub fn new(backend: Backend, setup: OpaqueSetup, now: u64) -> Self {
        Self {
            backend,
            setup,
            limits: Limits::default(),
            registration: Registration::unconfigured(),
            now: Cell::new(now),
            invites: RefCell::new(None),
            accounts: RefCell::default(),
            names: RefCell::default(),
            addresses: RefCell::default(),
            bucket: RefCell::default(),
            log: RefCell::default(),
            requests: Cell::new(0),
            account_calls: Cell::new(0),
            storage_opened: Cell::new(0),
        }
    }

    pub fn now(&self) -> u64 {
        self.now.get()
    }

    /// Accounts with storage (on Cloudflare: account Durable Objects with a database).
    pub fn account_objects(&self) -> usize {
        self.accounts.borrow().len()
    }

    /// Objects of the name role.
    pub fn name_objects(&self) -> usize {
        self.names.borrow().len()
    }

    /// Objects of the address role.
    pub fn address_objects(&self) -> usize {
        self.addresses.borrow().len()
    }

    /// How often an account's storage was opened anew (on Cloudflare: an account object's tables
    /// created).
    pub fn storage_opened(&self) -> u64 {
        self.storage_opened.get()
    }

    /// Calls that reached an account's single writer, with or without storage.
    pub fn account_calls(&self) -> u64 {
        self.account_calls.get()
    }

    pub fn set_now(&self, now: u64) {
        self.now.set(now);
    }

    pub fn advance(&self, ms: u64) {
        self.now.set(self.now.get().saturating_add(ms));
    }

    /// Answers one request from `client_ip`.
    pub fn send(&self, request: &HttpRequest, client_ip: &str) -> HttpResponse {
        let count = self.requests.get().saturating_add(1);
        self.requests.set(count);
        let context = Context { request_id: format!("req-{count}"), client_ip: Some(client_ip.to_string()) };
        let (response, event): (HttpResponse, LogEvent) = block_on(gateway::route(self, request, &context));
        self.log.borrow_mut().push(event.line());
        response
    }

    fn new_account_slot(&self) -> Stored<AccountSlot> {
        self.storage_opened.set(self.storage_opened.get().saturating_add(1));
        Ok(match self.backend {
            Backend::Memory => AccountSlot::Memory(Box::default()),
            #[cfg(feature = "rusqlite")]
            Backend::Sqlite => AccountSlot::Sqlite(crate::sql::SqlStore::open(
                crate::sqlite::Rusqlite::memory()?,
                crate::sql::Role::Account,
            )?),
        })
    }

    /// Runs `call` against an account's storage in one transaction.
    pub fn with_account<T>(
        &self,
        account_id: Uuid,
        call: impl FnOnce(&mut dyn AccountRunner) -> Stored<T>,
    ) -> Stored<T> {
        let mut accounts = self.accounts.borrow_mut();
        let slot = match accounts.entry(account_id) {
            std::collections::btree_map::Entry::Occupied(entry) => entry.into_mut(),
            std::collections::btree_map::Entry::Vacant(entry) => entry.insert(self.new_account_slot()?),
        };
        match slot {
            AccountSlot::Memory(store) => memory::atomic(store.as_mut(), |store| call(store)),
            #[cfg(feature = "rusqlite")]
            AccountSlot::Sqlite(store) => crate::sqlite::atomic(store, |store| call(store)),
        }
    }

    /// A copy of every account and name (a point-in-time restore point).
    pub fn checkpoint(&self) -> Checkpoint {
        let mut checkpoint = Checkpoint::default();
        let ids: Vec<Uuid> = self.accounts.borrow().keys().copied().collect();
        for id in ids {
            let mut copy = MemoryAccount::default();
            if self.with_account(id, |store| store.copy_into(&mut copy)).is_ok() {
                checkpoint.accounts.insert(id, copy);
            }
        }
        for (object, slot) in self.names.borrow().iter() {
            let claims = match slot {
                DirectorySlot::Memory(store) => store.claims(),
                #[cfg(feature = "rusqlite")]
                DirectorySlot::Sqlite(store) => store.claims(),
            };
            let claims = claims.unwrap_or_default().into_iter().map(|claim| (claim.account_name.clone(), claim));
            checkpoint.names.insert(object.clone(), MemoryDirectory { claims: claims.collect(), ..Default::default() });
        }
        checkpoint
    }

    /// Puts every account and name back to `checkpoint` (accounts created since are gone).
    pub fn restore(&self, checkpoint: &Checkpoint) {
        let current: Vec<Uuid> = self.accounts.borrow().keys().copied().collect();
        for id in current.into_iter().filter(|id| !checkpoint.accounts.contains_key(id)) {
            self.accounts.borrow_mut().remove(&id);
        }
        for (id, source) in &checkpoint.accounts {
            let _restored = self.with_account(*id, |store| store.copy_from(source));
        }
        let mut names = self.names.borrow_mut();
        names.clear();
        for (object, directory) in &checkpoint.names {
            names.insert(object.clone(), DirectorySlot::Memory(directory.clone()));
        }
    }

    /// Mints an invite that runs out `ttl_ms` from now, as the host's admin tool does.
    pub fn mint_invite(&self, ttl_ms: u64) -> Result<sync::invite::InviteCode, WireError> {
        let code = sync::invite::InviteCode::generate().map_err(|_| unavailable(StorageError))?;
        let call = InviteCall::Mint {
            code_hash: sync::wire::Bytes(code.hash().to_vec()),
            expires_at: self.now().saturating_add(ttl_ms),
        };
        block_on(self.invites(call))??;
        Ok(code)
    }

    /// Runs every account's daily-copy alarm into [`Self::bucket`]; the number of copies written.
    pub fn run_alarms(&self) -> usize {
        let ids: Vec<Uuid> = self.accounts.borrow().keys().copied().collect();
        ids.into_iter()
            .filter(|id| block_on(backup::run_alarm(&LocalAccount { host: self, account_id: *id }, self)) == Ok(true))
            .count()
    }
}

/// The account calls a test may run directly against one account's storage.
pub trait AccountRunner {
    fn run(&mut self, env: &mut Env<'_>, account_id: Uuid, call: AccountCall) -> Stored<Result<Answer, WireError>>;
    fn copy_into(&self, to: &mut MemoryAccount) -> Stored<()>;
    fn copy_from(&mut self, from: &MemoryAccount) -> Stored<()>;
    fn has_account(&self) -> Stored<bool>;
}

impl<S: AccountStore> AccountRunner for S {
    fn run(&mut self, env: &mut Env<'_>, account_id: Uuid, call: AccountCall) -> Stored<Result<Answer, WireError>> {
        account::handle(self, env, account_id, call)
    }

    fn copy_into(&self, to: &mut MemoryAccount) -> Stored<()> {
        copy_account(self, to)
    }

    fn copy_from(&mut self, from: &MemoryAccount) -> Stored<()> {
        copy_account(from, self)
    }

    fn has_account(&self) -> Stored<bool> {
        Ok(self.account()?.is_some())
    }
}

struct LocalAccount<'host> {
    host: &'host LocalHost,
    account_id: Uuid,
}

impl AccountCaller for LocalAccount<'_> {
    async fn call(&self, call: AccountCall) -> Result<Result<Answer, WireError>, WireError> {
        self.host.account(self.account_id, call).await
    }
}

impl CopySink for LocalHost {
    async fn put(&self, name: &str, bytes: Vec<u8>) -> Result<(), WireError> {
        self.bucket.borrow_mut().insert(name.to_string(), bytes);
        Ok(())
    }

    async fn delete_prefix(&self, prefix: &str) -> Result<(), WireError> {
        self.bucket.borrow_mut().retain(|name, _| !name.starts_with(prefix));
        Ok(())
    }
}

impl Host for LocalHost {
    fn setup(&self) -> &OpaqueSetup {
        &self.setup
    }

    fn now_ms(&self) -> u64 {
        self.now()
    }

    fn limits(&self) -> Limits {
        self.limits
    }

    /// As a Durable Object host does: an account gets storage only from a successful
    /// `register/finish`, and loses it when its row is gone (a refused registration, the end of a
    /// deleted account's notice).
    async fn account(&self, account_id: Uuid, call: AccountCall) -> Result<Result<Answer, WireError>, WireError> {
        self.account_calls.set(self.account_calls.get().saturating_add(1));
        let mut rng = OsRng;
        let mut env = Env { now: self.now(), setup: &self.setup, limits: self.limits, rng: &mut rng };
        if !self.accounts.borrow().contains_key(&account_id) && !account::creates_account(&call) {
            return account::handle_absent(&mut env, account_id, call).map_err(unavailable);
        }
        let answer =
            self.with_account(account_id, |store| store.run(&mut env, account_id, call)).map_err(unavailable)?;
        if !self.with_account(account_id, |store| store.has_account()).map_err(unavailable)? {
            self.accounts.borrow_mut().remove(&account_id);
        }
        Ok(answer)
    }

    async fn directory(
        &self,
        object: &str,
        call: DirectoryCall,
    ) -> Result<Result<DirectoryAnswer, WireError>, WireError> {
        let mut names = self.names.borrow_mut();
        if !names.contains_key(object) {
            let slot = match self.backend {
                Backend::Memory => DirectorySlot::Memory(MemoryDirectory::default()),
                #[cfg(feature = "rusqlite")]
                Backend::Sqlite => DirectorySlot::Sqlite(
                    crate::sql::SqlStore::open(
                        crate::sqlite::Rusqlite::memory().map_err(unavailable)?,
                        crate::sql::Role::Directory,
                    )
                    .map_err(unavailable)?,
                ),
            };
            names.insert(object.to_string(), slot);
        }
        let now = self.now();
        let slot = names.get_mut(object).ok_or(WireError::Unavailable { retry_after_s: UNAVAILABLE_RETRY_S })?;
        match slot {
            DirectorySlot::Memory(store) => memory::atomic(store, |store| directory::handle(store, now, call)),
            #[cfg(feature = "rusqlite")]
            DirectorySlot::Sqlite(store) => crate::sqlite::atomic(store, |store| directory::handle(store, now, call)),
        }
        .map_err(unavailable)
    }

    fn registration(&self) -> Registration {
        self.registration
    }

    async fn invites(&self, call: InviteCall) -> Result<Result<InviteAnswer, WireError>, WireError> {
        let mut slot = self.invites.borrow_mut();
        if slot.is_none() {
            *slot = Some(match self.backend {
                Backend::Memory => InviteSlot::Memory(MemoryInvites::default()),
                #[cfg(feature = "rusqlite")]
                Backend::Sqlite => InviteSlot::Sqlite(
                    crate::sql::SqlStore::open(
                        crate::sqlite::Rusqlite::memory().map_err(unavailable)?,
                        crate::sql::Role::Invites,
                    )
                    .map_err(unavailable)?,
                ),
            });
        }
        let now = self.now();
        match slot.as_mut().ok_or(WireError::Unavailable { retry_after_s: UNAVAILABLE_RETRY_S })? {
            InviteSlot::Memory(store) => memory::atomic(store, |store| invite::handle(store, now, call)),
            #[cfg(feature = "rusqlite")]
            InviteSlot::Sqlite(store) => crate::sqlite::atomic(store, |store| invite::handle(store, now, call)),
        }
        .map_err(unavailable)
    }

    async fn limiter(&self, object: &str, address: &str, limit: Limit) -> Result<Result<(), WireError>, WireError> {
        let mut addresses = self.addresses.borrow_mut();
        if !addresses.contains_key(object) {
            let slot = match self.backend {
                Backend::Memory => LimiterSlot::Memory(MemoryLimiter::default()),
                #[cfg(feature = "rusqlite")]
                Backend::Sqlite => LimiterSlot::Sqlite(
                    crate::sql::SqlStore::open(
                        crate::sqlite::Rusqlite::memory().map_err(unavailable)?,
                        crate::sql::Role::Limiter,
                    )
                    .map_err(unavailable)?,
                ),
            };
            addresses.insert(object.to_string(), slot);
        }
        let now = self.now();
        let slot = addresses.get_mut(object).ok_or(WireError::Unavailable { retry_after_s: UNAVAILABLE_RETRY_S })?;
        match slot {
            LimiterSlot::Memory(store) => memory::atomic(store, |store| limiter::handle(store, now, address, limit)),
            #[cfg(feature = "rusqlite")]
            LimiterSlot::Sqlite(store) => {
                crate::sqlite::atomic(store, |store| limiter::handle(store, now, address, limit))
            }
        }
        .map_err(unavailable)
    }
}
