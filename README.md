# Akon Money

An expense tracker for Android. Multi-currency with an exact main-currency value per
expense (PHP by default), tags grouped by categories, a calculator keypad for fast entry, History
with filters and grouping, Insights with drill-downs, manual backup/restore and CSV import/export,
and optional end-to-end encrypted sync between your own phones. Without sync, everything stays in
one SQLite database on the phone.

Built with Kotlin + Jetpack Compose (UI adapted from [Mihon](https://github.com/mihonapp/mihon),
Apache-2.0) on a Rust core (rusqlite + UniFFI). Exchange rates come from the ECB via
[frankfurter.dev](https://frankfurter.dev); only the currency pair and date are sent.

## Features

### Home
Tabs: **Home**, **History**, **Insights**, **More**. Home has three pages:
- **Pace**: "Spent so far" this month, the change against the previous month at the same day, a
  projection ("On pace for"), plus **Where it went** (by tag or category, like Breakdown) and
  **Today** lists.
- **Breakdown**: spending by category or tag against your average for the same days of a month
  (last 6 months), and **Biggest this month**.
- **Calendar**: tap a day to see its expenses, long-press a day to add one. Drag the grid sideways:
  it follows the finger and springs to the next or previous month.

### Add and edit expenses
- **The Add button** (since 0.10.0): one round receipt button sits in the middle of the tab bar,
  raised above it in a notch, on **Home** and **History** only (Insights and More have none, and
  the notch closes; the four tabs never move). It opens **Add**: **Scan** or **Add expense**. By
  default that is a bottom sheet with a hint under each choice; **Settings → General → Add button
  opens → Speed dial** shows two labeled buttons above it instead (the button turns into ✕; tap
  outside or Back to close). The choice is kept per phone and never syncs.
- The Add sheet has a calculator keypad. Amounts accept arithmetic (`120+35*2`, parentheses),
  evaluated exactly in the Rust core.
- Pick a date (Today, Yesterday, Pick…), tags (**Tags · most used** or **All tags**), a note, and a currency.
- While you type a note, the tags the app suggests for it (since 0.12.0) come first in **Tags · most used**
  as dashed **Suggested** chips; tap one to pick it. The full form shows them after its chosen tags.
- **Repeat a recent one** fills the sheet from one of the last five distinct expenses.
- **Open the full form** switches to the full editor (amount, tags, note, date, time), which asks
  before discarding changes. Editing an existing expense (tap a History row) also offers
  **Duplicate** and **Delete**.

### Scan a receipt or a list of expenses
- The **Add button** (Home or History) opens **Add**: **Scan** takes a photo or picks one from the gallery (a photo or a
  screenshot: a paper receipt, a card purchases list, a logbook page), **Add expense** opens the
  quick Add sheet. Drag the corners to crop.
- The photo is read on the phone (PaddleOCR PP-OCRv6 on ONNX Runtime, then the Rust parser). It
  never leaves the phone, and it is deleted right after reading. There are no third-party data
  flows: ONNX Runtime's Microsoft telemetry is removed from the app and switched off, and a build
  check fails if it comes back (ADR 0032). **Keep using the app** reads in the
  background and notifies you when the rows are ready.
- **Review** lists one expense per printed row, with a separate row for a printed service charge
  or added tax. Rows the reader is unsure about (a possible balance, credit or total line, VAT already
  inside the prices) stay **unchecked** with a short reason; nothing is dropped. Amounts the reader
  recognized but did not use (totals, cash, change, discounts) are listed under **Not used** and can
  be added as a row.
- Each row keeps **its own currency** (0.13.0): a code, currency word or symbol next to its amount
  (USD 15.49, ¥1,200, 118.00 EUR), else the currency the page names ("Prices in SGD") or every
  marked amount uses, else your main currency. A bare "$" is your most used dollar, shown amber
  until you confirm it. A purchase printed in two currencies is one row with the printed peso
  amount as its exact main amount. Tap an amount to change its currency, or long-press rows and
  **Set currency**; the header sums each currency and shows the total in your main currency. A row
  with a date but no printed time is saved at the time you save the review.
- Tags are suggested as dashed chips with the reason (**Suggested · your tag name**, **you used
  this for Meralco (3 times)**, **same item as Dec 20**): tap to accept, ✕ to dismiss. They come
  from one suggestion core shared with the Add sheet (ADR 0034): a payee or note word that is a tag
  name, the tags you used for the same payee or item, a similar item, the same store. Generic words
  (Transfer, Payment, Fee) never match past notes; a fee row suggests your tag named for fees and
  then learns per payee. Since 0.12.1 a payee suggests its usual tags as a set (every tag on more
  than half of its last 20 expenses; Settings → Tags → **Suggested tags from a payee** also offers
  **Most used tag only** and **Most common combination**). With no match, **＋ New tag: <payee>** creates a tag (name and category
  editable) for that row and the other rows with the same payee; nothing is created on its own.
  The memory is your tagged expenses, on the phone; it syncs with them. Rows that
  look already added show **Skip** / **Keep both**. The rows' total is compared with the printed
  total; discount lines are ignored and prices are used as printed.
- A bank or e-wallet **transfer or payment screenshot** (since 0.11.0) is one expense, **Transfer**
  or **Payment**, plus a **Fee** row only when a fee is charged (the rows add up to what left the
  account); money received, failed transfers and screens before sending are never checked, a
  history list stays one row per transfer. Since 0.12.0 the note names the payee or biller as
  printed (**Transfer · MARIA SANTOS**, **Fee · MARIA SANTOS**); never an account, reference or
  bank name.
- **Note for every row** (prefilled with the store name) goes before each row's note, **Set one
  date for every row** dates them all, long-press selects rows to set one tag, swipe deletes a row,
  tap a row to edit it in the usual editor, and **+ Add row** opens the usual Add sheet. Nothing is
  saved until **Save N expenses**, which saves all rows at once; **Undo** on Home removes exactly
  those expenses.
- **Several photos** (0.14.0, ADR 0037): pick up to 10 from the gallery, or tap **＋ Take another**
  after each camera photo. Each photo is cropped, then read on the phone one after another while you
  crop the next; ✕ removes a waiting or finished photo (with **Undo**). **Keep using the app** works
  for the whole batch. The review shows each photo as its own card (its date, its note for every
  row, fold or ⋮ → **Remove this photo**) or, in Settings, as photo tabs; a photo that couldn't be
  read offers **Retry**, **Retake** and **Skip**. **Save N expenses from M photos** saves every
  checked row at once. Thumbnails stay in memory only; no photo is kept.
- **Settings → Scanning**: **Suggest tags**, **Progress detail** (Minimal, Standard, Detailed or
  Technical with per-step timings, image size, model, threads and confidence; on this phone only),
  **Review of several photos** (sections or tabs), the text reader (Automatic, Accurate or Fast), and
  **Test speed**, which times a bundled made-up sample receipt on your phone.

### History
- Two pages: **Timeline** and **Months** (monthly totals against your normal month, per-day,
  median-day and biggest stats). On a month chart, tap a day or drag across days to see a day range's
  total and expenses; drag either handle to change one end.
- Search notes and tags. **Filter** by period (All, This month, Last month, 3 months, Custom), tags
  (include or exclude), and amount range. **Group** by none, day, week or month. **Sort** by newest,
  oldest, highest or lowest.
- Long-press rows to select several, then **Add tags**, **Remove tags** or **Delete** them. Delete
  happens at once, with no dialog, and offers **UNDO**.
- Swipe to delete (direction set in Settings). Deletes from History or the editor offer **UNDO**.
- **Usually next** (0.13.0, ADR 0035): expenses you saved within 30 minutes of each other, with
  the same note words (or the same tags when the note has none), at least 3 times and in most of
  their sessions, form a group. When part of a group was saved today, the rest show as dashed
  "ghost" rows at the top of Today with their usual amount and usual tag set (Settings → Tags →
  "Suggested tags from a payee"). ＋ adds one now, a tap opens Add expense prefilled, ✕ hides it for
  today; three dismissals in a row stop that suggestion (only that one, whatever it comes with). Not shown while a search or filter is active.

### Insights
- Tabs: **Overview**, **Categories**, **Trends**, **Days**, **Reports**.
- Periods: All, This month, Last month, 3 months, 12 months, Custom.
- Overview shows spent, expense count, per-day, median, and highlights against your 6-month average.
  Trends shows monthly totals and daily spending with 7- and 30-day averages. Days shows a by-weekday
  breakdown, top days, top transactions, spending tiers, and streaks and gaps.
- Drill-downs open from categories, tags and tiers, with **Open in History** to see the matching expenses.
- Reports:
  - **Lifestyle inflation**: you enter monthly income changes, and it compares average monthly
    spending before and after the latest change.
  - **Projection and year-end**: next month's projection with its likely range (Weighted, Trailing
    avg or Linear), a fan chart, per-category projections, and projection accuracy for forecasts you
    record; the Year-end tab projects the year against last year, with the year-to-date pace and
    month by month.
  - **Compare tags**: pick two or more tags and a period to compare their totals, averages, counts
    and shares, with a monthly trend chart you can scrub.
  - **Unusual spending**: unusual expenses against what you usually spend on each tag, the unusual
    rate by month, where they cluster, spikes against the last 30 days, and comebacks after 30 or
    more quiet days.
  - **Momentum**: whether the week after a big purchase is usually busier, quieter or about the
    same as a normal week, with each big purchase's 15 days, a custom big line and left-out tags.
  - **Impulse**: how many purchases were small extras in impulse-prone tags, the trend against the
    month before, top tags, months, weekdays and a weekday by time-of-day heatmap.
  - **Scenarios**: what-ifs that spend less on a tag, cap it per month or pause it, with saved
    what-ifs, suggestions, a savings target, growth over the years and a goal timeline.
  - Momentum, Impulse and Scenarios each have an Adjust sheet, also reachable from
    **Settings → General → Reports**.

### Tags and categories
- Each tag has a name, a category, a color (grid, spectrum, sliders or hex), and an icon (or
  **Automatic (from the category)**). Tags can be dragged to reorder.
- A tag marked **Transfer** is not counted as spending (savings, loans, gifts).
- **Categories** only organize tags. You can add, rename and delete them, and Insights can group by them.
- A new install starts with 30 default tags in 8 categories (ADR 0033), all editable:

  | Category | Tags |
  |---|---|
  | Food | Groceries, Dining Out, Coffee & Snacks, Food Delivery |
  | Transport | Public Transit, Taxi & Ride-hailing, Fuel, Parking & Tolls |
  | Housing & Bills | Rent, Electricity, Water, Internet, Phone |
  | Shopping | Clothes, Electronics, Household, Gifts |
  | Health | Medicine, Doctor, Personal Care |
  | Fun | Entertainment, Subscriptions, Travel |
  | Other | Education, Fees, Miscellaneous |
  | Transfers (not counted as spending) | Savings, Investments, Card Payment, Loan Payment |

  Updating the app never changes the tags you already have.

### Currencies and exchange rates
- Each expense keeps its own currency and an exact amount in the **Main currency** (PHP by default).
  Totals, stats and insights use the main amount.
- **Online exchange rates** are daily ECB rates from frankfurter.dev. Only the currency pair and date
  are sent. Currencies without an ECB rate use manual rates.
- Rates are cached under **Saved rates**. You can type in a rate when none is available.
- If today's ECB rate isn't published yet, the expense uses the latest rate and shows **rate pending**.
  At most once a day, when the app comes to the foreground, it fetches the official rate and
  recalculates those expenses.
- Switching the main currency first fetches every daily rate it needs. If any rate is missing, nothing changes.

### Backup and restore
- **Create backup** saves a copy of the SQLite database to a file you choose.
- **Restore…** checks the file first, shows its counts and schema version, and then replaces all
  expenses, tags and saved settings after one confirmation. Backups from older schema versions are
  migrated during restore.
- Older backups can hold a date the app can't read (a year like `+12026` or `-0001` from a
  hand-edited CSV). Restore keeps them: an unambiguous one (`+02026-07-08`) is fixed on the way
  in, and the rest wait under More → **Needs a date**, where you pick each day. Until then
  History and reports leave them out; CSV export keeps them.
