# Engineering guidelines (project- and stack-agnostic)

Written 2026-11-11; revised 2026-12-22 to be stack-neutral and to add security, privacy, performance,
isolation, concurrency, time, code review, release and ML guidance. For new sessions (any LLM or
human) working in **any** repository for this programmer, in any language or platform: services,
command-line tools, libraries, web, mobile, embedded, systems code or machine learning.

Sources, tagged where a rule came from:

- **[P] the programmer's "Architecture and design principles"** (layers, hard rules, DDIA principles,
  client/server contract, lifecycle, testing, documentation, working rules);
- **[C] practice distilled from a small codebase whose design the programmer endorses** (a compiler
  with a command-line tool, a static web page and a website client);
- **[R] practice distilled from a large multi-tenant service monorepo** (isolation, caching, delivery,
  migrations, scheduling, time handling);
- **[A] rules added during the 2026-12 review** (general industry practice the programmer approved).

Nothing here depends on a specific project, language or domain. What each concept is called in
common ecosystems is in Appendix A. Where sources disagreed, the resolution is stated in place and
listed in Appendix B. Rules marked **(hard rule)** are non-negotiable; the rest is strong guidance.

How to use this file:

1. Read the target repository's own instruction files first (`AGENTS.md`, `CLAUDE.md`,
   `CONTRIBUTING.md`, README). **Repository rules win over this file**, including over hard rules
   here (a repository may be stricter or have a recorded reason to differ).
2. Read section 0. Apply sections 1–5 and 7 always; sections marked **Applies when** only when the
   project has that part (a server, a UI, a third-party website, a machine learning model).
3. Run the checklist in section 17 before saying a task is done.

**Scripts, notebooks and prototypes.** Throwaway scripts, exploratory notebooks and prototypes may
inline values, skip text catalogs and skip boot-time config validation. Once the code is shared,
scheduled, imported by product code or kept longer than the experiment, it follows every rule. The
security hard rules (4.6) always apply.

---

## 0. Core rules on one screen

A summary only. If this section and a later section disagree, the later section wins.

- **Act, then report faithfully:** what was done, verified, not verified and left behind (1).
- **Layers:** entry → service → pure domain rules → adapters; dependencies point inward (2, 3).
- **Hard rules (4):** no explanatory comments (public API doc comments allowed); no magic values or
  raw literal comparisons; config validated at boot; everything persisted is versioned; risky work
  behind flags; deny by default, no injection, no secrets in output, synthetic data only.
- **Style (5):** no single-letter names (generics, math notation and official language style
  excepted); no conditional expression nested inside another; match the surrounding code.
- **Reliability (7.1):** validate every boundary; timeouts everywhere; retry only idempotent work;
  save intent in the same transaction, deliver after commit.
- **Scalability (7.2):** bound every query and queue; caches are correct on a miss; one scheduler
  for the whole cluster; backpressure and per-tenant limits.
- **Maintainability and truth (7.3, 7.4):** structured logs with redaction; dead code deleted; one
  source of truth per fact, everything else derived.
- **Performance (7.5):** measure first; budgets; stream large data.
- **Isolation, concurrency, time (7.6–7.8):** tenant isolation enforced in one place; no
  fire-and-forget; resources close automatically; instants in UTC, calendar dates without a zone.
- **Server is authoritative (8);** UI follows platform conventions and WCAG 2.2 AA (10).
- **Docs and tests ship with the code (11, 12);** bug fixes start with a failing test.
- **Review, release, ML (14–16):** self-review first; every deploy has a rollback; models are
  versioned with their data and gated by evaluation.

---

## 1. Working with the programmer

- **Act when you have enough information.** Ask only when a decision is genuinely theirs (scope, risk,
  cost, product behavior) and cannot be read from the code or a sensible default. Batch questions;
  put the recommended option first.
- **Discuss before building** when the programmer writes "discuss", or when a request hits a blocking
  technical constraint: state the constraint plainly, give the options with their costs, recommend
  one, and stop.
- **Say what you will do** in one or two sentences before starting; give a one-line update when a
  major phase starts or the plan changes.
- **Report faithfully:** what was done, what was verified and how, what was not, and what was left
  behind (files, remote state, created resources). Never claim a test passed that was not run. Mark
  unverified claims "UNVERIFIED".
- **Earlier answers are binding.** If the programmer answers "what I said earlier", find their earlier
  statement and apply exactly that; do not ask again.
- **Approval for a destructive action covers only the named target** ("test on resource X"). Never
  extend it to other targets or to a later context.
- **Never print secrets** (credentials, tokens, password hashes, session files, network logs). Pass
  them through environment variables without echoing; keep them out of output, commits, docs and
  fixtures.
- **Commit only when asked**, one commit per logical change; do not push unless asked. No
  `Co-Authored-By` or other attribution lines unless the repository asks for them.
- **Check the actual source or docs** of a library, vendor or third-party site before relying on a
  behavior, and record it as a confirmed fact (section 11) [P].

---

## 2. Core idea [P]

The application is a set of plain business rules surrounded by thin layers that talk to the outside
world (network, database, queues, third-party APIs, the screen, the terminal, the file system,
hardware, model runtimes). Keep the rules independent of frameworks and I/O, keep the boundaries thin
and explicit, and let data flow one way:

    request/event -> entry (handler/controller/command/listener/job/screen) -> service
                  -> domain rules (pure) -> adapters (storage, APIs, mail, queue, files, devices)

- Entry points receive input and validate it.
- Services orchestrate a use case and own transactions.
- Domain rules decide.
- Adapters talk to the outside world.

---

## 3. Layers [P + C]

Each module, class or file has one job. Keep these layers apart.

