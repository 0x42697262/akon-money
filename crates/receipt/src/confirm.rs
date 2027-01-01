//! Single-transaction confirmations (ADR 0032; decisions 33, 34, 36, 38 and 39): the "label → value"
//! page a bank or e-wallet app shows for one transfer or payment. Generic for any app: no
//! templates and no brand lists, only the words such pages share.
//!
//! Confirmation mode fires only when the page is unambiguously ONE transaction:
//! - it names a transfer, a payment, money received or a failure, prints no card-terminal word
//!   (a slip stays a slip) and has a marker of a transaction page: a status word, a reference
//!   label or an action button (a fee line alone is not one: receipts print fees too);
//! - it has one transaction's structure: at most one amount label, one total, one headline and
//!   one other labeled amount (a notification). A list (several dated or labeled rows, equal
//!   amounts included) prints several of one of them and goes to the list rules, never merged;
//! - every amount is one of: the amount (labeled `Amount`, `Transfer Amount`…, or a headline), a
//!   fee, a total that is the amount plus the fee, zero, a balance or limit, a status-bar number,
//!   or a repeat of the amount.
//!
//! The result is one row, the amount, noted [`TRANSFER_NOTE`] or [`PAYMENT_NOTE`], plus a
//! [`FEE_NOTE`] row when a fee above zero is charged, each followed by the payee when one is
//! printed ("Transfer · MARIA SANTOS", "Fee · MARIA SANTOS"; `crate::payee`, decision 39) and
//! shortened to the 64-character note; every other amount is a recognized line
//! (decision 33). A total equal to the labeled amount with a fee above zero already includes the
//! fee, and a total alone beside a fee is the amount plus the fee: the amount row is then the
//! total minus the fee, so the rows add up to the money that left. Money received, failed
//! transfers and screens before sending keep their rows unchecked.
//!
//! A page with one transaction's structure whose amounts do not fit ([`Reading::Unclear`]) is
//! read by the receipt rules with every row unchecked: never the wrong money checked.

use crate::currency::RowCurrency;
use crate::dates;
use crate::input::{CleanLine, OcrPage};
use crate::note::{collapse, compose};
use crate::parse::{
    median_score, purchase_date, Confirmation, ConfirmationKind, ConfirmationStatus, Info, Line, LineReason, Options,
    Parse, Problem, Reconciliation, Row, RowFlag, RowKind, TotalSource, VatStatus, FEE_NOTE, LABEL_TRIM,
    MIN_MEDIAN_SCORE, PAYMENT_NOTE, TRANSFER_NOTE,
};
use crate::rows::Row as VisualRow;
use crate::rules::has_word;

/// A screenshot's status bar is the top 4 % of the page (24 dp of a phone's ~800 dp).
const STATUS_BAR_SHARE: f64 = 0.04;

const TRANSFER_WORDS: &[&str] = &["TRANSFER", "TRANSFERRED", "TRANSFERS", "SENT", "SEND", "INSTAPAY", "PESONET"];
/// Words of a purchase from a merchant: such a page is a payment, whatever else it prints.
const PAYMENT_WORDS: &[&str] = &["PAID", "PURCHASED", "PURCHASE", "MERCHANT"];
/// Words that name a payment without making it a purchase ("Purpose: Payment" on a transfer).
const PAYMENT_SIGNAL_WORDS: &[&str] = &["PAYMENT"];
const FAILED_WORDS: &[&str] = &["FAILED", "UNSUCCESSFUL", "DECLINED", "REJECTED", "CANCELLED", "CANCELED"];
const RECEIVED_WORDS: &[&str] = &[
    "RECEIVED",
    "RECEIVE",
    "REFUND",
    "REFUNDED",
    "REVERSAL",
    "REVERSED",
    "INCOMING",
    "CREDITED",
    "DEPOSITED",
    "CASHIN",
];
/// Two-word forms of money received ("Cash in", "Money in").
const RECEIVED_PAIRS: &[(&str, &str)] = &[("CASH", "IN"), ("MONEY", "IN")];
/// Words that say the money left: without one (and without a reference) the page is a screen
/// before sending.
const SUCCESS_WORDS: &[&str] =
    &["SUCCESSFUL", "SUCCESSFULLY", "SUCCESS", "COMPLETED", "TRANSFERRED", "SENT", "PURCHASED", "APPROVED"];