- Upgrading to a release with a newer schema first copies the database to
  `akon-money.db.pre-v<old version>.bak` in the app's private storage (see `docs/rollback.md`).
- A backup file is not encrypted: anyone with it can read your expenses. Sync keys are never in
  it. Restoring while signed in to sync replaces the data on all your signed-in devices (it is
  one big change that syncs), and says so first.

### Sync and account (optional)
More → **Sync and account** syncs your data between your own phones, end-to-end encrypted: the
phone encrypts every change before upload, and the server only orders changes and checks devices.
The server sees when you sync, how much and which devices you use; it never sees amounts, notes,
tags or your passphrase. It is off until you create an account or sign in, and a build without a
configured server says so ("Sync isn't available in this build").

- **Create account**: an account name and a passphrase of at least 12 characters, with a strength
  meter that refuses common and easy-to-guess passphrases. You then get a **recovery key**
  (11 groups of 5 characters), shown once with screenshots blocked; print it or copy it, then
  type back its last group to confirm you saved it.
- **Sign in on this device**: a phone that holds data from no account or another account asks
  first and saves an automatic backup before the account's data replaces it. A phone signing in
  again to its own account keeps the changes it made offline and says how many were kept.
- **Forgot passphrase?**: the recovery key and a new passphrase get you back in; the app then
  suggests a new recovery key or a key rotation.
