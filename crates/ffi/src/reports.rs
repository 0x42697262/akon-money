use std::collections::HashMap;

use analytics::drill::CategorySeries;
use analytics::drill_down::DrillDown as RustDrillDown;
use analytics::inflation::InflationTier as RustInflationTier;
use analytics::inflation_steps::{
    is_month_key, IncomeStep as RustIncomeStep, StepsInflation as RustStepsInflation, StepsInflationResult,
};
use analytics::money::major_to_minor;
use analytics::month_curves::MonthCurve as RustMonthCurve;
use analytics::tiers::TierBounds as RustTierBounds;
use analytics::overview::{
    CategoryComparison as RustCategoryComparison, Highlight as RustHighlight, MonthPace as RustMonthPace,
    Overview as RustOverview,
};
use analytics::report::{
    AnalyticsReport as RustReport, Baseline as RustBaseline, Bucket as RustBucket,
    CategoryTotal as RustCategoryTotal, Consistency as RustConsistency, DailyPoint as RustDailyPoint,
    DayTotal as RustDayTotal, Gap as RustGap, Growth as RustGrowth, MonthChange as RustMonthChange,
    StackedMonthly as RustStackedMonthly, Streak as RustStreak, TierBucket as RustTierBucket,
    TopTxn as RustTopTxn,
};

fn minor(major: f64, exponent: u32) -> i64 {
    major_to_minor(major, exponent)
}

fn known_minor(major: f64, exponent: u32) -> Option<i64> {
    major.is_finite().then(|| minor(major, exponent))
}

fn all_minor(values: Vec<f64>, exponent: u32) -> Vec<i64> {
    values.into_iter().map(|value| minor(value, exponent)).collect()
}

#[derive(uniffi::Record)]
pub struct BaselineOut {
    pub total_outflows_minor: i64,
    pub true_spending_minor: i64,
    pub true_spending_pct: f64,
    pub num_transactions: i64,
    pub date_range_days: i64,
    pub active_spending_days: i64,
    pub spending_frequency_pct: f64,
    pub avg_per_transaction_minor: i64,
    pub avg_per_active_day_minor: i64,
    pub avg_daily_over_range_minor: i64,
    pub median_minor: Option<i64>,
    pub p25_minor: Option<i64>,
    pub p75_minor: Option<i64>,
    pub p90_minor: Option<i64>,
    pub p95_minor: Option<i64>,
}

impl BaselineOut {
    fn new(value: RustBaseline, exponent: u32) -> Self {
        Self {
            total_outflows_minor: minor(value.total_outflows, exponent),
            true_spending_minor: minor(value.true_spending, exponent),
            true_spending_pct: value.true_spending_pct,
            num_transactions: value.num_transactions as i64,
            date_range_days: value.date_range_days,
            active_spending_days: value.active_spending_days as i64,
            spending_frequency_pct: value.spending_frequency_pct,
            avg_per_transaction_minor: minor(value.avg_per_transaction, exponent),
            avg_per_active_day_minor: minor(value.avg_per_active_day, exponent),
            avg_daily_over_range_minor: minor(value.avg_daily_over_range, exponent),
            median_minor: known_minor(value.median, exponent),
            p25_minor: known_minor(value.p25, exponent),
            p75_minor: known_minor(value.p75, exponent),
            p90_minor: known_minor(value.p90, exponent),
            p95_minor: known_minor(value.p95, exponent),
        }
    }
}

#[derive(uniffi::Record)]
pub struct BucketOut {
    pub key: String,
    pub total_minor: i64,
    pub count: i64,
    pub active_days: i64,
    pub avg_per_tx_minor: i64,
    pub avg_per_day_minor: i64,
}

impl BucketOut {
    fn new(value: RustBucket, exponent: u32) -> Self {
        Self {
            key: value.key,
            total_minor: minor(value.total, exponent),
            count: value.count as i64,
            active_days: value.active_days as i64,
            avg_per_tx_minor: minor(value.avg_per_tx, exponent),
            avg_per_day_minor: minor(value.avg_per_day, exponent),
        }
    }

    fn all(values: Vec<RustBucket>, exponent: u32) -> Vec<Self> {
        values.into_iter().map(|value| Self::new(value, exponent)).collect()
    }
}

#[derive(uniffi::Record)]
pub struct MonthChangeOut {
    pub abs_change_minor: i64,
    pub change_pct: Option<f64>,
}

