use crate::rng::Rng;
use serde::Deserialize;
use std::sync::OnceLock;

#[derive(Debug, Clone, Deserialize)]
struct RawShape {
    id: String,
    name: String,
    cells: Vec<(i32, i32)>,
    weight: u32,
}

#[derive(Debug, Clone)]
pub struct Shape {
    pub id: String,
    pub name: String,
    pub cells: Vec<(i32, i32)>,
    pub rows: i32,
    pub cols: i32,
    pub weight: u32,
}

static SHAPES: OnceLock<Vec<Shape>> = OnceLock::new();

/// All polyomino shapes (generated from the web `PIECE_SHAPES`, see `tools/`).
pub fn shapes() -> &'static [Shape] {
    SHAPES.get_or_init(|| {
        let raw: Vec<RawShape> =
            serde_json::from_str(include_str!("../data/pieces.json")).expect("pieces.json invalid");
        raw.into_iter()
            .map(|r| {
                let rows = r.cells.iter().map(|c| c.0).max().unwrap_or(0) + 1;
                let cols = r.cells.iter().map(|c| c.1).max().unwrap_or(0) + 1;
                Shape {
                    id: r.id,
                    name: r.name,
                    cells: r.cells,
                    rows,
                    cols,
                    weight: r.weight,
                }
            })
            .collect()
    })
}

pub fn shape_index(id: &str) -> usize {
    shapes()
        .iter()
        .position(|s| s.id == id)
        .expect("unknown shape id")
}

/// Shapes with ≤ 3 cells – used as "relief" pieces when the tray has no legal move.
pub fn small_relief_indices() -> Vec<usize> {
    shapes()
        .iter()
        .enumerate()
        .filter(|(_, s)| s.cells.len() <= 3)
        .map(|(i, _)| i)
        .collect()
}

/// Port of `pickWeightedShape` over a pool of shape indices.
pub fn pick_weighted(pool: &[usize], rng: &mut Rng) -> usize {
    let all = shapes();
    let total: u32 = pool.iter().map(|&i| all[i].weight).sum();
    let mut target = rng.next() * total as f64;
    for &i in pool {
        target -= all[i].weight as f64;
        if target <= 0.0 {
            return i;
        }
    }
    *pool.last().unwrap()
}
