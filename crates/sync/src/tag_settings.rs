//! Rewrites a tag number inside the settings that hold tag numbers (`docs/sync-protocol.md` §7.4,
//! `docs/sync-app-state.md`). Only the one container that holds the numbers is rewritten, compactly
//! as the app writes it; every other byte of the stored string is kept (Hard constraint 2).

use serde_json::Value;

/// `akon-money:tag-order:v1`: a JSON array of tag numbers.
pub const TAG_ORDER_KEY: &str = "akon-money:tag-order:v1";
/// `akon-money:metrics:compare-tags:v1`: a JSON array of tag numbers.
pub const COMPARE_TAGS_KEY: &str = "akon-money:metrics:compare-tags:v1";
/// `akon-money:tag-icons:v1`: a JSON object keyed by tag number.
pub const TAG_ICONS_KEY: &str = "akon-money:tag-icons:v1";
/// `akon-money:momentum:settings:v1`: an object whose `excluded_tag_ids` is an array of numbers.
pub const MOMENTUM_SETTINGS_KEY: &str = "akon-money:momentum:settings:v1";
/// `akon-money:impulse:settings:v1`: an object whose `tag_ids` is an array of numbers.
pub const IMPULSE_SETTINGS_KEY: &str = "akon-money:impulse:settings:v1";
pub const MOMENTUM_EXCLUDED_FIELD: &str = "excluded_tag_ids";
pub const IMPULSE_TAGS_FIELD: &str = "tag_ids";

/// Every setting key whose value holds tag numbers.
pub const TAG_NUMBER_KEYS: [&str; 5] =
    [TAG_ORDER_KEY, COMPARE_TAGS_KEY, TAG_ICONS_KEY, MOMENTUM_SETTINGS_KEY, IMPULSE_SETTINGS_KEY];

/// `value` with tag number `from` replaced by `to`, or `None` when the key holds no tag numbers,
/// the value does not parse, or `from` does not occur. Where `to` is already present the `from`
/// entry is dropped instead, so a merged tag is never listed twice.
pub fn rewrite(key: &str, value: &str, from: i64, to: i64) -> Option<String> {
    if from == to {
        return None;
    }
    let target = target_for(key)?;
    serde_json::from_str::<Value>(value).ok()?;
    let root = Scanner { text: value, bytes: value.as_bytes(), position: 0 }.document()?;
    let (span, rebuilt) = match (target, &root) {
        (Target::RootArray, Node::Array { span, items }) => (*span, rewrite_array(value, items, from, to)?),
        (Target::RootKeys, Node::Object { span, members }) => (*span, rewrite_keys(value, members, from, to)?),
        (Target::Field(name), Node::Object { members, .. }) => {
            let member = members.iter().find(|member| decoded_key(value, member.key).as_deref() == Some(name))?;
            match &member.value {
                Node::Array { span, items } => (*span, rewrite_array(value, items, from, to)?),
                _ => return None,
            }
        }
        _ => return None,
    };
    Some(format!("{}{rebuilt}{}", value.get(..span.start)?, value.get(span.end..)?))
}

