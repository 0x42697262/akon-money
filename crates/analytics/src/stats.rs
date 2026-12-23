use std::collections::HashMap;
use std::hash::Hash;

const PERCENT_SCALE: f64 = 100.0;
const MEDIAN_PERCENTILE: f64 = 50.0;

pub fn sum(values: &[f64]) -> f64 {
    values.iter().fold(0.0, |total, value| total + value)
}

pub fn mean(values: &[f64]) -> f64 {
    if values.is_empty() {
        return 0.0;
    }
    sum(values) / values.len() as f64
}

pub fn std_pop(values: &[f64]) -> f64 {
    if values.is_empty() {
        return 0.0;
    }
    let average = mean(values);
    let squared: Vec<f64> = values.iter().map(|value| (value - average).powi(2)).collect();
    mean(&squared).sqrt()
}

pub fn cv(values: &[f64]) -> f64 {
    let average = mean(values);
    if average == 0.0 {
        return 0.0;
    }
    std_pop(values) / average
}

pub fn percentile(values: &[f64], rank_percent: f64) -> f64 {
    if values.is_empty() {
        return 0.0;
    }
    let mut sorted = values.to_vec();
    sorted.sort_by(|left, right| left.partial_cmp(right).unwrap_or(std::cmp::Ordering::Equal));
    if let [only] = sorted.as_slice() {
        return *only;
    }
    let rank = rank_percent / PERCENT_SCALE * (sorted.len() - 1) as f64;
    let low = rank.floor();
    let high = rank.ceil();
    let at = |position: f64| sorted.get(position as usize).copied().unwrap_or_default();
    if low == high {
        return at(low);
    }
    at(low) * (high - rank) + at(high) * (rank - low)
}

pub fn median(values: &[f64]) -> f64 {
    percentile(values, MEDIAN_PERCENTILE)
}

pub fn linear_slope(values: &[f64]) -> f64 {
    let count = values.len();
    if count < 2 {
        return 0.0;
    }
    let x_mean = (count - 1) as f64 / 2.0;
    let y_mean = mean(values);
    let mut numerator = 0.0;
    let mut denominator = 0.0;
    for (position, value) in values.iter().enumerate() {
        let dx = position as f64 - x_mean;
        numerator += dx * (value - y_mean);
        denominator += dx.powi(2);
    }
    if denominator == 0.0 {
        return 0.0;
    }
    numerator / denominator
}

pub fn weighted_average(values: &[f64]) -> f64 {
    let mut numerator = 0.0;
    let mut denominator = 0.0;
    for (position, value) in values.iter().enumerate() {
        let weight = (position + 1) as f64;
        numerator += value * weight;
        denominator += weight;
    }
    if denominator == 0.0 {
        return 0.0;
    }
    numerator / denominator
}

pub fn group_by<T, K, F>(rows: impl IntoIterator<Item = T>, key_of: F) -> Vec<(K, Vec<T>)>
where
    K: Eq + Hash + Clone,
    F: Fn(&T) -> K,
{
    let mut order: Vec<(K, Vec<T>)> = Vec::new();
    let mut slots: HashMap<K, usize> = HashMap::new();
    for row in rows {
        let key = key_of(&row);
        match slots.get(&key).and_then(|slot| order.get_mut(*slot)) {
            Some(entry) => entry.1.push(row),
            None => {
                slots.insert(key.clone(), order.len());
                order.push((key, vec![row]));
            }
        }
    }
    order
}

#[cfg(test)]
mod tests {
    use crate::stats::{
        cv, group_by, linear_slope, mean, median, percentile, std_pop, sum, weighted_average,
    };

    const TOLERANCE: f64 = 1e-10;

    fn close(left: f64, right: f64) -> bool {
        (left - right).abs() < TOLERANCE
    }

    const SAMPLE: [f64; 8] = [2.0, 4.0, 4.0, 4.0, 5.0, 5.0, 7.0, 9.0];

    #[test]
    fn sum_and_mean_handle_empty_and_simple_inputs() {
        assert_eq!(sum(&[]), 0.0);
        assert_eq!(sum(&[1.0, 2.0, 3.0]), 6.0);
        assert_eq!(mean(&[]), 0.0);
        assert_eq!(mean(&[2.0, 4.0]), 3.0);
    }

    #[test]
    fn std_pop_is_population_std() {
        assert_eq!(std_pop(&[]), 0.0);
        assert_eq!(std_pop(&[2.0, 2.0, 2.0]), 0.0);
        assert!(close(std_pop(&SAMPLE), 2.0));
    }

    #[test]
    fn cv_is_std_over_mean_and_zero_for_zero_mean() {
        assert_eq!(cv(&[]), 0.0);
        assert_eq!(cv(&[-1.0, 1.0]), 0.0);
        assert!(close(cv(&SAMPLE), 0.4));
    }

    #[test]
    fn percentile_interpolates_linearly() {
        assert_eq!(percentile(&[], 50.0), 0.0);
        assert_eq!(percentile(&[7.0], 90.0), 7.0);
        assert_eq!(percentile(&[1.0, 2.0, 3.0, 4.0], 50.0), 2.5);
        assert_eq!(percentile(&[1.0, 2.0, 3.0, 4.0], 25.0), 1.75);
        assert_eq!(percentile(&[4.0, 1.0, 3.0, 2.0], 25.0), 1.75);
        assert_eq!(median(&[1.0, 2.0, 3.0]), 2.0);
    }

    #[test]
    fn linear_slope_fits_values_over_their_positions() {
        assert_eq!(linear_slope(&[]), 0.0);
        assert_eq!(linear_slope(&[5.0]), 0.0);
        assert!(close(linear_slope(&[1.0, 2.0, 3.0, 4.0]), 1.0));
        assert!(close(linear_slope(&[4.0, 3.0, 2.0, 1.0]), -1.0));
    }

    #[test]
    fn weighted_average_weights_recent_values_more() {
        assert_eq!(weighted_average(&[]), 0.0);
        assert_eq!(weighted_average(&[0.0, 0.0, 6.0]), 3.0);
    }

    #[test]
    fn group_by_preserves_first_seen_key_order() {
        let rows = [("b", 1), ("a", 2), ("b", 3)];
        let grouped = group_by(rows, |row| row.0);
        let keys: Vec<&str> = grouped.iter().map(|(key, _)| *key).collect();
        assert_eq!(keys, ["b", "a"]);
        let values: Vec<i32> = grouped[0].1.iter().map(|row| row.1).collect();
        assert_eq!(values, [1, 3]);
    }
}
