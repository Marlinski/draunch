//! Single-stroke letter recognition: the stroke is resampled to a fixed number of points,
//! centred and scaled (keeping its proportions), then compared point by point with letter
//! templates, in both drawing directions. Built-in templates get you started; strokes you
//! confirm by picking an app become your own templates, so it learns your handwriting.

use serde::{Deserialize, Serialize};
use std::sync::OnceLock;

#[derive(uniffi::Record, Clone, Copy, Debug, Serialize, Deserialize, PartialEq)]
pub struct Point {
    pub x: f32,
    pub y: f32,
}

#[derive(uniffi::Record, Clone, Debug)]
pub struct Guess {
    pub letter: String,
    /// lower is closer; around 0.05 is a clean match, above 0.25 is a stretch
    pub distance: f32,
}

const N: usize = 48;

fn p(x: f32, y: f32) -> Point {
    Point { x, y }
}

fn path_len(pts: &[Point]) -> f32 {
    pts.windows(2).map(|w| ((w[1].x - w[0].x).powi(2) + (w[1].y - w[0].y).powi(2)).sqrt()).sum()
}

fn resample(pts: &[Point], n: usize) -> Vec<Point> {
    let step = path_len(pts) / (n - 1) as f32;
    let mut out = vec![pts[0]];
    let mut acc = 0.0;
    let mut prev = pts[0];
    let mut i = 1;
    while i < pts.len() {
        let cur = pts[i];
        let d = ((cur.x - prev.x).powi(2) + (cur.y - prev.y).powi(2)).sqrt();
        if d > 0.0 && acc + d >= step {
            let t = (step - acc) / d;
            let q = p(prev.x + t * (cur.x - prev.x), prev.y + t * (cur.y - prev.y));
            out.push(q);
            prev = q;
            acc = 0.0;
            if out.len() == n {
                break;
            }
        } else {
            acc += d;
            prev = cur;
            i += 1;
        }
    }
    while out.len() < n {
        out.push(*pts.last().unwrap());
    }
    out
}

/// Resampled, centred on its centroid, each axis scaled to 1 so a wide or a tall version of
/// the same letter match; a thin stroke (an I, a dash) keeps its proportions. None for a dot.
pub fn prepare(pts: &[Point]) -> Option<Vec<Point>> {
    if pts.len() < 2 || path_len(pts) <= 0.0 {
        return None;
    }
    let r = resample(pts, N);
    let (mut minx, mut maxx, mut miny, mut maxy) = (f32::MAX, f32::MIN, f32::MAX, f32::MIN);
    for q in &r {
        minx = minx.min(q.x);
        maxx = maxx.max(q.x);
        miny = miny.min(q.y);
        maxy = maxy.max(q.y);
    }
    let (w, h) = (maxx - minx, maxy - miny);
    let s = w.max(h);
    if s <= 0.0 {
        return None;
    }
    let (sx, sy) = if w.min(h) < s * 0.3 { (s, s) } else { (w, h) };
    let cx = r.iter().map(|q| q.x).sum::<f32>() / N as f32;
    let cy = r.iter().map(|q| q.y).sum::<f32>() / N as f32;
    Some(r.iter().map(|q| p((q.x - cx) / sx, (q.y - cy) / sy)).collect())
}

fn mean_dist(a: &[Point], b: &[Point]) -> f32 {
    a.iter().zip(b).map(|(u, v)| ((u.x - v.x).powi(2) + (u.y - v.y).powi(2)).sqrt()).sum::<f32>() / N as f32
}

/// How differently the two strokes turn: 0 when every segment heads the same way.
fn dir_dist(a: &[Point], b: &[Point]) -> f32 {
    let mut sum = 0.0;
    for i in 1..N {
        let (ux, uy) = (a[i].x - a[i - 1].x, a[i].y - a[i - 1].y);
        let (vx, vy) = (b[i].x - b[i - 1].x, b[i].y - b[i - 1].y);
        let n = (ux * ux + uy * uy).sqrt() * (vx * vx + vy * vy).sqrt();
        if n > 0.0 {
            sum += 1.0 - (ux * vx + uy * vy) / n;
        }
    }
    sum / (N - 1) as f32
}

fn combined(s: &[Point], t: &[Point]) -> f32 {
    mean_dist(s, t) + 0.3 * dir_dist(s, t)
}

/// Distance to a template: shape plus direction. Drawing it backwards costs a little.
pub fn distance(s: &[Point], t: &[Point]) -> f32 {
    let rev: Vec<Point> = t.iter().rev().copied().collect();
    combined(s, t).min(combined(s, &rev) * 1.12)
}

