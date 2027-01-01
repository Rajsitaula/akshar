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

//! Discovers the private IBus D-Bus address without linking `libibus`.
//!
//! Follows `ibus_get_address()` precedence:
//! 1. Explicit `--address` argument
//! 2. `IBUS_ADDRESS` environment variable
//! 3. `IBUS_ADDRESS_FILE` environment variable
//! 4. `$XDG_CONFIG_HOME/ibus/bus/<machine-id>-<display>` socket file
//!
//! Never falls back silently to `DBUS_SESSION_BUS_ADDRESS`.

use std::env;
use std::fs;
use std::path::{Path, PathBuf};

/// Resolves the IBus D-Bus address from explicit override, environment, or socket file.
pub fn resolve_ibus_address(explicit: Option<&str>) -> Result<String, String> {
    if let Some(addr) = explicit.filter(|s| !s.trim().is_empty()) {
        return Ok(addr.trim().to_owned());
    }

    if let Ok(addr) = env::var("IBUS_ADDRESS") {
        let trimmed = addr.trim();
        if !trimmed.is_empty() {
            return Ok(trimmed.to_owned());
        }
    }

    if let Ok(file) = env::var("IBUS_ADDRESS_FILE") {
        if !file.trim().is_empty() {
            return parse_address_file(Path::new(file.trim()));
        }
    }

    let bus_dir = ibus_bus_dir().ok_or_else(|| {
        String::from("could not locate XDG_CONFIG_HOME or HOME to find IBus bus address file")
    })?;
    let machine_id = read_machine_id().ok_or_else(|| {
        String::from(
            "could not read D-Bus machine-id from /etc/machine-id or /var/lib/dbus/machine-id",
        )
    })?;

    for candidate in candidate_address_files(&bus_dir, &machine_id) {
        if candidate.is_file() {
            if let Ok(addr) = parse_address_file(&candidate) {
                return Ok(addr);
            }
        }
    }

    Err(format!(
        "no active IBus bus address found in {}",
        bus_dir.display()
    ))
}

fn ibus_bus_dir() -> Option<PathBuf> {
    if let Some(xdg) = env::var_os("XDG_CONFIG_HOME").filter(|v| !v.is_empty()) {
        return Some(PathBuf::from(xdg).join("ibus").join("bus"));
    }
    env::var_os("HOME")
        .filter(|v| !v.is_empty())
        .map(|h| PathBuf::from(h).join(".config").join("ibus").join("bus"))
}

fn read_machine_id() -> Option<String> {
    for path in ["/var/lib/dbus/machine-id", "/etc/machine-id"] {
        if let Ok(content) = fs::read_to_string(path) {
            let trimmed = content.trim();
            if !trimmed.is_empty() {
                return Some(trimmed.to_owned());
            }
        }
    }
    None
}

fn candidate_address_files(bus_dir: &Path, machine_id: &str) -> Vec<PathBuf> {
    let mut out = Vec::new();
    if let Ok(wayland) = env::var("WAYLAND_DISPLAY") {
        let w = wayland.trim();
        if !w.is_empty() {
            out.push(bus_dir.join(format!("{machine_id}-unix-{w}")));
        }
    }
    if let Ok(display) = env::var("DISPLAY") {
        if let Some((host, num)) = parse_x11_display(&display) {
            out.push(bus_dir.join(format!("{machine_id}-{host}-{num}")));
        }
    }
    // Fallback when DISPLAY/WAYLAND_DISPLAY are unset (e.g., headless private bus):
    // match `<machine-id>-unix-0` or any `<machine-id>-*` socket file in bus_dir.
    out.push(bus_dir.join(format!("{machine_id}-unix-0")));
    if let Ok(entries) = fs::read_dir(bus_dir) {
        let prefix = format!("{machine_id}-");
        let mut extras: Vec<PathBuf> = entries
            .flatten()
            .map(|e| e.path())
            .filter(|p| {
                p.file_name()
                    .and_then(|n| n.to_str())
                    .is_some_and(|n| n.starts_with(&prefix))
                    && !out.contains(p)
            })
            .collect();
        extras.sort();
        out.extend(extras);
    }
    out
}

fn parse_x11_display(display: &str) -> Option<(String, String)> {
    let (raw_host, rest) = display.split_once(':')?;
    let host = if raw_host.is_empty() {
        String::from("unix")
    } else {
        raw_host.to_owned()
    };
    let display_num = rest.split('.').next()?.trim();
    if display_num.is_empty() {
        return None;
    }
    Some((host, display_num.to_owned()))
}

/// Parses an IBus bus address file containing `IBUS_ADDRESS=...`.
pub fn parse_address_file(path: &Path) -> Result<String, String> {
    let content = fs::read_to_string(path)
        .map_err(|e| format!("failed to read IBus address file {}: {e}", path.display()))?;
    for line in content.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() || trimmed.starts_with('#') {
            continue;
        }
        if let Some(rest) = trimmed.strip_prefix("IBUS_ADDRESS=") {
            let addr = rest.trim().trim_matches('\'').trim_matches('"');
            if !addr.is_empty() {
                return Ok(addr.to_owned());
            }
        }
    }
    Err(format!("IBUS_ADDRESS not found in {}", path.display()))
}
