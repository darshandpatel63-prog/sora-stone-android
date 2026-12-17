#![allow(clippy::field_reassign_with_default)]
use super::board::*;
use super::format::format_value;
use super::*;

fn game_with(cells: &[(usize, u64)]) -> NumberMerge {
    let mut g = NumberMerge::default();
    // distinct filler values keep the board playable only where the test wants it
    let mut b = vec![0u64; CELLS];
    for (i, c) in b.iter_mut().enumerate() {
        *c = 1000 + i as u64 * 7 + 1; // all unique, never equal
    }
    for &(i, v) in cells {
        b[i] = v;
    }
    g.board = b;
    g.over = false;
    g
}

fn rc(r: usize, c: usize) -> usize {
    r * COLS + c
}

#[test]
fn formatter_thresholds_and_user_examples() {
    assert_eq!(format_value(0), "0");
    assert_eq!(format_value(999), "999");
    assert_eq!(format_value(1_000), "1K");
    assert_eq!(format_value(1_500), "1.5K");
    assert_eq!(format_value(99_999), "99.9K");
    assert_eq!(format_value(100_000), "1L");
    assert_eq!(format_value(150_000), "1.5L");
    assert_eq!(format_value(999_999), "9.9L");
    assert_eq!(format_value(1_000_000), "1M");
    assert_eq!(format_value(10_000_000), "1Cr");
    assert_eq!(format_value(999_999_999), "99.9Cr");
    assert_eq!(format_value(1_000_000_000), "1B");
    assert_eq!(format_value(1_000_000_000_000), "1T");
    assert!(!format_value(u64::MAX).is_empty());
    // below threshold stays below: never rounds up into a bigger unit
    assert_eq!(format_value(99_999_999), "9.9Cr");
}

#[test]
fn suffix_catalogue_is_sorted_and_unique() {
    let raw: serde_json::Value =
        serde_json::from_str(include_str!("../../../data/number_merge_suffixes.json")).unwrap();
    let list = raw["suffixes"].as_array().unwrap();
    let mut last = 0u64;
    let mut labels = std::collections::HashSet::new();
    for s in list {
        let t = s["threshold"].as_u64().unwrap();
        assert!(t > last, "thresholds must ascend");
        last = t;
        assert!(labels.insert(s["label"].as_str().unwrap().to_string()));
    }
}

#[test]
fn fresh_board_has_only_ones_and_twos_about_80_20() {
    let mut ones = 0usize;
    let mut total = 0usize;
    for seed in 0..300u32 {
        let mut g = NumberMerge::default();
        g.new_game(seed);
        assert_eq!(g.board.len(), 40);
        assert!(g.board.iter().all(|&v| v == 2 || v == 4), "seed {seed}");
        assert!(
            playable_tiles(&g.cells()) >= 14,
            "dead-ish board for seed {seed}"
        );
        assert!(!g.over);
        ones += g.board.iter().filter(|&&v| v == 2).count();
        total += 40;
    }
    let p = ones as f64 / total as f64;
    assert!((p - 0.8).abs() < 0.05, "p(2) = {p}");
}

#[test]
fn path_rules() {
    let b = game_with(&[
        (rc(0, 0), 4),
        (rc(0, 1), 4),
        (rc(1, 2), 4),
        (rc(1, 1), 4),
        (rc(3, 3), 4),
        (rc(0, 2), 8),
    ]);
    let b = board_of(&b.board);
    // orthogonal
    assert_eq!(validate_path(&b, &[rc(0, 0), rc(0, 1)]), Ok(8));
    // diagonal
    assert_eq!(validate_path(&b, &[rc(0, 1), rc(1, 2)]), Ok(8));
    // snake through 4 tiles
    assert_eq!(validate_path(&b, &[rc(0, 0), rc(0, 1), rc(1, 2)]), Ok(12));
    // too short
    assert_eq!(validate_path(&b, &[rc(0, 0)]), Err(PathError::TooShort));
    // jump over a different tile (0,0)->(0,2) not adjacent
    assert_eq!(
        validate_path(&b, &[rc(0, 0), rc(0, 2)]),
        Err(PathError::NotAdjacent)
    );
    // value mismatch
    assert_eq!(
        validate_path(&b, &[rc(0, 1), rc(0, 2)]),
        Err(PathError::ValueMismatch)
    );
    // repeat
    assert_eq!(
        validate_path(&b, &[rc(0, 0), rc(0, 1), rc(0, 0)]),
        Err(PathError::Repeat)
    );
    // non adjacent next cell
    assert_eq!(
        validate_path(&b, &[rc(0, 0), rc(3, 3)]),
        Err(PathError::NotAdjacent)
    );
    // out of bounds
    assert_eq!(
        validate_path(&b, &[rc(0, 0), 99]),
        Err(PathError::OutOfBounds)
    );
}

