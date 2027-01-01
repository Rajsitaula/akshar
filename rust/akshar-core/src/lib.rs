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

//! Pure safe Rust linguistic engine core for Akshar.
//!
//! Design invariants:
//! - `#![forbid(unsafe_code)]`: zero unsafe blocks anywhere in this crate.
//! - Zero logging, zero global mutable state, zero threads spawned internally,
//!   zero direct file or network I/O (all read-only data enters via [`Bytes`]).
//! - Frozen subsystem traits in [`traits`] enable parallel implementation of
//!   [`dictionary`], [`translit`], [`intelligence`], and [`input`].

#![forbid(unsafe_code)]

pub mod date;
pub mod dictionary;
pub mod engine;
pub mod error;
pub mod input;
pub mod intelligence;
pub mod text;
pub mod traits;
pub mod translit;
pub mod types;
pub mod wire;

/// Monotonic ABI version checked by JNI, iOS C-FFI, and WASM hosts on startup.
pub const ENGINE_ABI_VERSION: u32 = 1;

/// Wire protocol version embedded in every packed binary frame in [`wire`].
pub const WIRE_PROTOCOL_VERSION: u16 = 1;

pub use engine::{AksharEngine, EngineSubsystems};
pub use error::{CoreError, CoreResult};
pub use types::*;
