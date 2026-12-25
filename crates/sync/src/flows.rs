//! The account client logic of `docs/sync-protocol.md` §14, with no transport: each flow takes the
//! server's answers as values and returns what to send next and what to keep. Sign-up, login (a
//! sign-in, a re-auth or a reset login), unwrapping DK with the rollback check first, a passphrase
//! change, recovery, a server reset's passphrase rules, a key rotation, replacing the recovery key,
//! and what to do about an unconfirmed recovery key.

use uuid::Uuid;

use crate::crypto::{random_uuid, SecretKey};
use crate::error::SyncError;
use crate::keys::{open_wrap, read_wrap_version, seal_wrap, ExportKey, WrapKind, WrapVersion};
use crate::marks::Marks;
use crate::opaque::{self, LoginState, RegistrationState, ServerKey};
use crate::passphrase::{self, Assessment, Passphrase};
use crate::recovery::RecoveryKey;

/// What a `Debug` print shows in place of a wrap, an OPAQUE message or a hash: only its length.
struct Redacted(usize);

impl std::fmt::Debug for Redacted {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(formatter, "<redacted, {} bytes>", self.0)
    }
}

impl std::fmt::Debug for RegistrationAnswer {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter
            .debug_struct("RegistrationAnswer")
            .field("registration_response", &Redacted(self.registration_response.len()))
            .field("ksf_version", &self.ksf_version)
            .finish()
    }
}

impl std::fmt::Debug for LoginAnswer {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter
            .debug_struct("LoginAnswer")
            .field("credential_response", &Redacted(self.credential_response.len()))
            .field("ksf_version", &self.ksf_version)
            .finish()
    }
}

impl std::fmt::Debug for WrapState {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter
            .debug_struct("WrapState")
            .field("account_id", &self.account_id)
            .field("key_epoch", &self.key_epoch)
            .field("wrap_p", &Redacted(self.wrap_p.len()))
            .finish()
    }
}

impl std::fmt::Debug for SignUpRequest {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter
            .debug_struct("SignUpRequest")
            .field("account_id", &self.account_id)
            .field("account_name", &self.account_name)
            .field("registration_upload", &Redacted(self.registration_upload.len()))
            .field("wrap_p", &Redacted(self.wrap_p.len()))
            .field("wrap_r", &Redacted(self.wrap_r.len()))
            .field("recovery_auth_hash", &Redacted(self.recovery_auth_hash.len()))
            .field("ksf_version", &self.ksf_version)
            .field("device_id", &self.device_id)
            .finish()
    }
}

impl std::fmt::Debug for PassphraseUpload {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter
            .debug_struct("PassphraseUpload")
            .field("registration_upload", &Redacted(self.registration_upload.len()))
            .field("wrap_p", &Redacted(self.wrap_p.len()))
            .field("wrap_p_version", &self.wrap_p_version)
            .finish()
    }
}

impl std::fmt::Debug for RecoveryState {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter
            .debug_struct("RecoveryState")
            .field("account_id", &self.account_id)
            .field("key_epoch", &self.key_epoch)
            .field("wrap_r", &Redacted(self.wrap_r.len()))
            .field("wrap_p_version", &self.wrap_p_version)
            .field("wrap_p_generation", &self.wrap_p_generation)
            .finish()
    }
}

impl std::fmt::Debug for RotationRequest {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter
            .debug_struct("RotationRequest")
            .field("expected_epoch", &self.expected_epoch)
            .field("new_epoch", &self.new_epoch)
            .field("wrap_p", &Redacted(self.wrap_p.len()))
            .field("wrap_r", &Redacted(self.wrap_r.len()))
            .field("recovery_auth_hash", &Redacted(self.recovery_auth_hash.len()))
            .finish()
    }
}

