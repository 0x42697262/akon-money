# Manual verification checklist

A hands-on pass over every user-facing behavior of the Android app, run before a release (after
`scripts/check.sh` passes). Names in
**bold** or quotes are the exact strings the app shows. Tick a box only after seeing the result.

## Setup

- [ ] In the devshell (`nix develop`): `avd-create`, `emu-start` (headless), `emu-view` to see it.
- [ ] Build and install the debug app: `cd apps/android && ./gradlew :app:assembleDebug`, then
  `adb install -r app/build/outputs/apk/debug/*.apk`. It installs as **Akon Money Next**
  (`com.wineff.akonmoney.next`) next to any release build.
- [ ] Push the fixture databases (2,169 expenses, 41 tags each):
  `adb push tests/fixtures/synthetic-v5.db tests/fixtures/synthetic-v6.db tests/fixtures/synthetic-v7.db /sdcard/Download/`
- [ ] Make a newer-schema file for the refusal check, then push it:
  `cp tests/fixtures/synthetic-v7.db /tmp/future.db && nix shell nixpkgs#sqlite -c sqlite3 /tmp/future.db 'PRAGMA user_version=8;'`
  and `adb push /tmp/future.db /sdcard/Download/`.
- [ ] Fresh install: **Home** shows "No expenses yet", **Restore a backup…** (same counts dialog as
  below) and **Add first expense**.

## Backup and restore (.db)

- [ ] **More → Backup and restore → Restore…**, pick `synthetic-v8.db`. "Restore this backup?"
  says "The backup holds 2,169 expenses and 41 tags (schema v8)." **Restore** → "Backup restored".
- [ ] Repeat with `synthetic-v7.db` (schema v7), `synthetic-v6.db` (schema v6) and `synthetic-v5.db`
  (schema v5): same counts, the restore succeeds, and the Database line on the Backup screen then
  reads `… · schema v8`.
- [ ] After a v6/v7/v8 restore, rows show IDs like `#2169` (the fixture turns **Show transaction IDs**
  on). After a v5 restore (no `app_state`), IDs are hidden again.
- [ ] Restore `future.db`: no confirmation dialog appears; the error reads "invalid backup:
  unsupported schema version 8"; data is unchanged.
- [ ] **Create backup** saves `akon-money-backup-<today>.db` → "Backup saved · <size>"; restoring it shows current counts.

## Old backups with unreadable dates (Needs a date)

- [ ] Craft a backup with synthetic rows, then push it:
  `cp tests/fixtures/synthetic-v7.db /tmp/undated.db && nix shell nixpkgs#sqlite -c sqlite3 /tmp/undated.db "UPDATE expenses SET spent_at = '+02026-07-08' WHERE id = 1; UPDATE expenses SET spent_at = '+12026-07-08' WHERE id = 2; UPDATE expenses SET spent_at = '-0001-01-01' WHERE id = 3; UPDATE expenses SET spent_at = 'someday' WHERE id = 4;"`
  and `adb push /tmp/undated.db /sdcard/Download/`.
- [ ] Turn on **Debug logging**, then restore `undated.db`: "Backup restored". The debug log shows
  `restore_dates_repaired count=1` and no dates.
- [ ] More shows **Needs a date** · "3 expenses have a date the app can’t read", and the More
  header reads "akon-money · 2,166 expenses". In History the row with id 1 is on July 8, 2026.
- [ ] Export CSV… now: the three rows are in the file with their stored `spent_at` text.
- [ ] Open **Needs a date**: three rows, each with amount, tags, note and "Saved as: +12026-07-08",
  "Saved as: -0001-01-01", "Saved as: someday".
- [ ] **Set date** on the first row, pick a day, **Save** → "Date saved. The expense is back in
  History." The row leaves the list, the More count drops to 2, and History shows it on that day.
- [ ] Rotate the phone while the date picker is open: the picker comes back for the same row.
- [ ] Date the last two rows: the screen shows "Every expense has a date", and the More row is gone.

## The Add button (0.10.0)

- [ ] **Home** and **History** show one round receipt button centered over the tab bar, about
  two-thirds above its top edge, in a notch with a clear ring around it. **Insights** and **More**
  show no button and the notch closes; switching tabs never moves the four tabs.
- [ ] Scroll Home's **Today** list and History to the end: the last row and any snackbar clear the
  button. Long-press a History row: the selection bar replaces the tab bar and the button goes away.
- [ ] Tap it (default **Bottom sheet**): the **Add** sheet with **Scan** and **Add expense** and
  their hints. From History too: **Scan** opens **Take a photo** / **Choose from gallery**.
- [ ] **Settings → General → Add button opens → Speed dial**. Tap the button: a dim scrim, **Scan**
  and **Add expense** above it, and the icon turns into ✕. **Scan** opens the photo source sheet,
  **Add expense** the quick Add sheet. Tap the scrim, ✕ or Back: it closes. Restart: still Speed dial.
- [ ] With gesture navigation and with 3-button navigation, light and dark, and at the largest font
  size: the bar grows, the button stays centered above it and never covers a tab label. In a
  right-to-left language the button stays centered. In landscape with the 3-button bar on the side,
  the button and the notch sit over the gap between History and Insights, not the screen center.
- [ ] On a narrow phone (360 dp or less) select History: its pill keeps a clear gap from the notch
  (the button sits a little higher there).
- [ ] TalkBack on Home: swiping reads the screen, then "Add", then the four tabs. With Speed dial,
  opening it moves focus to **Scan** and the button reads "Close"; swiping reaches only **Scan**,
  **Add expense** and **Close**, not the list or the tabs behind the scrim.
- [ ] Open the speed dial and rotate the phone: it comes back closed.
- [ ] Sync on two phones: Speed dial on one leaves the other on Bottom sheet.

## Add expense (keypad sheet)

- [ ] Tap the Add button (the round receipt button), then **Add expense**. The sheet shows `0`, date chips **Today** / **Yesterday** / **Pick…**,
  "Tags · most used", **All tags**, and "Repeat a recent one" (up to 5 items).
- [ ] Type `120+35×2`: the line below shows `= ₱190.00`-style result. Use ÷, −, `( )`, `.`, `00` and
  backspace; an unbalanced or invalid expression shows "Check the amount" and Save stays disabled.
- [ ] Tap a most-used tag; **All tags** → search, pick more, **Done**; chosen tags show on the sheet.
- [ ] Type a note you have tagged before (e.g. a biller or an item): after a short pause the
  tags you used for it come first in "Tags · most used" after **Suggested**, as dashed chips; none
  is picked for you. Keep typing: a chip that stays suggested keeps its place; tap one and it turns
  solid. Clear the note: the dashed chips go. A word that is a tag's name (e.g. "grocery run" with a
  "Groceries" tag) suggests that tag. The sheet never stutters while typing.
- [ ] Save two expenses noted "Payment · Meralco" with the same two tags (e.g. Electricity and
  Bills), then type "Meralco": both tags come first in "Tags · most used" as dashed **Suggested**
  chips, the set ahead of any other suggestion; none is picked for you.
- [ ] "Write a note" key: the counter stops at 64 characters. **Save**: the sheet
  closes and the expense shows in **Home → Today** and atop **History** with the evaluated amount.
- [ ] Tap the currency symbol, pick another currency from "Currency" (e.g. USD). The code chip
  replaces the symbol and a `≈ ₱… · …` conversion line appears; tapping it opens "Rate for USD".
- [ ] A "Repeat a recent one" item fills amount, currency, tags and note; **Open the full form**
  moves the draft into "New expense" intact.

## Edit, delete, undo

- [ ] Tap a **History** row → "Edit expense" (Amount, tags, Note, Date, Time, `#id · added …`); edit, **Save**.
- [ ] In Edit, the tags suggested for the note show after the chosen tags as dashed chips after
  **Suggested**; a chosen tag is never suggested again; tapping one adds it. Remove a tag from an
  expense whose note is unique: it does not come back as **Suggested** (the expense itself is
  left out).
- [ ] Change a field, press Back: "Discard changes?" with **Keep editing** / **Discard**.
- [ ] **Duplicate** opens the Add sheet with the same amount, tags and note, dated today.
- [ ] **Delete** in Edit closes the screen; snackbar "Expense deleted" with **UNDO**. **UNDO**
  brings the row back with the same amount, date, tags and note (it gets a new ID).
- [ ] In **History → Timeline**, swipe a row left (default) past half its width: it is deleted
  with no dialog, and the "Expense deleted / UNDO" snackbar appears. **UNDO** restores it.
- [ ] A short swipe or a quick flick back settles the row; a mostly vertical drag scrolls. Home rows never swipe.
- [ ] **Settings → General → Swipe to delete → Swipe right**: only a right swipe deletes. **Off**
  ("Delete from the row's menu or Edit"): rows do not swipe at all.

## Scan (receipts, lists of expenses and transfer screenshots)

On the phone (a release or preview build: the OCR speed of a debug build is not representative,
and only a release or preview build is shrunk by R8, which crashed every read in v0.9.0).

- [ ] The release build log shows `ok: 60 classes and 186 members kept by name` from
  `scripts/check-apk-classes.sh` (ADR 0032); for a downloaded release APK, run
  `scripts/check-apk-classes.sh APK` in the devshell: it must print `ok`, and an `ERROR` lists the
  classes and members R8 renamed or removed.
