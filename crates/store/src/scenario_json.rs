//! The exact JSON of `akon-money:metrics:saved-scenarios:v1`, as the old app's `JSON.stringify`
//! wrote it: `[{"name":…,"rules":[{"category":…,"type":…,"value":…}]}]`, compact, in that key
//! order, with numbers in JavaScript's shortest form. A value reads only when writing it back gives
//! the same bytes, so an entry nobody edits never changes.

use std::iter::Peekable;
use std::str::Chars;

use crate::models::{SavedRuleKind, SavedScenario, SavedScenarioRule};

const NAME: &str = "name";
const RULES: &str = "rules";
const CATEGORY: &str = "category";
const TYPE: &str = "type";
const VALUE: &str = "value";
const MULTIPLIER: &str = "multiplier";
const CAP_MONTHLY: &str = "cap-monthly";
const ZERO_MONTHS: &str = "zero-months";
const PLAIN_MIN: f64 = 1e-6;
const PLAIN_LIMIT: f64 = 1e21;
const HEX_RADIX: u32 = 16;
const UNICODE_ESCAPE_DIGITS: usize = 4;
const HIGH_SURROGATES: std::ops::RangeInclusive<u32> = 0xD800..=0xDBFF;
const LOW_SURROGATES: std::ops::RangeInclusive<u32> = 0xDC00..=0xDFFF;
const SURROGATE_BASE: u32 = 0x1_0000;
const SURROGATE_SHIFT: u32 = 10;
const FIRST_PRINTABLE: char = ' ';

enum Json {
    Text(String),
    Number(String),
    List(Vec<Json>),
    Object(Vec<(String, Json)>),
    Literal,
}

struct Parser<'a> {
    chars: Peekable<Chars<'a>>,
}

impl Parser<'_> {
    fn skip_space(&mut self) {
        while self.chars.peek().is_some_and(|next| matches!(next, ' ' | '\t' | '\n' | '\r')) {
            self.chars.next();
        }
    }

    fn eat(&mut self, expected: char) -> Option<()> {
        self.skip_space();
        (self.chars.next()? == expected).then_some(())
    }

    fn value(&mut self) -> Option<Json> {
        self.skip_space();
        match *self.chars.peek()? {
            '"' => self.text().map(Json::Text),
            '[' => self.list(),
            '{' => self.object(),
            't' | 'f' | 'n' => self.literal(),
            _ => self.number(),
        }
    }

    fn literal(&mut self) -> Option<Json> {
        let word: String = std::iter::from_fn(|| self.chars.next_if(char::is_ascii_alphabetic)).collect();
        matches!(word.as_str(), "true" | "false" | "null").then_some(Json::Literal)
    }

    fn number(&mut self) -> Option<Json> {
        let raw: String =
            std::iter::from_fn(|| self.chars.next_if(|next| next.is_ascii_digit() || "+-.eE".contains(*next)))
                .collect();
        (!raw.is_empty()).then_some(Json::Number(raw))
    }

    fn list(&mut self) -> Option<Json> {
        self.eat('[')?;
        let mut items = Vec::new();
        self.skip_space();
        if self.chars.next_if_eq(&']').is_some() {
            return Some(Json::List(items));
        }
        loop {
            items.push(self.value()?);
            self.skip_space();
            match self.chars.next()? {
                ',' => continue,
                ']' => return Some(Json::List(items)),
                _ => return None,
            }
        }
    }

    fn object(&mut self) -> Option<Json> {
        self.eat('{')?;
        let mut fields = Vec::new();
        self.skip_space();
        if self.chars.next_if_eq(&'}').is_some() {
            return Some(Json::Object(fields));
        }
        loop {
            self.skip_space();
            let key = self.text()?;
            self.eat(':')?;
            fields.push((key, self.value()?));
            self.skip_space();
            match self.chars.next()? {
                ',' => continue,
                '}' => return Some(Json::Object(fields)),
                _ => return None,
            }
        }
    }

    fn hex4(&mut self) -> Option<u32> {
        let digits: String = (0..UNICODE_ESCAPE_DIGITS).filter_map(|_| self.chars.next()).collect();
        if digits.chars().count() != UNICODE_ESCAPE_DIGITS {
            return None;
        }
        u32::from_str_radix(&digits, HEX_RADIX).ok()
    }

    fn unicode(&mut self) -> Option<char> {
        let first = self.hex4()?;
        if !HIGH_SURROGATES.contains(&first) {
            return char::from_u32(first);
        }
        if self.chars.next()? != '\\' || self.chars.next()? != 'u' {
            return None;
        }
        let second = self.hex4().filter(|low| LOW_SURROGATES.contains(low))?;
        let high = first.checked_sub(*HIGH_SURROGATES.start())?;
        let low = second.checked_sub(*LOW_SURROGATES.start())?;
        char::from_u32(high.checked_shl(SURROGATE_SHIFT)?.checked_add(low)?.checked_add(SURROGATE_BASE)?)
    }

    fn text(&mut self) -> Option<String> {
        self.eat('"')?;
        let mut out = String::new();
        loop {
            match self.chars.next()? {
                '"' => return Some(out),
                '\\' => out.push(match self.chars.next()? {
                    '"' => '"',
                    '\\' => '\\',
                    '/' => '/',
                    'b' => '\u{8}',
                    'f' => '\u{c}',
                    'n' => '\n',
                    'r' => '\r',
                    't' => '\t',
                    'u' => self.unicode()?,
                    _ => return None,
                }),
                other if other < FIRST_PRINTABLE => return None,
                other => out.push(other),
            }
        }
    }
}

