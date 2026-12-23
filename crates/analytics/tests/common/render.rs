//! Renders insight and scenario codes back to the English sentences the engine used to build, so
//! the extended goldens keep judging the exact old text. Used only by the golden tests.

use analytics::extended::insights::InsightText;
use analytics::extended::js::{group_thousands, js_round, to_fixed};
use analytics::extended::scenarios::ScenarioPresetKind;
use analytics::extended::ExtendedReport;
use serde_json::Value;

const THOUSAND: f64 = 1_000.0;
const NUMBER_WORDS: [&str; 6] = ["zero", "one", "two", "three", "four", "five"];

fn number_word(count: usize) -> String {
    NUMBER_WORDS
        .get(count)
        .map_or_else(|| count.to_string(), |word| word.to_string())
}

pub fn preset_name(preset: &ScenarioPresetKind) -> String {
    match preset {
        ScenarioPresetKind::TrimTop { count, .. } => format!("Trim the top {count}"),
        ScenarioPresetKind::CapSpikes => "Cap the spikes".into(),
        ScenarioPresetKind::MatchLastYear => "Match last year".into(),
        ScenarioPresetKind::ZeroShopping { .. } => "Zero shopping challenge".into(),
        ScenarioPresetKind::BankLarge { .. } => "Bank every large purchase".into(),
    }
}

pub fn preset_description(preset: &ScenarioPresetKind) -> String {
    match preset {
        ScenarioPresetKind::TrimTop { count, cut_pct } => {
            format!(
                "Cut the {} largest discretionary categories by {cut_pct}%.",
                number_word(*count)
            )
        }
        ScenarioPresetKind::CapSpikes => {
            "Cap every category at its own median active month.".into()
        }
        ScenarioPresetKind::MatchLastYear => {
            "Scale this year's projected pace down to last year's level.".into()
        }
        ScenarioPresetKind::ZeroShopping { category, months } => category.as_ref().map_or_else(
            || "No shopping-like category found yet.".into(),
            |category| format!("{category} goes to zero for {months} months."),
        ),
        ScenarioPresetKind::BankLarge { floor } => {
            format!(
                "Redirect the annualized value of transactions over {}k.",
                floor / THOUSAND
            )
        }
    }
}

pub fn insight_sentence(text: &InsightText) -> String {
    match text {
        InsightText::Momentum { high, recent, category, ratio } => format!(
            "{high} of your last {recent} large purchases triggered high spending momentum. {category} has the highest category ratio at {}x.",
            to_fixed(*ratio, 1)
        ),
        InsightText::Anomalies { flagged, previous, categories } => {
            let change = previous.map_or(String::new(), |previous| {
                let direction = if *flagged >= previous { "up" } else { "down" };
                format!(", {direction} from {previous} last month")
            });
            let top = if categories.is_empty() { "your largest categories".to_string() } else { categories.join(" and ") };
            format!("You flagged {flagged} anomalies this month{change}. Most were in {top}.")
        }
        InsightText::Impulse { from_pct, to_pct, months, driver } => {
            let driver = driver.as_ref().map_or(String::new(), |driver| format!(", mostly driven by {driver}"));
            format!(
                "Your impulse rate moved from {}% to {}% over the past {months} months{driver}.",
                to_fixed(*from_pct, 0),
                to_fixed(*to_pct, 0)
            )
        }
        InsightText::YearEnd { category, day } => {
            format!("At current pace, your {category} spending will exceed last year's total by day {day}.")
        }
        InsightText::Scenario { preset, savings } => format!(
            "If you applied \"{}\" for a year, projected savings would be {}.",
            preset_name(preset),
            group_thousands(js_round(*savings))
        ),
        InsightText::Projection { above, pct, months } => {
            let direction = if *above { "above" } else { "below" };
            format!("Next month is projecting {direction} your {months}-month average by {}%.", to_fixed(*pct, 0))
        }
    }
}

/// The report as JSON with every insight and scenario preset rendered to its old English text.
pub fn golden_view(report: &ExtendedReport) -> Value {
    let mut value = serde_json::to_value(report).unwrap();
    if let Some(insights) = value.get_mut("insights").and_then(Value::as_array_mut) {
        for (rendered, insight) in insights.iter_mut().zip(&report.insights) {
            rendered["text"] = Value::String(insight_sentence(&insight.text));
        }
    }
    if let Some(presets) = value
        .pointer_mut("/scenarios/presets")
        .and_then(Value::as_array_mut)
    {
        for (rendered, preset) in presets.iter_mut().zip(&report.scenarios.presets) {
            let object = rendered.as_object_mut().unwrap();
            object.remove("preset");
            object.insert("name".into(), Value::String(preset_name(&preset.preset)));
            object.insert(
                "description".into(),
                Value::String(preset_description(&preset.preset)),
            );
        }
    }
    value
}
