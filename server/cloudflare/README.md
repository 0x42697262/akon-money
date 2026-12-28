# akon-sync on Cloudflare

**Not the deployed host:** since ADR 0031 the owner self-hosts first (`server/selfhost`); this
Worker is the documented alternative, built and tested but not deployed.

The sync server host (ADR 0029 §5, ADR 0030): a thin routing Worker and four SQLite-backed
Durable Object classes over `crates/sync-server`, which holds every server rule. This directory has
no rules of its own; it turns HTTP into `sync::transport::HttpRequest`, calls
`sync_server::gateway::route`, and stores each role's rows in its Durable Object's SQLite.

| Durable Object | Objects | Holds |
|---|---|---|
| `AccountObject` (`ACCOUNT`) | one per account, created only by a successful `register/finish` and emptied (`deleteAll`) once its row is gone | the account: OPAQUE record, wraps, devices and token hashes, the op log, snapshots, quotas, its alarm (housekeeping and the daily copy) |
| `NameObject` (`NAME`) | a fixed set of 16 (`ROLE_SHARDS`), names spread over them by hash | which account holds each name, and the per-account `LOGIN_RATE` and `RECOVERY_RATE` buckets (an unknown name is limited like a known one) |
| `AddressObject` (`ADDRESS`) | a fixed set of 16, addresses spread over them by hash | the per-IP `LOGIN_RATE`, `RECOVERY_RATE` and `REGISTER_RATE` buckets (`cf-connecting-ip`; IPv6 by its /64) |
| `InviteObject` (`INVITES`) | one (`invites`) | the registration role (ADR 0031): invites by the hash of their code, and the first-account slot |

**Registration** (`docs/sync-protocol.md` §15 "Registration") is the plain var `REGISTRATION`:
`invite`, `first-account` or `closed`; unset, it is `closed`; an unknown value refuses every
sign-up and logs the expected values. The Worker has **no way to mint an invite yet** (an
owner-only path is deferred), so it never defaults to `invite`, which would ask for codes nobody
can make: set `first-account` for the owner's own account before the hostname is public, then
`closed`. For the same reason the `wrangler dev` runs below need a Worker
started with `REGISTRATION = "first-account"` in `.dev.vars`, and then only the first case that
signs up passes until a mint path exists.

A request that is not authenticated yet never gets an object of its own:

- device, reauth and recovery tokens and `login_id`s carry a tag that binds them to their account
  under the server secret, so the Worker refuses a made-up one before it calls any object;
- a login or recovery for an unknown name is answered by the Worker itself, with the dummy
  OPAQUE record;
- names and addresses only ever touch one of the fixed sets above.

The daily copy (`docs/sync-protocol.md` §11) goes to the private R2 bucket `akon-sync-backups`
(binding `BACKUPS`) under `accounts/<account id>/day-<n>/`. It holds only what is encrypted or not
secret: ops, the committed snapshot's chunks, wraps, the OPAQUE record and device rows with token
hashes; never login states, reauth or recovery tokens, or rate buckets. `DELETE /account` also
deletes the account's copies.

Secrets: only `OPAQUE_SERVER_SETUP`, set with `wrangler secret put`. It is never in this directory,
in git, in `wrangler.toml`, in a log or in GitHub. `.dev.vars` (local runs only, gitignored) never
holds the production value.

## Build and local run

From the repository root, in the devshell (`nix develop`). Every tool comes from Nix
(`flake.nix`): the `wasm32-unknown-unknown` target, `worker-build` 0.8.7, `wasm-bindgen` 0.2.130,
`wasm-opt`, `esbuild` and `wrangler`. Nothing is downloaded at build time.

```sh
cd server/cloudflare
cargo fmt --check
cargo clippy --target wasm32-unknown-unknown --all-targets -- -D warnings
cargo deny check --config deny.toml advisories licenses
worker-build --release                 # build/index.js + build/index_bg.wasm
```

Local run under `wrangler dev` (workerd and Miniflare, local SQLite and R2; no Cloudflare login):

1. Make a throwaway setup for local use only (never the production one):
   `cargo run -q -p sync-server --example opaque_setup -- generate 2>local-key.txt` prints the
   setup on stdout and `public key: <hex>` into `local-key.txt`.
2. Write it into `server/cloudflare/.dev.vars` as `OPAQUE_SERVER_SETUP=<setup>`, with
   `chmod 600 .dev.vars`.
