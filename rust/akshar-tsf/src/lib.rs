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

//! Thin Windows Text Services Framework (TSF) COM DLL for Akshar.
//!
//! Architecture:
//! - Contains zero linguistic engine, zero dictionary data, zero file I/O, and
//!   zero network code.
//! - Platform-independent modules (`keymap`, `field`, `edit`, `pipe_state`,
//!   `candidate_layout`) are `#![forbid(unsafe_code)]` (via crate `#![deny(unsafe_code)]`)
//!   and unit-tested directly on Linux.
//! - Windows COM and Win32 modules (`win`) use an abort-free design on all COM paths
//!   plus a `catch_unwind` COM border guard so panics never cross COM boundaries.

#![deny(unsafe_code)]

pub mod candidate_layout;
pub mod edit;
pub mod field;
pub mod keymap;
pub mod pipe_state;

#[cfg(target_os = "windows")]
pub mod win;

#[cfg(test)]
mod logic_tests;
