//! Local calendar dates of stored `spent_at` values in the device's time zone.
//!
//! A stored `spent_at` is one of: an RFC 3339 instant (`…Z` or `…+08:00`), a bare date
//! (`YYYY-MM-DD`) or an offset-less local timestamp written by an old app version. Instants
//! are converted with the rules of the device zone at that instant, so every row gets its own
//! offset (daylight saving time included); bare dates and offset-less timestamps keep their
//! own calendar date.

use std::sync::LazyLock;

use chrono::{DateTime, FixedOffset, NaiveDate, NaiveDateTime, TimeZone as _, Timelike};
use jiff::tz::{Offset, TimeZone, TimeZoneDatabase};
use jiff::Timestamp;

const BARE_DATE_FORMAT: &str = "%Y-%m-%d";
const LOCAL_TIMESTAMP_FORMAT: &str = "%Y-%m-%dT%H:%M:%S%.f";
const UTC_DESIGNATOR: &str = "Z";
const SECONDS_PER_MINUTE: i32 = 60;

static DATABASE: LazyLock<TimeZoneDatabase> = LazyLock::new(TimeZoneDatabase::bundled);

/// The device time zone: an IANA zone (`Asia/Manila`) or a fixed UTC offset (`+08:00`, `Z`).
///
/// IANA zones come from the tz database bundled into the binary (`jiff-tzdb`), so every
/// device and test reads the same rules.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DeviceZone {
    rules: TimeZone,
}

impl DeviceZone {
    /// Reads a zone ID as Java's `ZoneId.normalized().id` writes it: an IANA name, `Z`, or `±HH:MM`.
    pub fn parse(id: &str) -> Option<Self> {
        if id == UTC_DESIGNATOR {
            return Self::from_offset_minutes(0);
        }
        if let Ok(offset) = id.parse::<FixedOffset>() {
            return Self::from_offset_seconds(offset.local_minus_utc());
        }
        DATABASE.get(id).ok().map(|rules| Self { rules })
    }

    /// A fixed UTC offset in minutes east of UTC.
    pub fn from_offset_minutes(minutes: i32) -> Option<Self> {
        Self::from_offset_seconds(minutes.checked_mul(SECONDS_PER_MINUTE)?)
    }

    fn from_offset_seconds(seconds: i32) -> Option<Self> {
        FixedOffset::east_opt(seconds)?;
        Offset::from_seconds(seconds).ok().map(|offset| Self {
            rules: TimeZone::fixed(offset),
        })
    }

    /// The calendar date `spent_at` falls on in this zone; `None` if it is not a readable date.
    pub fn local_date(&self, spent_at: &str) -> Option<NaiveDate> {
        let text = spent_at.trim();
        if let Ok(date) = NaiveDate::parse_from_str(text, BARE_DATE_FORMAT) {
            return Some(date);
        }
        self.wall_time(text).map(|moment| moment.date())
    }

    /// [`Self::local_date`] as `YYYY-MM-DD`.
    pub fn local_date_key(&self, spent_at: &str) -> Option<String> {
        self.local_date(spent_at)
            .map(|date| date.format(BARE_DATE_FORMAT).to_string())
    }

    /// The local hour of `spent_at`; a bare date counts as UTC midnight seen from this zone.
    pub fn local_hour(&self, spent_at: &str) -> Option<u32> {
        let text = spent_at.trim();
        if let Ok(date) = NaiveDate::parse_from_str(text, BARE_DATE_FORMAT) {
            return self
                .local_time_of(date.and_hms_opt(0, 0, 0)?.and_utc().fixed_offset())
                .map(|moment| moment.hour());
        }
        self.wall_time(text).map(|moment| moment.hour())
    }

    fn wall_time(&self, text: &str) -> Option<NaiveDateTime> {
        if let Ok(moment) = DateTime::parse_from_rfc3339(text) {
            return self.local_time_of(moment);
        }
        NaiveDateTime::parse_from_str(text, LOCAL_TIMESTAMP_FORMAT).ok()
    }

    fn local_time_of(&self, moment: DateTime<FixedOffset>) -> Option<NaiveDateTime> {
        let seconds = moment
            .timestamp()
            .clamp(Timestamp::MIN.as_second(), Timestamp::MAX.as_second());
        let instant = Timestamp::from_second(seconds).ok()?;
        let offset = FixedOffset::east_opt(self.rules.to_offset(instant).seconds())?;
        Some(offset.from_utc_datetime(&moment.naive_utc()).naive_local())
    }
}

#[cfg(test)]
mod tests {
    use super::DeviceZone;

    fn zone(id: &str) -> DeviceZone {
        DeviceZone::parse(id).unwrap()
    }

    fn date(id: &str, spent_at: &str) -> Option<String> {
        zone(id).local_date_key(spent_at)
    }

    #[test]
    fn a_utc_row_lands_on_the_device_zone_date_of_its_instant() {
        assert_eq!(
            date("Asia/Manila", "2026-11-01T17:30:00Z").as_deref(),
            Some("2026-11-02")
        );
        assert_eq!(
            date("America/New_York", "2026-11-01T17:30:00Z").as_deref(),
            Some("2026-11-01")
        );
        assert_eq!(
            date("Asia/Manila", "2026-11-01T15:59:59.999Z").as_deref(),
            Some("2026-11-01")
        );
        assert_eq!(
            date("Asia/Manila", "2026-11-01T16:00:00.000Z").as_deref(),
            Some("2026-11-02")
        );
    }

