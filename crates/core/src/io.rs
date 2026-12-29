use crate::{Algorithm, MultiHasher};
use std::fmt;
use std::fs::File;
use std::io::{self, Read};
use std::path::Path;

use std::sync::mpsc;
use std::thread;

/// Read buffer size. Large enough to be worth splitting across cores, small
/// enough for a few concurrent files on low-memory phones.
pub const BUF_SIZE: usize = 1024 * 1024;

#[derive(Debug)]
pub enum HashError {
    Io(io::Error),
    /// The progress callback asked to stop.
    Cancelled,
}

impl fmt::Display for HashError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            HashError::Io(e) => write!(f, "{e}"),
            HashError::Cancelled => f.write_str("cancelled"),
        }
    }
}

impl std::error::Error for HashError {}

impl From<io::Error> for HashError {
    fn from(e: io::Error) -> Self {
        HashError::Io(e)
    }
}

/// Hash everything from `reader` with every algorithm in `algorithms`, in a
/// single pass.
///
/// `on_progress` is called after each read with the total bytes read so far.
/// Return `false` from it to cancel (the result is then `Err(Cancelled)`).
pub fn hash_reader_multi<R: Read>(
    algorithms: &[Algorithm],
    mut reader: R,
    mut on_progress: impl FnMut(u64) -> bool,
) -> Result<Vec<(Algorithm, String)>, HashError> {
    let mut hasher = MultiHasher::new(algorithms);
    let mut buf = vec![0u8; BUF_SIZE];
    let mut total: u64 = 0;
    loop {
        let n = match reader.read(&mut buf) {
            Ok(0) => break,
            Ok(n) => n,
            Err(e) if e.kind() == io::ErrorKind::Interrupted => continue,
            Err(e) => return Err(e.into()),
        };
        hasher.update(&buf[..n]);
        total += n as u64;
        if !on_progress(total) {
            return Err(HashError::Cancelled);
        }
    }
    Ok(hasher.finalize_hex())
}

/// Read a chunk, retrying on `Interrupted`.
fn read_chunk<R: Read>(reader: &mut R, buf: &mut [u8]) -> io::Result<usize> {
    loop {
        match reader.read(buf) {
            Ok(n) => return Ok(n),
            Err(e) if e.kind() == io::ErrorKind::Interrupted => continue,
            Err(e) => return Err(e),
        }
    }
}

/// Like [`hash_reader_multi`], but overlaps disk I/O with hashing using a
/// double-buffered reader thread for inputs larger than [`BUF_SIZE`].
///
/// Small inputs stay on the calling thread with zero thread-spawn overhead.
pub fn hash_reader_multi_pipelined<R: Read + Send>(
    algorithms: &[Algorithm],
    mut reader: R,
    mut on_progress: impl FnMut(u64) -> bool,
) -> Result<Vec<(Algorithm, String)>, HashError> {
    let mut hasher = MultiHasher::new(algorithms);
    let mut buf = vec![0u8; BUF_SIZE];
    let mut total: u64 = 0;

    // First chunk on the calling thread so tiny files never spawn a thread.
    let first = read_chunk(&mut reader, &mut buf)?;
    if first == 0 {
        return Ok(hasher.finalize_hex());
    }
    hasher.update(&buf[..first]);
    total += first as u64;
    if !on_progress(total) {
        return Err(HashError::Cancelled);
    }

    // If the first read was short, check once more for EOF before spawning.
    if first < BUF_SIZE {
        let second = read_chunk(&mut reader, &mut buf)?;
        if second == 0 {
            return Ok(hasher.finalize_hex());
        }
        hasher.update(&buf[..second]);
        total += second as u64;
        if !on_progress(total) {
            return Err(HashError::Cancelled);
        }
    }

    // Pipeline reading the next buffer while hashing the current one.
    let (data_tx, data_rx) = mpsc::sync_channel::<io::Result<(Vec<u8>, usize)>>(1);
    let (free_tx, free_rx) = mpsc::sync_channel::<Vec<u8>>(2);
    let spare = vec![0u8; BUF_SIZE];
    let _ = free_tx.send(buf);
    let _ = free_tx.send(spare);

    let hash_result: Result<(), HashError> = thread::scope(|s| {
        s.spawn(move || {
            while let Ok(mut b) = free_rx.recv() {
                match read_chunk(&mut reader, &mut b) {
                    Ok(0) => break,
                    Ok(n) => {
                        if data_tx.send(Ok((b, n))).is_err() {
                            break;
                        }
                    }
                    Err(e) => {
                        let _ = data_tx.send(Err(e));
                        break;
                    }
                }
            }
        });

        let mut status = Ok(());
        for msg in data_rx.iter() {
            let (b, n) = match msg {
                Ok(pair) => pair,
                Err(e) => {
                    status = Err(e.into());
                    break;
                }
            };
            hasher.update(&b[..n]);
            total += n as u64;
            let _ = free_tx.send(b);
            if !on_progress(total) {
                status = Err(HashError::Cancelled);
                break;
            }
        }
        // Drop channels before the scope joins the reader thread so it cannot block.
        drop(data_rx);
        drop(free_tx);
        status
    });

    hash_result?;
    Ok(hasher.finalize_hex())
}

/// Hash a reader with one algorithm.
pub fn hash_reader<R: Read>(algorithm: Algorithm, reader: R) -> Result<String, HashError> {
    let mut out = hash_reader_multi(&[algorithm], reader, |_| true)?;
    Ok(out.remove(0).1)
}

/// Hash a file with one algorithm.
pub fn hash_file(algorithm: Algorithm, path: impl AsRef<Path>) -> Result<String, HashError> {
    hash_reader(algorithm, File::open(path)?)
}

/// Hash a file with several algorithms in one read, overlapping I/O and hashing.
pub fn hash_file_multi(
    algorithms: &[Algorithm],
    path: impl AsRef<Path>,
    on_progress: impl FnMut(u64) -> bool,
) -> Result<Vec<(Algorithm, String)>, HashError> {
    hash_reader_multi_pipelined(algorithms, File::open(path)?, on_progress)
}

/// Hash a byte slice.
pub fn hash_bytes(algorithm: Algorithm, data: &[u8]) -> String {
    let mut h = crate::Hasher::new(algorithm);
    h.update(data);
    h.finalize_hex()
}

/// Hash text (its UTF-8 bytes).
pub fn hash_text(algorithm: Algorithm, text: &str) -> String {
    hash_bytes(algorithm, text.as_bytes())
}
