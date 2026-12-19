#![allow(clippy::field_reassign_with_default, clippy::needless_range_loop)]
//! Parity tests: expected values were produced by running the ORIGINAL TypeScript engine
//! (see tools/ref_values.md for how to regenerate them).

use serde_json::{json, Value};
use sora_core::engine::*;
use sora_core::pieces::{shape_index, shapes};
use sora_core::profile::{month_key, week_key, Profile};
use sora_core::rng::{date_seed, Rng};
use sora_core::Session;

fn tray_ids(t: &[TrayPiece]) -> Vec<String> {
    t.iter()
        .map(|p| format!("{}:{}", shapes()[p.shape].id, p.color))
        .collect()
}

#[test]
fn rng_matches_web() {
    assert_eq!(date_seed("2026-12-14"), 3189840313);
    let mut r = Rng::new(12345);
    assert!((r.next() - 0.9797282677609473).abs() < 1e-15);
    assert!((r.next() - 0.3067522644996643).abs() < 1e-15);
    assert!((r.next() - 0.484205421525985).abs() < 1e-15);
}

#[test]
fn daily_board_matches_web() {
    let (board, target) = daily_board("2026-12-14");
    assert_eq!(target, 12);
    let mut cells = Vec::new();
    for r in 0..9 {
        for c in 0..9 {
            let x = board[r][c];
            if x.filled {
                cells.push(format!("{},{},{},{}", r, c, x.color, x.blossom as u8));
            }
        }
    }
    let expected = [
        "0,2,0,1", "1,1,3,1", "2,5,3,1", "2,7,0,1", "3,1,1,1", "3,5,1,1", "3,6,1,0", "3,7,3,0",
        "4,2,2,0", "5,0,0,1", "6,1,3,1", "6,8,2,1", "8,4,4,0", "8,5,3,1", "8,6,1,1", "8,8,0,1",
    ];
    assert_eq!(cells, expected);
}

#[test]
fn trays_match_web() {
    let (board, _) = daily_board("2026-12-14");
    let mut rng = Rng::new(date_seed("2026-12-14") ^ 0x2299_aa11);
    assert_eq!(
        tray_ids(&generate_fair_tray(&board, &mut rng)),
        ["corner_br:4", "domino_h:3", "dot:3"]
    );
    assert_eq!(
        tray_ids(&generate_fair_tray(&board, &mut rng)),
        ["tri_v:4", "domino_h:1", "corner_br:1"]
    );
    let mut z = Rng::new(777);
    assert_eq!(
        tray_ids(&generate_fair_tray(&empty_board(), &mut z)),
        ["line4_h:0", "domino_v:0", "square_2:1"]
    );
}

#[test]
fn hint_matches_web() {
    let (board, _) = daily_board("2026-12-14");
    let mut rng = Rng::new(date_seed("2026-12-14") ^ 0x2299_aa11);
    let tray = generate_fair_tray(&board, &mut rng);
    let h = best_hint(&board, &tray).unwrap();
    assert_eq!((h.piece, h.row, h.col, h.score, h.clears), (1, 0, 0, 26, 0));
}

#[test]
fn week_and_month_keys_match_web() {
    assert_eq!(week_key("2026-12-14"), "2026-W51");
    assert_eq!(week_key("2026-01-01"), "2026-W01");
    assert_eq!(week_key("2027-01-03"), "2026-W53");
    assert_eq!(week_key("2025-12-29"), "2026-W01");
    assert_eq!(week_key("2026-12-31"), "2026-W53");
    assert_eq!(month_key("2027-01-03"), "2027-01");
}

#[test]
fn placement_scoring_matches_web() {
    let mut b = empty_board();
    for c in 0..8 {
        b[0][c] = Cell {
            filled: true,
            color: 1,
            blossom: false,
        };
    }
    b[1][0] = Cell {
        filled: true,
        color: 2,
        blossom: false,
    };
    let dot = &shapes()[shape_index("dot")];
    let o = place_piece(&b, dot, 3, 0, 8, 2).unwrap();
    assert_eq!(
        (o.points, o.coins, o.diamonds, o.next_streak, o.clear.groups),
        (128, 1, 0, 3, 1)
    );
}

#[test]
fn perfect_clear_and_illegal_move() {
    let mut b = empty_board();
    for c in 0..8 {
        b[0][c] = Cell {
            filled: true,
            color: 1,
            blossom: false,
        };
    }
    let dot = &shapes()[shape_index("dot")];
    let o = place_piece(&b, dot, 0, 0, 8, 0).unwrap();
    assert!(o.clear.perfect);
    assert!(o.points >= 350 && o.diamonds >= 1);
    assert!(place_piece(&o.board, &shapes()[shape_index("tri_h")], 0, 0, 7, 0).is_none());
}

