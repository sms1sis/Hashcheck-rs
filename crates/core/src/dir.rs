use crate::{Algorithm, hash_file};
use std::fs;
use std::io;
use std::path::{Path, PathBuf};

/// Hash of one file found while walking a directory.
#[derive(Debug)]
pub struct DirItem {
    /// Path relative to the walked root, always with `/` separators.
    pub rel_path: String,
    /// Hex digest, or the error message if the file could not be read.
    pub result: Result<String, String>,
}

/// All regular files under `root`, sorted by path. Symbolic links are not
/// followed, so a link loop cannot hang the walk.
pub fn walk_files(root: &Path) -> io::Result<Vec<PathBuf>> {
    let mut files = Vec::new();
    let mut stack = vec![root.to_path_buf()];
    while let Some(dir) = stack.pop() {
        for entry in fs::read_dir(&dir)? {
            let entry = entry?;
            let file_type = entry.file_type()?;
            if file_type.is_dir() {
                stack.push(entry.path());
            } else if file_type.is_file() {
                files.push(entry.path());
            }
        }
    }
    files.sort();
    Ok(files)
}

/// Hash every file under `root`. `on_file` is called with each relative path
/// just before it is hashed. Unreadable files are reported in their item and
/// do not stop the walk.
pub fn hash_dir(
    algorithm: Algorithm,
    root: &Path,
    mut on_file: impl FnMut(&str),
) -> io::Result<Vec<DirItem>> {
    let mut items = Vec::new();
    for path in walk_files(root)? {
        let rel = path
            .strip_prefix(root)
            .unwrap_or(&path)
            .components()
            .map(|c| c.as_os_str().to_string_lossy())
            .collect::<Vec<_>>()
            .join("/");
        on_file(&rel);
        let result = hash_file(algorithm, &path).map_err(|e| e.to_string());
        items.push(DirItem {
            rel_path: rel,
            result,
        });
    }
    Ok(items)
}

/// Render items as a GNU-style checksum file (`<hex>  <path>`), skipping
/// unreadable files. `sha256sum -c` can verify the output.
pub fn format_checksum_file(items: &[DirItem]) -> String {
    let mut out = String::new();
    for item in items {
        if let Ok(hash) = &item.result {
            out.push_str(hash);
            out.push_str("  ");
            out.push_str(&item.rel_path);
            out.push('\n');
        }
    }
    out
}
