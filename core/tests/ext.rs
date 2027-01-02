use serde_json::{json, Value};
use sora_core::Session;

fn call(s: &mut Session, cmd: &str, a: Value) -> Value {
    serde_json::from_str(&s.call(cmd, &a, 1_000_000, "2026-12-21")).unwrap()
}

#[test]
fn table_games_play_through_the_command_api() {
    for game in sora_core::games::table::GAMES.iter().copied() {
        let mut s = Session::new("", 1_000_000, "2026-12-21");
        let o = call(
            &mut s,
            "tb_new",
            json!({"slot":"local","game":game,"vseat":0,
            "cfg":{"seats":if ["carrom", "golf", "hockey", "pool", "sumo", "sumocarrom"].contains(&game) { 2 } else { 3 },"mode":if game == "isto" { "ashta" } else { "classic" },"seed":7}}),
        );
        assert_eq!(o["tb"]["ok"], true, "{game}: {o}");
        assert!(o["tb"]["rules"].as_array().unwrap().len() > 2);
        let mut steps = 0;
        // Air Hockey runs in real time: two bots play it frame by frame
        if game == "sumo" {
            for _ in 0..60 * 400 {
                let v: Value = serde_json::from_str(&s.sim_step(
                    "sumo",
                    0.016,
                    r#"{"slot":"local","gone":[0]}"#,
                ))
                .unwrap();
                if v["over"] == true {
                    break;
                }
            }
        }
        if game == "hockey" {
            for _ in 0..60 * 900 {
                let v: Value = serde_json::from_str(&s.sim_step(
                    "hockey",
                    0.016,
                    r#"{"slot":"local","gone":[0,1]}"#,
                ))
                .unwrap();
                if v["over"] == true {
                    break;
                }
            }
        }
        loop {
            let o = call(&mut s, "tb_ai", json!({"slot":"local","level":2,"vseat":0}));
            steps += 1;
            if !o["tb"]["ok"].as_bool().unwrap() || steps > 20000 {
                break;
            }
            if !o["tb"]["winner"].is_null() {
                break;
            }
        }
        let v = call(&mut s, "tb_view", json!({"slot":"local","vseat":0}));
        assert!(
            !v["tb"]["winner"].is_null() || v["tb"]["view"]["draw"] == true,
            "{game} did not finish"
        );
        let d = call(
            &mut s,
            "tb_done",
            json!({"slot":"local","seat":0,"kind":"ai","level":2}),
        );
        assert_eq!(d["tb"]["ok"], true);
        let d2 = call(
            &mut s,
            "tb_done",
            json!({"slot":"local","seat":0,"kind":"ai","level":2}),
        );
        assert_eq!(d2["tb"]["dup"], true);
        let g = call(&mut s, "tb_geom", json!({"game":game}));
        assert_eq!(g["tb"]["ok"], true);
    }
}

#[test]
fn missions_claim_all_and_daily() {
    let mut s = Session::new("", 1_000_000, "2026-12-21");
    call(
        &mut s,
        "tb_new",
        json!({"slot":"a","game":"snl","vseat":0,"cfg":{"seats":2,"seed":3}}),
    );
    loop {
        let o = call(&mut s, "tb_ai", json!({"slot":"a","level":1}));
        if !o["tb"]["ok"].as_bool().unwrap() || !o["tb"]["winner"].is_null() {
            break;
        }
    }
    let w = call(&mut s, "tb_view", json!({"slot":"a"}))["tb"]["winner"]
        .as_u64()
        .unwrap();
    call(
        &mut s,
        "tb_done",
        json!({"slot":"a","seat":w,"kind":"room"}),
    );
    let c = call(&mut s, "gm_claim", json!({"game":"all"}));
    assert!(c["gm"]["claimed"].as_i64().unwrap() >= 1, "{c}");
    let again = call(&mut s, "gm_claim", json!({"game":"all"}));
    assert_eq!(again["gm"]["claimed"], 0);
    let st = call(&mut s, "state", json!({}));
    assert_eq!(
        st["x"]["gm"]["daily"].as_array().unwrap().len(),
        sora_core::gmissions::GAMES.len()
    );
}

