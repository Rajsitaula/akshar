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

//! Level 3 end-to-end test against the REAL `ibus-daemon` running on a private bus
//! inside `dbus-run-session` (never touching the user's real desktop session or session bus).
//!
//! Uses a real GLib/GDBus (`gi.repository.Gio`) client bridge for `org.freedesktop.IBus.InputContext`
//! (the same D-Bus stack `libibus-1.0` uses in GTK/Qt apps) alongside a `zbus`
//! `org.freedesktop.IBus.Panel` implementation, talking through the real `ibus-daemon` to our
//! `ibus-engine-akshar` binary launched on demand via `akshar.xml`.
//!
//! Covers:
//! - Component XML discovery and on-demand launch by `ibus-daemon`
//! - Typing Romanized Nepali and mixed English words
//! - Inline preedit, Roman auxiliary text, and 5-row lookup list
//! - Lookup list selection via Down + digit `2` AND real Panel `CandidateClicked`
//! - Backspace restore via `SetSurroundingText` / `DeleteSurroundingText`
//! - Mode-switch shortcut (`Ctrl+Alt+Space`) and language bar `PropertyActivate`
//! - Password fields (strict passthrough) and private hint (typing without learning)
//! - Two input contexts at once (interleaved prose + password/prose without state mixing)
//! - Killing the engine process (`SIGKILL`) and recovering via restart on `ibus-daemon`

mod real_ibus_daemon_tests {
    use std::fs;
    use std::io::{BufRead, BufReader, Write};
    use std::os::unix::fs::PermissionsExt;
    use std::path::{Path, PathBuf};
    use std::process::{Child, ChildStdin, Command, Stdio};
    use std::sync::atomic::{AtomicU64, Ordering};
    use std::time::{Duration, Instant};

    use akshar_ibus::keymap::{KEY_BACKSPACE, KEY_DOWN, KEY_ESCAPE};
    #[cfg(feature = "dev-word-table-engine")]
    use akshar_ibus::protocol::PROP_KEY_MODE_ENGLISH;
    use akshar_ibus::protocol::{
        parse_ibus_text, IBUS_CAP_FOCUS, IBUS_CAP_PREEDIT_TEXT, IBUS_CAP_SURROUNDING_TEXT,
        IBUS_CONTROL_MASK, IBUS_INPUT_HINT_PRIVATE, IBUS_INPUT_PURPOSE_FREE_FORM,
        IBUS_INPUT_PURPOSE_PASSWORD, IBUS_MOD1_MASK, IBUS_PATH_IBUS, IBUS_RELEASE_MASK,
        IBUS_SERVICE_IBUS, PROP_KEY_MODE_MENU, PROP_KEY_MODE_ROMANIZED_MIXED,
        PROP_KEY_MODE_ROMANIZED_NEPALI, PROP_STATE_CHECKED,
    };
    use tokio::sync::mpsc;
    use zbus::interface;
    use zbus::object_server::SignalEmitter;
    use zbus::zvariant::{OwnedObjectPath, OwnedValue, Value};

    const DEFAULT_IBUS_ROOT: &str =
        "/home/blackkspydo/data/raj-projects/akshar-data/scratch/rust-core/ibus-root";

    static L3_SEQ: AtomicU64 = AtomicU64::new(1);

    /// Small GLib/GDBus InputContext driver matching how `libibus-1.0` talks to `ibus-daemon`.
    /// Real `ibus-daemon` sets `sender='org.freedesktop.IBus'` on `InputContext` signals, which
    /// GLib/GDBus accepts natively (as GTK/Qt apps do).
    const GDBUS_IC_BRIDGE_PY: &str = r#"
import sys
import threading
import gi
gi.require_version("GLib", "2.0")
gi.require_version("Gio", "2.0")
from gi.repository import GLib, Gio

addr = sys.argv[1]
flags = (
    Gio.DBusConnectionFlags.AUTHENTICATION_CLIENT
    | Gio.DBusConnectionFlags.MESSAGE_BUS_CONNECTION
)
conn = Gio.DBusConnection.new_for_address_sync(addr, flags, None, None)
out_lock = threading.Lock()

def esc(s):
    return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")

def unesc(s):
    out = []
    i = 0
    n = len(s)
    while i < n:
        if s[i] == "\\" and i + 1 < n:
            nxt = s[i + 1]
            if nxt == "t":
                out.append("\t")
            elif nxt == "n":
                out.append("\n")
            elif nxt == "\\":
                out.append("\\")
            else:
                out.append(nxt)
            i += 2
        else:
            out.append(s[i])
            i += 1
    return "".join(out)

def emit(line):
    with out_lock:
        sys.stdout.write(line + "\n")
        sys.stdout.flush()

def on_ic_signal(_conn, _sender, object_path, _iface, signal_name, params):
    u = params.unpack()
    if signal_name == "CommitText":
        text = u[0][2] if u and len(u[0]) >= 3 else ""
        emit(f"SIG\t{object_path}\tCommitText\t{esc(text)}")
    elif signal_name in ("UpdatePreeditText", "UpdatePreeditTextWithMode"):
        text = u[0][2] if u and len(u[0]) >= 3 else ""
        vis = "1" if u[2] else "0"
        emit(f"SIG\t{object_path}\tUpdatePreedit\t{vis}\t{esc(text)}")
    elif signal_name == "HidePreeditText":
        emit(f"SIG\t{object_path}\tHidePreedit")
    elif signal_name == "DeleteSurroundingText":
        emit(f"SIG\t{object_path}\tDeleteSurrounding\t{int(u[0])}\t{int(u[1])}")
    elif signal_name == "ForwardKeyEvent":
        emit(f"SIG\t{object_path}\tForwardKey\t{int(u[0])}\t{int(u[1])}\t{int(u[2])}")

conn.signal_subscribe(
    None,
    "org.freedesktop.IBus.InputContext",
    None,
    None,
    None,
    Gio.DBusSignalFlags.NONE,
    on_ic_signal,
)

loop = GLib.MainLoop()
loop_thread = threading.Thread(target=loop.run, daemon=True)
loop_thread.start()

emit("READY")

def call_ic(path, method, sig, args):
    return conn.call_sync(
        "org.freedesktop.IBus",
        path,
        "org.freedesktop.IBus.InputContext",
        method,
        GLib.Variant(sig, args) if sig else None,
        None,
        Gio.DBusCallFlags.NONE,
        5000,
        None,
    )

for raw in sys.stdin:
    line = raw.rstrip("\r\n")
    if not line:
        continue
    parts = line.split("\t")
    req_id = parts[0]
    cmd = parts[1]
    try:
        if cmd == "CREATE":
            res = conn.call_sync(
                "org.freedesktop.IBus",
                "/org/freedesktop/IBus",
                "org.freedesktop.IBus",
                "CreateInputContext",
                GLib.Variant("(s)", (parts[2],)),
                None,
                Gio.DBusCallFlags.NONE,
                5000,
                None,
            )
            emit(f"OK\t{req_id}\t{res.unpack()[0]}")
        elif cmd == "CAPS":
            call_ic(parts[2], "SetCapabilities", "(u)", (int(parts[3]),))
            emit(f"OK\t{req_id}")
        elif cmd == "FOCUS_IN":
            call_ic(parts[2], "FocusIn", None, None)
            emit(f"OK\t{req_id}")
        elif cmd == "FOCUS_OUT":
            call_ic(parts[2], "FocusOut", None, None)
            emit(f"OK\t{req_id}")
        elif cmd == "SET_ENGINE":
            call_ic(parts[2], "SetEngine", "(s)", (parts[3],))
            emit(f"OK\t{req_id}")
        elif cmd == "CONTENT_TYPE":
            val = GLib.Variant("(uu)", (int(parts[3]), int(parts[4])))
            conn.call_sync(
                "org.freedesktop.IBus",
                parts[2],
                "org.freedesktop.DBus.Properties",
                "Set",
                GLib.Variant("(ssv)", ("org.freedesktop.IBus.InputContext", "ContentType", val)),
                None,
                Gio.DBusCallFlags.NONE,
                5000,
                None,
            )
            emit(f"OK\t{req_id}")
        elif cmd == "SURROUNDING":
            txt = unesc(parts[3])
            attrs = GLib.Variant("(sa{sv}av)", ("IBusAttrList", {}, []))
            ib_text = GLib.Variant("(sa{sv}sv)", ("IBusText", {}, txt, attrs))
            call_ic(parts[2], "SetSurroundingText", "(vuu)", (ib_text, int(parts[4]), int(parts[5])))
            emit(f"OK\t{req_id}")
        elif cmd == "KEY":
            res = call_ic(
                parts[2],
                "ProcessKeyEvent",
                "(uuu)",
                (int(parts[3]), int(parts[4]), int(parts[5])),
            )
            handled = "1" if res.unpack()[0] else "0"
            emit(f"OK\t{req_id}\t{handled}")
        elif cmd == "QUIT":
            emit(f"OK\t{req_id}")
            break
        else:
            emit(f"ERR\t{req_id}\tunknown command {cmd}")
    except Exception as exc:
        emit(f"ERR\t{req_id}\t{esc(str(exc))}")

loop.quit()
"#;

