pub type Day = (i32, u32, u32);

pub const SEED: u64 = 0x0A4B_0A4B_2026_1114;
pub const FIRST_DAY: Day = (2024, 11, 1);
pub const LAST_DAY: Day = (2026, 11, 14);
pub const VACATIONS: &[(Day, Day)] = &[((2025, 4, 14), (2025, 4, 20)), ((2026, 2, 2), (2026, 2, 6))];

pub const LOCAL_UTC_OFFSET_HOURS: i64 = 8;
pub const LOCAL_OFFSET_SUFFIX: &str = "+08:00";
pub const UTC_TIMESTAMP_FORMAT: &str = "%Y-%m-%dT%H:%M:%S%.3fZ";
pub const LOCAL_TIMESTAMP_FORMAT: &str = "%Y-%m-%dT%H:%M:%S";
pub const BARE_DATE_FORMAT: &str = "%Y-%m-%d";
pub const FIXED_TIMESTAMP: &str = "2026-11-14T00:00:00+00:00";

pub const PERCENT: u64 = 100;
pub const WHOLE_PESO_PERCENT: u64 = 80;
pub const UTC_FORMAT_PERCENT: u64 = 80;
pub const OFFSET_FORMAT_PERCENT: u64 = 15;
pub const MINOR_PER_PESO: u64 = 100;
pub const MINUTES_PER_HOUR: u64 = 60;
pub const SECONDS_PER_MINUTE: u64 = 60;
pub const MILLIS_PER_SECOND: u64 = 1_000;

pub const LIST_PAGE_SIZE: u32 = 200;
pub const CURRENT_SCHEMA_VERSION: i64 = 8;
pub const V7_SCHEMA_VERSION: i64 = 7;
pub const V6_SCHEMA_VERSION: i64 = 6;
pub const V5_SCHEMA_VERSION: i64 = 5;

pub const FIXTURES_DIR_FROM_CRATE: &str = "../../tests/fixtures";
pub const BUILD_DB_FILE: &str = ".synthetic-build.db";
pub const CURRENT_DB_FILE: &str = "synthetic-v8.db";
pub const V7_DB_FILE: &str = "synthetic-v7.db";
pub const V6_DB_FILE: &str = "synthetic-v6.db";
pub const V5_DB_FILE: &str = "synthetic-v5.db";
pub const EXPENSES_FILE: &str = "synthetic-expenses.json";
pub const TAGS_FILE: &str = "synthetic-tags.json";
pub const FRESH_DB_SUFFIX: &str = ".fresh";
pub const UUID_SEED: u64 = 0x0A4B_0A4B_0008_1225;
pub const SQLITE_SIDE_FILE_SUFFIXES: &[&str] = &["-wal", "-shm", "-journal"];

pub const CUSTOM_TAG_ID: i64 = 102;
pub const CUSTOM_TAG_NAME: &str = "Coffee";
pub const CUSTOM_TAG_COLOR: &str = "#A2845E";
pub const CUSTOM_TAG_CATEGORY: &str = "Food";

pub const APP_STATE_ROWS: &[(&str, &str)] = &[
    (
        "akon-money.categories",
        r#"["Food","Bills","Shopping","Investment","Health","Banking","Giving","Other","Custom","Travel"]"#,
    ),
    ("akon-money:income:v1", r#"{"before":"45000","now":"52000"}"#),
    (
        "akon-money:metrics:saved-scenarios:v1",
        r#"[{"name":"Less eating out","rules":[{"category":"Eating Out","type":"multiplier","value":0.5}]}]"#,
    ),
    (
        "akon-money:metrics:projection-store:v1",
        r#"[{"targetMonth":"2026-10","method":"weighted","central":38000,"low":33000,"high":43000,"savedAt":"2026-09-30T12:00:00.000Z"}]"#,
    ),
    ("akon-money:metrics:projection-method:v1", "trailing"),
    ("akon-money.showTransactionIds", "1"),
];