- The status page shows whether you are up to date, changes waiting, and expenses that wait for an
  exchange rate in a new main currency (totals leave those out). It lists your devices; removing
  one asks for the passphrase and why: **Lost or stolen** also rotates the keys. You can change
  the passphrase (optionally signing out the other devices), make a new recovery key, rotate keys,
  sign out (your data stays on the phone) or delete the account (server data only).
- **If you lose both the passphrase and the recovery key, the synced data is gone.** Nobody can
  reset either, including us. The data on each phone stays on that phone.
- Automatic backups written before a sign-in are listed under Backup and restore, with their
  sizes, to export or delete.
- **Settings → General → Sync** sets when this phone syncs on its own (the status page shows it in
  plain words, such as "Checks every hour · Wi-Fi only", and links there): sync when the app opens
  (on; skipped within a minute of the last sync), a background check every 15 minutes, hour
  (default), 6 or 12 hours, once a day or never, uploading an edit right away, after 10 seconds
  (default), after a minute or only on **Sync now**, whether to use mobile data (on) and whether
  to wait for charging (off). These settings stay on the phone and never sync; **Sync now** always
  runs right away. Signed out, the group only links to Sync and account.

### CSV import and export
- **Export CSV…** opens a full screen. Pick a preset (**Spreadsheet**: date, note, amount,
  currency and tags with amounts as 1234.50 and dates only; **Re-importable**: every column import
  reads; **Main currency only**: date, note, tags and the main amount; your saved presets; or
  **Custom**), then filter by date range (This month, Last month, This year, All time or Custom…),
  by tags (the shared picker: ✓ only these, ✕ hide these) and by currency. A preview shows the
  header and the first three rows exactly as the file will have them, and the button reads
  **Save N rows · size**. **Columns** lets you tick, reorder (drag ≡ or ⋮ Move up / Move down) and
  rename columns; **Format** sets amounts as 1234.50 (the amount and the main amount), date only,
  tag numbers instead of names, and the separator (comma, semicolon or tab). **Save as preset** keeps these choices (they sync). The share icon
  next to Save (0.14.0) sends the file to another app through the Android share sheet. The core does the filtering, the preview, the
  count and the size; without filters and with commas the file is the same as before. Keep the
  `exchange_rate`, `rate_source`, `rate_date`, `main_amount_minor` and `main_currency_code`
  columns (the Re-importable preset has them) so foreign-currency rows can be imported again.
