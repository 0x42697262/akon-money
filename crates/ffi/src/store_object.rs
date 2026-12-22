use std::sync::{Mutex, MutexGuard};

use std::collections::HashMap;

use analytics::normalize::{filter_by_date_range, spending_only, LocalZone};
use analytics::overview::Period;
use chrono::{DateTime, NaiveDate, Utc};
use rusqlite::Connection;

use crate::error::FfiError;
use crate::extended::{ExtendedOptionsInput, ExtendedReportOut};
use crate::records::{
    AppStateEntryOut, BackupSummaryOut, CsvColumnConfigOut, CsvImportOut, DaySummaryOut, DbStatsOut, ExpensePageOut, ExpenseQueryInput, ExpenseRecordOut,
    CurrencyOut, CurrencyRateInput, DrillFilterInput, GroupByInput, NewExpenseInput, NewTagInput, RateInputRecord, RateNeedOut,
    StoredRateOut, TagOut, TagUsageOut,
};
use crate::reports::{
    AnalyticsReportOut, CategorySeriesOut, DrillDownOut, IncomeStepInput, LifestyleInflationOut, MonthCurveOut, MonthPaceOut,
    OverviewOut, SpendingTierOut,
};

const MONTH_KEY_LENGTH: usize = analytics::calendar::MONTH_KEY_LENGTH;
const POISONED_MESSAGE: &str = "database connection is unavailable after an earlier failure";

#[derive(uniffi::Object)]
pub struct Store {
    conn: Mutex<Connection>,
    path: Mutex<String>,
}

fn zone_of(zone_id: &str) -> Result<LocalZone, FfiError> {
    LocalZone::parse(zone_id).ok_or_else(|| FfiError::Validation { detail: format!("unknown time zone: {zone_id}") })
}

fn analytics_records(records: Vec<store::models::ExpenseRecord>) -> Vec<analytics::input::Expense> {
    records
        .into_iter()
        .map(|record| analytics::input::Expense {
            id: record.id,
            amount_minor: record.amount_minor,
            currency_exponent: record.currency_exponent,
            spent_at: record.spent_at,
            main_amount_minor: Some(record.main_amount_minor),
            main_currency_exponent: Some(record.main_currency_exponent),
            tags: record
                .tags
                .into_iter()
                .map(|tag| analytics::input::TagRef {
                    id: tag.id,
                    name: tag.name,
                    color: tag.color,
                    category: tag.category,
                    is_transfer: tag.is_transfer,
                })
                .collect(),
        })
        .collect()
}

#[allow(clippy::disallowed_methods)]
fn now() -> DateTime<Utc> {
    Utc::now()
}

fn date_of(text: &str) -> Result<NaiveDate, FfiError> {
    analytics::calendar::parse_date(text)
        .ok_or_else(|| FfiError::Validation { detail: format!("invalid date: {text}") })
}

#[uniffi::export]
impl Store {
    #[uniffi::constructor]
    pub fn open(path: String) -> Result<Self, FfiError> {
        let conn = store::db::open(&path, now())?;
        Ok(Self { conn: Mutex::new(conn), path: Mutex::new(path) })
    }

    pub fn schema_version(&self) -> Result<i64, FfiError> {
        let conn = self.conn()?;
        conn.pragma_query_value(None, "user_version", |row| row.get(0))
            .map_err(store::error::StoreError::Db)
            .map_err(FfiError::from)
    }

