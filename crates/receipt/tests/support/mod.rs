//! Made-up receipts written as layouts, turned into the PaddleOCR JSON shape. Every name, amount
//! and date here is invented. The JSON files under `tests/fixtures/` are these layouts; a test
//! checks that they match, and `AKON_RECEIPT_WRITE_FIXTURES=1 cargo test -p receipt` rewrites them.

#![allow(dead_code, clippy::unwrap_used, clippy::expect_used)]

use receipt::OcrPage;

const PAGE_WIDTH: f64 = 800.0;
const LEFT: f64 = 40.0;
const RIGHT: f64 = 760.0;
const CHAR_WIDTH: f64 = 18.0;
const LINE_HEIGHT: f64 = 30.0;
const LINE_PITCH: f64 = 44.0;
const TOP: f64 = 60.0;
const DEFAULT_SCORE: f64 = 0.98;
const STATUS_TOP: f64 = 2.0;
const STATUS_HEIGHT: f64 = 16.0;

#[derive(Clone)]
pub enum Place {
    Left(f64),
    Right(f64),
}

/// A segment whose left edge is at `left`.
pub fn left(left: f64, text: &str) -> (Place, String) {
    (Place::Left(left), text.into())
}

/// A segment whose right edge is at `right`.
pub fn right(right: f64, text: &str) -> (Place, String) {
    (Place::Right(right), text.into())
}

#[derive(Clone)]
pub struct Layout {
    pub name: &'static str,
    rows: Vec<Vec<(Place, String)>>,
    status: Vec<(Place, String)>,
    degrees: f64,
    curl: f64,
    score: f64,
}

impl Layout {
    pub fn new(name: &'static str) -> Self {
        Self { name, rows: Vec::new(), status: Vec::new(), degrees: 0.0, curl: 0.0, score: DEFAULT_SCORE }
    }

    /// A phone status bar above the first row (a screenshot): small segments at the very top.
    pub fn status(mut self, segments: &[(Place, String)]) -> Self {
        self.status = segments.to_vec();
        self
    }

    /// A text line at the left margin.
    pub fn text(mut self, text: &str) -> Self {
        self.rows.push(vec![(Place::Left(LEFT), text.into())]);
        self
    }

    /// A label at the left margin and an amount right-aligned in the amount column.
    pub fn item(mut self, label: &str, amount: &str) -> Self {
        self.rows.push(vec![(Place::Left(LEFT), label.into()), (Place::Right(RIGHT), amount.into())]);
        self
    }

    /// One segment right-aligned in the amount column.
    pub fn right(mut self, text: &str) -> Self {
        self.rows.push(vec![(Place::Right(RIGHT), text.into())]);
        self
    }

    /// A label, a unit-price column and the amount column.
    pub fn priced(mut self, label: &str, unit: &str, amount: &str) -> Self {
        self.rows.push(vec![
            (Place::Left(LEFT), label.into()),
            (Place::Right(560.0), unit.into()),
            (Place::Right(RIGHT), amount.into()),
        ]);
        self
    }

    /// Segments at explicit places.
    pub fn segments(mut self, segments: &[(Place, String)]) -> Self {
        self.rows.push(segments.to_vec());
        self
    }

    /// An empty band (no text) the height of one row.
    pub fn gap(mut self) -> Self {
        self.rows.push(Vec::new());
        self
    }

    /// Curled paper: each row of the top half turns by `degrees` around its own center, each row
    /// of the bottom half by `-degrees`.
    pub fn curled(mut self, degrees: f64) -> Self {
        self.curl = degrees;
        self
    }

    pub fn rotated(mut self, degrees: f64) -> Self {
        self.degrees = degrees;
        self
    }

    pub fn scored(mut self, score: f64) -> Self {
        self.score = score;
        self
    }

    fn height(&self) -> f64 {
        TOP * 2.0 + LINE_PITCH * self.rows.len() as f64
    }

    pub fn json(&self) -> String {
        let (center_x, center_y) = (PAGE_WIDTH / 2.0, self.height() / 2.0);
        let (sin, cos) = self.degrees.to_radians().sin_cos();
        let turn = |(x_px, y_px): (f64, f64)| {
            let (dx, dy) = (x_px - center_x, y_px - center_y);
            let point = [center_x + dx * cos - dy * sin, center_y + dx * sin + dy * cos];
            [(point[0] * 10.0).round() / 10.0, (point[1] * 10.0).round() / 10.0]
        };
        let mut lines = Vec::new();
        for (place, text) in &self.status {
            let width = CHAR_WIDTH * text.chars().count() as f64;
            let left = match place {
                Place::Left(left) => *left,
                Place::Right(right) => right - width,
            };
            let corners = [
                (left, STATUS_TOP),
                (left + width, STATUS_TOP),
                (left + width, STATUS_TOP + STATUS_HEIGHT),
                (left, STATUS_TOP + STATUS_HEIGHT),
            ]
            .map(turn);
            lines.push(serde_json::json!({ "text": text, "score": self.score, "box": corners }).to_string());
        }
        let half = self.rows.len() / 2;
        for (index, row) in self.rows.iter().enumerate() {
            let top = TOP + LINE_PITCH * index as f64;
            let row_degrees = if index < half { self.curl } else { -self.curl };
            let (row_sin, row_cos) = row_degrees.to_radians().sin_cos();
            let row_center = (center_x, top + LINE_HEIGHT / 2.0);
            let bend = |(x_px, y_px): (f64, f64)| {
                let (dx, dy) = (x_px - row_center.0, y_px - row_center.1);
                (row_center.0 + dx * row_cos - dy * row_sin, row_center.1 + dx * row_sin + dy * row_cos)
            };
            for (place, text) in row {
                let width = CHAR_WIDTH * text.chars().count() as f64;
                let left = match place {
                    Place::Left(left) => *left,
                    Place::Right(right) => right - width,
                };
                let corners =
                    [(left, top), (left + width, top), (left + width, top + LINE_HEIGHT), (left, top + LINE_HEIGHT)]
                        .map(bend)
                        .map(turn);
                lines.push(serde_json::json!({ "text": text, "score": self.score, "box": corners }).to_string());
            }
        }
        format!(
            "{{\"file\": \"{}.jpg\", \"width\": {}, \"height\": {}, \"lines\": [\n{}\n]}}\n",
            self.name,
            PAGE_WIDTH,
            self.height(),
            lines.join(",\n")
        )
    }

    pub fn page(&self) -> OcrPage {
        OcrPage::from_json(&self.json()).unwrap()
    }
}

pub fn restaurant() -> Layout {
    Layout::new("ph-restaurant")
        .text("KUSINA VERDE")
        .text("Brgy. Malinis, Lungsod")
        .text("VAT REG TIN: 000-111-222-00000")
        .text("12/28/2026 07:45 PM")
        .text("OR NO: 0004521")
        .segments(&[left(LEFT, "TABLE 7"), left(300.0, "PAX 2.00")])
        .text("CHKN ADOBO")
        .priced("2 @", "195.00", "390.00")
        .item("SINIGANG NA BABOY", "345.00")
        .item("GARLIC RICE", "120.00")
        .item("SUBTOTAL", "855.00")
        .item("Service Charge 10%", "85.50")
        .item("TOTAL AMOUNT DUE", "940.50")
        .item("CASH", "1,000.00")
        .item("CHANGE", "59.50")
        .item("VATable Sales", "763.39")
        .item("VAT Amount", "91.61")
        .item("VAT-Exempt Sales", "0.00")
        .text("THIS SERVES AS AN OFFICIAL RECEIPT")
}

pub fn tax_added() -> Layout {
    Layout::new("tax-added")
        .text("HARBOR DELI")
        .text("2026-12-20 12:15")
        .item("CLUB SANDWICH", "32.00")
        .item("LEMONADE", "18.00")
        .item("SUBTOTAL", "50.00")
        .item("SALES TAX", "4.00")
        .item("TOTAL", "54.00")
}