    fn find_ibus_root() -> Option<PathBuf> {
        let root = std::env::var_os("AKSHAR_IBUS_ROOT")
            .map(PathBuf::from)
            .unwrap_or_else(|| PathBuf::from(DEFAULT_IBUS_ROOT));
        if root.join("usr/bin/ibus-daemon").is_file() {
            Some(root)
        } else {
            None
        }
    }

    fn has_python_gio() -> bool {
        Command::new("python3")
            .args([
                "-c",
                "import gi; gi.require_version('Gio', '2.0'); from gi.repository import Gio",
            ])
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .status()
            .map(|s| s.success())
            .unwrap_or(false)
    }

    fn esc_field(s: &str) -> String {
        let mut out = String::with_capacity(s.len());
        for ch in s.chars() {
            match ch {
                '\\' => out.push_str("\\\\"),
                '\t' => out.push_str("\\t"),
                '\n' => out.push_str("\\n"),
                other => out.push(other),
            }
        }
        out
    }

    fn unesc_field(s: &str) -> String {
        let mut out = String::with_capacity(s.len());
        let mut chars = s.chars();
        while let Some(ch) = chars.next() {
            if ch == '\\' {
                match chars.next() {
                    Some('t') => out.push('\t'),
                    Some('n') => out.push('\n'),
                    Some('\\') => out.push('\\'),
                    Some(other) => out.push(other),
                    None => out.push('\\'),
                }
            } else {
                out.push(ch);
            }
        }
        out
    }

    struct PrivateIbusDaemon {
        scratch: PathBuf,
        address: String,
        pids_file: PathBuf,
        daemon_log: PathBuf,
        engine_log: PathBuf,
        child: Child,
    }

    impl PrivateIbusDaemon {
        fn start(ibus_root: &Path, engine_extra_args: &str) -> Self {
            let base = std::env::var_os("AKSHAR_SCRATCH")
                .map(PathBuf::from)
                .unwrap_or_else(std::env::temp_dir);
            let seq = L3_SEQ.fetch_add(1, Ordering::Relaxed);
            let scratch = base.join(format!("ib3-{}-{seq}", std::process::id()));
            let _ = fs::remove_dir_all(&scratch);
            for sub in ["home", "config", "cache", "data", "state", "components"] {
                fs::create_dir_all(scratch.join(sub)).expect("create l3 subdir");
            }

            let pids_file = scratch.join("engine.pids");
            let engine_log = scratch.join("engine.log");
            let daemon_log = scratch.join("daemon.log");
            let sock = scratch.join("ibus.sock");
            let address = format!("unix:path={}", sock.display());

            // Wrapper script so ibus-daemon launches our freshly built engine binary
            // with isolated config/state dirs and records its exact PID (kept by `exec`).
            let wrapper = scratch.join("run-akshar.sh");
            let engine_bin = env!("CARGO_BIN_EXE_ibus-engine-akshar");
            let script = format!(
                "#!/bin/sh\necho $$ >> \"{}\"\nexec \"{}\" --ibus {engine_extra_args} --config-dir \"{}\" --state-dir \"{}\" 2>>\"{}\"\n",
                pids_file.display(),
                engine_bin,
                scratch.join("config/akshar").display(),
                scratch.join("state/akshar").display(),
                engine_log.display(),
            );
            fs::write(&wrapper, script).expect("write wrapper script");
            fs::set_permissions(&wrapper, fs::Permissions::from_mode(0o755))
                .expect("chmod wrapper");

            let xml = format!(
                r#"<?xml version="1.0" encoding="utf-8"?>
<component>
    <name>org.freedesktop.IBus.Akshar</name>
    <description>Akshar Nepali Input Method (Level 3 Test)</description>
    <exec>{}</exec>
    <version>0.1.0</version>
    <author>The Akshar Contributors</author>
    <license>Apache-2.0</license>
    <homepage>https://github.com/Rajsitaula/nepali-keyboard</homepage>
    <textdomain>akshar</textdomain>
    <engines>
        <engine>
            <name>akshar-ne</name>
            <language>ne</language>
            <license>Apache-2.0</license>
            <author>The Akshar Contributors</author>
            <layout>default</layout>
            <longname>Akshar Nepali</longname>
            <description>Akshar Nepali</description>
            <symbol>ने</symbol>
            <icon>input-keyboard</icon>
            <icon_prop_key>Akshar.Mode</icon_prop_key>
            <rank>50</rank>
        </engine>
    </engines>
</component>
"#,
                wrapper.display()
            );
            fs::write(scratch.join("components/akshar.xml"), xml).expect("write akshar.xml");

            let log_file = fs::File::create(&daemon_log).expect("create daemon log");
            let log_err = log_file.try_clone().expect("clone daemon log");
            let ibus_daemon = ibus_root.join("usr/bin/ibus-daemon");
            let lib_dir = ibus_root.join("usr/lib/aarch64-linux-gnu");

            let child = Command::new("dbus-run-session")
                .arg("--")
                .arg(&ibus_daemon)
                .args([
                    "--single",
                    "--panel=disable",
                    "--config=disable",
                    "--emoji-extension=disable",
                    "--cache=none",
                    &format!("--address={address}"),
                    "--verbose",
                ])
                .env("HOME", scratch.join("home"))
                .env("XDG_CONFIG_HOME", scratch.join("config"))
                .env("XDG_CACHE_HOME", scratch.join("cache"))
                .env("XDG_DATA_HOME", scratch.join("data"))
                .env("XDG_STATE_HOME", scratch.join("state"))
                .env("IBUS_COMPONENT_PATH", scratch.join("components"))
                .env("LD_LIBRARY_PATH", &lib_dir)
                .env_remove("DISPLAY")
                .env_remove("WAYLAND_DISPLAY")
                .env_remove("DBUS_SESSION_BUS_ADDRESS")
                .env_remove("IBUS_ADDRESS")
                .env_remove("IBUS_ADDRESS_FILE")
                .stdout(Stdio::from(log_file))
                .stderr(Stdio::from(log_err))
                .spawn()
                .expect("spawn dbus-run-session + ibus-daemon");

            let deadline = Instant::now() + Duration::from_secs(5);
            while !sock.exists() {
                if Instant::now() >= deadline {
                    let log = fs::read_to_string(&daemon_log).unwrap_or_default();
                    panic!("ibus-daemon socket never appeared; daemon log:\n{log}");
                }
                std::thread::sleep(Duration::from_millis(30));
            }

            Self {
                scratch,
                address,
                pids_file,
                daemon_log,
                engine_log,
                child,
            }
        }

