"""Draunch handwriting: data, features, model, training.

The features here are mirrored exactly by core/src/hwr.rs; change both together.

    .venv/bin/python hwr.py train [EPOCHS] [FINGER.json ...]   # train, write ../core/src/hwr.bin
    .venv/bin/python hwr.py eval FILE  # top-1/top-3 on a JSON file of samples
"""
import json, math, random, re, struct, sys, time
from pathlib import Path

import numpy as np
import torch
import torch.nn as nn
import torch.nn.functional as F

HERE = Path(__file__).parent
LETTERS = "abcdefghijklmnopqrstuvwxyz"
SEQ = 40          # points along the path
GRID = 20         # raster size
SPLAT = 0.13      # ink radius, in normalised units ([-1, 1] across the longest side)

# ---------------------------------------------------------------- features

def normalise(strokes):
    """Centre on the bounding box, scale the longest side to [-1, 1], keep the aspect."""
    pts = np.concatenate([np.asarray(s, np.float64) for s in strokes])
    lo, hi = pts.min(0), pts.max(0)
    c = (lo + hi) / 2
    s = max(hi[0] - lo[0], hi[1] - lo[1]) / 2
    if s <= 1e-9:
        s = 1.0
    return [(np.asarray(st, np.float64) - c) / s for st in strokes]


def path_segments(strokes):
    """Segments (a, b, jump) of the whole drawing, pen jumps between strokes included."""
    segs = []
    prev = None
    for st in strokes:
        if prev is not None:
            segs.append((prev, st[0], 1.0))
        for i in range(1, len(st)):
            segs.append((st[i - 1], st[i], 0.0))
        prev = st[-1]
    return segs


def sequence(strokes):
    """SEQ points evenly along the path: x, y, unit direction dx, dy, and 1 on a pen jump."""
    segs = path_segments(strokes)
    lens = [float(np.hypot(*(b - a))) for a, b, _ in segs]
    total = sum(lens)
    out = np.zeros((5, SEQ), np.float32)
    if total <= 1e-9:
        p = strokes[0][0]
        out[0, :], out[1, :] = p[0], p[1]
        return out
    step = total / (SEQ - 1)
    k, acc = 0, 0.0  # segment index, length before it
    for i in range(SEQ):
        d = min(i * step, total)
        while k < len(segs) - 1 and acc + lens[k] < d:
            acc += lens[k]
            k += 1
        a, b, jump = segs[k]
        t = 0.0 if lens[k] <= 1e-9 else (d - acc) / lens[k]
        p = a + (b - a) * min(max(t, 0.0), 1.0)
        out[0, i], out[1, i], out[4, i] = p[0], p[1], jump
    for i in range(SEQ):
        j = min(i + 1, SEQ - 1)
        a = out[:2, i if j > i else i - 1]
        b = out[:2, j if j > i else i]
        v = b - a
        n = float(np.hypot(*v))
        if n > 1e-9:
            out[2, i], out[3, i] = v[0] / n, v[1] / n
    return out


def raster(strokes):
    """GRID x GRID image of the ink (not the jumps), soft round brush, values in [0, 1]."""
    pts = []
    for st in strokes:
        pts.append(st[0])
        for i in range(1, len(st)):
            a, b = st[i - 1], st[i]
            n = int(math.ceil(float(np.hypot(*(b - a))) / 0.05))
            for j in range(1, n + 1):
                pts.append(a + (b - a) * (j / n))
    pts = np.asarray(pts)
    centres = (np.arange(GRID) + 0.5) / GRID * 2 - 1  # pixel centres in [-1, 1]
    gx, gy = np.meshgrid(centres, centres)  # [row=y, col=x]
    d2 = (gx[None] - pts[:, 0, None, None]) ** 2 + (gy[None] - pts[:, 1, None, None]) ** 2
    v = np.clip(1 - d2.min(0) / (SPLAT * SPLAT), 0, 1)
    return v.astype(np.float32)[None]


def features(strokes):
    st = normalise(strokes)
    return sequence(st), raster(st)

# ---------------------------------------------------------------- data

