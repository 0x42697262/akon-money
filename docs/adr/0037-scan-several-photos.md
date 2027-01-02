# 0037. Scan several photos, a progress detail setting and the CSV Share icon

- Status: accepted (built for 0.14.0)
- Recorded from: the owner's decisions 64, 65, 66, 68, 69, 70 and 71 and the approved mockup
  `docs/planning/receipts/multi-mockup/interactive.html` (the Reading screen at every level, review
  layouts A and B; layout C is dropped)
- Builds on: ADR 0032 (receipt import, parser first), ADR 0034 (one tag suggestion core), ADR 0036
  (the CSV export screen)

## Context

Scan read one photo per run (ADR 0032). A week of receipts or three transfer screenshots meant
three runs, each with its own review and save. The Reading screen showed two fixed steps; the owner
wants to choose how much it shows, down to the timings for a bug report (decision 66). The CSV
export's Share button was a word next to the Save button (decision 64).

## Decision

- **Picking (decision 65).** The gallery uses the system photo picker's multi-select
  (`PickMultipleVisualMedia`, at most `ScanBatchLimits.MAX_PHOTOS` = 10, no new permission); each
  picked photo gets the usual crop in turn ("Photo 2 of 3", **Next photo**, then **Done**). The
  camera's crop offers **＋ Take another** next to **Done**; back at the viewfinder, **Done · N
  photos** ends the batch, and leaving the camera after a photo was taken still reads the photos
  taken. The queue of picked photos still to crop is kept in `SavedStateHandle` (uris only).
- **Reading.** `ScanSession` keeps a `ScanBatch`: each photo waits, is read through its steps
  (preparing, finding text, understanding rows, matching tags) and ends done with its own result and
  timings, or failed with its reason (`ScanFailure`, from the existing error codes). One worker reads
  one photo at a time through the existing engine, so two models never run at once; the reader
  frees its models after every photo (as before). A photo is read as soon as its crop is confirmed,
  while the next one is cropped. `start()` keeps the single-photo behavior.
- **Photos on disk.** Nothing new is written. A camera photo lives in `cacheDir/scan` until it is
  read, as before; a failed photo of a batch keeps its file until the review ends so **Retry** can
  read it again, and every such file is deleted when the review is saved or discarded, when a new
  scan starts, and on the next start of the app (ADR 0032). Thumbnails are small in-memory copies of
  the crop preview (160 px); they are never saved, not even in `SavedStateHandle`, so after process
  death a card shows its number instead.
- **Progress detail (decisions 66, 70).** Settings → Scanning → **Progress detail**: Minimal (a bar
  and "Please wait…"), Standard (the photo count, the seconds left, one line per photo), Detailed
  (the default: the current photo's steps with counts, its own seconds left, and what each finished
  photo was and how long it took) and Technical (also per-step timings, the image size, the model,
  threads and the mean confidence). The timings are measured where the work happens: the detector
  and recognizer in `OcrEngine`, the preparation in `AndroidScanImages`, the parse and the tag lookup
  in the session. They live in memory on the Reading screen and are never logged. The seconds left
  of the batch add the current photo's estimate to the waiting photos times the mean time of the
  photos already read.
- **Keep using the app** works for the whole batch: one notification when the last photo is read
  (the rows of every photo), or "couldn't read" only when no photo gave rows.
- **Process death.** The review of several photos is a `SavedBatchReview` in `SavedStateHandle`
  (every photo's rows, date, note for every row, folded state, failure). A batch still being read
  lives in the session only; after process death the Reading screen says "The reading stopped …
  Nothing was saved and no photo was kept", and a card that was being read again turns back into a
  failed card. Nothing is saved before the one save, so no half-saved rows exist.
- **Review (decisions 65, 68).** Layout A, **Sections per photo** (the default): one list; each photo
  is a card with its thumbnail, "Photo N · <store or Transfer/Payment · payee>", its date, its row
  count, "＋ note for every row", ⋮ (Set one date for every row, Remove this photo) and a fold
  chevron; the rows are today's rows. Layout B, **Photo tabs** (Settings → Scanning → Review of
  several photos): a strip of photo tabs (⋮ on the selected tab) over a pager; each page is today's
  single review. A review of one photo looks exactly as before. Each photo keeps its own date, note
  for every row, printed total and Not used lines; the duplicate check, tag suggestions, currency per
  row and the editors work per row as before. Row ids stay unique across photos (each photo's rows
  start at `1,000,000 × its position`).
- **A failed photo (decision 65)** is a red card with **Retry** (reads the same photo again),
  **Retake** (the camera or the gallery, whichever it came from; the new photo replaces the card) and
  **Skip**.
- **Removing a photo (decision 69):** ✕ on a waiting or finished photo while reading (not the one
  being read), ⋮ → **Remove this photo** on a card (A) or the selected tab (B); an Undo snackbar
  follows. Removing the last photo leaves the review (while reading: the scan is canceled).
- **Save:** "Save N expenses from M photos" writes every checked row of every photo in ONE
  `saveAll` call, the existing atomic path with its outbox ops.
- **Share icon (decision 64):** the CSV export's Share button is a 48 dp outlined icon button with
  the share glyph and the content description "Share".
- **Settings keys:** `akon-money:scan-progress-detail:v1` (`minimal`, `standard`, `detailed`,
  `technical`) and `akon-money:scan-review-layout:v1` (`sections`, `tabs`), typed enums, any other
  value reads as the default and is reported as malformed. Both are device-only
  (`sync::constants::DEVICE_ONLY_KEYS`, `docs/sync-app-state.md`): how much a phone shows while
  reading and how it lays out a review are per-phone choices.

## Consequences

- No schema change, no new synced key, no op format change, no Rust money rule moved: the batch is
  only UI state over the existing parser and the existing atomic save. The batch header's sum comes
  from the same Rust `totals` call over every checked row.
- The Reading screen has one layout for one photo or ten; its screenshots changed for one photo too.
- A photo label is the store name or "Transfer/Payment · payee", never "Receipt": decision 22 removed
  the kinds, and a card purchases list is not a receipt.
- The kept file of a failed camera photo lasts as long as its review; a failed gallery photo is a
  uri the app can read only while it runs, so **Retry** after process death says "Photo N is no
  longer on this phone. Retake it."

## Alternatives considered

- **Layout C, one list with a "Photo N" badge** (mockup): dropped by the owner (decision 68); it
  hides each photo's date and note for every row.
- **Reading the photos in parallel**: faster on paper, but two ONNX Runtime sessions at once double
  the memory on an 8 GB phone that already frees the models after each photo.
- **Handing the photos to the session only after the last crop**: simpler, but the user would wait
  for every photo after cropping the last one.