#[test]
fn bottle_and_gravity_runs() {
    let mut s = Session::new("", 1_000_000, "2026-12-21");
    let o = call(&mut s, "bf_new", json!({"cfg":{"mode":"endless","seed":5}}));
    assert_eq!(o["bf"]["ok"], true, "{o}");
    let v: Value = serde_json::from_str(&s.sim_step("bottle", 0.016, "")).unwrap();
    assert!(v["state"].is_string());
    let f = call(&mut s, "bf_finish", json!({}));
    assert_eq!(f["bf"]["ok"], true);
    let o = call(&mut s, "gf_new", json!({"cfg":{"mode":"endless","seed":5}}));
    assert_eq!(o["gf"]["ok"], true, "{o}");
    for _ in 0..120 {
        s.sim_step(
            "gravity",
            0.016,
            "{\"tap\":false,\"target_y\":5,\"skill\":false}",
        );
    }
    let f = call(&mut s, "gf_finish", json!({}));
    assert_eq!(f["gf"]["ok"], true);
    let cat = call(&mut s, "x_catalog", json!({}));
    assert!(
        cat["xcat"]["table"]["items"].as_array().unwrap().len()
            == sora_core::games::table::GAMES.len() * 15
    );
    // saves round trip
    let t = s.save_x("table");
    assert!(!s.load_x("table", &t));
}

#[test]
fn runner_run_shop_and_revive_ad() {
    let mut s = Session::new("", 1_000_000, "2026-12-23");
    let call = |s: &mut Session, c: &str, a: Value| -> Value {
        serde_json::from_str(&s.call(c, &a, 1_000_000, "2026-12-23")).unwrap()
    };
    let out = call(&mut s, "rn_new", json!({"mode": "endless"}));
    assert_eq!(out["rn"]["ok"], true);
    let mut over = false;
    for _ in 0..6000 {
        let v: Value = serde_json::from_str(&s.sim_step("runner", 0.05, "{}")).unwrap();
        if v["over"] == true {
            over = true;
            break;
        }
    }
    assert!(over, "standing still must end the run");
    // no reward without a requested ad
    call(&mut s, "reward_complete", json!({"purpose": "rn_revive"}));
    let v: Value = serde_json::from_str(&s.sim_step("runner", 0.0, "{}")).unwrap();
    assert_eq!(v["over"], true);
    call(&mut s, "rn_revive", json!({}));
    call(&mut s, "reward_complete", json!({"purpose": "rn_revive"}));
    let v: Value = serde_json::from_str(&s.sim_step("runner", 0.0, "{}")).unwrap();
    assert_eq!(v["over"], false);
    let fin = call(&mut s, "rn_finish", json!({}));
    assert!(fin["rn"]["last"]["dist"].as_i64().unwrap() > 0);
    assert_eq!(fin["view"]["x"]["rsave"]["runs"], 1);
    // buying without money fails, legendary never sells for coins
    let buy = call(&mut s, "rn_buy", json!({"kind": "skin", "id": "v_suvarna"}));
    assert_eq!(buy["rn"]["ok"], false);
    s.profile.coins = 1_000;
    let buy = call(&mut s, "rn_buy", json!({"kind": "skill", "id": "grip"}));
    assert_eq!(buy["rn"]["ok"], true);
    assert_eq!(s.profile.coins, 700);
    let saved = s.save_x("runner");
    let mut again = Session::new("", 1_000_000, "2026-12-23");
    again.load_x("runner", &saved);
    assert_eq!(again.save_x("runner"), saved);
}