pub fn vat_added() -> Layout {
    Layout::new("vat-added")
        .text("PRINT HUB")
        .text("2026-12-19 09:30")
        .item("COLOR PRINT A4", "60.00")
        .item("LAMINATION", "40.00")
        .item("VAT 12%", "12.00")
        .item("TOTAL", "112.00")
}

pub fn discounts() -> Layout {
    Layout::new("discounts")
        .text("BOTIKA NI ALING NENA")
        .text("12/15/2026 10:02 AM")
        .item("VITAMIN C 500MG", "500.00")
        .item("PARACETAMOL 10S", "300.00")
        .item("SUBTOTAL", "800.00")
        .item("DISCOUNT 10%", "-80.00")
        .item("LESS 20% SC DISC", "-80.00")
        .item("TOTAL", "640.00")
}

pub fn slip() -> Layout {
    Layout::new("card-slip")
        .text("SARI BAY TRADING")
        .text("MERCHANT ID: 000012345678")
        .text("TERMINAL ID: 77881122")
        .text("BATCH NO: 000123  TRACE NO: 004567")
        .text("DATE: 2026/12/20  TIME: 13:02:11")
        .text("SALE")
        .item("TOTAL", "PHP 1,250.00")
        .text("APPROVAL CODE: 123456")
}

pub fn quantities() -> Layout {
    Layout::new("quantities")
        .text("PALENGKE MART")
        .text("Dec 22, 2026 18:40")
        .text("MAGNOLIA FRESH MILK 1L")
        .priced("2 @", "95.50", "191.00")
        .item("EGGS LARGE", "120.00")
        .right("2 PC x 60.00")
        .text("BANANA LAKATAN")
        .priced("0.534 KG @", "289.00/KG", "154.33")
        .item("3 SPANISH BREAD", "45.00")
        .item("4 Item(s)", "4.00")
        .item("TOTAL", "510.33")
}

pub fn confusions() -> Layout {
    Layout::new("ocr-confusions")
        .text("KAPE NI JUAN")
        .text("MEMBER SINCE 01/15/2026")
        .text("12/26/2026 08:10")
        .item("ICED COFFEE", "1O5.OO")
        .item("CROISSANT", "12S.00V")
        .item("TOTAL", "230.00")
}

pub fn tilted() -> Layout {
    Layout::new("tilted")
        .text("PANADERIA SUR")
        .text("12/24/2026 06:55 AM")
        .item("ENSAYMADA", "35.00")
        .item("PANDESAL 10PCS", "50.00")
        .item("HOT CHOCOLATE", "65.00")
        .item("TOTAL", "150.00")
        .rotated(7.0)
}

pub fn no_date() -> Layout {
    Layout::new("no-date")
        .text("TINDAHAN NI MANG BERT")
        .item("SOFTDRINKS 1.5L", "85.00")
        .item("CHICHARON", "40.00")
        .item("TOTAL", "125.00")
}

pub fn card_list() -> Layout {
    Layout::new("card-list")
        .text("Recent transactions")
        .item("Dec 28  PUREGOLD GROCERY", "-₱1,234.50")
        .item("Dec 27  WATSONS", "-₱1,500.00")
        .item("Dec 26  CLOUDFLARE", "-₱2,300.00")
        .item("Dec 25  PAYMENT - THANK YOU", "+₱5,000.00")
}

pub fn vat_no_total() -> Layout {
    Layout::new("vat-no-total")
        .text("PRINT HUB")
        .text("2026-12-19 09:30")
        .item("COLOR PRINT A4", "300.00")
        .item("LAMINATION", "200.00")
        .item("SUBTOTAL", "500.00")
        .item("VAT 12%", "60.00")
}

pub fn vat_no_total_no_subtotal() -> Layout {
    Layout::new("vat-no-total-no-subtotal")
        .text("PRINT HUB")
        .text("2026-12-19 09:30")
        .item("COLOR PRINT A4", "300.00")
        .item("LAMINATION", "200.00")
        .item("VAT 12%", "60.00")
}

pub fn vat_rounded() -> Layout {
    Layout::new("vat-rounded")
        .text("TEA HOUSE")
        .text("2026-12-18 15:20")
        .item("MILK TEA LARGE", "100.00")
        .item("CHEESE CAKE", "50.00")
        .item("SUBTOTAL", "150.00")
        .item("DISCOUNT 10%", "-15.00")
        .item("TOTAL", "135.00")
        .item("VATable Sales", "120.53")
        .item("VAT Amount", "14.46")
}

pub fn priced_above_total() -> Layout {
    Layout::new("priced-above-total")
        .text("BAG SHOP")
        .text("2026-12-17 11:00")
        .item("LEATHER BAG", "1,000.00")
        .item("DISCOUNT 50%", "-500.00")
        .item("TOTAL", "500.00")
}

pub fn keyword_names() -> Layout {
    Layout::new("keyword-names")
        .text("NUTS AND MORE")
        .text("2026-12-16 16:45")
        .item("CASHEW NUTS", "300.00")
        .item("DISCOVERY TOY", "250.00")
        .item("TAXI TOY CAR", "150.00")
        .item("TOTAL", "700.00")
}

pub fn card_list_refund() -> Layout {
    Layout::new("card-list-refund")
        .text("Recent transactions")
        .item("Dec 28  PUREGOLD GROCERY", "-₱1,234.50")
        .item("Dec 27  WATSONS", "-₱1,500.00")
        .item("Dec 26  REFUND LAZADA", "₱500.00")
}

pub fn card_statement() -> Layout {
    Layout::new("card-statement")
        .text("STATEMENT OF ACCOUNT")
        .item("Dec 20  SM SUPERMARKET", "2,345.00")
        .item("Dec 21  SHELL STATION", "1,500.00")
        .item("Dec 22  PAYMENT RECEIVED", "5,000.00 CR")
        .item("Dec 23  LAZADA ORDER", "899.00")
        .item("Dec 24  CASHBACK REBATE", "50.00")
        .item("Dec 26  ONLINE PAYMENT", "-1,000.00")
}

pub fn debit_credit_columns() -> Layout {
    Layout::new("debit-credit-columns")
        .text("ACCOUNT HISTORY")
        .segments(&[left(LEFT, "DATE"), left(160.0, "DESCRIPTION"), right(560.0, "DEBIT"), right(RIGHT, "CREDIT")])
        .segments(&[left(LEFT, "Dec 20"), left(160.0, "GROCERY MART"), right(560.0, "1,234.50")])
        .segments(&[left(LEFT, "Dec 21"), left(160.0, "PAYROLL"), right(RIGHT, "25,000.00")])
        .segments(&[left(LEFT, "Dec 22"), left(160.0, "MERALCO"), right(560.0, "3,210.00")])
        .segments(&[left(LEFT, "Dec 23"), left(160.0, "INTEREST"), right(RIGHT, "1.25")])
}

pub fn dash_debits() -> Layout {
    Layout::new("dash-debits")
        .text("Activity")
        .item("Dec 28  GROCERY", "– 1,234.50")
        .item("Dec 27  PHARMACY", "−450.00")
        .item("Dec 26  CASH IN", "2,000.00")
}

pub fn one_dated_row() -> Layout {
    Layout::new("one-dated-row").text("ORDERS").item("Dec 26  LAZADA ORDER", "899.00").item("SHOPEE ORDER", "120.00")
}

pub fn two_receipts_stacked() -> Layout {
    Layout::new("two-receipts-stacked")
        .text("FIRST BAKERY")
        .text("12/20/2026 07:00")
        .item("PANDESAL 10PCS", "50.00")
        .item("ENSAYMADA", "35.00")
        .item("TOTAL", "85.00")
        .item("CASH", "100.00")
        .item("CHANGE", "15.00")
        .text("SECOND PHARMACY")
        .text("12/20/2026 07:30")
        .item("VITAMIN C 500MG", "300.00")
        .item("BIOGESIC 10S", "45.00")
        .item("TOTAL", "345.00")
}

