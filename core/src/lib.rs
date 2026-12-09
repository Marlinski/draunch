//! Draunch's brain: ranks apps, actions and people for the palette, learns from what is picked,
//! and answers arithmetic. Kotlin calls it through uniffi.

use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::fs;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};

mod calc;
mod strokes;
pub use calc::calculate;
pub use strokes::{Guess, Point};

uniffi::setup_scaffolding!();

#[derive(uniffi::Enum, Clone, Copy, Debug, PartialEq, Eq)]
pub enum EntryKind {
    App,
    Action,
    Contact,
    Answer,
}

#[derive(uniffi::Record, Clone, Debug)]
pub struct Entry {
    pub id: String,
    pub title: String,
    pub subtitle: String,
    pub kind: EntryKind,
    pub keywords: Vec<String>,
}

#[derive(uniffi::Record, Clone, Debug)]
pub struct Hit {
    pub id: String,
    pub title: String,
    pub subtitle: String,
    pub kind: EntryKind,
    pub score: f64,
}

#[derive(Serialize, Deserialize, Default, Clone)]
struct Usage {
    count: u32,
    last: u64,
}

#[derive(Serialize, Deserialize, Default)]
struct Store {
    #[serde(default)]
    usage: HashMap<String, Usage>,
    /// query -> entry id -> times picked for that query
    #[serde(default)]
    picks: HashMap<String, HashMap<String, u32>>,
    /// letter -> your own strokes for it, already prepared, newest last
    #[serde(default)]
    strokes: HashMap<String, Vec<Vec<Point>>>,
}

struct Prepared {
    entry: Entry,
    title: String,
    compact: String,
    words: Vec<String>,
    initials: String,
    keywords: Vec<String>,
}

struct State {
    entries: Vec<Prepared>,
    store: Store,
}

#[derive(uniffi::Object)]
pub struct Engine {
    path: PathBuf,
    state: Mutex<State>,
}

fn now() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0)
}

/// Lowercase, accents folded, anything that isn't a letter or digit becomes a space.
pub fn normalize(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for c in s.chars().flat_map(char::to_lowercase) {
        let f = match c {
            'à' | 'á' | 'â' | 'ä' | 'ã' | 'å' => "a",
            'ç' => "c",
            'è' | 'é' | 'ê' | 'ë' => "e",
            'ì' | 'í' | 'î' | 'ï' => "i",
            'ñ' => "n",
            'ò' | 'ó' | 'ô' | 'ö' | 'õ' => "o",
            'ù' | 'ú' | 'û' | 'ü' => "u",
            'ÿ' | 'ý' => "y",
            'œ' => "oe",
            'æ' => "ae",
            c if c.is_alphanumeric() => {
                out.push(c);
                continue;
            }
            _ => " ",
        };
        out.push_str(f);
    }
    out.split_whitespace().collect::<Vec<_>>().join(" ")
}

fn prepare(entry: Entry) -> Prepared {
    let title = normalize(&entry.title);
    let words: Vec<String> = title.split(' ').map(str::to_string).collect();
    let initials = words.iter().filter_map(|w| w.chars().next()).collect();
    let keywords = entry.keywords.iter().map(|k| normalize(k)).collect();
    Prepared { compact: title.replace(' ', ""), title, words, initials, keywords, entry }
}

