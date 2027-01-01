use std::sync::{Mutex, MutexGuard};

use std::collections::HashMap;

use analytics::money::report_exponent;
use analytics::normalize::{filter_by_date_range, settle, spending_only, InMainCurrency, LocalZone, Settled};
use analytics::overview::Period;
use chrono::{DateTime, NaiveDate, Utc};
use rusqlite::Connection;

use crate::error::FfiError;
use crate::extended::{ExtendedOptionsInput, ExtendedReportOut, Units};
use crate::impulse::{ImpulseOptionsInput, ImpulseOut};
use crate::momentum::{MomentumOptionsInput, MomentumOut};
use crate::records::{
    AppStateEntryOut, BackupSummaryOut, CsvColumnConfigOut, CsvExportFilterInput, CsvExportSummaryOut, CsvImportOut,
    CsvSeparatorInput, CurrencyOut, CurrencyRateInput, DateRangeInput, DaySummaryOut, DbStatsOut, DrillFilterInput,
    DrillPartInput, ExpensePageOut, ExpenseQueryInput, ExpenseRecordOut, GroupByInput, NewExpenseInput, NewTagInput,
    RateInputRecord, RateNeedOut, RestoreOutcomeOut, StoredRateOut, TagOut, TagUsageOut, UndatedExpenseOut,
};
use crate::reports::{
    AnalyticsReportOut, CategorySeriesOut, DrillDownOut, IncomeStepInput, LifestyleInflationOut, MonthCurveOut,
    MonthPaceOut, OverviewOut, SpendingTierOut, TagComparisonOut,
};
use crate::scenarios::{SavedWhatIfRecord, WhatIfReportOut};
use store::error::ErrorCode;

#[derive(uniffi::Object)]
pub struct Store {
    conn: Mutex<Connection>,
    path: Mutex<String>,
    /// The tag-suggestion index, kept between calls (always locked after `conn`).
    suggestions: Mutex<store::read::tag_suggestions::Cache>,
    /// The "Usually next" index, kept between calls (always locked after `conn`).
    next: Mutex<store::read::usually_next::Cache>,
}

fn zone_of(zone_id: &str) -> Result<LocalZone, FfiError> {
    LocalZone::parse(zone_id).ok_or_else(|| FfiError::invalid(ErrorCode::ZoneUnknown { zone_id: zone_id.to_string() }))
}

fn counted_minor(stored: i64) -> u64 {
    u64::try_from(stored).unwrap_or_default()
}

fn in_main_currency(records: Vec<store::models::ExpenseRecord>) -> Vec<InMainCurrency> {
    records
        .into_iter()
        .map(|record| InMainCurrency {
            main_currency_code: Some(record.main_currency_code.clone()),
            expense: analytics::input::Expense {
                id: record.id,
                amount_minor: counted_minor(record.amount_minor),
                currency_exponent: record.currency_exponent,
                spent_at: record.spent_at,
                main_amount_minor: Some(counted_minor(record.main_amount_minor)),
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
            },
        })
        .collect()
}

/// The main currency setting's code.
fn main_code(conn: &Connection) -> Result<&'static str, FfiError> {
    Ok(store::write::currency::main_currency(conn)?.code)
}

/// The settled records every report counts: an expense in another main currency than the
/// setting's ("pending rebase", §7.5) is left out, so two main currencies are never added.
fn settled(conn: &Connection, records: Vec<store::models::ExpenseRecord>) -> Result<Settled, FfiError> {
    let main = store::write::currency::main_currency(conn)?;
    Ok(settle(&in_main_currency(records), main.code))
}

fn analytics_records(
    conn: &Connection,
    records: Vec<store::models::ExpenseRecord>,
) -> Result<Vec<analytics::input::Expense>, FfiError> {
    Ok(settled(conn, records)?.counted)
}

fn analytics_tags(tags: Vec<store::models::Tag>) -> Vec<analytics::input::TagRef> {
    tags.into_iter()
        .map(|tag| analytics::input::TagRef {
            id: tag.id,
            name: tag.name,
            color: tag.color,
            category: tag.category,
            is_transfer: tag.is_transfer,
        })
        .collect()
}

#[allow(clippy::disallowed_methods)]
pub(crate) fn now() -> DateTime<Utc> {
    Utc::now()
}

pub(crate) fn date_of(text: &str) -> Result<NaiveDate, FfiError> {
    analytics::calendar::parse_date(text)
        .ok_or_else(|| FfiError::invalid(ErrorCode::ReportDateInvalid { value: text.to_string() }))
}

fn csv_filter_of(input: CsvExportFilterInput) -> Result<store::models::CsvExportFilter, FfiError> {
    Ok(store::models::CsvExportFilter {
        from: input.from.as_deref().map(date_of).transpose()?,
        to: input.to.as_deref().map(date_of).transpose()?,
        include_tag_ids: input.include_tag_ids,
        exclude_tag_ids: input.exclude_tag_ids,
        currency_code: input.currency_code,
    })
}

#[cfg(test)]
impl Store {
    /// A store whose brand-new database starts with the legacy seed, for the tests written against it.
    pub(crate) fn open_with_legacy_seed(path: String) -> Result<Self, FfiError> {
        let conn = store::db::open_with(&path, now(), store::db::StarterTags::LegacySeed)?;
        Ok(Self {
            conn: Mutex::new(conn),
            path: Mutex::new(path),
            suggestions: Mutex::default(),
            next: Mutex::default(),
        })
    }
}

#[uniffi::export]
impl Store {
    #[uniffi::constructor]
    pub fn open(path: String) -> Result<Self, FfiError> {
        let conn = store::db::open(&path, now())?;
        Ok(Self {
            conn: Mutex::new(conn),
            path: Mutex::new(path),
            suggestions: Mutex::default(),
            next: Mutex::default(),
        })
    }

    /// How many expenses are "pending rebase" (§7.5): positive, in another main currency than the
    /// setting's, and left out of every report until this device rebases them.
    pub fn pending_rebase_count(&self) -> Result<u64, FfiError> {
        let conn = self.conn()?;
        let records = store::read::expenses::all(&conn)?;
        Ok(u64::try_from(settled(&conn, records)?.pending_rebase).unwrap_or(u64::MAX))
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
        Ok(ExpenseRecordOut::in_zone(
            store::write::expenses::create(&mut conn, &input.into(), now())?,
            &zone,
            main_code(&conn)?,
        ))
    }

