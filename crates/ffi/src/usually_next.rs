//! "Usually next" (decisions 57, 58, 62): the expenses usually saved with one saved today and
//! still missing, with their usual amounts (`*_minor`, each in its own currency) and tag sets;
//! dismissing one writes the synced key `akon-money:usually-next-dismissals:v1`.

use store::models::UsualNext;

use crate::error::FfiError;
use crate::receipts::{zone_of, PayeeTagModeInput};
use crate::store_object::{date_of, now, Store};

/// One prediction. `group` and `member` are opaque ids to pass back to `dismiss_usually_next`.
#[derive(uniffi::Record, Debug, Clone, PartialEq, Eq)]
pub struct UsualNextOut {
    pub group: String,
    pub member: String,
    /// The member's latest note, as saved.
    pub note: String,
    pub amount_minor: i64,
    pub currency_code: String,
    pub currency_exponent: u32,
    /// The usual tag set in the payee tag mode (decision 58).
    pub tag_ids: Vec<i64>,
    /// Past sessions it shared with the expense saved today.
    pub count: u32,
    /// The note of the expense saved today it usually comes with.
    pub with_note: String,
}

impl From<UsualNext> for UsualNextOut {
    fn from(found: UsualNext) -> Self {
        Self {
            group: found.group,
            member: found.member,
            note: found.note,
            amount_minor: found.amount_minor,
            currency_code: found.currency_code,
            currency_exponent: found.currency_exponent,
            tag_ids: found.tag_ids,
            count: found.count,
            with_note: found.with_note,
        }
    }
}

#[uniffi::export]
impl Store {
    /// The predictions for `today` (`YYYY-MM-DD`, the device's date in `zone_id`), best first. The
    /// index is kept between calls and rebuilt after an expense or tag write.
    pub fn usually_next(
        &self,
        today: String,
        zone_id: String,
        payee_mode: PayeeTagModeInput,
    ) -> Result<Vec<UsualNextOut>, FfiError> {
        let today = date_of(&today)?;
        let zone = zone_of(&zone_id)?;
        let conn = self.conn()?;
        let found = self.next().predict(&conn, today, &zone, payee_mode.into())?;
        Ok(found.into_iter().map(UsualNextOut::from).collect())
    }

    /// Dismisses one of today's predictions: hidden for the day; three in a row stop its group. A
    /// prediction that is no longer one of today's writes nothing.
    pub fn dismiss_usually_next(
        &self,
        group: String,
        member: String,
        today: String,
        zone_id: String,
    ) -> Result<(), FfiError> {
        let today = date_of(&today)?;
        let zone = zone_of(&zone_id)?;
        let mut conn = self.conn()?;
        Ok(self.next().dismiss(&mut conn, &group, &member, today, &zone, now())?)
    }
}
