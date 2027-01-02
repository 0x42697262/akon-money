# Sync protocol (draft v1)

- Status: **draft v1**, for phase 2 (local) to drive test-first work. Decided by
  [ADR 0029](adr/0029-server-model-e2ee-op-log-sync.md); threats in
  [threat-model.md](threat-model.md); which settings sync in [sync-app-state.md](sync-app-state.md).
- Nothing here is implemented yet. Until sync ships, the app is local-only.
- Items still to decide are marked **open (O-n)** and collected in §20. The owner's decisions of
  2026-12-25 (proposal §9, A1–C3) are applied and marked DECIDED there. Claims not checked against
  a primary source are marked **unverified**.
- MUST, MUST NOT, SHOULD and MAY have their RFC 2119 meaning.
- Every number below is a named constant (§17); tests use the constants, not the literals.

## 1. Scope

One account per person, several devices of that person, no sharing. Every device holds the full
dataset in its local SQLite and works offline. The server orders and stores encrypted ops, never
reads them, and is not trusted with content (ADR 0029 §4).

Synced entity kinds in v1:

| Kind | Local rows | Entity id |
|---|---|---|
| `expense` | one `expenses` row plus its `expense_tags` rows | random UUIDv4 |
| `tag` | one `tags` row | random UUIDv4 |
| `setting` | one `app_state` row | UUIDv5(`SYNC_UUID_NAMESPACE`, `"setting:" + key`) |
| `rate` | one `exchange_rates` row | UUIDv5(`SYNC_UUID_NAMESPACE`, `"rate:" + from + "/" + to + "/" + rate_date`) |

Settings and rates use name-based ids, so two devices that write the same key or fetch the same
rate address the same entity. `SYNC_UUID_NAMESPACE` was generated once in phase 2 and is frozen:
`4da72970-a35f-402b-8771-1c4b919596e5` (O-1, decided in phase 2). Changing it would give every
setting and rate a new id, so it never changes.

## 2. Identifiers

| Id | Made by | Format | Notes |
|---|---|---|---|
| `account_id` | client, at registration | UUIDv4 | The server refuses a collision. Not secret. |
| `account_name` | user, at registration | NFC, then the locale-independent Unicode lowercase mapping (Rust `str::to_lowercase`), then NFC again; 3–64 code points | The OPAQUE credential identifier (**open O-2**: a name or a generated id on the printed sheet). |
| `device_id` | client, at each sign-in | UUIDv4 | A new id on every sign-in. Kept in the identity file outside the database (§14.7), so a `.db` backup or copy never carries it to another device. |
| `op_id` | client, per op | UUIDv4 | Unique per account; the server's idempotency key. |
| entity id | §1 | UUID | Stored as `uuid` columns on `expenses` and `tags` (§8). |
| `snapshot_id` | server | UUIDv4 | |

In binary headers a UUID is its 16 raw bytes; in JSON and SQLite it is the lowercase hyphenated
text form.

## 3. Hybrid logical clock (HLC)

An HLC value is `(ms, counter, device_id)`:

- `ms`: 48-bit Unix time in milliseconds;
- `counter`: 16 bits, `0..=HLC_COUNTER_MAX` (`0xFFFF`);
- `device_id`: the authoring device, which makes every value unique and is the tiebreak.

**Text form** (stored and sent): `{ms:012x}-{counter:04x}-{device_id as 32 lowercase hex}`, 50
characters. Plain byte order of the text equals the order of the tuple, so `ORDER BY hlc` works.

**Rules** (the clock is passed in; domain code never reads the system clock). `l` is the device's
stored last value; `tick(m, c)` means `(m, c)`, or `(m + 1, 0)` if `c` would pass
`HLC_COUNTER_MAX`.

1. *Local event* (every captured op, including bulk writes and restores) for entity `x`:
   - device step: `t = tick(now, 0)` if `now > l.ms`, else `tick(l.ms, l.c + 1)`; set `l = t`;
   - **per-entity bump:** if `x` has a register row with `row.hlc >= t`, the op is stamped
     `tick(row.ms, row.c + 1)` with this device's id instead; `l` stays at `t` (the bump never
     drags the device clock);
   - so a local write is always above the entity's current winner: it wins locally, and it wins
     on every device that has seen the same winner.
2. *Receive* a remote value `r` while applying a pulled op or a snapshot entity:
   - if `r.ms <= now + MAX_CLOCK_DRIFT_MS`: `m = max(l.ms, r.ms, now)`; counter `max(l.c, r.c) + 1`
     if `m == l.ms == r.ms`, `l.c + 1` if `m == l.ms`, `r.c + 1` if `m == r.ms`, else `0`; then
     `l = tick(m, counter)`;
   - else the remote clock is clamped out: `l` advances as for a local device step, ignoring `r`.
     The op is still applied with its own `r` (merging never depends on the receiver's clock).
   - receiving never fails: if the new `l` would reach `HLC_MS_LOCAL_LIMIT`, or the device step fails
     because this device's own clock is at or beyond it, `l` stays as it is. A receive under a wrong
     clock therefore never parks `l` at the limit, and fixing the clock is enough (§21 L4). Decided in
     phase 2 (gate B L1: the first wording stopped at `HLC_MS_REJECT_AT`, which locked writes out for
     good).
3. The new `l` is saved in the same transaction as the op it stamped or applied.

**Ceiling and headroom.**

- A payload whose `hlc.ms >= HLC_MS_REJECT_AT` (2^47, the year 6429) is malformed (§7.3). The rule
  uses a constant, not the receiver's clock, so every device decides the same way.
- A device never writes an op that others would reject. A local stamp (a device step or a bump)
  whose `ms` would reach `HLC_MS_LOCAL_LIMIT` (2^46, the year 4199) is refused, and the write fails
  as a whole:
  - after a bump (the entity's winner is far in the future, a stolen device or a wrong clock):
    `SyncClockPoisoned`, and the app offers "Rotate keys", whose clamp (§14.5) brings the winner
    back to now so the write succeeds afterwards;
  - after a device step (this device's own clock is far in the future): `SyncDeviceClockWrong`,
    and the app asks to fix the clock.
  - **Automatic writes are skipped, never failed:** a write the app makes on its own inside a pull
    (a renumber op, a fallback rebase, an own rebase, an alias or tag-number settings rewrite) that
    the HLC limit refuses, or that the size limit refuses
    (`SyncValueTooLarge`, §8), is left out, its code name logged, and the rest of the transaction
    commits. A value a thief planted can therefore never block a pull, nor
    the pull to the head that a rotation needs; the skipped write runs again after the clamp, or,
    for a size refusal, after the user trims the value.
- Any fixed ceiling with a finite counter has a last value, so a bump can never be promised to fit;
  the refusal replaces that promise. The gap between `HLC_MS_LOCAL_LIMIT` and `HLC_MS_REJECT_AT` is
  the headroom: every op an honest device writes is below both, and the gap from `HLC_MS_REJECT_AT`
  to 2^48 keeps `tick` from ever overflowing the 48-bit field.

A device clock far in the future makes that device's writes win against concurrent writes until
real time catches up, but never against a later local write anywhere (the bump). A device with DK
can still choose any HLC below the ceiling; key rotation clamps such values (§14.5).

## 4. Op payload (the plaintext body)

UTF-8 JSON, one object:

```json
{
  "kind": "expense",
  "id": "4f0c2c4e-6a59-4c1e-9d55-0f6c1d2b9a10",
  "hlc": "0193f1e2a3b4-0000-6b1f0c9e2d4a4f7e8a1b2c3d4e5f6071",
  "deleted": false,
  "state": { }
}
```

- `deleted: true` is a tombstone; `state` is then `null`.
- A payload MUST be rejected as invalid (§7.3) if `hlc`'s device part differs from the header's
  `device_id`.
- Unknown fields inside `state` MUST be kept (§12).

**`state` per kind** (field names follow the v7 columns; values are exactly what the store holds):

| Kind | Fields |
|---|---|
| `expense` | `amount_minor` (i64), `currency_code`, `currency_exponent` (i64), `main_amount_minor` (i64), `main_currency_code`, `exchange_rate` (decimal text), `rate_source`, `rate_date`, `notes`, `spent_at` (the stored text, any of the forms the store holds), `created_at`, `updated_at`, `tags` (sorted, distinct tag entity ids) |
| `tag` | `number` (i64 ≥ 0, the tag number the user sees and may edit; stored as `tags.id`), `name`, `color`, `category`, `is_transfer` (bool), `created_at`, `updated_at` |
| `setting` | `key`, `version` (i64), `value` (exact string, §7.6), `updated_at` |
| `rate` | `from_code`, `to_code`, `rate_date`, `rate` (decimal text), `source`, `fetched_at` |

**Identity is the UUID.** A tag's number (`tags.id`, user-visible and editable with
`akon-money.modifiableTagIds`) is synced data, the same on every device (§7.4); expenses refer to
tags by entity id, never by number. Expense ids (`expenses.id`) stay local and may differ per
device, including where `akon-money.showTransactionIds` shows them (decided 2026-12-25, A1).

**Padding.** Before encryption the body is `u32_be(len) || json || zero bytes`, padded to the
smallest size in `PAD_BUCKETS` (1,024, 2,048, 4,096, … 65,536 bytes) that fits. A decrypted body
with a wrong length or non-zero padding is malformed. The 1,024-byte floor puts tombstones and
ordinary upserts of every kind (a tombstone is about 150 bytes, an expense upsert with a few tags
about 500) in the same bucket, so the server cannot tell a create, an edit and a delete apart. An
expense with many tags or a long setting value lands in a larger bucket, which shows only that it
is large.

## 5. Envelope

Binary, big-endian. The 90-byte header is the AEAD associated data, byte for byte.

| Offset | Size | Field | Rule |
|---|---|---|---|
| 0 | 2 | `format_version` | u16; `1` for this draft |
| 2 | 16 | `account_id` | |
| 18 | 16 | `op_id` | |
| 34 | 16 | `device_id` | |
| 50 | 8 | `device_seq` | u64, starts at 1, +1 per op of this device |
| 58 | 4 | `key_epoch` | u32, starts at 1 |
| 62 | 4 | `body_len` | u32, ciphertext length including the 16-byte tag |
| 66 | 24 | `nonce` | random, from the OS RNG, fresh for every encryption |
| 90 | `body_len` | ciphertext | XChaCha20-Poly1305(`K_op[key_epoch]`, nonce, padded body, AAD = bytes 0..90) |

- The server-assigned `seq` is not in the envelope (it does not exist when the client encrypts).
  The server returns it next to the envelope.
- `body_len - 16` MUST be one of `PAD_BUCKETS`, so the server can check padding classes without
  the key.
- A retried op is re-encrypted with a new nonce; the server deduplicates by `op_id`, so the
  ciphertext may differ between attempts.

## 6. Keys and encryption

| Key | Derivation |
|---|---|
| `DK[e]` | 32 random bytes, one per key epoch `e` |
| `K_op[e]` | HKDF-SHA256(ikm `DK[e]`, no salt, info `"akon-money/v1/op"`) |
| `K_snap[e]` | HKDF-SHA256(`DK[e]`, info `"akon-money/v1/snapshot"`) |
| `K_name[e]` | HKDF-SHA256(`DK[e]`, info `"akon-money/v1/device-name"`) |
| `K_wrap_p` | HKDF-SHA256(OPAQUE `export_key`, info `"akon-money/v1/wrap/passphrase"`) |
| `RK` | 32 random bytes, the printed recovery key |
| `K_wrap_r` | HKDF-SHA256(`RK`, info `"akon-money/v1/wrap/recovery"`) |
| `auth_r` | HKDF-SHA256(`RK`, info `"akon-money/v1/auth/recovery"`); the server stores SHA-256(`auth_r`) |

- **Wraps:** `W_p = XChaCha20-Poly1305(K_wrap_p, nonce, DK[e])` and the same for `W_r` with
  `K_wrap_r`. Each wrap has **its own version counter** (`W_p` and `W_r` are replaced at different
  times), carried in the blob: `u32 version ‖ nonce ‖ ciphertext` for `W_r`, with AAD = label ‖
  `account_id` ‖ u32 `key_epoch` ‖ u32 `version`; `W_p` adds the passphrase generation below, to
  both the blob and the AAD (label ‖ `account_id` ‖ u32 `key_epoch` ‖ u32 `version` ‖ u32
  `passphrase_generation`). Whoever reads a wrap therefore always has the version it was
  sealed with. A client replacing a wrap seals it with the current version + 1; the server stores
  it only if that is its stored version + 1 (compare-and-set), else `409 WrapVersionStale`.
- **Wrap labels** (decided in phase 3): the label in a wrap's AAD is the text of its HKDF `info`,
  `akon-money/v1/wrap/passphrase` for `W_p` and `akon-money/v1/wrap/recovery` for `W_r`, so the two
  AADs can never collide. All integers are big-endian. A wrap that does not open after the server
  answered for an authenticated account is `SyncTamperSuspected { Aead }`.
- **`W_p` also carries a passphrase generation:**
  `u32 version ‖ u32 passphrase_generation ‖ nonce ‖ ciphertext`, both bound in the AAD. The
  generation is 1 at sign-up and grows by one each time a passphrase is set (a passphrase change, a
  recovery, a reset's re-registration); a key rotation or a recovery-key replacement keeps it. It
  tells a device whether the passphrase changed since a given `W_p`, which the version alone cannot
  (a rotation also replaces `W_p`).
- **OPAQUE ciphersuite:** OPRF ristretto255, key exchange TripleDH over ristretto255 with SHA-512,
  key stretching Argon2id with `ARGON2_M_KIB = 65,536`, `ARGON2_T = 3`, `ARGON2_P = 4`. The server
  stores `ksf_version` with the account and returns it from every `*/start` call, before the client
  runs the key stretching; a client that does not know the version stops with `SyncAppTooOld`.
  Raising the parameters means a new registration (the passphrase-change flow).
  - Phase 3 details: `ksf_version` 1 (`KSF_VERSION`) names these parameters. The key stretching is
    the app's own `opaque-ke` `Ksf` over the accepted `argon2` 0.6.0 (the `argon2` feature of
    `opaque-ke` 4.0.1, which would pull `argon2` 0.5, stays off), with the same 16 zero bytes of
    salt that `opaque-ke`'s own Argon2 support uses (the stretched OPRF output is already unique
    per user and server) and an output of Nh = 64 bytes.
  - Every login binds the context string `akon-money/v1/opaque` (RFC 9807 §6.1), so a transcript
    of this app is never valid for another application; the identities are the defaults (the
    public keys).
- **The pinned server key** (`PINNED_OPAQUE_SERVER_KEY`) is checked on every OPAQUE flow: the
  login and re-auth responses (§14.3), and the registration responses of sign-up, passphrase
  change and recovery, before the registration upload is sent. In a registration response the
  key sits after the evaluated element, so the client checks it before any key stretching; in a
  login response it is masked, so it is checked right after the proof and before `export_key` is
  used. Until phase 4 deploys the server and pins its key with a known-answer test, the constant is
  unset and every flow fails closed with `SyncServerKeyMismatch` (phase 3).
- `auth_r` may go to the server in plain (over TLS): it is a 256-bit value derived with a label of
  its own, so it reveals nothing about `K_wrap_r`, and a fast hash is enough for it (the Signal
  recovery-password pattern). Recovery therefore keeps working even if the OPAQUE server setup is
  lost.
- Secrets are held in `zeroize` types and never logged, put in `app_state`, or sent to Kotlin
  except as the sealed blob (§14.7).

## 7. Apply and merge

### 7.1 The register

Each device keeps one row per entity in `sync_entity` (§8): `(kind, id) → (hlc, deleted, payload)`.
The materialized tables (`expenses`, `tags`, `app_state`, `exchange_rates`) are a function of
these rows (§7.4, §7.5).

### 7.2 Last writer wins

Applying a valid op `o` for `(kind, id)`:

1. If `sync_entity` has no row: insert `o`.
2. Else if `o.hlc > row.hlc` (text order, §3): replace the row with `o`.
3. Else (lower or equal): keep the row; `o` is recorded as seen and changes nothing.

A tombstone is an ordinary state: a later upsert brings the entity back, an earlier one loses.
Applying the same op twice equals applying it once; applying any set of ops in any order gives
the same register. Those two properties are what the convergence tests check (§19.1).

### 7.3 Validation

Every device validates a decrypted payload before step 7.2, with the same Rust rules:

- the JSON shape of §4; the id rule of §1 for `setting` and `rate`; `hlc` well-formed, below
  `HLC_MS_REJECT_AT`, and its device part equal to the header's `device_id`;
- `state` values pass the rules a `.db` restore accepts (`store::read::backup_values`), not the
  editor's stricter input rules, so any row a device can hold (for example an old unreadable
  `spent_at`) can sync;
- `expense.tags` are well-formed UUIDs, sorted and distinct.

Every decrypted op has exactly one of four outcomes:

| Outcome | When | Kept as |
|---|---|---|
| **Applied** | passes every rule | the register (§7.2) |
| **Deferred** | a newer `format_version` or an unknown `kind` (§12) | `sync_pending`, plaintext |
| **Invalid value** | the shape is right, but a `state` value fails a value rule: an unknown currency or `rate_source`, a value out of range, a tag reference that is not a UUID | `sync_rejected` with its plaintext payload and the app's `VALIDATION_VERSION`; never a winner while invalid |
| **Malformed** | wrong padding or length, not JSON, a missing or mistyped `kind`, `id`, `hlc`, `deleted` or `state`, the HLC device part differs from the header, an HLC at or above the ceiling, the `setting` or `rate` id rule fails | `sync_rejected`, code only; never retried (only a bug or a device with DK produces it) |

- After an app update raises `VALIDATION_VERSION`, every invalid-value op is validated again and
  applied by §7.2 if it now passes; order does not matter.
- **Loosening** a value rule (a new currency, a new `rate_source`) raises `VALIDATION_VERSION`.
  **Tightening** a rule for already-synced data raises `format_version` (§12), so older ops keep the
  rules of their version.
- Devices on the same app version decide the same way; devices on different versions converge once
  they run the same version.

### 7.4 Cross-entity rules (materialization)

The register is per entity; a few store invariants span entities. They are applied when the
register is materialized, as pure functions of the live register, so they converge too:

- **Tag references.** An expense lists tag entity ids. A link is materialized in `expense_tags`
  only while that tag is live. A deleted tag needs no expense ops; a tag that arrives later
  appears on its expenses then.
- **Order key.** Where tags are ordered below, the key is `(created_at, id)`: the stored
  `created_at` text, then the entity UUID text, both compared byte by byte.
- **The same tag name means the same tag** (`tags.name UNIQUE`, byte for byte; decided
  2026-12-25, A2). Two devices can create or rename tags to the same name offline. Among live tags
  with the same name, the one with the smallest order key is the canonical tag; the others are its
  aliases: they are not materialized, and every expense link to an alias is materialized as a link
  to the canonical tag (one link if the expense lists both). Every device computes the same merge.
  - A local **delete or rename** of a tag applies the same change, in the same transaction, to every
    live alias of it (one op each), so a merged duplicate never reappears as a "deleted" or
    "renamed" tag.
  - When a pull turns one of this device's tags into an alias, this device rewrites that tag's
    number to the canonical tag's number in the tag-number settings it last wrote itself (whose
    register HLC carries this device's current or a former id, `sync_former_ids`), as local ops in
    the pull's transaction.
  - A local rename onto an existing name is still refused (`TagNameTaken`), as today. If the
    canonical tag is deleted elsewhere, the next alias in order-key order becomes canonical.
- **Tag numbers are synced and unique** (decided 2026-12-25, A1). Among canonical tags with the
  same `number` (two devices took the same free number offline), the smallest order key keeps it.
  Each other one is **renumbered by an op**, so the result is stable:
  - who: any device that sees the collision after pulling to the head, at once, so a silent last
    writer (a phone in a drawer) never leaves the tag on a provisional number;
  - what: one op per losing tag, in order-key order, setting `number` to one more than the largest
    `number` of any live tag row in the register (aliases included); a loser whose number would
    pass the `i64` range is not materialized and gets no op (phase 2; unreachable from the app);
  - concurrent renumbers converge by §7.2, and a renumber that collides again is resolved the
    same way; this ends once devices sync without renumbering at the same moment. Until the op
    arrives, every device materializes the losing tag with that same provisional number;
  - **own settings follow the tag:** whenever a transaction (a pull or a local write) changes the
    materialized number of a tag, and that tag's register row before the transaction carries this
    device's current or a former id, or the change is this device's own edit, this device rewrites
    the old number to the new one in the tag-number settings it last wrote itself, in the same
    transaction. So the losing tag's author moves its settings from the lost number to the
    provisional one when it first sees the collision, and again to the final number when the
    renumber arrives; only that device's settings surely meant the losing tag.
  - Materializing a number change rewrites `tags.id` and its `expense_tags` rows in one
    transaction with deferred foreign keys, as `write::tags::update` does today. A local create
    picks a free number as today; a local change onto a number in use is still refused
    (`TagIdOrNameTaken`).
