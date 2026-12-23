use analytics::extended::anomalies::{
    AnomalyBadge, CategoryRollingSeries, HeatmapCell, MonthlyAnomalyRate, ReactivationLane, RollingAnomaly,
    RollingLabel, RollingPoint, RollingReport, ZScoreAnomaly, ZScoreReport,
};
use analytics::extended::impulse::{
    ImpulseCategory, ImpulseHeatCell, ImpulseMonthly, ImpulseReport, ImpulseWeekday, Trend,
};
use analytics::extended::insights::{InsightMetric, InsightText, MetricLinkInsight};
use analytics::extended::momentum::{
    MomentumBar, MomentumCategory, MomentumEvent, MomentumLabel, MomentumReport, RatioBin,
};
use analytics::extended::projection::{
    CategoryProjection, PacePoint, ProjectionPoint, ProjectionReport, RemainingMonth, TrafficLight,
    YearEndCategoryProjection, YearEndReport,
};
use analytics::extended::scenarios::{
    GoalTimeline, SavingsProposal, ScenarioCategory, ScenarioImpact, ScenarioPreset, ScenarioPresetKind,
    ScenarioReport, ScenarioRule, ScenarioRuleType,
};
use analytics::extended::{ExtendedOptions, ExtendedReport, ProjectionMethod};
use analytics::money::{major_to_minor, minor_to_major};

fn count(value: usize) -> i64 {
    value as i64
}

#[derive(Clone, Copy)]
pub(crate) struct Units(pub(crate) u32);

impl Units {
    fn minor(self, major: f64) -> i64 {
        major_to_minor(major, self.0)
    }

    fn minors(self, majors: Vec<f64>) -> Vec<i64> {
        majors.into_iter().map(|major| self.minor(major)).collect()
    }

    fn optional(self, major: Option<f64>) -> Option<i64> {
        major.map(|major| self.minor(major))
    }

    fn major(self, minor: i64) -> f64 {
        minor_to_major(minor, self.0)
    }
}

fn all<T, U: From<T>>(values: Vec<T>) -> Vec<U> {
    values.into_iter().map(U::from).collect()
}

#[derive(uniffi::Enum, Clone, Copy)]
pub enum ProjectionMethodInput {
    Trailing,
    Linear,
    Weighted,
}

impl From<ProjectionMethodInput> for ProjectionMethod {
    fn from(input: ProjectionMethodInput) -> Self {
        match input {
            ProjectionMethodInput::Trailing => Self::Trailing,
            ProjectionMethodInput::Linear => Self::Linear,
            ProjectionMethodInput::Weighted => Self::Weighted,
        }
    }
}

impl From<ProjectionMethod> for ProjectionMethodInput {
    fn from(method: ProjectionMethod) -> Self {
        match method {
            ProjectionMethod::Trailing => Self::Trailing,
            ProjectionMethod::Linear => Self::Linear,
            ProjectionMethod::Weighted => Self::Weighted,
        }
    }
}

#[derive(uniffi::Record)]
pub struct ExtendedOptionsInput {
    pub impulse_threshold_minor: Option<i64>,
    pub impulse_categories: Vec<String>,
    pub projection_method: ProjectionMethodInput,
}

impl ExtendedOptionsInput {
    pub(crate) fn into_options(self, from: String, to: String, units: Units) -> ExtendedOptions {
        ExtendedOptions {
            impulse_threshold: self.impulse_threshold_minor.map(|minor| units.major(minor)),
            impulse_categories: self.impulse_categories,
            projection_method: self.projection_method.into(),
            from,
            to,
        }
    }
}

#[derive(uniffi::Enum)]
pub enum AnomalyBadgeOut {
    Notable,
    Anomaly,
    Extreme,
}

impl From<AnomalyBadge> for AnomalyBadgeOut {
    fn from(badge: AnomalyBadge) -> Self {
        match badge {
            AnomalyBadge::Notable => Self::Notable,
            AnomalyBadge::Anomaly => Self::Anomaly,
            AnomalyBadge::Extreme => Self::Extreme,
        }
    }
}

#[derive(uniffi::Record)]
pub struct ZScoreAnomalyOut {
    pub id: i64,
    pub date: String,
    pub amount_minor: i64,
    pub category: String,
    pub color: String,
    pub z_score: f64,
    pub badge: AnomalyBadgeOut,
    pub mean_minor: i64,
    pub median_minor: i64,
    pub std_minor: i64,
    pub multiple_of_median: Option<f64>,
}

impl ZScoreAnomalyOut {
    fn new(value: ZScoreAnomaly, units: Units) -> Self {
        Self {
            id: value.id,
            date: value.date,
            amount_minor: units.minor(value.amount),
            category: value.category,
            color: value.color,
            z_score: value.z_score,
            badge: value.badge.into(),
            mean_minor: units.minor(value.mean),
            median_minor: units.minor(value.median),
            std_minor: units.minor(value.std),
            multiple_of_median: value.multiple_of_median,
        }
    }
}

#[derive(uniffi::Record)]
pub struct MonthlyAnomalyRateOut {
    pub month: String,
    pub flagged: i64,
    pub total: i64,
    pub rate: f64,
}

