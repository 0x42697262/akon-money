//! Fixed internal constants shared across the store.

/// Canonical bare calendar date, as stored in `spent_at` and `rate_date`.
pub const BARE_DATE_FORMAT: &str = "%Y-%m-%d";
/// Slash-separated bare date accepted on input and offered on CSV export.
pub const SLASH_DATE_FORMAT: &str = "%Y/%m/%d";
/// Bare date formats accepted for `spent_at`, in the order they are tried.
pub const ACCEPTED_BARE_DATE_FORMATS: [&str; 2] = [BARE_DATE_FORMAT, SLASH_DATE_FORMAT];

/// Years a `spent_at` may carry. `zone::DeviceZone::local_date` reads a value without an instant from
/// its first 10 characters (`YYYY-MM-DD`), so the year must have exactly four digits; instants are
/// held to the same years in UTC.
pub const MIN_SPENT_AT_YEAR: i32 = 0;
pub const MAX_SPENT_AT_YEAR: i32 = 9999;

/// Length of a strict ISO `YYYY-MM-DD` date, the only `rate_date` shape the app reads back.
pub const ISO_DATE_LENGTH: usize = 10;
/// Byte positions of the dashes in a strict ISO date.
pub const ISO_DATE_DASHES: [usize; 2] = [4, 7];

/// CSV header names shared by export and import.
pub const CSV_HEADER_ID: &str = "id";
pub const CSV_HEADER_AMOUNT_DISPLAY: &str = "amount_display";
pub const CSV_HEADER_AMOUNT_MINOR: &str = "amount_minor";
pub const CSV_HEADER_CURRENCY_CODE: &str = "currency_code";
pub const CSV_HEADER_CURRENCY_EXPONENT: &str = "currency_exponent";
pub const CSV_HEADER_NOTES: &str = "notes";
pub const CSV_HEADER_SPENT_AT: &str = "spent_at";
pub const CSV_HEADER_TAGS: &str = "tags";
pub const CSV_HEADER_EXCHANGE_RATE: &str = "exchange_rate";
pub const CSV_HEADER_RATE_SOURCE: &str = "rate_source";
pub const CSV_HEADER_RATE_DATE: &str = "rate_date";
pub const CSV_HEADER_MAIN_AMOUNT_MINOR: &str = "main_amount_minor";
/// The default header of a main amount written divided by the main currency's exponent.
pub const CSV_HEADER_MAIN_AMOUNT: &str = "main_amount";
pub const CSV_HEADER_MAIN_CURRENCY_CODE: &str = "main_currency_code";

/// UTF-8 byte order mark written before exported CSV text.
pub const UTF8_BOM: &[u8] = b"\xEF\xBB\xBF";
/// The byte order mark as it appears in decoded text.
pub const BOM_CHAR: char = '\u{FEFF}';

/// Smallest and largest page size `read::expenses::list` serves.
pub const MIN_PAGE_SIZE: u32 = 1;
pub const MAX_PAGE_SIZE: u32 = 200;

/// Base of the decimal amounts CSV import reads.
pub const DECIMAL_BASE: u64 = 10;

/// Largest currency exponent CSV import accepts.
pub const MAX_CURRENCY_EXPONENT: u32 = 18;

/// The single row `PRAGMA quick_check` returns for a healthy database.
pub const INTEGRITY_CHECK_OK: &str = "ok";
/// The pragma holding the schema version.
pub const USER_VERSION_PRAGMA: &str = "user_version";

/// Sign before a negative rendered amount, as Kotlin `formatMoney` writes it.
pub const DISPLAY_MINUS_SIGN: char = '\u{2212}';
/// Sign before a negative plain number in CSV export.
pub const CSV_MINUS_SIGN: char = '-';

/// The separators a CSV import recognizes in the header line, the first winning a tie.
pub const CSV_IMPORT_SEPARATORS: [char; 3] = [CSV_COMMA, CSV_SEMICOLON, CSV_TAB];

/// The CSV export separators.
pub const CSV_COMMA: char = ',';
pub const CSV_SEMICOLON: char = ';';
pub const CSV_TAB: char = '\t';

/// How many expense rows the CSV export preview shows under the header.
pub const CSV_PREVIEW_ROWS: usize = 3;

/// Digits per thousands group in rendered amounts.
pub const THOUSANDS_GROUP_SIZE: usize = 3;