3. Start the Worker: `WRANGLER_SEND_METRICS=false wrangler dev --port 8787 --ip 127.0.0.1`
   (it runs `worker-build --release` first).
4. In another shell, run the contract suite with the app's real client code. With the two
   variables set, every clock-free case of `cargo test -p sync-server` runs against the Worker as
   well as natively (each test gives its account names its own suffix and its client addresses
   fresh values, so a long-lived Worker is fine), and the `--ignored` cases of `tests/worker.rs`
   run only there:

   ```sh
   export AKON_SYNC_WORKER=127.0.0.1:8787 AKON_SYNC_WORKER_KEY=<public key hex>
   cargo test -p sync-server
   cargo test -p sync-server --test worker -- --ignored
   ```

5. Delete `.dev.vars`, `local-key.txt` and `.wrangler/` when done.

The cases that move the server clock (TTLs, rate windows, the daily copy alarm, point-in-time
restores) run natively only: `wrangler dev` has no clock to move and no restore point.

## First deploy (owner steps)

Run every command from `server/cloudflare` in the devshell. Agents never run these.

### 0. Before you start

- A Cloudflare account with a hardware security key as its second factor.
- A domain whose DNS zone is on Cloudflare, for the custom domain (step 6).
- In the dashboard, set billing notifications for Workers, Durable Objects and R2. Cloudflare has
  no hard spending cap: the Free plan stops serving when its daily limits run out, and a paid plan
  bills what is used. The WAF rule of step 7 and the server's own limits keep an outsider's
  requests cheap; they do not cap the bill.

### 1. Log in

```sh
WRANGLER_SEND_METRICS=false wrangler login
wrangler whoami                         # check it is the right account
```

`wrangler login` stores an OAuth token under `~/.config/.wrangler/` (or `$XDG_CONFIG_HOME`). Run
`wrangler logout` when the deploy is done.

### 2. Create the private R2 bucket and its retention

```sh
wrangler r2 bucket create akon-sync-backups --location apac
wrangler r2 bucket lifecycle add akon-sync-backups expire-daily-copies accounts/ --expire-days 30
wrangler r2 bucket dev-url get akon-sync-backups      # must say the r2.dev URL is disabled
```

- R2 buckets are private by default. Never run `wrangler r2 bucket dev-url enable` on this bucket,
  and never connect a custom domain to it.
- 30 days matches the Durable Objects point-in-time restore window. The retention is still an open
  owner decision (protocol §20 O-23); change `--expire-days` to keep copies longer.

### 3. Generate the OPAQUE server setup, back it up offline, and set the secret

The `ServerSetup` is the server's long-term OPAQUE secret (the OPRF seed and the server key pair).
Every account's password file depends on it.

- If it leaks, an attacker who also gets the server's data can run an offline guessing attack
  against each passphrase (still slowed by Argon2id on every guess).
- If it is lost, no passphrase login works again, and since device, reauth and recovery tokens
  carry a tag derived from the setup, a new setup also refuses every device's token: every device
  gets `401`, tries to re-join, and gets `LoginFailed`, which looks like a wrong passphrase. Generate
  a new setup, set it, and ship an app release that pins its public key; each account then recovers
  with its recovery key, which re-registers the passphrase under the new setup (protocol §6:
  recovery does not depend on the OPAQUE setup), and its other devices re-join with the new
  passphrase. Local data stays on every device throughout.

Generate it on a trusted machine, onto an encrypted removable drive, never into the repository:

```sh
umask 077
cargo run -q -p sync-server --example opaque_setup -- generate \
  > /path/to/encrypted-drive/akon-opaque-server-setup.txt \
  2> /path/to/encrypted-drive/akon-opaque-server-key.txt
wrangler secret put OPAQUE_SERVER_SETUP < /path/to/encrypted-drive/akon-opaque-server-setup.txt
```

- `akon-opaque-server-setup.txt` is the secret (one base64url line). Keep two offline copies: the
  encrypted drive and an entry in your password manager. Never put it in git, a cloud drive, a chat
  or a `.db` backup.
- `akon-opaque-server-key.txt` holds `public key: <hex>`. It is not secret. The app pins it through
  the Gradle property `akon.syncServerKey` (step 9); a build without it has sync "not configured"
  and never contacts a server.
- To check a copy against the pin later:
  `cargo run -q -p sync-server --example opaque_setup -- public-key < akon-opaque-server-setup.txt`.
- `wrangler secret list` shows the secret's name, never its value. A deploy keeps existing secrets.

