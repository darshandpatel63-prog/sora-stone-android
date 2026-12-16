//! 4×4 board helpers. Cells are stored row-major; `0` = empty, otherwise a power of two.

pub const SIZE: usize = 4;
pub const CELLS: usize = SIZE * SIZE;
pub type Cells = [u32; CELLS];

pub fn empty_cells(b: &Cells) -> Vec<usize> {
    (0..CELLS).filter(|&i| b[i] == 0).collect()
}

pub fn max_tile(b: &Cells) -> u32 {
    b.iter().copied().max().unwrap_or(0)
}

/// True when at least one swipe would change the board (empty cell or equal neighbours).
pub fn can_move(b: &Cells) -> bool {
    if b.contains(&0) {
        return true;
    }
    for r in 0..SIZE {
        for c in 0..SIZE {
            let v = b[r * SIZE + c];
            if c + 1 < SIZE && b[r * SIZE + c + 1] == v {
                return true;
            }
            if r + 1 < SIZE && b[(r + 1) * SIZE + c] == v {
                return true;
            }
        }
    }
    false
}

/// Game over = board full AND no legal merge.
pub fn is_game_over(b: &Cells) -> bool {
    !can_move(b)
}

pub fn is_valid_cell(v: u32) -> bool {
    v == 0 || (v >= 2 && v.is_power_of_two())
}