- **Import CSV…** adds rows, all or nothing. It reads comma, semicolon and tab files (the separator
  is found in the header line). It needs `amount_minor`, `spent_at` and `tags` columns in any order;
  `notes`, `currency_code`, `currency_exponent` and the rate columns are optional (`main_amount`, a
  main amount written as 1234.50, is read like `main_amount_minor`). A negative main-currency row
  from an old backup (`-5`) imports back negative.
  A row in a currency other than the main one is imported with its exported rate when it carries
  the rate columns, and only if that rate gives the same main amount; without a rate it is refused
  with a `line N:` error. Rows exported under a different main currency are refused (change the
  main currency first). Rows without a currency code are stored in the main currency, unless their
  rate columns show they are foreign (a `rate_source` other than `same`, or a main amount that
  differs from the amount); those are refused, so keep `currency_code` on with the rate columns.

### Settings
- **Appearance**: Light, Dark or System theme, Dynamic color, and color presets adapted from Mihon
  (Catppuccin, Nord, Tokyo Night, and more). Also **Pure black dark mode** and which page Home and
  History open on.
- **General**: week start, what the Add button opens (bottom sheet or speed dial), swipe to delete, chart bar taps, **Group spending by** (first Where it
  went groups by, then Breakdown groups by), the saved grouping of the Home Breakdown page and the
  Pace page's Where it went card;
  row style, tag icons, empty note text, tapping date headers to filter, showing transaction IDs, and
  **Unusual days** (red days in History Months and the Home calendar).
