//! Recurring bills: a spending expense whose tag set and amount repeat around the same day of month
//! in enough of the months before it.

use std::collections::{HashMap, HashSet};

use chrono::{Duration, Months, NaiveDate};

pub const LOOKBACK_MONTHS: u32 = 6;
pub const MIN_MATCHING_MONTHS: usize = 3;
pub const DAY_WINDOW: i64 = 3;
pub const AMOUNT_TOLERANCE_PERCENT: u64 = 10;
const PERCENT: u64 = 100;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Charge {
    pub id: i64,
    pub date: NaiveDate,
    pub amount_minor: u64,
    pub tag_ids: Vec<i64>,
}

pub fn recurring_ids(history: &[Charge], candidates: &[Charge]) -> HashSet<i64> {
    let mut by_tags: HashMap<Vec<i64>, Vec<&Charge>> = HashMap::new();
    for charge in history.iter().filter(|charge| !charge.tag_ids.is_empty()) {
        by_tags.entry(tag_key(&charge.tag_ids)).or_default().push(charge);
    }
    for same in by_tags.values_mut() {
        same.sort_by_key(|charge| charge.date);
    }
    candidates
        .iter()
        .filter(|candidate| !candidate.tag_ids.is_empty())
        .filter(|candidate| {
            by_tags
                .get(&tag_key(&candidate.tag_ids))
                .is_some_and(|same| matching_months(candidate, same) >= MIN_MATCHING_MONTHS)
        })
        .map(|candidate| candidate.id)
        .collect()
}

fn matching_months(candidate: &Charge, same_tags: &[&Charge]) -> usize {
    let window = Duration::days(DAY_WINDOW);
    (1..=LOOKBACK_MONTHS)
        .filter_map(|back| candidate.date.checked_sub_months(Months::new(back)))
        .filter(|target| {
            let low = target.checked_sub_signed(window).unwrap_or(NaiveDate::MIN);
            let high = target.checked_add_signed(window).unwrap_or(NaiveDate::MAX);
            let start = same_tags.partition_point(|earlier| earlier.date < low);
            same_tags
                .get(start..)
                .unwrap_or_default()
                .iter()
                .take_while(|earlier| earlier.date <= high)
                .any(|earlier| earlier.id != candidate.id && similar_amount(earlier.amount_minor, candidate.amount_minor))
        })
        .count()
}

fn similar_amount(earlier: u64, current: u64) -> bool {
    earlier.abs_diff(current).saturating_mul(PERCENT) <= current.saturating_mul(AMOUNT_TOLERANCE_PERCENT)
}

fn tag_key(tag_ids: &[i64]) -> Vec<i64> {
    let mut key = tag_ids.to_vec();
    key.sort_unstable();
    key.dedup();
    key
}

#[cfg(test)]
mod tests {
    use super::*;

    fn day(text: &str) -> NaiveDate {
        NaiveDate::parse_from_str(text, "%Y-%m-%d").unwrap()
    }

    fn charge(id: i64, date: &str, amount_minor: u64, tag_ids: &[i64]) -> Charge {
        Charge { id, date: day(date), amount_minor, tag_ids: tag_ids.to_vec() }
    }

    fn rent_history(months: &[&str]) -> Vec<Charge> {
        months
            .iter()
            .enumerate()
            .map(|(index, date)| charge(index as i64 + 1, date, 1_500_000, &[10]))
            .collect()
    }

    #[test]
    fn three_of_the_last_six_months_make_a_bill_recurring() {
        let mut history = rent_history(&["2026-06-01", "2026-08-02", "2026-09-30"]);
        let current = charge(99, "2026-11-01", 1_500_000, &[10]);
        history.push(current.clone());
        assert_eq!(recurring_ids(&history, &[current]), HashSet::from([99]));
    }

    #[test]
    fn two_matching_months_are_not_enough() {
        let mut history = rent_history(&["2026-09-01", "2026-10-01"]);
        let current = charge(99, "2026-11-01", 1_500_000, &[10]);
        history.push(current.clone());
        assert!(recurring_ids(&history, &[current]).is_empty());
    }

    #[test]
    fn months_older_than_the_lookback_do_not_count() {
        let history = rent_history(&["2026-02-01", "2026-03-01", "2026-04-01", "2026-10-01"]);
        let current = charge(99, "2026-11-01", 1_500_000, &[10]);
        assert!(recurring_ids(&history, &[current]).is_empty());
    }

    #[test]
    fn the_day_must_stay_within_the_window() {
        let history = rent_history(&["2026-08-05", "2026-09-05", "2026-10-05"]);
        assert!(recurring_ids(&history, &[charge(99, "2026-11-01", 1_500_000, &[10])]).is_empty());
        assert_eq!(
            recurring_ids(&history, &[charge(99, "2026-11-02", 1_500_000, &[10])]),
            HashSet::from([99])
        );
    }

    #[test]
    fn month_ends_match_the_last_day_of_shorter_months() {
        let history = rent_history(&["2026-02-28", "2026-03-31", "2026-04-30"]);
        let current = charge(99, "2026-05-31", 1_500_000, &[10]);
        assert_eq!(recurring_ids(&history, &[current]), HashSet::from([99]));
    }

    #[test]
    fn the_amount_must_stay_within_the_tolerance() {
        let history = vec![
            charge(1, "2026-08-10", 250_000, &[12]),
            charge(2, "2026-09-10", 275_000, &[12]),
            charge(3, "2026-10-10", 227_300, &[12]),
        ];
        assert_eq!(
            recurring_ids(&history, &[charge(99, "2026-11-10", 250_000, &[12])]),
            HashSet::from([99])
        );
        assert!(recurring_ids(&history, &[charge(99, "2026-11-10", 200_000, &[12])]).is_empty());
    }

    #[test]
    fn the_tag_set_must_match_and_untagged_never_recurs() {
        let history = vec![
            charge(1, "2026-08-10", 50_000, &[15, 28]),
            charge(2, "2026-09-10", 50_000, &[28, 15]),
            charge(3, "2026-10-10", 50_000, &[15, 28]),
            charge(4, "2026-08-10", 50_000, &[]),
            charge(5, "2026-09-10", 50_000, &[]),
            charge(6, "2026-10-10", 50_000, &[]),
        ];
        assert_eq!(
            recurring_ids(&history, &[charge(99, "2026-11-10", 50_000, &[28, 15])]),
            HashSet::from([99])
        );
        assert!(recurring_ids(&history, &[charge(98, "2026-11-10", 50_000, &[15])]).is_empty());
        assert!(recurring_ids(&history, &[charge(97, "2026-11-10", 50_000, &[])]).is_empty());
    }
}
