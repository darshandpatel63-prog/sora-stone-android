//! Data tables: weapons, melee moves, skills, passives, pets, cosmetics.
//! Cosmetics never change hitboxes or damage.

pub struct Weapon {
    pub id: &'static str,
    pub name: &'static str,
    pub dmg: f64,
    pub interval: f64,
    pub mag: u32,
    pub reserve: u32,
    pub reload: f64,
    pub spread: f64,
    pub pellets: u32,
    pub speed: f64,
    pub range: f64,
    pub blast: f64,
    /// Upward aim kick per shot (radians).
    pub recoil: f64,
}

macro_rules! w {
    ($id:expr,$n:expr,$d:expr,$i:expr,$m:expr,$r:expr,$rl:expr,$s:expr,$p:expr,$v:expr,$rg:expr,$b:expr,$rc:expr) => {
        Weapon {
            id: $id,
            name: $n,
            dmg: $d,
            interval: $i,
            mag: $m,
            reserve: $r,
            reload: $rl,
            spread: $s,
            pellets: $p,
            speed: $v,
            range: $rg,
            blast: $b,
            recoil: $rc,
        }
    };
}

pub const WEAPONS: &[Weapon] = &[
    w!(
        "pistol",
        "Kite Pistol",
        17.0,
        0.28,
        12,
        60,
        1.0,
        0.022,
        1,
        1150.0,
        430.0,
        0.0,
        0.012
    ),
    w!("smg", "Wasp SMG", 10.0, 0.08, 30, 150, 1.4, 0.085, 1, 1050.0, 400.0, 0.0, 0.008),
    w!(
        "rifle",
        "Vajra Rifle",
        16.0,
        0.125,
        30,
        120,
        1.7,
        0.034,
        1,
        1350.0,
        680.0,
        0.0,
        0.012
    ),
    w!(
        "shotgun",
        "Boar Scatter",
        11.0,
        0.8,
        6,
        30,
        2.1,
        0.17,
        7,
        950.0,
        290.0,
        0.0,
        0.06
    ),
    w!(
        "sniper",
        "Garud Longshot",
        72.0,
        1.35,
        5,
        25,
        2.5,
        0.004,
        1,
        2300.0,
        1150.0,
        0.0,
        0.09
    ),
    w!("lmg", "Gaja LMG", 13.0, 0.095, 75, 150, 3.4, 0.07, 1, 1200.0, 620.0, 0.0, 0.007),
    w!(
        "rocket",
        "Ulka Launcher",
        85.0,
        1.4,
        2,
        8,
        2.7,
        0.01,
        1,
        540.0,
        900.0,
        75.0,
        0.08
    ),
    w!(
        "burst",
        "Pulse Carbine",
        21.0,
        0.16,
        24,
        120,
        1.55,
        0.018,
        1,
        1550.0,
        780.0,
        0.0,
        0.01
    ),
    w!(
        "plasma",
        "Agni Plasma",
        26.0,
        0.26,
        18,
        90,
        1.85,
        0.024,
        1,
        860.0,
        640.0,
        28.0,
        0.018
    ),
    w!(
        "minigun",
        "Chakra Minigun",
        11.5,
        0.062,
        100,
        200,
        3.8,
        0.095,
        1,
        1250.0,
        560.0,
        0.0,
        0.008
    ),
    w!(
        "railgun",
        "Indra Railgun",
        92.0,
        1.65,
        4,
        16,
        2.6,
        0.002,
        1,
        2700.0,
        1300.0,
        20.0,
        0.1
    ),
];

pub const PISTOL: usize = 0;
pub const ROCKET: usize = 6;
pub const MELEE_KILL_IDX: usize = WEAPONS.len();
pub const NADE_KILL_IDX: usize = WEAPONS.len() + 1;
pub const KILLS_BY_LEN: usize = WEAPONS.len() + 2;
pub const NONE_KILL_IDX: usize = 99;

pub fn weapon_index(id: &str) -> Option<usize> {
    WEAPONS.iter().position(|w| w.id == id)
}

/// Melee move: seconds of start-up, active and recovery, stamina, reach, damage, push.
pub struct Move {
    pub name: &'static str,
    pub startup: f64,
    pub active: f64,
    pub recovery: f64,
    pub stamina: f64,
    pub reach: f64,
    pub dmg: f64,
    pub push: f64,
    pub lift: f64,
}