impl MonthChangeOut {
    fn new(value: RustMonthChange, exponent: u32) -> Self {
        Self { abs_change_minor: minor(value.abs_change, exponent), change_pct: value.change_pct }
    }
}

#[derive(uniffi::Record)]
pub struct CategoryTotalOut {
    pub name: String,
    pub total_minor: i64,
    pub count: i64,
    pub pct_of_total: f64,
    pub avg_per_tx_minor: i64,
    pub color: String,
}

impl CategoryTotalOut {
    fn new(value: RustCategoryTotal, exponent: u32) -> Self {
        Self {
            name: value.name,
            total_minor: minor(value.total, exponent),
            count: value.count as i64,
            pct_of_total: value.pct_of_total,
            avg_per_tx_minor: minor(value.avg_per_tx, exponent),
            color: value.color,
        }
    }

    fn all(values: Vec<RustCategoryTotal>, exponent: u32) -> Vec<Self> {
        values.into_iter().map(|value| Self::new(value, exponent)).collect()
    }
}

#[derive(uniffi::Record)]
pub struct StackedMonthlyOut {
    pub months: Vec<String>,
    pub series: Vec<String>,
    pub color_of: HashMap<String, String>,
    pub matrix_minor: HashMap<String, HashMap<String, i64>>,
}

impl StackedMonthlyOut {
    fn new(value: RustStackedMonthly, exponent: u32) -> Self {
        Self {
            months: value.months,
            series: value.series,
            color_of: value.color_of.into_iter().collect(),
            matrix_minor: value
                .matrix
                .into_iter()
                .map(|(month, row)| (month, row.into_iter().map(|(name, total)| (name, minor(total, exponent))).collect()))
                .collect(),
        }
    }
}

#[derive(uniffi::Record)]
pub struct TierBucketOut {
    pub label: String,
    pub total_minor: i64,
    pub count: i64,
    pub pct_of_total: f64,
}

impl TierBucketOut {
    fn new(value: RustTierBucket, exponent: u32) -> Self {
        Self {
            label: value.label,
            total_minor: minor(value.total, exponent),
            count: value.count as i64,
            pct_of_total: value.pct_of_total,
        }
    }
}

#[derive(uniffi::Record)]
pub struct SpendingTierOut {
    pub label: String,
    pub min_minor: Option<i64>,
    pub max_minor: Option<i64>,
}

impl From<RustTierBounds> for SpendingTierOut {
    fn from(value: RustTierBounds) -> Self {
        Self { label: value.label, min_minor: value.min_minor, max_minor: value.max_minor }
    }
}

#[derive(uniffi::Record)]
pub struct StreakOut {
    pub length: i64,
    pub start: String,
    pub end: String,
}

impl From<RustStreak> for StreakOut {
    fn from(value: RustStreak) -> Self {
        Self { length: value.length, start: value.start, end: value.end }
    }
}

#[derive(uniffi::Record)]
pub struct GapOut {
    pub days: i64,
    pub from: String,
    pub to: String,
}

impl From<RustGap> for GapOut {
    fn from(value: RustGap) -> Self {
        Self { days: value.days, from: value.from, to: value.to }
    }
}

#[derive(uniffi::Record)]
pub struct ConsistencyOut {
    pub name: String,
    pub presence_pct: f64,
    pub monthly_avg_all_minor: i64,
    pub monthly_avg_active_minor: i64,
    pub cv_all_months: f64,
    pub cv_active_only: f64,
    pub total_minor: i64,
    pub color: String,
}

impl ConsistencyOut {
    fn new(value: RustConsistency, exponent: u32) -> Self {
        Self {
            name: value.name,
            presence_pct: value.presence_pct,
            monthly_avg_all_minor: minor(value.monthly_avg_all, exponent),
            monthly_avg_active_minor: minor(value.monthly_avg_active, exponent),
            cv_all_months: value.cv_all_months,
            cv_active_only: value.cv_active_only,
            total_minor: minor(value.total, exponent),
            color: value.color,
        }
    }
}

#[derive(uniffi::Record)]
pub struct GrowthOut {
    pub name: String,
    pub first_half_avg_minor: i64,
    pub second_half_avg_minor: i64,
    pub growth_pct: Option<f64>,
    pub slope_per_month_minor: i64,
    pub slope_pct_of_mean: f64,
    pub total_minor: i64,
    pub color: String,
}

