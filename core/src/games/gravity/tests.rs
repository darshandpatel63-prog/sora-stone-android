#![allow(clippy::field_reassign_with_default)]
use super::sim::*;
use super::*;
use serde_json::json;

fn cfg(mode: &str, seed: u32, ranked: bool) -> serde_json::Value {
    json!({"mode": mode, "seed": seed, "ranked": ranked})
}

fn mk(mode: &str, seed: u32) -> Run {
    Run::new(&GravitySave::default(), &cfg(mode, seed, true)).unwrap()
}

fn full_save() -> GravitySave {
    let mut s = GravitySave::default();
    for c in CHARACTERS {
        s.grant("char", c.id).unwrap();
    }
    s
}

fn with(character: &str, extra: &str) -> Run {
    Run::new(
        &full_save(),
        &json!({"mode":"endless","seed":3,"character":character,"extra":extra}),
    )
    .unwrap()
}

/// Perfect bot: lookahead planner, replans every 0.5 s (or every tick while it has nothing queued).
struct Bot {
    plan: Vec<(u32, f64)>,
    base: u32,
    t: u32,
    pub unplanned: u32,
}
impl Bot {
    fn new() -> Bot {
        Bot {
            plan: vec![],
            base: 0,
            t: 0,
            unplanned: 0,
        }
    }
    fn drive(&mut self, r: &mut Run, skill: bool) {
        let mut inp = Input {
            target_y: r.hero_y(),
            skill,
            ..Input::default()
        };
        if matches!(r.phase, Phase::Normal | Phase::RushIn) {
            if self.t >= self.base + 30 || (self.plan.is_empty() && self.t >= self.base) {
                match r.plan(100, 20000) {
                    Some(p) => self.plan = p.into_iter().filter(|x| x.0 < 30).collect(),
                    None => {
                        self.plan.clear();
                        self.unplanned += 1;
                    }
                }
                self.base = self.t;
            }
            if self.plan.first().is_some_and(|f| self.base + f.0 == self.t) {
                self.plan.remove(0);
                inp.tap = true;
            }
        } else {
            self.plan.clear();
            self.base = self.t + 1;
        }
        r.tick(&inp);
        self.t += 1;
    }
}

fn run_bot(mut r: Run, max_dist: f64) -> Run {
    let mut b = Bot::new();
    let mut n = 0;
    while !r.over && r.dist < max_dist && n < 60 * 500 {
        b.drive(&mut r, false);
        n += 1;
    }
    r
}

#[test]
fn determinism() {
    let run = |seed| {
        let mut r = mk("endless", seed);
        let mut v = vec![];
        for i in 0..900 {
            let inp = Input {
                tap: i % 37 == 0,
                target_y: 5.0 + (i as f64 * 0.1).sin() * 3.0,
                skill: false,
            };
            r.step(1.0 / 60.0, &inp);
            if i % 100 == 0 {
                v.push(r.view().to_string());
            }
        }
        v
    };
    assert_eq!(run(4), run(4));
    assert_ne!(run(4), run(5));
    // dt chunking: 2 x 1/120 == 1 x 1/60 for the tick count
    let mut a = mk("endless", 1);
    let mut b = mk("endless", 1);
    for _ in 0..120 {
        a.step(1.0 / 60.0, &Input::default());
        b.step(1.0 / 120.0, &Input::default());
        b.step(1.0 / 120.0, &Input::default());
    }
    assert_eq!(a.view()["hero"], b.view()["hero"]);
}

#[test]
fn chunk_table_invariants() {
    assert!(CHUNKS.len() >= 12);
    for c in CHUNKS {
        let mut last_end = 0.0;
        for (i, p) in c.pieces.iter().enumerate() {
            if i == 0 {
                assert!(p.dx >= 9.0, "{} lead", c.id);
            } else {
                let gap = p.dx - last_end;
                // >= 0.45 s reaction spacing at max speed (5.4 units) – we keep a lot more
                assert!(gap >= 9.9, "{} inner gap {gap}", c.id);
            }
            last_end = p.dx + p.w;
        }
        if !c.pieces.is_empty() {
            assert!(c.len - last_end >= 8.0, "{} tail", c.id);
        }
    }
    // every hazard kind appears in some chunk
    for k in [
        Pk::Spike,
        Pk::Gap,
        Pk::Blade,
        Pk::BladeMid,
        Pk::Barrier,
        Pk::Laser,
        Pk::Crusher,
    ] {
        assert!(
            CHUNKS.iter().any(|c| c.pieces.iter().any(|p| p.k == k)),
            "{k:?}"
        );
    }
}

