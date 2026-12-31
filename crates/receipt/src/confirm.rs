//! Single-transaction confirmations (ADR 0032; decisions 34, 36 and 38): the "label → value"
//! page a bank or e-wallet app shows after a transfer or a payment. Generic for any app: no
//! templates and no brand lists, only the words such pages share.
//!
//! The page is one when it names a transfer, a payment, money received or a failure, is no
//! card-terminal slip, and every amount on it is one of: the transaction's amount (labeled
//! "Amount", "Transfer Amount", "Amounting to"…, or a headline with no label), a fee, a total
//! (the amount, or the amount plus the fee), zero, a balance or limit, or a number in the phone's
//! status bar. Any other amount (an item list) leaves the page to the receipt rules.
//!
//! The result is one row, the amount, noted [`TRANSFER_NOTE`] or [`PAYMENT_NOTE`], plus a fee
//! row when a fee above zero is charged; every other amount is a recognized line with its
//! reason (decision 33). Money received and failed transfers keep their rows unchecked.

use crate::dates;
use crate::input::{CleanLine, OcrPage};
use crate::note::collapse;
use crate::parse::{
    median_score, purchase_date, Confirmation, ConfirmationKind, ConfirmationStatus, Info, Line, LineReason, Options,
    Parse, Problem, Reconciliation, Row, RowFlag, RowKind, TotalSource, VatStatus, LABEL_TRIM, MIN_MEDIAN_SCORE,
    PAYMENT_NOTE, TRANSFER_NOTE,
};
use crate::rows::Row as VisualRow;
use crate::rules::has_word;

/// A screenshot's status bar is the top 4 % of the page (24 dp of a phone's ~800 dp).
const STATUS_BAR_SHARE: f64 = 0.04;

const TRANSFER_WORDS: &[&str] = &["TRANSFER", "TRANSFERRED", "TRANSFERS", "SENT", "SEND", "INSTAPAY", "PESONET"];
const PAYMENT_WORDS: &[&str] = &["PAID", "PAYMENT", "PURCHASED", "PURCHASE", "MERCHANT"];
const FAILED_WORDS: &[&str] = &["FAILED", "UNSUCCESSFUL", "DECLINED", "REJECTED", "CANCELLED", "CANCELED"];
const RECEIVED_WORDS: &[&str] = &["RECEIVED", "REFUND", "REFUNDED", "INCOMING", "CASHIN"];
/// Two-word forms of money received ("Cash in", "Money in").
const RECEIVED_PAIRS: &[(&str, &str)] = &[("CASH", "IN"), ("MONEY", "IN")];
/// Words only a card terminal's slip prints: such a page stays a receipt slip.
const CARD_SLIP_WORDS: &[&str] = &["TERMINAL", "BATCH", "TRACE", "APPROVAL", "APPR"];
/// A fee printed with one of these words is not charged ("PHP 15.00 FREE").
const WAIVED_WORDS: &[&str] = &["FREE", "WAIVED"];
const FEE_WORDS: &[&str] = &["FEE", "FEES"];
const BALANCE_WORDS: &[&str] = &["BALANCE", "LIMIT"];
/// Currency words a label may end with ("Amount (PHP)").
const CURRENCY_WORDS: &[&str] = &["PHP", "P"];
const AMOUNT_LABELS: &[&str] = &[
    "AMOUNT",
    "TRANSFERAMOUNT",
    "AMOUNTINGTO",
    "AMOUNTSENT",
    "SENTAMOUNT",
    "SENDAMOUNT",
    "AMOUNTTRANSFERRED",
    "TRANSFERREDAMOUNT",
    "AMOUNTPAID",
    "PAIDAMOUNT",
    "PAYMENTAMOUNT",
    "PAIDTOMERCHANT",
    "PURCHASEAMOUNT",
    "TRANSACTIONAMOUNT",
    "YOUSENT",
    "YOUPAID",
];
const TOTAL_LABELS: &[&str] = &[
    "TOTAL",
    "TOTALAMOUNT",
    "TOTALAMOUNTSENT",
    "TOTALAMOUNTDEDUCTED",
    "AMOUNTDEDUCTED",
    "TOTALDEDUCTED",
    "TOTALAMOUNTDEBITED",
    "AMOUNTDEBITED",
    "TOTALDEBITED",
    "TOTALPAID",
    "TOTALAMOUNTPAID",
    "TOTALPAYMENT",
];

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Class {
    Amount,
    Fee,
    Total,
    Balance,
    Other,
}

/// One money token with the label that names it.
struct Field {
    row: usize,
    index: usize,
    magnitude: i64,
    label: String,
    class: Class,
    /// No label on its own line: a headline amount.
    headline: bool,
    status_bar: bool,
    waived: bool,
}