    pub fn update_expense(
        &self,
        id: i64,
        input: NewExpenseInput,
        zone_id: String,
    ) -> Result<ExpenseRecordOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let mut conn = self.conn()?;
        Ok(ExpenseRecordOut::in_zone(
            store::write::expenses::update(&mut conn, id, &input.into(), now())?,
            &zone,
            main_code(&conn)?,
        ))
    }

    /// Sets only the `spent_at` of expense `id`, as a create would normalize it.
    pub fn set_spent_at(&self, id: i64, spent_at: String, zone_id: String) -> Result<ExpenseRecordOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let mut conn = self.conn()?;
        Ok(ExpenseRecordOut::in_zone(
            store::write::expenses::set_spent_at(&mut conn, id, &spent_at, now())?,
            &zone,
            main_code(&conn)?,
        ))
    }

    /// The expenses every dated read leaves out because their `spent_at` has no usable date.
    pub fn expenses_needing_date(&self, zone_id: String) -> Result<Vec<UndatedExpenseOut>, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        Ok(store::read::expenses::needing_date(&conn, &zone)?.into_iter().map(UndatedExpenseOut::from).collect())
    }

    pub fn delete_expense(&self, id: i64) -> Result<(), FfiError> {
        let mut conn = self.conn()?;
        Ok(store::write::expenses::delete(&mut conn, id, now())?)
    }

    pub fn delete_expenses(&self, ids: Vec<i64>, zone_id: String) -> Result<Vec<ExpenseRecordOut>, FfiError> {
        let zone = zone_of(&zone_id)?;
        let mut conn = self.conn()?;
        let main = main_code(&conn)?;
        Ok(store::write::expenses::delete_many(&mut conn, &ids, now())?
            .into_iter()
            .map(|record| ExpenseRecordOut::in_zone(record, &zone, main))
            .collect())
    }

    pub fn restore_expenses(
        &self,
        inputs: Vec<NewExpenseInput>,
        zone_id: String,
    ) -> Result<Vec<ExpenseRecordOut>, FfiError> {
        let zone = zone_of(&zone_id)?;
        let mut conn = self.conn()?;
        let main = main_code(&conn)?;
        let rows: Vec<store::models::NewExpense> = inputs.into_iter().map(Into::into).collect();
        Ok(store::write::expenses::restore_many(&mut conn, &rows, now())?
            .into_iter()
            .map(|record| ExpenseRecordOut::in_zone(record, &zone, main))
            .collect())
    }

    pub fn get_expense(&self, id: i64, zone_id: String) -> Result<ExpenseRecordOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        Ok(ExpenseRecordOut::in_zone(store::read::expenses::get(&conn, id)?, &zone, main_code(&conn)?))
    }

    pub fn list_expenses(&self, query: ExpenseQueryInput, zone_id: String) -> Result<ExpensePageOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        Ok(ExpensePageOut::in_zone(store::read::expenses::list(&conn, &query.into(), &zone)?, &zone, main_code(&conn)?))
    }

    pub fn day_summaries(&self, query: ExpenseQueryInput, zone_id: String) -> Result<Vec<DaySummaryOut>, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        let main = main_code(&conn)?;
        let counts = |amount_minor: i64, code: &str| {
            !analytics::normalize::is_pending_rebase(u64::try_from(amount_minor).unwrap_or_default(), Some(code), main)
        };
        Ok(store::read::expenses::day_summaries_counting(&conn, &query.into(), &zone, &counts)?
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

    /// The currencies of the latest expenses other than the main one, newest first, at most
    /// `limit` (the scan review's "Recent" currencies).
    pub fn recent_currencies(&self, limit: u32) -> Result<Vec<String>, FfiError> {
        let conn = self.conn()?;
        let main = store::write::currency::main_currency(&conn)?.code;
        let limit = usize::try_from(limit).unwrap_or(usize::MAX);
        Ok(store::read::currency::recent_currencies(&conn, main, limit)?)
    }

    /// The dollar the user saves most: a scan reads a bare "$" as it (decision 53).
    pub fn most_used_dollar(&self) -> Result<String, FfiError> {
        let conn = self.conn()?;
        Ok(store::read::currency::most_used_dollar(&conn)?)
    }

    pub fn remember_rate(&self, from_code: String, to_code: String, rate: RateInputRecord) -> Result<(), FfiError> {
        let conn = self.conn()?;
        Ok(store::write::currency::remember_rate(&conn, &from_code, &to_code, &rate.into(), now())?)
    }

    pub fn stored_rate(
        &self,
        from_code: String,
        to_code: String,
        rate_date: String,
    ) -> Result<Option<StoredRateOut>, FfiError> {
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
        Ok(store::write::tags::delete(&mut conn, id, now())?)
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

    pub fn restore_db(&self, candidate_path: String) -> Result<RestoreOutcomeOut, FfiError> {
        let mut conn = self.conn()?;
        let restored = store::write::backup::restore_from_file(&mut conn, &candidate_path, now())?;
        self.suggestions().clear();
        self.next().clear();
        Ok(restored.into())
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

    pub fn default_csv_headers(&self, columns: Vec<CsvColumnConfigOut>) -> Vec<String> {
        let config: Vec<store::models::CsvColumnConfig> =
            columns.into_iter().map(store::models::CsvColumnConfig::from).collect();
        store::read::csv_export::default_headers(&config)
    }

    pub fn export_csv_filtered(
        &self,
        columns: Vec<CsvColumnConfigOut>,
        filter: CsvExportFilterInput,
        separator: CsvSeparatorInput,
        zone_id: String,
    ) -> Result<Vec<u8>, FfiError> {
        let zone = zone_of(&zone_id)?;
        let filter = csv_filter_of(filter)?;
        let conn = self.conn()?;
        let config: Vec<store::models::CsvColumnConfig> =
            columns.into_iter().map(store::models::CsvColumnConfig::from).collect();
        Ok(store::read::csv_export::filtered_csv_bytes(&conn, &config, &filter, separator.into(), &zone)?)
    }

    pub fn csv_export_summary(
        &self,
        columns: Vec<CsvColumnConfigOut>,
        filter: CsvExportFilterInput,
        separator: CsvSeparatorInput,
        zone_id: String,
    ) -> Result<CsvExportSummaryOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let filter = csv_filter_of(filter)?;
        let conn = self.conn()?;
        let config: Vec<store::models::CsvColumnConfig> =
            columns.into_iter().map(store::models::CsvColumnConfig::from).collect();
        Ok(store::read::csv_export::summary(&conn, &config, &filter, separator.into(), &zone)?.into())
    }

    pub fn import_csv(&self, bytes: Vec<u8>) -> Result<i64, FfiError> {
        Ok(self.import_csv_summary(bytes)?.imported)
    }

    pub fn import_csv_summary(&self, bytes: Vec<u8>) -> Result<CsvImportOut, FfiError> {
        let text = String::from_utf8(bytes).map_err(|_| FfiError::invalid(ErrorCode::CsvNotUtf8))?;
        let rows = store::write::csv_import::expenses_from_csv(&text)?;
        let mut conn = self.conn()?;
        Ok(store::write::csv_import::import_rows_summary(&mut conn, rows, now())?.into())
    }

    pub fn analyze(&self, from: String, to: String, zone_id: String) -> Result<AnalyticsReportOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        let records = analytics_records(&conn, store::read::expenses::dated(&conn, &zone)?)?;
        let clipped = filter_by_date_range(&records, &from, &to, &zone);
        Ok(AnalyticsReportOut::new(analytics::report::analyze(&clipped, &zone)))
    }

    pub fn analyze_spending(&self, from: String, to: String, zone_id: String) -> Result<AnalyticsReportOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        let records = spending_only(&analytics_records(&conn, store::read::expenses::dated(&conn, &zone)?)?);
        let clipped = filter_by_date_range(&records, &from, &to, &zone);
        Ok(AnalyticsReportOut::new(analytics::report::analyze(&clipped, &zone)))
    }

    pub fn drill_down(
        &self,
        filter: DrillFilterInput,
        from_date: String,
        to_date: String,
        today: String,
        zone_id: String,
    ) -> Result<DrillDownOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        let main = main_code(&conn)?;
        let rows = store::read::expenses::dated(&conn, &zone)?;
        let records = analytics_records(&conn, rows.clone())?;
        let period = Period { from: date_of(&from_date)?, to: date_of(&to_date)? };
        let drill = analytics::drill_down::drill_down(&records, &filter.into(), period, date_of(&today)?, &zone);
        let mut by_id: HashMap<i64, store::models::ExpenseRecord> = rows.into_iter().map(|row| (row.id, row)).collect();
        let expenses = drill
            .expense_ids
            .iter()
            .filter_map(|id| by_id.remove(id))
            .map(|record| ExpenseRecordOut::in_zone(record, &zone, main))
            .collect();
        Ok(DrillDownOut::new(drill, expenses))
    }

    pub fn overview_ranges(
        &self,
        ranges: Vec<DateRangeInput>,
        today: String,
        group_by: GroupByInput,
        zone_id: String,
    ) -> Result<OverviewOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        let records = analytics_records(&conn, store::read::expenses::dated(&conn, &zone)?)?;
        let today = date_of(&today)?;
        let group_by: analytics::overview::GroupBy = group_by.into();
        let parts = ranges
            .iter()
            .map(|range| {
                let period = Period { from: date_of(&range.from)?, to: date_of(&range.to)? };
                Ok(analytics::overview::overview_grouped(&records, period, today, group_by, &zone))
            })
            .collect::<Result<Vec<_>, FfiError>>()?;
        let merged = analytics::merge::merge_overviews(parts).ok_or_else(no_ranges)?;
        Ok(OverviewOut::new(merged))
    }

    pub fn analyze_spending_ranges(
        &self,
        ranges: Vec<DateRangeInput>,
        zone_id: String,
    ) -> Result<AnalyticsReportOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        let records = spending_only(&analytics_records(&conn, store::read::expenses::dated(&conn, &zone)?)?);
        let parts = ranges
            .iter()
            .map(|range| {
                analytics::report::analyze(&filter_by_date_range(&records, &range.from, &range.to, &zone), &zone)
            })
            .collect();
        let merged = analytics::merge::merge_reports(parts).ok_or_else(no_ranges)?;
        Ok(AnalyticsReportOut::new(merged))
    }

    pub fn drill_down_parts(
        &self,
        parts: Vec<DrillPartInput>,
        today: String,
        zone_id: String,
    ) -> Result<DrillDownOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        let main = main_code(&conn)?;
        let rows = store::read::expenses::dated(&conn, &zone)?;
        let records = analytics_records(&conn, rows.clone())?;
        let today = date_of(&today)?;
        let drills = parts
            .into_iter()
            .map(|part| {
                let period = Period { from: date_of(&part.from)?, to: date_of(&part.to)? };
                Ok(analytics::drill_down::drill_down(&records, &part.filter.into(), period, today, &zone))
            })
            .collect::<Result<Vec<_>, FfiError>>()?;
        let months = drills.last().map(|drill| drill.months.clone()).unwrap_or_default();
        let merged = analytics::merge::merge_drills(drills, months).ok_or_else(no_ranges)?;
        let mut by_id: HashMap<i64, store::models::ExpenseRecord> = rows.into_iter().map(|row| (row.id, row)).collect();
        let mut expenses: Vec<ExpenseRecordOut> = merged
            .expense_ids
            .iter()
            .filter_map(|id| by_id.remove(id))
            .map(|record| ExpenseRecordOut::in_zone(record, &zone, main))
            .collect();
        expenses.sort_by(|left, right| right.spent_at.cmp(&left.spent_at));
        Ok(DrillDownOut::new(merged, expenses))
    }

    pub fn overview(
        &self,
        from_date: String,
        to_date: String,
        today: String,
        group_by: GroupByInput,
        zone_id: String,
    ) -> Result<OverviewOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        let records = analytics_records(&conn, store::read::expenses::dated(&conn, &zone)?)?;
        let period = Period { from: date_of(&from_date)?, to: date_of(&to_date)? };
        let overview =
            analytics::overview::overview_grouped(&records, period, date_of(&today)?, group_by.into(), &zone);
        Ok(OverviewOut::new(overview))
    }

    pub fn month_pace(&self, today: String, zone_id: String) -> Result<MonthPaceOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        let records = analytics_records(&conn, store::read::expenses::dated(&conn, &zone)?)?;
        let pace = analytics::overview::month_pace(&records, date_of(&today)?, &zone);
        Ok(MonthPaceOut::new(pace))
    }

    pub fn category_series(
        &self,
        name: String,
        from: String,
        to: String,
        zone_id: String,
    ) -> Result<CategorySeriesOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        let records = analytics_records(&conn, store::read::expenses::dated(&conn, &zone)?)?;
        let clipped = filter_by_date_range(&records, &from, &to, &zone);
        Ok(CategorySeriesOut::new(analytics::drill::category_series(&clipped, &name, &zone)))
    }

    pub fn compare_tags(
        &self,
        tag_ids: Vec<i64>,
        from: String,
        to: String,
        zone_id: String,
    ) -> Result<TagComparisonOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        let by_id: HashMap<i64, store::models::Tag> =
            store::read::tags::list(&conn)?.into_iter().map(|tag| (tag.id, tag)).collect();
        let tags: Vec<analytics::drill::CompareTag> = tag_ids
            .iter()
            .filter_map(|id| by_id.get(id))
            .map(|tag| analytics::drill::CompareTag { id: tag.id, name: tag.name.clone(), color: tag.color.clone() })
            .collect();
        let records = analytics_records(&conn, store::read::expenses::dated(&conn, &zone)?)?;
        let mut clipped = filter_by_date_range(&records, &from, &to, &zone);
        clipped.sort_by_key(|record| zone.local_date_key(&record.spent_at));
        Ok(TagComparisonOut::new(analytics::drill::compare_tags(&clipped, &tags, &zone)))
    }

    pub fn extended_metrics(
        &self,
        from: String,
        to: String,
        options: ExtendedOptionsInput,
        zone_id: String,
    ) -> Result<ExtendedReportOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        let records = analytics_records(&conn, store::read::expenses::dated(&conn, &zone)?)?;
        let units = Units(report_exponent(&records));
        let options = options.into_options(from, to, units);
        Ok(ExtendedReportOut::new(analytics::extended::extended_metrics(&records, &options, &zone), units))
    }

    /// Momentum for `from..=to` (empty = open); "today" is the current date in `zone_id`.
    pub fn momentum(
        &self,
        from: String,
        to: String,
        options: MomentumOptionsInput,
        zone_id: String,
    ) -> Result<MomentumOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let now = now();
        let today = zone.local_date(&now.to_rfc3339()).unwrap_or_else(|| now.date_naive());
        self.momentum_on(from, to, options, &zone, today)
    }

    /// Impulse for `from..=to` (empty = open); Auto and the trend also read outside the period.
    pub fn impulse(
        &self,
        from: String,
        to: String,
        options: ImpulseOptionsInput,
        zone_id: String,
    ) -> Result<ImpulseOut, FfiError> {
        let options = options.into_options(from, to)?;
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        let tags = analytics_tags(store::read::tags::list(&conn)?);
        let records = analytics_records(&conn, store::read::expenses::dated(&conn, &zone)?)?;
        Ok(analytics::impulse::report(&records, &tags, &options, &zone).into())
    }

    /// Scenarios' baseline and presets; "today" is the current date in `zone_id`, so the current,
    /// partial month is left out of the baseline.
    pub fn what_ifs(&self, zone_id: String) -> Result<WhatIfReportOut, FfiError> {
        let zone = zone_of(&zone_id)?;
        let now = now();
        let today = zone.local_date(&now.to_rfc3339()).unwrap_or_else(|| now.date_naive());
        self.what_ifs_on(&zone, today)
    }

    /// The saved what-ifs; `SavedScenariosUnreadable` when the stored value is not exactly the
    /// old app's format.
    pub fn saved_what_ifs(&self) -> Result<Vec<SavedWhatIfRecord>, FfiError> {
        let conn = self.conn()?;
        Ok(store::read::saved_scenarios::list(&conn)?.into_iter().map(Into::into).collect())
    }

    /// Replaces the saved what-ifs in the old app's exact format; an unreadable stored value is
    /// never overwritten.
    pub fn replace_saved_what_ifs(&self, scenarios: Vec<SavedWhatIfRecord>) -> Result<(), FfiError> {
        let scenarios: Vec<store::models::SavedScenario> = scenarios.into_iter().map(Into::into).collect();
        let mut conn = self.conn()?;
        Ok(store::write::saved_scenarios::replace(&mut conn, &scenarios, now())?)
    }

    pub fn lifestyle_inflation_steps(
        &self,
        steps: Vec<IncomeStepInput>,
        as_of: String,
        zone_id: String,
    ) -> Result<LifestyleInflationOut, FfiError> {
        let steps = steps.into_iter().map(IncomeStepInput::into_step).collect::<Result<Vec<_>, _>>()?;
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        let records = analytics_records(&conn, store::read::expenses::dated(&conn, &zone)?)?;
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
        let records: Vec<analytics::input::Expense> =
            analytics_records(&conn, store::read::expenses::dated(&conn, &zone)?)?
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
        let month_key =
            |date: NaiveDate| analytics::calendar::month_of(&analytics::calendar::format_date(date)).to_string();
        Ok(analytics::month_curves::month_curves(&records, &month_key(first), &month_key(last), as_of, &zone)
            .into_iter()
            .map(MonthCurveOut::from)
            .collect())
    }
}