impl GrowthOut {
    fn new(value: RustGrowth, exponent: u32) -> Self {
        Self {
            name: value.name,
            first_half_avg_minor: minor(value.first_half_avg, exponent),
            second_half_avg_minor: minor(value.second_half_avg, exponent),
            growth_pct: value.growth_pct,
            slope_per_month_minor: minor(value.slope_per_month, exponent),
            slope_pct_of_mean: value.slope_pct_of_mean,
            total_minor: minor(value.total, exponent),
            color: value.color,
        }
    }
}

#[derive(uniffi::Record)]
pub struct DayTotalOut {
    pub date: String,
    pub total_minor: i64,
    pub count: i64,
}

impl DayTotalOut {
    fn new(value: RustDayTotal, exponent: u32) -> Self {
        Self { date: value.date, total_minor: minor(value.total, exponent), count: value.count as i64 }
    }
}

#[derive(uniffi::Record)]
pub struct TopTxnOut {
    pub id: i64,
    pub date: String,
    pub amount_minor: i64,
    pub category: String,
    pub color: String,
}

impl TopTxnOut {
    fn new(value: RustTopTxn, exponent: u32) -> Self {
        Self {
            id: value.id,
            date: value.date,
            amount_minor: minor(value.amount, exponent),
            category: value.category,
            color: value.color,
        }
    }
}

#[derive(uniffi::Record)]
pub struct DailyPointOut {
    pub date: String,
    pub total_minor: i64,
    pub avg7_minor: i64,
    pub avg30_minor: i64,
}

impl DailyPointOut {
    fn new(value: RustDailyPoint, exponent: u32) -> Self {
        Self {
            date: value.date,
            total_minor: minor(value.total, exponent),
            avg7_minor: minor(value.avg7, exponent),
            avg30_minor: minor(value.avg30, exponent),
        }
    }
}

#[derive(uniffi::Record)]
pub struct AnalyticsReportOut {
    pub baseline: BaselineOut,
    pub monthly: Vec<BucketOut>,
    pub weekly: Vec<BucketOut>,
    pub quarterly: Vec<BucketOut>,
    pub daily: Vec<BucketOut>,
    pub day_of_week: Vec<BucketOut>,
    pub month_change: MonthChangeOut,
    pub categories: Vec<CategoryTotalOut>,
    pub super_categories: Vec<CategoryTotalOut>,
    pub stacked: StackedMonthlyOut,
    pub stacked_tags: StackedMonthlyOut,
    pub tiers: Vec<TierBucketOut>,
    pub streaks: Vec<StreakOut>,
    pub gaps: Vec<GapOut>,
    pub consistency: Vec<ConsistencyOut>,
    pub growth: Vec<GrowthOut>,
    pub top_days: Vec<DayTotalOut>,
    pub top_transactions: Vec<TopTxnOut>,
    pub daily_points: Vec<DailyPointOut>,
    pub month_count: i64,
    pub has_enough_history: bool,
}

impl AnalyticsReportOut {
    /// Converts a report whose money is in major units of a currency with `exponent`.
    pub(crate) fn new(value: RustReport, exponent: u32) -> Self {
        Self {
            baseline: BaselineOut::new(value.baseline, exponent),
            monthly: BucketOut::all(value.monthly, exponent),
            weekly: BucketOut::all(value.weekly, exponent),
            quarterly: BucketOut::all(value.quarterly, exponent),
            daily: BucketOut::all(value.daily, exponent),
            day_of_week: BucketOut::all(value.day_of_week, exponent),
            month_change: MonthChangeOut::new(value.month_change, exponent),
            categories: CategoryTotalOut::all(value.categories, exponent),
            super_categories: CategoryTotalOut::all(value.super_categories, exponent),
            stacked: StackedMonthlyOut::new(value.stacked, exponent),
            stacked_tags: StackedMonthlyOut::new(value.stacked_tags, exponent),
            tiers: value.tiers.into_iter().map(|tier| TierBucketOut::new(tier, exponent)).collect(),
            streaks: value.streaks.into_iter().map(StreakOut::from).collect(),
            gaps: value.gaps.into_iter().map(GapOut::from).collect(),
            consistency: value.consistency.into_iter().map(|row| ConsistencyOut::new(row, exponent)).collect(),
            growth: value.growth.into_iter().map(|row| GrowthOut::new(row, exponent)).collect(),
            top_days: value.top_days.into_iter().map(|day| DayTotalOut::new(day, exponent)).collect(),
            top_transactions: value.top_transactions.into_iter().map(|txn| TopTxnOut::new(txn, exponent)).collect(),
            daily_points: value.daily_points.into_iter().map(|point| DailyPointOut::new(point, exponent)).collect(),
            month_count: value.month_count as i64,
            has_enough_history: value.has_enough_history,
        }
    }
}