pub fn two_receipts_side_by_side() -> Layout {
    Layout::new("two-receipts-side-by-side")
        .segments(&[left(LEFT, "FIRST BAKERY"), left(420.0, "SECOND PHARMACY")])
        .segments(&[left(LEFT, "PANDESAL"), right(360.0, "50.00"), left(420.0, "BIOGESIC"), right(RIGHT, "45.00")])
        .segments(&[left(LEFT, "ENSAYMADA"), right(360.0, "35.00"), left(420.0, "VITAMIN C"), right(RIGHT, "300.00")])
        .segments(&[left(LEFT, "TOTAL"), right(360.0, "85.00"), left(420.0, "TOTAL"), right(RIGHT, "345.00")])
}

pub fn tilted_long() -> Layout {
    let mut layout = Layout::new("tilted-long").text("SUPERMARKET EXPRESS").text("12/23/2026 17:05");
    let items = [
        ("WHITE BREAD LOAF", "65.00"),
        ("FRESH MILK 1L", "98.00"),
        ("EGGS DOZEN", "120.00"),
        ("BANANAS BUNCH", "75.00"),
        ("CANNED TUNA", "42.00"),
        ("INSTANT NOODLES", "16.00"),
        ("COOKING OIL 1L", "110.00"),
        ("WHITE SUGAR 1KG", "85.00"),
        ("COFFEE 3IN1 PACK", "150.00"),
        ("DISH SOAP", "55.00"),
        ("TOILET PAPER", "130.00"),
        ("SHAMPOO SACHETS", "60.00"),
        ("TOOTHPASTE", "89.00"),
        ("RICE 5KG", "300.00"),
    ];
    for (name, amount) in items {
        layout = layout.item(name, amount);
    }
    layout.item("TOTAL", "1,395.00").rotated(14.0)
}

pub fn curled() -> Layout {
    Layout::new("curled")
        .text("CORNER CAFETERIA")
        .item("BEEF TAPA MEAL", "145.00")
        .item("CHICKEN ADOBO MEAL", "135.00")
        .item("PORK SINIGANG BOWL", "160.00")
        .gap()
        .gap()
        .gap()
        .item("ICED CALAMANSI JUICE", "45.00")
        .item("LECHE FLAN SLICE", "55.00")
        .item("TOTAL AMOUNT", "540.00")
        .curled(-5.0)
}

pub fn debit_credit_balance() -> Layout {
    Layout::new("debit-credit-balance")
        .text("ACCOUNT HISTORY")
        .segments(&[
            left(LEFT, "DATE"),
            left(140.0, "DESCRIPTION"),
            right(470.0, "DEBIT"),
            right(610.0, "CREDIT"),
            right(RIGHT, "BALANCE"),
        ])
        .segments(&[
            left(LEFT, "Dec 20"),
            left(140.0, "GROCERY MART"),
            right(470.0, "1,234.50"),
            right(RIGHT, "28,765.50"),
        ])
        .segments(&[left(LEFT, "Dec 21"), left(140.0, "PAYROLL"), right(610.0, "25,000.00"), right(RIGHT, "53,765.50")])
        .segments(&[left(LEFT, "Dec 22"), left(140.0, "MERALCO"), right(470.0, "3,210.00"), right(RIGHT, "50,555.50")])
}

pub fn running_balance() -> Layout {
    Layout::new("running-balance")
        .text("Transactions")
        .segments(&[left(LEFT, "Dec 20  GROCERY MART"), right(620.0, "-1,234.50"), right(RIGHT, "28,765.50")])
        .segments(&[left(LEFT, "Dec 21  INSTAPAY IN"), right(620.0, "+25,000.00"), right(RIGHT, "53,765.50")])
        .segments(&[left(LEFT, "Dec 22  MERALCO"), right(620.0, "-3,210.00"), right(RIGHT, "50,555.50")])
        .segments(&[left(LEFT, "Dec 23  SHOPEE"), right(620.0, "-555.50"), right(RIGHT, "50,000.00")])
}

pub fn running_balance_newest_first() -> Layout {
    Layout::new("running-balance-newest-first")
        .text("Transactions")
        .segments(&[left(LEFT, "Dec 23  SHOPEE"), right(620.0, "-555.50"), right(RIGHT, "50,000.00")])
        .segments(&[left(LEFT, "Dec 22  MERALCO"), right(620.0, "-3,210.00"), right(RIGHT, "50,555.50")])
        .segments(&[left(LEFT, "Dec 21  INSTAPAY IN"), right(620.0, "+25,000.00"), right(RIGHT, "53,765.50")])
        .segments(&[left(LEFT, "Dec 20  GROCERY MART"), right(620.0, "-1,234.50"), right(RIGHT, "28,765.50")])
}

pub fn debit_credit_balance_short() -> Layout {
    Layout::new("debit-credit-balance-short")
        .text("ACCOUNT HISTORY")
        .segments(&[
            left(LEFT, "DATE"),
            left(140.0, "DESCRIPTION"),
            right(470.0, "DEBIT"),
            right(610.0, "CREDIT"),
            right(RIGHT, "BALANCE"),
        ])
        .segments(&[
            left(LEFT, "Dec 20"),
            left(140.0, "GROCERY MART"),
            right(470.0, "1,234.50"),
            right(RIGHT, "28,765.50"),
        ])
        .segments(&[left(LEFT, "Dec 21"), left(140.0, "PAYROLL"), right(610.0, "25,000.00"), right(RIGHT, "53,765.50")])
}

pub fn same_unit_quantities() -> Layout {
    Layout::new("same-unit-quantities")
        .text("BAKESHOP")
        .text("12/11/2026 09:15")
        .priced("1 @ ENSAYMADA", "50.00", "50.00")
        .priced("2 @ SPANISH BREAD", "50.00", "100.00")
        .priced("3 @ CHEESE BREAD", "50.00", "150.00")
        .priced("4 @ UBE PANDESAL", "50.00", "200.00")
        .item("TOTAL", "500.00")
}

pub fn cut_off_quantities() -> Layout {
    Layout::new("cut-off-quantities")
        .text("BAKESHOP")
        .text("12/11/2026 09:15")
        .priced("1 @ ENSAYMADA", "50.00", "50.00")
        .priced("2 @ SPANISH BREAD", "50.00", "100.00")
        .priced("3 @ CHEESE BREAD", "50.00", "150.00")
        .priced("4 @ UBE PANDESAL", "50.00", "200.00")
}

pub fn statement_due_on_top() -> Layout {
    Layout::new("statement-due-on-top")
        .text("CREDIT CARD STATEMENT")
        .item("TOTAL AMOUNT DUE", "11,965.00")
        .item("MINIMUM AMOUNT DUE", "850.00")
        .item("Dec 20  SM SUPERMARKET", "2,345.00")
        .item("Dec 21  SHELL STATION", "1,500.00")
        .item("Dec 22  PAYMENT RECEIVED", "5,000.00")
}

pub fn statement_total_and_payment() -> Layout {
    Layout::new("statement-total-and-payment")
        .text("STATEMENT OF ACCOUNT")
        .item("Dec 20  SM SUPERMARKET", "2,345.00")
        .item("Dec 21  SHELL STATION", "1,500.00")
        .item("Dec 22  PAYMENT RECEIVED", "5,000.00")
        .item("TOTAL", "3,845.00")
}

pub fn one_balance_step() -> Layout {
    Layout::new("one-balance-step")
        .text("Activity")
        .segments(&[left(LEFT, "Dec 20  PADALA"), right(620.0, "350.00"), right(RIGHT, "1,125.50")])
        .segments(&[left(LEFT, "Dec 21  LOAD"), right(620.0, "275.25"), right(RIGHT, "1,400.75")])
}

pub fn thanks_with_total() -> Layout {
    Layout::new("thanks-with-total")
        .text("STATEMENT OF ACCOUNT")
        .item("SM SUPERMARKET", "2,345.00")
        .item("BPI ONLINE PAYMENT - THANK YOU", "5,000.00")
        .item("TOTAL", "2,345.00")
}

