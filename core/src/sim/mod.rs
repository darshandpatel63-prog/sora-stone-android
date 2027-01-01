//! Small 2D disc physics shared by the physics games: a flat table, round bodies, sliding
//! friction, bouncing walls and pockets. Fixed time step, no randomness: the same start always
//! gives the same result on the same build.

/// Time step of one tick in seconds. Short enough that a fast striker cannot pass through a coin.
pub const DT: f64 = 1.0 / 240.0;

#[derive(Clone, Debug)]
pub struct Body {
    pub x: f64,
    pub y: f64,
    pub vx: f64,
    pub vy: f64,
    pub r: f64,
    pub m: f64,
    /// false once it has left the table
    pub on: bool,
}

impl Body {
    pub fn new(x: f64, y: f64, r: f64, m: f64) -> Self {
        Body {
            x,
            y,
            vx: 0.0,
            vy: 0.0,
            r,
            m,
            on: true,
        }
    }
}

/// Something a body ran into during one tick.
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Hit {
    Balls(usize, usize),
    /// body and the inward normal of the wall
    Wall(usize, f64, f64),
}

#[derive(Clone, Debug)]
pub struct World {
    pub bodies: Vec<Body>,
    pub w: f64,
    pub h: f64,
    /// slow-down in units per second per second
    pub friction: f64,
    /// bounce kept in a body-body hit (0..1)
    pub e_body: f64,
    /// bounce kept in a wall hit (0..1)
    pub e_wall: f64,
    /// (x, y, radius): a body whose centre gets inside is taken off the table
    pub pockets: Vec<(f64, f64, f64)>,
}

impl World {
    pub fn moving(&self) -> bool {
        self.bodies
            .iter()
            .any(|b| b.on && (b.vx != 0.0 || b.vy != 0.0))
    }

    /// One tick. Appends to `gone` the bodies that dropped into a pocket.
    pub fn step(&mut self, gone: &mut Vec<usize>) {
        self.step_with(gone, &mut |_| {});
    }

    /// `step`, also telling the caller what hit what.
    pub fn step_with(&mut self, gone: &mut Vec<usize>, on_hit: &mut dyn FnMut(Hit)) {
        for (i, b) in self.bodies.iter_mut().enumerate() {
            if !b.on || (b.vx == 0.0 && b.vy == 0.0) {
                continue;
            }
            b.x += b.vx * DT;
            b.y += b.vy * DT;
            let v = (b.vx * b.vx + b.vy * b.vy).sqrt();
            let left = (v - self.friction * DT).max(0.0);
            if left < 4.0 {
                b.vx = 0.0;
                b.vy = 0.0;
            } else {
                b.vx *= left / v;
                b.vy *= left / v;
            }
            if self
                .pockets
                .iter()
                .any(|&(px, py, pr)| (b.x - px) * (b.x - px) + (b.y - py) * (b.y - py) < pr * pr)
            {
                b.on = false;
                b.vx = 0.0;
                b.vy = 0.0;
                gone.push(i);
                continue;
            }
            if b.x < b.r {
                b.x = b.r;
                b.vx = b.vx.abs() * self.e_wall;
                on_hit(Hit::Wall(i, 1.0, 0.0));
            } else if b.x > self.w - b.r {
                b.x = self.w - b.r;
                b.vx = -b.vx.abs() * self.e_wall;
                on_hit(Hit::Wall(i, -1.0, 0.0));
            }
            if b.y < b.r {
                b.y = b.r;
                b.vy = b.vy.abs() * self.e_wall;
                on_hit(Hit::Wall(i, 0.0, 1.0));
            } else if b.y > self.h - b.r {
                b.y = self.h - b.r;
                b.vy = -b.vy.abs() * self.e_wall;
                on_hit(Hit::Wall(i, 0.0, -1.0));
            }
        }
        for i in 0..self.bodies.len() {
            for j in i + 1..self.bodies.len() {
                if self.collide(i, j) {
                    on_hit(Hit::Balls(i, j));
                }
            }
        }
    }

