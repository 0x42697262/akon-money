//! A small backtracking matcher over `char` slices, so the receipt rules read like the regular
//! expressions of the M0 prototype without a regex dependency in the `.so`.
//!
//! Patterns are trees built in code (never parsed from strings). Repeats of one character class
//! run iteratively; other repeats recurse once per repetition, and every match has a step budget,
//! so arbitrary OCR text cannot exhaust the stack or the time.

use std::cell::Cell;

/// One character class.
pub(crate) type CharTest = fn(char) -> bool;

/// The most steps one match attempt may take before it gives up (no match).
const STEP_BUDGET: usize = 200_000;

pub(crate) enum Pat {
    One(CharTest),
    Lit(&'static str),
    LitCi(&'static str),
    Seq(Vec<Pat>),
    Alt(Vec<Pat>),
    Rep { pat: Box<Pat>, min: usize, max: usize, lazy: bool },
    Cap(usize, Box<Pat>),
    NotPrev(CharTest),
    NotNext(CharTest),
    Boundary,
}

pub(crate) fn one(test: CharTest) -> Pat {
    Pat::One(test)
}

pub(crate) fn lit(text: &'static str) -> Pat {
    Pat::Lit(text)
}

pub(crate) fn ci(text: &'static str) -> Pat {
    Pat::LitCi(text)
}

pub(crate) fn seq<const N: usize>(pats: [Pat; N]) -> Pat {
    Pat::Seq(pats.into())
}

pub(crate) fn alt<const N: usize>(pats: [Pat; N]) -> Pat {
    Pat::Alt(pats.into())
}

pub(crate) fn rep(pat: Pat, min: usize, max: usize) -> Pat {
    Pat::Rep { pat: Box::new(pat), min, max, lazy: false }
}

pub(crate) fn opt(pat: Pat) -> Pat {
    rep(pat, 0, 1)
}

pub(crate) fn star(pat: Pat) -> Pat {
    rep(pat, 0, usize::MAX)
}

pub(crate) fn plus(pat: Pat) -> Pat {
    rep(pat, 1, usize::MAX)
}

pub(crate) fn lazy_star(pat: Pat) -> Pat {
    Pat::Rep { pat: Box::new(pat), min: 0, max: usize::MAX, lazy: true }
}

pub(crate) fn cap(index: usize, pat: Pat) -> Pat {
    Pat::Cap(index, Box::new(pat))
}

pub(crate) fn digit(ch: char) -> bool {
    ch.is_ascii_digit()
}

pub(crate) fn space(ch: char) -> bool {
    ch.is_whitespace()
}

pub(crate) fn word(ch: char) -> bool {
    ch.is_alphanumeric() || ch == '_'
}

pub(crate) fn ascii_letter(ch: char) -> bool {
    ch.is_ascii_alphabetic()
}

pub(crate) fn lower_letter(ch: char) -> bool {
    ch.is_ascii_lowercase()
}

pub(crate) fn any(_: char) -> bool {
    true
}

type Spans = Vec<Option<(usize, usize)>>;

/// A successful match: its span and its capture groups, in chars.
#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) struct Found {
    pub start: usize,
    pub end: usize,
    spans: Spans,
}

impl Found {
    pub fn group(&self, index: usize) -> Option<(usize, usize)> {
        self.spans.get(index).copied().flatten()
    }

    pub fn text(&self, chars: &[char], index: usize) -> Option<String> {
        self.group(index).map(|(start, end)| slice(chars, start, end))
    }
}

/// The chars `start..end` of `chars` as a string (empty when out of range).
pub(crate) fn slice(chars: &[char], start: usize, end: usize) -> String {
    chars.get(start..end).map(|part| part.iter().collect()).unwrap_or_default()
}

struct Run<'t> {
    text: &'t [char],
    steps: Cell<usize>,
}

type Next<'k> = dyn FnMut(usize, &mut Spans) -> bool + 'k;

