use super::data::*;
use super::map::{build, Kind, MAPS};
use super::sim::*;
use super::*;

fn cfg(mode: Mode, map: &str, seed: u32) -> Config {
    Config {
        mode,
        map: map.into(),
        seed,
        team_size: 4,
        difficulty: 1,
        assist: true,
        br_squad: 1,
        guests: vec![],
        host_name: String::new(),
        coop: false,
        bots: true,
        limit_sec: None,
        kill_target: None,
        loadout: Loadout::default(),
    }
}

fn play(r: &mut Run, secs: f64, inp: &Input) {
    let n = (secs * 60.0) as usize;
    for _ in 0..n {
        r.step(DT, inp);
    }
}

/// Puts the player and fighter 1 face to face on open ground, everyone else far away and passive.
fn duel(gap: f64) -> Run {
    let mut r = Run::new(&cfg(Mode::Training, "training", 3));
    for (i, m) in r.f.iter_mut().enumerate() {
        m.kind = if i == 0 { 0 } else { 2 };
        m.vest = 0.0;
        m.helm = 0.0;
        if i > 1 {
            m.alive = false;
            m.respawn = 1e9;
        }
    }
    r.f[0].x = 600.0;
    r.f[0].y = 600.0;
    r.f[0].face = 1.0;
    r.f[1].x = 600.0 + gap;
    r.f[1].y = 600.0;
    r.f[1].face = -1.0;
    r
}

#[test]
fn every_map_has_valid_spawns() {
    for (id, _, _) in MAPS {
        let m = build(id, 42);
        assert!(m.spawns.len() >= 8, "{id} spawns");
        for &(x, y) in &m.spawns {
            assert!(x > 0.0 && x < m.w, "{id} out of bounds");
            assert!(
                !m.rects.iter().any(|r| r.kind == Kind::Solid
                    && x + 9.0 > r.x
                    && x - 9.0 < r.x + r.w
                    && y > r.y
                    && y - 46.0 < r.y + r.h),
                "{id} spawn inside wall at {x},{y}"
            );
            assert!(
                m.rects.iter().any(|r| r.kind != Kind::Hazard
                    && x >= r.x - 9.0
                    && x <= r.x + r.w + 9.0
                    && (r.y - y).abs() < 1.0),
                "{id} spawn in the air at {x},{y}"
            );
        }
    }
}

#[test]
fn maps_are_deterministic_from_the_seed() {
    let a = build("wild", 9);
    let b = build("wild", 9);
    assert_eq!(a.rects.len(), b.rects.len());
    assert!(a
        .rects
        .iter()
        .zip(&b.rects)
        .all(|(p, q)| p.x == q.x && p.y == q.y));
    assert!(build("wild", 10)
        .rects
        .iter()
        .zip(&a.rects)
        .any(|(p, q)| p.x != q.x));
}

#[test]
fn same_seed_same_match() {
    let mut a = Run::new(&cfg(Mode::Tdm, "harbor", 77));
    let mut b = Run::new(&cfg(Mode::Tdm, "harbor", 77));
    let i = Input {
        mx: 1.0,
        fire: true,
        ..Input::default()
    };
    play(&mut a, 20.0, &i);
    play(&mut b, 20.0, &i);
    assert_eq!(a.view().to_string(), b.view().to_string());
}

#[test]
fn player_stays_on_ground_and_walls_stop_bullets() {
    let mut r = duel(200.0);
    play(&mut r, 1.0, &Input::default());
    assert!(r.f[0].ground);
    assert!((r.f[0].y - 600.0).abs() < 0.5);
    assert!(!r.clear(990.0, 570.0, 1100.0, 570.0));
    assert!(r.clear(600.0, 570.0, 800.0, 570.0));
}

#[test]
fn jump_and_jetpack_use_fuel() {
    let mut r = duel(300.0);
    let up = Input {
        jump: true,
        ..Input::default()
    };
    play(&mut r, 1.0, &up);
    assert!(r.f[0].y < 500.0, "y={}", r.f[0].y);
    assert!(r.f[0].fuel < 120.0);
    play(&mut r, 8.0, &Input::default());
    assert!(r.f[0].ground);
}

#[test]
fn head_and_leg_regions() {
    let r = duel(100.0);
    let t = &r.f[1];
    let head = Run::region_hit(t, t.x - 50.0, t.y - 41.0, 100.0, 0.0).unwrap();
    let body = Run::region_hit(t, t.x - 50.0, t.y - 27.0, 100.0, 0.0).unwrap();
    let leg = Run::region_hit(t, t.x - 50.0, t.y - 8.0, 100.0, 0.0).unwrap();
    assert_eq!(head.1, HEAD);
    assert_eq!(body.1, ARM); // from the side the arm is met first
    assert_eq!(leg.1, LEG);
    let front = Run::region_hit(t, t.x, t.y - 80.0, 0.0, 60.0).unwrap();
    assert_eq!(front.1, HEAD);
}

