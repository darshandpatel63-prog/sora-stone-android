//! The ONE number formatter (tiles, Target, Max, summaries). Raw values stay integers;
//! labels are presentation only and are never parsed back.

use serde::Deserialize;
use std::sync::OnceLock;

#[derive(Deserialize)]
struct Suffix {
    threshold: u64,
    label: String,
}

#[derive(Deserialize)]
struct File {
    suffixes: Vec<Suffix>,
}

fn suffixes() -> &'static [Suffix] {
    static S: OnceLock<Vec<Suffix>> = OnceLock::new();
    S.get_or_init(|| {
        let f: File =
            serde_json::from_str(include_str!("../../../data/number_merge_suffixes.json"))
                .expect("valid suffix catalogue");
        f.suffixes
    })
}

/// Label of the suffix that applies to `v` (None below 1,000).
pub fn suffix_of(v: u64) -> Option<&'static str> {
    suffixes()
        .iter()
        .rev()
        .find(|s| v >= s.threshold)
        .map(|s| s.label.as_str())
}

/// Threshold of the suffix that applies to `v` (for the first-time "1K = 1,000" explanation).
pub fn suffix_threshold(v: u64) -> Option<u64> {
    suffixes()
        .iter()
        .rev()
        .find(|s| v >= s.threshold)
        .map(|s| s.threshold)
}

/// 999 → "999", 1000 → "1K", 1500 → "1.5K", 100000 → "1L", 1e9 → "1B". One decimal, truncated
/// (never rounded up, so a label can never claim more than the real value).
pub fn format_value(v: u64) -> String {
    let list = suffixes();
    let Some(idx) = list.iter().rposition(|s| v >= s.threshold) else {
        return v.to_string();
    };
    let th = list[idx].threshold as u128;
    let q = v as u128 / th;
    if idx == list.len() - 1 && q >= 1000 {
        return format!("{:.2e}", v as f64); // safe fallback beyond the catalogue (display only)
    }
    let frac = (v as u128 % th) * 10 / th;
    if frac == 0 {
        format!("{}{}", q, list[idx].label)
    } else {
        format!("{}.{}{}", q, frac, list[idx].label)
    }
}
