use clap::{Parser, Subcommand};
use hashcheck_core::{
    Algorithm, CheckStatus, HashError, check_entries, find_entry, format_checksum_file, hash_dir,
    hash_reader_multi, hash_text, hashes_equal, is_valid_hex, parse_checksum_file,
    resolve_algorithm,
};
use std::fs::File;
use std::io::{self, IsTerminal, Write};
use std::path::{Path, PathBuf};
use std::process::ExitCode;

/// Exit codes: 0 = everything matched, 1 = error, 2 = a hash did not match.
const EXIT_OK: u8 = 0;
const EXIT_ERROR: u8 = 1;
const EXIT_MISMATCH: u8 = 2;

#[derive(Parser)]
#[command(name = "hashcheck", version, about = "Generate and verify file hashes")]
struct Cli {
    #[command(subcommand)]
    command: Command,
}

#[derive(Subcommand)]
enum Command {
    /// Hash a file ("-" reads standard input)
    Hash {
        file: String,
        /// Algorithm(s); repeat or comma-separate. Default: sha256
        #[arg(short, long, value_delimiter = ',')]
        algo: Vec<Algorithm>,
        /// Compute every supported algorithm
        #[arg(long, conflicts_with = "algo")]
        all: bool,
    },
    /// Hash a piece of text
    Text {
        text: String,
        #[arg(short, long, value_delimiter = ',')]
        algo: Vec<Algorithm>,
        #[arg(long, conflicts_with = "algo")]
        all: bool,
    },
    /// Verify a file against a hash, or against a checksum file
    ///
    /// EXPECTED is either a hash value or the path of a checksum file
    /// (SHA256SUMS, file.sha256, ...). The algorithm is detected from the
    /// hash length unless -a is given.
    Verify {
        file: PathBuf,
        expected: String,
        #[arg(short, long)]
        algo: Option<Algorithm>,
    },
    /// Check every file listed in a checksum file (like sha256sum -c)
    Check {
        checksum_file: PathBuf,
        #[arg(short, long)]
        algo: Option<Algorithm>,
        /// Folder the listed paths are relative to (default: the checksum file's folder)
        #[arg(short = 'C', long)]
        dir: Option<PathBuf>,
    },
    /// Hash every file in a folder and print a checksum file
    Dir {
        dir: PathBuf,
        #[arg(short, long, default_value = "sha256")]
        algo: Algorithm,
        /// Write the checksum file here instead of standard output
        #[arg(short, long)]
        out: Option<PathBuf>,
    },
    /// List supported algorithms
    Algos,
}

fn main() -> ExitCode {
    match run(Cli::parse()) {
        Ok(code) => ExitCode::from(code),
        Err(msg) => {
            eprintln!("hashcheck: {msg}");
            ExitCode::from(EXIT_ERROR)
        }
    }
}

fn run(cli: Cli) -> Result<u8, String> {
    match cli.command {
        Command::Hash { file, algo, all } => cmd_hash(&file, &pick(algo, all)),
        Command::Text { text, algo, all } => {
            let algos = pick(algo, all);
            let single = algos.len() == 1;
            for a in algos {
                let h = hash_text(a, &text);
                if single {
                    println!("{h}");
                } else {
                    println!("{:<11} {h}", a.name());
                }
            }
            Ok(EXIT_OK)
        }
        Command::Verify {
            file,
            expected,
            algo,
        } => cmd_verify(&file, &expected, algo),
        Command::Check {
            checksum_file,
            algo,
            dir,
        } => cmd_check(&checksum_file, algo, dir),
        Command::Dir { dir, algo, out } => cmd_dir(&dir, algo, out),
        Command::Algos => {
            for a in Algorithm::ALL {
                let note = if a.is_weak() {
                    "  (not safe against tampering)"
                } else {
                    ""
                };
                println!("{:<11} {} hex chars{note}", a.name(), a.hex_len());
            }
            Ok(EXIT_OK)
        }
    }
}

fn pick(mut algos: Vec<Algorithm>, all: bool) -> Vec<Algorithm> {
    if all {
        return Algorithm::ALL.to_vec();
    }
    if algos.is_empty() {
        algos.push(Algorithm::Sha256);
    }
    algos.dedup();
    algos
}

/// Hash a file (or stdin for "-"), showing a percentage on a terminal for
/// big files.
fn hash_path(algos: &[Algorithm], path: &str) -> Result<Vec<(Algorithm, String)>, String> {
    let (reader, size): (Box<dyn io::Read>, Option<u64>) = if path == "-" {
        (Box::new(io::stdin().lock()), None)
    } else {
        let f = File::open(path).map_err(|e| format!("{path}: {e}"))?;
        let size = f.metadata().ok().map(|m| m.len());
        (Box::new(f), size)
    };
    let show = io::stderr().is_terminal() && size.is_some_and(|s| s > 32 * 1024 * 1024);
    let mut last_pct = u64::MAX;
    let result = hash_reader_multi(algos, reader, |done| {
        if show {
            let pct = done * 100 / size.unwrap_or(1).max(1);
            if pct != last_pct {
                last_pct = pct;
                eprint!("\r{pct:>3}%");
            }
        }
        true
    });
    if show {
        eprint!("\r    \r");
    }
    result.map_err(|e| match e {
        HashError::Io(e) => format!("{path}: {e}"),
        HashError::Cancelled => "cancelled".to_string(),
    })
}

