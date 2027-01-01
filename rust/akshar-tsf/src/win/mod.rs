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

//! Windows COM / Text Services Framework implementation for `akshar_tsf.dll`.
//!
//! Panic safety across the COM border:
//! Because the workspace release profile enables `panic = "abort"`, every runtime
//! path inside this module uses an abort-free coding style (checked indexing,
//! explicit null checks, `unwrap_or_else(PoisonError::into_inner)`, and no
//! `unwrap`/`expect`/`panic!`). As defense-in-depth for unwind builds (such as
//! debug or test builds), every `extern "system"` COM entrypoint also wraps its
//! body in [`com_boundary`], converting any caught panic into `E_FAIL`.

#![allow(unsafe_code)]

use std::panic::{catch_unwind, AssertUnwindSafe};

use windows_sys::core::HRESULT;
use windows_sys::Win32::Foundation::E_FAIL;

pub mod candidate_ui;
pub mod com;
pub mod display_attr;
pub mod exports;
pub mod langbar;
pub mod pipe_client;
pub mod tip;

/// Guards every COM `extern "system"` entrypoint returning `HRESULT`.
#[inline]
pub fn com_boundary<F>(f: F) -> HRESULT
where
    F: FnOnce() -> HRESULT,
{
    match catch_unwind(AssertUnwindSafe(f)) {
        Ok(hr) => hr,
        Err(_) => E_FAIL,
    }
}

/// Guards COM entrypoints returning `u32` (such as `AddRef` / `Release`).
#[inline]
pub fn com_u32_boundary<F>(fallback: u32, f: F) -> u32
where
    F: FnOnce() -> u32,
{
    match catch_unwind(AssertUnwindSafe(f)) {
        Ok(v) => v,
        Err(_) => fallback,
    }
}
