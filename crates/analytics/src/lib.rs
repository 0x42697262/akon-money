#![cfg_attr(
    not(test),
    warn(
        clippy::indexing_slicing,
        clippy::string_slice,
        clippy::panic,
        clippy::unreachable,
        clippy::todo,
        clippy::unimplemented,
    )
)]

pub mod calendar;
pub mod constants;
pub mod drill;
pub mod drill_down;
pub mod extended;
pub mod impulse;
pub mod inflation;
pub mod inflation_steps;
pub mod input;
pub mod merge;
pub mod momentum;
pub mod money;
pub mod month_curves;
pub mod normalize;
pub mod ordered;
pub mod overview;
pub mod report;
pub mod scenarios;
pub mod stats;
pub mod tag_defaults;
pub mod tiers;