impl std::fmt::Debug for RecoveryKeyRequest {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter
            .debug_struct("RecoveryKeyRequest")
            .field("wrap_r", &Redacted(self.wrap_r.len()))
            .field("wrap_r_version", &self.wrap_r_version)
            .field("recovery_auth_hash", &Redacted(self.recovery_auth_hash.len()))
            .finish()
    }
}

/// The first key epoch, wrap version and passphrase generation of a new account (§5, §6).
pub const FIRST_EPOCH: u32 = 1;
pub const FIRST_WRAP_VERSION: u32 = 1;
pub const FIRST_GENERATION: u32 = 1;

/// The server's `*/start` answer to a registration request.
#[derive(Clone)]
pub struct RegistrationAnswer {
    pub registration_response: Vec<u8>,
    pub ksf_version: u32,
}

/// The server's `login/start` or `reauth/start` answer.
#[derive(Clone)]
pub struct LoginAnswer {
    pub credential_response: Vec<u8>,
    pub ksf_version: u32,
}

/// The wrap state a `login/finish` or `reauth/finish` returns.
#[derive(Clone)]
pub struct WrapState {
    pub account_id: Uuid,
    pub key_epoch: u32,
    pub wrap_p: Vec<u8>,
}

/// A sign-up between `register/start` and `register/finish`.
pub struct SignUp {
    account_name: String,
    passphrase: Passphrase,
    state: RegistrationState,
    pub assessment: Assessment,
}

/// What `register/finish` sends (§14.2 step 4, §15).
#[derive(Clone)]
pub struct SignUpRequest {
    pub account_id: Uuid,
    pub account_name: String,
    pub registration_upload: Vec<u8>,
    pub wrap_p: Vec<u8>,
    pub wrap_r: Vec<u8>,
    pub recovery_auth_hash: [u8; 32],
    pub ksf_version: u32,
    pub device_id: Uuid,
}

/// What a sign-up keeps: the new identity's secrets (sealed into the identity file once the
/// server returns the device token), the recovery key to show once, and the first marks.
#[derive(Debug)]
pub struct SignedUp {
    pub account_id: Uuid,
    pub device_id: Uuid,
    pub data_key: SecretKey,
    pub recovery_key: RecoveryKey,
    pub marks: Marks,
}

/// Checks the passphrase (§13) and the account name, then starts the OPAQUE registration; the
/// request carries the normalized account name and the `registration_request`.
pub fn sign_up_start(typed_account_name: &str, typed_passphrase: &str) -> Result<(SignUp, Vec<u8>), SyncError> {
    let account_name = passphrase::normalize_account_name(typed_account_name)?;
    let (passphrase, assessment) = passphrase::check(typed_passphrase, &account_name)?;
    let (state, request) = opaque::registration_start(&passphrase)?;
    Ok((SignUp { account_name, passphrase, state, assessment }, request))
}

impl SignUp {
    pub fn account_name(&self) -> &str {
        &self.account_name
    }

    /// Finishes the registration (the pinned key checked first), makes the ids, DK and the
    /// recovery key, and seals `W_p` and `W_r` at epoch 1, version 1, generation 1.
    pub fn finish(
        self,
        answer: &RegistrationAnswer,
        pinned: &ServerKey,
    ) -> Result<(SignUpRequest, SignedUp), SyncError> {
        let registered = opaque::registration_finish(
            self.state,
            &self.passphrase,
            &answer.registration_response,
            answer.ksf_version,
            pinned,
        )?;
        let account_id = random_uuid()?;
        let device_id = random_uuid()?;
        let data_key = SecretKey::random()?;
        let recovery_key = RecoveryKey::generate()?;
        let wrap_p_version = WrapVersion { version: FIRST_WRAP_VERSION, generation: FIRST_GENERATION };
        let wrap_p = seal_wrap(
            WrapKind::Passphrase,
            &registered.export_key.wrap_key()?,
            account_id,
            FIRST_EPOCH,
            wrap_p_version,
            &data_key,
        )?;
        let wrap_r = seal_wrap(
            WrapKind::Recovery,
            &recovery_key.wrap_key()?,
            account_id,
            FIRST_EPOCH,
            WrapVersion { version: FIRST_WRAP_VERSION, generation: 0 },
            &data_key,
        )?;
        let mut marks = Marks::default();
        marks.raise_wrap_p(FIRST_EPOCH, FIRST_WRAP_VERSION, FIRST_GENERATION);
        let request = SignUpRequest {
            account_id,
            account_name: self.account_name,
            registration_upload: registered.upload,
            wrap_p,
            wrap_r,
            recovery_auth_hash: recovery_key.auth_hash()?,
            ksf_version: answer.ksf_version,
            device_id,
        };
        Ok((request, SignedUp { account_id, device_id, data_key, recovery_key, marks }))
    }
}