/// How well the query matches, or None. Prefixes beat word starts beat initials beat fuzzy.
fn match_score(q: &str, p: &Prepared) -> Option<f64> {
    if p.title == q {
        return Some(1000.0);
    }
    if p.title.starts_with(q) {
        return Some(900.0 - (p.title.len() - q.len()) as f64 * 0.5);
    }
    if let Some(i) = p.words.iter().position(|w| w.starts_with(q)) {
        return Some(800.0 - i as f64 * 10.0);
    }
    if q.len() >= 2 && p.initials.starts_with(q) {
        return Some(720.0);
    }
    if p.keywords.iter().any(|k| k.starts_with(q)) {
        return Some(650.0);
    }
    if p.title.contains(q) {
        return Some(500.0);
    }
    // fuzzy: every query letter in order, fewer and shorter gaps are better
    let qc: Vec<char> = q.chars().filter(|c| *c != ' ').collect();
    if qc.len() < 2 {
        return None;
    }
    let mut it = p.compact.char_indices();
    let (mut first, mut last, mut gaps) = (None, 0usize, 0usize);
    for qch in qc {
        loop {
            let (i, c) = it.next()?;
            if c == qch {
                if let Some(_) = first {
                    gaps += i - last - 1;
                } else {
                    first = Some(i);
                }
                last = i;
                break;
            }
        }
    }
    Some((300.0 - gaps as f64 * 12.0 - first.unwrap_or(0) as f64 * 3.0).max(1.0))
}

impl State {
    fn boost(&self, id: &str, q: &str, t: u64) -> f64 {
        let mut b = 0.0;
        if let Some(u) = self.store.usage.get(id) {
            let age_days = t.saturating_sub(u.last) as f64 / 86400.0;
            let decay = 0.5f64.powf(age_days / 14.0).max(0.3);
            b += 60.0 * (1.0 + u.count as f64).ln() * decay;
        }
        // what was picked for this query, or for a shorter prefix of it
        let mut prefix = q.to_string();
        while !prefix.is_empty() {
            if let Some(n) = self.store.picks.get(&prefix).and_then(|m| m.get(id)) {
                b += (*n as f64 * 80.0).min(400.0) * prefix.len() as f64 / q.len() as f64;
                break;
            }
            prefix.pop();
        }
        b
    }
}

impl Engine {
    fn save(&self, st: &State) {
        if let Ok(json) = serde_json::to_vec(&st.store) {
            let tmp = self.path.with_extension("tmp");
            if fs::write(&tmp, json).is_ok() {
                let _ = fs::rename(&tmp, &self.path);
            }
        }
    }
}

#[uniffi::export]
impl Engine {
    #[uniffi::constructor]
    pub fn new(store_path: String) -> Arc<Self> {
        let path = PathBuf::from(store_path);
        let store = fs::read(&path).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default();
        Arc::new(Self { path, state: Mutex::new(State { entries: Vec::new(), store }) })
    }

    pub fn set_entries(&self, entries: Vec<Entry>) {
        let prepared = entries.into_iter().map(prepare).collect();
        self.state.lock().unwrap().entries = prepared;
    }

    /// Best matches first. An empty query lists what you use most, then every app A to Z.
    pub fn search(&self, query: String, limit: u32) -> Vec<Hit> {
        let st = self.state.lock().unwrap();
        let t = now();
        let q = normalize(&query);
        let mut hits: Vec<Hit> = Vec::new();
        if let Some(v) = calculate(query.clone()) {
            hits.push(Hit { id: "answer".into(), title: v, subtitle: query.trim().into(), kind: EntryKind::Answer, score: 5000.0 });
        }
        for p in &st.entries {
            let score = if q.is_empty() {
                let b = st.boost(&p.entry.id, "", t);
                if b > 0.0 {
                    1000.0 + b
                } else if p.entry.kind == EntryKind::App {
                    1.0
                } else {
                    continue;
                }
            } else {
                match match_score(&q, p) {
                    Some(s) => s + st.boost(&p.entry.id, &q, t),
                    None => continue,
                }
            };
            hits.push(Hit { id: p.entry.id.clone(), title: p.entry.title.clone(), subtitle: p.entry.subtitle.clone(), kind: p.entry.kind, score });
        }
        hits.sort_by(|a, b| b.score.total_cmp(&a.score).then_with(|| a.title.to_lowercase().cmp(&b.title.to_lowercase())));
        hits.truncate(limit as usize);
        hits
    }

    /// Remember a pick, so the same letters find it first next time.
    pub fn record_launch(&self, id: String, query: String) {
        let mut st = self.state.lock().unwrap();
        let u = st.store.usage.entry(id.clone()).or_default();
        u.count += 1;
        u.last = now();
        let q = normalize(&query);
        if !q.is_empty() && q.len() <= 24 {
            *st.store.picks.entry(q).or_default().entry(id).or_default() += 1;
        }
        self.save(&st);
    }

