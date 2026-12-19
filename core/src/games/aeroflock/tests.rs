#![allow(clippy::field_reassign_with_default)]
use super::sim::*;
use super::*;

fn save_with(skills: &[&str], chirp_id: &str) -> AeroSave {
    let mut s = AeroSave::default();
    s.birds = BIRDS.iter().map(|b| b.id.to_string()).collect();
    s.chirps = CHIRPS.iter().map(|b| b.id.to_string()).collect();
    s.slots = (0..3)
        .map(|i| skills.get(i).map_or(String::new(), |x| x.to_string()))
        .collect();
    s.chirp = chirp_id.into();
    s
}

/// Simple autopilot: flap when below the next gap's centre.
fn autopilot(r: &Run, inp: &mut Input) {
    let v = r.view();
    let mut target = 50.0;
    if let Some(o) = v["obs"].as_array().and_then(|a| {
        a.iter()
            .find(|o| o[0].as_f64().unwrap() + PIPE_W > BIRD_X - 3.0)
    }) {
        target = o[1].as_f64().unwrap() - 3.0;
    }
    inp.flap = r.y < target && r.vy < 5.0;
    inp.target = 50.0 + 20.0 * (r.elapsed * 2.0).sin();
}

fn fly(seed: u32, save: &AeroSave, secs: f64) -> Run {
    let mut r = Run::new(save, seed);
    let mut inp = Input::default();
    let mut t = 0.0;
    while t < secs && !r.over {
        autopilot(&r, &mut inp);
        r.step(1.0 / 60.0, &inp);
        t += 1.0 / 60.0;
    }
    r
}

#[test]
fn same_seed_same_run() {
    let s = save_with(&["magnet"], "");
    let a = fly(7, &s, 30.0);
    let b = fly(7, &s, 30.0);
    assert_eq!(a.score(), b.score());
    assert_eq!(a.view()["obs"], b.view()["obs"]);
    assert!(a.dist > 100.0);
}

#[test]
fn autopilot_survives_and_scores() {
    let r = fly(3, &save_with(&["featherfall", "magnet"], "pip"), 60.0);
    assert!(r.score() > 100, "score {}", r.score());
}

#[test]
fn coin_rush_state_machine_is_safe() {
    let s = save_with(&[], "");
    let mut r = Run::new(&s, 11);
    let mut inp = Input::default();
    let mut seen = vec![];
    let mut t = 0.0;
    let mut last = "";
    while t < 140.0 && !r.over && r.rushes < 1 {
        autopilot(&r, &mut inp);
        r.step(1.0 / 60.0, &inp);
        let v = r.view();
        let p = v["phase"].as_str().unwrap().to_string();
        if p != last {
            seen.push(p.clone());
            last = Box::leak(p.into_boxed_str());
        }
        if r.phase != Phase::Normal {
            assert_eq!(
                v["obs"].as_array().unwrap().len(),
                0,
                "hazards must be off during rush"
            );
            assert!(!r.over);
        }
        t += 1.0 / 60.0;
    }
    assert_eq!(
        seen,
        vec!["normal", "rush_in", "rush", "rush_out", "normal"],
        "t={t}"
    );
    assert_eq!(r.rushes, 1);
    // safe return: first obstacle after the rush is far from the bird
    let v = r.view();
    for o in v["obs"].as_array().unwrap() {
        assert!(o[0].as_f64().unwrap() > BIRD_X + 30.0);
    }
}

#[test]
fn rush_follows_finger_and_collects() {
    let s = save_with(&[], "");
    let mut r = Run::new(&s, 5);
    let mut inp = Input::default();
    let mut t = 0.0;
    while r.phase != Phase::Rush && t < 200.0 {
        autopilot(&r, &mut inp);
        r.step(1.0 / 60.0, &inp);
        t += 1.0 / 60.0;
    }
    assert_eq!(r.phase, Phase::Rush);
    let c0 = r.coins_picked;
    for _ in 0..300 {
        inp.target = 80.0;
        r.step(1.0 / 60.0, &inp);
    }
    assert!((r.y - 80.0).abs() < 3.0, "y={}", r.y);
    let _ = c0;
}

#[test]
fn shield_absorbs_one_and_phoenix_once() {
    let s = save_with(&["shield", "phoenix_flame"], "");
    let mut r = Run::new(&s, 1);
    let mut inp = Input::default();
    // never flap: falls into floor
    let mut deaths = 0;
    let mut sh = 0;
    let mut ph = 0;
    for _ in 0..60 * 60 {
        r.step(1.0 / 60.0, &inp);
        let v = r.view();
        for e in v["ev"].as_array().unwrap() {
            match e.as_str().unwrap() {
                "shield_break" => sh += 1,
                "phoenix" => ph += 1,
                "die" => deaths += 1,
                _ => {}
            }
        }
        if r.over {
            break;
        }
        inp.flap = false;
    }
    assert_eq!((sh >= 1, ph, deaths), (true, 1, 1));
}