/// What a token becomes.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Use {
    Amount,
    Fee,
    Line(LineReason),
}

/// The uppercase words of a text (letters and digits).
fn words(text: &str) -> Vec<String> {
    text.split(|ch: char| !ch.is_alphanumeric()).filter(|word| !word.is_empty()).map(str::to_uppercase).collect()
}

fn class_of(label: &str) -> Class {
    let mut named: Vec<String> =
        words(label).into_iter().filter(|word| !word.chars().all(|ch| ch.is_ascii_digit())).collect();
    while named.last().is_some_and(|last| CURRENCY_WORDS.contains(&last.as_str())) {
        named.pop();
    }
    let joined = named.concat();
    if named.last().is_some_and(|last| FEE_WORDS.contains(&last.as_str())) {
        Class::Fee
    } else if TOTAL_LABELS.contains(&joined.as_str()) {
        Class::Total
    } else if AMOUNT_LABELS.contains(&joined.as_str()) {
        Class::Amount
    } else if named.iter().any(|word| BALANCE_WORDS.contains(&word.as_str())) {
        Class::Balance
    } else {
        Class::Other
    }
}

fn page_height(page: &OcrPage, lines: &[CleanLine]) -> f64 {
    if page.height > 0 {
        return f64::from(page.height);
    }
    lines.iter().flat_map(|line| line.corners.iter().map(|point| point.y_px)).fold(0.0, f64::max)
}

fn fields(rows: &[VisualRow], infos: &[Info], status_limit: f64) -> Vec<Field> {
    let mut out = Vec::new();
    for (row, (visual, info)) in rows.iter().zip(infos).enumerate() {
        let status_bar = visual.center_y < status_limit;
        let waived = words(&info.text).iter().any(|word| WAIVED_WORDS.contains(&word.as_str()));
        let above = row
            .checked_sub(1)
            .and_then(|index| Some((rows.get(index)?, infos.get(index)?)))
            .filter(|(above, info)| info.amounts.is_empty() && above.center_y >= status_limit)
            .map(|(above, _)| collapse(&above.text()));
        for (index, amount) in info.amounts.iter().enumerate() {
            let own = info.pairs.get(index).map(|(label, _)| label.trim_matches(LABEL_TRIM).to_string());
            let headline = !own.as_deref().is_some_and(has_word);
            let label = match (&own, &above) {
                (Some(own), _) if has_word(own) => collapse(own),
                (_, Some(above)) if info.amounts.len() == 1 => above.clone(),
                _ => String::new(),
            };
            out.push(Field {
                row,
                index,
                magnitude: amount.minor.checked_abs().unwrap_or(0),
                class: class_of(&label),
                label,
                headline,
                status_bar,
                waived,
            });
        }
    }
    out
}

/// The one distinct value of a class above zero; `Err` when there are several (not a
/// confirmation), `Ok(None)` when there is none.
fn single(fields: &[&Field], wanted: impl Fn(&Field) -> bool) -> Result<Option<i64>, ()> {
    let mut values: Vec<i64> =
        fields.iter().filter(|field| wanted(field) && field.magnitude > 0).map(|field| field.magnitude).collect();
    values.sort_unstable();
    values.dedup();
    match values.as_slice() {
        [] => Ok(None),
        [value] => Ok(Some(*value)),
        _ => Err(()),
    }
}

struct Signals {
    kind: ConfirmationKind,
    status: ConfirmationStatus,
}

fn signals(rows: &[VisualRow]) -> Option<Signals> {
    let all: Vec<String> = rows.iter().flat_map(|row| words(&row.text())).collect();
    let any = |list: &[&str]| all.iter().any(|word| list.contains(&word.as_str()));
    let pair = all.windows(2).any(|window| match window {
        [first, second] => RECEIVED_PAIRS.iter().any(|(one, two)| first == one && second == two),
        _ => false,
    });
    if any(CARD_SLIP_WORDS) {
        return None;
    }
    let transfer = any(TRANSFER_WORDS);
    let payment = any(PAYMENT_WORDS);
    let failed = any(FAILED_WORDS);
    let received = any(RECEIVED_WORDS) || pair;
    if !(transfer || payment || failed || received) {
        return None;
    }
    let kind = if !transfer && payment { ConfirmationKind::Payment } else { ConfirmationKind::Transfer };
    let status = if failed {
        ConfirmationStatus::Failed
    } else if received {
        ConfirmationStatus::Received
    } else {
        ConfirmationStatus::Spent
    };
    Some(Signals { kind, status })
}

