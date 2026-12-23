use crate::constants::SPENDING_TIERS;
use crate::money::{minor_scale, round_minor};

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TierBounds {
    pub label: String,
    pub min_minor: Option<i64>,
    pub max_minor: Option<i64>,
}

pub fn tier_bounds(exponent: u32) -> Vec<TierBounds> {
    let scale = minor_scale(exponent);
    let maxima: Vec<Option<i64>> =
        SPENDING_TIERS.iter().map(|tier| tier.max.is_finite().then(|| round_minor(tier.max * scale))).collect();
    SPENDING_TIERS
        .iter()
        .enumerate()
        .map(|(index, tier)| TierBounds {
            label: tier.label.to_string(),
            min_minor: index
                .checked_sub(1)
                .and_then(|previous| maxima.get(previous).copied().flatten())
                .map(|max| max + 1),
            max_minor: maxima.get(index).copied().flatten(),
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::{tier_bounds, TierBounds};
    use crate::constants::SPENDING_TIERS;

    fn bounds(label: &str, min_minor: Option<i64>, max_minor: Option<i64>) -> TierBounds {
        TierBounds { label: label.to_string(), min_minor, max_minor }
    }

    #[test]
    fn centavo_bounds_follow_the_tier_maxima() {
        assert_eq!(
            tier_bounds(2),
            vec![
                bounds("Micro", None, Some(2_000)),
                bounds("Small", Some(2_001), Some(10_000)),
                bounds("Medium", Some(10_001), Some(50_000)),
                bounds("Large", Some(50_001), Some(100_000)),
                bounds("Major", Some(100_001), Some(500_000)),
                bounds("Massive", Some(500_001), None),
            ]
        );
    }

    #[test]
    fn zero_exponent_currencies_use_whole_units() {
        let tiers = tier_bounds(0);
        assert_eq!(tiers[1], bounds("Small", Some(21), Some(100)));
        assert_eq!(tiers.len(), SPENDING_TIERS.len());
    }

    #[test]
    fn three_decimal_currencies_scale_every_bound() {
        let tiers = tier_bounds(3);
        assert_eq!(tiers[0], bounds("Micro", None, Some(20_000)));
        assert_eq!(tiers[1], bounds("Small", Some(20_001), Some(100_000)));
        assert_eq!(tiers[5], bounds("Massive", Some(5_000_001), None));
    }

    #[test]
    fn every_minor_amount_lands_in_exactly_one_tier() {
        let tiers = tier_bounds(2);
        for minor in [1_i64, 2_000, 2_001, 49_999, 50_000, 50_001, 500_000, 500_001, 9_999_999] {
            let hits = tiers
                .iter()
                .filter(|tier| {
                    tier.min_minor.is_none_or(|min| minor >= min) && tier.max_minor.is_none_or(|max| minor <= max)
                })
                .count();
            assert_eq!(hits, 1, "{minor}");
        }
    }
}