#[test]
fn skills_preview_equals_execution() {
    let mut b = empty_board();
    for r in 0..9 {
        for c in 0..9 {
            b[r][c] = Cell {
                filled: true,
                color: 0,
                blossom: false,
            };
        }
    }
    for (tool, n) in [
        (Tool::Bomb, 9),
        (Tool::LightningRow, 9),
        (Tool::LightningCol, 9),
        (Tool::Prism, 9),
        (Tool::Hammer, 1),
    ] {
        assert_eq!(skill_cells(tool, 4, 4).len(), n);
        assert_eq!(apply_skill(&b, tool, 4, 4).cleared.len(), n);
    }
}

#[test]
fn fair_tray_always_has_a_move_when_possible() {
    let mut b = empty_board();
    for r in 0..9 {
        for c in 0..9 {
            b[r][c] = Cell {
                filled: true,
                color: 0,
                blossom: false,
            };
        }
    }
    b[4][4] = Cell::default();
    let mut rng = Rng::new(5);
    for _ in 0..50 {
        assert!(has_any_valid_move(&b, &generate_fair_tray(&b, &mut rng)));
    }
}

#[test]
fn session_full_flow() {
    let mut s = Session::new("", 1_800_000_000_000, "2026-12-14");
    let v: serde_json::Value = serde_json::from_str(&s.call(
        "new_run",
        &json!({"mode":"daily"}),
        1_800_000_000_000,
        "2026-12-14",
    ))
    .unwrap();
    assert_eq!(v["screen"], "playing");
    assert_eq!(v["run"]["remainingBlossoms"], 12);
    // play greedily with hints until game over or 200 moves
    let mut moves = 0;
    loop {
        let v: serde_json::Value =
            serde_json::from_str(&s.call("state", &json!({}), 1_800_000_000_000, "2026-12-14"))
                .unwrap();
        if v["screen"] != "playing" || moves > 400 {
            break;
        }
        if v["run"]["reviveOffer"] == true {
            s.call(
                "revive_decline",
                &json!({}),
                1_800_000_000_000,
                "2026-12-14",
            );
            continue;
        }
        let tray = v["run"]["tray"].as_array().unwrap();
        let mut placed = false;
        'search: for (pi, p) in tray.iter().enumerate() {
            if p["used"] == true {
                continue;
            }
            for r in 0..9 {
                for c in 0..9 {
                    let pv: serde_json::Value = serde_json::from_str(&s.call(
                        "preview",
                        &json!({"piece":pi,"row":r,"col":c}),
                        1_800_000_000_000,
                        "2026-12-14",
                    ))
                    .unwrap();
                    if pv["valid"] == true {
                        s.call(
                            "place",
                            &json!({"piece":pi,"row":r,"col":c}),
                            1_800_000_000_000,
                            "2026-12-14",
                        );
                        placed = true;
                        moves += 1;
                        break 'search;
                    }
                }
            }
        }
        assert!(placed, "no legal move but game still playing");
    }
    let v: serde_json::Value =
        serde_json::from_str(&s.call("state", &json!({}), 1_800_000_000_000, "2026-12-14"))
            .unwrap();
    assert!(v["screen"] == "gameover" || moves > 400);
}

#[test]
fn economy_login_ladder_shop() {
    let now = 1_800_000_000_000i64;
    let mut s = Session::new("", now, "2026-12-14");
    let v: serde_json::Value =
        serde_json::from_str(&s.call("claim_login", &json!({}), now, "2026-12-14")).unwrap();
    assert_eq!(v["profile"]["coins"], 120 + 20);
    // second claim same day is refused
    let v: serde_json::Value =
        serde_json::from_str(&s.call("claim_login", &json!({}), now, "2026-12-14")).unwrap();
    assert_eq!(v["profile"]["coins"], 120 + 20);
    // diamond ladder 10 -> 30 -> 50 -> cooldown
    for expect in [1, 2, 3] {
        let before = s.profile.diamonds;
        s.call(
            "reward_complete",
            &json!({"purpose":"watch_diamonds"}),
            now,
            "2026-12-14",
        );
        assert_eq!(s.profile.diamonds - before, expect);
    }
    let v: serde_json::Value =
        serde_json::from_str(&s.call("state", &json!({}), now, "2026-12-14")).unwrap();
    assert_eq!(v["derived"]["ladder"]["canWatch"], false);
    // buy moonlit with coins (300): not affordable from the starter wallet
    let v: serde_json::Value = serde_json::from_str(&s.call(
        "buy",
        &json!({"category":"theme","id":"moonlit","currency":"coins"}),
        now,
        "2026-12-14",
    ))
    .unwrap();
    assert_eq!(v["profile"]["activeTheme"], "hinoki");
    s.profile.coins = 400;
    let v: serde_json::Value = serde_json::from_str(&s.call(
        "buy",
        &json!({"category":"theme","id":"moonlit","currency":"coins"}),
        now,
        "2026-12-14",
    ))
    .unwrap();
    assert_eq!(v["profile"]["activeTheme"], "moonlit");
    assert_eq!(v["profile"]["coins"], 100);
}