fn parse(raw: &str) -> Option<Json> {
    let mut parser = Parser { chars: raw.chars().peekable() };
    let value = parser.value()?;
    parser.skip_space();
    parser.chars.peek().is_none().then_some(value)
}

fn fields<const COUNT: usize>(json: Json, keys: [&str; COUNT]) -> Option<[Json; COUNT]> {
    let Json::Object(pairs) = json else { return None };
    if pairs.len() != COUNT || pairs.iter().zip(keys).any(|((key, _), expected)| key != expected) {
        return None;
    }
    pairs.into_iter().map(|(_, value)| value).collect::<Vec<Json>>().try_into().ok()
}

fn kind_of(code: &str) -> Option<SavedRuleKind> {
    match code {
        MULTIPLIER => Some(SavedRuleKind::Multiplier),
        CAP_MONTHLY => Some(SavedRuleKind::CapMonthly),
        ZERO_MONTHS => Some(SavedRuleKind::ZeroMonths),
        _ => None,
    }
}

fn code_of(kind: SavedRuleKind) -> &'static str {
    match kind {
        SavedRuleKind::Multiplier => MULTIPLIER,
        SavedRuleKind::CapMonthly => CAP_MONTHLY,
        SavedRuleKind::ZeroMonths => ZERO_MONTHS,
    }
}

fn rule_of(json: Json) -> Option<SavedScenarioRule> {
    let [Json::Text(category), Json::Text(code), Json::Number(raw)] = fields(json, [CATEGORY, TYPE, VALUE])? else {
        return None;
    };
    let value = raw.parse::<f64>().ok().filter(|value| value.is_finite())?;
    Some(SavedScenarioRule { category, kind: kind_of(&code)?, value })
}

fn scenario_of(json: Json) -> Option<SavedScenario> {
    let [Json::Text(name), Json::List(rules)] = fields(json, [NAME, RULES])? else { return None };
    let rules = rules.into_iter().map(rule_of).collect::<Option<Vec<_>>>()?;
    Some(SavedScenario { name, rules })
}

/// The saved what-ifs in `raw`, or `None` when `raw` is not exactly what [`encode`] writes for
/// them (corrupt, unknown fields or types, other spacing or number forms).
pub fn decode(raw: &str) -> Option<Vec<SavedScenario>> {
    let Json::List(items) = parse(raw)? else { return None };
    let scenarios = items.into_iter().map(scenario_of).collect::<Option<Vec<_>>>()?;
    (encode(&scenarios) == raw).then_some(scenarios)
}

/// The JSON the old app's `JSON.stringify` writes for `scenarios`.
pub fn encode(scenarios: &[SavedScenario]) -> String {
    let items: Vec<String> = scenarios
        .iter()
        .map(|scenario| {
            let rules: Vec<String> = scenario
                .rules
                .iter()
                .map(|rule| {
                    format!(
                        "{{\"{CATEGORY}\":{},\"{TYPE}\":\"{}\",\"{VALUE}\":{}}}",
                        js_string(&rule.category),
                        code_of(rule.kind),
                        js_number(rule.value)
                    )
                })
                .collect();
            format!("{{\"{NAME}\":{},\"{RULES}\":[{}]}}", js_string(&scenario.name), rules.join(","))
        })
        .collect();
    format!("[{}]", items.join(","))
}

