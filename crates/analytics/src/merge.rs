//! Reports over several separate date ranges (the months picked on the Insights chart): each
//! range is computed on its own and the parts are combined the way the screen shows them.

use std::collections::BTreeMap;

use crate::constants::{PERCENT, TOP_DAYS, TOP_TRANSACTIONS};
use crate::money::{round_minor, total_minor};
use crate::drill_down::{DrillDown, DrillTag, MonthValue};
use crate::ordered::OrderedMap;
use crate::overview::{CategoryComparison, Overview};
use crate::report::{AnalyticsReport, Baseline, Bucket, CategoryTotal, MonthChange, StackedMonthly, TierBucket};

fn share(part: i64, whole: i64) -> f64 {
    if whole > 0 {
        part as f64 / whole as f64 * PERCENT
    } else {
        0.0
    }
}

fn average<N: TryInto<i64>>(total: i64, count: N) -> i64 {
    let count: i64 = count.try_into().unwrap_or_default();
    if count > 0 {
        round_minor(total as f64 / count as f64)
    } else {
        0
    }
}

fn descending(left: i64, right: i64) -> std::cmp::Ordering {
    right.cmp(&left)
}

/// One overview over all `parts`, in range order: totals and counts add up, each category is
/// summed by name with its share of the combined total, and there is no baseline, change or
/// highlight because the parts do not share a period to compare with. `None` without parts.
pub fn merge_overviews(parts: Vec<Overview>) -> Option<Overview> {
    if parts.len() < 2 {
        return parts.into_iter().next();
    }
    let total = total_minor(parts.iter().map(|part| part.total));
    let days: i64 = parts.iter().map(|part| part.days).sum();
    let mut by_name: OrderedMap<String, CategoryComparison> = OrderedMap::new();
    for category in parts.iter().flat_map(|part| part.categories.iter()) {
        let entry = by_name.entry_or_insert_with(category.name.clone(), || CategoryComparison {
            name: category.name.clone(),
            color: category.color.clone(),
            total: 0,
            share_pct: 0.0,
            baseline: None,
            change_pct: None,
        });
        entry.total = entry.total.saturating_add(category.total);
    }
    let mut categories: Vec<CategoryComparison> = by_name
        .into_entries()
        .into_iter()
        .map(|(_, category)| CategoryComparison { share_pct: share(category.total, total), ..category })
        .collect();
    categories.sort_by(|left, right| descending(left.total, right.total));
    let from = parts.first().map(|part| part.from.clone()).unwrap_or_default();
    let to = parts.last().map(|part| part.to.clone()).unwrap_or_default();
    Some(Overview {
        from,
        to,
        days,
        total,
        per_day: average(total, days),
        count: parts.iter().map(|part| part.count).sum(),
        categories,
        highlights: Vec::new(),
    })
}

fn merge_buckets<'a>(buckets: impl Iterator<Item = &'a Bucket>) -> Vec<Bucket> {
    let mut by_key: OrderedMap<String, Bucket> = OrderedMap::new();
    for bucket in buckets {
        let entry = by_key.entry_or_insert_with(bucket.key.clone(), || Bucket {
            key: bucket.key.clone(),
            total: 0,
            count: 0,
            active_days: 0,
            avg_per_tx: 0,
            avg_per_day: 0,
        });
        entry.total = entry.total.saturating_add(bucket.total);
        entry.count += bucket.count;
        entry.active_days += bucket.active_days;
    }
    by_key
        .into_entries()
        .into_iter()
        .map(|(_, bucket)| Bucket {
            avg_per_tx: average(bucket.total, bucket.count),
            avg_per_day: average(bucket.total, bucket.active_days),
            ..bucket
        })
        .collect()
}

fn merge_groups<'a>(groups: impl Iterator<Item = &'a CategoryTotal>, total: i64) -> Vec<CategoryTotal> {
    let mut by_name: OrderedMap<String, CategoryTotal> = OrderedMap::new();
    for group in groups {
        let entry = by_name.entry_or_insert_with(group.name.clone(), || CategoryTotal {
            name: group.name.clone(),
            total: 0,
            count: 0,
            pct_of_total: 0.0,
            avg_per_tx: 0,
            color: group.color.clone(),
        });
        entry.total = entry.total.saturating_add(group.total);
        entry.count += group.count;
    }
    let mut merged: Vec<CategoryTotal> = by_name
        .into_entries()
        .into_iter()
        .map(|(_, group)| CategoryTotal {
            pct_of_total: share(group.total, total),
            avg_per_tx: average(group.total, group.count),
            ..group
        })
        .collect();
    merged.sort_by(|left, right| descending(left.total, right.total));
    merged
}

