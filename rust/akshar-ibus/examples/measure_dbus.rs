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

//! Measures core startup, first-word latency, warm key-to-list latency (p50, p95, p99),
//! and process memory (`VmRSS`, `VmHWM`, `RssAnon`, `RssFile`) in `akshar-core` directly
//! and over private D-Bus (Level 2) + real `ibus-daemon` (Level 3).
//!
//! Usage:
//!   measure_dbus [--bin PATH] [--data-dir PATH | --dev]

#![forbid(unsafe_code)]

use std::env;
use std::fs;
use std::io::{BufRead, BufReader};
use std::os::unix::fs::PermissionsExt;
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::time::{Duration, Instant};

use akshar_core::{FieldPolicy, InputMode, PrivacyMode, SuggestionRequest};
use akshar_desktop::{build_engine, discover_assets, load_assets};
use akshar_ibus::protocol::{
    IBUS_CAP_FOCUS, IBUS_CAP_PREEDIT_TEXT, IBUS_CAP_SURROUNDING_TEXT, IBUS_FACTORY_PATH,
    IBUS_PATH_IBUS, IBUS_RELEASE_MASK, IBUS_SERVICE_IBUS,
};
use futures_lite::StreamExt;
use tokio::sync::mpsc;
use zbus::zvariant::{OwnedObjectPath, OwnedValue};
use zbus::{interface, MatchRule, MessageStream};

const SAMPLE_WORDS: &[&str] = &[
    "namaste",
    "nepal",
    "kathmandu",
    "dhanyabad",
    "ramro",
    "khana",
    "pani",
    "hello",
    "ma",
    "ghar",
    "sanchai",
    "timi",
    "tapai",
    "chha",
    "ho",
    "aaja",
    "mero",
    "hamro",
    "office",
    "meeting",
    "einstein",
    "pokhara",
    "bidesh",
    "samaya",
];

fn evdev_ascii(ch: char) -> u32 {
    match ch {
        'a' => 30,
        'b' => 48,
        'c' => 46,
        'd' => 32,
        'e' => 18,
        'f' => 33,
        'g' => 34,
        'h' => 35,
        'i' => 23,
        'j' => 36,
        'k' => 37,
        'l' => 38,
        'm' => 50,
        'n' => 49,
        'o' => 24,
        'p' => 25,
        'q' => 16,
        'r' => 19,
        's' => 31,
        't' => 20,
        'u' => 22,
        'v' => 47,
        'w' => 17,
        'x' => 45,
        'y' => 21,
        'z' => 44,
        ' ' => 57,
        _ => 0,
    }
}

#[derive(Debug, Default)]
struct ProcMem {
    vm_rss_kib: u64,
    vm_hwm_kib: u64,
    rss_anon_kib: u64,
    rss_file_kib: u64,
    vm_size_kib: u64,
}

fn read_proc_mem(pid: u32) -> ProcMem {
    let mut mem = ProcMem::default();
    let Ok(status) = fs::read_to_string(format!("/proc/{pid}/status")) else {
        return mem;
    };
    for line in status.lines() {
        let parse_kib = |prefix: &str| -> Option<u64> {
            let rest = line.strip_prefix(prefix)?.trim();
            rest.split_whitespace().next()?.parse::<u64>().ok()
        };
        if let Some(v) = parse_kib("VmRSS:") {
            mem.vm_rss_kib = v;
        } else if let Some(v) = parse_kib("VmHWM:") {
            mem.vm_hwm_kib = v;
        } else if let Some(v) = parse_kib("RssAnon:") {
            mem.rss_anon_kib = v;
        } else if let Some(v) = parse_kib("RssFile:") {
            mem.rss_file_kib = v;
        } else if let Some(v) = parse_kib("VmSize:") {
            mem.vm_size_kib = v;
        }
    }
    mem
}

fn percentile_ms(sorted_ns: &[u64], pct: f64) -> f64 {
    if sorted_ns.is_empty() {
        return 0.0;
    }
    let idx = (((sorted_ns.len() - 1) as f64) * pct).round() as usize;
    (sorted_ns[idx.min(sorted_ns.len() - 1)] as f64) / 1_000_000.0
}

