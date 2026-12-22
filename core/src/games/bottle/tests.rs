#![allow(clippy::field_reassign_with_default)]
use super::sim::*;
use super::*;
use serde_json::json;

fn mk(mode: &str, seed: u32) -> Run {
    Run::new(&BottleSave::default(), &json!({"mode": mode, "seed": seed})).unwrap()
}

fn settle(r: &mut Run) {
    for _ in 0..3000 {
        if r.state != State::Fly && r.state != State::Settle {
            break;
        }
        r.step(1.0 / 60.0);
    }
}

fn trial(r: &Run, p: f64, a: f64, s: f64) -> Kind {
    let mut r = r.clone();
    r.launch(p, a, s).unwrap();
    settle(&mut r);
    r.last.unwrap()
}

/// Brute force: (power, angle, spin) that gives a success on the current target platform.
/// Powers are chosen so the ballistic landing point sits on the platform; spin is scanned finely.
fn find_success(r: &Run, want_perfect: bool) -> Option<(f64, f64, f64, Kind)> {
    let plat = r.target_platform();
    let d_mid = plat.center() - r.launch_x();
    for a in [45.0f64, 35.0, 55.0, 30.0, 65.0, 75.0] {
        let (s, c) = a.to_radians().sin_cos();
        for off in [0.0, -0.3, 0.3, -0.6, 0.6] {
            let range = d_mid + off;
            if range < plat.x0 - r.launch_x() + 0.15 || range > plat.x1 - r.launch_x() - 0.15 {
                continue;
            }
            let p = (range * 9.8 / (96.0 * s * c)).sqrt();
            if !(0.05..=1.0).contains(&p) {
                continue;
            }
            for si in 0..=100 {
                let sp = si as f64 * 0.01;
                let k = trial(r, p, a, sp);
                if k == Kind::Perfect || (!want_perfect && k == Kind::Stable) {
                    return Some((p, a, sp, k));
                }
            }
        }
    }
    None
}

#[test]
fn determinism() {
    let run = |seed| {
        let mut r = mk("endless", seed);
        r.launch(0.7, 50.0, 0.43).unwrap();
        let mut views = vec![];
        for i in 0..400 {
            r.step(1.0 / 60.0);
            if i % 20 == 0 {
                views.push(r.view().to_string());
            }
        }
        views
    };
    assert_eq!(run(9), run(9));
    assert_ne!(run(9), run(10));
    // dt chunking does not change the physics
    let mut a = mk("endless", 3);
    let mut b = mk("endless", 3);
    a.launch(0.6, 40.0, 0.5).unwrap();
    b.launch(0.6, 40.0, 0.5).unwrap();
    for _ in 0..120 {
        a.step(1.0 / 60.0);
    }
    for _ in 0..240 {
        b.step(1.0 / 120.0);
    }
    assert_eq!(a.view()["bottle"], b.view()["bottle"]);
}

#[test]
fn weak_throw_falls_and_overthrow_fails() {
    for seed in 1..=10 {
        let r = mk("endless", seed);
        let k = trial(&r, 0.15, 50.0, 0.0);
        assert_eq!(k, Kind::Fall, "seed {seed}");
        let k = trial(&r, 1.0, 25.0, 0.5);
        assert!(
            matches!(k, Kind::BounceOut | Kind::Fall),
            "seed {seed} {k:?}"
        );
    }
}

#[test]
fn every_seeded_platform_is_winnable() {
    let mut perfects = 0;
    let mut stables = 0;
    for seed in 1..=50u32 {
        let mut r = mk("endless", seed);
        for n in 0..5 {
            let (p, a, s, _) = find_success(&r, false)
                .unwrap_or_else(|| panic!("no winning throw: seed {seed} platform {n}"));
            r.launch(p, a, s).unwrap();
            settle(&mut r);
            let k = r.last.unwrap();
            assert!(k.success(), "replay of a found throw must succeed");
            if k == Kind::Perfect {
                perfects += 1;
            } else {
                stables += 1;
            }
            for _ in 0..120 {
                r.step(1.0 / 60.0);
                if r.state == State::Next {
                    break;
                }
            }
            assert_eq!(r.state, State::Next);
            assert!(r.view()["next_platform"].is_object());
            assert!(r.advance());
            assert_eq!(r.state, State::Aim);
        }
    }
    assert!(
        perfects > 0,
        "perfect landings must exist ({stables} stable)"
    );
}

#[test]
fn perfect_landing_reachable() {
    let r = mk("endless", 4);
    let (_, _, _, k) = find_success(&r, true).expect("perfect throw");
    assert_eq!(k, Kind::Perfect);
}