impl Store {
    pub(crate) fn momentum_on(
        &self,
        from: String,
        to: String,
        options: MomentumOptionsInput,
        zone: &LocalZone,
        today: NaiveDate,
    ) -> Result<MomentumOut, FfiError> {
        let options = options.into_options(from, to)?;
        let conn = self.conn()?;
        let records = analytics_records(&conn, store::read::expenses::dated(&conn, zone)?)?;
        Ok(analytics::momentum::report(&records, &options, today, zone).into())
    }

    pub(crate) fn what_ifs_on(&self, zone: &LocalZone, today: NaiveDate) -> Result<WhatIfReportOut, FfiError> {
        let conn = self.conn()?;
        let tags = analytics_tags(store::read::tags::list(&conn)?);
        let records = analytics_records(&conn, store::read::expenses::dated(&conn, zone)?)?;
        Ok(analytics::scenarios::report(&records, &tags, today, zone).into())
    }

    /// The suggestion cache; a poisoned lock only loses the kept index.
    fn suggestions(&self) -> MutexGuard<'_, store::read::tag_suggestions::Cache> {
        self.suggestions.lock().unwrap_or_else(std::sync::PoisonError::into_inner)
    }

    /// The "Usually next" cache; a poisoned lock only loses the kept index.
    pub(crate) fn next(&self) -> MutexGuard<'_, store::read::usually_next::Cache> {
        self.next.lock().unwrap_or_else(std::sync::PoisonError::into_inner)
    }

    /// Tag suggestions from the kept index (`receipts::suggest_tags`).
    pub(crate) fn suggest_with(
        &self,
        queries: &[store::models::SuggestQuery],
        store_name: Option<&str>,
        zone: &zone::DeviceZone,
        mode: store::models::PayeeTagMode,
    ) -> Result<Vec<Vec<store::models::SuggestedTag>>, FfiError> {
        let conn = self.conn()?;
        Ok(self.suggestions().suggest(&conn, queries, store_name, zone, mode)?)
    }

    pub(crate) fn conn(&self) -> Result<MutexGuard<'_, Connection>, FfiError> {
        self.conn.lock().map_err(|_| FfiError::storage(ErrorCode::ConnectionUnavailable))
    }

    fn path(&self) -> Result<String, FfiError> {
        self.path.lock().map(|path| path.clone()).map_err(|_| FfiError::storage(ErrorCode::ConnectionUnavailable))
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

/// A major-unit number the old app saved in `app_state` (a recorded projection), in minor units
/// at `exponent`, rounded once by the report money rule.
#[uniffi::export]
fn legacy_major_to_minor(major: f64, exponent: u32) -> i64 {
    analytics::money::major_to_minor(major, exponent)
}

/// A minor amount as the major-unit number the old app saved in `app_state`, so a value written
/// now reads back unchanged in both apps.
#[uniffi::export]
fn minor_to_legacy_major(minor: i64, exponent: u32) -> f64 {
    analytics::money::minor_to_major(minor, exponent)
}

#[uniffi::export]
fn evaluate_amount(expression: String, currency_code: String) -> Result<i64, FfiError> {
    let currency = known_currency(&currency_code)?;
    let minor = store::expression::evaluate_amount(&expression, currency.exponent)?;
    i64::try_from(minor).map_err(|_| FfiError::invalid(ErrorCode::AmountTooLarge))
}

/// A what-if's monthly limit in minor units of `currency_code`: like `evaluate_amount`, but 0 is
/// allowed.
#[uniffi::export]
fn evaluate_limit(expression: String, currency_code: String) -> Result<i64, FfiError> {
    let currency = known_currency(&currency_code)?;
    let minor = store::expression::evaluate_limit(&expression, currency.exponent)?;
    i64::try_from(minor).map_err(|_| FfiError::invalid(ErrorCode::AmountTooLarge))
}

fn no_ranges() -> FfiError {
    FfiError::invalid(ErrorCode::RangesRequired)
}

fn known_currency(code: &str) -> Result<&'static store::currency::Currency, FfiError> {
    store::currency::lookup(code)
        .ok_or_else(|| FfiError::invalid(ErrorCode::UnknownCurrency { code: code.to_string() }))
}

/// Converts `amount_minor` of `from_code` at `rate` into minor units of `to_code`, with the same
/// rule a saved expense uses for its main amount.
#[uniffi::export]
fn convert_amount(amount_minor: i64, from_code: String, rate: String, to_code: String) -> Result<i64, FfiError> {
    let from = known_currency(&from_code)?;
    let to = known_currency(&to_code)?;
    let amount = u64::try_from(amount_minor)
        .ok()
        .filter(|amount| *amount > 0)
        .ok_or_else(|| FfiError::invalid(ErrorCode::AmountNotPositive))?;
    let converted = store::expression::convert(amount, from.exponent, &rate, to.exponent)?;
    i64::try_from(converted).map_err(|_| FfiError::invalid(ErrorCode::AmountTooLarge))
}

#[cfg(test)]
mod tests {
    use std::io::ErrorKind;
    use std::path::{Path, PathBuf};
    use std::sync::atomic::{AtomicUsize, Ordering};

