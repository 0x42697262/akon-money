//! The OCR result the parser reads: text lines with a confidence and a quadrilateral, in image
//! pixels, as PaddleOCR (PP-OCRv6 through ONNX Runtime) returns them.

use serde::Deserialize;

/// The most lines one page may have; the rest are dropped (a receipt has a few hundred at most).
pub const MAX_LINES: usize = 2_000;
/// The most characters of one line the parser reads; the rest are dropped.
pub const MAX_LINE_CHARS: usize = 256;

#[derive(Debug, Clone, Copy, PartialEq, Deserialize)]
#[serde(from = "[f64; 2]")]
pub struct Point {
    pub x_px: f64,
    pub y_px: f64,
}

impl From<[f64; 2]> for Point {
    fn from([x_px, y_px]: [f64; 2]) -> Self {
        Self { x_px, y_px }
    }
}

/// One OCR line: its text, its recognition score (0 to 1) and its corners, clockwise from the
/// top left of the text as written.
#[derive(Debug, Clone, PartialEq, Deserialize)]
pub struct OcrLine {
    pub text: String,
    pub score: f64,
    #[serde(rename = "box")]
    pub corners: Vec<Point>,
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
pub struct OcrPage {
    #[serde(default)]
    pub width: u32,
    #[serde(default)]
    pub height: u32,
    pub lines: Vec<OcrLine>,
}

impl OcrPage {
    /// Reads the PaddleOCR JSON shape (`{"width", "height", "lines": [{"text", "score", "box"}]}`);
    /// other keys are ignored.
    pub fn from_json(json: &str) -> Option<Self> {
        serde_json::from_str(json).ok()
    }
}

/// A line the parser can use: four finite corners, the text cut to [`MAX_LINE_CHARS`].
#[derive(Debug, Clone, PartialEq)]
pub(crate) struct CleanLine {
    pub text: String,
    pub score: f64,
    pub corners: [Point; 4],
}

pub(crate) fn clean(page: &OcrPage) -> Vec<CleanLine> {
    page.lines
        .iter()
        .take(MAX_LINES)
        .filter_map(|line| {
            let corners: [Point; 4] = line.corners.as_slice().try_into().ok()?;
            if corners.iter().any(|point| !point.x_px.is_finite() || !point.y_px.is_finite()) {
                return None;
            }
            let score = if line.score.is_finite() { line.score } else { 0.0 };
            Some(CleanLine { text: line.text.chars().take(MAX_LINE_CHARS).collect(), score, corners })
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_the_paddle_ocr_json_shape() {
        let json = r#"{"file":"x.jpg","width":800,"height":600,"seconds":1.2,
            "lines":[{"text":"TOTAL","score":0.99,"box":[[1,2],[30,2],[30,12],[1,12]]}]}"#;
        let page = OcrPage::from_json(json).unwrap();
        assert_eq!((page.width, page.height, page.lines.len()), (800, 600, 1));
        assert_eq!(page.lines[0].corners[2], Point { x_px: 30.0, y_px: 12.0 });
        assert!(OcrPage::from_json("{\"lines\": 3}").is_none());
    }

    #[test]
    fn drops_lines_without_four_finite_corners_and_cuts_long_text() {
        let corner = Point { x_px: 0.0, y_px: 0.0 };
        let page = OcrPage {
            width: 1,
            height: 1,
            lines: vec![
                OcrLine { text: "a".repeat(MAX_LINE_CHARS + 9), score: f64::NAN, corners: vec![corner; 4] },
                OcrLine { text: "three".into(), score: 1.0, corners: vec![corner; 3] },
                OcrLine { text: "nan".into(), score: 1.0, corners: vec![Point { x_px: f64::NAN, y_px: 0.0 }; 4] },
            ],
        };
        let lines = clean(&page);
        assert_eq!(lines.len(), 1);
        assert_eq!(lines[0].text.chars().count(), MAX_LINE_CHARS);
        assert_eq!(lines[0].score, 0.0);
    }
}