#[derive(uniffi::Record)]
pub struct CategoryComparisonOut {
    pub name: String,
    pub color: String,
    pub total_minor: i64,
    pub share_pct: f64,
    pub baseline_minor: Option<i64>,
    pub change_pct: Option<f64>,
}

impl CategoryComparisonOut {
    fn new(value: RustCategoryComparison, exponent: u32) -> Self {
        Self {
            name: value.name,
            color: value.color,
            total_minor: minor(value.total, exponent),
            share_pct: value.share_pct,
            baseline_minor: value.baseline.map(|baseline| minor(baseline, exponent)),
            change_pct: value.change_pct,
        }
    }
}

#[derive(uniffi::Enum)]
pub enum HighlightOut {
    CategoryAbove { name: String, change_pct: f64, total_minor: i64 },
    CategoryBelow { name: String, change_pct: f64, total_minor: i64 },
    NewCategory { name: String, total_minor: i64 },
    BiggestDay { date: String, total_minor: i64, count: i64 },
}

impl HighlightOut {
    fn new(value: RustHighlight, exponent: u32) -> Self {
        match value {
            RustHighlight::CategoryAbove { name, change_pct, total } => {
                HighlightOut::CategoryAbove { name, change_pct, total_minor: minor(total, exponent) }
            }
            RustHighlight::CategoryBelow { name, change_pct, total } => {
                HighlightOut::CategoryBelow { name, change_pct, total_minor: minor(total, exponent) }
            }
            RustHighlight::NewCategory { name, total } => {
                HighlightOut::NewCategory { name, total_minor: minor(total, exponent) }
            }
            RustHighlight::BiggestDay { date, total, count } => {
                HighlightOut::BiggestDay { date, total_minor: minor(total, exponent), count: count as i64 }
            }
        }
    }
}

#[derive(uniffi::Record)]
pub struct OverviewOut {
    pub from: String,
    pub to: String,
    pub days: i64,
    pub total_minor: i64,
    pub per_day_minor: i64,
    pub count: i64,
    pub categories: Vec<CategoryComparisonOut>,
    pub highlights: Vec<HighlightOut>,
}

impl OverviewOut {
    /// Converts an overview whose money is in major units of a currency with `exponent`.
    pub(crate) fn new(value: RustOverview, exponent: u32) -> Self {
        Self {
            from: value.from,
            to: value.to,
            days: value.days,
            total_minor: minor(value.total, exponent),
            per_day_minor: minor(value.per_day, exponent),
            count: value.count as i64,
            categories: value.categories.into_iter().map(|row| CategoryComparisonOut::new(row, exponent)).collect(),
            highlights: value.highlights.into_iter().map(|row| HighlightOut::new(row, exponent)).collect(),
        }
    }
}

#[derive(uniffi::Record)]
pub struct MonthPaceOut {
    pub month: String,
    pub day_of_month: i64,
    pub days_in_month: i64,
    pub spent_minor: i64,
    pub previous_same_day_minor: Option<i64>,
    pub previous_total_minor: Option<i64>,
    pub change_vs_previous_minor: Option<i64>,
    pub change_vs_previous_pct: Option<f64>,
    pub projected_total_minor: i64,
}

impl MonthPaceOut {
    /// Converts a month pace whose money is in major units of a currency with `exponent`.
    pub(crate) fn new(value: RustMonthPace, exponent: u32) -> Self {
        Self {
            month: value.month,
            day_of_month: value.day_of_month as i64,
            days_in_month: value.days_in_month as i64,
            spent_minor: minor(value.spent, exponent),
            previous_same_day_minor: value.previous_same_day.map(|total| minor(total, exponent)),
            previous_total_minor: value.previous_total.map(|total| minor(total, exponent)),
            change_vs_previous_minor: value.change_vs_previous.map(|change| minor(change, exponent)),
            change_vs_previous_pct: value.change_vs_previous_pct,
            projected_total_minor: minor(value.projected_total, exponent),
        }
    }
}

