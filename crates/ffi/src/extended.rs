use analytics::extended::anomalies::{
    AnomalyBadge, CategoryRollingSeries, HeatmapCell, MonthlyAnomalyRate, ReactivationLane, RollingAnomaly,
    RollingLabel, RollingPoint, RollingReport, ZScoreAnomaly, ZScoreReport,
};
use analytics::extended::impulse::{ImpulseCategory, ImpulseHeatCell, ImpulseMonthly, ImpulseReport, ImpulseWeekday, Trend};
use analytics::extended::insights::{InsightMetric, MetricLinkInsight};
use analytics::extended::momentum::{MomentumBar, MomentumCategory, MomentumEvent, MomentumLabel, MomentumReport, RatioBin};
use analytics::extended::projection::{
    CategoryProjection, PacePoint, ProjectionPoint, ProjectionReport, RemainingMonth, TrafficLight,
    YearEndCategoryProjection, YearEndReport,
};
use analytics::extended::scenarios::{
    GoalTimeline, SavingsProposal, ScenarioCategory, ScenarioImpact, ScenarioPreset, ScenarioReport, ScenarioRule,
    ScenarioRuleType,
};
use analytics::extended::{ExtendedOptions, ExtendedReport, ProjectionMethod};

fn count(value: usize) -> i64 {
    value as i64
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
    pub impulse_threshold: Option<f64>,
    pub impulse_categories: Vec<String>,
    pub projection_method: ProjectionMethodInput,
}

