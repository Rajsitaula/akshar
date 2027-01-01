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

//! Single-instance, windowless per-user Akshar host process (`akshar-win-host.exe`).
//!
//! Uses `windows_subsystem = "windows"` on Windows so launching on demand from
//! `akshar-tsf.dll` never flashes a console window and never creates a taskbar button.
//! Privacy guarantee: typed text is never logged.

#![cfg_attr(all(target_os = "windows", not(test)), windows_subsystem = "windows")]
#![forbid(unsafe_code)]

use std::env;
use std::path::PathBuf;
use std::process::ExitCode;
use std::sync::Arc;
use std::time::Duration;

use akshar_desktop::{
    build_engine_or_stub, discover_assets, load_assets, AksharPaths, EngineKind, LearningStore,
    SettingsLoadStatus, SettingsStore,
};
use akshar_win_host::{HostConfig, HostService};

#[derive(Default)]
struct CliArgs {
    data_dir: Option<PathBuf>,
    config_dir: Option<PathBuf>,
    state_dir: Option<PathBuf>,
    pipe_name: Option<String>,
    allow_shutdown: bool,
    #[cfg(unix)]
    unix_socket: Option<PathBuf>,
}

fn parse_args() -> Result<Option<CliArgs>, String> {
    let mut cli = CliArgs::default();
    let mut iter = env::args().skip(1);

    while let Some(arg) = iter.next() {
        match arg.as_str() {
            "--data-dir" => {
                cli.data_dir = Some(PathBuf::from(
                    iter.next().ok_or("--data-dir requires a path")?,
                ));
            }
            "--config-dir" => {
                cli.config_dir = Some(PathBuf::from(
                    iter.next().ok_or("--config-dir requires a path")?,
                ));
            }
            "--state-dir" => {
                cli.state_dir = Some(PathBuf::from(
                    iter.next().ok_or("--state-dir requires a path")?,
                ));
            }
            "--pipe-name" => {
                cli.pipe_name = Some(iter.next().ok_or("--pipe-name requires a name")?);
            }
            "--allow-shutdown" => {
                cli.allow_shutdown = true;
            }
            #[cfg(unix)]
            "--unix-socket" => {
                cli.unix_socket = Some(PathBuf::from(
                    iter.next().ok_or("--unix-socket requires a path")?,
                ));
            }
            "-V" | "--version" => {
                println!("akshar-win-host {}", env!("CARGO_PKG_VERSION"));
                return Ok(None);
            }
            "-h" | "--help" => {
                println!(
                    "Usage: akshar-win-host [--data-dir DIR] [--config-dir DIR] [--state-dir DIR] [--pipe-name NAME] [--allow-shutdown]"
                );
                return Ok(None);
            }
            other => return Err(format!("unknown argument: {other}")),
        }
    }
    Ok(Some(cli))
}

fn resolve_paths(cli: &CliArgs) -> AksharPaths {
    match (cli.config_dir.clone(), cli.state_dir.clone()) {
        (Some(cfg), Some(state)) => {
            AksharPaths::from_roots(cfg, state, cli.data_dir.clone().into_iter().collect())
        }
        (cfg_opt, state_opt) => {
            let mut base = AksharPaths::resolve(cli.data_dir.as_deref()).unwrap_or_else(|| {
                AksharPaths::from_roots(
                    PathBuf::from("."),
                    PathBuf::from("."),
                    cli.data_dir.clone().into_iter().collect(),
                )
            });
            if let Some(cfg) = cfg_opt {
                base.config_dir = cfg;
            }
            if let Some(state) = state_opt {
                base.state_dir = state;
            }
            base
        }
    }
}