def load_uji(path=HERE / "data/uji/ujipenchars2.txt"):
    """[(letter index, writer, test?, strokes)] for a-z and A-Z."""
    out, lines = [], path.read_text().splitlines()
    i = 0
    while i < len(lines):
        m = re.match(r"WORD (\S+) (\w+)_\w+_W(\d+)-", lines[i])
        if not m:
            i += 1
            continue
        ch, split, writer = m.group(1), m.group(2), int(m.group(3))
        n = int(lines[i + 1].split()[1])
        strokes = []
        for k in range(n):
            nums = list(map(float, lines[i + 2 + k].split("#")[1].split()))
            strokes.append(np.array(nums).reshape(-1, 2))
        i += 2 + n
        if len(ch) == 1 and ch.lower() in LETTERS:
            out.append((LETTERS.index(ch.lower()), writer, split == "tst", strokes))
    return out


def load_json(path):
    """Samples recorded on the phone: [{"letter": "a", "strokes": [[[x, y], ...], ...]}]."""
    out = []
    for s in json.loads(Path(path).read_text()):
        if s["letter"].lower() in LETTERS and s["strokes"]:
            out.append((LETTERS.index(s["letter"].lower()), 0, True, [np.asarray(st, np.float64) for st in s["strokes"] if st]))
    return out