fn merge_stacked<'a>(parts: impl Iterator<Item = &'a StackedMonthly>) -> StackedMonthly {
    let mut merged = StackedMonthly {
        months: Vec::new(),
        series: Vec::new(),
        color_of: BTreeMap::new(),
        matrix: BTreeMap::new(),
    };
    for part in parts {
        for month in part.months.iter().filter(|month| !merged.months.contains(month)).collect::<Vec<_>>() {
            merged.months.push(month.clone());
        }
        for name in part.series.iter().filter(|name| !merged.series.contains(name)).collect::<Vec<_>>() {
            merged.series.push(name.clone());
        }
        merged.color_of.extend(part.color_of.clone());
        merged.matrix.extend(part.matrix.clone());
    }
    merged
}

fn merge_tiers<'a>(tiers: impl Iterator<Item = &'a TierBucket>, total: i64) -> Vec<TierBucket> {
    let mut by_label: OrderedMap<String, TierBucket> = OrderedMap::new();
    for tier in tiers {
        let entry = by_label.entry_or_insert_with(tier.label.clone(), || TierBucket {
            label: tier.label.clone(),
            total: 0,
            count: 0,
            pct_of_total: 0.0,
        });
        entry.total = entry.total.saturating_add(tier.total);
        entry.count += tier.count;
    }
    by_label
        .into_entries()
        .into_iter()
        .map(|(_, tier)| TierBucket { pct_of_total: share(tier.total, total), ..tier })
        .collect()
}

fn merge_baseline<'a>(parts: impl Iterator<Item = &'a Baseline> + Clone) -> Baseline {
    let spending = total_minor(parts.clone().map(|part| part.true_spending));
    let outflows = total_minor(parts.clone().map(|part| part.total_outflows));
    let count: usize = parts.clone().map(|part| part.num_transactions).sum();
    let days: i64 = parts.clone().map(|part| part.date_range_days).sum();
    let active: usize = parts.map(|part| part.active_spending_days).sum();
    Baseline {
        total_outflows: outflows,
        true_spending: spending,
        true_spending_pct: share(spending, outflows),
        num_transactions: count,
        date_range_days: days,
        active_spending_days: active,
        spending_frequency_pct: if days > 0 { active as f64 / days as f64 * PERCENT } else { 0.0 },
        avg_per_transaction: average(spending, count),
        avg_per_active_day: average(spending, active),
        avg_daily_over_range: average(spending, days),
        median: None,
        p25: None,
        p75: None,
        p90: None,
        p95: None,
    }
}

fn top<T: Clone>(rows: impl Iterator<Item = T>, value_of: impl Fn(&T) -> i64, limit: usize) -> Vec<T> {
    let mut ranked: Vec<T> = rows.collect();
    ranked.sort_by(|left, right| descending(value_of(left), value_of(right)));
    ranked.truncate(limit);
    ranked
}

/// One report over all `parts`, in range order. Sums, counts, shares and averages are taken
/// over the combined parts; the percentiles (median, p25 to p95) are `None` because the parts do
/// not carry their rows; month-over-month change is 0 with no percentage; consistency and
/// growth are empty. `None` without parts.
pub fn merge_reports(parts: Vec<AnalyticsReport>) -> Option<AnalyticsReport> {
    if parts.len() < 2 {
        return parts.into_iter().next();
    }
    let baseline = merge_baseline(parts.iter().map(|part| &part.baseline));
    let total = baseline.true_spending;
    Some(AnalyticsReport {
        monthly: merge_buckets(parts.iter().flat_map(|part| part.monthly.iter())),
        weekly: merge_buckets(parts.iter().flat_map(|part| part.weekly.iter())),
        quarterly: merge_buckets(parts.iter().flat_map(|part| part.quarterly.iter())),
        daily: merge_buckets(parts.iter().flat_map(|part| part.daily.iter())),
        day_of_week: merge_buckets(parts.iter().flat_map(|part| part.day_of_week.iter())),
        month_change: MonthChange { abs_change: 0, change_pct: None },
        categories: merge_groups(parts.iter().flat_map(|part| part.categories.iter()), total),
        super_categories: merge_groups(parts.iter().flat_map(|part| part.super_categories.iter()), total),
        stacked: merge_stacked(parts.iter().map(|part| &part.stacked)),
        stacked_tags: merge_stacked(parts.iter().map(|part| &part.stacked_tags)),
        tiers: merge_tiers(parts.iter().flat_map(|part| part.tiers.iter()), total),
        streaks: parts.iter().flat_map(|part| part.streaks.iter().cloned()).collect(),
        gaps: parts.iter().flat_map(|part| part.gaps.iter().cloned()).collect(),
        consistency: Vec::new(),
        growth: Vec::new(),
        top_days: top(parts.iter().flat_map(|part| part.top_days.iter().cloned()), |day| day.total, TOP_DAYS),
        top_transactions: top(
            parts.iter().flat_map(|part| part.top_transactions.iter().cloned()),
            |txn| txn.amount,
            TOP_TRANSACTIONS,
        ),
        daily_points: parts.iter().flat_map(|part| part.daily_points.iter().cloned()).collect(),
        month_count: parts.iter().map(|part| part.month_count).sum(),
        has_enough_history: parts.iter().all(|part| part.has_enough_history),
        baseline,
    })
}