#[derive(Clone, Copy)]
enum Target {
    RootArray,
    RootKeys,
    Field(&'static str),
}

fn target_for(key: &str) -> Option<Target> {
    match key {
        TAG_ORDER_KEY | COMPARE_TAGS_KEY => Some(Target::RootArray),
        TAG_ICONS_KEY => Some(Target::RootKeys),
        MOMENTUM_SETTINGS_KEY => Some(Target::Field(MOMENTUM_EXCLUDED_FIELD)),
        IMPULSE_SETTINGS_KEY => Some(Target::Field(IMPULSE_TAGS_FIELD)),
        _ => None,
    }
}

#[derive(Debug, Clone, Copy)]
struct Span {
    start: usize,
    end: usize,
}

enum Node {
    Array { span: Span, items: Vec<Node> },
    Object { span: Span, members: Vec<Member> },
    Scalar { span: Span },
}

struct Member {
    key: Span,
    value: Node,
}

impl Node {
    fn span(&self) -> Span {
        match self {
            Self::Array { span, .. } | Self::Object { span, .. } | Self::Scalar { span } => *span,
        }
    }
}

fn slice(text: &str, span: Span) -> Option<&str> {
    text.get(span.start..span.end)
}

fn number(text: &str, node: &Node) -> Option<i64> {
    match node {
        Node::Scalar { span } => slice(text, *span)?.parse().ok(),
        _ => None,
    }
}

fn decoded_key(text: &str, key: Span) -> Option<String> {
    serde_json::from_str(slice(text, key)?).ok()
}

fn rewrite_array(text: &str, items: &[Node], from: i64, to: i64) -> Option<String> {
    let numbers: Vec<Option<i64>> = items.iter().map(|item| number(text, item)).collect();
    if !numbers.contains(&Some(from)) {
        return None;
    }
    let target_listed = numbers.contains(&Some(to));
    let mut parts = Vec::with_capacity(items.len());
    for (item, value) in items.iter().zip(&numbers) {
        if *value == Some(from) {
            if !target_listed {
                parts.push(to.to_string());
            }
        } else {
            parts.push(slice(text, item.span())?.to_string());
        }
    }
    Some(format!("[{}]", parts.join(",")))
}

fn rewrite_keys(text: &str, members: &[Member], from: i64, to: i64) -> Option<String> {
    let keys: Vec<Option<String>> = members.iter().map(|member| decoded_key(text, member.key)).collect();
    let (from_key, to_key) = (from.to_string(), to.to_string());
    if !keys.iter().any(|key| key.as_deref() == Some(from_key.as_str())) {
        return None;
    }
    let target_listed = keys.iter().any(|key| key.as_deref() == Some(to_key.as_str()));
    let mut parts = Vec::with_capacity(members.len());
    for (member, key) in members.iter().zip(&keys) {
        let value = slice(text, member.value.span())?;
        if key.as_deref() == Some(from_key.as_str()) {
            if !target_listed {
                parts.push(format!("\"{to_key}\":{value}"));
            }
        } else {
            parts.push(format!("{}:{value}", slice(text, member.key)?));
        }
    }
    Some(format!("{{{}}}", parts.join(",")))
}

struct Scanner<'text> {
    text: &'text str,
    bytes: &'text [u8],
    position: usize,
}