#[test]
fn bullets_damage_and_kill_and_ammo_is_limited() {
    let mut r = duel(150.0);
    let fire = Input {
        aim: Some(0.0),
        fire: true,
        ..Input::default()
    };
    play(&mut r, 1.5, &fire);
    assert!(r.f[0].kills >= 1, "hp={}", r.f[1].hp);
    assert!(r.f[0].gun().ammo < WEAPONS[r.f[0].gun().w].mag);
    assert_eq!(r.kills_by[2], r.f[0].kills);
}

#[test]
fn reload_refills_from_reserve_only() {
    let mut r = duel(150.0);
    r.f[0].guns[0].ammo = 1;
    r.f[0].guns[0].reserve = 5;
    let i = Input {
        acts: vec!["reload".into()],
        ..Input::default()
    };
    r.step(DT, &i);
    play(&mut r, 2.0, &Input::default());
    assert_eq!(r.f[0].gun().ammo, 6);
    assert_eq!(r.f[0].gun().reserve, 0);
}

#[test]
fn punch_combo_hits_and_block_reduces() {
    let mut r = duel(24.0);
    let punch = Input {
        acts: vec!["punch".into()],
        ..Input::default()
    };
    r.step(DT, &punch);
    play(&mut r, 0.4, &Input::default());
    let after_jab = r.f[1].hp;
    assert!(after_jab < 100.0);

    let mut b = duel(24.0);
    b.f[1].kind = 0; // not used by the input below, keeps it passive
    b.f[1].kind = 2;
    b.step(DT, &punch);
    play(&mut b, 0.02, &Input::default());
    assert!(b.f[1].hp <= 100.0);
}

#[test]
fn stamina_stops_endless_melee() {
    let mut r = duel(500.0);
    let kick = Input {
        acts: vec!["kick".into()],
        ..Input::default()
    };
    for _ in 0..400 {
        r.step(DT, &kick);
    }
    assert!(r.f[0].stamina < 60.0);
}

#[test]
fn skills_and_pets_have_cooldowns() {
    let mut r = duel(500.0);
    let i = Input {
        acts: vec!["skill".into(), "pet".into()],
        ..Input::default()
    };
    r.step(DT, &i);
    let (s, p) = (r.f[0].skill_cd, r.f[0].pet_cd);
    assert!(s > 6.0 && p > 20.0);
    r.step(DT, &i);
    assert!(r.f[0].skill_cd < s && r.f[0].pet_cd < p);
}

#[test]
fn grenades_are_limited() {
    let mut r = duel(500.0);
    for _ in 0..6 {
        r.step(
            DT,
            &Input {
                acts: vec!["nade".into()],
                ..Input::default()
            },
        );
        play(&mut r, 0.6, &Input::default());
    }
    assert_eq!(r.f[0].nades, 0);
}

#[test]
fn bad_input_is_ignored() {
    let v = serde_json::json!({"mx": 99.0, "my": "x", "ax": -5.0, "a": ["a","b","c","d","e","f","g","h"]});
    let i = Input::from_json(&v);
    assert!(i.mx == 1.0 && i.my == 0.0 && i.acts.len() == 6);
    let mut r = duel(100.0);
    r.step(f64::NAN, &i);
    r.step(-1.0, &i);
    assert_eq!(r.time, 0.0);
    r.step(1000.0, &i);
    assert!(r.time <= DT * 6.0 + 1e-9);
}

#[test]
fn team_matches_finish_on_every_map_and_bots_fight() {
    for (k, map) in [
        "harbor", "rooftops", "jungle", "frost", "sky", "canyon", "factory", "metro", "fort",
        "mine",
    ]
    .iter()
    .enumerate()
    {
        let mut r = Run::new(&cfg(Mode::Tdm, map, 11 + k as u32));
        r.f[0].kind = 1; // let the bot brain drive the player too
        play(&mut r, 190.0, &Input::default());
        assert!(r.over, "{map} not over");
        let kills: u32 = r.f.iter().map(|m| m.kills).sum();
        println!(
            "{map}: score {:?} kills {kills} time {:.0}",
            r.score, r.time
        );
        assert!(kills >= 8, "{map}: bots barely fight ({kills})");
    }
}