impl From<MonthlyAnomalyRate> for MonthlyAnomalyRateOut {
    fn from(value: MonthlyAnomalyRate) -> Self {
        Self { month: value.month, flagged: count(value.flagged), total: count(value.total), rate: value.rate }
    }
}

#[derive(uniffi::Record)]
pub struct HeatmapCellOut {
    pub category: String,
    pub month: String,
    pub count: i64,
}

impl From<HeatmapCell> for HeatmapCellOut {
    fn from(value: HeatmapCell) -> Self {
        Self { category: value.category, month: value.month, count: count(value.count) }
    }
}

#[derive(uniffi::Record)]
pub struct ZScoreReportOut {
    pub anomalies: Vec<ZScoreAnomalyOut>,
    pub monthly_rates: Vec<MonthlyAnomalyRateOut>,
    pub heatmap_months: Vec<String>,
    pub heatmap_categories: Vec<String>,
    pub heatmap: Vec<HeatmapCellOut>,
    pub baseline_pct: f64,
}

impl ZScoreReportOut {
    fn new(value: ZScoreReport, units: Units) -> Self {
        Self {
            anomalies: value.anomalies.into_iter().map(|row| ZScoreAnomalyOut::new(row, units)).collect(),
            monthly_rates: all(value.monthly_rates),
            heatmap_months: value.heatmap_months,
            heatmap_categories: value.heatmap_categories,
            heatmap: all(value.heatmap),
            baseline_pct: value.baseline_pct,
        }
    }
}

#[derive(uniffi::Record)]
pub struct RollingPointOut {
    pub id: i64,
    pub date: String,
    pub amount_minor: i64,
    pub rolling_median_minor: i64,
    pub last30_max_minor: i64,
    pub is_flagged: bool,
}

impl RollingPointOut {
    fn new(value: RollingPoint, units: Units) -> Self {
        Self {
            id: value.id,
            date: value.date,
            amount_minor: units.minor(value.amount),
            rolling_median_minor: units.minor(value.rolling_median),
            last30_max_minor: units.minor(value.last30_max),
            is_flagged: value.is_flagged,
        }
    }
}

#[derive(uniffi::Enum)]
pub enum RollingLabelOut {
    FreshReturn,
    Spike,
    FreshSpike,
}

impl From<RollingLabel> for RollingLabelOut {
    fn from(label: RollingLabel) -> Self {
        match label {
            RollingLabel::FreshReturn => Self::FreshReturn,
            RollingLabel::Spike => Self::Spike,
            RollingLabel::FreshSpike => Self::FreshSpike,
        }
    }
}

#[derive(uniffi::Record)]
pub struct RollingAnomalyOut {
    pub id: i64,
    pub date: String,
    pub amount_minor: i64,
    pub category: String,
    pub color: String,
    pub rolling_median_minor: i64,
    pub last30_max_minor: i64,
    pub gap_days: Option<i64>,
    pub ratio_to_median: Option<f64>,
    pub ratio_to_max: Option<f64>,
    pub flags_both: bool,
    pub label: RollingLabelOut,
}

impl RollingAnomalyOut {
    fn new(value: RollingAnomaly, units: Units) -> Self {
        Self {
            id: value.id,
            date: value.date,
            amount_minor: units.minor(value.amount),
            category: value.category,
            color: value.color,
            rolling_median_minor: units.minor(value.rolling_median),
            last30_max_minor: units.minor(value.last30_max),
            gap_days: value.gap_days,
            ratio_to_median: value.ratio_to_median,
            ratio_to_max: value.ratio_to_max,
            flags_both: value.flags_both,
            label: value.label.into(),
        }
    }
}

#[derive(uniffi::Record)]
pub struct ReactivationPeriodOut {
    pub start: String,
    pub end: String,
}

#[derive(uniffi::Record)]
pub struct ReactivationMarkOut {
    pub date: String,
    pub gap_days: i64,
}

#[derive(uniffi::Record)]
pub struct ReactivationLaneOut {
    pub category: String,
    pub color: String,
    pub periods: Vec<ReactivationPeriodOut>,
    pub marks: Vec<ReactivationMarkOut>,
}

impl From<ReactivationLane> for ReactivationLaneOut {
    fn from(value: ReactivationLane) -> Self {
        Self {
            category: value.category,
            color: value.color,
            periods: value
                .periods
                .into_iter()
                .map(|period| ReactivationPeriodOut { start: period.start, end: period.end })
                .collect(),
            marks: value
                .marks
                .into_iter()
                .map(|mark| ReactivationMarkOut { date: mark.date, gap_days: mark.gap_days })
                .collect(),
        }
    }
}

#[derive(uniffi::Record)]
pub struct CategoryRollingSeriesOut {
    pub category: String,
    pub points: Vec<RollingPointOut>,
}

impl CategoryRollingSeriesOut {
    fn new(value: CategoryRollingSeries, units: Units) -> Self {
        Self {
            category: value.category,
            points: value.points.into_iter().map(|point| RollingPointOut::new(point, units)).collect(),
        }
    }
}

