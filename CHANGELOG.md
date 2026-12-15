# Changelog

## 0.3.0

- **Theme** option in the ⋮ menu: System default, Light, Dark or AMOLED black
  (pure black, for OLED screens). It applies at once and is remembered. Status and
  navigation bar icons follow the chosen theme.
- **Check for updates** no longer fails with "GitHub returned error 403". It used the
  GitHub API, which allows only 60 requests an hour per IP address and so blocks
  shared mobile and VPN connections; it now reads the `releases/latest` redirect
  on github.com, which has no such limit.
- Added SHA3-224, SHA3-384, BLAKE2b (512-bit digest) and FNV-1a in 32, 64, 128,
  256, 512 and 1024 bits, so every algorithm of the original Hash Checker is now
  covered (BLAKE3 remains the one extra).
- The wide FNV-1a variants are unrolled at compile time: 256-bit runs about 6x
  faster, 512-bit about 4x, 1024-bit about 1.5x. 32 and 64-bit run at the speed of
  the `fnv` crate.
- FNV-1a is marked as not safe against tampering, like CRC-32, MD5 and SHA-1.
- Hash-length detection knows the new digest sizes (e.g. 128 hex characters can
  be SHA-512, SHA3-512, BLAKE2b or FNV-1a-512).
- Hash crates updated to the digest 0.11 generation (sha2 0.11, sha3 0.12,
  sha1 0.11, md-5 0.11, blake2 0.11).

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