fn arc(cx: f32, cy: f32, rx: f32, ry: f32, a0: f32, a1: f32) -> Vec<(f32, f32)> {
    (0..=16)
        .map(|i| {
            let a = (a0 + (a1 - a0) * i as f32 / 16.0).to_radians();
            (cx + rx * a.cos(), cy + ry * a.sin())
        })
        .collect()
}

fn cat(parts: &[&[(f32, f32)]]) -> Vec<(f32, f32)> {
    parts.iter().flat_map(|s| s.iter().copied()).collect()
}

/// One-stroke letter shapes in a unit box, y pointing down. Angles: -90 is the top.
fn shapes() -> Vec<(char, Vec<(f32, f32)>)> {
    let circle = arc(0.5, 0.5, 0.5, 0.5, -90.0, -450.0);
    let bowl_top = arc(0.0, 0.27, 0.85, 0.27, -90.0, 90.0);
    let upper_s = arc(0.5, 0.27, 0.45, 0.25, -30.0, -270.0);
    vec![
        ('A', vec![(0.0, 1.0), (0.5, 0.0), (1.0, 1.0)]),
        ('A', vec![(0.0, 1.0), (0.5, 0.0), (1.0, 1.0), (0.75, 0.55), (0.25, 0.55)]),
        ('B', cat(&[&[(0.0, 0.0), (0.0, 1.0), (0.0, 0.0)], &arc(0.0, 0.25, 0.75, 0.25, -90.0, 90.0), &arc(0.0, 0.75, 0.9, 0.25, -90.0, 90.0)])),
        ('C', arc(0.5, 0.5, 0.5, 0.5, -40.0, -320.0)),
        ('D', cat(&[&[(0.0, 0.0), (0.0, 1.0)], &arc(0.0, 0.5, 0.9, 0.5, 90.0, -90.0)])),
        ('E', cat(&[&upper_s, &arc(0.5, 0.75, 0.45, 0.25, -90.0, -330.0)])),
        ('E', vec![(1.0, 0.0), (0.0, 0.0), (0.0, 0.5), (0.7, 0.5), (0.0, 0.5), (0.0, 1.0), (1.0, 1.0)]),
        ('F', vec![(1.0, 0.0), (0.0, 0.0), (0.0, 1.0)]),
        ('G', cat(&[&arc(0.5, 0.5, 0.5, 0.5, -40.0, -360.0), &[(0.5, 0.5)]])),
        ('H', vec![(0.0, 0.0), (0.0, 1.0), (0.0, 0.55), (0.3, 0.4), (0.7, 0.4), (1.0, 0.55), (1.0, 1.0)]),
        ('H', vec![(0.0, 0.0), (0.0, 1.0), (0.0, 0.5), (1.0, 0.5), (1.0, 0.0), (1.0, 1.0)]),
        ('I', vec![(0.5, 0.0), (0.5, 1.0)]),
        ('J', cat(&[&[(0.7, 0.0), (0.7, 0.75)], &arc(0.4, 0.75, 0.3, 0.25, 0.0, 180.0)])),
        ('K', vec![(0.9, 0.0), (0.1, 0.55), (0.9, 1.0)]),
        ('K', vec![(0.0, 0.0), (0.0, 1.0), (0.0, 0.6), (0.9, 0.0), (0.35, 0.45), (1.0, 1.0)]),
        ('L', vec![(0.0, 0.0), (0.0, 1.0), (0.8, 1.0)]),
        ('M', vec![(0.0, 1.0), (0.0, 0.0), (0.5, 0.6), (1.0, 0.0), (1.0, 1.0)]),
        ('N', vec![(0.0, 1.0), (0.0, 0.0), (1.0, 1.0), (1.0, 0.0)]),
        ('O', circle.clone()),
        ('P', cat(&[&[(0.0, 1.0), (0.0, 0.0)], &bowl_top])),
        ('Q', cat(&[&arc(0.5, 0.5, 0.5, 0.5, -90.0, -315.0), &[(1.0, 1.0)]])),
        ('R', cat(&[&[(0.0, 1.0), (0.0, 0.0)], &bowl_top, &[(0.9, 1.0)]])),
        ('S', cat(&[&upper_s, &arc(0.5, 0.75, 0.45, 0.25, -90.0, 150.0)])),
        ('T', vec![(0.0, 0.0), (1.0, 0.0), (0.55, 0.0), (0.55, 1.0)]),
        ('T', vec![(0.0, 0.0), (1.0, 0.0), (1.0, 1.0)]),
        ('U', cat(&[&[(0.0, 0.0), (0.0, 0.6)], &arc(0.5, 0.6, 0.5, 0.4, 180.0, 0.0), &[(1.0, 0.0)]])),
        ('V', vec![(0.0, 0.0), (0.5, 1.0), (1.0, 0.0)]),
        ('W', vec![(0.0, 0.0), (0.25, 1.0), (0.5, 0.4), (0.75, 1.0), (1.0, 0.0)]),
        ('X', vec![(0.0, 0.0), (1.0, 1.0), (1.0, 0.0), (0.0, 1.0)]),
        ('Y', vec![(0.0, 0.0), (0.5, 0.5), (1.0, 0.0), (0.25, 1.0)]),
        ('Z', vec![(0.0, 0.0), (1.0, 0.0), (0.0, 1.0), (1.0, 1.0)]),
        // lowercase shapes people draw in one stroke
        ('A', cat(&[&arc(0.45, 0.55, 0.45, 0.45, -20.0, -360.0), &[(0.9, 0.1), (0.92, 1.0)]])),
        ('B', cat(&[&[(0.0, 0.0), (0.0, 1.0), (0.0, 0.6)], &arc(0.4, 0.7, 0.4, 0.3, 180.0, 540.0)])),
        ('D', cat(&[&arc(0.4, 0.7, 0.4, 0.3, -30.0, -360.0), &[(0.8, 0.0), (0.8, 1.0)]])),
        ('E', cat(&[&[(0.05, 0.55)], &arc(0.5, 0.5, 0.48, 0.5, 0.0, -320.0)])),
        ('G', cat(&[&arc(0.5, 0.3, 0.45, 0.3, -30.0, -360.0), &[(0.95, 0.85)], &arc(0.5, 0.85, 0.45, 0.15, 0.0, 160.0)])),
        ('M', vec![(0.0, 0.2), (0.0, 1.0), (0.0, 0.4), (0.25, 0.2), (0.5, 0.4), (0.5, 1.0), (0.5, 0.4), (0.75, 0.2), (1.0, 0.4), (1.0, 1.0)]),
        ('N', vec![(0.0, 0.2), (0.0, 1.0), (0.0, 0.45), (0.35, 0.2), (0.7, 0.25), (1.0, 0.5), (1.0, 1.0)]),
        ('R', vec![(0.0, 0.2), (0.0, 1.0), (0.0, 0.5), (0.4, 0.2), (0.9, 0.25)]),
        ('S', cat(&[&arc(0.5, 0.27, 0.45, 0.25, -10.0, -270.0), &arc(0.5, 0.75, 0.45, 0.25, -90.0, 170.0)])),
    ]
}

