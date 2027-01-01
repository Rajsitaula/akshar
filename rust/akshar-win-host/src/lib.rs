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

//! Per-user Windows desktop host holding `AksharEngine`, isolated per-context
//! `akshar-session` instances, desktop settings, and cross-process-locked learning.
//!
//! All core session, protocol, and transport logic compiles and runs on Linux
//! without Windows APIs; only `win_pipe` uses `unsafe` for Win32 Named Pipe and
//! security-descriptor FFI.

#![deny(unsafe_code)]

pub mod convert;
pub mod predict;
pub mod service;
pub mod transport;
#[cfg(windows)]
pub mod win_pipe;

pub use service::{HostConfig, HostService};
pub use transport::{
    serve_connection, serve_listener, FrameStream, InMemoryClient, InMemoryListener,
    TransportListener,
};
#[cfg(unix)]
pub use transport::{UnixClient, UnixListenerTransport};
