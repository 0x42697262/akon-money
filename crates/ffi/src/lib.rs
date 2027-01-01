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

pub mod error;
pub mod extended;
pub mod impulse;
pub mod momentum;
pub mod receipts;
pub mod records;
pub mod reports;
pub mod scenarios;
pub mod store_object;
pub mod sync;
pub mod usually_next;

uniffi::setup_scaffolding!();