#[test]
fn merge_sums_anchors_and_keeps_tile_count() {
    let mut g = game_with(&[(rc(7, 0), 2), (rc(7, 1), 2), (rc(6, 1), 2)]);
    let before_sum_others: u64 = g.board.iter().sum::<u64>() - 6;
    let c = g.commit(&[rc(7, 1), rc(7, 0), rc(6, 1)]).unwrap();
    assert_eq!(c.value, 6);
    assert_eq!(c.size, 3);
    assert_eq!(c.anchor, rc(7, 1));
    assert_eq!(
        g.board.iter().filter(|&&v| v == 0).count(),
        0,
        "board refilled completely"
    );
    assert_eq!(g.board.len(), 40);
    // anchor tile (bottom row, column 1) holds the sum – it is already at the bottom so gravity keeps it
    assert_eq!(g.board[rc(7, 1)], 6);
    // all non-spawned tiles survived (value conservation outside the merge): spawns are the only new tiles
    let spawned: u64 = c.settled.spawns.iter().map(|s| s.1).sum();
    assert_eq!(g.board.iter().sum::<u64>(), before_sum_others + 6 + spawned);
    assert_eq!(c.gained, 6 * combo_multiplier(3));
}

#[test]
fn gravity_keeps_order_and_refill_only_fills_empties() {
    let mut b = [0u64; CELLS];
    b[rc(0, 0)] = 5;
    b[rc(2, 0)] = 6;
    b[rc(5, 0)] = 7;
    let falls = gravity(&mut b);
    assert_eq!((b[rc(5, 0)], b[rc(6, 0)], b[rc(7, 0)]), (5, 6, 7));
    assert_eq!(b[rc(0, 0)], 0);
    assert_eq!(falls.len(), 3);
}

#[test]
fn invalid_path_changes_nothing() {
    let mut g = game_with(&[(rc(0, 0), 4), (rc(0, 1), 4)]);
    let snapshot = (
        g.board.clone(),
        g.score,
        g.rng,
        g.run_max,
        g.undo.len(),
        g.merges,
    );
    assert!(g.commit(&[rc(0, 0)]).is_err());
    assert!(g.commit(&[rc(0, 0), rc(3, 3)]).is_err());
    assert_eq!(
        snapshot,
        (
            g.board.clone(),
            g.score,
            g.rng,
            g.run_max,
            g.undo.len(),
            g.merges
        )
    );
}

#[test]
fn max_updates_only_on_creation_and_targets_advance() {
    let mut g = game_with(&[(rc(0, 0), 4), (rc(0, 1), 4)]);
    g.run_max = 4;
    g.target_idx = 0; // target 8
    let c = g.commit(&[rc(0, 0), rc(0, 1)]).unwrap();
    assert!(c.new_max);
    assert_eq!(g.run_max, 8);
    assert_eq!(c.targets, vec![8]);
    assert_eq!(target_value(g.target_idx), 16);
    // merging smaller tiles does not move Max
    let mut g = game_with(&[(rc(0, 0), 2), (rc(0, 1), 2)]);
    g.run_max = 64;
    let c = g.commit(&[rc(0, 0), rc(0, 1)]).unwrap();
    assert!(!c.new_max);
    assert_eq!(g.run_max, 64);
}

#[test]
fn suffix_intro_once() {
    let mut g = game_with(&[(rc(0, 0), 500), (rc(0, 1), 500)]);
    let c = g.commit(&[rc(0, 0), rc(0, 1)]).unwrap();
    assert_eq!(c.suffix_intro.as_deref(), Some("1K = 1,000"));
    let mut g2 = game_with(&[(rc(0, 0), 500), (rc(0, 1), 500)]);
    g2.seen_suffixes = g.seen_suffixes.clone();
    assert!(g2
        .commit(&[rc(0, 0), rc(0, 1)])
        .unwrap()
        .suffix_intro
        .is_none());
}

#[test]
fn undo_restores_state() {
    let mut g = NumberMerge::default();
    g.new_game(3);
    let b = g.board.clone();
    let path = hint_path(&g.cells()).unwrap();
    g.commit(&path).unwrap();
    assert_ne!(g.board, b);
    assert!(g.undo_move());
    assert_eq!(g.board, b);
    assert_eq!(g.score, 0);
    assert!(!g.undo_move());
}

#[test]
fn hint_is_pure_and_valid() {
    let mut g = NumberMerge::default();
    g.new_game(11);
    let snap = (g.board.clone(), g.rng, g.score);
    let p = hint_path(&g.cells()).unwrap();
    assert_eq!(snap, (g.board.clone(), g.rng, g.score));
    assert!(validate_path(&g.cells(), &p).is_ok());
}

#[test]
fn shuffle_keeps_the_same_tiles() {
    let mut g = NumberMerge::default();
    g.new_game(5);
    let mut before = g.board.clone();
    g.shuffle();
    let mut after = g.board.clone();
    before.sort();
    after.sort();
    assert_eq!(before, after);
    assert!(has_valid_group(&g.cells()));
}