pub fn mixed_with_debit_total() -> Layout {
    Layout::new("mixed-with-debit-total")
        .text("Activity")
        .item("Dec 20  SALARY", "30,000.00")
        .item("Dec 21  BONUS", "5,000.00")
        .item("Dec 22  GROCERY", "-1,000.00")
        .item("Dec 23  RENT", "-10,000.00")
        .item("TOTAL SPENT", "11,000.00")
}

pub fn mixed_with_negative_total() -> Layout {
    Layout::new("mixed-with-negative-total")
        .text("Activity")
        .item("Dec 20  SALARY", "30,000.00")
        .item("Dec 21  BONUS", "5,000.00")
        .item("Dec 22  GROCERY", "-1,000.00")
        .item("Dec 23  RENT", "-10,000.00")
        .item("TOTAL", "-11,000.00")
}

pub fn debits_total_not_sum() -> Layout {
    Layout::new("debits-total-not-sum")
        .text("December spending")
        .item("Dec 28  PUREGOLD GROCERY", "-₱1,234.50")
        .item("Dec 27  WATSONS", "-₱1,500.00")
        .item("Dec 26  JOLLIBEE", "-₱265.50")
        .item("TOTAL SPENT", "₱9,999.00")
}

pub fn two_and_two() -> Layout {
    Layout::new("two-and-two")
        .text("Activity")
        .item("Dec 20  SM SUPERMARKET", "2,345.00")
        .item("Dec 21  MERCURY DRUG", "450.00")
        .item("Dec 22  LAZADA", "-899.00")
        .item("Dec 23  SHOPEE", "-300.00")
}

pub fn numeric_dated_list() -> Layout {
    Layout::new("numeric-dated-list")
        .text("Transaction history")
        .item("2026-12-28 10:15  GRAB", "-₱250.00")
        .item("2026-12-27 19:40  JOLLIBEE", "-₱320.00")
        .item("2026-12-26 08:05  MERALCO", "-₱2,500.00")
}

pub fn numeric_dated_list_unsigned() -> Layout {
    Layout::new("numeric-dated-list-unsigned")
        .text("Transaction history")
        .item("12/28/2026 10:15  GRAB", "250.00")
        .item("12/27/2026 19:40  JOLLIBEE", "320.00")
        .item("12/26/2026 08:05  MERALCO", "2,500.00")
}

pub fn cut_off_credit_words() -> Layout {
    Layout::new("cut-off-credit-words")
        .text("ARCADE CITY")
        .text("12/10/2026 15:00")
        .item("COKE 1L", "60.00")
        .item("BOTTLE DEPOSIT", "10.00")
        .item("GAME CREDITS", "500.00")
}

pub fn unsigned_credit_words_list() -> Layout {
    Layout::new("unsigned-credit-words-list")
        .text("Activity")
        .item("Dec 28  STEAM GAME CREDITS", "500.00")
        .item("Dec 27  GRAB", "250.00")
        .item("Dec 26  HOTEL DEPOSIT", "2,000.00")
        .item("Dec 25  REFUND LAZADA", "300.00")
}

pub fn noise_words_in_names() -> Layout {
    Layout::new("noise-words-in-names")
        .text("Activity")
        .item("Dec 28  NAIA TERMINAL 3 PARKING", "-₱300.00")
        .item("Dec 27  DATE NIGHT RESTO", "-₱1,200.00")
        .item("Dec 26  BATCH COFFEE", "-₱180.00")
        .item("Dec 25  WATSONS", "-₱500.00")
}

pub fn daily_totals() -> Layout {
    Layout::new("daily-totals")
        .text("Activity")
        .item("Dec 28  GRAB", "-₱100.00")
        .item("Dec 28  JOLLIBEE", "-₱200.00")
        .item("TOTAL", "-₱300.00")
        .item("Dec 27  WATSONS", "-₱400.00")
        .item("Dec 27  MERCURY DRUG", "-₱500.00")
}

pub fn daily_totals_positive() -> Layout {
    Layout::new("daily-totals-positive")
        .text("Activity")
        .item("Dec 28  GRAB", "100.00")
        .item("Dec 28  JOLLIBEE", "200.00")
        .item("TOTAL", "300.00")
        .item("Dec 27  WATSONS", "400.00")
        .item("Dec 27  MERCURY DRUG", "500.00")
}

pub fn due_on_top_undated() -> Layout {
    Layout::new("due-on-top-undated")
        .text("CREDIT CARD STATEMENT")
        .item("TOTAL AMOUNT DUE", "11,965.00")
        .item("SM SUPERMARKET", "2,345.00")
        .item("SHELL STATION", "1,500.00")
}

pub fn debits_salary_total() -> Layout {
    Layout::new("debits-salary-total")
        .text("Activity")
        .item("Dec 20  GROCERY", "-1,234.50")
        .item("Dec 21  SALARY", "25,000.00")
        .item("Dec 22  MERALCO", "-3,210.00")
        .item("TOTAL", "20,555.50")
}

pub fn above_total_plain() -> Layout {
    Layout::new("above-total-plain")
        .text("CAKE HOUSE")
        .text("12/09/2026 16:00")
        .item("CHOCOLATE CAKE", "250.00")
        .item("TOTAL", "200.00")
}

pub fn keyword_purchases_bazaar() -> Layout {
    Layout::new("keyword-purchases-bazaar")
        .text("BAZAAR")
        .text("12/07/2026 11:00")
        .item("CASH BOX", "450.00")
        .item("CHANGE PURSE", "150.00")
        .item("TOTAL", "600.00")
        .item("CASH", "1,000.00")
        .item("CHANGE", "400.00")
}

pub fn keyword_purchases_mall() -> Layout {
    Layout::new("keyword-purchases-mall")
        .text("MALL")
        .text("12/07/2026 12:00")
        .item("POINTS CAFE LATTE", "180.00")
        .item("DISCOUNT VARIETY SOAP", "45.00")
        .item("AMOUNT TOY", "99.00")
        .item("TOTAL", "324.00")
}

pub fn keyword_purchases_list() -> Layout {
    Layout::new("keyword-purchases-list")
        .text("Expenses")
        .item("TOTAL GYM MONTHLY", "1,500.00")
        .item("BALANCE YOGA CLASS", "800.00")
        .item("GRAB", "250.00")
}

pub fn keyword_purchases_shaker() -> Layout {
    Layout::new("keyword-purchases-shaker")
        .text("SPORTS HUB")
        .text("12/07/2026 13:00")
        .item("TOTAL GYM SHAKER", "350.00")
        .item("PROTEIN BAR", "120.00")
        .item("TOTAL", "470.00")
}

pub fn keyword_purchases_bike() -> Layout {
    Layout::new("keyword-purchases-bike")
        .text("BIKE SHOP")
        .text("12/07/2026 14:00")
        .item("BALANCE BIKE", "2,500.00")
        .item("HELMET", "800.00")
        .item("TOTAL", "3,300.00")
}

pub fn keyword_purchases_gifts() -> Layout {
    Layout::new("keyword-purchases-gifts")
        .text("GIFT SHOP")
        .text("12/07/2026 15:00")
        .item("CREDIT CARD HOLDER", "250.00")
        .item("VOUCHER 1000 GIFT", "1,000.00")
        .item("GCASH CASH IN FEE", "20.00")
        .item("TOTAL", "1,270.00")
}

pub fn undated_rows_after_total() -> Layout {
    Layout::new("undated-rows-after-total")
        .text("Activity")
        .item("GRAB", "100.00")
        .item("JOLLIBEE", "200.00")
        .item("TOTAL", "300.00")
        .item("WATSONS", "400.00")
        .item("MERCURY DRUG", "500.00")
}

pub fn two_items_one_row() -> Layout {
    Layout::new("two-items-one-row")
        .text("SARI STORE")
        .text("12/08/2026 09:00")
        .segments(&[left(LEFT, "COKE"), right(360.0, "50.00"), left(420.0, "SPRITE"), right(RIGHT, "100.00")])
        .item("TOTAL", "150.00")
}

pub fn detail_with_line_total() -> Layout {
    Layout::new("detail-with-line-total")
        .text("MILK TEA BAR")
        .text("12/08/2026 10:00")
        .item("ICED TEA", "45.00")
        .item("x2", "90.00")
        .item("TOTAL", "90.00")
}

