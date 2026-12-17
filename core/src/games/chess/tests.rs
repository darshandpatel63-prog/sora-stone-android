#![allow(clippy::field_reassign_with_default)]
use super::bot::choose;
use super::game::*;
use super::pos::*;

fn p(fen: &str) -> Position {
    Position::from_fen(fen).unwrap()
}

#[test]
fn perft_start_position() {
    let s = Position::default();
    assert_eq!(perft(&s, 1), 20);
    assert_eq!(perft(&s, 2), 400);
    assert_eq!(perft(&s, 3), 8902);
    assert_eq!(perft(&s, 4), 197_281);
}

#[test]
fn perft_kiwipete_castling_ep_promo() {
    let k = p("r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1");
    assert_eq!(perft(&k, 1), 48);
    assert_eq!(perft(&k, 2), 2039);
    assert_eq!(perft(&k, 3), 97_862);
}

#[test]
fn perft_position3_endgame_ep() {
    let x = p("8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1");
    assert_eq!(perft(&x, 1), 14);
    assert_eq!(perft(&x, 2), 191);
    assert_eq!(perft(&x, 3), 2812);
    assert_eq!(perft(&x, 4), 43_238);
}

#[test]
fn perft_position4_promotions() {
    let x = p("r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1");
    assert_eq!(perft(&x, 1), 6);
    assert_eq!(perft(&x, 2), 264);
    assert_eq!(perft(&x, 3), 9467);
}

#[test]
fn perft_position5() {
    let x = p("rnbq1k1r/pp1Pbppp/2p5/8/2B5/8/PPP1NnPP/RNBQK2R w KQ - 1 8");
    assert_eq!(perft(&x, 1), 44);
    assert_eq!(perft(&x, 2), 1486);
    assert_eq!(perft(&x, 3), 62_379);
}

#[test]
fn fen_roundtrip() {
    for f in [
        START_FEN,
        "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1",
        "8/8/8/4k3/8/8/4P3/4K3 b - - 12 40",
    ] {
        assert_eq!(p(f).to_fen(), f);
    }
}

fn play_all(g: &mut ChessGame, moves: &[&str]) {
    for (i, m) in moves.iter().enumerate() {
        g.play(m, 1000 + i as i64)
            .unwrap_or_else(|e| panic!("{m}: {e}"));
    }
}

fn fresh() -> ChessGame {
    let mut g = ChessGame::default();
    g.new_match(MatchConfig::default(), 0);
    g
}

#[test]
fn fools_mate_is_checkmate_with_san() {
    let mut g = fresh();
    play_all(&mut g, &["f2f3", "e7e5", "g2g4", "d8h4"]);
    assert_eq!(g.result, "0-1");
    assert_eq!(g.reason, "checkmate");
    assert_eq!(g.san.last().unwrap(), "Qh4#");
    assert!(g.play("a2a3", 9999).is_err(), "no moves after the game");
}

#[test]
fn stalemate_detected() {
    let mut g = fresh();
    g.start_fen = "7k/5Q2/6K1/8/8/8/8/8 w - - 0 1".into();
    g.pos = p(&g.start_fen);
    g.keys = vec![g.pos.key()];
    g.play("f7f7", 1).ok();
    g.play("f7g7", 2).ok(); // Qg7 is mate; use Qf7-f8? choose a stalemating move instead
                            // restart with a real stalemate set-up
    let mut g = fresh();
    g.start_fen = "k7/8/1K6/8/8/8/8/2Q5 w - - 0 1".into();
    g.pos = p(&g.start_fen);
    g.keys = vec![g.pos.key()];
    g.play("c1c7", 1).unwrap();
    assert_eq!(g.result, "1/2-1/2");
    assert_eq!(g.reason, "stalemate");
}

#[test]
fn castling_rules() {
    // legal both sides
    let x = p("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1");
    let ucis: Vec<String> = x.legal_moves().iter().map(|m| m.uci()).collect();
    assert!(ucis.contains(&"e1g1".to_string()) && ucis.contains(&"e1c1".to_string()));
    // not through an attacked square (f1 attacked by rook on f8)
    let y = p("5r1k/8/8/8/8/8/8/R3K2R w KQ - 0 1");
    let ucis: Vec<String> = y.legal_moves().iter().map(|m| m.uci()).collect();
    assert!(!ucis.contains(&"e1g1".to_string()) && ucis.contains(&"e1c1".to_string()));
    // not out of check
    let z = p("4r2k/8/8/8/8/8/8/R3K2R w KQ - 0 1");
    let ucis: Vec<String> = z.legal_moves().iter().map(|m| m.uci()).collect();
    assert!(!ucis.contains(&"e1g1".to_string()) && !ucis.contains(&"e1c1".to_string()));
    // right lost after the rook moved
    let mut g = fresh();
    play_all(&mut g, &["g1f3", "g8f6", "h1g1", "h8g8", "g1h1", "g8h8"]);
    assert_eq!(g.pos.castling & 1, 0);
    assert_eq!(g.pos.castling & 4, 0);
}