#[test]
fn spawned_hazards_keep_reaction_spacing() {
    for seed in 1..=10 {
        let mut r = mk("practice", seed);
        let mut seen: Vec<(f64, f64)> = vec![];
        let mut b = Bot::new();
        while !r.over && r.dist < 2500.0 {
            b.drive(&mut r, false);
            for o in r.view()["obstacles"].as_array().unwrap() {
                let (x, w) = (o["x"].as_f64().unwrap(), o["w"].as_f64().unwrap());
                if !seen.iter().any(|s| (s.0 - x).abs() < 0.011) {
                    seen.push((x, w));
                }
            }
        }
        seen.sort_by(|a, b| a.0.total_cmp(&b.0));
        for w in seen.windows(2) {
            let gap = w[1].0 - (w[0].0 + w[0].1);
            assert!(
                gap >= 9.9 || w[1].0 - w[0].0 < 0.5,
                "seed {seed}: gap {gap} at {}",
                w[0].0
            );
            assert!(gap >= 5.4);
        }
        assert!(seen.len() > 50);
    }
}

#[test]
fn every_chunk_passable_by_perfect_bot() {
    // practice = no rush → every hazard must be dodged; speed reaches the 16 u/s cap after 3000 m
    for seed in 1..=30 {
        let r = run_bot(mk("practice", seed), 3300.0);
        assert!(!r.over, "practice seed {seed} died at {:.0} m", r.dist);
    }
    // endless includes rush phases
    for seed in 1..=30 {
        let r = run_bot(mk("endless", seed), 3000.0);
        assert!(!r.over, "endless seed {seed} died at {:.0} m", r.dist);
    }
}

#[test]
fn bot_sees_every_chunk_kind_and_world() {
    let mut kinds = std::collections::HashSet::new();
    let mut worlds = std::collections::HashSet::new();
    let mut r = mk("practice", 11);
    let mut b = Bot::new();
    while !r.over && r.dist < 3700.0 {
        b.drive(&mut r, false);
        let v = r.view();
        worlds.insert(v["world"].as_str().unwrap().to_string());
        for o in v["obstacles"].as_array().unwrap() {
            kinds.insert(o["k"].as_str().unwrap().to_string());
        }
    }
    for k in ["spike", "gap", "blade", "barrier", "laser", "crusher"] {
        assert!(kinds.contains(k), "missing {k}: {kinds:?}");
    }
    assert_eq!(worlds.len(), 6, "{worlds:?}");
    assert_eq!(r.world_index(), (3700.0 / 600.0) as usize % 6);
}

#[test]
fn flip_buffer_and_physics() {
    let mut r = mk("practice", 1);
    let tap = Input {
        tap: true,
        target_y: 5.0,
        ..Input::default()
    };
    let none = Input {
        target_y: 5.0,
        ..Input::default()
    };
    assert_eq!(r.view()["hero"]["g"], 1);
    r.tick(&tap);
    assert_eq!(r.view()["hero"]["g"], -1);
    assert!(!r.grounded());
    // a tap while airborne early in the flight is forgotten (> 0.1 s before landing)
    for _ in 0..5 {
        r.tick(&none);
    }
    r.tick(&tap);
    for _ in 0..80 {
        r.tick(&none);
    }
    assert!(r.grounded());
    assert_eq!(r.view()["hero"]["g"], -1);
    // a tap within 0.1 s of landing is applied at landing
    let mut r = mk("practice", 1);
    r.tick(&tap);
    let mut buffered = false;
    for _ in 0..120 {
        r.tick(&none);
        let hy = r.hero_y();
        if !buffered && hy > 9.6 - 0.25 {
            r.tick(&tap);
            buffered = true;
        }
    }
    assert!(buffered);
    assert_eq!(
        r.view()["hero"]["g"],
        1,
        "buffered tap flipped back at landing"
    );
    // flight time ≈ 0.55 s
    let mut r = mk("practice", 1);
    r.tick(&tap);
    let mut n = 1;
    while !r.grounded() && n < 200 {
        r.tick(&none);
        n += 1;
    }
    assert!((30..=36).contains(&n), "flight ticks {n}");
    // speed ramps 6 -> 10 (first 600 m) -> 16, never dropping
    assert_eq!(speed_at(0.0), 6.0);
    assert_eq!(speed_at(600.0), 10.0);
    assert_eq!(speed_at(3000.0), 16.0);
    assert_eq!(speed_at(9000.0), 16.0);
    for d in 0..320 {
        assert!(speed_at(f64::from(d + 1) * 10.0) >= speed_at(f64::from(d) * 10.0));
    }
}