        fn state_dir(&self) -> PathBuf {
            self.scratch.join("state/akshar")
        }

        fn recorded_engine_pids(&self) -> Vec<u32> {
            let Ok(content) = fs::read_to_string(&self.pids_file) else {
                return Vec::new();
            };
            content
                .lines()
                .filter_map(|l| l.trim().parse::<u32>().ok())
                .collect()
        }

        fn dump_logs(&self) -> String {
            let d = fs::read_to_string(&self.daemon_log).unwrap_or_default();
            let e = fs::read_to_string(&self.engine_log).unwrap_or_default();
            format!("=== ibus-daemon log ===\n{d}\n=== engine log ===\n{e}")
        }
    }

    impl Drop for PrivateIbusDaemon {
        fn drop(&mut self) {
            for pid in self.recorded_engine_pids() {
                let _ = Command::new("kill")
                    .args(["-9", &pid.to_string()])
                    .stdout(Stdio::null())
                    .stderr(Stdio::null())
                    .status();
            }
            let _ = self.child.kill();
            let _ = self.child.wait();
            let _ = fs::remove_dir_all(&self.scratch);
        }
    }

    #[derive(Debug, Clone)]
    #[allow(dead_code)]
    enum BusEvent {
        CommitText {
            ic: String,
            text: String,
        },
        UpdatePreedit {
            ic: String,
            text: String,
            visible: bool,
        },
        HidePreedit {
            ic: String,
        },
        DeleteSurrounding {
            ic: String,
            offset: i32,
            nchars: u32,
        },
        UpdateAuxiliary {
            text: String,
            visible: bool,
        },
        UpdateLookupTable {
            candidates: Vec<String>,
            visible: bool,
        },
        UpdateProperty {
            key: String,
            symbol: String,
        },
    }

    /// Minimal `org.freedesktop.IBus.Panel` exported on the private bus so we receive
    /// panel updates (auxiliary text, lookup table, properties) and emit real
    /// `CandidateClicked` and `PropertyActivate` events through `ibus-daemon`.
    struct TestPanel {
        event_tx: mpsc::UnboundedSender<BusEvent>,
    }

    #[interface(name = "org.freedesktop.IBus.Panel")]
    impl TestPanel {
        async fn update_preedit_text(&self, _text: OwnedValue, _cursor: u32, _visible: bool) {}
        async fn show_preedit_text(&self) {}
        async fn hide_preedit_text(&self) {}
        async fn update_auxiliary_text(&self, text: OwnedValue, visible: bool) {
            if let Some(t) = parse_ibus_text(&text) {
                let _ = self
                    .event_tx
                    .send(BusEvent::UpdateAuxiliary { text: t, visible });
            }
        }
        async fn show_auxiliary_text(&self) {}
        async fn hide_auxiliary_text(&self) {}
        async fn update_lookup_table(&self, table: OwnedValue, visible: bool) {
            let candidates = parse_lookup_candidates(&table);
            let _ = self.event_tx.send(BusEvent::UpdateLookupTable {
                candidates,
                visible,
            });
        }
        async fn show_lookup_table(&self) {}
        async fn hide_lookup_table(&self) {}
        async fn register_properties(&self, _props: OwnedValue) {}
        async fn update_property(&self, prop: OwnedValue) {
            if let Some((key, symbol)) = parse_prop_key_symbol(&prop) {
                let _ = self.event_tx.send(BusEvent::UpdateProperty { key, symbol });
            }
        }
        async fn focus_in(&self, _ic: OwnedObjectPath) {}
        async fn focus_out(&self, _ic: OwnedObjectPath) {}
        async fn destroy_context(&self, _ic: OwnedObjectPath) {}
        async fn set_cursor_location(&self, _x: i32, _y: i32, _w: i32, _h: i32) {}
        async fn reset(&self) {}
        async fn state_changed(&self) {}
        async fn content_type(&self, _purpose: u32, _hints: u32) {}

        #[zbus(signal)]
        async fn candidate_clicked(
            emitter: &SignalEmitter<'_>,
            index: u32,
            button: u32,
            state: u32,
        ) -> zbus::Result<()>;

        #[zbus(signal)]
        async fn property_activate(
            emitter: &SignalEmitter<'_>,
            name: &str,
            state: u32,
        ) -> zbus::Result<()>;
    }

    fn parse_lookup_candidates(val: &OwnedValue) -> Vec<String> {
        let inner: &Value<'_> = val;
        let Value::Structure(s) = inner else {
            return Vec::new();
        };
        let f = s.fields();
        if f.len() < 8 {
            return Vec::new();
        }
        let Value::Array(arr) = &f[7] else {
            return Vec::new();
        };
        arr.iter()
            .filter_map(|item| {
                let v = match item {
                    Value::Value(b) => b.as_ref(),
                    other => other,
                };
                let owned = OwnedValue::try_from(v.try_clone().ok()?).ok()?;
                parse_ibus_text(&owned)
            })
            .collect()
    }

    fn parse_prop_key_symbol(val: &OwnedValue) -> Option<(String, String)> {
        let inner: &Value<'_> = val;
        let Value::Structure(s) = inner else {
            return None;
        };
        let f = s.fields();
        if f.len() < 12 {
            return None;
        }
        let Value::Str(k) = &f[2] else {
            return None;
        };
        let sym_val = match &f[11] {
            Value::Value(b) => OwnedValue::try_from(b.as_ref().try_clone().ok()?).ok()?,
            other => OwnedValue::try_from(other.try_clone().ok()?).ok()?,
        };
        let symbol = parse_ibus_text(&sym_val).unwrap_or_default();
        Some((k.as_str().to_owned(), symbol))
    }

    struct GdbusIcBridge {
        child: Child,
        stdin: ChildStdin,
        reply_rx: mpsc::UnboundedReceiver<(u64, Result<String, String>)>,
        next_id: u64,
    }

    impl GdbusIcBridge {
        async fn start(address: &str, event_tx: mpsc::UnboundedSender<BusEvent>) -> Self {
            let mut child = Command::new("python3")
                .args(["-u", "-c", GDBUS_IC_BRIDGE_PY, address])
                .stdin(Stdio::piped())
                .stdout(Stdio::piped())
                .stderr(Stdio::inherit())
                .spawn()
                .expect("spawn python3 GDBus InputContext bridge");

            let stdin = child.stdin.take().expect("bridge stdin");
            let stdout = child.stdout.take().expect("bridge stdout");

            let (reply_tx, reply_rx) = mpsc::unbounded_channel();
            let (ready_tx, ready_rx) = tokio::sync::oneshot::channel();

            std::thread::spawn(move || {
                let mut reader = BufReader::new(stdout);
                let mut ready_tx = Some(ready_tx);
                let mut line = String::new();
                loop {
                    line.clear();
                    match reader.read_line(&mut line) {
                        Ok(0) | Err(_) => break,
                        Ok(_) => {}
                    }
                    let trimmed = line.trim_end_matches(&['\r', '\n'][..]);
                    if trimmed == "READY" {
                        if let Some(tx) = ready_tx.take() {
                            let _ = tx.send(());
                        }
                        continue;
                    }
                    let parts: Vec<&str> = trimmed.split('\t').collect();
                    match parts.first().copied() {
                        Some("OK") if parts.len() >= 2 => {
                            if let Ok(id) = parts[1].parse::<u64>() {
                                let val = parts.get(2).copied().unwrap_or("").to_owned();
                                let _ = reply_tx.send((id, Ok(val)));
                            }
                        }
                        Some("ERR") if parts.len() >= 3 => {
                            if let Ok(id) = parts[1].parse::<u64>() {
                                let _ = reply_tx.send((id, Err(unesc_field(parts[2]))));
                            }
                        }
                        Some("SIG") if parts.len() >= 3 => {
                            let ic = parts[1].to_owned();
                            let ev = match parts[2] {
                                "CommitText" if parts.len() >= 4 => Some(BusEvent::CommitText {
                                    ic,
                                    text: unesc_field(parts[3]),
                                }),
                                "UpdatePreedit" if parts.len() >= 5 => {
                                    Some(BusEvent::UpdatePreedit {
                                        ic,
                                        visible: parts[3] == "1",
                                        text: unesc_field(parts[4]),
                                    })
                                }
                                "HidePreedit" => Some(BusEvent::HidePreedit { ic }),
                                "DeleteSurrounding" if parts.len() >= 5 => {
                                    let offset = parts[3].parse::<i32>().unwrap_or(0);
                                    let nchars = parts[4].parse::<u32>().unwrap_or(0);
                                    Some(BusEvent::DeleteSurrounding { ic, offset, nchars })
                                }
                                _ => None,
                            };
                            if let Some(ev) = ev {
                                let _ = event_tx.send(ev);
                            }
                        }
                        _ => {}
                    }
                }
            });

            tokio::time::timeout(Duration::from_secs(5), ready_rx)
                .await
                .expect("GDBus bridge timed out waiting for READY")
                .expect("GDBus bridge exited before READY");

            Self {
                child,
                stdin,
                reply_rx,
                next_id: 1,
            }
        }