    use crate::error::FfiError;
    use crate::extended::{ExtendedOptionsInput, ProjectionMethodInput};
    use crate::impulse::{ImpulseDayPartOut, ImpulseOptionsInput, ImpulseTrendOut};
    use crate::momentum::{MomentumOptionsInput, MomentumVerdictOut};
    use crate::records::{
        CsvColumnConfigOut, CsvColumnKeyInput, CsvExportFilterInput, CsvSeparatorInput, DrillFilterInput,
        ExpenseQueryInput, GroupByInput, NewExpenseInput, NewTagInput, SortInput,
    };
    use crate::reports::IncomeStepInput;
    use crate::store_object::Store;
    use store::error::ErrorCode;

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
        (Store::open_with_legacy_seed(path.to_string_lossy().into_owned()).unwrap(), path)
    }

    #[test]
    fn a_brand_new_database_opens_with_the_generic_default_tags_and_their_category_order() {
        let path = tmp("starter.db");
        let store = Store::open(path.to_string_lossy().into_owned()).unwrap();

        let tags = store.list_tags().unwrap();
        let expected: Vec<(i64, &str, &str, &str, bool)> = store::starter::DEFAULT_TAGS
            .iter()
            .map(|tag| (tag.id, tag.name, tag.category, tag.color, tag.is_transfer))
            .collect();
        let mut actual: Vec<(i64, &str, &str, &str, bool)> = tags
            .iter()
            .map(|tag| (tag.id, tag.name.as_str(), tag.category.as_str(), tag.color.as_str(), tag.is_transfer))
            .collect();
        actual.sort_unstable_by_key(|tag| tag.0);
        assert_eq!(actual, expected);
        let state = store.list_app_state().unwrap();
        assert_eq!(state.len(), 1);
        assert_eq!(state[0].key, store::starter::CATEGORIES_KEY);
        assert_eq!(state[0].value, store::starter::default_categories_value().unwrap());

        drop(store);
        for suffix in ["", "-wal", "-shm"] {
            remove_if_present(format!("{}{suffix}", path.display()));
        }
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
            assert!(
                matches!(store.day_summaries(all_pages(), unknown.into()), Err(FfiError::Validation { .. })),
                "{unknown}"
            );
            assert!(
                matches!(store.month_pace("2026-11-14".into(), unknown.into()), Err(FfiError::Validation { .. })),
                "{unknown}"
            );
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
            .list_expenses(
                ExpenseQueryInput {
                    min_amount_minor: Some(2_000),
                    max_amount_minor: Some(3_000),
                    sort: SortInput::LowestAmount,
                    ..all_pages()
                },
                MANILA.into(),
            )
            .unwrap();
        assert_eq!(page.total, 2);
        assert_eq!(page.items.iter().map(|expense| expense.main_amount_minor).collect::<Vec<_>>(), vec![2_000, 3_000]);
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
            .restore_expenses(
                vec![expense(1_000, "2026-11-01", &[0]), expense(2_000, "2026-11-02", &[])],
                MANILA.into(),
            )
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
        assert!(
            matches!(result, Err(crate::error::FfiError::Validation { ref detail, .. }) if detail == "amount must be positive")
        );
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
    fn momentum_settings_and_their_tag_ids_survive_a_rename_and_a_backup_restore() {
        let (source, source_path, buy, gizmos, lease) = momentum_store("momentum-snap-source.db");
        let key = "akon-money:momentum:settings:v1";
        let value = format!(r#"{{"threshold_minor":null,"currency":null,"excluded_tag_ids":[{gizmos},{lease}]}}"#);
        source.put_app_state(key.into(), value.clone()).unwrap();
        let renamed = NewTagInput {
            id: None,
            name: "Gizmo Gear".into(),
            color: "#5856D6".into(),
            category: "Things".into(),
            is_transfer: false,
        };
        source.update_tag(gizmos, renamed).unwrap();
        let snapshot = tmp("momentum-snap-file.db");
        remove_if_present(&snapshot);
        source.snapshot_db(snapshot.to_string_lossy().into_owned()).unwrap();

        let (target, target_path) = new_store("momentum-snap-target.db");
        target.restore_db(snapshot.to_string_lossy().into_owned()).unwrap();
        let restored = target.list_app_state().unwrap();
        let saved = restored.iter().find(|entry| entry.key == key).map(|entry| entry.value.clone());
        assert_eq!(saved, Some(value));
        let options = MomentumOptionsInput { threshold_minor: None, excluded_tag_ids: vec![gizmos, lease] };
        let report = target.momentum("".into(), "".into(), options, MANILA.into()).unwrap();
        assert!(report.events.iter().all(|event| event.id != buy));
        let open = MomentumOptionsInput { threshold_minor: None, excluded_tag_ids: vec![] };
        let report = target.momentum("".into(), "".into(), open, MANILA.into()).unwrap();
        let event = report.events.iter().find(|event| event.id == buy).unwrap();
        assert_eq!((event.tag_id, event.category.as_str()), (Some(gizmos), "Gizmo Gear"));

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
    fn reports_count_negative_and_zero_stored_amounts_as_zero() {
        let (store, path) = new_store("reports-non-positive.db");
        store.create_expense(expense(100_000, "2026-11-05", &[0]), MANILA.into()).unwrap();
        store.create_expense(expense(23_400, "2026-11-06", &[0]), MANILA.into()).unwrap();
        {
            let conn = store.conn().unwrap();
            for amount in [-1_i64, 0, i64::MIN] {
                conn.execute(
                    "INSERT INTO expenses (amount_minor, notes, spent_at, created_at, updated_at, main_amount_minor)
                     VALUES (?1, '', '2026-11-07T12:00:00+08:00', '2026-11-07', '2026-11-07', ?1)",
                    [amount],
                )
                .unwrap();
                conn.execute(
                    "INSERT INTO expense_tags (expense_id, tag_id) VALUES (?1, 0)",
                    [conn.last_insert_rowid()],
                )
                .unwrap();
            }
        }

        let overview = store
            .overview(
                "2026-11-01".into(),
                "2026-11-30".into(),
                "2026-11-30".into(),
                GroupByInput::Category,
                MANILA.into(),
            )
            .unwrap();
        let pace = store.month_pace("2026-11-30".into(), MANILA.into()).unwrap();

        assert_eq!((overview.total_minor, pace.spent_minor), (123_400, 123_400));
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn a_skipped_row_left_in_the_old_main_currency_does_not_set_the_report_exponent() {
        use crate::records::{CurrencyRateInput, RateInputRecord, RateSourceInput};

        for skipped in [-1_i64, 0] {
            let (store, path) = new_store(&format!("reports-exponent-{skipped}.db"));
            store.create_expense(expense(100_000, "2026-11-05", &[0]), MANILA.into()).unwrap();
            {
                let conn = store.conn().unwrap();
                conn.execute(
                    "INSERT INTO expenses (amount_minor, notes, spent_at, created_at, updated_at, main_amount_minor)
                     VALUES (?1, '', '2026-11-06T12:00:00+08:00', '2026-11-06', '2026-11-06', ?1)",
                    [skipped],
                )
                .unwrap();
            }
            let yen = vec![CurrencyRateInput {
                from_code: "PHP".into(),
                rate: RateInputRecord { rate: "2.5".into(), source: RateSourceInput::Ecb, date: "2026-11-05".into() },
            }];
            assert_eq!(store.rebase_main_currency("JPY".into(), yen, MANILA.into()).unwrap(), 1);

            let report = store.analyze("".into(), "".into(), MANILA.into()).unwrap();
            let overview = store
                .overview(
                    "2026-11-01".into(),
                    "2026-11-30".into(),
                    "2026-11-30".into(),
                    GroupByInput::Category,
                    MANILA.into(),
                )
                .unwrap();
            let options = ExtendedOptionsInput {
                impulse_threshold_minor: None,
                impulse_categories: vec![],
                projection_method: ProjectionMethodInput::Weighted,
            };
            let extended = store.extended_metrics("".into(), "".into(), options, MANILA.into()).unwrap();

            assert_eq!(
                (
                    report.baseline.total_outflows_minor,
                    overview.total_minor,
                    extended.year_end.map(|year| year.ytd_minor),
                ),
                (2_500, 2_500, Some(2_500)),
                "skipped row {skipped}"
            );
            drop(store);
            remove_if_present(&path);
        }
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
            .overview(
                "2026-11-01".into(),
                "2026-11-30".into(),
                "2026-11-30".into(),
                GroupByInput::Category,
                MANILA.into(),
            )
            .unwrap();
        assert_eq!(overview.total_minor, 100_000);

        let pace = store.month_pace("2026-11-30".into(), MANILA.into()).unwrap();
        assert_eq!(pace.month, "2026-11");

        let series = store.category_series("Daily Food".into(), "".into(), "".into(), MANILA.into()).unwrap();
        assert_eq!(series.txn_count, 8);

        let options = ExtendedOptionsInput {
            impulse_threshold_minor: None,
            impulse_categories: vec![],
            projection_method: ProjectionMethodInput::Weighted,
        };
        let extended = store.extended_metrics("".into(), "".into(), options, MANILA.into()).unwrap();
        assert_eq!(extended.transaction_count, 8);
        assert_eq!(extended.projection.next_month.unwrap().month, "2026-12");
        assert_eq!(extended.year_end.unwrap().year, 2026);
        let presets: Vec<&crate::extended::ScenarioPresetKindOut> =
            extended.scenarios.presets.iter().map(|preset| &preset.preset).collect();
        assert!(matches!(presets.first(), Some(crate::extended::ScenarioPresetKindOut::TrimTop { count: 3, .. })));
        assert!(matches!(
            presets.last(),
            Some(crate::extended::ScenarioPresetKindOut::BankLarge { floor_minor: 200_000 })
        ));
        let clipped = ExtendedOptionsInput {
            impulse_threshold_minor: Some(50_000),
            impulse_categories: vec!["Daily Food".into()],
            projection_method: ProjectionMethodInput::Linear,
        };
        let window = store.extended_metrics("2026-10-01".into(), "2026-11-30".into(), clipped, MANILA.into()).unwrap();
        assert_eq!(window.transaction_count, 2);
        assert_eq!(window.impulse.threshold_minor, 50_000);
        assert_eq!(window.rolling.first_date.as_deref(), Some("2026-10-05"));

        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn report_money_crosses_the_boundary_in_minor_units_rounded_half_away_from_zero() {
        let (store, path) = new_store("report-minor.db");
        store.create_expense(expense(12_345, "2026-11-02", &[0]), MANILA.into()).unwrap();
        store.create_expense(expense(1_000, "2026-11-02", &[0]), MANILA.into()).unwrap();

        let report = store.analyze("".into(), "".into(), MANILA.into()).unwrap();
        assert_eq!(report.baseline.total_outflows_minor, 13_345);
        assert_eq!(report.baseline.avg_per_transaction_minor, 6_673);
        assert_eq!(report.baseline.median_minor, Some(6_673));
        assert_eq!(report.daily[0].avg_per_tx_minor, 6_673);
        assert_eq!(report.top_transactions[0].amount_minor, 12_345);

        let overview = store
            .overview(
                "2026-11-01".into(),
                "2026-11-30".into(),
                "2026-11-30".into(),
                GroupByInput::Category,
                MANILA.into(),
            )
            .unwrap();
        assert_eq!(overview.total_minor, 13_345);
        assert_eq!(overview.per_day_minor, 445);
        assert_eq!(overview.categories[0].total_minor, 13_345);

        let pace = store.month_pace("2026-11-03".into(), MANILA.into()).unwrap();
        assert_eq!(pace.spent_minor, 13_345);
        assert_eq!(pace.projected_total_minor, 133_450);

        let monday = crate::records::DrillFilterInput::Weekday { day: 1 };
        let drill = store
            .drill_down(monday, "2026-11-01".into(), "2026-11-30".into(), "2026-11-30".into(), MANILA.into())
            .unwrap();
        assert_eq!((drill.total_minor, drill.avg_per_tx_minor), (13_345, 6_673));
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn report_money_uses_the_exponent_of_a_zero_decimal_main_currency() {
        let (store, path) = new_store("report-yen.db");
        store.rebase_main_currency("JPY".into(), vec![], MANILA.into()).unwrap();
        store.create_expense(expense(1_500, "2026-11-02", &[0]), MANILA.into()).unwrap();
        store.create_expense(expense(1_001, "2026-11-02", &[0]), MANILA.into()).unwrap();

        let report = store.analyze("".into(), "".into(), MANILA.into()).unwrap();
        assert_eq!(report.baseline.total_outflows_minor, 2_501);
        assert_eq!(report.baseline.avg_per_transaction_minor, 1_251);
        let series = store.category_series("Daily Food".into(), "".into(), "".into(), MANILA.into()).unwrap();
        assert_eq!((series.total_minor, series.values_minor.clone()), (2_501, vec![2_501]));
        let compared = store.compare_tags(vec![0], "".into(), "".into(), MANILA.into()).unwrap();
        assert_eq!((compared.grand_total_minor, compared.rows[0].avg_minor), (2_501, 1_251));
        drop(store);
        remove_if_present(&path);
    }

    fn converted(amount_minor: i64, from: &str, rate: &str, to: &str) -> Result<i64, crate::error::FfiError> {
        crate::store_object::convert_amount(amount_minor, from.into(), rate.into(), to.into())
    }

    fn refused(result: Result<i64, crate::error::FfiError>) -> String {
        match result {
            Err(crate::error::FfiError::Validation { detail, .. }) => detail,
            other => panic!("expected a validation error, got {other:?}"),
        }
    }

    #[test]
    fn conversion_matches_the_saved_main_amount() {
        let (store, path) = new_store("convert-save.db");
        let mut input = expense(2_000, "2026-11-14", &[0]);
        input.currency_code = Some("USD".into());
        input.rate = Some(crate::records::RateInputRecord {
            rate: "63.813".into(),
            source: crate::records::RateSourceInput::Ecb,
            date: "2026-11-13".into(),
        });
        let saved = store.create_expense(input, MANILA.into()).unwrap();
        assert_eq!(converted(2_000, "USD", "63.813", "PHP").unwrap(), saved.main_amount_minor);
        assert_eq!(converted(1_005, "USD", "0.5", "PHP").unwrap(), 503);
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn conversion_follows_each_currency_exponent() {
        assert_eq!(converted(2_000, "JPY", "0.3712", "PHP").unwrap(), 74_240);
        assert_eq!(converted(74_240, "PHP", "2.694", "JPY").unwrap(), 2_000);
        assert_eq!(converted(1_000, "PHP", "1", "KWD").unwrap(), 10_000);
    }

    #[test]
    fn conversion_handles_a_large_rate() {
        assert_eq!(converted(100, "USD", "1500000.25", "PHP").unwrap(), 150_000_025);
    }

    #[test]
    fn conversion_refuses_a_zero_result_and_an_overflow() {
        assert_eq!(refused(converted(1, "JPY", "0.001", "PHP")), "converted amount rounds to zero");
        assert_eq!(refused(converted(i64::MAX, "PHP", "1000", "USD")), "amount is too large");
        assert_eq!(refused(converted(i64::MAX, "PHP", "1.5", "USD")), "amount is too large");
    }

    #[test]
    fn an_amount_above_the_i64_range_is_refused_instead_of_wrapping() {
        let result = crate::store_object::evaluate_amount("10000000000000000000".into(), "JPY".into());
        assert_eq!(refused(result), "amount is too large");
    }

    fn code_of<T>(result: Result<T, FfiError>) -> store::error::ErrorCode {
        match result {
            Err(FfiError::Validation { code, .. }) => code,
            Err(other) => panic!("expected a validation error, got {other:?}"),
            Ok(_) => panic!("expected a validation error, got a value"),
        }
    }

    #[test]
    fn facade_failures_carry_their_code() {
        use store::error::ErrorCode;
        let (store, path) = new_store("facade-codes.db");
        assert_eq!(
            code_of(store.month_pace("2026-11-14".into(), "Mars/Olympus".into())),
            ErrorCode::ZoneUnknown { zone_id: "Mars/Olympus".into() }
        );
        assert_eq!(
            code_of(store.month_pace("someday".into(), MANILA.into())),
            ErrorCode::ReportDateInvalid { value: "someday".into() }
        );
        assert_eq!(code_of(store.import_csv_summary(vec![0xFF, 0xFE])), ErrorCode::CsvNotUtf8);
        assert_eq!(
            code_of(store.overview_ranges(Vec::new(), "2026-11-14".into(), GroupByInput::Category, MANILA.into())),
            ErrorCode::RangesRequired
        );
        assert_eq!(
            code_of(crate::store_object::evaluate_amount("1".into(), "XYZ".into())),
            ErrorCode::UnknownCurrency { code: "XYZ".into() }
        );
        assert_eq!(
            code_of(crate::store_object::evaluate_amount("10000000000000000000".into(), "JPY".into())),
            ErrorCode::AmountTooLarge
        );
        assert_eq!(code_of(converted(0, "USD", "1", "PHP")), ErrorCode::AmountNotPositive);
        assert_eq!(code_of(converted(100, "USD", "abc", "PHP")), ErrorCode::RateInvalid);
        let month = IncomeStepInput { from: "2026-13".into(), amount_minor: 1 };
        assert_eq!(code_of(month.into_step()), ErrorCode::IncomeMonthInvalid { value: "2026-13".into() });
        let unpaid = IncomeStepInput { from: "2026-11".into(), amount_minor: 0 };
        assert_eq!(code_of(unpaid.into_step()), ErrorCode::IncomeNotPositive);
        assert_eq!(
            code_of(store.create_expense(expense(0, "2026-11-01", &[]), MANILA.into())),
            ErrorCode::AmountNotPositive
        );
        assert!(matches!(
            store.get_expense(999, MANILA.into()),
            Err(FfiError::NotFound { code: ErrorCode::NotFound, .. })
        ));
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn conversion_refuses_bad_input() {
        assert!(refused(converted(100, "XYZ", "1", "PHP")).contains("unknown currency"));
        assert!(refused(converted(100, "USD", "abc", "PHP")).contains("exchange rate"));
        assert!(refused(converted(-100, "USD", "1", "PHP")).contains("positive"));
        assert!(refused(converted(0, "USD", "1", "PHP")).contains("positive"));
    }

    fn month(from: &str, to: &str) -> crate::records::DateRangeInput {
        crate::records::DateRangeInput { from: from.into(), to: to.into() }
    }

    #[test]
    fn separate_months_cross_the_boundary_as_one_report() {
        let (store, path) = new_store("ranges.db");
        store.create_expense(expense(30_000, "2026-09-02", &[0]), MANILA.into()).unwrap();
        store.create_expense(expense(50_000, "2026-10-04", &[0]), MANILA.into()).unwrap();
        store.create_expense(expense(20_001, "2026-11-02", &[0]), MANILA.into()).unwrap();
        let months = vec![month("2026-09-01", "2026-09-30"), month("2026-11-01", "2026-11-30")];

        let overview =
            store.overview_ranges(months, "2026-11-30".into(), GroupByInput::Category, MANILA.into()).unwrap();
        assert_eq!((overview.total_minor, overview.count, overview.days), (50_001, 2, 60));
        assert_eq!(overview.per_day_minor, 833);

        let both = vec![month("2026-09-01", "2026-09-30"), month("2026-11-01", "2026-11-30")];
        let report = store.analyze_spending_ranges(both, MANILA.into()).unwrap();
        assert_eq!((report.baseline.true_spending_minor, report.baseline.avg_per_transaction_minor), (50_001, 25_001));
        assert_eq!(report.baseline.median_minor, None);
        let single = store.analyze_spending_ranges(vec![month("2026-09-01", "2026-09-30")], MANILA.into()).unwrap();
        assert_eq!(single.baseline.median_minor, Some(30_000));

        let food = |from: &str, to: &str| crate::records::DrillPartInput {
            filter: crate::records::DrillFilterInput::Group { by: GroupByInput::Category, name: "Food".into() },
            from: from.into(),
            to: to.into(),
        };
        let drill = store
            .drill_down_parts(
                vec![food("2026-09-01", "2026-09-30"), food("2026-11-01", "2026-11-30")],
                "2026-11-30".into(),
                MANILA.into(),
            )
            .unwrap();
        assert_eq!((drill.total_minor, drill.count), (50_001, 2));
        assert_eq!(drill.expenses.iter().map(|row| row.amount_minor).collect::<Vec<_>>(), vec![20_001, 30_000]);
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn one_drill_part_is_the_plain_drill_down() {
        let (store, path) = new_store("one-part.db");
        for (amount, date) in [(30_000, "2026-08-04"), (20_000, "2026-09-04"), (45_000, "2026-10-04")] {
            store.create_expense(expense(amount, date, &[0]), MANILA.into()).unwrap();
        }
        let food = || crate::records::DrillFilterInput::Group { by: GroupByInput::Category, name: "Food".into() };
        let part =
            crate::records::DrillPartInput { filter: food(), from: "2026-10-01".into(), to: "2026-10-31".into() };
        let merged = store.drill_down_parts(vec![part], "2026-10-31".into(), MANILA.into()).unwrap();
        let plain = store
            .drill_down(food(), "2026-10-01".into(), "2026-10-31".into(), "2026-10-31".into(), MANILA.into())
            .unwrap();
        assert!(plain.baseline_minor.is_some() && plain.change_pct.is_some());
        assert_eq!(
            (merged.total_minor, merged.share_pct, merged.baseline_minor, merged.change_pct),
            (plain.total_minor, plain.share_pct, plain.baseline_minor, plain.change_pct),
        );
        let months = |drill: &crate::reports::DrillDownOut| {
            drill.months.iter().map(|month| (month.month.clone(), month.total_minor)).collect::<Vec<_>>()
        };
        assert_eq!(months(&merged), months(&plain));
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn a_picked_month_where_the_group_spent_nothing_still_counts_toward_the_share() {
        let (store, path) = new_store("zero-month-share.db");
        store.create_expense(expense(30_000, "2026-09-02", &[0]), MANILA.into()).unwrap();
        store.create_expense(expense(100_000, "2026-09-03", &[10]), MANILA.into()).unwrap();
        store.create_expense(expense(50_000, "2026-10-04", &[10]), MANILA.into()).unwrap();
        let food = |from: &str, to: &str| crate::records::DrillPartInput {
            filter: crate::records::DrillFilterInput::Group { by: GroupByInput::Category, name: "Food".into() },
            from: from.into(),
            to: to.into(),
        };
        let parts = vec![food("2026-09-01", "2026-09-30"), food("2026-10-01", "2026-10-31")];
        let drill = store.drill_down_parts(parts, "2026-10-31".into(), MANILA.into()).unwrap();

        assert_eq!(drill.total_minor, 30_000);
        assert_eq!(drill.share_pct, 30_000.0 / 180_000.0 * 100.0);
        assert_eq!(drill.share_pct.round(), 17.0);
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn ranges_need_at_least_one_range() {
        let (store, path) = new_store("no-ranges.db");
        assert!(store.analyze_spending_ranges(vec![], MANILA.into()).is_err());
        assert!(store.overview_ranges(vec![], "2026-11-30".into(), GroupByInput::Tag, MANILA.into()).is_err());
        assert!(store.drill_down_parts(vec![], "2026-11-30".into(), MANILA.into()).is_err());
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn compare_tags_counts_the_full_amount_of_every_expense_a_tag_is_on() {
        let (store, path) = new_store("compare.db");
        let tag = |name: &str, color: &str| NewTagInput {
            id: None,
            name: name.into(),
            color: color.into(),
            category: "Food".into(),
            is_transfer: false,
        };
        let coffee = store.create_tag(tag("Matcha", "#A2845E")).unwrap();
        let snacks = store.create_tag(tag("Pastry", "#FF9500")).unwrap();
        store.create_expense(expense(10_000, "2026-10-05", &[coffee.id]), MANILA.into()).unwrap();
        store.create_expense(expense(30_000, "2026-11-05", &[coffee.id, snacks.id]), MANILA.into()).unwrap();
        store.create_expense(expense(20_000, "2026-11-06", &[snacks.id]), MANILA.into()).unwrap();

        let all = store.compare_tags(vec![snacks.id, 9_999, coffee.id], "".into(), "".into(), MANILA.into()).unwrap();
        assert_eq!(all.months, vec!["2026-10".to_string(), "2026-11".to_string()]);
        assert_eq!(all.grand_total_minor, 60_000);
        assert_eq!(all.rows.iter().map(|row| row.id).collect::<Vec<_>>(), vec![snacks.id, coffee.id]);
        let first = &all.rows[0];
        assert_eq!((first.name.as_str(), first.color.as_str()), ("Pastry", "#FF9500"));
        assert_eq!((first.total_minor, first.count, first.avg_minor), (50_000, 2, 25_000));
        assert!((first.share - 500.0 / 600.0 * 100.0).abs() < 1e-9);
        assert_eq!(first.values_minor, vec![0, 50_000]);
        assert_eq!(all.rows[1].values_minor, vec![10_000, 30_000]);

        let november =
            store.compare_tags(vec![coffee.id], "2026-11-01".into(), "2026-11-30".into(), MANILA.into()).unwrap();
        assert_eq!(november.months, vec!["2026-11".to_string()]);
        assert_eq!((november.rows[0].total_minor, november.rows[0].count), (30_000, 1));
        assert_eq!(november.grand_total_minor, 50_000);

        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn compare_tags_rounds_the_average_once_half_away_from_zero() {
        let (store, path) = new_store("compare-average.db");
        store.create_expense(expense(1_001, "2026-11-05", &[0]), MANILA.into()).unwrap();
        store.create_expense(expense(1_000, "2026-11-06", &[0]), MANILA.into()).unwrap();

        let comparison = store.compare_tags(vec![0], "".into(), "".into(), MANILA.into()).unwrap();
        assert_eq!((comparison.rows[0].total_minor, comparison.rows[0].avg_minor), (2_001, 1_001));
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn compare_tags_refuses_an_unknown_zone() {
        let (store, path) = new_store("compare-zone.db");
        store.create_expense(expense(1_000, "2026-11-14", &[0]), MANILA.into()).unwrap();
        for unknown in ["", "Mars/Olympus", "480"] {
            assert!(
                matches!(
                    store.compare_tags(vec![0], "".into(), "".into(), unknown.into()),
                    Err(FfiError::Validation { .. })
                ),
                "{unknown}"
            );
        }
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
    fn legacy_major_values_round_once_into_minor_units() {
        use crate::store_object::legacy_major_to_minor;
        assert_eq!(legacy_major_to_minor(12_345.67, 2), 1_234_567);
        assert_eq!(legacy_major_to_minor(1.005, 2), 101);
        assert_eq!(legacy_major_to_minor(-2.5, 0), -3);
        assert_eq!(legacy_major_to_minor(1_234.567_8, 3), 1_234_568);
        assert_eq!(legacy_major_to_minor(f64::NAN, 2), 0);
    }

    #[test]
    fn minor_values_become_legacy_major_values_that_read_back_unchanged() {
        use crate::store_object::{legacy_major_to_minor, minor_to_legacy_major};
        assert_eq!(minor_to_legacy_major(1_234_567, 2), 12_345.67);
        assert_eq!(minor_to_legacy_major(1_500, 0), 1_500.0);
        assert_eq!(minor_to_legacy_major(1_234_568, 3), 1_234.568);
        for (minor, exponent) in [(1_234_567, 2), (-9_999, 2), (7, 3), (123_456_789, 0)] {
            assert_eq!(legacy_major_to_minor(minor_to_legacy_major(minor, exponent), exponent), minor);
        }
    }

    #[test]
    fn foreign_expenses_and_arithmetic_cross_the_boundary() {
        use crate::records::{RateInputRecord, RateSourceInput};
        let (store, path) = new_store("currency.db");
        assert_eq!(store.main_currency().unwrap().code, "PHP");
        assert_eq!(crate::store_object::evaluate_amount("120+35*2".into(), "PHP".into()).unwrap(), 19_000);
        assert!(crate::store_object::currencies()
            .iter()
            .any(|currency| currency.code == "JPY" && currency.exponent == 0));

        let mut input = expense(2_000, "2026-11-14", &[0]);
        input.currency_code = Some("USD".into());
        input.rate =
            Some(RateInputRecord { rate: "63.813".into(), source: RateSourceInput::Ecb, date: "2026-11-13".into() });
        let created = store.create_expense(input, MANILA.into()).unwrap();
        assert_eq!((created.amount_display.as_str(), created.main_amount_minor), ("$20.00", 127_626));

        let report = store.analyze("".into(), "".into(), MANILA.into()).unwrap();
        assert_eq!(report.baseline.total_outflows_minor, 127_626);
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
        assert_eq!((summary.expense_count, summary.schema_version), (1, 8));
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
        assert_eq!((drill.total_minor, drill.count), (12_000, 2));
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
        for (month, amount) in
            [("2026-01", 1_000_000), ("2026-02", 1_000_000), ("2026-03", 1_420_000), ("2026-04", 1_420_000)]
        {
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
        let query =
            ExpenseQueryInput { from: Some("2026-10-01".into()), max_amount_minor: Some(50_000), ..all_pages() };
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
            .month_curves(
                ExpenseQueryInput { search: Some("nothing".into()), ..all_pages() },
                "2026-11-10".into(),
                MANILA.into(),
            )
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
            .overview(
                "2026-04-01".into(),
                "2026-04-30".into(),
                "2026-04-15".into(),
                GroupByInput::Category,
                BERLIN.into(),
            )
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

        let updated =
            store.update_expense(created.id, expense_at(1_000, "2026-03-31T22:30:00Z"), BERLIN.into()).unwrap();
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
            impulse_threshold_minor: None,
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
            let compared = store.compare_tags(vec![0], "".into(), "".into(), zone.clone()).unwrap();
            assert_eq!(compared.months, vec![month.clone()], "compare_tags {zone}");
        }
        let in_april = |zone: &str| {
            let (from, to) = ("2026-04-01", "2026-04-30");
            (
                month_keys(&store.analyze(from.into(), to.into(), zone.into()).unwrap()).len(),
                month_keys(&store.analyze_spending(from.into(), to.into(), zone.into()).unwrap()).len(),
                store.category_series("Daily Food".into(), from.into(), to.into(), zone.into()).unwrap().txn_count,
                store.extended_metrics(from.into(), to.into(), weighted(), zone.into()).unwrap().transaction_count,
                store.compare_tags(vec![0], from.into(), to.into(), zone.into()).unwrap().rows[0].count,
            )
        };
        assert_eq!(in_april(berlin), (1, 1, 1, 1, 1), "April range in Berlin");
        assert_eq!(in_april(utc), (0, 0, 0, 0, 0), "April range in Z");

        let drill = |zone: &str| {
            let filter = DrillFilterInput::Month { month: "2026-04".into() };
            store
                .drill_down(filter, "2026-04-01".into(), "2026-04-30".into(), "2026-04-30".into(), zone.into())
                .unwrap()
                .count
        };
        assert_eq!((drill(berlin), drill(utc)), (1, 0), "drill_down");

        let april = || vec![crate::records::DateRangeInput { from: "2026-04-01".into(), to: "2026-04-30".into() }];
        let ranged = |zone: &str| {
            let part = crate::records::DrillPartInput {
                filter: DrillFilterInput::Month { month: "2026-04".into() },
                from: "2026-04-01".into(),
                to: "2026-04-30".into(),
            };
            (
                store.overview_ranges(april(), "2026-04-30".into(), GroupByInput::Category, zone.into()).unwrap().count,
                store.analyze_spending_ranges(april(), zone.into()).unwrap().baseline.num_transactions,
                store.drill_down_parts(vec![part], "2026-04-30".into(), zone.into()).unwrap().count,
            )
        };
        assert_eq!((ranged(berlin), ranged(utc)), ((1, 1, 1), (0, 0, 0)), "range reports");

        let curve_months = |zone: &str| -> Vec<String> {
            let wednesdays = ExpenseQueryInput { weekdays: vec![WEDNESDAY], ..all_pages() };
            let curves = store.month_curves(wednesdays, "2026-04-15".into(), zone.into()).unwrap();
            curves.into_iter().filter(|curve| curve.total_minor > 0).map(|curve| curve.month).collect()
        };
        assert_eq!(curve_months(berlin), vec!["2026-04"], "month_curves weekday history");
        assert_eq!(curve_months(utc), Vec::<String>::new(), "month_curves weekday history");

        let pace = |zone: &str| store.month_pace("2026-04-15".into(), zone.into()).unwrap().spent_minor;
        assert!(pace(berlin) > pace(utc), "month_pace");

        let first_date = |zone: &str| {
            store.extended_metrics("".into(), "".into(), weighted(), zone.into()).unwrap().rolling.first_date
        };
        assert_eq!(first_date(berlin).as_deref(), Some("2026-04-01"), "extended_metrics");
        assert_eq!(first_date(utc).as_deref(), Some("2026-03-31"), "extended_metrics");

        let before_months = |zone: &str| match store
            .lifestyle_inflation_steps(income_steps(), "2026-05-02".into(), zone.into())
            .unwrap()
        {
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
        assert_eq!(
            store.rebase_main_currency("EUR".into(), april_rate(), berlin.into()).unwrap(),
            1,
            "rebase_main_currency Berlin"
        );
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
                main_amount_divided: false,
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

    fn spreadsheet_columns() -> Vec<CsvColumnConfigOut> {
        [CsvColumnKeyInput::SpentAt, CsvColumnKeyInput::CurrencyCode, CsvColumnKeyInput::AmountMinor]
            .into_iter()
            .map(|key| CsvColumnConfigOut {
                key,
                header: String::new(),
                tags_as_ids: false,
                amount_minor_divided: true,
                spent_at_date_only: true,
                main_amount_divided: false,
            })
            .collect()
    }

    fn no_filter() -> CsvExportFilterInput {
        CsvExportFilterInput {
            from: None,
            to: None,
            include_tag_ids: vec![],
            exclude_tag_ids: vec![],
            currency_code: None,
        }
    }

    #[test]
    fn a_filtered_csv_export_keeps_the_zone_dates_tags_and_currency_it_is_given() {
        let (store, path) = new_store("csv-filtered.db");
        let food = store
            .create_tag(NewTagInput {
                id: None,
                name: "Filter food".into(),
                color: "#FF9500".into(),
                category: "Food".into(),
                is_transfer: false,
            })
            .unwrap();
        let tagged = |amount: i64, spent_at: &str, tags: Vec<i64>| NewExpenseInput {
            tag_ids: tags,
            ..expense_at(amount, spent_at)
        };
        store.create_expense(tagged(1_000, "2026-03-31T22:30:00Z", vec![food.id]), MANILA.into()).unwrap();
        store.create_expense(tagged(2_050, "2026-03-15T10:00:00+08:00", vec![]), MANILA.into()).unwrap();
        store.create_expense(tagged(3_000, "2026-02-27T10:00:00+08:00", vec![food.id]), MANILA.into()).unwrap();
        let april =
            CsvExportFilterInput { from: Some("2026-04-01".into()), to: Some("2026-04-30".into()), ..no_filter() };
        let hide_food = CsvExportFilterInput { exclude_tag_ids: vec![food.id], ..no_filter() };

        let text = |filter: CsvExportFilterInput, separator: CsvSeparatorInput| {
            let bytes = store.export_csv_filtered(spreadsheet_columns(), filter, separator, MANILA.into()).unwrap();
            String::from_utf8(bytes).unwrap().lines().skip(1).map(str::to_string).collect::<Vec<_>>()
        };

        assert_eq!(text(april, CsvSeparatorInput::Comma), vec!["2026/04/01,PHP,10.00"]);
        assert_eq!(text(hide_food, CsvSeparatorInput::Semicolon), vec!["2026/03/15;PHP;20.50"]);
        let summary = store
            .csv_export_summary(spreadsheet_columns(), no_filter(), CsvSeparatorInput::Tab, MANILA.into())
            .unwrap();
        assert_eq!(summary.row_count, 3);
        assert_eq!(summary.currencies, vec!["PHP".to_string()]);
        assert_eq!(summary.preview, "spent_at\tcurrency_code\tamount_minor\n2026/04/01\tPHP\t10.00\n2026/03/15\tPHP\t20.50\n2026/02/27\tPHP\t30.00");
        let bytes = store
            .export_csv_filtered(spreadsheet_columns(), no_filter(), CsvSeparatorInput::Tab, MANILA.into())
            .unwrap();
        assert_eq!(summary.size_bytes, bytes.len() as u64);
        let bad = CsvExportFilterInput { from: Some("April".into()), ..no_filter() };
        assert_eq!(
            code_of(store.csv_export_summary(spreadsheet_columns(), bad, CsvSeparatorInput::Comma, MANILA.into())),
            ErrorCode::ReportDateInvalid { value: "April".into() }
        );
        drop(store);
        remove_if_present(path);
    }

    #[test]
    fn the_default_headers_follow_each_columns_flags() {
        let (store, path) = new_store("csv-default-headers.db");
        let column = |key: CsvColumnKeyInput, divided: bool| CsvColumnConfigOut {
            key,
            header: "Renamed".into(),
            tags_as_ids: false,
            amount_minor_divided: divided,
            spent_at_date_only: divided,
            main_amount_divided: divided,
        };

        let headers = store.default_csv_headers(vec![
            column(CsvColumnKeyInput::MainAmountMinor, true),
            column(CsvColumnKeyInput::MainAmountMinor, false),
            column(CsvColumnKeyInput::AmountMinor, true),
            column(CsvColumnKeyInput::SpentAt, true),
        ]);

        assert_eq!(headers, vec!["main_amount", "main_amount_minor", "amount_minor", "spent_at"]);
        drop(store);
        remove_if_present(path);
    }

    #[test]
    fn a_divided_main_amount_crosses_the_ffi_and_comes_back_on_import() {
        let (store, path) = new_store("csv-main-divided.db");
        store.create_expense(expense_at(7_100, "2026-03-15T10:00:00+08:00"), MANILA.into()).unwrap();
        let columns = vec![
            CsvColumnConfigOut {
                key: CsvColumnKeyInput::AmountMinor,
                header: String::new(),
                tags_as_ids: false,
                amount_minor_divided: true,
                spent_at_date_only: false,
                main_amount_divided: false,
            },
            CsvColumnConfigOut {
                key: CsvColumnKeyInput::MainAmountMinor,
                header: String::new(),
                tags_as_ids: false,
                amount_minor_divided: false,
                spent_at_date_only: false,
                main_amount_divided: true,
            },
            CsvColumnConfigOut {
                key: CsvColumnKeyInput::SpentAt,
                header: String::new(),
                tags_as_ids: false,
                amount_minor_divided: false,
                spent_at_date_only: false,
                main_amount_divided: false,
            },
            CsvColumnConfigOut {
                key: CsvColumnKeyInput::Tags,
                header: String::new(),
                tags_as_ids: false,
                amount_minor_divided: false,
                spent_at_date_only: false,
                main_amount_divided: false,
            },
        ];

        let bytes =
            store.export_csv_filtered(columns, no_filter(), CsvSeparatorInput::Semicolon, MANILA.into()).unwrap();
        let text = String::from_utf8(bytes.clone()).unwrap();
        assert_eq!(text.lines().nth(1), Some("71.00;71.00;2026-03-15T10:00:00+08:00;"));
        assert!(text.contains("amount_minor;main_amount;spent_at;tags"));
        let (other, other_path) = new_store("csv-main-divided-import.db");
        assert_eq!(other.import_csv(bytes).unwrap(), 1);
        drop(store);
        drop(other);
        remove_if_present(path);
        remove_if_present(other_path);
    }

    const NEEDS_A_DATE: [&str; 6] = [
        "+12026-07-08",
        "-0001-01-01",
        "9999-12-31T23:00:00-05:00",
        "0000-01-01T00:00:00+08:00",
        "sometime in November",
        "",
    ];

    fn add_rows_that_need_a_date(store: &Store) {
        let conn = store.conn().unwrap();
        for spent_at in NEEDS_A_DATE {
            conn.execute(
                "INSERT INTO expenses (amount_minor, currency_code, currency_exponent, notes, spent_at, created_at, updated_at,
                     main_amount_minor, main_currency_code)
                 VALUES (5000000, 'KWD', 3, 'undated', ?1, '2026-01-01', '2026-01-01', 5000000, 'KWD')",
                [spent_at],
            )
            .unwrap();
            conn.execute("INSERT INTO expense_tags (expense_id, tag_id) VALUES (last_insert_rowid(), 0)", []).unwrap();
        }
    }

    fn unchanged_by_rows_that_need_a_date<T: PartialEq + std::fmt::Debug>(name: &str, read: impl Fn(&Store) -> T) {
        let (store, path) = new_store(name);
        for month in ["2026-07", "2026-08", "2026-09", "2026-10", "2026-11"] {
            store.create_expense(expense(100_000, &format!("{month}-05"), &[0]), MANILA.into()).unwrap();
            store.create_expense(expense(40_000, &format!("{month}-06"), &[72]), MANILA.into()).unwrap();
        }
        let before = read(&store);
        add_rows_that_need_a_date(&store);
        assert_eq!(read(&store), before, "{name}");
        drop(store);
        remove_if_present(&path);
    }

    fn whole_history() -> Vec<crate::records::DateRangeInput> {
        vec![crate::records::DateRangeInput { from: "2026-07-01".into(), to: "2026-11-30".into() }]
    }

    fn daily_food() -> DrillFilterInput {
        DrillFilterInput::Group { by: GroupByInput::Category, name: "Daily Food".into() }
    }

    #[test]
    fn list_and_day_summaries_leave_out_rows_that_need_a_date() {
        unchanged_by_rows_that_need_a_date("undated-list.db", |store| {
            let page = store.list_expenses(all_pages(), MANILA.into()).unwrap();
            let days = store.day_summaries(all_pages(), MANILA.into()).unwrap();
            (page.total, page.items.first().map(|item| item.spent_on.clone()), days.len())
        });
    }

    #[test]
    fn analyze_leaves_out_rows_that_need_a_date() {
        unchanged_by_rows_that_need_a_date("undated-analyze.db", |store| {
            let report = store.analyze("".into(), "".into(), MANILA.into()).unwrap();
            (report.baseline.total_outflows_minor, report.baseline.num_transactions, report.month_count)
        });
    }

    #[test]
    fn analyze_spending_leaves_out_rows_that_need_a_date() {
        unchanged_by_rows_that_need_a_date("undated-spending.db", |store| {
            let report = store.analyze_spending("".into(), "".into(), MANILA.into()).unwrap();
            (report.baseline.total_outflows_minor, report.baseline.num_transactions, report.month_count)
        });
    }

    #[test]
    fn analyze_spending_ranges_leave_out_rows_that_need_a_date() {
        unchanged_by_rows_that_need_a_date("undated-spending-ranges.db", |store| {
            let report = store.analyze_spending_ranges(whole_history(), MANILA.into()).unwrap();
            (report.baseline.total_outflows_minor, report.baseline.num_transactions)
        });
    }

    #[test]
    fn overview_leaves_out_rows_that_need_a_date() {
        unchanged_by_rows_that_need_a_date("undated-overview.db", |store| {
            let overview = store
                .overview(
                    "2026-11-01".into(),
                    "2026-11-30".into(),
                    "2026-11-30".into(),
                    GroupByInput::Category,
                    MANILA.into(),
                )
                .unwrap();
            (overview.total_minor, overview.count, overview.categories.len())
        });
    }

    #[test]
    fn overview_ranges_leave_out_rows_that_need_a_date() {
        unchanged_by_rows_that_need_a_date("undated-overview-ranges.db", |store| {
            let overview =
                store.overview_ranges(whole_history(), "2026-11-30".into(), GroupByInput::Tag, MANILA.into()).unwrap();
            (overview.total_minor, overview.count)
        });
    }

    #[test]
    fn month_pace_leaves_out_rows_that_need_a_date() {
        unchanged_by_rows_that_need_a_date("undated-pace.db", |store| {
            let pace = store.month_pace("2026-11-30".into(), MANILA.into()).unwrap();
            (pace.spent_minor, pace.previous_total_minor, pace.projected_total_minor)
        });
    }

    #[test]
    fn drill_down_leaves_out_rows_that_need_a_date() {
        unchanged_by_rows_that_need_a_date("undated-drill.db", |store| {
            let drill = store
                .drill_down(daily_food(), "2026-07-01".into(), "2026-11-30".into(), "2026-11-30".into(), MANILA.into())
                .unwrap();
            (drill.total_minor, drill.count, drill.expenses.iter().map(|row| row.id).collect::<Vec<_>>())
        });
    }

    #[test]
    fn drill_down_parts_leave_out_rows_that_need_a_date() {
        unchanged_by_rows_that_need_a_date("undated-drill-parts.db", |store| {
            let parts = vec![crate::records::DrillPartInput {
                filter: daily_food(),
                from: "2026-07-01".into(),
                to: "2026-11-30".into(),
            }];
            let drill = store.drill_down_parts(parts, "2026-11-30".into(), MANILA.into()).unwrap();
            (drill.total_minor, drill.count, drill.expenses.iter().map(|row| row.id).collect::<Vec<_>>())
        });
    }

    #[test]
    fn category_series_leaves_out_rows_that_need_a_date() {
        unchanged_by_rows_that_need_a_date("undated-series.db", |store| {
            let series = store.category_series("Daily Food".into(), "".into(), "".into(), MANILA.into()).unwrap();
            (series.months, series.total_minor, series.txn_count)
        });
    }

    #[test]
    fn compare_tags_leaves_out_rows_that_need_a_date() {
        unchanged_by_rows_that_need_a_date("undated-compare.db", |store| {
            let compared = store.compare_tags(vec![0, 72], "".into(), "".into(), MANILA.into()).unwrap();
            let rows: Vec<_> = compared
                .rows
                .iter()
                .map(|row| (row.id, row.total_minor, row.count, row.values_minor.clone()))
                .collect();
            (compared.months, compared.grand_total_minor, rows)
        });
    }

    #[test]
    fn extended_metrics_leave_out_rows_that_need_a_date() {
        unchanged_by_rows_that_need_a_date("undated-extended.db", |store| {
            let options = ExtendedOptionsInput {
                impulse_threshold_minor: Some(50_000),
                impulse_categories: vec![],
                projection_method: ProjectionMethodInput::Weighted,
            };
            let report = store.extended_metrics("".into(), "".into(), options, MANILA.into()).unwrap();
            (report.transaction_count, report.rolling.first_date, report.impulse.threshold_minor)
        });
    }

    #[test]
    fn lifestyle_inflation_steps_leave_out_rows_that_need_a_date() {
        use crate::reports::{IncomeStepInput, LifestyleInflationOut};
        unchanged_by_rows_that_need_a_date("undated-inflation.db", |store| {
            let steps = vec![
                IncomeStepInput { from: "2026-01".into(), amount_minor: 4_000_000 },
                IncomeStepInput { from: "2026-09".into(), amount_minor: 5_000_000 },
            ];
            match store.lifestyle_inflation_steps(steps, "2026-12-02".into(), MANILA.into()).unwrap() {
                LifestyleInflationOut::Ready { report } => {
                    Some((report.before_avg_minor, report.after_avg_minor, report.months.len()))
                }
                _ => None,
            }
        });
    }

    #[test]
    fn month_curves_leave_out_rows_that_need_a_date() {
        unchanged_by_rows_that_need_a_date("undated-curves.db", |store| {
            let curves = store.month_curves(all_pages(), "2026-11-10".into(), MANILA.into()).unwrap();
            curves.iter().map(|curve| (curve.month.clone(), curve.total_minor)).collect::<Vec<_>>()
        });
    }

    #[test]
    fn expenses_needing_a_date_cross_the_boundary_with_their_stored_text() {
        let (store, path) = new_store("needing-date.db");
        store.create_expense(expense(100_000, "2026-11-05", &[0]), MANILA.into()).unwrap();
        add_rows_that_need_a_date(&store);

        let rows = store.expenses_needing_date(MANILA.into()).unwrap();

        assert_eq!(rows.iter().map(|row| row.spent_at.as_str()).collect::<Vec<_>>(), NEEDS_A_DATE);
        let first = &rows[0];
        assert_eq!(
            (first.amount_display.as_str(), first.currency_code.as_str(), first.notes.as_str()),
            ("KWD 5,000.000", "KWD", "undated")
        );
        assert_eq!(first.tags.iter().map(|tag| tag.id).collect::<Vec<_>>(), [0]);
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn set_spent_at_moves_a_row_from_needing_a_date_into_the_list() {
        let (store, path) = new_store("set-spent-at.db");
        add_rows_that_need_a_date(&store);
        let id = store.expenses_needing_date(MANILA.into()).unwrap()[0].id;

        assert!(matches!(
            store.set_spent_at(id, "2026-11-05".into(), "Mars/Olympus".into()),
            Err(FfiError::Validation { .. })
        ));
        assert!(matches!(
            store.set_spent_at(id, "+12026-07-08".into(), MANILA.into()),
            Err(FfiError::Validation { .. })
        ));
        assert!(matches!(
            store.set_spent_at(9_999, "2026-11-05".into(), MANILA.into()),
            Err(FfiError::NotFound { .. })
        ));
        let record = store.set_spent_at(id, "2026-11-05".into(), MANILA.into()).unwrap();

        assert_eq!((record.spent_at.as_str(), record.spent_on.as_str()), ("2026-11-05", "2026-11-05"));
        assert_eq!(store.expenses_needing_date(MANILA.into()).unwrap().len(), NEEDS_A_DATE.len() - 1);
        let page = store.list_expenses(all_pages(), MANILA.into()).unwrap();
        assert_eq!(page.items.iter().map(|item| item.id).collect::<Vec<_>>(), [id]);
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn restore_db_reports_how_many_dates_it_repaired() {
        let (store, path) = new_store("restore-outcome.db");
        let (candidate, candidate_path) = new_store("restore-outcome-candidate.db");
        candidate.create_expense(expense(100_000, "2026-11-05", &[0]), MANILA.into()).unwrap();
        candidate.conn().unwrap().execute("UPDATE expenses SET spent_at = '+02026-11-05'", []).unwrap();
        add_rows_that_need_a_date(&candidate);
        drop(candidate);

        let outcome = store.restore_db(candidate_path.to_string_lossy().into_owned()).unwrap();

        assert_eq!(outcome.repaired_dates, 1);
        assert_eq!(store.expenses_needing_date(MANILA.into()).unwrap().len(), NEEDS_A_DATE.len());
        assert_eq!(store.list_expenses(all_pages(), MANILA.into()).unwrap().items[0].spent_on, "2026-11-05");
        drop(store);
        remove_if_present(&path);
        remove_if_present(&candidate_path);
    }

    #[test]
    fn the_needing_date_list_and_the_reads_agree_for_the_zone_of_the_call() {
        let (store, path) = new_store("zone-edges.db");
        store.create_expense(expense(100_000, "2026-11-05", &[0]), MANILA.into()).unwrap();
        {
            let conn = store.conn().unwrap();
            for spent_at in ["0000-01-01T00:00:00Z", "9999-12-31T23:59:59Z"] {
                conn.execute(
                    "INSERT INTO expenses (amount_minor, currency_code, currency_exponent, notes, spent_at, created_at, updated_at,
                         main_amount_minor, main_currency_code, exchange_rate, rate_source, rate_date)
                     VALUES (1000, 'USD', 2, 'edge', ?1, '2026-01-01', '2026-01-01', 58000, 'PHP', '58', 'manual', '2026-11-14')",
                    [spent_at],
                )
                .unwrap();
            }
        }
        for (zone, undated) in
            [("Z", 0), (MANILA, 2), ("Europe/Berlin", 1), ("Pacific/Kiritimati", 2), ("America/New_York", 1)]
        {
            let needing = store.expenses_needing_date(zone.into()).unwrap();
            let page = store.list_expenses(all_pages(), zone.into()).unwrap();
            assert_eq!((needing.len(), page.total), (undated, 3 - undated as i64), "{zone}");
            assert!(
                page.items.iter().all(|item| item.spent_on.len() == 10 && !item.spent_on.starts_with(['+', '-'])),
                "{zone}"
            );
            let needs = store.rebase_rate_needs("EUR".into(), zone.into()).unwrap();
            assert!(
                needs.iter().all(|need| need.rate_date.len() == 10 && !need.rate_date.starts_with(['+', '-'])),
                "{zone}"
            );
            assert_eq!(needs.len(), 3 - undated, "{zone}");
        }
        drop(store);
        remove_if_present(&path);
    }

    fn momentum_store(name: &str) -> (Store, PathBuf, i64, i64, i64) {
        let (store, path) = new_store(name);
        let tag = |name: &str, color: &str| NewTagInput {
            id: None,
            name: name.into(),
            color: color.into(),
            category: "Things".into(),
            is_transfer: false,
        };
        let gizmos = store.create_tag(tag("Gizmos", "#5856D6")).unwrap();
        let lease = store.create_tag(tag("Lease", "#FF3B30")).unwrap();
        for day in 1..=28 {
            store.create_expense(expense(10_000, &format!("2025-03-{day:02}"), &[]), MANILA.into()).unwrap();
        }
        let buy = store.create_expense(expense(500_000, "2025-03-10", &[gizmos.id]), MANILA.into()).unwrap();
        store.create_expense(expense(700_000, "2025-03-14", &[lease.id]), MANILA.into()).unwrap();
        (store, path, buy.id, gizmos.id, lease.id)
    }

    #[test]
    fn momentum_crosses_the_boundary_in_minor_units_with_numeric_bins() {
        let (store, path, buy, gizmos, lease) = momentum_store("momentum.db");
        let options = MomentumOptionsInput { threshold_minor: None, excluded_tag_ids: vec![lease] };
        let report = store.momentum("2025-03-01".into(), "2025-03-28".into(), options, MANILA.into()).unwrap();
        assert_eq!(report.events.iter().map(|event| event.id).collect::<Vec<_>>(), [buy]);
        let event = &report.events[0];
        assert_eq!(
            (event.tag_id, event.category.as_str(), event.tags.clone()),
            (Some(gizmos), "Gizmos", vec!["Gizmos".to_string()])
        );
        assert_eq!((event.amount_minor, event.before_total_minor, event.after_total_minor), (500_000, 70_000, 770_000));
        assert_eq!((event.still_counting, event.days_elapsed, event.before.len(), event.after.len()), (false, 7, 7, 7));
        assert_eq!((report.threshold_minor, report.auto_threshold_minor), (200_000, 200_000));
        assert_eq!(
            (report.normal_week_minor, report.normal_day_minor, report.transaction_count),
            (245_000, 35_000, 30)
        );
        assert_eq!((report.counted_count, report.still_counting_count), (1, 0));
        assert!(matches!(report.verdict, MomentumVerdictOut::NotEnough));
        let bounds: Vec<(Option<f64>, Option<f64>)> =
            report.bins.iter().map(|bin| (bin.min_ratio, bin.max_ratio)).collect();
        assert_eq!(
            (bounds.first().copied(), bounds.last().copied()),
            (Some((None, Some(0.5))), Some((Some(2.0), None)))
        );
        assert_eq!(report.by_category.iter().map(|category| category.tag_id).collect::<Vec<_>>(), [Some(gizmos)]);
        let rules = &report.rules;
        assert_eq!(
            (rules.floor_minor, rules.top_percent, rules.busier_at, rules.quieter_at),
            (200_000, 10.0, 1.15, 0.85)
        );
        assert_eq!((rules.min_counted, rules.window_days), (4, 7));

        let custom = MomentumOptionsInput { threshold_minor: Some(800_000), excluded_tag_ids: vec![] };
        let custom = store.momentum("".into(), "".into(), custom, MANILA.into()).unwrap();
        assert_eq!((custom.threshold_minor, custom.events.len()), (800_000, 0));

        for zero in [0, -1] {
            let invalid = MomentumOptionsInput { threshold_minor: Some(zero), excluded_tag_ids: vec![] };
            let error = store.momentum("".into(), "".into(), invalid, MANILA.into()).err().unwrap();
            assert!(matches!(error, FfiError::Validation { code: ErrorCode::AmountNotPositive, .. }), "{zero}");
        }
        let unknown = MomentumOptionsInput { threshold_minor: None, excluded_tag_ids: vec![] };
        let error = store.momentum("".into(), "".into(), unknown, "Mars/Base".into()).err().unwrap();
        assert!(matches!(error, FfiError::Validation { code: ErrorCode::ZoneUnknown { .. }, .. }));
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn momentum_counts_the_week_after_up_to_today() {
        let (store, path, buy, _, _) = momentum_store("momentum-today.db");
        let options = MomentumOptionsInput { threshold_minor: None, excluded_tag_ids: vec![] };
        let today = chrono::NaiveDate::from_ymd_opt(2025, 3, 12).unwrap();
        let zone = super::zone_of(MANILA).unwrap();
        let report = store.momentum_on("".into(), "".into(), options, &zone, today).unwrap();
        let event = report.events.iter().find(|event| event.id == buy).unwrap();
        assert_eq!((event.still_counting, event.days_elapsed), (true, 2));
        assert_eq!(event.after.iter().filter(|day| day.future).count(), 5);
        assert_eq!(event.after_total_minor, 20_000);
        assert_eq!(report.still_counting_count, report.events.len() as i64);
        drop(store);
        remove_if_present(&path);
    }

    fn seeded_tag(store: &Store, name: &str) -> i64 {
        store.list_tags().unwrap().into_iter().find(|tag| tag.name == name).unwrap().id
    }

    fn impulse_store(name: &str) -> (Store, PathBuf, i64, i64, i64) {
        let (store, path) = new_store(name);
        let snacks = seeded_tag(&store, "Snacks");
        let tag = |name: &str, color: &str| NewTagInput {
            id: None,
            name: name.into(),
            color: color.into(),
            category: "Food".into(),
            is_transfer: false,
        };
        let coffee = store.create_tag(tag("coffee", "#8E5A3C")).unwrap().id;
        let lunch = store.create_tag(tag("Lunch", "#FF3B30")).unwrap().id;
        for day in 1..=8 {
            store.create_expense(expense(10_000, &format!("2025-02-{day:02}"), &[lunch]), MANILA.into()).unwrap();
        }
        store.create_expense(expense(8_000, "2025-02-10", &[coffee]), MANILA.into()).unwrap();
        store.create_expense(expense(12_000, "2025-03-03", &[lunch, coffee]), MANILA.into()).unwrap();
        store.create_expense(expense(6_000, "2025-03-04", &[snacks]), MANILA.into()).unwrap();
        let bare = NewExpenseInput { spent_at: "2025-03-05".into(), ..expense(7_000, "2025-03-05", &[coffee]) };
        store.create_expense(bare, MANILA.into()).unwrap();
        store.create_expense(expense(90_000, "2025-03-06", &[lunch]), MANILA.into()).unwrap();
        (store, path, coffee, snacks, lunch)
    }

    #[test]
    fn impulse_crosses_the_boundary_in_minor_units_with_codes() {
        let (store, path, coffee, snacks, lunch) = impulse_store("impulse.db");
        let options = ImpulseOptionsInput { threshold_minor: None, tag_ids: None };
        let report = store.impulse("2025-03-01".into(), "2025-03-31".into(), options, MANILA.into()).unwrap();
        assert_eq!((report.auto_threshold_minor, report.threshold_minor), (10_000, 10_000));
        assert!(report.uses_default_tags);
        assert_eq!(report.tag_ids, report.default_tag_ids);
        assert_eq!(report.tag_ids.len(), 7);
        assert!(report.tag_ids.contains(&coffee) && report.tag_ids.contains(&snacks));
        assert_eq!((report.history_count, report.transaction_count), (13, 4));
        let current = report.current.as_ref().unwrap();
        assert_eq!(
            (current.month.as_str(), current.small_count, current.purchase_count, current.small_total_minor),
            ("2025-03", 2, 4, 13_000)
        );
        let previous = report.previous.as_ref().unwrap();
        assert_eq!((previous.month.as_str(), previous.small_count, previous.purchase_count), ("2025-02", 1, 9));
        assert!(matches!(report.trend, ImpulseTrendOut::Up));
        assert_eq!(report.trend_points, 39);
        assert_eq!(report.average_minor, 6_500);
        let top: Vec<(i64, i64, i64)> =
            report.top_tags.iter().map(|tag| (tag.tag_id, tag.count, tag.total_minor)).collect();
        assert_eq!(top, [(coffee, 1, 7_000), (snacks, 1, 6_000)]);
        assert_eq!((report.period_count, report.period_total_minor, report.untimed_count), (2, 13_000, 1));
        assert_eq!(report.weekdays.len(), 7);
        assert_eq!(report.heat.len(), 28);
        let timed: Vec<(u32, bool, i64)> = report
            .heat
            .iter()
            .filter(|cell| cell.count > 0)
            .map(|cell| (cell.iso_weekday, matches!(cell.part, ImpulseDayPartOut::Afternoon), cell.total_minor))
            .collect();
        assert_eq!(timed, [(2, true, 6_000)]);
        let rules = &report.rules;
        assert_eq!(
            (rules.percentile, rules.flat_band_pts, rules.day_part_end_hours.clone()),
            (35.0, 1.0, vec![6, 12, 18])
        );
        assert_eq!(
            (rules.step_minor, rules.floor_minor, rules.cap_minor, rules.fallback_minor),
            (5_000, 5_000, 100_000, 10_000)
        );

        let chosen = ImpulseOptionsInput { threshold_minor: Some(12_000), tag_ids: Some(vec![lunch, 999]) };
        let chosen = store.impulse("".into(), "".into(), chosen, MANILA.into()).unwrap();
        assert_eq!(
            (chosen.tag_ids.clone(), chosen.uses_default_tags, chosen.threshold_minor),
            (vec![lunch], false, 12_000)
        );
        assert_eq!(chosen.current.unwrap().small_count, 1);

        for zero in [0, -1] {
            let invalid = ImpulseOptionsInput { threshold_minor: Some(zero), tag_ids: None };
            let error = store.impulse("".into(), "".into(), invalid, MANILA.into()).err().unwrap();
            assert!(matches!(error, FfiError::Validation { code: ErrorCode::AmountNotPositive, .. }), "{zero}");
        }
        let unknown = ImpulseOptionsInput { threshold_minor: None, tag_ids: None };
        let error = store.impulse("".into(), "".into(), unknown, "Mars/Base".into()).err().unwrap();
        assert!(matches!(error, FfiError::Validation { code: ErrorCode::ZoneUnknown { .. }, .. }));
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn impulse_defaults_follow_a_renamed_or_deleted_tag_by_name_and_chosen_ids_drop_deleted_tags() {
        let (store, path, coffee, snacks, _) = impulse_store("impulse-defaults.db");
        let renamed = NewTagInput {
            id: None,
            name: "Kape".into(),
            color: "#8E5A3C".into(),
            category: "Food".into(),
            is_transfer: false,
        };
        store.update_tag(coffee, renamed).unwrap();
        let open = || ImpulseOptionsInput { threshold_minor: None, tag_ids: None };
        let report = store.impulse("".into(), "".into(), open(), MANILA.into()).unwrap();
        assert_eq!(report.default_tag_ids.len(), 6);
        assert!(!report.default_tag_ids.contains(&coffee));
        store.delete_tag(snacks).unwrap();
        let report = store.impulse("".into(), "".into(), open(), MANILA.into()).unwrap();
        assert_eq!(report.default_tag_ids.len(), 5);
        assert!(!report.default_tag_ids.contains(&snacks));
        let kept = ImpulseOptionsInput { threshold_minor: None, tag_ids: Some(vec![coffee, snacks]) };
        let report = store.impulse("".into(), "".into(), kept, MANILA.into()).unwrap();
        assert_eq!((report.tag_ids.clone(), report.uses_default_tags), (vec![coffee], false));
        drop(store);
        remove_if_present(&path);
    }

    #[test]
    fn impulse_settings_and_their_tag_ids_survive_a_backup_restore() {
        let (source, source_path, coffee, snacks, _) = impulse_store("impulse-snap-source.db");
        let key = "akon-money:impulse:settings:v1";
        let (low, high) = (coffee.min(snacks), coffee.max(snacks));
        let value = format!(r#"{{"threshold_minor":12000,"currency":"PHP","tag_ids":[{low},{high}]}}"#);
        source.put_app_state(key.into(), value.clone()).unwrap();
        let snapshot = tmp("impulse-snap-file.db");
        remove_if_present(&snapshot);
        source.snapshot_db(snapshot.to_string_lossy().into_owned()).unwrap();
        let (target, target_path) = new_store("impulse-snap-target.db");
        target.restore_db(snapshot.to_string_lossy().into_owned()).unwrap();
        let saved =
            target.list_app_state().unwrap().into_iter().find(|entry| entry.key == key).map(|entry| entry.value);
        assert_eq!(saved, Some(value));
        let options = ImpulseOptionsInput { threshold_minor: Some(12_000), tag_ids: Some(vec![low, high]) };
        let report = target.impulse("".into(), "".into(), options, MANILA.into()).unwrap();
        assert_eq!(report.tag_ids, vec![low, high]);
        assert_eq!(report.top_tags.iter().map(|tag| tag.name.as_str()).collect::<Vec<_>>(), ["coffee", "Snacks"]);
        drop(source);
        drop(target);
        remove_if_present(&source_path);
        remove_if_present(&target_path);
        remove_if_present(&snapshot);
    }
}