/// The built-in templates, prepared once.
pub fn builtin() -> &'static [(char, Vec<Point>)] {
    static T: OnceLock<Vec<(char, Vec<Point>)>> = OnceLock::new();
    T.get_or_init(|| {
        shapes()
            .into_iter()
            .filter_map(|(c, v)| prepare(&v.iter().map(|&(x, y)| p(x, y)).collect::<Vec<_>>()).map(|t| (c, t)))
            .collect()
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn guess(pts: &[(f32, f32)]) -> char {
        let s = prepare(&pts.iter().map(|&(x, y)| p(x * 300.0 + 40.0, y * 420.0 + 900.0)).collect::<Vec<_>>()).unwrap();
        builtin().iter().min_by(|a, b| distance(&s, &a.1).total_cmp(&distance(&s, &b.1))).unwrap().0
    }

    #[test]
    fn letters_drawn_loosely() {
        assert_eq!(guess(&[(0.05, 0.0), (0.0, 0.5), (0.02, 1.0), (0.4, 0.98), (0.85, 1.0)]), 'L');
        assert_eq!(guess(&[(0.0, 0.05), (0.5, 0.0), (1.0, 0.02), (0.5, 0.5), (0.02, 0.97), (0.5, 1.0), (1.0, 0.98)]), 'Z');
        assert_eq!(guess(&[(0.0, 0.0), (0.2, 0.5), (0.5, 1.0), (0.8, 0.5), (1.0, 0.05)]), 'V');
        assert_eq!(guess(&arc(0.5, 0.5, 0.48, 0.5, -95.0, -440.0)), 'O');
        assert_eq!(guess(&[(0.5, 0.02), (0.48, 0.5), (0.52, 1.0)]), 'I');
        assert_eq!(guess(&[(0.0, 1.0), (0.05, 0.0), (0.5, 0.55), (0.95, 0.0), (1.0, 1.0)]), 'M');
        assert_eq!(guess(&arc(0.5, 0.5, 0.5, 0.5, -45.0, -315.0)), 'C');
    }
}
