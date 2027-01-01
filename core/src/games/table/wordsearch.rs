//! Word-search in Gujarati or English: 8x8 to 14x14, solo or a race for 2-4 players on the same
//! grid. A cell holds one akshara (grapheme cluster), so conjuncts such as ક્ષ stay together.
//! Where the words are hidden never leaves the engine until they are found.
use super::Engine;
use crate::rng::Rng;
use serde_json::{json, Value};

const THEMES: [&str; 4] = ["Animals", "Fruits", "Cities", "Tech"];

const GUJARATI: [&str; 4] = [
    "સિંહ વાઘ હાથી ઘોડો ગાય ભેંસ ઊંટ વાંદરો રીંછ હરણ સસલું બકરી કૂતરો બિલાડી શિયાળ ગધેડો મગર કાચબો મોર પોપટ કબૂતર ખિસકોલી જિરાફ ઝીબ્રા દેડકો",
    "કેરી કેળું સફરજન સંતરું દ્રાક્ષ પપૈયું તરબૂચ ચીકુ જામફળ દાડમ અનાનસ લીંબુ નાળિયેર સીતાફળ જાંબુ બોર અંજીર ખજૂર મોસંબી ટેટી આમળાં કીવી લીચી પીચ",
    "અમદાવાદ સુરત વડોદરા રાજકોટ ભાવનગર જામનગર જૂનાગઢ ગાંધીનગર આણંદ નડિયાદ ભરૂચ વલસાડ નવસારી મહેસાણા પાટણ પોરબંદર દ્વારકા ભુજ મોરબી અમરેલી દાહોદ ગોધરા પાલનપુર હિંમતનગર વાપી",
    "મોબાઇલ કમ્પ્યુટર કીબોર્ડ માઉસ સ્ક્રીન બેટરી ચાર્જર કેમેરા ઇન્ટરનેટ રાઉટર પ્રિન્ટર સર્વર નેટવર્ક પાસવર્ડ ફાઇલ ફોલ્ડર બ્રાઉઝર સોફ્ટવેર ડેટા કોડ રોબોટ સ્પીકર લેપટોપ ટેબ્લેટ",
];

const ENGLISH: [&str; 4] = [
    "LION TIGER ELEPHANT HORSE CAMEL MONKEY BEAR DEER RABBIT GOAT DOG CAT FOX DONKEY CROCODILE TURTLE PEACOCK PARROT PIGEON SQUIRREL GIRAFFE ZEBRA FROG COW BUFFALO",
    "MANGO BANANA APPLE ORANGE GRAPES PAPAYA MELON GUAVA POMEGRANATE PINEAPPLE LEMON COCONUT FIG DATES KIWI LYCHEE PEACH PLUM CHERRY PEAR APRICOT BERRY LIME OLIVE",
    "AHMEDABAD SURAT VADODARA RAJKOT BHAVNAGAR JAMNAGAR JUNAGADH ANAND NADIAD BHARUCH VALSAD NAVSARI MEHSANA PATAN PORBANDAR DWARKA BHUJ MORBI AMRELI DAHOD GODHRA PALANPUR VAPI",
    "MOBILE COMPUTER KEYBOARD MOUSE SCREEN BATTERY CHARGER CAMERA INTERNET ROUTER PRINTER SERVER NETWORK PASSWORD FILE FOLDER BROWSER SOFTWARE DATA CODE ROBOT SPEAKER LAPTOP TABLET",
];

/// Splits a word into aksharas: vowel signs stay with their letter, and a virama joins the next
/// consonant into the same cell.
pub fn aksharas(word: &str) -> Vec<String> {
    let mut out: Vec<String> = vec![];
    let mut joined = false;
    for c in word.chars() {
        let mark = matches!(c,
            '\u{0A81}'..='\u{0A83}' | '\u{0ABC}' | '\u{0ABE}'..='\u{0ACD}' | '\u{0AE2}'..='\u{0AE3}' | '\u{200C}' | '\u{200D}');
        match out.last_mut() {
            Some(last) if mark || joined => last.push(c),
            _ => out.push(c.to_string()),
        }
        joined = c == '\u{0ACD}';
    }
    out
}

/// (row step, column step): easy uses the first 2, medium the first 4, hard all 8.
const DIRS: [(i64, i64); 8] = [
    (0, 1),
    (1, 0),
    (1, 1),
    (-1, 1),
    (0, -1),
    (-1, 0),
    (-1, -1),
    (1, -1),
];