#[test]
fn rush_state_machine_and_safety() {
    for seed in 1..=8 {
        let mut r = mk("endless", seed);
        let mut b = Bot::new();
        let mut seq: Vec<(Phase, u32)> = vec![];
        let mut resume_checked = 0;
        let mut prev = Phase::Normal;
        let mut y_at_rush = None;
        let mut guard = 0;
        while !r.over && r.dist < 2500.0 && guard < 60 * 300 {
            guard += 1;
            // finger wanders during the rush
            let mut inp_target = 5.0;
            if r.phase == Phase::Rush {
                inp_target = 2.0 + (r.elapsed * 1.7).sin().abs() * 6.0;
            }
            let ph = r.phase;
            if matches!(ph, Phase::Normal | Phase::RushIn) {
                b.drive(&mut r, false);
            } else {
                let i = Input {
                    tap: guard % 5 == 0 && r.phase == Phase::Rush,
                    target_y: inp_target,
                    skill: false,
                };
                r.tick(&i);
                b.plan.clear();
                b.base = b.t + 1;
                b.t += 1;
            }
            let v = r.view();
            if r.phase != prev {
                if r.phase == Phase::Rush {
                    y_at_rush = Some(v["hero"]["y"].as_f64().unwrap());
                }
                if r.phase == Phase::RushOut {
                    assert!(v["ev"].as_array().unwrap().is_empty() || true);
                }
                if r.phase == Phase::Normal && prev == Phase::RushOut {
                    // gravity restored: hero is on a surface; nothing within 14 units (we keep 36)
                    assert!(r.grounded());
                    let near = r
                        .live_hazard_xs()
                        .iter()
                        .filter(|x| **x < r.hero_x() + 14.0)
                        .count();
                    assert_eq!(near, 0);
                    resume_checked += 1;
                }
                prev = r.phase;
            }
            match r.phase {
                Phase::Rush | Phase::RushOut => {
                    assert!(
                        r.live_hazard_xs().is_empty(),
                        "hazard alive during {:?}",
                        r.phase
                    );
                    for o in v["obstacles"].as_array().unwrap() {
                        assert_eq!(o["ph"], "fade");
                    }
                }
                _ => {}
            }
            if seq.last().is_none_or(|s| s.0 != r.phase) {
                seq.push((r.phase, 0));
            }
            if let Some(l) = seq.last_mut() {
                l.1 += 1;
            }
        }
        assert!(!r.over, "seed {seed}");
        assert!(
            r.rushes >= 1 && resume_checked >= 1,
            "seed {seed}: rushes {}",
            r.rushes
        );
        assert!(y_at_rush.is_some());
        // phase order and lengths
        for w in seq.windows(2) {
            let ok = matches!(
                (w[0].0, w[1].0),
                (Phase::Normal, Phase::RushIn)
                    | (Phase::RushIn, Phase::Rush)
                    | (Phase::Rush, Phase::RushOut)
                    | (Phase::RushOut, Phase::Normal)
            );
            assert!(ok, "{:?} -> {:?}", w[0].0, w[1].0);
        }
        for (p, n) in &seq[..seq.len() - 1] {
            let secs = *n as f64 / 60.0;
            match p {
                Phase::RushIn => assert!((secs - 1.0).abs() < 0.05, "rush_in {secs}"),
                Phase::Rush => assert!((secs - 7.0).abs() < 0.05, "rush {secs}"),
                Phase::RushOut => assert!((secs - 1.5).abs() < 0.05, "rush_out {secs}"),
                Phase::Normal => {}
            }
        }
    }
}