- **Tags**: editable tag IDs, most-used count. **Currency**: main currency, online rates, Add sheet currencies.
- **Advanced**: debug log, database file info and schema version.
- Settings are stored in the database, so backups include them. The **Debug logging** switch is
  the exception: it is a file in app-private storage, so a backup does not carry it.

### Debug log
Off by default. When **Debug logging** is on, app activity is saved to a file on the device without
amounts, notes or names. **View debug log** lets you read, export or clear it.

### Privacy
No analytics. Without sync, all data lives in one SQLite file on the phone and the only network
request fetches exchange rates (**Online exchange rates** turns it off). With sync, the server
gets only encrypted changes, as described under Sync and account; the passphrase never leaves
the phone, and the keys stay in Android's keystore, never in the database or a backup.

## Documentation

- [docs/README.md](docs/README.md): table of contents for the project docs.
- [docs/architecture.md](docs/architecture.md): module map and data flows.
- [docs/adr/README.md](docs/adr/README.md): architecture decision records.
- [docs/facts.md](docs/facts.md): confirmed facts about Frankfurter, SAF, SQLite and the platform.
- [docs/verification.md](docs/verification.md): manual checklist per user-facing behavior.
- [docs/rollback.md](docs/rollback.md): going back to the previous release without losing data.
- [docs/engineering-guidelines.md](docs/engineering-guidelines.md): the owner's engineering rules.

## Build

```sh
nix develop
scripts/check.sh                   # every gate: fmt, clippy, tests, cargo-deny, Gradle verify
cd apps/android && ./gradlew :app:assembleDebug
scripts/release-android.sh 0.4.1   # runs check.sh, unsigned build, scripts/sign-apk.sh → dist/ + tag v0.4.1
```

The build downloads the OCR models (PP-OCRv6 small and tiny, and the text line orientation model)
from pinned Hugging Face revisions and checks each file against a pinned SHA-256 before it goes into
the APK; a mismatch fails the build. Downloads are cached under the Gradle user home
(`caches/akon-ocr-models`, or `-Pakon.ocrModelCache=DIR`), so an offline build works once the cache
is filled. The models are not in the repository.

Pushing a `vX.Y.Z` tag builds the APK unsigned in a GitHub Actions job without secrets, signs it
in a separate job that runs no build code and attaches it to a GitHub release
(`.github/workflows/release.yml`). Push the tag after `main`'s CI has passed on that commit and the
release skips running `scripts/check.sh` again (ADR 0028).
Every push to `main` and every pull request runs `scripts/check.sh` and `main` warms the release
caches (`.github/workflows/ci.yml`).

See `AGENTS.md` for the layout, rules and every test command.
