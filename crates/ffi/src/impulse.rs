use analytics::impulse::{
    Impulse, ImpulseDayPart, ImpulseHeatCell, ImpulseMonth, ImpulseOptions, ImpulseRules, ImpulseTag, ImpulseTrend,
    ImpulseWeekday,
};
use store::error::ErrorCode;

use crate::error::FfiError;

fn count(value: usize) -> i64 {
    i64::try_from(value).unwrap_or(i64::MAX)
}

#[derive(uniffi::Record)]
pub struct ImpulseOptionsInput {
    pub threshold_minor: Option<i64>,
    pub tag_ids: Option<Vec<i64>>,
}

impl ImpulseOptionsInput {
    pub(crate) fn into_options(self, from: String, to: String) -> Result<ImpulseOptions, FfiError> {
        if self.threshold_minor.is_some_and(|minor| minor <= 0) {
            return Err(FfiError::invalid(ErrorCode::AmountNotPositive));
        }
        Ok(ImpulseOptions {
            threshold_minor: self.threshold_minor,
            tag_ids: self.tag_ids.unwrap_or_default(),
            from,
            to,
        })
    }
}

#[derive(uniffi::Enum)]
pub enum ImpulseTrendOut {
    Up,
    Down,
    Flat,
    NoEarlier,
}

impl From<ImpulseTrend> for ImpulseTrendOut {
    fn from(trend: ImpulseTrend) -> Self {
        match trend {
            ImpulseTrend::Up => Self::Up,
            ImpulseTrend::Down => Self::Down,
            ImpulseTrend::Flat => Self::Flat,
            ImpulseTrend::NoEarlier => Self::NoEarlier,
        }
    }
}

#[derive(uniffi::Enum)]
pub enum ImpulseDayPartOut {
    Night,
    Morning,
    Afternoon,
    Evening,
}

impl From<ImpulseDayPart> for ImpulseDayPartOut {
    fn from(part: ImpulseDayPart) -> Self {
        match part {
            ImpulseDayPart::Night => Self::Night,
            ImpulseDayPart::Morning => Self::Morning,
            ImpulseDayPart::Afternoon => Self::Afternoon,
            ImpulseDayPart::Evening => Self::Evening,
        }
    }
}

#[derive(uniffi::Record)]
pub struct ImpulseMonthOut {
    pub month: String,
    pub small_count: i64,
    pub purchase_count: i64,
    pub small_total_minor: i64,
    pub rate_pct: f64,
}

impl From<ImpulseMonth> for ImpulseMonthOut {
    fn from(month: ImpulseMonth) -> Self {
        Self {
            month: month.month,
            small_count: count(month.small_count),
            purchase_count: count(month.purchase_count),
            small_total_minor: month.small_total_minor,
            rate_pct: month.rate_pct,
        }
    }
}

#[derive(uniffi::Record)]
pub struct ImpulseTagOut {
    pub tag_id: i64,
    pub name: String,
    pub color: String,
    pub count: i64,
    pub total_minor: i64,
}

impl From<ImpulseTag> for ImpulseTagOut {
    fn from(tag: ImpulseTag) -> Self {
        Self {
            tag_id: tag.tag_id,
            name: tag.name,
            color: tag.color,
            count: count(tag.count),
            total_minor: tag.total_minor,
        }
    }
}

#[derive(uniffi::Record)]
pub struct ImpulseWeekdayTotalOut {
    pub iso_weekday: u32,
    pub count: i64,
    pub total_minor: i64,
}

impl From<ImpulseWeekday> for ImpulseWeekdayTotalOut {
    fn from(day: ImpulseWeekday) -> Self {
        Self { iso_weekday: day.iso_weekday, count: count(day.count), total_minor: day.total_minor }
    }
}

#[derive(uniffi::Record)]
pub struct ImpulseTimeCellOut {
    pub iso_weekday: u32,
    pub part: ImpulseDayPartOut,
    pub count: i64,
    pub total_minor: i64,
}

impl From<ImpulseHeatCell> for ImpulseTimeCellOut {
    fn from(cell: ImpulseHeatCell) -> Self {
        Self {
            iso_weekday: cell.iso_weekday,
            part: cell.part.into(),
            count: count(cell.count),
            total_minor: cell.total_minor,
        }
    }
}

#[derive(uniffi::Record)]
pub struct ImpulseRulesOut {
    pub percentile: f64,
    pub step_minor: i64,
    pub floor_minor: i64,
    pub cap_minor: i64,
    pub fallback_minor: i64,
    pub flat_band_pts: f64,
    pub day_part_end_hours: Vec<u32>,
}

impl From<ImpulseRules> for ImpulseRulesOut {
    fn from(rules: ImpulseRules) -> Self {
        Self {
            percentile: rules.percentile,
            step_minor: rules.step_minor,
            floor_minor: rules.floor_minor,
            cap_minor: rules.cap_minor,
            fallback_minor: rules.fallback_minor,
            flat_band_pts: rules.flat_band_pts,
            day_part_end_hours: rules.day_part_end_hours,
        }
    }
}

#[derive(uniffi::Record)]
pub struct ImpulseOut {
    pub rules: ImpulseRulesOut,
    pub threshold_minor: i64,
    pub auto_threshold_minor: i64,
    pub tag_ids: Vec<i64>,
    pub default_tag_ids: Vec<i64>,
    pub uses_default_tags: bool,
    pub history_count: i64,
    pub transaction_count: i64,
    pub current: Option<ImpulseMonthOut>,
    pub previous: Option<ImpulseMonthOut>,
    pub trend: ImpulseTrendOut,
    pub trend_delta_pts: f64,
    pub trend_points: i64,
    pub average_minor: i64,
    pub top_tags: Vec<ImpulseTagOut>,
    pub months: Vec<ImpulseMonthOut>,
    pub weekdays: Vec<ImpulseWeekdayTotalOut>,
    pub heat: Vec<ImpulseTimeCellOut>,
    pub period_count: i64,
    pub period_total_minor: i64,
    pub untimed_count: i64,
}

impl From<Impulse> for ImpulseOut {
    fn from(report: Impulse) -> Self {
        Self {
            rules: report.rules.into(),
            threshold_minor: report.threshold_minor,
            auto_threshold_minor: report.auto_threshold_minor,
            tag_ids: report.tag_ids,
            default_tag_ids: report.default_tag_ids,
            uses_default_tags: report.uses_default_tags,
            history_count: count(report.history_count),
            transaction_count: count(report.transaction_count),
            current: report.current.map(ImpulseMonthOut::from),
            previous: report.previous.map(ImpulseMonthOut::from),
            trend: report.trend.into(),
            trend_delta_pts: report.trend_delta_pts,
            trend_points: report.trend_points,
            average_minor: report.average_minor,
            top_tags: all(report.top_tags),
            months: all(report.months),
            weekdays: all(report.weekdays),
            heat: all(report.heat),
            period_count: count(report.period_count),
            period_total_minor: report.period_total_minor,
            untimed_count: count(report.untimed_count),
        }
    }
}

fn all<T, U: From<T>>(values: Vec<T>) -> Vec<U> {
    values.into_iter().map(U::from).collect()
}