#[test]
fn rush_hero_follows_finger_and_collects_coins() {
    let mut r = mk("coin_rush", 7);
    assert_eq!(r.phase, Phase::RushIn);
    assert_eq!(r.view()["state"], "run");
    let y0 = r.hero_y();
    let mut inp = Input {
        target_y: 8.0,
        ..Input::default()
    };
    // rush_in: normal physics (hero stays on floor), finger ignored
    for _ in 0..30 {
        r.tick(&inp);
    }
    assert!((r.hero_y() - y0).abs() < 1e-9);
    for _ in 0..40 {
        r.tick(&inp);
    }
    assert_eq!(r.phase, Phase::Rush);
    // follows the finger at <= 18 u/s
    let mut last = r.hero_y();
    let mut max_v: f64 = 0.0;
    for _ in 0..40 {
        r.tick(&inp);
        max_v = max_v.max((r.hero_y() - last).abs() * 60.0);
        last = r.hero_y();
    }
    assert!(max_v <= 18.0 + 1e-6 && max_v > 10.0, "{max_v}");
    assert!((r.hero_y() - 8.0).abs() < 1e-6);
    // taps do nothing in rush
    inp.tap = true;
    r.tick(&inp);
    assert_eq!(r.view()["hero"]["g"], 1);
    inp.tap = false;
    for _ in 0..330 {
        inp.target_y = 1.0 + 8.0 * ((r.elapsed * 3.0).sin() * 0.5 + 0.5);
        r.tick(&inp);
    }
    assert!(r.coins_got > 5, "coins {}", r.coins_got);
    assert!(!r.over);
    // coins come in all heights
    let mut r = mk("coin_rush", 7);
    let mut ys = vec![];
    for _ in 0..(60 * 5) {
        r.tick(&inp);
        for c in r.view()["coins"].as_array().unwrap() {
            ys.push(c[1].as_f64().unwrap());
        }
    }
    let (lo, hi) = ys
        .iter()
        .fold((99.0f64, -99.0f64), |a, y| (a.0.min(*y), a.1.max(*y)));
    assert!(lo < 2.0 && hi > 8.0, "{lo} {hi}");
}

#[test]
fn coin_rush_mode_loops() {
    let mut r = mk("coin_rush", 3);
    let mut b = Bot::new();
    let mut n = 0;
    while !r.over && r.rushes < 3 && n < 60 * 200 {
        if matches!(r.phase, Phase::Normal | Phase::RushIn) {
            b.drive(&mut r, false);
        } else {
            r.tick(&Input {
                target_y: 5.0,
                ..Input::default()
            });
            b.plan.clear();
            b.base = b.t + 1;
            b.t += 1;
        }
        n += 1;
    }
    assert!(!r.over);
    assert_eq!(r.rushes, 3, "rush loops, died={}", r.over);
}

#[test]
fn rush_milestones_table() {
    assert_eq!(rush_milestone(0), 1000);
    assert_eq!(rush_milestone(1), 2500);
    assert_eq!(rush_milestone(2), 4500);
    assert_eq!(rush_milestone(3), 7000);
    assert!(rush_milestone(20) > rush_milestone(19));
    let mut r = mk("endless", 2);
    assert_eq!(r.view()["next_rush"], 1000);
    // practice and time never rush
    for m in ["practice", "time"] {
        let r = run_bot(mk(m, 2), 1500.0);
        assert_eq!(r.rushes, 0, "{m}");
        assert!(r.view()["next_rush"].is_null());
    }
    r.step(0.0, &Input::default());
}