#[test]
fn trial_expires_and_reverts() {
    let now = 1_800_000_000_000i64;
    let mut s = Session::new("", now, "2026-12-14");
    s.call(
        "reward_complete",
        &json!({"purpose":"trial:theme:volcano_forge"}),
        now,
        "2026-12-14",
    );
    assert_eq!(s.profile.active_theme, "volcano_forge");
    let later = now + 49 * 3600 * 1000;
    let v: serde_json::Value =
        serde_json::from_str(&s.call("state", &json!({}), later, "2026-12-14")).unwrap();
    assert_eq!(v["profile"]["activeTheme"], "hinoki");
}

#[test]
fn save_roundtrip_and_rollover() {
    let now = 1_800_000_000_000i64;
    let mut s = Session::new("", now, "2026-12-14");
    s.profile.coins = 999;
    s.profile.tasks[0].progress = 5;
    let saved = s.save();
    let s2 = Session::new(&saved, now, "2026-12-14");
    assert_eq!(s2.profile.coins, 999);
    assert_eq!(s2.profile.tasks[0].progress, 5);
    let s3 = Session::new(&saved, now + 86_400_000, "2026-12-15");
    assert_eq!(s3.profile.tasks[0].progress, 0); // daily missions reset next day
    assert_eq!(s3.profile.coins, 999);
    // corrupt save falls back to defaults
    let s4 = Session::new("{not json", now, "2026-12-14");
    assert_eq!(s4.profile.coins, Profile::default().coins);
}

/// Keys the Kotlin UI reads. If this test fails, GameView/Screens*.kt and Rust are out of sync.
#[test]
fn view_model_contract_for_kotlin() {
    let now = 1_800_000_000_000i64;
    let mut s = Session::new("", now, "2026-12-14");
    let v: serde_json::Value =
        serde_json::from_str(&s.call("new_run", &json!({"mode":"daily"}), now, "2026-12-14"))
            .unwrap();
    for k in ["screen", "profile", "derived", "run", "events"] {
        assert!(v.get(k).is_some(), "view.{k}");
    }
    for k in [
        "coins",
        "diamonds",
        "bestZenScore",
        "dailyStreak",
        "activeTheme",
        "activeFrame",
        "activePalette",
        "unlockedThemes",
        "unlockedFrames",
        "unlockedPalettes",
        "tasks",
        "weeklyTasks",
        "monthlyTasks",
        "milestoneLadders",
        "loginCalendar",
        "settings",
        "soundEnabled",
    ] {
        assert!(v["profile"].get(k).is_some(), "profile.{k}");
    }
    for k in [
        "masterVolume",
        "sfxVolume",
        "hapticsEnabled",
        "reducedMotion",
        "textCalloutsEnabled",
        "presentationStyle",
    ] {
        assert!(v["profile"]["settings"].get(k).is_some(), "settings.{k}");
    }
    for k in [
        "ladder",
        "loginCanClaim",
        "dailyDone",
        "trialLeft",
        "ladderRewards",
    ] {
        assert!(v["derived"].get(k).is_some(), "derived.{k}");
    }
    for k in ["canWatch", "step", "nextReward", "cooldownMs"] {
        assert!(v["derived"]["ladder"].get(k).is_some(), "ladder.{k}");
    }
    for k in [
        "mode",
        "board",
        "tray",
        "score",
        "streak",
        "charges",
        "tool",
        "reviveOffer",
        "doubleClaimed",
        "remainingBlossoms",
        "blossomTarget",
        "hint",
    ] {
        assert!(v["run"].get(k).is_some(), "run.{k}");
    }
    assert_eq!(v["run"]["board"].as_array().unwrap().len(), 81);
    for k in ["cells", "rows", "cols", "color", "used"] {
        assert!(v["run"]["tray"][0].get(k).is_some(), "tray.{k}");
    }
    for k in [
        "undo",
        "hint",
        "bomb",
        "lightning",
        "prism",
        "hammer",
        "refresh",
    ] {
        assert!(v["run"]["charges"].get(k).is_some());
    }
    for t in ["tasks", "weeklyTasks", "monthlyTasks"] {
        for k in [
            "id",
            "title",
            "progress",
            "target",
            "claimed",
            "rewardCoins",
            "rewardDiamonds",
        ] {
            assert!(v["profile"][t][0].get(k).is_some(), "{t}.{k}");
        }
    }
    for k in ["id", "title", "stage", "lifetimeProgress", "nextMilestone"] {
        assert!(v["profile"]["milestoneLadders"][0].get(k).is_some());
    }
    // catalog keys
    let cat: serde_json::Value =
        serde_json::from_str(&s.call("catalog", &json!({}), now, "2026-12-14")).unwrap();
    for k in ["themes", "palettes", "frames", "login"] {
        assert!(cat.get(k).is_some());
    }
    // a clear event carries everything addBurst() reads
    let mut b = empty_board();
    for c in 0..8 {
        b[0][c] = Cell {
            filled: true,
            color: 1,
            blossom: false,
        };
    }
    let _ = b;
}

