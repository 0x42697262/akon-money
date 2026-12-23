pub const UNCATEGORIZED: &str = "Uncategorized";
pub const DEFAULT_COLOR: &str = "#8E8E93";
pub const OTHER_SERIES: &str = "Other";
pub const OTHER_COLOR: &str = "#8E8E93";
pub const MAX_STACK_SERIES: usize = 8;
pub const MIN_MONTHS: usize = 4;
pub const PERCENT: f64 = 100.0;
pub const DECIMAL_BASE: f64 = 10.0;
pub const DECIMAL_BASE_EXACT: i128 = 10;
pub const HALF_DENOMINATOR: i128 = 2;
pub const TOP_DAYS: usize = 5;
pub const TOP_TRANSACTIONS: usize = 5;
pub const SHORT_ROLLING_DAYS: usize = 7;
pub const LONG_ROLLING_DAYS: usize = 30;
pub const P25: f64 = 25.0;
pub const P50: f64 = 50.0;
pub const P75: f64 = 75.0;
pub const P90: f64 = 90.0;
pub const P95: f64 = 95.0;
pub const MONTHS_PER_QUARTER: u32 = 3;

pub struct SpendingTier {
    pub label: &'static str,
    pub max: f64,
}

pub const SPENDING_TIERS: [SpendingTier; 6] = [
    SpendingTier { label: "Micro", max: 20.0 },
    SpendingTier { label: "Small", max: 100.0 },
    SpendingTier { label: "Medium", max: 500.0 },
    SpendingTier { label: "Large", max: 1_000.0 },
    SpendingTier { label: "Major", max: 5_000.0 },
    SpendingTier { label: "Massive", max: f64::INFINITY },
];

pub const INFLATION_EXCELLENT_BELOW: f64 = 0.33;
pub const INFLATION_GOOD_BELOW: f64 = 0.5;
pub const INFLATION_MODERATE_BELOW: f64 = 0.8;
pub const INFLATION_HIGH_CREEP_AT_MOST: f64 = 1.0;
pub const INFLATION_MIN_SIDE_MONTHS: i32 = 2;
pub const INFLATION_BEFORE_CAP_MONTHS: i32 = 12;

pub const NORMAL_HISTORY_MONTHS: i32 = 12;
pub const NORMAL_MIN_MONTHS: usize = 3;
pub const PROJECTION_MIN_PACE: f64 = 0.5;
pub const PROJECTION_MAX_PACE: f64 = 2.0;

pub const BASELINE_MONTHS: i32 = 6;
pub const HIGHLIGHT_MIN_CHANGE_PCT: f64 = 20.0;
pub const HIGHLIGHT_MIN_PERIOD_TOTAL: f64 = 500.0;
pub const MAX_HIGHLIGHTS: usize = 3;

pub const DAYS_PER_WEEK: i64 = 7;
pub const DAYS_PER_YEAR: f64 = 365.0;
pub const AVERAGE_MONTH_DAYS: f64 = 30.4375;
pub const MONTHS_PER_YEAR_F64: f64 = 12.0;

pub const ANOMALY_BASELINE_PCT: f64 = 5.0;
pub const ANOMALY_MIN_ROWS: usize = 3;
pub const ANOMALY_MIN_Z: f64 = 2.0;
pub const ANOMALY_Z_AT: f64 = 3.0;
pub const EXTREME_Z_AT: f64 = 5.0;
pub const HEATMAP_MAX_CATEGORIES: usize = 10;

pub const ROLLING_WINDOW_DAYS: i64 = 30;
pub const REACTIVATION_GAP_DAYS: i64 = 30;
pub const SPIKE_MULTIPLE: f64 = 3.0;

pub const IMPULSE_PERCENTILE: f64 = 35.0;
pub const IMPULSE_FALLBACK_THRESHOLD: f64 = 100.0;
pub const IMPULSE_THRESHOLD_STEP: f64 = 50.0;
pub const IMPULSE_MIN_THRESHOLD: f64 = 50.0;
pub const IMPULSE_MAX_THRESHOLD: f64 = 1_000.0;
pub const IMPULSE_FLAT_BAND_PCT: f64 = 1.0;
pub const NIGHT_ENDS_HOUR: u32 = 6;
pub const MORNING_ENDS_HOUR: u32 = 12;
pub const AFTERNOON_ENDS_HOUR: u32 = 18;
pub const UNKNOWN_HOUR: u32 = 12;
pub const ESSENTIAL_KEYWORDS: [&str; 17] = [
    "rent",
    "mortgage",
    "electric",
    "water",
    "internet",
    "insurance",
    "tax",
    "loan",
    "debt",
    "tuition",
    "bank",
    "atm",
    "bill",
    "utility",
    "utilities",
    "salary",
    "payroll",
];

pub const MOMENTUM_LARGE_FLOOR: f64 = 2_000.0;
pub const MOMENTUM_HIGH_RATIO: f64 = 1.15;
pub const MOMENTUM_LOW_RATIO: f64 = 0.85;
pub const NEUTRAL_RATIO: f64 = 1.0;
pub const MOMENTUM_RATIO_BINS: [(&str, f64, f64); 6] = [
    ("<0.5x", f64::NEG_INFINITY, 0.5),
    ("0.5-0.8x", 0.5, 0.8),
    ("0.8-1.0x", 0.8, 1.0),
    ("1.0-1.5x", 1.0, 1.5),
    ("1.5-2.0x", 1.5, 2.0),
    (">2.0x", 2.0, f64::INFINITY),
];
pub const MOMENTUM_MIN_COUNTED: usize = 4;
pub const MOMENTUM_BIN_BOUNDS: [(Option<f64>, Option<f64>); 6] = [
    (None, Some(0.5)),
    (Some(0.5), Some(0.8)),
    (Some(0.8), Some(1.0)),
    (Some(1.0), Some(1.5)),
    (Some(1.5), Some(2.0)),
    (Some(2.0), None),
];

pub const PROJECTION_RECENT_MONTHS: usize = 6;
pub const PROJECTION_TRAILING_MONTHS: usize = 3;
pub const PROJECTION_HORIZON_MONTHS: usize = 3;
pub const FALLBACK_VOLATILITY_SHARE: f64 = 0.15;

pub const YEAR_END_GREEN_BELOW: f64 = 0.95;
pub const YEAR_END_AMBER_AT_MOST: f64 = 1.1;
pub const PACE_STEP_DAYS: usize = 7;

pub const COMPOUND_RATE: f64 = 0.06;
pub const COMPOUND_YEARS: [u32; 4] = [1, 5, 10, 20];
pub const TRIM_TOP_COUNT: usize = 3;
pub const TRIM_MULTIPLIER: f64 = 0.5;
pub const ZERO_SHOPPING_MONTHS: f64 = 3.0;
pub const SHOPPING_KEYWORD: &str = "shopping";
pub const SOLVER_MAX_CUT_SHARE: f64 = 0.5;
pub const SOLVER_MIN_MULTIPLIER: f64 = 0.5;

pub const INSIGHT_RECENT_EVENTS: usize = 5;
pub const INSIGHT_MIN_EVENTS: usize = 3;
pub const INSIGHT_IMPULSE_MONTHS: usize = 3;
pub const INSIGHT_TOP_ANOMALY_CATEGORIES: usize = 2;
pub const MAX_INSIGHTS: usize = 5;
