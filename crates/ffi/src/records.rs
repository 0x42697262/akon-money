use analytics::normalize::LocalZone;
use store::models;

#[derive(uniffi::Record)]
pub struct TagUsageOut {
    pub tag_id: i64,
    pub uses: i64,
}

impl From<models::TagUsage> for TagUsageOut {
    fn from(usage: models::TagUsage) -> Self {
        Self { tag_id: usage.tag_id, uses: usage.uses as i64 }
    }
}

#[derive(uniffi::Record)]
pub struct TagOut {
    pub id: i64,
    pub name: String,
    pub color: String,
    pub category: String,
    pub is_transfer: bool,
}

impl From<models::Tag> for TagOut {
    fn from(tag: models::Tag) -> Self {
        Self { id: tag.id, name: tag.name, color: tag.color, category: tag.category, is_transfer: tag.is_transfer }
    }
}

#[derive(uniffi::Record)]
pub struct ExpenseRecordOut {
    pub id: i64,
    pub amount_minor: i64,
    pub currency_code: String,
    pub currency_exponent: i64,
    pub notes: String,
    pub spent_at: String,
    pub spent_on: String,
    pub created_at: String,
    pub updated_at: String,
    pub tags: Vec<TagOut>,
    pub amount_display: String,
    pub main_amount_minor: i64,
    pub main_currency_code: String,
    pub main_amount_display: String,
    pub exchange_rate: String,
    pub rate_source: String,
    pub rate_date: String,
    /// Positive and in another main currency than the setting's (§7.5): left out of every
    /// main-currency sum until this device rebases it.
    #[uniffi(default = false)]
    pub pending_rebase: bool,
}

impl ExpenseRecordOut {
    /// `record` with `spent_on` set to the date its `spent_at` falls on in `zone` (empty if unreadable).
    pub fn in_zone(record: models::ExpenseRecord, zone: &LocalZone, main_currency_code: &str) -> Self {
        let pending_rebase = analytics::normalize::is_pending_rebase(
            u64::try_from(record.amount_minor).unwrap_or_default(),
            Some(&record.main_currency_code),
            main_currency_code,
        );
        let spent_on = zone.local_date_key(&record.spent_at).unwrap_or_default();
        Self {
            id: record.id,
            amount_minor: record.amount_minor,
            currency_code: record.currency_code,
            currency_exponent: record.currency_exponent as i64,
            notes: record.notes,
            spent_at: record.spent_at,
            spent_on,
            created_at: record.created_at,
            updated_at: record.updated_at,
            tags: record.tags.into_iter().map(TagOut::from).collect(),
            amount_display: record.amount_display,
            main_amount_minor: record.main_amount_minor,
            main_currency_code: record.main_currency_code,
            main_amount_display: record.main_amount_display,
            exchange_rate: record.exchange_rate,
            rate_source: record.rate_source,
            rate_date: record.rate_date,
            pending_rebase,
        }
    }
}

#[derive(uniffi::Record)]
pub struct NewExpenseInput {
    pub amount_minor: i64,
    pub notes: String,
    pub spent_at: String,
    pub tag_ids: Vec<i64>,
    pub currency_code: Option<String>,
    pub rate: Option<RateInputRecord>,
}

#[derive(uniffi::Enum, Clone, Copy)]
pub enum RateSourceInput {
    Same,
    Ecb,
    EcbProvisional,
    Manual,
}

impl From<RateSourceInput> for models::RateSource {
    fn from(input: RateSourceInput) -> Self {
        match input {
            RateSourceInput::Same => models::RateSource::Same,
            RateSourceInput::Ecb => models::RateSource::Ecb,
            RateSourceInput::EcbProvisional => models::RateSource::EcbProvisional,
            RateSourceInput::Manual => models::RateSource::Manual,
        }
    }
}

#[derive(uniffi::Record, Clone)]
pub struct RateInputRecord {
    pub rate: String,
    pub source: RateSourceInput,
    pub date: String,
}