- **Values that hold tag numbers** (`setting` values marked in `sync-app-state.md`) sync as their
  exact strings. A number names whichever tag holds it now, or no tag, which readers treat like a
  deleted tag's number today. The two rewrites above keep each device's own settings on the right
  tag; a value last written by another device that used a lost or aliased number points at the
  number's new owner or at nothing. That is a limit of number-keyed settings, which Hard
  constraint 2 keeps.

### 7.5 Main currency changes

Changing `akon-money:main-currency:v1` rebases every expense's main amount in Rust, and fails as a
whole without a rate for every foreign expense date (`RateMissing`, `MainCurrencyNeedsDates`), as
today.

- **Only the author rebases everything.** The device that changes the setting writes, in one
  transaction, the `setting` op and an `expense` upsert for every rebased expense. Receivers never
  rebase the whole ledger.
- **Each device rebases its own mismatched expenses.** After pulling to the head (never on a
  partial page), a device rebases every live expense whose `main_currency_code` differs from the
  setting's value and whose register HLC carries its current or a former id (`sync_former_ids`),
  with the rate rules of today, and writes an upsert. There is no condition on HLC order, so this
  covers edits and offline **creates** made before the device saw the change, and edits under a
  losing concurrent change. A device must pull to the head before its append succeeds (§9), so
  every expense that reaches the server after the change was written by a device that has seen
  it. Exactly one device is responsible for each expense, so no op floods; two concurrent changes
  (USD and EUR) end with the winning setting and every expense rebased to it.
- **Fallback.** A mismatched expense whose last writer is revoked (per the device list), or that is
  still mismatched `REBASE_FALLBACK_DAYS` after the setting's HLC time by this device's clock (a
  phone in a drawer), is rebased by any device that sees it after pulling to the head. Concurrent
  fallback rebases converge by §7.2.
- **If the responsible device lacks a rate**, the expense stays as it is and the device retries when
  rates change (rates sync too).
- **Pending rebase is new behavior.** Neither `crates/store` nor `crates/analytics` has a pending
  concept today. It must land before sync is switched on (phase 5; deferred from phase 2, where
  nothing can be pending because nothing syncs): an expense whose `main_currency_code` differs from
  the setting is "pending rebase", every report engine leaves it out of main-currency sums, and
  reports show how many are pending, so two main currencies are never added together. The analytics
  goldens gain cases for it (§19.1 C10). An expense with `amount_minor <= 0` is never rebased (the
  local rebase skips it as it always has) and therefore never counts as pending: it adds nothing to a
  sum.

### 7.6 Settings

`setting.value` is the exact stored string, so `app_state` stays byte-compatible (Hard constraint
2). Keys the app does not read (left by the old app) sync too, unchanged. Keys and wraps are never
in `app_state` (§14.7).

**Device-only keys** (decided 2026-12-25, A5; the sync schedule added in v0.8.2, the scan reader in
0.9.0, the Add button style in 0.10.0, the scan progress detail and review layout in 0.14.0) are
the constant `DEVICE_ONLY_KEYS`: `akon-money:home-last-page:v1`, `akon-money:history-last-page:v1`,
`akon-money:dynamic-color:v1`, `akon-money:sync-schedule:v1`, `akon-money:scan-reader:v1`,
`akon-money:add-button-style:v1`, `akon-money:scan-progress-detail:v1` and
`akon-money:scan-review-layout:v1`. Every other key syncs, the theme included. A device-only key:

- is never captured in the outbox and never written into a snapshot;
- keeps its local value through sign-in (§14.3) and key rotation;
- restored from a `.db` backup, changes only this device (§14.7);
- received in an op anyway (a bug or a newer app that changed the list) is recorded as seen and
  not materialized.

Moving a key into or out of the list later is a protocol change with its own `format_version`
decision.

## 8. Local capture: schema v8 and the outbox

Schema v8 is one forward, additive migration in `crates/store/src/db.rs` (Hard constraint 1); the
pre-migration copy `<db>.pre-v7.bak` is made as for every step. Proposed shape (final in phase 2):

| Change | Purpose |
|---|---|
| `expenses.uuid TEXT`, `tags.uuid TEXT`, each backfilled with a random UUIDv4 per row from SQLite's generator (`randomblob`, seeded by the OS), then a unique index; an insert without one gets one from a trigger | entity ids (fixtures overwrite them from a seeded generator) |
| `sync_account` (one row): `account_id`, `device_id` (copies, checked against the identity file on open), `server_url`, `key_epoch`, `hlc_last`, `next_device_seq`, `pulled_seq`, `head_high_water`, `snapshot_id`, `snapshot_base_seq` | device sync state; no secrets |
| `sync_entity(kind, id, hlc, deleted, payload)`, primary key `(kind, id)` | the register (§7.1), tombstones included |
| `sync_outbox(device_seq PRIMARY KEY, op_id UNIQUE, kind, entity_id, hlc, payload, created_at)` | ops not yet acknowledged |
| `sync_device_seq(device_id PRIMARY KEY, last_device_seq)` | tamper checks (§10); this device's own row moves on every acknowledgment |
| `sync_former_ids(device_id PRIMARY KEY)` | this device's earlier `device_id`s after re-joins, for the "own writes" rules (§7.4, §7.5) |
| `sync_pending_identity` (at most one row): `account_id`, `device_id` | an identity flow between its two transactions (§8 write order); the live `sync_account` stays untouched until the second one |
| `sync_rejoin_stage(kind, id, hlc, deleted, payload)`, `sync_rejoin_stage_state` (account, epoch, staged cursor, snapshot), `sync_rejoin_stage_device_seq`, `sync_rejoin_stage_pending`, `sync_rejoin_stage_rejected` | the account's state downloaded during a join or re-join, kept apart from the live register until the second transaction (§14.3) |
| `sync_own_ops(device_seq PRIMARY KEY, op_id UNIQUE)` | this device's acknowledged ops, kept until a snapshot covers them, for the `OwnOps` check |
| `sync_pending(op_id PRIMARY KEY, seq, device_id, device_seq, format_version, body, reason)` | deferred ops (§12); `body` is the decrypted, still padded plaintext, so a key rotation never makes it unreadable; keyed by `op_id` because an op held in a snapshot has no seq any more (a re-join merges by `op_id` too) |
| `sync_rejected(op_id PRIMARY KEY, seq, device_id, format_version, code, body, validation_version)` | rejected ops (§7.3); `body` (plaintext) only for invalid-value rows, which are validated again after an update, with the header's device and format version that validation needs |
| `sync_dirty(kind, key)` | the entities the current write touched, recorded by triggers on the domain tables while `sync_account` has a row; emptied by capture before the write commits |

Capture rules:

- **How capture finds what changed** (phase 2): triggers on `expenses`, `expense_tags`, `tags`,
  `app_state` and `exchange_rates` record the touched entity in `sync_dirty`, only while
  `sync_account` has a row; every store write runs the capture step before it commits. An entity
  whose table row equals what its register row materializes to writes no op, so restoring unchanged
  data or deleting a tag writes no expense op. A local edit keeps the stored `tags` list when it
  materializes to the same tags (so links to a deleted tag come back with the tag) and otherwise
  writes the materialized tags. Within one write, upserts are written before tombstones.
- Capture runs while `sync_account` has a row and the identity check below did not find a
  mismatch. Before sign-up nothing is captured; the first snapshot (§11) carries the whole state.
- **Write order: the database is the commit point, and the live register is never moved.** Every
  flow that changes the identity (sign-up, join, re-join, recovery, reset) does its network work
  first, without touching the live tables, then commits in this order:
  1. one transaction writes `sync_pending_identity` (the new `account_id` and `device_id`); the
     live `sync_account`, register and outbox are unchanged, and capture goes on against them;
  2. the sealed identity file is written atomically: a temp file, `fsync` of the file, a rename,
     `fsync` of the directory, so a power loss cannot bring the old file back after step 3;
  3. holding the store's connection lock, the flow first writes any automatic backup it needs (the
     online backup cannot run inside a write transaction on the same connection), then one
     transaction, still under that lock (so no write lands in between), applies
     the flow's local part (§14.2, §14.3, §14.5) against the live tables as they are at that
     moment, sets `sync_account` to the new identity, adds the previous `device_id` to
     `sync_former_ids`, and deletes `sync_pending_identity`.

  Sign-out runs the other way round: one transaction empties the `sync_*` tables (after pushing
  the outbox, or a warning that unpushed edits stay local only), then the identity file is
  deleted.
- **Identity check on open.** `:data` passes the identity's `account_id` and `device_id` (not the
  secrets) to the store when it opens the database, or says that the identity is unknown. Four
  cases, checked in this order:
  - **Resume:** `sync_pending_identity` has a row, or the identity names an id in `sync_former_ids`.
    An identity flow was interrupted; this is never a mismatch, and nothing has been replaced yet.
    If the identity names the pending identity, the file write finished: run step 3 (fetching the
    staged state again with the new token if it is incomplete; if that token has expired,
    `DEVICE_ACTIVATION_TTL`, the fetch gets `401`: delete the pending row and the stage, and ask the
    user to sign in again). Otherwise the file write did not happen and the new token is lost:
    delete the pending row and the stage, and ask the user to sign in again. Until step 3 runs, the
    live register is complete, so capture and the per-entity bump work as always, and step 3 later
    takes every such edit into account.
  - **Match:** the identity's `account_id` and `device_id` equal `sync_account`'s: sync as normal.
  - **Unknown, never destructive:** `sync_account` exists but the identity file is missing or cannot
    be read (an AndroidKeyStore key the OS invalidated, an unseal error, a transient failure), or
    the identity file exists but `sync_account` is empty (a sign-out interrupted after its database
    step, or a database emptied outside the app). **Nothing is emptied or dropped:** the register,
    outbox and `sync_own_ops` stay; while `sync_account` exists, local edits keep being captured
    into the outbox under the old `device_id`, so no edit escapes sync; no network sync runs; the
    app asks the user to sign in again (or, after an interrupted sign-out, offers to finish it). A
    read failure is retried on the next open. Signing in to the account named by
    `sync_account.account_id` is a re-join with the kept register (§14.3); any other sign-in is a
    join, with its warning and automatic backup.
  - **Mismatch, the only destructive case:** no pending row, a readable identity file, and it names
    another `account_id` than `sync_account`, or a `device_id` that is neither
    `sync_account.device_id` nor in `sync_former_ids`. The database belongs to another device
    (copied outside the app). The store empties every `sync_*` table in one transaction, and the
    device re-joins (§14.3) with an empty register, so its tables become the account's data. No app
    flow reaches this: the not-signed-in restore drops `sync_*`, the signed-in restore is a row
    diff, every identity flow keeps the live `sync_account` until its step 3, and a pending row
    always means resume.
- Every store write that changes a synced entity, including bulk ones (CSV import, backup restore,
  rename category, delete many, restore many, rebase main currency, tag bulk add and remove),
  writes in the same transaction: the domain rows, the new `sync_entity` row, and one outbox row
  per changed entity with the next `device_seq` and an HLC from §3 rule 1. A local write always
  wins locally because of the per-entity bump, whatever the device clock says.
- **No op too large to send.** Capture encodes each payload and refuses a write whose padded body
  would exceed `MAX_OP_PLAINTEXT_BYTES`: the whole write fails with `SyncValueTooLarge { kind }`
  and nothing is stored. That covers an oversized `app_state` value, a restored row with a huge
  note, and a sign-up register fill. At sign-up the app names what is too large: a setting the app
  reads is trimmed through its screen; a key the app no longer reads (a Tauri-era key such as
  `akon-money:metrics:impulse-cats:v1`, which no screen edits) is offered for removal, after an
  automatic sign-up backup that is kept like a join backup (§14.3); then the sign-up succeeds.
  So an op that can never be encrypted never reaches the outbox, where, pushed in `device_seq`
  order, it would block every later op and every snapshot.
- Encryption happens at push time, not in the write transaction, so a key rotation between the
  write and the push only changes the epoch used.
- When the server acknowledges an outbox row (§9), the row moves to `sync_own_ops` and
  `sync_device_seq` for this device moves to its `device_seq`, in one transaction.

## 9. Push and pull

**Push** (`POST /v1/ops`):

1. Take up to `MAX_BATCH_OPS` outbox rows (at most `MAX_BATCH_BYTES`) in `device_seq` order and
   encrypt each (§5) under the current epoch.
2. Send them with `base_seq = pulled_seq`.
3. `200`: move the acknowledged rows to `sync_own_ops` and set this device's `last_device_seq`
   (§8). If the server stored new ops, it returns their seqs, which follow `base_seq` without a
   gap, so `pulled_seq` moves to the last one in the same transaction. A duplicate keeps its
   original seq, or has none if it was compacted (`compacted: true`); duplicates never move the
   cursor backward.
4. `409 HeadMoved`: pull (below), then retry, at most `APPEND_RETRY_MAX` times per sync run, with
   exponential backoff and jitter capped at `SYNC_BACKOFF_MAX_MS`. Under contention one device
   can use up its retries while another streams batches; it still makes progress on a later run,
   and both devices belong to one person, so this is accepted.

**Pull** (`GET /v1/ops?after=N&limit=L`, `L <= PULL_PAGE_MAX`):

1. Check the page (§10), decrypt, validate (§7.3), apply (§7.2) and materialize, and set
   `pulled_seq` to the page's last seq: all in one transaction per page.
2. An own op whose `op_id` is still in the outbox (its acknowledgment was lost) is acknowledged
   the same way (moved to `sync_own_ops`).
3. Repeat while `more` is true.
4. `410 CursorCompacted`: load the current snapshot (§11), then pull after its `base_seq`.

`GET /v1/head` is the cheap "anything new?" call; a device pulls only when the head moved. Phase 5
decides when sync runs (on a write, on app start and foreground, and a periodic WorkManager job).

## 10. Tamper detection (client side)

The server is trusted for availability only. Each check failing stops the sync run, rolls back the
page's transaction and reports `SyncTamperSuspected { check }`:

| Check | Rule | Catches |
|---|---|---|
| `SeqGap` | a page's seqs are exactly `N+1 … N+k` | dropped ops |
| `Rollback` | `key_epoch` is never below the epoch high-water mark, and a returned `(key_epoch, W_p version)` pair never below its mark pair (so a newer epoch, as after a reset, starts a new comparison; marks only go up and are raised as soon as a higher pair's wrap opens), (checked at sign-in, re-auth and recovery before any wrap is used, and on every response); within an epoch, `head_seq` and the snapshot `base_seq` are never below their marks (§14.7); this decides whether the server is trusted for normal sync and never blocks a server reset (§14.5) | a server restored to an older state (point-in-time restore, a re-seed, a malicious host), an old snapshot served again, or an old key epoch whose DK a thief holds |
| `DeviceSeq` | per device, `device_seq == last_device_seq + 1`; anything else fails, a lower `device_seq` included (phase 2 keeps no op-id history of other devices, so a replay cannot be told from a duplicate; an honest server deduplicates by `op_id`, so this never fires on honest traffic, and it fails closed). The re-join download runs the same check against the staged seqs | dropped, reordered or replayed ops of one device |
| `OwnOps` | an op with this device's `device_id` must match a row in `sync_own_ops` or the outbox with the same `device_seq` and `op_id` | ops forged under this device's id (needs DK) or swapped |
| `Header` | `account_id` is this account; `key_epoch` equals the device's epoch; `format_version` is known or deferred (§12) | ops moved between accounts or epochs |
| `Aead` | the body decrypts under `K_op[key_epoch]` with the header as AAD | any change to a header field or body; a plaintext "downgrade" |

Order: the epoch is checked before anything else. An op or a head with a **newer** epoch than the
device holds is not tampering: it is `KeyEpochChanged`, and the device re-joins (§14.3) without
trying to decrypt. An **older** epoch fails `Rollback`. Only then do `Header` and `Aead` run.

**The head floor** (phase 3 round 2, gate B M2): the head a device checks against is the larger of
its head mark and its own cursor (`pulled_seq`), and an acknowledgment raises the head mark to the
highest acknowledged seq, because both prove those seqs exist on the server. So a server that loses
ops right after acknowledging them (a rollback) answers `Rollback`, and an op whose seq is above the
page's claimed `head_seq` is `Rollback` too. The re-join download checks the same against the
staged cursor.

The store's plaintext entry points (`apply_page`, `stage_snapshot`, `stage_ops`, `load`, `join`),
which take bodies already opened and skip `Aead` and `Rollback`, exist only under a test feature
(phase 3 round 2, gate A L8); the app has only the sealed ones, and a script test proves no
test-only feature reaches `crates/ffi`.

Not detectable in v1: a server that shows one device a frozen or forked view (it withholds new ops
from it but keeps its log consistent). **Open O-7:** a hash chain over each device's envelopes and
an out-of-band head comparison (fork consistency).

## 11. Snapshots and compaction

**Content.** One JSON document: `snapshot_format`, `account_id`, `key_epoch`, `base_seq`,
`device_seqs` (every device's last `device_seq` covered), `entities` (every `sync_entity` row as a
§4 payload with its `format_version`, tombstones included, unknown fields kept) and `held` (every op
this device keeps in `sync_pending` or as an invalid value in `sync_rejected`, as plaintext with its
`format_version`). In phase 2 every applied entity is format 1, so the snapshot labels each entity
with the current `FORMAT_VERSION`; `sync_entity` keeps no per-row format, and must gain one
(additively) before format 2 exists, or an entity applied under format 1 would be relabeled (gate B
L7). Each `held` entry carries `op_id`, `device_id`, `format_version`, the padded
plaintext body in lowercase hex and, for an invalid value, the `validation_version` it failed under
(phase 2). `held` means compaction never drops an op that some device could not apply.
`held` is bounded: deferred entries are kept (the server accepts only formats it knows), while
invalid-value entries are dropped from the snapshot written at a key rotation and beyond
`MAX_HELD_INVALID` (oldest HLC first). A dropped entry that a newer device holds as valid comes
back when that device re-joins (§14.3).

**Encryption.** Split the UTF-8 document into chunks of `SNAPSHOT_CHUNK_BYTES`; each chunk is
XChaCha20-Poly1305 under `K_snap[e]` with AAD = `snapshot_format` ‖ `account_id` ‖ `snapshot_id` ‖
`key_epoch` ‖ `base_seq` ‖ u32 chunk index ‖ u32 chunk count. The server cannot reorder, drop or
swap chunks undetected. Widths (decided in phase 3): `snapshot_format` u32, the two ids their 16
raw bytes, `key_epoch` u32, `base_seq` u64, all big-endian; a chunk is `nonce ‖ ciphertext`
(24-byte random nonce, tag last); an empty document is one chunk. A decrypted document whose own
`account_id`, `key_epoch` or `base_seq` differs from the place its chunks are bound to is
`SyncTamperSuspected { Header }`.

**Who and when.** A device MAY write a snapshot when it has pulled to the head; ops it could not
apply go into `held`. Its outbox may be non-empty: the register already holds those states, so the
snapshot carries them, while `device_seqs` lists only acknowledged seqs, so the outbox still
pushes them afterwards (idempotent by §7.2). That lets a one-device account that hit
`507 QuotaExceeded` with unpushed rows compact and free space. It SHOULD when
at least `SNAPSHOT_EVERY_OPS` ops or `SNAPSHOT_EVERY_BYTES` bytes lie above the current snapshot. A
snapshot is also written at sign-up (the first one) and at a key rotation.

**Upload with compare-and-set.**

1. `POST /v1/snapshots` with `key_epoch`, `base_seq`, `chunk_count`, `total_bytes` → `snapshot_id`.
   Staged chunks are measured against `MAX_SNAPSHOT_BYTES` only, never against
   `ACCOUNT_QUOTA_BYTES`, and the quota at commit counts the new snapshot in place of the one it
   replaces, so a device over quota can always stage and commit the snapshot that frees space.
2. `PUT /v1/snapshots/{id}/chunks/{index}` for every chunk.
3. `POST /v1/snapshots/{id}/commit` with `prev_snapshot_id` (the nil UUID if none). The server
   commits only if `prev_snapshot_id` is current, `base_seq` is above the current snapshot's and at
   most the head, the epoch is current and every chunk is there; else `409 SnapshotConflict`. On
   commit it deletes the previous snapshot and the ops at or below `base_seq`, and raises each
   device's `compacted_device_seq` to the highest `device_seq` of its deleted ops (§15).

Uncommitted uploads expire after `SNAPSHOT_STAGING_TTL`.

**Loading** (a new device, or `410`): download and verify every chunk. A commit deletes the
previous snapshot at once (A6), so a chunk can answer `404 NotFound` midway: the download then
starts over from `GET /snapshots/current`, up to `SNAPSHOT_DOWNLOAD_RESTARTS_MAX` times, and only
then reports `NotFound` (phase 4, gate B L6; `sync::transport::SnapshotDownload`). A `snapshot_format` the app
does not know stops with `SyncAppTooOld` (the app must update first). Every entity and every
`held` entry then goes through §7.3 like a pulled op: applied by §7.2, deferred into
`sync_pending`, or rejected. Then set `last_device_seq` to the larger of local and snapshot values,
set `pulled_seq = base_seq`, and pull the tail. Outbox and `sync_own_ops` rows with `device_seq` at
or below the snapshot's `device_seqs` for this device are deleted: the server already has them.
The other outbox rows stay and keep their HLCs. Writing a snapshot prunes `sync_own_ops` the same
way.

**Server backups** (phase 4). The platform's per-object export is not meant for fleet backups, so
a Durable Object alarm copies the account's rows (ops, snapshots, wraps, the OPAQUE record and
device rows, all already encrypted or non-secret) to a private R2 bucket every
`SERVER_BACKUP_INTERVAL`. Restoring one, like a point-in-time restore, is a rollback: devices
detect it and the owner runs a server reset (§14.5). (**open O-23**: retention, and the restore
runbook.) Phase 4: the copy goes to `accounts/<account id>/day-<n>/` as an account part, op parts
and one part per snapshot chunk, then `manifest.json` last, and only once the account still has the
copy's snapshot and head (a copy whose head moved while it ran, or that the bucket refused, is tried
again after `BACKUP_RETRY_MS`; a complete copy moves the next one a whole interval on). Login
states, reauth and recovery tokens and rate buckets are never copied. `DELETE /account` deletes the
account's copies: right after the deletion and again at every alarm until the bucket has taken it,
then never again (gate B L5).

