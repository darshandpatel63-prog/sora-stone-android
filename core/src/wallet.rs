//! Per-game coin wallets.
//!
//! `Profile::coins` is the universal coin. Games that pay coins have their own wallet. The `rate`
//! is how many of that game's coins equal one universal coin: games that hand out coins quickly
//! have a higher rate, so their shop prices are higher too. Diamonds are the same everywhere.

use crate::profile::Profile;

/// Universal wallet id.
pub const MAIN: &str = "main";

/// (wallet id, coins per 1 universal coin)
pub const RATES: &[(&str, i64)] = &[
    ("aero", 3),
    ("runner", 8),
    ("gravity", 3),
    ("bottle", 1),
    ("table", 1),
    ("combat", 1),
];

pub fn rate(id: &str) -> Option<i64> {
    if id == MAIN {
        return Some(1);
    }
    RATES.iter().find(|(k, _)| *k == id).map(|(_, r)| *r)
}

/// Shop price in the game's own coins, from the catalog's base price.
pub fn price(game: &str, base: i64) -> i64 {
    base * rate(game).unwrap_or(1)
}

fn div_up(a: i128, b: i128) -> i128 {
    (a + b - 1) / b
}

impl Profile {
    pub fn balance(&self, id: &str) -> i64 {
        if id == MAIN {
            self.coins
        } else {
            self.game_coins.get(id).copied().unwrap_or(0)
        }
    }

    /// Adds (or with a negative amount removes) coins; unknown wallets are ignored.
    pub fn add_coins(&mut self, id: &str, n: i64) {
        if id == MAIN {
            self.coins = self.coins.saturating_add(n).max(0);
        } else if rate(id).is_some() {
            let slot = self.game_coins.entry(id.to_string()).or_insert(0);
            *slot = slot.saturating_add(n).max(0);
        }
    }

    /// Buys an item of `base` catalog price in `game`'s shop: the game's coins go first and
    /// universal coins cover any shortfall. Returns the universal coins used, or `None` (nothing
    /// taken) when the two together are not enough.
    pub fn pay_game(&mut self, game: &str, base: i64) -> Option<i64> {
        let r = rate(game)?;
        if base <= 0 {
            return None;
        }
        let cost = price(game, base);
        let own = self.balance(game).min(cost);
        let main = div_up((cost - own) as i128, r as i128) as i64;
        if self.coins < main {
            return None;
        }
        self.add_coins(game, -own);
        self.coins -= main;
        Some(main)
    }

    /// Converts up to `amount` coins of `from` into `to`. Both sides round against the player,
    /// so no chain of exchanges can create value. Returns (spent, received).
    pub fn convert(&mut self, from: &str, to: &str, amount: i64) -> Option<(i64, i64)> {
        let (rf, rt) = (rate(from)? as i128, rate(to)? as i128);
        if from == to || amount <= 0 || amount > self.balance(from) {
            return None;
        }
        let got = amount as i128 * rt / rf;
        if got <= 0 || got > i64::MAX as i128 {
            return None;
        }
        let spent = div_up(got * rf, rt) as i64;
        self.add_coins(from, -spent);
        self.add_coins(to, got as i64);
        Some((spent, got as i64))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn wallet(main: i64) -> Profile {
        Profile {
            coins: main,
            ..Profile::default()
        }
    }

    #[test]
    fn shop_uses_game_coins_first_then_universal() {
        let mut p = wallet(100);
        p.add_coins("runner", 80);
        // base 20 costs 160 runner coins: 80 own + 10 universal
        assert_eq!(p.pay_game("runner", 20), Some(10));
        assert_eq!((p.balance("runner"), p.coins), (0, 90));
        assert_eq!(p.pay_game("runner", 1000), None);
        assert_eq!(p.coins, 90, "a failed purchase takes nothing");
    }

    #[test]
    fn exchanges_never_create_value() {
        let ids = [MAIN, "aero", "runner", "gravity", "bottle"];
        let value = |p: &Profile| -> i64 {
            // in 1/24 universal units (lcm of the rates)
            ids.iter()
                .map(|i| p.balance(i) * (24 / rate(i).unwrap()))
                .sum()
        };
        let mut p = wallet(101);
        p.add_coins("runner", 77);
        let mut last = value(&p);
        for k in 0..400usize {
            let (a, b) = (ids[k % 5], ids[(k * 3 + 1) % 5]);
            let n = p.balance(a) / 2 + 1;
            p.convert(a, b, n);
            assert!(value(&p) <= last);
            last = value(&p);
        }
        assert_eq!(p.convert(MAIN, "zzz", 1), None);
        assert_eq!(p.convert("runner", MAIN, i64::MAX), None);
    }

    #[test]
    fn old_saves_load_without_game_wallets() {
        let p: Profile = serde_json::from_str(r#"{"coins":55}"#).unwrap();
        assert_eq!((p.coins, p.balance("aero")), (55, 0));
    }
}