pub fn statement_summary() -> Layout {
    Layout::new("statement-summary")
        .text("CREDIT CARD STATEMENT")
        .item("PREVIOUS BALANCE", "8,120.00")
        .item("Dec 20  SM SUPERMARKET", "2,345.00")
        .item("Dec 21  SHELL STATION", "1,500.00")
        .item("STATEMENT BALANCE", "11,965.00")
        .item("MINIMUM AMOUNT DUE", "850.00")
        .item("CREDIT LIMIT", "50,000.00")
        .item("AVAILABLE CREDIT", "38,035.00")
}

pub fn statement_balances_only() -> Layout {
    Layout::new("statement-balances-only")
        .text("CREDIT CARD STATEMENT")
        .item("STATEMENT BALANCE", "11,965.00")
        .item("MINIMUM AMOUNT DUE", "850.00")
        .item("CREDIT LIMIT", "50,000.00")
}

pub fn bills_payment() -> Layout {
    Layout::new("bills-payment")
        .text("Recent transactions")
        .item("Dec 28  BILLS PAYMENT MERALCO", "-₱2,500.00")
        .item("Dec 27  WATSONS", "-₱1,500.00")
        .item("Dec 26  GROCERY", "-₱900.00")
        .item("Dec 25  PAYMENT THANK YOU", "+₱5,000.00")
}

pub fn receipt_credit_words() -> Layout {
    Layout::new("receipt-credit-words")
        .text("ALL IN ONE STORE")
        .text("12/15/2026 13:10")
        .item("BOTTLE DEPOSIT", "10.00")
        .item("GAME CREDITS", "500.00")
        .item("REF 2-DOOR DOWN PAYMENT", "5,000.00")
        .item("TOTAL", "5,510.00")
}

pub fn debit_list_with_total() -> Layout {
    Layout::new("debit-list-with-total")
        .text("December spending")
        .item("Dec 28  PUREGOLD GROCERY", "-₱1,234.50")
        .item("Dec 27  WATSONS", "-₱1,500.00")
        .item("Dec 26  JOLLIBEE", "-₱265.50")
        .item("TOTAL SPENT", "₱3,000.00")
}

pub fn receipt_negative_lines() -> Layout {
    Layout::new("receipt-negative-lines")
        .text("BEAUTY CORNER")
        .text("12/14/2026 17:40")
        .item("SHAMPOO 1L", "500.00")
        .item("SC 20%", "-50.00")
        .item("PWD", "-30.00")
        .item("TOTAL", "420.00")
}

pub fn mixed_signs() -> Layout {
    Layout::new("mixed-signs")
        .text("Activity")
        .item("Dec 20  SM SUPERMARKET", "2,345.00")
        .item("Dec 21  LAZADA", "-899.00")
        .item("Dec 22  SHOPEE", "-300.00")
}

pub fn cr_marks() -> Layout {
    Layout::new("cr-marks")
        .text("STATEMENT OF ACCOUNT")
        .item("Dec 20  SM SUPERMARKET", "2,345.00")
        .item("Dec 21  ONLINE TRANSFER", "5,000.00 CR")
        .segments(&[left(LEFT, "Dec 22  INSTAPAY IN"), right(700.0, "3,000.00"), right(RIGHT, "CR")])
        .item("Dec 23  LAZADA ORDER", "899.00")
}

pub fn dated_item_name() -> Layout {
    Layout::new("dated-item-name")
        .text("MINI STOP")
        .text("12/13/2026 21:05")
        .item("MAY 5 NOODLES PACK", "45.00")
        .item("TOTAL", "45.00")
}

pub fn reprinted_total() -> Layout {
    Layout::new("reprinted-total")
        .text("CORNER BAKERY")
        .text("12/12/2026 08:00")
        .item("PANDESAL 10PCS", "50.00")
        .item("CHEESE ROLL", "100.00")
        .item("TOTAL", "150.00")
        .item("CASH", "200.00")
        .item("CHANGE", "50.00")
        .item("LOYALTY POINTS EARNED", "12.00")
        .item("TOTAL SALES", "150.00")
}

pub fn blurry() -> Layout {
    Layout::new("blurry").text("K#S1 V3R").item("CHK ADB", "39O.0O").item("T0TL", "39O.0O").scored(0.31)
}

/// A bank's transfer result: the amount as a headline and again as "Transfer Amount", a fee
/// printed but waived ("FREE") and a total that repeats the amount.
pub fn transfer_bank_free_fee() -> Layout {
    Layout::new("transfer-bank-free-fee")
        .status(&[left(LEFT, "9:41"), right(RIGHT, "5.00")])
        .text("Transfer Result")
        .segments(&[left(280.0, "Transfer Successful!")])
        .segments(&[left(280.0, "PHP 2,345.67")])
        .item("From", "JUAN DELA CRUZ")
        .item("To", "MARIA SANTOS")
        .right("Acct. No.: 000111222333")
        .item("Transfer Amount", "PHP 2,345.67")
        .item("Transfer Fee", "PHP 15.00 FREE")
        .item("Total Amount", "PHP 2,345.67")
        .item("Reference Number", "123456")
        .item("Transfer Method", "InstaPay")
        .item("Transaction Date & Time", "14 Mar 2026, 10:15")
        .segments(&[left(340.0, "Done")])
}

/// An e-wallet transfer: "Amount", a zero "Fee" and "Total" as label and value pairs.
pub fn transfer_wallet_zero_fee() -> Layout {
    Layout::new("transfer-wallet-zero-fee")
        .status(&[left(LEFT, "7:38"), right(RIGHT, "3.00")])
        .segments(&[left(330.0, "Transferred")])
        .segments(&[left(330.0, "₱3,200.00")])
        .item("InstaPay", "Instant transfer")
        .item("From", "PEDRO R*** S*****")
        .item("To", "ANA REYES")
        .item("Note", "rent share")
        .item("Purpose", "Payment")
        .item("Amount", "3,200.00")
        .item("Fee", "P0.00")
        .item("Total", "P3,200.00")
        .item("Reference No.", "ABC123456789")
        .item("Date", "March 2 2026 at 09:05 AM")
}

/// A wallet's "sent money" page: a "- ₱" headline, then a fee above zero and no total.
pub fn transfer_headline_fee() -> Layout {
    Layout::new("transfer-headline-fee")
        .segments(&[left(300.0, "Sent money via")])
        .text("- P1,500.00")
        .text("InstaPay")
        .segments(&[left(420.0, "Mar 7, 2026, 04:02 pm")])
        .text("You can confirm the status of your transaction with your recipient.")
        .item("Account type", "Some Wallet Inc.")
        .item("Account name", "J** D***")
        .item("Transfer Fee", "P15.00")
        .item("Reference ID", "A1B2 C3D4 E5F6")
}

/// A bank app's transfer: each label on its own line with the value on the line below.
pub fn transfer_label_above() -> Layout {
    Layout::new("transfer-label-above")
        .text("Transfer successful!")
        .text("Friday, Dec 18 2026; 10:37:10 PM (GMT +8)")
        .text("Confirmation No. 5551112223334")
        .text("Sent via MYBANK")
        .text("Transfer to")
        .text("JUAN D. (QR Code)")
        .text("Transfer amount")
        .text("PHP 5,000.00")
        .text("Fee")
        .text("PHP 0.00")
        .segments(&[left(300.0, "New transfer")])
}

/// "Amounting to" over its amount, a zero transaction fee and the total amount deducted; a
/// notification above repeats the amount, and no date is printed.
pub fn transfer_amounting_to() -> Layout {
    Layout::new("transfer-amounting-to")
        .text("Bank Transfer Successful")
        .text("You have transferred Php 4,100.00 to Some Bank")
        .segments(&[left(260.0, "BANK TRANSFER")])
        .segments(&[left(280.0, "SUCCESSFUL")])
        .segments(&[left(300.0, "ANA REYES")])
        .segments(&[left(300.0, "XXXXXXX1234")])
        .segments(&[left(300.0, "Amounting to")])
        .segments(&[left(260.0, "PHP 4,100.00")])
        .item("Transaction Fee", "PHP 0.00")
        .item("Total Amount Deducted", "PHP 4,100.00")
        .segments(&[left(300.0, "Reference Number")])
        .segments(&[left(300.0, "PF886533")])
}