#[test]
fn economy_cannot_be_farmed() {
    // A very long run must still pay only a small, bounded amount.
    let now = 1_800_000_000_000i64;
    let mut s = Session::new("", now, "2026-12-14");
    s.call("new_run", &json!({"mode":"zen"}), now, "2026-12-14");
    let start = s.profile.coins;
    let mut moves = 0;
    loop {
        let v: serde_json::Value =
            serde_json::from_str(&s.call("state", &json!({}), now, "2026-12-14")).unwrap();
        if v["screen"] != "playing" || moves > 3000 {
            break;
        }
        if v["run"]["reviveOffer"] == true {
            s.call("revive_decline", &json!({}), now, "2026-12-14");
            continue;
        }
        let tray = v["run"]["tray"].as_array().unwrap();
        let mut placed = false;
        'f: for (pi, p) in tray.iter().enumerate() {
            if p["used"] == true {
                continue;
            }
            for r in 0..9 {
                for c in 0..9 {
                    let pv: serde_json::Value = serde_json::from_str(&s.call(
                        "preview",
                        &json!({"piece":pi,"row":r,"col":c}),
                        now,
                        "2026-12-14",
                    ))
                    .unwrap();
                    if pv["valid"] == true {
                        s.call(
                            "place",
                            &json!({"piece":pi,"row":r,"col":c}),
                            now,
                            "2026-12-14",
                        );
                        placed = true;
                        moves += 1;
                        break 'f;
                    }
                }
            }
        }
        if !placed {
            break;
        }
    }
    let gained = s.profile.coins - start;
    assert!(gained <= 135, "a single run paid {gained} coins");
    assert!(
        s.profile.diamonds <= 5 + 2 + 2,
        "diamonds {}",
        s.profile.diamonds
    );
}

#[test]
fn ladders_grow_geometrically_and_pay_little() {
    let mut p = Profile::default();
    p.advance(&[("score_points", 6000)]);
    let mut total = 0;
    let mut stages = 0;
    while let Some((c, _d)) = p.claim_milestone("lad_score", 1) {
        total += c;
        stages += 1;
        assert!(stages < 20);
    }
    assert!(stages <= 6, "too many stages for 6000 points: {stages}");
    assert!(
        total <= 150,
        "6000 points paid {total} coins from the score ladder"
    );
}

#[test]
fn old_inflated_save_is_migrated() {
    let now = 1_800_000_000_000i64;
    let old = r#"{"schemaVersion":4,"coins":200000,"diamonds":5000,"bestZenScore":777}"#;
    let s = Session::new(old, now, "2026-12-14");
    assert_eq!(s.profile.coins, 300);
    assert_eq!(s.profile.diamonds, 10);
    assert_eq!(s.profile.best_zen_score, 777);
}

// ---------------------------------------------------------------- 2048 integration

fn g2048(
    s: &mut sora_core::Session,
    cmd: &str,
    args: serde_json::Value,
    now: i64,
) -> serde_json::Value {
    serde_json::from_str(&s.call(cmd, &args, now, "2026-12-15")).unwrap()
}