fn build_service(cli: &CliArgs) -> Result<Arc<HostService>, String> {
    let paths = resolve_paths(cli);
    let mut settings_store = SettingsStore::new(paths.settings_file());
    let settings_outcome = settings_store.load();
    if let SettingsLoadStatus::Damaged { ref warnings } = settings_outcome.status {
        eprintln!(
            "akshar-win-host: settings file has {} issue(s); using safe defaults without overwriting",
            warnings.len()
        );
    }
    let settings = settings_outcome.settings;

    let asset_paths = discover_assets(&paths.data_search_dirs);
    let assets = load_assets(&asset_paths).map_err(|e| format!("failed to load assets: {e}"))?;
    let (engine, engine_kind) =
        build_engine_or_stub(&assets).map_err(|e| format!("failed to build engine: {e}"))?;

    if engine_kind == EngineKind::StubUnsupported {
        eprintln!("akshar-win-host: warning: running with stub engine");
    }

    let engine = Arc::new(engine);
    let mut learning = LearningStore::new(
        paths.personalization_dir(),
        settings.learning_enabled,
        settings.persist_usage_history,
    );
    let _ = learning.load_if_enabled(&engine);

    Ok(HostService::new(HostConfig {
        engine,
        engine_kind,
        settings,
        learning,
        allow_remote_shutdown: cli.allow_shutdown,
        simulated_engine_delay: Duration::ZERO,
    }))
}

fn main() -> ExitCode {
    let cli = match parse_args() {
        Ok(Some(cli)) => cli,
        Ok(None) => return ExitCode::SUCCESS,
        Err(msg) => {
            eprintln!("akshar-win-host: {msg}");
            return ExitCode::FAILURE;
        }
    };

    #[cfg(windows)]
    {
        use akshar_win_host::win_pipe;
        use std::sync::atomic::AtomicBool;

        let identity = match win_pipe::query_current_user_identity() {
            Ok(id) => id,
            Err(err) => {
                eprintln!("akshar-win-host: identity query failed: {err}");
                return ExitCode::FAILURE;
            }
        };

        // Hold the per-user, per-logon-session single-instance mutex unless a custom
        // test pipe name was requested explicitly (e.g. akshar-win-check.exe Level 1).
        let _guard = if cli.pipe_name.is_none() {
            match win_pipe::acquire_single_instance(&identity) {
                Ok(Some(g)) => Some(g),
                Ok(None) => return ExitCode::SUCCESS,
                Err(err) => {
                    eprintln!("akshar-win-host: single-instance lock failed: {err}");
                    return ExitCode::FAILURE;
                }
            }
        } else {
            None
        };

        let pipe_name = match cli.pipe_name.clone() {
            Some(p) => p,
            None => match win_pipe::default_pipe_name(&identity) {
                Ok(p) => p,
                Err(err) => {
                    eprintln!("akshar-win-host: pipe name error: {err}");
                    return ExitCode::FAILURE;
                }
            },
        };

        let service = match build_service(&cli) {
            Ok(svc) => svc,
            Err(err) => {
                eprintln!("akshar-win-host: {err}");
                return ExitCode::FAILURE;
            }
        };

        let shutdown = Arc::new(AtomicBool::new(false));
        match win_pipe::serve_named_pipe(service, identity, &pipe_name, shutdown) {
            Ok(()) => ExitCode::SUCCESS,
            Err(err) => {
                eprintln!("akshar-win-host: pipe server error: {err}");
                ExitCode::FAILURE
            }
        }
    }

    #[cfg(not(windows))]
    {
        #[cfg(unix)]
        if let Some(ref sock_path) = cli.unix_socket {
            use akshar_win_host::{serve_listener, UnixListenerTransport};
            use std::sync::atomic::AtomicBool;

            let service = match build_service(&cli) {
                Ok(svc) => svc,
                Err(err) => {
                    eprintln!("akshar-win-host: {err}");
                    return ExitCode::FAILURE;
                }
            };
            let mut listener = match UnixListenerTransport::bind(sock_path) {
                Ok(l) => l,
                Err(err) => {
                    eprintln!("akshar-win-host: bind socket failed: {err}");
                    return ExitCode::FAILURE;
                }
            };
            let shutdown = Arc::new(AtomicBool::new(false));
            serve_listener(service, &mut listener, shutdown);
            let _ = std::fs::remove_file(sock_path);
            return ExitCode::SUCCESS;
        }

        let _ = cli.pipe_name;
        eprintln!(
            "akshar-win-host: Windows named pipe mode requires Windows; pass --unix-socket PATH on Unix for local testing"
        );
        ExitCode::FAILURE
    }
}
