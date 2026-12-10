//! Handwritten letter recognition with a tiny neural network (about 90k weights, trained by
//! training/hwr.py on online handwriting). It reads a drawing two ways at once:
//!  - the movement: 40 points along the path with their direction of travel and the pen jumps
//!    between strokes, so an O (one loop) and a D (down, then back up round the arc) differ;
//!  - the shape: a 20x20 image of the ink, which does not care about stroke order.
//! The features below mirror training/hwr.py exactly; change both together.

use crate::strokes::Point;
use std::sync::OnceLock;

pub const LETTERS: &str = "abcdefghijklmnopqrstuvwxyz";
const SEQ: usize = 40;
const GRID: usize = 20;
const SPLAT: f32 = 0.13;

type P = (f32, f32);

fn normalise(strokes: &[Vec<Point>]) -> Vec<Vec<P>> {
    let (mut lo, mut hi) = ((f32::MAX, f32::MAX), (f32::MIN, f32::MIN));
    for p in strokes.iter().flatten() {
        lo = (lo.0.min(p.x), lo.1.min(p.y));
        hi = (hi.0.max(p.x), hi.1.max(p.y));
    }
    let c = ((lo.0 + hi.0) / 2.0, (lo.1 + hi.1) / 2.0);
    let mut s = (hi.0 - lo.0).max(hi.1 - lo.1) / 2.0;
    if s <= 1e-9 {
        s = 1.0;
    }
    strokes.iter().map(|st| st.iter().map(|p| ((p.x - c.0) / s, (p.y - c.1) / s)).collect()).collect()
}

fn len(a: P, b: P) -> f32 {
    ((b.0 - a.0).powi(2) + (b.1 - a.1).powi(2)).sqrt()
}

/// [x, y, dx, dy, jump] x SEQ, channel-major
fn sequence(strokes: &[Vec<P>]) -> Vec<f32> {
    let mut segs: Vec<(P, P, f32)> = Vec::new();
    let mut prev: Option<P> = None;
    for st in strokes {
        if let Some(p) = prev {
            segs.push((p, st[0], 1.0));
        }
        for w in st.windows(2) {
            segs.push((w[0], w[1], 0.0));
        }
        prev = st.last().copied();
    }
    let lens: Vec<f32> = segs.iter().map(|s| len(s.0, s.1)).collect();
    let total: f32 = lens.iter().sum();
    let mut out = vec![0f32; 5 * SEQ];
    if total <= 1e-9 {
        let p = strokes[0][0];
        for i in 0..SEQ {
            out[i] = p.0;
            out[SEQ + i] = p.1;
        }
        return out;
    }
    let step = total / (SEQ - 1) as f32;
    let (mut k, mut acc) = (0usize, 0f32);
    for i in 0..SEQ {
        let d = (i as f32 * step).min(total);
        while k < segs.len() - 1 && acc + lens[k] < d {
            acc += lens[k];
            k += 1;
        }
        let (a, b, jump) = segs[k];
        let t = if lens[k] <= 1e-9 { 0.0 } else { ((d - acc) / lens[k]).clamp(0.0, 1.0) };
        out[i] = a.0 + (b.0 - a.0) * t;
        out[SEQ + i] = a.1 + (b.1 - a.1) * t;
        out[4 * SEQ + i] = jump;
    }
    for i in 0..SEQ {
        let (a, b) = if i + 1 < SEQ { (i, i + 1) } else { (i - 1, i) };
        let v = (out[b] - out[a], out[SEQ + b] - out[SEQ + a]);
        let n = (v.0 * v.0 + v.1 * v.1).sqrt();
        if n > 1e-9 {
            out[2 * SEQ + i] = v.0 / n;
            out[3 * SEQ + i] = v.1 / n;
        }
    }
    out
}

/// GRID x GRID image of the ink, row = y
fn raster(strokes: &[Vec<P>]) -> Vec<f32> {
    let mut pts: Vec<P> = Vec::new();
    for st in strokes {
        pts.push(st[0]);
        for w in st.windows(2) {
            let n = (len(w[0], w[1]) / 0.05).ceil() as usize;
            for j in 1..=n {
                let t = j as f32 / n as f32;
                pts.push((w[0].0 + (w[1].0 - w[0].0) * t, w[0].1 + (w[1].1 - w[0].1) * t));
            }
        }
    }
    let centre = |i: usize| (i as f32 + 0.5) / GRID as f32 * 2.0 - 1.0;
    let mut out = vec![0f32; GRID * GRID];
    for r in 0..GRID {
        for c in 0..GRID {
            let (x, y) = (centre(c), centre(r));
            let d2 = pts.iter().map(|p| (x - p.0).powi(2) + (y - p.1).powi(2)).fold(f32::MAX, f32::min);
            out[r * GRID + c] = (1.0 - d2 / (SPLAT * SPLAT)).clamp(0.0, 1.0);
        }
    }
    out
}

struct Layer {
    w: Vec<f32>,
    b: Vec<f32>,
}

struct Net {
    c1: Layer,
    c2: Layer,
    c3: Layer,
    i1: Layer,
    i2: Layer,
    fi: Layer,
    h1: Layer,
    h2: Layer,
}

fn net() -> &'static Net {
    static NET: OnceLock<Net> = OnceLock::new();
    NET.get_or_init(|| {
        let bytes = include_bytes!("hwr.bin");
        let all: Vec<f32> = bytes.chunks_exact(4).map(|c| f32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect();
        let mut at = 0;
        let mut take = |w: usize, b: usize| {
            let l = Layer { w: all[at..at + w].to_vec(), b: all[at + w..at + w + b].to_vec() };
            at += w + b;
            l
        };
        let n = Net {
            c1: take(32 * 5 * 5, 32),
            c2: take(48 * 32 * 5, 48),
            c3: take(64 * 48 * 3, 64),
            i1: take(16 * 9, 16),
            i2: take(32 * 16 * 9, 32),
            fi: take(64 * 800, 64),
            h1: take(64 * 192, 64),
            h2: take(26 * 64, 26),
        };
        assert_eq!(at, all.len(), "hwr.bin does not match the network");
        n
    })
}