/// Buttons of a screen before sending.
const ACTION_WORDS: &[&str] = &["CONFIRM", "NEXT", "PROCEED", "CONTINUE", "REVIEW", "SLIDE", "SWIPE"];
/// A reference label: the word itself, or a record word followed by `ID`, `NO` or `NUMBER`.
const REFERENCE_WORDS: &[&str] = &["REFERENCE", "REF"];
const RECORD_WORDS: &[&str] = &["TRANSACTION", "PAYMENT", "CONFIRMATION", "INVOICE", "TRACE"];
const NUMBER_WORDS: &[&str] = &["ID", "NO", "NUMBER"];
/// Words only a card terminal's slip prints: such a page stays a receipt slip.
const CARD_SLIP_WORDS: &[&str] = &["TERMINAL", "BATCH", "TRACE", "APPROVAL", "APPR"];
/// A fee printed with one of these words is not charged ("PHP 15.00 FREE").
const WAIVED_WORDS: &[&str] = &["FREE", "WAIVED"];
const FEE_WORDS: &[&str] = &["FEE", "FEES"];
const BALANCE_WORDS: &[&str] = &["BALANCE", "LIMIT"];
/// Currency words a label may end with ("Amount (PHP)").
const CURRENCY_WORDS: &[&str] = &["PHP", "P"];
/// One transaction prints at most this many of each: amount labels, totals, headlines and other
/// labeled amounts (a notification).
const MAX_PER_TRANSACTION: usize = 1;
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
pub(crate) enum Class {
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

impl Field {
    fn token(&self) -> (usize, usize) {
        (self.row, self.index)
    }

    /// A headline: an amount with no label of its own, not a fee, total or balance.
    fn is_headline(&self) -> bool {
        self.headline && self.class == Class::Other && self.magnitude > 0
    }

    /// Another amount with a label of its own (a notification line, a name, an item).
    fn is_other_labeled(&self) -> bool {
        !self.headline && self.class == Class::Other && self.magnitude > 0
    }

    fn charged_fee(&self) -> bool {
        self.class == Class::Fee && !self.waived && self.magnitude > 0
    }
}

/// What a token becomes.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Use {
    Amount,
    Fee,
    Line(LineReason),
}

/// How the page reads.
pub(crate) enum Reading {
    /// A confirmation (or a form before sending with no amount).
    Confirmed(Box<Parse>),
    /// One transaction whose amounts do not fit: the receipt rules read it, every row unchecked.
    Unclear,
    /// Not a confirmation: the receipt and list rules read it.
    Other,
}

/// The uppercase words of a text (letters and digits).
pub(crate) fn words(text: &str) -> Vec<String> {
    text.split(|ch: char| !ch.is_alphanumeric()).filter(|word| !word.is_empty()).map(str::to_uppercase).collect()
}