    pub fn create_expense(&self, input: NewExpenseInput, zone_id: String) -> Result<ExpenseRecordOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let mut conn = self.conn()?;
        Ok(ExpenseRecordOut::in_zone(store::write::expenses::create(&mut conn, &input.into(), now())?, &zone))
    }

    pub fn update_expense(&self, id: i64, input: NewExpenseInput, zone_id: String) -> Result<ExpenseRecordOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let mut conn = self.conn()?;
        Ok(ExpenseRecordOut::in_zone(store::write::expenses::update(&mut conn, id, &input.into(), now())?, &zone))
    }

    pub fn delete_expense(&self, id: i64) -> Result<(), FfiError> {
        let mut conn = self.conn()?;
        Ok(store::write::expenses::delete(&mut conn, id)?)
    }

    pub fn delete_expenses(&self, ids: Vec<i64>, zone_id: String) -> Result<Vec<ExpenseRecordOut>, FfiError> {
        let zone = zone_of(&zone_id)?;
        let mut conn = self.conn()?;
        Ok(store::write::expenses::delete_many(&mut conn, &ids)?
            .into_iter()
            .map(|record| ExpenseRecordOut::in_zone(record, &zone))
            .collect())
    }

    pub fn restore_expenses(&self, inputs: Vec<NewExpenseInput>, zone_id: String) -> Result<Vec<ExpenseRecordOut>, FfiError> {
        let zone = zone_of(&zone_id)?;
        let mut conn = self.conn()?;
        let rows: Vec<store::models::NewExpense> = inputs.into_iter().map(Into::into).collect();
        Ok(store::write::expenses::restore_many(&mut conn, &rows, now())?
            .into_iter()
            .map(|record| ExpenseRecordOut::in_zone(record, &zone))
            .collect())
    }

    pub fn get_expense(&self, id: i64, zone_id: String) -> Result<ExpenseRecordOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        Ok(ExpenseRecordOut::in_zone(store::read::expenses::get(&conn, id)?, &zone))
    }

    pub fn list_expenses(&self, query: ExpenseQueryInput, zone_id: String) -> Result<ExpensePageOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        Ok(ExpensePageOut::in_zone(store::read::expenses::list(&conn, &query.into(), &zone)?, &zone))
    }

    pub fn day_summaries(&self, query: ExpenseQueryInput, zone_id: String) -> Result<Vec<DaySummaryOut>, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        Ok(store::read::expenses::day_summaries(&conn, &query.into(), &zone)?
            .into_iter()
            .map(DaySummaryOut::from)
            .collect())
    }

    pub fn retag_expenses(
        &self,
        expense_ids: Vec<i64>,
        add_tag_ids: Vec<i64>,
        remove_tag_ids: Vec<i64>,
    ) -> Result<i64, FfiError> {
        let mut conn = self.conn()?;
        Ok(store::write::expenses::retag_many(&mut conn, &expense_ids, &add_tag_ids, &remove_tag_ids, now())? as i64)
    }

    pub fn main_currency(&self) -> Result<CurrencyOut, FfiError> {
        let conn = self.conn()?;
        Ok(store::write::currency::main_currency(&conn)?.into())
    }

    pub fn remember_rate(&self, from_code: String, to_code: String, rate: RateInputRecord) -> Result<(), FfiError> {
        let conn = self.conn()?;
        Ok(store::write::currency::remember_rate(&conn, &from_code, &to_code, &rate.into(), now())?)
    }

    pub fn stored_rate(&self, from_code: String, to_code: String, rate_date: String) -> Result<Option<StoredRateOut>, FfiError> {
        let conn = self.conn()?;
        Ok(store::read::currency::rate(&conn, &from_code, &to_code, &rate_date)?.map(StoredRateOut::from))
    }

    pub fn latest_rate(&self, from_code: String, to_code: String) -> Result<Option<StoredRateOut>, FfiError> {
        let conn = self.conn()?;
        Ok(store::read::currency::latest_rate(&conn, &from_code, &to_code)?.map(StoredRateOut::from))
    }

    pub fn list_rates(&self) -> Result<Vec<StoredRateOut>, FfiError> {
        let conn = self.conn()?;
        Ok(store::read::currency::list_rates(&conn)?.into_iter().map(StoredRateOut::from).collect())
    }

    pub fn provisional_rate_needs(&self) -> Result<Vec<RateNeedOut>, FfiError> {
        let conn = self.conn()?;
        Ok(store::read::currency::provisional_needs(&conn)?.into_iter().map(RateNeedOut::from).collect())
    }

    pub fn apply_rate(&self, from_code: String, rate: RateInputRecord) -> Result<i64, FfiError> {
        let mut conn = self.conn()?;
        Ok(store::write::currency::apply_rate(&mut conn, &from_code, &rate.into(), now())? as i64)
    }

    pub fn rebase_rate_needs(&self, new_main_code: String, zone_id: String) -> Result<Vec<RateNeedOut>, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        Ok(store::read::currency::rebase_needs(&conn, &new_main_code, &zone)?
            .into_iter()
            .map(RateNeedOut::from)
            .collect())
    }

    pub fn rebase_main_currency(
        &self,
        new_main_code: String,
        rates: Vec<CurrencyRateInput>,
        zone_id: String,
    ) -> Result<i64, FfiError> {
        let zone = zone_of(&zone_id)?;
        let mut conn = self.conn()?;
        let pairs: Vec<(String, store::models::RateInput)> =
            rates.into_iter().map(|entry| (entry.from_code, entry.rate.into())).collect();
        Ok(store::write::currency::rebase_main_currency(&mut conn, &new_main_code, &pairs, &zone, now())? as i64)
    }

    pub fn list_tags(&self) -> Result<Vec<TagOut>, FfiError> {
        let conn = self.conn()?;
        Ok(store::read::tags::list(&conn)?.into_iter().map(TagOut::from).collect())
    }

    pub fn most_used_tags(&self, limit: i64) -> Result<Vec<TagOut>, FfiError> {
        let conn = self.conn()?;
        Ok(store::read::tags::most_used(&conn, limit.max(0) as u32)?.into_iter().map(TagOut::from).collect())
    }

    pub fn tag_usage(&self) -> Result<Vec<TagUsageOut>, FfiError> {
        let conn = self.conn()?;
        Ok(store::read::tags::usage(&conn)?.into_iter().map(TagUsageOut::from).collect())
    }

    pub fn rename_category(&self, from: String, to: String) -> Result<i64, FfiError> {
        let mut conn = self.conn()?;
        Ok(store::write::tags::rename_category(&mut conn, &from, &to, now())? as i64)
    }

    pub fn create_tag(&self, input: NewTagInput) -> Result<TagOut, FfiError> {
        let mut conn = self.conn()?;
        Ok(store::write::tags::create(&mut conn, &input.into(), now())?.into())
    }

    pub fn update_tag(&self, id: i64, input: NewTagInput) -> Result<TagOut, FfiError> {
        let mut conn = self.conn()?;
        Ok(store::write::tags::update(&mut conn, id, &input.into(), now())?.into())
    }

    pub fn delete_tag(&self, id: i64) -> Result<(), FfiError> {
        let mut conn = self.conn()?;
        Ok(store::write::tags::delete(&mut conn, id)?)
    }

    pub fn put_app_state(&self, key: String, value: String) -> Result<AppStateEntryOut, FfiError> {
        let mut conn = self.conn()?;
        Ok(store::write::app_state::put(&mut conn, &key, &value, now())?.into())
    }

    pub fn list_app_state(&self) -> Result<Vec<AppStateEntryOut>, FfiError> {
        let conn = self.conn()?;
        Ok(store::read::app_state::list(&conn)?.into_iter().map(AppStateEntryOut::from).collect())
    }

    pub fn db_stats(&self) -> Result<DbStatsOut, FfiError> {
        let conn = self.conn()?;
        let path = self.path()?;
        Ok(store::read::backup::stats(&conn, &path)?.into())
    }

    pub fn restore_db(&self, candidate_path: String) -> Result<(), FfiError> {
        let mut conn = self.conn()?;
        Ok(store::write::backup::restore_from_file(&mut conn, &candidate_path, now())?)
    }

    pub fn snapshot_db(&self, dest_path: String) -> Result<i64, FfiError> {
        let conn = self.conn()?;
        Ok(store::read::backup::snapshot_to_file(&conn, &dest_path)? as i64)
    }

    pub fn validate_db_file(&self, candidate_path: String) -> Result<(), FfiError> {
        Ok(store::read::backup::validate_db_file(&candidate_path)?)
    }

    pub fn default_csv_columns(&self) -> Vec<CsvColumnConfigOut> {
        store::read::csv_export::default_columns().into_iter().map(CsvColumnConfigOut::from).collect()
    }

    pub fn export_csv(&self, columns: Vec<CsvColumnConfigOut>, zone_id: String) -> Result<Vec<u8>, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        let config: Vec<store::models::CsvColumnConfig> =
            columns.into_iter().map(store::models::CsvColumnConfig::from).collect();
        Ok(store::read::csv_export::csv_bytes(&conn, &config, &zone)?)
    }

    pub fn import_csv(&self, bytes: Vec<u8>) -> Result<i64, FfiError> {
        Ok(self.import_csv_summary(bytes)?.imported)
    }

    pub fn import_csv_summary(&self, bytes: Vec<u8>) -> Result<CsvImportOut, FfiError> {
        let text = String::from_utf8(bytes)
            .map_err(|_| FfiError::Validation { detail: "CSV must be UTF-8".into() })?;
        let rows = store::write::csv_import::expenses_from_csv(&text)?;
        let mut conn = self.conn()?;
        Ok(store::write::csv_import::import_rows_summary(&mut conn, rows, now())?.into())
    }

    pub fn analyze(&self, from: String, to: String, zone_id: String) -> Result<AnalyticsReportOut, FfiError> {
        let conn = self.conn()?;
        let records = analytics_records(store::read::expenses::all(&conn)?);
        let zone = zone_of(&zone_id)?;
        let clipped = filter_by_date_range(&records, &from, &to, &zone);
        Ok(analytics::report::analyze(&clipped, &zone).into())
    }

    pub fn analyze_spending(&self, from: String, to: String, zone_id: String) -> Result<AnalyticsReportOut, FfiError> {
        let conn = self.conn()?;
        let records = spending_only(&analytics_records(store::read::expenses::all(&conn)?));
        let zone = zone_of(&zone_id)?;
        let clipped = filter_by_date_range(&records, &from, &to, &zone);
        Ok(analytics::report::analyze(&clipped, &zone).into())
    }

    pub fn drill_down(
        &self,
        filter: DrillFilterInput,
        from_date: String,
        to_date: String,
        today: String,
        zone_id: String,
    ) -> Result<DrillDownOut, FfiError> {
        let conn = self.conn()?;
        let rows = store::read::expenses::all(&conn)?;
        let records = analytics_records(rows.clone());
        let zone = zone_of(&zone_id)?;
        let period = Period { from: date_of(&from_date)?, to: date_of(&to_date)? };
        let drill = analytics::drill_down::drill_down(&records, &filter.into(), period, date_of(&today)?, &zone);
        let mut by_id: HashMap<i64, store::models::ExpenseRecord> = rows.into_iter().map(|row| (row.id, row)).collect();
        let expenses = drill
            .expense_ids
            .iter()
            .filter_map(|id| by_id.remove(id))
            .map(|record| ExpenseRecordOut::in_zone(record, &zone))
            .collect();
        Ok(DrillDownOut::new(drill, expenses))
    }

    pub fn overview(
        &self,
        from_date: String,
        to_date: String,
        today: String,
        group_by: GroupByInput,
        zone_id: String,
    ) -> Result<OverviewOut, FfiError> {
        let conn = self.conn()?;
        let records = analytics_records(store::read::expenses::all(&conn)?);
        let zone = zone_of(&zone_id)?;
        let period = Period { from: date_of(&from_date)?, to: date_of(&to_date)? };
        Ok(analytics::overview::overview_grouped(&records, period, date_of(&today)?, group_by.into(), &zone).into())
    }

    pub fn month_pace(&self, today: String, zone_id: String) -> Result<MonthPaceOut, FfiError> {
        let conn = self.conn()?;
        let records = analytics_records(store::read::expenses::all(&conn)?);
        let zone = zone_of(&zone_id)?;
        Ok(analytics::overview::month_pace(&records, date_of(&today)?, &zone).into())
    }

    pub fn category_series(
        &self,
        name: String,
        from: String,
        to: String,
        zone_id: String,
    ) -> Result<CategorySeriesOut, FfiError> {
        let conn = self.conn()?;
        let records = analytics_records(store::read::expenses::all(&conn)?);
        let zone = zone_of(&zone_id)?;
        let clipped = filter_by_date_range(&records, &from, &to, &zone);
        Ok(analytics::drill::category_series(&clipped, &name, &zone).into())
    }

    pub fn extended_metrics(
        &self,
        from: String,
        to: String,
        options: ExtendedOptionsInput,
        zone_id: String,
    ) -> Result<ExtendedReportOut, FfiError> {
        let conn = self.conn()?;
        let records = analytics_records(store::read::expenses::all(&conn)?);
        let zone = zone_of(&zone_id)?;
        let options = options.into_options(from, to);
        Ok(analytics::extended::extended_metrics(&records, &options, &zone).into())
    }

    pub fn lifestyle_inflation_steps(
        &self,
        steps: Vec<IncomeStepInput>,
        as_of: String,
        zone_id: String,
    ) -> Result<LifestyleInflationOut, FfiError> {
        let steps = steps.into_iter().map(IncomeStepInput::into_step).collect::<Result<Vec<_>, _>>()?;
        let conn = self.conn()?;
        let records = analytics_records(store::read::expenses::all(&conn)?);
        let zone = zone_of(&zone_id)?;
        Ok(analytics::inflation_steps::lifestyle_inflation_steps(&records, &steps, date_of(&as_of)?, &zone).into())
    }

    pub fn month_curves(
        &self,
        query: ExpenseQueryInput,
        as_of: String,
        zone_id: String,
    ) -> Result<Vec<MonthCurveOut>, FfiError> {
        let as_of = date_of(&as_of)?;
        let zone = zone_of(&zone_id)?;
        let bounded: store::models::ExpenseQuery = query.into();
        let history = store::models::ExpenseQuery { from: None, to: None, ..bounded.clone() };
        let conn = self.conn()?;
        let ids = store::read::expenses::ids(&conn, &history, &zone)?;
        let records: Vec<analytics::input::Expense> = analytics_records(store::read::expenses::all(&conn)?)
            .into_iter()
            .filter(|record| ids.contains(&record.id))
            .collect();
        let first_spending = records
            .iter()
            .filter(|record| analytics::normalize::is_spending_expense(record))
            .filter_map(|record| zone.local_date(&record.spent_at))
            .min();
        let first = match (&bounded.from, first_spending) {
            (Some(from), _) => date_of(from)?,
            (None, Some(date)) => date,
            (None, None) => return Ok(Vec::new()),
        };
        let last = bounded.to.as_deref().map(date_of).transpose()?.unwrap_or(as_of);
        let month_key = |date: NaiveDate| analytics::calendar::format_date(date)[..MONTH_KEY_LENGTH].to_string();
        Ok(analytics::month_curves::month_curves(&records, &month_key(first), &month_key(last), as_of, &zone)
            .into_iter()
            .map(MonthCurveOut::from)
            .collect())
    }
}

