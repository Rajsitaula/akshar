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

//! Standalone Rust benchmark and parity runner skeleton for `akshar-core`.
//!
//! Reads the shared workload contract designed by Part 7 (`benchmarks/rust-core/`),
//! exercises [`AksharEngine`] (optionally through packed [`akshar_core::wire`] framing),
//! and emits JSONL latency + parity output.

mod mmap;

use std::env;
use std::path::PathBuf;
use std::process::ExitCode;

use akshar_core::{
    AksharEngine, CoreError, CoreResult, EngineAssets, ENGINE_ABI_VERSION, WIRE_PROTOCOL_VERSION,
};

#[derive(Debug, Default)]
struct BenchArgs {
    akd: Option<PathBuf>,
    aklm: Option<PathBuf>,
    workload: Option<PathBuf>,
    results_out: Option<PathBuf>,
    parity_out: Option<PathBuf>,
    use_wire: bool,
    show_info: bool,
}

fn parse_args<I>(args: I) -> CoreResult<BenchArgs>
where
    I: IntoIterator<Item = String>,
{
    let mut parsed = BenchArgs::default();
    let mut iter = args.into_iter();
    while let Some(arg) = iter.next() {
        match arg.as_str() {
            "--info" => parsed.show_info = true,
            "--wire" => parsed.use_wire = true,
            "--akd" => {
                parsed.akd = Some(PathBuf::from(
                    iter.next()
                        .ok_or(CoreError::InvalidArgument("missing --akd value"))?,
                ));
            }
            "--aklm" => {
                parsed.aklm = Some(PathBuf::from(
                    iter.next()
                        .ok_or(CoreError::InvalidArgument("missing --aklm value"))?,
                ));
            }
            "--workload" => {
                parsed.workload = Some(PathBuf::from(
                    iter.next()
                        .ok_or(CoreError::InvalidArgument("missing --workload value"))?,
                ));
            }
            "--results-out" => {
                parsed.results_out = Some(PathBuf::from(
                    iter.next()
                        .ok_or(CoreError::InvalidArgument("missing --results-out value"))?,
                ));
            }
            "--parity-out" => {
                parsed.parity_out = Some(PathBuf::from(
                    iter.next()
                        .ok_or(CoreError::InvalidArgument("missing --parity-out value"))?,
                ));
            }
            _ => return Err(CoreError::InvalidArgument("unknown CLI flag")),
        }
    }
    Ok(parsed)
}

fn run(args: BenchArgs) -> CoreResult<()> {
    if args.show_info {
        println!(
            "akshar-bench abi={ENGINE_ABI_VERSION} wire={WIRE_PROTOCOL_VERSION} status=skeleton"
        );
        return Ok(());
    }

    let mut assets = EngineAssets::default();
    if let Some(akd_path) = &args.akd {
        assets.nepali_akd = Some(mmap::map_readonly(akd_path)?);
    }
    if let Some(aklm_path) = &args.aklm {
        assets
            .language_model_aklm
            .push(mmap::map_readonly(aklm_path)?);
    }
    let _engine = AksharEngine::from_assets(&assets)?;
    let _ = (
        &args.workload,
        &args.results_out,
        &args.parity_out,
        args.use_wire,
    );
    Err(CoreError::unsupported("bench", "execute_workload"))
}

fn main() -> ExitCode {
    let args = match parse_args(env::args().skip(1)) {
        Ok(a) => a,
        Err(err) => {
            eprintln!("error: {err}");
            return ExitCode::from(2);
        }
    };
    match run(args) {
        Ok(()) => ExitCode::SUCCESS,
        Err(err) => {
            eprintln!("error: {err}");
            ExitCode::from(1)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_info_flag_and_runs_cleanly() {
        let args = parse_args(["--info".to_owned()]).expect("parse --info");
        assert!(args.show_info);
        assert!(run(args).is_ok());
    }

    #[test]
    fn workload_run_builds_engine_and_reports_unimplemented_runner() {
        let args = parse_args(["--wire".to_owned()]).expect("parse --wire");
        assert!(matches!(
            run(args),
            Err(CoreError::Unsupported {
                component: "bench",
                operation: "execute_workload"
            })
        ));
    }
}