    /// The likeliest letters for a drawn stroke, closest first (up to 4, one per letter).
    pub fn recognize(&self, points: Vec<Point>) -> Vec<Guess> {
        let Some(s) = strokes::prepare(&points) else { return Vec::new() };
        let st = self.state.lock().unwrap();
        let mut best: HashMap<String, f32> = HashMap::new();
        let mut keep = |c: String, d: f32| {
            let e = best.entry(c).or_insert(f32::MAX);
            *e = e.min(d);
        };
        for (c, t) in strokes::builtin() {
            keep(c.to_string(), strokes::distance(&s, t));
        }
        // your own strokes count a bit more than the built-in shapes
        for (c, list) in &st.store.strokes {
            for t in list {
                keep(c.clone(), strokes::distance(&s, t) * 0.85);
            }
        }
        let mut out: Vec<Guess> = best.into_iter().map(|(letter, distance)| Guess { letter, distance }).collect();
        out.sort_by(|a, b| a.distance.total_cmp(&b.distance));
        out.truncate(4);
        out
    }

    /// Keep a stroke as one of your templates for this letter (the last 8 per letter).
    pub fn learn_stroke(&self, letter: String, points: Vec<Point>) {
        let Some(s) = strokes::prepare(&points) else { return };
        let mut st = self.state.lock().unwrap();
        let list = st.store.strokes.entry(letter.to_uppercase()).or_default();
        list.push(s);
        if list.len() > 8 {
            list.remove(0);
        }
        self.save(&st);
    }

    /// Apps for a letter: names starting with it, then a word starting with it, then containing
    /// it, each ranked by how much you use them (and what you picked for this letter before).
    pub fn apps_for_letter(&self, letter: String, limit: u32) -> Vec<Hit> {
        let st = self.state.lock().unwrap();
        let t = now();
        let q = normalize(&letter);
        if q.is_empty() {
            return Vec::new();
        }
        let mut hits: Vec<Hit> = st
            .entries
            .iter()
            .filter(|p| p.entry.kind == EntryKind::App)
            .filter_map(|p| {
                let tier = if p.title.starts_with(&q) {
                    3000.0
                } else if p.words.iter().any(|w| w.starts_with(&q)) {
                    2000.0
                } else if p.compact.contains(&q) {
                    1000.0
                } else {
                    return None;
                };
                let score = tier + st.boost(&p.entry.id, &q, t).min(900.0);
                Some(Hit { id: p.entry.id.clone(), title: p.entry.title.clone(), subtitle: String::new(), kind: EntryKind::App, score })
            })
            .collect();
        hits.sort_by(|a, b| b.score.total_cmp(&a.score).then_with(|| a.title.to_lowercase().cmp(&b.title.to_lowercase())));
        hits.truncate(limit as usize);
        hits
    }

    /// Apps for a drawn stroke, without asking which letter it was: the apps of the two or three
    /// likeliest letters are merged, a less likely letter costing in proportion to how much worse
    /// it matched. Each hit's subtitle is the letter that brought it, to learn from the pick.
    pub fn suggest(&self, points: Vec<Point>, limit: u32) -> Vec<Hit> {
        let guesses = self.recognize(points);
        let Some(best) = guesses.first().map(|g| g.distance) else { return Vec::new() };
        let mut merged: HashMap<String, Hit> = HashMap::new();
        for g in guesses.iter().take(3).filter(|g| g.distance <= best * 1.6 + 0.04) {
            let penalty = ((g.distance - best) * 9000.0) as f64;
            for mut h in self.apps_for_letter(g.letter.clone(), 12) {
                h.score -= penalty;
                h.subtitle = g.letter.clone();
                let keep = merged.get(&h.id).map_or(true, |o| o.score < h.score);
                if keep {
                    merged.insert(h.id.clone(), h);
                }
            }
        }
        let mut out: Vec<Hit> = merged.into_values().collect();
        out.sort_by(|a, b| b.score.total_cmp(&a.score));
        out.truncate(limit as usize);
        out
    }

