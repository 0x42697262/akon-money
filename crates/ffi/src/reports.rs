use std::collections::HashMap;

use analytics::drill::{CategorySeries, TagComparison};
use analytics::drill_down::DrillDown as RustDrillDown;
use analytics::inflation::InflationTier as RustInflationTier;
use analytics::inflation_steps::{
    is_month_key, IncomeStep as RustIncomeStep, StepsInflation as RustStepsInflation, StepsInflationResult,
};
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

#[derive(uniffi::Record)]
pub struct BaselineOut {
    pub total_outflows: f64,
    pub true_spending: f64,
    pub true_spending_pct: f64,
    pub num_transactions: i64,
    pub date_range_days: i64,
    pub active_spending_days: i64,
    pub spending_frequency_pct: f64,
    pub avg_per_transaction: f64,
    pub avg_per_active_day: f64,
    pub avg_daily_over_range: f64,
    pub median: f64,
    pub p25: f64,
    pub p75: f64,
    pub p90: f64,
    pub p95: f64,
}

impl From<RustBaseline> for BaselineOut {
    fn from(value: RustBaseline) -> Self {
        Self {
            total_outflows: value.total_outflows,
            true_spending: value.true_spending,
            true_spending_pct: value.true_spending_pct,
            num_transactions: value.num_transactions as i64,
            date_range_days: value.date_range_days,
            active_spending_days: value.active_spending_days as i64,
            spending_frequency_pct: value.spending_frequency_pct,
            avg_per_transaction: value.avg_per_transaction,
            avg_per_active_day: value.avg_per_active_day,
            avg_daily_over_range: value.avg_daily_over_range,
            median: value.median,
            p25: value.p25,
            p75: value.p75,
            p90: value.p90,
            p95: value.p95,
        }
    }
}

#[derive(uniffi::Record)]
pub struct BucketOut {
    pub key: String,
    pub total: f64,
    pub count: i64,
    pub active_days: i64,
    pub avg_per_tx: f64,
    pub avg_per_day: f64,
}

impl From<RustBucket> for BucketOut {
    fn from(value: RustBucket) -> Self {
        Self {
            key: value.key,
            total: value.total,
            count: value.count as i64,
            active_days: value.active_days as i64,
            avg_per_tx: value.avg_per_tx,
            avg_per_day: value.avg_per_day,
        }
    }
}

#[derive(uniffi::Record)]
pub struct MonthChangeOut {
    pub abs_change: f64,
    pub change_pct: Option<f64>,
}

impl From<RustMonthChange> for MonthChangeOut {
    fn from(value: RustMonthChange) -> Self {
        Self { abs_change: value.abs_change, change_pct: value.change_pct }
    }
}

#[derive(uniffi::Record)]
pub struct CategoryTotalOut {
    pub name: String,
    pub total: f64,
    pub count: i64,
    pub pct_of_total: f64,
    pub avg_per_tx: f64,
    pub color: String,
}

impl From<RustCategoryTotal> for CategoryTotalOut {
    fn from(value: RustCategoryTotal) -> Self {
        Self {
            name: value.name,
            total: value.total,
            count: value.count as i64,
            pct_of_total: value.pct_of_total,
            avg_per_tx: value.avg_per_tx,
            color: value.color,
        }
    }
}

#[derive(uniffi::Record)]
pub struct StackedMonthlyOut {
    pub months: Vec<String>,
    pub series: Vec<String>,
    pub color_of: HashMap<String, String>,
    pub matrix: HashMap<String, HashMap<String, f64>>,
}

impl From<RustStackedMonthly> for StackedMonthlyOut {
    fn from(value: RustStackedMonthly) -> Self {
        Self {
            months: value.months,
            series: value.series,
            color_of: value.color_of.into_iter().collect(),
            matrix: value.matrix.into_iter().map(|(month, row)| (month, row.into_iter().collect())).collect(),
        }
    }
}

#[derive(uniffi::Record)]
pub struct TierBucketOut {
    pub label: String,
    pub total: f64,
    pub count: i64,
    pub pct_of_total: f64,
}

