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

//! Single-process IBus input method engine binary (`ibus-engine-akshar`).
//!
//! Privacy guarantee: typed text is never logged.

#![forbid(unsafe_code)]

use std::env;
use std::path::PathBuf;
use std::process::ExitCode;
use std::sync::Arc;

use akshar_desktop::{
    build_engine_or_stub, discover_assets, load_assets, AksharPaths, EngineKind, LearningStore,
    SettingsLoadStatus, SettingsStore,
};
use akshar_ibus::{
    resolve_ibus_address, serve_ibus_engine, EngineHub, EngineHubConfig, ServeOptions,
    IBUS_COMPONENT_NAME,
};
use tokio::sync::watch;

struct CliArgs {
    ibus_mode: bool,
    register_component: bool,
    address: Option<String>,
    bus_name: String,
    data_dir: Option<PathBuf>,
    config_dir: Option<PathBuf>,
    state_dir: Option<PathBuf>,
    #[cfg(feature = "dev-word-table-engine")]
    dev_word_table: bool,
    #[cfg(feature = "dev-word-table-engine")]
    dev_delay_ms: u64,
}

impl Default for CliArgs {
    fn default() -> Self {
        Self {
            ibus_mode: false,
            register_component: false,
            address: None,
            bus_name: String::from(IBUS_COMPONENT_NAME),
            data_dir: None,
            config_dir: None,
            state_dir: None,
            #[cfg(feature = "dev-word-table-engine")]
            dev_word_table: false,
            #[cfg(feature = "dev-word-table-engine")]
            dev_delay_ms: 0,
        }
    }
}

fn parse_args() -> Result<Option<CliArgs>, String> {
    let mut cli = CliArgs::default();
    let mut iter = env::args().skip(1);

    while let Some(arg) = iter.next() {
        match arg.as_str() {
            "-i" | "--ibus" => cli.ibus_mode = true,
            "--register" => cli.register_component = true,
            "--address" => {
                let val = iter
                    .next()
                    .ok_or_else(|| String::from("--address requires a value"))?;
                cli.address = Some(val);
            }
            "--bus-name" => {
                let val = iter
                    .next()
                    .ok_or_else(|| String::from("--bus-name requires a value"))?;
                cli.bus_name = val;
            }
            "--data-dir" => {
                let val = iter
                    .next()
                    .ok_or_else(|| String::from("--data-dir requires a path"))?;
                cli.data_dir = Some(PathBuf::from(val));
            }
            "--config-dir" => {
                let val = iter
                    .next()
                    .ok_or_else(|| String::from("--config-dir requires a path"))?;
                cli.config_dir = Some(PathBuf::from(val));
            }
            "--state-dir" => {
                let val = iter
                    .next()
                    .ok_or_else(|| String::from("--state-dir requires a path"))?;
                cli.state_dir = Some(PathBuf::from(val));
            }
            #[cfg(feature = "dev-word-table-engine")]
            "--dev-word-table-engine" => cli.dev_word_table = true,
            #[cfg(feature = "dev-word-table-engine")]
            "--dev-delay-ms" => {
                let val = iter
                    .next()
                    .ok_or_else(|| String::from("--dev-delay-ms requires milliseconds"))?;
                cli.dev_delay_ms = val
                    .parse::<u64>()
                    .map_err(|_| String::from("--dev-delay-ms must be a non-negative integer"))?;
            }
            "-V" | "--version" => {
                println!("ibus-engine-akshar {}", env!("CARGO_PKG_VERSION"));
                return Ok(None);
            }
            "-h" | "--help" => {
                println!(
                    "Usage: ibus-engine-akshar [--ibus | --register] [--address ADDR] [--bus-name NAME] [--data-dir DIR] [--config-dir DIR] [--state-dir DIR]"
                );
                return Ok(None);
            }
            other => return Err(format!("unknown argument: {other}")),
        }
    }
    Ok(Some(cli))
}