fn print_stats(label: &str, samples: &mut [u64]) {
    samples.sort_unstable();
    let mean_ms = if samples.is_empty() {
        0.0
    } else {
        let sum: u128 = samples.iter().map(|&v| u128::from(v)).sum();
        (sum as f64 / samples.len() as f64) / 1_000_000.0
    };
    println!(
        "  {label:<36} n={:<5} p50={:.3} ms  p95={:.3} ms  p99={:.3} ms  mean={:.3} ms  max={:.3} ms",
        samples.len(),
        percentile_ms(samples, 0.50),
        percentile_ms(samples, 0.95),
        percentile_ms(samples, 0.99),
        mean_ms,
        percentile_ms(samples, 1.00),
    );
}

fn make_scratch(tag: &str) -> PathBuf {
    let base = env::var_os("AKSHAR_SCRATCH")
        .map(PathBuf::from)
        .unwrap_or_else(env::temp_dir);
    let dir = base.join(format!("ibm-{tag}-{}", std::process::id()));
    let _ = fs::remove_dir_all(&dir);
    fs::create_dir_all(&dir).expect("create bench scratch");
    dir
}

struct ChildDrop(Child);
impl Drop for ChildDrop {
    fn drop(&mut self) {
        let _ = self.0.kill();
        let _ = self.0.wait();
    }
}

enum EngineMode {
    RealAssets(PathBuf),
    DevWordTable,
}

#[tokio::main(flavor = "current_thread")]
async fn main() {
    let mut engine_bin: Option<PathBuf> = None;
    let mut data_dir: Option<PathBuf> = None;
    let mut use_dev = false;

    let mut args = env::args().skip(1);
    while let Some(arg) = args.next() {
        match arg.as_str() {
            "--bin" => engine_bin = args.next().map(PathBuf::from),
            "--data-dir" => data_dir = args.next().map(PathBuf::from),
            "--dev" => use_dev = true,
            other if !other.starts_with('-') && engine_bin.is_none() => {
                engine_bin = Some(PathBuf::from(other));
            }
            other => panic!("unknown argument: {other}"),
        }
    }

    let engine_bin = engine_bin.unwrap_or_else(|| {
        env::current_exe()
            .expect("current exe")
            .parent()
            .and_then(Path::parent)
            .expect("target dir")
            .join("ibus-engine-akshar")
    });
    assert!(
        engine_bin.is_file(),
        "engine binary not found at {}",
        engine_bin.display()
    );
    let bin_size_bytes = fs::metadata(&engine_bin).expect("stat bin").len();

    let mode = if use_dev {
        EngineMode::DevWordTable
    } else {
        let dir = data_dir.unwrap_or_else(|| {
            PathBuf::from(env!("CARGO_MANIFEST_DIR"))
                .join("../../app/src/main/assets/ime")
                .canonicalize()
                .expect("shipped assets dir exists")
        });
        EngineMode::RealAssets(dir)
    };

    let mode_label = match &mode {
        EngineMode::RealAssets(d) => format!("REAL AksharEngine ({})", d.display()),
        EngineMode::DevWordTable => String::from("DEVELOPMENT word-table engine"),
    };

    println!("=== Akshar Core & IBus Latency & Memory Benchmark ===");
    println!("Engine mode: {mode_label}");
    println!(
        "Binary: {} ({} bytes / {:.2} MiB)",
        engine_bin.display(),
        bin_size_bytes,
        bin_size_bytes as f64 / (1024.0 * 1024.0)
    );
    println!(
        "Build profile: {}",
        if cfg!(debug_assertions) {
            "debug"
        } else {
            "release"
        }
    );

    if let EngineMode::RealAssets(ref dir) = mode {
        run_core_direct_measurement(dir);
    }

    run_level2_measurement(&engine_bin, &mode).await;

    let ibus_root = env::var_os("AKSHAR_IBUS_ROOT")
        .map(PathBuf::from)
        .unwrap_or_else(|| {
            PathBuf::from(
                "/home/blackkspydo/data/raj-projects/akshar-data/scratch/rust-core/ibus-root",
            )
        });
    if ibus_root.join("usr/bin/ibus-daemon").is_file() {
        run_level3_measurement(&engine_bin, &mode, &ibus_root).await;
    } else {
        println!(
            "Level 3 measurement skipped: ibus-daemon not found at {}",
            ibus_root.display()
        );
    }
}