#[test]
fn bomb_and_remove_settle_without_loss() {
    let mut g = NumberMerge::default();
    g.new_game(9);
    let s = g.remove_cells(&[rc(4, 2)]).unwrap();
    assert_eq!(s.removed.len(), 1);
    assert!(g.board.iter().all(|&v| v != 0));
    let around: Vec<usize> = std::iter::once(rc(3, 3))
        .chain(neighbors(rc(3, 3)))
        .collect();
    let s = g.remove_cells(&around).unwrap();
    assert_eq!(s.removed.len(), 9);
    assert_eq!(g.board.iter().filter(|&&v| v == 0).count(), 0);
}

#[test]
fn random_play_is_consistent_and_ends() {
    let mut rng = Rng::new(123);
    for seed in 0..15u32 {
        let mut g = NumberMerge::default();
        g.new_game(seed);
        let mut guard = 0;
        while !g.over && guard < 5000 {
            guard += 1;
            let p = hint_path(&g.cells()).unwrap();
            // sometimes merge only a pair
            let take = if rng.below(2) == 0 { p.len() } else { 2 };
            g.commit(&p[..take]).unwrap();
            assert_eq!(g.board.len(), 40);
            assert!(g.board.iter().all(|&v| v > 0));
            assert!(g.run_max <= g.best_max);
        }
        assert!(guard > 3);
    }
}

#[test]
fn spawn_never_exceeds_progress_and_starts_small() {
    for highest in [4u64, 20, 100, 300, 5000, 200_000] {
        let table = spawn_weights(highest);
        assert_eq!(table.iter().map(|t| t.1).sum::<u32>(), 100);
        assert!(table.iter().all(|t| t.0 <= highest.max(1)));
    }
    assert_eq!(spawn_weights(4), &[(2, 80), (4, 20)]);
    for h in [4u64, 20, 100, 300, 5000, 200_000] {
        assert!(
            spawn_weights(h).iter().all(|t| t.0 % 2 == 0),
            "only even spawns"
        );
    }
}

#[test]
fn save_roundtrip_and_corrupt_recovery() {
    let mut g = NumberMerge::default();
    g.new_game(3);
    let p = hint_path(&g.cells()).unwrap();
    g.commit(&p).unwrap();
    g.settings.theme = 4;
    g.settings.sticker = 3;
    let (g2, rec) = NumberMerge::from_json(&g.to_json(), 1);
    assert!(!rec);
    assert_eq!(
        (
            g2.board.clone(),
            g2.score,
            g2.settings.theme,
            g2.settings.sticker
        ),
        (g.board.clone(), g.score, 4, 3)
    );
    for bad in ["{oops", "{\"board\":[1,2,3]}", "{\"board\":[]}"] {
        let (f, rec) = NumberMerge::from_json(bad, 5);
        assert!(rec, "{bad}");
        assert!(f.board.iter().all(|&v| v == 2 || v == 4));
    }
}

#[test]
fn reset_all_wipes_records_but_restart_keeps_them() {
    let mut g = NumberMerge::default();
    g.best_max = 5000;
    g.best_score = 999;
    g.new_game(2);
    assert_eq!((g.best_max, g.best_score), (5000, 999));
    g.reset_all(2);
    assert_eq!((g.best_max, g.best_score), (4, 0));
}

#[test]
fn swap_tools() {
    let mut g = game_with(&[(rc(2, 2), 4), (rc(2, 3), 8), (rc(6, 0), 16), (rc(0, 4), 32)]);
    // adjacent swap
    let before = g.board.clone();
    assert!(g.swap_cells(&[rc(2, 2), rc(2, 3)]).is_some());
    assert_eq!((g.board[rc(2, 2)], g.board[rc(2, 3)]), (8, 4));
    // non adjacent pair is rejected without change
    let snap = g.board.clone();
    assert!(g.swap_cells(&[rc(2, 2), rc(6, 0)]).is_none());
    assert_eq!(snap, g.board);
    // four-tile swap anywhere: a<->b and c<->d
    assert!(g
        .swap_cells(&[rc(6, 0), rc(0, 4), rc(2, 2), rc(2, 3)])
        .is_some());
    assert_eq!((g.board[rc(6, 0)], g.board[rc(0, 4)]), (32, 16));
    assert_eq!((g.board[rc(2, 2)], g.board[rc(2, 3)]), (4, 8));
    // duplicates rejected, multiset preserved, undo restores
    assert!(g.swap_cells(&[1, 1, 2, 3]).is_none());
    let mut a = before.clone();
    let mut b = g.board.clone();
    a.sort();
    b.sort();
    assert_eq!(a, b);
    assert!(g.undo_move());
    assert!(g.undo_move());
}

#[test]
fn old_save_with_odd_tiles_is_migrated() {
    let mut g = NumberMerge::default();
    g.best_max = 777;
    g.board[0] = 1;
    g.version = 1;
    let (n, rec) = NumberMerge::from_json(&g.to_json(), 9);
    assert!(!rec);
    assert!(n.board.iter().all(|&v| v % 2 == 0));
    assert_eq!(n.best_max, 777);
}

#[test]
fn revive_always_reopens_a_dead_board() {
    let mut g = game_with(&[]);
    g.update_over();
    assert!(g.over, "all-unique board is dead");
    g.score = 777;
    g.revive();
    assert!(!g.over);
    assert_eq!(g.score, 777, "score is kept");
}