        async fn call(&mut self, cmd: &str) -> Result<String, String> {
            let id = self.next_id;
            self.next_id += 1;
            writeln!(self.stdin, "{id}\t{cmd}").expect("write bridge command");
            self.stdin.flush().expect("flush bridge command");
            loop {
                let (rid, res) = tokio::time::timeout(Duration::from_secs(5), self.reply_rx.recv())
                    .await
                    .expect("GDBus bridge reply timeout")
                    .expect("GDBus bridge closed unexpectedly");
                if rid == id {
                    return res;
                }
            }
        }

        async fn create_ic(&mut self, client_name: &str) -> String {
            self.call(&format!("CREATE\t{client_name}"))
                .await
                .expect("CreateInputContext")
        }

        async fn set_capabilities(&mut self, ic: &str, caps: u32) {
            self.call(&format!("CAPS\t{ic}\t{caps}"))
                .await
                .expect("SetCapabilities");
        }

        async fn focus_in(&mut self, ic: &str) {
            self.call(&format!("FOCUS_IN\t{ic}"))
                .await
                .expect("FocusIn");
        }

        async fn focus_out(&mut self, ic: &str) {
            self.call(&format!("FOCUS_OUT\t{ic}"))
                .await
                .expect("FocusOut");
        }

        async fn set_content_type(&mut self, ic: &str, purpose: u32, hints: u32) {
            self.call(&format!("CONTENT_TYPE\t{ic}\t{purpose}\t{hints}"))
                .await
                .expect("SetContentType");
        }

        async fn set_surrounding_text(
            &mut self,
            ic: &str,
            text: &str,
            cursor_pos: u32,
            anchor_pos: u32,
        ) {
            self.call(&format!(
                "SURROUNDING\t{ic}\t{}\t{cursor_pos}\t{anchor_pos}",
                esc_field(text)
            ))
            .await
            .expect("SetSurroundingText");
        }

        async fn tap_key(&mut self, ic: &str, keyval: u32, keycode: u32, state: u32) -> bool {
            let handled = self
                .call(&format!("KEY\t{ic}\t{keyval}\t{keycode}\t{state}"))
                .await
                .expect("ProcessKeyEvent press")
                == "1";
            let _ = self
                .call(&format!(
                    "KEY\t{ic}\t{keyval}\t{keycode}\t{}",
                    state | IBUS_RELEASE_MASK
                ))
                .await;
            handled
        }
    }

    impl Drop for GdbusIcBridge {
        fn drop(&mut self) {
            let _ = writeln!(self.stdin, "0\tQUIT");
            let _ = self.stdin.flush();
            let _ = self.child.kill();
            let _ = self.child.wait();
        }
    }

    async fn wait_event<F, T>(
        rx: &mut mpsc::UnboundedReceiver<BusEvent>,
        timeout: Duration,
        daemon: &PrivateIbusDaemon,
        mut pred: F,
    ) -> T
    where
        F: FnMut(&BusEvent) -> Option<T>,
    {
        let deadline = tokio::time::Instant::now() + timeout;
        let mut seen = Vec::new();
        loop {
            let rem = deadline.saturating_duration_since(tokio::time::Instant::now());
            if rem.is_zero() {
                panic!(
                    "timed out waiting for Level 3 event; seen={seen:?}\n{}",
                    daemon.dump_logs()
                );
            }
            match tokio::time::timeout(rem, rx.recv()).await {
                Ok(Some(ev)) => {
                    if let Some(found) = pred(&ev) {
                        return found;
                    }
                    seen.push(ev);
                }
                Ok(None) => panic!("event channel closed; seen={seen:?}"),
                Err(_) => panic!(
                    "timed out waiting for Level 3 event; seen={seen:?}\n{}",
                    daemon.dump_logs()
                ),
            }
        }
    }

