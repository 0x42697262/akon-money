//! The passphrase policy and the account name rules (`docs/sync-protocol.md` §2, §13): NFC, a
//! length in code points between [`PASSPHRASE_MIN_CODE_POINTS`] and [`PASSPHRASE_MAX_CODE_POINTS`],
//! an offline blocklist compared on the whole lowercased passphrase plus context words, and a
//! zxcvbn guess estimate that refuses anything below "Fair". All checks run before OPAQUE.

use unicode_normalization::UnicodeNormalization;
use zeroize::Zeroizing;

use crate::constants::{
    ACCOUNT_NAME_MAX_CODE_POINTS, ACCOUNT_NAME_MIN_CODE_POINTS, ASSUMED_OFFLINE_GUESSES_PER_SECOND,
    PASSPHRASE_MAX_CODE_POINTS, PASSPHRASE_MIN_CODE_POINTS, PASSPHRASE_MIN_GUESSES_LOG10,
    PASSPHRASE_STRONG_GUESSES_LOG10,
};
use crate::error::SyncError;

/// The bundled blocklist (`crates/sync/data/README.md`): NFC, lowercased, sorted by bytes.
const BLOCKLIST: &str = include_str!("../data/passphrase-blocklist.txt");
/// The same entries folded ([`folded`]), sorted by bytes, distinct and non-empty: generated from
/// [`BLOCKLIST`] and checked by a test, so the first check pays no folding cost.
const FOLDED_BLOCKLIST: &str = include_str!("../data/passphrase-blocklist-folded.txt");
/// Context words (§13); the account name joins them at each check.
pub const CONTEXT_WORDS: [&str; 4] = ["akon", "akon money", "akonmoney", "akon-money"];
/// What zxcvbn gets as user inputs besides the account name: the context words, whole and split,
/// so leetspeak and repeats of them score as the guesses they are.
pub const CONTEXT_INPUTS: [&str; 5] = ["akon", "money", "akonmoney", "akon money", "akon-money"];
/// Decimal base of the guess estimate.
const DECIMAL_BASE: f64 = 10.0;

/// A passphrase after NFC, exactly as OPAQUE receives it. Wiped on drop; never printed.
#[derive(Clone, zeroize::Zeroize, zeroize::ZeroizeOnDrop)]
pub struct Passphrase(Zeroizing<String>);

impl Passphrase {
    /// NFC of the typed text; nothing is trimmed.
    pub fn normalize(typed: &str) -> Self {
        Self(Zeroizing::new(typed.nfc().collect()))
    }

    pub fn as_bytes(&self) -> &[u8] {
        self.0.as_bytes()
    }

    pub fn as_str(&self) -> &str {
        &self.0
    }

    /// Unicode code points after normalization.
    pub fn code_points(&self) -> usize {
        self.0.chars().count()
    }
}

impl std::fmt::Debug for Passphrase {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter.write_str("Passphrase(<redacted>)")
    }
}

/// The meter's label (§13).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Strength {
    Weak,
    Fair,
    Strong,
}

/// The meter: the label, zxcvbn's `guesses_log10` and the time to try every guess at
/// `ASSUMED_OFFLINE_GUESSES_PER_SECOND` (display only).
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Assessment {
    pub strength: Strength,
    pub guesses_log10: f64,
    pub offline_seconds: f64,
}

/// The label for an estimate: Weak below 10, Fair from 10 up to 14, Strong from 14.
pub fn strength_for(guesses_log10: f64) -> Strength {
    if guesses_log10 >= PASSPHRASE_STRONG_GUESSES_LOG10 {
        Strength::Strong
    } else if guesses_log10 >= PASSPHRASE_MIN_GUESSES_LOG10 {
        Strength::Fair
    } else {
        Strength::Weak
    }
}

/// The meter for a normalized passphrase, fed the account name as a user input.
pub fn estimate(passphrase: &Passphrase, account_name: &str) -> Assessment {
    let mut user_inputs: Vec<&str> = CONTEXT_INPUTS.to_vec();
    user_inputs.push(account_name);
    let guesses_log10 = zxcvbn::zxcvbn(passphrase.as_str(), &user_inputs).guesses_log10();
    Assessment {
        strength: strength_for(guesses_log10),
        guesses_log10,
        offline_seconds: DECIMAL_BASE.powf(guesses_log10) / ASSUMED_OFFLINE_GUESSES_PER_SECOND,
    }
}

