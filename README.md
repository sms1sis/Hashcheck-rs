# Hash Checker RS

[![CI](https://github.com/sms1sis/Hashcheck-rs/actions/workflows/ci.yml/badge.svg)](https://github.com/sms1sis/Hashcheck-rs/actions/workflows/ci.yml)
[![License: GPL v3+](https://img.shields.io/badge/license-GPL--3.0--or--later-blue.svg)](LICENSE)

A Rust rewrite of the [Hash Checker](https://github.com/hash-checker/hash-checker)
Android app: generate hashes of text, files and folders, and compare them with
the hash you were given. The hashing runs in Rust; the Android app is a thin
Kotlin/Compose shell around it, and the same core powers a command-line tool.

**This is a fresh implementation, not a fork. No code from the original was used.**

## Screenshots (Dark theme)

<br/>
<p align="center">
  <img src="screenshots/ss1.png" width="150" />
  <img src="screenshots/ss2.png" width="150" />
  <img src="screenshots/ss3.png" width="150" />
</p>
<br/>

## Install

Download `HashCheckerRS-universal-v<version>.apk` from the
[Releases](https://github.com/sms1sis/Hashcheck-rs/releases) page and open it on
your phone (Android 6.0 or newer). Each release also has a `.sha256` file, so you
can check the download:

```
sha256sum -c HashCheckerRS-universal-v0.3.0.apk.sha256
```

The app can tell you when a newer release exists (menu, **Check for updates**).

## What it does

| | Original | Here |
|---|---|---|
| All the algorithms in the list below | yes | yes |
| BLAKE3 | | yes |
| Hash text | yes | yes |
| Hash a file | yes | yes (streamed, several algorithms in one read, progress and cancel) |
| Compare with an expected hash | yes | yes (ignores case, spaces, `0x`, `ab:cd:` styles; picks the algorithm from the hash length) |
| Take the expected hash from a `SHA256SUMS` / `*.md5` file | | yes (GNU and BSD formats) |
| Hash a whole folder, output a checksum list | | yes |
| Light and dark theme | yes | yes, switchable in the app: System, Light, Dark, AMOLED black (Material You colours on Android 12+) |

### Supported algorithms

Every algorithm the original Hash Checker offers is supported here too. BLAKE3 is the
only addition. "Since" is the version of the original app that introduced it.

| Name | Since (original app) | Status |
|---|---|---|
| [MD5](https://en.wikipedia.org/wiki/MD5) | 1.0.0 | Supporting |
| [SHA-1](https://en.wikipedia.org/wiki/SHA-1) | 1.0.0 | Supporting |
| [SHA-224](https://en.wikipedia.org/wiki/SHA-2) | 1.4.0 | Supporting |
| [SHA-256](https://en.wikipedia.org/wiki/SHA-2) | 1.0.0 | Supporting |
| [SHA-384](https://en.wikipedia.org/wiki/SHA-2) | 1.4.0 | Supporting |
| [SHA-512](https://en.wikipedia.org/wiki/SHA-2) | 1.0.0 | Supporting |
| [CRC-32](https://en.wikipedia.org/wiki/Cyclic_redundancy_check) | 2.9.0 | Supporting |
| [SHA3-224](https://en.wikipedia.org/wiki/SHA-3) | 3.6.5 | Supporting |
| [SHA3-256](https://en.wikipedia.org/wiki/SHA-3) | 3.6.5 | Supporting |
| [SHA3-384](https://en.wikipedia.org/wiki/SHA-3) | 3.6.5 | Supporting |
| [SHA3-512](https://en.wikipedia.org/wiki/SHA-3) | 3.6.5 | Supporting |
| [BLAKE2b](https://en.wikipedia.org/wiki/BLAKE_(hash_function)) (512-bit) | 3.7.2 | Supporting |
| [FNV-1A-32](https://en.wikipedia.org/wiki/Fowler%E2%80%93Noll%E2%80%93Vo_hash_function) | 3.7.2 | Supporting |
| FNV-1A-64 | 3.7.2 | Supporting |
| FNV-1A-128 | 3.7.2 | Supporting |
| FNV-1A-256 | 3.7.2 | Supporting |
| FNV-1A-512 | 3.7.2 | Supporting |
| FNV-1A-1024 | 3.7.2 | Supporting |
| [BLAKE3](https://en.wikipedia.org/wiki/BLAKE_(hash_function)#BLAKE3) | not in the original | Supporting |

MD5, SHA-1, CRC-32 and the FNV-1a hashes are labelled as catching accidental corruption only.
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
cargo test --workspace            # known-answer vectors for every algorithm (FNV-1a checked against an independent reference), streaming, checksum files, folders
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

The Rust core, CLI and JNI layer are tested (see above). The Android app builds
and installs on a device. It has no automated UI tests yet.

## Privacy

Hashing happens on the device. The app asks for one permission, internet, and uses
it for one request: when you choose **Check for updates**, it asks GitHub which
release is the latest (it reads the `releases/latest` redirect). It has no analytics, no ads and no accounts. Files are
opened through the system file picker, so it needs no storage permission.

## Contributing

Issues and pull requests are welcome. Before sending a change, run:

```
cargo fmt --all
cargo clippy --workspace --all-targets -- -D warnings
cargo test --workspace
```

## License

GPL-3.0-or-later. See `LICENSE`. Needs Rust 1.100 or newer (edition 2024).