impl From<RateInputRecord> for models::RateInput {
    fn from(input: RateInputRecord) -> Self {
        Self { rate: input.rate, source: input.source.into(), date: input.date }
    }
}

#[derive(uniffi::Record)]
pub struct CurrencyOut {
    pub code: String,
    pub symbol: String,
    pub exponent: i64,
    pub online_rates: bool,
}

impl From<&store::currency::Currency> for CurrencyOut {
    fn from(currency: &store::currency::Currency) -> Self {
        Self {
            code: currency.code.into(),
            symbol: currency.symbol.into(),
            exponent: i64::from(currency.exponent),
            online_rates: currency.online_rates,
        }
    }
}

#[derive(uniffi::Record, Debug, Clone, PartialEq, Eq)]
pub struct RateNeedOut {
    pub from_code: String,
    pub rate_date: String,
}

impl From<models::RateNeed> for RateNeedOut {
    fn from(need: models::RateNeed) -> Self {
        Self { from_code: need.from_code, rate_date: need.rate_date }
    }
}

#[derive(uniffi::Record)]
pub struct StoredRateOut {
    pub from_code: String,
    pub to_code: String,
    pub rate_date: String,
    pub rate: String,
    pub source: String,
}

impl From<models::StoredRate> for StoredRateOut {
    fn from(rate: models::StoredRate) -> Self {
        Self {
            from_code: rate.from_code,
            to_code: rate.to_code,
            rate_date: rate.rate_date,
            rate: rate.rate,
            source: rate.source,
        }
    }
}

#[derive(uniffi::Record)]
pub struct CurrencyRateInput {
    pub from_code: String,
    pub rate: RateInputRecord,
}

impl From<NewExpenseInput> for models::NewExpense {
    fn from(input: NewExpenseInput) -> Self {
        Self {
            amount_minor: input.amount_minor.max(0) as u64,
            notes: input.notes,
            spent_at: input.spent_at,
            tag_ids: input.tag_ids,
            currency_code: input.currency_code,
            rate: input.rate.map(models::RateInput::from),
        }
    }
}

#[derive(uniffi::Enum)]
pub enum SortInput {
    Newest,
    Oldest,
    HighestAmount,
    LowestAmount,
}

impl From<SortInput> for models::Sort {
    fn from(input: SortInput) -> Self {
        match input {
            SortInput::Newest => models::Sort::Newest,
            SortInput::Oldest => models::Sort::Oldest,
            SortInput::HighestAmount => models::Sort::HighestAmount,
            SortInput::LowestAmount => models::Sort::LowestAmount,
        }
    }
}

#[derive(uniffi::Record)]
pub struct ExpenseQueryInput {
    pub search: Option<String>,
    pub tag_ids: Vec<i64>,
    pub exclude_tag_ids: Vec<i64>,
    pub from: Option<String>,
    pub to: Option<String>,
    pub min_amount_minor: Option<i64>,
    pub max_amount_minor: Option<i64>,
    pub weekdays: Vec<i32>,
    pub sort: SortInput,
    pub page: i64,
    pub page_size: i64,
}

impl From<ExpenseQueryInput> for models::ExpenseQuery {
    fn from(input: ExpenseQueryInput) -> Self {
        Self {
            search: input.search,
            tag_ids: input.tag_ids,
            exclude_tag_ids: input.exclude_tag_ids,
            from: input.from,
            to: input.to,
            min_amount_minor: input.min_amount_minor.map(|value| value.max(0) as u64),
            max_amount_minor: input.max_amount_minor.map(|value| value.max(0) as u64),
            weekdays: input.weekdays.into_iter().filter_map(|day| u8::try_from(day).ok()).collect(),
            sort: input.sort.into(),
            page: input.page.max(0) as u32,
            page_size: input.page_size.max(0) as u32,
        }
    }
}

