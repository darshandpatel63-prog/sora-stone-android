//! Board geometry, path validation, gravity. Pure functions, no randomness.

pub const COLS: usize = 5;
pub const ROWS: usize = 8;
pub const CELLS: usize = COLS * ROWS;
pub type Board = [u64; CELLS];

/// Minimum tiles in one merge (kept configurable here).
pub const MIN_GROUP: usize = 2;

#[derive(Debug, PartialEq, Eq, Clone, Copy)]
pub enum PathError {
    TooShort,
    OutOfBounds,
    Empty,
    Repeat,
    NotAdjacent,
    ValueMismatch,
}

/// 8-direction adjacency.
pub fn adjacent(a: usize, b: usize) -> bool {
    if a == b || a >= CELLS || b >= CELLS {
        return false;
    }
    let (ar, ac) = ((a / COLS) as i32, (a % COLS) as i32);
    let (br, bc) = ((b / COLS) as i32, (b % COLS) as i32);
    (ar - br).abs() <= 1 && (ac - bc).abs() <= 1
}

pub fn neighbors(i: usize) -> Vec<usize> {
    (0..CELLS).filter(|&j| adjacent(i, j)).collect()
}

/// Validates a traced path; returns the sum of its tiles.
pub fn validate_path(b: &Board, path: &[usize]) -> Result<u64, PathError> {
    if path.len() < MIN_GROUP {
        return Err(PathError::TooShort);
    }
    let mut seen = [false; CELLS];
    let mut sum = 0u64;
    let first = *path.first().unwrap_or(&0);
    if first >= CELLS {
        return Err(PathError::OutOfBounds);
    }
    let value = b[first];
    for (k, &c) in path.iter().enumerate() {
        if c >= CELLS {
            return Err(PathError::OutOfBounds);
        }
        if b[c] == 0 {
            return Err(PathError::Empty);
        }
        if seen[c] {
            return Err(PathError::Repeat);
        }
        seen[c] = true;
        if k > 0 && !adjacent(path[k - 1], c) {
            return Err(PathError::NotAdjacent);
        }
        if b[c] != value {
            return Err(PathError::ValueMismatch);
        }
        sum = sum.saturating_add(b[c]);
    }
    Ok(sum)
}

pub fn has_valid_group(b: &Board) -> bool {
    (0..CELLS).any(|i| b[i] != 0 && (i + 1..CELLS).any(|j| b[j] == b[i] && adjacent(i, j)))
}

/// Number of tiles that have at least one equal neighbour.
pub fn playable_tiles(b: &Board) -> usize {
    (0..CELLS)
        .filter(|&i| b[i] != 0 && (0..CELLS).any(|j| adjacent(i, j) && b[j] == b[i]))
        .count()
}

/// Hint: a valid path through the connected equal-value region with the biggest merge result.
/// Pure – never touches state or RNG.
pub fn hint_path(b: &Board) -> Option<Vec<usize>> {
    let mut seen = [false; CELLS];
    let mut best: Option<(u128, Vec<usize>)> = None;
    for s in 0..CELLS {
        if b[s] == 0 || seen[s] {
            continue;
        }
        // flood fill the component
        let mut comp = vec![s];
        seen[s] = true;
        let mut k = 0;
        while k < comp.len() {
            let c = comp[k];
            k += 1;
            for n in neighbors(c) {
                if !seen[n] && b[n] == b[s] {
                    seen[n] = true;
                    comp.push(n);
                }
            }
        }
        if comp.len() < MIN_GROUP {
            continue;
        }
        let path = longest_walk(b, &comp);
        let score = b[s] as u128 * path.len() as u128;
        if best.as_ref().map_or(true, |(sc, _)| score > *sc) {
            best = Some((score, path));
        }
    }
    best.map(|(_, p)| p)
}

/// Bounded DFS for a long simple path inside a component.
fn longest_walk(b: &Board, comp: &[usize]) -> Vec<usize> {
    let mut best: Vec<usize> = vec![comp[0], comp[1.min(comp.len() - 1)]];
    let mut budget = 4000u32;
    for &start in comp.iter().take(8) {
        let mut path = vec![start];
        let mut used = [false; CELLS];
        used[start] = true;
        dfs(b, &mut path, &mut used, &mut best, &mut budget);
    }
    best
}

fn dfs(
    b: &Board,
    path: &mut Vec<usize>,
    used: &mut [bool; CELLS],
    best: &mut Vec<usize>,
    budget: &mut u32,
) {
    if *budget == 0 {
        return;
    }
    *budget -= 1;
    if path.len() > best.len() {
        *best = path.clone();
    }
    let last = *path.last().unwrap_or(&0);
    for n in neighbors(last) {
        if !used[n] && b[n] == b[last] {
            used[n] = true;
            path.push(n);
            dfs(b, path, used, best, budget);
            path.pop();
            used[n] = false;
        }
    }
}

/// Gravity: tiles of each column fall to the bottom keeping their order.
/// Returns `(from, to, value)` for every tile that moved.
pub fn gravity(b: &mut Board) -> Vec<(usize, usize, u64)> {
    let mut falls = Vec::new();
    for c in 0..COLS {
        let mut write = ROWS as i32 - 1;
        for r in (0..ROWS).rev() {
            let i = r * COLS + c;
            if b[i] != 0 {
                let to = write as usize * COLS + c;
                if to != i {
                    b[to] = b[i];
                    b[i] = 0;
                    falls.push((i, to, b[to]));
                }
                write -= 1;
            }
        }
    }
    falls
}
