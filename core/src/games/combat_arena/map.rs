//! Procedural maps: plain data (rectangles + spawn points) built in code.
//! Decoration is drawn by the UI from the seed and never affects collision.
use crate::rng::Rng;

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Kind {
    Solid,
    /// Can be jumped through from below, dropped through with "down".
    OneWay,
    /// Damages fighters inside it (water, spikes, lava).
    Hazard,
}

#[derive(Clone, Copy, Debug)]
pub struct Rect {
    pub x: f64,
    pub y: f64,
    pub w: f64,
    pub h: f64,
    pub kind: Kind,
}

/// A platform that glides back and forth (lift when `dy` is used).
#[derive(Clone, Copy, Debug)]
pub struct Mover {
    pub rect: usize,
    pub x: f64,
    pub y: f64,
    pub dx: f64,
    pub dy: f64,
    pub period: f64,
}

#[derive(Clone, Debug)]
pub struct Map {
    pub movers: Vec<Mover>,
    pub id: &'static str,
    pub name: &'static str,
    pub w: f64,
    pub h: f64,
    pub rects: Vec<Rect>,
    /// Feet positions. The first half is team A, the second half team B.
    pub spawns: Vec<(f64, f64)>,
    pub loot: Vec<(f64, f64)>,
    pub ice: bool,
    pub gravity: f64,
    pub theme: u8,
    pub seed: u32,
}

/// (id, name, description)
pub const MAPS: &[(&str, &str, &str)] = &[
    ("training", "Training Grid", "Targets and a movement course"),
    ("harbor", "Dust Harbor", "Containers, cranes and water"),
    ("rooftops", "Neon Rooftops", "City roofs and bridges"),
    ("jungle", "Jungle Ruins", "Trees, ruins and ledges"),
    ("frost", "Frost Base", "Slippery ice and bunkers"),
    ("sky", "Sky Islands", "Floating platforms. Do not fall"),
    (
        "canyon",
        "Desert Canyon",
        "Cliffs, a long bridge and tunnels",
    ),
    (
        "factory",
        "Iron Factory",
        "Lifts, moving belts and molten pits",
    ),
    (
        "metro",
        "Metro Works",
        "Station platforms and a moving train roof",
    ),
    ("fort", "Coastal Fort", "Towers, walls and a courtyard"),
    ("mine", "Underground Mine", "Low ceilings, rails and a lift"),
    ("wild", "BR Wildlands", "Large Battle Royale land"),
];

fn r(x: f64, y: f64, w: f64, h: f64, kind: Kind) -> Rect {
    Rect { x, y, w, h, kind }
}

struct B {
    w: f64,
    rects: Vec<Rect>,
    spawns: Vec<(f64, f64)>,
    loot: Vec<(f64, f64)>,
    movers: Vec<Mover>,
}

impl B {
    fn new(w: f64) -> B {
        B {
            w,
            rects: vec![],
            spawns: vec![],
            loot: vec![],
            movers: vec![],
        }
    }
    fn mover(&mut self, x: f64, y: f64, w: f64, dx: f64, dy: f64, period: f64) {
        self.movers.push(Mover {
            rect: self.rects.len(),
            x,
            y,
            dx,
            dy,
            period,
        });
        self.plat(x, y, w);
    }
    fn solid(&mut self, x: f64, y: f64, w: f64, h: f64) {
        self.rects.push(r(x, y, w, h, Kind::Solid));
    }
    fn plat(&mut self, x: f64, y: f64, w: f64) {
        self.rects.push(r(x, y, w, 10.0, Kind::OneWay));
    }
    /// Adds a rectangle and its mirror image so both teams get the same ground.
    fn sym(&mut self, x: f64, y: f64, w: f64, h: f64, kind: Kind) {
        self.rects.push(r(x, y, w, h, kind));
        let mx = self.w - x - w;
        if (mx - x).abs() > 1.0 {
            self.rects.push(r(mx, y, w, h, kind));
        }
    }
    fn spawns_sym(&mut self, left: &[(f64, f64)]) {
        self.spawns.extend_from_slice(left);
        let w = self.w;
        self.spawns.extend(left.iter().map(|&(x, y)| (w - x, y)));
    }
    fn loot_sym(&mut self, left: &[(f64, f64)]) {
        self.loot.extend_from_slice(left);
        let w = self.w;
        self.loot.extend(left.iter().map(|&(x, y)| (w - x, y)));
    }
}

