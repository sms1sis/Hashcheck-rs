#!/bin/bash
set -e

# Always run from the repository root (where this script lives).
cd "$(dirname "$(readlink -f "$0")")"

# ── Argument parsing ──────────────────────────────────────────────────────────
BUILD_MODE="release"
CARGO_FLAGS="--release"
GRADLE_TASK="assembleRelease"
ABIS=("arm64-v8a")
BUILD_APK=0

usage() {
    echo "Usage: $0 [-d] [-a] [-g]"
    echo "  -d   debug build (default: release)"
    echo "  -a   all ABIs: arm64-v8a, armeabi-v7a, x86_64 (default: arm64-v8a)"
    echo "  -g   also build the APK with Gradle"
}

while getopts "dagh" opt; do
  case $opt in
    d) BUILD_MODE="debug"; CARGO_FLAGS=""; GRADLE_TASK="assembleDebug" ;;
    a) ABIS=("arm64-v8a" "armeabi-v7a" "x86_64") ;;
    g) BUILD_APK=1 ;;
    h) usage; exit 0 ;;
    *) usage >&2; exit 1 ;;
  esac
done

# ── NDK setup ─────────────────────────────────────────────────────────────────
if [ -z "$ANDROID_NDK_HOME" ]; then
    SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
    # Pick the newest installed NDK.
    NDK_VERSION=$(ls "$SDK/ndk" 2>/dev/null | sort -V | tail -1)
    if [ -n "$NDK_VERSION" ]; then
        export ANDROID_NDK_HOME="$SDK/ndk/$NDK_VERSION"
    fi
fi

if [ ! -d "$ANDROID_NDK_HOME" ]; then
    echo "ERROR: NDK not found. Set ANDROID_NDK_HOME to your NDK directory." >&2
    exit 1
fi

# ── Tool checks ───────────────────────────────────────────────────────────────
for ABI in "${ABIS[@]}"; do
    case $ABI in
        arm64-v8a)   TARGET="aarch64-linux-android" ;;
        armeabi-v7a) TARGET="armv7-linux-androideabi" ;;
        x86_64)      TARGET="x86_64-linux-android" ;;
    esac
    if ! rustup target list --installed | grep -qx "$TARGET"; then
        echo "Rust target $TARGET not found, adding..."
        rustup target add "$TARGET"
    fi
done

if ! command -v cargo-ndk &> /dev/null; then
    echo "cargo-ndk not found, installing..."
    cargo install cargo-ndk --locked
fi

# ── Version sync ──────────────────────────────────────────────────────────────
# build.gradle.kts is the source of truth; only touch Cargo.toml on a change.
VERSION=$(grep 'versionName' android/app/build.gradle.kts | head -1 | awk -F'"' '{print $2}')
if [ -z "$VERSION" ]; then
    echo "WARNING: could not parse versionName, keeping Cargo.toml version"
else
    CURRENT=$(grep '^version' Cargo.toml | head -1 | awk -F'"' '{print $2}')
    if [ "$VERSION" != "$CURRENT" ]; then
        sed -i "s/^version = \".*\"/version = \"$VERSION\"/" Cargo.toml
        echo "Version synced: $CURRENT → $VERSION"
    fi
fi

# ── Build ─────────────────────────────────────────────────────────────────────
OUTPUT_DIR="android/app/src/main/jniLibs"

TARGET_ARGS=()
for ABI in "${ABIS[@]}"; do
    TARGET_ARGS+=("-t" "$ABI")
done

echo "NDK:  $ANDROID_NDK_HOME"
echo "ABIs: ${ABIS[*]} [$BUILD_MODE]"
echo "--------------------------------------------------"

# Remove old libraries so stale ABIs never end up in the APK.
rm -rf "$OUTPUT_DIR"

# --platform matches minSdk in build.gradle.kts.
cargo ndk "${TARGET_ARGS[@]}" --platform 21 -o "$OUTPUT_DIR" \
    build $CARGO_FLAGS -p hashcheck-jni

# ── Verify output ─────────────────────────────────────────────────────────────
for ABI in "${ABIS[@]}"; do
    SO_PATH="$OUTPUT_DIR/$ABI/libhashcheck_jni.so"
    if [ ! -s "$SO_PATH" ]; then
        echo "ERROR: .so missing or empty at $SO_PATH" >&2
        exit 1
    fi
    echo "Built $(du -h "$SO_PATH" | cut -f1) → $SO_PATH"
done

# ── APK (optional) ────────────────────────────────────────────────────────────
if [ "$BUILD_APK" -eq 1 ]; then
    if [ -x android/gradlew ]; then
        GRADLE="$PWD/android/gradlew"
    elif command -v gradle &> /dev/null; then
        GRADLE="gradle"
    else
        echo "ERROR: no android/gradlew and no gradle on PATH." >&2
        exit 1
    fi
    # -PskipRust: the libraries were just built above.
    "$GRADLE" -p android "$GRADLE_TASK" -PskipRust
    echo "--------------------------------------------------"
    find android/app/build/outputs/apk -name '*.apk'
fi

echo "Done."