/// A string as `JSON.stringify` writes it.
pub fn js_string(text: &str) -> String {
    let mut out = String::from("\"");
    for character in text.chars() {
        match character {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\u{8}' => out.push_str("\\b"),
            '\u{c}' => out.push_str("\\f"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            control if control < FIRST_PRINTABLE => out.push_str(&format!("\\u{:04x}", u32::from(control))),
            other => out.push(other),
        }
    }
    out.push('"');
    out
}

/// A number as JavaScript's `Number.prototype.toString` writes it: the shortest digits that read
/// back to the same value, plain between 1e-6 and 1e21, else `1e+21` style; `null` for NaN and
/// infinities, as `JSON.stringify` writes them.
pub fn js_number(value: f64) -> String {
    let magnitude = value.abs();
    if !value.is_finite() {
        return "null".to_string();
    }
    if value == 0.0 {
        return "0".to_string();
    }
    if (PLAIN_MIN..PLAIN_LIMIT).contains(&magnitude) {
        return format!("{value}");
    }
    let scientific = format!("{value:e}");
    match scientific.split_once('e') {
        Some((mantissa, power)) if !power.starts_with('-') => format!("{mantissa}e+{power}"),
        _ => scientific,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const FIXTURE: &str =
        r#"[{"name":"Less eating out","rules":[{"category":"Eating Out","type":"multiplier","value":0.5}]}]"#;

    fn rule(category: &str, kind: SavedRuleKind, value: f64) -> SavedScenarioRule {
        SavedScenarioRule { category: category.into(), kind, value }
    }

    #[test]
    fn the_fixture_value_round_trips_byte_for_byte() {
        let scenarios = decode(FIXTURE).unwrap();
        assert_eq!(
            scenarios,
            [SavedScenario {
                name: "Less eating out".into(),
                rules: vec![rule("Eating Out", SavedRuleKind::Multiplier, 0.5)]
            }]
        );
        assert_eq!(encode(&scenarios), FIXTURE);
    }

    #[test]
    fn kebab_types_several_rules_per_tag_and_any_number_round_trip() {
        let raw = concat!(
            r#"[{"name":"Mixed \"one\"\n\u0001","rules":["#,
            r#"{"category":"Food","type":"multiplier","value":0.30000000000000004},"#,
            r#"{"category":"Food","type":"cap-monthly","value":7000},"#,
            r#"{"category":"Food","type":"zero-months","value":1.5},"#,
            r#"{"category":"Gifts ✓","type":"cap-monthly","value":1e+21},"#,
            r#"{"category":"Tiny","type":"multiplier","value":5e-7},"#,
            r#"{"category":"Big","type":"cap-monthly","value":123456789.123}]},"#,
            r#"{"name":"Empty","rules":[]}]"#
        );
        let scenarios = decode(raw).unwrap();
        assert_eq!(scenarios.len(), 2);
        assert_eq!(scenarios[0].name, "Mixed \"one\"\n\u{1}");
        assert_eq!(scenarios[0].rules.len(), 6);
        assert_eq!(encode(&scenarios), raw);
        assert_eq!(decode("[]").unwrap(), []);
    }

    #[test]
    fn numbers_are_written_as_javascript_writes_them() {
        for (value, text) in [
            (0.5, "0.5"),
            (7000.0, "7000"),
            (0.75, "0.75"),
            (1.0, "1"),
            (0.0, "0"),
            (-0.0, "0"),
            (3000.5, "3000.5"),
            (1e21, "1e+21"),
            (1.5e-7, "1.5e-7"),
            (0.000001, "0.000001"),
            (123456789012345680000.0, "123456789012345680000"),
            (f64::NAN, "null"),
        ] {
            assert_eq!(js_number(value), text, "{value}");
        }
    }

    #[test]
    fn anything_but_the_exact_old_format_is_unreadable() {
        for raw in [
            "",
            "not json",
            "{}",
            r#"[{"name":"A","rules":[]}"#,
            r#"[{"rules":[],"name":"A"}]"#,
            r#"[ {"name":"A","rules":[]}]"#,
            r#"[{"name":"A","rules":[],"extra":1}]"#,
            r#"[{"name":"A","rules":[{"category":"F","type":"capMonthly","value":1}]}]"#,
            r#"[{"name":"A","rules":[{"category":"F","type":"multiplier","value":0.50}]}]"#,
            r#"[{"name":"A","rules":[{"category":"F","type":"multiplier","value":"0.5"}]}]"#,
            r#"[{"name":"A","rules":[{"category":"F","type":"multiplier","value":null}]}]"#,
            r#"[{"name":"A","rules":[{"category":"F","type":"multiplier"}]}]"#,
            r#"[{"name":"\u0041","rules":[]}]"#,
            r#"[{"name":"A","rules":[]}] x"#,
        ] {
            assert_eq!(decode(raw), None, "{raw}");
        }
    }
}
