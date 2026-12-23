use chrono::{Datelike, NaiveDate};

pub const WEEKDAYS: [&str; 7] = [
    "Monday",
    "Tuesday",
    "Wednesday",
    "Thursday",
    "Friday",
    "Saturday",
    "Sunday",
];
pub const MONTHS_PER_YEAR: i32 = 12;
const DATE_FORMAT: &str = "%Y-%m-%d";
pub const MONTH_KEY_LENGTH: usize = 7;
const LEAP_YEAR_DAYS: u32 = 366;
const COMMON_YEAR_DAYS: u32 = 365;

pub fn parse_date(date: &str) -> Option<NaiveDate> {
    NaiveDate::parse_from_str(date, DATE_FORMAT).ok()
}

pub fn format_date(date: NaiveDate) -> String {
    date.format(DATE_FORMAT).to_string()
}

pub fn day_index_of(date: NaiveDate) -> i64 {
    (date - NaiveDate::default()).num_days()
}

pub fn date_from_day_index(index: i64) -> NaiveDate {
    let limit = if index < 0 { NaiveDate::MIN } else { NaiveDate::MAX };
    chrono::TimeDelta::try_days(index)
        .and_then(|delta| NaiveDate::default().checked_add_signed(delta))
        .unwrap_or(limit)
}

pub fn weekday_of(date: NaiveDate) -> &'static str {
    WEEKDAYS.get(date.weekday().num_days_from_monday() as usize).copied().unwrap_or_default()
}

pub fn month_of(date: &str) -> &str {
    date.get(..MONTH_KEY_LENGTH).unwrap_or(date)
}

pub fn month_index(key: &str) -> i32 {
    let mut parts = key.split('-').map(|part| part.parse::<i32>().unwrap_or_default());
    let year = parts.next().unwrap_or_default();
    let month = parts.next().unwrap_or_default();
    year * MONTHS_PER_YEAR + (month - 1)
}

pub fn month_from_index(index: i32) -> String {
    format!("{}-{:02}", index.div_euclid(MONTHS_PER_YEAR), index.rem_euclid(MONTHS_PER_YEAR) + 1)
}

pub fn add_months(key: &str, months: i32) -> String {
    month_from_index(month_index(key) + months)
}

pub fn month_range(first: &str, last: &str) -> Vec<String> {
    (month_index(first)..=month_index(last)).map(month_from_index).collect()
}

pub fn month_universe<'a>(dates: impl IntoIterator<Item = &'a str>) -> Vec<String> {
    let mut iter = dates.into_iter();
    let Some(first) = iter.next() else {
        return Vec::new();
    };
    let last = iter.last().unwrap_or(first);
    month_range(month_of(first), month_of(last))
}

pub fn days_in_year(year: i32) -> u32 {
    match NaiveDate::from_ymd_opt(year, 2, 29) {
        Some(_) => LEAP_YEAR_DAYS,
        None => COMMON_YEAR_DAYS,
    }
}

pub fn day_of_year(date: NaiveDate) -> u32 {
    date.ordinal()
}

pub fn month_end_day(year: i32, month: u32) -> u32 {
    let next = if month as i32 == MONTHS_PER_YEAR {
        NaiveDate::from_ymd_opt(year + 1, 1, 1)
    } else {
        NaiveDate::from_ymd_opt(year, month + 1, 1)
    };
    next.and_then(|first| first.pred_opt()).map(|last| last.day()).unwrap_or_default()
}

#[cfg(test)]
mod tests {
    use crate::calendar::{
        add_months, date_from_day_index, day_index_of, day_of_year, days_in_year, format_date,
        month_end_day, month_of, month_range, month_universe, parse_date, weekday_of,
    };

    fn day(text: &str) -> chrono::NaiveDate {
        parse_date(text).unwrap()
    }

    #[test]
    fn day_index_and_its_inverse_round_trip() {
        let index = day_index_of(day("2026-07-10"));
        assert_eq!(format_date(date_from_day_index(index)), "2026-07-10");
        assert_eq!(day_index_of(day("2026-07-11")) - index, 1);
        assert_eq!(day_index_of(day("1970-01-01")), 0);
    }

    #[test]
    fn out_of_range_day_indexes_clamp_to_the_date_limits() {
        assert_eq!(date_from_day_index(i64::MAX), chrono::NaiveDate::MAX);
        assert_eq!(date_from_day_index(i64::MIN), chrono::NaiveDate::MIN);
    }

    #[test]
    fn weekday_names_are_monday_first() {
        assert_eq!(weekday_of(day("2026-07-06")), "Monday");
        assert_eq!(weekday_of(day("2026-07-12")), "Sunday");
    }

    #[test]
    fn month_of_slices_the_key() {
        assert_eq!(month_of("2026-07-10"), "2026-07");
    }

    #[test]
    fn add_months_crosses_year_boundaries() {
        assert_eq!(add_months("2026-11", 3), "2027-02");
        assert_eq!(add_months("2026-01", -1), "2025-12");
    }

    #[test]
    fn month_range_is_inclusive_and_contiguous() {
        assert_eq!(month_range("2025-11", "2026-02"), ["2025-11", "2025-12", "2026-01", "2026-02"]);
    }

    #[test]
    fn month_universe_spans_first_to_last_date() {
        assert!(month_universe([]).is_empty());
        assert_eq!(month_universe(["2025-12-25", "2026-02-01"]), ["2025-12", "2026-01", "2026-02"]);
    }

    #[test]
    fn knows_leap_years_and_month_ends() {
        assert_eq!(days_in_year(2024), 366);
        assert_eq!(days_in_year(2026), 365);
        assert_eq!(month_end_day(2024, 2), 29);
        assert_eq!(month_end_day(2026, 2), 28);
        assert_eq!(month_end_day(2026, 12), 31);
    }

    #[test]
    fn day_of_year_is_one_based() {
        assert_eq!(day_of_year(day("2026-01-01")), 1);
        assert_eq!(day_of_year(day("2026-12-31")), 365);
    }

    #[test]
    fn parse_rejects_malformed_dates() {
        assert!(parse_date("2026-13-01").is_none());
        assert!(parse_date("not a date").is_none());
    }
}