impl ExtendedOptionsInput {
    pub(crate) fn into_options(self, from: String, to: String) -> ExtendedOptions {
        ExtendedOptions {
            impulse_threshold: self.impulse_threshold,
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
#[allow(clippy::min_ident_chars)]
pub struct ZScoreAnomalyOut {
    pub id: i64,
    pub date: String,
    pub amount: f64,
    pub category: String,
    pub color: String,
    pub z: f64,
    pub badge: AnomalyBadgeOut,
    pub mean: f64,
    pub median: f64,
    pub std: f64,
    pub multiple_of_median: Option<f64>,
}

impl From<ZScoreAnomaly> for ZScoreAnomalyOut {
    fn from(value: ZScoreAnomaly) -> Self {
        Self {
            id: value.id,
            date: value.date,
            amount: value.amount,
            category: value.category,
            color: value.color,
            z: value.z_score,
            badge: value.badge.into(),
            mean: value.mean,
            median: value.median,
            std: value.std,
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

impl From<ZScoreReport> for ZScoreReportOut {
    fn from(value: ZScoreReport) -> Self {
        Self {
            anomalies: all(value.anomalies),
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
    pub amount: f64,
    pub rolling_median: f64,
    pub last30_max: f64,
    pub is_flagged: bool,
}

impl From<RollingPoint> for RollingPointOut {
    fn from(value: RollingPoint) -> Self {
        Self {
            id: value.id,
            date: value.date,
            amount: value.amount,
            rolling_median: value.rolling_median,
            last30_max: value.last30_max,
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
    pub amount: f64,
    pub category: String,
    pub color: String,
    pub rolling_median: f64,
    pub last30_max: f64,
    pub gap_days: Option<i64>,
    pub ratio_to_median: Option<f64>,
    pub ratio_to_max: Option<f64>,
    pub flags_both: bool,
    pub label: RollingLabelOut,
}

impl From<RollingAnomaly> for RollingAnomalyOut {
    fn from(value: RollingAnomaly) -> Self {
        Self {
            id: value.id,
            date: value.date,
            amount: value.amount,
            category: value.category,
            color: value.color,
            rolling_median: value.rolling_median,
            last30_max: value.last30_max,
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

impl From<CategoryRollingSeries> for CategoryRollingSeriesOut {
    fn from(value: CategoryRollingSeries) -> Self {
        Self { category: value.category, points: all(value.points) }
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

fn rolling_out(value: RollingReport, has_rows: bool) -> RollingReportOut {
    let date = |day: i64| has_rows.then(|| analytics::calendar::format_date(analytics::calendar::date_from_day_index(day)));
    RollingReportOut {
        first_date: date(value.min_day),
        last_date: date(value.max_day),
        anomalies: all(value.anomalies),
        categories: value.categories,
        series_by_category: all(value.series_by_category),
        reactivations: all(value.reactivations),
    }
}

#[derive(uniffi::Record)]
pub struct ImpulseCategoryOut {
    pub category: String,
    pub color: String,
    pub count: i64,
    pub total: f64,
    pub default_included: bool,
}

impl From<ImpulseCategory> for ImpulseCategoryOut {
    fn from(value: ImpulseCategory) -> Self {
        Self {
            category: value.category,
            color: value.color,
            count: count(value.count),
            total: value.total,
            default_included: value.default_included,
        }
    }
}

#[derive(uniffi::Record)]
pub struct ImpulseMonthlyOut {
    pub month: String,
    pub impulse_count: i64,
    pub total_count: i64,
    pub impulse_total: f64,
    pub rate: f64,
}

impl From<ImpulseMonthly> for ImpulseMonthlyOut {
    fn from(value: ImpulseMonthly) -> Self {
        Self {
            month: value.month,
            impulse_count: count(value.impulse_count),
            total_count: count(value.total_count),
            impulse_total: value.impulse_total,
            rate: value.rate,
        }
    }
}

#[derive(uniffi::Record)]
pub struct ImpulseWeekdayOut {
    pub weekday: String,
    pub count: i64,
    pub total: f64,
}

impl From<ImpulseWeekday> for ImpulseWeekdayOut {
    fn from(value: ImpulseWeekday) -> Self {
        Self { weekday: value.weekday, count: count(value.count), total: value.total }
    }
}

#[derive(uniffi::Record)]
pub struct ImpulseHeatCellOut {
    pub weekday: String,
    pub period: String,
    pub count: i64,
    pub total: f64,
}

impl From<ImpulseHeatCell> for ImpulseHeatCellOut {
    fn from(value: ImpulseHeatCell) -> Self {
        Self { weekday: value.weekday, period: value.period, count: count(value.count), total: value.total }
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
    pub default_threshold: f64,
    pub threshold: f64,
    pub available_categories: Vec<ImpulseCategoryOut>,
    pub active_categories: Vec<String>,
    pub current_month: String,
    pub rate: f64,
    pub total: f64,
    pub count: i64,
    pub average: f64,
    pub trend: TrendOut,
    pub trend_delta_pct: f64,
    pub top_categories: Vec<ImpulseCategoryOut>,
    pub monthly: Vec<ImpulseMonthlyOut>,
    pub weekday: Vec<ImpulseWeekdayOut>,
    pub day_time: Vec<ImpulseHeatCellOut>,
}

impl From<ImpulseReport> for ImpulseReportOut {
    fn from(value: ImpulseReport) -> Self {
        Self {
            default_threshold: value.default_threshold,
            threshold: value.threshold,
            available_categories: all(value.available_categories),
            active_categories: value.active_categories,
            current_month: value.current_month,
            rate: value.rate,
            total: value.total,
            count: count(value.count),
            average: value.average,
            trend: value.trend.into(),
            trend_delta_pct: value.trend_delta_pct,
            top_categories: all(value.top_categories),
            monthly: all(value.monthly),
            weekday: all(value.weekday),
            day_time: all(value.day_time),
        }
    }
}

#[derive(uniffi::Record)]
pub struct MomentumBarOut {
    pub date: String,
    pub total: f64,
}

impl From<MomentumBar> for MomentumBarOut {
    fn from(value: MomentumBar) -> Self {
        Self { date: value.date, total: value.total }
    }
}

#[derive(uniffi::Record)]
pub struct MomentumEventOut {
    pub id: i64,
    pub date: String,
    pub amount: f64,
    pub category: String,
    pub color: String,
    pub pre_total: f64,
    pub post_total: f64,
    pub baseline_week: f64,
    pub ratio: f64,
    pub pre_bars: Vec<MomentumBarOut>,
    pub post_bars: Vec<MomentumBarOut>,
}

impl From<MomentumEvent> for MomentumEventOut {
    fn from(value: MomentumEvent) -> Self {
        Self {
            id: value.id,
            date: value.date,
            amount: value.amount,
            category: value.category,
            color: value.color,
            pre_total: value.pre_total,
            post_total: value.post_total,
            baseline_week: value.baseline_week,
            ratio: value.ratio,
            pre_bars: all(value.pre_bars),
            post_bars: all(value.post_bars),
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
        Self { category: value.category, color: value.color, count: count(value.count), average_ratio: value.average_ratio }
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
    pub large_threshold: f64,
    pub normal_week: f64,
    pub events: Vec<MomentumEventOut>,
    pub ratio_bins: Vec<RatioBinOut>,
    pub by_category: Vec<MomentumCategoryOut>,
}

impl From<MomentumReport> for MomentumReportOut {
    fn from(value: MomentumReport) -> Self {
        Self {
            label: value.label.into(),
            average_ratio: value.average_ratio,
            change_pct: value.change_pct,
            large_threshold: value.large_threshold,
            normal_week: value.normal_week,
            events: all(value.events),
            ratio_bins: all(value.ratio_bins),
            by_category: all(value.by_category),
        }
    }
}

#[derive(uniffi::Record)]
pub struct MonthlyTotalOut {
    pub month: String,
    pub total: f64,
}

#[derive(uniffi::Record)]
pub struct ProjectionPointOut {
    pub month: String,
    pub central: f64,
    pub low: f64,
    pub high: f64,
}

impl From<ProjectionPoint> for ProjectionPointOut {
    fn from(value: ProjectionPoint) -> Self {
        Self { month: value.month, central: value.central, low: value.low, high: value.high }
    }
}

#[derive(uniffi::Record)]
pub struct CategoryProjectionOut {
    pub category: String,
    pub color: String,
    pub recent: Vec<f64>,
    pub projected: f64,
    pub recent_max: f64,
    pub exceeds_recent_max: bool,
}

impl From<CategoryProjection> for CategoryProjectionOut {
    fn from(value: CategoryProjection) -> Self {
        Self {
            category: value.category,
            color: value.color,
            recent: value.recent,
            projected: value.projected,
            recent_max: value.recent_max,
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
    pub three_month_average: f64,
    pub direction_pct: f64,
    pub by_category: Vec<CategoryProjectionOut>,
}

impl From<ProjectionReport> for ProjectionReportOut {
    fn from(value: ProjectionReport) -> Self {
        Self {
            method: value.method.into(),
            actual: value.actual.into_iter().map(|row| MonthlyTotalOut { month: row.month, total: row.total }).collect(),
            forecast: all(value.forecast),
            next_month: value.next_month.map(ProjectionPointOut::from),
            three_month_average: value.three_month_average,
            direction_pct: value.direction_pct,
            by_category: all(value.by_category),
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
    pub current: Option<f64>,
    pub prior: Option<f64>,
    pub projection: Option<f64>,
}

impl From<PacePoint> for PacePointOut {
    fn from(value: PacePoint) -> Self {
        Self {
            day: value.label.parse().unwrap_or_default(),
            current: value.current,
            prior: value.prior,
            projection: value.projection,
        }
    }
}

#[derive(uniffi::Record)]
pub struct YearEndCategoryOut {
    pub category: String,
    pub color: String,
    pub projected_annual: f64,
    pub prior_annual: f64,
    pub growth_pct: Option<f64>,
    pub beat_prior: bool,
}

impl From<YearEndCategoryProjection> for YearEndCategoryOut {
    fn from(value: YearEndCategoryProjection) -> Self {
        Self {
            category: value.category,
            color: value.color,
            projected_annual: value.projected_annual,
            prior_annual: value.prior_annual,
            growth_pct: value.growth_pct,
            beat_prior: value.beat_prior,
        }
    }
}

#[derive(uniffi::Record)]
pub struct RemainingMonthOut {
    pub month: String,
    pub actual: Option<f64>,
    pub projected: Option<f64>,
}

impl From<RemainingMonth> for RemainingMonthOut {
    fn from(value: RemainingMonth) -> Self {
        Self { month: value.month, actual: value.actual, projected: value.projected }
    }
}

#[derive(uniffi::Record)]
pub struct YearEndReportOut {
    pub year: i32,
    pub as_of_date: String,
    pub as_of_day: u32,
    pub days_in_year: u32,
    pub ytd: f64,
    pub projected_annual: f64,
    pub spent_pct_of_projection: f64,
    pub prior_year_annual: f64,
    pub traffic: TrafficLightOut,
    pub daily_run_rate: f64,
    pub monthly_run_rate: f64,
    pub pace: Vec<PacePointOut>,
    pub categories: Vec<YearEndCategoryOut>,
    pub remaining_months: Vec<RemainingMonthOut>,
}

impl From<YearEndReport> for YearEndReportOut {
    fn from(value: YearEndReport) -> Self {
        Self {
            year: value.year,
            as_of_date: value.as_of_date,
            as_of_day: value.as_of_day,
            days_in_year: value.days_in_year,
            ytd: value.ytd,
            projected_annual: value.projected_annual,
            spent_pct_of_projection: value.spent_pct_of_projection,
            prior_year_annual: value.prior_year_annual,
            traffic: value.traffic.into(),
            daily_run_rate: value.daily_run_rate,
            monthly_run_rate: value.monthly_run_rate,
            pace: all(value.pace),
            categories: all(value.categories),
            remaining_months: all(value.remaining_months),
        }
    }
}

#[derive(uniffi::Enum, Clone, Copy)]
pub enum ScenarioRuleTypeRecord {
    Multiplier,
    CapMonthly,
    ZeroMonths,
}

impl From<ScenarioRuleTypeRecord> for ScenarioRuleType {
    fn from(value: ScenarioRuleTypeRecord) -> Self {
        match value {
            ScenarioRuleTypeRecord::Multiplier => Self::Multiplier,
            ScenarioRuleTypeRecord::CapMonthly => Self::CapMonthly,
            ScenarioRuleTypeRecord::ZeroMonths => Self::ZeroMonths,
        }
    }
}

impl From<ScenarioRuleType> for ScenarioRuleTypeRecord {
    fn from(value: ScenarioRuleType) -> Self {
        match value {
            ScenarioRuleType::Multiplier => Self::Multiplier,
            ScenarioRuleType::CapMonthly => Self::CapMonthly,
            ScenarioRuleType::ZeroMonths => Self::ZeroMonths,
        }
    }
}

#[derive(uniffi::Record)]
pub struct ScenarioRuleRecord {
    pub category: String,
    pub rule_type: ScenarioRuleTypeRecord,
    pub value: f64,
}

impl From<ScenarioRuleRecord> for ScenarioRule {
    fn from(value: ScenarioRuleRecord) -> Self {
        Self { category: value.category, rule_type: value.rule_type.into(), value: value.value }
    }
}

impl From<ScenarioRule> for ScenarioRuleRecord {
    fn from(value: ScenarioRule) -> Self {
        Self { category: value.category, rule_type: value.rule_type.into(), value: value.value }
    }
}

#[derive(uniffi::Record)]
pub struct ScenarioCategoryRecord {
    pub category: String,
    pub color: String,
    pub baseline_monthly: f64,
    pub baseline_annual: f64,
    pub median_monthly: f64,
    pub prior_annual: f64,
}

impl From<ScenarioCategoryRecord> for ScenarioCategory {
    fn from(value: ScenarioCategoryRecord) -> Self {
        Self {
            category: value.category,
            color: value.color,
            baseline_monthly: value.baseline_monthly,
            baseline_annual: value.baseline_annual,
            median_monthly: value.median_monthly,
            prior_annual: value.prior_annual,
        }
    }
}

impl From<ScenarioCategory> for ScenarioCategoryRecord {
    fn from(value: ScenarioCategory) -> Self {
        Self {
            category: value.category,
            color: value.color,
            baseline_monthly: value.baseline_monthly,
            baseline_annual: value.baseline_annual,
            median_monthly: value.median_monthly,
            prior_annual: value.prior_annual,
        }
    }
}

#[derive(uniffi::Record)]
pub struct ScenarioImpactCategoryOut {
    pub category: String,
    pub color: String,
    pub baseline_annual: f64,
    pub scenario_annual: f64,
    pub savings: f64,
}

#[derive(uniffi::Record)]
pub struct CompoundPointOut {
    pub year: u32,
    pub value: f64,
}

#[derive(uniffi::Record)]
pub struct ScenarioImpactOut {
    pub baseline_annual: f64,
    pub scenario_annual: f64,
    pub savings: f64,
    pub categories: Vec<ScenarioImpactCategoryOut>,
    pub compound: Vec<CompoundPointOut>,
}

impl From<ScenarioImpact> for ScenarioImpactOut {
    fn from(value: ScenarioImpact) -> Self {
        Self {
            baseline_annual: value.baseline_annual,
            scenario_annual: value.scenario_annual,
            savings: value.savings,
            categories: value
                .categories
                .into_iter()
                .map(|row| ScenarioImpactCategoryOut {
                    category: row.category,
                    color: row.color,
                    baseline_annual: row.baseline_annual,
                    scenario_annual: row.scenario_annual,
                    savings: row.savings,
                })
                .collect(),
            compound: value.compound.into_iter().map(|point| CompoundPointOut { year: point.year, value: point.value }).collect(),
        }
    }
}

#[derive(uniffi::Record)]
pub struct ScenarioPresetOut {
    pub name: String,
    pub description: String,
    pub rules: Vec<ScenarioRuleRecord>,
    pub impact: ScenarioImpactOut,
}

impl From<ScenarioPreset> for ScenarioPresetOut {
    fn from(value: ScenarioPreset) -> Self {
        Self { name: value.name, description: value.description, rules: all(value.rules), impact: value.impact.into() }
    }
}

#[derive(uniffi::Record)]
pub struct ScenarioReportOut {
    pub categories: Vec<ScenarioCategoryRecord>,
    pub baseline_annual: f64,
    pub prior_annual: f64,
    pub presets: Vec<ScenarioPresetOut>,
}

impl From<ScenarioReport> for ScenarioReportOut {
    fn from(value: ScenarioReport) -> Self {
        Self {
            categories: all(value.categories),
            baseline_annual: value.baseline_annual,
            prior_annual: value.prior_annual,
            presets: all(value.presets),
        }
    }
}

#[derive(uniffi::Record)]
pub struct SavingsProposalOut {
    pub rules: Vec<ScenarioRuleRecord>,
    pub achieved: f64,
}

impl From<SavingsProposal> for SavingsProposalOut {
    fn from(value: SavingsProposal) -> Self {
        Self { rules: all(value.rules), achieved: value.achieved }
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

#[derive(uniffi::Record)]
pub struct MetricInsightOut {
    pub metric: InsightMetricOut,
    pub text: String,
}

impl From<MetricLinkInsight> for MetricInsightOut {
    fn from(value: MetricLinkInsight) -> Self {
        Self { metric: value.metric.into(), text: value.text }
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

impl From<ExtendedReport> for ExtendedReportOut {
    fn from(value: ExtendedReport) -> Self {
        let has_rows = !value.transactions.is_empty();
        Self {
            transaction_count: count(value.transactions.len()),
            z_score: value.z_score.into(),
            rolling: rolling_out(value.rolling, has_rows),
            impulse: value.impulse.into(),
            momentum: value.momentum.into(),
            projection: value.projection.into(),
            year_end: value.year_end.map(YearEndReportOut::from),
            scenarios: value.scenarios.into(),
            insights: all(value.insights),
        }
    }
}

#[uniffi::export]
fn apply_scenario(categories: Vec<ScenarioCategoryRecord>, rules: Vec<ScenarioRuleRecord>) -> ScenarioImpactOut {
    let categories: Vec<ScenarioCategory> = all(categories);
    let rules: Vec<ScenarioRule> = all(rules);
    analytics::extended::scenarios::apply_scenario(&categories, &rules).into()
}

#[uniffi::export]
fn solve_scenario_savings(categories: Vec<ScenarioCategoryRecord>, target_annual_savings: f64) -> SavingsProposalOut {
    let categories: Vec<ScenarioCategory> = all(categories);
    analytics::extended::scenarios::solve_for_savings(&categories, target_annual_savings).into()
}

#[uniffi::export]
fn scenario_goal_timeline(
    goal: f64,
    current_monthly_savings: f64,
    scenario_annual_savings: f64,
) -> Option<GoalTimelineOut> {
    analytics::extended::scenarios::goal_timeline(goal, current_monthly_savings, scenario_annual_savings)
        .map(GoalTimelineOut::from)
}

#[cfg(test)]
mod tests {
    use crate::extended::{
        apply_scenario, scenario_goal_timeline, solve_scenario_savings, ScenarioCategoryRecord, ScenarioRuleRecord,
        ScenarioRuleTypeRecord,
    };

    fn shopping() -> Vec<ScenarioCategoryRecord> {
        vec![ScenarioCategoryRecord {
            category: "Shopping".into(),
            color: "#f00".into(),
            baseline_monthly: 1_000.0,
            baseline_annual: 12_000.0,
            median_monthly: 800.0,
            prior_annual: 10_000.0,
        }]
    }

    #[test]
    fn scenario_functions_cross_the_boundary() {
        let rule = ScenarioRuleRecord { category: "Shopping".into(), rule_type: ScenarioRuleTypeRecord::ZeroMonths, value: 3.0 };
        let impact = apply_scenario(shopping(), vec![rule]);
        assert_eq!(impact.savings, 3_000.0);
        assert_eq!(impact.compound.len(), 4);

        let proposal = solve_scenario_savings(shopping(), 3_000.0);
        assert_eq!(proposal.achieved, 3_000.0);
        assert_eq!(proposal.rules[0].value, 0.75);

        let timeline = scenario_goal_timeline(12_000.0, 1_000.0, impact.savings).unwrap();
        assert_eq!(timeline.baseline_months, 12.0);
        assert_eq!(timeline.scenario_months, 10.0);
    }
}
