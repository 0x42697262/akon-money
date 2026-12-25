//! A device that syncs only through the sealed entry points (`apply_sealed_page`, `load_sealed`,
//! `stage_sealed_*`, `sealed_pending`) with XChaCha20-Poly1305 and the rollback marks, over the
//! phase-2 fake server log (which reads headers only).
#![allow(dead_code, clippy::unwrap_used, clippy::expect_used, clippy::indexing_slicing)]

use std::collections::BTreeMap;

use chrono::{DateTime, Utc};
use rusqlite::Connection;
use store::error::StoreError;
use store::sync::apply::{apply_sealed_page, PullContext, SealedOp, SealedPage};
use sync::crypto::SecretKey;
use sync::envelope::AeadSealer;
use sync::error::SyncError;
use sync::keys::EpochKeys;
use sync::marks::Marks;
use sync::snapshot_crypto::{seal_snapshot, SnapshotPlace};
use sync::Uuid;

use crate::support::sim::{zone, Refusal, Server, PAGE};
use crate::support::{mem, ACCOUNT};

/// The account's DK per epoch, as the wraps would hand them to a device that signs in.
#[derive(Default, Clone)]
pub struct Keyring(pub BTreeMap<u32, [u8; 32]>);

impl Keyring {
    pub fn keys(&self, epoch: u32) -> EpochKeys {
        EpochKeys::derive(epoch, &SecretKey::from_bytes(self.0[&epoch])).unwrap()
    }

    pub fn new_epoch(&mut self, epoch: u32) {
        self.0.insert(epoch, sync::crypto::random_bytes().unwrap());
    }
}

#[derive(Debug)]
pub enum Failure {
    Store(StoreError),
    Server(Refusal),
}

impl Failure {
    pub fn sync_error(&self) -> Option<SyncError> {
        match self {
            Self::Store(StoreError::Sync(error)) => Some(*error),
            _ => None,
        }
    }
}

impl From<StoreError> for Failure {
    fn from(error: StoreError) -> Self {
        Self::Store(error)
    }
}

impl From<Refusal> for Failure {
    fn from(refusal: Refusal) -> Self {
        Self::Server(refusal)
    }
}

pub struct SealedDevice {
    pub conn: Connection,
    pub id: Uuid,
    /// The marks file of this device (per account; one account here).
    pub marks: Marks,
}

pub fn place(server: &Server) -> (SnapshotPlace, sync::snapshot::Snapshot) {
    let (id, snapshot) = server.snapshot.clone().unwrap();
    let place = SnapshotPlace {
        account_id: ACCOUNT,
        snapshot_id: sync::ids::parse_canonical(&id).unwrap(),
        key_epoch: snapshot.key_epoch,
        base_seq: snapshot.base_seq,
    };
    (place, snapshot)
}

impl SealedDevice {
    pub fn epoch(&self) -> u32 {
        store::sync::account::load(&self.conn).unwrap().unwrap().key_epoch
    }

    pub fn pulled_seq(&self) -> u64 {
        store::sync::account::load(&self.conn).unwrap().unwrap().pulled_seq
    }

    pub fn sign_up(server: &mut Server, conn: Connection, id: Uuid, keyring: &mut Keyring, at: DateTime<Utc>) -> Self {
        let mut conn = conn;
        keyring.new_epoch(1);
        server.key_epoch = 1;
        store::sync::account::sign_up(&mut conn, ACCOUNT, id, at).unwrap();
        let snapshot = store::sync::snapshot::build(&conn, false).unwrap();
        let snapshot_id = server.commit_snapshot(None, snapshot.clone()).unwrap();
        store::sync::snapshot::committed(&mut conn, &snapshot_id, &snapshot).unwrap();
        let mut marks = Marks::default();
        marks.raise_wrap_p(1, 1, 1);
        Self { conn, id, marks }
    }

    /// A fresh device that joins the account from its current (encrypted) snapshot.
    pub fn join(server: &Server, id: Uuid, keyring: &Keyring, at: DateTime<Utc>) -> Self {
        let mut device = Self { conn: mem(), id, marks: Marks::default() };
        let (place, snapshot) = place(server);
        let chunks = seal_snapshot(&keyring.keys(place.key_epoch), &place, &snapshot).unwrap();
        let zone = zone();
        let context = PullContext { zone: &zone, revoked: Vec::new(), at_head: false };
        device.marks = store::sync::snapshot::join_sealed(
            &mut device.conn,
            ACCOUNT,
            id,
            &chunks,
            &place,
            &keyring.keys(place.key_epoch),
            &device.marks,
            &context,
            at,
        )
        .unwrap()
        .1;
        device.pull(server, keyring, at).unwrap();
        device
    }

