//! Printed dates and times (research-ocr.md §5.4): `YYYY-MM-DD`, `MM/DD/YYYY` (the Philippine
//! default), `DD/MM/YY` when the first number cannot be a month, `Mon DD, YYYY`, `DD-Mon-YYYY`;
//! and, for lists with one date per row, `Mon DD` and `DD Mon` without a year.

use std::sync::LazyLock;

use chrono::{Datelike, NaiveDate, NaiveTime};

use crate::pattern::{
    alt, ascii_letter, cap, chars, ci, digit, lit, lower_letter, one, opt, plus, rep, seq, space, star, Found, Pat,
};

/// Dates older than this many years before today's year are misreads.
const MAX_YEARS_BACK: i32 = 2;
const CENTURY: i32 = 2000;
const TWO_DIGIT_YEAR_MAX: i32 = 99;
const MONTHS_IN_YEAR: u32 = 12;
const NOON_HOUR: u32 = 12;
const MONTHS: [&str; 12] = ["JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC"];

const FIRST: usize = 0;
const SECOND: usize = 1;
const THIRD: usize = 2;

fn year_20xx() -> Pat {
    seq([lit("20"), rep(one(digit), 2, 2)])
}

fn one_or_two_digits() -> Pat {
    rep(one(digit), 1, 2)
}

/// `(20\d{2})\s?[-/.]\s?(\d{1,2})\s?[-/. ]\s?(\d{1,2})`
static YEAR_FIRST: LazyLock<Pat> = LazyLock::new(|| {
    seq([
        cap(FIRST, year_20xx()),
        opt(one(space)),
        one(|ch| "-/.".contains(ch)),
        opt(one(space)),
        cap(SECOND, one_or_two_digits()),
        opt(one(space)),
        one(|ch| "-/. ".contains(ch)),
        opt(one(space)),
        cap(THIRD, one_or_two_digits()),
    ])
});

/// `(?<!\d)(\d{1,2})[-/.](\d{1,2})[-/.](20\d{2}|\d{2})(?!\d)`
static YEAR_LAST: LazyLock<Pat> = LazyLock::new(|| {
    let separator = || one(|ch| "-/.".contains(ch));
    seq([
        Pat::NotPrev(digit),
        cap(FIRST, one_or_two_digits()),
        separator(),
        cap(SECOND, one_or_two_digits()),
        separator(),
        cap(THIRD, alt([year_20xx(), rep(one(digit), 2, 2)])),
        Pat::NotNext(digit),
    ])
});

/// `\b([A-Za-z]{3})[a-z]*\.?\s*(\d{1,2})\s*[,/]?\s*(20\d{2})`
static MONTH_NAME_FIRST: LazyLock<Pat> = LazyLock::new(|| {
    seq([
        Pat::Boundary,
        cap(FIRST, rep(one(ascii_letter), 3, 3)),
        star(one(lower_letter)),
        opt(lit(".")),
        star(one(space)),
        cap(SECOND, one_or_two_digits()),
        star(one(space)),
        opt(one(|ch| ",/".contains(ch))),
        star(one(space)),
        cap(THIRD, year_20xx()),
    ])
});

/// `(?<!\d)(\d{1,2})[- ]([A-Za-z]{3})[a-z]*[- ,]+(20\d{2})`
static DAY_FIRST: LazyLock<Pat> = LazyLock::new(|| {
    seq([
        Pat::NotPrev(digit),
        cap(FIRST, one_or_two_digits()),
        one(|ch| "- ".contains(ch)),
        cap(SECOND, rep(one(ascii_letter), 3, 3)),
        star(one(lower_letter)),
        plus(one(|ch| "- ,".contains(ch))),
        cap(THIRD, year_20xx()),
    ])
});

/// `\b([A-Za-z]{3})[a-z]*\.?\s*(\d{1,2})(?!\d)`, no year.
static MONTH_DAY: LazyLock<Pat> = LazyLock::new(|| {
    seq([
        Pat::Boundary,
        cap(FIRST, rep(one(ascii_letter), 3, 3)),
        star(one(lower_letter)),
        opt(lit(".")),
        star(one(space)),
        cap(SECOND, one_or_two_digits()),
        Pat::NotNext(|ch| ch.is_ascii_digit() || ch == ':' || ch == '.'),
    ])
});

/// `(?<!\d)(\d{1,2})[- ]([A-Za-z]{3})[a-z]*\b`, no year.
static DAY_MONTH: LazyLock<Pat> = LazyLock::new(|| {
    seq([
        Pat::NotPrev(|ch| ch.is_ascii_digit() || ch == '.' || ch == ','),
        cap(FIRST, one_or_two_digits()),
        one(|ch| "- ".contains(ch)),
        cap(SECOND, rep(one(ascii_letter), 3, 3)),
        star(one(lower_letter)),
        Pat::Boundary,
    ])
});