#[test]
fn en_passant_only_immediately() {
    let mut g = fresh();
    play_all(&mut g, &["e2e4", "a7a6", "e4e5", "d7d5"]);
    assert!(g.legal_uci().contains(&"e5d6".to_string()));
    play_all(&mut g, &["h2h3", "a6a5"]);
    assert!(!g.legal_uci().contains(&"e5d6".to_string()));
    // capture removes the pawn
    let mut g = fresh();
    play_all(&mut g, &["e2e4", "a7a6", "e4e5", "d7d5", "e5d6"]);
    assert_eq!(g.pos.board[35], 0, "captured pawn on d5 removed");
}

#[test]
fn promotion_choices_and_san() {
    let x = p("8/P6k/8/8/8/8/8/K7 w - - 0 1");
    let promos: Vec<String> = x
        .legal_moves()
        .iter()
        .filter(|m| m.from == 48)
        .map(|m| m.uci())
        .collect();
    for s in ["a7a8q", "a7a8r", "a7a8b", "a7a8n"] {
        assert!(promos.contains(&s.to_string()), "{s}");
    }
    assert_eq!(x.san(parse_uci("a7a8n").unwrap()), "a8=N");
}

#[test]
fn pinned_piece_and_check_evasion() {
    // knight pinned to king cannot move
    let x = p("4r1k1/8/8/8/8/8/4N3/4K3 w - - 0 1");
    assert!(x.legal_moves().iter().all(|m| m.from != 12));
    // must answer check
    let y = p("4r1k1/8/8/8/8/8/8/R3K3 w - - 0 1");
    assert!(
        y.legal_moves()
            .iter()
            .all(|m| m.from == 4 || m.to == 4 || m.to % 8 == 4),
        "only king moves or blocks on the e-file"
    );
}

#[test]
fn insufficient_material_cases() {
    assert!(p("8/8/8/4k3/8/8/8/4K3 w - - 0 1").insufficient_material());
    assert!(p("8/8/8/4k3/8/8/8/3BK3 w - - 0 1").insufficient_material());
    assert!(p("8/8/8/4k3/8/8/8/3NK3 w - - 0 1").insufficient_material());
    assert!(
        !p("8/8/8/4k3/8/8/8/3NNK2 w - - 0 1").insufficient_material(),
        "two knights can still mate in theory"
    );
    assert!(!p("8/8/8/4k3/8/8/4P3/4K3 w - - 0 1").insufficient_material());
    // bishops on the same colour: dead; opposite colours: not dead
    // same-coloured bishops (c1 and a3 are both dark): dead; c1 + f1 are opposite colours: not dead
    assert!(p("4k3/8/8/8/8/B7/8/2B1K3 w - - 0 1").insufficient_material());
    assert!(!p("4k3/8/8/8/8/8/8/2B1KB2 w - - 0 1").insufficient_material());
}

#[test]
fn repetition_claim_and_fivefold() {
    let mut g = fresh();
    let cycle = ["g1f3", "g8f6", "f3g1", "f6g8"];
    for _ in 0..2 {
        play_all(&mut g, &cycle);
    }
    assert!(g.can_claim_draw(), "threefold");
    assert!(!g.finished());
    assert!(g.claim_draw(5));
    assert_eq!(g.reason, "threefold repetition");
    let mut g = fresh();
    for _ in 0..4 {
        play_all(&mut g, &cycle);
    }
    assert_eq!(g.reason, "fivefold repetition");
}

#[test]
fn fifty_move_claim_and_seventy_five_auto() {
    let mut g = fresh();
    g.start_fen = "4k3/8/8/8/8/8/8/R3K3 w - - 99 80".into();
    g.pos = p(&g.start_fen);
    g.keys = vec![g.pos.key()];
    g.play("a1a2", 1).unwrap();
    assert!(g.can_claim_draw());
    let mut g = fresh();
    g.start_fen = "4k3/8/8/8/8/8/8/R3K3 w - - 149 120".into();
    g.pos = p(&g.start_fen);
    g.keys = vec![g.pos.key()];
    g.play("a1a2", 1).unwrap();
    assert_eq!(g.reason, "75-move rule");
}

#[test]
fn checkmate_beats_move_rule() {
    let mut g = fresh();
    g.start_fen = "7k/8/5KQ1/8/8/8/8/8 w - - 149 90".into();
    g.pos = p(&g.start_fen);
    g.keys = vec![g.pos.key()];
    g.play("g6g7", 1).unwrap();
    assert_eq!(g.reason, "checkmate");
}

#[test]
fn clocks_increment_timeout_and_illegal_moves() {
    let mut cfg = MatchConfig::default();
    cfg.base_ms = 60_000;
    cfg.inc_ms = 2_000;
    let mut g = ChessGame::default();
    g.new_match(cfg, 0);
    // illegal move: nothing changes
    assert!(g.play("e2e5", 5_000).is_err());
    assert_eq!(
        g.white_ms, 55_000,
        "time was charged by the tick, move rejected"
    );
    g.play("e2e4", 10_000).unwrap();
    assert_eq!(g.white_ms, 50_000 + 2_000, "50s left + 2s increment");
    assert_eq!(
        g.black_ms, 60_000,
        "black's clock has not started running yet"
    );
    // only the side to move loses time
    g.tick(14_000);
    assert_eq!((g.white_ms, g.black_ms), (52_000, 56_000));
    // timeout vs enough material
    g.tick(14_000 + 56_001);
    assert_eq!(g.result, "1-0");
    assert_eq!(g.reason, "timeout");
}