#[derive(uniffi::Enum)]
pub enum InflationTierOut {
    Excellent,
    Good,
    Moderate,
    HighCreep,
    Overshoot,
}

impl From<RustInflationTier> for InflationTierOut {
    fn from(value: RustInflationTier) -> Self {
        match value {
            RustInflationTier::Excellent => InflationTierOut::Excellent,
            RustInflationTier::Good => InflationTierOut::Good,
            RustInflationTier::Moderate => InflationTierOut::Moderate,
            RustInflationTier::HighCreep => InflationTierOut::HighCreep,
            RustInflationTier::Overshoot => InflationTierOut::Overshoot,
        }
    }
}

#[derive(uniffi::Record)]
pub struct IncomeStepInput {
    pub from: String,
    pub amount_minor: i64,
}

impl IncomeStepInput {
    pub(crate) fn into_step(self) -> Result<RustIncomeStep, crate::error::FfiError> {
        if !is_month_key(&self.from) {
            return Err(crate::error::FfiError::Validation { detail: format!("invalid income month: {}", self.from) });
        }
        if self.amount_minor <= 0 {
            return Err(crate::error::FfiError::Validation { detail: "income must be positive".into() });
        }
        Ok(RustIncomeStep { from: self.from, amount_minor: self.amount_minor })
    }
}

#[derive(uniffi::Record)]
pub struct MonthSpendingOut {
    pub month: String,
    pub spent_minor: i64,
}

#[derive(uniffi::Record)]
pub struct StepsInflationOut {
    pub change_month: String,
    pub before_months: i64,
    pub after_months: i64,
    pub before_avg_minor: i64,
    pub after_avg_minor: i64,
    pub income_before_minor: i64,
    pub income_after_minor: i64,
    pub spending_multiplier: f64,
    pub income_multiplier: f64,
    pub inflation_ratio: f64,
    pub tier: InflationTierOut,
    pub extra_spending_per_month_minor: i64,
    pub raise_per_month_minor: i64,
    pub share_of_raise: Option<f64>,
    pub months: Vec<MonthSpendingOut>,
    pub change_index: i64,
}

impl From<RustStepsInflation> for StepsInflationOut {
    fn from(value: RustStepsInflation) -> Self {
        Self {
            change_month: value.change_month,
            before_months: i64::from(value.before_months),
            after_months: i64::from(value.after_months),
            before_avg_minor: value.before_avg_minor,
            after_avg_minor: value.after_avg_minor,
            income_before_minor: value.income_before_minor,
            income_after_minor: value.income_after_minor,
            spending_multiplier: value.spending_multiplier,
            income_multiplier: value.income_multiplier,
            inflation_ratio: value.inflation_ratio,
            tier: value.tier.into(),
            extra_spending_per_month_minor: value.extra_spending_per_month_minor,
            raise_per_month_minor: value.raise_per_month_minor,
            share_of_raise: value.share_of_raise,
            months: value
                .months
                .into_iter()
                .map(|month| MonthSpendingOut { month: month.month, spent_minor: month.spent_minor })
                .collect(),
            change_index: i64::from(value.change_index),
        }
    }
}

#[derive(uniffi::Enum)]
pub enum LifestyleInflationOut {
    NeedsIncome,
    NotEnoughData { change_month: String, before_months: i64, after_months: i64, months_missing: i64 },
    Ready { report: StepsInflationOut },
}

impl From<StepsInflationResult> for LifestyleInflationOut {
    fn from(value: StepsInflationResult) -> Self {
        match value {
            StepsInflationResult::NeedsIncome => LifestyleInflationOut::NeedsIncome,
            StepsInflationResult::NotEnoughData { change_month, before_months, after_months, months_missing } => {
                LifestyleInflationOut::NotEnoughData {
                    change_month,
                    before_months: i64::from(before_months),
                    after_months: i64::from(after_months),
                    months_missing: i64::from(months_missing),
                }
            }
            StepsInflationResult::Ready(report) => LifestyleInflationOut::Ready { report: report.into() },
        }
    }
}

#[derive(uniffi::Record)]
pub struct CategorySeriesOut {
    pub months: Vec<String>,
    pub values_minor: Vec<i64>,
    pub total_minor: i64,
    pub txn_count: i64,
    pub presence_pct: f64,
    pub cv_all_months: f64,
    pub monthly_avg_active_minor: i64,
}

