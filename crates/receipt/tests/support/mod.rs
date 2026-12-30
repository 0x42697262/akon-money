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
    degrees: f64,
    curl: f64,
    score: f64,
}

impl Layout {
    pub fn new(name: &'static str) -> Self {
        Self { name, rows: Vec::new(), degrees: 0.0, curl: 0.0, score: DEFAULT_SCORE }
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

pub fn blurry() -> Layout {
    Layout::new("blurry").text("K#S1 V3R").item("CHK ADB", "39O.0O").item("T0TL", "39O.0O").scored(0.31)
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
    ]
}
