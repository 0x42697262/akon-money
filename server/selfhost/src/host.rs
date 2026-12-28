//! The gateway's [`Host`] over the one SQLite connection: each role call runs in one
//! `BEGIN IMMEDIATE` transaction on its own scope, as a Durable Object runs one in
//! `transactionSync`. An account has tables only from a successful `register/finish` until its row
//! is gone, when they are dropped (what `deleteAll` does on Cloudflare); a call to an account
//! without tables is answered as an empty account would be, writing nothing.

use rand_core::OsRng;
use rusqlite::Connection;
use sync::wire::WireError;
use sync_server::account::{self, AccountCall, Answer, Env};
use sync_server::constants::{Limits, UNAVAILABLE_RETRY_S};
use sync_server::directory::{self, DirectoryAnswer, DirectoryCall, Limit};
use sync_server::gateway::Host;
use sync_server::invite::{self, InviteAnswer, InviteCall, Registration, RegistrationMode};
use sync_server::limiter;
use sync_server::opaque::OpaqueSetup;
use sync_server::sql::{Role, SqlStore};
use sync_server::sqlite::transaction;
use sync_server::storage::{AccountStore, StorageError, Stored};
use uuid::Uuid;

use crate::database::{account_ids, account_scope, invite_scope, object_scope, scope_exists};

type Reply<T> = Result<Result<T, WireError>, WireError>;

fn unavailable(_: StorageError) -> WireError {
    WireError::Unavailable { retry_after_s: UNAVAILABLE_RETRY_S }
}

/// The server's settings for one request, over the connection it holds for that request.
pub struct SelfHost<'host> {
    pub connection: &'host Connection,
    pub setup: &'host OpaqueSetup,
    pub limits: Limits,
    pub registration: RegistrationMode,
    /// The clock, read once per request.
    pub now: u64,
}

impl SelfHost<'_> {
    fn account_call(&self, account_id: Uuid, call: AccountCall) -> Stored<Result<Answer, WireError>> {
        let connection = self.connection;
        let mut rng = OsRng;
        let mut env = Env { now: self.now, setup: self.setup, limits: self.limits, rng: &mut rng };
        let scope = account_scope(account_id);
        transaction(connection, || {
            let exists = scope_exists(connection, &scope).map_err(|_| StorageError)?;
            if !exists && !account::creates_account(&call) {
                return account::handle_absent(&mut env, account_id, call);
            }
            let mut store = SqlStore::open_scoped(connection, Role::Account, &scope)?;
            let answer = account::handle(&mut store, &mut env, account_id, call)?;
            if store.account()?.is_none() {
                store.drop_tables(Role::Account)?;
            }
            Ok(answer)
        })
    }

    /// Expires what has run out in every account, and drops the tables of an account that is gone
    /// (a deleted account at the end of its notice).
    pub fn housekeep(&self) -> Stored<usize> {
        let ids = account_ids(self.connection).map_err(|_| StorageError)?;
        for account_id in &ids {
            let _existence = self.account_call(*account_id, AccountCall::Exists)?;
        }
        Ok(ids.len())
    }
}

impl Host for SelfHost<'_> {
    fn setup(&self) -> &OpaqueSetup {
        self.setup
    }

    fn now_ms(&self) -> u64 {
        self.now
    }

    fn limits(&self) -> Limits {
        self.limits
    }

    fn registration(&self) -> Registration {
        Registration::Mode(self.registration)
    }

    async fn account(&self, account_id: Uuid, call: AccountCall) -> Reply<Answer> {
        self.account_call(account_id, call).map_err(unavailable)
    }

    async fn directory(&self, object: &str, call: DirectoryCall) -> Reply<DirectoryAnswer> {
        let connection = self.connection;
        let now = self.now;
        let scope = object_scope(object);
        transaction(connection, || {
            let mut store = SqlStore::open_scoped(connection, Role::Directory, &scope)?;
            directory::handle(&mut store, now, call)
        })
        .map_err(unavailable)
    }

    async fn limiter(&self, object: &str, address: &str, limit: Limit) -> Reply<()> {
        let connection = self.connection;
        let now = self.now;
        let scope = object_scope(object);
        transaction(connection, || {
            let mut store = SqlStore::open_scoped(connection, Role::Limiter, &scope)?;
            limiter::handle(&mut store, now, address, limit)
        })
        .map_err(unavailable)
    }

    async fn invites(&self, call: InviteCall) -> Reply<InviteAnswer> {
        invite_call(self.connection, self.now, call).map_err(unavailable)
    }
}

/// One call into the registration role (also the admin tool's way in).
pub fn invite_call(connection: &Connection, now: u64, call: InviteCall) -> Stored<Result<InviteAnswer, WireError>> {
    let scope = invite_scope();
    transaction(connection, || {
        let mut store = SqlStore::open_scoped(connection, Role::Invites, &scope)?;
        invite::handle(&mut store, now, call)
    })
}