fn run_core_direct_measurement(data_dir: &Path) {
    println!("\n--- Core Direct (in-process AksharEngine::from_assets) ---");

    let mut start_ns = Vec::with_capacity(5);
    let mut first_word_ns = Vec::with_capacity(5);
    let mut last_engine = None;

    for _ in 0..5 {
        let t0 = Instant::now();
        let paths = discover_assets(&[data_dir.to_path_buf()]);
        let assets = load_assets(&paths).expect("mmap shipped assets");
        let engine = build_engine(&assets).expect("build AksharEngine");
        start_ns.push(t0.elapsed().as_nanos() as u64);

        // First word typed on a fresh engine (triggers lazy Roman index build).
        let fw_t0 = Instant::now();
        let mut prefix = String::new();
        for ch in "namaste".chars() {
            prefix.push(ch);
            let req = SuggestionRequest {
                mode: InputMode::RomanizedNepali,
                composing: prefix.clone(),
                text_before_cursor: prefix.clone(),
                text_after_cursor: String::new(),
                previous_word: None,
                previous_previous_word: None,
                max_candidates: 5,
                privacy: PrivacyMode::Normal,
                can_use_personal_data: true,
                field: FieldPolicy::default(),
                epoch_day: 20_587,
                generation: 1,
            };
            let _ = engine.suggest(&req, None).expect("suggest ok");
        }
        first_word_ns.push(fw_t0.elapsed().as_nanos() as u64);
        last_engine = Some(engine);
    }

    start_ns.sort_unstable();
    first_word_ns.sort_unstable();
    println!(
        "  Engine start (discover+mmap+build)   median={:.2} ms  min={:.2} ms  max={:.2} ms",
        percentile_ms(&start_ns, 0.50),
        start_ns[0] as f64 / 1_000_000.0,
        *start_ns.last().unwrap() as f64 / 1_000_000.0,
    );
    println!(
        "  First word ('namaste', 7 keys cold)  median={:.2} ms  min={:.2} ms  max={:.2} ms",
        percentile_ms(&first_word_ns, 0.50),
        first_word_ns[0] as f64 / 1_000_000.0,
        *first_word_ns.last().unwrap() as f64 / 1_000_000.0,
    );

    let engine = last_engine.unwrap();
    let mut warm_ns = Vec::with_capacity(4000);
    let mut gen = 1u64;
    for round in 0..24usize {
        let measure = round >= 4;
        for &word in SAMPLE_WORDS {
            let mut prefix = String::new();
            for ch in word.chars() {
                prefix.push(ch);
                gen += 1;
                let req = SuggestionRequest {
                    mode: InputMode::RomanizedNepali,
                    composing: prefix.clone(),
                    text_before_cursor: prefix.clone(),
                    text_after_cursor: String::new(),
                    previous_word: None,
                    previous_previous_word: None,
                    max_candidates: 5,
                    privacy: PrivacyMode::Normal,
                    can_use_personal_data: true,
                    field: FieldPolicy::default(),
                    epoch_day: 20_587,
                    generation: gen,
                };
                let t0 = Instant::now();
                let _ = engine.suggest(&req, None).expect("warm suggest ok");
                let elapsed = t0.elapsed().as_nanos() as u64;
                if measure {
                    warm_ns.push(elapsed);
                }
            }
        }
    }
    print_stats("Warm letter -> suggest()", &mut warm_ns);
}

