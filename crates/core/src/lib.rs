//! Core of Hash Checker RS: compute, compare and verify hashes.
//!
//! * [`Algorithm`] – the supported algorithms
//! * [`hash_text`], [`hash_bytes`], [`hash_file`], [`hash_reader_multi`] – hashing
//! * [`hashes_equal`], [`normalize_hash`] – comparing hashes people paste
//! * [`parse_checksum_file`], [`check_entries`] – `SHA256SUMS`-style files
//! * [`hash_dir`] – hash a whole folder

mod algorithm;
mod checksum;
mod compare;
mod dir;
mod fnv;
mod hasher;
mod io;

pub use algorithm::{Algorithm, ParseAlgorithmError};
pub use checksum::{
    CheckResult, CheckStatus, ChecksumEntry, check_entries, find_entry, parse_checksum_file,
    resolve_algorithm,
};
pub use compare::{hashes_equal, is_valid_hex, normalize_hash};
pub use dir::{DirItem, format_checksum_file, hash_dir, walk_files};
pub use hasher::{Hasher, MultiHasher, to_hex};
pub use io::{
    BUF_SIZE, HashError, hash_bytes, hash_file, hash_file_multi, hash_reader, hash_reader_multi,
    hash_reader_multi_pipelined, hash_text,
};

#[cfg(test)]
mod tests;