**Tombstones** stay in snapshots for v1. **Open O-8:** dropping a tombstone is safe only once every
device has pulled past it; the server knows each device's cursor, so this is possible later.

## 12. Format versions and deferral

- A sync-visible schema change is additive: a new optional field with a default, or a new kind.
  Older devices ignore unknown fields but keep them in `sync_entity.payload`, and a local edit
  writes the stored payload with only the known fields replaced.
- A change that is not additive raises `format_version`. A device that receives an op with a
  higher `format_version` or an unknown `kind`, in a pull or inside a snapshot, stores it in
  `sync_pending` (still counting its `device_seq` for §10), moves its cursor on, and replays
  pending ops after an app update. Order does not matter for §7.2. Anything else that does not
  parse is malformed (§7.3).
- The server accepts `format_version` in `[SERVER_MIN_FORMAT, SERVER_MAX_FORMAT]`. Raising the
  minimum forces old apps to update: they get `426 AppTooOld`.

## 13. Passphrase policy

Follows NIST SP 800-63B rev 4, §3.1.1.2 "Password Verifiers"
(<https://pages.nist.gov/800-63-4/sp800-63b/authenticators/#passwordver>, read 2026-12-25), with
the differences stated here. All checks run on the phone, in Rust, before OPAQUE.

| Rule | Value | NIST rev 4 |
|---|---|---|
| Minimum length | `PASSPHRASE_MIN_CODE_POINTS = 12`, **decided** by the owner (2026-12-25, final); below NIST, see the note below | 15 for a single-factor password (SHALL); 8 only inside multi-factor |
| Maximum length | `PASSPHRASE_MAX_CODE_POINTS = 256` | allow at least 64 (SHOULD) |
| Counting | Unicode code points, after normalization | each code point counts as one character (SHALL) |
| Characters | any Unicode, spaces included | printing ASCII, space and Unicode (SHOULD) |
| Normalization | NFC, **decided** by the owner (2026-12-25) | NFC (SHOULD) |
| Composition rules | none | none (SHALL NOT) |
| Forced rotation | none; forced change only on evidence of compromise (a server breach notice) | the same (SHALL NOT / SHALL) |
| Blocklist | offline, bundled, compared on the whole normalized and lowercased passphrase; plus context words (`akon`, `akon money`, `akonmoney`, `akon-money`, the account name and derivatives) | SHALL compare the whole password; breach corpora, dictionary words, context words |
| Rejection reason | shown (too short, too long, on the blocklist) | SHALL |
| Guidance | the strength meter below | SHALL offer guidance |
| Hints, security questions | none | SHALL NOT |
| Paste, password managers, show-password toggle | allowed | SHALL allow managers; SHOULD allow paste and display |
| Trimming | none: the normalized string is used as typed | MAY |

- **The minimum length is 12, below NIST.** NIST SP 800-63B rev 4 requires at least 15
  characters for a password used as a single factor, and this passphrase is the only secret a
  sign-in needs. The owner chose 12 knowingly (2026-12-25, final). The blocklist and the meter
  therefore carry more weight than NIST assumes, for the reason in the last bullet: a 12-character
  passphrase built from a pattern or a common phrase is cheap to guess offline.
- **Normalization is NFC** (Unicode Normalization Form C), as NIST rev 4 recommends, applied to
  the passphrase before OPAQUE at sign-up, sign-in, passphrase change and recovery, and to the
  account name. It is frozen once the first account exists: a passphrase normalized differently at
  sign-in no longer matches. NFC joins canonically equivalent forms (a precomposed `é` and `e` plus
  a combining accent) but keeps compatibility characters (full-width letters, ligatures) distinct,
  so a passphrase typed with a full-width keyboard differs from its ASCII look-alike.
- **The meter** is a zxcvbn-style guess estimate (crate `zxcvbn`, its `guesses_log10`), fed the
  account name as a user input, shown as a label and as an estimated offline cracking time at
  `ASSUMED_OFFLINE_GUESSES_PER_SECOND = 1e6` (a large rented fleet against Argon2id; unverified
  estimate from the research). **It blocks below "Fair"** (decided 2026-12-25, B1):

  | Label | Estimate | Result | Time to try every guess at 1e6/s (at 1e3/s, one GPU) |
  |---|---|---|---|
  | Weak | below `PASSPHRASE_MIN_GUESSES_LOG10 = 10` | refused, with the reason | under 2.8 hours (under 116 days) |
  | Fair | 10 up to `PASSPHRASE_STRONG_GUESSES_LOG10 = 14` | accepted, with a warning to make it longer | 2.8 hours to 3.2 years (116 days to 3,200 years) |
  | Strong | 14 and above | accepted | over 3.2 years (over 3,200 years) |

  The refusal runs after the length and blocklist checks and gives its own reason
  (`SyncPassphraseWeak`). Refusing on an estimate is not a composition rule: it names no character
  classes. "Fair" is weak against a well-funded offline attacker; the warning says so.
- **Why the meter and the blocklist matter more here than in NIST's setting.** NIST's
  15-character minimum (which this app does not meet) and its
  note that "excessively large blocklists are of little incremental security benefit" assume an
  attacker limited to online guessing, which the server throttles. OPAQUE gives that online limit,
  but whoever copies the server's data and the OPAQUE server setup secret (a breach, a malicious
  host, or the owner's own leaked credentials) can guess offline, paying one Argon2id run per guess
  (about 139 ms on a laptop CPU; GPU rigs are faster) with no limit. Length alone is not
  strength: `Password12345678` has 16 characters and is in every cracking list. So the blocklist
  should be large and the meter carries the rest.
- **The bundled blocklist** (O-20, decided in phase 3, owner check): the SecLists file
  `Passwords/Common-Credentials/xato-net-10-million-passwords-1000000.txt` (the most common million
  of Mark Burnett's ten million passwords), MIT-licensed, which allows bundling in a private
  repository and an APK (the APK carries the MIT notice). Kept: every entry of 12 to 256 code points
  after NFC, lowercasing and NFC again, distinct, sorted by bytes: 46,146 entries, 674,833 bytes.
  The exact source commit and file hash are in `crates/sync/data/README.md`.
- **Folded comparison** (phase 3 round 2, gate A L1): the blocklist and the context words also
  compare a folded form of the passphrase: NFKC, the lowercase mapping, NFKC again, without
  whitespace and without every code point of Unicode's `Default_Ignorable_Code_Point` property or
  general category Cf (round 3, gate A2 L1: the Hangul fillers, U+034F, the variation selectors and
  the prepended concatenation marks included; the table is generated from regex-syntax's Unicode
  tables and checked code point by code point), and without trailing characters that are neither
  letters nor digits. The folded list is a generated, compiled-in data file checked by a test, so
  the first check folds nothing (round 3, gate A2 I1). So a
  listed password with a trailing or inner space, a no-break or zero-width space, a trailing `!` or
  full-width letters is refused. Only the comparison folds; OPAQUE gets the NFC passphrase as typed.
  - **No edit distance.** NIST SP 800-63B rev 4 asks for a comparison with the blocklist, not for
    fuzzy matching, and an edit-distance-1 match against 46,146 breach entries would refuse many
    random-looking passphrases that merely sit near a leaked one. The fold removes the variations
    that change nothing a person types on purpose; the meter judges the rest.
  - **Look-alike letters** (Cyrillic `а е о р с` for Latin) are not folded: NFKC keeps them apart and
    no accepted crate maps confusables. zxcvbn rates most such strings by their structure.
- **Context-word derivatives** (decided in phase 3): the passphrase is refused when its folded letters
  and digits alone (every other character removed), with or without trailing digits, equal a context
  word's letters and digits, the account name's, or the account name joined before or after a
  context word ("Akon Money 2026!!", "Juan.DelaCruz.1990" for `juan.delacruz`). zxcvbn also gets the
  context words, whole and split (`akon`, `money`, `akonmoney`, `akon money`, `akon-money`), as user
  inputs next to the account name, so leetspeak and repeats of them score low (gate A L2).
- **zxcvbn limits** (phase 3): the crate estimates the first 100 code points only (a guard against
  slow inputs), so a longer passphrase is judged by its start, which can only under-rate it; and it
  reads the current year for its date patterns, so an estimate near a label boundary can move by
  a year. The label boundaries themselves are pure and tested at exactly 10 and 14.
- The recovery key needs no policy: it is 256 random bits.

## 14. Accounts, devices and key operations

### 14.1 Recovery key format

32 random bytes plus a 2-byte checksum (the first 2 bytes of
SHA-256(`"akon-money/v1/recovery-checksum"` ‖ key)) = 34 bytes, written in Crockford base32 as 55
characters in 11 groups of 5. 55 characters hold 275 bits, so the last 3 bits are zero, and a
decoder treats non-zero spare bits as a typo. Input ignores case, spaces and hyphens and maps `I`,
`L` → `1`, `O` → `0`. A checksum mismatch is caught offline (`RecoveryKeyTypo`); a
16-bit truncated hash misses a given typo with probability 2^-16 (about 1 key in 40 has some
single-character substitution that passes), and a miss costs one `401` from the server, never a
lockout or a leak, so the format stays (phase 3 round 2, gate A I1; a 32-bit checksum would need
58 characters, which no longer fill groups of 5). The app shows it
once, after the sign-up's local transaction (and after a key rotation or a replacement), blocks
screenshots, and offers a printable sheet with the account name and server URL. The groups are
written with `-` between them (phase 3).

**Recovery-key confirmation is account state, kept on the server.** Next to `W_r` the server
stores, in the clear (none of it is secret): `wrap_r_version`, `wrap_r_created_by` (the
`device_id` that generated that key; the server sets it to the caller on every request that stores
a new `W_r`: sign-up, a recovery-key replacement, a rotation) and
`recovery_key_confirmed_version`. Every device sees them
in the login, re-auth and head responses.

- The device that generated a key shows it; when the user types back the last group, it calls
  `POST /recovery-key/confirm` with that `wrap_r_version`, and the server sets
  `recovery_key_confirmed_version` to it.
- **A join or re-join never replaces the recovery key.** Only explicit user actions make a new
  one: "Forgot passphrase" (recovery, which then suggests a new key), "Replace the recovery key"
  (a lost printout), and a key rotation, whose new key is part of the rotation.
- **An unconfirmed key** (`recovery_key_confirmed_version` below `wrap_r_version`) is handled by the
  device that generated it (`wrap_r_created_by` is its current or a former id): it cannot show the
  key again (the key is never stored), so it asks the user to create a new one (re-auth,
  `PUT /recovery-key`, show, confirm). Every other device only shows a notice, "Your recovery key
  was never confirmed", with the same action, which the user starts explicitly. A sign-up
  completed after a crash (§14.2) runs this step as part of the sign-up.

**Confirmation types back the last group only** (decided 2026-12-25, C2): the user types the last
5 characters, compared after the same input normalization, before the key counts as saved. This
proves the user looked at the end of the key; it does not prove the whole key was written down
correctly. A mis-copied group elsewhere shows up only at recovery time, where the checksum reports
a typo but cannot say which group.

### 14.2 Sign-up

1. Check the passphrase (§13). Make `account_id`, `device_id`, `DK[1]` and `RK`.
2. OPAQUE registration: `POST /v1/register/start` (`account_name`, registration request) →
   registration response; the client finishes → registration upload and `export_key`.
3. Build `W_p` and `W_r` (epoch 1, each at version 1) and `auth_r`.
4. `POST /v1/register/finish` with `account_id`, `account_name`, the upload, `W_p`, `W_r`,
   SHA-256(`auth_r`), `ksf_version` and the device (`device_id`, encrypted name) → device token.
5. Follow the §8 write order. Its step 3 creates `sync_account` and fills the register: one
   `sync_entity` row per expense, tag, rate and synced setting, each with an HLC from §3 rule 1
   (device-only keys excluded); nothing goes to the outbox. Then write the first snapshot (§11)
   from that register, and sync.

A crash after `register/finish` but before step 5 leaves an account with no snapshot on the server
and nothing on the device. Signing in to an **empty account** (no snapshot and an empty log) never
replaces local data: it completes the sign-up from this device's data (step 5), after a warning
("This account has no data yet; this device's data becomes the account's. Use the device that
holds the most data.") and a confirmation, and, because the
crashed attempt's recovery key was never confirmed, its last step is creating, showing and
confirming a new recovery key (§14.1).
If two devices do this at once, the second one's first snapshot fails its compare-and-set, and it
then joins.

### 14.3 Sign-in on another device

1. `POST /v1/login/start` (`account_name`, credential request) → `login_id`, credential response.
   An unknown account gets opaque-ke's dummy record, indistinguishable in shape and size.
2. The client finishes and MUST check the server's static public key against
   `PINNED_OPAQUE_SERVER_KEY` before using `export_key` (RFC 9807 §6); a mismatch aborts with
   `SyncServerKeyMismatch`.
3. `POST /v1/login/finish` (`login_id`, finalization, device) → `account_id`, device token,
   `key_epoch`, `W_p`. A failed proof is `401 LoginFailed`, the same for an unknown account.
4. Unwrap DK; write `sync_pending_identity` and the sealed identity file (§8 write order, steps
   1–2).
5. Download the account's snapshot and tail into `sync_rejoin_stage`, with the stage's own cursor,
   device seqs, deferred ops and rejected ops, and the usual §10 checks (SeqGap, the epoch first —
   newer is `KeyEpochChanged`, older is `Rollback` —, Header against the account being joined,
   DeviceSeq against the staged seqs, OwnOps for ops under this device's current id). The live register, outbox
   and tables are untouched, and local edits go on as usual (with the old `device_id`).
6. Apply the stage in the §8 step-3 transaction, by the join or re-join rules below. Before that
   transaction begins, while already holding the store's connection lock, the flow writes the
   automatic backup it needs (the SQLite online backup cannot run inside a write transaction on the
   same connection); holding the lock from the backup through the commit means no write lands in
   between.

This is the only order. The stage's deferred and rejected ops (§7.3) are kept with it: a join
installs them in place of the live ones (which belong to the old account or to no account); a
re-join merges them with the live `sync_pending` and `sync_rejected` rows by `op_id`. A stage with
no `sync_pending_identity` row (a crash, or a resume that gave up) is deleted on the next open.

**Join: signing in replaces local data** (decided 2026-12-25, A3). Two histories are never merged.
This applies when neither the identity file nor `sync_account` names the account being signed into
(a fresh install, a device that never synced, or one synced with another account). Signing in on
such a device when it holds data:

1. says so before the sign-in completes ("This phone's data will be replaced by the account's
   data. A backup is saved first.");
2. writes an automatic `.db` backup with the existing snapshot code (`snapshot_to_file`) into
   app-private storage, named `akon-money-before-sign-in-<date>.db`, and stops if that fails;
3. signs in (steps 1–5 above), then, holding the connection lock, writes the automatic backup
   again if any write landed since step 2 and, in the §8 step-3 transaction, replaces every synced
   table with the staged state; device-only settings (`sync-app-state.md`) stay.

**Automatic backups and how long they live.** They live in app-private storage (uninstalling the
app deletes them), and the Backup screen lists them for export or deletion (phase 5).

- A **join backup** (`akon-money-before-sign-in-<date>.db`, both the one before the download and the
  one under the lock) holds data that exists nowhere else once the join has replaced it. It is
  **never deleted automatically**: it stays until the user exports or deletes it from the Backup
  screen, which shows each backup's size and the total ("Backups use 48 MB"). The same holds for
  any other automatic backup that may be the only copy of something (the sign-up backup for a
  removed key, §14.2).
- A **re-join backup** (`akon-money-before-re-join-<date>.db`) holds the live state before a
  re-join, whose dropped states are last-writer-wins losers that also lost on every other device.
  Only these rotate: the newest `REJOIN_BACKUPS_KEPT` are kept, and none older than
  `REJOIN_BACKUP_MAX_AGE_DAYS`.

A fresh install's seeded tags are replaced the same way. Sign-up is the opposite case: the
device's data becomes the account's first snapshot.

**Re-join: signing in again to the same account keeps offline edits.** A device whose data
belongs to this account signs in again after it was revoked (key rotation, recovery, "Also sign
out other devices", a removal), after `KeyEpochChanged`, after an identity mismatch, or while its
identity is unknown (§8).
Its data is this account's data plus edits it could not push, so nothing is replaced blindly, and
the original last-writer-wins order between devices is kept:

1. write an automatic re-join backup (`akon-money-before-re-join-<date>.db`, rotated as stated
   above);
2. sign in (steps 1–5 above) for a new `device_id`, token and DK; the stage now holds the
   account's state, and local edits went on as usual meanwhile;
3. in the §8 step-3 transaction (under the connection lock), with `P` = the **live** register at
   that moment (so every edit made up to then counts, including edits made after a crash and
   before a resumed re-join) and `R` = the staged row of the same entity, re-push what the server
   lacks. For each `P` whose `R` is missing or has a lower HLC:
   - skip `P` if `P.hlc.ms` is above `now + MAX_CLOCK_DRIFT_MS` and another device wrote it (a
     far-future state a rotation clamped must stay clamped);
   - otherwise write `P`'s state as a local op with the **original** `(P.ms, P.counter)` and the
     new `device_id`. Only if that value is not above `R` (`P` won only on the device-id tiebreak),
     or `P` is this device's own far-future write, use the smallest value above `R`,
     `tick(R.ms, R.counter + 1)`, never "now"; this device's own far-future write with no `R` keeps
     its original `(P.ms, P.counter)` (nothing to stay above; the per-entity bump protects later
     edits; decided in phase 2);
   - "far future" means above `now + MAX_CLOCK_DRIFT_MS` for a state another device wrote, so a
     foreign far-future state a rotation clamped stays clamped even on a device whose own clock once
     ran ahead (gate B round 2, L1); and above `max(now, l.ms) + MAX_CLOCK_DRIFT_MS` for this device's
     own state, with `l` this device's clock before the re-join, so a device whose clock fell behind
     after an edit never pushes that edit below its original stamp (found in phase 2 by the
     convergence property);
   - a `P` equal to its `R` is normally on the server already and is not re-pushed; but when `P` is
     still in this device's outbox (a snapshot this device wrote carried the unpushed state, §11),
     it is re-pushed at `tick(R.ms, R.counter + 1)`, because devices already past that snapshot's
     `base_seq` never load it (found in phase 2 by the convergence property);
   - a re-push the local limit refuses fails the whole re-join with `SyncClockPoisoned` (as a
     restore does, §14.7): nothing is dropped, the pending identity and the stage stay, and the
     re-join runs again once a rotation's clamp has lowered the poisoned winner (gate B L2; skipping
     it would have lost the edit with the old outbox);
   - raise `l` to at least every value written, and give each op the next `device_seq` and a new
     `op_id`.

   This covers unpushed outbox ops and ops the server acknowledged and then lost in a rollback.
   Because states keep their original `(ms, counter)`, two offline devices that re-join in either
   order end with the newer edit, as plain last writer wins would. After a reset, every device
   that holds the same lost state re-pushes it with the same `(ms, counter)`, so it costs at most
   one op per device per lost entity and one of them wins. Every other live row, and the old
   outbox, is dropped: its state is already in the staged state or lost to a newer edit. In the
   same transaction the staged rows become the register, the re-push ops are applied on top, the
   staged cursor, device seqs, deferred and rejected ops are installed (merged with the live ones),
   the stage is emptied, `sync_account` takes the new identity, and the tables are materialized;
4. show what happened ("12 changes made offline were kept; 1 was replaced by a newer change on
   another device; 2 changes to items a stolen device had stamped in the future were kept"), then
   pull on from the staged cursor.

The old `device_id` stays revoked; its ops already in the log keep their HLCs.

### 14.4 Passphrase change and recovery

- **Change** (signed in): re-authenticate (`/v1/reauth/start`, `/v1/reauth/finish`, an OPAQUE login
  bound to this device, giving a `reauth_token` valid `REAUTH_TTL`); run a new registration with the
  new passphrase (`/v1/passphrase/start`); `PUT /v1/passphrase` with the upload and the new `W_p`
  (sealed with its version + 1). No data is re-encrypted. Other devices stay signed in (each has its
  own token); the screen offers an optional "Also sign out other devices", off by default, sent as
  `sign_out_others` (decided 2026-12-25, B3).
- **Forgot the passphrase:** type `RK` → `POST /v1/recovery/start` (`account_name`, `auth_r`) →
  `recovery_token` (valid `REAUTH_TTL`), `W_r`, `key_epoch` (an unknown account or a wrong key gets
  the same `401`, compared against a dummy hash); unwrap DK; new OPAQUE registration;
  `POST /v1/recovery/finish` (upload, new `W_p`, device) → the server replaces the password file
  and `W_p`, revokes every device (they re-join, §14.3), and signs this one in (its local part is a
  re-join's steps 3–4). The app then
  suggests a new recovery key
  and a key rotation.
- **Recovery reads `wrap_p_version` and `wrap_p_generation` unauthenticated** (phase 3 round 2,
  gate A I2): only `export_key` opens `W_p`, and a recovery has none, so nothing on the device can
  authenticate them. They are safe to trust that far: the rollback check refuses a pair below the
  marks before `W_r` is used, a raised version only makes the server's compare-and-set refuse the
  upload, and a lowered generation is bound into the new `W_p`'s AAD and folded into every device's
  marks with `max`.
- **Replace the recovery key** (no leak suspected): re-authenticate, `PUT /v1/recovery-key` with
  the new `W_r` and hash.

### 14.5 Key rotation

For a lost device or a suspected leak. Revocation alone does not help if DK was already copied.
It starts automatically when a device is removed as "Lost or stolen" (§14.6), or by hand from the
sync settings.

1. Re-authenticate (gives `export_key` again; the passphrase is unchanged).
2. Revoke every other device (`DELETE /v1/devices/{id}`), push the outbox, pull to the head.
3. Make `DK[e+1]` and a new `RK`; build `W_p` (same `export_key`), `W_r` and the hash, epoch
   `e+1`.
4. **Clamp future HLCs:** in one local transaction, every register row whose `hlc.ms` is above
   `now + MAX_CLOCK_DRIFT_MS` gets the HLC `tick(now)` with this device's id (state unchanged).
   This undoes far-future stamps left by a stolen device or a wrong clock. The clamp does not read
   the device clock `l`, so a clock that ran ahead once cannot keep a row ahead (gate B M4). It
   trusts the wall clock of the rotating device: a clock that is behind would clamp current rows
   to the past and let older states win at the re-joins, so phase 4/5 must check the device clock
   against the server's time before a rotation or a reset and refuse with `SyncDeviceClockWrong`
   (open question for phase 4; the phase-2 tests rotate only on a clock that is not behind). Then upload a snapshot
   at epoch `e+1` with `base_seq` = head (staged with the `reauth_token`), built from the clamped
   register. Every other device is revoked by step 2 and re-joins from this snapshot (§14.3), so
   every device ends with the same clamped values.
5. `POST /v1/keys/rotate` with `expected_epoch = e`, the wraps, the hash and `snapshot_id`. The
   server, atomically: sets the epoch to `e+1`, replaces the wraps, commits the snapshot, deletes
   the ops at or below `base_seq`. Afterwards it refuses ops under epoch `e` (`409 KeyEpochStale`).
6. Show the new recovery key and confirm its last group (§14.1). Other devices re-join with the
   passphrase (§14.3) and keep the edits they could not push.

**Server reset.** When the server lost data or was rolled back (a point-in-time restore, a
restored server backup, a re-seed after an outage, or a malicious host), devices report
`SyncTamperSuspected { Rollback }` and stop normal sync. The rollback check decides only whether the
server's state is trusted for normal sync; it never blocks a reset. The app explains it and offers
"Reset the server copy from this device" on the device with the most data (the highest head mark):

1. **Authenticate with the passphrase through `/login` with `intent: "reset"`, not with the device
   token.** After a point-in-time restore the server may know none of the current tokens (the
   restore point can predate the latest rotation, a recovery or this device's sign-in). A reset
   login runs like any login (pinned server key checked, dummy records for unknown accounts),
   creates a new device row on the restored state (exempt from `MAX_DEVICES`, since every other
   device is revoked in step 4), and returns a device token and a `reauth_token`. A reset device
   row not followed by `POST /keys/rotate` within `REAUTH_TTL` expires, so an abandoned reset
   leaves nothing behind. The client never
   trusts or unwraps the restored, older wrap. If the passphrase changed after the restore point,
   the restored server holds the older OPAQUE record: the app says so, and the owner logs in with
   the passphrase the account had then, or the recovery key valid then (`/recovery/start` with the
   same intent).
2. **A reset always re-registers OPAQUE in the same flow**, as a passphrase change does
   (`/passphrase/start` with the reset's `reauth_token`), and builds the new `W_p` from the new
   `export_key`, never from the login's. The new `W_p` has the server's stored version + 1, the new
   epoch, and passphrase generation `max(restored generation, this device's generation mark) + 1`,
   so its `(key_epoch, W_p version)` pair is above every device's mark (the epoch is), and the
   other devices accept it and raise their marks when they re-join; the resetting device does the
   same, so no device reports `Rollback` afterwards.
   - "Above every device's mark" holds when the reset runs on the device with the highest marks,
     as §14.5 offers it. A reset from a device that never saw the newest epoch reuses an epoch
     number the newest device saw; that device then reports `Rollback` (it cannot tell this honest
     reset from a rollback within its epoch) until it resets itself, at `max(server epoch, its own
     epoch mark) + 1`, after which every device re-joins and converges (§21 L1; phase 3 round 2
     found it with the sealed convergence property). Making any reset safe would need marks keyed by
     a per-epoch key id (a new DK can only come with the passphrase or the recovery key), an owner
     decision (open O-25).
   - When the restored passphrase generation is below this device's generation mark (the
     passphrase was changed after the restore point), the new passphrase **must differ** from the
     one used to log in, so a retired passphrase never comes back: a host that restores an old
     state cannot make the owner re-adopt a passphrase the host may know. The owner usually types
     the current passphrase again.
   - A device that was offline during a passphrase change has a lower generation mark, so the rule
     above cannot fire there. Every reset therefore also shows: "If you changed your passphrase
     after <restore date>, the passphrase you just used is an old one. Set your current
     passphrase or a new one." Keeping the login passphrase needs an explicit confirmation.
   - Phase 3 codes: a new passphrase equal to the login one below the generation mark is
     `SyncResetPassphraseReused` (even when confirmed); keeping it above the mark without the
     confirmation is `SyncResetKeepNeedsConfirmation`. The plan is
     `new_epoch = max(server epoch, epoch mark) + 1`, the new `W_p` at the restored version + 1 and
     `max(restored generation, generation mark) + 1`; the restored wrap's version and generation
     are read without opening it, so a lying server can only raise them.
3. In the §8 step-3 transaction, the device takes the new `device_id` (the old one goes to
   `sync_former_ids`) and treats its own
   register as the source: it does not pull (its marks are newer than the restored state, so its
   register already holds everything the server has), clears its outbox and `sync_own_ops` (their
   states are in the register), and restarts `device_seq` at 1.
4. Then key rotation steps 2 (revoke only; no push or pull) to 6 with `reset: true`, the new
   registration upload and the new `W_p`: other devices revoked, the clamp, a snapshot of this
   register at `new_epoch = max(server epoch, this device's epoch mark) + 1` with `base_seq`
   = the server's head. The server accepts `expected_epoch` = its current epoch, requires
   `new_epoch` to equal `max(its epoch, epoch_mark) + 1` and to be at most its epoch +
   `MAX_RESET_EPOCH_JUMP`, and continues seqs from its own head.
5. Every other device then sees a newer epoch, re-joins with the passphrase (§14.3), and re-pushes,
   in original order, anything it holds that the reset snapshot lacks.

A host alone cannot fake a reset: a newer epoch needs a wrap that opens with the passphrase and a
snapshot under its DK. Last resort, if no passphrase or recovery key the restored server knows
works: sign up a new account from the device with the most data; the other devices join it, and
their unpushed edits remain in their automatic backups.

### 14.6 Devices

- The device token is 32 bytes, sent as `Authorization: Bearer`; the server stores
  SHA-256 of it and compares in constant time. Phase 4: 16 random bytes, then a 16-byte tag (HKDF
  over the server secret, a label, the account id and the random bytes) that lets the Worker refuse
  a made-up token before it calls any object; reauth and recovery tokens have the same form. To the
  app every token is opaque bytes. At most `MAX_DEVICES` live devices. A device row
  whose token is never used within `DEVICE_ACTIVATION_TTL` after it was created (a sign-in whose
  identity file was never written, §8) expires and frees its place.
- `GET /v1/devices` lists `device_id`, the encrypted name (`K_name`), `created_at`,
  `last_seen_at` and which one is the caller. `DELETE /v1/devices/{id}` revokes: the row is kept
  with `revoked_at` so its past ops stay valid, its token hash is kept only to recognize it as a
  `prior_device_token` at a later login (§17 `LOGIN_RATE`), and its appends get `403`.
- **Privileged actions need a fresh OPAQUE re-auth** (a `reauth_token`, valid `REAUTH_TTL`), not
  only a device token: revoking another device, key rotation and server reset, passphrase change,
  replacing the recovery key, a snapshot at a new epoch, and deleting the account. A device may
  revoke itself (sign out) with its token alone. So a thief holding an unlocked phone, without the
  passphrase, cannot sign the owner's other devices out, rotate keys or delete the account.
- **Routine compaction stays token-only** (it runs in the background). A thief can still write
  ops and commit a snapshot of a vandalized state, which drops the compacted history from the
  server. The undo paths are: restoring any `.db` backup or automatic backup on a signed-in device
  (a local write, so it wins on every device, §14.7), or a Durable Object point-in-time restore
  followed by a server reset (§14.5).
- **Removing a device asks why** (decided 2026-12-25, B4). The reason is a local choice and is not
  sent to the server:
  - "No longer used" (the default): revoke only, after the passphrase re-auth every revocation of
    another device needs; keys are not rotated.
  - "Lost or stolen": revoke, then rotate keys automatically (§14.5). The app asks for the
    passphrase first, since rotation re-authenticates, and says that the remaining devices will have
    to re-join (keeping their unpushed edits). If rotation fails or is cancelled, the device stays
    revoked and the app keeps offering "Rotate keys" until it succeeds.
- **Adding a device** in v1 is passphrase sign-in only (§14.3). QR linking is deferred (§14.8).

### 14.7 Secrets on the phone

- DK and the device token are sealed with an AES-256-GCM key in AndroidKeyStore (StrongBox when
  present), without a user-authentication requirement so background sync works (**open O-15**),
  and stored in a file under `noBackupFilesDir`, never in the database.
- Keys, wraps, the recovery key, `export_key` and tokens MUST NOT go in `app_state` or any table:
  `.db` backups carry the whole database.
- Cursors and HLCs are not secret and live in `sync_account`, with copies of `account_id` and
  `device_id` that the identity check on open compares with the identity file (§8).
- **The identity file** (`sync-identity`, in the same AndroidKeyStore-sealed blob under
  `noBackupFilesDir` as DK and the token) holds `account_id`, `device_id`, the device token and
  DK. It is never in the database, so no `.db` backup can clone a device's sync identity.
- **High-water marks** live next to it, per `account_id`, and survive sign-out, re-join and any
  restore: the highest `key_epoch` seen, the highest `(key_epoch, W_p version)` pair seen
  (compared in that order), the highest passphrase generation seen, and for that epoch the
  highest `head_seq` and snapshot `base_seq`. They are written after each committed page, so they
  can lag the database but never lead it; checks use the larger of the file and `sync_account`. A
  device that never saw the account (a fresh install) has no marks and trusts its first sign-in.
- **The database copy has the epoch of `sync_account`** (phase 3 round 2, gate B H1):
  `sync_account.head_high_water` is the head mark of `sync_account.key_epoch`, so every transaction
  that changes the epoch restarts it at that epoch's head (a rotation and a reset at their
  `base_seq`, a re-join into a new epoch at its staged cursor). Before, an honest reset left the old
  epoch's head there, and every device reported `Rollback` until the server's head passed it.
- **The two files** (decided in phase 3): the marks are a second sealed file, `sync-marks`, next to
  `sync-identity`, so sign-out deletes the identity and keeps the marks. Both are written
  atomically (§8 step 2) and sealed through the Rust `Sealer` trait, which phase 5 implements with
  AndroidKeyStore. The identity plaintext is `AKID` ‖ u16 format 1 ‖ `account_id` ‖ `device_id` ‖
  u32 `key_epoch` ‖ 32-byte token ‖ 32-byte DK; the marks plaintext is `AKHW` ‖ u16 format 1 ‖ u32
  count ‖ per account its id, u32 epoch, u32 and u32 of the `W_p` pair, u32 generation, u64 head,
  u64 snapshot base. A file that does not unseal or decode is "unreadable": for the identity that is
  the unknown case of §8; an unreadable marks file counts as no marks (the `sync_account` copies of
  the epoch, head and snapshot marks still apply), because refusing to sync on it would lock a
  device out over a non-secret file. Its bytes are never discarded (phase 3 round 2, gate B L2): the
  next raise moves them aside to `sync-marks.unreadable` and writes a fresh file, and every read
  folds a kept copy back in as soon as it unseals again (a transient keystore error), then removes
  it, so the `W_p` pair, the generation and other accounts' marks survive. A kept copy is never
  overwritten: later raises in the same outage replace only the live file (round 3, gate B2 LOW-1).
  There are two slots (`sync-marks.unreadable` and `sync-marks.unreadable.2`), and a slot copy that
  still does not open at a raise where the live file opens (a key the OS invalidated, a corrupt
  file) is set aside as `sync-marks.retired.<n>` (n up to 16): its bytes stay and reads still fold
  it in, but it no longer takes a slot, so a copy that never opens again cannot make a later
  outage lose the marks (phase 4, gate B3 LOW).
- **Every `.db` restore drops the candidate's `sync_*` tables;** they belong to whichever device
  made the backup. **A non-empty `sync_account` always means the diff path below**, whatever the
  identity check says (match, resume or unknown), so a restore never drops a kept outbox or
  register. Only with an empty `sync_account` (never signed in, or signed out) does the restore run
  as today (validate, migrate and repair a temp copy, then the SQLite Backup API copies it over the
  live database), with the temp copy's `sync_*` tables emptied before that copy. The identity check
  on open (§8) is the backstop.
- **With a `sync_account`, a restore is a diff of logical rows, never a page copy** (decided
  2026-12-25, A4: one big local edit that syncs to every device, after a warning):
  1. a warning first: "Restoring replaces the data on all your signed-in devices." A v5 backup has
     no settings (`app_state` came in v6) and a v5 or v6 backup has no saved rates (v7), so the
     restore tombstones every synced setting or saved rate on every device; the warning says so
     ("Settings and saved exchange rates will be reset on all devices.");
  2. the candidate is validated, migrated and repaired in its temp copy as today, then read row by
     row; the live database is never overwritten, so the live register, `sync_account` and outbox
     stay intact. The repair also brings every entity id to the §2 text form (on both restore
     paths): another text form of a UUID (uppercase, braced, without hyphens) is rewritten; a
     missing, non-text or unreadable id, or one that repeats another row's id once rewritten, gets
     a fresh UUIDv4 and counts as a new entity (gate A round 2, L-6). A candidate tag with a
     negative number is refused with `TagIdNegative`, because a tag number syncs as `i64 ≥ 0` (§4)
     and every other device would hold it as an invalid value; live tags with negative numbers (an
     old database) are renumbered by the restore like any other (gate A round 2, L-5);
  3. candidate rows are matched to live entities: by entity UUID when the candidate is a v8 file
     whose own `sync_account.account_id` (read, then ignored) is this account; otherwise by natural
     key: a tag by name (A2), a setting by key, a rate by `(from_code, to_code, rate_date)`, an
     expense by its local `expenses.id` (v5–v7 backups come from the phone the data started on,
     where those ids match; a wrong pairing only reuses another UUID, and the final content is the
     same);
  4. in one transaction, through the normal capture path (§8): an upsert for every candidate row
     whose content differs from its match (a new UUID when it has none), then a tombstone for every
     live entity with no candidate row. HLCs come from §3 rule 1, so the restore wins on every
     device, even over far-future stamps below the local limit. If any matched entity's winner is
     so far ahead that its bump reaches `HLC_MS_LOCAL_LIMIT`, the whole restore fails with
     `SyncClockPoisoned` and the app asks to rotate keys first (§3);
  5. outbox order is all upserts before all tombstones, so while other devices pull the restore
     page by page, or if `MAX_OPS_PER_DAY` stops it halfway, they show old plus restored rows,
     never an empty ledger;
  6. device-only settings are written locally without capture: written when the candidate has
     them, deleted when it has none, as the page-copy restore does (phase 2).

  Restoring unchanged data writes no ops; the op count is the rows that differ plus the rows
  removed.

### 14.8 QR device linking (deferred)

Deferred to a later phase (decided 2026-12-25, C1): passphrase sign-in (§14.3) is the only way to
add a device until then. Nothing below is part of v1, its endpoints are not in §15, and it needs
its own protocol revision, an accepted HPKE crate (an ADR) and its own review before it is built.
The sketch, modeled on Signal's provisioning v2:

1. The new device makes an ephemeral key pair and shows a QR code holding a hash of its public key
   and a one-time pre-shared key.
2. The signed-in device scans it, asks the server for a link token (single use, valid
   `LINK_TOKEN_TTL`), and sends, through a server relay capped in size, DK, the key epoch, the
   account id and the link token, encrypted with HPKE to the new device's public key (checked
   against the hash in the QR code) and bound to the pre-shared key.
3. The new device registers with the link token; the server burns the token in the same
   transaction as the device insert and enforces `MAX_DEVICES`.

The server only relays: it can neither read the envelope nor swap the key undetected. It is a
second path for DK, which is why it waits.

## 15. Endpoints

HTTPS only, under `/v1`. Request and response bodies are JSON; binary fields are base64url without
padding; snapshot chunks are `application/octet-stream`. Every response carries an `x-request-id`.

| Method and path | Auth | Request → response |
|---|---|---|
| `POST /register/start` | none; an invite code in `x-akon-invite` under `invite` registration | `account_name`, `registration_request` → `registration_response`, `ksf_version` |
| `POST /register/finish` | none; an invite code in `x-akon-invite` under `invite` registration | `account_id`, `account_name`, `registration_upload`, `wrap_p`, `wrap_r`, `recovery_auth_hash`, `ksf_version`, `device` → `device_token`, `key_epoch` |
| `POST /login/start` | none | `account_name`, `credential_request`, `intent` (`sign_in` or `reset`), optional `prior_device_token` → `login_id`, `credential_response`, `ksf_version` |
| `POST /login/finish` | none | `login_id`, `credential_finalization`, `device` → `account_id`, `device_token`, `key_epoch`, `wrap_p` (with its version), the recovery-key state (`wrap_r_version`, `wrap_r_created_by`, `recovery_key_confirmed_version`); with `intent: reset`, also `reauth_token` |
| `POST /recovery/start` | none | `account_name`, `recovery_auth`, `intent` (`recover` or `reset`), optional `prior_device_token` → `recovery_token`, `account_id`, `wrap_r` (with its version), `wrap_p_version`, `wrap_p_generation`, `key_epoch`, `ksf_version` |
| `POST /recovery/finish` | recovery token | `registration_upload`, `wrap_p`, `device` → `device_token` |
| `POST /reauth/start`, `POST /reauth/finish` | device | as login (`ksf_version` from start) → `reauth_token`, `wrap_p` (with its version), `wrap_r_version`, `wrap_r_created_by`, `recovery_key_confirmed_version`, `key_epoch` |
| `GET /head` | device | → `head_seq`, `snapshot_id`, `snapshot_base_seq`, `key_epoch`, `min_format`, `max_format`, `wrap_r_version`, `recovery_key_confirmed_version` |
| `POST /ops` | device | `base_seq`, `envelopes[]` → `accepted[] {op_id, seq, duplicate, compacted}`, `head_seq` |
| `GET /ops?after=N&limit=L` | device | → `ops[] {seq, envelope}`, `head_seq`, `more` |
| `POST /snapshots` | device (+ `reauth_token` for epoch `e+1`) | `key_epoch`, `base_seq`, `chunk_count`, `total_bytes` → `snapshot_id` |
| `PUT /snapshots/{id}/chunks/{i}` | device | chunk bytes → `204` |
| `POST /snapshots/{id}/commit` | device | `prev_snapshot_id` → `snapshot_id`, `base_seq` |
| `GET /snapshots/current` | device | → `snapshot_id`, `key_epoch`, `base_seq`, `chunk_count`, `total_bytes` |
| `GET /snapshots/{id}/chunks/{i}` | device | → chunk bytes |
| `GET /devices` | device | → `devices[]` |
| `DELETE /devices/{id}` | device for its own id (sign out); device + `reauth_token` for any other device | → `204` |
| `POST /passphrase/start` | device + `reauth_token` | `registration_request` → `registration_response`, `ksf_version` |
| `PUT /passphrase` | device + `reauth_token` | `registration_upload`, `wrap_p` (version + 1), `sign_out_others` → `204` |
| `PUT /recovery-key` | device + `reauth_token` | `wrap_r` (version + 1), `recovery_auth_hash` → `204` |
| `POST /recovery-key/confirm` | device | `wrap_r_version` → `204`; sets `recovery_key_confirmed_version` if that is the current `W_r` |
| `POST /keys/rotate` | device + `reauth_token` | `expected_epoch`, `new_epoch`, `reset`, `epoch_mark`, `wrap_p`, `wrap_r`, `recovery_auth_hash`, `snapshot_id`, and with `reset: true` also `registration_upload` (the new OPAQUE record, required) → `key_epoch` |
| `DELETE /account` | device + `reauth_token` | → `204`; deletes the log, snapshots, wraps, password file and devices; the server keeps only the `account_id` and its device token hashes for `DELETED_ACCOUNT_NOTICE_DAYS`, so the other devices get `410 AccountDeleted` instead of `401` |

**Server checks on `POST /ops`** (shape, never meaning), in this order:

1. token valid and device live; batch within `MAX_BATCH_OPS` and `MAX_BATCH_BYTES`; rate limit;
2. per envelope: `account_id` and `device_id` match the token; `format_version` in range;
   `key_epoch` current; `body_len` matches and is a padding class;
3. `op_id`s already stored are answered with their seq (`duplicate: true`) and skipped; an
   unknown `op_id` whose `device_seq` is at or below the caller's `compacted_device_seq` (the
   highest `device_seq` of that device's ops a compaction deleted, kept per device forever) was
   stored and then compacted: it is answered `duplicate: true, compacted: true` with no seq and
   skipped, so idempotency survives compaction. An unknown `op_id` whose `device_seq` is above that
   watermark but at or below `last_device_seq` (the seq is still in the log under another `op_id`)
   is a client bug: `409 DeviceSeqConflict`, and nothing in the batch is stored;
4. the remaining envelopes have `device_seq` exactly `last_device_seq + 1, + 2, …`;
5. if any remain: `base_seq == head_seq`, quota; then all are stored with seqs
   `head + 1 …` in one transaction, or none are.

**Registration** (self-host lane, ADR 0031). Who may create an account is the server's
configuration, a typed mode parsed once where the host reads it (`RegistrationMode` in
`crates/sync-server/src/invite.rs`); an unknown value is a configuration error (the self-hosted
server refuses to start; the Worker refuses every sign-up and logs the expected values). An unset
value is the host's choice (`Registration::from_setting`): `invite` on the self-hosted server,
`closed` on the Worker, which cannot mint invites yet (`UNSET_WITHOUT_MINTING`):

- `invite` (the default): a sign-up needs a one-time **invite code** the server's owner minted with
  the host's admin tool (`akon-sync invite`); codes are never minted over HTTP. A code is 20
  Crockford base32 characters (100 random bits), written in 4 groups of 5 and read like a recovery
  key (case, spaces and hyphens ignored, `I`, `L` → `1`, `O` → `0`). The app sends the canonical
  form in `x-akon-invite` on both registration requests; the server stores only
  SHA-256(`"akon-money/v1/invite"` ‖ code) with its creation and expiry time (`INVITE_TTL_DAYS`).
- `first-account`: the first sign-up takes the server's single slot; every later one is refused
  while that account lives. The slot counts only sign-ups made in this mode, and a deleted holder
  frees it.
- `closed`: no sign-up at all; existing accounts are unaffected.

There is deliberately no mode that lets anyone register. Only the in-process test host may skip the
check (the `open-registration-for-tests` cargo feature, which no host enables).

The rules, in request order:

1. `closed` is refused with `403 RegistrationClosed`; under `invite`, a missing header or a value
   that is not a code is refused with `403 InviteInvalid`, before anything is read or counted.
2. Then the per-IP `REGISTER_RATE` bucket counts the request, so code guesses are rate limited.
3. The slot is looked up in the registration role's one object (`invites`). It may be redeemed when
   it is free, held by this very `account_id` (a retried `register/finish`), held by an account that
   does not exist `REAUTH_TTL` after its redemption (a crash between redeem and create), or, for
   the first-account slot only, held by a deleted account. Otherwise: `InviteInvalid` (missing,
   unknown, expired and used all read the same, so the answer says nothing about which) or, for the
   first-account slot, `RegistrationClosed`. `register/start` checks this before the name lookup,
   so a request without a valid code learns nothing about which names exist.
4. `register/finish` then claims the name as before, and **redeems** the slot for its `account_id`:
   the role's single writer checks and marks it in one transaction. A refused redemption frees the
   name it just claimed unless that account is live and holds exactly that name.
5. If `Create` then refuses the account, the slot is handed back unless the `account_id` is a live
   account (a retried registration keeps the invite it used).

Known edge: a sign-up retried with a **new** `account_id` after the first attempt's answer was lost
gets `InviteInvalid` (the code went to the first, live account), where an open server answered
`AccountNameTaken`; the account exists and the user signs in. The app's invite field is always
shown and optional (an empty field sends no header): a server mode endpoint would add an
unauthenticated round trip and disclose configuration for one line of help text, and the two
refusals tell the user what to do.

**Phase 4 wire details** (the table above leaves them open; `crates/sync/src/wire.rs` and
`transport.rs` are the reference, ADR 0030):

- **Headers.** A device token travels as `authorization: Bearer <base64url>`, and every request
  with a device, reauth or recovery token also names its account in `x-akon-account` (the host
  routes on it to the account's single writer once the token's tag matches that account; the token
  itself is still checked there). A privileged
  request adds `x-akon-reauth`. `/recovery/finish` sends the recovery token as the bearer; during a
  recovery, `/passphrase/start` (which needs a reauth token otherwise) takes the recovery token in
  `x-akon-recovery`, since the new registration starts before `/recovery/finish`. `429` and `503`
  also set `retry-after`.
- **`login_id`** (48 bytes) is the 16-byte account id the login routes back to, 16 random bytes,
  and a 16-byte tag binding them under the server secret; the tag's label also says whether the
  login ran against a real account or an unknown name's stand-in. An unknown name gets a stand-in
  account id derived from the server secret (HKDF over the setup, a label and the name), stable per
  name, so its `login_id` and answers have a real account's shape. The Worker answers logins and
  recoveries for unknown names itself (the dummy OPAQUE record) and refuses a `login_id` it never
  issued, so neither reaches an account object.
- **Objects for unauthenticated requests:** an account has storage only from a successful
  `register/finish` until its row is gone (a refused registration, the end of a deleted account's
  notice); every other call to an account without storage is answered as an empty account would be,
  writing nothing. The name and address roles are each spread over `ROLE_SHARDS` (16) objects by
  hash, and IPv6 clients are counted by their /64 prefix (gate A M1, L1).
- **A name claim** whose account does not exist is replaced only once it is `REAUTH_TTL` old (it
  may be a registration whose account is not created yet); a deleted account's claim is replaced at
  once (gate A L2). A claim by the same account is renewed, and the account is created only while
  its claim is younger than `REAUTH_TTL`. A registration that replaced a claim checks the replaced
  account again after its claim and hands the name back if that account became live meanwhile, so
  two registrations of one name never both succeed (gate B rounds 1 and 2, L1).
- **A registration naming another live account** (an outsider's `register/finish` with an existing
  account id, which a `login_id` reveals) is refused at `Create`, and the gateway then frees the
  name it claimed, so a name never points at someone else's account for good. A retried
  registration of the account's own name keeps its claim (gate A round 2, L3). The name filters in
  `login_start` and `recovery_start` (an account answers only to its own name) stay as a second
  layer and are pinned by a test.
- **A login state lives `REAUTH_TTL`:** one that old cannot finish (`login/finish`,
  `reauth/finish`); expired states are also deleted.
- **A new recovery key** (`PUT /recovery-key`, any rotation) ends every recovery token the old one
  opened.
- **A new OPAQUE record ends every pending login and re-auth** (a passphrase change, a recovery,
  a reset rotation), so a login started with the old passphrase never finishes after the change.
- **`/recovery/finish` with `intent: reset`** leaves out `registration_upload` and `wrap_p`: the
  reset re-registers at `/keys/rotate`. Its response adds `key_epoch`, and for a reset a
  `reauth_token` for that rotation. Nothing is revoked until the rotation commits.
- **`GET /head`** also returns `wrap_r_created_by` (§14.1 lists it in the recovery-key state) and
  `server_time_ms`, the server's clock for the device-clock check before a rotation or a reset
  (§14.5; not authenticated, a hint only).
- **No snapshot yet:** responses carry `snapshot_id: null`; `prev_snapshot_id` in a commit is the
  nil UUID.
- **Envelopes:** a `device_seq` of 0 is `400 Malformed` (seqs start at 1; step 3 would otherwise
  answer it `compacted` and the client would drop it). An envelope of another account or device is
  `400 Malformed`. A format above `SERVER_MAX_FORMAT` is answered `426 AppTooOld` (there is no
  "server too old" code; the client defers such ops anyway, §12). `MAX_OPS_PER_DAY` is checked with
  the rate limit in step 1, per UTC day, and answered `429` with `retry_after_s` until midnight UTC.
- **`GET /ops`:** `limit` above `PULL_PAGE_MAX` is lowered to it, `0` is `400 Malformed`, and a page
  also ends (with `more: true`) once it holds `PULL_PAGE_MAX_BYTES`, cut from the envelope sizes
  before any envelope is loaded (gate B L7).
- **Snapshot staging:** `base_seq` above the head is `409 SnapshotConflict` already at
  `POST /snapshots`; only the staging device may upload chunks or commit; staging again drops the
  caller's earlier uncommitted upload. `MAX_SNAPSHOT_BYTES` counts the encrypted chunk bytes.
- **Cheap calls stay cheap** (gate B L8): a device's `last_seen_at` is written at its first use and
  then at most once per `LAST_SEEN_INTERVAL` (1 hour); expired logins, tokens and buckets are
  deleted only when one exists; a Durable Object opens its tables without re-creating them. A quiet
  `GET /head` writes nothing. The writes that remain are the rate buckets, the slow-down counters,
  login states and tokens, each by design.
- **The app's transport** (gate B L4): a non-2xx answer whose body is not a wire error is the
  platform's (an edge page, a WAF block): a `429` reads as `RateLimited` and a `5xx` as
  `Unavailable`, with `retry-after` when present (else 1 s); any other status is kept as it is. It
  refuses answers above `MAX_JSON_RESPONSE_BYTES` (a full pull page in base64url plus 1 MiB) and
  chunks above `MAX_CHUNK_RESPONSE_BYTES`; the app's HTTP client stops reading there. A snapshot
  download refuses a `chunk_count` and `total_bytes` no snapshot can have (no chunk, more chunks
  than bytes, chunks too small for the bytes, above `MAX_SNAPSHOT_BYTES`) and chunks that add up to
  more or less than `total_bytes`, so it holds at most `MAX_SNAPSHOT_BYTES` (gate B round 2, L4).
- **Phase 5 notes:** a `register/finish` retried after a lost answer is answered
  `400 Malformed { field: "account_id" }` because the account already exists; the app treats it as
  "registered: sign in" rather than "bug: stop". After a lost OPAQUE server setup (a new setup on
  the server), every device token is refused (`401`) and every re-join's login fails
  (`LoginFailed`) until the account goes through recovery: the app says so instead of only "wrong
  passphrase".

## 16. Error codes

**Wire codes.** The body is `{"code": "...", ...values}`; values never include secrets.

| HTTP | Code | Values | Client action |
|---|---|---|---|
| 400 | `Malformed` | `field` | bug: report, stop |
| 401 | `Unauthenticated` | | re-join (§14.3) |
| 401 | `LoginFailed` | | wrong passphrase or account (one message for both) |
| 401 | `RecoveryFailed` | | wrong recovery key or account |
| 403 | `DeviceRevoked` | | re-join (§14.3), keeping unpushed edits |
| 404 | `NotFound` | | a snapshot chunk while loading: start the download over (§11); `GET /snapshots/current` before the first snapshot: there is none yet, pull from 0; otherwise bug: report, stop |
| 403 | `ReauthRequired` | | ask for the passphrase, re-auth, retry (§14.6) |
| 409 | `HeadMoved` | `head_seq` | pull, retry (§9) |
| 409 | `DeviceSeqConflict` | `device_seq` | bug: report, stop |
| 409 | `SnapshotConflict` | `snapshot_id`, `base_seq` | drop the staged snapshot |
| 409 | `KeyEpochStale` | `key_epoch` | re-join (§14.3) for the new DK |
| 409 | `WrapVersionStale` | `wrap_version` | re-read, retry |
| 409 | `DeviceLimitReached` | `max` | remove a device |
| 409 | `AccountNameTaken` | | choose another name |
| 403 | `InviteInvalid` | | the server needs a valid invite code (missing, unknown, expired or used): ask its owner for one (ADR 0031) |
| 403 | `RegistrationClosed` | | the server takes no new accounts (`closed`, or `first-account` with its account taken): ask its owner (ADR 0031) |
| 410 | `CursorCompacted` | `snapshot_id`, `base_seq` | load the snapshot (§11) |
| 410 | `AccountDeleted` | | the account was deleted on another device: offer "Keep the data on this device" (sign out, local data stays) or "Sign up again" |
| 413 | `TooLarge` | `limit` | split the batch |
| 422 | `DeviceSeqGap` | `expected` | bug: report, stop |
| 422 | `BadPadding` | | bug: report, stop |
| 426 | `AppTooOld` | `min_format` | ask the user to update |
| 429 | `RateLimited` | `retry_after_s` | wait |
| 507 | `QuotaExceeded` | `limit_bytes` | stop pushing, write a snapshot (§11), retry; show it if still over |
| 503 | `Unavailable` | `retry_after_s` | back off |

**Client error codes** join the closed Rust `ErrorCode` (strings in `:ui:core`, the debug log
records only the name). Phase 2 keeps them in `sync::error::SyncError` (with `code_name()`, the
name the log records) and maps them to `StorageFailed` at the FFI, since nothing reaches them before
sign-up; phase 5 adds the variants below with their strings. Proposed variants: `SyncPassphraseTooShort { min }`,
`SyncPassphraseTooLong { max }`, `SyncPassphraseBlocklisted`, `SyncPassphraseWeak`,
`SyncLoginFailed`, `SyncRecoveryKeyTypo`, `SyncRecoveryFailed`, `SyncServerKeyMismatch`,
`SyncTamperSuspected { check }`, `SyncKeyEpochChanged`, `SyncDeviceRevoked`,
`SyncDeviceLimitReached { max }`, `SyncReauthRequired`, `SyncClockPoisoned`, `SyncDeviceClockWrong`,
`SyncValueTooLarge { kind }`, `SyncAccountDeleted`, `SyncAppTooOld`, `SyncQuotaExceeded`,
`SyncRateLimited`, `SyncUnavailable`, plus the existing network error for transport failures.
Phase 3 adds to `SyncError`: `SyncCryptoFailed` (the OS random generator failed, or a length was
out of range; never a failed authentication), `SyncAccountNameInvalid { min, max }` (§2),
`SyncResetPassphraseReused` and `SyncResetKeepNeedsConfirmation` (§14.5). The self-host lane adds
`SyncInviteInvalid` and `SyncRegistrationClosed` (§15 "Registration"); a typed invite that is not a
code is refused as `SyncInviteInvalid` before any request.

## 17. Limits and named constants

| Constant | Value | Where |
|---|---|---|
| `HLC_COUNTER_MAX` | `0xFFFF` | client |
| `MAX_CLOCK_DRIFT_MS` | 300,000 (5 min): remote clocks further ahead do not move the local clock | client |
| `HLC_MS_REJECT_AT` | 2^47 ms (the year 6429): an op at or above it is malformed | client (the server never sees an HLC; it is inside the encrypted body) |
| `HLC_MS_LOCAL_LIMIT` | 2^46 ms (the year 4199): a local stamp at or above it is refused | client |
| `PAD_BUCKETS` | 1,024 · 2^k bytes up to 65,536 (a fixed set; the floor hides tombstones) | both |
| `MAX_OP_PLAINTEXT_BYTES` | 65,536 | both |
| `MAX_BATCH_OPS` | 500 | both |
| `MAX_BATCH_BYTES` | 1 MiB | both |
| `PULL_PAGE_MAX` | 1,000 ops | server |
| `APPEND_RETRY_MAX` | 5 | client |
| `SYNC_BACKOFF_MAX_MS` | 60,000 | client |
| `SNAPSHOT_CHUNK_BYTES` | 1 MiB (**open O-17**: the Worker-to-Durable-Object body limit) | both |
| `MAX_SNAPSHOT_BYTES` | 64 MiB | server |
| `SNAPSHOT_EVERY_OPS` / `SNAPSHOT_EVERY_BYTES` | 1,000 / 1 MiB | client |
| `SNAPSHOT_STAGING_TTL` | 1 hour | server |
| `SNAPSHOT_DOWNLOAD_RESTARTS_MAX` | 5: a download whose snapshot a commit replaced starts over at most this often (§11) | client |
| `SERVER_BACKUP_INTERVAL` | 24 hours (phase 4) | server |
| `MAX_DEVICES` | 6 | server |
| `DEVICE_ACTIVATION_TTL` | 1 hour: a device row whose token was never used expires | server |
| `REJOIN_BACKUPS_KEPT` / `REJOIN_BACKUP_MAX_AGE_DAYS` | 3 / 90: re-join backups only; join backups are never pruned automatically | client |
| `REBASE_FALLBACK_DAYS` | 7: after this, any device rebases a mismatched expense | client |
| `ACCOUNT_QUOTA_BYTES` | 256 MiB | server |
| `DELETED_ACCOUNT_NOTICE_DAYS` | 90: how long a deleted account's id and token hashes answer `410 AccountDeleted` | server |
| `MAX_OPS_PER_DAY` | 100,000 per account (a restore or CSV import that changes 50,000 rows and removes as many fits in one day) | server |
| `LOGIN_RATE` | 10 per minute per account and per IP (`/login`, `/recovery/start`), and separately 10 per minute per prior device token: a login or reset that presents a revoked or expired token of this account (`prior_device_token`) counts only in that token's bucket, so an outsider who knows the account name cannot hold up re-joins and resets | server |
| `REAUTH_RATE` | 10 per minute per device token (`/reauth`), never per account, so an outsider cannot lock out signed-in devices | server |
| `REAUTH_FAILS_BEFORE_DELAY` | 5 failed re-auths per account per hour; each further failure waits twice as long as the last, up to `REAUTH_DELAY_MAX_S` = 60 s; never a lockout, and a success resets it | server; the same slow-down applies to failed logins in a `prior_device_token` bucket |
| `REGISTER_RATE` | 5 per hour per IP | server |
| `RECOVERY_RATE` | 5 per hour per account and per IP | server |
| `REAUTH_TTL` | 5 min | server |
| `MAX_RESET_EPOCH_JUMP` | 16: a reset may raise the epoch by at most this much | server |
| `LINK_TOKEN_TTL` | 10 min (QR linking, deferred, §14.8) | server |
| `ARGON2_M_KIB` / `ARGON2_T` / `ARGON2_P` | 65,536 / 3 / 4 | client |
| `KSF_VERSION` | 1: the Argon2id parameters above | both |
| `PINNED_OPAQUE_SERVER_KEY` | unset until phase 4 (every OPAQUE flow fails closed) | client |
| `ACCOUNT_NAME_MIN_CODE_POINTS` / `ACCOUNT_NAME_MAX_CODE_POINTS` | 3 / 64 (§2) | client |
| `PASSPHRASE_MIN_CODE_POINTS` | 12 (decided by the owner; NIST rev 4 says 15) | client |
| `PASSPHRASE_MAX_CODE_POINTS` | 256 | client |
| `PASSPHRASE_MIN_GUESSES_LOG10` | 10: below is "Weak" and refused | client |
| `PASSPHRASE_STRONG_GUESSES_LOG10` | 14: "Strong" from here | client |
| `ASSUMED_OFFLINE_GUESSES_PER_SECOND` | 1e6 (display only) | client |
| `RECOVERY_KEY_BYTES` / `RECOVERY_CHECKSUM_BYTES` | 32 / 2 | client |
| `SERVER_MIN_FORMAT` / `SERVER_MAX_FORMAT` | 1 / 1 | server |
| `VALIDATION_VERSION` | 1; raised whenever a value rule is loosened | client |
| `SNAPSHOT_FORMAT` | 1 | client |
| `MAX_HELD_INVALID` | 1,000 invalid-value entries per snapshot | client |
| `SYNC_PROPTEST_CASES` / `FUZZ_CI_SECONDS` | 48 cases per CI run (more locally with `AKON_SYNC_PROPTEST_CASES`) / not set yet: the fuzz targets (§19.1 G) are deferred | tests |
| `INVITE_CODE_CHARS` | 20 Crockford base32 characters (100 random bits), 4 groups of 5 | both |
| `INVITE_TTL_DAYS` | 7 by default; the admin tool takes 1 to 30 (`INVITE_TTL_MIN_DAYS`, `INVITE_TTL_MAX_DAYS`) | server |
| `DEVICE_ONLY_KEYS` | `akon-money:home-last-page:v1`, `akon-money:history-last-page:v1`, `akon-money:dynamic-color:v1`, `akon-money:sync-schedule:v1`, `akon-money:scan-reader:v1`, `akon-money:add-button-style:v1`, `akon-money:scan-progress-detail:v1`, `akon-money:scan-review-layout:v1` | client |

Quotas and rate limits are enforced exactly in single-writer Durable Objects, not by the
platform's approximate per-location rate limiter: quotas, `MAX_OPS_PER_DAY`, `REAUTH_RATE` and the
slow-down in the account's own object; the per-account `LOGIN_RATE` and `RECOVERY_RATE` buckets in
the name role's objects, so an unknown name is limited exactly like a known one; the per-IP buckets
(IPv6 per /64) in the address role's objects; each role a fixed set of `ROLE_SHARDS` objects
(phase 4, ADR 0030). `REGISTER_RATE` counts
`/register/start` and `/register/finish` separately.

Phase 4 server limits the table leaves open (`crates/sync-server/src/constants.rs`):
`PULL_PAGE_MAX_BYTES` 4 MiB (1,000 ops of 64 KiB would not fit a Worker's 128 MB);
`MAX_REQUEST_BODY_BYTES` 2 MiB; shape limits `MAX_DEVICE_NAME_BYTES` 512, `MAX_WRAP_BYTES` 256,
`MAX_ACCOUNT_NAME_BYTES` 256; a pending OPAQUE login lives `REAUTH_TTL`; `BACKUP_RETRY_MS` 1 hour
(§11). A deployment may override `ACCOUNT_QUOTA_BYTES`, `MAX_OPS_PER_DAY`, `MAX_DEVICES` and
`MAX_SNAPSHOT_BYTES` (plain Worker vars).

## 18. Crates

Crypto comes only from the crates below, accepted by the owner on 2026-12-25 (B5); no hand-rolled
primitives. `opaque-ke` 4.x and RustCrypto `argon2` and `hkdf` are accepted although only an older
`opaque-ke` was audited and `argon2` and `hkdf` state no audit, on three conditions:

1. each is pinned to an exact version, and a version bump is its own reviewed commit;
2. its license and advisories pass `cargo deny check advisories licenses` (already in
   `scripts/check.sh`); an advisory blocks adoption or the bump;
3. RFC known-answer vectors pin its behavior (§19.2).

| Crate | Use | Audit (as stated by the crate, read 2026-12-25) |
|---|---|---|
| `opaque-ke` 4.0.1 (`ristretto255` feature only) | OPAQUE client and server | NCC Group, June 2021, on v0.5.0, fixes in v1.2.0; 4.x not re-audited; accepted (B5). O-18, phase 3: `cargo deny` flags two advisories by version, neither reachable from this suite; both are ignored in `deny.toml` with the reason, pending the owner (§20 O-18). |
| `chacha20poly1305` 0.11.x (`XChaCha20Poly1305`) | op, snapshot, wrap and name encryption | one NCC Group audit, no significant findings (crate README) |
| `argon2` 0.6.x | key stretching inside OPAQUE, through the app's own `Ksf` (phase 3: 0.6.0) | none stated in the README; accepted (B5) |
| `hkdf` 0.13.x, `sha2` | key derivation, token and checksum hashes | none stated in the README; accepted (B5) |
| `rand_core` / `getrandom` (OS RNG), `zeroize` | randomness, wiping secrets | |
| `uuid` (v4, v5), `unicode-normalization`, `zxcvbn` | not crypto | |
| `sha2` 0.10.9, `rand_core` 0.6.4 (`getrandom`) | phase 3: the SHA-512 inside `opaque-ke` 4's TripleDH (its `digest` 0.10 bound) and the OS random generator it takes; this crate's own HKDF uses `hkdf` 0.13 with `sha2` 0.11.3 | RustCrypto, as `sha2` above |
| `curve25519-dalek` 4.1.3, `subtle` 2.6.1 (through `opaque-ke`) | ristretto255 arithmetic; constant-time comparisons | BSD-3-Clause, allowed in `deny.toml` for these two crates only (phase 3); an APK that ships them carries their notices |
| `sha1` 0.11.0 (RustCrypto, exact pin, `cargo deny` clean) | UUIDv5 of setting and rate ids only (§1, O-1); never a security use. `uuid`'s own `v5` feature would pull `sha1_smol`, whose BSD-3-Clause license `deny.toml` does not allow, so the same RustCrypto family as `sha2` builds the v5 id through `uuid::Builder::from_sha1_bytes` | not needed: no security property rests on it (added in phase 2; gate B L5) |

Server-only: `worker` (workers-rs, pre-1.0, pinned; build tools from Nix, not downloaded) for
Cloudflare (phase 4). The AWS fallback (`axum` and `rusqlite`) is documented, not built (ADR 0029
§5).

## 19. Test plan

Tests come first and are seen failing for the right reason (`AGENTS.md`). Fixed seeds and a fixed
clock everywhere; every random case prints its seed. Phase 2 has no network: the server is the
real `crates/sync` server rules over an in-memory log, and a malicious fake where stated. Tags such
as (H1) or (M5) name the finding of this lane's first design review that the test guards; tags
such as (G2-M4), (G3-M2), (G4-M1), (G5-M1) or (G6-M1) name a finding of the second to sixth
reviews.

### 19.1 Phase 2: local, in test-first order

**A. HLC and the clock (§3)**

1. Text order equals tuple order (property, including counter `0` and `0xFFFF`, `ms` 0 and just
   below `HLC_MS_REJECT_AT`).
2. Device step for `now > l.ms`, `now == l.ms` and a backward wall-clock jump: `l` never goes
   back. Counter overflow rolls into `ms + 1`.
3. Receive within `MAX_CLOCK_DRIFT_MS` follows the formula; beyond it, `l` moves only by a device
   step and the op is still applied with its own HLC.
4. **A local edit after receiving a far-ahead op still wins on every device**: the per-entity bump
   puts it above the winner (H1). The bump never moves `l`.
5. Validation: an HLC whose device part differs from the header is malformed; an HLC at or above
   `HLC_MS_REJECT_AT` is malformed and one just below is accepted (H2). A local bump above a winner
   at `(2^47 − 1, 0xFFFF)`, or at any value whose bump reaches `HLC_MS_LOCAL_LIMIT`, is refused
   with `SyncClockPoisoned`, writes nothing, and succeeds after a rotation's clamp; a device clock
   at or above the limit gives `SyncDeviceClockWrong` (G2-M6).
6. Rotation clamps register rows above `now + MAX_CLOCK_DRIFT_MS` and leaves the others; the new
   snapshot carries the clamped values; afterwards a restore beats a thief's far-future tombstones
   (H2).
7. **An automatic write refused by `HLC_MS_LOCAL_LIMIT` is skipped**: a pull that would renumber,
   rebase or rewrite settings over a poisoned entity commits everything else, logs the code name,
   and the skipped write runs after a rotation's clamp; the pull to the head a rotation needs is
   never blocked (G3-L2). The same holds for an automatic write that would exceed
   `MAX_OP_PLAINTEXT_BYTES` (an alias or renumber rewrite that grows a tag-number setting): it is
   skipped with `SyncValueTooLarge` logged, and the pull commits (G6-L1).

**B. Capture, outbox and identity (§8, §9, §14.3, §14.7)**

1. A crash injected at each step inside a write transaction leaves no domain row, register row or
   outbox row.
2. Capture completeness: after every store write path (expense create, update, `set_spent_at`,
   delete, delete many, restore many; tag create, update, delete; rename category; tag bulk add
   and remove; CSV import; main currency rebase; `app_state` put; rate save; restore), the
   register equals the materialized tables, with one outbox row per changed entity in
   `device_seq` order.
3. Device-only keys are never captured or put in a snapshot, keep their value through sign-in,
   re-join and rotation, and an op for one is recorded but not materialized.
4. Nothing is captured before sign-up; sign-up fills the register for every synced row with no
   outbox rows, and the first snapshot equals the register.
5. Identity check on open, four cases (G2-M5, G3-M2, G4-M2):
   - match: normal sync;
   - **resume** (a `sync_pending_identity` row, or the identity names a former id): nothing
     emptied or replaced; if the identity names the pending identity the flow completes, otherwise
     the pending row and the stage are deleted and the user signs in again;
   - **unknown** (missing or unreadable identity file, or an identity with an empty
     `sync_account`): the register, outbox and `sync_own_ops` are kept, local edits are still
     captured while `sync_account` exists, no network sync runs; a transient read failure on one
     open and success on the next changes nothing; after an unknown identity, signing in to the
     account in `sync_account` is a re-join that keeps the register and pushes the captured edits,
     and any other sign-in is a join with its warning and backup;
   - **mismatch** (no pending row, a readable identity naming another account, or a device id that
     is neither current nor former): the `sync_*` tables are emptied and a re-join with an empty
     register starts; no app flow produces this case.
   - **The live register is never moved** by an identity flow: during the download into
     `sync_rejoin_stage` and while a pending row waits, the register, outbox and tables stay whole,
     capture runs against them, and the per-entity bump compares with the full register.
   - **Crash injection in both windows of every identity flow** (G3-M2, G4-L3), each ending with no
     data lost and the flow resumable:
     - sign-up after `register/finish` and before the pending row: a later sign-in to the now empty
       account completes the sign-up from local data and replaces nothing, after the "this account
       has no data yet" warning and a confirmation (G6-L4); two devices doing so at once: the
       second's first snapshot fails its compare-and-set and it joins, keeping its join backup;
     - sign-up after the pending row and before the identity file: resume (pending row deleted,
       not signed in, the empty-account rule applies on the next sign-in);
     - re-join after the login and before the pending row: identity still matches, the push fails,
       and the re-join runs again;
     - re-join after the pending row and before the identity file: resume deletes the pending row
       and the stage; the register, outbox and tables are exactly as before the attempt;
     - re-join, recovery or reset after the identity file and before the step-3 transaction:
       resume completes it, fetching the stage again if it is incomplete;
     - a join from a device whose identity names **another** account, crashing after the pending
       row and before the identity file: resume, never a mismatch, because the live `sync_account`
       is untouched until step 3 (G4-L3);
     - a power loss right after the identity file's rename: the `fsync` of the file and the
       directory means the new file is there when step 3 has committed;
     - sign-out after its database step and before the identity file is deleted: unknown, with an
       offer to finish signing out.
   - **Crash plus later edits** (G4-M2): a re-join crashes in either window; the user then adds five
     expenses and edits two existing ones (the edits bump above their winners); the next sign-in's
     re-join takes all seven from the live register at its step-3 transaction, re-pushes them, and
     they win over older states on every device. The same holds for edits made while the download
     into the stage is still running.
   - **Staged-flow loose ends** (G5-L1, G5-L2, G5-L3): a join that crashes during its download
     leaves a stage that is deleted on the next open (no pending row); staged deferred and
     invalid-value ops survive step 3 (a join installs them, a re-join merges them with the live
     ones by `op_id`); a resume whose token expired (`DEVICE_ACTIVATION_TTL`) gets `401`, deletes
     the pending row and the stage, and asks for a sign-in; the automatic backup is taken while
     holding the connection lock and before `BEGIN`, and a write attempted from another thread in
     between waits until the replacing transaction commits.
6. An acknowledgment moves outbox rows to `sync_own_ops` and moves this device's
   `last_device_seq`; a snapshot written afterwards records that seq (M5); `OwnOps` passes for a
   tracked op and fails for a forged one; a covering snapshot prunes `sync_own_ops`.
7. **Oversized writes and quota** (G5-L4): an `app_state` value, a restored row or a sign-up fill
   whose padded body would exceed `MAX_OP_PLAINTEXT_BYTES` is refused with
   `SyncValueTooLarge { kind }`, stores nothing and never enters the outbox; a one-device account
   that gets `507 QuotaExceeded` with unpushed rows writes a snapshot that already carries them,
   frees space, and then pushes the outbox, whose ops apply as no-ops where the snapshot has them.
   Sign-up with an oversized legacy key (`akon-money:metrics:impulse-cats:v1` holding more than
   `MAX_OP_PLAINTEXT_BYTES`) names it, offers its removal after a kept sign-up backup, and then
   succeeds; an oversized setting the app reads names its screen instead (G6-L2).
8. **Response lost, then compaction, then retry:** the server answers `duplicate, compacted` and
   the device carries on. Variant: the device pulls first, gets `410`, loads the snapshot, and its
   covered outbox rows are deleted (H4).
9. **Re-join with a pending outbox** after being revoked while offline (a rotation on another
   device): edits above the rebuilt winner are re-stamped and pushed, edits below it are dropped
   and counted, and the automatic backup is written first (H3).
10. Re-join after a server rollback: ops the server acknowledged and then lost are re-pushed from
   the old register; far-future states another device wrote stay clamped, while this device's own
   far-future-bumped edits are re-pushed just above the clamped winner and counted (G2-L9).
11. **Two offline devices during a rotation** (the phone edits X at t1, the tablet at t2 > t1):
    after both re-join, in either order, X2 wins, as it would under plain last writer wins (G2-M4).
12. Re-pushed states keep their original `(ms, counter)` with the new `device_id`; only a state
    that won on the device-id tiebreak gets `tick(R.ms, R.counter + 1)`, never "now"; `l` is raised
    to every value written; a crash during the download leaves a stage that is discarded or
    completed, never a moved register (G3-M2, G4-M2).
13. **After a server reset, N devices re-push the same lost state:** one winner, by original
    order, and at most one op per device per lost entity (G2-M4).
14. Former ids: after a re-join, this device's earlier writes still count as its own for the rebase,
    alias and renumber rules (G2-L5).
15. Join to another account: local data replaced after the automatic backup; a failed backup
    aborts the sign-in. **A join backup survives any number of later re-join backups** and any
    age; only re-join backups rotate (by `REJOIN_BACKUPS_KEPT` and `REJOIN_BACKUP_MAX_AGE_DAYS`);
    the Backup screen shows sizes, and a join backup goes only when the user exports or deletes it
    (G6-M1).

**C. Merge and materialization (§7)**

1. Last writer wins: higher wins, lower or equal changes nothing; tombstone and resurrection;
   idempotence and any permutation give the same register (property).
2. A tag tombstoned and then brought back: its expense links come back.
3. The same name created on two devices: one materialized tag, links merged, one link per
   expense. A local rename onto an alias's name is refused. **Deleting or renaming the canonical
   tag** also deletes or renames its aliases, so "Coffee" does not reappear (M2). If the canonical
   tag is deleted elsewhere, the next alias becomes canonical.
4. A number collision: the first device that sees it renumbers the losing tag by an op to the
   largest number + 1; a later colliding create on a third device is resolved the same way; once
   the ops arrive, the materialized numbers no longer change (M3). **A silent last writer** (never
   syncs again) does not leave the tag provisional: another device renumbers it (G2-L4).
5. Tag-number settings: the losing tag's author rewrites its own settings from the lost number to
   the provisional one when it first sees the collision, and to the final one when the renumber
   arrives; settings another device wrote are unchanged; after an alias merge the author's own
   settings move to the canonical number.
6. A renumber rewrites `tags.id` and its `expense_tags` rows with deferred foreign keys.
7. Main currency (M4): the author writes the setting and every upsert; each device rebases its
   own mismatched expenses only after pulling to the head, never on a partial page; a missing rate
   leaves the expense "pending rebase" until the rate arrives; two concurrent changes end with
   every expense in the winning currency; no device rebases another device's expense before the
   fallback applies.
8. **An offline create before a main-currency change** (the tablet creates N under PHP at t=90,
   the phone switches to USD at t=100, the tablet syncs at t=110) is rebased by the tablet after
   it pulls, and no expense stays pending (G2-M3).
9. Fallback: a mismatched expense whose last writer is revoked is rebased at once by the next
   device that pulls; one whose writer is silent is rebased after `REBASE_FALLBACK_DAYS`;
   concurrent fallback rebases converge (G2-M3).
10. Every `crates/analytics` engine leaves "pending rebase" expenses out of main-currency sums and
    reports their count, with new goldens for each engine (G2-M3).

**D. Versions and validation (§7.3, §11, §12)**

1. Unknown fields survive a local edit on an older device.
2. An op from a newer `format_version` is deferred, the cursor moves on, its `device_seq` still
   counts; after a simulated update it is replayed, and the device ends equal to one that applied
   it directly.
3. **A rule loosened in a newer version does not diverge:** an invalid-value op on the old
   `VALIDATION_VERSION` is applied after the update (M6).
4. **Snapshot load with entities in a newer format:** they go to `sync_pending`; an unknown
   `snapshot_format` stops with `SyncAppTooOld` (M7).
5. The boundary table: every malformed case, every invalid-value case and every deferred case
   lands in its own place (§7.3).
6. A device holding pending and invalid-value ops writes a snapshot with them in `held`; a fresh
   device that loads it reaches the same outcome; compaction loses nothing.
7. `held` stays bounded: with more than `MAX_HELD_INVALID` garbage invalid-value ops the oldest are
   dropped, a rotation snapshot drops them all, deferred entries are always kept, and an entry a
   newer device holds as valid comes back when that device re-joins (G2-L6).

**E. Restore and migration (§8, §14.7)**

1. From each fixture (`synthetic-v5.db`, `-v6.db`, `-v7.db`) to v8: the row count of every table
   is unchanged and every v7 column value is equal; every expense and tag has a distinct,
   well-formed UUIDv4; `app_state` rows are byte-identical (`key`, `version`, `value`,
   `updated_at`); the `sync_*` tables are empty; the pre-migration copy named for the fixture's
   version (`<db>.pre-v5.bak`, `.pre-v6.bak`, `.pre-v7.bak`) exists and is logically equal to the
   original (a canonical dump; `VACUUM INTO` is not byte-equal); opening again changes nothing.
2. Every insert path after v8 writes a UUID (no NULL `uuid`): create, CSV import, restore many,
   seeded tags, restore.
3. **A v8 backup from another device restored while not signed in:** the candidate's `sync_*`
   tables are dropped before the copy, nothing is captured, and the identity is untouched (H5).
4. **Signed-in restore** of a v5–v7 backup and of a same-account v8 backup: exactly the expected
   upserts and tombstones under the matching rules, all upserts before all tombstones, no ops for
   unchanged data, the live register, `sync_account` and outbox intact, and the restored state wins
   on every device, even over far-future stamps below the local limit (H5, M12). A restore over an
   entity whose bump would reach `HLC_MS_LOCAL_LIMIT` fails as a whole with `SyncClockPoisoned`
   and succeeds after a rotation (G3-L2).
5. Device-only keys restore only locally.
6. A v5 backup (no `app_state`, no saved rates) restored while signed in tombstones every synced
   setting and saved rate on every device, after the warning that names them; a v6 backup does the
   same for saved rates.
7. A restore on a revoked device that still holds its identity is captured as usual; the push
   fails with `DeviceRevoked`, and the re-join pushes the restored state.
8. **A restore while the identity is unknown** (or resuming) takes the diff path because
   `sync_account` is not empty: the outbox and register are kept, and the restore's ops are pushed
   after the re-join (G3-L5). Only an empty `sync_account` takes the page-copy path.
9. A v8 database restores as a backup, and v5–v7 backups still restore. `crates/fixtures` gains a
   byte-reproducible `synthetic-v8.db` (UUIDs from a seeded generator, in fixtures only).

**F. Envelopes and tamper checks (§4, §5, §10)**, with a malicious fake server; each test asserts
the exact `ErrorCode` and an unchanged local database:

1. Envelope and padding encoding against frozen vectors; the 1,024-byte floor; non-zero padding
   is malformed.
2. `SeqGap` (one op dropped); `DeviceSeq` (a device's op dropped and renumbered, two ops reordered,
   an old op replayed under a new seq); `OwnOps` (an op under this device's id it never wrote);
   `Header` and `Aead` (one bit flipped in each header field and in the body, bodies swapped, an
   envelope moved to another account or epoch, a plaintext body); `Rollback` (a lower head, an older
   snapshot after a newer one, a lower epoch at sign-in and in a response).
3. A newer epoch is `KeyEpochChanged` with no decryption attempted (L2).
4. High-water marks survive sign-out, re-join and a restore; a fresh install has none.
5. Snapshot chunks reordered, dropped or swapped fail the chunk AEAD.

**G. Fuzzing:** `cargo fuzz` targets for the envelope header, the padded body, the payload JSON of
each kind, and the snapshot document and chunk decoders; each runs `FUZZ_CI_SECONDS` in CI and
longer locally, and every crash becomes a regression test.

**H. Convergence (property-based, `proptest`)**

- **Model:** `N` simulated devices (2 to 5), each a real store on an in-memory SQLite database
  with the real capture, merge and materialization code, and the in-memory server.
- **Actions:** random interleavings of: create, edit and delete expenses; create, rename, renumber
  and delete tags, including the same name or number on two devices; tag bulk add and remove; put
  settings (including tag-number settings); save rates; change the main currency (with and without
  every rate); push; pull (whole or partial pages); snapshot; load a snapshot; go offline for many
  steps; a key rotation; revoke a device while it is offline with pending ops, then re-join; a
  restore while signed in; a server rollback followed by a server reset; one device's clock far
  ahead; a device's identity file becoming unreadable, then a sign-in; two devices offline during
  a rotation, re-joining in random order.
- **Faults:** a request dropped; a response dropped after the server stored the ops (then
  compaction); a request delivered twice; pages delivered out of order or repeated (an honest but
  flaky transport, which the client must absorb or report); a device's clock jumping forward and
  back.
- **Properties, after quiescence** (every device pushes until its outbox is empty, then pulls to
  the head):
  1. every device's materialized state (a canonical dump of expenses, tags, `app_state` and rates
     by entity id) is byte-equal to every other's, except device-only keys;
  2. it equals the reference model: for each entity, the valid op with the greatest HLC among all
     accepted ops, then the materialization rules of §7.4 and §7.5;
  3. no acknowledged op is lost: each is the winner of its entity or beaten by a higher HLC, also
     across a rollback and reset;
  4. no local edit made after a device saw an entity's winner is beaten by that winner (the bump);
  5. applying any accepted op again changes nothing; any permutation gives the same register;
  6. snapshot plus tail equals full replay;
  7. every device's `l` never goes backward, and every `device_seq` sequence is dense;
  8. a key in `DEVICE_ONLY_KEYS` never appears in an envelope or a snapshot;
  9. after any re-join or server reset, each entity's winner equals the winner by original
     `(ms, counter)` order among the states the devices held (G2-M4).
- Runs `SYNC_PROPTEST_CASES` cases in CI (a named constant; more locally through an environment
  variable read by the test harness only).

### 19.2 Phase 3: crypto

- Known-answer vectors:
  - OPAQUE: RFC 9807 Appendix C vectors for the ristretto255-SHA512 suite, through our wrapper
    with a test-only identity key-stretching suite (the RFC vectors use the identity KSF);
  - Argon2id: RFC 9106 §5.3 (with secret and associated data), and one vector at our parameters
    frozen from the `argon2` crate;
  - AEAD: ChaCha20-Poly1305 RFC 8439 §2.8.2, and XChaCha20-Poly1305 from
    draft-irtf-cfrg-xchacha-03 Appendix A.3 (a draft, not an RFC);
  - HKDF-SHA256: RFC 5869 Appendix A.1–A.3;
  - our own frozen vectors in `tests/fixtures/sync/` (generated once, then judged like the
    analytics goldens): every key derivation label, `W_p` and `W_r` with their versions, recovery
    key encoding and checksum, payload JSON per kind, snapshot chunk AAD.
- Wraps: **recovery after a passphrase change** opens `W_r` at version 1 while `W_p` is at version
  2 (M8); a wrap sealed with the wrong version fails; `409 WrapVersionStale` on a stale replace.
- The `W_p` version mark: a normal sign-in or re-auth that returns a `W_p` version below the mark
  reports `Rollback` before the wrap is used; the mark survives sign-out, re-join and a restore
  (G3-M1).
- A reset always runs a new registration and builds `W_p` from the new `export_key`; below the
  device's passphrase-generation mark, a new passphrase equal to the login one is refused (G3-M1);
  above it, keeping the login passphrase needs the explicit confirmation after the warning
  (G4-L1).
- **A reset across a passphrase change does not lock anyone out** (G4-M1): with `W_p` at version 3
  on every device and the server restored to version 1, the reset seals `W_p` at version 2 in the
  new epoch; every other device re-joins and accepts it because its `(key_epoch, W_p version)` pair
  is higher, and raises its marks; the resetting device's next re-auth passes; a normal sign-in
  that returns a lower pair (same epoch, older version) still reports `Rollback`.
- The passphrase generation stays the same through a rotation and a recovery-key replacement, and
  grows on a passphrase change, a recovery and a reset.
- **A sign-up completed after a crash** ends by creating, showing and confirming a new recovery
  key, because the crashed attempt's key was never confirmed (G4-L2).
- **The recovery key is account state** (G5-M1): after the phone signs up and confirms the key, a
  join on the tablet, a re-join after a rotation elsewhere and a recovery re-join leave
  `wrap_r_version` and `recovery_key_confirmed_version` unchanged; the version changes only where
  a key was generated and shown (sign-up, "Replace the recovery key", a rotation). An unconfirmed
  key is replaced by the device that generated it (current or former id), after the user agrees;
  every other device only shows the notice and never calls `PUT /recovery-key` on its own.
- Recovery reads `wrap_p_generation` and seals the new `W_p` with generation + 1; the `W_p` AAD
  includes the generation, so a blob with an altered generation fails to open (G5-L6).
- The pinned server key is checked in the registration responses of sign-up, passphrase change
  and recovery, and in login and re-auth; a mismatch aborts before `export_key` or the upload is
  used (L8). An unknown `ksf_version` stops with `SyncAppTooOld` before any key stretching.
- Recovery key: non-zero spare bits and a wrong checksum are typos; case, spaces, hyphens and the
  `I`, `L`, `O` mappings are accepted (L9).
- Account names: NFC, locale-independent lowercase (a Turkish dotted `İ` maps the same on every
  device), NFC again.
- Passphrase policy: canonically equivalent inputs (precomposed and decomposed accents) give the
  same OPAQUE result, while compatibility forms (full-width letters, ligatures) stay distinct under
  NFC; length counted in code points after normalization (combining marks, emoji); the exact
  boundary at `PASSPHRASE_MIN_CODE_POINTS` and `PASSPHRASE_MAX_CODE_POINTS`; blocklist hits on the
  whole passphrase only, case-insensitive, including context words; the label boundaries at exactly
  10 and 14, and a refusal below 10 with `SyncPassphraseWeak`.
- The identity file and the high-water marks round-trip through AndroidKeyStore sealing, and a
  sealed blob from another device does not open. Phase 3 runs this through the `Sealer` trait with
  an in-memory test sealer; the AndroidKeyStore implementation and its instrumented test are phase 5.

### 19.3 Phase 4: server contract tests

One suite, run against the in-memory log and the Durable Object adapter under `wrangler dev` (the
AWS fallback is documented, not built; if it is ever built, it must pass the same suite before it
replaces Cloudflare). Phase 4: every case runs against the in-memory and the SQLite storage; with
`AKON_SYNC_WORKER` and `AKON_SYNC_WORKER_KEY` set, the clock-free cases also run against the Worker
(`server/cloudflare/README.md`, "Local run"); the cases that move the clock run natively only:

- compare-and-set appends; deduplication by `op_id`, and by `device_seq` after compaction
  (`compacted: true`); `device_seq` contiguity; padding classes; `410` after compaction; snapshot
  compare-and-set; epoch fencing; quotas;
- re-auth required for revoking another device, rotation, reset, passphrase change, recovery key
  replacement, a new-epoch snapshot and account deletion; a device revokes itself with its token;
- rate limits: `LOGIN_RATE` and `RECOVERY_RATE` per account and IP, `REAUTH_RATE` per device token,
  and a signed-in device keeps working while an outsider exhausts the account's login limit;
- rotation with `reset: true` after a simulated point-in-time restore; devices detect the rollback
  and recover through the reset;
- revocation, account deletion, dummy logins; the daily R2 copy alarm;
- **server reset after a point-in-time restore** to before the latest rotation, and to before the
  resetting device existed: the reset login with `intent: reset` succeeds without a token the
  restored server knows, is exempt from `MAX_DEVICES`, the rotation with `reset: true` commits, and
  every other device re-joins (G2-M1); `new_epoch` above `max(server, epoch_mark) + 1` or beyond
  `MAX_RESET_EPOCH_JUMP` is refused (G2-L8);
- an unknown `op_id` at a `device_seq` above `compacted_device_seq` and at or below
  `last_device_seq` gets `409 DeviceSeqConflict` and stores nothing (G2-L3);
- failed re-auths slow down per account after `REAUTH_FAILS_BEFORE_DELAY`, never lock out, and a
  success resets the delay (G2-L7);
- **a reset after a point-in-time restore to before a passphrase change:** the reset login with
  the old passphrase succeeds, `/keys/rotate` with `reset: true` refuses a call without a
  `registration_upload`, and afterwards a login with the old passphrase fails while the new one
  works (G3-M1); then every other device re-joins and the resetting device re-authenticates
  without `Rollback` (G4-M1);
- a reset device row not followed by `/keys/rotate` within `REAUTH_TTL` expires, and a device row
  whose token is never used within `DEVICE_ACTIVATION_TTL` expires and frees its `MAX_DEVICES`
  place (G3-L4);
- `POST /recovery-key/confirm` sets `recovery_key_confirmed_version` only for the current
  `wrap_r_version`; every request that stores a new `W_r` sets `wrap_r_created_by` to the caller
  (G5-M1);
- an outsider exhausting the account's `LOGIN_RATE` does not delay a re-join or a reset that
  presents its `prior_device_token`, which has its own bucket (G5-L5); failed logins in that
  bucket get the per-account slow-down after `REAUTH_FAILS_BEFORE_DELAY` (G6-L5);
- a device over `ACCOUNT_QUOTA_BYTES` stages and commits the snapshot that frees space: staged
  chunks count only against `MAX_SNAPSHOT_BYTES`, and the commit counts the new snapshot in place
  of the old one (G6-L3);
- after `DELETE /account` on one device, another device's next request gets `410 AccountDeleted`
  (not `401` and an endless `LoginFailed`), and "Keep the data on this device" signs out with the
  local data intact (G6-L4);
- **registration** (ADR 0031, `tests/contract_registration.rs`): under `invite`, no code, a typo, a
  used, an expired or a revoked code is refused and a minted one works once; a taken name is not
  revealed without a valid code; code guesses count against `REGISTER_RATE`; a code whose account
  was not created is handed back, and one redeemed for an account that never appeared is free again
  after `REAUTH_TTL`; a retried `register/finish` still reads as registered; an outsider with a code
  cannot take a live account's name or id; `first-account` takes one account and another once it is
  deleted; `closed` refuses every sign-up and keeps serving its accounts; logs carry the code name,
  never the invite.

**Self-hosted server** (ADR 0031, `server/selfhost`): the `everywhere` cases (those that need
neither a clock nor a particular registration mode: 45 of the 94 tests in `crates/sync-server`'s
contract and end-to-end files, plus the six `tests/worker.rs` cases) run against the real `akon-sync serve` over HTTP on a random
loopback port, with the app's real client code and invites minted by the real `akon-sync invite`;
the registration cases (`tests/contract_registration.rs`, one host per mode) and the cases that
move the clock run in process only. `server/selfhost/tests` add, over HTTP: the registration modes
through the binary's configuration, the client-address trust (`cf-connecting-ip` is used only from
a loopback peer), the connection and request bounds, a backup and restore round trip, a kill
during an append and account deletion.

### 19.4 Phase 5: Android

Instrumented and Roborazzi tests for the sign-in and restore warnings, the re-join summary, the
rollback explanation and "Reset the server copy", the removal reason with its re-auth, the
recovery key screen (screenshots blocked, last group typed back), and every sync error shown
through `errorMessage(code)`.

**Phase 5a notes** (the Android plumbing; each is the safest reading where the text above left a
gap, listed in the phase report as a spec question):

- **The pinned server key comes from the build, not from `PINNED_OPAQUE_SERVER_KEY`.** The app
  passes the key from the Gradle property `akon.syncServerKey` (via `BuildConfig`) to the FFI
  facade, which hands it to every OPAQUE flow; the constant in `crates/sync` stays unset, so a
  library caller without a configured key still fails closed. A build without the property (or
  with a malformed one) has sync "not configured" (`SyncNotConfigured`) and never contacts a
  server (`server/cloudflare/README.md` step 9).
- **Device names are empty in v1.** `login/finish`, `register/finish` and `recovery/finish` carry
  `device.name` sealed under `K_name`, but a signing-in device has no DK until the login answers,
  so it cannot seal its own name in the same request. The app sends an empty name and the device
  list shows dates and which device is the caller; naming a device after sign-in needs a new
  endpoint (deferred).
- **Secrets that reach Kotlin.** §6 says secrets go to Kotlin only as the sealed blob. In practice
  three cross the FFI as byte arrays: the passphrase (typed in Kotlin), the recovery key (shown
  once; the last group typed back crosses as bytes too, never as a `String`), and the identity and
  marks plaintexts during one seal or unseal call, because the AndroidKeyStore key that seals them
  is only reachable from Kotlin. None is logged (a Konsist rule bans Logcat and console output in
  every main source), stored in `app_state` or kept in a Kotlin field. **Wiping is best effort**
  (phase 5a round 2): the data layer wipes the byte arrays it builds and the arrays Rust returns,
  Rust keeps secrets in `Zeroizing`, but the array an unseal returns to Rust and the `RustBuffer`
  copies UniFFI makes are freed without being zeroed, and a JVM may have copied any array before it
  was wiped. This is memory hygiene, not a boundary: reading those copies needs code execution in
  the app's process.
- **The device-clock check runs both ways.** Before a rotation or a reset the app refuses with
  `SyncDeviceClockWrong` when its clock is more than `MAX_CLOCK_DRIFT_MS` away from the head's
  `server_time_ms`, behind or ahead (behind clamps current rows to the past; ahead stamps the clamp
  in the future, which the next rotation would undo).
- **Completing an empty account on a device that still holds sync data is refused**
  (`SyncIdentityUnknown`): §14.2's completion fills a fresh register, so a device with a kept
  register signs out first; nothing is replaced silently.
- **A stop only a new sign-in lifts** (phase 5a round 2): `401`/`403` (`SyncDeviceRevoked`), `410`
  (`SyncAccountDeleted`), a newer key epoch (`SyncKeyEpochChanged`) and a lost first-snapshot race
  (`SyncSignInReplacesData`, below) are remembered in a plain file next to the identity
  (`sync-stopped`, not secret). Until a sign-in, a reset or a sign-out removes it, a sync run returns
  that code without any request, so a revoked token is never sent again, and the status reports it.
  A sign-in lifts it as soon as it writes its pending identity (§8 step 1–2), so a sign-in that a
  process death interrupts still resumes on its own (round 3, gate B N-L2).
- **The first-snapshot race** (§14.2): a device remembers the id of every first snapshot it
  stages (a plain file, not secret) before committing it. A `SnapshotConflict` that names one of
  them is this device's own commit whose answer was lost: it is adopted as committed and sync goes
  on (round 3, gate B N-M1: treating it as a lost race would have forced a join and moved every
  later edit into the backup). A conflict naming any other snapshot means another device completed
  the account first: the device must join, which replaces its data, so it does nothing until the
  user confirms a sign-in with `replace_local_data`; that sign-in is a join (a join backup first),
  not a re-join, because none of the device's snapshots reached the server.
- **When a run talks to the server:** the head first; a pull only when the head differs from the
  cursor (a lower head still pulls, so the rollback check runs); a push only when the outbox has
  rows; the second pull only after something was pushed. An idle run is one `GET /head`. A local
  write asks for a sync only when it left a row in the outbox (device-only keys and writes while
  signed out never do), after the wait the device's sync schedule names (none for "Only on Sync
  now"). Opening the app (the process coming to the foreground) asks only while signed in and not
  stopped, when the schedule allows it, no run is going, and the last run ended at least a minute
  ago (`ON_OPEN_MIN_INTERVAL_MILLIS`); it also reapplies the schedule's background check.
- **§16 client actions in the app:** `QuotaExceeded` writes a snapshot and retries the push once
  (then shows the code); `RateLimited` and `Unavailable` schedule the next run after
  `retry_after_s`, bounded to 1 s up to a day (`MAX_RETRY_AFTER_S`, round 3); `WrapVersionStale` re-reads (a fresh re-auth) and retries a passphrase change or a
  recovery-key replacement once.
- **Sign-out revokes this device on the server, best effort,** after its push; if the server is
  unreachable the device row expires or is removed from another device later. Unpushed edits make
  sign-out refuse until the user accepts the warning.
- **The rebase fallback's revoked writers are not fed yet.** `GET /devices` lists live devices
  only, so a pull's context has no revoked ids and only the `REBASE_FALLBACK_DAYS` fallback of §7.5
  applies (deferred).

**Phase 5b notes** (the Android screens; each is the safest reading where the text above left a
gap, listed in the phase report as a spec question):

- **Typed secrets live in Compose text fields, and wiping them is best effort.** A passphrase or
  recovery key the user types sits in a view-model-owned `TextFieldState` (created outside
  composition so it survives rotation but not process death, never `rememberTextFieldState` or
  `SavedStateHandle`). Compose builds each committed value as an immutable `String`, so every
  keystroke leaves a copy on the heap that no code can clear; "wiping" a field only drops the
  field's references (its text and undo history) so the garbage collector can reclaim them. What the
  app does control: the text is copied to a `CharArray` only for the call and that array is
  zeroed after it; every field is cleared after use and when the screen goes; the passphrase meter
  keeps no reference to a checked text. A key Rust returns is held as a `CharArray` and zeroed once
  confirmed or abandoned. The keyboard, accessibility and the text renderer may have copies too.
- **Screenshots are blocked on every screen that shows or takes a secret** (create, sign-in,
  recovery, passphrase change, reset, the recovery key page) and on the dialogs that take the
  passphrase (their own windows); the status page stays capturable, for support.
- **The recovery key sheet** is printed through the system print dialog, which also saves a PDF
  ("printable sheet"); it holds the account name and the server address. There is no copy to the
  clipboard and no share action. A timed clear cannot be made reliable: from Android 10 an app in
  the background can neither read nor clear the clip it set, which is when a copied key sits in
  the clipboard (the user is in a password manager), and keyboard clipboard histories keep their
  own copy. Writing the key down, printing it or saving the PDF covers §14.1.
- **"Lost or stolen" keeps offering the rotation until it succeeds** (§14.6): the obligation is a
  device-only file next to the sync identity in `noBackupFilesDir` (never `app_state`, so it neither
  syncs nor goes into a backup) holding the key epoch it was owed at. It is written **before the
  revoke request**, so a revoke the server applied but whose answer was lost (or a crash during the
  call) still leaves it; a revoke that truly failed costs at most one extra prompt, and the rotation
  revokes every other device anyway (§14.5 step 2). It survives leaving the screen and process
  death, and ends when any device rotates (the key epoch passes the recorded one), the server copy
  is reset, or the account is signed out or deleted. While it stands, More's sync row and the
  status page ask for the rotation.
- **A lost OPAQUE setup** cannot be told apart from a wrong passphrase on the device, so every
  `LoginFailed` at sign-in also says that a server that lost its sign-in records accepts only the
  recovery key, with a link to it (§15 phase 5 notes).
- **The pending-rebase count** is shown on the sync status page, not next to each report total; the
  report records do not carry it and the totals already leave those expenses out (§7.5).
- **After an account was deleted elsewhere,** "Keep the data on this phone" signs out; the signed-out
  page then offers both "Create account" and "Sign in" (G7-L3's "Sign in to another account").
- **An oversized value at sign-up** (§19.1 item 7, §21 L13): a setting the app still reads names
  the screen where it is trimmed and cannot be removed; only a key no screen reads any more
  (`RETIRED_SETTING_KEYS`, the old app's) is offered for removal, after a confirmation and the kept
  backup, and Rust refuses to remove any other key before writing anything. An unknown key (from a
  newer version) asks for an update. An expense note or tag name too long to sync is named by kind
  only, because `OversizedValue` carries no entity id.
- **The reset warning says "after the server's copy was saved"**, not a date: the restore point's
  date is not on the wire (the reset reads only the epoch and the `W_p` version and generation,
  `plan_reset`), so §14.5's "<restore date>" needs a new field first (spec question).
- **Finishing a nested flow** (sign in, recovery, create, reset) returns to the sync status page,
  never to the form the flow was opened from.
- **Back is held while an account call runs** (create, sign in, reset, passphrase change, a new key,
  the first sync), so the screen cannot go while Rust finishes a call whose result (a new recovery
  key) only that screen can show.

**The sync schedule (v0.8.2)** is the device-only `akon-money:sync-schedule:v1` (`docs/sync-app-state.md`),
read back as the defaults when it is missing or unreadable and never rewritten by a read; an
unreadable value is logged by its key only (`stored_value_malformed`). The status card's detail
follows it and claims that changes sync on their own only when the background check or the upload
after an edit runs; every text for an automatic sync names the Wi-Fi and charging conditions, and
the first sync's done page follows the same rules. Switching the upload after an edit from "Only on
Sync now" to an automatic choice while changes wait queues an upload with the new wait and
conditions. Tests:
each choice changes the WorkManager request (interval, `UNMETERED` without mobile data,
`setRequiresCharging`, "Off" cancels only the periodic run, a change updates it in place);
the codec's byte format, defaults and corrupt values; the Rust capture test that never captures
the key; sync on open (the one-minute interval, no second run while one runs, nothing signed out,
stopped or without a server); the Settings and status view models; Roborazzi pages in light and
at 200 % text.

### 19.5 Mutation tests (review)

The reviewer runs `cargo mutants` on the HLC, merge, materialization, re-join and tamper-check
modules of `crates/sync`; every surviving mutant is killed by a new test or justified in the
review.

## 20. Open items

| # | Item | Decide in |
|---|---|---|
| O-1 | **DECIDED (phase 2):** `SYNC_UUID_NAMESPACE` = `4da72970-a35f-402b-8771-1c4b919596e5`, frozen (§1) | done |
| O-2 | Account identifier: a user-chosen name or a generated id printed on the recovery sheet | phase 3 |
| O-3 | **DECIDED 2026-12-25 (A1):** tag numbers are synced data, the same on every device; identity is the UUID; expense ids stay local (§4, §7.4) | done |
| O-4 | **DECIDED 2026-12-25 (A2):** the same tag name means the same tag; offline duplicates merge deterministically on every device (§7.4) | done |
| O-5 | **DECIDED 2026-12-25 (follows from A1):** no codec; setting values with tag numbers sync as exact strings (§7.4) | done |
| O-6 | **RESOLVED 2026-12-25 (design, rounds 3 and 4):** only the author rebases the ledger; each device rebases its own mismatched expenses after pulling to the head, with a fallback for revoked or silent writers; unrebased expenses are "pending rebase" and left out of main-currency sums (§7.5) | done |
| O-7 | Fork consistency: a hash chain per device and an out-of-band head check | after v1 |
| O-8 | Tombstone garbage collection once every device has pulled past it | after v1 |
| O-9 | **DECIDED 2026-12-25:** `PASSPHRASE_MIN_CODE_POINTS = 12` (owner, final; NIST rev 4 says 15, see §13) | done |
| O-10 | **DECIDED 2026-12-25:** NFC, as NIST rev 4 recommends; frozen at the first account (§13) | done |
| O-11 | **DECIDED 2026-12-25 (B1):** the meter blocks below "Fair" (estimate under 10^10 guesses) and warns on "Fair" (§13) | done |
| O-12 | **DECIDED 2026-12-25 (A3):** signing in replaces local data with the account's, after an automatic `.db` backup; no merging (§14.3) | done |
| O-13 | **DECIDED 2026-12-25 (B3):** a passphrase change keeps other devices signed in, with an optional "Also sign out other devices" (§14.4) | done |
| O-14 | **DECIDED 2026-12-25 (C1):** passphrase sign-in first; QR device linking deferred to a later phase, design sketched in §14.8 | done |
| O-15 | AndroidKeyStore key with or without user authentication (background sync needs it without) | phase 3 |
| O-16 | **DECIDED 2026-12-25 (A4):** a `.db` restore while signed in is one big local edit that syncs to every device, after a warning (§14.7) | done |
| O-17 | The Worker-to-Durable-Object request body limit, which sets `SNAPSHOT_CHUNK_BYTES`. **Phase 4:** kept at 1 MiB; a chunk reaches its Durable Object as base64 inside the role call's JSON (about 1.4 MiB), under `MAX_REQUEST_BODY_BYTES` (2 MiB) and far under the platform's 100 MB request limit. Not measured on the deployed platform | owner, at the first deploy |
| O-25 | Marks keyed by a per-epoch key id, so a reset from a device behind the newest epoch is accepted by the newest device too (§14.5 step 2); today that device reports `Rollback` and resets itself | owner |
| O-18 | Whether RUSTSEC-2026-0387 affects `opaque-ke` 4.0.1. Round 2: the 4.1.0-pre.0 to pre.2 releases keep `elliptic-curve` 0.13 and `curve25519-dalek` 4, so 5.0.0-pre.0 is still the only fixed release; `crates/sync/tests/deny_guard.rs` fails as soon as the reviewed tree changes while the ignores remain. **Phase 3 finding, owner decision pending:** `cargo deny` flags it by version: `crypto-bigint` 0.5.5 comes in through `elliptic-curve` 0.13, a required dependency of `opaque-ke` 4.0.1 that only its NIST-curve group and ECDSA code use, never the ristretto255 suite. It also flags RUSTSEC-2026-0620 (`curve25519-dalek` 4.1.3), which needs a nightly build on an AVX-512 CPU; the app builds on stable. The only fixed release is `opaque-ke` 5.0.0-pre.0, a pre-release (against "newest stable" and ADR 0029's "4.x"), so phase 3 keeps 4.0.1 and ignores both advisories in `deny.toml` with the reasons. Owner: keep that, or take 5.0.x when it is stable | owner |
| O-19 | **DECIDED 2026-12-25 (B5):** `argon2`, `hkdf` and `opaque-ke` 4.x accepted: pinned, checked by `cargo deny`, pinned by RFC known-answer vectors (§18) | done |
| O-20 | **DECIDED (phase 3, owner check):** SecLists' xato-net top million, MIT, 46,146 entries of 12+ code points, 674,833 bytes (§13) | done |
| O-21 | Real WebAssembly CPU time of the OPAQUE server on Workers; Philippines latency to the nearest Durable Object location | phase 4 |
| O-22 | Compress snapshots before encryption or not | phase 4 |
| O-23 | Server backups to R2: retention, and the runbook to restore one (then a server reset, §14.5) | phase 4 |
| O-24 | Whether Durable Object point-in-time restore survives a deleted namespace, and whether a copy outside the Cloudflare account is worth it | phase 4 |

Owner decisions of 2026-12-25 without an open-item number:

| Decision | Where |
|---|---|
| **DECIDED 2026-12-25 (A5):** device-only keys are `home-last-page`, `history-last-page` and `dynamic-color`; everything else syncs, the theme included | §7.6, `sync-app-state.md` |
| **DECIDED 2026-12-25 (B4):** removing a device does not rotate keys by default; "Lost or stolen" rotates automatically | §14.5, §14.6 |
| **DECIDED 2026-12-25 (C2):** recovery key confirmation types back the last group only | §14.1 |
| **DECIDED 2026-12-25 (C3):** the AWS fallback is documented, not built | §18, ADR 0029 §5 |

**Owner check needed** (round-3 design fixes that refine an owner decision; each keeps the
decision's intent, and the recommendation is to accept):

| # | Refines | Change | Where |
|---|---|---|---|
| R-1 | A3 | **DECIDED 2026-12-25 (owner):** Signing in again to the **same** account keeps and re-stamps the edits the device could not push (after the automatic backup); only a join to another account, or a device with no identity, replaces local data | §14.3 |
| R-2 | A4 | **DECIDED 2026-12-25 (owner):** A signed-in restore is a diff of logical rows (matched by UUID, else tag name, setting key, rate key or local expense id), upserts before tombstones; `MAX_OPS_PER_DAY` raised to 100,000 | §14.7, §17 |
| R-3 | A2 | **DECIDED 2026-12-25 (owner):** Deleting or renaming a tag also deletes or renames its hidden duplicates, so a merged tag never comes back | §7.4 |
| R-4 | A1 | **DECIDED (owner, 2026-12-25, revised in round 4):** any device that sees the collision renumbers, and concurrent renumbers converge by §7.2; the tag's author keeps its own settings on the tag (lost → provisional → final number); settings another device wrote with the lost number keep pointing at the number's new owner. (This replaces the earlier wording "renumbered by an op from the device that last wrote it".) | §7.4 |
| R-5 | B4 | **DECIDED 2026-12-25 (owner):** Revoking another device always asks for the passphrase, also for "No longer used" | §14.6 |
| R-6 | O-6 | **DECIDED 2026-12-25 (owner):** Expenses not yet rebased to a new main currency (a missing rate) are left out of main-currency totals and listed as pending | §7.5 |
| R-7 | new | "Reset the server copy from this device" (passphrase, then a key rotation) after a server rollback; the other devices re-join | §14.5 |


## 21. Destructive and lockout paths (authoritative list)

Every path that can remove data or stop sync, sign-in or recovery, with why it is safe. It merges
the author's list and the independent list of this lane's fifth design review. A new path, or a
change to one of these, updates this table in the same commit.

**Destructive** (local data, sync tables or the ledger):

| # | Path | Why it is safe | Where |
|---|---|---|---|
| D1 | Identity **mismatch** empties `sync_*` and re-joins with an empty register | Reachable only from a database copied from another device outside the app: identity flows keep the live `sync_account` until their locked step 3, a pending row or a former id means resume, an identity with an empty `sync_account` is unknown, the not-signed-in restore drops `sync_*`, the signed-in restore is a row diff. The re-join writes the automatic backup first; the emptied outbox belonged to the other device | §8 |
| D2 | **Join** replaces every synced table (A3) | Only for another account or a device with no sync data; warning; automatic backup (a failure aborts), again under the connection lock before the replacing transaction if anything was written since; an empty account is completed, never joined; the join backup is never pruned automatically (D15) | §14.2, §14.3 |
| D3 | **Re-join** drops live states below the staged winner, and the old outbox | The plain last-writer-wins result; original `(ms, counter)` kept; edits made during the download or after a crash are in `P` at the locked step 3; counted and shown; a re-join backup first (rotated, D15) | §14.3 |
| D4 | **Signed-in restore** tombstones live rows (A4) | Warning (naming settings and rates for v5 and v6 backups); a row diff through normal capture; upserts first; `SyncClockPoisoned` instead of a partial restore; other devices' backups keep the earlier data | §14.7 |
| D5 | **Not-signed-in restore** page copy | Only with an empty `sync_account`; today's behavior, started by the user | §14.7 |
| D6 | **Sign-out** empties `sync_*` | Pushes the outbox first or warns; the database step before the file deletion, so a crash lands in unknown; a later sign-in to the same account is a join, with its backup | §8 |
| D7 | **Reset** clears the resetting device's outbox and own ops; the server drops ops at or below `base_seq` | Their states are in the uploaded register; the other devices re-join and re-push | §14.5 |
| D8 | **Rotation, recovery and compaction** delete server ops and revoke devices | States are in the committed snapshot; idempotency survives through `compacted_device_seq`; revoked devices re-join with their edits | §11, §14.4, §14.5 |
| D9 | **Clamp** of far-future HLCs at a rotation | The HLC only, not the state; own far-future edits are re-pushed just above the clamp and counted | §14.3, §14.5 |
| D10 | **Skipped automatic writes**, dropped `held` invalid entries, malformed ops | Skipped writes re-run after the clamp; a dropped `held` entry that another device holds as valid comes back at its re-join; malformed ops come only from a bug or a device holding DK | §3, §7.3, §11 |
| D11 | **Alias delete and rename propagation, renumber, rebase** | User-intended or derived values (R-3, R-4, R-6) | §7.4, §7.5 |
| D12 | **Recovery key replaced** | Only by explicit user actions (recovery, "Replace the recovery key", a rotation) or by the device that generated an unconfirmed key; a join or re-join never replaces it; confirmation is account state on the server | §14.1 |
| D13 | A thief's **vandalism and compaction** | Restore any `.db` or automatic backup (a local write wins by the bump), or a point-in-time restore and a server reset | §14.6 |
| D14 | **Oversized write** refused | Refused at capture with `SyncValueTooLarge`; nothing stored, nothing blocked | §8 |
| D15 | **Automatic backups deleted** | A join backup (the only copy of the data a join replaced) and the sign-up backup for a removed key are never deleted automatically, only by the user from the Backup screen, which shows their sizes; only re-join backups rotate (by count and age), and the states they hold are last-writer-wins losers that also lost on every other device | §14.3 |
| D16 | **Empty-account completion** makes this device's data the account's | A warning and confirmation suggest the device with the most data; a device that signs in afterwards joins, with a join backup that is never pruned automatically (D15) | §14.2 |

**Automatic deletions** (each checked for being the only copy of anything):

| # | What is deleted, and when | Why it is never the only copy | Where |
|---|---|---|---|
| A1 | Outbox rows when the server acknowledges them | They move to `sync_own_ops`; the server holds the op | §8, §9 |
| A2 | Outbox and `sync_own_ops` rows covered by a loaded snapshot's `device_seqs` | Only acknowledged seqs are listed, so the server already has each op, and the snapshot holds its state | §11 |
| A3 | The old outbox at a re-join's step 3 | Every state it produced is in `P` (the live register) and is re-pushed unless the staged state beats it | §14.3 |
| A4 | The resetting device's outbox and own ops | Their states are in the register uploaded as the reset snapshot | §14.5 |
| A5 | Server ops at or below a committed snapshot's `base_seq` | The snapshot holds every entity's winning state, tombstones and `held` entries | §11 |
| A6 | The previous server snapshot at a commit | The new snapshot covers everything it covered | §11 |
| A7 | Uncommitted snapshot uploads after `SNAPSHOT_STAGING_TTL` | The uploading device still holds the data | §11 |
| A8 | A stage with no pending row, deleted on open | Server data that can be fetched again; the live tables are untouched | §14.3 |
| A9 | `sync_pending` rows after they are replayed | Their states are in the register by then | §12 |
| A10 | `held` invalid-value entries beyond the cap or at a rotation | A device that holds one as valid re-pushes it at its re-join | §11 |
| A11 | Re-join backups (count and age) | Their dropped states lost by last writer wins on every device (D15) | §14.3 |
| A12 | Unused or abandoned device rows, and expired reset rows: **revoked and kept, not deleted** (phase 4), so their token hash still works as a `prior_device_token` for a re-join | They hold no data; a revoked row only answers `DeviceRevoked` | §14.5, §14.6 |
| A13 | Server copies in R2 under their retention (O-23) | Encrypted copies of the server, whose data every device also holds | §11 |
| A14 | The pre-migration copy `<db>.pre-v<old>.bak` (newest only) | Existing behavior outside sync (Hard constraint 1); the migrated database holds every row | §8 |
| A15 | Tombstones | Not deleted in v1 (open O-8) | §11 |

**Lockout** (sync, sign-in or recovery):

| # | Path | Why it is safe | Where |
|---|---|---|---|
| L1 | `Rollback` (epoch, `(epoch, W_p version)`, head and snapshot marks) | Blocks only normal sync; a reset is always reachable by passphrase or recovery key through a reset login; afterwards every device accepts the higher epoch pair and raises its marks | §10, §14.5 |
| L2 | A reset after the passphrase changed past the restore point | The old passphrase or the recovery key valid then logs in, then a re-registration; the generation rule and the always-on warning; last resort: a new account from the device with the most data | §14.5 |
| L3 | Identity **unknown** or **resume** | Data kept and capture running; a sign-in re-joins or completes the flow; an expired token on resume asks for a sign-in | §8 |
| L4 | `SyncClockPoisoned`, `SyncDeviceClockWrong` | Rotate keys (the clamp), or fix the clock; automatic writes are skipped, so pulls never block; a receive never parks `l` at the local limit, so fixing the clock is enough; a re-join whose re-push the limit refuses fails whole and runs again after another device's rotation clamps the winner | §3, §14.3 |
| L5 | `DeviceRevoked`, `KeyEpochStale`, `401` | Re-join with the passphrase, keeping unpushed edits | §14.3, §16 |
| L6 | `DeviceSeqConflict`, `DeviceSeqGap` (stop), and the client's `SyncTamperSuspected { DeviceSeq }` for any `device_seq` other than the next one | No honest path reuses a seq: a new `device_id` on every flow, covered outbox rows deleted at snapshot load; the client check fails closed and only a malicious or broken server trips it | §9, §10, §15 |
| L7 | `MAX_DEVICES` | Reset logins exempt; unused and abandoned rows expire; removing a device needs the passphrase | §14.5, §14.6 |
| L8 | Login, recovery and re-auth rates | Re-joins and resets use their prior token's bucket; signed-in devices need no login; failed re-auths slow down but never lock out | §17 |
| L9 | `413`, `507` in the outbox | Oversized ops never reach the outbox; a device over quota may compact with unpushed rows | §8, §11 |
| L10 | `AppTooOld`, unknown `ksf_version` or `snapshot_format` | Update the app; deferred ops wait in `sync_pending` | §12 |
| L11 | **Recovery impossible** (both secrets lost, or the key silently replaced) | Losing both is unrecoverable by design (ADR 0029); a silent replacement cannot happen (D12) | §14.1 |
| L12 | **Account deleted on another device** | `410 AccountDeleted` (for `DELETED_ACCOUNT_NOTICE_DAYS`) instead of an endless `LoginFailed`; the device offers to keep its data locally (sign out) or to sign up again | §15, §16 |
| L13 | **Sign-up blocked by an oversized value** | The app names it: a setting it reads is trimmed through its screen; a key it no longer reads is offered for removal after a kept backup | §8 |
| L14 | **Process death during a key rotation** (phase 5a round 2) | After the server accepted `/keys/rotate` the database moves to `e+1`, then the identity file; a death in between leaves the file at `e` and the database at `e+1`, which the app reports as `SyncKeyEpochChanged` (never destructive). A sign-in re-joins and keeps every edit; the rotation's new recovery key was never shown, so it is unconfirmed and created by this device's former id, and the app asks for a new one (§14.1) | §14.5 |
| L15 | **Sign-up refused by the registration mode** (ADR 0031) | Only a new account is refused; existing accounts, sign-ins, re-joins and recovery never read the mode. The owner mints an invite (`akon-sync invite`) or changes the mode; a used invite stays used, so a lost answer is resolved by signing in | §15 |