    /// True when the two knocked into each other.
    fn collide(&mut self, i: usize, j: usize) -> bool {
        let (head, tail) = self.bodies.split_at_mut(j);
        let (a, b) = (&mut head[i], &mut tail[0]);
        if !a.on || !b.on {
            return false;
        }
        let (dx, dy) = (b.x - a.x, b.y - a.y);
        let min = a.r + b.r;
        let d2 = dx * dx + dy * dy;
        if d2 >= min * min || d2 == 0.0 {
            return false;
        }
        let d = d2.sqrt();
        let (nx, ny) = (dx / d, dy / d);
        // push apart, the lighter one further
        let over = min - d;
        let share = b.m / (a.m + b.m);
        a.x -= nx * over * share;
        a.y -= ny * over * share;
        b.x += nx * over * (1.0 - share);
        b.y += ny * over * (1.0 - share);
        let closing = (a.vx - b.vx) * nx + (a.vy - b.vy) * ny;
        if closing <= 0.0 {
            return false;
        }
        let impulse = (1.0 + self.e_body) * closing / (1.0 / a.m + 1.0 / b.m);
        a.vx -= impulse / a.m * nx;
        a.vy -= impulse / a.m * ny;
        b.vx += impulse / b.m * nx;
        b.vy += impulse / b.m * ny;
        true
    }

    /// Runs until everything rests (or `max_ticks`). With `every` > 0 the positions are recorded
    /// each `every` ticks and once at the end; a body off the table is recorded as -1, -1.
    pub fn run(&mut self, max_ticks: u32, every: u32) -> (Vec<usize>, Vec<Vec<i32>>) {
        let mut gone = vec![];
        let mut frames = vec![];
        if every > 0 {
            frames.push(self.snapshot());
        }
        let mut tick = 0;
        while tick < max_ticks && self.moving() {
            self.step(&mut gone);
            tick += 1;
            if every > 0 && tick % every == 0 {
                frames.push(self.snapshot());
            }
        }
        for b in &mut self.bodies {
            b.vx = 0.0;
            b.vy = 0.0;
        }
        if every > 0 {
            frames.push(self.snapshot());
        }
        (gone, frames)
    }

    pub fn snapshot(&self) -> Vec<i32> {
        self.bodies
            .iter()
            .flat_map(|b| {
                if b.on {
                    [b.x.round() as i32, b.y.round() as i32]
                } else {
                    [-1, -1]
                }
            })
            .collect()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn world(bodies: Vec<Body>) -> World {
        World {
            bodies,
            w: 1000.0,
            h: 1000.0,
            friction: 700.0,
            e_body: 0.92,
            e_wall: 0.75,
            pockets: vec![(0.0, 0.0, 50.0)],
        }
    }

    #[test]
    fn friction_stops_and_walls_keep_bodies_inside() {
        let mut b = Body::new(500.0, 500.0, 20.0, 1.0);
        b.vx = 2500.0;
        b.vy = 900.0;
        let mut w = world(vec![b]);
        w.run(20_000, 0);
        assert!(!w.moving());
        let b = &w.bodies[0];
        assert!(b.x >= 20.0 && b.x <= 980.0 && b.y >= 20.0 && b.y <= 980.0);
    }

    #[test]
    fn a_head_on_hit_passes_the_speed_on_without_tunnelling() {
        let mut a = Body::new(100.0, 500.0, 28.0, 3.0);
        a.vx = 2800.0;
        let b = Body::new(600.0, 500.0, 22.0, 1.0);
        let mut w = world(vec![a, b]);
        let mut gone = vec![];
        for _ in 0..80 {
            w.step(&mut gone);
        }
        assert!(w.bodies[1].vx > w.bodies[0].vx);
        assert!(w.bodies[1].x > w.bodies[0].x);
    }

    #[test]
    fn pockets_take_bodies_and_runs_repeat_exactly() {
        let mut a = Body::new(300.0, 300.0, 22.0, 1.0);
        a.vx = -900.0;
        a.vy = -900.0;
        let start = world(vec![a]);
        let (mut one, mut two) = (start.clone(), start);
        let r1 = one.run(5000, 8);
        let r2 = two.run(5000, 8);
        assert_eq!(r1, r2);
        assert_eq!(r1.0, vec![0]);
        assert_eq!(r1.1.last().unwrap(), &vec![-1, -1]);
    }
}