| Layer | Job | May depend on | Must not |
|---|---|---|---|
| Entry (request handlers, controllers, command-line commands, queue listeners, scheduled jobs, webhooks, screens) | Parse and validate input, call one service operation, shape the response or output and exit code | Services, data transfer types, validation, text catalog | Contain business rules, query storage or call vendors directly |
| Services / use cases | Run one use case end to end: load data, call rules, persist, emit events, own the transaction, order the checks (3.2) | Domain rules, repositories, gateways | Know about the transport, request objects, arguments, terminals or views |
| Domain rules | Pure logic: pricing, eligibility, state transitions, ownership, schedules, calculations | Other domain rules, value objects, settings | Do I/O, read the clock or environment, import framework code |
| Adapters (repositories, gateways, clients, drivers) | Talk to storage, payment providers, email, external APIs, websites and devices. Translate to and from plain domain objects | Storage drivers, SDKs, network clients | Make business decisions |
| Protocol helpers (inside an adapter) | Pure functions that build requests (headers, cookies, bodies, frames) and parse responses of one external system | Keys/constants | Do I/O |
| Config | Typed, validated settings loaded once at boot | Environment, config files, secret manager | Be read ad hoc deep in the code |
| Text / localization | Every user-facing string, email copy, error message and log message | Nothing | Be inlined in logic |
| Frontend / client | Presentation and interaction | The API contract | Be the authority on prices, permissions or state |

Rules of thumb:

- **Thin entry points.** A handler or command is about 5 to 15 lines: validate, call a service,
  return a response object or print and return an exit code [P]. (Conflict C-8: in [C] the command
  entry also ordered the checks of a use case; that belongs in a service.)
- **Pure domain rules.** Pass `now`, IDs, random seeds and settings in as arguments [P].
- **Adapters hide vendors.** Code depends on `PaymentGateway` / `SiteClient`, not on the vendor SDK or
  the site's HTML. Swapping a vendor touches one adapter [P]. A client takes its transport as a
  parameter so tests and other runtimes can swap it [C].