/// A login (sign-in, re-auth or reset login) between its two steps.
pub struct Login {
    passphrase: Passphrase,
    state: LoginState,
}

/// A finished login: the `export_key` and the passphrase it was made from (a reset compares it
/// with the new one). Wiped on drop; never printed.
pub struct Authenticated {
    pub export_key: ExportKey,
    passphrase: Passphrase,
}

impl std::fmt::Debug for Authenticated {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter.write_str("Authenticated(<redacted>)")
    }
}

/// Starts a login; the passphrase is normalized, not judged (the policy applies when one is set).
pub fn login_start(typed_passphrase: &str) -> Result<(Login, Vec<u8>), SyncError> {
    let passphrase = Passphrase::normalize(typed_passphrase);
    let (state, request) = opaque::login_start(&passphrase)?;
    Ok((Login { passphrase, state }, request))
}

impl Login {
    /// Finishes the login: `ksf_version`, then the OPAQUE proof, then the pinned server key, before
    /// the `export_key` is used. Returns the `credential_finalization` to send.
    pub fn finish(self, answer: &LoginAnswer, pinned: &ServerKey) -> Result<(Vec<u8>, Authenticated), SyncError> {
        let logged_in = opaque::login_finish(
            self.state,
            &self.passphrase,
            &answer.credential_response,
            answer.ksf_version,
            pinned,
        )?;
        Ok((logged_in.finalization, Authenticated { export_key: logged_in.export_key, passphrase: self.passphrase }))
    }
}

/// DK and the wrap fields it was opened with, plus the raised marks to write after the flow commits.
#[derive(Debug)]
pub struct Unwrapped {
    pub account_id: Uuid,
    pub key_epoch: u32,
    pub data_key: SecretKey,
    pub wrap_p: WrapVersion,
    pub marks: Marks,
}

impl Authenticated {
    /// §14.3 step 4 and §10 `Rollback`: the epoch and the `(key_epoch, W_p version)` pair are
    /// checked against the marks before the wrap is used; then `W_p` opens (else
    /// `SyncTamperSuspected { Aead }`) and the marks rise.
    pub fn unwrap_data_key(&self, wrap: &WrapState, marks: &Marks) -> Result<Unwrapped, SyncError> {
        let tampered = SyncError::TamperSuspected { check: crate::error::TamperCheck::Aead };
        marks.check_epoch(wrap.key_epoch)?;
        let claimed = read_wrap_version(WrapKind::Passphrase, &wrap.wrap_p).ok_or(tampered)?;
        marks.check_wrap_p(wrap.key_epoch, claimed.version)?;
        let (wrap_p, data_key) = open_wrap(
            WrapKind::Passphrase,
            &self.export_key.wrap_key()?,
            wrap.account_id,
            wrap.key_epoch,
            &wrap.wrap_p,
        )?;
        let mut raised = *marks;
        raised.raise_wrap_p(wrap.key_epoch, wrap_p.version, wrap_p.generation);
        Ok(Unwrapped { account_id: wrap.account_id, key_epoch: wrap.key_epoch, data_key, wrap_p, marks: raised })
    }

