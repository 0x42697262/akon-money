//! The note an imported row saves (decisions 8, 23, 26, 27): the row's own note ("CHKN ADOBO ·
//! 2 × ₱195"), after the optional "note for every row" ("Kusina Verde · CHKN ADOBO · 2 × ₱195"),
//! within the editor's 64 characters. Only the row's part is ever shortened, with "…".

use crate::money::render_short;

/// The separator between the parts of a note.
pub const SEPARATOR: &str = " · ";
/// The quantity sign of the quantity part ("2 × ₱195").
pub const TIMES: &str = " × ";
/// The longest note an expense can have, in characters after trimming: the one limit the store
/// validates against (`store::write::expenses`) and the receipt note shortens to.
pub const MAX_NOTE_CHARS: usize = 64;
const SEPARATOR_CHARS: usize = 3;
/// One character of the row's part and the "…".
const MIN_ROW_ROOM: usize = 2;
/// The longest "note for every row" that still leaves room for a shortened row part.
pub const MAX_SHARED_NOTE_CHARS: usize = MAX_NOTE_CHARS - SEPARATOR_CHARS - MIN_ROW_ROOM;
const ELLIPSIS: char = '…';
const MILLI: u64 = 1_000;
const MILLI_DIGITS: usize = 3;

/// A quantity in thousandths (`2` = 2,000; `0.534 kg` = 534).
pub fn format_quantity(milli: u64) -> String {
    let whole = milli / MILLI;
    let fraction = milli % MILLI;
    if fraction == 0 {
        return whole.to_string();
    }
    let digits = format!("{fraction:0width$}", width = MILLI_DIGITS);
    format!("{whole}.{}", digits.trim_end_matches('0'))
}

/// "2 × ₱195": the quantity part of a row note.
pub fn quantity_part(milli: u64, unit_minor: i64, exponent: u32, symbol: &str) -> String {
    format!("{}{TIMES}{}", format_quantity(milli), render_short(unit_minor, exponent, symbol))
}

/// The row's own note: its printed name, then the quantity part when there is one.
pub fn row_note(name: &str, quantity: Option<&str>) -> String {
    let name = collapse(name);
    match quantity {
        Some(part) if name.is_empty() => part.to_string(),
        Some(part) => format!("{name}{SEPARATOR}{part}"),
        None => name,
    }
}

/// Spaces collapsed and trimmed.
pub fn collapse(text: &str) -> String {
    text.split_whitespace().collect::<Vec<_>>().join(" ")
}

/// The note a row saves.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Composed {
    pub text: String,
    /// The row's part was shortened with "…" to fit (the review marks the row "note shortened").
    pub shortened: bool,
    /// The note fits in [`MAX_NOTE_CHARS`]; false only when the shared note alone leaves no room.
    pub fits: bool,
}

fn length(text: &str) -> usize {
    text.chars().count()
}

fn cut(text: &str, chars: usize) -> String {
    let kept: String = text.chars().take(chars).collect();
    format!("{}{ELLIPSIS}", kept.trim_end())
}

fn is_quantity_part(part: &str) -> bool {
    part.starts_with(|ch: char| ch.is_ascii_digit()) && part.contains(TIMES)
}

/// The row's part split before a trailing quantity part, kept whole when shortening.
fn split_quantity(row: &str) -> (&str, Option<&str>) {
    match row.rsplit_once(SEPARATOR) {
        Some((head, tail)) if is_quantity_part(tail) && !head.is_empty() => (head, Some(tail)),
        _ => (row, None),
    }
}

/// The saved note: `shared · row` (or either alone), the row's part shortened with "…" when the
/// whole is longer than [`MAX_NOTE_CHARS`]. A trailing quantity part stays whole while the name
/// before it has room; the shared part is never shortened.
pub fn compose(shared: &str, row: &str) -> Composed {
    let shared = collapse(shared);
    let row = row.trim();
    let prefix = if shared.is_empty() || row.is_empty() { shared.clone() } else { format!("{shared}{SEPARATOR}") };
    let whole = format!("{prefix}{row}");
    if length(&whole) <= MAX_NOTE_CHARS {
        return Composed { text: whole, shortened: false, fits: true };
    }
    let room = MAX_NOTE_CHARS.saturating_sub(length(&prefix));
    let (head, quantity) = split_quantity(row);
    if let Some(quantity) = quantity {
        let tail = format!("{SEPARATOR}{quantity}");
        let head_room = room.saturating_sub(length(&tail)).saturating_sub(1);
        if head_room > 0 {
            return Composed { text: format!("{prefix}{}{tail}", cut(head, head_room)), shortened: true, fits: true };
        }
    }
    let row_room = room.saturating_sub(1);
    if row_room > 0 {
        return Composed { text: format!("{prefix}{}", cut(row, row_room)), shortened: true, fits: true };
    }
    Composed { text: format!("{prefix}{ELLIPSIS}"), shortened: true, fits: false }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_row_note_carries_the_quantity_part() {
        assert_eq!(row_note("CHKN  ADOBO ", Some(&quantity_part(2_000, 19_500, 2, "₱"))), "CHKN ADOBO · 2 × ₱195");
        assert_eq!(row_note("BANANAS", Some(&quantity_part(534, 8_950, 2, "₱"))), "BANANAS · 0.534 × ₱89.50");
        assert_eq!(row_note("", Some("2 × ₱5")), "2 × ₱5");
        assert_eq!(row_note("ICED TEA", None), "ICED TEA");
        assert_eq!(format_quantity(1_500), "1.5");
    }

    #[test]
    fn the_shared_note_comes_first() {
        let composed = compose(" Kusina  Verde ", "CHKN ADOBO · 2 × ₱195");
        assert_eq!(
            composed,
            Composed { text: "Kusina Verde · CHKN ADOBO · 2 × ₱195".into(), shortened: false, fits: true }
        );
        assert_eq!(compose("", "ICED TEA").text, "ICED TEA");
        assert_eq!(compose("Kusina Verde", "").text, "Kusina Verde");
    }

    #[test]
    fn only_the_row_part_is_shortened_and_the_quantity_stays() {
        let shared = "Kusina Verde Restaurant and Cafe";
        let name = "GRILLED BONELESS CHICKEN INASAL WITH GARLIC RICE";
        let composed = compose(shared, &format!("{name} · 2 × ₱195"));
        assert!(composed.shortened && composed.fits);
        assert!(composed.text.chars().count() <= MAX_NOTE_CHARS);
        assert!(composed.text.starts_with("Kusina Verde Restaurant and Cafe · GRILLED"));
        assert!(composed.text.ends_with("… · 2 × ₱195"), "{}", composed.text);
    }

    #[test]
    fn a_long_row_note_alone_is_shortened_too() {
        let composed = compose("", &"A".repeat(80));
        assert_eq!(composed.text, format!("{}…", "A".repeat(63)));
        assert!(composed.shortened);
    }

    #[test]
    fn a_shared_note_that_leaves_no_room_is_kept_and_flagged() {
        let composed = compose(&"S".repeat(MAX_NOTE_CHARS), "ROW");
        assert!(!composed.fits);
        assert!(composed.text.starts_with(&"S".repeat(MAX_NOTE_CHARS)));
        let roomy = compose(&"S".repeat(MAX_SHARED_NOTE_CHARS), "ROW TEXT");
        assert!(roomy.fits && roomy.shortened);
        assert_eq!(roomy.text, format!("{} · R…", "S".repeat(MAX_SHARED_NOTE_CHARS)));
        assert_eq!(SEPARATOR.chars().count(), SEPARATOR_CHARS);
    }
}
