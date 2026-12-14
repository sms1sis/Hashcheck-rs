use std::fmt;
use std::str::FromStr;

/// A supported hash / checksum algorithm.
///
/// The first seven are the ones the original Android Hash Checker offers;
/// the rest are extras.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub enum Algorithm {
    Md5,
    Sha1,
    Sha224,
    Sha256,
    Sha384,
    Sha512,
    Crc32,
    Sha3_256,
    Sha3_512,
    Blake3,
}

impl Algorithm {
    /// Every supported algorithm, in display order.
    pub const ALL: [Algorithm; 10] = [
        Algorithm::Md5,
        Algorithm::Sha1,
        Algorithm::Sha224,
        Algorithm::Sha256,
        Algorithm::Sha384,
        Algorithm::Sha512,
        Algorithm::Crc32,
        Algorithm::Sha3_256,
        Algorithm::Sha3_512,
        Algorithm::Blake3,
    ];

    /// Human readable name, e.g. `SHA-256`.
    pub fn name(self) -> &'static str {
        match self {
            Algorithm::Md5 => "MD5",
            Algorithm::Sha1 => "SHA-1",
            Algorithm::Sha224 => "SHA-224",
            Algorithm::Sha256 => "SHA-256",
            Algorithm::Sha384 => "SHA-384",
            Algorithm::Sha512 => "SHA-512",
            Algorithm::Crc32 => "CRC-32",
            Algorithm::Sha3_256 => "SHA3-256",
            Algorithm::Sha3_512 => "SHA3-512",
            Algorithm::Blake3 => "BLAKE3",
        }
    }

    /// Length of the raw digest in bytes.
    pub fn digest_len(self) -> usize {
        match self {
            Algorithm::Crc32 => 4,
            Algorithm::Md5 => 16,
            Algorithm::Sha1 => 20,
            Algorithm::Sha224 => 28,
            Algorithm::Sha256 | Algorithm::Sha3_256 | Algorithm::Blake3 => 32,
            Algorithm::Sha384 => 48,
            Algorithm::Sha512 | Algorithm::Sha3_512 => 64,
        }
    }

    /// Length of the hex-encoded digest.
    pub fn hex_len(self) -> usize {
        self.digest_len() * 2
    }

    /// `true` for algorithms that must not be relied on to detect tampering
    /// (CRC-32 is not a cryptographic hash; MD5 and SHA-1 have known
    /// collision attacks). They are still fine for spotting a corrupt download.
    pub fn is_weak(self) -> bool {
        matches!(self, Algorithm::Crc32 | Algorithm::Md5 | Algorithm::Sha1)
    }

    /// Algorithms whose hex digest has the given length, most likely first.
    ///
    /// 64 hex characters is ambiguous (SHA-256, SHA3-256 and BLAKE3 all
    /// produce it); SHA-256 is listed first because it is by far the most
    /// common.
    pub fn candidates_for_hex_len(len: usize) -> Vec<Algorithm> {
        match len {
            8 => vec![Algorithm::Crc32],
            32 => vec![Algorithm::Md5],
            40 => vec![Algorithm::Sha1],
            56 => vec![Algorithm::Sha224],
            64 => vec![Algorithm::Sha256, Algorithm::Sha3_256, Algorithm::Blake3],
            96 => vec![Algorithm::Sha384],
            128 => vec![Algorithm::Sha512, Algorithm::Sha3_512],
            _ => Vec::new(),
        }
    }
}

impl fmt::Display for Algorithm {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(self.name())
    }
}

/// Returned when a string is not the name of a supported algorithm.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ParseAlgorithmError(pub String);

impl fmt::Display for ParseAlgorithmError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "unknown algorithm: {}", self.0)
    }
}

impl std::error::Error for ParseAlgorithmError {}

impl FromStr for Algorithm {
    type Err = ParseAlgorithmError;

    /// Case-insensitive; ignores `-`, `_` and spaces, so `sha256`, `SHA-256`
    /// and `sha_256` all work.
    fn from_str(s: &str) -> Result<Self, Self::Err> {
        let key: String = s
            .chars()
            .filter(|c| !matches!(c, '-' | '_' | ' '))
            .flat_map(char::to_lowercase)
            .collect();
        Ok(match key.as_str() {
            "md5" => Algorithm::Md5,
            "sha1" => Algorithm::Sha1,
            "sha224" => Algorithm::Sha224,
            "sha256" => Algorithm::Sha256,
            "sha384" => Algorithm::Sha384,
            "sha512" => Algorithm::Sha512,
            "crc32" => Algorithm::Crc32,
            "sha3256" => Algorithm::Sha3_256,
            "sha3512" => Algorithm::Sha3_512,
            "blake3" => Algorithm::Blake3,
            _ => return Err(ParseAlgorithmError(s.to_string())),
        })
    }
}
