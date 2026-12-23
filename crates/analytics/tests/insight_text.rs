#![allow(clippy::unwrap_used, clippy::expect_used)]

mod common;

use analytics::extended::insights::InsightText;
use analytics::extended::scenarios::ScenarioPresetKind;
use common::render::{insight_sentence, preset_description};

#[test]
fn sentences_the_goldens_do_not_reach_keep_their_old_wording() {
    let projection = InsightText::Projection {
        above: false,
        pct: 12.5,
        months: 3,
    };
    assert_eq!(
        insight_sentence(&projection),
        "Next month is projecting below your 3-month average by 13%."
    );
    let rising = InsightText::Projection {
        above: true,
        pct: 4.0,
        months: 3,
    };
    assert_eq!(
        insight_sentence(&rising),
        "Next month is projecting above your 3-month average by 4%."
    );
    let falling = InsightText::Anomalies {
        flagged: 1,
        previous: Some(3),
        categories: Vec::new(),
    };
    assert_eq!(
        insight_sentence(&falling),
        "You flagged 1 anomalies this month, down from 3 last month. Most were in your largest categories."
    );
    let first = InsightText::Anomalies {
        flagged: 2,
        previous: None,
        categories: vec!["Coffee".into()],
    };
    assert_eq!(
        insight_sentence(&first),
        "You flagged 2 anomalies this month. Most were in Coffee."
    );
    let undriven = InsightText::Impulse {
        from_pct: 40.0,
        to_pct: 35.4,
        months: 3,
        driver: None,
    };
    assert_eq!(
        insight_sentence(&undriven),
        "Your impulse rate moved from 40% to 35% over the past 3 months."
    );
    let no_shopping = ScenarioPresetKind::ZeroShopping {
        category: None,
        months: 3.0,
    };
    assert_eq!(
        preset_description(&no_shopping),
        "No shopping-like category found yet."
    );
}
