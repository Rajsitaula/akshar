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

//! Read-only discovery and loading of shipped linguistic assets and engine creation.

use std::fs;
use std::path::{Path, PathBuf};

use akshar_core::{AksharEngine, CoreError, CoreResult, EligibilityConfig, EngineAssets};

use crate::error::DesktopResult;
use crate::mmap;

/// Standard relative candidate paths for each shipped linguistic asset.
const NEPALI_AKD_REL: &[&str] = &["dict/ne_NP/akshar_ne_v1.akd", "akshar_ne_v1.akd"];
const NEPALI_ALIASES_REL: &[&str] = &[
    "dict/ne_NP/akshar_ne_aliases_v1.tsv",
    "akshar_ne_aliases_v1.tsv",
];
const NEPALI_ROMAN_REL: &[&str] = &[
    "dict/ne_NP/akshar_ne_roman_v1.tsv",
    "akshar_ne_roman_v1.tsv",
];
const ENGLISH_TSV_REL: &[&str] = &["dict/en_US/akshar_en_v1.tsv", "akshar_en_v1.tsv"];
const MIXED_CASE_NAMES_REL: &[&str] = &["dict/names/akshar_names_v1.txt", "akshar_names_v1.txt"];
const LM_SUBDIRS: &[&str] = &["lm/ne_NP/open-sa", "lm/ne_NP", "lm", "."];

/// Discovered read-only paths for Akshar's linguistic data files.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct AssetPaths {
    pub root_dir: Option<PathBuf>,
    pub nepali_akd: Option<PathBuf>,
    pub nepali_aliases_tsv: Option<PathBuf>,
    pub nepali_roman_tsv: Option<PathBuf>,
    pub english_tsv: Option<PathBuf>,
    pub mixed_case_names: Option<PathBuf>,
    pub language_model_aklm: Vec<PathBuf>,
}

impl AssetPaths {
    /// Returns `true` if at least one shipped linguistic asset file was found.
    pub fn has_any(&self) -> bool {
        self.nepali_akd.is_some()
            || self.nepali_aliases_tsv.is_some()
            || self.nepali_roman_tsv.is_some()
            || self.english_tsv.is_some()
            || self.mixed_case_names.is_some()
            || !self.language_model_aklm.is_empty()
    }
}

/// Identifies which engine implementation was built.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum EngineKind {
    /// Real `AksharEngine::from_assets` backed by `akshar-core` subsystems.
    RealCore,
    /// `AksharEngine::stub()` fallback because `akshar-core` still returns `Unsupported`.
    StubUnsupported,
    /// Development-only word-table engine (only constructible when explicitly opted in).
    DevWordTable,
}

/// Searches `search_dirs` in order and returns the first directory containing any shipped
/// Akshar linguistic asset. Supports both the repository/Android nested tree
/// (`dict/ne_NP/...`, `lm/ne_NP/...`) and flat desktop data directories.
pub fn discover_assets(search_dirs: &[PathBuf]) -> AssetPaths {
    for dir in search_dirs {
        if !dir.is_dir() {
            continue;
        }
        let found = scan_single_dir(dir);
        if found.has_any() {
            return found;
        }
    }
    AssetPaths::default()
}

fn scan_single_dir(root: &Path) -> AssetPaths {
    let mut lm_files = Vec::new();
    for rel in LM_SUBDIRS {
        let dir = if *rel == "." {
            root.to_path_buf()
        } else {
            root.join(rel)
        };
        if let Ok(entries) = fs::read_dir(&dir) {
            for entry in entries.flatten() {
                let path = entry.path();
                if path.is_file()
                    && path.extension().and_then(|s| s.to_str()) == Some("aklm")
                    && !lm_files.contains(&path)
                {
                    lm_files.push(path);
                }
            }
        }
    }
    lm_files.sort();

    AssetPaths {
        root_dir: Some(root.to_path_buf()),
        nepali_akd: find_first_file(root, NEPALI_AKD_REL),
        nepali_aliases_tsv: find_first_file(root, NEPALI_ALIASES_REL),
        nepali_roman_tsv: find_first_file(root, NEPALI_ROMAN_REL),
        english_tsv: find_first_file(root, ENGLISH_TSV_REL),
        mixed_case_names: find_first_file(root, MIXED_CASE_NAMES_REL),
        language_model_aklm: lm_files,
    }
}

fn find_first_file(root: &Path, candidates: &[&str]) -> Option<PathBuf> {
    for rel in candidates {
        let path = root.join(rel);
        if path.is_file() {
            return Some(path);
        }
    }
    None
}

/// Memory-maps every discovered linguistic asset read-only into an [`EngineAssets`] bundle.
pub fn load_assets(paths: &AssetPaths) -> DesktopResult<EngineAssets> {
    let nepali_akd = paths
        .nepali_akd
        .as_deref()
        .map(mmap::map_readonly)
        .transpose()?;
    let nepali_aliases_tsv = paths
        .nepali_aliases_tsv
        .as_deref()
        .map(mmap::map_readonly)
        .transpose()?;
    let nepali_roman_tsv = paths
        .nepali_roman_tsv
        .as_deref()
        .map(mmap::map_readonly)
        .transpose()?;
    let english_tsv = paths
        .english_tsv
        .as_deref()
        .map(mmap::map_readonly)
        .transpose()?;
    let mixed_case_names = paths
        .mixed_case_names
        .as_deref()
        .map(mmap::map_readonly)
        .transpose()?;

    let mut language_model_aklm = Vec::with_capacity(paths.language_model_aklm.len());
    for lm_path in &paths.language_model_aklm {
        language_model_aklm.push(mmap::map_readonly(lm_path)?);
    }

    Ok(EngineAssets {
        nepali_akd,
        nepali_aliases_tsv,
        nepali_roman_tsv,
        english_tsv,
        mixed_case_names,
        language_model_aklm,
        eligibility: EligibilityConfig::default(),
    })
}

/// Single construction point for building a real [`AksharEngine`] from loaded assets.
///
/// Until `akshar-core`'s subsystems are merged and wired into `AksharEngine::from_assets`,
/// this returns `Err(CoreError::Unsupported { .. })`.
pub fn build_engine(assets: &EngineAssets) -> CoreResult<AksharEngine> {
    AksharEngine::from_assets(assets)
}

/// Attempts [`build_engine`], falling back to [`AksharEngine::stub`] only when
/// `akshar-core` explicitly reports [`CoreError::Unsupported`].
///
/// Real format or checksum errors propagate as `Err` rather than being masked.
pub fn build_engine_or_stub(assets: &EngineAssets) -> CoreResult<(AksharEngine, EngineKind)> {
    match build_engine(assets) {
        Ok(engine) => Ok((engine, EngineKind::RealCore)),
        Err(CoreError::Unsupported { .. }) => {
            Ok((AksharEngine::stub(), EngineKind::StubUnsupported))
        }
        Err(err) => Err(err),
    }
}
