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
enum Place {
    Left(f64),
    Right(f64),
}

#[derive(Clone)]
pub struct Layout {
    pub name: &'static str,
    rows: Vec<Vec<(Place, String)>>,
    degrees: f64,
    score: f64,
}

impl Layout {
    pub fn new(name: &'static str) -> Self {
        Self { name, rows: Vec::new(), degrees: 0.0, score: DEFAULT_SCORE }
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
        for (index, row) in self.rows.iter().enumerate() {
            let top = TOP + LINE_PITCH * index as f64;
            for (place, text) in row {
                let width = CHAR_WIDTH * text.chars().count() as f64;
                let left = match place {
                    Place::Left(left) => *left,
                    Place::Right(right) => right - width,
                };
                let corners =
                    [(left, top), (left + width, top), (left + width, top + LINE_HEIGHT), (left, top + LINE_HEIGHT)]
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
        .text("4.0 Item(s)")
        .item("TOTAL", "510.33")
}

pub fn confusions() -> Layout {
    Layout::new("ocr-confusions")
        .text("KAPE NI JUAN")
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
    ]
}