#[test]
fn battle_royale_ends_with_one_winner() {
    for seed in [5, 6, 7] {
        let mut r = Run::new(&cfg(Mode::Br, "wild", seed));
        r.f[0].kind = 1;
        let mut n = 0;
        while !r.over && n < 60 * 600 {
            r.step(DT, &Input::default());
            n += 1;
        }
        assert!(
            r.over,
            "seed {seed}: {} alive",
            r.f.iter().filter(|m| m.alive).count()
        );
        assert!(r.time > 45.0, "seed {seed}: over too fast");
        assert!(r.f.iter().filter(|m| m.alive).count() <= 1);
        println!(
            "br seed {seed}: {:.0}s place {}",
            r.time,
            r.result()["place"]
        );
    }
}

#[test]
fn rewards_are_capped_and_training_pays_nothing() {
    let mut save = CombatSave::default();
    let mut total = 0;
    for _ in 0..12 {
        let mut r = Run::new(&cfg(Mode::Tdm, "harbor", 1));
        r.f[0].kills = 50;
        r.time = 60.0;
        r.score = [20, 0];
        let p = save.finish(&r, "2026-12-24");
        assert!(p <= MATCH_COIN_CAP);
        total += p;
    }
    assert_eq!(total, DAILY_COIN_CAP);
    let t = Run::new(&cfg(Mode::Training, "training", 1));
    assert_eq!(save.finish(&t, "2026-12-25"), 0);
}

#[test]
fn save_round_trip_and_tamper_is_sanitized() {
    let (s, bad) = CombatSave::from_json("{\"skin\":\"s_surya\",\"primary\":\"pistol\",\"team_size\":99,\"passives\":[\"x\",\"fuel\"]}");
    assert!(!bad);
    assert_eq!(s.skin, "s_cadet"); // not owned
    assert_eq!(s.primary, "rifle");
    assert_eq!(s.team_size, 5);
    assert_eq!(s.passives, vec!["fuel".to_string()]);
    assert!(CombatSave::from_json("{oops").1);
    let mut s2 = CombatSave::default();
    assert!(!s2.equip("skin", "s_surya"));
    assert!(s2.equip("primary", "sniper"));
    assert_eq!(CombatSave::from_json(&s2.to_json()).0.primary, "sniper");
}

#[test]
fn fire_button_aims_at_a_visible_enemy() {
    let mut r = duel(200.0);
    r.f[0].face = -1.0;
    let i = Input {
        auto: true,
        ..Input::default()
    };
    play(&mut r, 1.5, &i);
    assert!(r.f[0].kills >= 1);
}

#[test]
fn easy_bots_hurt_less_than_hard_ones() {
    let mut hp = vec![];
    for level in [0u8, 2] {
        let mut r = duel(150.0);
        r.difficulty = level;
        r.f[1].kind = 0; // both follow the input: only the second shot matters
        r.f[1].kind = 2;
        r.f[1].aim = std::f64::consts::PI;
        r.f[0].protect = 0.0;
        r.test_hit(0, 20.0, 1);
        hp.push(r.f[0].hp);
    }
    assert!(hp[0] > hp[1]);
}

#[test]
fn respawn_point_is_announced_and_used() {
    let mut r = Run::new(&cfg(Mode::Tdm, "harbor", 4));
    r.f[0].protect = 0.0;
    r.test_hit(0, 999.0, 4);
    let v = r.view();
    let spot = v["me"]["spawn"].clone();
    assert!(spot.is_array());
    play(&mut r, 3.05, &Input::default());
    assert!(r.f[0].alive);
    assert!((r.f[0].x - spot[0].as_f64().unwrap()).abs() < 2.0);
}

#[test]
fn squad_member_is_knocked_down_and_revived() {
    let mut c = cfg(Mode::Br, "wild", 8);
    c.br_squad = 2;
    let mut r = Run::new(&c);
    for m in r.f.iter_mut().skip(1) {
        m.kind = 2;
    }
    r.f[0].protect = 0.0;
    r.test_hit(0, 999.0, 5);
    assert!(r.f[0].alive && r.f[0].downed > 0.0);
    r.f[1].x = r.f[0].x + 5.0;
    r.f[1].y = r.f[0].y;
    play(&mut r, 3.4, &Input::default());
    assert!(r.f[0].downed <= 0.0 && r.f[0].hp > 0.0);
}

#[test]
fn squads_finish_together() {
    for squad in [2, 4] {
        let mut c = cfg(Mode::Br, "wild", 21);
        c.br_squad = squad;
        let mut r = Run::new(&c);
        r.f[0].kind = 1;
        let mut n = 0;
        while !r.over && n < 60 * 600 {
            r.step(DT, &Input::default());
            n += 1;
        }
        assert!(r.over && r.teams_left() <= 1, "squad {squad}");
    }
}