    /// Whether `new` is the passphrase this login used (after NFC).
    pub fn same_passphrase(&self, new: &Passphrase) -> bool {
        self.passphrase.as_bytes() == new.as_bytes()
    }
}

/// A new passphrase being registered (a change, a recovery or a reset), between `*/start` and the
/// upload.
pub struct NewPassphrase {
    passphrase: Passphrase,
    state: RegistrationState,
    pub assessment: Assessment,
}

/// Checks the new passphrase (§13) and starts its registration.
pub fn new_passphrase_start(typed_passphrase: &str, account_name: &str) -> Result<(NewPassphrase, Vec<u8>), SyncError> {
    let (passphrase, assessment) = passphrase::check(typed_passphrase, account_name)?;
    let (state, request) = opaque::registration_start(&passphrase)?;
    Ok((NewPassphrase { passphrase, state, assessment }, request))
}

/// Where a new `W_p` goes: the account, its epoch and DK, and the wrap fields it replaces (the new
/// one is sealed at `version + 1`).
pub struct WrapBase<'key> {
    pub account_id: Uuid,
    pub key_epoch: u32,
    pub data_key: &'key SecretKey,
    pub replaces: WrapVersion,
}

/// What `PUT /passphrase`, `recovery/finish` or a reset's rotation sends for the passphrase.
#[derive(Clone)]
pub struct PassphraseUpload {
    pub registration_upload: Vec<u8>,
    pub wrap_p: Vec<u8>,
    pub wrap_p_version: WrapVersion,
}

impl NewPassphrase {
    pub fn passphrase(&self) -> &Passphrase {
        &self.passphrase
    }

    /// Finishes the registration (the pinned key checked first) and seals `W_p` from the new
    /// `export_key` at `version + 1` and `generation + 1`: every passphrase set raises the
    /// generation (§6).
    pub fn finish(
        self,
        answer: &RegistrationAnswer,
        pinned: &ServerKey,
        base: &WrapBase,
    ) -> Result<PassphraseUpload, SyncError> {
        let registered = opaque::registration_finish(
            self.state,
            &self.passphrase,
            &answer.registration_response,
            answer.ksf_version,
            pinned,
        )?;
        let wrap_p_version = WrapVersion {
            version: base.replaces.version.checked_add(1).ok_or(SyncError::CryptoFailed)?,
            generation: base.replaces.generation.checked_add(1).ok_or(SyncError::CryptoFailed)?,
        };
        let wrap_p = seal_wrap(
            WrapKind::Passphrase,
            &registered.export_key.wrap_key()?,
            base.account_id,
            base.key_epoch,
            wrap_p_version,
            base.data_key,
        )?;
        Ok(PassphraseUpload { registration_upload: registered.upload, wrap_p, wrap_p_version })
    }
}

/// A recovery between `recovery/start` and opening `W_r`.
pub struct Recovery {
    recovery_key: RecoveryKey,
}

/// What `recovery/start` returns (§15).
#[derive(Clone)]
pub struct RecoveryState {
    pub account_id: Uuid,
    pub key_epoch: u32,
    pub wrap_r: Vec<u8>,
    pub wrap_p_version: u32,
    pub wrap_p_generation: u32,
}

/// Reads the typed recovery key (a typo is caught offline, `SyncRecoveryKeyTypo`) and returns
/// `auth_r` to send.
pub fn recovery_start(typed_recovery_key: &str) -> Result<(Recovery, SecretKey), SyncError> {
    let recovery_key = RecoveryKey::parse(typed_recovery_key)?;
    let auth = recovery_key.auth()?;
    Ok((Recovery { recovery_key }, auth))
}

