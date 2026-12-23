use chrono::{DateTime, Datelike, Duration, NaiveDate, NaiveDateTime, NaiveTime, Utc, Weekday};
use rusqlite::{params, Connection};
use store::models::{NewExpense, NewTag};

use crate::constants::{
    Day, APP_STATE_ROWS, BARE_DATE_FORMAT, CUSTOM_TAG_CATEGORY, CUSTOM_TAG_COLOR, CUSTOM_TAG_ID, CUSTOM_TAG_NAME,
    FIRST_DAY, FIXED_TIMESTAMP, LAST_DAY, LOCAL_OFFSET_SUFFIX, LOCAL_TIMESTAMP_FORMAT, LOCAL_UTC_OFFSET_HOURS,
    MILLIS_PER_SECOND, MINOR_PER_PESO, MINUTES_PER_HOUR, OFFSET_FORMAT_PERCENT, PERCENT, SECONDS_PER_MINUTE, SEED,
    UTC_FORMAT_PERCENT, UTC_TIMESTAMP_FORMAT, VACATIONS, WHOLE_PESO_PERCENT,
};
use crate::error::FixtureError;
use crate::output::Summary;
use crate::rng::SplitMix64;

const DAILY_FOOD: i64 = 0;
const GROCERY: i64 = 1;
const SNACKS: i64 = 2;
const EATING_OUT: i64 = 3;
const RENT: i64 = 10;
const WATER: i64 = 11;
const ELECTRICITY: i64 = 12;
const TRANSPORT: i64 = 14;
const INTERNET: i64 = 15;
const MEDICINE: i64 = 17;
const GIFTS: i64 = 21;
const GADGETS: i64 = 23;
const CLOTHES: i64 = 24;
const FUN: i64 = 26;
const DATE_NIGHT: i64 = 27;
const SUBSCRIPTIONS: i64 = 28;
const HEALTH: i64 = 50;
const SAVINGS: i64 = 72;
const BANK_FEE: i64 = 79;
const LENT: i64 = 93;
const COFFEE: i64 = CUSTOM_TAG_ID;

const MONTHS_PER_YEAR: i64 = 12;
const ALL_MONTHS: &[u32] = &[];
const DECEMBER: &[u32] = &[12];
const SUMMER: &[u32] = &[4, 5];
const NOT_SUMMER: &[u32] = &[1, 2, 3, 6, 7, 8, 9, 10, 11, 12];
const CHECKUP_MONTHS: &[u32] = &[2, 8];
const GADGET_DAYS: &[Day] = &[(2025, 3, 8), (2025, 9, 20), (2026, 6, 13)];

#[derive(Clone, Copy)]
enum When {
    EveryDay,
    Weekdays,
    On(Weekday),
    DayOfMonth(u32),
    OnDates(&'static [Day]),
}

struct Rule {
    tags: &'static [i64],
    when: When,
    months: &'static [u32],
    chance: u64,
    pesos: (u64, u64),
    centavos: bool,
    growth_percent_per_month: u64,
    hours: (u64, u64),
    notes: &'static [&'static str],
    during_vacation: bool,
}