#[tokio::main(flavor = "current_thread")]
async fn main() -> ExitCode {
    let cli = match parse_args() {
        Ok(Some(cli)) => cli,
        Ok(None) => return ExitCode::SUCCESS,
        Err(msg) => {
            eprintln!("ibus-engine-akshar: {msg}");
            return ExitCode::FAILURE;
        }
    };

    let address = match resolve_ibus_address(cli.address.as_deref()) {
        Ok(addr) => addr,
        Err(err) => {
            eprintln!("ibus-engine-akshar: {err}");
            return ExitCode::FAILURE;
        }
    };

    let resolved_paths = match (cli.config_dir.clone(), cli.state_dir.clone()) {
        (Some(cfg), Some(state)) => {
            let data_dirs = cli.data_dir.clone().into_iter().collect();
            AksharPaths::from_roots(cfg, state, data_dirs)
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
    };

    let mut settings_store = SettingsStore::new(resolved_paths.settings_file());
    let settings_outcome = settings_store.load();
    if let SettingsLoadStatus::Damaged { ref warnings } = settings_outcome.status {
        eprintln!(
            "ibus-engine-akshar: settings file has {} issue(s); using safe defaults without overwriting it",
            warnings.len()
        );
    }
    let settings = settings_outcome.settings;

    let (engine, engine_kind) = match build_engine_for_cli(&cli, &resolved_paths) {
        Ok(pair) => pair,
        Err(msg) => {
            eprintln!("ibus-engine-akshar: {msg}");
            return ExitCode::FAILURE;
        }
    };

    if engine_kind == EngineKind::DevWordTable {
        eprintln!(
            "ibus-engine-akshar: WARNING: running with development word-table engine (not for release)"
        );
    }

    let engine = Arc::new(engine);
    let mut learning = LearningStore::new(
        resolved_paths.personalization_dir(),
        settings.learning_enabled,
        settings.persist_usage_history,
    );
    if let Err(err) = learning.load_if_enabled(&engine) {
        eprintln!("ibus-engine-akshar: learning load warning: {err}");
    }

    let hub = EngineHub::new(EngineHubConfig {
        engine,
        settings,
        learning,
    });

    let exec_path = env::current_exe()
        .map(|p| format!("{} --ibus", p.display()))
        .unwrap_or_else(|_| String::from("/usr/libexec/ibus-engine-akshar --ibus"));

    let (shutdown_tx, shutdown_rx) = watch::channel(false);
    tokio::spawn(async move {
        let mut sigterm =
            tokio::signal::unix::signal(tokio::signal::unix::SignalKind::terminate()).ok();
        let ctrl_c = tokio::signal::ctrl_c();
        match sigterm {
            Some(ref mut term) => {
                tokio::select! {
                    _ = ctrl_c => {}
                    _ = term.recv() => {}
                }
            }
            None => {
                let _ = ctrl_c.await;
            }
        }
        let _ = shutdown_tx.send(true);
    });

    let options = ServeOptions {
        address,
        bus_name: cli.bus_name,
        register_component: cli.register_component && !cli.ibus_mode,
        exec_path,
    };

    match serve_ibus_engine(hub, options, shutdown_rx).await {
        Ok(()) => ExitCode::SUCCESS,
        Err(err) => {
            eprintln!("ibus-engine-akshar: D-Bus service error: {err}");
            ExitCode::FAILURE
        }
    }
}

fn build_engine_for_cli(
    cli: &CliArgs,
    paths: &AksharPaths,
) -> Result<(akshar_core::AksharEngine, EngineKind), String> {
    #[cfg(feature = "dev-word-table-engine")]
    if cli.dev_word_table {
        let engine = akshar_desktop::build_dev_word_table_engine_with_delay(
            std::time::Duration::from_millis(cli.dev_delay_ms),
        );
        return Ok((engine, EngineKind::DevWordTable));
    }

    let _ = cli;
    let asset_paths = discover_assets(&paths.data_search_dirs);
    let assets = load_assets(&asset_paths).map_err(|e| format!("failed to load assets: {e}"))?;
    build_engine_or_stub(&assets).map_err(|e| format!("failed to build engine: {e}"))
}
