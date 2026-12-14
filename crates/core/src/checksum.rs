use crate::{Algorithm, HashError, hash_file, hashes_equal, is_valid_hex, normalize_hash};
use std::path::Path;

/// One line of a checksum file.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ChecksumEntry {
    /// Lowercase hex digest.
    pub hash: String,
    /// File name as written in the checksum file. Empty if the file contains
    /// only a bare hash.
    pub file: String,
    /// Algorithm, if the format names it (BSD style). GNU style does not.
    pub algorithm: Option<Algorithm>,
}

/// Parse the text of a checksum file. Understands:
///
/// * GNU / `sha256sum` style: `<hex>  name` and `<hex> *name` (binary mode)
/// * BSD style: `SHA256 (name) = <hex>`
/// * a file containing just a hash
///
/// Blank lines and `#` comments are skipped, as are lines that are not
/// recognisable.
pub fn parse_checksum_file(text: &str) -> Vec<ChecksumEntry> {
    let text = text.strip_prefix('\u{feff}').unwrap_or(text);
    text.lines().filter_map(parse_line).collect()
}

fn parse_line(line: &str) -> Option<ChecksumEntry> {
    let line = line.trim_end_matches(['\r', '\n']).trim_start();
    if line.is_empty() || line.starts_with('#') {
        return None;
    }

    // BSD: ALGO (name) = hex
    if let Some(open) = line.find(" (") {
        if let Some(close) = line.rfind(") = ") {
            if close > open {
                if let Ok(algorithm) = line[..open].parse::<Algorithm>() {
                    let hash = normalize_hash(&line[close + 4..]);
                    if is_valid_hex(&hash) {
                        return Some(ChecksumEntry {
                            hash,
                            file: line[open + 2..close].to_string(),
                            algorithm: Some(algorithm),
                        });
                    }
                }
            }
        }
    }

    // GNU: hex, then one space, then ' ' (text) or '*' (binary), then name.
    // Some tools write a single space; accept that too.
    let line = line.strip_prefix('\\').unwrap_or(line); // GNU escaped-name marker
    let hex_end = line
        .find(|c: char| !c.is_ascii_hexdigit())
        .unwrap_or(line.len());
    let (hex, rest) = line.split_at(hex_end);
    if hex.is_empty() || hex.len() % 2 != 0 {
        return None;
    }
    if rest.trim().is_empty() {
        return Some(ChecksumEntry {
            hash: hex.to_lowercase(),
            file: String::new(),
            algorithm: None,
        });
    }
    let rest = rest.strip_prefix(' ')?;
    let name = rest
        .strip_prefix(' ')
        .or_else(|| rest.strip_prefix('*'))
        .unwrap_or(rest);
    if name.is_empty() {
        return None;
    }
    Some(ChecksumEntry {
        hash: hex.to_lowercase(),
        file: name.to_string(),
        algorithm: None,
    })
}

/// Find the entry for `file_name` (path components are ignored; exact match
/// wins over a case-insensitive one). A checksum file holding a single bare
/// hash matches any file name.
pub fn find_entry<'a>(entries: &'a [ChecksumEntry], file_name: &str) -> Option<&'a ChecksumEntry> {
    let want = base_name(file_name);
    entries
        .iter()
        .find(|e| !e.file.is_empty() && base_name(&e.file) == want)
        .or_else(|| {
            entries
                .iter()
                .find(|e| !e.file.is_empty() && base_name(&e.file).eq_ignore_ascii_case(want))
        })
        .or_else(|| {
            if entries.len() == 1 && entries[0].file.is_empty() {
                Some(&entries[0])
            } else {
                None
            }
        })
}

fn base_name(path: &str) -> &str {
    path.rsplit(['/', '\\']).next().unwrap_or(path)
}

/// Decide which algorithm an entry uses: an explicit override wins, then the
/// one named in the file, then a guess from the digest length.
pub fn resolve_algorithm(entry: &ChecksumEntry, forced: Option<Algorithm>) -> Option<Algorithm> {
    forced.or(entry.algorithm).or_else(|| {
        Algorithm::candidates_for_hex_len(entry.hash.len())
            .first()
            .copied()
    })
}

#[derive(Debug)]
pub enum CheckStatus {
    Ok,
    Mismatch {
        actual: String,
    },
    /// The listed file does not exist.
    Missing,
    /// Could not read the file, or the algorithm could not be determined.
    Error(String),
}

#[derive(Debug)]
pub struct CheckResult {
    pub entry: ChecksumEntry,
    pub status: CheckStatus,
}

/// Verify every entry of a parsed checksum file against files under
/// `base_dir` (like `sha256sum -c`). Entries without a file name are skipped.
pub fn check_entries(
    entries: &[ChecksumEntry],
    base_dir: &Path,
    forced: Option<Algorithm>,
) -> Vec<CheckResult> {
    entries
        .iter()
        .filter(|e| !e.file.is_empty())
        .map(|entry| {
            let status = match resolve_algorithm(entry, forced) {
                None => CheckStatus::Error(format!(
                    "cannot tell the algorithm from a {}-character hash",
                    entry.hash.len()
                )),
                Some(algo) => {
                    let path = base_dir.join(entry.file.replace('\\', "/"));
                    match hash_file(algo, &path) {
                        Ok(actual) if hashes_equal(&actual, &entry.hash) => CheckStatus::Ok,
                        Ok(actual) => CheckStatus::Mismatch { actual },
                        Err(HashError::Io(e)) if e.kind() == std::io::ErrorKind::NotFound => {
                            CheckStatus::Missing
                        }
                        Err(e) => CheckStatus::Error(e.to_string()),
                    }
                }
            };
            CheckResult {
                entry: entry.clone(),
                status,
            }
        })
        .collect()
}