impl Recovery {
    /// Checks the epoch and the `(key_epoch, W_p version)` pair against the marks before `W_r` is
    /// used, then opens `W_r`. The new `W_p` replaces the returned version and generation.
    pub fn open(&self, state: &RecoveryState, marks: &Marks) -> Result<(SecretKey, WrapVersion), SyncError> {
        marks.check_epoch(state.key_epoch)?;
        marks.check_wrap_p(state.key_epoch, state.wrap_p_version)?;
        let (_, data_key) = open_wrap(
            WrapKind::Recovery,
            &self.recovery_key.wrap_key()?,
            state.account_id,
            state.key_epoch,
            &state.wrap_r,
        )?;
        Ok((data_key, WrapVersion { version: state.wrap_p_version, generation: state.wrap_p_generation }))
    }
}

/// The numbers of a server reset (§14.5 step 2 and 4), from the restored server's epoch and `W_p`
/// fields (read without opening the wrap; a lie only raises them) and this device's marks.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ResetPlan {
    pub new_epoch: u32,
    /// The `W_p` the reset replaces: its version is the server's, its generation the larger of the
    /// restored one and this device's mark, so the new one is above both.
    pub replaces: WrapVersion,
    /// The passphrase changed after the restore point: the new one must differ from the login's.
    pub must_differ: bool,
}

/// Plans a reset.
pub fn plan_reset(server_epoch: u32, restored_wrap_p: WrapVersion, marks: &Marks) -> Result<ResetPlan, SyncError> {
    let new_epoch = server_epoch.max(marks.key_epoch).checked_add(1).ok_or(SyncError::CryptoFailed)?;
    Ok(ResetPlan {
        new_epoch,
        replaces: WrapVersion {
            version: restored_wrap_p.version,
            generation: restored_wrap_p.generation.max(marks.passphrase_generation),
        },
        must_differ: restored_wrap_p.generation < marks.passphrase_generation,
    })
}

/// The reset's passphrase rule (§14.5 step 2): below the generation mark a new passphrase equal to
/// the login one is refused; above it, keeping the login passphrase needs the user's explicit
/// confirmation after the warning.
pub fn check_reset_passphrase(
    plan: &ResetPlan,
    login: &Authenticated,
    new: &Passphrase,
    keep_confirmed: bool,
) -> Result<(), SyncError> {
    if !login.same_passphrase(new) {
        return Ok(());
    }
    if plan.must_differ {
        return Err(SyncError::ResetPassphraseReused);
    }
    if !keep_confirmed {
        return Err(SyncError::ResetKeepNeedsConfirmation);
    }
    Ok(())
}

/// What `POST /keys/rotate` sends for the keys (§14.5 step 3, 5).
#[derive(Clone)]
pub struct RotationRequest {
    pub expected_epoch: u32,
    pub new_epoch: u32,
    pub wrap_p: Vec<u8>,
    pub wrap_r: Vec<u8>,
    pub recovery_auth_hash: [u8; 32],
}

/// What a rotation keeps: the new epoch's DK, the recovery key to show, and the raised marks.
#[derive(Debug)]
pub struct Rotated {
    pub key_epoch: u32,
    pub data_key: SecretKey,
    pub recovery_key: RecoveryKey,
    pub wrap_p: WrapVersion,
    pub marks: Marks,
}