/// Whether the whole lowercased passphrase is on the bundled blocklist, or is a context word or
/// the account name, or one of their derivatives: the same letters and digits without separators
/// or punctuation, with or without trailing digits, or the account name joined to a context word.
pub fn is_blocklisted(passphrase: &Passphrase, account_name: &str) -> bool {
    let lowered = lowercase_secret(passphrase.as_str());
    if on_sorted_list(BLOCKLIST, &lowered) {
        return true;
    }
    let folded_passphrase = folded(passphrase.as_str());
    if !folded_passphrase.is_empty() && on_sorted_list(FOLDED_BLOCKLIST, &folded_passphrase) {
        return true;
    }
    let name = squashed(&folded(account_name));
    let squashed_passphrase = Zeroizing::new(squashed(&folded_passphrase));
    let without_digits = squashed_passphrase.trim_end_matches(|character: char| character.is_numeric());
    let mut forbidden: Vec<String> = CONTEXT_WORDS.iter().map(|word| squashed(word)).collect();
    if !name.is_empty() {
        for word in CONTEXT_WORDS {
            forbidden.push(format!("{}{name}", squashed(word)));
            forbidden.push(format!("{name}{}", squashed(word)));
        }
        forbidden.push(name);
    }
    forbidden.iter().any(|word| word.as_str() == squashed_passphrase.as_str() || word.as_str() == without_digits)
}

/// Binary search for a whole line in a newline-separated list sorted by bytes.
fn on_sorted_list(list: &str, wanted: &str) -> bool {
    let mut low = 0usize;
    let mut high = list.len();
    while low < high {
        let middle = low.saturating_add(high.saturating_sub(low) / 2);
        let start = list.get(..middle).and_then(|head| head.rfind('\n')).map_or(0, |at| at.saturating_add(1));
        let Some(rest) = list.get(start..) else {
            return false;
        };
        let entry = rest.split('\n').next().unwrap_or_default();
        match entry.as_bytes().cmp(wanted.as_bytes()) {
            std::cmp::Ordering::Equal => return true,
            std::cmp::Ordering::Less => low = start.saturating_add(entry.len()).saturating_add(1),
            std::cmp::Ordering::Greater => high = start,
        }
    }
    false
}

/// The comparison form of the blocklist and the context words (never the OPAQUE input): NFKC, the
/// lowercase mapping, NFKC again, without whitespace and default-ignorable characters (format
/// characters such as U+200B or U+FEFF, variation selectors), and without trailing characters that
/// are neither letters nor digits. So "iloveyou1234 ", "i love you 1234", full-width forms and a
/// trailing "!" compare as the listed entry.
fn folded(text: &str) -> Zeroizing<String> {
    let mapped: Zeroizing<String> = Zeroizing::new(text.nfkc().collect());
    let lowered: Zeroizing<String> = Zeroizing::new(mapped.to_lowercase());
    let normalized: Zeroizing<String> = Zeroizing::new(lowered.nfkc().collect());
    let kept: Zeroizing<String> = Zeroizing::new(
        normalized.chars().filter(|character| !character.is_whitespace() && !is_ignorable(*character)).collect(),
    );
    Zeroizing::new(kept.trim_end_matches(|character: char| !character.is_alphanumeric()).to_string())
}

/// The characters the fold drops: Unicode's `Default_Ignorable_Code_Point` property (which includes
/// the Hangul fillers, the combining grapheme joiner, the variation selectors and its reserved
/// ranges) joined with general category Cf (which adds the prepended concatenation marks and the
/// Egyptian hieroglyph format controls). Generated from regex-syntax 0.8.12's Unicode tables; a test
/// checks every code point against them.
fn is_ignorable(character: char) -> bool {
    IGNORABLE_RANGES.iter().any(|(first, last)| (*first..=*last).contains(&character))
}

const IGNORABLE_RANGES: [(char, char); 25] = [
    ('\u{ad}', '\u{ad}'),
    ('\u{34f}', '\u{34f}'),
    ('\u{600}', '\u{605}'),
    ('\u{61c}', '\u{61c}'),
    ('\u{6dd}', '\u{6dd}'),
    ('\u{70f}', '\u{70f}'),
    ('\u{890}', '\u{891}'),
    ('\u{8e2}', '\u{8e2}'),
    ('\u{115f}', '\u{1160}'),
    ('\u{17b4}', '\u{17b5}'),
    ('\u{180b}', '\u{180f}'),
    ('\u{200b}', '\u{200f}'),
    ('\u{202a}', '\u{202e}'),
    ('\u{2060}', '\u{206f}'),
    ('\u{3164}', '\u{3164}'),
    ('\u{fe00}', '\u{fe0f}'),
    ('\u{feff}', '\u{feff}'),
    ('\u{ffa0}', '\u{ffa0}'),
    ('\u{fff0}', '\u{fffb}'),
    ('\u{110bd}', '\u{110bd}'),
    ('\u{110cd}', '\u{110cd}'),
    ('\u{13430}', '\u{1343f}'),
    ('\u{1bca0}', '\u{1bca3}'),
    ('\u{1d173}', '\u{1d17a}'),
    ('\u{e0000}', '\u{e0fff}'),
];