impl Scanner<'_> {
    fn document(mut self) -> Option<Node> {
        let node = self.value()?;
        self.skip_space();
        (self.position == self.text.len()).then_some(node)
    }

    fn peek(&self) -> Option<u8> {
        self.bytes.get(self.position).copied()
    }

    fn advance(&mut self) -> Option<()> {
        self.position = self.position.checked_add(1)?;
        Some(())
    }

    fn skip_space(&mut self) {
        while self.peek().is_some_and(|byte| byte.is_ascii_whitespace()) {
            if self.advance().is_none() {
                return;
            }
        }
    }

    fn expect(&mut self, wanted: u8) -> Option<()> {
        self.skip_space();
        (self.peek()? == wanted).then_some(())?;
        self.advance()
    }

    fn value(&mut self) -> Option<Node> {
        self.skip_space();
        match self.peek()? {
            b'[' => self.array(),
            b'{' => self.object(),
            b'"' => self.string().map(|span| Node::Scalar { span }),
            _ => self.scalar(),
        }
    }

    fn array(&mut self) -> Option<Node> {
        let start = self.position;
        self.advance()?;
        let mut items = Vec::new();
        self.skip_space();
        if self.peek()? == b']' {
            self.advance()?;
            return Some(Node::Array { span: Span { start, end: self.position }, items });
        }
        loop {
            items.push(self.value()?);
            self.skip_space();
            match self.peek()? {
                b',' => self.advance()?,
                b']' => {
                    self.advance()?;
                    return Some(Node::Array { span: Span { start, end: self.position }, items });
                }
                _ => return None,
            }
        }
    }

    fn object(&mut self) -> Option<Node> {
        let start = self.position;
        self.advance()?;
        let mut members = Vec::new();
        self.skip_space();
        if self.peek()? == b'}' {
            self.advance()?;
            return Some(Node::Object { span: Span { start, end: self.position }, members });
        }
        loop {
            self.skip_space();
            let key = self.string()?;
            self.expect(b':')?;
            let value = self.value()?;
            members.push(Member { key, value });
            self.skip_space();
            match self.peek()? {
                b',' => self.advance()?,
                b'}' => {
                    self.advance()?;
                    return Some(Node::Object { span: Span { start, end: self.position }, members });
                }
                _ => return None,
            }
        }
    }

    fn string(&mut self) -> Option<Span> {
        let start = self.position;
        (self.peek()? == b'"').then_some(())?;
        self.advance()?;
        loop {
            match self.peek()? {
                b'\\' => {
                    self.advance()?;
                    self.advance()?;
                }
                b'"' => {
                    self.advance()?;
                    return Some(Span { start, end: self.position });
                }
                _ => self.advance()?,
            }
        }
    }

    fn scalar(&mut self) -> Option<Node> {
        let start = self.position;
        while self.peek().is_some_and(|byte| !matches!(byte, b',' | b']' | b'}') && !byte.is_ascii_whitespace()) {
            self.advance()?;
        }
        (self.position > start).then_some(Node::Scalar { span: Span { start, end: self.position } })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn arrays_of_numbers_are_rewritten_in_place() {
        assert_eq!(rewrite(TAG_ORDER_KEY, "[3,5,7]", 5, 40).as_deref(), Some("[3,40,7]"));
        assert_eq!(rewrite(COMPARE_TAGS_KEY, "[5]", 5, 6).as_deref(), Some("[6]"));
        assert_eq!(rewrite(TAG_ORDER_KEY, "[ 3 , 5 ]", 5, 6).as_deref(), Some("[3,6]"));
    }

    #[test]
    fn an_entry_whose_target_is_already_listed_is_dropped() {
        assert_eq!(rewrite(TAG_ORDER_KEY, "[3,5,40]", 5, 40).as_deref(), Some("[3,40]"));
        assert_eq!(rewrite(TAG_ORDER_KEY, "[5,40]", 5, 40).as_deref(), Some("[40]"));
        assert_eq!(rewrite(TAG_ORDER_KEY, "[5]", 5, 5), None);
    }

    #[test]
    fn tag_icon_keys_are_rewritten_and_their_values_kept() {
        assert_eq!(
            rewrite(TAG_ICONS_KEY, r#"{"3":"cat","5":"coffee"}"#, 5, 40).as_deref(),
            Some(r#"{"3":"cat","40":"coffee"}"#)
        );
        assert_eq!(rewrite(TAG_ICONS_KEY, r#"{"5":"coffee","40":"mug"}"#, 5, 40).as_deref(), Some(r#"{"40":"mug"}"#));
    }

    #[test]
    fn only_the_tag_field_of_an_object_changes() {
        let momentum = r#"{"threshold_minor":12000,"threshold_currency":"PHP","excluded_tag_ids":[5,9]}"#;
        assert_eq!(
            rewrite(MOMENTUM_SETTINGS_KEY, momentum, 5, 6).as_deref(),
            Some(r#"{"threshold_minor":12000,"threshold_currency":"PHP","excluded_tag_ids":[6,9]}"#)
        );
        let impulse = r#"{"threshold_minor":null,"threshold_currency":null,"tag_ids":[5]}"#;
        assert_eq!(
            rewrite(IMPULSE_SETTINGS_KEY, impulse, 5, 7).as_deref(),
            Some(r#"{"threshold_minor":null,"threshold_currency":null,"tag_ids":[7]}"#)
        );
        let unrelated = r#"{"tag_ids":null,"note":"[5]","nested":{"tag_ids":[5]}}"#;
        assert_eq!(rewrite(IMPULSE_SETTINGS_KEY, unrelated, 5, 7), None);
        let escaped = "{\"label\":\"caf\\u00e9 \\\"5\\\"\",\"tag_ids\":[5]}";
        assert_eq!(
            rewrite(IMPULSE_SETTINGS_KEY, escaped, 5, 7).as_deref(),
            Some("{\"label\":\"caf\\u00e9 \\\"5\\\"\",\"tag_ids\":[7]}")
        );
    }

    #[test]
    fn values_without_the_number_or_that_do_not_parse_are_left_alone() {
        assert_eq!(rewrite(TAG_ORDER_KEY, "[3,7]", 5, 6), None);
        assert_eq!(rewrite(TAG_ORDER_KEY, "[3,", 5, 6), None);
        assert_eq!(rewrite(TAG_ORDER_KEY, r#"["5"]"#, 5, 6), None);
        assert_eq!(rewrite(TAG_ORDER_KEY, "[5.0]", 5, 6), None);
        assert_eq!(rewrite("akon-money:theme-mode:v1", "[5]", 5, 6), None);
        assert_eq!(rewrite(TAG_ICONS_KEY, "[5]", 5, 6), None);
    }
}