#[test]
fn unlimited_time_never_times_out() {
    let mut g = fresh();
    g.tick(10_000_000_000);
    assert!(!g.finished());
    assert!(g.play("e2e4", 10_000_000_001).is_ok());
}

#[test]
fn timeout_vs_insufficient_material_is_a_draw() {
    let mut cfg = MatchConfig::default();
    cfg.base_ms = 1_000;
    let mut g = ChessGame::default();
    g.new_match(cfg, 0);
    g.start_fen = "8/8/8/4k3/8/8/8/R3K3 b - - 0 1".into();
    g.pos = p(&g.start_fen);
    g.black_ms = 500;
    g.tick(1_000);
    // black (king only) ran out, white has a rook -> white wins
    assert_eq!(g.result, "1-0");
    let mut g2 = ChessGame::default();
    let mut cfg = MatchConfig::default();
    cfg.base_ms = 1_000;
    g2.new_match(cfg, 0);
    g2.start_fen = "8/8/8/4k3/8/8/8/4K1B1 b - - 0 1".into();
    g2.pos = p(&g2.start_fen);
    g2.black_ms = 500;
    g2.tick(1_000);
    assert_eq!(g2.result, "1/2-1/2", "white has only a bishop: cannot mate");
}

#[test]
fn draw_offer_resign_and_undo_rules() {
    let mut g = fresh();
    g.offer_draw(true);
    assert!(!g.accept_draw(true, 1), "cannot accept your own offer");
    assert!(g.accept_draw(false, 2));
    assert_eq!(g.reason, "agreement");
    let mut g = fresh();
    g.resign(true, 3);
    assert_eq!(g.result, "0-1");
    // undo only when enabled
    let mut g = fresh();
    g.play("e2e4", 1).unwrap();
    assert!(!g.undo(1));
    g.cfg.casual_undo = true;
    assert!(g.undo(1));
    assert_eq!(g.pos.to_fen(), START_FEN);
}

#[test]
fn save_roundtrip_and_corruption() {
    let mut g = fresh();
    play_all(&mut g, &["e2e4", "e7e5", "g1f3"]);
    g.settings.theme = 3;
    let (g2, rec) = ChessGame::from_json(&g.to_json());
    assert!(!rec);
    assert_eq!(g2.pos.to_fen(), g.pos.to_fen());
    assert_eq!(g2.san, g.san);
    assert_eq!(g2.settings.theme, 3);
    for bad in ["{oops", "{\"uci\":[\"e2e5\"]}", "{\"uci\":[\"zzzz\"]}"] {
        let (f, rec) = ChessGame::from_json(bad);
        assert!(rec, "{bad}");
        assert!(!f.active);
    }
}

#[test]
fn san_disambiguation() {
    let x = p("4k3/8/8/8/8/8/4K3/R6R w - - 0 1");
    assert_eq!(x.san(parse_uci("a1d1").unwrap()), "Rad1");
    assert_eq!(x.san(parse_uci("h1d1").unwrap()), "Rhd1");
    let y = p("4k3/8/8/8/R7/8/8/R3K3 w - - 0 1");
    assert_eq!(y.san(parse_uci("a1a2").unwrap()), "R1a2");
}

#[test]
fn bot_moves_are_always_legal_at_every_level() {
    let fens = [
        START_FEN,
        "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1",
        "8/P6k/8/8/8/8/8/K7 w - - 0 1",
        "4k3/8/8/8/8/8/4q3/4K3 w - - 0 1",
    ];
    for level in 0..5u8 {
        for f in fens {
            let pos = p(f);
            let mv = choose(f, level, 7 + level as u32).expect("move");
            assert!(
                pos.legal_moves().contains(&parse_uci(&mv).unwrap()),
                "level {level} {f} {mv}"
            );
        }
    }
    assert!(
        choose("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1", 2, 1).is_none(),
        "no legal move"
    );
}

#[test]
fn bot_finds_mate_in_one_and_takes_free_queen() {
    let mate = choose("6k1/5ppp/8/8/8/8/8/R3K3 w - - 0 1", 2, 3).unwrap();
    assert_eq!(mate, "a1a8");
    let free = choose("4k3/8/8/3q4/8/8/8/3RK3 w - - 0 1", 3, 3).unwrap();
    assert_eq!(free, "d1d5");
}

#[test]
fn bot_can_finish_a_game_against_itself_with_legal_moves_only() {
    let mut g = fresh();
    let mut n = 0;
    while !g.finished() && n < 160 {
        let mv = choose(&g.pos.to_fen(), 1, n as u32 + 1).unwrap();
        g.play(&mv, n as i64).unwrap();
        n += 1;
    }
    assert!(n > 10);
}
