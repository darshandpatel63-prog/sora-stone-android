use super::*;

fn mk(cfg: Value) -> Uno {
    Uno::new(&cfg).unwrap()
}
fn cd(c: u8, v: u8) -> Card {
    Card { c, v }
}
/// Rule-test setup: replace hands (conservation not kept), set top card/colour, turn 0.
fn setup(g: &mut Uno, hands: &[&[Card]], top: Card) {
    for (s, h) in hands.iter().enumerate() {
        g.hands[s] = h.to_vec();
    }
    g.discard.push(top);
    g.color = if top.c < 4 { top.c } else { 0 };
    g.turn = 0;
    g.phase = Phase::Play;
}
fn play(g: &mut Uno, seat: usize, i: usize) -> Result<Vec<Value>, String> {
    g.act(seat, &json!({"t":"play","i":i,"color":"R"}))
}

#[test]
fn deck_is_108_and_deal() {
    let g = mk(json!({"seats":4,"seed":7}));
    let mut all: Vec<Card> = g.draw.clone();
    all.extend(g.discard.iter());
    for h in &g.hands {
        assert_eq!(h.len(), 7);
        all.extend(h.iter());
    }
    assert_eq!(all.len(), 108);
    let count = |f: &dyn Fn(&Card) -> bool| all.iter().filter(|c| f(c)).count();
    assert_eq!(count(&|c| c.v == 0), 4);
    assert_eq!(count(&|c| c.v == 5), 8);
    assert_eq!(count(&|c| c.v == SKIP), 8);
    assert_eq!(count(&|c| c.v == D2), 8);
    assert_eq!(count(&|c| c.v == WILD), 4);
    assert_eq!(count(&|c| c.v == D4), 4);
    assert!(g.top().v <= 9);
    for seed in 0..50 {
        assert!(mk(json!({"seed":seed})).top().v <= 9);
    }
}

#[test]
fn skip_reverse_d2() {
    let mut g = mk(json!({"seats":4}));
    setup(
        &mut g,
        &[
            &[cd(0, SKIP), cd(0, 1)],
            &[cd(1, 2)],
            &[cd(2, 3)],
            &[cd(3, 4)],
        ],
        cd(0, 5),
    );
    play(&mut g, 0, 0).unwrap();
    assert_eq!(g.turn, 2);
    let mut g = mk(json!({"seats":4}));
    setup(
        &mut g,
        &[
            &[cd(0, REV), cd(0, 1)],
            &[cd(1, 2)],
            &[cd(2, 3)],
            &[cd(3, 4)],
        ],
        cd(0, 5),
    );
    play(&mut g, 0, 0).unwrap();
    assert_eq!((g.turn, g.dir), (3, -1));
    // 2 players: reverse = skip
    let mut g = mk(json!({"seats":2}));
    setup(&mut g, &[&[cd(0, REV), cd(0, 1)], &[cd(1, 2)]], cd(0, 5));
    play(&mut g, 0, 0).unwrap();
    assert_eq!(g.turn, 0);
    // draw two
    let mut g = mk(json!({"seats":3}));
    setup(
        &mut g,
        &[&[cd(0, D2), cd(0, 1)], &[cd(1, 2)], &[cd(2, 3)]],
        cd(0, 5),
    );
    play(&mut g, 0, 0).unwrap();
    assert_eq!(g.hands[1].len(), 3);
    assert_eq!(g.turn, 2);
}

#[test]
fn play_legality() {
    let mut g = mk(json!({"seats":2}));
    setup(
        &mut g,
        &[&[cd(1, 3), cd(0, 9), cd(4, WILD)], &[cd(1, 2)]],
        cd(0, 5),
    );
    assert!(play(&mut g, 0, 0).is_err()); // wrong colour & value
    assert!(g.act(0, &json!({"t":"play","i":2})).is_err()); // wild without colour
    assert!(g.act(0, &json!({"t":"play","i":2,"color":"W"})).is_err());
    assert!(play(&mut g, 0, 7).is_err());
    assert!(g.act(1, &json!({"t":"draw"})).is_err());
    g.act(0, &json!({"t":"play","i":2,"color":"G"})).unwrap();
    assert_eq!(g.color, 2);
}

