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

use std::env;
use std::path::PathBuf;

fn main() {
    println!("cargo:rerun-if-changed=exports.def");
    let target_os = env::var("CARGO_CFG_TARGET_OS").unwrap_or_default();
    if target_os != "windows" {
        return;
    }

    let manifest_dir = PathBuf::from(env::var("CARGO_MANIFEST_DIR").unwrap_or_default());
    let def_path = manifest_dir.join("exports.def");
    let target_env = env::var("CARGO_CFG_TARGET_ENV").unwrap_or_default();
    let target_arch = env::var("CARGO_CFG_TARGET_ARCH").unwrap_or_default();
    if target_env == "msvc" {
        println!("cargo:rustc-cdylib-link-arg=/DEF:{}", def_path.display());
    } else {
        // MinGW / gnullvm linker accepts a .def file directly so 32-bit x86 stdcall
        // exports (`DllGetClassObject`, `DllCanUnloadNow`) stay undecorated, and
        // `--gc-sections` strips unused Rust std subsystems (such as std::net/WS2_32).
        println!("cargo:rustc-cdylib-link-arg={}", def_path.display());
        println!("cargo:rustc-cdylib-link-arg=-Wl,--gc-sections");
        if target_arch == "x86" {
            println!("cargo:rustc-cdylib-link-arg=-Wl,--enable-stdcall-fixup");
        }
    }
}