Never replace the secret on a live server: every account's password file would stop matching,
every device, reauth and recovery token would stop being accepted (their tags are derived from
it), and every account would need the recovery path above.

### 4. Account limits (optional)

The defaults are the protocol constants (`docs/sync-protocol.md` §17): `ACCOUNT_QUOTA_BYTES`
256 MiB, `MAX_OPS_PER_DAY` 100,000, `MAX_DEVICES` 6, `MAX_SNAPSHOT_BYTES` 64 MiB. To change one,
uncomment it under `[vars]` in `wrangler.toml` and commit the change. They are plain values, not
secrets. A value that does not parse falls back to the default.

### 5. Check the build without uploading

```sh
wrangler deploy --dry-run --outdir "$HOME/.cache/akon-sync-dry-run"
```

### 6. Add the custom domain and deploy

`workers_dev = false` and `preview_urls = false` keep the Worker off `*.workers.dev` and preview
URLs, so the custom domain is its only address.

1. In `wrangler.toml`, uncomment the route and use your host name:
   `routes = [{ pattern = "sync.example.com", custom_domain = true }]`. Wrangler creates the DNS
   record and the certificate. Commit the change.
2. Deploy: `wrangler deploy`.
3. Check it:

   ```sh
   curl -si https://sync.example.com/v1/head     # 401 with {"code":"Unauthenticated"} and an x-request-id
   ```

   Read the logs in the dashboard (Workers Logs): one redacted line per request with the route,
   status, code, account and request ids and sizes. Invocation logs are off in `wrangler.toml`,
   because request metadata may carry the token headers. Do not run `wrangler tail` against the
   live Worker: its events include request headers, so they may show device and reauth tokens.

4. Note the deployed version id from `wrangler deployments list` for a rollback.

### 7. Add a WAF rate-limiting rule

The server's own limits are exact but every request still runs the Worker. A coarse per-IP rule at
Cloudflare's edge drops floods before they reach it (the Free plan includes one rule):

1. Dashboard → your zone → Security → WAF → Rate limiting rules → Create rule.
2. Name `akon-sync per-IP`; expression `(http.host eq "sync.example.com")`.
3. Count by IP; rate 100 requests per 10 seconds; action Block for 10 seconds.
4. Deploy the rule, then check that `curl -si https://sync.example.com/v1/head` still answers 401.

Honest devices stay far below it (a sync is a few requests). The rule is approximate and per
location; it is not a replacement for the server's limits.

### 8. Log out

`wrangler logout`.

### 9. Point the app at the server

The app reads the server's address and its pinned OPAQUE public key from two Gradle properties,
baked into the `:data` module's `BuildConfig` at build time. Neither is secret, but both decide
which server the app trusts, so change them only in a reviewed commit or your own
`~/.gradle/gradle.properties`:

```properties
akon.syncServerUrl=https://sync.example.com
akon.syncServerKey=<the 64 hex digits from akon-opaque-server-key.txt>
```

- Put them in `~/.gradle/gradle.properties` (your machine only) or pass them on the command line
  (`./gradlew -Pakon.syncServerUrl=… -Pakon.syncServerKey=… …`). For a CI release, add them to
  `apps/android/gradle.properties` in a reviewed commit.
- The URL must be `https://` with a host name; the key must be exactly 32 bytes in hex. Anything
  else, or either one missing, gives a build with sync "not configured": no crash, no network
  request, and the sync screen shows a notice.
- The pinned key protects every login even if TLS were broken: the app checks the server's OPAQUE
  key before it uses anything a login returns (`docs/sync-protocol.md` §6). The connection itself
  uses HTTPS with the system's certificate authorities only (no user-installed CAs, no cleartext,
  no redirects followed).