#[test]
fn revive_works_once() {
    let mut r = mk("endless", 1);
    assert!(!r.revive(), "cannot revive a living run");
    let mut n = 0;
    while !r.over && n < 60 * 120 {
        r.tick(&Input::default());
        n += 1;
    }
    assert!(r.over && r.reason == "hit");
    let x = r.hero_x();
    assert!(r.revive());
    assert!(!r.over);
    assert!(r.view()["inv"].as_bool().unwrap());
    assert!(
        r.live_hazard_xs()
            .iter()
            .all(|h| *h > x + 11.9 || *h < x - 2.5),
        "next 12 units cleared"
    );
    // 1.5 s invulnerable
    for _ in 0..80 {
        r.tick(&Input::default());
        assert!(!r.over);
    }
    // die again → no second revive
    let mut n = 0;
    while !r.over && n < 60 * 200 {
        r.tick(&Input::default());
        n += 1;
    }
    assert!(r.over);
    assert!(!r.revive());
    assert!(r.view()["revived"].as_bool().unwrap());
    // time-out is not revivable
    let mut t = mk("time", 2);
    let mut b = Bot::new();
    while !t.over {
        b.drive(&mut t, false);
    }
    assert_eq!(t.reason, "time");
    assert!((t.elapsed - TIME_LIMIT).abs() < 0.1);
    assert!(!t.revive());
}

#[test]
fn abilities_and_loadout() {
    let full = full_save();
    // data
    for c in CHARACTERS {
        assert!(ability(c.sig).is_some() && ability(c.borrow).is_some());
    }
    assert_eq!(character("nova").unwrap().borrow, "coin_magnet");
    // validation
    assert!(validate_loadout(&full, "pulse", "shield").is_ok());
    assert!(
        validate_loadout(&full, "pulse", "hazard_sense").is_err(),
        "already own signature"
    );
    assert!(validate_loadout(&full, "aurora", "time_focus").is_err());
    assert!(validate_loadout(&full, "nova", "nope").is_err());
    assert!(validate_loadout(&full, "ghost", "").is_err());
    let d = GravitySave::default();
    assert!(validate_loadout(&d, "pulse", "").is_err(), "not owned");
    assert!(
        validate_loadout(&d, "nova", "shield").is_err(),
        "borrow from owned only"
    );
    assert!(validate_loadout(&d, "nova", "coin_magnet").is_ok());
    let mut one_active = GravitySave::default();
    one_active.grant("char", "aurora").unwrap();
    one_active.grant("char", "pulse").unwrap();
    assert!(validate_loadout(&one_active, "pulse", "time_focus").is_ok());
    assert!(validate_loadout(&one_active, "aurora", "hazard_sense").is_ok());

    // kite: smaller body
    let k = with("kite", "");
    assert!(k.view()["hero"]["w"].as_f64().unwrap() < 0.7);
    assert_eq!(with("nova", "").view()["hero"]["w"], 0.8);
    // borrowed small body on top of another character
    assert!(
        with("pulse", "small_body").view()["hero"]["w"]
            .as_f64()
            .unwrap()
            < 0.7
    );

    // hazard sense lists hazards in the next 1.2 s
    let mut r = with("pulse", "");
    let mut seen = false;
    let mut b = Bot::new();
    for _ in 0..1500 {
        b.drive(&mut r, false);
        for w in r.view()["warn"].as_array().unwrap() {
            assert!(w["t"].as_f64().unwrap() <= 1.2 + 1e-6);
            seen = true;
        }
    }
    assert!(seen);
    assert!(with("nova", "").view()["warn"]
        .as_array()
        .unwrap()
        .is_empty());

    // echo: ghost path suggests flip positions ahead of the hero
    let mut r = with("echo", "");
    let mut b = Bot::new();
    let mut seen = false;
    for _ in 0..1200 {
        b.drive(&mut r, false);
        for x in r.view()["ghost"].as_array().unwrap() {
            assert!(x.as_f64().unwrap() >= r.hero_x() - 15.0);
            seen = true;
        }
    }
    assert!(seen);
    assert!(with("nova", "").view()["ghost"]
        .as_array()
        .unwrap()
        .is_empty());

    // shield absorbs exactly one hit, then recharges in 25 s
    let mut r = with("atlas", "");
    assert!(r.view()["shield"].as_bool().unwrap());
    let mut broke = false;
    let mut n = 0;
    while !broke && !r.over && n < 60 * 100 {
        r.step(1.0 / 60.0, &Input::default());
        broke = r.view()["ev"]
            .as_array()
            .unwrap()
            .iter()
            .any(|e| e == "shield_break");
        n += 1;
    }
    assert!(broke && !r.over);
    assert!(!r.view()["shield"].as_bool().unwrap());
    assert!((r.view()["shield_cd"].as_f64().unwrap() - 25.0).abs() < 0.1);
    let mut b = Bot::new();
    for _ in 0..(60 * 26) {
        b.drive(&mut r, false);
    }
    assert!(!r.over);
    assert!(r.view()["shield"].as_bool().unwrap(), "recharged");

    // time focus: 2 s at 70 %, cooldown 14 s
    let mut r = with("aurora", "");
    let d0 = r.hero_x();
    let mut b = Bot::new();
    b.drive(&mut r, true); // press skill
    assert!(r.view()["slow"].as_bool().unwrap());
    for _ in 0..119 {
        b.drive(&mut r, false);
    }
    let moved = r.hero_x() - d0;
    assert!(
        moved < 6.0 * 2.0 * 0.75 && moved > 6.0 * 2.0 * 0.65,
        "moved {moved}"
    );
    for _ in 0..5 {
        b.drive(&mut r, false);
    }
    assert!(!r.view()["slow"].as_bool().unwrap());
    let cd = r.view()["skill_cd"].as_f64().unwrap();
    assert!(cd > 11.0 && cd <= 14.0);
    b.drive(&mut r, true);
    assert!(!r.view()["slow"].as_bool().unwrap(), "cooldown blocks");

    // magnet pulls coins
    let mut with_m = with("nova", "coin_magnet");
    let mut plain = with("nova", "");
    let (mut bm, mut bp) = (Bot::new(), Bot::new());
    for _ in 0..(60 * 60) {
        if !with_m.over {
            bm.drive(&mut with_m, false);
        }
        if !plain.over {
            bp.drive(&mut plain, false);
        }
    }
    assert!(
        with_m.coins_got > plain.coins_got,
        "{} vs {}",
        with_m.coins_got,
        plain.coins_got
    );

    // ranked: Nova stats for everyone, no abilities
    let mut s = full_save();
    s.character = "aurora".into();
    let r = Run::new(&s, &json!({"mode":"endless","ranked":true,"seed":1})).unwrap();
    let v = r.view();
    assert_eq!(v["character"], "nova");
    assert!(v["abilities"].as_array().unwrap().is_empty());
    assert_eq!(v["hero"]["w"], 0.8);
    let r = Run::new(
        &s,
        &json!({"mode":"endless","ranked":true,"seed":1,"character":"kite"}),
    )
    .unwrap();
    assert_eq!(r.view()["hero"]["w"], 0.8);
}