pub(crate) fn class_of(label: &str) -> Class {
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

/// What the page's words say.
struct Signals {
    kind: ConfirmationKind,
    status: ConfirmationStatus,
    /// A status word, a reference label or an action button: a transaction page, not a receipt
    /// that mentions a transfer.
    marked: bool,
}

pub(crate) fn is_reference(words: &[String]) -> bool {
    words.iter().any(|word| REFERENCE_WORDS.contains(&word.as_str()))
        || words.windows(2).any(|pair| match pair {
            [first, second] => RECORD_WORDS.contains(&first.as_str()) && NUMBER_WORDS.contains(&second.as_str()),
            _ => false,
        })
}

/// A word that names a transfer, a payment, its status or money received.
pub(crate) fn is_status_word(word: &str) -> bool {
    [TRANSFER_WORDS, PAYMENT_WORDS, PAYMENT_SIGNAL_WORDS, FAILED_WORDS, RECEIVED_WORDS, SUCCESS_WORDS]
        .iter()
        .any(|list| list.contains(&word))
}

fn signals(rows: &[VisualRow]) -> Option<Signals> {
    let lines: Vec<Vec<String>> = rows.iter().map(|row| words(&row.text())).collect();
    let all: Vec<&String> = lines.iter().flatten().collect();
    let any = |list: &[&str]| all.iter().any(|word| list.contains(&word.as_str()));
    if any(CARD_SLIP_WORDS) {
        return None;
    }
    let pair = all.windows(2).any(|window| match window {
        [first, second] => RECEIVED_PAIRS.iter().any(|(one, two)| first.as_str() == *one && second.as_str() == *two),
        _ => false,
    });
    let transfer = any(TRANSFER_WORDS);
    let purchase = any(PAYMENT_WORDS);
    let failed = any(FAILED_WORDS);
    let received = any(RECEIVED_WORDS) || pair;
    if !(transfer || purchase || any(PAYMENT_SIGNAL_WORDS) || failed || received) {
        return None;
    }
    let success = any(SUCCESS_WORDS);
    let reference = lines.iter().any(|line| is_reference(line));
    let kind = if purchase { ConfirmationKind::Payment } else { ConfirmationKind::Transfer };
    let status = if failed {
        ConfirmationStatus::Failed
    } else if received {
        ConfirmationStatus::Received
    } else if !success && !reference {
        ConfirmationStatus::NotCompleted
    } else {
        ConfirmationStatus::Spent
    };
    let marked = success || reference || failed || received || any(ACTION_WORDS);
    Some(Signals { kind, status, marked })
}

/// One transaction's structure: at most one amount label, total, headline and other labeled
/// amount (a notification). A list prints several of one of them, equal amounts included.
fn one_transaction(fields: &[&Field]) -> bool {
    let count = |wanted: &dyn Fn(&Field) -> bool| fields.iter().filter(|field| wanted(field)).count();
    [
        count(&|field| field.class == Class::Amount),
        count(&|field| field.class == Class::Total),
        count(&Field::is_headline),
        count(&Field::is_other_labeled),
    ]
    .iter()
    .all(|found| *found <= MAX_PER_TRANSACTION)
}

struct Plan {
    /// The amount spent, without the fee.
    amount: i64,
    /// The printed amount the amount row is read from (a total that includes the fee, or the
    /// amount itself).
    printed: i64,
    fee: Option<i64>,
    total: Option<i64>,
    uses: Vec<Use>,
}

/// Where each field goes, or `None` when an amount fits no part of one transaction.
fn plan(fields: &[Field]) -> Option<Plan> {
    let live: Vec<&Field> = fields.iter().filter(|field| !field.status_bar).collect();
    let labeled = live.iter().find(|field| field.class == Class::Amount && field.magnitude > 0);
    let headline = live.iter().find(|field| field.is_headline());
    let fee_field = live.iter().find(|field| field.charged_fee());
    let total_field = live.iter().find(|field| field.class == Class::Total && field.magnitude > 0);
    let fee = fee_field.map_or(0, |field| field.magnitude);
    let has_fee_line = live.iter().any(|field| field.class == Class::Fee);
    let (source, amount) = match (labeled.or(headline), total_field) {
        (Some(field), Some(total)) if fee > 0 && total.magnitude == field.magnitude => {
            (field, field.magnitude.checked_sub(fee)?)
        }
        (Some(field), _) => (field, field.magnitude),
        (None, Some(total)) if has_fee_line => (total, total.magnitude.checked_sub(fee)?),
        (None, _) => return None,
    };
    if amount <= 0 {
        return None;
    }
    let paid = amount.checked_add(fee)?;
    if total_field.is_some_and(|total| total.magnitude != paid) {
        return None;
    }
    let fee_token = fee_field.map(|field| field.token());
    let total_token = total_field.map(|field| field.token());
    let mut uses = Vec::with_capacity(fields.len());
    for field in fields {
        let token = Some(field.token());
        let used = if field.status_bar {
            Use::Line(LineReason::StatusBar)
        } else if field.token() == source.token() {
            Use::Amount
        } else if token == fee_token {
            Use::Fee
        } else if field.magnitude == 0 {
            Use::Line(LineReason::Zero)
        } else if field.class == Class::Fee && field.waived {
            Use::Line(LineReason::Waived)
        } else if field.class == Class::Balance {
            Use::Line(LineReason::Balance)
        } else if token == total_token || (fee > 0 && field.magnitude == paid && field.class == Class::Other) {
            Use::Line(LineReason::Total)
        } else if field.class == Class::Other && (field.magnitude == amount || field.magnitude == source.magnitude) {
            Use::Line(LineReason::Repeated)
        } else {
            return None;
        };
        uses.push(used);
    }
    Some(Plan {
        amount,
        printed: source.magnitude,
        fee: fee_field.map(|field| field.magnitude),
        total: total_field.map(|field| field.magnitude),
        uses,
    })
}

/// "Amount − fee = total to bank" (decision 53): the fee comes out of the labeled amount and
/// another amount prints what reached the account. The transfer row is that net amount and the
/// fee its own row, so the two add up to the amount, which becomes the total line. Tried only
/// when [`plan`] finds no reading.
fn plan_net(fields: &[Field]) -> Option<Plan> {
    let live: Vec<&Field> = fields.iter().filter(|field| !field.status_bar).collect();
    let gross = live
        .iter()
        .find(|field| field.class == Class::Amount && field.magnitude > 0)
        .or_else(|| live.iter().find(|field| field.is_headline()))?;
    let fee_field = live.iter().find(|field| field.charged_fee())?;
    let net = gross.magnitude.checked_sub(fee_field.magnitude).filter(|net| *net > 0)?;
    let net_field = live.iter().find(|field| {
        field.token() != gross.token() && matches!(field.class, Class::Other | Class::Total) && field.magnitude == net
    })?;
    let mut uses = Vec::with_capacity(fields.len());
    for field in fields {
        let token = field.token();
        let used = if field.status_bar {
            Use::Line(LineReason::StatusBar)
        } else if token == net_field.token() {
            Use::Amount
        } else if token == fee_field.token() {
            Use::Fee
        } else if token == gross.token() {
            Use::Line(LineReason::Total)
        } else if field.magnitude == 0 {
            Use::Line(LineReason::Zero)
        } else if field.class == Class::Fee && field.waived {
            Use::Line(LineReason::Waived)
        } else if field.class == Class::Balance {
            Use::Line(LineReason::Balance)
        } else if field.class == Class::Other && (field.magnitude == net || field.magnitude == gross.magnitude) {
            Use::Line(LineReason::Repeated)
        } else {
            return None;
        };
        uses.push(used);
    }
    Some(Plan { amount: net, printed: net, fee: Some(fee_field.magnitude), total: Some(gross.magnitude), uses })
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
    Some(Plan { amount: 0, printed: 0, fee: None, total: None, uses })
}

/// How the page reads: a confirmation, one unclear transaction, or anything else.
pub(crate) fn read(
    page: &OcrPage,
    lines: &[CleanLine],
    rows: &[VisualRow],
    infos: &[Info],
    options: &Options,
) -> Reading {
    let Some(signals) = signals(rows) else { return Reading::Other };
    let status_limit = STATUS_BAR_SHARE * page_height(page, lines);
    let fields = fields(rows, infos, status_limit);
    let live: Vec<&Field> = fields.iter().filter(|field| !field.status_bar).collect();
    if !signals.marked {
        return Reading::Other;
    }
    let content_start = rows.iter().position(|row| row.center_y >= status_limit).unwrap_or(rows.len());
    let content = rows.get(content_start..).unwrap_or_default();
    if !one_transaction(&live) {
        return Reading::Other;
    }
    if let Some(plan) = plan(&fields).or_else(|| plan_net(&fields)).or_else(|| form(&fields)) {
        let content_infos = infos.get(content_start..).unwrap_or_default();
        let payee = crate::payee::find(content, content_infos);
        let found = Found { signals: &signals, plan: &plan, payee: payee.as_deref() };
        return Reading::Confirmed(Box::new(confirmed(&found, &fields, lines, content, infos, options)));
    }
    let transaction_field =
        live.iter().any(|field| matches!(field.class, Class::Amount | Class::Fee) || field.is_headline());
    if transaction_field {
        Reading::Unclear
    } else {
        Reading::Other
    }
}

/// The receipt rules' reading of an unclear transaction: nothing checked, no store name (it
/// would be a name from the page), and the notice.
pub(crate) fn unclear(parsed: &mut Parse) {
    for row in parsed.rows.iter_mut() {
        if row.included {
            row.included = false;
            row.flags.push(RowFlag::UnparsedLine);
        }
    }
    parsed.store_name = None;
    parsed.slip = false;
    parsed.reconciliation.rows_sum_minor = Some(0);
    parsed.reconciliation.rows_match_total = false;
    parsed.problems.retain(|problem| *problem != Problem::RowsDifferFromTotal);
    parsed.problems.push(Problem::UnclearTransaction);
}

/// What the page says about its one transaction.
struct Found<'a> {
    signals: &'a Signals,
    plan: &'a Plan,
    payee: Option<&'a str>,
}