/// [`lowercase`] for a passphrase: every intermediate copy is wiped.
fn lowercase_secret(text: &str) -> Zeroizing<String> {
    let composed: Zeroizing<String> = Zeroizing::new(text.nfc().collect());
    let lowered: Zeroizing<String> = Zeroizing::new(composed.to_lowercase());
    Zeroizing::new(lowered.nfc().collect())
}

/// NFC, the locale-independent lowercase mapping, NFC again.
fn lowercase(text: &str) -> String {
    text.nfc().collect::<String>().to_lowercase().nfc().collect()
}

/// Only the letters and digits.
fn squashed(text: &str) -> String {
    text.chars().filter(|character| character.is_alphanumeric()).collect()
}

/// The checks of §13 in order (length, blocklist, meter); returns the normalized passphrase and
/// its assessment, Fair with a warning or Strong.
pub fn check(typed: &str, account_name: &str) -> Result<(Passphrase, Assessment), SyncError> {
    let passphrase = Passphrase::normalize(typed);
    let length = passphrase.code_points();
    if length < PASSPHRASE_MIN_CODE_POINTS {
        return Err(SyncError::PassphraseTooShort { min: count_value(PASSPHRASE_MIN_CODE_POINTS) });
    }
    if length > PASSPHRASE_MAX_CODE_POINTS {
        return Err(SyncError::PassphraseTooLong { max: count_value(PASSPHRASE_MAX_CODE_POINTS) });
    }
    if is_blocklisted(&passphrase, account_name) {
        return Err(SyncError::PassphraseBlocklisted);
    }
    let assessment = estimate(&passphrase, account_name);
    if assessment.strength == Strength::Weak {
        return Err(SyncError::PassphraseWeak);
    }
    Ok((passphrase, assessment))
}

fn count_value(count: usize) -> u32 {
    u32::try_from(count).unwrap_or(u32::MAX)
}