#[test]
fn wild_draw_four_needs_no_colour_card() {
    let mut g = mk(json!({"seats":2}));
    setup(&mut g, &[&[cd(4, D4), cd(0, 1)], &[cd(1, 2)]], cd(0, 5));
    assert!(play(&mut g, 0, 0).is_err());
    g.hands[0] = vec![cd(4, D4), cd(1, 1)];
    assert!(play(&mut g, 0, 0).is_ok());
    assert_eq!(g.phase, Phase::Challenge);
    assert_eq!(g.view(1)["phase"], "challenge");
}

#[test]
fn challenge_rules() {
    // offender had red (legal colour) -> offender draws 4, challenger keeps turn
    let mut g = mk(json!({"seats":3}));
    setup(
        &mut g,
        &[&[cd(4, D4), cd(0, 1), cd(1, 9)], &[cd(1, 2)], &[cd(2, 3)]],
        cd(0, 5),
    );
    g.hands[0] = vec![cd(4, D4), cd(0, 1), cd(1, 9)];
    g.ch_illegal = false;
    // D4 itself is illegal here (holds a red); force the state of a cheating play
    g.hands[0] = vec![cd(4, D4), cd(1, 9)];
    play(&mut g, 0, 0).unwrap();
    g.hands[0].push(cd(0, 4));
    g.ch_illegal = true;
    let before = g.hands[0].len();
    g.act(1, &json!({"t":"challenge"})).unwrap();
    assert_eq!(g.hands[0].len(), before + 4);
    assert_eq!(g.turn, 1);
    assert_eq!(g.phase, Phase::Play);
    // failed challenge -> challenger draws 6 and loses turn
    let mut g = mk(json!({"seats":3}));
    setup(
        &mut g,
        &[&[cd(4, D4), cd(1, 9)], &[cd(1, 2)], &[cd(2, 3)]],
        cd(0, 5),
    );
    play(&mut g, 0, 0).unwrap();
    assert!(!g.ch_illegal);
    g.act(1, &json!({"t":"challenge"})).unwrap();
    assert_eq!(g.hands[1].len(), 7);
    assert_eq!(g.turn, 2);
    // accept -> draws 4 and loses turn
    let mut g = mk(json!({"seats":3}));
    setup(
        &mut g,
        &[&[cd(4, D4), cd(1, 9)], &[cd(1, 2)], &[cd(2, 3)]],
        cd(0, 5),
    );
    play(&mut g, 0, 0).unwrap();
    assert!(g.act(1, &json!({"t":"draw"})).is_err());
    g.act(1, &json!({"t":"accept"})).unwrap();
    assert_eq!(g.hands[1].len(), 5);
    assert_eq!(g.turn, 2);
}

#[test]
fn draw_then_play_or_pass() {
    let mut g = mk(json!({"seats":2}));
    setup(&mut g, &[&[cd(1, 3)], &[cd(1, 2)]], cd(0, 5));
    g.draw.push(cd(0, 8)); // playable
    g.act(0, &json!({"t":"draw"})).unwrap();
    assert_eq!(g.phase, Phase::Drawn);
    assert!(g.act(0, &json!({"t":"draw"})).is_err());
    assert!(play(&mut g, 0, 0).is_err()); // only the drawn card
    g.act(0, &json!({"t":"pass"})).unwrap();
    assert_eq!(g.turn, 1);
    assert!(g.act(1, &json!({"t":"pass"})).is_err());
    // unplayable drawn card passes automatically
    g.draw.push(cd(3, 8));
    g.act(1, &json!({"t":"draw"})).unwrap();
    assert_eq!(g.turn, 0);
}

#[test]
fn uno_call_and_catch() {
    let mut g = mk(json!({"seats":3}));
    setup(
        &mut g,
        &[
            &[cd(0, 1), cd(0, 2), cd(1, 4)],
            &[cd(1, 2), cd(1, 3)],
            &[cd(2, 3)],
        ],
        cd(0, 5),
    );
    play(&mut g, 0, 0).unwrap(); // 2 cards left, fine
    assert_eq!(g.catch, None);
    // seat 1 plays down to 1 card without calling
    g.act(1, &json!({"t":"play","i":0,"color":"R"}))
        .unwrap_err();
    g.discard.push(cd(1, 9));
    g.color = 1;
    g.act(1, &json!({"t":"play","i":0})).unwrap();
    assert_eq!(g.catch, Some(1));
    assert_eq!(g.view(0)["catchable"], json!([1]));
    assert!(g.view(0)["legal"]
        .as_array()
        .unwrap()
        .contains(&json!("catch")));
    assert!(g.act(1, &json!({"t":"catch","target":1})).is_err());
    assert!(g.act(0, &json!({"t":"catch","target":2})).is_err());
    let h = g.hands[1].len();
    g.act(0, &json!({"t":"catch","target":1})).unwrap(); // out of turn catch (seat 2 to move)
    assert_eq!(g.hands[1].len(), h + 2);
    assert_eq!(g.catch, None);
    assert!(g.act(0, &json!({"t":"catch","target":1})).is_err());
}

