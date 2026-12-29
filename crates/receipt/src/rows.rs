//! OCR lines to visual rows (research-ocr.md §5.1): a global deskew by the median text angle,
//! then each row follows the local slope of the wide segments around it (curled or tilted paper).

use crate::input::{CleanLine, Point};

/// A box is "wide" (its angle and slope count) when it is this many times wider than high.
const WIDE_RATIO: f64 = 3.0;
/// The local slope is the median over wide segments within this many median heights.
const SLOPE_WINDOW_HEIGHTS: f64 = 4.0;
/// A segment joins a row when its center is within this share of the smaller height.
const ROW_JOIN_SHARE: f64 = 0.5;
/// Two segments of one row may overlap horizontally by at most this share of the narrower one.
const MAX_OVERLAP_SHARE: f64 = 0.3;
const MIN_HEIGHT: f64 = 1.0;
const CORNERS: f64 = 4.0;
const HALF: f64 = 2.0;

#[derive(Debug, Clone, PartialEq)]
pub(crate) struct Seg {
    pub text: String,
    pub x0: f64,
    pub x1: f64,
    pub cx: f64,
    pub cy: f64,
    pub height: f64,
    pub score: f64,
    slope: Option<f64>,
    local_slope: f64,
}

#[derive(Debug, Clone, PartialEq)]
pub(crate) struct Row {
    pub segs: Vec<Seg>,
    pub center_y: f64,
}

impl Row {
    /// The row's segment texts joined by one space.
    pub fn text(&self) -> String {
        self.segs.iter().map(|seg| seg.text.as_str()).collect::<Vec<_>>().join(" ")
    }
}

pub(crate) fn median(values: &mut [f64]) -> Option<f64> {
    values.sort_by(f64::total_cmp);
    let len = values.len();
    let mid = len / 2;
    if len == 0 {
        return None;
    }
    if len.is_multiple_of(2) {
        let low = values.get(mid.checked_sub(1)?)?;
        let high = values.get(mid)?;
        Some((low + high) / HALF)
    } else {
        values.get(mid).copied()
    }
}

/// The median angle (radians) of the top edges of wide boxes.
fn skew_angle(lines: &[CleanLine]) -> f64 {
    let mut angles: Vec<f64> = lines
        .iter()
        .filter_map(|line| {
            let [top_left, top_right, _, bottom_left] = line.corners;
            let measured = (bottom_left.y_px - top_left.y_px).abs();
            let height = if measured == 0.0 { MIN_HEIGHT } else { measured };
            let dx = top_right.x_px - top_left.x_px;
            (dx.abs() > WIDE_RATIO * height).then(|| (top_right.y_px - top_left.y_px).atan2(dx))
        })
        .collect();
    median(&mut angles).unwrap_or(0.0)
}

fn rotate(point: Point, cos: f64, sin: f64) -> Point {
    Point { x_px: point.x_px * cos + point.y_px * sin, y_px: -point.x_px * sin + point.y_px * cos }
}

fn segment(line: &CleanLine, cos: f64, sin: f64) -> Seg {
    let [p0, p1, p2, p3] = line.corners.map(|point| rotate(point, cos, sin));
    let xs = [p0.x_px, p1.x_px, p2.x_px, p3.x_px];
    let x0 = xs.iter().copied().fold(f64::INFINITY, f64::min);
    let x1 = xs.iter().copied().fold(f64::NEG_INFINITY, f64::max);
    let cx = xs.iter().sum::<f64>() / CORNERS;
    let cy = (p0.y_px + p1.y_px + p2.y_px + p3.y_px) / CORNERS;
    let height = ((p3.y_px - p0.y_px) + (p2.y_px - p1.y_px)) / HALF;
    let width = ((p1.x_px - p0.x_px) + (p2.x_px - p3.x_px)) / HALF;
    let slope = (width > WIDE_RATIO * height.max(MIN_HEIGHT))
        .then(|| (((p1.y_px - p0.y_px) + (p2.y_px - p3.y_px)) / HALF) / width);
    Seg {
        text: line.text.clone(),
        x0,
        x1,
        cx,
        cy,
        height: height.max(MIN_HEIGHT),
        score: line.score,
        slope,
        local_slope: 0.0,
    }
}

fn overlaps(left: &Seg, right: &Seg) -> bool {
    left.x1.min(right.x1) - left.x0.max(right.x0) > MAX_OVERLAP_SHARE * (left.x1 - left.x0).min(right.x1 - right.x0)
}