fn conv1d(x: &[f32], cin: usize, l: &Layer, cout: usize, k: usize, stride: usize, pad: usize) -> Vec<f32> {
    let lin = x.len() / cin;
    let lout = (lin + 2 * pad - k) / stride + 1;
    let mut y = vec![0f32; cout * lout];
    for o in 0..cout {
        for t in 0..lout {
            let mut s = l.b[o];
            for i in 0..cin {
                for j in 0..k {
                    let p = (t * stride + j) as isize - pad as isize;
                    if p >= 0 && (p as usize) < lin {
                        s += l.w[(o * cin + i) * k + j] * x[i * lin + p as usize];
                    }
                }
            }
            y[o * lout + t] = s.max(0.0);
        }
    }
    y
}

/// 3x3 convolution, padding 1, ReLU, then 2x2 max pooling
fn conv2d_pool(x: &[f32], cin: usize, h: usize, l: &Layer, cout: usize) -> Vec<f32> {
    let mut y = vec![0f32; cout * h * h];
    for o in 0..cout {
        for r in 0..h {
            for c in 0..h {
                let mut s = l.b[o];
                for i in 0..cin {
                    for dr in 0..3 {
                        let rr = r as isize + dr as isize - 1;
                        if rr < 0 || rr >= h as isize {
                            continue;
                        }
                        for dc in 0..3 {
                            let cc = c as isize + dc as isize - 1;
                            if cc < 0 || cc >= h as isize {
                                continue;
                            }
                            s += l.w[((o * cin + i) * 3 + dr) * 3 + dc] * x[(i * h + rr as usize) * h + cc as usize];
                        }
                    }
                }
                y[(o * h + r) * h + c] = s.max(0.0);
            }
        }
    }
    let hp = h / 2;
    let mut p = vec![0f32; cout * hp * hp];
    for o in 0..cout {
        for r in 0..hp {
            for c in 0..hp {
                let at = |dr: usize, dc: usize| y[(o * h + 2 * r + dr) * h + 2 * c + dc];
                p[(o * hp + r) * hp + c] = at(0, 0).max(at(0, 1)).max(at(1, 0)).max(at(1, 1));
            }
        }
    }
    p
}

fn linear(x: &[f32], l: &Layer, relu: bool) -> Vec<f32> {
    let n = l.b.len();
    (0..n)
        .map(|o| {
            let s = l.b[o] + l.w[o * x.len()..(o + 1) * x.len()].iter().zip(x).map(|(w, v)| w * v).sum::<f32>();
            if relu { s.max(0.0) } else { s }
        })
        .collect()
}

/// Raw scores for each letter a..z, and the drawing's 64-number summary (the layer before
/// the scores), which places similar drawings close together.
pub fn run(strokes: &[Vec<Point>]) -> Option<([f32; 26], Vec<f32>)> {
    let strokes: Vec<Vec<Point>> = strokes.iter().filter(|s| !s.is_empty()).cloned().collect();
    if strokes.is_empty() {
        return None;
    }
    let st = normalise(&strokes);
    let n = net();
    let s = conv1d(&sequence(&st), 5, &n.c1, 32, 5, 1, 2);
    let s = conv1d(&s, 32, &n.c2, 48, 5, 2, 2);
    let s = conv1d(&s, 48, &n.c3, 64, 3, 2, 1);
    let l = s.len() / 64;
    let mut feat: Vec<f32> = (0..64).map(|c| s[c * l..(c + 1) * l].iter().sum::<f32>() / l as f32).collect();
    feat.extend((0..64).map(|c| s[c * l..(c + 1) * l].iter().copied().fold(f32::MIN, f32::max)));
    let i = conv2d_pool(&raster(&st), 1, GRID, &n.i1, 16);
    let i = conv2d_pool(&i, 16, GRID / 2, &n.i2, 32);
    feat.extend(linear(&i, &n.fi, true));
    let h = linear(&feat, &n.h1, true);
    let out = linear(&h, &n.h2, false);
    let mut a = [0f32; 26];
    a.copy_from_slice(&out);
    Some((a, h))
}

/// Turn raw scores into probabilities.
pub fn softmax(mut z: [f32; 26]) -> [f32; 26] {
    let m = z.iter().copied().fold(f32::MIN, f32::max);
    let mut sum = 0.0;
    for v in z.iter_mut() {
        *v = (*v - m).exp();
        sum += *v;
    }
    for v in z.iter_mut() {
        *v /= sum;
    }
    z
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The Rust network gives the same scores as the trained PyTorch one.
    #[test]
    fn matches_training() {
        #[derive(serde::Deserialize)]
        struct Ref {
            strokes: Vec<Vec<[f32; 2]>>,
            logits: Vec<f32>,
        }
        let refs: Vec<Ref> = serde_json::from_str(include_str!("hwr_ref.json")).unwrap();
        for r in refs {
            let st: Vec<Vec<Point>> = r.strokes.iter().map(|s| s.iter().map(|p| Point { x: p[0], y: p[1] }).collect()).collect();
            let got = run(&st).unwrap().0;
            for (a, b) in got.iter().zip(&r.logits) {
                assert!((a - b).abs() < 2e-3 * (1.0 + b.abs()), "{a} vs {b}");
            }
        }
    }
}
