# 0033. Generic default tags and categories for new installs, written when the database is created

- Status: accepted (built for 0.10.0)
- Recorded from: the owner's approved list of default tags and categories (this change)

## Context

Until now a new install started with the owner's personal tag list: migration v1 seeds 40 tags
(`SEED_TAGS` in `crates/store/src/db.rs`, among them "Cats", "Date" and "Loss"), migration v2 sets
their categories by id range and migration v5 marks transfers by category and name. Someone else
installing the app had to delete most of it first.

The app is in daily use, and AGENTS.md forbids editing or reordering an applied migration and
changing the data of an existing database. The owner's phone and every backup must keep their
tags exactly. The synthetic fixtures (`tests/fixtures/`), the analytics goldens and many tests are
built on the legacy seed, and the fixtures must stay byte-reproducible (ADR 0007).

Sync (ADR 0029) cares too: when a phone joins an account, its tags are replaced by the account's
without asking only if they are an untouched starter set (`tags_are_seed`, §14.3); any other
tag counts as data, and the join then asks for confirmation and writes a backup first.

## Decision

- **The defaults** (`crates/store/src/starter.rs`): 30 tags in 8 categories, in this order: Food,
  Transport, Housing & Bills, Shopping, Health, Fun, Other, Transfers. The four Transfers tags
  (Savings, Investments, Card Payment, Loan Payment) are transfers, so they are not counted as
  spending. Ids go up in tens per category (Food 0–3, Transport 10–13, Housing & Bills 20–24,
  Shopping 30–33, Health 40–42, Fun 50–52, Other 60–62, Transfers 70–73), like the legacy seed, so
  each category has room for more. Each category has one color from the tag editor's palette:
  Food `#FF9500`, Transport `#2B6FF0`, Housing & Bills `#30B0C7`, Shopping `#AF52DE`, Health
  `#FF3B30`, Fun `#FF2D55`, Other `#8E8E93`, Transfers `#5856D6`. There are 30 tags, exactly
  the owner's approved table.
- **Only a brand-new database gets them, at creation.** `db::open` checks, in one `BEGIN
  IMMEDIATE` transaction, that the file has `user_version` 0 and no table. If so, it runs every
  migration's SQL without the legacy seed, inserts the defaults and the category order, and sets
  `user_version` to 8, all in that one transaction. Any other database goes through `migrate`, step
  by step as before, which never touches tags. The legacy seed is never written and then replaced,
  so a new database never holds it, even for a moment.
- **No schema bump, no new migration.** A v9 migration would run on every existing database too.
  It would have to work out "is this an untouched legacy seed?" on the owner's phone and on every
  restored backup, and a wrong answer would change real data. The rule "only at creation" changes
  nothing that already exists, because no existing database is ever brand-new. It needs no new
  `user_version`, so backups and older fixtures restore exactly as before, and an older app can
  still open a database made by the new one.
- **The category order is a setting.** The app shows categories in the order of the
  `akon-money.categories` setting, and when the key is missing it uses the legacy list
  (`PreferenceDefaults.categories`), which would put the new categories last, in alphabetical
  order. So the creation transaction also writes `akon-money.categories` =
  `["Food","Transport","Housing & Bills","Shopping","Health","Fun","Other","Transfers"]`, the same
  compact JSON the app writes (ADR 0003). Existing installs keep a missing key and the legacy
  list.
- **Sync.** `tags_are_seed` accepts both untouched sets: the defaults (same ids, names, colors,
  categories and transfer flags) or the legacy seed as the migrations leave it (built by running
  them on an empty in-memory database, so the rule cannot drift from the migrations). Both checks
  now include the category and the transfer flag, so moving a seed tag to another category also
  counts as data. `holds_data` does not count `akon-money.categories` while its value is still
  the default order. The capture triggers record nothing until a `sync_account` row exists, so
  creating the defaults produces no op. A join clears every synced setting and takes the
  account's tags and order; a sign-up registers the 30 tags and the order like any other rows.
- **A legacy path for fixtures and tests.** `db::open_with(path, now, StarterTags::LegacySeed)`
  creates a new database with the legacy seed and no category order, as before. The fixture
  generator uses it, so the committed fixtures and goldens stay byte for byte the same. The tests
  written against the legacy seed use it too (and `Store::open_with_legacy_seed` in the FFI
  crate's own tests). `db::migrate` on an empty connection still writes the legacy seed.
- **Icons** (`:ui:core` `TagVisuals`): Transport uses the car, Housing & Bills the house, Fun the
  celebration icon and Transfers `sync_alt`. Other keeps the plain label, as before.
- **Name keywords match whole words**, ignoring case. A tag name is split at every character
  that is not a letter or a digit and at every CamelCase boundary ("GrabCar" is "grab" and "car",
  "ATMTaxi" is "ATM" and "taxi"). A keyword ("car", "gas", "coffee", "taxi" and the rest) counts
  when a whole word equals it or its simple plural: the keyword plus "s" ("Cars", "Taxis",
  "Cafes"), or plus "es" after an ending of s, x, z, ch or sh ("Gases"), so "Cares" is not a car. Before, a keyword counted anywhere inside the name, so
  "Card Payment", "Personal Care", "Healthcare", "Skincare", "Cardio" and "Scarf" all showed a car.
- **A transfers-only category named "Transfers"** shows its name once. Before, the header added the
  "· transfers" suffix to it ("Transfers · transfers"). Other transfers-only categories keep the
  suffix ("Banking · transfers").

## Consequences

- A new install starts with generic tags. The owner's phone, every existing database and every
  restored backup keep their tags and settings exactly (`every_older_or_current_database_keeps_its_tags_and_settings_byte_for_byte`
  in `crates/store/tests/starter_tags.rs`).
- A crash during the first open leaves a file with `user_version` 0 and no table, and the next
  open creates it again. A half-created database with the legacy seed cannot happen.
- A restore onto a new install replaces the defaults like any other data: the page copy brings
  the backup's tags and its own `akon-money.categories` (or none, and then the legacy order).
- Changing the defaults later is a code change for new installs only. Every existing set stays
  as it is. A new set must also be accepted by `tags_are_seed`, or the phones that already have it
  would count it as data at a join.
- Tests that need the legacy seed must ask for it. `db::open` on a fresh path now gives the defaults.
- Whole-word matching also fixes wrong icons on existing custom tags. A tag with no chosen icon
  whose name only contains a keyword inside a longer word now shows its category's icon instead of
  the car or the cup: for example "Credit Card", "Gift Card", "Pet Care", "Healthcare", "Cardio",
  "Scarf" or "Vegas Trip". Plurals and CamelCase compounds keep their icon ("Cars", "Taxis",
  "GrabCar", "GrabFood", "MorningCoffee"). Every legacy seed tag keeps its icon
  (`TagVisualsTest`); only "Transport" and "Gas" use a name icon there, and both are whole words.
  A tag with a chosen icon is not affected.
- Known limit: a compound written as one lowercase word, with no boundary to split at, does not
  match and falls back to its category's icon, for example "Carwash", "Coffeeshop",
  "Transportation" or "Gasoline" (before, these showed the car or the cup). Choosing an icon for
  the tag fixes it.
- The checks that decide a database is brand-new are pinned by tests. A file with tables at
  `user_version` 0 (an old file, or someone else's) is never treated as new and gets no
  defaults, and neither is a file with a version but no tables.
