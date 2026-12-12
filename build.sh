#!/usr/bin/env bash
# Build Draunch: the Rust core for the phone (arm64), its Kotlin bindings, then the APK.
#   ./build.sh            build app/build/outputs/apk/release/app-release.apk
#   ./build.sh install    build and install on the phone over adb
#   ./build.sh dev        build and install the debug app ("Draunch dev", a separate app)
set -euo pipefail
cd "$(dirname "$0")"
[ -n "${ANDROID_HOME:-}" ] || exec nix develop --command "$0" "$@"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.2.13676358}"

# release signing: CI passes the key in the environment; locally it lives outside the repo
key_dir="${XDG_DATA_HOME:-$HOME/.local/share}/draunch"
if [ -z "${DRAUNCH_KEYSTORE:-}" ] && [ -f "$key_dir/release.jks" ]; then
    export DRAUNCH_KEYSTORE="$key_dir/release.jks"
    DRAUNCH_KEYSTORE_PASSWORD="$(cat "$key_dir/release.pass")"
    export DRAUNCH_KEYSTORE_PASSWORD
fi

(
    cd core
    cargo ndk -t arm64-v8a -o ../app/src/main/jniLibs build --release
    # bindings are read from an unstripped host build (release strips uniffi's metadata)
    cargo build --lib
    cargo run --bin uniffi-bindgen -- generate --library target/debug/libdraunch_core.so \
        --language kotlin --out-dir ../app/src/main/java --no-format
)
if [ "${1:-}" = dev ]; then
    gradle --console=plain -q :app:assembleDebug
    adb install -r --user 0 app/build/outputs/apk/debug/app-debug.apk
    exit
fi
gradle --console=plain -q :app:assembleRelease
apk=app/build/outputs/apk/release/app-release.apk
echo "$apk"
if [ "${1:-}" = install ]; then adb install -r --user 0 "$apk"; fi
