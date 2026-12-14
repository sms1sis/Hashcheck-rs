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
The Android app's only permission is internet access, used when you choose
**Check for updates** (it asks GitHub for the latest release). Files and text are
never uploaded.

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

You need the Android SDK and NDK, JDK 17 or 21, Gradle 9.6 or newer, Rust
(through rustup) and [cargo-ndk](https://github.com/bbqsrc/cargo-ndk). Set
`ANDROID_HOME` and `ANDROID_NDK_HOME`, then:

```
./build_android.sh -d -g          # debug APK, arm64 only
./build_android.sh -a -g          # release APK, all ABIs
```

Plain `gradle assembleDebug` in `android/` also works and builds the Rust library
for every ABI first. Add `-PskipRust` to reuse the libraries already in
`android/app/src/main/jniLibs`.

## CI and releases

- **CI** (`ci.yml`) runs the Rust format, lint and test checks on pushes to `main`
  and on pull requests. It does not build the app.
- **Release Build** (`release.yml`) runs only when started by hand: Actions,
  Release Build, Run workflow. It audits and tests the Rust code, builds a signed
  APK and publishes a GitHub release tagged `v<versionName>`. Bump `versionName`
  and `versionCode` before each release.

The release workflow needs four repository secrets: `KEYSTORE_BASE64`,
`KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`.

## How the Android side talks to Rust

`NativeBridge.kt` declares the `external fun`s; `crates/jni/src/lib.rs` implements
them. Files are not copied: the app opens a content URI, detaches the file
descriptor and hands it to Rust, which reads and closes it. Rust errors become
Java exceptions, and a panic never crosses into the JVM.

## Status

The Rust core, CLI and JNI layer are tested (see above). The Android debug build
compiles and installs on a device; its features have not all been verified yet.

## License

GPL-3.0-or-later. See `LICENSE`. Needs Rust 1.85 or newer (edition 2024).