struct Plan {
    amount: i64,
    fee: Option<i64>,
    total: Option<i64>,
    uses: Vec<Use>,
}

/// Where each field goes, or `None` when an amount fits no part of a confirmation.
fn plan(fields: &[Field]) -> Option<Plan> {
    let live: Vec<&Field> = fields.iter().filter(|field| !field.status_bar).collect();
    let labeled = single(&live, |field| field.class == Class::Amount).ok()?;
    let fee = single(&live, |field| field.class == Class::Fee && !field.waived).ok()?;
    let total = single(&live, |field| field.class == Class::Total).ok()?;
    let headline = live.iter().find(|field| field.headline && field.class == Class::Other && field.magnitude > 0);
    let has_fee_line = live.iter().any(|field| field.class == Class::Fee);
    let amount = match (labeled, headline) {
        (Some(amount), _) => amount,
        (None, Some(field)) => field.magnitude,
        (None, None) if has_fee_line && fee.is_none() => total?,
        (None, None) => return None,
    };
    let charged = fee.unwrap_or(0);
    let with_fee = amount.checked_add(charged)?;
    let primary = live
        .iter()
        .find(|field| field.class == Class::Amount && field.magnitude == amount)
        .or_else(|| {
            live.iter().find(|field| field.headline && field.class == Class::Other && field.magnitude == amount)
        })
        .or_else(|| live.iter().find(|field| field.class == Class::Total && field.magnitude == amount))
        .map(|field| (field.row, field.index))?;
    let fee_token = fee.and_then(|charged| {
        live.iter()
            .find(|field| field.class == Class::Fee && !field.waived && field.magnitude == charged)
            .map(|field| (field.row, field.index))
    });
    let mut uses = Vec::with_capacity(fields.len());
    for field in fields {
        let token = Some((field.row, field.index));
        let used = if field.status_bar {
            Use::Line(LineReason::StatusBar)
        } else if token == Some(primary) {
            Use::Amount
        } else if token == fee_token {
            Use::Fee
        } else if field.magnitude == 0 {
            Use::Line(LineReason::Zero)
        } else if field.class == Class::Fee && field.waived {
            Use::Line(LineReason::Waived)
        } else if field.class == Class::Balance {
            Use::Line(LineReason::Balance)
        } else if field.class == Class::Total && Some(field.magnitude) == total {
            Use::Line(LineReason::Total)
        } else if field.magnitude == amount {
            Use::Line(LineReason::Repeated)
        } else if charged > 0 && field.magnitude == with_fee {
            Use::Line(LineReason::Total)
        } else if field.class == Class::Fee && Some(field.magnitude) == fee {
            Use::Line(LineReason::Repeated)
        } else {
            return None;
        };
        uses.push(used);
    }
    Some(Plan { amount, fee, total, uses })
}

/// A form before sending: a balance or a limit (and the status bar), but no amount yet. Every
/// token is a line and nothing is a row.
fn form(fields: &[Field]) -> Option<Plan> {
    let live = || fields.iter().filter(|field| !field.status_bar);
    let balances = live().any(|field| field.class == Class::Balance);
    let only = live().all(|field| field.class == Class::Balance || field.magnitude == 0);
    if !(balances && only) {
        return None;
    }
    let uses = fields
        .iter()
        .map(|field| {
            Use::Line(if field.status_bar {
                LineReason::StatusBar
            } else if field.magnitude == 0 {
                LineReason::Zero
            } else {
                LineReason::Balance
            })
        })
        .collect();
    Some(Plan { amount: 0, fee: None, total: None, uses })
}