#[test]
fn uno_flag_prevents_catch_and_next_action_clears() {
    let mut g = mk(json!({"seats":3}));
    setup(
        &mut g,
        &[
            &[cd(0, 1), cd(0, 2)],
            &[cd(1, 2), cd(1, 3)],
            &[cd(2, 3), cd(2, 4)],
        ],
        cd(0, 5),
    );
    g.act(0, &json!({"t":"play","i":0,"uno":true})).unwrap();
    assert_eq!(g.catch, None);
    assert!(g.called[0]);
    let mut g = mk(json!({"seats":3}));
    setup(
        &mut g,
        &[
            &[cd(0, 1), cd(0, 2)],
            &[cd(1, 2), cd(1, 3)],
            &[cd(2, 3), cd(2, 4)],
        ],
        cd(0, 5),
    );
    play(&mut g, 0, 0).unwrap();
    assert_eq!(g.catch, Some(0));
    g.act(1, &json!({"t":"draw"})).unwrap(); // next seat acts -> too late
    assert_eq!(g.catch, None);
    // calling in time removes the catch
    let mut g = mk(json!({"seats":3}));
    setup(
        &mut g,
        &[&[cd(0, 1), cd(0, 2)], &[cd(1, 2)], &[cd(2, 3)]],
        cd(0, 5),
    );
    play(&mut g, 0, 0).unwrap();
    g.act(0, &json!({"t":"uno"})).unwrap();
    assert_eq!(g.catch, None);
    assert!(g.act(0, &json!({"t":"uno"})).is_err());
    assert!(g.act(2, &json!({"t":"uno"})).is_ok());
    let mut g = mk(json!({"seats":3}));
    assert!(g.act(0, &json!({"t":"uno"})).is_err()); // 7 cards
}

#[test]
fn win_and_points() {
    let mut g = mk(json!({"seats":3}));
    setup(
        &mut g,
        &[&[cd(0, 1)], &[cd(1, 2), cd(4, D4)], &[cd(2, SKIP)]],
        cd(0, 5),
    );
    let ev = play(&mut g, 0, 0).unwrap();
    assert!(ev.iter().any(|e| e["e"] == "win"));
    assert_eq!(g.winner(), Some(0));
    assert_eq!(g.stats(0)["points"], 2 + 50 + 20);
    assert!(g.current().is_none());
    assert!(g.act(1, &json!({"t":"draw"})).is_err());
}

#[test]
fn reshuffle_keeps_top() {
    let mut g = mk(json!({"seats":2}));
    let mut ev = vec![];
    for _ in 0..20 {
        if let Some(c) = g.draw.pop() {
            g.discard.push(c);
        }
    }
    let total = g.counts_ok();
    let top = g.top();
    let n = g.draw.len();
    g.draw_cards(0, n + 5, &mut ev);
    assert!(ev.iter().any(|e| e["e"] == "reshuffle"));
    assert_eq!(g.top(), top);
    assert_eq!(g.counts_ok(), total);
}

#[test]
fn house_stack() {
    let mut g = mk(json!({"seats":3,"mode":"house","opts":{"seven_zero":false}}));
    setup(
        &mut g,
        &[&[cd(0, D2), cd(0, 1)], &[cd(1, D2), cd(1, 3)], &[cd(2, 3)]],
        cd(0, 5),
    );
    play(&mut g, 0, 0).unwrap();
    assert_eq!(g.pending, 2);
    assert_eq!(g.view(1)["playable"], json!([0]));
    assert!(play(&mut g, 1, 1).is_err());
    play(&mut g, 1, 0).unwrap();
    assert_eq!(g.pending, 4);
    let n = g.hands[2].len();
    g.act(2, &json!({"t":"draw"})).unwrap();
    assert_eq!(g.hands[2].len(), n + 4);
    assert_eq!((g.pending, g.turn), (0, 0));
    // d4 on d4
    let mut g = mk(json!({"seats":3,"mode":"house"}));
    setup(
        &mut g,
        &[&[cd(4, D4), cd(1, 1)], &[cd(4, D4), cd(0, 3)], &[cd(2, 3)]],
        cd(0, 5),
    );
    play(&mut g, 0, 0).unwrap();
    assert_eq!(g.phase, Phase::Challenge);
    g.act(1, &json!({"t":"play","i":0,"color":"B","swap":0}))
        .unwrap();
    assert_eq!((g.pending, g.phase, g.turn), (8, Phase::Play, 2));
    g.act(2, &json!({"t":"draw"})).unwrap();
    assert_eq!(g.hands[2].len(), 9);
}