#[test]
fn stable_base_widens_tolerance() {
    assert_eq!(judge(15.0, false, true, true, 5.0), Kind::Edge);
    assert_eq!(judge(15.0, true, true, true, 5.0), Kind::Stable);
    assert_eq!(judge(2.0, false, true, true, 5.0), Kind::Perfect);
    assert_eq!(judge(2.0, false, true, false, 5.0), Kind::Stable);
    assert_eq!(judge(2.0, false, true, true, 40.0), Kind::Stable);
    assert_eq!(judge(90.0, true, true, true, 5.0), Kind::Side);
    assert_eq!(judge(178.0, true, true, true, 5.0), Kind::Edge);
    let mut r = mk("endless", 1);
    assert!(r.use_power("stable_base"));
    assert!(r.view()["armed"]["stable_base"].as_bool().unwrap());
    r.launch(0.5, 45.0, 0.0).unwrap();
    assert_eq!(r.power_left("stable_base"), 1);
    assert!(!r.view()["armed"]["stable_base"].as_bool().unwrap());
    // not usable mid-flight
    assert!(!r.use_power("stable_base"));
}

#[test]
fn ranked_ignores_powers_and_cosmetic_physics() {
    let mut save = BottleSave::default();
    save.grant("bottle", "void_flask").unwrap();
    let cfg = json!({"mode":"endless","seed":5,"ranked":true,"bottle":"void_flask","fill":0.55,
        "powers":["stable_base","air_brake","lucky_recovery"]});
    let mut r = Run::new(&save, &cfg).unwrap();
    assert!(!r.use_power("stable_base"));
    assert!(!r.set_armed("focus", true));
    assert_eq!(r.power_left("air_brake"), 0);
    assert!((r.view()["fill"].as_f64().unwrap() - 0.35).abs() < 1e-9);
    // identical physics to a plain water bottle
    let mut w = Run::new(
        &BottleSave::default(),
        &json!({"mode":"endless","seed":5,"ranked":true}),
    )
    .unwrap();
    r.launch(0.7, 45.0, 0.4).unwrap();
    w.launch(0.7, 45.0, 0.4).unwrap();
    settle(&mut r);
    settle(&mut w);
    assert_eq!(r.view()["bottle"], w.view()["bottle"]);
    assert_eq!(r.reward_coins(), 0);
    assert!(r.preview(0.5, 45.0, 0.3).is_empty());
}

#[test]
fn powers_work() {
    // air brake halves spin once per throw
    let mut r = mk("endless", 2);
    r.launch(0.7, 45.0, 0.8).unwrap();
    r.step(0.05);
    let w0 = r.body().w;
    assert!(r.use_power("air_brake"));
    assert!((r.body().w - w0 / 2.0).abs() < 1e-9);
    assert!(!r.use_power("air_brake"));
    assert_eq!(r.power_left("air_brake"), 2);
    // lucky recovery: a lying bottle gets one retry
    let r0 = mk("endless", 1);
    let mut found = None;
    'o: for pi in 0..30 {
        for si in 0..40 {
            let (p, s) = (0.5 + pi as f64 * 0.015, si as f64 * 0.025);
            if matches!(trial(&r0, p, 45.0, s), Kind::Side | Kind::Edge) {
                found = Some((p, s));
                break 'o;
            }
        }
    }
    let (p, s) = found.expect("a side/edge throw exists");
    let mut r = r0.clone();
    r.launch(p, 45.0, s).unwrap();
    settle(&mut r);
    assert_eq!(r.state, State::Aim, "lucky recovery resets to aim");
    assert!(r.recovered);
    assert_eq!(r.power_left("lucky_recovery"), 0);
    assert!(!r.over);
    r.launch(p, 45.0, s).unwrap();
    settle(&mut r);
    assert_eq!(r.state, State::Result, "second time is final");
    // soft bounce halves the first bounce
    let r1 = mk("endless", 1);
    let mut soft = r1.clone();
    soft.use_power("soft_bounce");
    let mut hard = r1.clone();
    for r in [&mut soft, &mut hard] {
        r.launch(0.75, 45.0, 0.0).unwrap();
    }
    let mut peak = [0.0f64; 2];
    for (i, r) in [&mut soft, &mut hard].into_iter().enumerate() {
        let mut touched = false;
        for _ in 0..600 {
            r.step(1.0 / 240.0);
            let b = r.body();
            if r.state == State::Settle {
                touched = true;
            }
            if touched {
                peak[i] = peak[i].max(b.vy);
            }
        }
    }
    assert!(peak[0] < peak[1] * 0.7, "{peak:?}");
}

