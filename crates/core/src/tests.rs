use crate::*;
use std::io::Read;

// ---- known-answer vectors -------------------------------------------------

#[test]
fn abc_vectors() {
    let cases = [
        (Algorithm::Md5, "900150983cd24fb0d6963f7d28e17f72"),
        (Algorithm::Sha1, "a9993e364706816aba3e25717850c26c9cd0d89d"),
        (
            Algorithm::Sha224,
            "23097d223405d8228642a477bda255b32aadbce4bda0b3f7e36c9da7",
        ),
        (
            Algorithm::Sha256,
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
        ),
        (
            Algorithm::Sha384,
            "cb00753f45a35e8bb5a03d699ac65007272c32ab0eded1631a8b605a43ff5bed8086072ba1e7cc2358baeca134c825a7",
        ),
        (
            Algorithm::Sha512,
            "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f",
        ),
        (
            Algorithm::Sha3_256,
            "3a985da74fe225b2045c172d6bd390bd855f086e3e9d525b46bfe24511431532",
        ),
        (
            Algorithm::Sha3_512,
            "b751850b1a57168a5693cd924b6b096e08f621827444f70d884f5d0240d2712e10e116e9192af3c91a7ec57647e3934057340b4cf408d5a56592f8274eec53f0",
        ),
        (
            Algorithm::Blake3,
            "6437b3ac38465133ffb63b75273a8db548c558465d79db03fd359c6cd5bd9d85",
        ),
    ];
    for (algo, expected) in cases {
        assert_eq!(hash_text(algo, "abc"), expected, "{algo}");
    }
}

#[test]
fn crc32_check_value() {
    // The standard CRC-32 check value.
    assert_eq!(hash_text(Algorithm::Crc32, "123456789"), "cbf43926");
}

#[test]
fn empty_input_vectors() {
    assert_eq!(
        hash_text(Algorithm::Md5, ""),
        "d41d8cd98f00b204e9800998ecf8427e"
    );
    assert_eq!(
        hash_text(Algorithm::Sha256, ""),
        "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
    );
    assert_eq!(
        hash_text(Algorithm::Blake3, ""),
        "af1349b9f5f9a1a6a0404dea36dcc9499bcb25c9adc112b7cc9a93cae41f3262"
    );
    assert_eq!(hash_text(Algorithm::Crc32, ""), "00000000");
}

#[test]
fn unicode_text_is_hashed_as_utf8() {
    // "é" is two bytes in UTF-8 (c3 a9)
    assert_eq!(
        hash_text(Algorithm::Md5, "é"),
        hash_bytes(Algorithm::Md5, &[0xc3, 0xa9])
    );
}

#[test]
fn digest_len_matches_output() {
    for algo in Algorithm::ALL {
        assert_eq!(hash_text(algo, "x").len(), algo.hex_len(), "{algo}");
    }
}

// ---- streaming ------------------------------------------------------------

/// A reader that hands out at most `chunk` bytes per call.
struct Trickle<'a> {
    data: &'a [u8],
    chunk: usize,
}

impl Read for Trickle<'_> {
    fn read(&mut self, buf: &mut [u8]) -> std::io::Result<usize> {
        let n = self.chunk.min(buf.len()).min(self.data.len());
        buf[..n].copy_from_slice(&self.data[..n]);
        self.data = &self.data[n..];
        Ok(n)
    }
}

fn sample(len: usize) -> Vec<u8> {
    (0..len).map(|i| (i * 31 + 7) as u8).collect()
}

#[test]
fn streaming_equals_one_shot_for_every_algorithm() {
    let data = sample(BUF_SIZE * 2 + 12345);
    for algo in Algorithm::ALL {
        let streamed = hash_reader(
            algo,
            Trickle {
                data: &data,
                chunk: 1000,
            },
        )
        .unwrap();
        assert_eq!(streamed, hash_bytes(algo, &data), "{algo}");
    }
}

#[test]
fn multi_pass_matches_single_algorithm_results() {
    let data = sample(300_000);
    let all = hash_reader_multi(&Algorithm::ALL, &data[..], |_| true).unwrap();
    assert_eq!(all.len(), Algorithm::ALL.len());
    for (algo, hex) in all {
        assert_eq!(hex, hash_bytes(algo, &data), "{algo}");
    }
}

#[test]
fn progress_reports_growing_totals_and_can_cancel() {
    let data = sample(BUF_SIZE * 4);
    let mut seen = Vec::new();
    hash_reader_multi(&[Algorithm::Sha256], &data[..], |n| {
        seen.push(n);
        true
    })
    .unwrap();
    assert_eq!(*seen.last().unwrap(), data.len() as u64);
    assert!(seen.windows(2).all(|w| w[0] < w[1]));

    let mut calls = 0;
    let r = hash_reader_multi(&[Algorithm::Sha256], &data[..], |_| {
        calls += 1;
        calls < 2
    });
    assert!(matches!(r, Err(HashError::Cancelled)));
    assert_eq!(calls, 2);
}