/// `(?<!\d)(\d{1,2}):(\d{2})(?::\d{2})?\s*(AM|PM)?(?![\d])`
static TIME: LazyLock<Pat> = LazyLock::new(|| {
    seq([
        Pat::NotPrev(digit),
        cap(FIRST, one_or_two_digits()),
        lit(":"),
        cap(SECOND, rep(one(digit), 2, 2)),
        opt(seq([lit(":"), rep(one(digit), 2, 2)])),
        star(one(space)),
        opt(cap(THIRD, alt([ci("AM"), ci("PM")]))),
        Pat::NotNext(digit),
    ])
});

/// `\d{1,2}[:.]\d{2}`: the line has a time (or something that reads like one).
static HAS_TIME: LazyLock<Pat> =
    LazyLock::new(|| seq([one_or_two_digits(), one(|ch| ":.".contains(ch)), rep(one(digit), 2, 2)]));

/// Lines whose dates are never the purchase date (permits, accreditation, validity).
static NOT_PURCHASE_DATE: LazyLock<Pat> = LazyLock::new(|| {
    alt([ci("PTU"), ci("ISSUED"), ci("SSUED"), ci("ISSUE"), ci("VALID"), ci("ACCRED"), ci("EXPIR"), ci("PERMIT")])
});

fn month_of(name: &str) -> Option<u32> {
    let upper = name.to_ascii_uppercase();
    MONTHS.iter().position(|month| *month == upper).and_then(|index| u32::try_from(index).ok()?.checked_add(1))
}

fn number(chars: &[char], found: &Found, group: usize) -> Option<i32> {
    found.text(chars, group)?.parse().ok()
}

fn unsigned(chars: &[char], found: &Found, group: usize) -> Option<u32> {
    found.text(chars, group)?.parse().ok()
}

/// A printed date is plausible when it exists, is not after today and is at most two years old.
fn plausible(year: i32, month: u32, day: u32, today: NaiveDate) -> Option<NaiveDate> {
    let date = NaiveDate::from_ymd_opt(year, month, day)?;
    (date <= today && year >= today.year().checked_sub(MAX_YEARS_BACK)?).then_some(date)
}

/// The dates with a year printed on one line, in the prototype's order, kept when plausible.
pub(crate) fn dated(text: &str, today: NaiveDate) -> Vec<NaiveDate> {
    let text = chars(text);
    let mut out = Vec::new();
    for found in YEAR_FIRST.all(&text) {
        let parts = (number(&text, &found, FIRST), unsigned(&text, &found, SECOND), unsigned(&text, &found, THIRD));
        if let (Some(year), Some(month), Some(day)) = parts {
            out.extend(plausible(year, month, day, today));
        }
    }
    for found in YEAR_LAST.all(&text) {
        let parts = (unsigned(&text, &found, FIRST), unsigned(&text, &found, SECOND), number(&text, &found, THIRD));
        if let (Some(first), Some(second), Some(year)) = parts {
            let year = if year <= TWO_DIGIT_YEAR_MAX { year.saturating_add(CENTURY) } else { year };
            let (month, day) = if first <= MONTHS_IN_YEAR { (first, second) } else { (second, first) };
            out.extend(plausible(year, month, day, today));
        }
    }
    for found in MONTH_NAME_FIRST.all(&text) {
        let month = found.text(&text, FIRST).as_deref().and_then(month_of);
        if let (Some(month), Some(day), Some(year)) =
            (month, unsigned(&text, &found, SECOND), number(&text, &found, THIRD))
        {
            out.extend(plausible(year, month, day, today));
        }
    }
    for found in DAY_FIRST.all(&text) {
        let month = found.text(&text, SECOND).as_deref().and_then(month_of);
        if let (Some(day), Some(month), Some(year)) =
            (unsigned(&text, &found, FIRST), month, number(&text, &found, THIRD))
        {
            out.extend(plausible(year, month, day, today));
        }
    }
    out
}

/// A date printed without a year ("Dec 28", "28 Dec"), in the latest year that keeps it on or
/// before today, and the chars it spans.
pub(crate) fn yearless(text: &str, today: NaiveDate) -> Option<(NaiveDate, usize, usize)> {
    let text = chars(text);
    let in_year = |month: u32, day: u32| {
        let this_year = NaiveDate::from_ymd_opt(today.year(), month, day).filter(|date| *date <= today);
        this_year.or_else(|| NaiveDate::from_ymd_opt(today.year().checked_sub(1)?, month, day))
    };
    let month_day = MONTH_DAY.all(&text).into_iter().find_map(|found| {
        let month = found.text(&text, FIRST).as_deref().and_then(month_of)?;
        Some((in_year(month, unsigned(&text, &found, SECOND)?)?, found.start, found.end))
    });
    month_day.or_else(|| {
        DAY_MONTH.all(&text).into_iter().find_map(|found| {
            let month = found.text(&text, SECOND).as_deref().and_then(month_of)?;
            Some((in_year(month, unsigned(&text, &found, FIRST)?)?, found.start, found.end))
        })
    })
}

