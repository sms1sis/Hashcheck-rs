use crate::Algorithm;
use crate::fnv::{
    FNV128_OFFSET, FNV256_OFFSET, FNV512_OFFSET, FNV1024_OFFSET, Fnv32, Fnv64, Fnv128, Fnv256,
    Fnv512, Fnv1024,
};
use digest::Digest;
use rayon::prelude::*;

/// Below this many bytes, handing work to other threads costs more than it saves.
const BLAKE3_PARALLEL_MIN: usize = 128 * 1024;
const MULTI_PARALLEL_MIN: usize = 64 * 1024;

enum State {
    Md5(md5::Md5),
    Sha1(sha1::Sha1),
    Sha224(sha2::Sha224),
    Sha256(sha2::Sha256),
    Sha384(sha2::Sha384),
    Sha512(sha2::Sha512),
    Crc32(crc32fast::Hasher),
    Sha3_224(sha3::Sha3_224),
    Sha3_256(sha3::Sha3_256),
    Sha3_384(sha3::Sha3_384),
    Sha3_512(sha3::Sha3_512),
    Blake2b(Box<blake2::Blake2b512>),
    Blake3(Box<blake3::Hasher>),
    Fnv32(Fnv32),
    Fnv64(Fnv64),
    Fnv128(Fnv128),
    Fnv256(Fnv256),
    Fnv512(Fnv512),
    Fnv1024(Box<Fnv1024>),
}

/// Incremental hasher for a single algorithm.
pub struct Hasher {
    algorithm: Algorithm,
    state: State,
}

impl Hasher {
    pub fn new(algorithm: Algorithm) -> Self {
        let state = match algorithm {
            Algorithm::Md5 => State::Md5(md5::Md5::new()),
            Algorithm::Sha1 => State::Sha1(sha1::Sha1::new()),
            Algorithm::Sha224 => State::Sha224(sha2::Sha224::new()),
            Algorithm::Sha256 => State::Sha256(sha2::Sha256::new()),
            Algorithm::Sha384 => State::Sha384(sha2::Sha384::new()),
            Algorithm::Sha512 => State::Sha512(sha2::Sha512::new()),
            Algorithm::Crc32 => State::Crc32(crc32fast::Hasher::new()),
            Algorithm::Sha3_224 => State::Sha3_224(sha3::Sha3_224::new()),
            Algorithm::Sha3_256 => State::Sha3_256(sha3::Sha3_256::new()),
            Algorithm::Sha3_384 => State::Sha3_384(sha3::Sha3_384::new()),
            Algorithm::Sha3_512 => State::Sha3_512(sha3::Sha3_512::new()),
            Algorithm::Blake2b => State::Blake2b(Box::new(blake2::Blake2b512::new())),
            Algorithm::Blake3 => State::Blake3(Box::new(blake3::Hasher::new())),
            Algorithm::Fnv1a32 => State::Fnv32(Fnv32::new()),
            Algorithm::Fnv1a64 => State::Fnv64(Fnv64::new()),
            Algorithm::Fnv1a128 => State::Fnv128(Fnv128::new(FNV128_OFFSET)),
            Algorithm::Fnv1a256 => State::Fnv256(Fnv256::new(FNV256_OFFSET)),
            Algorithm::Fnv1a512 => State::Fnv512(Fnv512::new(FNV512_OFFSET)),
            Algorithm::Fnv1a1024 => State::Fnv1024(Box::new(Fnv1024::new(FNV1024_OFFSET))),
        };
        Hasher { algorithm, state }
    }

    pub fn algorithm(&self) -> Algorithm {
        self.algorithm
    }

    pub fn update(&mut self, data: &[u8]) {
        match &mut self.state {
            State::Md5(h) => h.update(data),
            State::Sha1(h) => h.update(data),
            State::Sha224(h) => h.update(data),
            State::Sha256(h) => h.update(data),
            State::Sha384(h) => h.update(data),
            State::Sha512(h) => h.update(data),
            State::Crc32(h) => h.update(data),
            State::Sha3_224(h) => h.update(data),
            State::Sha3_256(h) => h.update(data),
            State::Sha3_384(h) => h.update(data),
            State::Sha3_512(h) => h.update(data),
            State::Blake2b(h) => h.update(data),
            State::Fnv32(h) => h.update(data),
            State::Fnv64(h) => h.update(data),
            State::Fnv128(h) => h.update(data),
            State::Fnv256(h) => h.update(data),
            State::Fnv512(h) => h.update(data),
            State::Fnv1024(h) => h.update(data),
            State::Blake3(h) => {
                // Same digest either way; BLAKE3 is a tree hash, so it can
                // split one large buffer across cores.
                if data.len() >= BLAKE3_PARALLEL_MIN {
                    h.update_rayon(data);
                } else {
                    h.update(data);
                }
            }
        }
    }

    /// Finish and return the raw digest bytes. CRC-32 is returned big-endian,
    /// which is how it is conventionally written (`cbf43926`).
    pub fn finalize(self) -> Vec<u8> {
        match self.state {
            State::Md5(h) => h.finalize().to_vec(),
            State::Sha1(h) => h.finalize().to_vec(),
            State::Sha224(h) => h.finalize().to_vec(),
            State::Sha256(h) => h.finalize().to_vec(),
            State::Sha384(h) => h.finalize().to_vec(),
            State::Sha512(h) => h.finalize().to_vec(),
            State::Crc32(h) => h.finalize().to_be_bytes().to_vec(),
            State::Sha3_224(h) => h.finalize().to_vec(),
            State::Sha3_256(h) => h.finalize().to_vec(),
            State::Sha3_384(h) => h.finalize().to_vec(),
            State::Sha3_512(h) => h.finalize().to_vec(),
            State::Blake2b(h) => h.finalize().to_vec(),
            State::Blake3(h) => h.finalize().as_bytes().to_vec(),
            State::Fnv32(h) => h.finalize(),
            State::Fnv64(h) => h.finalize(),
            State::Fnv128(h) => h.finalize(),
            State::Fnv256(h) => h.finalize(),
            State::Fnv512(h) => h.finalize(),
            State::Fnv1024(h) => h.finalize(),
        }
    }

    /// Finish and return the lowercase hex digest.
    pub fn finalize_hex(self) -> String {
        to_hex(&self.finalize())
    }
}

/// Runs several algorithms over the same data in one pass.
pub struct MultiHasher {
    hashers: Vec<Hasher>,
}

impl MultiHasher {
    pub fn new(algorithms: &[Algorithm]) -> Self {
        MultiHasher {
            hashers: algorithms.iter().map(|&a| Hasher::new(a)).collect(),
        }
    }

    /// With several algorithms and a large buffer, they run in parallel over
    /// the same data.
    pub fn update(&mut self, data: &[u8]) {
        if self.hashers.len() > 1 && data.len() >= MULTI_PARALLEL_MIN {
            self.hashers.par_iter_mut().for_each(|h| h.update(data));
        } else {
            for h in &mut self.hashers {
                h.update(data);
            }
        }
    }

    /// Hex digests in the same order the algorithms were given.
    pub fn finalize_hex(self) -> Vec<(Algorithm, String)> {
        self.hashers
            .into_iter()
            .map(|h| (h.algorithm(), h.finalize_hex()))
            .collect()
    }
}

/// Lowercase hex encoding.
pub fn to_hex(bytes: &[u8]) -> String {
    const DIGITS: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(bytes.len() * 2);
    for &b in bytes {
        out.push(DIGITS[(b >> 4) as usize] as char);
        out.push(DIGITS[(b & 0x0f) as usize] as char);
    }
    out
}