#[derive(uniffi::Record)]
pub struct DaySummaryOut {
    pub date: String,
    pub spent_minor: i64,
    pub count: i64,
    pub transfer_count: i64,
    pub transfer_minor: i64,
    pub recurring_minor: i64,
}

impl From<models::DaySummary> for DaySummaryOut {
    fn from(day: models::DaySummary) -> Self {
        Self {
            date: day.date,
            spent_minor: day.spent_minor as i64,
            count: i64::from(day.count),
            transfer_count: i64::from(day.transfer_count),
            transfer_minor: day.transfer_minor as i64,
            recurring_minor: day.recurring_minor as i64,
        }
    }
}

#[derive(uniffi::Record)]
pub struct ExpensePageOut {
    pub items: Vec<ExpenseRecordOut>,
    pub total: i64,
    pub page: i64,
    pub page_size: i64,
}

impl ExpensePageOut {
    /// `page` with each record's `spent_on` read in `zone`.
    pub fn in_zone(page: models::Page<models::ExpenseRecord>, zone: &LocalZone, main_currency_code: &str) -> Self {
        Self {
            items: page
                .items
                .into_iter()
                .map(|record| ExpenseRecordOut::in_zone(record, zone, main_currency_code))
                .collect(),
            total: page.total as i64,
            page: page.page as i64,
            page_size: page.page_size as i64,
        }
    }
}

#[derive(uniffi::Record)]
pub struct NewTagInput {
    pub id: Option<i64>,
    pub name: String,
    pub color: String,
    pub category: String,
    pub is_transfer: bool,
}

impl From<NewTagInput> for models::NewTag {
    fn from(input: NewTagInput) -> Self {
        Self {
            id: input.id,
            name: input.name,
            color: input.color,
            category: input.category,
            is_transfer: input.is_transfer,
        }
    }
}

#[derive(uniffi::Record)]
pub struct AppStateEntryOut {
    pub key: String,
    pub version: i64,
    pub value: String,
    pub updated_at: String,
}

impl From<models::AppStateEntry> for AppStateEntryOut {
    fn from(entry: models::AppStateEntry) -> Self {
        Self { key: entry.key, version: entry.version, value: entry.value, updated_at: entry.updated_at }
    }
}

#[derive(uniffi::Record)]
pub struct DbStatsOut {
    pub size_bytes: i64,
    pub expense_count: i64,
    pub tag_count: i64,
}

impl From<models::DbStats> for DbStatsOut {
    fn from(stats: models::DbStats) -> Self {
        Self {
            size_bytes: stats.size_bytes as i64,
            expense_count: stats.expense_count as i64,
            tag_count: stats.tag_count as i64,
        }
    }
}

#[derive(uniffi::Record)]
pub struct BackupSummaryOut {
    pub expense_count: i64,
    pub tag_count: i64,
    pub schema_version: i64,
}

impl From<models::BackupSummary> for BackupSummaryOut {
    fn from(summary: models::BackupSummary) -> Self {
        Self {
            expense_count: summary.expense_count as i64,
            tag_count: summary.tag_count as i64,
            schema_version: summary.schema_version,
        }
    }
}

/// An expense that needs a date, with the `spent_at` text it was saved with.
#[derive(uniffi::Record)]
pub struct UndatedExpenseOut {
    pub id: i64,
    pub amount_display: String,
    pub currency_code: String,
    pub notes: String,
    pub spent_at: String,
    pub tags: Vec<TagOut>,
}

impl From<models::ExpenseRecord> for UndatedExpenseOut {
    fn from(record: models::ExpenseRecord) -> Self {
        Self {
            id: record.id,
            amount_display: record.amount_display,
            currency_code: record.currency_code,
            notes: record.notes,
            spent_at: record.spent_at,
            tags: record.tags.into_iter().map(TagOut::from).collect(),
        }
    }
}

/// What a restore changed on the way in.
#[derive(uniffi::Record)]
pub struct RestoreOutcomeOut {
    pub repaired_dates: i64,
}