#[test]
fn preview_is_pure_and_limited() {
    let mut r = mk("practice", 3);
    let before = r.view();
    let pts = r.preview(0.7, 45.0, 0.4);
    assert!(!pts.is_empty() && pts.len() <= 120);
    assert_eq!(before, r.view());
    // endless: needs Focus armed
    let mut e = mk("endless", 3);
    assert!(e.preview(0.7, 45.0, 0.4).is_empty());
    assert!(e.use_power("focus"));
    assert!(!e.preview(0.7, 45.0, 0.4).is_empty());
    e.launch(0.7, 45.0, 0.4).unwrap();
    assert_eq!(e.power_left("focus"), 2);
    r.step(0.5);
}

#[test]
fn modes_behave() {
    // endless: a failure ends the run
    let mut r = mk("endless", 1);
    r.launch(0.1, 45.0, 0.0).unwrap();
    for _ in 0..600 {
        r.step(1.0 / 60.0);
    }
    assert!(r.over && r.view()["state"] == "over");
    // practice / time: failures retry
    for m in ["practice", "time"] {
        let mut r = mk(m, 1);
        r.launch(0.1, 45.0, 0.0).unwrap();
        for _ in 0..600 {
            r.step(1.0 / 60.0);
        }
        assert!(!r.over, "{m}");
        assert_eq!(r.state, State::Aim);
        assert_eq!(r.fails, 1);
    }
    // time: clock runs out
    let mut t = mk("time", 1);
    assert_eq!(t.view()["time_left"].as_f64().unwrap(), 60.0);
    for _ in 0..(61 * 60) {
        t.step(1.0 / 60.0);
    }
    assert!(t.over);
    assert_eq!(t.view()["time_left"].as_f64().unwrap(), 0.0);
    // target: score by closeness, mark visible
    let mut g = mk("target", 6);
    assert!(g.view()["target"].is_number());
    let (p, a, s, _) = find_success(&g, false).unwrap();
    g.launch(p, a, s).unwrap();
    settle(&mut g);
    assert!(g.score >= 1 && g.score <= 12);
    // daily: same seed same platforms
    let d1 = Run::new(
        &BottleSave::default(),
        &json!({"mode":"daily","seed":20261221}),
    )
    .unwrap();
    let d2 = Run::new(
        &BottleSave::default(),
        &json!({"mode":"daily","seed":20261221}),
    )
    .unwrap();
    assert_eq!(d1.view()["platform"], d2.view()["platform"]);
}

#[test]
fn streak_scoring() {
    let mut r = mk("endless", 8);
    let mut last_streak = 0;
    for _ in 0..3 {
        let (p, a, s, _) = find_success(&r, false).unwrap();
        r.launch(p, a, s).unwrap();
        settle(&mut r);
        assert_eq!(r.streak, last_streak + 1);
        last_streak = r.streak;
        for _ in 0..120 {
            r.step(1.0 / 60.0);
        }
    }
    assert_eq!(r.landings, 3);
    assert_eq!(r.best_streak, 3);
    assert!(r.score >= 1 + 2 + 3);
    assert!(r.reward_coins() >= 3);
}

#[test]
fn garbage_input_never_panics() {
    let mut r = mk("endless", 1);
    let before = r.view();
    assert!(r.launch(f64::NAN, 45.0, 0.0).is_err());
    assert!(r.launch(0.5, f64::INFINITY, 0.0).is_err());
    for bad in [
        json!(null),
        json!([]),
        json!("launch"),
        json!({}),
        json!({"t": 5}),
        json!({"t":"launch"}),
        json!({"t":"launch","power":"x","angle":1,"spin":1}),
        json!({"t":"use","id":"nope"}),
        json!({"t":"use"}),
        json!({"t":"advance"}),
        json!({"t":"fly"}),
    ] {
        assert!(r.act(&bad).is_err(), "{bad}");
    }
    assert_eq!(before, r.view());
    // out-of-range numbers are clamped, not rejected
    assert!(r
        .act(&json!({"t":"launch","power":99.0,"angle":-5.0,"spin":1e9}))
        .is_ok());
    assert!(r.launch(0.5, 45.0, 0.0).is_err(), "no double launch");
    r.step(f64::NAN);
    r.step(1e12);
    r.step(-3.0);
    r.step(0.0);
    // bad configs
    let s = BottleSave::default();
    for cfg in [
        json!(null),
        json!({"mode":"zzz"}),
        json!({"mode":7}),
        json!({"seed":-1}),
        json!({"seed":"x"}),
        json!({"bottle":"nope"}),
        json!({"bottle":"void_flask"}),
        json!({"powers":["x"]}),
        json!({"powers":5}),
        json!({"fill":"a"}),
        json!({"ranked":"yes"}),
    ] {
        assert!(Run::new(&s, &cfg).is_err(), "{cfg}");
    }
    assert!(Run::new(&s, &json!({})).is_ok());
    assert!(Run::new(&s, &json!({"fill": 99.0})).is_ok());
}

