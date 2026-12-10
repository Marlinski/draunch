<p align="center"><img src="docs/icon.svg" width="112" alt="Draunch icon"></p>

<h1 align="center">Draunch</h1>

<p align="center"><b>Draw to launch.</b> A calm, black-and-white Android launcher where you open apps by drawing a letter,<br>steering an orbital wheel with your thumb, or sliding down an alphabet.</p>

<p align="center">
  <a href="https://github.com/Marlinski/draunch/releases/latest/download/draunch.apk"><b>⬇ Download the latest APK</b></a>
  &nbsp;·&nbsp;
  <a href="https://github.com/Marlinski/draunch/releases">All builds</a>
  &nbsp;·&nbsp;
  <a href="https://github.com/Marlinski/draunch/actions/workflows/build.yml"><img src="https://github.com/Marlinski/draunch/actions/workflows/build.yml/badge.svg" alt="Build" valign="middle"></a>
</p>

<p align="center">
  <img src="docs/screenshots/home.webp" width="15%" alt="Home">
  <img src="docs/screenshots/ink.webp" width="15%" alt="Drawing a letter">
  <img src="docs/screenshots/letter.webp" width="15%" alt="Apps for the letter">
  <img src="docs/screenshots/wheel.webp" width="15%" alt="Orbital wheel">
  <img src="docs/screenshots/rail.webp" width="15%" alt="Alphabet rail">
  <img src="docs/screenshots/search.webp" width="15%" alt="Search and calculator">
</p>

## Features

- **Draw a letter, get your apps.** Draw anywhere on the home in one or more strokes. When your finger lifts,
  Draunch shows the apps whose name starts with that letter, then the ones containing it, ranked by how much you
  use them. No letter is shown back to you: if it was unsure, the apps of the next likeliest letters are
  blended in.
- **It reads handwriting it has never seen.** A tiny neural network (88k weights, 2 ms, on the phone) reads both
  the shape and the movement: an O is one loop, a D goes down and back up round the arc. On 15 writers it never
  saw in training it reads 93.5% of letters right, and has the right one in its top three 97.7% of the time.
- **Then it learns yours.** Each app you open from a drawing, and each letter on the *Teach my handwriting* page,
  becomes an example of how you write it: 97.2% right after one example per letter. That app also ranks higher
  for the letter next time.
- **Orbital wheel.** Hold anywhere: your seven favourite apps open on a ring. Your thumb steers a magnifying lens
  that starts on the cancel hub in the middle; apps swell as it nears them, neighbours too. Let go on an app to
  open it, back on the hub to cancel.
- **Alphabet rail.** Slide along the right edge: the letters swell like a wave under your thumb, the list jumps
  to the letter and everything else dims.
- **App list that follows your finger.** Swipe up from the bottom: the list rises with your finger and springs
  open or shut with your release speed. Pull it down from the top to close it.
- **Search and actions.** Apps, contacts, actions and files in one list, best match next to your thumb, Enter
  opens it. Files come from Android's own index (from two letters on, after the apps; long-press to share),
  once you allow all files access in the settings; the camera roll is left out.
  `= 24*7` answers inline (copied on Enter); anything else can go to the web.
- **A calm home.** A large thin clock, the date, your next event, an unread count, a media player for whatever
  is playing, and a four-slot dock (WhatsApp, Contacts, browser, Camera by default; long-press a slot to change it).
- **Black and white, always.** Apps with a monochrome icon get it drawn in white; the others are desaturated.
  Behind them, Draunch's own mountains, your wallpaper, or any photo. The one accent colour comes from your
  wallpaper.
- **Long-press any app** (list, search or letter suggestions): open, put it in the dock or on the wheel, app
  info, uninstall.
- **Settings** with a long-press on the clock (or ⚙ in the app list, or search "settings"): background, wheel and
  dock slots, permissions, teach or forget your handwriting.
- **Private by design.** No internet permission at all. Everything, including the handwriting it learns, stays
  on the phone.

## Gestures

| Gesture | Where it starts | What it does |
| --- | --- | --- |
| Draw | anywhere in the middle | letter → apps (lift and draw again within ~0.4 s to add a stroke) |
| Hold still | anywhere | orbital wheel |
| Slide up or down | right edge | alphabet rail |
| Swipe up | bottom of the screen | app list |
| Swipe down | top of the screen | notification shade |
| Tap / long-press | dock | open / change the slot |
| Long-press | an app anywhere | app menu |
| Long-press | the clock | settings |

## Install

1. On the phone, download [draunch.apk](https://github.com/Marlinski/draunch/releases/latest/download/draunch.apk)
   and open it (allow your browser to install apps when asked).
2. Make it your home app: *Settings → Apps → Default apps → Home app → Draunch*.
3. For the media player and the unread count, give it notification access when the home asks.

Every push to `main` publishes a new build. [Obtainium](https://github.com/ImranR98/Obtainium) pointed at this
repository keeps it updated. Requires Android 14 or newer on a 64-bit ARM phone.

**Permissions:** contacts (search), calendar (your next event), notification access (player and unread count),
all files access (files in the search), expand status bar (swipe down). All optional; the launcher works without them.

## How it's built

The interface is Kotlin and Jetpack Compose. The parts that think are in Rust (`core/`), called through
[uniffi](https://github.com/mozilla/uniffi-rs):

- **Handwriting:** a two-branch network. One branch reads the path, 40 points with their direction and the pen
  jumps between strokes (1D convolutions); the other reads a 20x20 image of the ink (2D convolutions). Trained on
  [UJI Pen Characters](https://archive.ics.uci.edu/dataset/488) with random slant, rotation and stretch, see
  [training/](training/). It runs as plain Rust, no ML library. Your own examples vote by similarity on top.
- **Ranking:** prefix, word-start, initials and fuzzy matching with accents folded, plus a usage score that
  decays over two weeks and remembers what you picked for which letters.
- **Calculator:** a small parser for `+ - * / % ^`, parentheses and decimals.

```
core/              Rust: search, ranking, strokes, calculator (cargo test)
app/               Android app (Kotlin, Compose)
build.sh           Rust for arm64 → Kotlin bindings → APK
flake.nix          the whole toolchain: JDK 17, Gradle, Android SDK 36 + NDK r28, cargo-ndk
```

### Build from source

With Nix: `nix develop` (or direnv), then `./build.sh` (APK in `app/build/outputs/apk/release/`),
`./build.sh install` to install it over adb, or `./build.sh dev` for the separate "Draunch dev" app.

Without Nix you need JDK 17, Gradle 8.14, Android SDK platform 36 with build-tools 36.0.0 and NDK
28.2.13676358 (`ANDROID_HOME` set), Rust from `rust-toolchain.toml` and `cargo install cargo-ndk`.

A release build is signed when `DRAUNCH_KEYSTORE` and `DRAUNCH_KEYSTORE_PASSWORD` are set, otherwise with the
debug key.

## Next

- Ripples through a viscous liquid that bend the background while you draw.
- Drawing from the lock screen: a quick settings tile opens the canvas, unlocking opens the app.
- Reordering the wheel by long-press, and a widget for an AI assistant on the home.
