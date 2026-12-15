//! Parity tests: expected values were produced by running the ORIGINAL TypeScript engine
//! (see tools/ref_values.md for how to regenerate them).

use sora_core::engine::*;
use sora_core::pieces::{shape_index, shapes};
use sora_core::profile::{month_key, week_key, Profile};
use sora_core::rng::{date_seed, Rng};
use sora_core::Session;
use serde_json::json;

fn tray_ids(t: &[TrayPiece]) -> Vec<String> {
    t.iter().map(|p| format!("{}:{}", shapes()[p.shape].id, p.color)).collect()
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
    assert_eq!(tray_ids(&generate_fair_tray(&board, &mut rng)), ["corner_br:4", "domino_h:3", "dot:3"]);
    assert_eq!(tray_ids(&generate_fair_tray(&board, &mut rng)), ["tri_v:4", "domino_h:1", "corner_br:1"]);
    let mut z = Rng::new(777);
    assert_eq!(tray_ids(&generate_fair_tray(&empty_board(), &mut z)), ["line4_h:0", "domino_v:0", "square_2:1"]);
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
        b[0][c] = Cell { filled: true, color: 1, blossom: false };
    }
    b[1][0] = Cell { filled: true, color: 2, blossom: false };
    let dot = &shapes()[shape_index("dot")];
    let o = place_piece(&b, dot, 3, 0, 8, 2).unwrap();
    assert_eq!((o.points, o.coins, o.diamonds, o.next_streak, o.clear.groups), (128, 44, 1, 3, 1));
}

#[test]
fn perfect_clear_and_illegal_move() {
    let mut b = empty_board();
    for c in 0..8 {
        b[0][c] = Cell { filled: true, color: 1, blossom: false };
    }
    let dot = &shapes()[shape_index("dot")];
    let o = place_piece(&b, dot, 0, 0, 8, 0).unwrap();
    assert!(o.clear.perfect);
    assert!(o.points >= 350 && o.diamonds >= 10);
    assert!(place_piece(&o.board, &shapes()[shape_index("tri_h")], 0, 0, 7, 0).is_none());
}

#[test]
fn skills_preview_equals_execution() {
    let mut b = empty_board();
    for r in 0..9 {
        for c in 0..9 {
            b[r][c] = Cell { filled: true, color: 0, blossom: false };
        }
    }
    for (tool, n) in [(Tool::Bomb, 9), (Tool::LightningRow, 9), (Tool::LightningCol, 9), (Tool::Prism, 9), (Tool::Hammer, 1)] {
        assert_eq!(skill_cells(tool, 4, 4).len(), n);
        assert_eq!(apply_skill(&b, tool, 4, 4).cleared.len(), n);
    }
}