struct Word {
    text: String,
    parts: Vec<String>,
    /// where the generator put it
    cells: Vec<usize>,
}

#[derive(Clone, Default)]
struct Player {
    /// per word: the cells the player marked
    found: Vec<Option<Vec<usize>>>,
    hinted: Vec<usize>,
    hints_used: u32,
    out: bool,
}

pub struct WordSearch {
    n: usize,
    grid: Vec<String>,
    words: Vec<Word>,
    players: Vec<Player>,
    theme: usize,
    gujarati: bool,
    dirs: usize,
    hints: u32,
    winner: Option<usize>,
}

/// The cells of the straight line from `a` to `b`, or None when they are not in one line.
fn line(n: usize, a: usize, b: usize) -> Option<Vec<usize>> {
    let (ar, ac) = ((a / n) as i64, (a % n) as i64);
    let (dr, dc) = ((b / n) as i64 - ar, (b % n) as i64 - ac);
    if a == b || (dr != 0 && dc != 0 && dr.abs() != dc.abs()) {
        return None;
    }
    let len = dr.abs().max(dc.abs());
    Some(
        (0..=len)
            .map(|k| ((ar + dr.signum() * k) * n as i64 + ac + dc.signum() * k) as usize)
            .collect(),
    )
}

fn place(
    grid: &mut [String],
    n: usize,
    parts: &[String],
    dirs: usize,
    rng: &mut Rng,
) -> Option<Vec<usize>> {
    for _ in 0..300 {
        let (dr, dc) = DIRS[rng.below(dirs)];
        let (r, c) = (rng.below(n) as i64, rng.below(n) as i64);
        let steps = parts.len() as i64 - 1;
        let (er, ec) = (r + dr * steps, c + dc * steps);
        if er < 0 || er >= n as i64 || ec < 0 || ec >= n as i64 {
            continue;
        }
        let cells: Vec<usize> = (0..parts.len() as i64)
            .map(|k| ((r + dr * k) * n as i64 + c + dc * k) as usize)
            .collect();
        if cells
            .iter()
            .zip(parts)
            .all(|(&i, p)| grid[i].is_empty() || &grid[i] == p)
        {
            for (&i, p) in cells.iter().zip(parts) {
                grid[i] = p.clone();
            }
            return Some(cells);
        }
    }
    None
}

impl WordSearch {
    pub fn new(cfg: &Value) -> Result<Self, String> {
        let n = super::opt_i64(cfg, "size", 10);
        if !(8..=14).contains(&n) {
            return Err("grid must be 8 to 14".into());
        }
        let n = n as usize;
        let seats = cfg.get("seats").and_then(|x| x.as_u64()).unwrap_or(1);
        if !(1..=4).contains(&seats) {
            return Err("1 to 4 players".into());
        }
        let dirs = match cfg.get("mode").and_then(|x| x.as_str()) {
            Some("medium") => 4,
            Some("hard") => 8,
            _ => 2,
        };
        let theme = super::opt_i64(cfg, "theme", 0).clamp(0, 3) as usize;
        let gujarati = cfg["opts"]["lang"].as_str() != Some("en");
        let list = if gujarati { GUJARATI } else { ENGLISH }[theme];
        let mut pool: Vec<(&str, Vec<String>)> = list
            .split_whitespace()
            .map(|w| (w, aksharas(w)))
            .filter(|(_, p)| (2..=n).contains(&p.len()))
            .collect();
        let mut rng = Rng::new(super::seed(cfg));
        for i in (1..pool.len()).rev() {
            pool.swap(i, rng.below(i + 1));
        }
        let want = match n {
            8 => 6,
            9 => 7,
            10 => 8,
            11 => 9,
            12 => 11,
            13 => 12,
            _ => 14,
        };
        let mut chosen: Vec<_> = pool.iter().take(want).cloned().collect();
        // long words first, they are the hardest to fit
        chosen.sort_by_key(|(_, p)| std::cmp::Reverse(p.len()));
        let mut grid = vec![String::new(); n * n];
        let mut words = vec![];
        for (text, parts) in chosen {
            if let Some(cells) = place(&mut grid, n, &parts, dirs, &mut rng) {
                words.push(Word {
                    text: text.to_string(),
                    parts,
                    cells,
                });
            }
        }
        // the other cells get letters from the same word list, so they do not stand out
        let filler: Vec<String> = pool.iter().flat_map(|(_, p)| p.iter().cloned()).collect();
        for cell in grid.iter_mut() {
            if cell.is_empty() {
                *cell = filler[rng.below(filler.len())].clone();
            }
        }
        let player = Player {
            found: vec![None; words.len()],
            ..Player::default()
        };
        Ok(WordSearch {
            n,
            grid,
            words,
            players: vec![player; seats as usize],
            theme,
            gujarati,
            dirs,
            hints: super::opt_i64(cfg, "hints", 0).clamp(0, 99) as u32,
            winner: None,
        })
    }

