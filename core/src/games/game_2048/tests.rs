#![allow(clippy::field_reassign_with_default)]
use super::board::*;
use super::movement::*;
use super::spawn::spawn;
use super::*;
use crate::rng::Rng;

fn b(v: [u32; 16]) -> Cells {
    v
}

#[test]
fn left_merge_once_per_swipe() {
    // [2,2,4,0] -> [4,4,0,0]  (NOT [8,0,0,0])
    let o = slide(
        &b([2, 2, 4, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0]),
        Dir::Left,
    );
    assert_eq!(&o.board[0..4], &[4, 4, 0, 0]);
    assert_eq!(o.gained, 4);
    // [2,2,2,2] -> [4,4,0,0]
    let o = slide(
        &b([2, 2, 2, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0]),
        Dir::Left,
    );
    assert_eq!(&o.board[0..4], &[4, 4, 0, 0]);
    assert_eq!(o.gained, 8);
    // [4,2,2,0] -> [4,4,0,0]
    let o = slide(
        &b([4, 2, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0]),
        Dir::Left,
    );
    assert_eq!(&o.board[0..4], &[4, 4, 0, 0]);
}

#[test]
fn all_four_directions_compact_correctly() {
    let start = b([0, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 4]);
    assert_eq!(slide(&start, Dir::Left).board[0], 2);
    assert_eq!(slide(&start, Dir::Left).board[12], 4);
    assert_eq!(slide(&start, Dir::Right).board[3], 2);
    assert_eq!(slide(&start, Dir::Right).board[15], 4);
    assert_eq!(slide(&start, Dir::Up).board[1], 2);
    assert_eq!(slide(&start, Dir::Up).board[3], 4);
    assert_eq!(slide(&start, Dir::Down).board[13], 2);
    assert_eq!(slide(&start, Dir::Down).board[15], 4);
}

#[test]
fn vertical_merge_and_score() {
    let o = slide(
        &b([8, 0, 0, 0, 8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0]),
        Dir::Up,
    );
    assert_eq!(o.board[0], 16);
    assert_eq!(o.gained, 16); // merging 8+8 awards 16
    assert_eq!(o.merged, vec![(0, 16)]);
}

#[test]
fn noop_swipe_changes_nothing() {
    let mut g = Game2048::default();
    g.board = vec![2, 4, 8, 16, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0];
    let (score, moves, rng, undo) = (g.score, g.moves, g.rng, g.undo.len());
    assert!(g.step(Dir::Up).is_none()); // already at the top, nothing merges
    assert_eq!(
        (g.score, g.moves, g.rng, g.undo.len()),
        (score, moves, rng, undo)
    );
    assert_eq!(g.board.iter().filter(|&&v| v != 0).count(), 4);
}

#[test]
fn valid_move_spawns_exactly_one_tile() {
    let mut g = Game2048::default();
    g.board = vec![2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 4];
    let before = g.board.iter().filter(|&&v| v != 0).count();
    let r = g.step(Dir::Left).unwrap();
    assert!(r.spawned.is_some());
    assert_eq!(g.board.iter().filter(|&&v| v != 0).count(), before + 1);
}

#[test]
fn new_game_has_two_tiles_in_different_cells() {
    for seed in 0..200u32 {
        let mut g = Game2048::default();
        g.new_game(seed);
        let tiles: Vec<u32> = g.board.iter().copied().filter(|&v| v != 0).collect();
        assert_eq!(tiles.len(), 2, "seed {seed}");
        assert!(tiles.iter().all(|&v| v == 2 || v == 4));
    }
}

#[test]
fn spawn_distribution_is_90_10() {
    let mut rng = Rng::new(42);
    let (mut twos, mut fours) = (0u32, 0u32);
    for _ in 0..20_000 {
        let mut bd = [0u32; 16];
        let (_, v) = spawn(&mut bd, &mut rng).unwrap();
        if v == 2 {
            twos += 1
        } else {
            fours += 1
        }
    }
    let p4 = fours as f64 / (twos + fours) as f64;
    assert!((p4 - 0.10).abs() < 0.015, "p(4) = {p4}");
}

#[test]
fn spawn_never_overwrites_and_is_none_when_full() {
    let mut rng = Rng::new(1);
    let mut bd = [2u32; 16];
    assert!(spawn(&mut bd, &mut rng).is_none());
    let mut bd = [2u32; 16];
    bd[7] = 0;
    let (cell, _) = spawn(&mut bd, &mut rng).unwrap();
    assert_eq!(cell, 7);
}

#[test]
fn game_over_requires_full_board_and_no_merge() {
    // full but a merge exists
    let full_merge = b([2, 4, 2, 4, 4, 2, 4, 2, 2, 4, 2, 4, 4, 2, 4, 4]);
    assert!(!is_game_over(&full_merge));
    // full, checkerboard: no merges
    let dead = b([2, 4, 2, 4, 4, 2, 4, 2, 2, 4, 2, 4, 4, 2, 4, 2]);
    assert!(is_game_over(&dead));
    // board with space is never over
    assert!(!is_game_over(&b([
        2, 4, 2, 4, 4, 2, 4, 2, 2, 4, 2, 4, 4, 2, 4, 0
    ])));
}

#[test]
fn win_triggers_once_and_continue_keeps_board() {
    let mut g = Game2048::default();
    g.board = vec![1024, 1024, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2];
    let r = g.step(Dir::Left).unwrap();
    assert!(r.won && g.won_pending);
    assert!(
        g.step(Dir::Left).is_none(),
        "moves blocked while the win prompt is open"
    );
    let snapshot = g.board.clone();
    g.continue_playing();
    assert_eq!(g.board, snapshot);
    assert!(g.keep_playing && !g.won_pending);
    // reach 4096 later: no second victory interruption
    g.board = vec![2048, 2048, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2];
    let r = g.step(Dir::Left).unwrap();
    assert!(!r.won && !g.won_pending);
    assert_eq!(g.max_tile(), 4096);
}

