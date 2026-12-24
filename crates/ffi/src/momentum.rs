use analytics::momentum::{
    Momentum, MomentumBin, MomentumCategory, MomentumDay, MomentumEvent, MomentumOptions, MomentumOther, MomentumRules,
    MomentumVerdict,
};
use store::error::ErrorCode;

use crate::error::FfiError;

fn count(value: usize) -> i64 {
    i64::try_from(value).unwrap_or(i64::MAX)
}

#[derive(uniffi::Record)]
pub struct MomentumOptionsInput {
    pub threshold_minor: Option<i64>,
    pub excluded_tag_ids: Vec<i64>,
}

impl MomentumOptionsInput {
    pub(crate) fn into_options(self, from: String, to: String) -> Result<MomentumOptions, FfiError> {
        if self.threshold_minor.is_some_and(|minor| minor <= 0) {
            return Err(FfiError::invalid(ErrorCode::AmountNotPositive));
        }
        Ok(MomentumOptions { threshold_minor: self.threshold_minor, excluded_tag_ids: self.excluded_tag_ids, from, to })
    }
}

#[derive(uniffi::Enum)]
pub enum MomentumVerdictOut {
    Busier,
    Quieter,
    Same,
    NotEnough,
}

impl From<MomentumVerdict> for MomentumVerdictOut {
    fn from(verdict: MomentumVerdict) -> Self {
        match verdict {
            MomentumVerdict::Busier => Self::Busier,
            MomentumVerdict::Quieter => Self::Quieter,
            MomentumVerdict::Same => Self::Same,
            MomentumVerdict::NotEnough => Self::NotEnough,
        }
    }
}

#[derive(uniffi::Record)]
pub struct MomentumDayOut {
    pub date: String,
    pub total_minor: i64,
    pub other_big_minor: i64,
    pub future: bool,
}

impl From<MomentumDay> for MomentumDayOut {
    fn from(day: MomentumDay) -> Self {
        Self { date: day.date, total_minor: day.total_minor, other_big_minor: day.other_big_minor, future: day.future }
    }
}

#[derive(uniffi::Record)]
pub struct MomentumOtherBuyOut {
    pub id: i64,
    pub date: String,
    pub amount_minor: i64,
    pub tag_id: Option<i64>,
    pub category: String,
    pub color: String,
}

impl From<MomentumOther> for MomentumOtherBuyOut {
    fn from(other: MomentumOther) -> Self {
        Self {
            id: other.id,
            date: other.date,
            amount_minor: other.amount_minor,
            tag_id: other.tag_id,
            category: other.category,
            color: other.color,
        }
    }
}

#[derive(uniffi::Record)]
pub struct MomentumPurchaseOut {
    pub id: i64,
    pub date: String,
    pub amount_minor: i64,
    pub tag_id: Option<i64>,
    pub category: String,
    pub color: String,
    pub tags: Vec<String>,
    pub before_total_minor: i64,
    pub after_total_minor: i64,
    pub baseline_week_minor: i64,
    pub ratio: f64,
    pub still_counting: bool,
    pub days_elapsed: i64,
    pub before: Vec<MomentumDayOut>,
    pub after: Vec<MomentumDayOut>,
    pub others: Vec<MomentumOtherBuyOut>,
    pub others_total_minor: i64,
}

impl From<MomentumEvent> for MomentumPurchaseOut {
    fn from(event: MomentumEvent) -> Self {
        Self {
            id: event.id,
            date: event.date,
            amount_minor: event.amount_minor,
            tag_id: event.tag_id,
            category: event.category,
            color: event.color,
            tags: event.tags,
            before_total_minor: event.before_total_minor,
            after_total_minor: event.after_total_minor,
            baseline_week_minor: event.baseline_week_minor,
            ratio: event.ratio,
            still_counting: event.still_counting,
            days_elapsed: event.days_elapsed,
            before: all(event.before),
            after: all(event.after),
            others: all(event.others),
            others_total_minor: event.others_total_minor,
        }
    }
}

#[derive(uniffi::Record)]
pub struct MomentumBinOut {
    pub min_ratio: Option<f64>,
    pub max_ratio: Option<f64>,
    pub count: i64,
}

impl From<MomentumBin> for MomentumBinOut {
    fn from(bin: MomentumBin) -> Self {
        Self { min_ratio: bin.min_ratio, max_ratio: bin.max_ratio, count: count(bin.count) }
    }
}

#[derive(uniffi::Record)]
pub struct MomentumCategoryAverageOut {
    pub tag_id: Option<i64>,
    pub category: String,
    pub color: String,
    pub count: i64,
    pub average_ratio: f64,
}

impl From<MomentumCategory> for MomentumCategoryAverageOut {
    fn from(category: MomentumCategory) -> Self {
        Self {
            tag_id: category.tag_id,
            category: category.category,
            color: category.color,
            count: count(category.count),
            average_ratio: category.average_ratio,
        }
    }
}

#[derive(uniffi::Record)]
pub struct MomentumRulesOut {
    pub floor_minor: i64,
    pub top_percent: f64,
    pub busier_at: f64,
    pub quieter_at: f64,
    pub min_counted: i64,
    pub window_days: i64,
}

impl From<MomentumRules> for MomentumRulesOut {
    fn from(rules: MomentumRules) -> Self {
        Self {
            floor_minor: rules.floor_minor,
            top_percent: rules.top_percent,
            busier_at: rules.busier_at,
            quieter_at: rules.quieter_at,
            min_counted: count(rules.min_counted),
            window_days: rules.window_days,
        }
    }
}

#[derive(uniffi::Record)]
pub struct MomentumOut {
    pub rules: MomentumRulesOut,
    pub verdict: MomentumVerdictOut,
    pub average_ratio: f64,
    pub change_pct: f64,
    pub threshold_minor: i64,
    pub auto_threshold_minor: i64,
    pub normal_week_minor: i64,
    pub normal_day_minor: i64,
    pub transaction_count: i64,
    pub counted_count: i64,
    pub still_counting_count: i64,
    pub events: Vec<MomentumPurchaseOut>,
    pub bins: Vec<MomentumBinOut>,
    pub by_category: Vec<MomentumCategoryAverageOut>,
}

impl From<Momentum> for MomentumOut {
    fn from(report: Momentum) -> Self {
        Self {
            rules: report.rules.into(),
            verdict: report.verdict.into(),
            average_ratio: report.average_ratio,
            change_pct: report.change_pct,
            threshold_minor: report.threshold_minor,
            auto_threshold_minor: report.auto_threshold_minor,
            normal_week_minor: report.normal_week_minor,
            normal_day_minor: report.normal_day_minor,
            transaction_count: count(report.transaction_count),
            counted_count: count(report.counted_count),
            still_counting_count: count(report.still_counting_count),
            events: all(report.events),
            bins: all(report.bins),
            by_category: all(report.by_category),
        }
    }
}

fn all<T, U: From<T>>(values: Vec<T>) -> Vec<U> {
    values.into_iter().map(U::from).collect()
}