async fn run_level2_measurement(engine_bin: &Path, mode: &EngineMode) {
    let dir = make_scratch("l2");
    let sock = dir.join("b.sock");
    let mut dbus = ChildDrop(
        Command::new("dbus-daemon")
            .args([
                "--session",
                &format!("--address=unix:path={}", sock.display()),
                "--print-address=1",
                "--nofork",
                "--nopidfile",
                "--nosyslog",
            ])
            .stdout(Stdio::piped())
            .stderr(Stdio::null())
            .spawn()
            .expect("spawn private dbus-daemon"),
    );
    let mut addr = String::new();
    BufReader::new(dbus.0.stdout.take().unwrap())
        .read_line(&mut addr)
        .unwrap();
    let addr = addr.trim().to_owned();

    let bus_name = format!("org.freedesktop.IBus.AksharBench{}", std::process::id());
    let spawn_t0 = Instant::now();
    let mut cmd = Command::new(engine_bin);
    cmd.arg("--ibus");
    match mode {
        EngineMode::RealAssets(d) => {
            cmd.arg("--data-dir").arg(d);
        }
        EngineMode::DevWordTable => {
            cmd.arg("--dev-word-table-engine");
        }
    }
    let engine = ChildDrop(
        cmd.args([
            "--address",
            &addr,
            "--bus-name",
            &bus_name,
            "--config-dir",
            dir.join("cfg").to_str().unwrap(),
            "--state-dir",
            dir.join("state").to_str().unwrap(),
        ])
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .spawn()
        .expect("spawn ibus-engine-akshar"),
    );
    let engine_pid = engine.0.id();

    let conn = zbus::connection::Builder::address(addr.as_str())
        .unwrap()
        .build()
        .await
        .unwrap();

    let engine_path: OwnedObjectPath = loop {
        match conn
            .call_method(
                Some(bus_name.as_str()),
                IBUS_FACTORY_PATH,
                Some("org.freedesktop.IBus.Factory"),
                "CreateEngine",
                &("akshar-ne",),
            )
            .await
        {
            Ok(r) => break r.body().deserialize().unwrap(),
            Err(_) => tokio::time::sleep(Duration::from_millis(5)).await,
        }
    };
    let startup_ms = spawn_t0.elapsed().as_secs_f64() * 1000.0;
    let mem_idle = read_proc_mem(engine_pid);

    let rule = MatchRule::builder()
        .msg_type(zbus::message::Type::Signal)
        .interface("org.freedesktop.IBus.Engine")
        .unwrap()
        .path(engine_path.as_str())
        .unwrap()
        .build();
    let mut stream = MessageStream::for_match_rule(rule, &conn, Some(1024))
        .await
        .unwrap();
    let (ev_tx, mut ev_rx) = mpsc::unbounded_channel::<String>();
    let _sig_task = tokio::spawn(async move {
        while let Some(Ok(msg)) = stream.next().await {
            if let Some(m) = msg.header().member() {
                let name = m.as_str();
                if name == "UpdateLookupTable" || name == "CommitText" {
                    let _ = ev_tx.send(name.to_owned());
                }
            }
        }
    });

    conn.call_method(
        Some(bus_name.as_str()),
        engine_path.as_str(),
        Some("org.freedesktop.IBus.Engine"),
        "Enable",
        &(),
    )
    .await
    .unwrap();
    conn.call_method(
        Some(bus_name.as_str()),
        engine_path.as_str(),
        Some("org.freedesktop.IBus.Engine"),
        "FocusInId",
        &("/ic/bench", "bench-client"),
    )
    .await
    .unwrap();

    // Measure first cold word ("namaste" + Space) over D-Bus!
    let first_word_t0 = Instant::now();
    let mut first_key_to_table_ms = 0.0;
    for (idx, ch) in "namaste".chars().enumerate() {
        while ev_rx.try_recv().is_ok() {}
        let kt0 = Instant::now();
        let _: bool = conn
            .call_method(
                Some(bus_name.as_str()),
                engine_path.as_str(),
                Some("org.freedesktop.IBus.Engine"),
                "ProcessKeyEvent",
                &(u32::from(ch), evdev_ascii(ch), 0u32),
            )
            .await
            .unwrap()
            .body()
            .deserialize()
            .unwrap();
        while let Some(ev) = ev_rx.recv().await {
            if ev == "UpdateLookupTable" {
                break;
            }
        }
        if idx == 0 {
            first_key_to_table_ms = kt0.elapsed().as_secs_f64() * 1000.0;
        }
        let _ = conn
            .call_method(
                Some(bus_name.as_str()),
                engine_path.as_str(),
                Some("org.freedesktop.IBus.Engine"),
                "ProcessKeyEvent",
                &(u32::from(ch), evdev_ascii(ch), IBUS_RELEASE_MASK),
            )
            .await;
    }
    while ev_rx.try_recv().is_ok() {}
    let _: bool = conn
        .call_method(
            Some(bus_name.as_str()),
            engine_path.as_str(),
            Some("org.freedesktop.IBus.Engine"),
            "ProcessKeyEvent",
            &(0x20u32, 57u32, 0u32),
        )
        .await
        .unwrap()
        .body()
        .deserialize()
        .unwrap();
    while let Some(ev) = ev_rx.recv().await {
        if ev == "CommitText" {
            break;
        }
    }
    let first_word_ms = first_word_t0.elapsed().as_secs_f64() * 1000.0;
    let _ = conn
        .call_method(
            Some(bus_name.as_str()),
            engine_path.as_str(),
            Some("org.freedesktop.IBus.Engine"),
            "ProcessKeyEvent",
            &(0x20u32, 57u32, IBUS_RELEASE_MASK),
        )
        .await;

    let mut letter_rtt_ns = Vec::with_capacity(6000);
    let mut letter_to_table_ns = Vec::with_capacity(6000);
    let mut space_commit_ns = Vec::with_capacity(1500);

    // 40 warmup words + 300 measured words (~1,900 keystrokes).
    for word_idx in 0..340usize {
        let measure = word_idx >= 40;
        let word = SAMPLE_WORDS[word_idx % SAMPLE_WORDS.len()];
        for ch in word.chars() {
            while ev_rx.try_recv().is_ok() {}
            let t0 = Instant::now();
            let _: bool = conn
                .call_method(
                    Some(bus_name.as_str()),
                    engine_path.as_str(),
                    Some("org.freedesktop.IBus.Engine"),
                    "ProcessKeyEvent",
                    &(u32::from(ch), evdev_ascii(ch), 0u32),
                )
                .await
                .unwrap()
                .body()
                .deserialize()
                .unwrap();
            let rtt = t0.elapsed().as_nanos() as u64;
            while let Some(ev) = ev_rx.recv().await {
                if ev == "UpdateLookupTable" {
                    break;
                }
            }
            let full = t0.elapsed().as_nanos() as u64;
            if measure {
                letter_rtt_ns.push(rtt);
                letter_to_table_ns.push(full);
            }
            let _ = conn
                .call_method(
                    Some(bus_name.as_str()),
                    engine_path.as_str(),
                    Some("org.freedesktop.IBus.Engine"),
                    "ProcessKeyEvent",
                    &(u32::from(ch), evdev_ascii(ch), IBUS_RELEASE_MASK),
                )
                .await;
        }
        while ev_rx.try_recv().is_ok() {}
        let t0 = Instant::now();
        let _: bool = conn
            .call_method(
                Some(bus_name.as_str()),
                engine_path.as_str(),
                Some("org.freedesktop.IBus.Engine"),
                "ProcessKeyEvent",
                &(0x20u32, 57u32, 0u32),
            )
            .await
            .unwrap()
            .body()
            .deserialize()
            .unwrap();
        while let Some(ev) = ev_rx.recv().await {
            if ev == "CommitText" {
                break;
            }
        }
        let commit_ns = t0.elapsed().as_nanos() as u64;
        if measure {
            space_commit_ns.push(commit_ns);
        }
        let _ = conn
            .call_method(
                Some(bus_name.as_str()),
                engine_path.as_str(),
                Some("org.freedesktop.IBus.Engine"),
                "ProcessKeyEvent",
                &(0x20u32, 57u32, IBUS_RELEASE_MASK),
            )
            .await;
    }

    let mem_after = read_proc_mem(engine_pid);
    println!("\n--- Level 2: Private D-Bus (direct fake IBus daemon) ---");
    println!("  Cold startup (spawn -> CreateEngine): {startup_ms:.2} ms");
    println!(
        "  First key -> LookupTable (cold):      {first_key_to_table_ms:.2} ms  (full word 'namaste ': {first_word_ms:.2} ms)"
    );
    print_stats("Letter ProcessKeyEvent RTT", &mut letter_rtt_ns);
    print_stats("Letter key -> UpdateLookupTable", &mut letter_to_table_ns);
    print_stats("Space key -> CommitText", &mut space_commit_ns);
    println!(
        "  Engine memory idle:   VmRSS={:.2} MiB  VmHWM={:.2} MiB  RssAnon={:.2} MiB  RssFile={:.2} MiB",
        mem_idle.vm_rss_kib as f64 / 1024.0,
        mem_idle.vm_hwm_kib as f64 / 1024.0,
        mem_idle.rss_anon_kib as f64 / 1024.0,
        mem_idle.rss_file_kib as f64 / 1024.0,
    );
    println!(
        "  Engine memory active: VmRSS={:.2} MiB  VmHWM={:.2} MiB  RssAnon={:.2} MiB  RssFile={:.2} MiB",
        mem_after.vm_rss_kib as f64 / 1024.0,
        mem_after.vm_hwm_kib as f64 / 1024.0,
        mem_after.rss_anon_kib as f64 / 1024.0,
        mem_after.rss_file_kib as f64 / 1024.0,
    );

    drop(engine);
    drop(dbus);
    let _ = fs::remove_dir_all(&dir);
}