// ---- algorithm names / detection -----------------------------------------

#[test]
fn algorithm_names_parse_loosely() {
    for algo in Algorithm::ALL {
        assert_eq!(algo.name().parse::<Algorithm>().unwrap(), algo);
        assert_eq!(
            algo.name().to_lowercase().parse::<Algorithm>().unwrap(),
            algo
        );
    }
    assert_eq!("sha_256".parse::<Algorithm>().unwrap(), Algorithm::Sha256);
    assert_eq!(
        "SHA3-256".parse::<Algorithm>().unwrap(),
        Algorithm::Sha3_256
    );
    assert_eq!(
        "sha3_512".parse::<Algorithm>().unwrap(),
        Algorithm::Sha3_512
    );
    assert!("sha-999".parse::<Algorithm>().is_err());
}

#[test]
fn candidates_by_length() {
    assert_eq!(Algorithm::candidates_for_hex_len(32), vec![Algorithm::Md5]);
    assert_eq!(Algorithm::candidates_for_hex_len(64)[0], Algorithm::Sha256);
    assert_eq!(Algorithm::candidates_for_hex_len(64).len(), 3);
    assert!(Algorithm::candidates_for_hex_len(33).is_empty());
    for algo in Algorithm::ALL {
        assert!(Algorithm::candidates_for_hex_len(algo.hex_len()).contains(&algo));
    }
}

// ---- comparing ------------------------------------------------------------

#[test]
fn normalize_handles_pasted_formats() {
    assert_eq!(normalize_hash("  ABCDEF12 \n"), "abcdef12");
    assert_eq!(normalize_hash("0xCBF43926"), "cbf43926");
    assert_eq!(normalize_hash("ab:CD:ef"), "abcdef");
    assert_eq!(normalize_hash("sha256:ABCD"), "abcd");
    assert_eq!(normalize_hash("ab cd\tef"), "abcdef");
}

#[test]
fn equality_ignores_case_and_spacing_but_not_content() {
    let h = hash_text(Algorithm::Sha256, "abc");
    assert!(hashes_equal(&h, &h.to_uppercase()));
    assert!(hashes_equal(&h, &format!("  {h}\n")));
    let mut wrong = h.clone();
    wrong.replace_range(0..1, "0");
    assert!(!hashes_equal(&h, &wrong));
    assert!(!hashes_equal(&h, &h[..h.len() - 2]));
    assert!(!hashes_equal("", ""));
}

#[test]
fn hex_validation() {
    assert!(is_valid_hex("deadBEEF"));
    assert!(!is_valid_hex(""));
    assert!(!is_valid_hex("xyz1"));
    assert!(!is_valid_hex("abc")); // odd length
}

// ---- checksum files -------------------------------------------------------

const HASH_A: &str = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
const HASH_B: &str = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

#[test]
fn parses_gnu_format() {
    let text = format!(
        "# comment\n{HASH_A}  abc.txt\n{HASH_B} *dir/empty.bin\r\n\n{}  UPPER.TXT\n",
        HASH_A.to_uppercase()
    );
    let e = parse_checksum_file(&text);
    assert_eq!(e.len(), 3);
    assert_eq!(
        (e[0].hash.as_str(), e[0].file.as_str()),
        (HASH_A, "abc.txt")
    );
    assert_eq!(e[1].file, "dir/empty.bin");
    assert_eq!(e[2].hash, HASH_A, "hash is lowercased");
    assert!(e.iter().all(|x| x.algorithm.is_none()));
}

#[test]
fn parses_bsd_format() {
    let text =
        format!("SHA256 (my file.iso) = {HASH_A}\nMD5 (x) = d41d8cd98f00b204e9800998ecf8427e\n");
    let e = parse_checksum_file(&text);
    assert_eq!(e.len(), 2);
    assert_eq!(e[0].file, "my file.iso");
    assert_eq!(e[0].algorithm, Some(Algorithm::Sha256));
    assert_eq!(e[1].algorithm, Some(Algorithm::Md5));
}

#[test]
fn parses_bare_hash_file_and_bom() {
    let e = parse_checksum_file(&format!("\u{feff}{HASH_A}\n"));
    assert_eq!(e.len(), 1);
    assert_eq!(e[0].file, "");
    assert_eq!(e[0].hash, HASH_A);
}

#[test]
fn ignores_garbage_lines() {
    assert!(parse_checksum_file("hello world\nnot a hash line\n").is_empty());
}

#[test]
fn find_entry_matches_by_base_name() {
    let e = parse_checksum_file(&format!("{HASH_A}  ./sub/Abc.txt\n{HASH_B}  other.bin\n"));
    assert_eq!(find_entry(&e, "Abc.txt").unwrap().hash, HASH_A);
    assert_eq!(find_entry(&e, "/storage/x/abc.txt").unwrap().hash, HASH_A);
    assert!(find_entry(&e, "nope").is_none());

    let bare = parse_checksum_file(HASH_A);
    assert_eq!(find_entry(&bare, "anything.iso").unwrap().hash, HASH_A);
}