#[derive(uniffi::Record)]
pub struct RollingReportOut {
    pub anomalies: Vec<RollingAnomalyOut>,
    pub categories: Vec<String>,
    pub series_by_category: Vec<CategoryRollingSeriesOut>,
    pub reactivations: Vec<ReactivationLaneOut>,
    pub first_date: Option<String>,
    pub last_date: Option<String>,
}

fn rolling_out(value: RollingReport, has_rows: bool, units: Units) -> RollingReportOut {
    let date =
        |day: i64| has_rows.then(|| analytics::calendar::format_date(analytics::calendar::date_from_day_index(day)));
    RollingReportOut {
        first_date: date(value.min_day),
        last_date: date(value.max_day),
        anomalies: value.anomalies.into_iter().map(|row| RollingAnomalyOut::new(row, units)).collect(),
        categories: value.categories,
        series_by_category: value
            .series_by_category
            .into_iter()
            .map(|series| CategoryRollingSeriesOut::new(series, units))
            .collect(),
        reactivations: all(value.reactivations),
    }
}

#[derive(uniffi::Record)]
pub struct ImpulseCategoryOut {
    pub category: String,
    pub color: String,
    pub count: i64,
    pub total_minor: i64,
    pub default_included: bool,
}

impl ImpulseCategoryOut {
    fn new(value: ImpulseCategory, units: Units) -> Self {
        Self {
            category: value.category,
            color: value.color,
            count: count(value.count),
            total_minor: units.minor(value.total),
            default_included: value.default_included,
        }
    }
}

#[derive(uniffi::Record)]
pub struct ImpulseMonthlyOut {
    pub month: String,
    pub impulse_count: i64,
    pub total_count: i64,
    pub impulse_total_minor: i64,
    pub rate: f64,
}

impl ImpulseMonthlyOut {
    fn new(value: ImpulseMonthly, units: Units) -> Self {
        Self {
            month: value.month,
            impulse_count: count(value.impulse_count),
            total_count: count(value.total_count),
            impulse_total_minor: units.minor(value.impulse_total),
            rate: value.rate,
        }
    }
}

#[derive(uniffi::Record)]
pub struct ImpulseWeekdayOut {
    pub weekday: String,
    pub count: i64,
    pub total_minor: i64,
}

impl ImpulseWeekdayOut {
    fn new(value: ImpulseWeekday, units: Units) -> Self {
        Self { weekday: value.weekday, count: count(value.count), total_minor: units.minor(value.total) }
    }
}

#[derive(uniffi::Record)]
pub struct ImpulseHeatCellOut {
    pub weekday: String,
    pub period: String,
    pub count: i64,
    pub total_minor: i64,
}

impl ImpulseHeatCellOut {
    fn new(value: ImpulseHeatCell, units: Units) -> Self {
        Self {
            weekday: value.weekday,
            period: value.period,
            count: count(value.count),
            total_minor: units.minor(value.total),
        }
    }
}

#[derive(uniffi::Enum)]
pub enum TrendOut {
    Up,
    Down,
    Flat,
}

impl From<Trend> for TrendOut {
    fn from(trend: Trend) -> Self {
        match trend {
            Trend::Up => Self::Up,
            Trend::Down => Self::Down,
            Trend::Flat => Self::Flat,
        }
    }
}

#[derive(uniffi::Record)]
pub struct ImpulseReportOut {
    pub default_threshold_minor: i64,
    pub threshold_minor: i64,
    pub available_categories: Vec<ImpulseCategoryOut>,
    pub active_categories: Vec<String>,
    pub current_month: String,
    pub rate: f64,
    pub total_minor: i64,
    pub count: i64,
    pub average_minor: i64,
    pub trend: TrendOut,
    pub trend_delta_pct: f64,
    pub top_categories: Vec<ImpulseCategoryOut>,
    pub monthly: Vec<ImpulseMonthlyOut>,
    pub weekday: Vec<ImpulseWeekdayOut>,
    pub day_time: Vec<ImpulseHeatCellOut>,
}

impl ImpulseReportOut {
    fn new(value: ImpulseReport, units: Units) -> Self {
        let categories = |rows: Vec<ImpulseCategory>| -> Vec<ImpulseCategoryOut> {
            rows.into_iter().map(|row| ImpulseCategoryOut::new(row, units)).collect()
        };
        Self {
            default_threshold_minor: units.minor(value.default_threshold),
            threshold_minor: units.minor(value.threshold),
            available_categories: categories(value.available_categories),
            active_categories: value.active_categories,
            current_month: value.current_month,
            rate: value.rate,
            total_minor: units.minor(value.total),
            count: count(value.count),
            average_minor: units.minor(value.average),
            trend: value.trend.into(),
            trend_delta_pct: value.trend_delta_pct,
            top_categories: categories(value.top_categories),
            monthly: value.monthly.into_iter().map(|row| ImpulseMonthlyOut::new(row, units)).collect(),
            weekday: value.weekday.into_iter().map(|row| ImpulseWeekdayOut::new(row, units)).collect(),
            day_time: value.day_time.into_iter().map(|row| ImpulseHeatCellOut::new(row, units)).collect(),
        }
    }
}

