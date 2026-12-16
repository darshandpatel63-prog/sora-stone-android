//! Deterministic PRNG (Mulberry32) – byte-for-byte port of `createSeededRng` in the web game.
//! Daily Calm puzzles are therefore identical to the web version for the same date.

#[derive(Clone, Debug)]
pub struct Rng {
    a: u32,
}

impl Rng {
    pub fn new(seed: u32) -> Self {
        Rng { a: seed }
    }

    /// Internal state (for saving a game and resuming the exact random sequence).
    pub fn state(&self) -> u32 {
        self.a
    }

    /// Returns a float in `[0, 1)`.
    pub fn next(&mut self) -> f64 {
        self.a = self.a.wrapping_add(0x6d2b_79f5);
        let a = self.a;
        let mut t = (a ^ (a >> 15)).wrapping_mul(1 | a);
        t = t.wrapping_add((t ^ (t >> 7)).wrapping_mul(61 | t)) ^ t;
        ((t ^ (t >> 14)) as f64) / 4_294_967_296.0
    }

    /// `Math.floor(rng() * n)`
    pub fn below(&mut self, n: usize) -> usize {
        (self.next() * n as f64).floor() as usize
    }
}

/// FNV-1a hash of `YYYY-MM-DD` (port of `getDateSeed`).
pub fn date_seed(key: &str) -> u32 {
    let mut hash: u32 = 2_166_136_261;
    for b in key.bytes() {
        hash ^= b as u32;
        hash = hash.wrapping_mul(16_777_619);
    }
    hash
}