/// Groups the lines into rows, top to bottom; each row's segments run left to right.
pub(crate) fn group(lines: &[CleanLine]) -> Vec<Row> {
    let angle = skew_angle(lines);
    let (sin, cos) = angle.sin_cos();
    let mut segs: Vec<Seg> = lines.iter().map(|line| segment(line, cos, sin)).collect();
    let Some(median_height) = median(&mut segs.iter().map(|seg| seg.height).collect::<Vec<_>>()) else {
        return Vec::new();
    };
    let wide: Vec<(f64, f64)> = segs.iter().filter_map(|seg| seg.slope.map(|slope| (seg.cy, slope))).collect();
    for seg in &mut segs {
        let mut near: Vec<f64> = wide
            .iter()
            .filter(|(cy, _)| (cy - seg.cy).abs() < SLOPE_WINDOW_HEIGHTS * median_height)
            .map(|(_, slope)| *slope)
            .collect();
        seg.local_slope = median(&mut near).unwrap_or(seg.slope.unwrap_or(0.0));
    }
    segs.sort_by(|left, right| left.x0.total_cmp(&right.x0).then(left.cy.total_cmp(&right.cy)));
    let mut rows: Vec<Vec<Seg>> = Vec::new();
    for seg in segs {
        let mut best: Option<(usize, f64)> = None;
        for (index, row) in rows.iter().enumerate() {
            let Some(reference) = row.first() else { continue };
            let slope = (reference.local_slope + seg.local_slope) / HALF;
            let predicted = reference.cy + slope * (seg.cx - reference.cx);
            let distance = (seg.cy - predicted).abs().min((seg.cy - reference.cy).abs());
            let close = distance < ROW_JOIN_SHARE * seg.height.min(reference.height);
            if close
                && !row.iter().any(|other| overlaps(&seg, other))
                && best.is_none_or(|(_, nearest)| distance < nearest)
            {
                best = Some((index, distance));
            }
        }
        match best.and_then(|(index, _)| rows.get_mut(index)) {
            Some(row) => row.push(seg),
            None => rows.push(vec![seg]),
        }
    }
    let mut out: Vec<Row> = rows
        .into_iter()
        .map(|mut segs| {
            segs.sort_by(|left, right| left.x0.total_cmp(&right.x0));
            let count = segs.len().max(1) as f64;
            let center = segs.iter().map(|seg| seg.cy).sum::<f64>() / count;
            Row { segs, center_y: center }
        })
        .collect();
    out.sort_by(|left, right| left.center_y.total_cmp(&right.center_y));
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn line(text: &str, left: f64, top: f64, width: f64) -> CleanLine {
        let height = 30.0;
        let corners = [
            Point { x_px: left, y_px: top },
            Point { x_px: left + width, y_px: top },
            Point { x_px: left + width, y_px: top + height },
            Point { x_px: left, y_px: top + height },
        ];
        CleanLine { text: text.into(), score: 0.99, corners }
    }

    fn turned(mut line: CleanLine, degrees: f64) -> CleanLine {
        let (sin, cos) = degrees.to_radians().sin_cos();
        line.corners = line.corners.map(|point| Point {
            x_px: point.x_px * cos - point.y_px * sin,
            y_px: point.x_px * sin + point.y_px * cos,
        });
        line
    }

    fn texts(rows: &[Row]) -> Vec<String> {
        rows.iter().map(Row::text).collect()
    }

    #[test]
    fn puts_side_by_side_segments_in_one_row_left_to_right() {
        let lines = [
            line("190.00", 600.0, 100.0, 120.0),
            line("ICED TEA", 40.0, 102.0, 160.0),
            line("TOTAL", 40.0, 150.0, 100.0),
            line("190.00", 600.0, 148.0, 120.0),
        ];
        assert_eq!(texts(&group(&lines)), ["ICED TEA 190.00", "TOTAL 190.00"]);
    }

    #[test]
    fn a_tilted_photo_still_pairs_names_with_their_amounts() {
        let lines: Vec<CleanLine> = [
            line("BREAD", 40.0, 100.0, 200.0),
            line("55.00", 600.0, 100.0, 120.0),
            line("MILK", 40.0, 145.0, 200.0),
            line("98.50", 600.0, 145.0, 120.0),
        ]
        .into_iter()
        .map(|line| turned(line, 6.0))
        .collect();
        assert_eq!(texts(&group(&lines)), ["BREAD 55.00", "MILK 98.50"]);
    }

    #[test]
    fn the_median_of_an_even_count_is_the_mean_of_the_middle_two() {
        assert_eq!(median(&mut [4.0, 1.0, 3.0, 2.0]), Some(2.5));
        assert_eq!(median(&mut []), None);
    }
}