impl Store {
    pub(crate) fn conn(&self) -> Result<MutexGuard<'_, Connection>, FfiError> {
        self.conn.lock().map_err(|_| FfiError::Storage { detail: POISONED_MESSAGE.into() })
    }

    fn path(&self) -> Result<String, FfiError> {
        self.path.lock().map(|path| path.clone()).map_err(|_| FfiError::Storage { detail: POISONED_MESSAGE.into() })
    }
}

#[uniffi::export]
fn validate_backup(path: String) -> Result<(), FfiError> {
    Ok(store::read::backup::validate_db_file(&path)?)
}

#[uniffi::export]
fn inspect_backup(path: String) -> Result<BackupSummaryOut, FfiError> {
    Ok(store::read::backup::inspect_db_file(&path)?.into())
}

#[uniffi::export]
fn currencies() -> Vec<CurrencyOut> {
    store::currency::CURRENCIES.iter().map(CurrencyOut::from).collect()
}

#[uniffi::export]
fn spending_tiers(exponent: u32) -> Vec<SpendingTierOut> {
    analytics::tiers::tier_bounds(exponent).into_iter().map(SpendingTierOut::from).collect()
}

/// Whether `zone_id` names a zone the bundled tz database (or a fixed offset) can read.
#[uniffi::export]
fn is_known_zone(zone_id: String) -> bool {
    LocalZone::parse(&zone_id).is_some()
}

#[uniffi::export]
fn evaluate_amount(expression: String, currency_code: String) -> Result<i64, FfiError> {
    let currency = store::currency::lookup(&currency_code)
        .ok_or_else(|| FfiError::Validation { detail: format!("unknown currency: {currency_code}") })?;
    Ok(store::expression::evaluate_amount(&expression, currency.exponent)? as i64)
}

