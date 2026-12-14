# Changelog

## 0.1.0

First release.

- Hash text, files and whole folders with MD5, SHA-1, SHA-224, SHA-256, SHA-384,
  SHA-512, SHA3-256, SHA3-512, BLAKE3 and CRC-32, using a Rust core.
- Compare against an expected hash, or take it from a `SHA256SUMS` or `*.md5` file.
  The algorithm is guessed from the hash length.
- Several algorithms are computed in one pass over a file, with progress and cancel.
- Folder hashing produces a checksum list that `sha256sum -c` can verify.
- Material 3 interface with light, dark and Material You colours.
- `hashcheck` command-line tool sharing the same core.
- In-app **Check for updates** (the app's only network request).