/// A row note: the generic word, then the payee shortened to fit (decision 39).
fn note_of(word: &str, payee: Option<&str>) -> String {
    payee.map_or_else(|| word.to_string(), |payee| compose(word, payee).text)
}

fn confirmed(
    found: &Found<'_>,
    fields: &[Field],
    lines: &[CleanLine],
    content: &[VisualRow],
    infos: &[Info],
    options: &Options,
) -> Parse {
    let (signals, plan) = (found.signals, found.plan);
    let purchase = purchase_date(content, options.today);
    let date = purchase.map(|(date, _)| date);
    let time = purchase.and_then(|(_, index)| content.get(index)).and_then(|row| dates::time(&row.text()));
    let flags = match signals.status {
        ConfirmationStatus::Spent => Vec::new(),
        ConfirmationStatus::Received => vec![RowFlag::MoneyReceived],
        ConfirmationStatus::Failed => vec![RowFlag::TransferFailed],
        ConfirmationStatus::NotCompleted => vec![RowFlag::NotCompleted],
    };
    let note = note_of(
        match signals.kind {
            ConfirmationKind::Transfer => TRANSFER_NOTE,
            ConfirmationKind::Payment => PAYMENT_NOTE,
        },
        found.payee,
    );
    let fee_note = note_of(FEE_NOTE, found.payee);
    let row_of = |kind: RowKind, text: &str, amount_minor: i64, printed_minor: i64, field: &Field| Row {
        kind,
        name: text.to_string(),
        note: text.to_string(),
        amount_minor,
        printed_minor,
        quantity: None,
        quantity_matches: None,
        date,
        included: flags.is_empty(),
        repaired: infos.get(field.row).is_some_and(|info| info.repaired),
        flags: flags.clone(),
        currency: RowCurrency::main(&options.currency),
        main_minor: infos
            .get(field.row)
            .and_then(|info| info.amounts.get(field.index))
            .and_then(|amount| amount.main_minor),
        mark: infos.get(field.row).and_then(|info| info.amounts.get(field.index)).and_then(|amount| amount.mark),
        inexact: infos
            .get(field.row)
            .and_then(|info| info.amounts.get(field.index))
            .is_some_and(|amount| amount.inexact),
        inherited: infos
            .get(field.row)
            .and_then(|info| info.amounts.get(field.index))
            .and_then(|amount| amount.inherited),
        unrated: infos
            .get(field.row)
            .and_then(|info| info.amounts.get(field.index))
            .is_some_and(|amount| amount.unrated),
    };
    let mut amount_row = None;
    let mut fee_row = None;
    let mut recognized: Vec<Line> = infos
        .iter()
        .flat_map(|info| info.set_aside.iter())
        .map(|(label, minor, reason)| Line::new(label.clone(), *minor, *reason))
        .collect();
    for (field, used) in fields.iter().zip(&plan.uses) {
        let info = infos.get(field.row);
        match used {
            Use::Amount => amount_row = Some(row_of(RowKind::Item, &note, plan.amount, plan.printed, field)),
            Use::Fee => fee_row = Some(row_of(RowKind::Service, &fee_note, field.magnitude, field.magnitude, field)),
            Use::Line(reason) => {
                let minor = info.and_then(|info| info.amounts.get(field.index)).map_or(0, |amount| amount.minor);
                let label = if field.label.is_empty() {
                    info.map(|info| info.label_of(field.index)).unwrap_or_default()
                } else {
                    field.label.clone()
                };
                let mark = info.and_then(|info| info.amounts.get(field.index)).and_then(|amount| amount.mark);
                recognized.push(Line::marked(label, minor, *reason, mark));
            }
        }
    }
    let out: Vec<Row> = amount_row.into_iter().chain(fee_row).collect();
    let rows_sum = out.iter().filter(|row| row.included).try_fold(0_i64, |sum, row| sum.checked_add(row.amount_minor));
    let spent = signals.status == ConfirmationStatus::Spent;
    let printed = plan.total.is_some();
    let total_minor = plan.total.or_else(|| plan.amount.checked_add(plan.fee.unwrap_or(0))).filter(|total| *total > 0);
    let mut problems = Vec::new();
    if lines.is_empty() || median_score(lines).is_none_or(|score| score < MIN_MEDIAN_SCORE) {
        problems.push(Problem::Unreadable);
    }
    if out.is_empty() {
        problems.push(Problem::NoRows);
    } else if date.is_none() {
        problems.push(Problem::NoDate);
    }
    match signals.status {
        _ if out.is_empty() => {}
        ConfirmationStatus::Spent => {}
        ConfirmationStatus::Received => problems.push(Problem::MoneyReceived),
        ConfirmationStatus::Failed => problems.push(Problem::TransferFailed),
        ConfirmationStatus::NotCompleted => problems.push(Problem::NotCompleted),
    }
    Parse {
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
            rows_match_total: printed && spent && rows_sum.is_some() && rows_sum == plan.total,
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
        payee: found.payee.map(str::to_string),
        currency: options.currency.clone(),
        rate_needs: Vec::new(),
    }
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
        for label in ["Total", "Total Amount", "Total Amount Deducted", "Amount deducted", "Total Amount Sent"] {
            assert_eq!(class_of(label), Class::Total, "{label}");
        }
        for label in ["Available Balance:", "Transfer Limit:"] {
            assert_eq!(class_of(label), Class::Balance, "{label}");
        }
        for label in ["Transfer Successful!", "JUAN DELA CRUZ", "", "Reference Number"] {
            assert_eq!(class_of(label), Class::Other, "{label}");
        }
    }

    #[test]
    fn reference_labels_are_a_reference_word_or_a_record_number() {
        for label in ["Reference Number", "InstaPay Ref. No", "Transaction ID", "Payment ID", "Confirmation No."] {
            assert!(is_reference(&words(label)), "{label}");
        }
        for label in ["Transaction Fee", "Payment successful", "Confirm", "Notes (optional)"] {
            assert!(!is_reference(&words(label)), "{label}");
        }
    }
}
