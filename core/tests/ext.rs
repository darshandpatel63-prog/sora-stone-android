use serde_json::{json, Value};
use sora_core::Session;

fn call(s: &mut Session, cmd: &str, a: Value) -> Value {
    serde_json::from_str(&s.call(cmd, &a, 1_000_000, "2026-12-21")).unwrap()
}

#[test]
fn table_games_play_through_the_command_api() {
    for game in ["ludo", "isto", "snl", "uno"] {
        let mut s = Session::new("", 1_000_000, "2026-12-21");
        let o = call(
            &mut s,
            "tb_new",
            json!({"slot":"local","game":game,"vseat":0,
            "cfg":{"seats":3,"mode":if game == "isto" { "ashta" } else { "classic" },"seed":7}}),
        );
        assert_eq!(o["tb"]["ok"], true, "{game}: {o}");
        assert!(o["tb"]["rules"].as_array().unwrap().len() > 2);
        let mut steps = 0;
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
        assert!(!v["tb"]["winner"].is_null(), "{game} did not finish");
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
    assert_eq!(st["x"]["gm"]["daily"].as_array().unwrap().len(), 10);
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
    assert!(cat["xcat"]["table"]["items"].as_array().unwrap().len() == 60);
    // saves round trip
    let t = s.save_x("table");
    assert!(!s.load_x("table", &t));
}
