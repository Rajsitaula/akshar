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

//! Isolated read-only memory-mapping helper for shipped linguistic data files.
//!
//! This is the only module in `akshar-desktop` permitted to use `unsafe`.

use std::fs::File;
use std::path::Path;

use akshar_core::Bytes;
use memmap2::Mmap;

use crate::error::{DesktopError, DesktopResult};

/// Upper bound on any single shipped asset file (256 MiB, also safe on 32-bit `i686`).
pub(crate) const MAX_ASSET_FILE_BYTES: u64 = 256 * 1024 * 1024;

struct ReadOnlyMmap(Mmap);

impl AsRef<[u8]> for ReadOnlyMmap {
    fn as_ref(&self) -> &[u8] {
        &self.0
    }
}

/// Opens `path` read-only and maps it into an immutable [`Bytes`] backing.
///
/// Empty files return an empty static slice without invoking `mmap` (which fails
/// with `EINVAL` on zero-length files on POSIX systems). File sizes are checked
/// before mapping so 32-bit targets never overflow `usize` or `isize`.
#[allow(unsafe_code)]
pub(crate) fn map_readonly(path: &Path) -> DesktopResult<Bytes> {
    let file = File::open(path).map_err(|e| DesktopError::io("open asset", path, e))?;
    let meta = file
        .metadata()
        .map_err(|e| DesktopError::io("stat asset", path, e))?;
    if !meta.is_file() {
        return Err(DesktopError::io(
            "open asset",
            path,
            std::io::Error::new(std::io::ErrorKind::InvalidInput, "asset path is not a file"),
        ));
    }
    let size = meta.len();
    let arch_limit = u64::try_from(isize::MAX).unwrap_or(MAX_ASSET_FILE_BYTES);
    let limit = MAX_ASSET_FILE_BYTES.min(arch_limit);
    if size > limit {
        return Err(DesktopError::AssetTooLarge {
            path: path.to_path_buf(),
            size_bytes: size,
            limit_bytes: limit,
        });
    }
    if size == 0 {
        return Ok(Bytes::from_static(&[]));
    }

    // SAFETY: Shipped dictionary and language model files are opened read-only
    // from immutable installation/asset directories and never truncated or
    // mutated in place while mapped.
    let mmap = unsafe { Mmap::map(&file) }.map_err(|e| DesktopError::io("mmap asset", path, e))?;
    Ok(Bytes::from_backing(ReadOnlyMmap(mmap)))
}