#[derive(uniffi::Record)]
pub struct MomentumBarOut {
    pub date: String,
    pub total_minor: i64,
}

impl MomentumBarOut {
    fn all(values: Vec<MomentumBar>, units: Units) -> Vec<Self> {
        values.into_iter().map(|bar| Self { date: bar.date, total_minor: units.minor(bar.total) }).collect()
    }
}

#[derive(uniffi::Record)]
pub struct MomentumEventOut {
    pub id: i64,
    pub date: String,
    pub amount_minor: i64,
    pub category: String,
    pub color: String,
    pub pre_total_minor: i64,
    pub post_total_minor: i64,
    pub baseline_week_minor: i64,
    pub ratio: f64,
    pub pre_bars: Vec<MomentumBarOut>,
    pub post_bars: Vec<MomentumBarOut>,
}

impl MomentumEventOut {
    fn new(value: MomentumEvent, units: Units) -> Self {
        Self {
            id: value.id,
            date: value.date,
            amount_minor: units.minor(value.amount),
            category: value.category,
            color: value.color,
            pre_total_minor: units.minor(value.pre_total),
            post_total_minor: units.minor(value.post_total),
            baseline_week_minor: units.minor(value.baseline_week),
            ratio: value.ratio,
            pre_bars: MomentumBarOut::all(value.pre_bars, units),
            post_bars: MomentumBarOut::all(value.post_bars, units),
        }
    }
}

#[derive(uniffi::Record)]
pub struct MomentumCategoryOut {
    pub category: String,
    pub color: String,
    pub count: i64,
    pub average_ratio: f64,
}

impl From<MomentumCategory> for MomentumCategoryOut {
    fn from(value: MomentumCategory) -> Self {
        Self {
            category: value.category,
            color: value.color,
            count: count(value.count),
            average_ratio: value.average_ratio,
        }
    }
}

#[derive(uniffi::Record)]
pub struct RatioBinOut {
    pub label: String,
    pub count: i64,
}

impl From<RatioBin> for RatioBinOut {
    fn from(value: RatioBin) -> Self {
        Self { label: value.label, count: count(value.count) }
    }
}

#[derive(uniffi::Enum)]
pub enum MomentumLabelOut {
    Restraint,
    Neutral,
    Momentum,
}

impl From<MomentumLabel> for MomentumLabelOut {
    fn from(label: MomentumLabel) -> Self {
        match label {
            MomentumLabel::Restraint => Self::Restraint,
            MomentumLabel::Neutral => Self::Neutral,
            MomentumLabel::Momentum => Self::Momentum,
        }
    }
}

#[derive(uniffi::Record)]
pub struct MomentumReportOut {
    pub label: MomentumLabelOut,
    pub average_ratio: f64,
    pub change_pct: f64,
    pub large_threshold_minor: i64,
    pub normal_week_minor: i64,
    pub events: Vec<MomentumEventOut>,
    pub ratio_bins: Vec<RatioBinOut>,
    pub by_category: Vec<MomentumCategoryOut>,
}

impl MomentumReportOut {
    fn new(value: MomentumReport, units: Units) -> Self {
        Self {
            label: value.label.into(),
            average_ratio: value.average_ratio,
            change_pct: value.change_pct,
            large_threshold_minor: units.minor(value.large_threshold),
            normal_week_minor: units.minor(value.normal_week),
            events: value.events.into_iter().map(|event| MomentumEventOut::new(event, units)).collect(),
            ratio_bins: all(value.ratio_bins),
            by_category: all(value.by_category),
        }
    }
}

#[derive(uniffi::Record)]
pub struct MonthlyTotalOut {
    pub month: String,
    pub total_minor: i64,
}

#[derive(uniffi::Record)]
pub struct ProjectionPointOut {
    pub month: String,
    pub central_minor: i64,
    pub low_minor: i64,
    pub high_minor: i64,
}

impl ProjectionPointOut {
    fn new(value: ProjectionPoint, units: Units) -> Self {
        Self {
            month: value.month,
            central_minor: units.minor(value.central),
            low_minor: units.minor(value.low),
            high_minor: units.minor(value.high),
        }
    }
}

#[derive(uniffi::Record)]
pub struct CategoryProjectionOut {
    pub category: String,
    pub color: String,
    pub recent_minor: Vec<i64>,
    pub projected_minor: i64,
    pub recent_max_minor: i64,
    pub exceeds_recent_max: bool,
}

impl CategoryProjectionOut {
    fn new(value: CategoryProjection, units: Units) -> Self {
        Self {
            category: value.category,
            color: value.color,
            recent_minor: units.minors(value.recent),
            projected_minor: units.minor(value.projected),
            recent_max_minor: units.minor(value.recent_max),
            exceeds_recent_max: value.exceeds_recent_max,
        }
    }
}

#[derive(uniffi::Record)]
pub struct ProjectionReportOut {
    pub method: ProjectionMethodInput,
    pub actual: Vec<MonthlyTotalOut>,
    pub forecast: Vec<ProjectionPointOut>,
    pub next_month: Option<ProjectionPointOut>,
    pub three_month_average_minor: i64,
    pub direction_pct: f64,
    pub by_category: Vec<CategoryProjectionOut>,
}

