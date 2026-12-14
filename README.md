# Hash Checker RS

A Rust rewrite of the [Hash Checker](https://github.com/hash-checker/hash-checker)
Android app: generate hashes of text, files and folders, and compare them with
the hash you were given. The hashing runs in Rust; the Android app is a thin
Kotlin/Compose shell around it, and the same core powers a command-line tool.

This is a fresh implementation, not a fork. No code from the original was used.

## What it does

| | Original | Here |
|---|---|---|
| MD5, SHA-1, SHA-224, SHA-256, SHA-384, SHA-512, CRC-32 | yes | yes |
| SHA3-256, SHA3-512, BLAKE3 | | yes |
| Hash text | yes | yes |
| Hash a file | yes | yes (streamed, several algorithms in one read, progress and cancel) |
| Compare with an expected hash | yes | yes (ignores case, spaces, `0x`, `ab:cd:` styles; picks the algorithm from the hash length) |
| Take the expected hash from a `SHA256SUMS` / `*.md5` file | | yes (GNU and BSD formats) |
| Hash a whole folder, output a checksum list | | yes |
| Light and dark theme | yes | yes (Material You colours on Android 12+) |

MD5, SHA-1 and CRC-32 are labelled as catching accidental corruption only.
The Android app requests no permissions and has no network access.

## Layout

```
crates/core   hashing, comparing, checksum files, folders      (Rust library)
crates/cli    `hashcheck` command                              (Rust binary)
crates/jni    JNI bindings used by the Android app             (Rust cdylib)
android/      Kotlin + Jetpack Compose app
```

## Command line

```
cargo run -p hashcheck -- hash file.iso -a sha256,blake3
cargo run -p hashcheck -- text "hello" -a md5
cargo run -p hashcheck -- verify file.iso <hash-or-SHA256SUMS-file>
cargo run -p hashcheck -- check SHA256SUMS            # like sha256sum -c
cargo run -p hashcheck -- dir some/folder -o SUMS     # `sha256sum -c` can verify it
cargo run -p hashcheck -- algos
```

Exit codes: `0` everything matched, `1` error, `2` a hash did not match.

## Tests

```
cargo test --workspace            # known-answer vectors for every algorithm, streaming, checksum files, folders
crates/jni/host-test/run.sh       # loads the JNI library in a desktop JVM and calls every native function
```

## Building the Android app

You need Android Studio (or the Android SDK + NDK), JDK 17, Rust, and
[cargo-ndk](https://github.com/bbqsrc/cargo-ndk):

```
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk --locked
export ANDROID_NDK_HOME=/path/to/ndk
cd android
gradle assembleDebug              # builds the Rust library for every ABI first
```

Or open `android/` in Android Studio. Use `-PskipRust` to reuse libraries already
in `android/app/src/main/jniLibs`. The CI workflow does the same on every push.
There is no release signing configuration yet.

## How the Android side talks to Rust

`NativeBridge.kt` declares the `external fun`s; `crates/jni/src/lib.rs` implements
them. Files are not copied: the app opens a content URI, detaches the file
descriptor and hands it to Rust, which reads and closes it. Rust errors become
Java exceptions, and a panic never crosses into the JVM.

## Status

The Rust core, CLI and JNI layer are tested (see above). The Android UI was written
without access to the Android SDK and has not been compiled or run on a device yet:
expect to fix a few compile errors on the first build.

## License

GPL-3.0-or-later. See `LICENSE`. Needs Rust 1.85 or newer (edition 2024).