const RULES: &[Rule] = &[
    Rule {
        tags: &[DAILY_FOOD],
        when: When::EveryDay,
        months: ALL_MONTHS,
        chance: 85,
        pesos: (60, 250),
        centavos: true,
        growth_percent_per_month: 0,
        hours: (6, 13),
        notes: &["Jollibee lunch", "Carinderia", "Breakfast", "Siomai rice", "Tapsilog", ""],
        during_vacation: false,
    },
    Rule {
        tags: &[DAILY_FOOD],
        when: When::EveryDay,
        months: ALL_MONTHS,
        chance: 45,
        pesos: (80, 300),
        centavos: true,
        growth_percent_per_month: 0,
        hours: (18, 21),
        notes: &["Dinner", "Mang Inasal", "Lugaw", ""],
        during_vacation: false,
    },
    Rule {
        tags: &[COFFEE],
        when: When::Weekdays,
        months: ALL_MONTHS,
        chance: 40,
        pesos: (80, 180),
        centavos: false,
        growth_percent_per_month: 3,
        hours: (7, 10),
        notes: &["7-Eleven coffee", "Starbucks", "Kopi"],
        during_vacation: false,
    },
    Rule {
        tags: &[TRANSPORT],
        when: When::Weekdays,
        months: ALL_MONTHS,
        chance: 75,
        pesos: (50, 300),
        centavos: false,
        growth_percent_per_month: 0,
        hours: (7, 9),
        notes: &["Grab to office", "Jeepney", "MRT load", "Angkas"],
        during_vacation: false,
    },
    Rule {
        tags: &[SNACKS],
        when: When::EveryDay,
        months: ALL_MONTHS,
        chance: 20,
        pesos: (30, 120),
        centavos: true,
        growth_percent_per_month: 0,
        hours: (14, 17),
        notes: &["Merienda", "Chips", ""],
        during_vacation: false,
    },
    Rule {
        tags: &[GROCERY],
        when: When::On(Weekday::Sat),
        months: ALL_MONTHS,
        chance: 95,
        pesos: (900, 2_500),
        centavos: true,
        growth_percent_per_month: 2,
        hours: (10, 18),
        notes: &["SM Supermarket", "Puregold", "Palengke"],
        during_vacation: false,
    },
    Rule {
        tags: &[EATING_OUT, DATE_NIGHT],
        when: When::On(Weekday::Fri),
        months: ALL_MONTHS,
        chance: 50,
        pesos: (600, 2_000),
        centavos: true,
        growth_percent_per_month: 0,
        hours: (18, 22),
        notes: &["Dinner date", "Samgyup"],
        during_vacation: false,
    },
    Rule {
        tags: &[FUN],
        when: When::On(Weekday::Sat),
        months: ALL_MONTHS,
        chance: 30,
        pesos: (300, 1_500),
        centavos: false,
        growth_percent_per_month: 0,
        hours: (20, 23),
        notes: &["Arcade", "Karaoke", "Movies"],
        during_vacation: false,
    },
    Rule {
        tags: &[RENT],
        when: When::DayOfMonth(1),
        months: ALL_MONTHS,
        chance: 100,
        pesos: (12_000, 12_000),
        centavos: false,
        growth_percent_per_month: 0,
        hours: (9, 10),
        notes: &["Rent"],
        during_vacation: true,
    },
    Rule {
        tags: &[ELECTRICITY],
        when: When::DayOfMonth(5),
        months: NOT_SUMMER,
        chance: 100,
        pesos: (1_800, 2_600),
        centavos: true,
        growth_percent_per_month: 0,
        hours: (9, 12),
        notes: &["Meralco"],
        during_vacation: true,
    },
    Rule {
        tags: &[ELECTRICITY],
        when: When::DayOfMonth(5),
        months: SUMMER,
        chance: 100,
        pesos: (3_500, 4_200),
        centavos: true,
        growth_percent_per_month: 0,
        hours: (9, 12),
        notes: &["Meralco"],
        during_vacation: true,
    },
    Rule {
        tags: &[WATER],
        when: When::DayOfMonth(7),
        months: ALL_MONTHS,
        chance: 100,
        pesos: (300, 600),
        centavos: true,
        growth_percent_per_month: 0,
        hours: (9, 12),
        notes: &["Maynilad"],
        during_vacation: true,
    },
    Rule {
        tags: &[INTERNET],
        when: When::DayOfMonth(10),
        months: ALL_MONTHS,
        chance: 100,
        pesos: (1_699, 1_699),
        centavos: false,
        growth_percent_per_month: 0,
        hours: (9, 12),
        notes: &["PLDT Fiber"],
        during_vacation: true,
    },
    Rule {
        tags: &[SUBSCRIPTIONS],
        when: When::DayOfMonth(15),
        months: ALL_MONTHS,
        chance: 100,
        pesos: (549, 549),
        centavos: false,
        growth_percent_per_month: 0,
        hours: (0, 1),
        notes: &["Netflix"],
        during_vacation: true,
    },
    Rule {
        tags: &[SAVINGS],
        when: When::DayOfMonth(25),
        months: ALL_MONTHS,
        chance: 100,
        pesos: (5_000, 5_000),
        centavos: false,
        growth_percent_per_month: 0,
        hours: (12, 13),
        notes: &["To GCash savings"],
        during_vacation: true,
    },
    Rule {
        tags: &[BANK_FEE],
        when: When::EveryDay,
        months: ALL_MONTHS,
        chance: 3,
        pesos: (15, 25),
        centavos: false,
        growth_percent_per_month: 0,
        hours: (10, 16),
        notes: &["InstaPay fee"],
        during_vacation: true,
    },
    Rule {
        tags: &[DAILY_FOOD, LENT],
        when: When::EveryDay,
        months: ALL_MONTHS,
        chance: 2,
        pesos: (100, 500),
        centavos: false,
        growth_percent_per_month: 0,
        hours: (11, 13),
        notes: &["Paid for a friend's lunch"],
        during_vacation: false,
    },
    Rule {
        tags: &[GADGETS],
        when: When::OnDates(GADGET_DAYS),
        months: ALL_MONTHS,
        chance: 100,
        pesos: (15_000, 35_000),
        centavos: false,
        growth_percent_per_month: 0,
        hours: (13, 17),
        notes: &["New phone", "Laptop", "Headphones"],
        during_vacation: true,
    },
    Rule {
        tags: &[CLOTHES],
        when: When::EveryDay,
        months: ALL_MONTHS,
        chance: 3,
        pesos: (500, 3_000),
        centavos: true,
        growth_percent_per_month: 0,
        hours: (13, 23),
        notes: &["Uniqlo", "Shopee haul"],
        during_vacation: false,
    },
    Rule {
        tags: &[CLOTHES],
        when: When::EveryDay,
        months: DECEMBER,
        chance: 10,
        pesos: (500, 3_000),
        centavos: true,
        growth_percent_per_month: 0,
        hours: (13, 23),
        notes: &["Holiday outfit"],
        during_vacation: false,
    },
    Rule {
        tags: &[GIFTS],
        when: When::EveryDay,
        months: DECEMBER,
        chance: 30,
        pesos: (500, 2_500),
        centavos: true,
        growth_percent_per_month: 0,
        hours: (12, 20),
        notes: &["Christmas gift", "Exchange gift"],
        during_vacation: false,
    },
    Rule {
        tags: &[MEDICINE],
        when: When::EveryDay,
        months: ALL_MONTHS,
        chance: 4,
        pesos: (100, 800),
        centavos: true,
        growth_percent_per_month: 0,
        hours: (9, 20),
        notes: &["Mercury Drug", "Vitamins"],
        during_vacation: true,
    },
    Rule {
        tags: &[HEALTH],
        when: When::DayOfMonth(20),
        months: CHECKUP_MONTHS,
        chance: 100,
        pesos: (1_500, 3_000),
        centavos: false,
        growth_percent_per_month: 0,
        hours: (9, 11),
        notes: &["Dental checkup"],
        during_vacation: true,
    },
    Rule {
        tags: &[],
        when: When::EveryDay,
        months: ALL_MONTHS,
        chance: 1,
        pesos: (50, 500),
        centavos: false,
        growth_percent_per_month: 0,
        hours: (10, 20),
        notes: &["Misc", ""],
        during_vacation: false,
    },
];

