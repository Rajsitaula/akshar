// Copyright (C) 2026 The Akshar Contributors
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
// http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

//! Isolated read-only memory mapping wrapper converting OS-mapped immutable assets
//! (`AKD1`, `AKLM`) into safe `akshar_core::Bytes`.

use std::fs::File;
use std::path::Path;

use akshar_core::{Bytes, CoreError, CoreResult};
use memmap2::{Mmap, MmapOptions};

struct MmapBacking(Mmap);

impl AsRef<[u8]> for MmapBacking {
    fn as_ref(&self) -> &[u8] {
        &self.0
    }
}

/// Maps an immutable asset file read-only into [`Bytes`].
pub fn map_file_readonly(path: &Path) -> CoreResult<Bytes> {
    let file = File::open(path).map_err(|_| CoreError::InvalidFormat {
        format: "mmap",
        detail: String::from("failed to open read-only asset file"),
    })?;
    map_open_file_range(&file, 0, None)
}

/// Maps a byte range `[offset, offset + len)` of an already-opened immutable file
/// (for example an uncompressed Android APK asset file descriptor).
pub fn map_open_file_range(file: &File, offset: u64, len: Option<usize>) -> CoreResult<Bytes> {
    let mut opts = MmapOptions::new();
    opts.offset(offset);
    if let Some(length) = len {
        opts.len(length);
    }
    // SAFETY: Akshar dictionary (`akshar_ne_v1.akd`) and language model (`*.aklm`) files are
    // read-only, immutable packaged assets (or uncompressed APK entries) that are never modified
    // or truncated while mapped by the keyboard process.
    let mmap = unsafe { opts.map(file) }.map_err(|_| CoreError::InvalidFormat {
        format: "mmap",
        detail: String::from("mmap failed"),
    })?;
    Ok(Bytes::from_backing(MmapBacking(mmap)))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn maps_existing_file_into_bytes() {
        let manifest = Path::new(env!("CARGO_MANIFEST_DIR")).join("Cargo.toml");
        let bytes = map_file_readonly(&manifest).expect("map Cargo.toml");
        assert!(bytes.starts_with(b"# Copyright"));
    }
}
