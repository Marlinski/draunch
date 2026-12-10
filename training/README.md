# Handwriting model

The network that reads drawn letters (`core/src/hwr.rs`, weights in `core/src/hwr.bin`) is
trained here on [UJI Pen Characters v2](https://archive.ics.uci.edu/dataset/488) (CC BY 4.0):
11,640 characters from 60 writers, recorded with their pen movement. The 15 writers of its test
split are never seen in training, so the score below is how it reads a stranger.

```sh
cd training
uv venv .venv && uv pip install --python .venv/bin/python numpy scipy torch --index-url https://download.pytorch.org/whl/cpu
mkdir -p data/uji && curl -L -o data/uji/ujipenchars2.txt \
  https://archive.ics.uci.edu/ml/machine-learning-databases/uji-penchars/version2/ujipenchars2.txt
.venv/bin/python hwr.py train        # ~30 min on 4 CPU cores; writes core/src/hwr.bin and hwr_ref.json
.venv/bin/python hwr.py eval FILE    # score on drawings exported from the phone
```

Then `cargo test` in `core/` checks that the Rust network gives the same scores as PyTorch, and
`cargo run --release --example eval_hwr -- FILE` scores the whole recognizer.

Drawings from the app's "Teach my handwriting" page are in its `files/handwriting.json`
(`adb shell run-as org.marlinski.draunch cat files/handwriting.json`).