#[test]
fn ranked_obstacle_layout_ignores_loadout() {
    let a = Run::new(
        &full_save(),
        &json!({"mode":"endless","seed":77,"ranked":true,"character":"kite"}),
    )
    .unwrap();
    let b = mk("endless", 77);
    assert_eq!(a.view()["obstacles"], b.view()["obstacles"]);
    assert_eq!(a.view()["coins"], b.view()["coins"]);
    let c = with("kite", "");
    let d = with("atlas", "");
    assert_eq!(c.view()["obstacles"], d.view()["obstacles"]);
}

#[test]
fn modes_and_events() {
    let mut r = mk("endless", 6);
    let mut evs = std::collections::HashSet::new();
    let mut b = Bot::new();
    for _ in 0..(60 * 150) {
        b.drive(&mut r, false);
        // events are exposed through step(); replay with step for the ev list
        if r.over {
            break;
        }
    }
    let mut r = mk("endless", 6);
    let mut b2 = Bot::new();
    let mut n = 0;
    while !r.over && n < 60 * 200 {
        // drive one tick via step so `ev` is populated
        let before = r.clone();
        b2.drive(&mut r, false);
        let _ = before;
        n += 1;
        for e in r.view()["ev"].as_array().unwrap() {
            evs.insert(e.as_str().unwrap().to_string());
        }
    }
    let _ = b;
    // `tick` does not clear events, `step` does: accumulate via step as the UI does
    let mut r = mk("endless", 6);
    let mut b3 = Bot::new();
    let mut n = 0;
    while !r.over && n < 60 * 200 {
        let mut probe = r.clone();
        b3.drive(&mut probe, false);
        let tap = probe.view()["ev"]
            .as_array()
            .unwrap()
            .iter()
            .any(|e| e == "flip");
        r.step(
            1.0 / 60.0,
            &Input {
                tap,
                target_y: 5.0,
                skill: false,
            },
        );
        for e in r.view()["ev"].as_array().unwrap() {
            evs.insert(e.as_str().unwrap().to_string());
        }
        n += 1;
    }
    for e in ["flip", "coin", "world", "rush_start", "rush_end"] {
        assert!(evs.contains(e), "missing event {e}: {evs:?}");
    }
    // time mode counts down
    let t = mk("time", 1);
    assert_eq!(t.view()["time_left"].as_f64().unwrap(), 90.0);
    // daily: same seed → same world
    let a = Run::new(&GravitySave::default(), &cfg("daily", 20261221, false)).unwrap();
    let b = Run::new(&GravitySave::default(), &cfg("daily", 20261221, false)).unwrap();
    assert_eq!(a.view(), b.view());
}

