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

//! Isolated read-only `mmap` helper for `akshar-bench`.

use std::fs::File;
use std::path::Path;

use akshar_core::{Bytes, CoreError, CoreResult};
use memmap2::Mmap;

struct BenchMmap(Mmap);

impl AsRef<[u8]> for BenchMmap {
    fn as_ref(&self) -> &[u8] {
        &self.0
    }
}

/// Maps a read-only benchmark dictionary/model file into [`Bytes`].
pub fn map_readonly(path: &Path) -> CoreResult<Bytes> {
    let file = File::open(path).map_err(|_| CoreError::InvalidFormat {
        format: "mmap",
        detail: String::from("failed to open benchmark asset file"),
    })?;
    // SAFETY: Benchmark asset files (`akshar_ne_v1.akd`, `*.aklm`) are immutable read-only inputs
    // that are never modified or truncated while the benchmark process runs.
    let mmap = unsafe { Mmap::map(&file) }.map_err(|_| CoreError::InvalidFormat {
        format: "mmap",
        detail: String::from("mmap failed"),
    })?;
    Ok(Bytes::from_backing(BenchMmap(mmap)))
}
