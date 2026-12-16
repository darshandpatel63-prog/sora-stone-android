//! Pure game rules: board, placement, clears, scoring, skills, hints, tray generation.
//! Faithful port of `src/game/engine.ts`.

use crate::pieces::{pick_weighted, shapes, small_relief_indices, Shape};
use crate::rng::{date_seed, Rng};
use serde::{Deserialize, Serialize};

pub const BOARD_SIZE: usize = 9;
pub const SUBGRID: usize = 3;
pub const DAILY_BLOSSOM_TARGET: u32 = 12;

#[derive(Clone, Copy, Default, PartialEq, Eq, Debug, Serialize, Deserialize)]
pub struct Cell {
    pub filled: bool,
    pub color: u8,
    pub blossom: bool,
}

pub type Board = [[Cell; BOARD_SIZE]; BOARD_SIZE];

pub fn empty_board() -> Board {
    [[Cell::default(); BOARD_SIZE]; BOARD_SIZE]
}

pub fn is_board_empty(b: &Board) -> bool {
    b.iter().all(|row| row.iter().all(|c| !c.filled))
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct TrayPiece {
    pub shape: usize,
    pub color: u8,
    pub used: bool,
}

#[derive(Clone, Debug, Default)]
pub struct ClearResult {
    pub rows: Vec<usize>,
    pub cols: Vec<usize>,
    pub boxes: Vec<(usize, usize)>,
    pub cells: Vec<(usize, usize)>,
    pub blossoms: u32,
    pub groups: u32,
    pub perfect: bool,
}

pub fn daily_board(date_key: &str) -> (Board, u32) {
    let mut rng = Rng::new(date_seed(date_key) ^ 0x51a7_c0de);
    let mut board = empty_board();
    let mut positions: Vec<(usize, usize)> = Vec::with_capacity(81);
    for r in 0..BOARD_SIZE {
        for c in 0..BOARD_SIZE {
            positions.push((r, c));
        }
    }
    for i in (1..positions.len()).rev() {
        let j = rng.below(i + 1);
        positions.swap(i, j);
    }
    let mut blossoms = 0u32;
    let mut stones = 0u32;
    for (r, c) in positions {
        if stones >= 16 {
            break;
        }
        let row_count = board[r].iter().filter(|x| x.filled).count();
        let col_count = (0..BOARD_SIZE).filter(|&rr| board[rr][c].filled).count();
        if row_count >= 4 || col_count >= 4 {
            continue;
        }
        let is_blossom = blossoms < DAILY_BLOSSOM_TARGET;
        board[r][c] = Cell {
            filled: true,
            color: rng.below(5) as u8,
            blossom: is_blossom,
        };
        if is_blossom {
            blossoms += 1;
        }
        stones += 1;
    }
    (board, blossoms)
}

pub fn can_place(board: &Board, shape: &Shape, row: i32, col: i32) -> bool {
    for &(dr, dc) in &shape.cells {
        let r = row + dr;
        let c = col + dc;
        if r < 0 || r >= BOARD_SIZE as i32 || c < 0 || c >= BOARD_SIZE as i32 {
            return false;
        }
        if board[r as usize][c as usize].filled {
            return false;
        }
    }
    true
}

pub fn find_clears(board: &Board) -> ClearResult {
    let mut res = ClearResult::default();
    for r in 0..BOARD_SIZE {
        if (0..BOARD_SIZE).all(|c| board[r][c].filled) {
            res.rows.push(r);
        }
    }
    for c in 0..BOARD_SIZE {
        if (0..BOARD_SIZE).all(|r| board[r][c].filled) {
            res.cols.push(c);
        }
    }
    for br in 0..SUBGRID {
        for bc in 0..SUBGRID {
            let mut full = true;
            'outer: for dr in 0..SUBGRID {
                for dc in 0..SUBGRID {
                    if !board[br * SUBGRID + dr][bc * SUBGRID + dc].filled {
                        full = false;
                        break 'outer;
                    }
                }
            }
            if full {
                res.boxes.push((br, bc));
            }
        }
    }
    let mut seen = [[false; BOARD_SIZE]; BOARD_SIZE];
    let mut add = |cells: &mut Vec<(usize, usize)>, r: usize, c: usize| {
        if !seen[r][c] {
            seen[r][c] = true;
            cells.push((r, c));
        }
    };
    for &r in &res.rows {
        for c in 0..BOARD_SIZE {
            add(&mut res.cells, r, c);
        }
    }
    for &c in &res.cols {
        for r in 0..BOARD_SIZE {
            add(&mut res.cells, r, c);
        }
    }
    for &(br, bc) in &res.boxes {
        for dr in 0..SUBGRID {
            for dc in 0..SUBGRID {
                add(&mut res.cells, br * SUBGRID + dr, bc * SUBGRID + dc);
            }
        }
    }
    res.blossoms = res
        .cells
        .iter()
        .filter(|&&(r, c)| board[r][c].blossom)
        .count() as u32;
    res.groups = (res.rows.len() + res.cols.len() + res.boxes.len()) as u32;
    res
}

