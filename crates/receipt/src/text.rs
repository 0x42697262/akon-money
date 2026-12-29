//! Item text normalized for matching against the notes of past expenses (tag suggestions and the
//! duplicate check in `store`).
//!
//! A note is split into its parts at " · " (the separator imported notes use); quantity parts
//! ("2 × ₱195") are left out. Each part becomes lowercase ASCII-alphanumeric tokens; tokens of one
//! character, tokens made only of digits, and unit words (pc, pcs, kg, …) are dropped.
//! "CHKN-ADOBO 2PC" and "chkn adobo" give the same tokens.

use crate::note::{SEPARATOR, TIMES};

const STOP_WORDS: &[&str] = &["pc", "pcs", "kg", "ml", "pk", "ea", "pack", "box", "the", "and"];
const MIN_TOKEN_CHARS: usize = 2;

fn is_quantity_part(part: &str) -> bool {
    part.trim_start().starts_with(|ch: char| ch.is_ascii_digit()) && part.contains(TIMES.trim())
}

/// The tokens of one text, in order.
pub fn tokens(text: &str) -> Vec<String> {
    text.split(|ch: char| !ch.is_alphanumeric())
        .map(|token| token.chars().filter(char::is_ascii_alphanumeric).collect::<String>().to_ascii_lowercase())
        .filter(|token| token.chars().count() >= MIN_TOKEN_CHARS)
        .filter(|token| !token.chars().all(|ch| ch.is_ascii_digit()))
        .filter(|token| !STOP_WORDS.contains(&token.as_str()))
        .collect()
}

/// The matching parts of a note: each non-quantity part's tokens, in order, when not empty.
pub fn parts(note: &str) -> Vec<Vec<String>> {
    note.split(SEPARATOR).filter(|part| !is_quantity_part(part)).map(tokens).filter(|part| !part.is_empty()).collect()
}

/// The tokens of every non-quantity part of a note together, sorted and without repeats.
pub fn token_set(note: &str) -> Vec<String> {
    let mut all: Vec<String> = parts(note).into_iter().flatten().collect();
    all.sort();
    all.dedup();
    all
}

/// The exact-match key of a part: its tokens joined by one space.
pub fn key(tokens: &[String]) -> String {
    tokens.join(" ")
}

/// How many tokens two sorted, repeat-free token sets share.
pub fn shared(left: &[String], right: &[String]) -> usize {
    let (mut left_index, mut right_index, mut count) = (0, 0, 0_usize);
    while let (Some(left_token), Some(right_token)) = (left.get(left_index), right.get(right_index)) {
        match left_token.cmp(right_token) {
            std::cmp::Ordering::Less => left_index = left_index.saturating_add(1),
            std::cmp::Ordering::Greater => right_index = right_index.saturating_add(1),
            std::cmp::Ordering::Equal => {
                count = count.saturating_add(1);
                left_index = left_index.saturating_add(1);
                right_index = right_index.saturating_add(1);
            }
        }
    }
    count
}

/// Jaccard similarity of at least one half: `2 × |shared| ≥ |union|`.
pub fn similar(left: &[String], right: &[String]) -> bool {
    let common = shared(left, right);
    let union = left.len().saturating_add(right.len()).saturating_sub(common);
    common > 0 && common.saturating_mul(2) >= union
}

/// The overlap coefficient of at least one half: `2 × |shared| ≥ the smaller set`.
pub fn overlapping(left: &[String], right: &[String]) -> bool {
    let common = shared(left, right);
    common > 0 && common.saturating_mul(2) >= left.len().min(right.len())
}

/// A sorted, repeat-free copy of a token list.
pub fn as_set(tokens: &[String]) -> Vec<String> {
    let mut set = tokens.to_vec();
    set.sort();
    set.dedup();
    set
}

#[cfg(test)]
mod tests {
    use super::*;

    fn words(text: &str) -> Vec<String> {
        text.split(' ').map(String::from).collect()
    }

    #[test]
    fn tokens_ignore_case_punctuation_numbers_and_units() {
        assert_eq!(tokens("CHKN-ADOBO 2PC"), words("chkn adobo 2pc"));
        assert_eq!(tokens("Iced Tea (L) 2 pcs"), words("iced tea"));
        assert_eq!(tokens("Café Ñ"), words("caf"));
    }

    #[test]
    fn parts_split_at_the_separator_and_drop_quantities() {
        assert_eq!(parts("Kusina Verde · CHKN ADOBO · 2 × ₱195"), [words("kusina verde"), words("chkn adobo")]);
        assert_eq!(token_set("Tea · tea leaves"), words("leaves tea"));
        assert!(parts("2 × ₱5").is_empty());
    }

    #[test]
    fn similarity_needs_half_of_the_tokens() {
        assert!(similar(&words("adobo chicken"), &words("adobo chicken rice")));
        assert!(!similar(&words("chicken"), &words("adobo chicken rice")));
        assert!(overlapping(&words("chicken"), &words("adobo chicken rice")));
        assert!(!overlapping(&words("beef"), &words("adobo chicken")));
        assert!(!similar(&[], &[]));
    }
}