/// The page read as a confirmation, or `None` when it is not one.
pub(crate) fn read(
    page: &OcrPage,
    lines: &[CleanLine],
    rows: &[VisualRow],
    infos: &[Info],
    options: &Options,
) -> Option<Parse> {
    let signals = signals(rows)?;
    let status_limit = STATUS_BAR_SHARE * page_height(page, lines);
    let fields = fields(rows, infos, status_limit);
    let plan = plan(&fields).or_else(|| form(&fields))?;
    let content_start = rows.iter().position(|row| row.center_y >= status_limit).unwrap_or(rows.len());
    let content = rows.get(content_start..).unwrap_or_default();
    let purchase = purchase_date(content, options.today);
    let date = purchase.map(|(date, _)| date);
    let time = purchase.and_then(|(_, index)| content.get(index)).and_then(|row| dates::time(&row.text()));
    let flags = match signals.status {
        ConfirmationStatus::Spent => Vec::new(),
        ConfirmationStatus::Received => vec![RowFlag::MoneyReceived],
        ConfirmationStatus::Failed => vec![RowFlag::TransferFailed],
    };
    let note = match signals.kind {
        ConfirmationKind::Transfer => TRANSFER_NOTE,
        ConfirmationKind::Payment => PAYMENT_NOTE,
    };
    let row_of = |kind: RowKind, text: &str, amount_minor: i64, repaired: bool| Row {
        kind,
        name: text.to_string(),
        note: text.to_string(),
        amount_minor,
        quantity: None,
        quantity_matches: None,
        date,
        included: flags.is_empty(),
        repaired,
        flags: flags.clone(),
    };
    let mut amount_row = None;
    let mut fee_row = None;
    let mut recognized: Vec<Line> = infos
        .iter()
        .flat_map(|info| info.set_aside.iter())
        .map(|(label, minor, reason)| Line { label: label.clone(), amount_minor: *minor, reason: *reason })
        .collect();
    for (field, used) in fields.iter().zip(&plan.uses) {
        let info = infos.get(field.row);
        let repaired = info.is_some_and(|info| info.repaired);
        match used {
            Use::Amount => amount_row = Some(row_of(RowKind::Item, note, plan.amount, repaired)),
            Use::Fee => fee_row = Some(row_of(RowKind::Service, &field.label, field.magnitude, repaired)),
            Use::Line(reason) => {
                let minor = info.and_then(|info| info.amounts.get(field.index)).map_or(0, |amount| amount.minor);
                let label = if field.label.is_empty() {
                    info.map(|info| info.label_of(field.index)).unwrap_or_default()
                } else {
                    field.label.clone()
                };
                recognized.push(Line { label, amount_minor: minor, reason: *reason });
            }
        }
    }
    let out: Vec<Row> = amount_row.into_iter().chain(fee_row).collect();
    let rows_sum = out.iter().filter(|row| row.included).try_fold(0_i64, |sum, row| sum.checked_add(row.amount_minor));
    let spent = signals.status == ConfirmationStatus::Spent;
    let printed = plan.total.is_some();
    let total_minor = plan.total.or_else(|| plan.amount.checked_add(plan.fee.unwrap_or(0))).filter(|total| *total > 0);
    let rows_match_total = printed && spent && rows_sum.is_some() && rows_sum == plan.total;
    let mut problems = Vec::new();
    if lines.is_empty() || median_score(lines).is_none_or(|score| score < MIN_MEDIAN_SCORE) {
        problems.push(Problem::Unreadable);
    }
    if out.is_empty() {
        problems.push(Problem::NoRows);
    } else if date.is_none() {
        problems.push(Problem::NoDate);
    }
    if printed && spent && !rows_match_total {
        problems.push(Problem::RowsDifferFromTotal);
    }
    match signals.status {
        _ if out.is_empty() => {}
        ConfirmationStatus::Spent => {}
        ConfirmationStatus::Received => problems.push(Problem::MoneyReceived),
        ConfirmationStatus::Failed => problems.push(Problem::TransferFailed),
    }
    Some(Parse {
        rows: out,
        date,
        time,
        store_name: None,
        subtotal_minor: None,
        service_minor: None,
        tax_minor: None,
        vat_minor: None,
        vat: VatStatus::NotPrinted,
        reconciliation: Reconciliation {
            rows_sum_minor: rows_sum,
            total_minor,
            total_source: total_minor.map(|_| if printed { TotalSource::Printed } else { TotalSource::RowsSum }),
            cash_minus_change_minor: None,
            rows_match_total,
        },
        discounts: Vec::new(),
        slip: false,
        problems,
        lines: recognized,
        confirmation: (plan.amount > 0).then_some(Confirmation {
            kind: signals.kind,
            status: signals.status,
            amount_minor: plan.amount,
            fee_minor: plan.fee,
            total_minor: plan.total,
        }),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn labels_name_the_amount_the_fee_the_total_and_balances() {
        for label in ["Amount", "Transfer Amount", "Amounting to", "Paid to merchant", "Amount (PHP)"] {
            assert_eq!(class_of(label), Class::Amount, "{label}");
        }
        for label in ["Fee", "Transfer Fee", "Transaction Fee", "Service fee:", "Delivery fee 7"] {
            assert_eq!(class_of(label), Class::Fee, "{label}");
        }
        for label in ["Total", "Total Amount", "Total Amount Deducted", "Amount deducted"] {
            assert_eq!(class_of(label), Class::Total, "{label}");
        }
        for label in ["Available Balance:", "Transfer Limit:"] {
            assert_eq!(class_of(label), Class::Balance, "{label}");
        }
        for label in ["Transfer Successful!", "JUAN DELA CRUZ", "", "Reference Number"] {
            assert_eq!(class_of(label), Class::Other, "{label}");
        }
    }
}