impl ProjectionReportOut {
    fn new(value: ProjectionReport, units: Units) -> Self {
        Self {
            method: value.method.into(),
            actual: value
                .actual
                .into_iter()
                .map(|row| MonthlyTotalOut { month: row.month, total_minor: units.minor(row.total) })
                .collect(),
            forecast: value.forecast.into_iter().map(|point| ProjectionPointOut::new(point, units)).collect(),
            next_month: value.next_month.map(|point| ProjectionPointOut::new(point, units)),
            three_month_average_minor: units.minor(value.three_month_average),
            direction_pct: value.direction_pct,
            by_category: value.by_category.into_iter().map(|row| CategoryProjectionOut::new(row, units)).collect(),
        }
    }
}

#[derive(uniffi::Enum)]
pub enum TrafficLightOut {
    Green,
    Amber,
    Red,
}

impl From<TrafficLight> for TrafficLightOut {
    fn from(light: TrafficLight) -> Self {
        match light {
            TrafficLight::Green => Self::Green,
            TrafficLight::Amber => Self::Amber,
            TrafficLight::Red => Self::Red,
        }
    }
}

#[derive(uniffi::Record)]
pub struct PacePointOut {
    pub day: u32,
    pub current_minor: Option<i64>,
    pub prior_minor: Option<i64>,
    pub projection_minor: Option<i64>,
}

impl PacePointOut {
    fn new(value: PacePoint, units: Units) -> Self {
        Self {
            day: value.label.parse().unwrap_or_default(),
            current_minor: units.optional(value.current),
            prior_minor: units.optional(value.prior),
            projection_minor: units.optional(value.projection),
        }
    }
}

#[derive(uniffi::Record)]
pub struct YearEndCategoryOut {
    pub category: String,
    pub color: String,
    pub projected_annual_minor: i64,
    pub prior_annual_minor: i64,
    pub growth_pct: Option<f64>,
    pub beat_prior: bool,
}

impl YearEndCategoryOut {
    fn new(value: YearEndCategoryProjection, units: Units) -> Self {
        Self {
            category: value.category,
            color: value.color,
            projected_annual_minor: units.minor(value.projected_annual),
            prior_annual_minor: units.minor(value.prior_annual),
            growth_pct: value.growth_pct,
            beat_prior: value.beat_prior,
        }
    }
}

#[derive(uniffi::Record)]
pub struct RemainingMonthOut {
    pub month: String,
    pub actual_minor: Option<i64>,
    pub projected_minor: Option<i64>,
}

impl RemainingMonthOut {
    fn new(value: RemainingMonth, units: Units) -> Self {
        Self {
            month: value.month,
            actual_minor: units.optional(value.actual),
            projected_minor: units.optional(value.projected),
        }
    }
}

#[derive(uniffi::Record)]
pub struct YearEndReportOut {
    pub year: i32,
    pub as_of_date: String,
    pub as_of_day: u32,
    pub days_in_year: u32,
    pub ytd_minor: i64,
    pub projected_annual_minor: i64,
    pub spent_pct_of_projection: f64,
    pub prior_year_annual_minor: i64,
    pub traffic: TrafficLightOut,
    pub daily_run_rate_minor: i64,
    pub monthly_run_rate_minor: i64,
    pub pace: Vec<PacePointOut>,
    pub categories: Vec<YearEndCategoryOut>,
    pub remaining_months: Vec<RemainingMonthOut>,
}

impl YearEndReportOut {
    fn new(value: YearEndReport, units: Units) -> Self {
        Self {
            year: value.year,
            as_of_date: value.as_of_date,
            as_of_day: value.as_of_day,
            days_in_year: value.days_in_year,
            ytd_minor: units.minor(value.ytd),
            projected_annual_minor: units.minor(value.projected_annual),
            spent_pct_of_projection: value.spent_pct_of_projection,
            prior_year_annual_minor: units.minor(value.prior_year_annual),
            traffic: value.traffic.into(),
            daily_run_rate_minor: units.minor(value.daily_run_rate),
            monthly_run_rate_minor: units.minor(value.monthly_run_rate),
            pace: value.pace.into_iter().map(|point| PacePointOut::new(point, units)).collect(),
            categories: value.categories.into_iter().map(|row| YearEndCategoryOut::new(row, units)).collect(),
            remaining_months: value
                .remaining_months
                .into_iter()
                .map(|row| RemainingMonthOut::new(row, units))
                .collect(),
        }
    }
}

#[derive(uniffi::Enum)]
pub enum ScenarioRuleKindRecord {
    Multiplier { factor: f64 },
    CapMonthly { cap_minor: i64 },
    ZeroMonths { months: f64 },
}

#[derive(uniffi::Record)]
pub struct ScenarioRuleRecord {
    pub category: String,
    pub kind: ScenarioRuleKindRecord,
}