#[test]
fn classic_ignores_house_opts() {
    let g = mk(json!({"seats":3,"mode":"classic","opts":{"stack":true,"seven_zero":true}}));
    assert!(!g.stack && !g.seven_zero);
    assert!(g.rules().len() <= 6);
    let h = mk(json!({"seats":3,"mode":"house"}));
    assert!(h.rules().iter().any(|r| r.contains("stack")));
    let h = mk(json!({"seats":3,"mode":"house","opts":{"stack":false,"seven_zero":false}}));
    assert!(!h.rules().iter().any(|r| r.contains("House")));
}

#[test]
fn seven_zero() {
    let mut g = mk(json!({"seats":3,"mode":"house"}));
    setup(
        &mut g,
        &[
            &[cd(0, 7), cd(0, 1)],
            &[cd(1, 2), cd(1, 3), cd(1, 4)],
            &[cd(2, 3)],
        ],
        cd(0, 5),
    );
    assert!(g.act(0, &json!({"t":"play","i":0})).is_err()); // swap missing
    assert!(g.act(0, &json!({"t":"play","i":0,"swap":0})).is_err());
    assert!(g.act(0, &json!({"t":"play","i":0,"swap":9})).is_err());
    g.act(0, &json!({"t":"play","i":0,"swap":1})).unwrap();
    assert_eq!(g.hands[0].len(), 3);
    assert_eq!(g.hands[1].len(), 1);
    // rotate
    let mut g = mk(json!({"seats":3,"mode":"house"}));
    setup(
        &mut g,
        &[&[cd(0, 0), cd(0, 1)], &[cd(1, 2), cd(1, 3)], &[cd(2, 3)]],
        cd(0, 5),
    );
    play(&mut g, 0, 0).unwrap();
    assert_eq!(g.hands[1], vec![cd(0, 1)]);
    assert_eq!(g.hands[2], vec![cd(1, 2), cd(1, 3)]);
    assert_eq!(g.hands[0], vec![cd(2, 3)]);
}

#[test]
fn garbage_actions_change_nothing() {
    let mut g = mk(json!({"seats":3,"mode":"house","seed":4}));
    let before: Vec<Value> = (-1..3).map(|s| g.view(s)).collect();
    let bad = [
        json!(null),
        json!(5),
        json!("draw"),
        json!({}),
        json!({"t":3}),
        json!({"t":"play"}),
        json!({"t":"play","i":-1}),
        json!({"t":"play","i":"0"}),
        json!({"t":"play","i":1e9}),
        json!({"t":"play","i":0,"uno":"x"}),
        json!({"t":"pass"}),
        json!({"t":"challenge"}),
        json!({"t":"accept"}),
        json!({"t":"catch"}),
        json!({"t":"catch","target":"a"}),
        json!({"t":"catch","target":1}),
        json!({"t":"uno"}),
        json!({"t":"fly"}),
    ];
    for a in &bad {
        assert!(g.act(0, a).is_err(), "{a}");
    }
    assert!(g.act(1, &json!({"t":"draw"})).is_err());
    assert!(g.act(77, &json!({"t":"draw"})).is_err());
    let after: Vec<Value> = (-1..3).map(|s| g.view(s)).collect();
    assert_eq!(before, after);
}

#[test]
fn bad_cfg() {
    assert!(Uno::new(&json!({"seats":1})).is_err());
    assert!(Uno::new(&json!({"seats":7})).is_err());
    assert!(Uno::new(&json!({"mode":"zzz"})).is_err());
    assert!(Uno::new(&json!({"opts":{"stack":1}})).is_err());
    assert!(Uno::new(&json!({"seed":[]})).is_err());
    assert!(Uno::new(&json!({"seats":6})).is_ok());
}

