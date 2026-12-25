//! Writes `akon-money:metrics:saved-scenarios:v1` in the old app's exact format.

use chrono::{DateTime, Utc};
use rusqlite::{Connection, TransactionBehavior};

use crate::error::{ErrorCode, StoreError};
use crate::models::SavedScenario;
use crate::read::saved_scenarios::{raw, KEY};
use crate::scenario_json;
use crate::write::app_state::put_in;

/// Replaces the saved what-ifs. A stored value this app cannot read is never overwritten
/// (`SavedScenariosUnreadable`); a blank name is refused (`ScenarioNameRequired`).
pub fn replace(conn: &mut Connection, scenarios: &[SavedScenario], now: DateTime<Utc>) -> Result<(), StoreError> {
    if scenarios.iter().any(|scenario| scenario.name.trim().is_empty()) {
        return Err(StoreError::Validation(ErrorCode::ScenarioNameRequired));
    }
    let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    if raw(&tx)?.is_some_and(|stored| scenario_json::decode(&stored).is_none()) {
        return Err(StoreError::Validation(ErrorCode::SavedScenariosUnreadable));
    }
    put_in(&tx, KEY, &scenario_json::encode(scenarios), now)?;
    crate::sync::capture::flush(&tx, now)?;
    tx.commit()?;
    Ok(())
}

/// Renames tag `from` to `to` inside the saved what-ifs on the caller's transaction. Nothing else
/// changes; an absent or unreadable value, or one without the tag, is left as it is.
pub(crate) fn rename_tag_in(conn: &Connection, from: &str, to: &str, now: DateTime<Utc>) -> Result<(), StoreError> {
    if from == to {
        return Ok(());
    }
    let Some(mut scenarios) = raw(conn)?.as_deref().and_then(scenario_json::decode) else {
        return Ok(());
    };
    let mut changed = false;
    for rule in scenarios.iter_mut().flat_map(|scenario| scenario.rules.iter_mut()) {
        if rule.category == from {
            rule.category = to.to_string();
            changed = true;
        }
    }
    if changed {
        put_in(conn, KEY, &scenario_json::encode(&scenarios), now)?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::{SavedRuleKind, SavedScenarioRule};
    use crate::read;
    use crate::test_clock::fixed_now;

    const FIXTURE: &str =
        r#"[{"name":"Less eating out","rules":[{"category":"Eating Out","type":"multiplier","value":0.5}]}]"#;

    fn mem() -> Connection {
        let conn = Connection::open_in_memory().unwrap();
        conn.execute_batch("PRAGMA foreign_keys=ON;").unwrap();
        crate::db::migrate(&conn, fixed_now()).unwrap();
        conn
    }

    fn scenario(name: &str, value: f64) -> SavedScenario {
        SavedScenario {
            name: name.into(),
            rules: vec![SavedScenarioRule { category: "Eating Out".into(), kind: SavedRuleKind::Multiplier, value }],
        }
    }

    #[test]
    fn nothing_saved_reads_empty_and_a_write_reads_back_in_the_old_format() {
        let mut conn = mem();
        assert!(read::saved_scenarios::list(&conn).unwrap().is_empty());
        replace(&mut conn, &[scenario("Less eating out", 0.5)], fixed_now()).unwrap();
        assert_eq!(read::app_state::get(&conn, KEY).unwrap().value, FIXTURE);
        assert_eq!(read::saved_scenarios::list(&conn).unwrap(), [scenario("Less eating out", 0.5)]);
    }

    #[test]
    fn an_unreadable_value_is_an_error_and_is_never_overwritten() {
        let mut conn = mem();
        crate::write::app_state::put(&mut conn, KEY, "[{\"name\":1}]", fixed_now()).unwrap();
        assert!(matches!(
            read::saved_scenarios::list(&conn),
            Err(StoreError::Validation(ErrorCode::SavedScenariosUnreadable))
        ));
        assert!(matches!(
            replace(&mut conn, &[scenario("New", 0.5)], fixed_now()),
            Err(StoreError::Validation(ErrorCode::SavedScenariosUnreadable))
        ));
        assert_eq!(read::app_state::get(&conn, KEY).unwrap().value, "[{\"name\":1}]");
    }

    #[test]
    fn a_blank_name_is_refused() {
        let mut conn = mem();
        assert!(matches!(
            replace(&mut conn, &[scenario("  ", 0.5)], fixed_now()),
            Err(StoreError::Validation(ErrorCode::ScenarioNameRequired))
        ));
        assert!(read::app_state::get(&conn, KEY).is_err());
    }
}