fn put(board: &mut Board, shape: &Shape, row: i32, col: i32, color: u8) {
    for &(dr, dc) in &shape.cells {
        board[(row + dr) as usize][(col + dc) as usize] = Cell {
            filled: true,
            color,
            blossom: false,
        };
    }
}

pub fn preview_clears(
    board: &Board,
    shape: &Shape,
    color: u8,
    row: i32,
    col: i32,
) -> Option<ClearResult> {
    if !can_place(board, shape, row, col) {
        return None;
    }
    let mut tmp = *board;
    put(&mut tmp, shape, row, col, color);
    Some(find_clears(&tmp))
}

pub struct PlaceOutcome {
    pub board: Board,
    pub clear: ClearResult,
    pub points: i64,
    pub coins: i64,
    pub diamonds: i64,
    pub next_streak: u32,
}

/// Returns `None` for an illegal placement.
pub fn place_piece(
    board: &Board,
    shape: &Shape,
    color: u8,
    row: i32,
    col: i32,
    streak: u32,
) -> Option<PlaceOutcome> {
    if !can_place(board, shape, row, col) {
        return None;
    }
    let mut next = *board;
    put(&mut next, shape, row, col, color);
    let mut clear = find_clears(&next);
    for &(r, c) in &clear.cells {
        next[r][c] = Cell::default();
    }
    let perfect = clear.groups > 0 && is_board_empty(&next);
    clear.perfect = perfect;

    let placement_points = shape.cells.len() as i64 * 2;
    let next_streak = if clear.groups > 0 { streak + 1 } else { 0 };
    let mut clear_points = 0i64;
    if clear.groups > 0 {
        let mult = if clear.groups == 1 {
            1.0
        } else if clear.groups == 2 {
            2.5
        } else {
            clear.groups as f64 * 1.6
        };
        let streak_bonus = next_streak.min(8) as f64 * 12.0;
        let perfect_bonus = if perfect { 300.0 } else { 0.0 };
        clear_points =
            (clear.cells.len() as f64 * 10.0 * mult + streak_bonus + perfect_bonus).round() as i64;
    }
    let points = placement_points + clear_points;
    // Deliberately tiny base rewards; the session applies per-run diminishing returns.
    let coins = clear.groups as i64 + clear.blossoms as i64 * 2 + if perfect { 5 } else { 0 };
    let diamonds = if perfect { 1 } else { 0 };
    Some(PlaceOutcome {
        board: next,
        clear,
        points,
        coins,
        diamonds,
        next_streak,
    })
}

pub fn shape_fits_anywhere(board: &Board, shape: &Shape) -> bool {
    for r in 0..=(BOARD_SIZE as i32 - shape.rows) {
        for c in 0..=(BOARD_SIZE as i32 - shape.cols) {
            if can_place(board, shape, r, c) {
                return true;
            }
        }
    }
    false
}

pub fn has_any_valid_move(board: &Board, tray: &[TrayPiece]) -> bool {
    let all = shapes();
    tray.iter()
        .any(|p| !p.used && shape_fits_anywhere(board, &all[p.shape]))
}