/// Only the fee and the total amount deducted are printed, each under its label.
pub fn transfer_total_deducted() -> Layout {
    Layout::new("transfer-total-deducted")
        .status(&[left(LEFT, "12:45"), right(RIGHT, "4.00")])
        .segments(&[left(300.0, "Bank Transfer")])
        .text("Bank Transfer To")
        .text("SOME BANK")
        .text("XXXXXXX2302")
        .text("Transaction Fee")
        .text("PHP 0.00")
        .text("Total Amount Deducted")
        .text("PHP 2,500.00")
        .text("Status")
        .text("Successful")
        .text("Date and Time")
        .text("January 20, 2026, 12:44:29 PM")
}

/// A transfer with a fee above zero: the headline and the total are the amount plus the fee.
pub fn transfer_fee_in_total() -> Layout {
    Layout::new("transfer-fee-in-total")
        .segments(&[left(330.0, "Transferred")])
        .segments(&[left(330.0, "₱1,015.00")])
        .item("From", "PEDRO S*****")
        .item("To", "ANA REYES")
        .item("Amount", "₱1,000.00")
        .item("Fee", "₱15.00")
        .item("Total", "₱1,015.00")
        .item("Reference No.", "XYZ987654321")
        .item("Date", "February 28 2026 at 09:05 AM")
}

/// A QR purchase: a "-₱" headline and the merchant's details.
pub fn payment_qr() -> Layout {
    Layout::new("payment-qr")
        .segments(&[left(300.0, "Purchased from")])
        .text("-P749.00")
        .text("KAPE CORNER")
        .segments(&[left(420.0, "Sep 23, 2026, 12:42 PM")])
        .item("Paid using", "QRPh")
        .item("Merchant ID", "89")
        .item("Reference ID", "475D B921 8FB3")
        .item("Invoice No", "638348")
}

/// A wallet payment to a merchant: "Paid to merchant" and its amount.
pub fn payment_merchant() -> Layout {
    Layout::new("payment-merchant")
        .status(&[left(LEFT, "10:26"), right(RIGHT, "5.00")])
        .segments(&[left(200.0, "Payment successful")])
        .segments(&[left(300.0, "Paid with wallet")])
        .item("Merchant", "KAPE CORNER 7408")
        .item("Paid to merchant", "P745.00")
        .item("Paid on", "07 Jun 2026, 10:26 PM")
        .item("Payment ID", "D4E4 45F0 70CA")
}

/// Mobile load bought in a wallet: a "- ₱" headline and the product.
pub fn payment_load() -> Layout {
    Layout::new("payment-load")
        .segments(&[left(330.0, "Purchased on")])
        .text("- P100.00")
        .text("WALLET")
        .segments(&[left(LEFT, "Completed"), right(RIGHT, "Aug 19, 2026, 02:04 AM")])
        .item("Recipient", "09170000000")
        .item("Product name", "LOAD 80")
        .item("Reference ID", "D169 4D5A B948")
}

/// A failed transfer: the same amounts as a successful one, but nothing was sent.
pub fn transfer_failed() -> Layout {
    Layout::new("transfer-failed")
        .text("Transfer Result")
        .segments(&[left(300.0, "Transfer Failed!")])
        .text("The recipient's account is not valid.")
        .segments(&[left(330.0, "PHP 1.00")])
        .item("From", "JUAN DELA CRUZ")
        .item("To", "ANA REYES")
        .item("Transfer Amount", "PHP 1.00")
        .item("Transfer Fee", "PHP 15.00 FREE")
        .item("Total Amount", "PHP 1.00")
        .item("Reference Number", "060985")
        .item("Transaction Date & Time", "27 Jun 2026 13:28")
}

/// Money received: the page of an incoming transfer.
pub fn transfer_received() -> Layout {
    Layout::new("transfer-received")
        .segments(&[left(300.0, "You received")])
        .segments(&[left(300.0, "₱2,000.00")])
        .item("From", "PEDRO SANTOS")
        .item("Amount", "₱2,000.00")
        .item("Reference No.", "778899001122")
        .item("Date", "15 Nov 2026 at 11:20 AM")
}

/// A transfer form before sending: a balance and a limit, no amount entered yet.
pub fn transfer_form() -> Layout {
    Layout::new("transfer-form")
        .status(&[left(LEFT, "6:23"), right(RIGHT, "5.00")])
        .text("Transfer")
        .text("ANA REYES")
        .text("Some Bank")
        .text("Acct. No.: 930500000000")
        .text("PHP 0")
        .text("Available Balance: PHP 5,040.73")
        .text("Transfer Limit: PHP 50,000.00")
        .item("Transfer Method", "instaPay>")
        .item("Processing Time", "Realtime")
        .text("Transfer Fee")
        .text("Notes (optional)")
        .segments(&[left(340.0, "Next")])
}

/// A charged fee that the printed amount already includes: "Amount" equals "Total".
pub fn transfer_fee_included() -> Layout {
    Layout::new("transfer-fee-included")
        .segments(&[left(280.0, "Transfer Successful")])
        .item("Amount", "PHP 515.00")
        .item("Fee", "PHP 15.00")
        .item("Total", "PHP 515.00")
        .item("Reference No.", "REF111222")
        .item("Date", "01 Mar 2026, 09:15")
}

/// Only the fee and the total amount sent are printed: the amount is the total minus the fee.
pub fn transfer_total_sent_fee() -> Layout {
    Layout::new("transfer-total-sent-fee")
        .segments(&[left(280.0, "Transfer Successful")])
        .text("01 Mar 2026")
        .item("Transfer Fee", "P15.00")
        .item("Total Amount Sent", "P515.00")
        .item("Reference No.", "REF333444")
}

/// A review screen before sending: amount, fee and total, then a Confirm button.
pub fn transfer_review_before_sending() -> Layout {
    Layout::new("transfer-review-before-sending")
        .text("Review transfer")
        .text("Send to JUAN DELA CRUZ")
        .item("Amount", "PHP 500.00")
        .item("Fee", "PHP 15.00")
        .item("Total", "PHP 515.00")
        .segments(&[left(330.0, "Confirm")])
}

/// A send-money form with the amount typed in, the balance and a Next button.
pub fn transfer_send_form_with_amount() -> Layout {
    Layout::new("transfer-send-form-with-amount")
        .text("Send Money")
        .item("Amount", "PHP 500.00")
        .text("Available Balance: PHP 5,040.73")
        .segments(&[left(350.0, "Next")])
}

/// Money credited to the account: an incoming transfer.
pub fn transfer_credited() -> Layout {
    Layout::new("transfer-credited")
        .text("Money credited to your account")
        .item("Amount", "PHP 500.00")
        .item("Reference No.", "778899")
        .item("Date", "02 Mar 2026, 10:00")
}

/// A "Receive money" page of a transfer from someone.
pub fn transfer_receive_money() -> Layout {
    Layout::new("transfer-receive-money")
        .text("Receive money")
        .text("Transfer from PEDRO SANTOS")
        .item("Amount", "PHP 500.00")
        .item("Ref No.", "665544")
}

/// A payment to a merchant whose name has the word "Transfer" in it.
pub fn payment_named_transfer() -> Layout {
    Layout::new("payment-named-transfer")
        .segments(&[left(280.0, "Payment successful")])
        .item("Paid to", "TRANSFER CAFE")
        .item("Amount", "PHP 180.00")
        .item("Reference ID", "AB12 CD34")
}

/// A fee named after a bank: the fee row's note stays the generic word.
pub fn transfer_bank_named_fee() -> Layout {
    Layout::new("transfer-bank-named-fee")
        .segments(&[left(280.0, "Transfer Successful")])
        .item("Amount", "PHP 1,000.00")
        .item("SOMEBANK Fee", "PHP 25.00")
        .item("Total", "PHP 1,025.00")
        .item("Reference Number", "445566")
}