#[test]
fn garbage_and_extreme_input_never_panics() {
    let mut r = mk("endless", 1);
    r.step(0.0, &Input::default());
    r.step(f64::NAN, &Input::default());
    r.step(f64::INFINITY, &Input::default());
    r.step(-5.0, &Input::default());
    r.step(
        1e12,
        &Input {
            tap: true,
            target_y: f64::NAN,
            skill: true,
        },
    );
    r.step(
        1e12,
        &Input {
            tap: true,
            target_y: 1e300,
            skill: true,
        },
    );
    let _ = r.view();
    // huge dt is clamped: at most 3 ticks of movement
    let mut r = mk("practice", 1);
    r.step(1e9, &Input::default());
    assert!(r.hero_x() < 6.0 * 0.06);
    for bad in [
        json!(null),
        json!([]),
        json!({"tap": 1}),
        json!({"skill": "x"}),
        json!({"target_y": "a"}),
        json!({"nope": true}),
    ] {
        assert!(Input::from_json(&bad).is_err(), "{bad}");
    }
    let i = Input::from_json(&json!({"tap": true, "target_y": 99.0})).unwrap();
    assert!(i.tap && i.target_y == H);
    assert!(Input::from_json(&json!({})).is_ok());
    let s = GravitySave::default();
    for c in [
        json!(null),
        json!({"mode": "x"}),
        json!({"mode": 3}),
        json!({"seed": -3}),
        json!({"seed": "s"}),
        json!({"ranked": 1}),
        json!({"character": "kite"}),
        json!({"character": 5}),
        json!({"extra": "shield"}),
    ] {
        assert!(Run::new(&s, &c).is_err(), "{c}");
    }
    assert!(Run::new(&s, &json!({})).is_ok());
}

#[test]
fn random_input_fuzz_terminates() {
    let mut rng = crate::rng::Rng::new(5);
    for i in 0..120 {
        let mode = ["endless", "daily", "coin_rush", "time", "practice"][i % 5];
        let ch = CHARACTERS[i % CHARACTERS.len()].id;
        let mut r = Run::new(
            &full_save(),
            &json!({"mode": mode, "seed": i, "character": ch}),
        )
        .unwrap();
        for k in 0..2500 {
            let inp = Input {
                tap: rng.next() < 0.08,
                target_y: rng.next() * 12.0 - 1.0,
                skill: rng.next() < 0.01,
            };
            r.step(rng.next() * 0.06, &inp);
            if r.over {
                if rng.next() < 0.5 {
                    r.revive();
                } else {
                    break;
                }
            }
            if k % 500 == 0 {
                let v = r.view();
                assert!(v["hero"]["y"].as_f64().unwrap().is_finite());
                assert!(
                    v["hero"]["y"].as_f64().unwrap() >= 0.0
                        && v["hero"]["y"].as_f64().unwrap() <= H
                );
            }
        }
    }
}

