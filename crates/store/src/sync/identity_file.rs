//! The identity file and the marks file on disk (`docs/sync-protocol.md` §8, §14.7), sealed
//! through a [`Sealer`], and the §8 write order of every identity flow: the pending row first,
//! the identity file (written atomically and fsynced) second, the flow's own transaction third.
//! Neither file is in the database, so no `.db` backup carries them.

use std::fs;
use std::io::{ErrorKind, Write};
use std::path::{Path, PathBuf};

use rusqlite::{Connection, TransactionBehavior};
use sync::identity::{IdentityFile, MarksFile, Sealer};
use sync::marks::Marks;
use sync::Uuid;

use crate::error::StoreError;
use crate::sync::identity::Identity;
use crate::sync::rejoin;
use crate::sync::snapshot::clear_sync_tables;

/// File names under the app's no-backup directory.
pub const IDENTITY_FILE_NAME: &str = "sync-identity";
pub const MARKS_FILE_NAME: &str = "sync-marks";
/// Suffix of the temporary file an atomic write renames into place.
const TEMP_SUFFIX: &str = ".tmp";
/// Suffix under which an unreadable marks file is kept for a later retry; the second slot adds
/// [`SECOND_SLOT_SUFFIX`].
const KEPT_SUFFIX: &str = ".unreadable";
const SECOND_SLOT_SUFFIX: &str = ".2";
/// Suffix of a kept copy set aside because it did not open while the live file did (a key the OS
/// invalidated, a corrupt file); numbered from 1 up to [`MAX_RETIRED_MARKS`].
const RETIRED_SUFFIX: &str = ".retired.";
const MAX_RETIRED_MARKS: usize = 16;

/// What reading the marks file found. An unreadable file counts as no marks for now (the database
/// copies still apply); the next raise keeps its bytes aside and folds them back in once they open.
/// A kept copy is never overwritten: there are two slots, and once both hold a copy during a longer
/// outage only the (partial) live file is replaced, so the first unreadable file, which holds the
/// full marks, survives every raise. A kept copy that still does not open at a raise where the live
/// file opens is set aside under a numbered name (its bytes stay, and reads still fold it in), so a
/// copy that never opens again cannot take a slot for good.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum MarksRead {
    Read(MarksFile),
    Missing,
    Unreadable,
}

impl MarksRead {
    pub fn file(&self) -> MarksFile {
        match self {
            Self::Read(file) => file.clone(),
            Self::Missing | Self::Unreadable => MarksFile::default(),
        }
    }
}

/// The two sealed files in one directory.
pub struct IdentityStore<'sealer> {
    dir: PathBuf,
    sealer: &'sealer dyn Sealer,
}

impl<'sealer> IdentityStore<'sealer> {
    pub fn new(dir: &Path, sealer: &'sealer dyn Sealer) -> Self {
        Self { dir: dir.to_path_buf(), sealer }
    }

    fn identity_path(&self) -> PathBuf {
        self.dir.join(IDENTITY_FILE_NAME)
    }

    fn marks_path(&self) -> PathBuf {
        self.dir.join(MARKS_FILE_NAME)
    }

    fn kept_marks_paths(&self) -> [PathBuf; 2] {
        [
            self.dir.join(format!("{MARKS_FILE_NAME}{KEPT_SUFFIX}")),
            self.dir.join(format!("{MARKS_FILE_NAME}{KEPT_SUFFIX}{SECOND_SLOT_SUFFIX}")),
        ]
    }

