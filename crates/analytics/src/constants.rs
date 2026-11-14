pub const UNCATEGORIZED: &str = "Uncategorized";
pub const DEFAULT_COLOR: &str = "#8E8E93";
pub const OTHER_SERIES: &str = "Other";
pub const OTHER_COLOR: &str = "#8E8E93";
pub const MAX_STACK_SERIES: usize = 8;
pub const MIN_MONTHS: usize = 4;
pub const PERCENT: f64 = 100.0;
pub const DECIMAL_BASE: f64 = 10.0;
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
pub const SECONDS_PER_MINUTE: i32 = 60;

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

pub const BASELINE_MONTHS: i32 = 6;
pub const HIGHLIGHT_MIN_CHANGE_PCT: f64 = 20.0;
pub const HIGHLIGHT_MIN_PERIOD_TOTAL: f64 = 500.0;
pub const MAX_HIGHLIGHTS: usize = 3;