impl From<models::RestoreOutcome> for RestoreOutcomeOut {
    fn from(outcome: models::RestoreOutcome) -> Self {
        Self { repaired_dates: i64::try_from(outcome.repaired_dates).unwrap_or(i64::MAX) }
    }
}

#[derive(uniffi::Enum)]
pub enum CsvColumnKeyInput {
    Id,
    AmountDisplay,
    AmountMinor,
    CurrencyCode,
    CurrencyExponent,
    Notes,
    SpentAt,
    Tags,
    ExchangeRate,
    RateSource,
    RateDate,
    MainAmountMinor,
    MainCurrencyCode,
}

impl From<CsvColumnKeyInput> for models::CsvColumnKey {
    fn from(input: CsvColumnKeyInput) -> Self {
        match input {
            CsvColumnKeyInput::Id => models::CsvColumnKey::Id,
            CsvColumnKeyInput::AmountDisplay => models::CsvColumnKey::AmountDisplay,
            CsvColumnKeyInput::AmountMinor => models::CsvColumnKey::AmountMinor,
            CsvColumnKeyInput::CurrencyCode => models::CsvColumnKey::CurrencyCode,
            CsvColumnKeyInput::CurrencyExponent => models::CsvColumnKey::CurrencyExponent,
            CsvColumnKeyInput::Notes => models::CsvColumnKey::Notes,
            CsvColumnKeyInput::SpentAt => models::CsvColumnKey::SpentAt,
            CsvColumnKeyInput::Tags => models::CsvColumnKey::Tags,
            CsvColumnKeyInput::ExchangeRate => models::CsvColumnKey::ExchangeRate,
            CsvColumnKeyInput::RateSource => models::CsvColumnKey::RateSource,
            CsvColumnKeyInput::RateDate => models::CsvColumnKey::RateDate,
            CsvColumnKeyInput::MainAmountMinor => models::CsvColumnKey::MainAmountMinor,
            CsvColumnKeyInput::MainCurrencyCode => models::CsvColumnKey::MainCurrencyCode,
        }
    }
}

impl From<models::CsvColumnKey> for CsvColumnKeyInput {
    fn from(key: models::CsvColumnKey) -> Self {
        match key {
            models::CsvColumnKey::Id => CsvColumnKeyInput::Id,
            models::CsvColumnKey::AmountDisplay => CsvColumnKeyInput::AmountDisplay,
            models::CsvColumnKey::AmountMinor => CsvColumnKeyInput::AmountMinor,
            models::CsvColumnKey::CurrencyCode => CsvColumnKeyInput::CurrencyCode,
            models::CsvColumnKey::CurrencyExponent => CsvColumnKeyInput::CurrencyExponent,
            models::CsvColumnKey::Notes => CsvColumnKeyInput::Notes,
            models::CsvColumnKey::SpentAt => CsvColumnKeyInput::SpentAt,
            models::CsvColumnKey::Tags => CsvColumnKeyInput::Tags,
            models::CsvColumnKey::ExchangeRate => CsvColumnKeyInput::ExchangeRate,
            models::CsvColumnKey::RateSource => CsvColumnKeyInput::RateSource,
            models::CsvColumnKey::RateDate => CsvColumnKeyInput::RateDate,
            models::CsvColumnKey::MainAmountMinor => CsvColumnKeyInput::MainAmountMinor,
            models::CsvColumnKey::MainCurrencyCode => CsvColumnKeyInput::MainCurrencyCode,
        }
    }
}

#[derive(uniffi::Record)]
pub struct CsvColumnConfigOut {
    pub key: CsvColumnKeyInput,
    pub header: String,
    pub tags_as_ids: bool,
    pub amount_minor_divided: bool,
    pub spent_at_date_only: bool,
    pub main_amount_divided: bool,
}