impl Run<'_> {
    fn spend(&self) -> bool {
        let used = self.steps.get().saturating_add(1);
        self.steps.set(used);
        used <= STEP_BUDGET
    }

    fn at(&self, pos: usize) -> Option<char> {
        self.text.get(pos).copied()
    }

    fn go(&self, pat: &Pat, pos: usize, spans: &mut Spans, next: &mut Next<'_>) -> bool {
        if !self.spend() {
            return false;
        }
        match pat {
            Pat::One(test) => match self.at(pos) {
                Some(ch) if test(ch) => next(pos.saturating_add(1), spans),
                _ => false,
            },
            Pat::Lit(text) => self.literal(text, false, pos).is_some_and(|end| next(end, spans)),
            Pat::LitCi(text) => self.literal(text, true, pos).is_some_and(|end| next(end, spans)),
            Pat::Seq(pats) => self.sequence(pats, pos, spans, next),
            Pat::Alt(pats) => pats.iter().any(|branch| self.go(branch, pos, spans, next)),
            Pat::Rep { pat, min, max, lazy } => self.repeat(pat, *min, *max, *lazy, 0, pos, spans, next),
            Pat::Cap(index, inner) => self.capture(*index, inner, pos, spans, next),
            Pat::NotPrev(test) => {
                let before = pos.checked_sub(1).and_then(|back| self.at(back));
                !before.is_some_and(test) && next(pos, spans)
            }
            Pat::NotNext(test) => !self.at(pos).is_some_and(test) && next(pos, spans),
            Pat::Boundary => {
                let before = pos.checked_sub(1).and_then(|back| self.at(back)).is_some_and(word);
                let after = self.at(pos).is_some_and(word);
                before != after && next(pos, spans)
            }
        }
    }

    fn literal(&self, text: &str, fold: bool, pos: usize) -> Option<usize> {
        let mut end = pos;
        for expected in text.chars() {
            let got = self.at(end)?;
            let same = if fold { got.eq_ignore_ascii_case(&expected) } else { got == expected };
            if !same {
                return None;
            }
            end = end.saturating_add(1);
        }
        Some(end)
    }

    fn sequence(&self, pats: &[Pat], pos: usize, spans: &mut Spans, next: &mut Next<'_>) -> bool {
        match pats.split_first() {
            None => next(pos, spans),
            Some((first, rest)) => self.go(first, pos, spans, &mut |end, inner| self.sequence(rest, end, inner, next)),
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn repeat(
        &self,
        pat: &Pat,
        min: usize,
        max: usize,
        lazy: bool,
        count: usize,
        pos: usize,
        spans: &mut Spans,
        next: &mut Next<'_>,
    ) -> bool {
        if let Pat::One(test) = pat {
            return self.repeat_class(
                *test,
                min.saturating_sub(count),
                max.saturating_sub(count),
                lazy,
                pos,
                spans,
                next,
            );
        }
        let more = |run: &Self, spans: &mut Spans, next: &mut Next<'_>| {
            count < max
                && run.go(pat, pos, spans, &mut |end, inner| {
                    end > pos && run.repeat(pat, min, max, lazy, count.saturating_add(1), end, inner, next)
                })
        };
        if lazy {
            if count >= min && next(pos, spans) {
                return true;
            }
            return more(self, spans, next);
        }
        if more(self, spans, next) {
            return true;
        }
        count >= min && next(pos, spans)
    }

    #[allow(clippy::too_many_arguments)]
    fn repeat_class(
        &self,
        test: CharTest,
        min: usize,
        max: usize,
        lazy: bool,
        pos: usize,
        spans: &mut Spans,
        next: &mut Next<'_>,
    ) -> bool {
        let available = self.text.get(pos..).unwrap_or_default().iter().take(max).take_while(|ch| test(**ch)).count();
        if available < min {
            return false;
        }
        if lazy {
            (min..=available).any(|count| self.spend() && next(pos.saturating_add(count), spans))
        } else {
            (min..=available).rev().any(|count| self.spend() && next(pos.saturating_add(count), spans))
        }
    }

    fn capture(&self, index: usize, inner: &Pat, pos: usize, spans: &mut Spans, next: &mut Next<'_>) -> bool {
        self.go(inner, pos, spans, &mut |end, spans| {
            let previous = spans.get(index).copied().flatten();
            if let Some(slot) = spans.get_mut(index) {
                *slot = Some((pos, end));
            }
            if next(end, spans) {
                return true;
            }
            if let Some(slot) = spans.get_mut(index) {
                *slot = previous;
            }
            false
        })
    }
}

impl Pat {
    fn groups(&self) -> usize {
        match self {
            Pat::Seq(pats) | Pat::Alt(pats) => pats.iter().map(Pat::groups).max().unwrap_or(0),
            Pat::Rep { pat, .. } => pat.groups(),
            Pat::Cap(index, inner) => index.saturating_add(1).max(inner.groups()),
            _ => 0,
        }
    }