- [ ] **Settings → Scanning → Test speed** does not close the app (v0.9.0 crashed here: R8 had
  renamed ONNX Runtime's classes). Then a dialog shows "About N s for a sample photo with 9
  rows", the reading and understanding times, and the phone model. 9 rows means the reader and the
  parser both work on this phone. Note the seconds for Accurate, then switch **Text reader → Fast**
  and test again; switch back to **Automatic**.
- [ ] The **Add** button (Home or History) opens **Add** with **Scan** and **Add expense**; **Add expense** opens the quick Add
  sheet as before (no scan icon in it). **Scan → Take a photo**. First time: the camera permission prompt; deny
  it: "Allow the camera to scan" with **Open settings** and **Choose from gallery instead**. Allow it
  in Settings and come back: the camera opens and the app stays open after **Use photo** while it
  reads (v0.9.0 closed here).
- [ ] Photograph a real paper receipt. The crop screen shows the photo with four corners; drag
  them to the paper's edges (a tilted photo too), **Rotate** once and back, **Use photo**.
  "Reading the photo" shows **Reading text…** then **Understanding rows…** and opens Review.
- [ ] Review: every printed item is a row with its printed price (quantity in the note, "2 ×
  ₱195"); a printed service charge is its own row; VAT inside the prices is unchecked "Already in the
  prices, so it is not saved" with **Include anyway**. The header shows the receipt date and "N
  expenses · ₱X" (one sum per currency when the rows have several); the reconciliation line
  compares the rows with the printed total.
- [ ] Rows the reader is unsure about are **unchecked** with a reason (e.g. "May be a total line");
  check one: the count and the sum follow. **Not used** lists the total, cash and change; **Add as a
  row** adds one.
- [ ] **Note for every row** is prefilled with the store name (when found); the example under it
  updates while typing; ✕ removes it.
- [ ] Tap a row: Edit expense in draft mode ("Row 3 of 10 · not saved yet…"); change the note and
  **Save**: back on Review the row is highlighted with the typed note. Its ⋮ menu has only **Delete
  row**.
- [ ] **+ Add row**: the usual Add sheet (dated with the receipt date);
  **Save** adds a highlighted row; nothing is saved to History yet.
- [ ] Long-press a row, select two more, **Set tag**: all three get the tag. Swipe a row: "Row
  deleted" with **Undo**. **Set one date for every row → Yesterday**: "Every row dated …" with **Undo**.
- [ ] A suggested tag is a dashed chip followed by its reason: **Suggested · same item as Dec 20**,
  **Suggested · similar to "…"**, **Suggested · your tag name**, **Suggested · same store as
  before**. Tap the chip: it turns solid (accepted) with a ✕ that removes it. Tap ✕ on a
  suggestion: the row shows **+ Tag** and the suggestion does not come back (also after turning
  **Suggest tags** off and on). There is no info banner about notes or tags.
  With untagged rows, "N rows have no tag · Show" scrolls to the first one.
- [ ] **Save N expenses · ₱X**: Home with "Saved N expenses" and **Undo**; the expenses are in
  History with the composed notes ("Store · item"). Scan the same receipt again: the rows show "Looks
  like … you already added" with **Skip** / **Keep both**; **Skip all duplicates** skips them.
- [ ] Save a scan, then tap **Undo**: "Removed the saved expenses" and exactly those expenses are
  gone (nothing else changed).
- [ ] Gallery: **Choose from gallery** with a screenshot of a bank app's purchases list. Each
  purchase is a row with its own date; payments and credits are not rows (or are unchecked).
- [ ] Gallery: a screenshot of a sent transfer (a bank or e-wallet "Transfer successful" page).
  Review shows exactly one checked row, **Transfer** with the transfer amount, and no other
  checked row; the headline and the total are under **Not used** ("Same amount again", "Total"),
  and a number from the phone's status bar is "Phone status bar". The row reads **Transfer ·
  <the recipient as printed>**; no account number, reference number or bank name is anywhere in
  the notes, and the **Note for every row** is empty. A page that names only the bank (e.g. "Bank
  Transfer To" and the bank) keeps **Transfer**.
- [ ] A transfer whose recipient line shows the bank too ("JUAN DELA CRUZ - BDO", "(BPI)", a
  bank line above the name, "***456" after it): the note names only the person; a screenshot that
  shows only the bank or wallet (GCash, Metrobank) keeps **Transfer**.
- [ ] With a tag whose name is in the payee (e.g. "MP2" for "Pag-IBIG MP2"): **Suggested · your tag
  name** on the transfer row. With none: **＋ New tag: <payee>** and **Pick a tag**; the chip opens
  "New tag" with the name prefilled (editable) and the categories; **Create and use** tags the row
  ("Tag "…" created and used") and the Tags screen has the new tag, not a transfer (unless created
  in the Transfers category). **Cancel** creates nothing. The ✕ next to a chip is easy to hit.
  Save it, scan another transfer to the same payee: **Suggested · you used this for <payee> (1
  time)**.
- [ ] Payee tag sets (0.12.1): save two transfers to the same payee, each with the same two tags
  (e.g. Rent and Family), then scan a third: the row shows BOTH as dashed chips, each with its own
  ✕, and one line **Suggested · you used these for <payee> (2 times)**. Tap ✕ on one: only that
  chip goes and the other keeps its own ✕; tap ✕ on the other: the row shows **+ Tag** and nothing
  comes back. Tap a chip instead: both turn solid. Save a transfer to another payee with [A,B,X]
  and one with [A,B,Y]: the next scan suggests only A and B. Three transfers to one payee tagged
  [A,B], [B,C] and [A,C] suggest A, B and C with **(2 times)**, never "0 times".
- [ ] Merged suggestions (0.14.0): with a tag named after a payee (e.g. "Zed") that is almost
  always saved with another tag (e.g. "CC Payment" on more than half of its last 20 expenses), and
  earlier scans of that payee saved with "CC Payment" alone, scan a payment to that payee ("Payment
  · ZED"): the row shows BOTH "Zed" and "CC Payment" as dashed chips, each with its own ✕, and one
  line **Suggested · your tag name · usually with CC Payment**, in all three **Suggested tags from
  a payee** modes. Tap a chip: both turn solid. Typing "Zed" in Add expense puts both first in
  "Tags · most used" as **Suggested**. A payee with no tag of its own name suggests what it did
  before; a tag named for the payee with no usual companion, or carried by fewer than 3 expenses,
  comes alone (**Suggested · your tag name**); a fee to that payee still suggests ONE tag. A
  receipt item whose name holds a tag's name (e.g. "NOVA SNACKS" with a "Snacks" tag usually
  saved with "Dining Out") suggests what it did before (its last tags or **you used these for
  …**), never **usually with**; typing "nova snacks" in Add expense does the same.
- [ ] A receipt item whose last purchase had two tags (e.g. "CHKN ADOBO" saved with Food and
  Lunch) shows each chip with its own ✕ too, with **Suggested · same item as <date>** (in **Most
  used tag only**) or **you used these for CHKN ADOBO (N times)** (the set modes).
- [ ] Settings → Tags → **Suggested tags from a payee** → the **Usual tags** line reads "Every tag
  on more than half of the last 20 expenses".
- [ ] Settings → Tags → **Suggested tags from a payee** shows **Usual tags** by default; the dialog
  lists **Usual tags**, **Most used tag only** and **Most common combination**, each with a line
  under it. Pick **Most used tag only**: the scan above suggests one chip (**you used this for
  <payee> (2 times)**), as in 0.12.0. Pick **Most common combination**: the exact set used most
  often. With sync on, the choice reaches the other phone.
- [ ] A fee to a payee saved twice with two tags (e.g. Bank Fees and Electricity) suggests both
  (**you used these for <payee> fees (2 times)**); a fee with no history still suggests ONE tag
  by name.
- [ ] A transfer with a fee above zero (e.g. "Transfer Fee ₱15.00"): a second checked row,
  **Fee · <payee>** with the **Service** badge (never the bank's name); with a tag named for fees
  (e.g. "Fees") it shows **Suggested · your tag name** with ONE chip even when several tags say
  fee ("Bank Fees", "Bills Payment Fee"), never the payee's tag and never a tag like "Streaming
  Service". Save the fee as
  another tag (e.g. "Bank Fees") twice, then scan a fee to the same payee: **Suggested · you used
  this for <payee> fees (2 times)**; the header sum is amount + fee, and a printed total
  shows "Rows match the printed total". A fee printed "FREE" or ₱0.00 adds no row ("Free" or
  "Zero" under **Not used**).
- [ ] A QR or merchant payment screenshot ("Paid to merchant", "Purchased from"): one checked
  row, **Payment · <merchant as printed>** (a store number after the name is left out). Type a
  **Note for every row**: the saved note is "<your note> · Payment · <merchant>".
- [ ] A failed transfer screenshot ("Transfer Failed"): the row is unchecked with "Failed
  transfer" and the notice "This looks like a failed transfer. Nothing was sent, so nothing is
  checked."; **Save** is disabled until a row is checked. A screenshot of money received: the
  same with "Money received" and "This looks like money received, not spent.". A transfer form
  before sending (balance and limit only): no checked row. A review or confirm screen before
  sending (amount and fee, a **Confirm** or **Next** button, no reference): the rows are unchecked
  with "Not sent yet" and the notice "This looks like a screen before sending.".
- [ ] A transfer whose "Amount" equals its "Total" with a fee (e.g. Amount ₱515, Fee ₱15, Total
  ₱515): **Transfer ₱500** and **Fee ₱15**, sum ₱515. A screenshot of a transaction history
  with two equal transfers: two rows, never one. A transfer page with an extra amount (a second
  fee, cashback, points): nothing checked and the notice "… its amounts don’t fit together".
- [ ] Scan a paper receipt and a card purchases list again after the transfers: the same rows as
  before (the transfer rules never apply to them).
- [ ] Currency per row (0.13.0). Scan (or screenshot) a list with marks on each line, e.g.
  "Grab ₱245.00", "Netflix USD 15.49", "Spotify PHP 149.00", "Steam ¥1,200", "Hotel Paris
  118.00 EUR": each row shows its own currency ($15.49, ¥1,200, €118.00) with no mark left in
  the note, and there are no currency chips. The header reads "5 expenses · ₱394.00 + $15.49 +
  ¥1,200 + €118.00" and "≈ ₱… in your main currency"; each foreign row shows "≈ ₱… at the
  <day> rate" (or "at today's rate"), and the save button reads **Save 5 expenses**. There is
  no ⓘ line.
- [ ] A card purchase printed twice ("USD 15.49" with "PHP 899.00" on the line below, or on
  one line): ONE row, $15.49, "= ₱899.00 from the screenshot (exact)"; after saving, History
  shows ₱899.00 as its main amount exactly, and **Not used** lists the peso amount as "Same amount
  in your main currency".
- [ ] A page that says "Prices in SGD" (or a column header "Amount (USD)") with unmarked prices:
  every row is in SGD. A receipt whose only marked amount is "TOTAL S$8.70": its rows are in
  SGD. A page without any mark: every row is in the main currency.
- [ ] A receipt with only "$" (e.g. "Burger $12.50"): the amount is amber with a dotted
  underline and the line ""$" could be another dollar · tap the amount". Tap it: a menu at the
  amount lists your most used dollar first ("Your most used dollar"), then Singapore, Australian
  and Hong Kong dollars, then **All currencies…**. Pick SGD: the row turns S$12.50, no longer
  amber. After saving a few SGD expenses, a new "$" scan starts in SGD.
- [ ] Tap any other amount: the menu lists the currency found ✓ ("Found on the screenshot"),
  your main currency ("Main currency") and up to three recent ones ("Recent"); **All
  currencies…** opens the full list. ¥1,200 changed to USD reads $1,200.00.
- [ ] Long-press two rows: the top bar keeps **Review** (with **All** and **Set tag**) and the bar
  under the header reads "2 selected · Set currency". **Set currency**: "Currency for 2 rows ·
  Only the selected rows change." with the main and recent currencies; pick one: both rows
  change ("Currency set on 2 rows").
- [ ] A foreign row offline with no saved rate for its day: "No USD rate yet · tap the row to set
  one"; **Save** says a rate is needed; tap the row, set a rate in Edit expense, then save.
- [ ] A USD wallet payout to a bank ("Transfer amount $640.00 USD", "Fee $6.40 USD", "Total to
  bank $633.60 USD"): **Transfer $633.60** and **Fee $6.40**, both checked, adding up to $640.00;
  the $640.00 is "Total" under **Not used**.
- [ ] A card statement without any ₱ mark: "NETFLIX.COM USD 15.49" with 899.00 in the amount
  column, then "JOLLIBEE 245.00". Online (or with a saved USD rate for that day): Netflix is ONE
  row, $15.49, "= ₱899.00 from the screenshot (exact)", and Jollibee is ₱245.00, not amber.
  Offline with no saved rate: Netflix is $15.49, amber, with "No rate yet to check the amount
  in your main currency · it is under Not used"; **Not used** lists ₱899.00 "Same amount in your
  main currency"; Jollibee is ₱245.00, amber ("Other rows name another currency").
- [ ] A foreign receipt "Pasta €12.00 / 13.20": the row is €13.20 (amber), never "exact ₱13.20".
  "Kopi 1.80, Toast 3.50, TOTAL S$5.30": both rows S$, not amber (they add up to the marked
  total); with "TOTAL S$6.00" they are pesos, amber. "Cable 3 @ USD 4.99 14.97": $14.97, note
  "… 3 × $4.99". A page with USD and EUR rows and an unmarked row: the unmarked row is in pesos,
  amber. A peso receipt with a promotion "Win a trip worth US$500": every row stays in pesos.
- [ ] "Tea ¥12.50 / Cake ¥8.00": both rows are CN¥ (the yuan). "Prices in JPY" with 800.50:
  the row is unchecked with "Has more decimals than its currency uses…". "1 Pound Cake 150.00"
  keeps "Pound Cake" as its note. "US $12.00" is $12.00 (USD, not amber). "KWD 1.250" is KWD
  1.250. A receipt that prints "(RON)" or "DINE IN USD" stays in your main currency.
- [ ] Tap Netflix (exact ₱899.00), change only its note in Edit expense, **Save**: it still shows
  "= ₱899.00 … (exact)", also when a manual USD rate for that day was saved before. Change the amount to 15.94 instead: the row now shows "≈ ₱… at the <day>
  rate", not the screenshot's amount. Open an amount's menu: every
  item is easy to hit (48 dp), and the rows do not move.
- [ ] Time of entry: scan a receipt with a date but no printed time and save it at, say, 21:07:
  History shows it at 21:07 on the printed date (not 12:00), also when a row was opened in Edit
  expense earlier without changing its time. A receipt that prints its time (e.g. 19:45) keeps
  19:45.
- [ ] **Keep using the app** while reading: Home with "Reading in the background…"; Android 13+
  asks for notifications once. When ready, a "Ready: N rows to review" notification (app in the
  background) or snackbar (app open); tapping it opens Review.
- [ ] A blurry photo: "Too blurry to read" with **Retake** / **Add by hand**. A photo with no amounts
  (a cat): "No expenses found" with **Choose another photo** / **Add by hand**.
- [ ] Rotate the phone and come back from the background on Review: the rows, the note for every
  row and the checks are kept. ✕ with rows: "Discard these rows?".
- [ ] Gallery: pick a file that is not a readable image (a broken download): "Couldn't open the
  photo" with **Choose another photo** and **Close**; no spinner. On a reader error after a gallery
  pick, **Try again** opens the gallery, not the camera.
- [ ] Discard a Review opened from the "Ready" snackbar while Settings was open: one step back
  (Settings stays).
- [ ] With **Swipe to delete** off in General, the Review hint has no "Swipe to delete"; with
  **Suggest tags** off, no row shows a dashed chip and there is no banner about notes.
- [ ] Two phones signed in: **Text reader → Fast** on one leaves the other on its own choice.
- [ ] After a scan, the app's cache has no photo left (`Settings → Apps → Akon Money → Storage`:
  the cache does not grow per scan).

## Scan several photos (0.14.0, ADR 0037)

- [ ] **Scan → Choose from gallery**: the system picker allows several photos; pick 12: only 10
  are kept. Each opens the crop in turn: "Photo 1 of 10", **Next photo**, the last one **Done**. While
  photo 2 is cropped, photo 1 is already read (the Reading screen shows it done right away).
- [ ] **Scan → Take a photo**: the crop offers **＋ Take another** and **Done**. Take another: the
  viewfinder again, with **Done · 1 photo** at the top and no gallery button; three photos, then
  **Done**: "Reading 3 photos". Back (✕) at the viewfinder after two photos: the two are read.
- [ ] Reading with Settings → Scanning → **Progress detail** at each level (compare with
  `ui/feature/scan/src/test/screenshots/reading-*.png`): **Minimal** a bar and "Please wait…";
  **Standard** "Photo 2 of 4 · about N s left" and one line per photo; **Detailed** (the default) the
  current photo's steps (Preparing the photo, Finding text · N lines, Understanding rows, Matching
  your tags) and "About N s left for this photo", finished photos "✓ 2 expenses · <store>" and "Read
  in 2.1 s · 38 lines · tags from your history"; **Technical** also the grey box (prep, detect,
  recognize, parse and tags seconds; "1600×2400 → 736 px · 38 lines · mean conf 0.94"; "PP-OCRv6
  small · 4 threads · CPU"; for the photo being read "1080×2400 → 736 px · PP-OCRv6 small · 4
  threads"; for a blurry photo "detect 0.7 s · 3 lines · median conf 0.41 < 0.50 (blurry)").
  TalkBack reads "Photo 3" once per photo, not again for its thumbnail.
  The seconds left shrink as photos finish. Nothing of this appears in Settings → Debug log.
- [ ] ✕ on a waiting photo: it disappears, "Photo 3 removed" with **Undo**; Undo brings it back and
  it is read. The photo being read has no ✕. Removing the only photo left cancels the scan.
- [ ] **Keep using the app** with 4 photos: Home; one notification (or snackbar) when the last one
  is read, with the rows of all photos; tapping it opens Review.
- [ ] Done reading: "3 read · 1 couldn't be read · 5 expenses" and **Review 5 expenses**.
- [ ] Review, **Sections per photo** (the default): "4 photos · 5 expenses · ₱…", one card per
  photo (thumbnail, "Photo 1 · <store>", date, count, "＋ note for every row"), the chevron folds a
  card, ⋮ → **Set one date for every row** changes only that photo, ⋮ → **Remove this photo** with
  **Undo**. The blurry photo is a red card: **Retry** reads it again, **Retake** opens the camera
  (or the gallery for a gallery photo) and the new photo replaces the card, **Skip** drops it.
- [ ] Settings → Scanning → **Review of several photos → Photo tabs**: a tab strip ("Photo 1 · 2",
  "✕ Photo 3"), swipe between photos, each looks like a single review; ⋮ on the selected tab removes
  that photo. Remove every photo: the review closes.
- [ ] Each photo keeps its own date and note for every row in the saved expenses; duplicates, tag
  suggestions, a row's currency menu, **+ Add row** (the row joins that photo) and the editor work
  per row. **Save 5 expenses from 3 photos** saves them at once; **Undo** on Home removes all five.
- [ ] Rotate the phone or come back from the background on a review of several photos: the cards,
  notes, folds and failed cards are kept; the thumbnails show their numbers after the app was
  killed. On the emulator, put the app in the background while reading and run
  `adb shell am kill com.wineff.akonmoney.next`, then reopen it: "The reading stopped", nothing saved.
- [ ] Two photos of the same receipt in one batch: every row of photo 2 says "Looks like the same
  expense as on photo 1" with **Skip** / **Keep both**; **Skip all** then saves only photo 1's rows.
- [ ] Remove photo 1 of three (⋮), then **Retry** photo 3: every row opens its own expense in the
  editor and a change lands only on that row; the list scrolls without a crash in both layouts.
- [ ] Remove photo 2 while reading: the review shows "Photo 1" and "Photo 3".
- [ ] On the emulator, pick 3 photos, crop the first, then `adb shell am kill com.wineff.akonmoney.next`
  while the app is in the background and reopen it: "Some photos weren't kept" names the photo
  already added; the other two continue as "Photo 1 of 2".
- [ ] A single blurry camera photo: after the failure screen the app's cache holds no photo. In a
  batch, **Skip** a blurry photo and let the Undo snackbar time out: its file is gone.
- [ ] After saving or discarding, the app's cache has no photo left.
- [ ] Two phones signed in: changing **Progress detail** or **Review of several photos** on one
  leaves the other's choice.

## Multi-select (History)

- [ ] Long-press a row: selection mode, bottom bar hides, title "1 selected · <total>". Tap more rows.
- [ ] **Select all** selects every match; Back clears. **Add tags** / **Remove tags**
  apply to all selected rows ("These expenses have no tags." when none to remove).
- [ ] **Delete** removes the selected rows at once, with no dialog; snackbar
  "3 expenses deleted" + **UNDO**; **UNDO** restores all three.

## Usually next (History, 0.13.0)

Setup: on three earlier days, save "Transfer · Pag-IBIG MP2" ₱5,000 (MP2, Savings), then within
30 minutes "Fee · Pag-IBIG MP2" ₱15 (Bank Fees, MP2) and "Fee · InstaPay" ₱10 (Bank Fees,
InstaPay). Names are made up.

- [ ] Today save only the transfer: History → Timeline shows two dashed rows right under **Today**,
  above the transfer: the fee note, "Usually next ·" with the tag chips, the amount, ✕ and ＋. The
  amounts and tags are the usual ones (change one past fee to ₱20: still ₱15).
- [ ] TalkBack reads a row as "Usually next: Fee · InstaPay, ₱10. Saved with Transfer · Pag-IBIG MP2
  3 times.", ✕ as "Hide Fee · InstaPay for today" and ＋ as "Add Fee · InstaPay now"; both are easy
  48 dp targets.
- [ ] ＋ on one row: it goes at once and a real row with today's date and the current time, the
  note, amount and tags appears under Today; with sync on, More shows a change waiting to sync.
- [ ] Tap the other row (or long-press its ＋): Add expense opens with the amount, currency, today,
  the tags and the note filled in; Cancel keeps the ghost row, Save replaces it.
- [ ] ✕ on a row: it goes for today. Tomorrow, after saving the transfer again, it is back.
- [ ] With the group saved on 7 earlier days (a day that saves only the transfer counts as a
  session without the fees, so with only 3 the fees stop being "usual" by themselves), on three
  days in a row save the transfer, ＋ "Fee · Pag-IBIG MP2" and ✕ "Fee · InstaPay": on the fourth
  day only the MP2 fee is suggested, and saving it by hand does not bring InstaPay back. With a
  day in between on which the InstaPay fee was saved, its row starts again.
- [ ] Search "fee", filter a tag, sort by amount, group by week, drill into a day or long-press a
  row: no ghost rows; clear it: they return.
- [ ] Only two earlier days of the group, or the fees saved 31 minutes after the transfer: nothing
  is predicted. Something else saved just before the transfer (an errand 25 minutes earlier) does
  not change the prediction; an expense 2 hours and a second after the first of a chain of
  expenses each under 30 minutes apart starts a new session.
- [ ] On a slow connection, with a USD prediction and no saved rate for today (online rates on):
  tap ＋ twice quickly: the row goes with the first tap and only one expense is saved.
- [ ] Leave History open past midnight (or change the phone's date), then return to the app: the
  new day's predictions show under that day's header, not yesterday's.
- [ ] Stop both fees (three days of ✕ on each), then keep saving the transfer with only the MP2
  fee for a couple of weeks: neither fee is suggested again (a stop is per suggested expense).
- [ ] Settings → Tags → "Suggested tags from a payee" → "Most used tag only": each ghost row shows
  one tag; "Most common combination": the exact set used most often.
- [ ] A fee in USD (a foreign currency with online rates): ＋ saves it with today's rate; offline
  and without a saved rate, ＋ opens Add expense to type the rate.
- [ ] Sign in on two devices: a ✕ on one hides the row on the other after a sync
  (`akon-money:usually-next-dismissals:v1`).
- [ ] Largest font size: the amount, ✕ and ＋ move to a second line; nothing is cut.

## History filters and grouping

- [ ] Type in "Search notes and tags…": results update about 300 ms after you stop typing; clearing
  the search updates immediately. A search with no hits shows "No expenses match" + **Clear filters**.
- [ ] **Filter** sheet → **Period**: All, This month, Last month, 3 months, Custom (**Pick dates**
  range picker). The button reads "Show N expenses" and N matches the list.
- [ ] **Tags** shows the tag field ("All tags" + **＋ Choose tags**). Tap it: "Filter by tags"
  opens the same picker as the editor, with "Tap a tag: ✓ only these → ✕ hide these → off". Tap a
  row once = blue ✓, twice = red ✕ (the chip's name struck through), a third time = off; the list
  and "Show N expenses" follow each tap. **Done** returns to the filter, where the field shows the
  chips and "Blue ✓ = only these · Red ✕ = hide these"; ✕ on a chip turns that tag off. Active
  filters show as chips; each chip's "Remove filter" drops it. Rotate the phone with tags chosen:
  they stay.
- [ ] **Amount** range slider limits rows to the chosen range (chip `₱a – ₱b` or `₱a+`).
- [ ] **Sort** Newest/Oldest/Highest/Lowest reorders the list.
- [ ] **Group** Month: summary rows (label, expense and day counts, a bar, total, chevron) under a
  card with the filtered total; transfers stay out of the totals. Tap a Month row: a date chip
  appears and the list shows Week rows; tap a Week → Day rows; tap a Day → that day's expenses.
  Back or the chip's x steps up one level each time.
- [ ] **Group** None (default): day headers with totals. With **Tap date headers to filter** on
  (Settings), a day header shows a filter icon and tapping it filters to that day; with it off,
  headers do nothing.
- [ ] On a long list, drag the fast-scroll thumb on the right edge: a bubble shows
  "<Month Year> · <month total>" and the list jumps to that month.
- [ ] Device time zone: with the device on Asia/Manila, add an expense dated today at 00:30
  (**Group** None). In system Settings set the zone to America/New_York, then reopen History (or
  pull a filter chip off and on): the expense moves under the previous day's header, and a
  **Custom** period of that previous day lists it, while one of today does not. **Home** Calendar
  shows it on the previous day too. Set the zone back to Asia/Manila: it returns to today. Old
  rows stored in UTC (from the Tauri app) that were spent 00:00–07:59 Manila time sit on their
  Manila day, not the day before.

- [ ] **Month chart range** (D-96): on a month card's chart, tap a day: the card shows that day's
  date, total and expenses. Drag across days: a band marks the range, the header reads "<start> –
  <end> · N days" with the range total, and future days are never included. Drag a handle to move
  only that end; tap outside the band or the x to clear it. Rotate the phone: the range stays. The
  range works the same with **Chart bar taps** set to Include / exclude.

## Keyboard (D-98)

- [ ] Open Add, the full form, the tag picker, History search and the Tags icon picker, and focus a
  text field: the field, the list and the buttons stay above the keyboard; the last list row can be
  scrolled into view.

## Home

- [ ] **Pace** page: "Spent so far · day D of N", change vs last month ("vs. <Month> at day D"),
  "On pace for ₱…" and "<Month> total ₱…". With no prior month: "Nothing last month to compare with".
- [ ] "Where it went" on the Pace page groups by **Group spending by** (Tags by default), like the
  Breakdown page, and follows the Breakdown toggle while Home stays open; the **Insights** link opens
  Insights.
- [ ] **Breakdown**: groups by Tags by default; % vs average rows, the
  "% = vs. your average …" footnote, "Biggest this month".
- [ ] **Calendar** page: tap a day to list its expenses; long-press a day opens Add dated that day.
  Swipe left/right on the grid (or the chevrons) moves to the next/previous month; the title updates.
- [ ] **Calendar drag** (D-94): drag the grid slowly sideways: it follows the finger with the
  neighbor month beside it; let go past about a third of the width (or fling) and it springs to that
  month, let go earlier and it springs back; where there is no neighbor month it only stretches a
  little. A month with a different number of week rows changes height smoothly.

## Insights

- [ ] Tabs **Overview**, **Categories**, **Trends**, **Days**, **Reports** all load with fixture data.
- [ ] Period chips All, This month, Last month, 3 months, 12 months, Custom ("Choose dates"). The
  period line under the chips matches; **All** starts at the first expense.
- [ ] **Overview**: Spent / Expenses / Per day / Median and Highlights (tap → drill-down).
- [ ] **Categories**: switch Category/Tag; tap a row → "<name> · <period>" drill screen with "% of
  spending · … · avg …", tag chips, the expense list, and **Open in History** (History filtered to it).
- [ ] **Trends**: "Monthly totals" bars; tapping bars narrows the whole Insights period to the chosen
  months ("<Month> · selected"); **Clear** resets. "Daily spending" shows Daily / 7-day / 30-day lines.
- [ ] **Days**: "By weekday" bar taps filter "Top days" and "Top transactions"; tap a top day → History
  for that day; tap a "Spending tiers" row → drill → **Open in History** applies the amount range;
  "Streaks and gaps" rows open History for that span.
- [ ] **Reports**: "Lifestyle inflation", "Projection and year-end", "Compare tags" and "Unusual
  spending" are live, each with a summary line ("Next month ₱… – ₱…", "Pick tags to compare" or
  "<tag> vs <tag>", "Nothing unusual lately" or the count this month); Momentum and Impulse are
  live too (see their sections), and so is Scenarios; no row shows "Coming soon" any more.

## Projection and year-end

- [ ] With no expenses: "Projections need some spending first. Add a few expenses and come back."
- [ ] **Next month**: "Projection for <month>", a ₱low – ₱high range and "Central estimate ₱… · ±N%
  vs 3-month average"; **Weighted** / **Trailing avg** / **Linear** change the numbers and stay
  picked after leaving and reopening the screen (the old app's method key).
- [ ] Fan chart (actual, projection, likely range), "Per-category projections" with "new peak" pills.
- [ ] **Record current**, then (after that month ends) "Projection accuracy" pairs the recorded
  projection with the actual total; recording the same month and method again replaces it. Amounts
  show whole units of the main currency (switch the main currency to JPY: no decimals, no ×100).
- [ ] **Year-end** tab: "At current pace you'll end <year> here.", the projected total, "Spent so far",
  a Below / Near / Above last year light (or "No last year to compare"), the year-to-date pace chart,
  "Category projections vs last year" and "Month by month".
- [ ] At 200% text (system font size) the method toggle turns into a list and nothing is cut.

## Compare tags

- [ ] With fewer than two tags: "Pick two or more tags above to compare them." **Add tags** opens
  "Tags to compare"; the picked tags and the period (the Insights period chips, Custom with its range dialog) stay after
  leaving and reopening the screen.
- [ ] Rows rank the tags by total: "₱… avg · N expenses · N% share"; the share note says shares can
  add up past 100%. A chip's x removes that tag.
- [ ] "Monthly trend": tap or drag across the chart to see each month's amounts; the axis shows
  whole currency units, not minor units. Rotate the phone: the scrubbed month stays.

## Unusual spending

- [ ] **Unusual expenses** tab: rows newest first with Notable / Unusual / Extreme, "N× your typical
  <tag> · median ₱…" and the note; **Show more** / **Show less**. "Unusual rate by month" with its
  baseline, and "Where they cluster" (tag × month grid).
- [ ] **Spikes** tab: Spike / Fresh return / Fresh spike rows ("N× the 30-day median (₱…)"),
  "Rare" marks, and "Comebacks" lanes with red return dots.
- [ ] An empty range: "No spending in this range. Widen the range or add expenses that aren't transfers."
- [ ] An expense that needs a date (More → Needs a date) is not counted in any report until it is dated.

## Momentum

- [ ] Insights → Reports: **Momentum** is a live row (not Coming soon) with "After a big buy you
  spend 1.3× a normal week", "Needs 4 big purchases to tell · N so far", "No big purchases yet" or
  "Needs some spending first".
- [ ] The report opens on **All**; changing the period reloads it. The verdict card shows the pill
  (▲ Busier / ▼ Quieter / ≈ About the same / Not enough yet), the ratio, the gauge mark sliding into
  place, "Based on N big purchases…" and "Big = ₱X or more (Auto)" with **Adjust**.
- [ ] Each big purchase shows a 15-day strip (7 before, the purchase marker, 7 after) whose bars grow
  in; a purchase from the last 7 days says "Still counting · d of 7 days" with empty future days and
  is not in the average; another big buy in the week after shows ◆ and "another big buy after".
- [ ] Tapping a purchase opens the sheet: the 15-day chart with the normal-day line, 7 days before,
  7 days after ("so far" while counting), Normal week, Week after vs normal, the other big buys, and
  **Open expense** opens that expense in the editor.
- [ ] Scrolled: "How the week after compares" (six bins, labels like "under 0.5×" and "2.0× or more")
  and "By tag" around the 1× line.
- [ ] ⚙ → **Adjust Momentum** (⚙ is off while the report loads or shows an error): Auto shows "Right
  now that is ₱X", the Amount field shows it grouped ("₱2,000") and Done works at once; Custom amount
  hides the Auto note, an empty field or 0 shows "Enter an amount above ₱0", letters show "Enter an
  amount like 245 or 120+35*2" and a huge number "Amount is too large", each with Done disabled;
  "That makes N big purchases" follows the draft after a short pause in typing. **Leave out these tags** opens the shared tag picker, and the chosen tags show as the same
  chips as in the picker (tag icon circle, name, ✕). Done reloads the report; Reset to defaults
  returns to Auto with no tags.
- [ ] A purchase with a left-out tag (for example Rent) is no longer listed, but the days around
  other purchases and the normal week still count it.
- [ ] Settings → General → **Reports → Momentum** shows the current settings ("Auto, no tags left
  out" or "₱2,500 or more, 2 tags left out") and opens the report with Adjust open.
- [ ] Export a `.db` backup, change the Momentum settings, restore the backup: the earlier settings
  and left-out tags come back. Rename a left-out tag: it stays left out. Change a left-out tag's
  ID in the tag editor: it stays left out under the new ID. Delete a left-out tag, then create a
  new tag (it may get the same ID): the new tag is not left out, and Settings counts only the
  chips Adjust shows.
- [ ] After changing the main currency, a custom amount reads as Auto until it is entered again.
- [ ] An empty period shows "No big purchases yet" with **Adjust**; a failing load shows the error
  screen with **Retry**, and the Reports row shows its own **Try again**. 200% text and the light
  theme keep every amount and label readable.

## Impulse

- [ ] Insights → Reports: **Impulse** is a live row (not Coming soon) with "41% of purchases were
  small extras this month" (or "… in October were small extras" when this month has no spending)
  or "Needs some spending first"; it loads only once Reports opens.
- [ ] The report opens on **All**; changing the period reloads it. The headline card shows
  "November so far" (only for the current month), the rate, the total, "N of M purchases", the
  average, the trend pill (▲ N pts / ▼ N pts / ≈ Flat / No earlier month), "Up from 39% in
  October. Mostly Coffee and Snacks." and "Small = ₱150 or less (Auto · 7 tags)" with **Adjust**.
  On **This month** the trend still compares with last month. A Custom range from mid-March to
  mid-April counts only those days in the April headline, the bars, the top tags and the weekdays.
- [ ] On a fresh install (no saved Impulse settings) the tags are Coffee, Snacks, Eating Out, Fun,
  Gadgets, Clothes and Gifts if they exist; an expense tagged Lunch + Coffee counts as a small
  extra.
- [ ] Top tags, the monthly bars (last 12; month labels are full names or three letters, never one
  letter, and thin out on a narrow screen or at 200% text) and the weekday bars grow in; tapping a
  bar shows "October: 39% · 18 of 46 purchases · ₱1,712.34", tapping it again clears it.
- [ ] The heatmap cells fade in; tapping a cell shows "Saturday evening · 13 small extras ·
  ₱1,465.49" with an outline; an expense saved without a time (a date-only row, for example from
  an old backup or a CSV import) is not in the heatmap, the note "N without a time are left out
  here" appears, and it still counts in the headline and weekday bars.
- [ ] ⚙ → **Adjust Impulse** (⚙ is off while the report loads or shows an error): Auto shows "Auto:
  the smallest 35% of all your purchases, rounded to ₱50, between ₱50 and ₱1,000. Right now that is
  ₱X" and the same Auto in every period; Custom amount checks the field like Momentum ("Enter an
  amount above ₱0"); removing every tag shows "Choose at least one tag" and Done is off; "That
  makes N small extras in November (X% of purchases)" follows the draft; **Add tags** opens the
  shared tag picker and the chips match it; Reset to defaults returns to Auto and the default tags
  without saving; Done saves and reloads.
- [ ] Settings → General → **Reports → Impulse** shows "Auto, default tags" before the first save,
  then "Auto, 7 tags" or "₱150 or less, 3 tags", and opens the report with Adjust open; after a
  process kill with Adjust open, it is still open once, not again after closing.
- [ ] Export a `.db` backup, change the Impulse settings, restore the backup: the earlier settings
  come back. Rename a chosen tag: it stays chosen. Change a chosen tag's ID in the tag editor: it
  stays chosen under the new ID. Delete a chosen tag, then create a new tag (it may get the same
  ID): the new tag is not chosen. Delete every chosen tag: Impulse returns to the default names.
- [ ] After changing the main currency, a custom amount reads as Auto until it is entered again.
- [ ] At 200% text the weekday values move under their bars and every bar starts and ends at the
  same x; the heat headers read Night / Morn. / Aft. / Eve. and the legend never starts a line with
  "·". A selected month keeps its label even when the labels are thinned.
- [ ] A period without spending shows "No spending in this period"; no spending at all shows "No
  spending yet"; a failing load shows the error screen with **Retry**, and the Reports row shows
  its own **Try again**. 200% text and the light theme keep every amount and label readable.

## Scenarios

- [ ] Before installing, note the saved what-ifs the old app left (`akon-money:metrics:saved-scenarios:v1`,
  for example "Less eating out"). After installing, they appear on the Scenarios home with the
  same names and rules; open one, change nothing, go back: no question is asked, and a `.db`
  export still holds the value byte for byte.
- [ ] Insights → Reports: **Scenarios** is a live row with "Try what-ifs on ₱X a year", "Needs
  some spending first" or "Needs a complete month first"; it loads only once Reports opens.
- [ ] Home reads "You spend ₱X a year"; the yearly amount does not change while you add expenses
  this month (the baseline uses complete months) and moves on the first of the next month.
- [ ] **New what-if** → **Pick from suggestions**: each preset shows its savings, or is dimmed with
  a reason (no flexible tags, no spending last year, already at last year's pace, no purchases of
  ₱2,000 or more, saves nothing). Trim and Pause pick only Coffee, Snacks, Eating Out, Fun,
  Gadgets, Clothes, Gifts or Shopping; no preset ever pauses or zeroes Rent.
- [ ] **I want to save ₱__ a year**: typing updates the proposal live; "Leave bills and rent alone"
  is on and keeps Rent and bill tags out; a too-large target says how far the tags go; a bad
  amount shows the error and Create is off. **Start from scratch** opens an empty what-if.
- [ ] Editor: tapping a tag opens the sheet below the sticky bar, which stays readable; Spend less
  (chips and the 5 % slider), Set a monthly limit (the field takes 0 and any amount; the slider
  reaches 120 % of the month in ₱100 steps) and Pause for a while (1–12 months) update "This tag:
  ₱A → ₱B a month · saves ₱C a year", the sticky numbers (they count up or down) and the row's bar
  over its ghost bar; the changed tag slides up into "Changed". Remove change and Done close the
  sheet; dragging it down closes it too.
- [ ] ⋮ → **Add suggestions** / **Save a set amount** add only tags you have not changed; the
  snackbar says "N tags added, M kept yours" and **Undo** restores your changes.
- [ ] The title (tap to rename) shows the unsaved dot until **Save**; saving under the name of
  another saved what-if asks first ("Replaces the saved one") and replaces it in place. Back with
  unsaved changes asks Keep editing / Discard / Save.
- [ ] The sticky bar opens **Details**: savings a year, by tag (bars grow in), "If you put it aside"
  (the line draws; ⚙ sets 0–12 % and 5 / 10 / 20 years, saved only on Done; Reset to defaults
  returns to 6 % and 10 years) and the goal: entering a goal and a monthly set-aside shows "At your
  current pace" and "With this what-if … sooner"; leaving and reopening keeps both amounts.
- [ ] Rename a tag that a saved what-if uses: the what-if shows the new name. Delete such a tag: the
  rule stays with "No recent spending under this tag, so this change does nothing" and can be
  removed. A saved what-if made in the old app with two rules for one tag reads "2 changes
  combined" until that tag is changed.
- [ ] Save a goal, switch the main currency, open Scenarios, switch back: the goal is still there.
- [ ] Open a saved what-if, change a tag, then rename that tag in Tags (also with a renumber): back in
  the editor the row shows the new name and Save keeps it.
- [ ] At 200 % text the tag sheet's live line and Done stay on screen without scrolling.
- [ ] Delete two what-ifs quickly: each snackbar's **Undo** brings back the one it names. A delete's
  Undo after a merge in the editor leaves the merge alone. The limit field shows "7,000", refuses
  "-500", "abc" or "." with its own message (Done off) and takes "0".
- [ ] Home: ⋮ → Rename and Delete work at once; Delete has **Undo**. After a process kill in the
  editor (with the tag sheet open), the what-if, its unsaved changes and the sheet come back.
- [ ] Restore a backup with a zero-amount row in an old month: Scenarios' yearly amount and window
  do not change because of it. In every theme preset (light and dark, pure black on and off) the
  green savings and amber warning texts stay easy to read.
- [ ] Settings → General → **Reports → Scenarios** reads "Default growth, default length" (then
  e.g. "6.5% a year, 20 years, goal ₱200,000") and opens Scenarios with Adjust open, once.
- [ ] No spending shows "No spending yet"; spending only this month shows "No complete month yet";
  a failing load shows the error screen with **Retry**, and the Reports row its own **Try again**.
  200% text and the light theme keep every amount and label readable.

## Report errors

- [ ] If a report cannot load (a storage failure), the screen shows the error screen with **Retry**.
  On Insights → Reports, a preview that cannot load shows the error message in red and **Try again**
  in its own row only; the other rows and the other Insights tabs keep working.
  A refused **Record current** (for example over a damaged recorded-projections value, which is
  left as it was) or tag or period change shows a snackbar with the catalog message, never an
  English error text.

## Lifestyle inflation

- [ ] After a v6/v7 fixture restore, the screen asks "Use your saved income (₱45,000 → ₱52,000)?"
  with **Choose months** / **Dismiss**. **Choose months** asks "When did these start?"; a first month
  after the second shows "The first month must come before the second."
- [ ] **Add income change** → "Starts in" (with Previous/Next year) and "Monthly income"; `0` shows
  "Enter an amount above zero." Saved steps list as "From <month>" / "₱… / mo"; tap one to edit or **Delete**.
- [ ] A change too recent shows "Not enough data yet" / "… N more months to go."
- [ ] With two valid steps: "Since your raise in <month>", share of the raise, a tier (Excellent …
  Overshoot), the "Monthly spending" chart with the marker, and the before/after averages.

## Tags and categories

- [ ] **More → Tags**: rows show `#id · N uses` (transfers: "not counted as spending"). **New tag**:
  empty Name → "Name is required"; set Category (or **New**), Color, Icon, **Save**.
- [ ] Edit a tag: **Icon** opens "Icon for <name>" with search and groups; **Reset** returns
  to "Automatic (from the category)". **Color** offers Grid / Spectrum / Sliders, a Hex field (bad
  value → "Use a color like #2B6FF0") and a **Recent** section of recently used colors. Changes show
  on rows in History.
- [ ] Drag a tag by its "Drag to reorder" handle; the new order shows on the Tags screen and
  persists after restarting the app (the tag picker still sorts tags by name).
- [ ] **Delete tag** on a used tag says how many expenses use it; then "Deleted “<name>”", expenses stay.
- [ ] **Categories** → **Rename** a category ("Its tags move to the new name."); a duplicate name →
  "That category already exists". **Delete** moves its tags to the named fallback category.

## Currency and rates

- [ ] **Settings → Currency → Main currency**, pick USD → "Switch to USD?" → **Switch**. Progress
  shows "Looking up the rates it needs…", "Fetched X of Y daily rates", "Saving…", then
  "Main currency is now USD · N expenses recalculated". Switching back to PHP restores peso totals.
- [ ] With **Online exchange rates** off (or airplane mode), switching to a currency needing new rates
  shows "Can't switch to … yet" listing the missing days and reason; nothing changes.
- [ ] **Currencies in the Add sheet**: choose a few, **Save**; they appear first in the Add sheet's
  currency picker, with the main currency always present.
- [ ] **Saved rates** lists "USD → PHP" with date, rate and source ("ECB", "ECB, pending", "manual").
- [ ] Offline, add an expense in a currency with no stored rate for that date: "No exchange rate yet ·
  tap to enter it" → "Rate for …" with "No online rate available right now." and "Last used" if
  any → enter a rate, **Use rate**, **Save**. Saved rates shows it as manual.
- [ ] Online, add a USD expense dated today before ECB publishes (or on a weekend): the conversion line
  ends with "· rate pending", the row shows "rate pending", Saved rates shows "ECB, pending".
- [ ] Next day, online: force-stop and reopen the app (refresh runs on foreground, at most once a day
  per app run). The pending row loses its marker and its main amount uses the official ECB rate;
  offline, reopening leaves it pending without an error.

## CSV

- [ ] On Backup, **Export CSV…** reads "Filters, presets, preview and sharing" (no size). It opens
  the "Export CSV" screen on **Spreadsheet** and **This month**; the
  preview shows the header and three rows, and **Save N rows · size** matches the month's count.
- [ ] Each preset changes the preview's header: **Re-importable** (amount_minor … main_currency_code,
  amounts in minor units, full timestamps), **Main currency only** (spent_at, notes, tags,
  main_amount_minor). Change any column or format option: the chip moves to **Custom**.
- [ ] **Last month**, **This year**, **All time** and **Custom…** (a date range) change the count;
  the rows are on the dates History shows them on in the device zone.
- [ ] **Tags** field → "Filter by tags": ✓ one tag keeps only rows with any ✓ tag; ✕ another drops
  every row with it. **Currency** (shown with more than one currency in use): USD keeps only USD rows.
- [ ] **Columns**: untick, drag ≡, ⋮ **Move up** / **Move down**, and ✎ rename a header ("Rename
  header", empty = the default): the preview follows. With TalkBack, a column row offers the actions
  "Move up" and "Move down". Untick every column: "Choose at least one column." and both buttons are off.
- [ ] **Format**: **Amounts as 1234.50**, **Date only**, **Tag numbers instead of names**, and
  **Separator** Semicolon or Tab change the preview; a note with the separator is quoted.
  **Main currency only** writes `main_amount` as 1234.50; with **Amounts as 1234.50** off it writes
  `main_amount_minor` in minor units.
- [ ] Export **Re-importable** with Semicolon and with Tab, delete the rows and **Import CSV…** each
  file: every row comes back. With **Main currency only** chosen, **Columns** shows
  `header: main_amount` for Main amount; with **Amounts as 1234.50** off, `main_amount_minor`. The same for **Spreadsheet** with main-currency rows.
- [ ] With TalkBack in the tag field or "Filter by tags": a ✓ chip or row reads "Only these", a ✕
  one "Hidden", an unpicked row "Not selected".
- [ ] **Save as preset** → name "Taxes" → "Preset “Taxes” saved"; a **Taxes** chip appears and
  brings the same columns back after another preset; **Delete preset** removes it. On a second
  signed-in device the preset appears after a sync.
- [ ] **Save N rows · size** saves `akon-money-<today>.csv` → "CSV exported · <size>"; the file
  matches the preview and the count.
- [ ] The share icon (left of Save, 48 dp; TalkBack reads "Share") opens the Android share sheet with `akon-money-<today>.csv` (e.g. to Drive or
  email); the receiving app can read it. Share again: only the newest file stays in the app cache
  (`adb shell run-as com.wineff.akonmoney.next ls cache/csv-share` lists one file). Force-stop and
  reopen the app: the folder is empty.
- [ ] No filter, **Custom** with every default column (all ticked, defaults order) and commas: the
  file equals an export made with the previous release.
- [ ] With **Date only** on, an expense from the old app spent 00:00–07:59 Manila time
  (stored in UTC) exports under the same date History shows it on, not the day before.
- [ ] Import a file with header `amount_minor,spent_at,tags,notes` and two rows, one with a new tag
  name (e.g. `125.50,2026-01-05,"Coffee, Brand New Tag",test`): "Imported 2 expenses, created 1
  tag". The new tag exists in **Tags**; existing names match case-insensitively.
- [ ] Import a file with an unknown numeric tag ID or a bad date: an error is shown and no rows are
  added (all or nothing).
- [ ] The **Re-importable** preset ends with `exchange_rate`, `rate_source`, `rate_date`,
  `main_amount_minor` and `main_currency_code`. With one PHP, one USD and one JPY expense, export it
  with **All time**, delete the three expenses, and import the file: "Imported 3 expenses"; each row shows the
  same amount, currency, main amount and rate (Saved rates is unchanged).
- [ ] Turn the rate columns off, export, and import that file: an error `Line N: USD rows need an
  exchange rate; only PHP rows can be imported` is shown and no rows are added.
- [ ] In the file from the first check, change one USD row's `main_amount_minor` by 1 and import: an
  error `Line N: main_amount_minor … doesn’t match … from the exchange rate`; no rows are added.
- [ ] With debug logging on, the failed import above adds `error kind="validation"
  code="csv_main_amount_mismatch"` to the debug log, with no amounts and no file name.

## Sync and account (two devices)

Needs a build with `akon.syncServerUrl` and `akon.syncServerKey` set (the release workflow takes
them from the repository variables `AKON_SYNC_SERVER_URL` and `AKON_SYNC_SERVER_KEY`; the server's
runbook is `server/selfhost/README.md`, the Worker's `server/cloudflare/README.md`) and the server
running. Use the phone (A) and a second device or the emulator (B). Before
the first sign-up on the phone, export a `.db` backup from **Backup and restore**.

- [ ] A build without the two properties: **More → Sync and account** reads "Not available in this
  build"; the page says "Sync isn’t available in this build" and nothing contacts a server.
- [ ] On A, **More → Sync and account** reads "Off · your data stays on this phone"; the page shows
  **Create account** and **Sign in on this device**, and **What the server can see** opens the
  privacy cards.
- [ ] **Create account**: the meter shows "Too short" with the characters still needed, "Too common"
  for `password1234567`, then "Fair" or "Strong" with the offline guessing time; **Create
  account** stays disabled below Fair and while the confirmation differs ("Passphrases don’t
  match"). Typing stays smooth while the meter updates.
- [ ] After **Create account**, the **Recovery key** page shows 11 groups of 5. A screenshot is
  refused (or black), and so is the recents thumbnail. **Print or PDF** opens the system print
  dialog with the account and server on the sheet; **Copy** works and the clipboard is empty a
  minute later. Back asks "Leave without confirming?".
- [ ] **I’ve stored it**, type a wrong last group: "That isn’t the last group. Check your copy."
  Type the right one: "Encrypting and uploading your data", then "Your data is backed up" with
  the privacy cards; **Done** shows "Up to date" and this phone in Devices.
- [ ] With developer option **Don’t keep activities** on, create an account on a fresh install and
  leave the app while the key shows: coming back shows "Your recovery key wasn’t saved" and asks
  for the passphrase (no passphrase or key is filled in); **Make a new recovery key** shows a new key.
- [ ] On B with some data, **Sign in on this device** with A’s account: "Replace this phone’s data?"
  → **Replace and sign in** → "Your data is on this phone" naming
  `akon-money-before-sign-in-<date>.db`, which **Backup and restore → Automatic backups** lists
  with its size; **Export** saves a copy, **Delete** asks first.
- [ ] A wrong passphrase reads "Wrong account name or passphrase" with the recovery hint below it.
- [ ] Add an expense on A: within a minute B shows it (or tap **Sync now** on B). Edit it on B:
  A shows the edit.
- [ ] Airplane mode on A, add two expenses: More reads "2 changes waiting to sync" and the page
  "2 changes waiting"; **Sync now** says why it failed. Turn the network on: they reach B.
- [ ] Both offline, edit the same expense on A then on B; both online: both phones end with B’s edit.
- [ ] On A, remove B with **No longer used** and the passphrase: B leaves the list. On B the page
  reads "Sync paused" → **Sign in again** → the offline changes summary ("N changes made offline
  were kept").
- [ ] On A, remove B again with **Lost or stolen**: keys rotate and a new recovery key is shown and
  confirmed. B shows "Your account’s keys changed" until it signs in again.
- [ ] **Change passphrase** with **Also sign out other devices**: B is paused and signs in with the
  new passphrase; without the box B keeps syncing.
- [ ] **Forgot passphrase?** on B with the recovery key: a typo is caught before anything is sent;
  a new passphrase then offers **Rotate keys**, **Make a new recovery key** or **Keep my recovery key**.
- [ ] On A (signed in), restore the backup exported at the start: the dialog adds "You’re signed in
  to sync, so restoring replaces the data on all your signed-in devices." After **Restore**, B
  shows the restored data.
- [ ] Change the main currency on A while a rate cannot be fetched: the status card counts the
  expenses that wait for a rate, and Home totals leave them out.
- [ ] **Sign out of this device** on B with an unsynced change: the dialog warns that it won’t reach
  the other devices; the data stays on B and More reads "Off".
- [ ] **Delete account** on A needs `DELETE` and the passphrase; B then shows "This account was
  deleted" → **Keep the data on this phone** → signed out, data intact.
- [ ] **About** lists curve25519-dalek, subtle (BSD-3-Clause) and the SecLists passwords blocklist
  (MIT); tapping one shows its notice.
- [ ] Signed out, **Settings → General** shows a **Sync** group with one row, **Sync and account**,
  which opens the sync page; a build without a server shows no Sync group.
- [ ] Signed in on A, the status page's **This device → Sync schedule** reads "Checks every hour" and
  opens **Sync** settings with: Sync when the app opens on, Background check Every hour, Upload
  after an edit After 10 seconds, Use mobile data on, Only while charging off.
- [ ] Set **Use mobile data** off and **Only while charging** on: the status page reads "Checks every
  hour · Wi-Fi only · While charging". On mobile data, unplugged, add an expense on A: it waits
  (the status page counts it); plug in on Wi-Fi: it reaches B. **Sync now** still runs at once.
- [ ] **Upload after an edit → Right away**: an edit on A reaches B within seconds; **Only on Sync
  now**: it waits until **Sync now**. **After 1 minute**: about a minute.
- [ ] Edit on B, then open A from the launcher (not from recents within a minute of its last sync):
  A shows B's edit without **Sync now**. Turn **Sync when the app opens** off: reopening A no
  longer syncs on its own. Switching apps back to A within a minute of a sync does not sync again.
- [ ] Up to date with the defaults, the status card reads "Checks every hour · uploads 10 seconds
  after an edit." With **Background check → Off** and **Upload after an edit → Only on Sync now**
  it reads "Syncs when the app opens and when you tap Sync now." (with **Sync when the app opens**
  off: "Sync runs when you tap Sync now."), and an edit waiting reads "They sync when you open the
  app or tap Sync now." Nowhere does it say changes sync on their own. With **Only on Sync now** and
  a background check on, a waiting edit reads "They sync with the next check or when you tap Sync
  now." With **Use mobile data** off or **Only while charging** on, every card text except the Sync
  now-only one ends with "Automatic syncs wait for Wi-Fi." (or "… until the phone is charging.",
  "… for Wi-Fi and charging."), and so does the first sync's done page.
- [ ] With **Background check → Off**, **Sync when the app opens** off and **Only on Sync now**, add
  an expense on A, then set **Upload after an edit → Right away**: it reaches B without another
  edit or **Sync now**.
- [ ] **Background check → Off**: A no longer syncs in the background (leave it closed for over an
  hour, then check B's edit is not on A until it is opened); set it back to **Every 15 minutes**:
  background syncs resume (`adb shell dumpsys jobscheduler` lists the periodic job with a 15-minute
  interval).
- [ ] Change the schedule on A: B's schedule stays as it was (the setting never syncs). Restoring a
  `.db` backup on A brings back the schedule saved in it (only on A); it takes effect the next time
  the app opens.
- [ ] Upgrade from 0.8.1 while signed in: without opening Settings, the background check runs
  every hour (it was every 6 hours before) after the first app open.
- [ ] Large text (font size at the largest step): the sync pages, the recovery key and the meter show
  no clipped text.

## Self-hosted server

Needs `akon-sync` deployed on the home server (`server/selfhost/README.md`, "Deploy on NixOS"),
its tunnel hostname (written here as `sync.example.com`), and a release built with the repository
variables `AKON_SYNC_SERVER_URL` and `AKON_SYNC_SERVER_KEY`.

- [ ] On the server: `systemctl status akon-sync` is active and the journal shows `listening on
  127.0.0.1:8790 (registration: invite)`; `sudo -u akon-sync akon-sync check` prints `ok`.
- [ ] From another network: `curl -si https://sync.example.com/v1/head` answers `401` with
  `{"code":"Unauthenticated"}` and an `x-request-id`; the port is not reachable on the LAN
  (`curl http://<server LAN address>:8790/v1/head` fails).
- [ ] **Create account** with an empty invite field: "This server needs a valid invite code…"; with a typo
  (one character changed): the same message; with a code from `akon-sync-invite`: the recovery
  key page opens. `akon-sync invite --list` shows the code used by the new account id.
- [ ] The same code on B (another account name): "This server needs a valid invite code…".
- [ ] `sudo -u akon-sync akon-sync account` lists the accounts; a test account made with a fresh
  invite and removed with `sudo akon-sync account --delete <id>` is signed out on its phone at the
  next sync, its name can be used again, and its invite code is refused for good; afterwards
  `systemctl start akon-sync-backup` still succeeds (the command ran as the service user).
- [ ] With `registration = "closed"` (rebuild): **Create account** reads "This server isn’t taking
  new accounts…"; signing in on B with the existing account still works.
- [ ] Turn the server's Wi-Fi off, add an expense on A: More reads "1 change waiting to sync";
  turn it on: the change reaches B within a minute or with **Sync now**.
- [ ] `systemctl start akon-sync-backup`: a `sync-<time>.db` appears in `backupDir` (0600), and
  `akon-sync check --file` on it prints `ok`.
- [ ] `systemctl show akon-sync -p IPIngressBytes` shows a number (the BPF firewall is in force)
  or `[no data]` (expected on the target container: the loopback bind keeps the LAN out, and the
  connection bounds bound what apps on the phone can do). `systemctl show akon-sync -p
  LimitNOFILE` reads 320.
- [ ] The journal's request lines read `method=… route=… status=… ms=…` with no token, account id
  or invite.

## Debug log

- [ ] On a fresh install **Settings → Advanced → Debug logging** is off; **More → Debug log** shows
  "No entries yet. Turn on debug logging to record app activity."
- [ ] Turn it on: a `set_debug_logging enabled=true outcome=ok` entry appears at once; after using
  the app, more entries appear (no amounts, notes or names) and Advanced shows "N entries · size".
- [ ] **Export** saves `akon-money-debug.txt` → "Debug log exported". **Clear** → "Clear debug log?" →
  "Debug log cleared"; Clear is disabled when the log is empty.
- [ ] After a crash (Android 11+), with debug logging on: open the app again, then **Export** the
  debug log. It has one `ERROR app process_exit` line per crash, native crash or ANR since the last
  start: `reason="crash"` with `status=` and `exception=` and `root_cause=` (class names only,
  e.g. `java.lang.NoSuchMethodError`), `reason="crash_native"` with `signal=` (11 is SIGSEGV, 6 is
  SIGABRT), `reason="anr"` with `status=`, each with its own `at=` time. No message text, amount or
  note. Opening the app again adds no second line for the same crash.
- [ ] With debug logging off when the app crashes and on at the next start, that start still
  records the crash; while logging stays off nothing is recorded.

## Errors, time format and large text

- [ ] Times follow the phone's clock: with **Settings → System → Date & time → Use 24-hour format**
  on, rows, the Add sheet's time chip and the Edit form show `08:05`; with it off they show
  `8:05 AM`. Dates follow the phone's locale order (English (UK): `14 Nov`; English (US): `Nov 14`).
- [ ] With **Settings → Display → Font size** at the largest step, Home → Breakdown, Insights →
  Trends, More → Backup and restore and the Add sheet show no clipped text: Breakdown changes read
  in full (`+32%`), **Create backup** wraps onto two lines, the keypad's **Save** shrinks to fit one
  line, and only the Category / Tag toggle may end in "…". Buttons, toggles, keypad keys and
  icon-picker cells are at least 48 dp tall.
- [ ] If a screen's data cannot be read, it shows "Couldn’t load this screen" with **Try again**
  instead of closing the app. Backup and restore, More and Settings › Advanced keep their actions
  and show "Couldn’t load. Tap to try again." on the database line or the header instead; tapping
  it loads again. A setting that cannot be saved shows "Couldn’t save that change. Try again." and
  keeps its old value.
- [ ] No error shows raw technical text: restoring a file that is not a backup says "This file isn’t
  a backup the app can read"; saving a tag with a name another tag has says "A tag with that name
  already exists"; no message shows a `content://` address, a class name or "database error".

## Settings

- [ ] **Appearance**: Light / System / Dark, each preset (Default … Monochrome, Dynamic on Android
  12+), **Pure black dark mode**; the app recolors at once and keeps it after restart.
- [ ] **Home opens on** / **History opens on** (incl. "Last viewed") pick the start page after restart.
  **General → Week starts on** Sunday reorders the Home calendar columns and Week groups.
- [ ] **Repeat shows** First tag / Note changes what each "Repeat a recent one" item shows (the
  first tag's icon and name, or the note); **Group spending by** (first Where it went groups by,
  then Breakdown groups by) Tags / Categories sets the saved grouping of the Home
  **Breakdown** page and of the Pace page's "Where it went" card.
- [ ] **Chart bar taps** Include / exclude makes bar taps cycle include, exclude, off; Multi-select adds bars.
- [ ] **Insights monthly totals**: "Always the last 12 months" vs "Follow the selected period".
- [ ] **Expense rows**: Row style, Tag icons (Circle / Inside pills / Both / Off), Empty note text
  (No note / Empty / Custom…) update History rows. **Show transaction IDs** toggles `#id`.
- [ ] **Unusual days**: Red day threshold and Red days per month change red days in History Months
  and the Home calendar; **Off** removes them.
- [ ] **Tags → Editable tag IDs** shows an ID field in the tag editor; **Most-used tags in the Add
  sheet** changes how many chips the sheet shows.