impl From<models::CsvColumnConfig> for CsvColumnConfigOut {
    fn from(config: models::CsvColumnConfig) -> Self {
        Self {
            key: config.key.into(),
            header: config.header,
            tags_as_ids: config.tags_as_ids,
            amount_minor_divided: config.amount_minor_divided,
            spent_at_date_only: config.spent_at_date_only,
            main_amount_divided: config.main_amount_divided,
        }
    }
}

impl From<CsvColumnConfigOut> for models::CsvColumnConfig {
    fn from(config: CsvColumnConfigOut) -> Self {
        Self {
            key: config.key.into(),
            header: config.header,
            tags_as_ids: config.tags_as_ids,
            amount_minor_divided: config.amount_minor_divided,
            spent_at_date_only: config.spent_at_date_only,
            main_amount_divided: config.main_amount_divided,
        }
    }
}

#[derive(uniffi::Record)]
pub struct CsvExportFilterInput {
    pub from: Option<String>,
    pub to: Option<String>,
    pub include_tag_ids: Vec<i64>,
    pub exclude_tag_ids: Vec<i64>,
    pub currency_code: Option<String>,
}

#[derive(uniffi::Enum, Clone, Copy)]
pub enum CsvSeparatorInput {
    Comma,
    Semicolon,
    Tab,
}

impl From<CsvSeparatorInput> for models::CsvSeparator {
    fn from(input: CsvSeparatorInput) -> Self {
        match input {
            CsvSeparatorInput::Comma => models::CsvSeparator::Comma,
            CsvSeparatorInput::Semicolon => models::CsvSeparator::Semicolon,
            CsvSeparatorInput::Tab => models::CsvSeparator::Tab,
        }
    }
}

#[derive(uniffi::Record)]
pub struct CsvExportSummaryOut {
    pub preview: String,
    pub row_count: u64,
    pub size_bytes: u64,
    pub currencies: Vec<String>,
}

impl From<models::CsvExportSummary> for CsvExportSummaryOut {
    fn from(summary: models::CsvExportSummary) -> Self {
        Self {
            preview: summary.preview,
            row_count: summary.row_count,
            size_bytes: summary.size_bytes,
            currencies: summary.currencies,
        }
    }
}

#[derive(uniffi::Enum)]
pub enum GroupByInput {
    Category,
    Tag,
}

#[derive(uniffi::Record)]
pub struct DateRangeInput {
    pub from: String,
    pub to: String,
}

#[derive(uniffi::Record)]
pub struct DrillPartInput {
    pub filter: DrillFilterInput,
    pub from: String,
    pub to: String,
}

#[derive(uniffi::Enum)]
pub enum DrillFilterInput {
    Group { by: GroupByInput, name: String },
    Weekday { day: i32 },
    Month { month: String },
    Tier { label: String },
}

impl From<DrillFilterInput> for analytics::drill_down::DrillFilter {
    fn from(input: DrillFilterInput) -> Self {
        match input {
            DrillFilterInput::Group { by, name } => Self::Group { by: by.into(), name },
            DrillFilterInput::Weekday { day } => Self::Weekday(u32::try_from(day).unwrap_or_default()),
            DrillFilterInput::Month { month } => Self::Month(month),
            DrillFilterInput::Tier { label } => Self::Tier(label),
        }
    }
}

impl From<GroupByInput> for analytics::overview::GroupBy {
    fn from(input: GroupByInput) -> Self {
        match input {
            GroupByInput::Category => analytics::overview::GroupBy::Category,
            GroupByInput::Tag => analytics::overview::GroupBy::Tag,
        }
    }
}

#[derive(uniffi::Record)]
pub struct CsvImportOut {
    pub imported: i64,
    pub created_tags: i64,
}

impl From<store::write::csv_import::CsvImportSummary> for CsvImportOut {
    fn from(summary: store::write::csv_import::CsvImportSummary) -> Self {
        Self { imported: summary.imported as i64, created_tags: summary.created_tags as i64 }
    }
}