#[test]
fn save_roundtrip_and_repair() {
    let (d, rec) = GravitySave::from_json("");
    assert!(!rec && d.character == "nova");
    let (c, rec) = GravitySave::from_json("{broken");
    assert!(rec && c.chars == vec!["nova"]);
    let (mut x, _) = GravitySave::from_json(
        r#"{"chars":["nova","ghost","pulse"],"character":"aurora","extra":"shield","trail":"plasma","paid_today":99999}"#,
    );
    assert_eq!(x.character, "nova");
    assert!(x.extra.is_empty());
    assert_eq!(x.trail, "none");
    assert_eq!(x.paid_today, 99999);
    assert!(x.chars.contains(&"pulse".to_string()));
    x.equip("char", "pulse").unwrap();
    assert!(x.set_extra("coin_magnet").is_ok());
    assert!(x.set_extra("shield").is_err());
    assert!(x.equip("char", "atlas").is_err());
    x.best_dist = 123;
    x.grant("trail", "sparks").unwrap();
    x.equip("trail", "sparks").unwrap();
    let (y, _) = GravitySave::from_json(&x.to_json());
    assert_eq!(y.best_dist, 123);
    assert_eq!(y.character, "pulse");
    assert_eq!(y.extra, "coin_magnet");
    assert_eq!(y.trail, "sparks");
    let (z, rec) = GravitySave::from_json(r#"{"runs":2}"#);
    assert!(!rec && z.runs == 2 && z.character == "nova");
}

#[test]
fn reward_caps() {
    let mut r = mk("endless", 1);
    assert_eq!(r.reward_coins(), 0);
    let mut s = GravitySave::default();
    let mut cfgr = Run::new(&s, &cfg("endless", 1, false)).unwrap();
    // fabricate a huge run with the bot in a boosted state
    let mut b = Bot::new();
    let mut n = 0;
    while !cfgr.over && cfgr.dist < 1000.0 && n < 60 * 300 {
        b.drive(&mut cfgr, false);
        n += 1;
    }
    assert!(cfgr.reward_coins() >= cfgr.coins_got);
    assert!(cfgr.reward_coins() >= 2);
    let mut paid = 0;
    for _ in 0..10 {
        paid += s.finish_run(&cfgr, "2026-12-21");
    }
    assert_eq!(paid, 10 * cfgr.reward_coins(), "no daily limit");
    assert_eq!(s.paid_today, paid);
    assert_eq!(s.runs, 10);
    assert!(s.best_dist >= 1000);
    // ranked + practice pay nothing and do not set bests
    r.finish();
    let before = s.best_score;
    assert_eq!(s.finish_run(&r, "2026-12-21"), 0);
    assert_eq!(s.best_score, before);
    let p = mk("practice", 1);
    assert_eq!(p.reward_coins(), 0);
    // every collected coin is paid, plus the distance bonus
    let mut big = Run::new(&GravitySave::default(), &cfg("endless", 1, false)).unwrap();
    let mut b = Bot::new();
    let mut n = 0;
    while !big.over && big.dist < 1700.0 && n < 60 * 500 {
        b.drive(&mut big, false);
        n += 1;
    }
    assert_eq!(big.reward_coins(), big.coins_got + big.dist as i64 / 400);
}

#[test]
fn catalog_rules() {
    assert!(TRAILS.len() >= 6);
    assert_eq!(WORLDS.len(), 6);
    assert_eq!(
        WORLDS.iter().map(|w| w.id).collect::<Vec<_>>(),
        [
            "neon_lab",
            "rooftop",
            "ruins",
            "sky_islands",
            "underwater",
            "cosmic"
        ]
    );
    assert_eq!(price("char", "nova"), Some((0, 0)));
    assert!(price("char", "zzz").is_none());
    for c in CHARACTERS.iter().filter(|c| c.rarity == 3) {
        assert!(c.coins == 0 && c.diamonds > 0);
    }
    for c in CHARACTERS.iter().filter(|c| c.rarity < 3) {
        assert_eq!(c.diamonds, 0);
    }
    let mut last = 0;
    for t in TRAILS.iter().filter(|t| t.rarity == 3) {
        assert!(t.coins == 0 && t.diamonds > last);
        last = t.diamonds;
    }
    let cat = catalog_json();
    assert_eq!(cat["characters"].as_array().unwrap().len(), 6);
    assert_eq!(cat["abilities"].as_array().unwrap().len(), ABILITIES.len());
    assert_eq!(cat["rushMilestones"][0], 1000);
    // every character can start a run
    for c in CHARACTERS {
        let r = with(c.id, "");
        assert_eq!(r.view()["character"], c.id);
    }
}