#[cfg(test)]
mod tests {
    use std::io::ErrorKind;
    use std::path::{Path, PathBuf};
    use std::sync::atomic::{AtomicUsize, Ordering};

    use crate::records::{CsvColumnConfigOut, CsvColumnKeyInput, DrillFilterInput, ExpenseQueryInput, GroupByInput, NewExpenseInput, NewTagInput, SortInput};
    use crate::extended::{ExtendedOptionsInput, ProjectionMethodInput};
    use crate::error::FfiError;
    use crate::store_object::Store;

    const MANILA: &str = "Asia/Manila";

    static NEXT_SCRATCH: AtomicUsize = AtomicUsize::new(0);

    fn tmp(name: &str) -> PathBuf {
        let unique = NEXT_SCRATCH.fetch_add(1, Ordering::Relaxed);
        std::env::temp_dir().join(format!("akon_ffi_{}_{unique}_{name}", std::process::id()))
    }

    fn remove_if_present(path: impl AsRef<Path>) {
        match std::fs::remove_file(path) {
            Err(error) if error.kind() == ErrorKind::NotFound => {}
            other => other.unwrap(),
        }
    }

    fn new_store(name: &str) -> (Store, PathBuf) {
        let path = tmp(name);
        (Store::open(path.to_string_lossy().into_owned()).unwrap(), path)
    }

    fn expense(amount: i64, date: &str, tags: &[i64]) -> NewExpenseInput {
        NewExpenseInput {
            amount_minor: amount,
            notes: "test".into(),
            spent_at: format!("{date}T12:00:00+08:00"),
            tag_ids: tags.to_vec(),
            currency_code: None,
            rate: None,
        }
    }

    fn all_pages() -> ExpenseQueryInput {
        ExpenseQueryInput {
            search: None,
            tag_ids: vec![],
            exclude_tag_ids: vec![],
            from: None,
            to: None,
            min_amount_minor: None,
            max_amount_minor: None,
            weekdays: vec![],
            sort: SortInput::Oldest,
            page: 0,
            page_size: 200,
        }
    }

    #[test]
    fn day_summaries_cross_the_boundary() {
        let (store, path) = new_store("day-summaries.db");
        store.create_expense(expense(1_000, "2026-11-01", &[0]), MANILA.into()).unwrap();
        store.create_expense(expense(2_000, "2026-11-01", &[]), MANILA.into()).unwrap();
        store.create_expense(expense(4_000, "2026-11-03", &[]), MANILA.into()).unwrap();
        let days = store.day_summaries(all_pages(), MANILA.into()).unwrap();
        assert_eq!(
            days.iter().map(|day| (day.date.as_str(), day.spent_minor, day.count)).collect::<Vec<_>>(),
            vec![("2026-11-03", 4_000, 1), ("2026-11-01", 3_000, 2)]
        );
        assert!(days.iter().all(|day| day.transfer_minor == 0 && day.recurring_minor == 0));
        drop(store);
        remove_if_present(path);
    }

    #[test]
    fn day_summaries_reject_an_unknown_zone_instead_of_returning_nothing() {
        let (store, path) = new_store("impossible-zone.db");
        store.create_expense(expense(1_000, "2026-11-14", &[]), MANILA.into()).unwrap();
        for unknown in ["", "Mars/Olympus", "+25:00", "480", "GMT+08:00"] {
            assert!(matches!(store.day_summaries(all_pages(), unknown.into()), Err(FfiError::Validation { .. })), "{unknown}");
            assert!(matches!(store.month_pace("2026-11-14".into(), unknown.into()), Err(FfiError::Validation { .. })), "{unknown}");
        }
        drop(store);
        remove_if_present(path);
    }

    #[test]
    fn list_expenses_filters_by_amount_range() {
        let (store, path) = new_store("amount-range.db");
        for amount in [1_000, 2_000, 3_000] {
            store.create_expense(expense(amount, "2026-11-01", &[]), MANILA.into()).unwrap();
        }
        let page = store
            .list_expenses(ExpenseQueryInput {
                min_amount_minor: Some(2_000),
                max_amount_minor: Some(3_000),
                sort: SortInput::LowestAmount,
                ..all_pages()
            }, MANILA.into())
            .unwrap();
        assert_eq!(page.total, 2);
        assert_eq!(
            page.items.iter().map(|expense| expense.main_amount_minor).collect::<Vec<_>>(),
            vec![2_000, 3_000]
        );
        drop(store);
        remove_if_present(path);
    }