/// One drill-down over all `parts`, in range order, with `months` as its month bars. A lone
/// part comes back unchanged apart from `months`. Otherwise totals and counts add up, tags are
/// summed by id, the share is of the combined window totals, and there is no baseline or
/// change. Expense ids keep range order; `None` without parts.
pub fn merge_drills(parts: Vec<DrillDown>, months: Vec<MonthValue>) -> Option<DrillDown> {
    if parts.len() == 1 {
        return parts.into_iter().next().map(|part| DrillDown { months, ..part });
    }
    let first = parts.first()?;
    let from = first.from.clone();
    let to = parts.last().map(|part| part.to.clone()).unwrap_or_default();
    let total = total_minor(parts.iter().map(|part| part.total));
    let window_total = total_minor(parts.iter().map(|part| part.window_total));
    let count: usize = parts.iter().map(|part| part.count).sum();
    let mut by_id: OrderedMap<i64, DrillTag> = OrderedMap::new();
    for tag in parts.iter().flat_map(|part| part.tags.iter()) {
        let entry = by_id.entry_or_insert_with(tag.id, || DrillTag {
            id: tag.id,
            name: tag.name.clone(),
            color: tag.color.clone(),
            total: 0,
            count: 0,
        });
        entry.total = entry.total.saturating_add(tag.total);
        entry.count += tag.count;
    }
    let mut tags: Vec<DrillTag> = by_id.into_entries().into_iter().map(|(_, tag)| tag).collect();
    tags.sort_by(|left, right| descending(left.total, right.total));
    Some(DrillDown {
        from,
        to,
        total,
        count,
        avg_per_tx: average(total, count),
        share_pct: share(total, window_total),
        window_total,
        baseline: None,
        change_pct: None,
        months,
        tags,
        expense_ids: parts.into_iter().flat_map(|part| part.expense_ids).collect(),
    })
}

#[cfg(test)]
mod tests {
    use chrono::NaiveDate;

    use crate::drill_down::{drill_down, DrillFilter};
    use crate::input::{Expense, TagRef};
    use crate::merge::{merge_drills, merge_overviews, merge_reports};
    use crate::normalize::{filter_by_date_range, spending_only, LocalZone};
    use crate::overview::{overview_grouped, GroupBy, Period};
    use crate::report::analyze;

    const MANILA_MINUTES: i32 = 480;
    const LUNCH: i64 = 0;
    const RENT: i64 = 10;
    const SAVINGS: i64 = 72;
    const TODAY: &str = "2026-11-30";
    const MONTHS: [(&str, &str); 3] = [("2026-09-01", "2026-09-30"), ("2026-10-01", "2026-10-31"), ("2026-11-01", "2026-11-30")];

    fn zone() -> LocalZone {
        LocalZone::from_offset_minutes(MANILA_MINUTES).unwrap()
    }

    fn day(text: &str) -> NaiveDate {
        NaiveDate::parse_from_str(text, "%Y-%m-%d").unwrap()
    }

    fn tag(id: i64) -> TagRef {
        let (name, category, is_transfer) = match id {
            LUNCH => ("Daily Food", "Food", false),
            RENT => ("Rent", "Bills", false),
            _ => ("Savings", "Banking", true),
        };
        TagRef { id, name: name.into(), color: "#000000".into(), category: category.into(), is_transfer }
    }

    fn expense(id: i64, date: &str, pesos: u64, tag_id: i64) -> Expense {
        Expense {
            id,
            amount_minor: pesos * 100,
            currency_exponent: 2,
            spent_at: format!("{date}T12:00:00+08:00"),
            tags: vec![tag(tag_id)],
            main_amount_minor: None,
            main_currency_exponent: None,
        }
    }

    fn records() -> Vec<Expense> {
        vec![
            expense(1, "2026-09-02", 300, LUNCH),
            expense(2, "2026-09-03", 1_000, RENT),
            expense(3, "2026-09-05", 100, LUNCH),
            expense(4, "2026-10-04", 500, RENT),
            expense(5, "2026-11-02", 200, LUNCH),
            expense(6, "2026-11-03", 5_000, SAVINGS),
        ]
    }

    fn period(index: usize) -> Period {
        Period { from: day(MONTHS[index].0), to: day(MONTHS[index].1) }
    }

    fn report(index: usize) -> crate::report::AnalyticsReport {
        let spending = spending_only(&records());
        analyze(&filter_by_date_range(&spending, MONTHS[index].0, MONTHS[index].1, &zone()), &zone())
    }