impl ScenarioRuleRecord {
    fn into_rule(self, units: Units) -> ScenarioRule {
        let (rule_type, value) = match self.kind {
            ScenarioRuleKindRecord::Multiplier { factor } => (ScenarioRuleType::Multiplier, factor),
            ScenarioRuleKindRecord::CapMonthly { cap_minor } => (ScenarioRuleType::CapMonthly, units.major(cap_minor)),
            ScenarioRuleKindRecord::ZeroMonths { months } => (ScenarioRuleType::ZeroMonths, months),
        };
        ScenarioRule { category: self.category, rule_type, value }
    }

    fn new(value: ScenarioRule, units: Units) -> Self {
        let kind = match value.rule_type {
            ScenarioRuleType::Multiplier => ScenarioRuleKindRecord::Multiplier { factor: value.value },
            ScenarioRuleType::CapMonthly => ScenarioRuleKindRecord::CapMonthly { cap_minor: units.minor(value.value) },
            ScenarioRuleType::ZeroMonths => ScenarioRuleKindRecord::ZeroMonths { months: value.value },
        };
        Self { category: value.category, kind }
    }

    fn all(values: Vec<ScenarioRule>, units: Units) -> Vec<Self> {
        values.into_iter().map(|rule| Self::new(rule, units)).collect()
    }
}

#[derive(uniffi::Record)]
pub struct ScenarioCategoryRecord {
    pub category: String,
    pub color: String,
    pub baseline_monthly_minor: i64,
    pub baseline_annual_minor: i64,
    pub median_monthly_minor: i64,
    pub prior_annual_minor: i64,
}

impl ScenarioCategoryRecord {
    fn into_category(self, units: Units) -> ScenarioCategory {
        ScenarioCategory {
            category: self.category,
            color: self.color,
            baseline_monthly: units.major(self.baseline_monthly_minor),
            baseline_annual: units.major(self.baseline_annual_minor),
            median_monthly: units.major(self.median_monthly_minor),
            prior_annual: units.major(self.prior_annual_minor),
        }
    }

    fn new(value: ScenarioCategory, units: Units) -> Self {
        Self {
            category: value.category,
            color: value.color,
            baseline_monthly_minor: units.minor(value.baseline_monthly),
            baseline_annual_minor: units.minor(value.baseline_annual),
            median_monthly_minor: units.minor(value.median_monthly),
            prior_annual_minor: units.minor(value.prior_annual),
        }
    }
}

#[derive(uniffi::Record)]
pub struct ScenarioImpactCategoryOut {
    pub category: String,
    pub color: String,
    pub baseline_annual_minor: i64,
    pub scenario_annual_minor: i64,
    pub savings_minor: i64,
}

#[derive(uniffi::Record)]
pub struct CompoundPointOut {
    pub year: u32,
    pub value_minor: i64,
}

#[derive(uniffi::Record)]
pub struct ScenarioImpactOut {
    pub baseline_annual_minor: i64,
    pub scenario_annual_minor: i64,
    pub savings_minor: i64,
    pub categories: Vec<ScenarioImpactCategoryOut>,
    pub compound: Vec<CompoundPointOut>,
}

impl ScenarioImpactOut {
    fn new(value: ScenarioImpact, units: Units) -> Self {
        Self {
            baseline_annual_minor: units.minor(value.baseline_annual),
            scenario_annual_minor: units.minor(value.scenario_annual),
            savings_minor: units.minor(value.savings),
            categories: value
                .categories
                .into_iter()
                .map(|row| ScenarioImpactCategoryOut {
                    category: row.category,
                    color: row.color,
                    baseline_annual_minor: units.minor(row.baseline_annual),
                    scenario_annual_minor: units.minor(row.scenario_annual),
                    savings_minor: units.minor(row.savings),
                })
                .collect(),
            compound: value
                .compound
                .into_iter()
                .map(|point| CompoundPointOut { year: point.year, value_minor: units.minor(point.value) })
                .collect(),
        }
    }
}

/// A built-in scenario with the values Kotlin renders its name and description from.
#[derive(uniffi::Enum)]
pub enum ScenarioPresetKindOut {
    TrimTop { count: i64, cut_pct: f64 },
    CapSpikes,
    MatchLastYear,
    ZeroShopping { category: Option<String>, months: i64 },
    BankLarge { floor_minor: i64 },
}

impl ScenarioPresetKindOut {
    fn new(value: ScenarioPresetKind, units: Units) -> Self {
        match value {
            ScenarioPresetKind::TrimTop { count: top, cut_pct } => Self::TrimTop { count: count(top), cut_pct },
            ScenarioPresetKind::CapSpikes => Self::CapSpikes,
            ScenarioPresetKind::MatchLastYear => Self::MatchLastYear,
            ScenarioPresetKind::ZeroShopping { category, months } => {
                Self::ZeroShopping { category, months: months as i64 }
            }
            ScenarioPresetKind::BankLarge { floor } => Self::BankLarge { floor_minor: units.minor(floor) },
        }
    }
}

#[derive(uniffi::Record)]
pub struct ScenarioPresetOut {
    pub preset: ScenarioPresetKindOut,
    pub rules: Vec<ScenarioRuleRecord>,
    pub impact: ScenarioImpactOut,
}