    /// Drop every stroke learned from you; the built-in shapes remain.
    pub fn forget_strokes(&self) {
        let mut st = self.state.lock().unwrap();
        st.store.strokes.clear();
        self.save(&st);
    }

    /// Entry ids by how much they're used, most first.
    pub fn most_used(&self, limit: u32) -> Vec<String> {
        let st = self.state.lock().unwrap();
        let t = now();
        let mut ids: Vec<(String, f64)> = st.store.usage.keys().map(|id| (id.clone(), st.boost(id, "", t))).collect();
        ids.sort_by(|a, b| b.1.total_cmp(&a.1));
        ids.into_iter().take(limit as usize).map(|(id, _)| id).collect()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn app(id: &str, title: &str) -> Entry {
        Entry { id: id.into(), title: title.into(), subtitle: String::new(), kind: EntryKind::App, keywords: vec![] }
    }

    fn engine() -> Arc<Engine> {
        use std::sync::atomic::{AtomicU32, Ordering};
        static NEXT: AtomicU32 = AtomicU32::new(0);
        let name = format!("arc-test-{}-{}.json", std::process::id(), NEXT.fetch_add(1, Ordering::Relaxed));
        let e = Engine::new(std::env::temp_dir().join(name).display().to_string());
        e.set_entries(vec![
            app("spotify", "Spotify"),
            app("signal", "Signal"),
            app("settings", "Paramètres"),
            app("syncthing", "Syncthing-Fork"),
            app("keepass", "KeePassDX"),
            Entry { id: "ssh".into(), title: "ssh server".into(), subtitle: "Haven".into(), kind: EntryKind::Action, keywords: vec!["terminal".into()] },
        ]);
        e
    }

    #[test]
    fn prefix_and_accents() {
        let e = engine();
        assert_eq!(e.search("para".into(), 5)[0].id, "settings");
        assert_eq!(e.search("paramè".into(), 5)[0].id, "settings");
        assert_eq!(e.search("kp".into(), 5)[0].id, "keepass");
        assert_eq!(e.search("term".into(), 5)[0].id, "ssh");
        assert_eq!(e.search("ssh se".into(), 5)[0].id, "ssh");
    }

    #[test]
    fn learns_from_picks() {
        let e = engine();
        assert_eq!(e.search("s".into(), 5)[0].id, "signal");
        e.record_launch("spotify".into(), "s".into());
        e.record_launch("spotify".into(), "s".into());
        assert_eq!(e.search("s".into(), 5)[0].id, "spotify");
        assert_eq!(e.search("".into(), 5)[0].id, "spotify");
    }

    #[test]
    fn letter_ranking() {
        let e = engine();
        let ids: Vec<String> = e.apps_for_letter("s".into(), 10).into_iter().map(|h| h.id).collect();
        assert_eq!(&ids[..3], ["signal", "spotify", "syncthing"]);
        e.record_launch("syncthing".into(), "s".into());
        assert_eq!(e.apps_for_letter("s".into(), 10)[0].id, "syncthing");
        // K is inside KeePassDX's name, but a starting K still ranks first
        assert_eq!(e.apps_for_letter("k".into(), 10)[0].id, "keepass");
    }

    #[test]
    fn learns_a_stroke() {
        let e = engine();
        let squiggle: Vec<Point> = (0..30).map(|i| Point { x: i as f32 * 10.0, y: ((i as f32) * 0.7).sin() * 80.0 }).collect();
        e.learn_stroke("w".into(), squiggle.clone());
        assert_eq!(e.recognize(squiggle)[0].letter, "W");
    }

    #[test]
    fn answers_first() {
        let e = engine();
        let h = e.search("= 24*7".into(), 5);
        assert_eq!(h[0].kind, EntryKind::Answer);
        assert_eq!(h[0].title, "168");
    }
}
