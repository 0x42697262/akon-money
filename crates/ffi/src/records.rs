use store::models;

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
        Self {
            id: tag.id,
            name: tag.name,
            color: tag.color,
            category: tag.category,
            is_transfer: tag.is_transfer,
        }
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
    pub created_at: String,
    pub updated_at: String,
    pub tags: Vec<TagOut>,
    pub amount_display: String,
}

impl From<models::ExpenseRecord> for ExpenseRecordOut {
    fn from(record: models::ExpenseRecord) -> Self {
        Self {
            id: record.id,
            amount_minor: record.amount_minor as i64,
            currency_code: record.currency_code,
            currency_exponent: record.currency_exponent as i64,
            notes: record.notes,
            spent_at: record.spent_at,
            created_at: record.created_at,
            updated_at: record.updated_at,
            tags: record.tags.into_iter().map(TagOut::from).collect(),
            amount_display: record.amount_display,
        }
    }
}

#[derive(uniffi::Record)]
pub struct NewExpenseInput {
    pub amount_minor: i64,
    pub notes: String,
    pub spent_at: String,
    pub tag_ids: Vec<i64>,
}

impl From<NewExpenseInput> for models::NewExpense {
    fn from(input: NewExpenseInput) -> Self {
        Self {
            amount_minor: input.amount_minor.max(0) as u64,
            notes: input.notes,
            spent_at: input.spent_at,
            tag_ids: input.tag_ids,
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
            sort: input.sort.into(),
            page: input.page.max(0) as u32,
            page_size: input.page_size.max(0) as u32,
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

impl From<models::Page<models::ExpenseRecord>> for ExpensePageOut {
    fn from(page: models::Page<models::ExpenseRecord>) -> Self {
        Self {
            items: page.items.into_iter().map(ExpenseRecordOut::from).collect(),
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
}

impl From<models::CsvColumnConfig> for CsvColumnConfigOut {
    fn from(config: models::CsvColumnConfig) -> Self {
        Self {
            key: config.key.into(),
            header: config.header,
            tags_as_ids: config.tags_as_ids,
            amount_minor_divided: config.amount_minor_divided,
            spent_at_date_only: config.spent_at_date_only,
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
        }
    }
}

#[derive(uniffi::Enum)]
pub enum GroupByInput {
    Category,
    Tag,
}

impl From<GroupByInput> for analytics::overview::GroupBy {
    fn from(input: GroupByInput) -> Self {
        match input {
            GroupByInput::Category => analytics::overview::GroupBy::Category,
            GroupByInput::Tag => analytics::overview::GroupBy::Tag,
        }
    }
}
