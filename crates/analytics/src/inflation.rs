use std::collections::HashMap;

use serde::Serialize;

use crate::calendar::month_universe;
use crate::constants::{
    INFLATION_EXCELLENT_BELOW, INFLATION_GOOD_BELOW, INFLATION_HIGH_CREEP_AT_MOST, INFLATION_MODERATE_BELOW, MIN_MONTHS,
};
use crate::input::Expense;
use crate::normalize::{normalize, LocalZone};
use crate::report::half_averages;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub enum InflationTier {
    Excellent,
    Good,
    Moderate,
    #[serde(rename = "High creep")]
    HighCreep,
    Overshoot,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct LifestyleInflation {
    pub spending_multiplier: f64,
    pub income_multiplier: f64,
    pub inflation_ratio: f64,
    pub tier: InflationTier,
}

pub(crate) fn tier_for(ratio: f64) -> InflationTier {
    match ratio {
        _ if ratio < INFLATION_EXCELLENT_BELOW => InflationTier::Excellent,
        _ if ratio < INFLATION_GOOD_BELOW => InflationTier::Good,
        _ if ratio < INFLATION_MODERATE_BELOW => InflationTier::Moderate,
        _ if ratio <= INFLATION_HIGH_CREEP_AT_MOST => InflationTier::HighCreep,
        _ => InflationTier::Overshoot,
    }
}

pub fn lifestyle_inflation(
    records: &[Expense],
    income_multiplier: f64,
    zone: &LocalZone,
) -> Option<LifestyleInflation> {
    let txns = normalize(records, zone);
    let months = month_universe(txns.iter().map(|txn| txn.date.as_str()));
    if months.len() < MIN_MONTHS || income_multiplier <= 0.0 {
        return None;
    }
    let month_slot: HashMap<&str, usize> =
        months.iter().enumerate().map(|(index, month)| (month.as_str(), index)).collect();
    let mut totals = vec![0_i64; months.len()];
    for txn in txns.iter().filter(|txn| txn.is_spending) {
        if let Some(total) = month_slot.get(txn.month()).and_then(|slot| totals.get_mut(*slot)) {
            *total = total.saturating_add(txn.amount);
        }
    }
    let series: Vec<f64> = totals.iter().map(|total| *total as f64).collect();
    let (first, second) = half_averages(&series);
    if first == 0.0 {
        return None;
    }
    let spending_multiplier = second / first;
    let inflation_ratio = spending_multiplier / income_multiplier;
    Some(LifestyleInflation {
        spending_multiplier,
        income_multiplier,
        inflation_ratio,
        tier: tier_for(inflation_ratio),
    })
}

#[cfg(test)]
mod tests {
    use crate::inflation::{tier_for, InflationTier};

    #[test]
    fn tiers_follow_the_ratio_thresholds() {
        assert_eq!(tier_for(0.2), InflationTier::Excellent);
        assert_eq!(tier_for(0.4), InflationTier::Good);
        assert_eq!(tier_for(0.7), InflationTier::Moderate);
        assert_eq!(tier_for(1.0), InflationTier::HighCreep);
        assert_eq!(tier_for(1.01), InflationTier::Overshoot);
    }
}