struct BenchPanel {
    lookup_tx: mpsc::UnboundedSender<()>,
}

#[interface(name = "org.freedesktop.IBus.Panel")]
impl BenchPanel {
    async fn update_preedit_text(&self, _text: OwnedValue, _cursor: u32, _visible: bool) {}
    async fn show_preedit_text(&self) {}
    async fn hide_preedit_text(&self) {}
    async fn update_auxiliary_text(&self, _text: OwnedValue, _visible: bool) {}
    async fn show_auxiliary_text(&self) {}
    async fn hide_auxiliary_text(&self) {}
    async fn update_lookup_table(&self, _table: OwnedValue, visible: bool) {
        if visible {
            let _ = self.lookup_tx.send(());
        }
    }
    async fn show_lookup_table(&self) {}
    async fn hide_lookup_table(&self) {}
    async fn register_properties(&self, _props: OwnedValue) {}
    async fn update_property(&self, _prop: OwnedValue) {}
    async fn focus_in(&self, _ic: OwnedObjectPath) {}
    async fn focus_out(&self, _ic: OwnedObjectPath) {}
    async fn destroy_context(&self, _ic: OwnedObjectPath) {}
    async fn set_cursor_location(&self, _x: i32, _y: i32, _w: i32, _h: i32) {}
    async fn reset(&self) {}
    async fn state_changed(&self) {}
    async fn content_type(&self, _purpose: u32, _hints: u32) {}
}