impl ScenarioPresetOut {
    fn new(value: ScenarioPreset, units: Units) -> Self {
        Self {
            preset: ScenarioPresetKindOut::new(value.preset, units),
            rules: ScenarioRuleRecord::all(value.rules, units),
            impact: ScenarioImpactOut::new(value.impact, units),
        }
    }
}

#[derive(uniffi::Record)]
pub struct ScenarioReportOut {
    pub categories: Vec<ScenarioCategoryRecord>,
    pub baseline_annual_minor: i64,
    pub prior_annual_minor: i64,
    pub presets: Vec<ScenarioPresetOut>,
}

impl ScenarioReportOut {
    fn new(value: ScenarioReport, units: Units) -> Self {
        Self {
            categories: value.categories.into_iter().map(|row| ScenarioCategoryRecord::new(row, units)).collect(),
            baseline_annual_minor: units.minor(value.baseline_annual),
            prior_annual_minor: units.minor(value.prior_annual),
            presets: value.presets.into_iter().map(|preset| ScenarioPresetOut::new(preset, units)).collect(),
        }
    }
}

#[derive(uniffi::Record)]
pub struct SavingsProposalOut {
    pub rules: Vec<ScenarioRuleRecord>,
    pub achieved_minor: i64,
}

impl SavingsProposalOut {
    fn new(value: SavingsProposal, units: Units) -> Self {
        Self { rules: ScenarioRuleRecord::all(value.rules, units), achieved_minor: units.minor(value.achieved) }
    }
}

#[derive(uniffi::Record)]
pub struct GoalTimelineOut {
    pub baseline_months: f64,
    pub scenario_months: f64,
}

impl From<GoalTimeline> for GoalTimelineOut {
    fn from(value: GoalTimeline) -> Self {
        Self { baseline_months: value.baseline_months, scenario_months: value.scenario_months }
    }
}

#[derive(uniffi::Enum)]
pub enum InsightMetricOut {
    Anomalies,
    Rolling,
    Impulse,
    Momentum,
    Projection,
    YearEnd,
    Scenarios,
}

impl From<InsightMetric> for InsightMetricOut {
    fn from(metric: InsightMetric) -> Self {
        match metric {
            InsightMetric::Anomalies => Self::Anomalies,
            InsightMetric::Rolling => Self::Rolling,
            InsightMetric::Impulse => Self::Impulse,
            InsightMetric::Momentum => Self::Momentum,
            InsightMetric::Projection => Self::Projection,
            InsightMetric::YearEnd => Self::YearEnd,
            InsightMetric::Scenarios => Self::Scenarios,
        }
    }
}

/// One dashboard sentence as a code with its values; Kotlin renders it from `strings.xml`.
#[derive(uniffi::Enum)]
pub enum InsightTextOut {
    Momentum { high: i64, recent: i64, category: String, ratio: f64 },
    Anomalies { flagged: i64, previous: Option<i64>, categories: Vec<String> },
    Impulse { from_pct: f64, to_pct: f64, months: i64, driver: Option<String> },
    YearEnd { category: String, day: i64 },
    Scenario { preset: ScenarioPresetKindOut, savings_minor: i64 },
    Projection { above: bool, pct: f64, months: i64 },
}

impl InsightTextOut {
    fn new(value: InsightText, units: Units) -> Self {
        match value {
            InsightText::Momentum { high, recent, category, ratio } => {
                Self::Momentum { high: count(high), recent: count(recent), category, ratio }
            }
            InsightText::Anomalies { flagged, previous, categories } => {
                Self::Anomalies { flagged: count(flagged), previous: previous.map(count), categories }
            }
            InsightText::Impulse { from_pct, to_pct, months, driver } => {
                Self::Impulse { from_pct, to_pct, months: count(months), driver }
            }
            InsightText::YearEnd { category, day } => Self::YearEnd { category, day: i64::from(day) },
            InsightText::Scenario { preset, savings } => Self::Scenario {
                preset: ScenarioPresetKindOut::new(preset, units),
                savings_minor: units.minor(savings),
            },
            InsightText::Projection { above, pct, months } => Self::Projection { above, pct, months: count(months) },
        }
    }
}

#[derive(uniffi::Record)]
pub struct MetricInsightOut {
    pub metric: InsightMetricOut,
    pub text: InsightTextOut,
}

impl MetricInsightOut {
    fn new(value: MetricLinkInsight, units: Units) -> Self {
        Self { metric: value.metric.into(), text: InsightTextOut::new(value.text, units) }
    }
}

#[derive(uniffi::Record)]
pub struct ExtendedReportOut {
    pub transaction_count: i64,
    pub z_score: ZScoreReportOut,
    pub rolling: RollingReportOut,
    pub impulse: ImpulseReportOut,
    pub momentum: MomentumReportOut,
    pub projection: ProjectionReportOut,
    pub year_end: Option<YearEndReportOut>,
    pub scenarios: ScenarioReportOut,
    pub insights: Vec<MetricInsightOut>,
}

