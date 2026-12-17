//! Chess – full standard rules (FIDE), on-device bot, clocks. Pure Rust, no network code here.
pub mod bot;
pub mod game;
pub mod pos;
#[cfg(test)]
mod tests;