    fn drain_events(rx: &mut mpsc::UnboundedReceiver<BusEvent>) {
        while rx.try_recv().is_ok() {}
    }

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
            '1' => 2,
            '2' => 3,
            _ => 0,
        }
    }

    fn repo_ime_assets_dir() -> PathBuf {
        PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../app/src/main/assets/ime")
            .canonicalize()
            .expect("shipped ime assets directory exists")
    }

    #[tokio::test(flavor = "current_thread")]
    async fn level3_real_ibus_daemon_with_real_engine() {
        let Some(ibus_root) = find_ibus_root() else {
            eprintln!(
                "SKIPPED level3_real_ibus_daemon_with_real_engine: ibus-daemon not unpacked at {DEFAULT_IBUS_ROOT}"
            );
            return;
        };
        if !has_python_gio() {
            eprintln!(
                "SKIPPED level3_real_ibus_daemon_with_real_engine: python3 gi.repository.Gio unavailable"
            );
            return;
        }

        let data_dir = repo_ime_assets_dir();
        let extra_args = format!("--data-dir \"{}\"", data_dir.display());
        let daemon = PrivateIbusDaemon::start(&ibus_root, &extra_args);
        let conn = zbus::connection::Builder::address(daemon.address.as_str())
            .expect("valid ibus address")
            .build()
            .await
            .expect("connect to real ibus-daemon");

        let (event_tx, mut event_rx) = mpsc::unbounded_channel::<BusEvent>();

        conn.object_server()
            .at(
                "/org/freedesktop/IBus/Panel",
                TestPanel {
                    event_tx: event_tx.clone(),
                },
            )
            .await
            .expect("export test panel");
        conn.request_name("org.freedesktop.IBus.Panel")
            .await
            .expect("acquire panel name");

        conn.call_method(
            Some(IBUS_SERVICE_IBUS),
            IBUS_PATH_IBUS,
            Some(IBUS_SERVICE_IBUS),
            "SetGlobalEngine",
            &("akshar-ne",),
        )
        .await
        .unwrap_or_else(|e| panic!("SetGlobalEngine failed: {e}\n{}", daemon.dump_logs()));

        let app_caps = IBUS_CAP_PREEDIT_TEXT | IBUS_CAP_FOCUS | IBUS_CAP_SURROUNDING_TEXT;
        let mut bridge = GdbusIcBridge::start(&daemon.address, event_tx).await;
        let ic1 = bridge.create_ic("akshar-l3-real1").await;
        let ic2 = bridge.create_ic("akshar-l3-real2").await;
        bridge.set_capabilities(&ic1, app_caps).await;
        bridge.set_capabilities(&ic2, app_caps).await;

        // 1. Real Nepali word "namaste" -> inline preedit, aux Roman, lookup list, Space commit "नमस्ते ".
        bridge.focus_in(&ic1).await;
        drain_events(&mut event_rx);
        for ch in "namaste".chars() {
            assert!(
                bridge
                    .tap_key(&ic1, u32::from(ch), evdev_ascii(ch), 0)
                    .await
            );
        }

        let mut saw_preedit = false;
        let mut saw_aux = false;
        let mut saw_lookup = false;
        let deadline = tokio::time::Instant::now() + Duration::from_secs(5);
        while !(saw_preedit && saw_aux && saw_lookup) {
            let rem = deadline.saturating_duration_since(tokio::time::Instant::now());
            assert!(
                !rem.is_zero(),
                "missing real-engine signals: preedit={saw_preedit} aux={saw_aux} lookup={saw_lookup}\n{}",
                daemon.dump_logs()
            );
            if let Ok(Some(ev)) = tokio::time::timeout(rem, event_rx.recv()).await {
                match ev {
                    BusEvent::UpdatePreedit {
                        ic,
                        text,
                        visible: true,
                    } if ic == ic1 && text == "नमस्ते" => {
                        saw_preedit = true;
                    }
                    BusEvent::UpdateAuxiliary {
                        text,
                        visible: true,
                    } if text == "namaste" => {
                        saw_aux = true;
                    }
                    BusEvent::UpdateLookupTable {
                        candidates,
                        visible: true,
                    } if !candidates.is_empty() && candidates[0] == "नमस्ते" => {
                        saw_lookup = true;
                    }
                    _ => {}
                }
            }
        }

        assert!(bridge.tap_key(&ic1, 0x20, 57, 0).await);
        let commit1 = wait_event(
            &mut event_rx,
            Duration::from_secs(4),
            &daemon,
            |ev| match ev {
                BusEvent::CommitText { ic, text } if ic == &ic1 => Some(text.clone()),
                _ => None,
            },
        )
        .await;
        assert_eq!(commit1, "नमस्ते ");

        // 2. Backspace restore via real ibus-daemon surrounding text + Escape keeps Roman verbatim.
        bridge.set_surrounding_text(&ic1, "नमस्ते ", 7, 7).await;
        drain_events(&mut event_rx);
        assert!(bridge.tap_key(&ic1, KEY_BACKSPACE, 14, 0).await);
        let del = wait_event(
            &mut event_rx,
            Duration::from_secs(4),
            &daemon,
            |ev| match ev {
                BusEvent::DeleteSurrounding { ic, offset, nchars } if ic == &ic1 => {
                    Some((*offset, *nchars))
                }
                _ => None,
            },
        )
        .await;
        assert_eq!(del, (-7, 7));

        assert!(bridge.tap_key(&ic1, KEY_ESCAPE, 1, 0).await);
        let esc = wait_event(
            &mut event_rx,
            Duration::from_secs(4),
            &daemon,
            |ev| match ev {
                BusEvent::CommitText { ic, text } if ic == &ic1 => Some(text.clone()),
                _ => None,
            },
        )
        .await;
        assert_eq!(esc, "namaste");

        // 3. Date row + Down + '2' picks the Bikram Sambat date for "aaja".
        drain_events(&mut event_rx);
        for ch in "aaja".chars() {
            assert!(
                bridge
                    .tap_key(&ic1, u32::from(ch), evdev_ascii(ch), 0)
                    .await
            );
        }
        let aaja_rows = wait_event(
            &mut event_rx,
            Duration::from_secs(4),
            &daemon,
            |ev| match ev {
                BusEvent::UpdateLookupTable {
                    candidates,
                    visible: true,
                } if candidates.len() >= 2 && candidates[0] == "आज" => Some(candidates.clone()),
                _ => None,
            },
        )
        .await;
        assert!(aaja_rows[1]
            .chars()
            .any(|c| ('\u{0966}'..='\u{096F}').contains(&c)));
        assert!(bridge.tap_key(&ic1, KEY_DOWN, 108, 0).await);
        assert!(bridge.tap_key(&ic1, u32::from(b'2'), 3, 0).await);
        let picked_date = wait_event(
            &mut event_rx,
            Duration::from_secs(4),
            &daemon,
            |ev| match ev {
                BusEvent::CommitText { ic, text } if ic == &ic1 => Some(text.clone()),
                _ => None,
            },
        )
        .await;
        assert_eq!(picked_date, aaja_rows[1]);

        // 4. Panel CandidateClicked on row 1 of "nepal".
        drain_events(&mut event_rx);
        for ch in "nepal".chars() {
            assert!(
                bridge
                    .tap_key(&ic1, u32::from(ch), evdev_ascii(ch), 0)
                    .await
            );
        }
        let nepal_rows = wait_event(
            &mut event_rx,
            Duration::from_secs(4),
            &daemon,
            |ev| match ev {
                BusEvent::UpdateLookupTable {
                    candidates,
                    visible: true,
                } if candidates.len() >= 2 && candidates[0] == "नेपाल" => {
                    Some(candidates.clone())
                }
                _ => None,
            },
        )
        .await;
        let panel_ref = conn
            .object_server()
            .interface::<_, TestPanel>("/org/freedesktop/IBus/Panel")
            .await
            .expect("panel interface");
        TestPanel::candidate_clicked(panel_ref.signal_emitter(), 1, 1, 0)
            .await
            .expect("emit panel CandidateClicked");
        let click_pick = wait_event(
            &mut event_rx,
            Duration::from_secs(4),
            &daemon,
            |ev| match ev {
                BusEvent::CommitText { ic, text } if ic == &ic1 => Some(text.clone()),
                _ => None,
            },
        )
        .await;
        assert_eq!(click_pick, nepal_rows[1]);

        // 5. Mixed English ("hello", "einstein") vs Nepali-only ("einstein" -> Devanagari).
        drain_events(&mut event_rx);
        for ch in "hello".chars() {
            assert!(
                bridge
                    .tap_key(&ic1, u32::from(ch), evdev_ascii(ch), 0)
                    .await
            );
        }
        assert!(bridge.tap_key(&ic1, 0x20, 57, 0).await);
        let en_commit = wait_event(
            &mut event_rx,
            Duration::from_secs(4),
            &daemon,
            |ev| match ev {
                BusEvent::CommitText { ic, text } if ic == &ic1 => Some(text.clone()),
                _ => None,
            },
        )
        .await;
        assert_eq!(en_commit, "hello ");

        TestPanel::property_activate(
            panel_ref.signal_emitter(),
            PROP_KEY_MODE_ROMANIZED_NEPALI,
            PROP_STATE_CHECKED,
        )
        .await
        .expect("switch to Nepali-only mode");
        drain_events(&mut event_rx);
        for ch in "einstein".chars() {
            assert!(
                bridge
                    .tap_key(&ic1, u32::from(ch), evdev_ascii(ch), 0)
                    .await
            );
        }
        let _ = wait_event(
            &mut event_rx,
            Duration::from_secs(4),
            &daemon,
            |ev| match ev {
                BusEvent::UpdateLookupTable {
                    candidates,
                    visible: true,
                } if !candidates.is_empty()
                    && candidates[0]
                        .chars()
                        .any(|c| ('\u{0900}'..='\u{097F}').contains(&c)) =>
                {
                    Some(())
                }
                _ => None,
            },
        )
        .await;
        assert!(bridge.tap_key(&ic1, 0x20, 57, 0).await);
        let einstein_ne = wait_event(
            &mut event_rx,
            Duration::from_secs(4),
            &daemon,
            |ev| match ev {
                BusEvent::CommitText { ic, text } if ic == &ic1 => Some(text.clone()),
                _ => None,
            },
        )
        .await;
        assert!(einstein_ne
            .chars()
            .any(|c| ('\u{0900}'..='\u{097F}').contains(&c)));

        TestPanel::property_activate(
            panel_ref.signal_emitter(),
            PROP_KEY_MODE_ROMANIZED_MIXED,
            PROP_STATE_CHECKED,
        )
        .await
        .expect("switch back to mixed mode");
        let _ = wait_event(
            &mut event_rx,
            Duration::from_secs(4),
            &daemon,
            |ev| match ev {
                BusEvent::UpdateProperty { key, symbol }
                    if key == PROP_KEY_MODE_MENU && symbol == "ने" =>
                {
                    Some(())
                }
                _ => None,
            },
        )
        .await;

        // 6. Mode-switch shortcut (Ctrl+Alt+Space) + password & private fields + two isolated ICs.
        drain_events(&mut event_rx);
        assert!(
            bridge
                .tap_key(&ic1, 0x20, 57, IBUS_CONTROL_MASK | IBUS_MOD1_MASK)
                .await
        );
        let sym_en = wait_event(
            &mut event_rx,
            Duration::from_secs(4),
            &daemon,
            |ev| match ev {
                BusEvent::UpdateProperty { key, symbol } if key == PROP_KEY_MODE_MENU => {
                    Some(symbol.clone())
                }
                _ => None,
            },
        )
        .await;
        assert_eq!(sym_en, "EN");
        assert!(!bridge.tap_key(&ic1, u32::from(b'a'), 30, 0).await);
        assert!(
            bridge
                .tap_key(&ic1, 0x20, 57, IBUS_CONTROL_MASK | IBUS_MOD1_MASK)
                .await
        );
        let sym_ne = wait_event(
            &mut event_rx,
            Duration::from_secs(4),
            &daemon,
            |ev| match ev {
                BusEvent::UpdateProperty { key, symbol } if key == PROP_KEY_MODE_MENU => {
                    Some(symbol.clone())
                }
                _ => None,
            },
        )
        .await;
        assert_eq!(sym_ne, "ने");

        bridge
            .set_content_type(&ic1, IBUS_INPUT_PURPOSE_PASSWORD, 0)
            .await;
        assert!(!bridge.tap_key(&ic1, u32::from(b'p'), 25, 0).await);

        let learned_path = daemon
            .state_dir()
            .join("personalization")
            .join("learned-v1.tsv");
        let _ = fs::remove_file(&learned_path);
        bridge
            .set_content_type(&ic1, IBUS_INPUT_PURPOSE_FREE_FORM, IBUS_INPUT_HINT_PRIVATE)
            .await;
        drain_events(&mut event_rx);
        for ch in "ghar".chars() {
            assert!(
                bridge
                    .tap_key(&ic1, u32::from(ch), evdev_ascii(ch), 0)
                    .await
            );
        }
        assert!(bridge.tap_key(&ic1, 0x20, 57, 0).await);
        let priv_commit = wait_event(
            &mut event_rx,
            Duration::from_secs(4),
            &daemon,
            |ev| match ev {
                BusEvent::CommitText { ic, text } if ic == &ic1 => Some(text.clone()),
                _ => None,
            },
        )
        .await;
        assert_eq!(priv_commit, "घर ");
        assert!(!learned_path.exists());

        // Switch to IC 2 and verify clean isolation.
        bridge.focus_out(&ic1).await;
        bridge.focus_in(&ic2).await;
        drain_events(&mut event_rx);
        for ch in "nepal".chars() {
            assert!(
                bridge
                    .tap_key(&ic2, u32::from(ch), evdev_ascii(ch), 0)
                    .await
            );
        }
        assert!(bridge.tap_key(&ic2, 0x20, 57, 0).await);
        let ic2_commit = wait_event(
            &mut event_rx,
            Duration::from_secs(4),
            &daemon,
            |ev| match ev {
                BusEvent::CommitText { ic, text } if ic == &ic2 => Some(text.clone()),
                _ => None,
            },
        )
        .await;
        assert_eq!(ic2_commit, "नेपाल ");

        // 7. SIGKILL the real engine process and verify ibus-daemon restarts it cleanly!
        let pids_before = daemon.recorded_engine_pids();
        assert!(!pids_before.is_empty());
        let first_pid = *pids_before.last().unwrap();
        assert!(Command::new("kill")
            .args(["-9", &first_pid.to_string()])
            .status()
            .expect("send SIGKILL")
            .success());
        tokio::time::sleep(Duration::from_millis(250)).await;
        conn.call_method(
            Some(IBUS_SERVICE_IBUS),
            IBUS_PATH_IBUS,
            Some(IBUS_SERVICE_IBUS),
            "SetGlobalEngine",
            &("akshar-ne",),
        )
        .await
        .expect("SetGlobalEngine after SIGKILL");

        let ic3 = bridge.create_ic("akshar-l3-real-restarted").await;
        bridge.set_capabilities(&ic3, app_caps).await;
        bridge.focus_in(&ic3).await;
        drain_events(&mut event_rx);
        for ch in "nepal".chars() {
            assert!(
                bridge
                    .tap_key(&ic3, u32::from(ch), evdev_ascii(ch), 0)
                    .await
            );
        }
        assert!(bridge.tap_key(&ic3, 0x20, 57, 0).await);
        let post_restart = wait_event(
            &mut event_rx,
            Duration::from_secs(5),
            &daemon,
            |ev| match ev {
                BusEvent::CommitText { ic, text } if ic == &ic3 => Some(text.clone()),
                _ => None,
            },
        )
        .await;
        assert_eq!(post_restart, "नेपाल ");
        let pids_after = daemon.recorded_engine_pids();
        assert!(pids_after.len() > pids_before.len());
        assert_ne!(*pids_after.last().unwrap(), first_pid);
    }

    #[cfg(feature = "dev-word-table-engine")]
    #[tokio::test(flavor = "current_thread")]
    async fn level3_real_ibus_daemon_full_end_to_end_scenarios() {
        let Some(ibus_root) = find_ibus_root() else {
            eprintln!(
                "SKIPPED level3_real_ibus_daemon_full_end_to_end_scenarios: ibus-daemon not unpacked at {DEFAULT_IBUS_ROOT}"
            );
            return;
        };
        if !has_python_gio() {
            eprintln!(
                "SKIPPED level3_real_ibus_daemon_full_end_to_end_scenarios: python3 gi.repository.Gio unavailable"
            );
            return;
        }

        let daemon = PrivateIbusDaemon::start(&ibus_root, "--dev-word-table-engine");
        let conn = zbus::connection::Builder::address(daemon.address.as_str())
            .expect("valid ibus address")
            .build()
            .await
            .expect("connect to real ibus-daemon");

        let (event_tx, mut event_rx) = mpsc::unbounded_channel::<BusEvent>();

        // Export a real IBus Panel so ibus-daemon forwards auxiliary text, lookup table,
        // and language-bar property updates to it, and routes Panel signals back to our engine.
        conn.object_server()
            .at(
                "/org/freedesktop/IBus/Panel",
                TestPanel {
                    event_tx: event_tx.clone(),
                },
            )
            .await
            .expect("export test panel");
        conn.request_name("org.freedesktop.IBus.Panel")
            .await
            .expect("acquire panel name");

        // Select akshar-ne globally: real ibus-daemon spawns our binary via akshar.xml!
        conn.call_method(
            Some(IBUS_SERVICE_IBUS),
            IBUS_PATH_IBUS,
            Some(IBUS_SERVICE_IBUS),
            "SetGlobalEngine",
            &("akshar-ne",),
        )
        .await
        .unwrap_or_else(|e| panic!("SetGlobalEngine failed: {e}\n{}", daemon.dump_logs()));

        // Real desktop apps (GTK/Qt) advertise PREEDIT + FOCUS + SURROUNDING so ibus-daemon
        // sends CommitText/Preedit/DeleteSurrounding to the app and lookup/aux/properties to the Panel.
        let app_caps = IBUS_CAP_PREEDIT_TEXT | IBUS_CAP_FOCUS | IBUS_CAP_SURROUNDING_TEXT;

        let mut bridge = GdbusIcBridge::start(&daemon.address, event_tx).await;
        let ic1 = bridge.create_ic("akshar-l3-editor1").await;
        let ic2 = bridge.create_ic("akshar-l3-editor2").await;
        bridge.set_capabilities(&ic1, app_caps).await;
        bridge.set_capabilities(&ic2, app_caps).await;

        // 1. Type Romanized Nepali word "namaste " -> preedit, aux text, 5-row lookup table, commit.
        bridge.focus_in(&ic1).await;
        drain_events(&mut event_rx);
        for ch in "namaste".chars() {
            assert!(
                bridge
                    .tap_key(&ic1, u32::from(ch), evdev_ascii(ch), 0)
                    .await
            );
        }

        let mut saw_preedit = false;
        let mut saw_aux = false;
        let mut saw_lookup = false;
        let deadline = tokio::time::Instant::now() + Duration::from_secs(3);
        while !(saw_preedit && saw_aux && saw_lookup) {
            let rem = deadline.saturating_duration_since(tokio::time::Instant::now());
            assert!(
                !rem.is_zero(),
                "missing signals: preedit={saw_preedit} aux={saw_aux} lookup={saw_lookup}\n{}",
                daemon.dump_logs()
            );
            if let Ok(Some(ev)) = tokio::time::timeout(rem, event_rx.recv()).await {
                match ev {
                    BusEvent::UpdatePreedit {
                        ic,
                        text,
                        visible: true,
                    } if ic == ic1 && text == "नमस्ते" => {
                        saw_preedit = true;
                    }
                    BusEvent::UpdateAuxiliary {
                        text,
                        visible: true,
                    } if text == "namaste" => {
                        saw_aux = true;
                    }
                    BusEvent::UpdateLookupTable {
                        candidates,
                        visible: true,
                    } if candidates.len() == 5
                        && candidates[0] == "नमस्ते"
                        && candidates[1] == "नमस्कार" =>
                    {
                        saw_lookup = true;
                    }
                    _ => {}
                }
            }
        }

        assert!(bridge.tap_key(&ic1, 0x20, 57, 0).await);
        let commit1 = wait_event(
            &mut event_rx,
            Duration::from_secs(3),
            &daemon,
            |ev| match ev {
                BusEvent::CommitText { ic, text } if ic == &ic1 => Some(text.clone()),
                _ => None,
            },
        )
        .await;
        assert_eq!(commit1, "नमस्ते ");

        // 2. Backspace restore via real ibus-daemon SetSurroundingText + DeleteSurroundingText.
        bridge.set_surrounding_text(&ic1, "नमस्ते ", 7, 7).await;
        drain_events(&mut event_rx);
        assert!(bridge.tap_key(&ic1, KEY_BACKSPACE, 14, 0).await);
        let del = wait_event(
            &mut event_rx,
            Duration::from_secs(3),
            &daemon,
            |ev| match ev {
                BusEvent::DeleteSurrounding { ic, offset, nchars } if ic == &ic1 => {
                    Some((*offset, *nchars))
                }
                _ => None,
            },
        )
        .await;
        assert_eq!(del, (-7, 7));

        // Escape keeps Roman letters verbatim.
        assert!(bridge.tap_key(&ic1, KEY_ESCAPE, 1, 0).await);
        let esc = wait_event(
            &mut event_rx,
            Duration::from_secs(3),
            &daemon,
            |ev| match ev {
                BusEvent::CommitText { ic, text } if ic == &ic1 => Some(text.clone()),
                _ => None,
            },
        )
        .await;
        assert_eq!(esc, "namaste");

        // 3. Using the lookup list: Down + digit '2', AND real Panel CandidateClicked(1).
        drain_events(&mut event_rx);
        for ch in "pani".chars() {
            assert!(
                bridge
                    .tap_key(&ic1, u32::from(ch), evdev_ascii(ch), 0)
                    .await
            );
        }
        let _ = wait_event(
            &mut event_rx,
            Duration::from_secs(3),
            &daemon,
            |ev| match ev {
                BusEvent::UpdateLookupTable {
                    candidates,
                    visible: true,
                } if candidates.len() == 5 && candidates[0] == "पानी" => Some(()),
                _ => None,
            },
        )
        .await;
        assert!(bridge.tap_key(&ic1, KEY_DOWN, 108, 0).await);
        assert!(bridge.tap_key(&ic1, u32::from(b'2'), 3, 0).await);
        let list_pick = wait_event(
            &mut event_rx,
            Duration::from_secs(3),
            &daemon,
            |ev| match ev {
                BusEvent::CommitText { ic, text } if ic == &ic1 => Some(text.clone()),
                _ => None,
            },
        )
        .await;
        assert_eq!(list_pick, "पनि");

        // Panel mouse click on row 1 ("नेपाली" for "nepal").
        drain_events(&mut event_rx);
        for ch in "nepal".chars() {
            assert!(
                bridge
                    .tap_key(&ic1, u32::from(ch), evdev_ascii(ch), 0)
                    .await
            );
        }
        let _ = wait_event(
            &mut event_rx,
            Duration::from_secs(3),
            &daemon,
            |ev| match ev {
                BusEvent::UpdateLookupTable {
                    candidates,
                    visible: true,
                } if candidates.len() == 5 && candidates[0] == "नेपाल" => Some(()),
                _ => None,
            },
        )
        .await;
        let panel_ref = conn
            .object_server()
            .interface::<_, TestPanel>("/org/freedesktop/IBus/Panel")
            .await
            .expect("panel interface");
        TestPanel::candidate_clicked(panel_ref.signal_emitter(), 1, 1, 0)
            .await
            .expect("emit panel CandidateClicked");
        let click_pick = wait_event(
            &mut event_rx,
            Duration::from_secs(3),
            &daemon,
            |ev| match ev {
                BusEvent::CommitText { ic, text } if ic == &ic1 => Some(text.clone()),
                _ => None,
            },
        )
        .await;
        assert_eq!(click_pick, "नेपाली");

        // Mixed English word stays English.
        drain_events(&mut event_rx);
        for ch in "hello".chars() {
            assert!(
                bridge
                    .tap_key(&ic1, u32::from(ch), evdev_ascii(ch), 0)
                    .await
            );
        }
        assert!(bridge.tap_key(&ic1, 0x20, 57, 0).await);
        let en_commit = wait_event(
            &mut event_rx,
            Duration::from_secs(3),
            &daemon,
            |ev| match ev {
                BusEvent::CommitText { ic, text } if ic == &ic1 => Some(text.clone()),
                _ => None,
            },
        )
        .await;
        assert_eq!(en_commit, "hello ");

        // 4. Shortcuts and language-bar PropertyActivate.
        drain_events(&mut event_rx);
        assert!(
            bridge
                .tap_key(&ic1, 0x20, 57, IBUS_CONTROL_MASK | IBUS_MOD1_MASK)
                .await
        );
        let sym_en = wait_event(
            &mut event_rx,
            Duration::from_secs(3),
            &daemon,
            |ev| match ev {
                BusEvent::UpdateProperty { key, symbol } if key == PROP_KEY_MODE_MENU => {
                    Some(symbol.clone())
                }
                _ => None,
            },
        )
        .await;
        assert_eq!(sym_en, "EN");
        assert!(!bridge.tap_key(&ic1, u32::from(b'a'), 30, 0).await);

        // Switch back via language-bar Panel PropertyActivate signal!
        TestPanel::property_activate(
            panel_ref.signal_emitter(),
            PROP_KEY_MODE_ROMANIZED_MIXED,
            PROP_STATE_CHECKED,
        )
        .await
        .expect("emit panel PropertyActivate");
        let sym_ne = wait_event(
            &mut event_rx,
            Duration::from_secs(3),
            &daemon,
            |ev| match ev {
                BusEvent::UpdateProperty { key, symbol } if key == PROP_KEY_MODE_MENU => {
                    Some(symbol.clone())
                }
                _ => None,
            },
        )
        .await;
        assert_eq!(sym_ne, "ने");

        // Also switch to English via Panel PropertyActivate and back via shortcut.
        TestPanel::property_activate(
            panel_ref.signal_emitter(),
            PROP_KEY_MODE_ENGLISH,
            PROP_STATE_CHECKED,
        )
        .await
        .expect("emit panel PropertyActivate English");
        let sym_en2 = wait_event(
            &mut event_rx,
            Duration::from_secs(3),
            &daemon,
            |ev| match ev {
                BusEvent::UpdateProperty { key, symbol } if key == PROP_KEY_MODE_MENU => {
                    Some(symbol.clone())
                }
                _ => None,
            },
        )
        .await;
        assert_eq!(sym_en2, "EN");
        assert!(
            bridge
                .tap_key(&ic1, 0x20, 57, IBUS_CONTROL_MASK | IBUS_MOD1_MASK)
                .await
        );
        let sym_ne2 = wait_event(
            &mut event_rx,
            Duration::from_secs(3),
            &daemon,
            |ev| match ev {
                BusEvent::UpdateProperty { key, symbol } if key == PROP_KEY_MODE_MENU => {
                    Some(symbol.clone())
                }
                _ => None,
            },
        )
        .await;
        assert_eq!(sym_ne2, "ने");

        // 5. Password field passes through completely; private hint types without learning.
        bridge
            .set_content_type(&ic1, IBUS_INPUT_PURPOSE_PASSWORD, 0)
            .await;
        assert!(!bridge.tap_key(&ic1, u32::from(b'p'), 25, 0).await);
        assert!(!bridge.tap_key(&ic1, u32::from(b'w'), 17, 0).await);

        let learned_path = daemon
            .state_dir()
            .join("personalization")
            .join("learned-v1.tsv");
        let _ = fs::remove_file(&learned_path);
        bridge
            .set_content_type(&ic1, IBUS_INPUT_PURPOSE_FREE_FORM, IBUS_INPUT_HINT_PRIVATE)
            .await;
        drain_events(&mut event_rx);
        for ch in "ma".chars() {
            assert!(
                bridge
                    .tap_key(&ic1, u32::from(ch), evdev_ascii(ch), 0)
                    .await
            );
        }
        assert!(bridge.tap_key(&ic1, 0x20, 57, 0).await);
        let priv_commit = wait_event(
            &mut event_rx,
            Duration::from_secs(3),
            &daemon,
            |ev| match ev {
                BusEvent::CommitText { ic, text } if ic == &ic1 => Some(text.clone()),
                _ => None,
            },
        )
        .await;
        assert_eq!(priv_commit, "म ");
        assert!(
            !learned_path.exists(),
            "private hint must not write a learning file"
        );
        bridge
            .set_content_type(&ic1, IBUS_INPUT_PURPOSE_FREE_FORM, 0)
            .await;

        // 6. Two contexts at once: compose in IC 1, switch to IC 2 (password then prose),
        //    and return to IC 1 with zero state leakage between contexts.
        drain_events(&mut event_rx);
        assert!(bridge.tap_key(&ic1, u32::from(b'k'), 37, 0).await);
        assert!(bridge.tap_key(&ic1, u32::from(b'a'), 30, 0).await);
        bridge.focus_out(&ic1).await;

        bridge
            .set_content_type(&ic2, IBUS_INPUT_PURPOSE_PASSWORD, 0)
            .await;
        bridge.focus_in(&ic2).await;
        assert!(
            !bridge.tap_key(&ic2, u32::from(b's'), 31, 0).await,
            "IC 2 password context must remain completely silent"
        );

        bridge
            .set_content_type(&ic2, IBUS_INPUT_PURPOSE_FREE_FORM, 0)
            .await;
        drain_events(&mut event_rx);
        for ch in "ho".chars() {
            assert!(
                bridge
                    .tap_key(&ic2, u32::from(ch), evdev_ascii(ch), 0)
                    .await
            );
        }
        assert!(bridge.tap_key(&ic2, 0x20, 57, 0).await);
        let ic2_commit = wait_event(
            &mut event_rx,
            Duration::from_secs(3),
            &daemon,
            |ev| match ev {
                BusEvent::CommitText { ic, text } if ic == &ic2 => Some(text.clone()),
                _ => None,
            },
        )
        .await;
        assert_eq!(ic2_commit, "हो ");
        bridge.focus_out(&ic2).await;

        bridge.focus_in(&ic1).await;
        drain_events(&mut event_rx);
        for ch in "ghar".chars() {
            assert!(
                bridge
                    .tap_key(&ic1, u32::from(ch), evdev_ascii(ch), 0)
                    .await
            );
        }
        assert!(bridge.tap_key(&ic1, 0x20, 57, 0).await);
        let ic1_after = wait_event(
            &mut event_rx,
            Duration::from_secs(3),
            &daemon,
            |ev| match ev {
                BusEvent::CommitText { ic, text } if ic == &ic1 => Some(text.clone()),
                _ => None,
            },
        )
        .await;
        assert_eq!(ic1_after, "घर ");

        // 7. Kill engine process with SIGKILL and verify ibus-daemon restarts it cleanly!
        let pids_before = daemon.recorded_engine_pids();
        assert!(
            !pids_before.is_empty(),
            "expected ibus-daemon to have spawned ibus-engine-akshar\n{}",
            daemon.dump_logs()
        );
        let first_pid = *pids_before.last().unwrap();
        let kill_status = Command::new("kill")
            .args(["-9", &first_pid.to_string()])
            .status()
            .expect("send SIGKILL to engine");
        assert!(kill_status.success());

        tokio::time::sleep(Duration::from_millis(250)).await;
        conn.call_method(
            Some(IBUS_SERVICE_IBUS),
            IBUS_PATH_IBUS,
            Some(IBUS_SERVICE_IBUS),
            "SetGlobalEngine",
            &("akshar-ne",),
        )
        .await
        .unwrap_or_else(|e| {
            panic!(
                "SetGlobalEngine after kill failed: {e}\n{}",
                daemon.dump_logs()
            )
        });

        let ic3 = bridge.create_ic("akshar-l3-after-restart").await;
        bridge.set_capabilities(&ic3, app_caps).await;
        bridge.focus_in(&ic3).await;
        drain_events(&mut event_rx);

        for ch in "nepal".chars() {
            assert!(
                bridge
                    .tap_key(&ic3, u32::from(ch), evdev_ascii(ch), 0)
                    .await
            );
        }
        assert!(bridge.tap_key(&ic3, 0x20, 57, 0).await);
        let post_restart = wait_event(
            &mut event_rx,
            Duration::from_secs(3),
            &daemon,
            |ev| match ev {
                BusEvent::CommitText { ic, text } if ic == &ic3 => Some(text.clone()),
                _ => None,
            },
        )
        .await;
        assert_eq!(post_restart, "नेपाल ");

        let pids_after = daemon.recorded_engine_pids();
        assert!(
            pids_after.len() > pids_before.len(),
            "expected a fresh restarted engine PID; before={pids_before:?}, after={pids_after:?}"
        );
        assert_ne!(*pids_after.last().unwrap(), first_pid);
    }
}
