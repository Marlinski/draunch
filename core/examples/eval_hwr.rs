//! Score the recognizer on a JSON file of samples ([{letter, strokes: [[[x, y], ...]]}]):
//!     cargo run --release --example eval_hwr -- ../training/data/uji_test.json
use draunch_core::{Engine, Point};

#[derive(serde::Deserialize)]
struct Sample {
    letter: String,
    #[serde(default)]
    writer: u32,
    #[serde(default)]
    rep: u32,
    strokes: Vec<Vec<[f32; 2]>>,
}

fn main() {
    let path = std::env::args().nth(1).expect("samples.json");
    let samples: Vec<Sample> = serde_json::from_str(&std::fs::read_to_string(path).unwrap()).unwrap();
    let store = std::env::temp_dir().join(format!("draunch-eval-{}.json", std::process::id()));
    let engine = Engine::new(store.to_string_lossy().into());
    // personal: per writer, learn their first drawings of each letter, then read the second ones
    if std::env::args().nth(2).as_deref() == Some("personal") {
        let mut writers: Vec<u32> = samples.iter().map(|s| s.writer).collect();
        writers.sort();
        writers.dedup();
        let (mut base, mut mine, mut n) = (0, 0, 0);
        for w in writers {
            let e = Engine::new(std::env::temp_dir().join(format!("draunch-eval-{}-{w}.json", std::process::id())).to_string_lossy().into());
            let pts = |s: &Sample| -> Vec<Vec<Point>> { s.strokes.iter().map(|st| st.iter().map(|p| Point { x: p[0], y: p[1] }).collect()).collect() };
            let test: Vec<&Sample> = samples.iter().filter(|s| s.writer == w && s.rep == 2).collect();
            for s in &test {
                base += (e.recognize(pts(s))[0].letter == s.letter.to_lowercase()) as u32;
            }
            for s in samples.iter().filter(|s| s.writer == w && s.rep == 1) {
                e.learn(s.letter.clone(), pts(s));
            }
            for s in &test {
                mine += (e.recognize(pts(s))[0].letter == s.letter.to_lowercase()) as u32;
                n += 1;
            }
        }
        println!("{n} drawings: top1 {:.3} without, {:.3} after learning each writer's first set", base as f32 / n as f32, mine as f32 / n as f32);
        return;
    }
    let (mut top1, mut top3) = (0, 0);
    let t = std::time::Instant::now();
    for s in &samples {
        let strokes: Vec<Vec<Point>> = s.strokes.iter().map(|st| st.iter().map(|p| Point { x: p[0], y: p[1] }).collect()).collect();
        let guesses = engine.recognize(strokes);
        let want = s.letter.to_lowercase();
        let rank = guesses.iter().position(|g| g.letter.to_lowercase() == want);
        top1 += (rank == Some(0)) as u32;
        top3 += matches!(rank, Some(r) if r < 3) as u32;
    }
    let n = samples.len() as f32;
    println!("{} samples  top1 {:.3}  top3 {:.3}  ({:.2} ms each)", samples.len(), top1 as f32 / n, top3 as f32 / n, t.elapsed().as_secs_f32() * 1000.0 / n);
    let _ = std::fs::remove_file(store);
}