impl CategorySeriesOut {
    /// Converts a series whose money is in major units of a currency with `exponent`.
    pub(crate) fn new(value: CategorySeries, exponent: u32) -> Self {
        Self {
            months: value.months,
            values_minor: all_minor(value.values, exponent),
            total_minor: minor(value.total, exponent),
            txn_count: value.txn_count as i64,
            presence_pct: value.presence_pct,
            cv_all_months: value.cv_all_months,
            monthly_avg_active_minor: minor(value.monthly_avg_active, exponent),
        }
    }
}

#[derive(uniffi::Record)]
pub struct DrillTagOut {
    pub id: i64,
    pub name: String,
    pub color: String,
    pub total_minor: i64,
    pub count: i64,
}

#[derive(uniffi::Record)]
pub struct MonthValueOut {
    pub month: String,
    pub total_minor: i64,
}

#[derive(uniffi::Record)]
pub struct DrillDownOut {
    pub from: String,
    pub to: String,
    pub total_minor: i64,
    pub count: i64,
    pub avg_per_tx_minor: i64,
    pub share_pct: f64,
    pub baseline_minor: Option<i64>,
    pub change_pct: Option<f64>,
    pub months: Vec<MonthValueOut>,
    pub tags: Vec<DrillTagOut>,
    pub expenses: Vec<crate::records::ExpenseRecordOut>,
}

impl DrillDownOut {
    /// Converts a drill-down whose money is in major units of a currency with `exponent`.
    pub(crate) fn new(value: RustDrillDown, exponent: u32, expenses: Vec<crate::records::ExpenseRecordOut>) -> Self {
        Self {
            from: value.from,
            to: value.to,
            total_minor: minor(value.total, exponent),
            count: value.count as i64,
            avg_per_tx_minor: minor(value.avg_per_tx, exponent),
            share_pct: value.share_pct,
            baseline_minor: value.baseline.map(|baseline| minor(baseline, exponent)),
            change_pct: value.change_pct,
            months: value
                .months
                .into_iter()
                .map(|month| MonthValueOut { month: month.month, total_minor: minor(month.total, exponent) })
                .collect(),
            tags: value
                .tags
                .into_iter()
                .map(|tag| DrillTagOut {
                    id: tag.id,
                    name: tag.name,
                    color: tag.color,
                    total_minor: minor(tag.total, exponent),
                    count: tag.count as i64,
                })
                .collect(),
            expenses,
        }
    }
}

#[derive(uniffi::Record)]
pub struct NormalMonthOut {
    pub months: i64,
    pub median: Vec<i64>,
    pub low: Vec<i64>,
    pub high: Vec<i64>,
}

#[derive(uniffi::Record)]
pub struct MonthCurveOut {
    pub month: String,
    pub days_in_month: i64,
    pub elapsed_days: i64,
    pub is_current: bool,
    pub daily: Vec<i64>,
    pub cumulative: Vec<i64>,
    pub total_minor: i64,
    pub normal: Option<NormalMonthOut>,
    pub last_month: Vec<i64>,
    pub projection: Vec<i64>,
    pub projected_total_minor: Option<i64>,
    pub change_vs_normal: Option<f64>,
    pub per_day_minor: i64,
    pub median_day_minor: i64,
    pub biggest_day_minor: i64,
    pub biggest_day: Option<i64>,
}

impl From<RustMonthCurve> for MonthCurveOut {
    fn from(value: RustMonthCurve) -> Self {
        Self {
            month: value.month,
            days_in_month: i64::from(value.days_in_month),
            elapsed_days: i64::from(value.elapsed_days),
            is_current: value.is_current,
            daily: value.daily,
            cumulative: value.cumulative,
            total_minor: value.total_minor,
            normal: value.normal.map(|normal| NormalMonthOut {
                months: i64::from(normal.months),
                median: normal.median,
                low: normal.low,
                high: normal.high,
            }),
            last_month: value.last_month,
            projection: value.projection,
            projected_total_minor: value.projected_total_minor,
            change_vs_normal: value.change_vs_normal,
            per_day_minor: value.per_day_minor,
            median_day_minor: value.median_day_minor,
            biggest_day_minor: value.biggest_day_minor,
            biggest_day: value.biggest_day.map(i64::from),
        }
    }
}