#[test]
fn score_and_best_survive_new_game() {
    let mut g = Game2048::default();
    g.board = vec![8, 8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2];
    g.step(Dir::Left).unwrap();
    assert_eq!(g.score, 16);
    assert_eq!(g.best, 16);
    g.new_game(5);
    assert_eq!(g.score, 0);
    assert_eq!(g.best, 16);
}

#[test]
fn undo_restores_exact_state_and_is_bounded() {
    let mut g = Game2048::default();
    g.board = vec![2, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 4];
    let (board, score, moves) = (g.board.clone(), g.score, g.moves);
    g.step(Dir::Left).unwrap();
    assert!(g.undo_move());
    assert_eq!((g.board.clone(), g.score, g.moves), (board, score, moves));
    assert!(!g.undo_move());
    // bounded history
    let mut g = Game2048::default();
    let mut rng = Rng::new(9);
    for _ in 0..500 {
        if g.over {
            g.new_game(rng.below(1000) as u32);
        }
        g.step(Dir::ALL[rng.below(4)]);
        assert!(g.undo.len() <= MAX_UNDO_HISTORY);
    }
}

#[test]
fn hint_is_pure_and_legal() {
    let mut g = Game2048::default();
    g.board = vec![2, 2, 4, 8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0];
    let snapshot = (g.board.clone(), g.score, g.rng, g.moves, g.undo.len());
    let d = g.best_direction().unwrap();
    assert_eq!(
        snapshot,
        (g.board.clone(), g.score, g.rng, g.moves, g.undo.len())
    );
    assert!(slide(&g.cells(), d).changed);
    // dead board -> no hint
    g.board = vec![2, 4, 2, 4, 4, 2, 4, 2, 2, 4, 2, 4, 4, 2, 4, 2];
    assert!(g.best_direction().is_none());
}

#[test]
fn revive_frees_space_keeps_max_and_is_limited() {
    let mut g = Game2048::default();
    g.board = vec![2, 4, 2, 4, 4, 2, 4, 2, 2, 4, 2, 4, 4, 2, 4, 128];
    g.over = true;
    assert!(g.revive());
    assert!(!g.over);
    assert_eq!(g.max_tile(), 128);
    assert!(g.board.iter().filter(|&&v| v == 0).count() >= 4);
    for _ in 0..5 {
        g.over = true;
        g.revive();
    }
    assert_eq!(g.revives_used, MAX_REVIVES);
    g.over = true;
    assert!(!g.revive());
}

#[test]
fn slide_conserves_tile_sum_and_never_duplicates() {
    let mut rng = Rng::new(2024);
    for _ in 0..5000 {
        let mut bd = [0u32; 16];
        for cell in bd.iter_mut() {
            if rng.next() < 0.6 {
                *cell = 1u32 << (1 + rng.below(6));
            }
        }
        for dir in Dir::ALL {
            let o = slide(&bd, dir);
            assert_eq!(
                bd.iter().sum::<u32>(),
                o.board.iter().sum::<u32>(),
                "sum changed"
            );
            let src = bd.iter().filter(|&&v| v != 0).count();
            let dst = o.board.iter().filter(|&&v| v != 0).count();
            assert_eq!(src, dst + o.merged.len(), "tile count mismatch");
            assert_eq!(o.moves.len(), src);
        }
    }
}

#[test]
fn full_random_games_stay_consistent() {
    let mut rng = Rng::new(77);
    for seed in 0..20u32 {
        let mut g = Game2048::default();
        g.new_game(seed);
        let mut guard = 0;
        while !g.over && guard < 20_000 {
            guard += 1;
            let d = Dir::ALL[rng.below(4)];
            if let Some(r) = g.step(d) {
                if r.won {
                    g.continue_playing();
                }
            }
            if guard % 50 == 0 && g.best_direction().is_none() {
                assert!(is_game_over(&g.cells()) || g.cells().contains(&0) == false);
            }
        }
        assert!(g.over, "random play must eventually end");
        assert!(is_game_over(&g.cells()));
        assert!(g.board.iter().all(|&v| is_valid_cell(v)));
    }
}

#[test]
fn save_roundtrip_and_corrupt_recovery() {
    let mut g = Game2048::default();
    g.new_game(3);
    g.step(Dir::Left);
    g.settings.theme = 3;
    let (g2, rec) = Game2048::from_json(&g.to_json(), 1);
    assert!(!rec);
    assert_eq!(g2.board, g.board);
    assert_eq!(g2.score, g.score);
    assert_eq!(g2.settings.theme, 3);
    for bad in [
        "{oops",
        "{\"board\":[1,2,3]}",
        "{\"board\":[3,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0]}",
    ] {
        let (fresh, rec) = Game2048::from_json(bad, 5);
        assert!(rec, "{bad}");
        assert_eq!(fresh.board.iter().filter(|&&v| v != 0).count(), 2);
    }
    let (fresh, rec) = Game2048::from_json("", 5);
    assert!(!rec);
    assert_eq!(fresh.board.iter().filter(|&&v| v != 0).count(), 2);
}

#[test]
fn deterministic_with_same_seed() {
    let run = |seed| {
        let mut g = Game2048::default();
        g.new_game(seed);
        for d in [
            Dir::Left,
            Dir::Up,
            Dir::Right,
            Dir::Down,
            Dir::Left,
            Dir::Up,
        ] {
            g.step(d);
        }
        (g.board.clone(), g.score)
    };
    assert_eq!(run(11), run(11));
}