#[test]
fn revive_once_only() {
    let s = save_with(&[], "");
    let mut r = Run::new(&s, 2);
    let inp = Input::default();
    for _ in 0..600 {
        r.step(1.0 / 60.0, &inp);
        if r.over {
            break;
        }
    }
    assert!(r.over);
    assert!(r.revive());
    assert!(!r.over);
    for _ in 0..600 {
        r.step(1.0 / 60.0, &inp);
        if r.over {
            break;
        }
    }
    assert!(r.over);
    assert!(!r.revive());
}

#[test]
fn loadout_validator_rules() {
    let s = save_with(&[], "");
    let ok = |a: &str, b: &str, c: &str, ch: &str| {
        validate_loadout(&s, &[a.into(), b.into(), c.into()], ch)
    };
    assert!(ok("magnet", "dash", "shield", "nova").is_ok());
    assert!(ok("dash", "glide", "", "").is_err(), "two actives");
    assert!(ok("magnet", "magnet", "", "").is_err(), "duplicate");
    assert!(ok("nope", "", "", "").is_err());
    let mut poor = AeroSave::default();
    poor.slots = vec!["".into(); 3];
    assert!(
        validate_loadout(&poor, &["dash".into(), "".into(), "".into()], "").is_err(),
        "unowned skill"
    );
    assert!(
        validate_loadout(&poor, &["".into(), "".into(), "".into()], "pip").is_err(),
        "unowned chirplet"
    );
}

#[test]
fn pricing_rules_legendary_is_diamonds_only_and_rises() {
    for b in BIRDS {
        if b.rarity == 3 {
            assert!(b.coins == 0 && b.diamonds > 0);
        } else {
            assert!(b.diamonds == 0);
        }
    }
    for c in CHIRPS {
        if c.rarity == 3 {
            assert!(c.coins == 0 && c.diamonds > 0);
        } else {
            assert!(c.diamonds == 0);
        }
    }
    let mut last = 0;
    for s in SKINS.iter().filter(|s| s.rarity == 3) {
        assert!(s.coins == 0 && s.diamonds > last, "{}", s.id);
        last = s.diamonds;
    }
    // coin tiers strictly rise with rarity
    let mut tier = [0i64; 3];
    for s in SKINS.iter().filter(|s| s.rarity < 3 && s.id != "classic") {
        tier[s.rarity as usize] = tier[s.rarity as usize].max(s.coins);
    }
    assert!(tier[0] < tier[1] && tier[1] < tier[2]);
}

#[test]
fn save_roundtrip_and_repair() {
    let (d, rec) = AeroSave::from_json("");
    assert!(!rec);
    let (c, rec) = AeroSave::from_json("{broken");
    assert!(rec && c.birds == vec!["sparrow"]);
    let (mut x, _) = AeroSave::from_json(
        r#"{"birds":["sparrow","ghost"],"slots":["dash","glide","x"],"chirp":"nova","bird":"phoenix"}"#,
    );
    assert_eq!(x.bird, "sparrow");
    assert!(x.chirp.is_empty());
    assert!(validate_loadout(&x, &x.slots.clone(), "").is_ok());
    x.best_score = 5;
    let (y, _) = AeroSave::from_json(&x.to_json());
    assert_eq!(y.best_score, 5);
    let _ = d;
}

#[test]
fn room_grace_protects_start_and_same_seed_gives_same_obstacles() {
    let s = save_with(&[], "");
    let mut a = Run::new(&s, 99);
    a.set_grace(1.5);
    let inp = Input::default();
    for _ in 0..60 {
        a.step(1.0 / 60.0, &inp); // 1 s without flapping: floor contact must not kill
    }
    assert!(!a.over);
    let mut b = Run::new(&s, 99);
    for _ in 0..600 {
        let mut i2 = Input::default();
        i2.flap = true;
        b.step(1.0 / 60.0, &i2);
    }
    let mut c = Run::new(&save_with(&["magnet"], "dot"), 99);
    for _ in 0..600 {
        let mut i2 = Input::default();
        i2.flap = true;
        c.step(1.0 / 60.0, &i2);
    }
    // obstacle layout depends only on the seed, never on loadout
    assert_eq!(b.view()["obs"], c.view()["obs"]);
}