/// The account name (§2): NFC, the locale-independent lowercase mapping, NFC again; 3 to 64
/// code points, else [`SyncError::AccountNameInvalid`].
pub fn normalize_account_name(typed: &str) -> Result<String, SyncError> {
    let name = lowercase(typed);
    let length = name.chars().count();
    if !(ACCOUNT_NAME_MIN_CODE_POINTS..=ACCOUNT_NAME_MAX_CODE_POINTS).contains(&length) {
        return Err(SyncError::AccountNameInvalid {
            min: count_value(ACCOUNT_NAME_MIN_CODE_POINTS),
            max: count_value(ACCOUNT_NAME_MAX_CODE_POINTS),
        });
    }
    Ok(name)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn too_short() -> SyncError {
        SyncError::PassphraseTooShort { min: PASSPHRASE_MIN_CODE_POINTS as u32 }
    }

    #[test]
    fn canonically_equivalent_inputs_normalize_alike_and_compatibility_forms_stay_distinct() {
        let precomposed = Passphrase::normalize("caf\u{e9} au lait \u{e9}t\u{e9}");
        let decomposed = Passphrase::normalize("cafe\u{301} au lait e\u{301}te\u{301}");
        assert_eq!(precomposed.as_bytes(), decomposed.as_bytes());
        assert_eq!(precomposed.as_str(), "caf\u{e9} au lait \u{e9}t\u{e9}");
        let full_width = Passphrase::normalize("\u{ff50}\u{ff41}\u{ff53}\u{ff53}");
        assert_ne!(full_width.as_bytes(), Passphrase::normalize("pass").as_bytes());
        let ligature = Passphrase::normalize("\u{fb01}ne");
        assert_ne!(ligature.as_bytes(), Passphrase::normalize("fine").as_bytes());
        assert_eq!(Passphrase::normalize("  spaced  ").as_str(), "  spaced  ", "nothing is trimmed");
    }

    #[test]
    fn length_is_counted_in_code_points_after_normalization_with_exact_boundaries() {
        let decomposed_eleven = "e\u{301}".repeat(PASSPHRASE_MIN_CODE_POINTS - 1);
        assert_eq!(check(&decomposed_eleven, "someone").map(|_| ()), Err(too_short()));
        let family = "\u{1f468}\u{200d}\u{1f469}\u{200d}\u{1f467}";
        assert_eq!(Passphrase::normalize(family).code_points(), 5);
        let max = SyncError::PassphraseTooLong { max: PASSPHRASE_MAX_CODE_POINTS as u32 };
        let long = "vq7#kd!2xm9@wz4$".repeat(16);
        assert_eq!(long.chars().count(), PASSPHRASE_MAX_CODE_POINTS);
        assert!(check(&long, "someone").is_ok());
        assert_eq!(check(&format!("{long}x"), "someone").map(|_| ()), Err(max));
        let exactly_min = "\u{1f9a9}k\u{e9}7\u{1f30b}Q\u{3b6}\u{5d0}m\u{2603}9\u{1f95d}";
        assert_eq!(Passphrase::normalize(exactly_min).code_points(), PASSPHRASE_MIN_CODE_POINTS);
        assert!(check(exactly_min, "someone").is_ok());
        assert_eq!(check(&exactly_min[..exactly_min.len() - 4], "someone").map(|_| ()), Err(too_short()));
    }

    #[test]
    fn at_least_64_code_points_are_allowed() {
        let sixty_four = "Lighthouse keepers count the waves at dusk, slowly, in silence..";
        assert_eq!(sixty_four.chars().count(), 64);
        assert!(check(sixty_four, "someone").is_ok());
    }

    #[test]
    fn the_blocklist_matches_the_whole_passphrase_only_ignoring_case() {
        assert!(is_blocklisted(&Passphrase::normalize("qwertyuiop12"), "someone"));
        assert!(is_blocklisted(&Passphrase::normalize("ILoveYou1234"), "someone"));
        assert!(!is_blocklisted(&Passphrase::normalize("my iloveyou1234 is longer"), "someone"));
        assert!(is_blocklisted(&Passphrase::normalize("iloveyou1234 "), "someone"), "round 2: folded (gate A L1)");
        assert_eq!(check("ILoveYou1234", "someone").map(|_| ()), Err(SyncError::PassphraseBlocklisted));
    }

    #[test]
    fn context_words_and_the_account_name_with_their_derivatives_are_blocklisted() {
        assert!(is_blocklisted(&Passphrase::normalize("Akon Money 2026!!"), "someone"));
        assert!(is_blocklisted(&Passphrase::normalize("AKON-MONEY-123456"), "someone"));
        assert!(is_blocklisted(&Passphrase::normalize("Juan.DelaCruz.1990"), "juan.delacruz"));
        assert!(is_blocklisted(&Passphrase::normalize("juandelacruz akon money"), "juan.delacruz"));
        assert!(is_blocklisted(&Passphrase::normalize("AkonMoney-JuanDelaCruz"), "juan.delacruz"));
        assert!(!is_blocklisted(&Passphrase::normalize("Juan.DelaCruz.1990"), "maria"));
        assert!(!is_blocklisted(&Passphrase::normalize("akon money is my favorite app"), "someone"));
        assert_eq!(check("Akon Money 2026!!", "someone").map(|_| ()), Err(SyncError::PassphraseBlocklisted));
    }

    #[test]
    fn a_blocklisted_passphrase_with_spaces_invisible_characters_width_or_trailing_punctuation_is_still_blocklisted() {
        let variants = [
            "iloveyou1234 ",
            " iloveyou1234",
            "iloveyou1234!",
            "iloveyou1234\u{200b}",
            "iloveyou1234\u{a0}",
            "i love you 1234",
            "\u{ff49}\u{ff4c}\u{ff4f}\u{ff56}\u{ff45}\u{ff59}\u{ff4f}\u{ff55}\u{ff11}\u{ff12}\u{ff13}\u{ff14}",
            "ILOVE\u{feff}YOU1234?!",
        ];
        for typed in variants {
            assert!(is_blocklisted(&Passphrase::normalize(typed), "someone"), "{typed:?}");
            assert_eq!(check(typed, "someone").map(|_| ()), Err(SyncError::PassphraseBlocklisted), "{typed:?}");
        }
        assert!(is_blocklisted(&Passphrase::normalize("\u{ff41}\u{ff4b}\u{ff4f}\u{ff4e} money 2026!!"), "someone"));
        assert!(!is_blocklisted(&Passphrase::normalize("iloveyou1234 and a few more words"), "someone"));
        assert!(!is_blocklisted(&Passphrase::normalize("!!!!!!!!!!!!!!"), "someone"), "nothing left to compare");
        let full_width =
            "\u{ff50}\u{ff41}\u{ff53}\u{ff53}\u{ff57}\u{ff4f}\u{ff52}\u{ff44}\u{ff11}\u{ff12}\u{ff13}\u{ff14}";
        assert!(check(full_width, "someone").is_err(), "the full-width password1234 the review found");
    }

    #[test]
    fn the_committed_folded_list_is_the_fold_of_the_bundled_list() {
        let path = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("data/passphrase-blocklist-folded.txt");
        let mut computed: Vec<String> =
            BLOCKLIST.lines().map(|entry| folded(entry).to_string()).filter(|entry| !entry.is_empty()).collect();
        computed.sort_unstable();
        computed.dedup();
        let text = format!("{}\n", computed.join("\n"));
        if std::env::var_os("AKON_WRITE_FOLDED_BLOCKLIST").is_some() {
            std::fs::write(&path, &text).unwrap();
        }
        let committed = std::fs::read_to_string(&path).unwrap_or_default();
        assert!(
            committed == text,
            "data/passphrase-blocklist-folded.txt is stale; regenerate with AKON_WRITE_FOLDED_BLOCKLIST=1"
        );
        assert_eq!(FOLDED_BLOCKLIST, committed, "the compiled-in list is the committed file");
    }

    #[test]
    fn every_compiled_in_folded_entry_with_a_trailing_space_is_blocklisted() {
        let missed: Vec<&str> = FOLDED_BLOCKLIST
            .lines()
            .filter(|entry| !is_blocklisted(&Passphrase::normalize(&format!("{entry} ")), "someone"))
            .collect();
        assert!(missed.is_empty(), "{} folded entries pass, first {:?}", missed.len(), &missed[..missed.len().min(5)]);
    }

    #[test]
    fn the_ignorable_table_is_every_default_ignorable_and_format_code_point() {
        let standard = regex::Regex::new(r"^[\p{Default_Ignorable_Code_Point}\p{Cf}]$").unwrap();
        let mut differ = Vec::new();
        for character in (0..=0x10_ffff_u32).filter_map(char::from_u32) {
            if is_ignorable(character) != standard.is_match(&character.to_string()) {
                differ.push(format!("U+{:04X}", u32::from(character)));
            }
        }
        assert!(differ.is_empty(), "{} code points differ, first {:?}", differ.len(), &differ[..differ.len().min(12)]);
    }

    #[test]
    fn an_invisible_character_inside_a_blocklisted_passphrase_is_folded_away() {
        for invisible in [
            "\u{34f}",
            "\u{3164}",
            "\u{ffa0}",
            "\u{115f}",
            "\u{1160}",
            "\u{17b4}",
            "\u{180b}",
            "\u{180f}",
            "\u{890}",
            "\u{110cd}",
            "\u{13430}",
        ] {
            let typed = format!("iloveyou{invisible}1234");
            assert!(is_blocklisted(&Passphrase::normalize(&typed), "someone"), "{typed:?}");
        }
    }

    #[test]
    fn the_meter_knows_the_context_words() {
        assert_eq!(check("4kon-Money-2026", "someone").map(|_| ()), Err(SyncError::PassphraseWeak));
        for typed in ["@k0n m0n3y 2026!", "Akon Money Akon Money", "akon money 2026 rocks"] {
            let with_context = estimate(&Passphrase::normalize(typed), "someone");
            let without = zxcvbn::zxcvbn(typed, &["someone"]).guesses_log10();
            assert!(with_context.guesses_log10 < without, "{typed:?}: {} vs {without}", with_context.guesses_log10);
            assert_ne!(with_context.strength, Strength::Strong, "{typed:?}");
        }
    }

    #[test]
    fn every_blocklist_entry_is_normalized_lowercased_long_enough_distinct_and_sorted() {
        let entries: Vec<&str> = BLOCKLIST.lines().collect();
        assert_eq!(entries.len(), 46_146);
        for pair in entries.windows(2) {
            assert!(pair[0].as_bytes() < pair[1].as_bytes(), "{:?} then {:?}", pair[0], pair[1]);
        }
        for entry in entries {
            let normalized: String = entry.nfc().collect::<String>().to_lowercase().nfc().collect();
            assert_eq!(normalized, entry);
            let length = entry.chars().count();
            assert!((PASSPHRASE_MIN_CODE_POINTS..=PASSPHRASE_MAX_CODE_POINTS).contains(&length));
        }
    }

    #[test]
    fn the_labels_change_at_exactly_10_and_14() {
        assert_eq!(strength_for(9.999_999), Strength::Weak);
        assert_eq!(strength_for(PASSPHRASE_MIN_GUESSES_LOG10), Strength::Fair);
        assert_eq!(strength_for(13.999_999), Strength::Fair);
        assert_eq!(strength_for(PASSPHRASE_STRONG_GUESSES_LOG10), Strength::Strong);
        assert_eq!(strength_for(f64::NEG_INFINITY), Strength::Weak);
        assert_eq!(strength_for(f64::NAN), Strength::Weak);
        assert_eq!(strength_for(f64::INFINITY), Strength::Strong);
    }

    #[test]
    fn a_weak_estimate_is_refused_and_the_account_name_counts_as_a_user_input() {
        assert_eq!(check("Password12345678", "someone").map(|_| ()), Err(SyncError::PassphraseWeak));
        assert_eq!(check("zqvantrelzqvantrel", "zqvantrel").map(|_| ()), Err(SyncError::PassphraseWeak));
        let other = estimate(&Passphrase::normalize("zqvantrelzqvantrel"), "maria");
        let own = estimate(&Passphrase::normalize("zqvantrelzqvantrel"), "zqvantrel");
        assert!(own.guesses_log10 < other.guesses_log10);
        let (_, assessment) = check("correct horse battery staple under violet rain", "someone").unwrap();
        assert_eq!(assessment.strength, Strength::Strong);
        let seconds = DECIMAL_BASE.powf(assessment.guesses_log10) / ASSUMED_OFFLINE_GUESSES_PER_SECOND;
        assert!((assessment.offline_seconds - seconds).abs() <= seconds * 1e-9);
    }

    #[test]
    fn the_checks_run_in_order_length_then_blocklist_then_meter() {
        assert_eq!(check("akon money", "someone").map(|_| ()), Err(too_short()));
        assert_eq!(check("123456789012", "someone").map(|_| ()), Err(SyncError::PassphraseBlocklisted));
    }

    #[test]
    fn account_names_are_nfc_lowercase_nfc_with_3_to_64_code_points() {
        assert_eq!(normalize_account_name("Juan.DelaCruz").unwrap(), "juan.delacruz");
        assert_eq!(normalize_account_name("\u{130}STANBUL").unwrap(), "i\u{307}stanbul");
        assert_eq!(normalize_account_name("Cafe\u{301}s").unwrap(), "caf\u{e9}s");
        let invalid = SyncError::AccountNameInvalid {
            min: ACCOUNT_NAME_MIN_CODE_POINTS as u32,
            max: ACCOUNT_NAME_MAX_CODE_POINTS as u32,
        };
        assert_eq!(normalize_account_name("ab"), Err(invalid));
        assert_eq!(normalize_account_name("abc").unwrap(), "abc");
        assert_eq!(normalize_account_name(&"x".repeat(64)).unwrap(), "x".repeat(64));
        assert_eq!(normalize_account_name(&"x".repeat(65)), Err(invalid));
        assert_eq!(normalize_account_name("e\u{301}e\u{301}").map(|_| ()), Err(invalid), "two code points after NFC");
    }

    proptest::proptest! {
        #![proptest_config(proptest::prelude::ProptestConfig::with_cases(256))]

        /// The .so aborts on a panic, and zxcvbn indexes and unwraps internally: any Unicode input,
        /// up to past the maximum length, must come back with an answer.
        #[test]
        fn the_policy_answers_every_unicode_input_without_panicking(
            typed in "\\PC{0,300}",
            name in "\\PC{0,70}",
        ) {
            let checked = check(&typed, &name).map(|(passphrase, _)| passphrase.code_points());
            proptest::prop_assert!(checked.is_ok() || checked.is_err());
            let name_length = normalize_account_name(&name).map(|name| name.chars().count());
            proptest::prop_assert!(name_length.map_or(true, |length| (3..=64).contains(&length)));
            let assessment = estimate(&Passphrase::normalize(&typed), &name);
            proptest::prop_assert!(!assessment.guesses_log10.is_nan());
        }
    }

    #[test]
    fn a_passphrase_prints_no_character() {
        assert_eq!(format!("{:?}", Passphrase::normalize("secret passphrase")), "Passphrase(<redacted>)");
    }
}