#[test]
fn views_do_not_leak() {
    let g = mk(json!({"seats":4,"seed":11}));
    let p = g.view(-1);
    assert!(p.get("hand").is_none());
    let s = p.to_string();
    for h in &g.hands {
        for c in h {
            // a hand card can coincide with the top card; check structurally instead
            let _ = c;
        }
    }
    assert!(!s.contains("\"hand\""));
    let v1 = g.view(1);
    assert_eq!(v1["hand"].as_array().unwrap().len(), 7);
    assert_eq!(v1["counts"], json!([7, 7, 7, 7]));
    assert!(v1["playable"].as_array().unwrap().is_empty());
    assert_eq!(
        g.view(0)["hand"],
        Value::Array(g.hands[0].iter().map(|c| c.json()).collect())
    );
    // events never reveal drawn cards
    let mut g = mk(json!({"seats":2,"seed":3}));
    setup(&mut g, &[&[cd(1, 3)], &[cd(1, 2)]], cd(0, 5));
    let ev = g.act(0, &json!({"t":"draw"})).unwrap();
    assert!(ev.iter().all(|e| e.get("card").is_none()));
}

fn playout(cfg: Value, levels: [u8; 6]) -> Uno {
    let mut g = Uno::new(&cfg).unwrap();
    for step in 0..20_000 {
        let Some(seat) = g.current() else {
            return g;
        };
        let a = g.ai(levels[seat]).expect("ai");
        let ev = g
            .act(seat, &a)
            .unwrap_or_else(|e| panic!("ai illegal {a}: {e} step {step} cfg {cfg}"));
        assert!(ev.iter().all(|e| e.get("e").is_some()));
        assert_eq!(g.counts_ok(), 108, "conservation after {a}");
        for h in &g.hands {
            assert!(h.len() <= 108);
        }
        assert!(!g.discard.is_empty());
        // public view never holds a hand
        assert!(g.view(-1).get("hand").is_none());
        let Some(cur) = g.current() else {
            return g;
        };
        let v = g.view(cur as i32);
        for i in v["playable"].as_array().unwrap() {
            assert!((i.as_u64().unwrap() as usize) < g.hands[cur].len());
        }
        assert!(!v["legal"].as_array().unwrap().is_empty());
    }
    panic!("no termination {cfg}");
}

#[test]
fn random_playouts() {
    let mut count = 0;
    let mut wins = 0;
    for seats in 2..=6usize {
        let combos: [(&str, bool, bool); 5] = [
            ("classic", true, true),
            ("house", true, true),
            ("house", false, true),
            ("house", true, false),
            ("house", false, false),
        ];
        for (mode, stack, sz) in combos {
            for seed in 0..8u32 {
                let cfg = json!({"seats":seats,"mode":mode,"seed":seed*104729+seats as u32,
                    "opts":{"stack":stack,"seven_zero":sz}});
                let l = |k: u32| ((seed + k) % 3 + 1) as u8;
                let g = playout(cfg, [l(0), l(1), l(2), l(0), l(1), 3]);
                let w = g.winner().expect("winner");
                assert!(g.hands[w].is_empty());
                assert_eq!(g.stats(w)["won"], 1);
                wins += 1;
                count += 1;
            }
        }
    }
    assert!(count >= 200 && wins == count, "{count}");
}

#[test]
fn deterministic() {
    let cfg = json!({"seats":5,"mode":"house","seed":99});
    let a = playout(cfg.clone(), [3, 2, 1, 3, 2, 1]);
    let b = playout(cfg, [3, 2, 1, 3, 2, 1]);
    assert_eq!(a.view(-1), b.view(-1));
    assert_eq!(a.hands, b.hands);
}

#[test]
fn ai_catches_and_stacks() {
    let mut g = mk(json!({"seats":3}));
    setup(
        &mut g,
        &[&[cd(0, 1), cd(0, 2)], &[cd(1, 2), cd(0, 3)], &[cd(2, 3)]],
        cd(0, 5),
    );
    play(&mut g, 0, 0).unwrap();
    // seat 1 (level 2) catches seat 0
    assert_eq!(g.ai(2).unwrap(), json!({"t":"catch","target":0}));
    assert_ne!(g.ai(1).unwrap()["t"], "catch");
}