/// A transaction history with two equal transfers, each label on the line above its amount.
pub fn transfer_list_equal_label_above() -> Layout {
    Layout::new("transfer-list-equal-label-above")
        .text("Transaction history")
        .text("Transfer to JUAN")
        .text("-PHP 500.00")
        .text("Mar 1, 2026")
        .text("Transfer to ANA")
        .text("-PHP 500.00")
        .text("Mar 2, 2026")
}

/// Two equal amounts as bare headlines, each with its own date.
pub fn transfer_list_equal_headlines() -> Layout {
    Layout::new("transfer-list-equal-headlines")
        .text("Sent")
        .text("-P500.00")
        .text("Mar 1, 2026")
        .text("-P500.00")
        .text("Mar 2, 2026")
}

/// Two equal "Amount" rows, each followed by its own date.
pub fn transfer_list_equal_amounts() -> Layout {
    Layout::new("transfer-list-equal-amounts")
        .text("Transfers")
        .item("Amount", "500.00")
        .text("Mar 1")
        .item("Amount", "500.00")
        .text("Mar 2")
}

/// Two fees of different values beside one amount: not sure which money left.
pub fn transfer_two_fees() -> Layout {
    Layout::new("transfer-two-fees")
        .segments(&[left(280.0, "Transfer Successful")])
        .item("Amount", "PHP 500.00")
        .item("Service Fee", "PHP 10.00")
        .item("InstaPay Fee", "PHP 15.00")
        .item("Reference No.", "123123")
}

/// A cashback line beside the amount and a total that is neither.
pub fn payment_cashback() -> Layout {
    Layout::new("payment-cashback")
        .segments(&[left(280.0, "Payment successful")])
        .item("Amount", "PHP 500.00")
        .item("Cashback", "PHP 5.00")
        .item("Total", "PHP 495.00")
        .item("Reference ID", "CB1 CB2")
}

/// Points earned beside the amount.
pub fn payment_points() -> Layout {
    Layout::new("payment-points")
        .segments(&[left(280.0, "Payment successful")])
        .item("Paid to merchant", "PHP 300.00")
        .item("Points earned", "3.00")
        .item("Reference ID", "PT1 PT2")
}

/// A one-item receipt paid by transfer: it stays a receipt with its item name.
pub fn receipt_paid_by_transfer() -> Layout {
    Layout::new("receipt-paid-by-transfer")
        .text("KAPE SHOP")
        .item("LATTE", "150.00")
        .item("Amount", "150.00")
        .text("Paid via transfer")
}

/// A card-terminal slip with an "Amount" line, a merchant and a reference: still a slip.
pub fn slip_with_amount_and_reference() -> Layout {
    Layout::new("slip-with-amount-and-reference")
        .text("SARI BAY TRADING")
        .text("MERCHANT ID: 000012345678")
        .text("TERMINAL ID: 77881122")
        .text("BATCH NO: 000123  TRACE NO: 004567")
        .text("SALE")
        .item("AMOUNT", "PHP 1,250.00")
        .text("REF NO: 556677")
        .text("APPROVAL CODE: 123456")
}

/// A notification above the page repeats the amount in a sentence ("You sent ₱500.00 to …").
pub fn transfer_you_sent_notification() -> Layout {
    Layout::new("transfer-you-sent-notification")
        .segments(&[left(LEFT, "Transfer successful"), right(RIGHT, "Just now")])
        .text("You sent P500.00 to ANA R*** at Some Wallet")
        .segments(&[left(330.0, "Transferred")])
        .segments(&[left(330.0, "P500.00")])
        .item("Amount", "₱500.00")
        .item("Fee", "P0.00")
        .item("Total", "₱500.00")
        .item("Reference No.", "IT0111222333")
        .item("Date", "15 Nov 2026 at 11:20 AM")
}

/// A total that is neither the amount nor the amount plus the fee.
pub fn transfer_total_mismatch() -> Layout {
    Layout::new("transfer-total-mismatch")
        .segments(&[left(280.0, "Transfer Successful")])
        .item("Amount", "PHP 500.00")
        .item("Fee", "PHP 15.00")
        .item("Total", "PHP 600.00")
        .item("Reference No.", "998877")
}

/// Confirmation look-alikes that are lists, unclear or receipts (decision 33: never merged).
pub fn not_confirmations() -> Vec<Layout> {
    vec![
        transfer_list_equal_label_above(),
        transfer_list_equal_headlines(),
        transfer_list_equal_amounts(),
        transfer_two_fees(),
        payment_cashback(),
        payment_points(),
        transfer_total_mismatch(),
        receipt_paid_by_transfer(),
        slip_with_amount_and_reference(),
    ]
}

pub fn confirmations() -> Vec<Layout> {
    vec![
        transfer_bank_free_fee(),
        transfer_wallet_zero_fee(),
        transfer_headline_fee(),
        transfer_label_above(),
        transfer_amounting_to(),
        transfer_total_deducted(),
        transfer_fee_in_total(),
        payment_qr(),
        payment_merchant(),
        payment_load(),
        transfer_failed(),
        transfer_received(),
        transfer_form(),
        transfer_fee_included(),
        transfer_total_sent_fee(),
        transfer_review_before_sending(),
        transfer_send_form_with_amount(),
        transfer_credited(),
        transfer_receive_money(),
        payment_named_transfer(),
        transfer_bank_named_fee(),
        transfer_you_sent_notification(),
        currency_wallet_to_bank(),
    ]
}

pub fn all() -> Vec<Layout> {
    vec![
        restaurant(),
        tax_added(),
        vat_added(),
        discounts(),
        slip(),
        quantities(),
        confusions(),
        tilted(),
        no_date(),
        card_list(),
        blurry(),
        vat_no_total(),
        vat_no_total_no_subtotal(),
        vat_rounded(),
        priced_above_total(),
        keyword_names(),
        card_list_refund(),
        card_statement(),
        debit_credit_columns(),
        dash_debits(),
        one_dated_row(),
        two_receipts_stacked(),
        two_receipts_side_by_side(),
        tilted_long(),
        curled(),
        debit_credit_balance(),
        running_balance(),
        running_balance_newest_first(),
        debit_credit_balance_short(),
        same_unit_quantities(),
        cut_off_quantities(),
        statement_due_on_top(),
        statement_total_and_payment(),
        one_balance_step(),
        thanks_with_total(),
        mixed_with_debit_total(),
        mixed_with_negative_total(),
        debits_total_not_sum(),
        two_and_two(),
        numeric_dated_list(),
        numeric_dated_list_unsigned(),
        cut_off_credit_words(),
        unsigned_credit_words_list(),
        noise_words_in_names(),
        daily_totals(),
        daily_totals_positive(),
        due_on_top_undated(),
        debits_salary_total(),
        above_total_plain(),
        keyword_purchases_bazaar(),
        keyword_purchases_mall(),
        keyword_purchases_list(),
        keyword_purchases_shaker(),
        keyword_purchases_bike(),
        keyword_purchases_gifts(),
        undated_rows_after_total(),
        two_items_one_row(),
        detail_with_line_total(),
        statement_summary(),
        statement_balances_only(),
        bills_payment(),
        receipt_credit_words(),
        debit_list_with_total(),
        receipt_negative_lines(),
        mixed_signs(),
        cr_marks(),
        dated_item_name(),
        reprinted_total(),
    ]
    .into_iter()
    .chain(confirmations())
    .chain(not_confirmations())
    .chain(currencies())
    .collect()
}

/// The currency mockup's samples (decisions 53 and 54) and the rules around them.
pub fn currencies() -> Vec<Layout> {
    vec![
        currency_mixed_list(),
        currency_card_two_rows(),
        currency_card_one_row(),
        currency_prices_in(),
        currency_bare_dollar(),
        currency_none(),
        currency_column_header(),
        currency_total_marked(),
        currency_yuan(),
        currency_dollar_on_a_dollar_page(),
        currency_yen_total(),
        currency_statement_column(),
        currency_statement_priced(),
        currency_statement_both(),
        currency_inherited_unsure(),
        currency_yuan_decimals(),
        currency_prices_in_jpy_decimals(),
        currency_leading_words(),
        currency_spaced_dollar(),
        currency_three_decimals(),
        currency_not_declared(),
        currency_stray_signs(),
        currency_yen_quantity(),
    ]
}