    fn attempt(&self, text: &[char], start: usize, whole: bool) -> Option<Found> {
        let run = Run { text, steps: Cell::new(0) };
        let mut spans: Spans = vec![None; self.groups()];
        let mut end_at = None;
        let matched = run.go(self, start, &mut spans, &mut |end, _| {
            if whole && end != text.len() {
                return false;
            }
            end_at = Some(end);
            true
        });
        if !matched {
            return None;
        }
        end_at.map(|end| Found { start, end, spans })
    }

    /// A match that starts exactly at `start` (Python's `re.match` from there).
    pub fn at_start(&self, text: &[char], start: usize) -> Option<Found> {
        self.attempt(text, start, false)
    }

    /// A match of the whole text (Python's `re.fullmatch`).
    pub fn whole(&self, text: &[char]) -> Option<Found> {
        self.attempt(text, 0, true)
    }

    /// The first match at or after `from` (Python's `re.search`).
    pub fn search(&self, text: &[char], from: usize) -> Option<Found> {
        (from..=text.len()).find_map(|start| self.attempt(text, start, false))
    }

    pub fn found_in(&self, text: &[char]) -> bool {
        self.search(text, 0).is_some()
    }

    /// Every non-overlapping match, left to right (Python's `re.finditer`).
    pub fn all(&self, text: &[char]) -> Vec<Found> {
        let mut out = Vec::new();
        let mut from = 0;
        while from <= text.len() {
            let Some(found) = self.search(text, from) else { break };
            from = if found.end > found.start { found.end } else { found.end.saturating_add(1) };
            out.push(found);
        }
        out
    }
}

pub(crate) fn chars(text: &str) -> Vec<char> {
    text.chars().collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn digits() -> Pat {
        plus(one(digit))
    }

    #[test]
    fn literal_sequence_and_alternation_match_like_a_regex() {
        let pat = seq([alt([lit("PHP"), lit("P")]), cap(0, digits())]);
        let text = chars("PHP120");
        let found = pat.whole(&text).unwrap();
        assert_eq!(found.text(&text, 0).as_deref(), Some("120"));
        assert!(pat.whole(&chars("P12a")).is_none());
    }

    #[test]
    fn greedy_repeats_backtrack_into_what_follows() {
        let pat = seq([cap(0, digits()), cap(1, rep(one(digit), 2, 2))]);
        let text = chars("12345");
        let found = pat.whole(&text).unwrap();
        assert_eq!(found.text(&text, 0).as_deref(), Some("123"));
        assert_eq!(found.text(&text, 1).as_deref(), Some("45"));
    }

    #[test]
    fn lazy_repeats_take_as_little_as_they_can() {
        let pat = seq([lazy_star(one(any)), cap(0, digits())]);
        let text = chars("ab12 34");
        assert_eq!(pat.at_start(&text, 0).unwrap().text(&text, 0).as_deref(), Some("12"));
    }

    #[test]
    fn repeats_of_groups_backtrack_per_repetition() {
        let group = seq([lit(","), rep(one(digit), 3, 3)]);
        let pat = seq([rep(one(digit), 1, 3), plus(group), lit(","), rep(one(digit), 2, 2)]);
        assert!(pat.whole(&chars("1,234,56")).is_some());
        assert!(pat.whole(&chars("1,23")).is_none());
    }

    #[test]
    fn lookarounds_and_boundaries_check_neighbors_only() {
        let pat = seq([Pat::NotPrev(digit), digits(), Pat::NotNext(digit)]);
        let text = chars("a12b345");
        let all = pat.all(&text);
        assert_eq!(all.iter().map(|found| (found.start, found.end)).collect::<Vec<_>>(), [(1, 3), (4, 7)]);
        let bounded = seq([Pat::Boundary, ci("time"), Pat::Boundary]);
        assert!(bounded.found_in(&chars("at TIME: 10")));
        assert!(!bounded.found_in(&chars("OVERTIME")));
    }

    #[test]
    fn a_failed_branch_leaves_no_stale_capture() {
        let pat = alt([seq([cap(0, lit("a")), lit("x")]), seq([lit("a"), cap(1, lit("b"))])]);
        let text = chars("ab");
        let found = pat.whole(&text).unwrap();
        assert_eq!(found.group(0), None);
        assert_eq!(found.group(1), Some((1, 2)));
    }

    #[test]
    fn a_pathological_pattern_stops_at_the_step_budget() {
        let nested = plus(plus(one(space)));
        let pat = seq([nested, lit("x")]);
        let text: Vec<char> = std::iter::repeat_n(' ', 64).collect();
        assert!(pat.search(&text, 0).is_none());
    }
}