/// A key rotation after a re-auth (§14.5 step 3): a new DK at epoch `e + 1` and a new recovery
/// key; `W_p` from the same `export_key` at the next version with the same generation, `W_r` at
/// the next version.
pub fn rotate(
    authenticated: &Authenticated,
    current: &Unwrapped,
    wrap_r_version: u32,
) -> Result<(RotationRequest, Rotated), SyncError> {
    let new_epoch = current.key_epoch.checked_add(1).ok_or(SyncError::CryptoFailed)?;
    let data_key = SecretKey::random()?;
    let recovery_key = RecoveryKey::generate()?;
    let wrap_p_version = WrapVersion {
        version: current.wrap_p.version.checked_add(1).ok_or(SyncError::CryptoFailed)?,
        generation: current.wrap_p.generation,
    };
    let wrap_p = seal_wrap(
        WrapKind::Passphrase,
        &authenticated.export_key.wrap_key()?,
        current.account_id,
        new_epoch,
        wrap_p_version,
        &data_key,
    )?;
    let wrap_r = seal_wrap(
        WrapKind::Recovery,
        &recovery_key.wrap_key()?,
        current.account_id,
        new_epoch,
        WrapVersion { version: wrap_r_version.checked_add(1).ok_or(SyncError::CryptoFailed)?, generation: 0 },
        &data_key,
    )?;
    let mut marks = current.marks;
    marks.raise_wrap_p(new_epoch, wrap_p_version.version, wrap_p_version.generation);
    let request = RotationRequest {
        expected_epoch: current.key_epoch,
        new_epoch,
        wrap_p,
        wrap_r,
        recovery_auth_hash: recovery_key.auth_hash()?,
    };
    Ok((request, Rotated { key_epoch: new_epoch, data_key, recovery_key, wrap_p: wrap_p_version, marks }))
}

/// What `PUT /recovery-key` sends (§14.4).
#[derive(Clone)]
pub struct RecoveryKeyRequest {
    pub wrap_r: Vec<u8>,
    pub wrap_r_version: u32,
    pub recovery_auth_hash: [u8; 32],
}

/// "Replace the recovery key" (and the last step of a sign-up completed after a crash): a new key
/// and `W_r` at the next version over the current DK; the passphrase generation is untouched.
pub fn replace_recovery_key(
    current: &Unwrapped,
    wrap_r_version: u32,
) -> Result<(RecoveryKeyRequest, RecoveryKey), SyncError> {
    let recovery_key = RecoveryKey::generate()?;
    let version = wrap_r_version.checked_add(1).ok_or(SyncError::CryptoFailed)?;
    let wrap_r = seal_wrap(
        WrapKind::Recovery,
        &recovery_key.wrap_key()?,
        current.account_id,
        current.key_epoch,
        WrapVersion { version, generation: 0 },
        &current.data_key,
    )?;
    let request = RecoveryKeyRequest { wrap_r, wrap_r_version: version, recovery_auth_hash: recovery_key.auth_hash()? };
    Ok((request, recovery_key))
}

/// What a device does about the account's recovery key (§14.1).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RecoveryKeyAction {
    /// Confirmed: nothing.
    Nothing,
    /// Unconfirmed and generated by this device (its current or a former id): ask the user to
    /// create a new one.
    ReplaceUnconfirmed,
    /// Unconfirmed and generated elsewhere: only the notice, never a `PUT /recovery-key` on its own.
    NoticeOnly,
}

/// [`recovery_key_action`] for a device that is completing a sign-up a crash interrupted (§14.2,
/// G4-L2): the crashed attempt's key was never confirmed and its generating device id was never
/// committed anywhere, so the completing device owns the unconfirmed key and replaces it.
pub fn recovery_key_action_completing_sign_up(
    wrap_r_version: u32,
    wrap_r_created_by: Uuid,
    recovery_key_confirmed_version: u32,
    own_ids: &[Uuid],
) -> RecoveryKeyAction {
    let mut owners = own_ids.to_vec();
    owners.push(wrap_r_created_by);
    recovery_key_action(wrap_r_version, wrap_r_created_by, recovery_key_confirmed_version, &owners)
}

/// Decides [`RecoveryKeyAction`] from the account state in the login, re-auth and head answers.
pub fn recovery_key_action(
    wrap_r_version: u32,
    wrap_r_created_by: Uuid,
    recovery_key_confirmed_version: u32,
    own_ids: &[Uuid],
) -> RecoveryKeyAction {
    if recovery_key_confirmed_version >= wrap_r_version {
        RecoveryKeyAction::Nothing
    } else if own_ids.contains(&wrap_r_created_by) {
        RecoveryKeyAction::ReplaceUnconfirmed
    } else {
        RecoveryKeyAction::NoticeOnly
    }
}