impl ExtendedReportOut {
    /// Converts a report whose money is in major units of the currency `units` describes.
    pub(crate) fn new(value: ExtendedReport, units: Units) -> Self {
        let has_rows = !value.transactions.is_empty();
        Self {
            transaction_count: count(value.transactions.len()),
            z_score: ZScoreReportOut::new(value.z_score, units),
            rolling: rolling_out(value.rolling, has_rows, units),
            impulse: ImpulseReportOut::new(value.impulse, units),
            momentum: MomentumReportOut::new(value.momentum, units),
            projection: ProjectionReportOut::new(value.projection, units),
            year_end: value.year_end.map(|report| YearEndReportOut::new(report, units)),
            scenarios: ScenarioReportOut::new(value.scenarios, units),
            insights: value.insights.into_iter().map(|insight| MetricInsightOut::new(insight, units)).collect(),
        }
    }
}

fn categories_of(categories: Vec<ScenarioCategoryRecord>, units: Units) -> Vec<ScenarioCategory> {
    categories.into_iter().map(|category| category.into_category(units)).collect()
}

#[uniffi::export]
fn apply_scenario(
    categories: Vec<ScenarioCategoryRecord>,
    rules: Vec<ScenarioRuleRecord>,
    exponent: u32,
) -> ScenarioImpactOut {
    let units = Units(exponent);
    let rules: Vec<ScenarioRule> = rules.into_iter().map(|rule| rule.into_rule(units)).collect();
    ScenarioImpactOut::new(
        analytics::extended::scenarios::apply_scenario(&categories_of(categories, units), &rules),
        units,
    )
}

#[uniffi::export]
fn solve_scenario_savings(
    categories: Vec<ScenarioCategoryRecord>,
    target_annual_savings_minor: i64,
    exponent: u32,
) -> SavingsProposalOut {
    let units = Units(exponent);
    let proposal = analytics::extended::scenarios::solve_for_savings(
        &categories_of(categories, units),
        units.major(target_annual_savings_minor),
    );
    SavingsProposalOut::new(proposal, units)
}

#[uniffi::export]
fn scenario_goal_timeline(
    goal_minor: i64,
    current_monthly_savings_minor: i64,
    scenario_annual_savings_minor: i64,
    exponent: u32,
) -> Option<GoalTimelineOut> {
    let units = Units(exponent);
    analytics::extended::scenarios::goal_timeline(
        units.major(goal_minor),
        units.major(current_monthly_savings_minor),
        units.major(scenario_annual_savings_minor),
    )
    .map(GoalTimelineOut::from)
}

#[cfg(test)]
mod tests {
    use crate::extended::{
        apply_scenario, scenario_goal_timeline, solve_scenario_savings, ScenarioCategoryRecord, ScenarioRuleKindRecord,
        ScenarioRuleRecord,
    };

    const PESO_EXPONENT: u32 = 2;
    const YEN_EXPONENT: u32 = 0;

    fn shopping() -> Vec<ScenarioCategoryRecord> {
        vec![ScenarioCategoryRecord {
            category: "Shopping".into(),
            color: "#f00".into(),
            baseline_monthly_minor: 100_000,
            baseline_annual_minor: 1_200_000,
            median_monthly_minor: 80_000,
            prior_annual_minor: 1_000_000,
        }]
    }

    fn rule(kind: ScenarioRuleKindRecord) -> Vec<ScenarioRuleRecord> {
        vec![ScenarioRuleRecord { category: "Shopping".into(), kind }]
    }

    #[test]
    fn scenario_functions_cross_the_boundary() {
        let impact =
            apply_scenario(shopping(), rule(ScenarioRuleKindRecord::ZeroMonths { months: 3.0 }), PESO_EXPONENT);
        assert_eq!(impact.savings_minor, 300_000);
        assert_eq!(impact.compound.len(), 4);

        let proposal = solve_scenario_savings(shopping(), 300_000, PESO_EXPONENT);
        assert_eq!(proposal.achieved_minor, 300_000);
        assert!(matches!(proposal.rules[0].kind, ScenarioRuleKindRecord::Multiplier { factor } if factor == 0.75));

        let timeline = scenario_goal_timeline(1_200_000, 100_000, impact.savings_minor, PESO_EXPONENT).unwrap();
        assert_eq!(timeline.baseline_months, 12.0);
        assert_eq!(timeline.scenario_months, 10.0);
    }

    #[test]
    fn a_monthly_cap_is_money_and_crosses_in_minor_units() {
        let impact =
            apply_scenario(shopping(), rule(ScenarioRuleKindRecord::CapMonthly { cap_minor: 50_050 }), PESO_EXPONENT);
        assert_eq!(impact.scenario_annual_minor, 600_600);
        assert_eq!(impact.savings_minor, 599_400);
    }

    #[test]
    fn scenario_money_follows_the_currency_exponent() {
        let impact = apply_scenario(shopping(), rule(ScenarioRuleKindRecord::ZeroMonths { months: 3.0 }), YEN_EXPONENT);
        assert_eq!(impact.savings_minor, 300_000);
        assert_eq!(impact.baseline_annual_minor, 1_200_000);
    }
}