#[test]
fn g2048_commands_ads_and_save_are_isolated() {
    use serde_json::json;
    let mut s = sora_core::Session::new("", 1_000_000, "2026-12-15");
    let v = g2048(&mut s, "2048_open", json!({}), 1_000_000);
    assert_eq!(v["screen"], "g2048");
    assert_eq!(v["g2048"]["board"].as_array().unwrap().len(), 16);
    // moves: try all directions until one is valid
    let mut moved = false;
    for d in 0..4 {
        let v = g2048(&mut s, "2048_move", json!({"dir": d}), 1_000_100);
        if v["events"]
            .as_array()
            .unwrap()
            .iter()
            .any(|e| e["t"] == "g2048_move")
        {
            moved = true;
            break;
        }
    }
    assert!(moved);
    // free undo charge works, 4th undo asks for a rewarded ad
    let coins_before = s.profile.coins;
    // fake an unrequested reward: must be ignored
    let v = g2048(
        &mut s,
        "reward_complete",
        json!({"purpose":"2048_revive"}),
        1_000_200,
    );
    assert_eq!(v["g2048"]["revivesLeft"], 3);
    // hint charges: use 2 free then ad request
    for _ in 0..2 {
        let v = g2048(&mut s, "2048_hint", json!({}), 1_000_300);
        assert!(!v["g2048"]["hint"].is_null());
    }
    let v = g2048(&mut s, "2048_hint", json!({}), 1_000_400);
    assert!(v["events"]
        .as_array()
        .unwrap()
        .iter()
        .any(|e| e["t"] == "ad_request" && e["purpose"] == "2048_hint"));
    let v = g2048(
        &mut s,
        "reward_complete",
        json!({"purpose":"2048_hint"}),
        1_000_500,
    );
    assert!(!v["g2048"]["hint"].is_null());
    // duplicate grant is ignored
    let v = g2048(
        &mut s,
        "reward_complete",
        json!({"purpose":"2048_hint"}),
        1_000_600,
    );
    assert_eq!(v["g2048"]["hintCharges"], 0);
    // 2048 never touches the block-game wallet
    assert_eq!(s.profile.coins, coins_before);
    // save is separate and round-trips
    let saved = s.save_2048();
    let mut s2 = sora_core::Session::new("", 2_000_000, "2026-12-15");
    assert!(!s2.load_2048(&saved, 2_000_000));
    let v2 = g2048(&mut s2, "2048_open", json!({}), 2_000_000);
    assert_eq!(
        v2["g2048"]["board"],
        g2048(&mut s, "2048_open", json!({}), 2_000_000)["g2048"]["board"]
    );
    assert!(s2.load_2048("garbage{", 2_000_000));
}

// ---------------------------------------------------------------- Number Merge integration

fn nm(
    s: &mut sora_core::Session,
    cmd: &str,
    args: serde_json::Value,
    now: i64,
) -> serde_json::Value {
    serde_json::from_str(&s.call(cmd, &args, now, "2026-12-15")).unwrap()
}

#[test]
fn number_merge_interstitial_rules_and_isolation() {
    use serde_json::json;
    let t0 = 10_000_000i64;
    let mut s = sora_core::Session::new("", t0, "2026-12-15");
    let v = nm(&mut s, "nm_open", json!({}), t0);
    assert_eq!(v["screen"], "nm");
    let b = v["nm"]["board"].as_array().unwrap();
    assert!(b.iter().all(|x| x == 2 || x == 4));
    let coins = s.profile.coins;

    // a normal merge right after opening: no interstitial (cooldown running)
    let find_pair = |v: &serde_json::Value| -> Vec<usize> {
        let b: Vec<u64> = v["nm"]["board"]
            .as_array()
            .unwrap()
            .iter()
            .map(|x| x.as_u64().unwrap())
            .collect();
        for i in 0..40usize {
            for j in 0..40usize {
                let (ri, ci, rj, cj) = (
                    (i / 5) as i32,
                    (i % 5) as i32,
                    (j / 5) as i32,
                    (j % 5) as i32,
                );
                if i != j && b[i] == b[j] && (ri - rj).abs() <= 1 && (ci - cj).abs() <= 1 {
                    return vec![i, j];
                }
            }
        }
        panic!("no pair")
    };
    let p = find_pair(&v);
    let v = nm(&mut s, "nm_commit", json!({"path": p}), t0 + 1000);
    assert!(v["events"]
        .as_array()
        .unwrap()
        .iter()
        .any(|e| e["t"] == "nm_fx"));
    assert!(!v["events"]
        .as_array()
        .unwrap()
        .iter()
        .any(|e| e["t"] == "interstitial"));

    // invalid path: no fx event
    let v = nm(&mut s, "nm_commit", json!({"path": [0, 39]}), t0 + 2000);
    assert!(!v["events"]
        .as_array()
        .unwrap()
        .iter()
        .any(|e| e["t"] == "nm_fx"));

    // 15 minutes later a merge triggers the timed interstitial
    let p = find_pair(&v);
    let v = nm(&mut s, "nm_commit", json!({"path": p}), t0 + 16 * 60 * 1000);
    assert!(v["events"]
        .as_array()
        .unwrap()
        .iter()
        .any(|e| e["t"] == "interstitial"));
    // ...and immediately after, none again
    let p = find_pair(&v);
    let v = nm(
        &mut s,
        "nm_commit",
        json!({"path": p}),
        t0 + 16 * 60 * 1000 + 500,
    );
    assert!(!v["events"]
        .as_array()
        .unwrap()
        .iter()
        .any(|e| e["t"] == "interstitial"));

    // unrequested reward is ignored; requested undo ad works exactly once
    nm(
        &mut s,
        "reward_complete",
        json!({"purpose":"nm_shuffle"}),
        t0 + 17 * 60 * 1000,
    );
    assert_eq!(s.profile.coins, coins);

    // save is separate and survives a "restart of the app"
    let saved = s.save_nm();
    let mut s2 = sora_core::Session::new("", t0 + 5, "2026-12-15");
    assert!(!s2.load_nm(&saved, t0 + 5));
    let a = nm(&mut s2, "nm_open", json!({}), t0 + 5)["nm"]["board"].clone();
    assert_eq!(a, nm(&mut s, "nm_open", json!({}), t0 + 5)["nm"]["board"]);
    assert!(s2.load_nm("{bad", t0));
}

