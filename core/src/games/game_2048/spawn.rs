//! Seedable tile spawning: uniform empty cell, 90% a 2 / 10% a 4.

use super::board::{empty_cells, Cells};
use crate::rng::Rng;

/// Spawns exactly one tile into a random empty cell. Returns `(cell, value)`, or `None` if full.
pub fn spawn(board: &mut Cells, rng: &mut Rng) -> Option<(usize, u32)> {
    let empties = empty_cells(board);
    if empties.is_empty() {
        return None;
    }
    let cell = empties[rng.below(empties.len())];
    let value = if rng.next() < 0.9 { 2 } else { 4 };
    board[cell] = value;
    Some((cell, value))
}