impl From<RustTierBucket> for TierBucketOut {
    fn from(value: RustTierBucket) -> Self {
        Self { label: value.label, total: value.total, count: value.count as i64, pct_of_total: value.pct_of_total }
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
    pub monthly_avg_all: f64,
    pub monthly_avg_active: f64,
    pub cv_all_months: f64,
    pub cv_active_only: f64,
    pub total: f64,
    pub color: String,
}

impl From<RustConsistency> for ConsistencyOut {
    fn from(value: RustConsistency) -> Self {
        Self {
            name: value.name,
            presence_pct: value.presence_pct,
            monthly_avg_all: value.monthly_avg_all,
            monthly_avg_active: value.monthly_avg_active,
            cv_all_months: value.cv_all_months,
            cv_active_only: value.cv_active_only,
            total: value.total,
            color: value.color,
        }
    }
}

#[derive(uniffi::Record)]
pub struct GrowthOut {
    pub name: String,
    pub first_half_avg: f64,
    pub second_half_avg: f64,
    pub growth_pct: Option<f64>,
    pub slope_per_month: f64,
    pub slope_pct_of_mean: f64,
    pub total: f64,
    pub color: String,
}

impl From<RustGrowth> for GrowthOut {
    fn from(value: RustGrowth) -> Self {
        Self {
            name: value.name,
            first_half_avg: value.first_half_avg,
            second_half_avg: value.second_half_avg,
            growth_pct: value.growth_pct,
            slope_per_month: value.slope_per_month,
            slope_pct_of_mean: value.slope_pct_of_mean,
            total: value.total,
            color: value.color,
        }
    }
}

#[derive(uniffi::Record)]
pub struct DayTotalOut {
    pub date: String,
    pub total: f64,
    pub count: i64,
}

impl From<RustDayTotal> for DayTotalOut {
    fn from(value: RustDayTotal) -> Self {
        Self { date: value.date, total: value.total, count: value.count as i64 }
    }
}

#[derive(uniffi::Record)]
pub struct TopTxnOut {
    pub id: i64,
    pub date: String,
    pub amount: f64,
    pub category: String,
    pub color: String,
}

impl From<RustTopTxn> for TopTxnOut {
    fn from(value: RustTopTxn) -> Self {
        Self { id: value.id, date: value.date, amount: value.amount, category: value.category, color: value.color }
    }
}

#[derive(uniffi::Record)]
pub struct DailyPointOut {
    pub date: String,
    pub total: f64,
    pub avg7: f64,
    pub avg30: f64,
}

impl From<RustDailyPoint> for DailyPointOut {
    fn from(value: RustDailyPoint) -> Self {
        Self { date: value.date, total: value.total, avg7: value.avg7, avg30: value.avg30 }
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

impl From<RustReport> for AnalyticsReportOut {
    fn from(value: RustReport) -> Self {
        Self {
            baseline: value.baseline.into(),
            monthly: value.monthly.into_iter().map(BucketOut::from).collect(),
            weekly: value.weekly.into_iter().map(BucketOut::from).collect(),
            quarterly: value.quarterly.into_iter().map(BucketOut::from).collect(),
            daily: value.daily.into_iter().map(BucketOut::from).collect(),
            day_of_week: value.day_of_week.into_iter().map(BucketOut::from).collect(),
            month_change: value.month_change.into(),
            categories: value.categories.into_iter().map(CategoryTotalOut::from).collect(),
            super_categories: value.super_categories.into_iter().map(CategoryTotalOut::from).collect(),
            stacked: value.stacked.into(),
            stacked_tags: value.stacked_tags.into(),
            tiers: value.tiers.into_iter().map(TierBucketOut::from).collect(),
            streaks: value.streaks.into_iter().map(StreakOut::from).collect(),
            gaps: value.gaps.into_iter().map(GapOut::from).collect(),
            consistency: value.consistency.into_iter().map(ConsistencyOut::from).collect(),
            growth: value.growth.into_iter().map(GrowthOut::from).collect(),
            top_days: value.top_days.into_iter().map(DayTotalOut::from).collect(),
            top_transactions: value.top_transactions.into_iter().map(TopTxnOut::from).collect(),
            daily_points: value.daily_points.into_iter().map(DailyPointOut::from).collect(),
            month_count: value.month_count as i64,
            has_enough_history: value.has_enough_history,
        }
    }
}

#[derive(uniffi::Record)]
pub struct CategoryComparisonOut {
    pub name: String,
    pub color: String,
    pub total: f64,
    pub share_pct: f64,
    pub baseline: Option<f64>,
    pub change_pct: Option<f64>,
}

impl From<RustCategoryComparison> for CategoryComparisonOut {
    fn from(value: RustCategoryComparison) -> Self {
        Self {
            name: value.name,
            color: value.color,
            total: value.total,
            share_pct: value.share_pct,
            baseline: value.baseline,
            change_pct: value.change_pct,
        }
    }
}

#[derive(uniffi::Enum)]
pub enum HighlightOut {
    CategoryAbove { name: String, change_pct: f64, total: f64 },
    CategoryBelow { name: String, change_pct: f64, total: f64 },
    NewCategory { name: String, total: f64 },
    BiggestDay { date: String, total: f64, count: i64 },
}

impl From<RustHighlight> for HighlightOut {
    fn from(value: RustHighlight) -> Self {
        match value {
            RustHighlight::CategoryAbove { name, change_pct, total } => {
                HighlightOut::CategoryAbove { name, change_pct, total }
            }
            RustHighlight::CategoryBelow { name, change_pct, total } => {
                HighlightOut::CategoryBelow { name, change_pct, total }
            }
            RustHighlight::NewCategory { name, total } => HighlightOut::NewCategory { name, total },
            RustHighlight::BiggestDay { date, total, count } => {
                HighlightOut::BiggestDay { date, total, count: count as i64 }
            }
        }
    }
}

#[derive(uniffi::Record)]
pub struct OverviewOut {
    pub from: String,
    pub to: String,
    pub days: i64,
    pub total: f64,
    pub count: i64,
    pub categories: Vec<CategoryComparisonOut>,
    pub highlights: Vec<HighlightOut>,
}

impl From<RustOverview> for OverviewOut {
    fn from(value: RustOverview) -> Self {
        Self {
            from: value.from,
            to: value.to,
            days: value.days,
            total: value.total,
            count: value.count as i64,
            categories: value.categories.into_iter().map(CategoryComparisonOut::from).collect(),
            highlights: value.highlights.into_iter().map(HighlightOut::from).collect(),
        }
    }
}

#[derive(uniffi::Record)]
pub struct MonthPaceOut {
    pub month: String,
    pub day_of_month: i64,
    pub days_in_month: i64,
    pub spent: f64,
    pub previous_same_day: Option<f64>,
    pub previous_total: Option<f64>,
    pub change_vs_previous_pct: Option<f64>,
    pub projected_total: f64,
}

impl From<RustMonthPace> for MonthPaceOut {
    fn from(value: RustMonthPace) -> Self {
        Self {
            month: value.month,
            day_of_month: value.day_of_month as i64,
            days_in_month: value.days_in_month as i64,
            spent: value.spent,
            previous_same_day: value.previous_same_day,
            previous_total: value.previous_total,
            change_vs_previous_pct: value.change_vs_previous_pct,
            projected_total: value.projected_total,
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
    pub values: Vec<f64>,
    pub total: f64,
    pub txn_count: i64,
    pub presence_pct: f64,
    pub cv_all_months: f64,
    pub monthly_avg_active: f64,
}

impl From<CategorySeries> for CategorySeriesOut {
    fn from(value: CategorySeries) -> Self {
        Self {
            months: value.months,
            values: value.values,
            total: value.total,
            txn_count: value.txn_count as i64,
            presence_pct: value.presence_pct,
            cv_all_months: value.cv_all_months,
            monthly_avg_active: value.monthly_avg_active,
        }
    }
}

#[derive(uniffi::Record)]
pub struct TagComparisonRowOut {
    pub id: i64,
    pub name: String,
    pub color: String,
    pub total: f64,
    pub count: i64,
    pub avg: f64,
    pub share: f64,
    pub values: Vec<f64>,
}

#[derive(uniffi::Record)]
pub struct TagComparisonOut {
    pub months: Vec<String>,
    pub rows: Vec<TagComparisonRowOut>,
    pub grand_total: f64,
}

impl From<TagComparison> for TagComparisonOut {
    fn from(value: TagComparison) -> Self {
        Self {
            months: value.months,
            rows: value
                .rows
                .into_iter()
                .map(|row| TagComparisonRowOut {
                    id: row.id,
                    name: row.name,
                    color: row.color,
                    total: row.total,
                    count: row.count as i64,
                    avg: row.avg,
                    share: row.share,
                    values: row.values,
                })
                .collect(),
            grand_total: value.grand_total,
        }
    }
}

#[derive(uniffi::Record)]
pub struct DrillTagOut {
    pub id: i64,
    pub name: String,
    pub color: String,
    pub total: f64,
    pub count: i64,
}

#[derive(uniffi::Record)]
pub struct MonthValueOut {
    pub month: String,
    pub total: f64,
}

#[derive(uniffi::Record)]
pub struct DrillDownOut {
    pub from: String,
    pub to: String,
    pub total: f64,
    pub count: i64,
    pub avg_per_tx: f64,
    pub share_pct: f64,
    pub baseline: Option<f64>,
    pub change_pct: Option<f64>,
    pub months: Vec<MonthValueOut>,
    pub tags: Vec<DrillTagOut>,
    pub expenses: Vec<crate::records::ExpenseRecordOut>,
}

impl DrillDownOut {
    pub(crate) fn new(value: RustDrillDown, expenses: Vec<crate::records::ExpenseRecordOut>) -> Self {
        Self {
            from: value.from,
            to: value.to,
            total: value.total,
            count: value.count as i64,
            avg_per_tx: value.avg_per_tx,
            share_pct: value.share_pct,
            baseline: value.baseline,
            change_pct: value.change_pct,
            months: value.months.into_iter().map(|month| MonthValueOut { month: month.month, total: month.total }).collect(),
            tags: value
                .tags
                .into_iter()
                .map(|tag| DrillTagOut {
                    id: tag.id,
                    name: tag.name,
                    color: tag.color,
                    total: tag.total,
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