#[test]
fn resolve_algorithm_priority() {
    let gnu = &parse_checksum_file(&format!("{HASH_A}  f"))[0];
    assert_eq!(resolve_algorithm(gnu, None), Some(Algorithm::Sha256));
    assert_eq!(
        resolve_algorithm(gnu, Some(Algorithm::Blake3)),
        Some(Algorithm::Blake3)
    );
    let bsd = &parse_checksum_file(&format!("SHA3-256 (f) = {HASH_A}"))[0];
    assert_eq!(resolve_algorithm(bsd, None), Some(Algorithm::Sha3_256));
    let odd = ChecksumEntry {
        hash: "abcd".into(),
        file: "f".into(),
        algorithm: None,
    };
    assert_eq!(resolve_algorithm(&odd, None), None);
}

// ---- files and folders ----------------------------------------------------

struct TempDir(std::path::PathBuf);

impl TempDir {
    fn new(name: &str) -> Self {
        let p = std::env::temp_dir().join(format!("hashcheck-test-{}-{name}", std::process::id()));
        let _ = std::fs::remove_dir_all(&p);
        std::fs::create_dir_all(&p).unwrap();
        TempDir(p)
    }
}

impl Drop for TempDir {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.0);
    }
}

#[test]
fn hashes_files_and_reports_missing() {
    let dir = TempDir::new("file");
    let f = dir.0.join("abc.txt");
    std::fs::write(&f, "abc").unwrap();
    assert_eq!(hash_file(Algorithm::Sha256, &f).unwrap(), HASH_A);
    match hash_file(Algorithm::Sha256, dir.0.join("nope")) {
        Err(HashError::Io(e)) => assert_eq!(e.kind(), std::io::ErrorKind::NotFound),
        other => panic!("unexpected {other:?}"),
    }
}

#[test]
fn check_entries_reports_ok_mismatch_missing() {
    let dir = TempDir::new("check");
    std::fs::write(dir.0.join("abc.txt"), "abc").unwrap();
    std::fs::write(dir.0.join("changed.txt"), "tampered").unwrap();
    let sums = format!("{HASH_A}  abc.txt\n{HASH_A}  changed.txt\n{HASH_B}  gone.txt\n");
    let results = check_entries(&parse_checksum_file(&sums), &dir.0, None);
    assert!(matches!(results[0].status, CheckStatus::Ok));
    assert!(matches!(results[1].status, CheckStatus::Mismatch { .. }));
    assert!(matches!(results[2].status, CheckStatus::Missing));
}

#[test]
fn hash_dir_is_sorted_recursive_and_round_trips() {
    let dir = TempDir::new("walk");
    std::fs::create_dir_all(dir.0.join("sub/deeper")).unwrap();
    std::fs::write(dir.0.join("b.txt"), "abc").unwrap();
    std::fs::write(dir.0.join("a.txt"), "").unwrap();
    std::fs::write(dir.0.join("sub/deeper/c.txt"), "abc").unwrap();

    let visited = std::sync::Mutex::new(Vec::new());
    let items = hash_dir(Algorithm::Sha256, &dir.0, |p| {
        visited.lock().unwrap().push(p.to_string())
    })
    .unwrap();
    let names: Vec<_> = items.iter().map(|i| i.rel_path.as_str()).collect();
    assert_eq!(names, ["a.txt", "b.txt", "sub/deeper/c.txt"]);
    let mut visited = visited.into_inner().unwrap();
    visited.sort();
    assert_eq!(visited, names);
    assert_eq!(items[0].result.as_deref(), Ok(HASH_B));
    assert_eq!(items[2].result.as_deref(), Ok(HASH_A));

    // The generated checksum file verifies cleanly.
    let text = format_checksum_file(&items);
    let results = check_entries(&parse_checksum_file(&text), &dir.0, None);
    assert_eq!(results.len(), 3);
    assert!(results.iter().all(|r| matches!(r.status, CheckStatus::Ok)));
}

#[test]
fn parallel_paths_match_one_shot_hashing() {
    // Larger than both parallel thresholds and not a multiple of the buffer.
    let data: Vec<u8> = (0..3 * 1024 * 1024 + 17).map(|i| (i % 251) as u8).collect();
    let all = hash_reader_multi(&Algorithm::ALL, &data[..], |_| true).unwrap();
    for (algorithm, hex) in all {
        // Small pieces stay on the single-threaded path.
        let mut serial = Hasher::new(algorithm);
        data.chunks(4096).for_each(|c| serial.update(c));
        assert_eq!(hex, serial.finalize_hex(), "{algorithm}");
    }
}