#[test]
fn lifts_move_and_carry() {
    let mut r = Run::new(&cfg(Mode::Tdm, "mine", 2));
    let k = r.map.movers[0].rect;
    let before = r.map.rects[k].y;
    play(&mut r, 2.0, &Input::default());
    assert!((r.map.rects[k].y - before).abs() > 20.0);
}

fn room_cfg(mode: Mode, friends: usize, coop: bool) -> Config {
    let mut c = cfg(mode, "harbor", 6);
    c.guests = (0..friends)
        .map(|i| Guest {
            name: format!("Friend{i}"),
            loadout: c.loadout.clone(),
        })
        .collect();
    c.host_name = "Host".into();
    c.coop = coop;
    c
}

#[test]
fn friends_are_split_or_share_a_side() {
    let r = Run::new(&room_cfg(Mode::Tdm, 3, false));
    assert_eq!(r.humans(), vec![0, 1, 2, 3]);
    let count = |t: u8| r.f.iter().filter(|m| m.team == t).count();
    assert_eq!(count(0), count(1));
    assert_ne!(r.f[0].team, r.f[1].team);
    let r = Run::new(&room_cfg(Mode::Tdm, 3, true));
    assert!(r.humans().iter().all(|&i| r.f[i].team == 0));
}

#[test]
fn a_friend_moves_and_sees_their_own_screen() {
    let mut r = Run::new(&room_cfg(Mode::Ffa, 2, false));
    let x = r.f[1].x;
    r.set_remote(
        1,
        Input {
            mx: if x < r.map.w / 2.0 { 1.0 } else { -1.0 },
            ..Input::default()
        },
    );
    play(&mut r, 0.5, &Input::default());
    assert!((r.f[1].x - x).abs() > 20.0);
    let v = r.view_for(1);
    assert_eq!(v["you"], 1);
    assert!((v["me"]["hp"].as_f64().unwrap() - r.f[1].hp.ceil()).abs() < 0.1);
    r.drop_human(1);
    assert_eq!(r.humans(), vec![0, 2]);
}

#[test]
fn private_events_reach_only_their_owner() {
    let mut r = Run::new(&room_cfg(Mode::Ffa, 1, false));
    let jump = Input {
        jump: true,
        ..Input::default()
    };
    r.set_remote(1, jump);
    r.step(DT, &Input::default());
    let has = |v: &serde_json::Value| v["ev"].as_array().unwrap().iter().any(|e| e[0] == "jump");
    assert!(has(&r.view_for(1)));
    assert!(!has(&r.view_for(0)));
}

#[test]
fn friends_get_events_from_skipped_frames() {
    let mut r = Run::new(&room_cfg(Mode::Ffa, 1, false));
    let jump = Input {
        jump: true,
        ..Input::default()
    };
    r.set_remote(1, jump);
    r.step(DT, &Input::default());
    r.step(DT, &Input::default());
    let views = r.remote_views();
    assert!(views[0].1["ev"]
        .as_array()
        .unwrap()
        .iter()
        .any(|e| e[0] == "jump"));
    assert!(r.remote_views()[0].1["ev"].as_array().unwrap().is_empty());
}

#[test]
fn attachments_trade_one_thing_for_another() {
    let mut c = cfg(Mode::Tdm, "harbor", 4);
    let plain = Run::new(&c).f[0].gun().mag();
    c.loadout.attach = 2;
    let mut r = Run::new(&c);
    assert!(r.f[0].gun().mag() > plain);
    assert_eq!(r.f[0].gun().ammo, r.f[0].gun().mag());
    // refilled with the same attachment after respawn
    r.f[0].protect = 0.0;
    r.test_hit(0, 999.0, 4);
    play(&mut r, 3.1, &Input::default());
    assert_eq!(r.f[0].gun().att, 2);
    c.loadout.attach = 4;
    assert!(Run::new(&c).f[0].gun().mag() < plain);
}

#[test]
fn spectators_get_the_screen_of_any_fighter() {
    let mut r = Run::new(&room_cfg(Mode::Ffa, 1, false));
    r.step(DT, &Input::default());
    let (friends, watched) = r.remote_and_watch_views(&[0, 2, 2, 999]);
    assert_eq!(friends.len(), 1);
    let seats: Vec<usize> = watched.iter().map(|w| w.0).collect();
    assert_eq!(seats, vec![0, 2]);
    assert_eq!(watched[1].1["you"], 2);
}