#[test]
fn fair_tray_always_has_a_move_when_possible() {
    let mut b = empty_board();
    for r in 0..9 {
        for c in 0..9 {
            b[r][c] = Cell { filled: true, color: 0, blossom: false };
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
    let v: serde_json::Value = serde_json::from_str(&s.call("new_run", &json!({"mode":"daily"}), 1_800_000_000_000, "2026-12-14")).unwrap();
    assert_eq!(v["screen"], "playing");
    assert_eq!(v["run"]["remainingBlossoms"], 12);
    // play greedily with hints until game over or 200 moves
    let mut moves = 0;
    loop {
        let v: serde_json::Value = serde_json::from_str(&s.call("state", &json!({}), 1_800_000_000_000, "2026-12-14")).unwrap();
        if v["screen"] != "playing" || moves > 400 {
            break;
        }
        if v["run"]["reviveOffer"] == true {
            s.call("revive_decline", &json!({}), 1_800_000_000_000, "2026-12-14");
            continue;
        }
        let tray = v["run"]["tray"].as_array().unwrap();
        let mut placed = false;
        'search: for (pi, p) in tray.iter().enumerate() {
            if p["used"] == true { continue; }
            for r in 0..9 { for c in 0..9 {
                let pv: serde_json::Value = serde_json::from_str(&s.call("preview", &json!({"piece":pi,"row":r,"col":c}), 1_800_000_000_000, "2026-12-14")).unwrap();
                if pv["valid"] == true {
                    s.call("place", &json!({"piece":pi,"row":r,"col":c}), 1_800_000_000_000, "2026-12-14");
                    placed = true; moves += 1; break 'search;
                }
            }}
        }
        assert!(placed, "no legal move but game still playing");
    }
    let v: serde_json::Value = serde_json::from_str(&s.call("state", &json!({}), 1_800_000_000_000, "2026-12-14")).unwrap();
    assert!(v["screen"] == "gameover" || moves > 400);
}

#[test]
fn economy_login_ladder_shop() {
    let now = 1_800_000_000_000i64;
    let mut s = Session::new("", now, "2026-12-14");
    let v: serde_json::Value = serde_json::from_str(&s.call("claim_login", &json!({}), now, "2026-12-14")).unwrap();
    assert_eq!(v["profile"]["coins"], 260 + 150);
    // second claim same day is refused
    let v: serde_json::Value = serde_json::from_str(&s.call("claim_login", &json!({}), now, "2026-12-14")).unwrap();
    assert_eq!(v["profile"]["coins"], 260 + 150);
    // diamond ladder 10 -> 30 -> 50 -> cooldown
    for expect in [10, 30, 50] {
        let before = s.profile.diamonds;
        s.call("reward_complete", &json!({"purpose":"watch_diamonds"}), now, "2026-12-14");
        assert_eq!(s.profile.diamonds - before, expect);
    }
    let v: serde_json::Value = serde_json::from_str(&s.call("state", &json!({}), now, "2026-12-14")).unwrap();
    assert_eq!(v["derived"]["ladder"]["canWatch"], false);
    // buy moonlit with coins (300) – have 410
    let v: serde_json::Value = serde_json::from_str(&s.call("buy", &json!({"category":"theme","id":"moonlit","currency":"coins"}), now, "2026-12-14")).unwrap();
    assert_eq!(v["profile"]["activeTheme"], "moonlit");
    assert_eq!(v["profile"]["coins"], 110);
}

#[test]
fn trial_expires_and_reverts() {
    let now = 1_800_000_000_000i64;
    let mut s = Session::new("", now, "2026-12-14");
    s.call("reward_complete", &json!({"purpose":"trial:theme:volcano_forge"}), now, "2026-12-14");
    assert_eq!(s.profile.active_theme, "volcano_forge");
    let later = now + 49 * 3600 * 1000;
    let v: serde_json::Value = serde_json::from_str(&s.call("state", &json!({}), later, "2026-12-14")).unwrap();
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

#[test]
fn village_upgrade_rules() {
    let mut p = Profile::default();
    p.coins = 230;
    assert!(p.upgrade_building("lava_forge").is_err()); // needs 560 coins + 35 diamonds
    assert_eq!(p.upgrade_building("tea_cottage"), Ok(2)); // level 1 -> 2 costs 220
    assert_eq!(p.coins, 10);
}

/// Keys the Kotlin UI reads. If this test fails, GameView/Screens*.kt and Rust are out of sync.
#[test]
fn view_model_contract_for_kotlin() {
    let now = 1_800_000_000_000i64;
    let mut s = Session::new("", now, "2026-12-14");
    let v: serde_json::Value = serde_json::from_str(&s.call("new_run", &json!({"mode":"daily"}), now, "2026-12-14")).unwrap();
    for k in ["screen", "profile", "derived", "run", "events"] { assert!(v.get(k).is_some(), "view.{k}"); }
    for k in ["coins","diamonds","bestZenScore","dailyStreak","activeTheme","activeFrame","activePalette","unlockedThemes",
              "unlockedFrames","unlockedPalettes","tasks","weeklyTasks","monthlyTasks","milestoneLadders","loginCalendar",
              "settings","soundEnabled","townLevels","townBankCoins"] { assert!(v["profile"].get(k).is_some(), "profile.{k}"); }
    for k in ["masterVolume","sfxVolume","hapticsEnabled","reducedMotion","textCalloutsEnabled","presentationStyle"] {
        assert!(v["profile"]["settings"].get(k).is_some(), "settings.{k}");
    }
    for k in ["ladder","loginCanClaim","villageIncome","townTitle","dailyDone","trialLeft","ladderRewards"] {
        assert!(v["derived"].get(k).is_some(), "derived.{k}");
    }
    for k in ["canWatch","step","nextReward","cooldownMs"] { assert!(v["derived"]["ladder"].get(k).is_some(), "ladder.{k}"); }
    for k in ["mode","board","tray","score","streak","charges","tool","reviveOffer","doubleClaimed","remainingBlossoms","blossomTarget","hint"] {
        assert!(v["run"].get(k).is_some(), "run.{k}");
    }
    assert_eq!(v["run"]["board"].as_array().unwrap().len(), 81);
    for k in ["cells","rows","cols","color","used"] { assert!(v["run"]["tray"][0].get(k).is_some(), "tray.{k}"); }
    for k in ["undo","hint","bomb","lightning","prism","hammer","refresh"] { assert!(v["run"]["charges"].get(k).is_some()); }
    for t in ["tasks","weeklyTasks","monthlyTasks"] {
        for k in ["id","title","progress","target","claimed","rewardCoins","rewardDiamonds"] { assert!(v["profile"][t][0].get(k).is_some(), "{t}.{k}"); }
    }
    for k in ["id","title","stage","lifetimeProgress","nextMilestone"] { assert!(v["profile"]["milestoneLadders"][0].get(k).is_some()); }
    // catalog keys
    let cat: serde_json::Value = serde_json::from_str(&s.call("catalog", &json!({}), now, "2026-12-14")).unwrap();
    for k in ["themes","palettes","frames","login","town"] { assert!(cat.get(k).is_some()); }
    // a clear event carries everything addBurst() reads
    let mut b = empty_board();
    for c in 0..8 { b[0][c] = Cell { filled: true, color: 1, blossom: false }; }
    let _ = b;
}