    fn food_drill(index: usize) -> crate::drill_down::DrillDown {
        let food = DrillFilter::Group { by: GroupBy::Category, name: "Food".into() };
        drill_down(&records(), &food, period(index), day(TODAY), &zone())
    }

    #[test]
    fn overviews_add_up_and_share_the_combined_total() {
        let parts = [0, 2].map(|index| overview_grouped(&records(), period(index), day(TODAY), GroupBy::Category, &zone()));
        let merged = merge_overviews(parts.to_vec()).unwrap();

        assert_eq!((merged.from.as_str(), merged.to.as_str()), ("2026-09-01", "2026-11-30"));
        assert_eq!((merged.days, merged.count, merged.total), (60, 4, 160_000));
        assert_eq!(merged.per_day, 2_667);
        let rows: Vec<(&str, i64, f64)> =
            merged.categories.iter().map(|row| (row.name.as_str(), row.total, row.share_pct)).collect();
        assert_eq!(rows, vec![("Bills", 100_000, 62.5), ("Food", 60_000, 37.5)]);
        assert!(merged.categories.iter().all(|row| row.baseline.is_none() && row.change_pct.is_none()));
        assert!(merged.highlights.is_empty());
    }

    #[test]
    fn reports_add_up_and_leave_the_percentiles_unknown() {
        let merged = merge_reports(vec![report(0), report(2)]).unwrap();

        assert_eq!((merged.baseline.true_spending, merged.baseline.num_transactions), (160_000, 4));
        assert_eq!(merged.baseline.avg_per_transaction, 40_000);
        assert_eq!(merged.baseline.date_range_days, 4 + 1);
        assert!(merged.baseline.median.is_none() && merged.baseline.p95.is_none());
        let months: Vec<&str> = merged.monthly.iter().map(|bucket| bucket.key.as_str()).collect();
        assert_eq!(months, vec!["2026-09", "2026-11"]);
        let tags: Vec<(&str, i64, usize, f64)> =
            merged.categories.iter().map(|row| (row.name.as_str(), row.total, row.count, row.pct_of_total)).collect();
        assert_eq!(tags, vec![("Rent", 100_000, 1, 62.5), ("Daily Food", 60_000, 3, 37.5)]);
        assert_eq!(merged.categories[1].avg_per_tx, 20_000);
        let weekday_total: i64 = merged.day_of_week.iter().map(|bucket| bucket.total).sum();
        assert_eq!(weekday_total, 160_000);
        assert!(merged
            .day_of_week
            .iter()
            .all(|bucket| bucket.count == 0 || bucket.avg_per_tx == bucket.total / bucket.count as i64));
        let tiers: f64 = merged.tiers.iter().map(|tier| tier.pct_of_total).sum();
        assert!((tiers - 100.0).abs() < 1e-9);
        assert_eq!(merged.top_days.first().map(|top| top.total), Some(100_000));
        assert_eq!((merged.month_change.abs_change, merged.month_change.change_pct), (0, None));
        assert_eq!(merged.month_count, 2);
        assert!(merged.consistency.is_empty() && merged.growth.is_empty());
    }

    #[test]
    fn drills_share_the_combined_window_totals_even_with_an_empty_part() {
        let months = food_drill(2).months;
        let merged = merge_drills((0..3).map(food_drill).collect(), months.clone()).unwrap();

        assert_eq!((merged.total, merged.count), (60_000, 3));
        assert_eq!(merged.avg_per_tx, 20_000);
        assert_eq!(merged.window_total, 210_000);
        assert_eq!(merged.share_pct, 60_000.0 / 210_000.0 * 100.0);
        assert_eq!((merged.from.as_str(), merged.to.as_str()), ("2026-09-01", "2026-11-30"));
        assert_eq!(merged.expense_ids, vec![3, 1, 5]);
        let tags: Vec<(i64, i64, usize)> = merged.tags.iter().map(|tag| (tag.id, tag.total, tag.count)).collect();
        assert_eq!(tags, vec![(LUNCH, 60_000, 3)]);
        assert_eq!(merged.months, months);
        assert!(merged.baseline.is_none() && merged.change_pct.is_none());
    }

    #[test]
    fn one_part_comes_back_unchanged_and_no_parts_is_none() {
        assert_eq!(merge_reports(vec![report(0)]), Some(report(0)));
        let november = food_drill(2);
        assert!(november.baseline.is_some() && november.change_pct.is_some());
        assert_eq!(merge_drills(vec![november.clone()], november.months.clone()), Some(november));
        assert!(merge_overviews(Vec::new()).is_none());
        assert!(merge_reports(Vec::new()).is_none());
        assert!(merge_drills(Vec::new(), Vec::new()).is_none());
    }
}