struct Planned {
    local: NaiveDateTime,
    expense: NewExpense,
}

pub fn fixed_now() -> Result<DateTime<Utc>, FixtureError> {
    Ok(FIXED_TIMESTAMP.parse()?)
}

pub fn populate(conn: &mut Connection) -> Result<Summary, FixtureError> {
    let now = fixed_now()?;
    store::write::tags::create(
        conn,
        &NewTag {
            id: Some(CUSTOM_TAG_ID),
            name: CUSTOM_TAG_NAME.into(),
            color: CUSTOM_TAG_COLOR.into(),
            category: CUSTOM_TAG_CATEGORY.into(),
            is_transfer: false,
        },
        now,
    )?;

    let mut rng = SplitMix64::new(SEED);
    let first = date(FIRST_DAY)?;
    let last = date(LAST_DAY)?;
    let mut expenses = 0;
    for day in first.iter_days().take_while(|day| *day <= last) {
        let months_since_start = months_between(first, day);
        let mut planned: Vec<Planned> =
            RULES.iter().filter_map(|rule| plan(rule, day, months_since_start, &mut rng)).collect();
        planned.sort_by_key(|item| item.local);
        for item in planned {
            store::write::expenses::create(conn, &item.expense, now)?;
            expenses += 1;
        }
    }

    for (key, value) in APP_STATE_ROWS {
        store::write::app_state::put(conn, key, value, now)?;
    }
    conn.execute_batch(&format!(
        "UPDATE expenses SET created_at = '{FIXED_TIMESTAMP}', updated_at = '{FIXED_TIMESTAMP}';
         UPDATE tags SET created_at = '{FIXED_TIMESTAMP}', updated_at = '{FIXED_TIMESTAMP}';
         UPDATE app_state SET updated_at = '{FIXED_TIMESTAMP}';"
    ))?;

    let tags: i64 = conn.query_row("SELECT COUNT(*) FROM tags", params![], |row| row.get(0))?;
    Ok(Summary { expenses, tags: tags as usize, app_state: APP_STATE_ROWS.len() })
}

