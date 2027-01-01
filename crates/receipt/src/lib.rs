//! Receipt import (ADR 0032): turns the OCR lines of a photo or screenshot of expenses into rows
//! to review, one expense per row, with money in integer minor units. Pure rules: no I/O, no
//! clock (the caller passes today's date), no English (problems are codes).
//!
//! - [`input`]: the OCR page (PaddleOCR's lines with boxes).
//! - [`parse`]: the parser and its reconciliation (the M0 prototype's rules, ported).
//! - `confirm`: single-transaction confirmations (bank and e-wallet transfer screenshots).
//! - `payee`: the payee or biller a confirmation names (decision 39).
//! - [`note`]: the row note ("Item · 2 × ₱195") and the "note for every row" prefix.
//! - [`text`]: the item-text normalization the store's history matching uses.
//! - [`money`]: amounts straight to minor units.
//! - [`review`]: the review's live sums and reconciliation.

#![cfg_attr(
    not(test),
    warn(
        clippy::indexing_slicing,
        clippy::string_slice,
        clippy::panic,
        clippy::unreachable,
        clippy::todo,
        clippy::unimplemented,
        clippy::arithmetic_side_effects,
    )
)]

mod confirm;
pub mod currency;
mod dates;
pub mod input;
mod keywords;
pub mod money;
pub mod note;
pub mod parse;
mod pattern;
mod payee;
pub mod review;
mod rows;
mod rules;
mod settle;
pub mod text;

pub use input::{OcrLine, OcrPage, Point};
pub use parse::{parse, Options, Parse};