- A new OPAQUE setup (step 3's last resort) needs a new key here and an app release.

## Rollback

**Code.** `wrangler deployments list`, then `wrangler rollback <version-id>`. Durable Object data
is not touched. The role tables are created with `CREATE TABLE IF NOT EXISTS` and carry a
`schema_version` row; a later version may only add tables or columns, so an older version keeps
reading them. A version that changes the role schema in any other way must say in its commit that
it cannot be rolled back.

**Take the server offline without losing data.** Detach the custom domain; the Worker and every
Durable Object keep their data.

1. Dashboard → Workers & Pages → `akon-sync` → Settings → Domains & Routes → the custom domain →
   Remove. Cloudflare also removes the DNS record it created.
2. Check: `curl -si https://sync.example.com/v1/head` no longer reaches the Worker (no 401 with an
   `x-request-id`).
3. Comment out `routes` in `wrangler.toml` and commit it, so the next deploy does not attach the
   domain again.

Commenting out `routes` and running `wrangler deploy` is **not** enough: wrangler publishes custom
domains only when the list is not empty and otherwise prints `No deploy targets` and leaves the
attached domain in place (checked in the Nix wrangler 4.93.0, `wrangler-dist/cli.js`). The same
detach is in the Cloudflare API (Workers → Domains: list the domains of `akon-sync`, then detach
the one by its id); check the current API reference before relying on it in an emergency.

To come back, uncomment `routes` and run `wrangler deploy`.

Never run `wrangler delete` and never add a `deleted_classes` migration: both delete every account.

**Data.** Two copies exist, and neither has a restore tool yet (deferred to a later phase, protocol
§20 O-23 and O-24):

- Durable Objects point-in-time restore, 30 days, per object. Restoring needs a one-off admin
  method in the Worker (`getBookmarkForTime` and `onNextSessionRestoreBookmark` on the account's
  storage), which is not built.
- The daily R2 copies under `accounts/<account id>/day-<n>/`, each with a `manifest.json` written
  last. A copy whose manifest is missing is incomplete.

Restoring either is a rollback of the server: the devices detect it (protocol §10) and the owner
runs "Reset the server copy from this device" (§14.5), after which the other devices re-join.

## Proposed GitHub Actions deploy job (not added)

Not part of the repository yet. If the owner adds it, it follows ADR 0022's rules:

- A separate workflow `.github/workflows/deploy-server.yml`, started only by `workflow_dispatch` on
  `main` or by a `server-v*` tag covered by a tag ruleset. Never `pull_request_target`.
- Every action pinned to a full commit SHA, the same ones as `release.yml`:
  `actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1` (v7.0.1),
  `cachix/install-nix-action@f0447bf06aa65bf41cbcb8dc59be1676534b620c` (v32.1.1),
  `actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9` (v7.0.2),
  `actions/download-artifact@9000827ccba6bdab643e8b6fd33ac0654aef8333` (v8.0.2), each with its own
  entry in the repository's Actions allowlist.
- Two jobs on separate runners:
  - `build`: no environment, `permissions: contents: read`, no secrets. It requires a passed
    `ci.yml` run on `main` for the commit (as `scripts/ci-passed.sh` does for releases), then runs
    `nix develop --command bash -c 'cd server/cloudflare && worker-build --release'` and uploads
    `server/cloudflare/build/` as a 1-day artifact. The bundle is not secret.
  - `deploy` (`needs: build`): GitHub environment `cloudflare-production` with required reviewer
    the owner and deployments limited to `main` and `server-v*`. It runs no build code: no cargo,
    no `worker-build`.
    - Its first step builds the deploy devshell (`nix develop --command true`) before any step has
      the token in its environment, as the release `sign` job builds its devshell before the key
      exists.
    - It downloads the artifact into `server/cloudflare/build/` and runs `wrangler deploy` with a
      CI config that has **no `[build]` section and no `routes`**. Without `[build]` the uploaded
      bundle is deployed as built; check before adding the job that wrangler then runs nothing
      from the repository.
    - Without `routes`, wrangler leaves the custom domain the owner attached by hand (step 6)
      alone. With routes, a non-interactive wrangler sets `override_existing_dns_record = true` and
      would silently take over an existing DNS record on that host; publishing a custom domain
      would also need zone-level Workers Routes and DNS rights.
- The environment's secrets are `CLOUDFLARE_API_TOKEN` and `CLOUDFLARE_ACCOUNT_ID`. The token is a
  scoped API token with Account → Workers Scripts: Edit on this account only, no zone, DNS or R2
  rights, and an expiry. `OPAQUE_SERVER_SETUP` is never a GitHub secret; it is set once by the
  owner (step 3) and kept by every deploy.
- `permissions` at the workflow level are `{}`; each job asks only for what it needs.
- The owner's approval of the `deploy` job is the control against a malicious commit or tag: the
  job split keeps the token away from build code, not from what gets deployed.

## AWS fallback

Documented, not built (ADR 0029 §5, protocol §18): an axum binary over SQLite on ECS or EC2,
implementing the same `gateway::Host` and `sql::SqlBackend` traits with `rusqlite` (the native
SQLite storage the contract tests use). It must pass the same §19.3 suite before it replaces
Cloudflare; it never runs next to it.
