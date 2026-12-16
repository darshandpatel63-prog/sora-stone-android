//! Swipe + merge rules. A tile created by a merge cannot merge again in the same swipe.

use super::board::{Cells, CELLS, SIZE};

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Dir {
    Left,
    Right,
    Up,
    Down,
}

impl Dir {
    pub fn from_i64(v: i64) -> Option<Dir> {
        match v {
            0 => Some(Dir::Left),
            1 => Some(Dir::Right),
            2 => Some(Dir::Up),
            3 => Some(Dir::Down),
            _ => None,
        }
    }
    pub fn as_i64(self) -> i64 {
        match self {
            Dir::Left => 0,
            Dir::Right => 1,
            Dir::Up => 2,
            Dir::Down => 3,
        }
    }
    pub const ALL: [Dir; 4] = [Dir::Left, Dir::Right, Dir::Up, Dir::Down];
}

/// One tile travelling during a swipe (for animation): `value` is its value BEFORE merging.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct TileMove {
    pub from: usize,
    pub to: usize,
    pub value: u32,
}

#[derive(Clone, Debug)]
pub struct MoveOutcome {
    pub board: Cells,
    pub gained: u64,
    pub moves: Vec<TileMove>,
    /// (cell, new value) of every merge created by this swipe.
    pub merged: Vec<(usize, u32)>,
    pub changed: bool,
}

fn line_indices(dir: Dir, k: usize) -> [usize; SIZE] {
    let mut idx = [0usize; SIZE];
    for (i, slot) in idx.iter_mut().enumerate() {
        *slot = match dir {
            Dir::Left => k * SIZE + i,
            Dir::Right => k * SIZE + (SIZE - 1 - i),
            Dir::Up => i * SIZE + k,
            Dir::Down => (SIZE - 1 - i) * SIZE + k,
        };
    }
    idx
}

/// Pure function: computes the result of swiping, without spawning a tile.
pub fn slide(board: &Cells, dir: Dir) -> MoveOutcome {
    let mut out = [0u32; CELLS];
    let mut gained = 0u64;
    let mut moves = Vec::new();
    let mut merged = Vec::new();

    for k in 0..SIZE {
        let idx = line_indices(dir, k); // idx[0] = cell nearest to the swipe direction
                                        // (sources, value, merged_already)
        let mut groups: Vec<(Vec<usize>, u32, bool)> = Vec::with_capacity(SIZE);
        for &cell in idx.iter() {
            let v = board[cell];
            if v == 0 {
                continue;
            }
            match groups.last_mut() {
                Some(last) if last.1 == v && !last.2 => {
                    last.0.push(cell);
                    last.1 = v * 2;
                    last.2 = true;
                }
                _ => groups.push((vec![cell], v, false)),
            }
        }
        for (slot, (srcs, value, was_merged)) in groups.iter().enumerate() {
            let dst = idx[slot];
            out[dst] = *value;
            if *was_merged {
                gained += *value as u64;
                merged.push((dst, *value));
            }
            for &src in srcs {
                moves.push(TileMove {
                    from: src,
                    to: dst,
                    value: board[src],
                });
            }
        }
    }
    let changed = out != *board;
    MoveOutcome {
        board: out,
        gained,
        moves,
        merged,
        changed,
    }
}