async fn run_level3_measurement(engine_bin: &Path, mode: &EngineMode, ibus_root: &Path) {
    let dir = make_scratch("l3");
    for sub in ["home", "config", "cache", "data", "state", "components"] {
        fs::create_dir_all(dir.join(sub)).unwrap();
    }
    let pids_file = dir.join("engine.pids");
    let wrapper = dir.join("run-akshar.sh");
    let extra_flag = match mode {
        EngineMode::RealAssets(d) => format!("--data-dir \"{}\"", d.display()),
        EngineMode::DevWordTable => String::from("--dev-word-table-engine"),
    };
    let script = format!(
        "#!/bin/sh\necho $$ >> \"{}\"\nexec \"{}\" --ibus {extra_flag} --config-dir \"{}\" --state-dir \"{}\" 2>/dev/null\n",
        pids_file.display(),
        engine_bin.display(),
        dir.join("config/akshar").display(),
        dir.join("state/akshar").display(),
    );
    fs::write(&wrapper, script).unwrap();
    fs::set_permissions(&wrapper, fs::Permissions::from_mode(0o755)).unwrap();

    let xml = format!(
        r#"<?xml version="1.0" encoding="utf-8"?>
<component>
    <name>org.freedesktop.IBus.Akshar</name>
    <description>Akshar Bench</description>
    <exec>{}</exec>
    <version>0.1.0</version>
    <author>Akshar</author>
    <license>Apache-2.0</license>
    <homepage>https://github.com/Rajsitaula/nepali-keyboard</homepage>
    <textdomain>akshar</textdomain>
    <engines>
        <engine>
            <name>akshar-ne</name>
            <language>ne</language>
            <license>Apache-2.0</license>
            <author>Akshar</author>
            <layout>default</layout>
            <longname>Akshar Nepali</longname>
            <description>Akshar Nepali</description>
            <symbol>ने</symbol>
            <rank>50</rank>
        </engine>
    </engines>
</component>
"#,
        wrapper.display()
    );
    fs::write(dir.join("components/akshar.xml"), xml).unwrap();

    let sock = dir.join("ibus.sock");
    let addr = format!("unix:path={}", sock.display());
    let daemon = ChildDrop(
        Command::new("dbus-run-session")
            .arg("--")
            .arg(ibus_root.join("usr/bin/ibus-daemon"))
            .args([
                "--single",
                "--panel=disable",
                "--config=disable",
                "--emoji-extension=disable",
                "--cache=none",
                &format!("--address={addr}"),
            ])
            .env("HOME", dir.join("home"))
            .env("XDG_CONFIG_HOME", dir.join("config"))
            .env("XDG_CACHE_HOME", dir.join("cache"))
            .env("XDG_DATA_HOME", dir.join("data"))
            .env("XDG_STATE_HOME", dir.join("state"))
            .env("IBUS_COMPONENT_PATH", dir.join("components"))
            .env(
                "LD_LIBRARY_PATH",
                ibus_root.join("usr/lib/aarch64-linux-gnu"),
            )
            .env_remove("DISPLAY")
            .env_remove("WAYLAND_DISPLAY")
            .env_remove("DBUS_SESSION_BUS_ADDRESS")
            .env_remove("IBUS_ADDRESS")
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .spawn()
            .expect("spawn ibus-daemon"),
    );

    let deadline = Instant::now() + Duration::from_secs(5);
    while !sock.exists() && Instant::now() < deadline {
        std::thread::sleep(Duration::from_millis(20));
    }

    let conn = zbus::connection::Builder::address(addr.as_str())
        .unwrap()
        .build()
        .await
        .unwrap();

    let (lookup_tx, mut lookup_rx) = mpsc::unbounded_channel::<()>();
    conn.object_server()
        .at("/org/freedesktop/IBus/Panel", BenchPanel { lookup_tx })
        .await
        .unwrap();
    conn.request_name("org.freedesktop.IBus.Panel")
        .await
        .unwrap();

    let set_engine_t0 = Instant::now();
    conn.call_method(
        Some(IBUS_SERVICE_IBUS),
        IBUS_PATH_IBUS,
        Some(IBUS_SERVICE_IBUS),
        "SetGlobalEngine",
        &("akshar-ne",),
    )
    .await
    .unwrap();
    let set_engine_ms = set_engine_t0.elapsed().as_secs_f64() * 1000.0;

    let ic_path: OwnedObjectPath = conn
        .call_method(
            Some(IBUS_SERVICE_IBUS),
            IBUS_PATH_IBUS,
            Some(IBUS_SERVICE_IBUS),
            "CreateInputContext",
            &("akshar-bench",),
        )
        .await
        .unwrap()
        .body()
        .deserialize()
        .unwrap();

    let caps = IBUS_CAP_PREEDIT_TEXT | IBUS_CAP_FOCUS | IBUS_CAP_SURROUNDING_TEXT;
    conn.call_method(
        Some(IBUS_SERVICE_IBUS),
        ic_path.as_str(),
        Some("org.freedesktop.IBus.InputContext"),
        "SetCapabilities",
        &(caps,),
    )
    .await
    .unwrap();
    conn.call_method(
        Some(IBUS_SERVICE_IBUS),
        ic_path.as_str(),
        Some("org.freedesktop.IBus.InputContext"),
        "FocusIn",
        &(),
    )
    .await
    .unwrap();

    // First cold word through real ibus-daemon
    let first_word_t0 = Instant::now();
    let mut first_key_to_panel_ms = 0.0;
    for (idx, ch) in "namaste".chars().enumerate() {
        while lookup_rx.try_recv().is_ok() {}
        let kt0 = Instant::now();
        let _: bool = conn
            .call_method(
                Some(IBUS_SERVICE_IBUS),
                ic_path.as_str(),
                Some("org.freedesktop.IBus.InputContext"),
                "ProcessKeyEvent",
                &(u32::from(ch), evdev_ascii(ch), 0u32),
            )
            .await
            .unwrap()
            .body()
            .deserialize()
            .unwrap();
        let _ = lookup_rx.recv().await;
        if idx == 0 {
            first_key_to_panel_ms = kt0.elapsed().as_secs_f64() * 1000.0;
        }
        let _ = conn
            .call_method(
                Some(IBUS_SERVICE_IBUS),
                ic_path.as_str(),
                Some("org.freedesktop.IBus.InputContext"),
                "ProcessKeyEvent",
                &(u32::from(ch), evdev_ascii(ch), IBUS_RELEASE_MASK),
            )
            .await;
    }
    let _: bool = conn
        .call_method(
            Some(IBUS_SERVICE_IBUS),
            ic_path.as_str(),
            Some("org.freedesktop.IBus.InputContext"),
            "ProcessKeyEvent",
            &(0x20u32, 57u32, 0u32),
        )
        .await
        .unwrap()
        .body()
        .deserialize()
        .unwrap();
    let first_word_ms = first_word_t0.elapsed().as_secs_f64() * 1000.0;
    let _ = conn
        .call_method(
            Some(IBUS_SERVICE_IBUS),
            ic_path.as_str(),
            Some("org.freedesktop.IBus.InputContext"),
            "ProcessKeyEvent",
            &(0x20u32, 57u32, IBUS_RELEASE_MASK),
        )
        .await;

    let mut letter_rtt_ns = Vec::with_capacity(6000);
    let mut letter_to_table_ns = Vec::with_capacity(6000);
    let mut space_rtt_ns = Vec::with_capacity(1500);

    for word_idx in 0..340usize {
        let measure = word_idx >= 40;
        let word = SAMPLE_WORDS[word_idx % SAMPLE_WORDS.len()];
        for ch in word.chars() {
            while lookup_rx.try_recv().is_ok() {}
            let t0 = Instant::now();
            let _: bool = conn
                .call_method(
                    Some(IBUS_SERVICE_IBUS),
                    ic_path.as_str(),
                    Some("org.freedesktop.IBus.InputContext"),
                    "ProcessKeyEvent",
                    &(u32::from(ch), evdev_ascii(ch), 0u32),
                )
                .await
                .unwrap()
                .body()
                .deserialize()
                .unwrap();
            let rtt = t0.elapsed().as_nanos() as u64;
            let _ = lookup_rx.recv().await;
            let full = t0.elapsed().as_nanos() as u64;
            if measure {
                letter_rtt_ns.push(rtt);
                letter_to_table_ns.push(full);
            }
            let _ = conn
                .call_method(
                    Some(IBUS_SERVICE_IBUS),
                    ic_path.as_str(),
                    Some("org.freedesktop.IBus.InputContext"),
                    "ProcessKeyEvent",
                    &(u32::from(ch), evdev_ascii(ch), IBUS_RELEASE_MASK),
                )
                .await;
        }
        let t0 = Instant::now();
        let _: bool = conn
            .call_method(
                Some(IBUS_SERVICE_IBUS),
                ic_path.as_str(),
                Some("org.freedesktop.IBus.InputContext"),
                "ProcessKeyEvent",
                &(0x20u32, 57u32, 0u32),
            )
            .await
            .unwrap()
            .body()
            .deserialize()
            .unwrap();
        let commit_rtt = t0.elapsed().as_nanos() as u64;
        if measure {
            space_rtt_ns.push(commit_rtt);
        }
        let _ = conn
            .call_method(
                Some(IBUS_SERVICE_IBUS),
                ic_path.as_str(),
                Some("org.freedesktop.IBus.InputContext"),
                "ProcessKeyEvent",
                &(0x20u32, 57u32, IBUS_RELEASE_MASK),
            )
            .await;
    }

    let engine_pid: u32 = fs::read_to_string(&pids_file)
        .unwrap_or_default()
        .lines()
        .last()
        .and_then(|l| l.trim().parse().ok())
        .unwrap_or(0);
    let mem = read_proc_mem(engine_pid);

    println!("\n--- Level 3: Real ibus-daemon 1.5.29 on private bus ---");
    println!("  SetGlobalEngine (on-demand spawn):    {set_engine_ms:.2} ms");
    println!(
        "  First key -> Panel LookupTable:       {first_key_to_panel_ms:.2} ms  (full word 'namaste ': {first_word_ms:.2} ms)"
    );
    print_stats("Letter ProcessKeyEvent RTT", &mut letter_rtt_ns);
    print_stats("Letter key -> Panel LookupTable", &mut letter_to_table_ns);
    print_stats("Space commit ProcessKeyEvent RTT", &mut space_rtt_ns);
    println!(
        "  Engine memory active (pid={engine_pid}): VmRSS={:.2} MiB  VmHWM={:.2} MiB  RssAnon={:.2} MiB  RssFile={:.2} MiB",
        mem.vm_rss_kib as f64 / 1024.0,
        mem.vm_hwm_kib as f64 / 1024.0,
        mem.rss_anon_kib as f64 / 1024.0,
        mem.rss_file_kib as f64 / 1024.0,
    );

    if engine_pid > 0 {
        let _ = Command::new("kill")
            .args(["-9", &engine_pid.to_string()])
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .status();
    }
    drop(daemon);
    let _ = fs::remove_dir_all(&dir);
}