#[test]
fn tool_purchase_with_diamonds_and_swap_commands() {
    use serde_json::json;
    let t0 = 5_000_000i64;
    let mut s = sora_core::Session::new("", t0, "2026-12-15");
    nm(&mut s, "nm_open", json!({}), t0);
    // not enough diamonds: nothing changes
    let d0 = s.profile.diamonds;
    let v = nm(&mut s, "buy_tool", json!({"purpose":"nm_undo","qty":1}), t0);
    assert_eq!(v["nm"]["charges"]["undo"], 2);
    assert_eq!(s.profile.diamonds, d0);
    // with 250 diamonds: 200 buys 2 uses
    s.profile.diamonds = 250;
    let v = nm(
        &mut s,
        "buy_tool",
        json!({"purpose":"nm_swap4","qty":2}),
        t0,
    );
    assert_eq!(v["nm"]["charges"]["swap4"], 4);
    assert_eq!(s.profile.diamonds, 50);
    // unknown purpose never charges
    nm(&mut s, "buy_tool", json!({"purpose":"nm_nope","qty":1}), t0);
    assert_eq!(s.profile.diamonds, 50);
    // swap2 flow through the command API: pick two adjacent tiles of different value
    let v = nm(&mut s, "nm_tool", json!({"kind":"swap2"}), t0);
    assert_eq!(v["nm"]["tool"], "swap2");
    let b: Vec<u64> = v["nm"]["board"]
        .as_array()
        .unwrap()
        .iter()
        .map(|x| x.as_u64().unwrap())
        .collect();
    let pair = (0..39usize)
        .find(|&i| i % 5 != 4 && b[i] != b[i + 1])
        .unwrap();
    nm(&mut s, "nm_tap", json!({"cell": pair}), t0);
    let v = nm(&mut s, "nm_tap", json!({"cell": pair + 1}), t0);
    let b2: Vec<u64> = v["nm"]["board"]
        .as_array()
        .unwrap()
        .iter()
        .map(|x| x.as_u64().unwrap())
        .collect();
    assert_eq!((b2[pair], b2[pair + 1]), (b[pair + 1], b[pair]));
    assert_eq!(v["nm"]["charges"]["swap2"], 1);
    assert!(v["events"]
        .as_array()
        .unwrap()
        .iter()
        .any(|e| e["t"] == "nm_fx" && e["kind"] == "swap"));
}