fn plan(rule: &Rule, day: NaiveDate, months_since_start: u64, rng: &mut SplitMix64) -> Option<Planned> {
    if !matches(rule, day) {
        return None;
    }
    if !rng.chance(rule.chance) {
        return None;
    }
    let base_pesos = rng.between(rule.pesos.0, rule.pesos.1);
    let grown_pesos = base_pesos * (PERCENT + rule.growth_percent_per_month * months_since_start) / PERCENT;
    let whole = !rule.centavos || rng.chance(WHOLE_PESO_PERCENT);
    let centavos = if whole { 0 } else { rng.below(MINOR_PER_PESO) };
    let local = local_time(day, rule.hours, rng);
    let spent_at = spent_at(local, rng);
    let notes = rng.pick(rule.notes).to_string();
    Some(Planned {
        local,
        expense: NewExpense {
            amount_minor: grown_pesos * MINOR_PER_PESO + centavos,
            notes,
            spent_at,
            tag_ids: rule.tags.to_vec(),
            ..Default::default()
        },
    })
}

fn matches(rule: &Rule, day: NaiveDate) -> bool {
    if !rule.months.is_empty() && !rule.months.contains(&day.month()) {
        return false;
    }
    if !rule.during_vacation && on_vacation(day) {
        return false;
    }
    match rule.when {
        When::EveryDay => true,
        When::Weekdays => !matches!(day.weekday(), Weekday::Sat | Weekday::Sun),
        When::On(weekday) => day.weekday() == weekday,
        When::DayOfMonth(day_of_month) => day.day() == day_of_month,
        When::OnDates(dates) => dates.contains(&day_key(day)),
    }
}

fn on_vacation(day: NaiveDate) -> bool {
    VACATIONS.iter().any(|(start, end)| (start..=end).contains(&&day_key(day)))
}

fn local_time(day: NaiveDate, hours: (u64, u64), rng: &mut SplitMix64) -> NaiveDateTime {
    let hour = rng.between(hours.0, hours.1);
    let minute = rng.below(MINUTES_PER_HOUR);
    let second = rng.below(SECONDS_PER_MINUTE);
    let millis = rng.below(MILLIS_PER_SECOND);
    day.and_time(NaiveTime::MIN)
        + Duration::hours(hour as i64)
        + Duration::minutes(minute as i64)
        + Duration::seconds(second as i64)
        + Duration::milliseconds(millis as i64)
}

fn spent_at(local: NaiveDateTime, rng: &mut SplitMix64) -> String {
    let format_roll = rng.below(PERCENT);
    if format_roll < UTC_FORMAT_PERCENT {
        let utc = local - Duration::hours(LOCAL_UTC_OFFSET_HOURS);
        return utc.format(UTC_TIMESTAMP_FORMAT).to_string();
    }
    if format_roll < UTC_FORMAT_PERCENT + OFFSET_FORMAT_PERCENT {
        return format!("{}{LOCAL_OFFSET_SUFFIX}", local.format(LOCAL_TIMESTAMP_FORMAT));
    }
    local.format(BARE_DATE_FORMAT).to_string()
}

fn months_between(first: NaiveDate, day: NaiveDate) -> u64 {
    let first_index = i64::from(first.year()) * MONTHS_PER_YEAR + i64::from(first.month0());
    let day_index = i64::from(day.year()) * MONTHS_PER_YEAR + i64::from(day.month0());
    (day_index - first_index) as u64
}

fn date(constant: Day) -> Result<NaiveDate, FixtureError> {
    let (year, month, day) = constant;
    NaiveDate::from_ymd_opt(year, month, day).ok_or(FixtureError::InvalidDay(constant))
}

fn day_key(day: NaiveDate) -> Day {
    (day.year(), day.month(), day.day())
}