fn make_tray_piece(shape: usize, rng: &mut Rng) -> TrayPiece {
    TrayPiece {
        shape,
        color: rng.below(5) as u8,
        used: false,
    }
}

pub fn generate_fair_tray(board: &Board, rng: &mut Rng) -> Vec<TrayPiece> {
    let all = shapes();
    let pool: Vec<usize> = (0..all.len()).collect();
    let mut used_ids: Vec<usize> = Vec::new();
    let mut pieces: Vec<TrayPiece> = Vec::with_capacity(3);
    for _ in 0..3 {
        let mut chosen: Option<usize> = None;
        for _ in 0..8 {
            let cand = pick_weighted(&pool, rng);
            if !used_ids.contains(&cand) {
                used_ids.push(cand);
                chosen = Some(cand);
                break;
            }
        }
        let shape = chosen.unwrap_or_else(|| pick_weighted(&pool, rng));
        pieces.push(make_tray_piece(shape, rng));
    }
    if !has_any_valid_move(board, &pieces) {
        let fitting: Vec<usize> = small_relief_indices()
            .into_iter()
            .filter(|&i| shape_fits_anywhere(board, &all[i]))
            .collect();
        if !fitting.is_empty() {
            let relief = fitting[rng.below(fitting.len())];
            pieces[0] = make_tray_piece(relief, rng);
        }
    }
    pieces
}

#[derive(Clone, Debug)]
pub struct Hint {
    pub piece: usize,
    pub row: i32,
    pub col: i32,
    pub score: i64,
    pub clears: u32,
}

pub fn best_hint(board: &Board, tray: &[TrayPiece]) -> Option<Hint> {
    let all = shapes();
    let mut best: Option<Hint> = None;
    for (pi, piece) in tray.iter().enumerate() {
        if piece.used {
            continue;
        }
        let shape = &all[piece.shape];
        for r in 0..=(BOARD_SIZE as i32 - shape.rows) {
            for c in 0..=(BOARD_SIZE as i32 - shape.cols) {
                if !can_place(board, shape, r, c) {
                    continue;
                }
                let clear = preview_clears(board, shape, piece.color, r, c).unwrap();
                let mut adjacency = 0i64;
                for &(dr, dc) in &shape.cells {
                    let cr = r + dr;
                    let cc = c + dc;
                    for (nr, nc) in [(cr - 1, cc), (cr + 1, cc), (cr, cc - 1), (cr, cc + 1)] {
                        if nr < 0
                            || nr >= BOARD_SIZE as i32
                            || nc < 0
                            || nc >= BOARD_SIZE as i32
                            || board[nr as usize][nc as usize].filled
                        {
                            adjacency += 1;
                        }
                    }
                }
                let score = clear.groups as i64 * 220
                    + clear.blossoms as i64 * 90
                    + adjacency * 4
                    + shape.cells.len() as i64 * 3;
                if best.as_ref().map_or(true, |b| score > b.score) {
                    best = Some(Hint {
                        piece: pi,
                        row: r,
                        col: c,
                        score,
                        clears: clear.groups,
                    });
                }
            }
        }
    }
    best
}

// ---------------------------------------------------------------- skills

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Tool {
    Place,
    Bomb,
    LightningRow,
    LightningCol,
    Prism,
    Hammer,
}

impl Tool {
    pub fn as_str(&self) -> &'static str {
        match self {
            Tool::Place => "place",
            Tool::Bomb => "bomb",
            Tool::LightningRow => "lightning_row",
            Tool::LightningCol => "lightning_col",
            Tool::Prism => "prism",
            Tool::Hammer => "hammer",
        }
    }
}