/// The chars of every dated span on a line (with a year), to cut them out of a name.
pub(crate) fn dated_spans(text: &str) -> Vec<(usize, usize)> {
    let text = chars(text);
    [&*YEAR_FIRST, &*YEAR_LAST, &*MONTH_NAME_FIRST, &*DAY_FIRST]
        .iter()
        .flat_map(|pat| pat.all(&text))
        .map(|found| (found.start, found.end))
        .collect()
}

/// The chars of every clock time on a line (`10:15`, `7:45 PM`), to cut them out of a name.
pub(crate) fn time_spans(text: &str) -> Vec<(usize, usize)> {
    TIME.all(&chars(text)).into_iter().map(|found| (found.start, found.end)).collect()
}

pub(crate) fn has_time(text: &str) -> bool {
    HAS_TIME.found_in(&chars(text))
}

pub(crate) fn never_purchase_date(text: &str) -> bool {
    NOT_PURCHASE_DATE.found_in(&chars(text))
}

/// The first valid clock time on a line (`7:45 PM` → 19:45, `19:45:10` → 19:45).
pub(crate) fn time(text: &str) -> Option<NaiveTime> {
    let text = chars(text);
    TIME.all(&text).into_iter().find_map(|found| {
        let hour = unsigned(&text, &found, FIRST)?;
        let minute = unsigned(&text, &found, SECOND)?;
        let hour = match found.text(&text, THIRD).map(|half| half.to_ascii_uppercase()) {
            None => hour,
            Some(_) if hour == 0 || hour > NOON_HOUR => return None,
            Some(half) if half == "AM" => hour.checked_rem(NOON_HOUR)?,
            Some(_) => hour.checked_rem(NOON_HOUR)?.checked_add(NOON_HOUR)?,
        };
        NaiveTime::from_hms_opt(hour, minute, 0)
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn today() -> NaiveDate {
        NaiveDate::from_ymd_opt(2026, 12, 30).unwrap()
    }

    fn ymd(year: i32, month: u32, day: u32) -> NaiveDate {
        NaiveDate::from_ymd_opt(year, month, day).unwrap()
    }

    #[test]
    fn reads_the_printed_date_forms() {
        assert_eq!(dated("2026-12-28 19:45", today()), [ymd(2026, 12, 28)]);
        assert_eq!(dated("12/28/2026 7:45PM", today()), [ymd(2026, 12, 28)]);
        assert_eq!(dated("28/12/26", today()), [ymd(2026, 12, 28)]);
        assert_eq!(dated("Dec 28, 2026", today()), [ymd(2026, 12, 28)]);
        assert_eq!(dated("December 28 2026", today()), [ymd(2026, 12, 28)]);
        assert_eq!(dated("28-Dec-2026", today()), [ymd(2026, 12, 28)]);
    }

    #[test]
    fn drops_future_old_and_impossible_dates() {
        assert!(dated("12/31/2026", today()).is_empty());
        assert!(dated("01/02/2023", today()).is_empty());
        assert!(dated("02/30/2026", today()).is_empty());
        assert!(dated("TIN 000-123-456-000", today()).is_empty());
    }

    #[test]
    fn reads_dates_without_a_year_in_the_latest_past_year() {
        assert_eq!(yearless("Dec 28  GROCER", today()), Some((ymd(2026, 12, 28), 0, 6)));
        assert_eq!(yearless("31 Dec", today()).map(|found| found.0), Some(ymd(2025, 12, 31)));
        assert_eq!(yearless("MANGO 12.50", today()), None);
        assert_eq!(yearless("SAN MIGUEL 2", today()), None);
    }

    #[test]
    fn reads_clock_times() {
        assert_eq!(time("12/28/2026 7:45 PM"), NaiveTime::from_hms_opt(19, 45, 0));
        assert_eq!(time("19:45:10"), NaiveTime::from_hms_opt(19, 45, 0));
        assert_eq!(time("12:05 AM"), NaiveTime::from_hms_opt(0, 5, 0));
        assert_eq!(time("25:00"), None);
        assert!(has_time("10.30"));
        assert!(never_purchase_date("PTU No. FP122017 Date Issued 01/01/2020"));
    }
}