    fn retired_marks_paths(&self) -> impl Iterator<Item = PathBuf> + '_ {
        (1..=MAX_RETIRED_MARKS).map(|number| self.dir.join(format!("{MARKS_FILE_NAME}{RETIRED_SUFFIX}{number}")))
    }

    /// Every kept and set-aside copy with what reading it found; missing files are left out.
    fn kept_copies(&self) -> Vec<(PathBuf, MarksRead)> {
        self.kept_marks_paths()
            .into_iter()
            .chain(self.retired_marks_paths())
            .map(|path| {
                let read = self.read_marks_at(&path);
                (path, read)
            })
            .filter(|(_, read)| *read != MarksRead::Missing)
            .collect()
    }

    fn read_marks_at(&self, path: &Path) -> MarksRead {
        let sealed = match fs::read(path) {
            Ok(sealed) => sealed,
            Err(error) if error.kind() == ErrorKind::NotFound => return MarksRead::Missing,
            Err(_) => return MarksRead::Unreadable,
        };
        match self.sealer.unseal(&sealed).ok().and_then(|plaintext| MarksFile::decode(&plaintext)) {
            Some(file) => MarksRead::Read(file),
            None => MarksRead::Unreadable,
        }
    }

    /// What the identity check on open needs (ids only) and the file itself. A missing file is
    /// [`Identity::Missing`]; one that does not unseal or decode is [`Identity::Unreadable`].
    pub fn read(&self) -> (Identity, Option<IdentityFile>) {
        let sealed = match fs::read(self.identity_path()) {
            Ok(sealed) => sealed,
            Err(error) if error.kind() == ErrorKind::NotFound => return (Identity::Missing, None),
            Err(_) => return (Identity::Unreadable, None),
        };
        let file = self.sealer.unseal(&sealed).ok().and_then(|plaintext| IdentityFile::decode(&plaintext));
        match file {
            Some(file) => (Identity::Known { account_id: file.account_id, device_id: file.device_id }, Some(file)),
            None => (Identity::Unreadable, None),
        }
    }

    /// Writes the identity file atomically (§8 write order step 2).
    pub fn write(&self, file: &IdentityFile) -> Result<(), StoreError> {
        let sealed = self.sealer.seal(&file.encode()).map_err(|_| StoreError::Keystore)?;
        write_atomic(&self.identity_path(), &sealed)
    }

    /// Deletes the identity file (the last step of sign-out); the marks file stays.
    pub fn delete(&self) -> Result<(), StoreError> {
        crate::files::remove_if_present(&self.identity_path())?;
        sync_dir(&self.dir)
    }

    /// The marks file, with the marks of a kept unreadable copy folded in once it opens again.
    pub fn read_marks(&self) -> MarksRead {
        self.kept_copies()
            .into_iter()
            .fold(self.read_marks_at(&self.marks_path()), |found, (_, kept)| combine(found, kept))
    }

    /// Raises the stored marks of `account_id` to at least `marks` and returns them. Called after
    /// each committed page, so the file may lag the database but never lead it.
    pub fn raise_marks(&self, account_id: Uuid, marks: &Marks) -> Result<Marks, StoreError> {
        let main = self.read_marks_at(&self.marks_path());
        let main_state = main.clone();
        let kept = self.kept_copies();
        let mut file = kept.iter().fold(main, |found, (_, read)| combine(found, read.clone())).file();
        file.raise(account_id, marks);
        let sealed = self.sealer.seal(&file.encode()).map_err(|_| StoreError::Keystore)?;
        if main_state == MarksRead::Unreadable {
            if let Some(free) =
                self.kept_marks_paths().into_iter().find(|slot| !kept.iter().any(|(path, _)| path == slot))
            {
                fs::rename(self.marks_path(), free)?;
            }
        }
        write_atomic(&self.marks_path(), &sealed)?;
        for (path, read) in &kept {
            if matches!(read, MarksRead::Read(_)) {
                crate::files::remove_if_present(path)?;
            }
        }
        if matches!(main_state, MarksRead::Read(_)) {
            self.set_aside_dead_copies(&kept)?;
        }
        sync_dir(&self.dir)?;
        Ok(file.marks(account_id))
    }
}

impl IdentityStore<'_> {
    /// Moves every slot copy that did not open, while the live file did, to a free numbered name.
    fn set_aside_dead_copies(&self, kept: &[(PathBuf, MarksRead)]) -> Result<(), StoreError> {
        let slots = self.kept_marks_paths();
        let mut free = self.retired_marks_paths().filter(|path| !kept.iter().any(|(taken, _)| taken == path));
        for (path, read) in kept {
            if *read == MarksRead::Unreadable && slots.contains(path) {
                let Some(target) = free.next() else {
                    break;
                };
                fs::rename(path, target)?;
            }
        }
        Ok(())
    }
}

/// The marks of the live file and of a kept copy: each one that opens counts.
fn combine(main: MarksRead, kept: MarksRead) -> MarksRead {
    match (main, kept) {
        (MarksRead::Read(mut file), MarksRead::Read(kept)) => {
            for (account_id, marks) in &kept.accounts {
                file.raise(*account_id, marks);
            }
            MarksRead::Read(file)
        }
        (MarksRead::Read(file), _) | (_, MarksRead::Read(file)) => MarksRead::Read(file),
        (MarksRead::Unreadable, _) => MarksRead::Unreadable,
        (MarksRead::Missing, other) => other,
    }
}

/// Writes `bytes` to `path` atomically: a temporary file, `fsync`, a rename, `fsync` of the
/// directory, so a power loss cannot bring the old file back.
pub fn write_atomic(path: &Path, bytes: &[u8]) -> Result<(), StoreError> {
    let dir = path.parent().ok_or(StoreError::Corrupt)?;
    let mut temp_name = path.file_name().ok_or(StoreError::Corrupt)?.to_os_string();
    temp_name.push(TEMP_SUFFIX);
    let temp = dir.join(temp_name);
    {
        let mut file = fs::File::create(&temp)?;
        file.write_all(bytes)?;
        file.sync_all()?;
    }
    fs::rename(&temp, path)?;
    sync_dir(dir)
}

/// `fsync` of a directory, so a rename or a deletion in it survives a power loss.
fn sync_dir(dir: &Path) -> Result<(), StoreError> {
    fs::File::open(dir)?.sync_all()?;
    Ok(())
}

/// The §8 write order of an identity flow (sign-up, join, re-join, recovery, reset): one
/// transaction writes `sync_pending_identity`, the identity file is written and fsynced, then
/// `step3` runs the flow's local transaction, which sets `sync_account` and deletes the pending
/// row. A crash between the steps leaves a state the identity check on open resumes.
pub fn commit_flow<T>(
    conn: &mut Connection,
    files: &IdentityStore,
    identity: &IdentityFile,
    step3: impl FnOnce(&mut Connection) -> Result<T, StoreError>,
) -> Result<T, StoreError> {
    rejoin::begin(conn, identity.account_id, identity.device_id)?;
    files.write(identity)?;
    step3(conn)
}

/// Sign-out (§8): one transaction empties the `sync_*` tables, then the identity file is deleted;
/// the marks file stays. A crash between the two leaves an identity with an empty `sync_account`,
/// which the check on open reports as unknown and offers to finish.
pub fn sign_out(conn: &mut Connection, files: &IdentityStore) -> Result<(), StoreError> {
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    clear_sync_tables(&tx)?;
    tx.commit()?;
    files.delete()
}