    #[test]
    fn expense_crud_and_list_round_trip() {
        let (store, path) = new_store("crud.db");
        let created = store.create_expense(expense(12_345, "2026-11-01", &[0]), MANILA.into()).unwrap();
        assert_eq!(created.amount_display, "₱123.45");

        let updated = store.update_expense(created.id, expense(100, "2026-11-02", &[0, 3]), MANILA.into()).unwrap();
        assert_eq!(updated.tags.len(), 2);

        let page = store.list_expenses(all_pages(), MANILA.into()).unwrap();
        assert_eq!(page.total, 1);

        store.delete_expense(created.id).unwrap();
        assert!(store.get_expense(created.id, MANILA.into()).is_err());
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn bulk_delete_and_restore_cross_the_boundary() {
        let (store, path) = new_store("bulk-delete.db");
        let first = store.create_expense(expense(1_000, "2026-11-01", &[0]), MANILA.into()).unwrap();
        let second = store.create_expense(expense(2_000, "2026-11-02", &[]), MANILA.into()).unwrap();
        let deleted = store.delete_expenses(vec![first.id, second.id], MANILA.into()).unwrap();
        assert_eq!(deleted.iter().map(|expense| expense.amount_minor).collect::<Vec<_>>(), [1_000, 2_000]);
        assert_eq!(store.list_expenses(all_pages(), MANILA.into()).unwrap().total, 0);
        assert!(store.delete_expenses(vec![first.id], MANILA.into()).is_err());
        let restored = store
            .restore_expenses(vec![expense(1_000, "2026-11-01", &[0]), expense(2_000, "2026-11-02", &[])], MANILA.into())
            .unwrap();
        assert_eq!(restored.len(), 2);
        assert_eq!(store.list_expenses(all_pages(), MANILA.into()).unwrap().total, 2);
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn validation_errors_keep_their_message() {
        let (store, path) = new_store("validation.db");
        let result = store.create_expense(expense(0, "2026-11-01", &[]), MANILA.into());
        assert!(matches!(result, Err(crate::error::FfiError::Validation { ref detail }) if detail == "amount must be positive"));
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn snapshot_and_restore_round_trip_includes_app_state() {
        let (source, source_path) = new_store("snap-source.db");
        source.create_expense(expense(500, "2026-11-01", &[0]), MANILA.into()).unwrap();
        source.put_app_state("akon-money.categories".into(), "[]".into()).unwrap();
        let snapshot = tmp("snap-file.db");
        remove_if_present(&snapshot);
        assert!(source.snapshot_db(snapshot.to_string_lossy().into_owned()).unwrap() > 0);

        let (target, target_path) = new_store("snap-target.db");
        target.restore_db(snapshot.to_string_lossy().into_owned()).unwrap();
        assert_eq!(target.list_expenses(all_pages(), MANILA.into()).unwrap().total, 1);
        assert_eq!(target.list_app_state().unwrap().len(), 1);

        drop(source);
        drop(target);
        remove_if_present(&source_path);
        remove_if_present(&target_path);
        remove_if_present(&snapshot);
    }

    #[test]
    fn csv_export_and_import_round_trip() {
        let (store, path) = new_store("csv.db");
        store.create_expense(expense(700, "2026-11-01", &[0]), MANILA.into()).unwrap();
        let bytes = store.export_csv(store.default_csv_columns(), MANILA.into()).unwrap();
        assert!(bytes.starts_with(&[0xEF, 0xBB, 0xBF]));

        let (other, other_path) = new_store("csv-import.db");
        let imported = other.import_csv(bytes).unwrap();
        assert_eq!(imported, 1);
        assert_eq!(other.list_expenses(all_pages(), MANILA.into()).unwrap().total, 1);

        drop(store);
        drop(other);
        remove_if_present(&path);
        remove_if_present(&other_path);
    }

    #[test]
    fn csv_import_summary_counts_created_tags() {
        let (store, path) = new_store("csv-summary.db");
        let csv = "tags,spent_at,amount_minor\r\n\"Pet Food, 0\",2026-11-01,10.00\r\nVet,2026-11-02,5.00\r\n";

        let summary = store.import_csv_summary(csv.as_bytes().to_vec()).unwrap();

        assert_eq!(summary.imported, 2);
        assert_eq!(summary.created_tags, 2);
        assert!(store.list_tags().unwrap().iter().any(|tag| tag.name == "Vet"));

        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn reports_compute_over_the_stored_data() {
        let (store, path) = new_store("reports.db");
        for month in ["2026-04", "2026-05", "2026-06", "2026-07", "2026-08", "2026-09", "2026-10", "2026-11"] {
            store.create_expense(expense(100_000, &format!("{month}-05"), &[0]), MANILA.into()).unwrap();
        }
        let report = store.analyze("".into(), "".into(), MANILA.into()).unwrap();
        assert_eq!(report.month_count, 8);
        assert!(report.has_enough_history);

        let overview = store
            .overview("2026-11-01".into(), "2026-11-30".into(), "2026-11-30".into(), GroupByInput::Category, MANILA.into())
            .unwrap();
        assert_eq!(overview.total, 1_000.0);

        let pace = store.month_pace("2026-11-30".into(), MANILA.into()).unwrap();
        assert_eq!(pace.month, "2026-11");

        let series = store.category_series("Daily Food".into(), "".into(), "".into(), MANILA.into()).unwrap();
        assert_eq!(series.txn_count, 8);

        let options = ExtendedOptionsInput {
            impulse_threshold: None,
            impulse_categories: vec![],
            projection_method: ProjectionMethodInput::Weighted,
        };
        let extended = store.extended_metrics("".into(), "".into(), options, MANILA.into()).unwrap();
        assert_eq!(extended.transaction_count, 8);
        assert_eq!(extended.projection.next_month.unwrap().month, "2026-12");
        assert_eq!(extended.year_end.unwrap().year, 2026);
        let clipped = ExtendedOptionsInput {
            impulse_threshold: Some(500.0),
            impulse_categories: vec!["Daily Food".into()],
            projection_method: ProjectionMethodInput::Linear,
        };
        let window = store.extended_metrics("2026-10-01".into(), "2026-11-30".into(), clipped, MANILA.into()).unwrap();
        assert_eq!(window.transaction_count, 2);
        assert_eq!(window.impulse.threshold, 500.0);
        assert_eq!(window.rolling.first_date.as_deref(), Some("2026-10-05"));

        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn tags_and_app_state_round_trip() {
        let (store, path) = new_store("tags.db");
        let created = store
            .create_tag(NewTagInput {
                id: None,
                name: "Coffee".into(),
                color: "#A2845E".into(),
                category: "Food".into(),
                is_transfer: false,
            })
            .unwrap();
        assert!(store.list_tags().unwrap().iter().any(|tag| tag.id == created.id));
        assert_eq!(store.most_used_tags(5).unwrap().len(), 0);
        store.create_expense(expense(1_000, "2026-11-01", &[created.id]), MANILA.into()).unwrap();
        let usage = store.tag_usage().unwrap();
        assert_eq!(usage.iter().find(|entry| entry.tag_id == created.id).map(|entry| entry.uses), Some(1));
        assert_eq!(store.rename_category("Food".into(), "Meals".into()).unwrap(), 6);
        assert!(store.list_tags().unwrap().iter().all(|tag| tag.category != "Food"));

        store.put_app_state("akon-money:income:v1".into(), "{}".into()).unwrap();
        assert_eq!(store.list_app_state().unwrap().len(), 1);

        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn spending_tier_bounds_match_the_drill_down_tiers() {
        use crate::records::DrillFilterInput;
        let tiers = crate::store_object::spending_tiers(2);
        let small = tiers.iter().find(|tier| tier.label == "Small").unwrap();
        let medium = tiers.iter().find(|tier| tier.label == "Medium").unwrap();
        assert_eq!((small.min_minor, small.max_minor), (Some(2_001), Some(10_000)));
        assert_eq!(medium.min_minor, small.max_minor.map(|max| max + 1));
        assert_eq!(tiers.last().unwrap().max_minor, None);

        let (store, path) = new_store("tiers.db");
        store.create_expense(expense(10_000, "2026-11-14", &[]), MANILA.into()).unwrap();
        store.create_expense(expense(10_001, "2026-11-14", &[]), MANILA.into()).unwrap();
        let drill = |label: &str| {
            store
                .drill_down(
                    DrillFilterInput::Tier { label: label.into() },
                    "2026-11-01".into(),
                    "2026-11-30".into(),
                    "2026-11-14".into(),
                    MANILA.into(),
                )
                .unwrap()
        };
        let amounts = |label: &str| drill(label).expenses.iter().map(|row| row.amount_minor).collect::<Vec<_>>();
        assert_eq!(amounts("Small"), vec![small.max_minor.unwrap()]);
        assert_eq!(amounts("Medium"), vec![medium.min_minor.unwrap()]);
        drop(store);
        remove_if_present(path);
    }

    #[test]
    fn foreign_expenses_and_arithmetic_cross_the_boundary() {
        use crate::records::{RateInputRecord, RateSourceInput};
        let (store, path) = new_store("currency.db");
        assert_eq!(store.main_currency().unwrap().code, "PHP");
        assert_eq!(crate::store_object::evaluate_amount("120+35*2".into(), "PHP".into()).unwrap(), 19_000);
        assert!(crate::store_object::currencies().iter().any(|currency| currency.code == "JPY" && currency.exponent == 0));

        let mut input = expense(2_000, "2026-11-14", &[0]);
        input.currency_code = Some("USD".into());
        input.rate = Some(RateInputRecord { rate: "63.813".into(), source: RateSourceInput::Ecb, date: "2026-11-13".into() });
        let created = store.create_expense(input, MANILA.into()).unwrap();
        assert_eq!((created.amount_display.as_str(), created.main_amount_minor), ("$20.00", 127_626));

        let report = store.analyze("".into(), "".into(), MANILA.into()).unwrap();
        assert_eq!(report.baseline.total_outflows, 1_276.26);
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn saved_rates_and_backup_counts_cross_the_boundary() {
        use crate::records::{RateInputRecord, RateSourceInput};
        let (store, path) = new_store("rates-list.db");
        for (rate, date) in [("58.1", "2025-04-14"), ("63.813", "2026-11-13")] {
            let input = RateInputRecord { rate: rate.into(), source: RateSourceInput::Ecb, date: date.into() };
            store.remember_rate("USD".into(), "PHP".into(), input).unwrap();
        }
        let rates = store.list_rates().unwrap();
        assert_eq!(rates.len(), 1);
        assert_eq!((rates[0].rate.as_str(), rates[0].rate_date.as_str()), ("63.813", "2026-11-13"));

        let snapshot = tmp("rates-list-copy.db");
        remove_if_present(&snapshot);
        store.create_expense(expense(500, "2026-11-01", &[0]), MANILA.into()).unwrap();
        store.snapshot_db(snapshot.to_string_lossy().into_owned()).unwrap();
        let summary = crate::store_object::inspect_backup(snapshot.to_string_lossy().into_owned()).unwrap();
        assert_eq!((summary.expense_count, summary.schema_version), (1, 7));
        assert!(summary.tag_count > 0);
        drop(store);
        remove_if_present(&path);
        remove_if_present(&snapshot);
    }

    #[test]
    fn spending_reports_and_drill_downs_cross_the_boundary() {
        let (store, path) = new_store("drill.db");
        store.create_expense(expense(10_000, "2026-11-02", &[0]), MANILA.into()).unwrap();
        store.create_expense(expense(5_000, "2026-11-03", &[72]), MANILA.into()).unwrap();
        store.create_expense(expense(2_000, "2026-11-09", &[0]), MANILA.into()).unwrap();

        let all = store.analyze("".into(), "".into(), MANILA.into()).unwrap();
        let spending = store.analyze_spending("".into(), "".into(), MANILA.into()).unwrap();
        assert_eq!(all.baseline.num_transactions, 3);
        assert_eq!(spending.baseline.num_transactions, 2);

        let monday = crate::records::DrillFilterInput::Weekday { day: 1 };
        let drill = store
            .drill_down(monday, "2026-11-01".into(), "2026-11-30".into(), "2026-11-30".into(), MANILA.into())
            .unwrap();
        assert_eq!((drill.total, drill.count), (120.0, 2));
        assert_eq!(drill.expenses.iter().map(|expense| expense.amount_minor).collect::<Vec<_>>(), vec![2_000, 10_000]);

        let page = store.list_expenses(ExpenseQueryInput { weekdays: vec![1], ..all_pages() }, MANILA.into()).unwrap();
        assert_eq!(page.total, 2);
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn lifestyle_inflation_steps_cross_the_boundary() {
        use crate::reports::{IncomeStepInput, InflationTierOut, LifestyleInflationOut};
        let (store, path) = new_store("inflation-steps.db");
        for (month, amount) in [("2026-01", 1_000_000), ("2026-02", 1_000_000), ("2026-03", 1_420_000), ("2026-04", 1_420_000)] {
            store.create_expense(expense(amount, &format!("{month}-05"), &[0]), MANILA.into()).unwrap();
        }
        let steps = || {
            vec![
                IncomeStepInput { from: "2025-01".into(), amount_minor: 4_000_000 },
                IncomeStepInput { from: "2026-03".into(), amount_minor: 5_000_000 },
            ]
        };
        let LifestyleInflationOut::Ready { report } =
            store.lifestyle_inflation_steps(steps(), "2026-05-02".into(), MANILA.into()).unwrap()
        else {
            panic!("expected a report");
        };
        assert_eq!((report.before_avg_minor, report.after_avg_minor), (1_000_000, 1_420_000));
        assert_eq!((report.extra_spending_per_month_minor, report.raise_per_month_minor), (420_000, 1_000_000));
        assert!(matches!(report.tier, InflationTierOut::Overshoot));
        assert_eq!(report.share_of_raise, Some(0.42));
        assert_eq!(report.months.len(), 4);
        assert_eq!(report.change_index, 2);

        let early = store.lifestyle_inflation_steps(steps(), "2026-04-02".into(), MANILA.into()).unwrap();
        assert!(matches!(early, LifestyleInflationOut::NotEnoughData { months_missing: 1, .. }));
        let none = store.lifestyle_inflation_steps(vec![], "2026-04-02".into(), MANILA.into()).unwrap();
        assert!(matches!(none, LifestyleInflationOut::NeedsIncome));
        let bad = vec![IncomeStepInput { from: "March".into(), amount_minor: 1 }];
        assert!(store.lifestyle_inflation_steps(bad, "2026-04-02".into(), MANILA.into()).is_err());
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn month_curves_cross_the_boundary_with_the_query_filters() {
        let (store, path) = new_store("month-curves.db");
        for month in ["2026-07", "2026-08", "2026-09", "2026-10"] {
            store.create_expense(expense(10_000, &format!("{month}-05"), &[0]), MANILA.into()).unwrap();
            store.create_expense(expense(70_000, &format!("{month}-06"), &[72]), MANILA.into()).unwrap();
        }
        store.create_expense(expense(4_000, "2026-11-02", &[0]), MANILA.into()).unwrap();
        store.create_expense(expense(99_000, "2026-11-03", &[0]), MANILA.into()).unwrap();
        let query = ExpenseQueryInput { from: Some("2026-10-01".into()), max_amount_minor: Some(50_000), ..all_pages() };
        let curves = store.month_curves(query, "2026-11-10".into(), MANILA.into()).unwrap();
        assert_eq!(curves.iter().map(|curve| curve.month.as_str()).collect::<Vec<_>>(), vec!["2026-10", "2026-11"]);
        let november = &curves[1];
        assert!(november.is_current);
        assert_eq!((november.elapsed_days, november.total_minor), (10, 4_000));
        let normal = november.normal.as_ref().expect("normal from months before the query range");
        assert_eq!(normal.months, 4);
        assert_eq!(normal.median.last().copied(), Some(10_000));
        assert_eq!(november.last_month.len(), 30);
        assert!(november.projected_total_minor.is_some());
        assert!(curves[0].normal.is_some());
        let empty = store
            .month_curves(ExpenseQueryInput { search: Some("nothing".into()), ..all_pages() }, "2026-11-10".into(), MANILA.into())
            .unwrap();
        assert!(empty.is_empty());
        assert!(store.month_curves(all_pages(), "November".into(), MANILA.into()).is_err());
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn csv_column_config_survives_the_round_trip() {
        let columns = Store::open(tmp("csv-cols.db").to_string_lossy().into_owned()).unwrap().default_csv_columns();
        assert!(columns.iter().any(|column| matches!(column.key, CsvColumnKeyInput::AmountDisplay)));
        remove_if_present(tmp("csv-cols.db"));
    }

    const BERLIN: &str = "Europe/Berlin";
    const WEDNESDAY: i32 = 3;
    const NEW_YORK: &str = "America/New_York";

    fn expense_at(amount: i64, spent_at: &str) -> NewExpenseInput {
        NewExpenseInput { spent_at: spent_at.into(), ..expense(amount, "2026-01-01", &[]) }
    }

    fn range(from: &str, to: &str) -> ExpenseQueryInput {
        ExpenseQueryInput { from: Some(from.into()), to: Some(to.into()), ..all_pages() }
    }

    #[test]
    fn reads_place_each_instant_by_the_offset_the_zone_has_at_that_instant() {
        let (store, path) = new_store("berlin-dst.db");
        store.create_expense(expense_at(1_000, "2026-03-31T22:30:00Z"), MANILA.into()).unwrap();
        store.create_expense(expense_at(2_000, "2026-03-15T12:00:00Z"), MANILA.into()).unwrap();

        let days = store.day_summaries(all_pages(), BERLIN.into()).unwrap();
        assert_eq!(days.iter().map(|day| day.date.as_str()).collect::<Vec<_>>(), vec!["2026-04-01", "2026-03-15"]);
        assert_eq!(store.list_expenses(range("2026-04-01", "2026-04-30"), BERLIN.into()).unwrap().total, 1);
        let april = store
            .overview("2026-04-01".into(), "2026-04-30".into(), "2026-04-15".into(), GroupByInput::Category, BERLIN.into())
            .unwrap();
        assert_eq!(april.count, 1);
        let curves = store.month_curves(all_pages(), "2026-04-15".into(), BERLIN.into()).unwrap();
        assert_eq!(
            curves.iter().map(|curve| (curve.month.as_str(), curve.total_minor)).collect::<Vec<_>>(),
            vec![("2026-03", 2_000), ("2026-04", 1_000)]
        );
        drop(store);
        remove_if_present(path);
    }

    #[test]
    fn reads_put_a_utc_row_on_the_date_of_the_zone_they_are_given() {
        let (store, path) = new_store("zone-id.db");
        store.create_expense(expense_at(1_000, "2026-11-01T17:30:00Z"), MANILA.into()).unwrap();

        assert_eq!(store.list_expenses(range("2026-11-02", "2026-11-02"), MANILA.into()).unwrap().total, 1);
        assert_eq!(store.list_expenses(range("2026-11-01", "2026-11-01"), NEW_YORK.into()).unwrap().total, 1);
        assert_eq!(store.day_summaries(all_pages(), MANILA.into()).unwrap()[0].date, "2026-11-02");
        assert_eq!(store.day_summaries(all_pages(), NEW_YORK.into()).unwrap()[0].date, "2026-11-01");
        assert_eq!(store.day_summaries(all_pages(), "+08:00".into()).unwrap()[0].date, "2026-11-02");
        assert_eq!(store.day_summaries(all_pages(), "Z".into()).unwrap()[0].date, "2026-11-01");
        drop(store);
        remove_if_present(path);
    }

    #[test]
    fn known_zones_are_exactly_the_ids_the_reads_accept() {
        let (store, path) = new_store("known-zone.db");
        for id in [MANILA, NEW_YORK, BERLIN, "UTC", "Z", "+08:00", "Mars/Olympus", "GMT+08:00", ""] {
            assert_eq!(super::is_known_zone(id.into()), store.day_summaries(all_pages(), id.into()).is_ok(), "{id}");
        }
        assert!(super::is_known_zone(MANILA.into()));
        assert!(!super::is_known_zone("Mars/Olympus".into()));
        drop(store);
        remove_if_present(path);
    }

    #[test]
    fn expense_records_carry_the_local_date_of_the_zone_they_were_read_in() {
        let (store, path) = new_store("spent-on.db");
        let created = store.create_expense(expense_at(1_000, "2026-11-01T17:30:00Z"), MANILA.into()).unwrap();
        assert_eq!((created.spent_at.as_str(), created.spent_on.as_str()), ("2026-11-01T17:30:00Z", "2026-11-02"));
        assert_eq!(store.get_expense(created.id, NEW_YORK.into()).unwrap().spent_on, "2026-11-01");
        assert_eq!(store.get_expense(created.id, MANILA.into()).unwrap().spent_on, "2026-11-02");

        let updated = store.update_expense(created.id, expense_at(1_000, "2026-03-31T22:30:00Z"), BERLIN.into()).unwrap();
        assert_eq!(updated.spent_on, "2026-04-01");
        assert_eq!(store.list_expenses(all_pages(), "Z".into()).unwrap().items[0].spent_on, "2026-03-31");
        assert_eq!(store.list_expenses(all_pages(), BERLIN.into()).unwrap().items[0].spent_on, "2026-04-01");
        let april = store
            .drill_down(
                DrillFilterInput::Month { month: "2026-04".into() },
                "2026-04-01".into(),
                "2026-04-30".into(),
                "2026-04-30".into(),
                BERLIN.into(),
            )
            .unwrap();
        assert_eq!(april.expenses.iter().map(|row| row.spent_on.as_str()).collect::<Vec<_>>(), vec!["2026-04-01"]);

        let deleted = store.delete_expenses(vec![created.id], BERLIN.into()).unwrap();
        assert_eq!(deleted[0].spent_on, "2026-04-01");
        let restored = store.restore_expenses(vec![expense_at(1_000, "2026-03-31T22:30:00Z")], BERLIN.into()).unwrap();
        assert_eq!(restored[0].spent_on, "2026-04-01");
        let bare = store.create_expense(expense_at(500, "2026-11-15"), NEW_YORK.into()).unwrap();
        assert_eq!(bare.spent_on, "2026-11-15");
        drop(store);
        remove_if_present(path);
    }

    #[test]
    fn an_unknown_zone_refuses_a_write_before_it_changes_anything() {
        let (store, path) = new_store("write-zone.db");
        let kept = store.create_expense(expense_at(1_000, "2026-11-01T17:30:00Z"), MANILA.into()).unwrap();

        let refused = store.create_expense(expense_at(2_000, "2026-11-02T09:00:00Z"), "Mars/Olympus".into());
        assert!(matches!(refused, Err(FfiError::Validation { .. })));
        assert!(store.update_expense(kept.id, expense_at(9, "2026-11-03"), "".into()).is_err());
        assert!(store.delete_expenses(vec![kept.id], "Mars/Olympus".into()).is_err());
        assert!(store.restore_expenses(vec![expense_at(3, "2026-11-04")], "Mars/Olympus".into()).is_err());

        let rows = store.list_expenses(all_pages(), MANILA.into()).unwrap();
        assert_eq!(rows.items.iter().map(|row| row.amount_minor).collect::<Vec<_>>(), vec![1_000]);
        drop(store);
        remove_if_present(path);
    }

    fn weighted() -> ExtendedOptionsInput {
        ExtendedOptionsInput {
            impulse_threshold: None,
            impulse_categories: vec![],
            projection_method: ProjectionMethodInput::Weighted,
        }
    }

    fn income_steps() -> Vec<crate::reports::IncomeStepInput> {
        vec![
            crate::reports::IncomeStepInput { from: "2025-01".into(), amount_minor: 4_000_000 },
            crate::reports::IncomeStepInput { from: "2026-04".into(), amount_minor: 5_000_000 },
        ]
    }

    fn month_keys(report: &crate::reports::AnalyticsReportOut) -> Vec<String> {
        report.monthly.iter().map(|bucket| bucket.key.clone()).collect()
    }

    #[test]
    fn every_zone_taking_report_puts_a_utc_row_in_the_month_of_the_zone_it_is_given() {
        use crate::records::{CurrencyRateInput, RateInputRecord, RateSourceInput};
        use crate::reports::LifestyleInflationOut;

        let (store, path) = new_store("every-report-zone.db");
        let late_march = NewExpenseInput { tag_ids: vec![0], ..expense_at(1_000, "2026-03-31T22:30:00Z") };
        store.create_expense(late_march, MANILA.into()).unwrap();
        let (berlin, utc) = (BERLIN, "Z");

        for (zone, month) in [(berlin.to_string(), "2026-04".to_string()), (utc.to_string(), "2026-03".to_string())] {
            let everything = store.analyze("".into(), "".into(), zone.clone()).unwrap();
            assert_eq!(month_keys(&everything), vec![month.clone()], "analyze {zone}");
            let spending = store.analyze_spending("".into(), "".into(), zone.clone()).unwrap();
            assert_eq!(month_keys(&spending), vec![month.clone()], "analyze_spending {zone}");
            let series = store.category_series("Daily Food".into(), "".into(), "".into(), zone.clone()).unwrap();
            assert_eq!(series.months, vec![month.clone()], "category_series {zone}");
        }
        let in_april = |zone: &str| {
            let (from, to) = ("2026-04-01", "2026-04-30");
            (
                month_keys(&store.analyze(from.into(), to.into(), zone.into()).unwrap()).len(),
                month_keys(&store.analyze_spending(from.into(), to.into(), zone.into()).unwrap()).len(),
                store.category_series("Daily Food".into(), from.into(), to.into(), zone.into()).unwrap().txn_count,
                store.extended_metrics(from.into(), to.into(), weighted(), zone.into()).unwrap().transaction_count,
            )
        };
        assert_eq!(in_april(berlin), (1, 1, 1, 1), "April range in Berlin");
        assert_eq!(in_april(utc), (0, 0, 0, 0), "April range in Z");

        let drill = |zone: &str| {
            let filter = DrillFilterInput::Month { month: "2026-04".into() };
            store.drill_down(filter, "2026-04-01".into(), "2026-04-30".into(), "2026-04-30".into(), zone.into()).unwrap().count
        };
        assert_eq!((drill(berlin), drill(utc)), (1, 0), "drill_down");

        let curve_months = |zone: &str| -> Vec<String> {
            let wednesdays = ExpenseQueryInput { weekdays: vec![WEDNESDAY], ..all_pages() };
            let curves = store.month_curves(wednesdays, "2026-04-15".into(), zone.into()).unwrap();
            curves.into_iter().filter(|curve| curve.total_minor > 0).map(|curve| curve.month).collect()
        };
        assert_eq!(curve_months(berlin), vec!["2026-04"], "month_curves weekday history");
        assert_eq!(curve_months(utc), Vec::<String>::new(), "month_curves weekday history");

        let pace = |zone: &str| store.month_pace("2026-04-15".into(), zone.into()).unwrap().spent;
        assert!(pace(berlin) > pace(utc), "month_pace");

        let first_date = |zone: &str| store.extended_metrics("".into(), "".into(), weighted(), zone.into()).unwrap().rolling.first_date;
        assert_eq!(first_date(berlin).as_deref(), Some("2026-04-01"), "extended_metrics");
        assert_eq!(first_date(utc).as_deref(), Some("2026-03-31"), "extended_metrics");

        let before_months = |zone: &str| match store.lifestyle_inflation_steps(income_steps(), "2026-05-02".into(), zone.into()).unwrap() {
            LifestyleInflationOut::NotEnoughData { before_months, .. } => before_months,
            _ => panic!("lifestyle_inflation_steps {zone}: expected NotEnoughData"),
        };
        assert_eq!((before_months(berlin), before_months(utc)), (0, 1), "lifestyle_inflation_steps");

        let need_dates = |zone: &str| -> Vec<String> {
            store.rebase_rate_needs("EUR".into(), zone.into()).unwrap().into_iter().map(|need| need.rate_date).collect()
        };
        assert_eq!(need_dates(berlin), vec!["2026-04-01"], "rebase_rate_needs");
        assert_eq!(need_dates(utc), vec!["2026-03-31"], "rebase_rate_needs");

        let april_rate = || {
            vec![CurrencyRateInput {
                from_code: "PHP".into(),
                rate: RateInputRecord { rate: "0.016".into(), source: RateSourceInput::Ecb, date: "2026-04-01".into() },
            }]
        };
        assert!(store.rebase_main_currency("EUR".into(), april_rate(), utc.into()).is_err(), "rebase_main_currency Z");
        assert_eq!(store.rebase_main_currency("EUR".into(), april_rate(), berlin.into()).unwrap(), 1, "rebase_main_currency Berlin");
        drop(store);
        remove_if_present(path);
    }

    #[test]
    fn a_date_only_csv_export_writes_the_date_of_the_zone_it_is_given() {
        let (store, path) = new_store("csv-zone.db");
        store.create_expense(expense_at(1_000, "2026-03-31T22:30:00Z"), MANILA.into()).unwrap();
        let date_only = || {
            vec![CsvColumnConfigOut {
                key: CsvColumnKeyInput::SpentAt,
                header: "spent_at".into(),
                tags_as_ids: false,
                amount_minor_divided: false,
                spent_at_date_only: true,
            }]
        };
        let exported = |zone: &str| -> Vec<String> {
            let bytes = store.export_csv(date_only(), zone.into()).unwrap();
            String::from_utf8(bytes).unwrap().lines().skip(1).map(str::to_string).collect()
        };

        assert_eq!(exported(BERLIN), vec!["2026/04/01"]);
        assert_eq!(exported("Z"), vec!["2026/03/31"]);
        drop(store);
        remove_if_present(path);
    }
}