    pub fn pull(&mut self, server: &Server, keyring: &Keyring, at: DateTime<Utc>) -> Result<(), Failure> {
        if server.revoked.contains(&self.id) {
            return Err(Refusal::DeviceRevoked.into());
        }
        let zone = zone();
        loop {
            let after = self.pulled_seq();
            let epoch = self.epoch();
            let (ops, more) = match server.pull(after, PAGE) {
                Ok(found) => found,
                Err(Refusal::CursorCompacted) => {
                    let (place, snapshot) = place(server);
                    let keys = keyring.keys(place.key_epoch.min(epoch));
                    let chunks = seal_snapshot(&keyring.keys(place.key_epoch), &place, &snapshot).unwrap();
                    let context = PullContext { zone: &zone, revoked: Vec::new(), at_head: false };
                    let (_, marks) = store::sync::snapshot::load_sealed(
                        &mut self.conn,
                        &chunks,
                        &place,
                        &keys,
                        &self.marks,
                        &context,
                        at,
                    )?;
                    self.marks = marks;
                    continue;
                }
                Err(other) => return Err(other.into()),
            };
            let sealed: Vec<SealedOp> =
                ops.iter().map(|op| SealedOp { seq: op.seq, envelope: op.envelope.clone() }).collect();
            let page = SealedPage { ops: &sealed, head_seq: server.head() };
            let context = PullContext { zone: &zone, revoked: Vec::new(), at_head: !more };
            let sealer = AeadSealer::new(keyring.keys(epoch));
            let (_, marks) = apply_sealed_page(&mut self.conn, &page, &sealer, &self.marks, &context, at)?;
            self.marks = marks;
            if !more {
                return Ok(());
            }
        }
    }

    pub fn push(&mut self, server: &mut Server, keyring: &Keyring, at: DateTime<Utc>) -> Result<(), Failure> {
        loop {
            let sealer = AeadSealer::new(keyring.keys(self.epoch()));
            let envelopes = store::sync::outbox::sealed_pending(&self.conn, 500, &sealer)?;
            if envelopes.is_empty() {
                return Ok(());
            }
            match server.append(self.pulled_seq(), &envelopes) {
                Ok(acks) => store::sync::outbox::acknowledge(&mut self.conn, &acks)?,
                Err(Refusal::HeadMoved) => self.pull(server, keyring, at)?,
                Err(other) => return Err(other.into()),
            }
        }
    }

    pub fn sync(&mut self, server: &mut Server, keyring: &Keyring, at: DateTime<Utc>) -> Result<(), Failure> {
        self.pull(server, keyring, at)?;
        self.push(server, keyring, at)?;
        self.pull(server, keyring, at)
    }

    /// A server reset from this device (§14.5): a new device id, the clamp, and its register as the
    /// snapshot of `max(server epoch, epoch mark) + 1` at the server's head.
    pub fn reset(
        &mut self,
        server: &mut Server,
        new_id: Uuid,
        devices: &[Uuid],
        keyring: &mut Keyring,
        at: DateTime<Utc>,
    ) -> Result<(), Failure> {
        store::sync::rotation::reset(&mut self.conn, new_id)?;
        self.id = new_id;
        store::sync::rotation::clamp(&mut self.conn, at)?;
        let new_epoch = self.marks.key_epoch.max(self.epoch()).max(server.epoch()) + 1;
        let mut snapshot = store::sync::snapshot::build(&self.conn, true)?;
        snapshot.key_epoch = new_epoch;
        snapshot.base_seq = server.head();
        keyring.new_epoch(new_epoch);
        let id = server.reset(new_id, snapshot.clone(), devices)?;
        store::sync::rotation::rotated(&mut self.conn, new_epoch, &id, snapshot.base_seq)?;
        self.marks.raise_wrap_p(new_epoch, 1, self.marks.passphrase_generation + 1);
        self.marks.raise_snapshot(new_epoch, snapshot.base_seq);
        Ok(())
    }

    /// A key rotation from this device (§14.5).
    pub fn rotate(
        &mut self,
        server: &mut Server,
        devices: &[Uuid],
        keyring: &mut Keyring,
        at: DateTime<Utc>,
    ) -> Result<(), Failure> {
        self.sync(server, keyring, at)?;
        store::sync::rotation::clamp(&mut self.conn, at)?;
        let mut snapshot = store::sync::snapshot::build(&self.conn, true)?;
        snapshot.key_epoch += 1;
        snapshot.base_seq = server.head();
        keyring.new_epoch(snapshot.key_epoch);
        let id = server.rotate(self.id, snapshot.clone(), devices)?;
        store::sync::rotation::rotated(&mut self.conn, snapshot.key_epoch, &id, snapshot.base_seq)?;
        self.marks.raise_snapshot(snapshot.key_epoch, snapshot.base_seq);
        Ok(())
    }

    /// Re-join (§14.3) under `new_id` through the sealed download.
    pub fn rejoin(
        &mut self,
        server: &Server,
        new_id: Uuid,
        keyring: &Keyring,
        at: DateTime<Utc>,
    ) -> Result<(), Failure> {
        store::sync::rejoin::begin(&mut self.conn, ACCOUNT, new_id)?;
        let (place, snapshot) = place(server);
        let keys = keyring.keys(place.key_epoch);
        let chunks = seal_snapshot(&keys, &place, &snapshot).unwrap();
        self.marks = store::sync::rejoin::stage_sealed_snapshot(&mut self.conn, &chunks, &place, &keys, &self.marks)?;
        loop {
            let after = store::sync::rejoin::staged_seq(&self.conn)?;
            let (ops, more) = server.pull(after, PAGE)?;
            let sealed: Vec<SealedOp> =
                ops.iter().map(|op| SealedOp { seq: op.seq, envelope: op.envelope.clone() }).collect();
            let page = SealedPage { ops: &sealed, head_seq: server.head() };
            let sealer = AeadSealer::new(keys.clone());
            self.marks = store::sync::rejoin::stage_sealed_ops(&mut self.conn, &page, &sealer, &self.marks)?;
            if !more {
                break;
            }
        }
        let zone = zone();
        let context = PullContext { zone: &zone, revoked: Vec::new(), at_head: true };
        store::sync::rejoin::complete(&mut self.conn, &context, at)?;
        self.id = new_id;
        Ok(())
    }
}