fn cmd_hash(path: &str, algos: &[Algorithm]) -> Result<u8, String> {
    let results = hash_path(algos, path)?;
    if results.len() == 1 {
        println!("{}  {path}", results[0].1);
    } else {
        for (a, h) in results {
            println!("{:<11} {h}", a.name());
        }
    }
    Ok(EXIT_OK)
}

fn cmd_verify(file: &Path, expected: &str, forced: Option<Algorithm>) -> Result<u8, String> {
    let file_str = file.to_string_lossy();
    let file_name = file
        .file_name()
        .map(|n| n.to_string_lossy().into_owned())
        .unwrap_or_else(|| file_str.to_string());

    // A hash value, or a path to a checksum file?
    let (expected_hash, algo) = if is_valid_hex(expected) && !Path::new(expected).is_file() {
        let hash = hashcheck_core::normalize_hash(expected);
        let algo = forced
            .or_else(|| {
                Algorithm::candidates_for_hex_len(hash.len())
                    .first()
                    .copied()
            })
            .ok_or_else(|| {
                format!(
                    "a {}-character hash matches no supported algorithm",
                    hash.len()
                )
            })?;
        (hash, algo)
    } else {
        let text = std::fs::read_to_string(expected).map_err(|e| {
            format!("{expected}: {e} (not a hash and not a readable checksum file)")
        })?;
        let entries = parse_checksum_file(&text);
        let entry = find_entry(&entries, &file_name)
            .ok_or_else(|| format!("{expected} has no entry for {file_name}"))?;
        let algo = resolve_algorithm(entry, forced).ok_or_else(|| {
            format!(
                "cannot tell the algorithm from a {}-character hash",
                entry.hash.len()
            )
        })?;
        (entry.hash.clone(), algo)
    };

    let actual = hash_path(&[algo], &file_str)?.remove(0).1;
    if hashes_equal(&actual, &expected_hash) {
        println!("OK   {}  {file_name}", algo.name());
        if algo.is_weak() {
            eprintln!(
                "note: {} detects accidental corruption, not deliberate tampering",
                algo.name()
            );
        }
        Ok(EXIT_OK)
    } else {
        println!("FAIL {}  {file_name}", algo.name());
        println!("  expected {expected_hash}");
        println!("  actual   {actual}");
        Ok(EXIT_MISMATCH)
    }
}

fn cmd_check(sums: &Path, forced: Option<Algorithm>, dir: Option<PathBuf>) -> Result<u8, String> {
    let text = std::fs::read_to_string(sums).map_err(|e| format!("{}: {e}", sums.display()))?;
    let entries = parse_checksum_file(&text);
    if entries.is_empty() {
        return Err(format!("{}: no checksum lines found", sums.display()));
    }
    let base = dir.unwrap_or_else(|| {
        sums.parent()
            .filter(|p| !p.as_os_str().is_empty())
            .map(Path::to_path_buf)
            .unwrap_or_else(|| PathBuf::from("."))
    });

    let (mut ok, mut bad, mut missing, mut errors) = (0, 0, 0, 0);
    for r in check_entries(&entries, &base, forced) {
        match &r.status {
            CheckStatus::Ok => {
                ok += 1;
                println!("OK       {}", r.entry.file);
            }
            CheckStatus::Mismatch { .. } => {
                bad += 1;
                println!("FAILED   {}", r.entry.file);
            }
            CheckStatus::Missing => {
                missing += 1;
                println!("MISSING  {}", r.entry.file);
            }
            CheckStatus::Error(msg) => {
                errors += 1;
                println!("ERROR    {}: {msg}", r.entry.file);
            }
        }
    }
    println!("\n{ok} ok, {bad} failed, {missing} missing, {errors} errors");
    Ok(if errors > 0 {
        EXIT_ERROR
    } else if bad > 0 || missing > 0 {
        EXIT_MISMATCH
    } else {
        EXIT_OK
    })
}

fn cmd_dir(dir: &Path, algo: Algorithm, out: Option<PathBuf>) -> Result<u8, String> {
    let items = hash_dir(algo, dir, |_| {}).map_err(|e| format!("{}: {e}", dir.display()))?;
    let mut failed = 0;
    for item in &items {
        if let Err(msg) = &item.result {
            failed += 1;
            eprintln!("hashcheck: {}: {msg}", item.rel_path);
        }
    }
    let text = format_checksum_file(&items);
    match out {
        Some(path) => {
            std::fs::write(&path, text).map_err(|e| format!("{}: {e}", path.display()))?
        }
        None => io::stdout()
            .write_all(text.as_bytes())
            .map_err(|e| e.to_string())?,
    }
    Ok(if failed > 0 { EXIT_ERROR } else { EXIT_OK })
}