pub fn build(id: &str, seed: u32) -> Map {
    let meta = MAPS.iter().find(|m| m.0 == id).unwrap_or(&MAPS[1]);
    let (id, name) = (meta.0, meta.1);
    let mut ice = false;
    let mut gravity = 1400.0;
    let (mut b, h, theme) = match id {
        "training" => {
            let mut b = B::new(1600.0);
            b.solid(0.0, 600.0, 1600.0, 80.0);
            b.plat(260.0, 510.0, 160.0);
            b.plat(500.0, 420.0, 160.0);
            b.plat(760.0, 340.0, 140.0);
            b.solid(1000.0, 540.0, 60.0, 60.0);
            b.plat(1180.0, 470.0, 200.0);
            b.spawns_sym(&[(80.0, 600.0), (140.0, 600.0), (200.0, 600.0), (40.0, 600.0)]);
            b.loot_sym(&[(340.0, 510.0)]);
            (b, 680.0, 0)
        }
        "rooftops" => {
            let mut b = B::new(1800.0);
            b.sym(0.0, 620.0, 380.0, 200.0, Kind::Solid);
            b.sym(470.0, 700.0, 250.0, 120.0, Kind::Solid);
            b.solid(810.0, 560.0, 180.0, 260.0);
            b.sym(380.0, 560.0, 100.0, 10.0, Kind::OneWay);
            b.sym(150.0, 500.0, 150.0, 10.0, Kind::OneWay);
            b.sym(420.0, 430.0, 200.0, 10.0, Kind::OneWay);
            b.sym(690.0, 360.0, 150.0, 10.0, Kind::OneWay);
            b.plat(820.0, 250.0, 160.0);
            b.sym(250.0, 560.0, 40.0, 60.0, Kind::Solid);
            b.sym(380.0, 800.0, 90.0, 40.0, Kind::Hazard);
            b.sym(720.0, 800.0, 90.0, 40.0, Kind::Hazard);
            b.spawns_sym(&[
                (60.0, 620.0),
                (130.0, 620.0),
                (340.0, 620.0),
                (560.0, 700.0),
            ]);
            b.loot_sym(&[(520.0, 430.0), (760.0, 360.0)]);
            (b, 840.0, 2)
        }
        "jungle" => {
            let mut b = B::new(1900.0);
            b.solid(0.0, 700.0, 1900.0, 100.0);
            b.sym(300.0, 610.0, 110.0, 90.0, Kind::Solid);
            b.sym(410.0, 650.0, 60.0, 50.0, Kind::Solid);
            b.sym(80.0, 540.0, 180.0, 10.0, Kind::OneWay);
            b.sym(520.0, 520.0, 200.0, 10.0, Kind::OneWay);
            b.sym(660.0, 400.0, 30.0, 160.0, Kind::Solid);
            b.sym(330.0, 400.0, 170.0, 10.0, Kind::OneWay);
            b.plat(800.0, 340.0, 300.0);
            b.solid(880.0, 620.0, 140.0, 80.0);
            b.sym(180.0, 280.0, 130.0, 10.0, Kind::OneWay);
            b.spawns_sym(&[
                (60.0, 700.0),
                (130.0, 700.0),
                (200.0, 700.0),
                (150.0, 540.0),
            ]);
            b.loot_sym(&[(600.0, 520.0), (410.0, 400.0)]);
            (b, 800.0, 3)
        }
        "frost" => {
            ice = true;
            let mut b = B::new(1800.0);
            b.solid(0.0, 660.0, 1800.0, 100.0);
            b.sym(260.0, 560.0, 20.0, 36.0, Kind::Solid);
            b.sym(260.0, 550.0, 190.0, 14.0, Kind::Solid);
            b.sym(520.0, 610.0, 80.0, 50.0, Kind::Solid);
            b.sym(120.0, 470.0, 170.0, 10.0, Kind::OneWay);
            b.sym(480.0, 440.0, 190.0, 10.0, Kind::OneWay);
            b.solid(850.0, 520.0, 100.0, 140.0);
            b.plat(760.0, 360.0, 280.0);
            b.spawns_sym(&[
                (60.0, 660.0),
                (120.0, 660.0),
                (190.0, 660.0),
                (340.0, 660.0),
            ]);
            b.loot_sym(&[(560.0, 440.0), (350.0, 550.0)]);
            (b, 760.0, 4)
        }
        "sky" => {
            gravity = 1150.0;
            let mut b = B::new(1700.0);
            b.sym(30.0, 620.0, 260.0, 36.0, Kind::Solid);
            b.sym(380.0, 540.0, 160.0, 26.0, Kind::Solid);
            b.solid(740.0, 620.0, 220.0, 36.0);
            b.sym(230.0, 420.0, 140.0, 10.0, Kind::OneWay);
            b.sym(580.0, 390.0, 150.0, 10.0, Kind::OneWay);
            b.plat(770.0, 270.0, 160.0);
            b.sym(60.0, 270.0, 120.0, 10.0, Kind::OneWay);
            b.spawns_sym(&[
                (70.0, 620.0),
                (140.0, 620.0),
                (210.0, 620.0),
                (450.0, 540.0),
            ]);
            b.loot_sym(&[(300.0, 420.0), (650.0, 390.0)]);
            (b, 800.0, 5)
        }
        "wild" => {
            // Generated from the seed: the same seed always builds the same land.
            let w = 7200.0;
            let mut rng = Rng::new(seed ^ 0x57a1);
            let mut b = B::new(w);
            b.solid(0.0, 800.0, w, 100.0);
            let mut x = 260.0;
            while x < w - 400.0 {
                let kind = rng.below(4);
                match kind {
                    0 => {
                        // two floor house with open sides
                        b.solid(x, 640.0, 220.0, 12.0);
                        b.plat(x + 20.0, 520.0, 180.0);
                        b.solid(x + 104.0, 652.0, 12.0, 70.0);
                        b.loot.push((x + 50.0, 800.0));
                        b.loot.push((x + 110.0, 640.0));
                    }
                    1 => {
                        // hill
                        b.solid(x, 740.0, 240.0, 60.0);
                        b.solid(x + 60.0, 690.0, 120.0, 50.0);
                        b.plat(x + 40.0, 560.0, 150.0);
                        b.loot.push((x + 120.0, 690.0));
                    }
                    2 => {
                        // tower
                        b.plat(x + 40.0, 690.0, 100.0);
                        b.plat(x + 120.0, 580.0, 100.0);
                        b.plat(x + 40.0, 470.0, 100.0);
                        b.solid(x + 90.0, 340.0, 130.0, 12.0);
                        b.loot.push((x + 150.0, 340.0));
                        b.loot.push((x + 90.0, 800.0));
                    }
                    _ => {
                        // crates
                        b.solid(x + 30.0, 750.0, 50.0, 50.0);
                        b.solid(x + 160.0, 730.0, 60.0, 70.0);
                        b.loot.push((x + 120.0, 800.0));
                    }
                }
                x += 300.0 + rng.below(90) as f64;
            }
            let mut sx = 120.0;
            while sx < w - 100.0 {
                b.spawns.push((sx, 800.0));
                sx += 250.0;
            }
            // Spawn points must never sit inside a wall or crate.
            let rects = b.rects.clone();
            b.spawns.retain(|&(px, py)| {
                !rects.iter().any(|k| {
                    k.kind == Kind::Solid
                        && px + 9.0 > k.x
                        && px - 9.0 < k.x + k.w
                        && py > k.y
                        && py - 46.0 < k.y + k.h
                })
            });
            (b, 900.0, 6)
        }
        "canyon" => {
            let mut b = B::new(2000.0);
            b.sym(0.0, 560.0, 360.0, 240.0, Kind::Solid);
            b.sym(360.0, 660.0, 260.0, 140.0, Kind::Solid);
            b.solid(620.0, 720.0, 760.0, 80.0);
            b.sym(520.0, 500.0, 190.0, 10.0, Kind::OneWay);
            b.plat(760.0, 470.0, 480.0);
            b.solid(940.0, 620.0, 120.0, 100.0);
            b.sym(150.0, 420.0, 180.0, 10.0, Kind::OneWay);
            b.mover(930.0, 320.0, 140.0, 260.0, 0.0, 9.0);
            b.spawns_sym(&[
                (60.0, 560.0),
                (130.0, 560.0),
                (210.0, 560.0),
                (480.0, 660.0),
            ]);
            b.loot_sym(&[(600.0, 500.0), (800.0, 720.0)]);
            (b, 800.0, 7)
        }
        "factory" => {
            let mut b = B::new(1800.0);
            b.sym(0.0, 640.0, 560.0, 140.0, Kind::Solid);
            b.sym(560.0, 740.0, 90.0, 40.0, Kind::Hazard);
            b.solid(650.0, 640.0, 500.0, 140.0);
            b.sym(240.0, 540.0, 200.0, 10.0, Kind::OneWay);
            b.sym(540.0, 440.0, 180.0, 10.0, Kind::OneWay);
            b.sym(80.0, 380.0, 180.0, 10.0, Kind::OneWay);
            b.solid(850.0, 560.0, 100.0, 80.0);
            b.mover(100.0, 510.0, 100.0, 0.0, 100.0, 7.0);
            b.mover(1600.0, 510.0, 100.0, 0.0, -100.0, 7.0);
            b.mover(830.0, 340.0, 140.0, 0.0, 70.0, 8.0);
            b.spawns_sym(&[
                (50.0, 640.0),
                (210.0, 640.0),
                (330.0, 640.0),
                (470.0, 640.0),
            ]);
            b.loot_sym(&[(600.0, 440.0), (330.0, 540.0)]);
            (b, 780.0, 8)
        }
        "metro" => {
            let mut b = B::new(2000.0);
            b.sym(0.0, 620.0, 560.0, 180.0, Kind::Solid);
            b.solid(560.0, 760.0, 880.0, 40.0);
            b.mover(850.0, 640.0, 300.0, 280.0, 0.0, 10.0);
            b.sym(300.0, 500.0, 220.0, 10.0, Kind::OneWay);
            b.sym(640.0, 470.0, 170.0, 10.0, Kind::OneWay);
            b.plat(860.0, 370.0, 280.0);
            b.sym(120.0, 390.0, 130.0, 10.0, Kind::OneWay);
            b.spawns_sym(&[
                (60.0, 620.0),
                (150.0, 620.0),
                (260.0, 620.0),
                (430.0, 620.0),
            ]);
            b.loot_sym(&[(400.0, 500.0), (700.0, 470.0)]);
            (b, 800.0, 9)
        }
        "fort" => {
            let mut b = B::new(1900.0);
            b.solid(0.0, 690.0, 1900.0, 100.0);
            b.sym(300.0, 540.0, 170.0, 14.0, Kind::Solid);
            b.sym(456.0, 554.0, 14.0, 70.0, Kind::Solid);
            b.sym(90.0, 450.0, 160.0, 10.0, Kind::OneWay);
            b.sym(520.0, 440.0, 190.0, 10.0, Kind::OneWay);
            b.sym(660.0, 630.0, 90.0, 60.0, Kind::Solid);
            b.plat(810.0, 560.0, 280.0);
            b.sym(330.0, 340.0, 120.0, 10.0, Kind::OneWay);
            b.plat(840.0, 320.0, 220.0);
            b.spawns_sym(&[
                (60.0, 690.0),
                (140.0, 690.0),
                (220.0, 690.0),
                (560.0, 690.0),
            ]);
            b.loot_sym(&[(380.0, 540.0), (600.0, 440.0)]);
            (b, 790.0, 10)
        }
        "mine" => {
            let mut b = B::new(1800.0);
            b.solid(0.0, 660.0, 1800.0, 120.0);
            b.solid(0.0, 200.0, 1800.0, 40.0);
            b.sym(340.0, 530.0, 240.0, 20.0, Kind::Solid);
            b.sym(120.0, 420.0, 180.0, 10.0, Kind::OneWay);
            b.sym(590.0, 400.0, 160.0, 10.0, Kind::OneWay);
            b.sym(680.0, 610.0, 60.0, 50.0, Kind::Solid);
            b.mover(840.0, 520.0, 120.0, 0.0, 120.0, 8.0);
            b.spawns_sym(&[
                (60.0, 660.0),
                (140.0, 660.0),
                (220.0, 660.0),
                (290.0, 660.0),
            ]);
            b.loot_sym(&[(460.0, 530.0), (200.0, 420.0)]);
            (b, 780.0, 11)
        }
        _ => {
            let mut b = B::new(1800.0);
            b.sym(0.0, 660.0, 760.0, 120.0, Kind::Solid);
            b.solid(830.0, 690.0, 140.0, 90.0);
            b.sym(760.0, 740.0, 70.0, 40.0, Kind::Hazard);
            b.sym(300.0, 600.0, 130.0, 60.0, Kind::Solid);
            b.sym(340.0, 540.0, 70.0, 60.0, Kind::Solid);
            b.sym(560.0, 590.0, 90.0, 70.0, Kind::Solid);
            b.sym(100.0, 500.0, 180.0, 10.0, Kind::OneWay);
            b.sym(460.0, 450.0, 180.0, 10.0, Kind::OneWay);
            b.plat(750.0, 540.0, 300.0);
            b.plat(780.0, 330.0, 240.0);
            b.sym(260.0, 340.0, 160.0, 10.0, Kind::OneWay);
            b.spawns_sym(&[
                (60.0, 660.0),
                (130.0, 660.0),
                (200.0, 660.0),
                (500.0, 660.0),
            ]);
            b.loot_sym(&[(550.0, 450.0), (700.0, 660.0)]);
            (b, 780.0, 1)
        }
    };
    b.rects.shrink_to_fit();
    Map {
        movers: b.movers,
        id,
        name,
        w: b.w,
        h,
        rects: b.rects,
        spawns: b.spawns,
        loot: b.loot,
        ice,
        gravity,
        theme,
        seed,
    }
}