    fn count(&self, seat: usize) -> usize {
        self.players[seat]
            .found
            .iter()
            .filter(|f| f.is_some())
            .count()
    }
}

impl Engine for WordSearch {
    fn id(&self) -> &'static str {
        "wordsearch"
    }
    fn seats(&self) -> usize {
        self.players.len()
    }
    /// In a race everybody plays at once; this is just the first player still in.
    fn current(&self) -> Option<usize> {
        if self.winner.is_some() {
            return None;
        }
        self.players.iter().position(|p| !p.out)
    }
    fn act(&mut self, seat: usize, a: &Value) -> Result<Vec<Value>, String> {
        if self.winner.is_some() || self.players.get(seat).is_none_or(|p| p.out) {
            return Err("Your puzzle is over".into());
        }
        let len = self.grid.len();
        match a.get("t").and_then(|x| x.as_str()).unwrap_or("") {
            "find" => {
                let from = super::arg_index(a, "a", len)?;
                let to = super::arg_index(a, "b", len)?;
                let cells = line(self.n, from, to).ok_or("Pick a straight line")?;
                let forward: Vec<&String> = cells.iter().map(|&i| &self.grid[i]).collect();
                let hit = (0..self.words.len()).find(|&w| {
                    let p = &self.words[w].parts;
                    self.players[seat].found[w].is_none()
                        && p.len() == forward.len()
                        && (p.iter().eq(forward.iter().copied())
                            || p.iter().eq(forward.iter().rev().copied()))
                });
                let w = hit.ok_or("Not a word on the list")?;
                self.players[seat].found[w] = Some(cells);
                if self.count(seat) == self.words.len() {
                    self.winner = Some(seat);
                }
                Ok(vec![json!({"e": "home", "seat": seat, "w": w})])
            }
            "hint" => {
                let p = &self.players[seat];
                if p.hints_used >= self.hints {
                    return Err("No hints left".into());
                }
                let first = (0..self.words.len())
                    .filter(|&w| p.found[w].is_none())
                    .map(|w| self.words[w].cells[0])
                    .find(|c| !p.hinted.contains(c))
                    .ok_or("Nothing to hint")?;
                let p = &mut self.players[seat];
                p.hints_used += 1;
                p.hinted.push(first);
                Ok(vec![])
            }
            "giveup" => {
                self.players[seat].out = true;
                Ok(vec![])
            }
            _ => Err("unknown action".into()),
        }
    }
    fn view(&self, seat: i32) -> Value {
        let me = usize::try_from(seat).ok().and_then(|s| self.players.get(s));
        let over = self.current().is_none();
        let words: Vec<Value> = self
            .words
            .iter()
            .enumerate()
            .map(|(i, w)| {
                let mine = me.and_then(|p| p.found[i].clone());
                json!({"w": w.text, "found": mine.is_some(), "cells": mine.unwrap_or_default()})
            })
            .collect();
        let seats = 0..self.players.len();
        json!({"game": "wordsearch", "race": true, "seats": self.players.len(), "n": self.n,
               "grid": self.grid, "words": words, "theme": THEMES[self.theme],
               "hinted": me.map_or_else(Vec::new, |p| p.hinted.clone()),
               "hints": me.map_or(0, |p| self.hints.saturating_sub(p.hints_used)),
               "out": self.players.iter().map(|p| p.out).collect::<Vec<_>>(),
               "filled": seats.map(|s| self.count(s)).collect::<Vec<_>>(),
               "total": self.words.len(), "turn": self.current(), "winner": self.winner,
               "over": over, "draw": over && self.winner.is_none()})
    }
    /// Only for the tests and a stuck turn: marks one word. Never offered as a hint.
    fn ai(&mut self, _level: u8) -> Option<Value> {
        let seat = self.current()?;
        let w = self.players[seat].found.iter().position(|f| f.is_none())?;
        let c = &self.words[w].cells;
        Some(json!({"t": "find", "a": c[0], "b": c[c.len() - 1]}))
    }
    fn winner(&self) -> Option<usize> {
        self.winner
    }
    fn geometry(&self) -> Value {
        json!({})
    }
    fn rules(&self) -> Vec<String> {
        let mut v = vec![
            format!(
                "Find {} {} words in a {n}x{n} grid",
                self.words.len(),
                if self.gujarati { "Gujarati" } else { "English" },
                n = self.n
            ),
            match self.dirs {
                2 => "Words read across or down".to_string(),
                4 => "Words also run diagonally".to_string(),
                _ => "All 8 directions, backwards too".to_string(),
            },
            "Tap the first letter, then the last".to_string(),
        ];
        if self.players.len() == 1 {
            v.push("Solo pays no coins; missions count".into());
        } else {
            v.push("Race: same grid, first to find all wins".into());
        }
        v
    }
    fn stats(&self, seat: usize) -> Value {
        // the small grids are too quick to count as a mission win
        let won = self.winner == Some(seat) && self.n >= 10;
        let found = if seat < self.players.len() {
            self.count(seat)
        } else {
            0
        };
        json!({"won": u8::from(won), "words": found})
    }
    fn add_hints(&mut self, n: u32) {
        self.hints = self.hints.saturating_add(n);
    }
    fn assisted(&self) -> bool {
        self.players.iter().any(|p| p.hints_used > 0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn g(seats: u64, size: u64, mode: &str, theme: u64, lang: &str, seed: u64) -> WordSearch {
        WordSearch::new(&json!({"seats": seats, "seed": seed, "mode": mode,
            "opts": {"size": size, "theme": theme, "lang": lang, "hints": 1}}))
        .unwrap()
    }

    #[test]
    fn gujarati_clusters_stay_in_one_cell() {
        assert_eq!(aksharas("દ્રાક્ષ"), ["દ્રા", "ક્ષ"]);
        assert_eq!(aksharas("સિંહ"), ["સિં", "હ"]);
        assert_eq!(aksharas("કમ્પ્યુટર"), ["ક", "મ્પ્યુ", "ટ", "ર"]);
        assert_eq!(aksharas("આમળાં"), ["આ", "મ", "ળાં"]);
        assert_eq!(aksharas("CAT"), ["C", "A", "T"]);
    }

    #[test]
    fn every_word_is_really_in_the_grid_and_can_be_found() {
        for size in [8u64, 10, 12, 14] {
            for mode in ["easy", "medium", "hard"] {
                for theme in 0..4 {
                    for lang in ["gu", "en"] {
                        let mut e = g(1, size, mode, theme, lang, size + theme);
                        assert!(
                            e.words.len() >= 5,
                            "{size} {theme} {lang}: {}",
                            e.words.len()
                        );
                        for w in &e.words {
                            let got: Vec<_> = w.cells.iter().map(|&i| e.grid[i].clone()).collect();
                            assert_eq!(got, w.parts, "{}", w.text);
                        }
                        while let Some(s) = e.current() {
                            let a = e.ai(1).unwrap();
                            e.act(s, &a).unwrap();
                        }
                        assert_eq!(e.winner(), Some(0));
                    }
                }
            }
        }
    }

    #[test]
    fn selections_are_checked_and_boards_are_separate() {
        let mut e = g(2, 10, "easy", 0, "en", 4);
        assert!(e.act(0, &json!({"t": "find", "a": 0, "b": 0})).is_err());
        assert!(e.act(0, &json!({"t": "find", "a": 0, "b": 12})).is_err());
        let c = e.words[0].cells.clone();
        // backwards selection works too
        e.act(1, &json!({"t": "find", "a": c[c.len() - 1], "b": c[0]}))
            .unwrap();
        assert_eq!(e.view(1)["words"][0]["found"], true);
        assert_eq!(e.view(0)["words"][0]["found"], false);
        assert_eq!(e.view(0)["words"][0]["cells"], json!([]));
        assert!(!e.assisted());
        e.act(0, &json!({"t": "hint"})).unwrap();
        assert!(e.act(0, &json!({"t": "hint"})).is_err());
        assert!(e.assisted());
        e.act(0, &json!({"t": "giveup"})).unwrap();
        assert_eq!(e.current(), Some(1));
    }
}