#[test]
fn runner_events_are_sent_once_and_new_items_need_payment() {
    let mut s = Session::new("", 1_000_000, "2026-12-24");
    let buy = call(&mut s, "rn_buy", json!({"kind":"gear","id":"t_wings"}));
    assert_eq!(buy["rn"]["ok"], false, "no diamonds, no cape");
    let pet = call(&mut s, "rn_equip", json!({"kind":"pet","id":"pet_parrot"}));
    assert_eq!(pet["rn"]["ok"], false, "unowned pet");
    call(&mut s, "rn_new", json!({"mode":"endless"}));
    let jumped = |v: String| {
        let v: Value = serde_json::from_str(&v).unwrap();
        v["ev"].as_array().unwrap().iter().any(|e| e == "jump")
    };
    assert!(jumped(s.sim_step("runner", 0.02, r#"{"a":["up"]}"#)));
    assert!(!jumped(s.sim_step("runner", 0.02, "{}")));
}

#[test]
fn combat_arena_flow_save_and_rewards() {
    let mut s = Session::new("", 1_000, "2026-12-24");
    let call = |s: &mut Session, c: &str, a: serde_json::Value| -> serde_json::Value {
        serde_json::from_str(&s.call(c, &a, 2_000, "2026-12-24")).unwrap()
    };
    let cat = call(&mut s, "x_catalog", serde_json::json!({}));
    assert!(cat["xcat"]["combat"]["weapons"].as_array().unwrap().len() >= 7);
    let out = call(&mut s, "cb_new", serde_json::json!({}));
    assert_eq!(out["cb"]["map"]["id"], "harbor");
    let v: serde_json::Value =
        serde_json::from_str(&s.sim_step("combat", 0.016, "{\"mx\":1,\"fire\":true}")).unwrap();
    assert!(v["f"].as_array().unwrap().len() == 8);
    // leaving early pays nothing and records nothing
    let before = s.profile.coins;
    let out = call(&mut s, "cb_finish", serde_json::json!({}));
    assert!(out["cb"]["last"].is_null());
    assert_eq!(s.profile.coins, before);
    // cannot buy without money, can change loadout, and it survives a reload
    let out = call(
        &mut s,
        "cb_buy",
        serde_json::json!({"kind":"skin","id":"s_surya"}),
    );
    assert_eq!(out["cb"]["ok"], false);
    call(
        &mut s,
        "cb_equip",
        serde_json::json!({"kind":"primary","id":"sniper"}),
    );
    call(
        &mut s,
        "cb_settings",
        serde_json::json!({"mode":"br","difficulty":9}),
    );
    let saved = s.save_x("combat");
    let mut t = Session::new("", 1_000, "2026-12-24");
    assert!(!t.load_x("combat", &saved));
    assert_eq!(t.save_x("combat"), saved);
    assert!(saved.contains("\"sniper\"") && saved.contains("\"difficulty\":2"));
}

#[test]
fn combat_room_match_runs_and_pays_nothing() {
    let mut s = Session::new("", 1_000_000, "2026-12-26");
    let guests = serde_json::json!([{"name": "Ravi", "lo": {"primary": "smg", "skin": "s_cadet"}}]);
    let out = call(
        &mut s,
        "cb_room_new",
        serde_json::json!({"mode": "tdm", "name": "Host", "guests": guests}),
    );
    assert_eq!(out["cb"]["ok"], true);
    assert_eq!(out["cb"]["names"][1], "Ravi");
    let arg = serde_json::json!({"all": true, "r": [{"i": 1, "mx": 1.0}]}).to_string();
    let view: Value = serde_json::from_str(&s.sim_step("combat", 33.0, &arg)).unwrap();
    assert_eq!(view["vs"][0][0], 1);
    assert_eq!(view["vs"][0][1]["you"], 1);
    let coins = call(&mut s, "cb_finish", serde_json::json!({}));
    assert!(coins["cb"]["last"].is_null());
}

#[test]
fn combat_buttons_can_be_moved_and_saved() {
    let mut s = Session::new("", 1_000_000, "2026-12-27");
    call(
        &mut s,
        "cb_settings",
        serde_json::json!({"pad": "fire", "x": 500, "y": 5000}),
    );
    call(
        &mut s,
        "cb_settings",
        serde_json::json!({"pad": "nonsense", "x": 1, "y": 1}),
    );
    let saved = s.save_x("combat");
    assert!(saved.contains("\"fire\":[500,1000]") && !saved.contains("nonsense"));
    call(
        &mut s,
        "cb_settings",
        serde_json::json!({"layout_reset": true}),
    );
    assert!(s.save_x("combat").contains("\"layout\":{}"));
}

#[test]
fn game_wallets_are_funded_by_ads_exchanged_and_spent() {
    let mut s = Session::new("", 1_000_000, "2026-12-21");
    let o = call(&mut s, "request_ad", json!({"purpose":"gc_runner"}));
    assert_eq!(o["walletRates"]["runner"], 8);
    let o = call(&mut s, "reward_complete", json!({"purpose":"gc_runner"}));
    assert_eq!(o["profile"]["gameCoins"]["runner"], 320, "{}", o["profile"]);
    assert_eq!(o["profile"]["coins"], 120);
    // the same cooldown covers every coin ad
    call(&mut s, "request_ad", json!({"purpose":"gc_aero"}));
    let o = call(&mut s, "reward_complete", json!({"purpose":"gc_aero"}));
    assert!(o["profile"]["gameCoins"]["aero"].is_null());
    let o = call(
        &mut s,
        "wallet_convert",
        json!({"from":"runner","to":"main","amount":80}),
    );
    assert_eq!(o["profile"]["coins"], 130);
    assert_eq!(o["profile"]["gameCoins"]["runner"], 240);
}

#[test]
fn hint_is_offline_only_and_never_moves_the_pieces() {
    let mut s = Session::new("", 1_000_000, "2026-12-21");
    for g in ["gomoku", "dots", "memory", "checkers", "mancala"] {
        for slot in ["local", "room"] {
            let cfg = json!({"seats": 2, "seed": 7});
            let new = call(
                &mut s,
                "tb_new",
                json!({"slot": slot, "game": g, "cfg": cfg}),
            );
            assert_eq!(new["tb"]["ok"], true, "{g}");
            let h = call(&mut s, "tb_hint", json!({"slot": slot, "seat": 0}));
            assert_eq!(h["tb"]["ok"], slot == "local", "{g} {slot}");
            let after = call(&mut s, "tb_view", json!({"slot": slot}));
            assert_eq!(after["tb"]["view"], new["tb"]["view"], "{g}");
            // only the seat to move may ask
            let other = call(&mut s, "tb_hint", json!({"slot": slot, "seat": 1}));
            assert_eq!(other["tb"]["ok"], false, "{g}");
        }
    }
}

#[test]
fn sudoku_daily_is_fixed_by_date_and_has_no_free_hint() {
    let mut s = Session::new("", 1_000_000, "2026-12-21");
    let new = |s: &mut Session, seed: u32, daily: bool| {
        let cfg = json!({"seats": 1, "seed": seed, "opts": {"daily": daily}});
        call(
            s,
            "tb_new",
            json!({"slot": "local", "game": "sudoku", "cfg": cfg}),
        )["tb"]["view"]["given"]
            .clone()
    };
    assert_eq!(new(&mut s, 1, true), new(&mut s, 2, true));
    assert_ne!(new(&mut s, 1, false), new(&mut s, 2, false));
    let h = call(&mut s, "tb_hint", json!({"slot": "local", "seat": 0}));
    assert_eq!(h["tb"]["ok"], false);
}

fn events(o: &Value, kind: &str) -> usize {
    o["events"]
        .as_array()
        .map_or(0, |l| l.iter().filter(|e| e["t"] == kind).count())
}

#[test]
fn a_rewarded_ad_adds_a_table_hint_only_once_per_request() {
    let mut s = Session::new("", 1_000_000, "2026-12-21");
    // no match running: nothing to reward, so no ad is offered
    let o = call(&mut s, "request_ad", json!({"purpose": "tb_hint"}));
    assert_eq!(events(&o, "ad_request"), 0);
    for (game, free) in [("gomoku", 1), ("sudoku", 3), ("wordsearch", 3)] {
        let cfg = json!({"seats": 1 + u64::from(game == "gomoku"), "seed": 3});
        call(
            &mut s,
            "tb_new",
            json!({"slot": "local", "game": game, "cfg": cfg}),
        );
        let hint = |s: &mut Session| {
            if game == "gomoku" {
                call(s, "tb_hint", json!({"slot": "local", "seat": 0}))
            } else {
                call(
                    s,
                    "tb_act",
                    json!({"slot": "local", "seat": 0, "a": {"t": "hint", "i": 0}}),
                )
            }
        };
        let mut used = 0;
        while hint(&mut s)["tb"]["ok"] == true {
            used += 1;
            assert!(used <= free, "{game}");
        }
        assert_eq!(used, free, "{game}");
        // every table answer carries the count the button shows
        let v = call(&mut s, "tb_view", json!({"slot": "local"}));
        assert_eq!(v["tb"]["hints"], 0, "{game}");
        // without a request the reward is ignored
        let o = call(&mut s, "reward_complete", json!({"purpose": "tb_hint"}));
        assert_eq!(o["tbHints"], 0);
        let o = call(&mut s, "request_ad", json!({"purpose": "tb_hint"}));
        assert_eq!(events(&o, "ad_request"), 1);
        let o = call(&mut s, "reward_complete", json!({"purpose": "tb_hint"}));
        assert_eq!(o["tbHints"], free, "{game}");
        let o = call(&mut s, "reward_complete", json!({"purpose": "tb_hint"}));
        assert_eq!(o["tbHints"], free, "{game}");
        assert_eq!(hint(&mut s)["tb"]["ok"], true, "{game}");
    }
}

#[test]
fn an_interstitial_shows_only_after_a_finished_table_match() {
    let mut s = Session::new("", 1_000_000, "2026-12-21");
    let new = |s: &mut Session| {
        call(
            s,
            "tb_new",
            json!({"slot": "local", "game": "gomoku", "cfg": {"seats": 2, "seed": 1}}),
        )
    };
    new(&mut s);
    // leaving a running match shows nothing
    assert_eq!(events(&new(&mut s), "interstitial"), 0);
    for _ in 0..400 {
        let o = call(&mut s, "tb_ai", json!({"slot": "local", "level": 1}));
        if o["tb"]["turn"].is_null() {
            break;
        }
    }
    assert_eq!(events(&new(&mut s), "interstitial"), 1);
    for _ in 0..400 {
        let o = call(&mut s, "tb_ai", json!({"slot": "local", "level": 1}));
        if o["tb"]["turn"].is_null() {
            break;
        }
    }
    // not again inside 15 minutes
    let o = call(&mut s, "tb_drop", json!({"slot": "local"}));
    assert_eq!(events(&o, "interstitial"), 0);
}

/// One bad number in a planet entry once turned every later orbit into NaN and the whole
/// solar system vanished from the home screen. Orbit and size come from `ramMb`.
#[test]
fn every_board_planet_has_a_positive_weight() {
    let path = concat!(
        env!("CARGO_MANIFEST_DIR"),
        "/../app/src/main/java/com/sorastone/game/SpaceBoardPlanets.kt"
    );
    let text = std::fs::read_to_string(path).unwrap();
    let mut planets = 0;
    // the line after the names: icon, colour, accent, inclination, node, ramMb, sky…
    for line in text.lines().filter(|l| l.trim_start().starts_with('"')) {
        let parts: Vec<&str> = line.split(',').map(str::trim).collect();
        if parts.len() < 6 || !parts[1].starts_with("0x") {
            continue;
        }
        let ram: f32 = parts[5].trim_end_matches('f').parse().unwrap();
        assert!(ram > 0.0 && ram < 500.0, "{line}");
        planets += 1;
    }
    let boards = text.matches("\n        board(").count();
    assert_eq!(planets, boards);
    assert!(planets >= 9);
}

/// The pool screen's own path through the session: every mode starts, gives a hint and replays.
#[test]
fn pool_modes_start_hint_and_replay() {
    let mut s = Session::new("", 1_000_000, "2026-12-21");
    for mode in ["eight", "nine", "snooker", "sixred"] {
        let o = call(
            &mut s,
            "tb_new",
            json!({"slot": "local", "game": "pool", "level": 1, "human": 0,
                   "cfg": {"seats": 2, "mode": mode, "seed": 5, "opts": {"boards": 3, "guide": true}}}),
        );
        assert_eq!(o["tb"]["view"]["mode"], mode, "{o}");
        let h = call(
            &mut s,
            "tb_hint",
            json!({"slot": "local", "seat": 0, "vseat": 0}),
        );
        assert_eq!(h["tb"]["a"]["t"], "shoot", "{h}");
        let mut a = h["tb"]["a"].clone();
        if a["p"].as_f64().unwrap() < 0.02 {
            a["p"] = json!(0.5);
        }
        let o = call(
            &mut s,
            "tb_act",
            json!({"slot": "local", "seat": 0, "vseat": 0, "a": a}),
        );
        assert_eq!(o["tb"]["ev"][0]["e"], "shot", "{mode}");
        call(&mut s, "tb_drop", json!({"slot": "local"}));
    }
}