- **One wiring place.** A composition root (or the framework's dependency-injection container) builds
  the object graph and passes it down; nothing else constructs infrastructure [P]. For a command-line
  tool, the entry builds a `context` (output sinks, settings, prompts or none without a terminal,
  transport, clock) and passes it to the main function; tests call the same function with fakes,
  never with module-level mocks [C].
- **Portable logic.** Keep runtime-specific imports (crypto, file system, platform APIs) out of pure
  modules so they can run on another runtime later [C].
- **Small pure functions, immutable lookup tables** and dispatch maps instead of long `if` chains
  [C, P 7.3 evolvability].
- **Typed boundaries:** read-only or immutable types for data that crosses modules; parse untrusted
  input once at the boundary with a schema or a type-checking parser [C, P 7.1].

### 3.1 Read-only versus writable resources [C]

When users may read resources owned by others but write only their own, enforce "never write
others'" in the **domain rule and service** (local ownership rule **and** a check against the system
of record, e.g. the user's own list), and on the **server** when there is one; a client check is
only a convenience (section 8). One plain refusal message says the resource is read-only.

### 3.2 Order of checks in a use case [C]

Cheap and local first, remote last, destructive only after every check passed:

1. input validation (usage errors);
2. permission/ownership rules decidable locally;
3. input file/payload validation, **before any outbound request**;
4. remote preconditions (the target exists and belongs to the user);
5. optional safety step (backup) — **only if the user asked**;
6. the destructive operation;
7. read back and compare; a mismatch is a **warning**, not a failure.

### 3.3 Denying access [C]

When a resource cannot be read (missing, private, forbidden), return **one** message that does not
reveal which case it is ("isn't yours and isn't shared, or doesn't exist"). Do not auto-retry a denial
(retries are for transient failures, section 7.1).

### 3.4 Boundaries and dependencies [A, R]

- **Dependency direction points inward:** domain rules never import services, adapters or entry
  code; services never import entry code. Enforce it with a tool (module boundary rules, package
  visibility, an architecture test), not only in review.
- **One owner per data set.** Each table, collection, file or topic has one owning module or
  service; others read and write it through the owner's interface, never by reaching into its
  storage. Shared reads that bypass the owner are documented and read-only.
- **New dependencies are justified.** Search for an existing implementation, utility or dependency
  first. A new third-party dependency needs a reason (what it replaces, its maintenance and license
  status, its size) recorded in the change description.
- **Named error types, one per failure family** [C]: error classes, error enum variants, sealed
  result types or error codes, whichever the language uses. The entry maps each to a message (from
  the error catalog) and an exit or status code. Unexpected errors propagate; they are never
  swallowed.

---

## 4. Hard rules

### 4.1 No explanatory comments in code (hard rule) [P, C, A]

Code explains *what* it does through names, small functions and small types. The *why* (business
reasons, constraints, rejected alternatives, third-party quirks) goes in the docs folder (one file
per topic) or an ADR. Comments rot; docs get reviewed.

Allowed:

- **Doc comments on public APIs** (the language's documentation comment format): what the item
  does, what each parameter means, errors raised, safety requirements and short examples. In a
  repository that generates its documentation from doc comments, those comments **are** the docs
  and follow the docs rules (section 11). Doc comments do not restate types the signature already
  states.
- **Comments the language or tools require:** safety justifications on unsafe blocks, compiler
  pragmas, type annotations where the language has no type syntax, lint-disable directives whose
  reason is in the docs, license and generated-file headers.

Not allowed: narration of what the next line does, change history, ticket references, divider
banners, commented-out code, TODOs without a linked ticket. (Conflict C-1: [C] allowed no comments
at all. A repository whose linter bans all comments keeps banning them.)

### 4.2 No magic values (hard rule) [P, C, A]

Every number, duration, limit, status, role, route name, queue name, cache key and string lives in
exactly one named place:

| Kind | Where |
|---|---|
| Values an operator may tune per environment (limits, timeouts, rates, feature flags) | Typed config, sourced from the environment or config files, with defaults |
| Fixed internal constants (page sizes, retry counts, cache lifetimes, status codes, file modes, schema versions) | A `constants` module per area |
| Statuses, roles, types | Enums or closed sets of named constants |
| User-facing text and emails | Localization files, or a per-area `text` module where the project has no localization |
| Error codes and messages returned by an API | An error catalog (error code enum + messages) |
| Log messages and event names | A log/event catalog module (`events`) |
| Cache keys, queue names, channel names, protocol strings, element IDs, command-line flags, environment variable names, URL builders, regular expressions | One `keys` module per area |
| File system locations | A `paths` module |

- **Never compare, match or switch on a raw literal** of a domain value: write
  `status == OrderStatus.ACTIVE`, not `status == "active"`. Parse external strings into the enum once
  at the boundary (3); an unknown value is a validation error there, not a fallthrough deep inside.
- Plain `0`, `1`, `null`/`nil`/`None`, `true`/`false` and the empty string are fine where obvious [P].
  (Conflict C-2: [C] also allowed `-1`; follow the repository's linter, otherwise name it, e.g.
  `NOT_FOUND = -1`.)
- Parameterized messages are functions in the catalog: `cannotRead(id) -> "Cannot open {id}: …"`.
- Enforce placement with a lint rule where possible ("no literal strings outside these modules") [C].
- Scripts, notebooks and prototypes are exempt until they are promoted (see "How to use").

### 4.3 Config is validated at boot (hard rule) [P, R]

- Read environment variables and config files in **one** place, validate them against a schema, and
  fail fast on startup if anything is missing or invalid.
- The rest of the app reads a typed, immutable settings object, never the raw environment.
- Derived settings ("percent to ratio", "feature A forces feature B") resolve there once.
- A cap or interval of 0 conventionally means "off" or "no limit"; document it.
- For a command-line tool, "boot" is the entry: it validates the environment and puts the typed
  settings into the context. (Conflict C-3: [C] passed the raw environment in the context and parsed
  it inside a feature module; parse it at the entry instead.) Optional credentials (needed only by
  some commands) are validated at boot when present and reported when a command needs them and they
  are absent.
- **Decide where a setting lives before reading it** [R]:

  | The setting | Lives in | Read |
  |---|---|---|
  | Changes what one tenant's, customer's or user's people see or can do | That tenant's or user's stored settings or flags | At the point of use, through one settings service |
  | A tenant's database, identity, bucket, credential or other secret | The tenant's entry in a secret manager or tenant config | At the point of use, through one settings service |
  | The same for every tenant by design (a service URL, the region) | Deployment config | At boot, into the typed settings object |

- A missing required setting fails and names the setting, **never its value**. A required
  per-tenant setting never silently falls back to a deployment default. Never capture a per-tenant
  value at process start or in a long-lived object.

### 4.4 Everything that persists is versioned (hard rule) [P, R]

- **Database schema:** changes only through migrations. Never edit an applied migration. Use
  expand-and-contract for breaking changes (add the new field, backfill, switch reads, drop the old).
- **Migrations are safe to run** [R]: each takes a lock so only one runner applies it, backs up what
  it changes (or documents why a backup is not needed), records its completion in the same
  transaction as its writes where the storage allows, and can be re-run without harm.
- **API and messages:** additive changes are fine. Breaking changes get a new version or a new field,
  with a deprecation window. During a rolling deploy old and new versions run side by side, so
  messages, events and callbacks follow the same expand-and-contract steps as the schema [A].
- **Stored documents, settings blobs, cached payloads, local state files:** carry a version number
  (`{ "schemaVersion": 1, ... }`). Readers **accept old versions or migrate them on read**. Unknown
  newer versions or malformed files are a clear error with the fix ("sign in again"). (Conflict C-4:
  [C] rejected any version other than the current one.)
- **Running work pins its version** [R]: a long-running process (workflow, job, training run) uses the
  published snapshot of the definition it started with; publishing a new version affects only new
  runs.
- **Defaults** persisted per user or tenant: changing a default needs a migration or backfill, or old
  records keep the old value forever. Turning existing default-on behavior into a flag that defaults
  off ships with a migration that turns it on for everyone who relies on it.

### 4.5 Feature flags (hard rule for risky or unfinished behavior) [P, C]

- Optional, risky or unfinished behavior sits behind a named flag, **off by default** where the
  programmer says so [C].
- Flags that should be switchable without a deploy live in typed config or stored settings (4.2/4.3)
  [P]. Build-time constants are acceptable only where there is no runtime config (e.g. a static page
  with no backend, firmware); say so in the docs. (Conflict C-5.)
- Each flag has an **owner and a removal date** [P], recorded where the flag is documented.
- Unfinished features the programmer wants visible are shown **disabled with a hint** ("Coming soon";
  "for now use …") — never as client-only behavior that pretends to work (section 8) [P, C].

### 4.6 Security (hard rules) [A, R]

- **Deny by default.** Every entry point declares its authentication and authorization policy. An
  entry point without a declared policy is a defect; check it with a lint rule or a test that lists
  every entry point. Public access is an explicit, reviewed choice.
- **No injection.** Queries, shell commands, file paths, templates, markup and regular expressions
  that include input use the parameter, escaping or builder API of their library. Never concatenate
  untrusted input into them. For document databases, reject input shaped like query operators. Bound
  or reject user-supplied regular expressions. Normalize paths and keep them inside their root.
- **Secrets stay secret.** Secrets live only in environment variables or a secret manager, never in
  the repository, output, logs, error messages, fixtures, issues or CI artifacts (also 1, 9.1).
- **Synthetic data only.** No real customer or personal data in the repository, tests, fixtures,
  logs, screenshots, issues, pull requests or CI output. Generate synthetic data instead.

---

## 5. Code style [C, A]

### 5.1 Names

- **No single-letter names**, including loop counters (`index`, `position`, `entry`), lambda and
  callback parameters, exception bindings and destructured names.
- Exceptions:
  - `_` for ignored values;
  - generic type parameters (`T`, `K`, `V`, `E`);
  - math and ML notation in code that implements a formula, matching the formula's symbols
    (`x`, `y`, `W`, `X_train`); name the formula's source in the docs;
  - short names the language's **official style guide** asks for (for example, one-letter method
    receivers in Go).

### 5.2 No nested conditional expressions

- **A conditional expression never contains another conditional expression.** This covers chained
  ternaries (`a ? b : c ? d : e`), nested inline conditionals (`a if p else (b if q else c)`) and
  `if`/`else` expressions nested inside each other in expression-based languages.
- Allowed: one flat conditional expression; a flat, exhaustive `match`/`when`/`switch` expression
  whose arms are simple values or calls.
- Replace nesting with an early return, plain `if`/`else` statements, a lookup table or a named
  function:

      # Not allowed
      label = isAdmin ? "Admin" : isOwner ? "Owner" : "Viewer"

      # Allowed
      label = roleLabel(role)        # roleLabel uses a lookup table keyed by a Role enum

### 5.3 Consistency

- **Match the surrounding code:** naming, idioms, file layout. Read neighbors before writing.
- **One language variant** consistently (American English unless told otherwise) in code, UI copy and
  docs [P, C].
- **A formatter and a linter run automatically** with zero warnings; never hand-format against them.

### 5.4 Simplicity [P]

The smallest design that works; no speculative abstraction; no interface with one implementation
"for later" except at true vendor boundaries (an injected transport counts as a vendor boundary). One
module, one job; small functions with intention-revealing names.

---

## 6. Request, job and lifecycle model [P]

**Applies when:** the project serves requests or runs background work.

- **Request lifecycle:** middleware (authentication, tenant, rate limit, request ID) -> validation ->
  handler -> service -> response object.
- **Jobs and events:** a service emits domain events (`OrderPlaced`); listeners and jobs handle side
  effects (email, analytics, webhooks). Features communicate through events or services, not by
  reaching into each other's storage (3.4).
- **Every background job is idempotent, has a timeout, a retry policy and a dead-letter or
  failed-jobs path.**

---

## 7. DDIA principles, applied [P]

Based on *Designing Data-Intensive Applications* (Kleppmann): reliability, scalability,
maintainability, and one source of truth. Sections 7.5–7.8 extend them with performance, isolation,
concurrency and time.

### 7.1 Reliability: fail safe and recover

- **Validate at every boundary** (request, webhook, queue message, external response, scraped HTML,
  file input, sensor reading, model output). Trust nothing from the client or a third party.
- **Timeouts on every outbound call.** No call waits forever. (Gap in [C]: its website client had no
  timeouts; add them through config.)
- **Retries with exponential backoff, jitter and a cap**, only for safe or idempotent operations
  (reads, lists, downloads). Never hot-loop. Never auto-retry a non-idempotent write to a third party
  (e.g. replacing or creating a resource) unless it takes an idempotency key; never retry a denial or
  a bot-protection challenge.
- **Idempotency:** retryable writes take an idempotency key, or check-then-act inside a transaction or
  unique constraint. Running a job twice must be safe.
- **Transactions around multi-step writes.** When a state change must also send a message, call a
  service or notify someone, **save the intent in the same transaction** as the state change (the
  outbox pattern) and deliver it **after the commit** with retries; never send first and hope the
  commit succeeds [R].
- **Graceful degradation:** if a non-critical dependency is down, serve the core feature and log it.
- **Every side effect has an undo path** or compensating action (refund, release lock, revert flag,
  restore from backup). Feature flags can be turned off without a deploy (4.5).
- **Clean shutdown:** finish in-flight requests and jobs, release locks; a command-line tool restores
  the terminal on cancel.
- **No fire-and-forget** (7.7).

### 7.2 Scalability: bounded work

- **Bound every query:** pagination on every list endpoint, a hard max page size, no unbounded reads
  of a whole table or collection.
- **No N+1 queries:** load related data in one query and watch query counts in development.
- **Index for your access patterns**; review slow-query logs.
- **Move slow work off the request path** (emails, exports, image processing, third-party webhooks,
  model inference that can wait) to a queue.
- **Cache derived or read-heavy data** with explicit keys, lifetimes and invalidation on write. Never
  cache the only copy of anything. **A cache must give correct results when it misses or is empty**:
  every cache hit is an optimization, never the only path to the right answer [R].
- **Stateless app servers:** sessions and state go in a database or shared store, so you can run N
  instances. For credentials of a **third-party** system, prefer storing nothing server-side at all
  (section 9.3).
- **Rate limit and throttle** public endpoints and expensive operations; scale limits by plan or
  tenant, not guesswork. Also throttle your own calls to third parties.
- **One scheduler for the cluster** [R]: periodic work (scheduled jobs, polling, reconciliation) runs
  from a shared scheduler or under a distributed lock, at fixed intervals, so only one instance runs
  it. Never start an in-process timer on every instance.
- **Backpressure** [A]: queues, buffers and worker pools have a maximum size; when full, reject or
  slow the producer with a clear error instead of growing memory without limit.
- **Load shedding and per-tenant limits** [A, R]: under overload, drop or defer low-priority work
  first. Concurrency and queue capacity are limited per tenant so one tenant cannot slow the others.
- **Partition for growth** [A]: choose partition and shard keys that spread load evenly; watch for hot
  keys.
- **Data growth** [A]: every growing data set has a retention rule: archive it, expire it with a
  lifetime, or document why it is kept forever.

### 7.3 Maintainability (the main focus)

**Operability**
- Structured logs with a request/correlation ID, user or tenant ID and an event name from the log
  catalog.
- Log decisions with their inputs ("order 812 priced: subtotal=40.00 discount=0.10 tax=3.24"), so one
  line explains a result after the fact — **with secrets redacted**: never log passwords, password
  hashes, tokens, cookies, auth headers or raw request bodies that may contain them. (Conflict C-6:
  [C] said "never log bodies or headers"; both hold: log the decision inputs, redact the secrets.)
- Throttle or dedupe noisy errors, and send them to an error tracker.
- Health and readiness checks, plus metrics for latency, error rate, queue depth, job failures.
- Admin or command-line operations for safe operational actions (re-run a job, resync a record),
  behind permissions. Debug tools are off in production by default.

**Simplicity** — see section 5. Prefer **reconciliation** for state that mirrors something external:
a scheduled job compares desired with actual state and fixes the difference (subscription status vs
the payment provider, files vs database rows). This self-heals after missed webhooks and partial
failures.

**Evolvability**
- New variants (plans, roles, discount types, channels, commands) are added through data, config,
  enums and strategy/dispatch maps, not new `if` chains.
- Domain rules take settings objects, so new knobs don't change call sites.
- Reuse small value objects (`Money`, `DateRange`, `Percentage`, `Cadence`) across features.

**Upkeep** [A]
- **Delete dead code**; never comment it out. Version control keeps the history.
- **Deprecate in steps:** announce, warn at runtime or build time, then remove on a set date.
- **Upgrade dependencies on a regular schedule**, not only when something breaks.
- **TODOs only with a linked ticket**; a TODO without one is either done now or deleted.

### 7.4 One source of truth

- The database (or the system of record for that data) is the record. Don't keep a second copy that
  can drift; derive it, or read it when needed.
- Denormalized copies and caches are derived; each has one documented way to rebuild it.
- External systems are the source of truth for their own data (the payment provider for payment
  status, a website for the resources it hosts). Mirror it with webhooks plus reconciliation, or read
  it back after writing (3.2 step 7) — never by guessing.
- Each data set has one owner (3.4).

### 7.5 Performance [A]

- **Measure before optimizing.** Profile, find the hot path, fix it, measure again. No optimization
  without a measurement that shows the need.
- **Budgets:** set targets for what matters to the product (p95/p99 latency, memory, startup time,
  download or bundle size, frame time, inference time) and check them in CI or monitoring.
- **Stream large data** (files, exports, query results, datasets) instead of loading it all into
  memory.
- **No quadratic work on unbounded input.** Know the complexity of loops over data whose size you do
  not control.
- **Benchmarks for hot paths** run in CI and fail on a regression beyond a set threshold.

### 7.6 Isolation and multi-tenancy [R]

**Applies when:** one deployment serves several tenants, customers or organizations.

- **Isolate data per tenant** (separate database, schema, or a tenant key enforced in one shared
  adapter, never re-added by hand in each query).
- **Every tenant-scoped thing carries the tenant:** cache keys, queue messages, log lines, file paths,
  metrics labels and calls to other services. Propagate the tenant explicitly across service hops;
  a service identity alone does not identify a tenant.
- **Per-tenant limits** on concurrency, queue capacity and rate (7.2), so one tenant cannot starve
  the others.
- **Per-tenant settings** are read at the point of use (4.3).

### 7.7 Concurrency and resources [A, R]

- **No fire-and-forget.** Every promise, future, task, thread or goroutine is awaited, joined or
  handed to a supervised runner (task group, executor with an error handler, queue) that logs and
  reports its failure. Best-effort work (telemetry) uses the same runner. Never discard a failure
  silently.
- **No unprotected shared mutable state.** Prefer immutable data and message passing; where locks are
  needed, document the lock order and hold locks for the shortest time.
- **Bound concurrency** with pools or semaphores sized from config.
- **Resources close automatically** with the language's scoped-cleanup construct, on every path
  including errors.

### 7.8 Time [A, R]

- **Three kinds of time, stored differently:**

  | Kind | Example | Store as |
  |---|---|---|
  | Instant | When an order was placed | UTC timestamp |
  | Calendar date | Birthday, due date | Date without a zone; never midnight UTC |
  | Wall-clock time | "Office opens at 09:00" | Local time plus the zone ID |

- **One clock source**, passed in (`now` as an argument, a clock in the context); domain code never
  reads the system clock (3).
- **Servers never use local-timezone APIs.** Convert to the viewer's zone only at display time.
- **Durations are typed** durations, or carry the unit in the name (`timeoutMs`).

---

## 8. Client/server contract (frontend vs backend mismatches) [P]

**Applies when:** a client (web, mobile, desktop, device) talks to a server.

- **The server is authoritative.** Prices, totals, permissions (including ownership/read-only
  rules), limits, stock and state transitions are computed and enforced on the server. The client may
  preview; the server recomputes and wins.
- **Same rules, one implementation:** if the client must show a computed value, fetch it from the
  server or share the exact rule (a shared package, or computed fields in the API response). Never
  re-implement business rules in the client by hand.
- **Typed contract:** define request/response schemas once in a schema language that generates or
  shares types for every side. Validate on the server.
- **Optimistic UI must reconcile** with the server's response and roll back on error.
- **Audit for mismatches:** for each value the UI shows, know whether it comes from the server or is
  computed locally, and from which inputs. Anything local that drives a decision is a bug waiting.
- **Remove features the server can't back.** Don't ship client-only behavior that pretends to be real.
  A disabled "Coming soon" item does not pretend and is fine (4.5).

---

## 9. Credentials, sessions and third-party websites [C]

**Applies when:** the project stores credentials or sessions, or integrates with a website that has
no API.

### 9.1 Secrets

- Secrets only in environment variables or a secret manager, never in the repository (4.6). A local
  environment file is ignored by version control; an example file lists every key [P].
- Prefer not to store secrets. If a session must persist locally: store the minimum (identifier +
  derived credential, never the plain password); use the platform config folder (`$XDG_CONFIG_HOME`,
  `%APPDATA%`, `~/.config`, the app's private storage on mobile) under an app folder; owner-only file
  permissions; versioned schema (4.4); a `logout` that deletes it.
- Environment credentials win over the stored session and save nothing (scripts and CI); they are read
  through the validated config (4.3).
- Verify a sign-in with a real authenticated request before saving it; save nothing on refusal.
- Hidden password prompts: no echo, cancel keys exit cleanly, terminal restored. No terminal and no
  environment credentials → an error naming the variables to set.
- A derived value the remote system accepts as the password (e.g. an unsalted hash) is
  **password-equivalent**; say so in the docs and protect it like a password.
- In browsers: tab-scoped storage by default; persistent storage only by explicit choice of the
  programmer or user ("Keep me signed in").

### 9.2 Integrating with websites that have no API

- Reproduce the site's own requests (form fields, cookies, error markup) with a plain HTTP client and
  record each finding as a confirmed fact with its source (section 11).
- Record: how authentication is carried (cookies, headers, body), cookie `SameSite`, CORS headers,
  `X-Frame-Options`/CSP, bot protection per path, error markup, length limits, side effects of saving
  (flags reset, settings overwritten).
- When re-submitting a site's form, **resend every field exactly as the page had it** (serialize like a
  browser: skip buttons/files, radio/checkbox only when checked, textarea contents, the selected or
  first option, decoded entities), or settings are silently lost.
- Detect bot-protection challenges explicitly and report them; **never build a bypass**.
- Timeouts and throttling apply (7.1, 7.2); scraped HTML is untrusted input (7.1).

### 9.3 Can a static page talk to such a site directly?

1. Does the site send `Access-Control-Allow-Origin` for your origin with credentials allowed? If not,
   a cross-origin request cannot read responses; `no-cors` only sends blind.
2. Is authentication in cookies? `SameSite=Lax`/`Strict` cookies are not sent on cross-site requests,
   iframes or cross-site top-level POST (Lax rides only top-level GET navigations). A page cannot set
   cookies for another domain.
3. Does the site accept credentials in the body/URL/header instead? If not, a custom request cannot
   carry the sign-in.
4. An iframe of the site is cross-origin: unreadable, unscriptable, and usually signed out.

If 1–3 fail, the request must come from:

- **A server you run** (container, VM, serverless). Costs: hosting and operations; users trust you
  with their credentials; all users share your IP (rate limits, bans; ask the site owner); bot
  protection is often stricter for datacenter IPs — **test the exact write requests from the target
  host before building**. Design: stateless toward the third-party credential (the browser keeps it
  and sends it per request in a header, not a cookie → no CSRF), exact CORS allow-list, HTTPS only,
  redacted logs (7.3), size limits, rate limits, timeouts, server-side ownership checks (8), local
  backups done in the browser so the server stores nothing.
- **Code in the site's origin or with extension privileges** (userscript, extension). No server, no
  password handling, uses the user's session; costs a one-time install. The bridge validates
  the message origin strictly and exposes only fixed operations (never arbitrary URLs). Prototype
  first; cookie rules for extension/userscript requests vary by browser.

Write this analysis into the feature doc ("why the page cannot do it directly") so it is not redone.

---

## 10. UI and UX [C, A]

**Applies when:** the project has a user interface (web, mobile, desktop, terminal UI).

- **Platform conventions win.** On a platform with its own design guidelines (Material Design on
  Android, Apple's Human Interface Guidelines on Apple platforms, Fluent on Windows), follow them.
  Elsewhere, the Apple design philosophy below is the default.
- **Clarity, deference, depth:** content first; controls recede; one obvious primary action per view.
- Put actions where users already look (an existing menu) instead of new pages; **sheets/popovers**
  for short tasks; Escape (or Back) closes, Enter triggers the primary button, focus returns to the
  opener.
- **Plain language**, sentence case, verbs on buttons ("Sign In", "Save to <name>", "New Map…"); an
  ellipsis when an item opens a further step.
- **Accessibility: WCAG 2.2 AA** [A]: text contrast, visible focus, full keyboard use, screen-reader
  roles and labels, reduced motion respected, layout survives 200% text size.
- **Every view has four states** [A]: empty, loading, error and offline (where the app can be
  offline), each with a next step for the user.
- **Undo over confirmation** [A]: reversible actions happen at once and offer undo; confirmation
  dialogs only for irreversible actions, and none the programmer has ruled out.
- **Forms keep the user's input** after an error and show each error next to its field [A].
- Sensible defaults; optional safety features (backups) off by default when the programmer says so.
- Unavailable features: visible but **disabled** with a one-line hint, optionally a "Coming soon"
  badge (4.5, 8).
- Status feedback in an existing unobtrusive status line; warnings do not block.
- Light and dark themes through color tokens, both checked.
- UI state only in the client; server state through one cache layer keyed by API resource and
  invalidated on mutation [P].
- All UI strings in the text/localization catalog; element IDs in `keys`.

---

## 11. Documentation as the design record [P + C]

- `README.md`: what it is, setup, run, test, deploy; a short section per user-facing feature.
- `docs/README.md`: table of contents, one line per topic [P].
- `docs/<area>/<topic>.md` (or `docs/<topic>.md` in small repositories): how a feature actually works —
  the flow, the numbers, the edge cases, the log/event names to look for, the rejected alternatives,
  and "why X is not possible" when a limitation exists.
- `docs/architecture.md`: the module/pipeline map as a table (stage → code → job) [C].
- `docs/adr/NNNN-title.md`: one short ADR per significant decision (context, decision,
  consequences) [P].
- Public API doc comments (4.1) are part of the docs where the repository generates docs from them.
- `AGENTS.md` / `CONTRIBUTING.md` [P]:
  - conventions and working rules (short);
  - **confirmed facts** about third parties and the framework, each with where it was verified. In a
    repository with many such facts, keep them in one table file (e.g. `docs/facts.md`: ID, fact,
    source, consequence) and link it from `AGENTS.md`. (Conflict C-7: [C] kept facts in a docs table,
    [P] in `AGENTS.md`; follow the repository, default to [P] for few facts.) Facts come from primary
    sources (code, live requests, vendor docs), not community lore;
  - **verification checklist:** one concrete check per behavior change (what to do, and the response,
    log line or UI result to expect).
- **Docs, ADRs and checklist entries are updated in the same PR as the code** [P], **in their own
  commits** [C]. (C-9: these combine: same PR, separate commits.)

---

## 12. Testing [P + C]

- **Domain rules:** fast unit tests, many cases, no mocks (they are pure).
- **Services and commands:** tests with fake adapters (in-memory repositories, fake gateways, a fake
  transport that inspects method, path, query, cookies/headers and body and keeps state), temporary
  folders, a fixed clock and fixed random seeds, run through the real entry function.
- **Adapters:** integration tests against real dependencies in containers or the vendor's sandbox.
  For third parties without a sandbox, live tests only on targets the programmer named, always
  backup → change → verify → restore → verify byte equality and unchanged settings; report every
  remote resource created and leave deletion to the programmer.
- **API:** contract tests per endpoint through the real transport, including authentication,
  authorization (4.6) and validation failures.
- **UI:** component tests for logic, and a few end-to-end tests for critical flows; ad-hoc checks can
  drive a headless browser or emulator against a local build, capturing console errors, accessibility
  violations and light/dark screenshots.
- Cover: success, refused credentials, read-only refusal, unreadable resource, invalid input caught
  before any request (assert the fake saw no request), remote error markup, usage errors, stored file
  permissions.
- **A bug fix starts with a failing test that reproduces it** [P]. If the bug cannot be reproduced,
  say so with the scenarios tried and the untested hypotheses, ask for exact steps, and do not ship a
  speculative fix [C].
- Test data is synthetic (4.6).
- Local-only scripts stay out of version control: in a session scratch folder, or under an ignored
  `scripts/local/` [P].

---

## 13. Security and privacy (guidance) [A]

The non-negotiable parts are in 4.6. The rest:

### 13.1 Security

- **Least privilege:** each service, job, token and database user gets only the permissions it needs,
  scoped to its data and operations. Short-lived credentials over long-lived ones.
- **Supply chain:** dependencies pinned through a lockfile; automated vulnerability scanning; CI
  actions and base images pinned to exact versions or digests; review new dependencies (3.4).
- **Output encoding:** encode output for its context (HTML, URL, shell, SQL); validate redirect
  targets against an allow-list (no open redirects).
- **Memory safety:** in memory-unsafe languages, check bounds, run sanitizers and fuzzers in CI, and
  prefer safe standard containers. Keep unsafe blocks minimal, each with its safety justification
  (4.1).
- **Cryptography:** use vetted libraries and their recommended defaults; never invent a scheme.
  Encrypt in transit (TLS) and at rest.
- **Threat-check new entry points:** who can call it, with what input, and what is the worst they can
  do? Record the answer in the feature doc.

### 13.2 Privacy and data

- **Collect the minimum** personal data a feature needs; say in the docs why each field is needed.
- **Every data set has a retention rule** and a deletion path (7.2 data growth).
- **Encrypt personal data** at rest and in transit; restrict who can read it.
- **Synthetic data only** outside production (4.6).

---

## 14. Code review [A]

- **The author reviews their own diff first**, runs the checklist (17), and writes in the change
  description what changed, why, and how it was verified.
- **Small changes with one purpose.** Refactors go in separate commits from behavior changes.
- **Mark each comment as blocking or a nit.** Nits never block a merge.
- **Every comment ends with a fix or a written reason** not to change; none are silently resolved.
- **Review tests as carefully as code:** do they fail without the change, and do they cover the
  failure paths (12)?

---

## 15. Release and deploy [A]

- **CI gates block the merge:** formatter, linter with zero warnings, type check and tests.
- **Every deploy has a rollback plan:** the previous version can be redeployed, and any migration
  in the release is backward compatible with it (4.4 expand-and-contract).
- **Migrations run before the code that needs them;** the contract step (dropping old fields) runs
  only after no running version uses them.
- **Gradual rollout where possible** (canary or percentage), watching error rate and latency; flags
  separate deploying code from releasing behavior (4.5).

---

## 16. Machine learning [A]

**Applies when:** the project trains, fine-tunes, evaluates or serves models.

- **Version data, code, config and model together.** One run ID links the dataset version, code
  commit, configuration and resulting model artifact.
- **Reproducible runs:** fixed random seeds, pinned environment and dependency versions, recorded
  hardware and runtime details.
- **One feature pipeline for training and serving.** The same code computes features in both, so they
  cannot drift (one source of truth, 7.4).
- **Evaluation gate before shipping:** a held-out dataset and a baseline model; a new model ships only
  when its recorded metrics meet the agreed thresholds.
- **Monitor in production:** input drift, prediction drift and quality metrics, with alerts.
- **Model output and prompts are untrusted input** (7.1): validate, constrain and encode them before
  they reach storage, other systems or users.
- **Training data follows privacy rules** (13.2): consent, minimization and synthetic data outside
  production.
- Notebooks follow the script exception ("How to use") until promoted into a pipeline.

---

## 17. Before saying "done"

### Always

- [ ] Repository rules read and followed (they override this file).
- [ ] Formatter, linter (zero warnings), type check, static analysis and tests pass; output checked.
- [ ] Entry points thin; business rules pure; adapters hide vendors; one wiring place; dependencies
      point inward.
- [ ] No explanatory comments (public API doc comments and required comments only); no magic values
      or raw literal comparisons; strings in their catalogs.
- [ ] No single-letter names outside the allowed exceptions; no nested conditional expressions.
- [ ] Config validated at boot; no raw environment reads elsewhere; each setting in its right scope.
- [ ] Persisted data versioned; migrations for schema and default changes.
- [ ] Deny by default; no injection; no secrets printed, committed, logged or written into fixtures;
      only synthetic data.
- [ ] No fire-and-forget; resources close on every path; time stored by its kind.
- [ ] Docs, ADRs, confirmed facts and the verification checklist updated in the same PR, in their own
      commits.
- [ ] Bug fixes start from a failing test (or the report says why no repro exists).
- [ ] Remote state left behind is reported; modified targets restored.
- [ ] Unverified claims marked as such.
- [ ] Commits only if asked; one per logical change; no attribution lines unless the repo asks.

### Applies when

- [ ] **Outbound calls:** timeouts; retries only where idempotent; delivery after commit.
- [ ] **Queries, queues, caches:** bounded; caches correct on a miss; backpressure in place.
- [ ] **Risky behavior:** behind a flag with owner and removal date; off by default where required.
- [ ] **Client and server:** server enforces permissions; the UI only previews.
- [ ] **Multi-tenant:** tenant carried in keys, messages, logs and calls; per-tenant limits.
- [ ] **UI:** platform conventions; WCAG 2.2 AA; empty, loading, error and offline states.
- [ ] **Performance-sensitive paths:** measured, within budget, benchmark added.
- [ ] **Release:** rollback plan; migrations compatible with the previous version.
- [ ] **ML:** run versioned end to end; evaluation gate passed; monitoring in place.

---

## Appendix A. Concepts by ecosystem

Examples only; the rules above do not depend on them. Use what the repository already uses.

| Ecosystem | Entry | Config validated at boot | Schema migrations | Errors | Tests | Doc comments |
|---|---|---|---|---|---|---|
| Java (Spring) | Controllers, picocli commands, listeners | `@ConfigurationProperties` + `@Validated` | Flyway, Liquibase | Exception class per family | JUnit 5, Testcontainers | Javadoc |
| Python | FastAPI/Django views, Click/Typer commands | pydantic-settings | Alembic, Django migrations | Exception class per family | pytest | Docstrings |
| C / C++ | `main`, request handlers | Config struct parsed and checked at startup | Versioned file formats; SQL migration scripts | Error codes, `std::expected`, exceptions | GoogleTest, Catch2, CTest; sanitizers | Doxygen |
| Rust | axum/actix handlers, clap commands | `serde` config struct validated at startup | sqlx, diesel, refinery | Error enums (`thiserror`), `Result` | `cargo test`, `tests/` | rustdoc `///`, `// SAFETY:` |
| Go | `net/http` handlers, cobra commands | Env-config struct validated at startup | golang-migrate, goose | Error values, wrapping, `errors.Is` | `go test` | Doc comments on exported names |
| Web (TypeScript) | Route handlers, server actions, page components | Zod/Valibot schema at boot | Prisma, Knex, migrate-mongo | Error classes or result unions | Vitest/Jest, Playwright | TSDoc |
| PHP (Laravel) | Controllers + Form Requests, Artisan commands | `config/*.php` (call `env()` only there) | Laravel migrations | Exception class per family | PHPUnit/Pest feature tests | PHPDoc |
| Android (Kotlin) | Activities, Fragments, Composables → ViewModel | Typed `BuildConfig` + remote config checked at startup | Room migrations | Sealed result/error classes | JUnit, Robolectric, Espresso/Compose tests | KDoc |
| Machine learning (Python) | Training, evaluation and inference entry points or pipeline steps | Hydra or pydantic config | Data and model versioning (DVC, MLflow registry) | Exception class per family | pytest + evaluation suites | Docstrings |

The same layering applies everywhere: entry (handlers, commands, screens) → services/use cases →
pure domain → adapters, with typed config, migrations, a text catalog and a docs/ADR folder.

---

## Appendix B. Conflicts between sources, and how they were resolved

| # | Topic | [P] says | [C] said | Resolution |
|---|---|---|---|---|
| C-1 | Comments | No explanatory comments; tool annotations, lint directives with documented reason, license headers allowed | No comments at all (lint-enforced) | [P]'s exceptions, plus public API doc comments and language-required comments (4.1); a repository whose linter bans all comments keeps banning them |
| C-2 | Allowed bare values | `0`, `1`, null, true, empty string | `-1`, `0`, `1` | [P]; `-1` gets a name unless the repository's linter allows it |
| C-3 | Environment | Read the environment in one place, schema-validated at boot, typed immutable settings | Raw environment passed in the context, parsed inside a feature module | [P] (hard rule): validate at the entry/boot; pass typed settings in the context |
| C-4 | Persisted versions | Readers accept old versions or migrate on read | Reject any version but the current one | [P] (hard rule): migrate on read; error only on unknown newer or malformed data |
| C-5 | Feature flags | In typed config, switchable without a deploy, owner and removal date | Named constants, off by default | [P]; build-time constants only where no runtime config exists, documented with owner and removal date |
| C-6 | Logging | Log decisions with their inputs | Never log bodies or auth headers | Both: log decision inputs, redact secrets |
| C-7 | Where confirmed facts live | `AGENTS.md` / `CONTRIBUTING.md` | A docs facts table with ID/source/consequence | Follow the repository; [P] for few facts, a linked table when there are many |
| C-8 | Entry thickness | Entry is 5–15 lines, calls one service | Command entry held the ordered checks of each use case | [P]: move use-case orchestration into services |
| C-9 | Docs timing | Same PR as the code | Separate commits | Compatible: same PR, separate commits |
| C-10 | Timeouts and retries | Timeouts on every outbound call; retries with backoff for idempotent ops | No timeouts; no retries | [P]; additionally never auto-retry non-idempotent third-party writes, denials or challenges |
| C-11 | Server state | Sessions in a shared store so servers are stateless | Store no third-party credential on the server | Compatible: the server is stateless either way; third-party credentials are not stored at all |
| C-12 | Unfinished features | Remove features the server can't back | Show them disabled as "Coming soon" | Compatible: disabled items don't pretend to work; anything that pretends is removed |