def augment(strokes, rng):
    """A plausible other hand: slant, rotation, stretch, shaky finger, misplaced strokes."""
    st = [s.copy() for s in normalise(strokes)]
    if len(st) > 1 and rng.random() < 0.15:
        rng.shuffle(st)
    st = [s[::-1].copy() if rng.random() < 0.06 else s for s in st]
    if len(st) > 1:
        st = [s + rng.normal(0, 0.07, 2) for s in st]
    a = rng.normal(0, math.radians(9))
    sh = rng.normal(0, 0.18)
    sx, sy = np.exp(rng.normal(0, 0.15, 2))
    m = np.array([[math.cos(a), -math.sin(a)], [math.sin(a), math.cos(a)]]) @ np.array([[1, sh], [0, 1]]) @ np.diag([sx, sy])
    out = []
    for s in st:
        s = s @ m.T
        if len(s) > 4 and rng.random() < 0.3:  # trim a pen-down or pen-up hook
            cut = rng.integers(0, max(1, len(s) // 12) + 1)
            s = s[cut:] if rng.random() < 0.5 else s[: len(s) - cut]
        s = s + rng.normal(0, 0.012, s.shape)
        out.append(s)
    return out


def batch(samples, rng=None):
    seqs, imgs, ys = [], [], []
    for y, _, _, st in samples:
        q, r = features(augment(st, rng) if rng is not None else st)
        seqs.append(q), imgs.append(r), ys.append(y)
    return torch.from_numpy(np.stack(seqs)), torch.from_numpy(np.stack(imgs)), torch.tensor(ys)

# ---------------------------------------------------------------- model

class Net(nn.Module):
    """Movement branch (1D conv over the path) + shape branch (2D conv over the ink)."""

    def __init__(self):
        super().__init__()
        self.c1 = nn.Conv1d(5, 32, 5, padding=2)
        self.c2 = nn.Conv1d(32, 48, 5, stride=2, padding=2)
        self.c3 = nn.Conv1d(48, 64, 3, stride=2, padding=1)
        self.i1 = nn.Conv2d(1, 16, 3, padding=1)
        self.i2 = nn.Conv2d(16, 32, 3, padding=1)
        self.fi = nn.Linear(32 * 5 * 5, 64)
        self.h1 = nn.Linear(128 + 64, 64)
        self.h2 = nn.Linear(64, len(LETTERS))
        self.drop = nn.Dropout(0.25)

    def forward(self, seq, img):
        s = F.relu(self.c1(seq))
        s = F.relu(self.c2(s))
        s = F.relu(self.c3(s))
        s = torch.cat([s.mean(2), s.amax(2)], 1)
        i = F.max_pool2d(F.relu(self.i1(img)), 2)
        i = F.max_pool2d(F.relu(self.i2(i)), 2)
        i = F.relu(self.fi(i.flatten(1)))
        h = F.relu(self.h1(self.drop(torch.cat([s, i], 1))))
        return self.h2(self.drop(h))

    def export(self, path):
        """All weights as little-endian f32, layer by layer (weight then bias), as hwr.rs reads them."""
        with open(path, "wb") as f:
            for layer in [self.c1, self.c2, self.c3, self.i1, self.i2, self.fi, self.h1, self.h2]:
                for t in [layer.weight, layer.bias]:
                    f.write(t.detach().numpy().astype("<f4").tobytes())

# ---------------------------------------------------------------- train / eval

def evaluate(net, samples):
    net.eval()
    with torch.no_grad():
        q, r, y = batch(samples)
        top = net(q, r).topk(3, 1).indices
    top1 = (top[:, 0] == y).float().mean().item()
    top3 = (top == y[:, None]).any(1).float().mean().item()
    return top1, top3, top, y


def train(epochs=80, seed=1, extra=(), repeat=20):
    """extra: JSON files of drawings made with a finger on the phone, each repeated `repeat`
    times (with fresh random distortions each time) since UJI was written with a pen."""
    torch.manual_seed(seed)
    rng = np.random.default_rng(seed)
    data = load_uji()
    tr = [s for s in data if not s[2]]
    te = [s for s in data if s[2]]
    finger = [(y, w, False, st) for path in extra for y, w, _, st in load_json(path)]
    tr += finger * repeat
    print(f"{len(tr)} training samples ({len(finger)} finger drawings x{repeat}), {len(te)} test (writers never seen)")
    net = Net()
    print(sum(p.numel() for p in net.parameters()), "parameters")
    opt = torch.optim.AdamW(net.parameters(), 3e-3, weight_decay=1e-3)
    sched = torch.optim.lr_scheduler.OneCycleLR(opt, 3e-3, total_steps=epochs * math.ceil(len(tr) / 64))
    best = 0
    for ep in range(epochs):
        net.train()
        random.Random(ep).shuffle(tr)
        t0, loss_sum = time.time(), 0.0
        for k in range(0, len(tr), 64):
            q, r, y = batch(tr[k : k + 64], rng)
            loss = F.cross_entropy(net(q, r), y, label_smoothing=0.05)
            opt.zero_grad()
            loss.backward()
            opt.step()
            sched.step()
            loss_sum += loss.item()
        if ep % 5 == 4 or ep == epochs - 1:
            t1, t3, _, _ = evaluate(net, te)
            print(f"epoch {ep + 1:3d}  loss {loss_sum / (len(tr) / 64):.3f}  test top1 {t1:.3f}  top3 {t3:.3f}  ({time.time() - t0:.0f}s)", flush=True)
    torch.save(net.state_dict(), HERE / "hwr.pt")
    net.export(HERE.parent / "core/src/hwr.bin")
    # reference outputs for the Rust parity test
    net.eval()
    ref = []
    for y, _, _, st in te[:: len(te) // 6][:6]:
        q, r = features(st)
        with torch.no_grad():
            logits = net(torch.from_numpy(q)[None], torch.from_numpy(r)[None])[0]
        ref.append({"strokes": [s.tolist() for s in st], "logits": logits.tolist()})
    (HERE.parent / "core/src/hwr_ref.json").write_text(json.dumps(ref))
    confusion(net, te)


def confusion(net, samples):
    t1, t3, top, y = evaluate(net, samples)
    print(f"top1 {t1:.3f}  top3 {t3:.3f}  on {len(samples)}")
    pairs = {}
    for a, b in zip(y.tolist(), top[:, 0].tolist()):
        if a != b:
            pairs[(LETTERS[a], LETTERS[b])] = pairs.get((LETTERS[a], LETTERS[b]), 0) + 1
    print("most confused (drawn -> read):", ", ".join(f"{a}->{b} {n}" for (a, b), n in sorted(pairs.items(), key=lambda x: -x[1])[:12]))


if __name__ == "__main__":
    if sys.argv[1] == "train":
        # hwr.py train [EPOCHS] [finger.json ...]
        train(int(sys.argv[2]) if len(sys.argv) > 2 else 80, extra=sys.argv[3:])
    elif sys.argv[1] == "eval":
        net = Net()
        net.load_state_dict(torch.load(HERE / "hwr.pt"))
        confusion(net, load_json(sys.argv[2]))
