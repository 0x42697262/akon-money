//! The value rules of a `.db` restore, offered to the sync validation (§7.3).

use sync::validate::ValueRules;

use crate::constants::MAX_CURRENCY_EXPONENT;
use crate::currency::MAIN_CURRENCY_KEY;
use crate::read::backup_values::{is_iso_date, known_currency, known_source};

/// The store's [`ValueRules`]: exactly what `store::read::backup_values` accepts.
pub struct StoreRules;

impl ValueRules for StoreRules {
    fn currency_known(&self, code: &str) -> bool {
        known_currency(code)
    }

    fn rate_source_known(&self, source: &str) -> bool {
        known_source(source)
    }

    fn exponent_known(&self, exponent: i64) -> bool {
        u32::try_from(exponent).is_ok_and(|exponent| exponent <= MAX_CURRENCY_EXPONENT)
    }

    fn iso_date(&self, text: &str) -> bool {
        is_iso_date(text)
    }

    fn setting_value_valid(&self, key: &str, value: &str) -> bool {
        key != MAIN_CURRENCY_KEY || known_currency(value)
    }
}