/// Mockup "Mixed list": each row carries its own mark.
pub fn currency_mixed_list() -> Layout {
    Layout::new("currency-mixed-list")
        .text("Dec 31, 2026")
        .segments(&[left(LEFT, "Grab ₱"), right(RIGHT, "245.00")])
        .item("Netflix USD", "15.49")
        .item("Spotify", "PHP 149.00")
        .item("Steam", "¥1,200")
        .item("Hotel Paris", "118.00 EUR")
}

/// Mockup "Card: USD → ₱": the peso amount on the line below the dollar amount.
pub fn currency_card_two_rows() -> Layout {
    Layout::new("currency-card-two-rows").text("Dec 27, 2026").item("Netflix USD", "15.49").item("PHP", "899.00")
}

/// One purchase in two currencies on one row.
pub fn currency_card_one_row() -> Layout {
    Layout::new("currency-card-one-row")
        .text("Dec 27, 2026")
        .segments(&[left(LEFT, "Netflix"), right(RIGHT, "USD 15.49 · PHP 899.00")])
}

/// Mockup "USD wallet → bank": amount − fee = the total sent to the bank.
pub fn currency_wallet_to_bank() -> Layout {
    Layout::new("currency-wallet-to-bank")
        .text("Transfer successful")
        .item("Transfer amount", "$640.00 USD")
        .item("Fee", "$6.40 USD")
        .item("Total to bank", "$633.60 USD")
        .item("Transaction ID", "7KX90211AB")
        .item("Date", "Dec 30, 2026")
}

/// Mockup "Prices in SGD".
pub fn currency_prices_in() -> Layout {
    Layout::new("currency-prices-in")
        .text("HAWKER STALL 12")
        .text("Prices in SGD")
        .text("Dec 24, 2026")
        .item("Chicken rice", "5.50")
        .item("Kopi", "1.80")
}

/// Mockup "Only \"$\"".
pub fn currency_bare_dollar() -> Layout {
    Layout::new("currency-bare-dollar").text("Dec 24, 2026").item("Burger", "$12.50").item("Fries", "$4.00")
}

/// Mockup "No currency".
pub fn currency_none() -> Layout {
    Layout::new("currency-none").text("Dec 30, 2026").item("Chicken Adobo", "390.00").item("Iced Tea", "85.00")
}

/// A column header names the page's currency.
pub fn currency_column_header() -> Layout {
    Layout::new("currency-column-header")
        .segments(&[left(LEFT, "Date"), left(240.0, "Description"), right(RIGHT, "Amount (USD)")])
        .item("12/20/2026 Uber", "23.10")
        .item("12/21/2026 Cafe Latte", "5.25")
}

/// Every marked amount on the page uses one currency: the unmarked rows take it.
pub fn currency_total_marked() -> Layout {
    Layout::new("currency-total-marked")
        .text("Dec 24, 2026")
        .item("Laksa", "6.50")
        .item("Teh tarik", "2.20")
        .item("TOTAL", "S$8.70")
}

/// `¥` on a page that prints `元` is the yuan.
pub fn currency_yuan() -> Layout {
    Layout::new("currency-yuan")
        .text("Dec 29, 2026")
        .item("Dumplings", "¥38.00")
        .item("Tea", "¥12.00")
        .item("TOTAL 元", "50.00")
}

/// A bare `$` on a page that names a dollar is that dollar, and sure.
pub fn currency_dollar_on_a_dollar_page() -> Layout {
    Layout::new("currency-dollar-on-a-dollar-page")
        .text("All prices in SGD")
        .text("Dec 24, 2026")
        .item("Burger", "$12.50")
        .item("Fries", "4.00")
}

/// A yen receipt: whole numbers with their mark, and a total in the page's currency.
pub fn currency_yen_total() -> Layout {
    Layout::new("currency-yen-total")
        .text("Dec 29, 2026")
        .item("Ramen", "¥980")
        .item("Gyoza", "¥420")
        .item("TOTAL", "¥1,400")
}

/// A card statement: the foreign amount in the description, the peso amount unmarked in the
/// amount column, and a peso row below (gate G1, H1).
pub fn currency_statement_column() -> Layout {
    Layout::new("currency-statement-column")
        .text("Dec 27, 2026")
        .item("NETFLIX.COM USD 15.49", "899.00")
        .item("JOLLIBEE", "245.00")
}

/// The same with the foreign amount in its own column.
pub fn currency_statement_priced() -> Layout {
    Layout::new("currency-statement-priced")
        .text("Dec 27, 2026")
        .priced("NETFLIX.COM", "USD 15.49", "899.00")
        .item("JOLLIBEE", "245.00")
}

/// The same with both amounts marked.
pub fn currency_statement_both() -> Layout {
    Layout::new("currency-statement-both")
        .text("Dec 27, 2026")
        .segments(&[left(LEFT, "NETFLIX.COM"), right(RIGHT, "USD 15.49 · PHP 899.00")])
        .item("JOLLIBEE", "245.00")
}

/// A row that inherits the one marked currency on a page that also prints an unmarked total.
pub fn currency_inherited_unsure() -> Layout {
    Layout::new("currency-inherited-unsure")
        .text("Dec 24, 2026")
        .item("Laksa", "S$6.50")
        .item("Teh tarik", "2.20")
        .item("TOTAL", "8.70")
}

/// `¥` with cents and no yuan sign is the yuan (gate G1, M1).
pub fn currency_yuan_decimals() -> Layout {
    Layout::new("currency-yuan-decimals")
        .text("Dec 29, 2026")
        .item("Tea", "¥12.50")
        .item("Cake", "¥8.00")
        .item("TOTAL", "¥20.50")
}

/// A page in yen with an amount yen cannot hold.
pub fn currency_prices_in_jpy_decimals() -> Layout {
    Layout::new("currency-prices-in-jpy-decimals").text("Prices in JPY").text("Dec 29, 2026").item("Tea", "800.50")
}

/// Currency words and codes inside item names (gate G1, L1).
pub fn currency_leading_words() -> Layout {
    Layout::new("currency-leading-words")
        .text("Dec 29, 2026")
        .item("1 Pound Cake", "150.00")
        .item("2 Dollar Socks", "99.00")
        .item("TRY 2 FOR", "100.00")
}

/// OCR spacing between a dollar's prefix and its sign (gate G1, L2).
pub fn currency_spaced_dollar() -> Layout {
    Layout::new("currency-spaced-dollar").text("Dec 29, 2026").item("Taxi", "US $12.00").item("Lunch", "S $8.00")
}

/// A currency with three decimals (gate G1, L2).
pub fn currency_three_decimals() -> Layout {
    Layout::new("currency-three-decimals").text("Dec 29, 2026").item("Shawarma", "KWD 1.250").item("Juice", "KWD 0.375")
}

/// Lines that name a code without declaring the page's currency (gate G1, L2).
pub fn currency_not_declared() -> Layout {
    Layout::new("currency-not-declared").text("(RON)").text("DINE IN USD").text("Dec 29, 2026").item("Burger", "150.00")
}

/// Signs left beside a removed mark (gate G1, L2).
pub fn currency_stray_signs() -> Layout {
    Layout::new("currency-stray-signs")
        .text("Dec 29, 2026")
        .segments(&[left(LEFT, "Refund Amazon"), right(RIGHT, "-USD 12.00")])
        .item("Refund", "(USD 12.00)")
}

/// A quantity row in yen: the unit price is in yen too (gate G1, L5).
pub fn currency_yen_quantity() -> Layout {
    Layout::new("currency-yen-quantity").text("Dec 29, 2026").priced("Gyoza", "¥600", "¥1,200")
}