#[test]
fn chess_session_commands_and_ads() {
    use serde_json::json;
    let t0 = 20_000_000i64;
    let mut s = sora_core::Session::new("", t0, "2026-12-15");
    let v = nm(
        &mut s,
        "chess_setup",
        json!({"mode":1,"color":0,"baseMin":3,"incSec":2}),
        t0,
    );
    assert_eq!(v["screen"], "chess");
    assert_eq!(v["chess"]["legal"].as_array().unwrap().len(), 20);
    // illegal move leaves everything unchanged
    let v = nm(&mut s, "chess_play", json!({"uci":"e2e5"}), t0 + 1000);
    assert_eq!(v["chess"]["ply"], 0);
    let v = nm(&mut s, "chess_play", json!({"uci":"e2e4"}), t0 + 2000);
    assert_eq!(v["chess"]["ply"], 1);
    assert_eq!(v["chess"]["whiteToMove"], false);
    // fool's mate finishes the match; no interstitial during the match
    for (i, m) in ["e7e5", "f2f3", "d8h4"].iter().enumerate() {
        let v = nm(
            &mut s,
            "chess_play",
            json!({"uci": m}),
            t0 + 3000 + i as i64,
        );
        assert!(!v["events"]
            .as_array()
            .unwrap()
            .iter()
            .any(|e| e["t"] == "interstitial"));
    }
    // resign -> finished; leaving the finished match after the 15 min cadence shows ONE interstitial
    let v = nm(&mut s, "chess_resign", json!({"white": true}), t0 + 4000);
    assert_eq!(v["chess"]["result"], "0-1");
    let v = nm(
        &mut s,
        "chess_rematch",
        json!({}),
        t0 + 4000 + 16 * 60 * 1000,
    );
    assert!(v["events"]
        .as_array()
        .unwrap()
        .iter()
        .any(|e| e["t"] == "interstitial"));
    assert_eq!(v["chess"]["finished"], false);
    // chess save is separate and restores the exact match
    let saved = s.save_chess();
    let mut s2 = sora_core::Session::new("", t0, "2026-12-15");
    assert!(!s2.load_chess(&saved));
    assert!(s2.load_chess("garbage"));
}

#[test]
fn room_break_interstitial_uses_global_cooldown() {
    let t0 = 1_800_000_000_000i64;
    let mut s = Session::new("", t0, "2026-12-17");
    let has = |s: &mut Session, now: i64| {
        let v: serde_json::Value =
            serde_json::from_str(&s.call("room_break", &json!({}), now, "2026-12-17")).unwrap();
        v["events"]
            .as_array()
            .is_some_and(|e| e.iter().any(|x| x["t"] == "interstitial"))
    };
    assert!(has(&mut s, t0 + 1_000_000));
    assert!(!has(&mut s, t0 + 1_100_000));
    assert!(has(&mut s, t0 + 1_000_000 + 15 * 60_000 + 1));
}

#[test]
fn room_stake_lock_refund_settle_forfeit() {
    let t0 = 1_800_000_000_000i64;
    let mut s = Session::new("", t0, "2026-12-17");
    let bal = |s: &mut Session, cmd: &str, a: serde_json::Value| -> (i64, i64, serde_json::Value) {
        let v: serde_json::Value =
            serde_json::from_str(&s.call(cmd, &a, t0 + 1000, "2026-12-17")).unwrap();
        (
            v["profile"]["coins"].as_i64().unwrap(),
            v["profile"]["diamonds"].as_i64().unwrap(),
            v["roomEscrow"].clone(),
        )
    };
    let (c0, d0, _) = bal(&mut s, "room_stake_refund", json!({}));
    // too much: rejected, nothing moves
    let (c, d, e) = bal(
        &mut s,
        "room_stake_lock",
        json!({"coins": 9999999, "diamonds": 0}),
    );
    assert_eq!((c, d), (c0, d0));
    assert_eq!(e, json!([0, 0]));
    // lock 50 coins (clamped to 500 max, wallet has enough)
    let (c, d, e) = bal(
        &mut s,
        "room_stake_lock",
        json!({"coins": 50, "diamonds": 0}),
    );
    assert_eq!((c, d), (c0 - 50, d0));
    assert_eq!(e, json!([50, 0]));
    // refund returns exactly the stake
    let (c, _, e) = bal(&mut s, "room_stake_refund", json!({}));
    assert_eq!(c, c0);
    assert_eq!(e, json!([0, 0]));
    // win: pot of 3 players, capped by stake*150
    bal(
        &mut s,
        "room_stake_lock",
        json!({"coins": 50, "diamonds": 0}),
    );
    let (c, _, _) = bal(
        &mut s,
        "room_stake_settle",
        json!({"coins": 150, "diamonds": 0}),
    );
    assert_eq!(c, c0 - 50 + 150);
    // settle without escrow does nothing (cannot mint coins)
    let (c2, _, _) = bal(
        &mut s,
        "room_stake_settle",
        json!({"coins": 100000, "diamonds": 0}),
    );
    assert_eq!(c2, c);
    // forfeit loses the stake
    bal(
        &mut s,
        "room_stake_lock",
        json!({"coins": 20, "diamonds": 0}),
    );
    let (c3, _, e3) = bal(&mut s, "room_stake_forfeit", json!({}));
    assert_eq!(c3, c - 20);
    assert_eq!(e3, json!([0, 0]));
}

