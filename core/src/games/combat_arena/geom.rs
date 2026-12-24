//! Small 2D helpers used for swept collision and hit regions.

/// First point `t` in [0,1] where the segment (x0,y0)->(x0+dx,y0+dy) enters the box, if any.
#[allow(clippy::too_many_arguments)]
pub fn seg_box(
    x0: f64,
    y0: f64,
    dx: f64,
    dy: f64,
    bx: f64,
    by: f64,
    bw: f64,
    bh: f64,
) -> Option<f64> {
    let mut lo = 0.0f64;
    let mut hi = 1.0f64;
    for (p, d, min, max) in [(x0, dx, bx, bx + bw), (y0, dy, by, by + bh)] {
        if d.abs() < 1e-9 {
            if p < min || p > max {
                return None;
            }
        } else {
            let (mut a, mut b) = ((min - p) / d, (max - p) / d);
            if a > b {
                std::mem::swap(&mut a, &mut b);
            }
            lo = lo.max(a);
            hi = hi.min(b);
            if lo > hi {
                return None;
            }
        }
    }
    Some(lo)
}

pub fn dist(ax: f64, ay: f64, bx: f64, by: f64) -> f64 {
    ((ax - bx).powi(2) + (ay - by).powi(2)).sqrt()
}