#[test]
fn random_throw_fuzz_terminates() {
    let mut rng = crate::rng::Rng::new(77);
    for i in 0..60 {
        let mode = ["endless", "target", "time", "practice", "daily"][i % 5];
        let mut r = mk(mode, i as u32 + 1);
        for _ in 0..12 {
            if r.over {
                break;
            }
            if r.state == State::Aim {
                let _ = r.launch(rng.next(), 20.0 + rng.next() * 60.0, rng.next() * 2.0 - 1.0);
            }
            for _ in 0..400 {
                r.step(1.0 / 30.0);
                if r.state == State::Aim || r.over {
                    break;
                }
            }
            let v = r.view();
            assert!(v["bottle"]["x"].as_f64().unwrap().is_finite());
        }
    }
}

#[test]
fn save_roundtrip_and_repair() {
    let (d, rec) = BottleSave::from_json("");
    assert!(!rec && d.bottle == "water");
    let (c, rec) = BottleSave::from_json("{broken");
    assert!(rec && c.bottles == vec!["water"]);
    let (mut x, _) = BottleSave::from_json(
        r#"{"bottles":["water","ghost","robot"],"bottle":"void_flask","trail":"neon","powers":[],"paid_today":999999}"#,
    );
    assert_eq!(x.bottle, "water");
    assert_eq!(x.trail, "none");
    assert_eq!(x.powers.len(), POWERS.len());
    assert_eq!(x.paid_today, DAILY_COIN_CAP);
    assert!(x.bottles.contains(&"robot".to_string()));
    x.best_score = 5;
    x.grant("trail", "comet").unwrap();
    x.equip("trail", "comet").unwrap();
    assert!(x.equip("trail", "neon").is_err());
    assert!(x.grant("bottle", "zzz").is_err());
    let (y, _) = BottleSave::from_json(&x.to_json());
    assert_eq!(y.best_score, 5);
    assert_eq!(y.trail, "comet");
    // old/partial saves keep working
    let (z, rec) = BottleSave::from_json(r#"{"runs":3}"#);
    assert!(!rec && z.runs == 3 && z.bottle == "water");
}

#[test]
fn reward_caps() {
    let mut r = mk("endless", 1);
    r.perfects = 500;
    assert_eq!(r.reward_coins(), RUN_COIN_CAP);
    let mut s = BottleSave::default();
    let mut paid = 0;
    for _ in 0..10 {
        paid += s.finish_run(&r, "2026-12-21");
    }
    assert_eq!(paid, DAILY_COIN_CAP);
    assert_eq!(s.paid_today, DAILY_COIN_CAP);
    assert_eq!(s.finish_run(&r, "2026-12-21"), 0);
    assert_eq!(s.finish_run(&r, "2026-12-22"), RUN_COIN_CAP);
    assert_eq!(s.runs, 12);
    let p = mk("practice", 1);
    assert_eq!(p.reward_coins(), 0);
}

#[test]
fn catalog_rules() {
    assert!(BOTTLES.len() >= 8 && TRAILS.len() >= 6);
    assert_eq!(price("bottle", "water"), Some((0, 0)));
    let mut last = 0;
    for b in BOTTLES.iter().filter(|b| b.rarity == 3) {
        assert!(b.coins == 0 && b.diamonds > last, "{}", b.id);
        last = b.diamonds;
    }
    for b in BOTTLES.iter().filter(|b| b.rarity < 3) {
        assert_eq!(b.diamonds, 0);
        assert!(
            (0.2..=0.6).contains(&b.fill) && b.rest.abs() <= 0.05,
            "{}",
            b.id
        );
        assert!(!b.note.is_empty());
    }
    for t in TRAILS.iter().filter(|t| t.rarity == 3) {
        assert!(t.coins == 0 && t.diamonds > 0);
    }
    let c = catalog_json();
    assert!(c["bottles"].as_array().unwrap().len() >= 8);
    assert_eq!(c["powers"].as_array().unwrap().len(), 5);
    // every free default and every bottle can start a run
    for b in BOTTLES {
        let mut s = BottleSave::default();
        s.grant("bottle", b.id).unwrap();
        let mut r = Run::new(&s, &json!({"bottle": b.id})).unwrap();
        r.launch(0.6, 45.0, 0.4).unwrap();
        settle(&mut r);
    }
}