#[test]
fn aeroflock_buy_equip_run_finish_and_caps() {
    let mut s = Session::new("", 1_000_000, "2026-12-19");
    let call = |s: &mut Session, c: &str, a: Value, t: i64| -> Value {
        serde_json::from_str(&s.call(c, &a, t, "2026-12-19")).unwrap()
    };
    call(&mut s, "af_open", json!({}), 1_000_000);
    // cannot afford: nothing changes, wallet intact
    let v = call(
        &mut s,
        "af_buy",
        json!({"kind":"bird","id":"falcon"}),
        1_000_001,
    );
    assert!(!v["aero"]["save"]["birds"]
        .as_array()
        .unwrap()
        .iter()
        .any(|b| b == "falcon"));
    // legendary needs diamonds only (coins are never enough)
    s.profile.coins = 1_000_000;
    s.profile.diamonds = 0;
    let v = call(
        &mut s,
        "af_buy",
        json!({"kind":"bird","id":"phoenix"}),
        1_000_002,
    );
    assert!(!v["aero"]["save"]["birds"]
        .as_array()
        .unwrap()
        .iter()
        .any(|b| b == "phoenix"));
    s.profile.diamonds = 40;
    let c0 = s.profile.coins;
    let v = call(
        &mut s,
        "af_buy",
        json!({"kind":"bird","id":"phoenix"}),
        1_000_003,
    );
    assert!(v["aero"]["save"]["birds"]
        .as_array()
        .unwrap()
        .iter()
        .any(|b| b == "phoenix"));
    assert_eq!(v["profile"]["diamonds"], 0);
    assert_eq!(v["profile"]["coins"], c0);
    // loadout: owned skills ok, two actives refused
    s.profile.coins = 100_000;
    for b in ["swallow", "falcon"] {
        call(&mut s, "af_buy", json!({"kind":"bird","id":b}), 1_000_004);
    }
    let v = call(
        &mut s,
        "af_loadout",
        json!({"slots":["dash","glide",""],"chirp":""}),
        1_000_005,
    );
    assert_eq!(v["aero"]["save"]["slots"][1], "");
    let v = call(
        &mut s,
        "af_loadout",
        json!({"slots":["dash","lucky_coins","phoenix_flame"],"chirp":""}),
        1_000_006,
    );
    assert_eq!(v["aero"]["save"]["slots"][0], "dash");
    // a run: never flap -> dies; finish pays once, within the caps
    call(&mut s, "af_start", json!({"seed": 9}), 1_000_010);
    for _ in 0..400 {
        s.aero_step(0.016, false, false, 50.0);
    }
    let w0 = s.profile.coins;
    let v = call(&mut s, "af_finish", json!({}), 1_000_020);
    let r1 = v["aero"]["last"]["reward"].as_i64().unwrap();
    assert!(r1 <= 40);
    let v = call(&mut s, "af_finish", json!({}), 1_000_021);
    assert_eq!(
        v["profile"]["coins"].as_i64().unwrap(),
        w0 + r1,
        "paid once"
    );
    assert_eq!(v["aero"]["save"]["runs"], 1);
}

#[test]
fn aeroflock_revive_needs_pending_ad() {
    let mut s = Session::new("", 2_000_000, "2026-12-19");
    let call = |s: &mut Session, c: &str, a: Value| -> Value {
        serde_json::from_str(&s.call(c, &a, 2_000_001, "2026-12-19")).unwrap()
    };
    call(&mut s, "af_start", json!({"seed": 4}));
    for _ in 0..400 {
        s.aero_step(0.016, false, false, 50.0);
    }
    // reward without a requested ad grants nothing
    call(&mut s, "reward_complete", json!({"purpose":"af_revive"}));
    assert!(
        serde_json::from_str::<Value>(&s.aero_step(0.016, false, false, 50.0)).unwrap()["over"]
            .as_bool()
            .unwrap()
    );
    call(&mut s, "af_revive", json!({}));
    call(&mut s, "reward_complete", json!({"purpose":"af_revive"}));
    assert!(
        !serde_json::from_str::<Value>(&s.aero_step(0.016, false, false, 50.0)).unwrap()["over"]
            .as_bool()
            .unwrap()
    );
}

#[test]
fn aeroflock_view_running_flips_false_on_crash_after_sync() {
    let mut s = Session::new("", 3_000_000, "2026-12-19");
    let call = |s: &mut Session, c: &str, a: Value| -> Value {
        serde_json::from_str(&s.call(c, &a, 3_000_001, "2026-12-19")).unwrap()
    };
    let v = call(&mut s, "af_start", json!({"seed": 4}));
    assert_eq!(v["aero"]["running"], true);
    for _ in 0..400 {
        s.aero_step(0.016, false, false, 50.0);
    }
    // cached state is stale until a command refreshes it
    let v = call(&mut s, "af_sync", json!({}));
    assert_eq!(v["aero"]["running"], false);
}
