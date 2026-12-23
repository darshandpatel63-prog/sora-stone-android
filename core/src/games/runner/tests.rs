use super::sim::*;
use super::*;

fn run(seed: u32, mode: Mode) -> Run {
    Run::new(
        &RunnerSave::default(),
        &Config {
            mode,
            seed,
            ranked: false,
        },
    )
}

/// Simple autopilot: proves that generated courses always have an answer.
fn pilot(r: &mut Run) {
    match r.state {
        State::Hang { t, .. } => {
            if t > 0.15 {
                r.act(Act::Tap);
            }
            return;
        }
        State::Swing { .. } => return,
        State::Run => {}
    }
    let seg = r.current().clone();
    if !seg.locked && r.d > seg.end - 30.0 {
        // keep the default route
        return;
    }
    let speed = base_speed(r.d) * BIOMES[seg.biome as usize].speed;
    if r.ravines
        .iter()
        .any(|g| g.from > r.d && g.from - r.d < speed * 0.2)
    {
        r.act(Act::Up);
        return;
    }
    // Never swerve while still beside the previous row.
    if r.obstacles
        .iter()
        .any(|o| (o.d - r.d).abs() < 0.7 && (o.x_at(r.d) - r.x).abs() > 0.95)
    {
        return;
    }
    let half = BIOMES[seg.biome as usize].lanes / 2;
    let lane = r.lane;
    let row = r
        .obstacles
        .iter()
        .filter(|o| !o.done && o.d > r.d + 0.3)
        .map(|o| o.d)
        .fold(f64::MAX, f64::min);
    if row - r.d > speed * 1.6 {
        return;
    }
    // Come down quickly after a long (low gravity) jump.
    let needs_jump = r
        .obstacles
        .iter()
        .any(|o| o.d == row && (o.kind == LOW || o.kind == HOLE));
    if r.y > 0.4
        && !needs_jump
        && row - r.d < speed * 0.6
        && !r.obstacles.iter().any(|o| (o.d - r.d).abs() < 1.2)
    {
        r.act(Act::Down);
    }
    // Which lanes of the next row can be passed, and how.
    let obs = r.obstacles.clone();
    let at = |l: i32| {
        obs.iter()
            .find(|o| !o.done && o.d == row && (o.x - l as f64 * LANE).abs() < 0.1)
            .map(|o| o.kind)
    };
    let cost = |l: i32| match at(l) {
        None => (l - lane).abs(),
        Some(WALL) | Some(MOVER) => 100,
        Some(_) => 10 + (l - lane).abs(),
    };
    let best = (-half..=half).min_by_key(|&l| cost(l)).unwrap_or(0);
    let dist = row - r.d;
    if needs_jump
        && r.y > 0.4
        && seg.biome == MOON
        && row - r.d < speed * 0.9
        && row - r.d > speed * 0.5
        && !r.obstacles.iter().any(|o| (o.d - r.d).abs() < 1.2)
    {
        r.act(Act::Down);
    }
    if best != lane {
        r.act(if best > lane { Act::Right } else { Act::Left });
        return;
    }
    match at(best) {
        Some(LOW) | Some(HOLE) if dist < speed * 0.25 && r.y < 0.05 => r.act(Act::Up),
        Some(HIGH) if dist < speed * 0.2 => r.act(Act::Down),
        _ => {}
    }
}

fn drive(r: &mut Run, metres: f64) {
    let mut guard = 0;
    while !r.over && r.d < metres && guard < 60 * 600 {
        pilot(r);
        r.step(DT);
        guard += 1;
    }
}

#[test]
fn every_seed_is_survivable() {
    let mut bad = Vec::new();
    for seed in 1..=120u32 {
        let mut r = run(seed, Mode::Endless);
        drive(&mut r, 3000.0);
        if r.over {
            bad.push((
                seed,
                r.d as i64,
                r.current().biome,
                r.view()["cause"].clone(),
            ));
        }
    }
    assert!(
        bad.is_empty(),
        "{} failed: {:?}",
        bad.len(),
        &bad[..bad.len().min(12)]
    );
}

#[test]
fn same_seed_same_course() {
    let mut a = run(77, Mode::Daily);
    let mut b = run(77, Mode::Daily);
    drive(&mut a, 900.0);
    drive(&mut b, 900.0);
    assert_eq!(a.view().to_string(), b.view().to_string());
}

#[test]
fn route_choice_turns_and_changes_biome() {
    let mut r = run(5, Mode::Lab);
    let first = r.current().clone();
    let mut picked = false;
    while r.d < first.end + 1.0 {
        if !picked && r.d > first.end - 25.0 {
            r.act(Act::Left);
            picked = true;
        }
        r.step(DT);
    }
    assert_eq!(r.turns, 1);
    assert_eq!(r.current().biome, first.exits[0].biome);
    assert_ne!(r.current().biome, first.biome);
}

#[test]
fn ravine_needs_a_grab_and_grip_runs_out() {
    let mut r = run(3, Mode::Endless);
    r.obstacles.clear();
    let from = r.ravines[0].from;
    while r.d < from - 1.5 {
        r.obstacles.clear();
        r.step(DT);
    }
    r.act(Act::Up);
    while r.state == State::Run && !r.over {
        r.step(DT);
    }
    assert!(matches!(r.state, State::Hang { .. }));
    for _ in 0..600 {
        r.step(DT);
    }
    assert!(r.over);
    assert_eq!(r.view()["cause"], "grip");
}

#[test]
fn missing_the_jump_falls_and_revive_is_once() {
    let mut r = run(3, Mode::Endless);
    while !r.over {
        r.obstacles.clear();
        r.step(DT);
    }
    assert_eq!(r.view()["cause"], "fall");
    assert!(r.revive());
    assert!(!r.over);
    r.over = true;
    assert!(!r.revive());
}

#[test]
fn second_stumble_gets_caught() {
    let mut r = run(9, Mode::Endless);
    for _ in 0..2 {
        let d = r.d + 3.0;
        r.obstacles.push(Obstacle {
            d,
            x: 0.0,
            kind: WALL,
            from: 0.0,
            done: false,
        });
        while r.d < d + 0.2 && !r.over {
            r.obstacles.retain(|o| o.d == d);
            r.step(DT);
        }
        r.obstacles.clear();
        for _ in 0..70 {
            r.obstacles.clear();
            r.step(DT);
        }
    }
    assert!(r.over);
    assert_eq!(r.view()["cause"], "caught");
}

#[test]
fn save_is_tolerant_and_legendary_is_diamond_only() {
    let (s, bad) = RunnerSave::from_json("{\"hero\":\"vanara\",\"vanara_skin\":\"v_suvarna\"}");
    assert!(!bad);
    assert_eq!(s.hero, "vanara");
    assert_eq!(s.vanara_skin, "v_forest", "unowned skin is not equipped");
    assert!(RunnerSave::from_json("junk").1);
    for (id, price) in [("h_surya", 25), ("v_suvarna", 40)] {
        assert_eq!(skin_price(id), Some((0, price)));
    }
}

#[test]
fn rewards_are_capped_and_ranked_pays_nothing() {
    let mut save = RunnerSave::default();
    let mut r = run(1, Mode::Endless);
    r.coins_got = 100_000;
    let mut total = 0;
    for _ in 0..10 {
        total += save.finish_run(&r, "2026-12-23");
    }
    assert_eq!(total, DAILY_COIN_CAP);
    r.ranked = true;
    assert_eq!(r.reward(), 0);
}