pub fn skill_cells(tool: Tool, row: i32, col: i32) -> Vec<(usize, usize)> {
    let n = BOARD_SIZE as i32;
    let mut out = Vec::new();
    let mut push = |r: i32, c: i32| {
        if r >= 0 && r < n && c >= 0 && c < n {
            out.push((r as usize, c as usize));
        }
    };
    match tool {
        Tool::Bomb => {
            for dr in -1..=1 {
                for dc in -1..=1 {
                    push(row + dr, col + dc);
                }
            }
        }
        Tool::LightningRow => {
            if row >= 0 && row < n {
                for c in 0..n {
                    push(row, c);
                }
            }
        }
        Tool::LightningCol => {
            if col >= 0 && col < n {
                for r in 0..n {
                    push(r, col);
                }
            }
        }
        Tool::Prism => {
            for (dr, dc) in [
                (0, 0),
                (-1, 0),
                (1, 0),
                (0, -1),
                (0, 1),
                (-2, 0),
                (2, 0),
                (0, -2),
                (0, 2),
            ] {
                push(row + dr, col + dc);
            }
        }
        Tool::Hammer => push(row, col),
        Tool::Place => {}
    }
    out
}

pub struct SkillResult {
    pub board: Board,
    pub cleared: Vec<(usize, usize)>,
    pub blossoms: u32,
    pub points: i64,
    pub coins: i64,
}

pub fn apply_skill(board: &Board, tool: Tool, row: i32, col: i32) -> SkillResult {
    let ppc = match tool {
        Tool::Bomb => 14,
        Tool::LightningRow | Tool::LightningCol => 15,
        Tool::Prism => 16,
        Tool::Hammer => 12,
        Tool::Place => 0,
    };
    let mut next = *board;
    let mut cleared = Vec::new();
    let mut blossoms = 0u32;
    for (r, c) in skill_cells(tool, row, col) {
        if next[r][c].filled {
            if next[r][c].blossom {
                blossoms += 1;
            }
            next[r][c] = Cell::default();
            cleared.push((r, c));
        }
    }
    let n = cleared.len() as i64;
    SkillResult {
        board: next,
        cleared,
        blossoms,
        points: n * ppc,
        coins: blossoms as i64 * 2,
    }
}

/// "Second Breath": blast the centre 3×3 and deal a fresh tray.
pub fn second_breath(board: &Board, rng: &mut Rng) -> (Board, Vec<TrayPiece>, Vec<(usize, usize)>) {
    let res = apply_skill(board, Tool::Bomb, 4, 4);
    let tray = generate_fair_tray(&res.board, rng);
    (res.board, tray, res.cleared)
}

pub fn count_blossoms(board: &Board) -> u32 {
    board
        .iter()
        .flatten()
        .filter(|c| c.filled && c.blossom)
        .count() as u32
}

/// Context-sensitive callout text (headline, subline, priority).
pub fn callout(
    clear: &ClearResult,
    streak: u32,
    style: &str,
) -> Option<(String, Option<String>, u8)> {
    if clear.groups == 0 {
        return None;
    }
    let calm = style == "calm";
    if clear.perfect {
        return Some(("PERFECT CLEAR!".into(), Some("+300 BONUS".into()), 3));
    }
    if clear.groups >= 4 {
        let sub = if streak > 1 {
            format!("COMBO ×{}", streak)
        } else {
            format!("{}× CLEAR", clear.groups)
        };
        return Some((
            if calm { "RADIANT HARMONY!" } else { "AMAZING!" }.into(),
            Some(sub),
            3,
        ));
    }
    if clear.groups == 3 {
        let sub = if streak > 1 {
            Some(format!("COMBO ×{}", streak))
        } else {
            None
        };
        return Some((
            if calm { "TRIPLE FLOW!" } else { "GREAT COMBO!" }.into(),
            sub,
            3,
        ));
    }
    if clear.groups == 2 {
        let sub = if streak > 1 {
            Some(format!("COMBO ×{}", streak))
        } else {
            None
        };
        return Some(("DOUBLE!".into(), sub, 2));
    }
    if streak >= 4 {
        return Some((format!("COMBO ×{}", streak), Some("UNSTOPPABLE!".into()), 2));
    }
    if streak >= 2 {
        return Some((
            format!("COMBO ×{}", streak),
            Some(if calm { "CALM FLOW" } else { "WELL PLAYED!" }.into()),
            2,
        ));
    }
    if clear.blossoms > 0 {
        return Some(("BLOSSOM COLLECTED!".into(), None, 2));
    }
    Some((if calm { "GOOD MOVE!" } else { "NICE!" }.into(), None, 1))
}
