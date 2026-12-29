/// Clean up a hash the way people paste them: drop surrounding whitespace,
/// a `0x` prefix, inner whitespace, and `:` separators (`ab:cd:ef`), and
/// lowercase it. A `sha256:<hex>` style prefix is removed too.
pub fn normalize_hash(input: &str) -> String {
    let mut s = input.trim();
    if let Some(rest) = s.strip_prefix("0x").or_else(|| s.strip_prefix("0X")) {
        s = rest;
    }
    let joined: String = s.split_whitespace().collect();
    let cleaned = if joined.contains(':') {
        let chunks: Vec<&str> = joined.split(':').collect();
        if chunks.iter().all(|c| c.len() == 2) {
            chunks.concat() // fingerprint style: ab:cd:ef
        } else if chunks.len() > 2 && chunks[1..].iter().all(|c| c.len() == 2) {
            chunks[1..].concat() // algo:ab:cd:ef
        } else {
            chunks.last().copied().unwrap_or("").to_string() // algo:hex
        }
    } else {
        joined
    };
    cleaned.to_lowercase()
}

/// `true` if the (normalized) string is non-empty, even-length hex.
pub fn is_valid_hex(input: &str) -> bool {
    let s = normalize_hash(input);
    !s.is_empty() && s.len().is_multiple_of(2) && s.bytes().all(|b| b.is_ascii_hexdigit())
}

/// Compare two hashes after normalizing both. The comparison itself takes
/// the same time wherever the first difference is.
pub fn hashes_equal(a: &str, b: &str) -> bool {
    let a = normalize_hash(a);
    let b = normalize_hash(b);
    if a.len() != b.len() || a.is_empty() {
        return false;
    }
    a.bytes()
        .zip(b.bytes())
        .fold(0u8, |acc, (x, y)| acc | (x ^ y))
        == 0
}
