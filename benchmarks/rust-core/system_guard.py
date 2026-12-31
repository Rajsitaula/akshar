#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
# http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

"""Machine health, load, thermal, throttling, and CPU-pinning guard.

Inspects Linux host state before and after benchmark runs so noisy, loaded, or
thermally throttled runs are either refused (default) or explicitly flagged as
provisional (--allow-provisional). Pure Python 3 standard library.
"""

from __future__ import annotations

import os
import pathlib
import platform
import shutil
import subprocess
import time
from typing import Any, Dict, List, Optional, Sequence, Tuple


class MachineLoadedError(RuntimeError):
    """Raised when the host exceeds load, temperature, or throttling limits."""

    def __init__(self, reasons: Sequence[str], snapshot: Dict[str, Any]) -> None:
        self.reasons = list(reasons)
        self.snapshot = snapshot
        super().__init__("Machine is not idle/healthy for official benchmarking: " + "; ".join(reasons))


def _read_text(path: pathlib.Path) -> Optional[str]:
    try:
        return path.read_text(encoding="utf-8").strip()
    except OSError:
        return None


def _read_proc_stat_cpu() -> Tuple[int, int, int]:
    """Return (total_ticks, idle_ticks, procs_running) from /proc/stat."""
    text = _read_text(pathlib.Path("/proc/stat"))
    if not text:
        return 0, 0, -1
    total = 0
    idle = 0
    procs_running = -1
    for line in text.splitlines():
        if line.startswith("cpu "):
            parts = [int(x) for x in line.split()[1:]]
            total = sum(parts)
            # idle + iowait are fields 3 and 4 (0-indexed)
            idle = parts[3] + (parts[4] if len(parts) > 4 else 0)
        elif line.startswith("procs_running "):
            try:
                procs_running = int(line.split()[1])
            except (IndexError, ValueError):
                procs_running = -1
    return total, idle, procs_running


def sample_cpu_busy_pct(sample_seconds: float = 0.35) -> Tuple[Optional[float], int]:
    """Sample aggregate CPU busy percentage across all cores over a short window."""
    t0, i0, _ = _read_proc_stat_cpu()
    if t0 == 0:
        return None, -1
    time.sleep(sample_seconds)
    t1, i1, procs_running = _read_proc_stat_cpu()
    dt = t1 - t0
    di = i1 - i0
    if dt <= 0:
        return None, procs_running
    busy = max(0.0, min(100.0, (1.0 - di / float(dt)) * 100.0))
    return round(busy, 2), procs_running


def read_cpu_temp_c() -> Optional[float]:
    """Read primary CPU thermal zone temperature in degrees Celsius."""
    for zone in sorted(pathlib.Path("/sys/class/thermal").glob("thermal_zone*")):
        ztype = (_read_text(zone / "type") or "").lower()
        raw = _read_text(zone / "temp")
        if raw and ("cpu" in ztype or zone.name == "thermal_zone0"):
            try:
                return round(int(raw) / 1000.0, 2)
            except ValueError:
                continue
    return None


def read_cpufreq_info(core: int) -> Dict[str, Any]:
    """Read Linux cpufreq scaling state for a core."""
    base = pathlib.Path(f"/sys/devices/system/cpu/cpu{core}/cpufreq")
    if not base.is_dir():
        return {
            "available": False,
            "governor": None,
            "cur_khz": None,
            "scaling_max_khz": None,
            "cpuinfo_max_khz": None,
            "ceiling_throttled": False,
        }

    def read_int(name: str) -> Optional[int]:
        raw = _read_text(base / name)
        if raw is None:
            return None
        try:
            return int(raw)
        except ValueError:
            return None

    cur = read_int("scaling_cur_freq")
    smax = read_int("scaling_max_freq")
    cmax = read_int("cpuinfo_max_freq")
    gov = _read_text(base / "scaling_governor")
    # Kernel thermal/power capping lowers scaling_max_freq below cpuinfo_max_freq.
    ceiling_throttled = bool(smax is not None and cmax is not None and cmax > 0 and smax < int(cmax * 0.95))
    return {
        "available": True,
        "governor": gov,
        "cur_khz": cur,
        "scaling_max_khz": smax,
        "cpuinfo_max_khz": cmax,
        "ceiling_throttled": ceiling_throttled,
    }


def read_vcgencmd_throttled() -> Dict[str, Any]:
    """Query Raspberry Pi firmware throttling flags when accessible."""
    exe = shutil.which("vcgencmd")
    if not exe:
        return {"available": False, "raw": None, "currently_throttled": None, "reason": "vcgencmd not installed"}
    try:
        res = subprocess.run(
            [exe, "get_throttled"],
            capture_output=True,
            text=True,
            timeout=2.0,
            check=False,
        )
        out = res.stdout.strip()
        if res.returncode != 0 or "throttled=" not in out:
            err = (res.stderr or out).strip().splitlines()[0] if (res.stderr or out).strip() else "failed"
            return {"available": False, "raw": None, "currently_throttled": None, "reason": err}
        hex_str = out.split("throttled=", 1)[1].strip()
        bits = int(hex_str, 16)
        # Low nibble bits 0..3 represent active under-voltage, freq cap, throttling, soft temp limit.
        active = bool(bits & 0xF)
        return {
            "available": True,
            "raw": hex_str,
            "bits": bits,
            "currently_throttled": active,
            "historical_flags": bool(bits & 0xF0000),
        }
    except Exception as exc:
        return {"available": False, "raw": None, "currently_throttled": None, "reason": str(exc)}