    #[test]
    fn each_instant_uses_the_offset_in_force_at_that_instant_across_daylight_saving_time() {
        assert_eq!(
            date("Europe/Berlin", "2026-03-28T23:30:00Z").as_deref(),
            Some("2026-03-29")
        );
        assert_eq!(
            date("Europe/Berlin", "2026-03-29T22:30:00Z").as_deref(),
            Some("2026-03-30")
        );
        assert_eq!(
            date("Europe/Berlin", "2026-10-24T22:30:00Z").as_deref(),
            Some("2026-10-25")
        );
        assert_eq!(
            date("Europe/Berlin", "2026-10-25T22:30:00Z").as_deref(),
            Some("2026-10-25")
        );
        let winter = DeviceZone::from_offset_minutes(60).unwrap();
        assert_eq!(
            winter.local_date_key("2026-03-29T22:30:00Z").as_deref(),
            Some("2026-03-29")
        );
    }

    #[test]
    fn offset_rows_are_converted_through_their_instant() {
        assert_eq!(
            date("Asia/Manila", "2026-07-07T00:10:00+08:00").as_deref(),
            Some("2026-07-07")
        );
        assert_eq!(
            date("America/New_York", "2026-07-07T00:10:00+08:00").as_deref(),
            Some("2026-07-06")
        );
        assert_eq!(
            date("Asia/Manila", "2026-07-06T23:30:00-05:00").as_deref(),
            Some("2026-07-07")
        );
    }

    #[test]
    fn bare_dates_keep_their_calendar_date_in_every_zone() {
        for id in [
            "Asia/Manila",
            "America/Los_Angeles",
            "Pacific/Kiritimati",
            "Pacific/Pago_Pago",
            "+08:00",
            "Z",
        ] {
            assert_eq!(
                date(id, "2026-07-07").as_deref(),
                Some("2026-07-07"),
                "{id}"
            );
            assert_eq!(
                date(id, " 2026-07-07 ").as_deref(),
                Some("2026-07-07"),
                "{id}"
            );
        }
    }

    #[test]
    fn offset_less_timestamps_keep_their_wall_date_and_hour() {
        assert_eq!(
            date("America/New_York", "2026-01-15T23:00:00").as_deref(),
            Some("2026-01-15")
        );
        assert_eq!(
            zone("America/New_York").local_hour("2026-01-15T23:00:00"),
            Some(23)
        );
    }

    #[test]
    fn unreadable_values_have_no_date() {
        for text in [
            "",
            "yesterday",
            "2026/07/07",
            "2026-13-01",
            "2026-11-01T25:00:00Z",
        ] {
            assert_eq!(date("Asia/Manila", text), None, "{text}");
        }
    }

    #[test]
    fn local_hours_follow_the_instant_in_the_zone() {
        assert_eq!(
            zone("Asia/Manila").local_hour("2026-07-06T17:30:00.000Z"),
            Some(1)
        );
        assert_eq!(
            zone("Europe/Berlin").local_hour("2026-03-29T22:30:00Z"),
            Some(0)
        );
        assert_eq!(
            zone("Asia/Manila").local_hour("2026-07-07T21:10:00+08:00"),
            Some(21)
        );
        assert_eq!(zone("Asia/Manila").local_hour("2026-07-07"), Some(8));
        assert_eq!(zone("Asia/Manila").local_hour("yesterday"), None);
    }

    #[test]
    fn zone_ids_are_iana_names_or_fixed_offsets() {
        assert!(DeviceZone::parse("Asia/Manila").is_some());
        assert_eq!(
            DeviceZone::parse("UTC")
                .unwrap()
                .local_hour("2026-07-07T09:00:00+08:00"),
            Some(1)
        );
        assert_eq!(
            DeviceZone::parse("+08:00"),
            DeviceZone::from_offset_minutes(480)
        );
        assert_eq!(
            DeviceZone::parse("-03:30"),
            DeviceZone::from_offset_minutes(-210)
        );
        assert_eq!(DeviceZone::parse("Z"), DeviceZone::from_offset_minutes(0));
        for bad in ["", " ", "Mars/Olympus", "+25:00", "GMT+08:00", "480"] {
            assert_eq!(DeviceZone::parse(bad), None, "{bad}");
        }
    }

    #[test]
    fn instants_at_the_edges_of_four_digit_years_still_have_a_date() {
        assert_eq!(
            date("Z", "9999-12-31T00:00:00Z").as_deref(),
            Some("9999-12-31")
        );
        assert_eq!(
            date("Asia/Manila", "9999-12-31T00:00:00Z").as_deref(),
            Some("9999-12-31")
        );
        assert_eq!(
            date("Asia/Manila", "9999-12-31T12:00:00+08:00").as_deref(),
            Some("9999-12-31")
        );
        assert_eq!(
            date("UTC", "9999-12-30T23:00:00Z").as_deref(),
            Some("9999-12-30")
        );
        assert_eq!(
            date("Z", "0000-01-01T00:00:00Z").as_deref(),
            Some("0000-01-01")
        );
        assert_eq!(
            date("Europe/Berlin", "0000-01-01T00:00:00Z").as_deref(),
            Some("0000-01-01")
        );
        assert_eq!(
            zone("Asia/Manila").local_hour("9999-12-31T00:00:00Z"),
            Some(8)
        );
    }
}