macro_rules! m {
    ($n:expr,$a:expr,$b:expr,$c:expr,$s:expr,$r:expr,$d:expr,$p:expr,$l:expr) => {
        Move {
            name: $n,
            startup: $a,
            active: $b,
            recovery: $c,
            stamina: $s,
            reach: $r,
            dmg: $d,
            push: $p,
            lift: $l,
        }
    };
}

pub const MOVES: &[Move] = &[
    m!("jab", 0.05, 0.07, 0.12, 8.0, 28.0, 11.0, 110.0, 0.0),
    m!("cross", 0.08, 0.07, 0.16, 10.0, 32.0, 15.0, 160.0, 0.0),
    m!("hook", 0.11, 0.08, 0.22, 13.0, 30.0, 19.0, 220.0, 60.0),
    m!("uppercut", 0.13, 0.08, 0.30, 17.0, 30.0, 26.0, 120.0, 420.0),
    m!(
        "front_kick",
        0.14,
        0.09,
        0.28,
        16.0,
        40.0,
        22.0,
        330.0,
        90.0
    ),
    m!("low_kick", 0.09, 0.08, 0.20, 10.0, 36.0, 13.0, 90.0, 0.0),
    m!(
        "side_kick",
        0.12,
        0.12,
        0.30,
        18.0,
        44.0,
        24.0,
        300.0,
        180.0
    ),
];
pub const JAB: usize = 0;
pub const UPPERCUT: usize = 3;
pub const FRONT_KICK: usize = 4;
pub const LOW_KICK: usize = 5;
pub const SIDE_KICK: usize = 6;

/// (id, name, description, cooldown seconds)
pub const SKILLS: &[(&str, &str, &str, f64)] = &[
    ("dash", "Vayu Dash", "Fast burst forward", 7.0),
    ("shield", "Kavach Shield", "Absorbs 60 damage for 4 s", 18.0),
    ("pulse", "Divya Pulse", "Shows nearby enemies for 3 s", 20.0),
    ("medkit", "Sanjivani", "Heal 36 over 3 s", 22.0),
];

/// (id, name, description). Pick two. Same choice for everyone: no paid advantage.
pub const PASSIVES: &[(&str, &str, &str)] = &[
    ("fleet", "Fleet Foot", "Run 7% faster"),
    ("fuel", "Big Tank", "30% more jetpack fuel"),
    ("hands", "Quick Hands", "Reload 18% faster"),
    ("padded", "Padded Vest", "+20 vest at spawn"),
    ("fighter", "Akhada Breath", "Stamina returns 40% faster"),
];

/// (id, name, description, cooldown seconds, coins, diamonds)
pub const PETS: &[(&str, &str, &str, f64, i64, i64)] = &[
    (
        "drone",
        "Ammo Drone",
        "Skill: one extra magazine",
        25.0,
        0,
        0,
    ),
    (
        "beetle",
        "Shell Beetle",
        "Skill: 30 point shield",
        25.0,
        900,
        0,
    ),
    (
        "fox",
        "Scout Fox",
        "Skill: ping nearest enemy",
        22.0,
        1400,
        0,
    ),
    ("bird", "Healing Mynah", "Skill: heal 20", 28.0, 0, 25),
];

/// Character skins (id, name, coins, diamonds). Legendary = diamonds only.
pub const SKINS: &[(&str, &str, i64, i64)] = &[
    ("s_cadet", "Cadet", 0, 0),
    ("s_desert", "Desert Scout", 500, 0),
    ("s_neon", "Neon Runner", 900, 0),
    ("s_frost", "Frost Guard", 1500, 0),
    ("s_surya", "Surya Kshatriya", 0, 35),
];

/// Weapon colourways (id, name, coins, diamonds).
pub const WSKINS: &[(&str, &str, i64, i64)] = &[
    ("w_steel", "Plain Steel", 0, 0),
    ("w_jade", "Jade", 400, 0),
    ("w_lava", "Lava", 1100, 0),
    ("w_suvarna", "Suvarna", 0, 30),
];

pub const NADES: &[(&str, &str)] = &[("frag", "Frag"), ("smoke", "Smoke"), ("flash", "Flash")];

/// Attachments for the main weapon. All free: each one gives something and takes something.
pub const ATTACHMENTS: &[(&str, &str, &str)] = &[
    ("none", "No attachment", "Plain weapon"),
    (
        "scope",
        "Scope",
        "Tighter shots and longer range, fires a bit slower",
    ),
    ("mag", "Big magazine", "40% more bullets, slower reload"),
    ("grip", "Grip", "Much less kick, slightly shorter range"),
    (
        "loader",
        "Fast loader",
        "Much faster reload, smaller magazine",
    ),
];