def read_cpu_model() -> str:
    txt = _read_text(pathlib.Path("/proc/cpuinfo")) or ""
    for prefix in ("Model", "model name", "Hardware"):
        for line in txt.splitlines():
            if line.startswith(prefix) and ":" in line:
                val = line.split(":", 1)[1].strip()
                if val:
                    return val
    return platform.processor() or platform.machine()


def read_mem_total_mb() -> Optional[int]:
    txt = _read_text(pathlib.Path("/proc/meminfo")) or ""
    for line in txt.splitlines():
        if line.startswith("MemTotal:"):
            parts = line.split()
            if len(parts) >= 2 and parts[1].isdigit():
                return int(parts[1]) // 1024
    return None


def capture_system_snapshot(pin_core: int = 2, sample_cpu: bool = True) -> Dict[str, Any]:
    """Capture a point-in-time snapshot of hardware, load, temperature, and throttling."""
    load1, load5, load15 = os.getloadavg()
    cpu_busy_pct, procs_running = sample_cpu_busy_pct() if sample_cpu else (None, -1)
    return {
        "captured_at_utc": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "machine": {
            "hostname": platform.node(),
            "os": platform.system(),
            "kernel": platform.release(),
            "arch": platform.machine(),
            "cpu_model": read_cpu_model(),
            "cpu_count": os.cpu_count() or 1,
            "mem_total_mb": read_mem_total_mb(),
            "pin_core": pin_core,
        },
        "loadavg": {
            "load1": round(load1, 2),
            "load5": round(load5, 2),
            "load15": round(load15, 2),
        },
        "cpu_busy_pct": cpu_busy_pct,
        "procs_running": procs_running,
        "cpu_temp_c": read_cpu_temp_c(),
        "cpufreq": read_cpufreq_info(pin_core),
        "vcgencmd": read_vcgencmd_throttled(),
    }


def evaluate_health(
    snapshot: Dict[str, Any],
    *,
    max_load1: float = 0.75,
    max_cpu_busy_pct: float = 15.0,
    max_temp_c: float = 75.0,
) -> Tuple[bool, List[str]]:
    """Evaluate whether a host snapshot is clean enough for non-provisional reporting."""
    reasons: List[str] = []
    load1 = snapshot.get("loadavg", {}).get("load1")
    if isinstance(load1, (int, float)) and load1 > max_load1:
        reasons.append(f"1m load average {load1:.2f} > limit {max_load1:.2f}")

    busy = snapshot.get("cpu_busy_pct")
    if isinstance(busy, (int, float)) and busy > max_cpu_busy_pct:
        reasons.append(f"sampled CPU busy {busy:.1f}% > limit {max_cpu_busy_pct:.1f}%")

    temp = snapshot.get("cpu_temp_c")
    if isinstance(temp, (int, float)) and temp > max_temp_c:
        reasons.append(f"CPU temperature {temp:.1f} C > limit {max_temp_c:.1f} C")

    cpufreq = snapshot.get("cpufreq", {})
    if cpufreq.get("ceiling_throttled"):
        reasons.append(
            f"cpufreq ceiling throttled (scaling_max={cpufreq.get('scaling_max_khz')} kHz < "
            f"cpuinfo_max={cpufreq.get('cpuinfo_max_khz')} kHz)"
        )

    vcg = snapshot.get("vcgencmd", {})
    if vcg.get("available") and vcg.get("currently_throttled"):
        reasons.append(f"firmware throttling active (vcgencmd={vcg.get('raw')})")

    return len(reasons) == 0, reasons


def check_or_refuse(
    pin_core: int = 2,
    allow_provisional: bool = False,
    max_load1: float = 0.75,
    max_cpu_busy_pct: float = 15.0,
    max_temp_c: float = 75.0,
) -> Dict[str, Any]:
    """Check host state; refuse if unhealthy unless allow_provisional is explicitly enabled."""
    snap = capture_system_snapshot(pin_core=pin_core, sample_cpu=True)
    ok, reasons = evaluate_health(
        snap,
        max_load1=max_load1,
        max_cpu_busy_pct=max_cpu_busy_pct,
        max_temp_c=max_temp_c,
    )
    if not ok and not allow_provisional:
        raise MachineLoadedError(reasons, snap)
    return {
        "healthy": ok,
        "provisional": not ok,
        "provisional_reasons": reasons,
        "snapshot": snap,
    }


def pinned_command(cmd: Sequence[str], pin_core: Optional[int]) -> List[str]:
    """Prefix command with `taskset -c <core>` when pinning is requested and supported."""
    if pin_core is None:
        return list(cmd)
    taskset = shutil.which("taskset")
    if not taskset:
        return list(cmd)
    return [taskset, "-c", str(pin_core), *cmd]


def main() -> int:
    import argparse
    import json
    import sys

    parser = argparse.ArgumentParser(description="Inspect host load, thermal, and throttling state.")
    parser.add_argument("--pin-core", type=int, default=2)
    parser.add_argument("--allow-provisional", action="store_true")
    parser.add_argument("--max-load1", type=float, default=0.75)
    parser.add_argument("--max-cpu-busy", type=float, default=15.0)
    parser.add_argument("--max-temp-c", type=float, default=75.0)
    args = parser.parse_args()

    try:
        status = check_or_refuse(
            pin_core=args.pin_core,
            allow_provisional=args.allow_provisional,
            max_load1=args.max_load1,
            max_cpu_busy_pct=args.max_cpu_busy,
            max_temp_c=args.max_temp_c,
        )
    except MachineLoadedError as exc:
        print(f"REFUSED: {exc}", file=sys.stderr)
        print(json.dumps({"healthy": False, "reasons": exc.reasons, "snapshot": exc.snapshot}, indent=2))
        return 3
    print(json.dumps(status, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
