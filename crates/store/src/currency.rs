#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Currency {
    pub code: &'static str,
    pub symbol: &'static str,
    pub exponent: u32,
    pub online_rates: bool,
}

pub const DEFAULT_MAIN_CURRENCY: &str = "PHP";
pub const MAIN_CURRENCY_KEY: &str = "akon-money:main-currency:v1";

const fn online(code: &'static str, symbol: &'static str, exponent: u32) -> Currency {
    Currency { code, symbol, exponent, online_rates: true }
}

const fn manual(code: &'static str, symbol: &'static str, exponent: u32) -> Currency {
    Currency { code, symbol, exponent, online_rates: false }
}

pub const CURRENCIES: &[Currency] = &[
    online("PHP", "₱", 2),
    online("USD", "$", 2),
    online("EUR", "€", 2),
    online("JPY", "¥", 0),
    online("GBP", "£", 2),
    online("AUD", "A$", 2),
    online("BRL", "R$", 2),
    online("CAD", "C$", 2),
    online("CHF", "CHF ", 2),
    online("CNY", "CN¥", 2),
    online("CZK", "Kč ", 2),
    online("DKK", "kr ", 2),
    online("HKD", "HK$", 2),
    online("HUF", "Ft ", 2),
    online("IDR", "Rp ", 2),
    online("ILS", "₪", 2),
    online("INR", "₹", 2),
    online("ISK", "kr ", 0),
    online("KRW", "₩", 0),
    online("MXN", "MX$", 2),
    online("MYR", "RM ", 2),
    online("NOK", "kr ", 2),
    online("NZD", "NZ$", 2),
    online("PLN", "zł ", 2),
    online("RON", "lei ", 2),
    online("SEK", "kr ", 2),
    online("SGD", "S$", 2),
    online("THB", "฿", 2),
    online("TRY", "₺", 2),
    online("ZAR", "R ", 2),
    manual("AED", "AED ", 2),
    manual("SAR", "SAR ", 2),
    manual("QAR", "QAR ", 2),
    manual("KWD", "KWD ", 3),
    manual("TWD", "NT$", 2),
    manual("VND", "₫", 0),
];

pub fn lookup(code: &str) -> Option<&'static Currency> {
    let wanted = code.trim();
    CURRENCIES.iter().find(|currency| currency.code.eq_ignore_ascii_case(wanted))
}

#[cfg(test)]
mod tests {
    use crate::currency::{lookup, CURRENCIES, DEFAULT_MAIN_CURRENCY};

    #[test]
    fn finds_currencies_case_insensitively() {
        assert_eq!(lookup("php").unwrap().symbol, "₱");
        assert_eq!(lookup("JPY").unwrap().exponent, 0);
        assert_eq!(lookup("KWD").unwrap().exponent, 3);
        assert!(lookup("XXX").is_none());
    }

    #[test]
    fn codes_are_unique_and_the_default_is_listed() {
        let mut codes: Vec<&str> = CURRENCIES.iter().map(|currency| currency.code).collect();
        codes.sort_unstable();
        codes.dedup();
        assert_eq!(codes.len(), CURRENCIES.len());
        assert!(lookup(DEFAULT_MAIN_CURRENCY).is_some());
    }

    #[test]
    fn the_scanner_knows_exactly_these_currencies() {
        assert_eq!(receipt::currency::KNOWN.len(), CURRENCIES.len());
        for currency in CURRENCIES {
            let known = receipt::currency::lookup(currency.code).unwrap();
            assert_eq!((known.code, known.exponent, known.symbol), (currency.code, currency.exponent, currency.symbol));
        }
    }

    #[test]
    fn thirty_currencies_have_online_rates() {
        assert_eq!(CURRENCIES.iter().filter(|currency| currency.online_rates).count(), 30);
    }
}
