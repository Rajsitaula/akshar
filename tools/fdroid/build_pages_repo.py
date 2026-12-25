#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Builds the self-hosted Akshar F-Droid repository for GitHub Pages.

Downloads permanently signed Strict Offline Edition release APKs
(`org.projectakshar.keyboard`; `akshar-<tag>-offline.apk` from v0.9.0-alpha.1,
`akshar-<tag>-offline-release.apk` in older releases) from official
GitHub Releases, verifies every APK's SHA-256 checksum, manifest permissions
(zero INTERNET, zero RECORD_AUDIO), and developer signing certificate, runs
official `fdroidserver` (`fdroid update`) with a dedicated repository signing
keystore, and emits a static GitHub Pages bundle with a verified QR code and
Alpha/Beta/Stable channel labels.
"""

from __future__ import annotations

import argparse
import hashlib
import html
import json
import os
import re
import shutil
import subprocess
import sys
import urllib.request
from pathlib import Path
from typing import Any, Dict, List, Optional, Sequence, Tuple

REPO_OWNER = "Rajsitaula"
REPO_NAME = "akshar"
APP_ID = "org.projectakshar.keyboard"
DEFAULT_REPO_URL = "https://rajsitaula.github.io/akshar/fdroid/repo"
# The Strict Offline asset of a release, under both naming schemes:
#   akshar-v0.9.0-alpha.1-offline.apk          (from v0.9.0-alpha.1)
#   akshar-v0.8.0-alpha.1-offline-release.apk  (releases up to v0.8.0-alpha.1)
# Never the other editions (`-offline-complete.apk`, `-full.apk`) and never a debug
# fallback (`-offline-debug.apk`). The APK itself is checked again after download:
# a file with INTERNET or RECORD_AUDIO is refused whatever its name.
OFFLINE_RELEASE_APK_RE = re.compile(
    r"^akshar-v([0-9]+\.[0-9]+\.[0-9]+(?:-[a-z0-9.]+)?)-offline(?:-release)?\.apk$"
)
EXPECTED_SIGNING_CERT_SHA256 = (
    "98:98:BF:72:25:C7:66:E4:CC:0A:8E:6E:E5:55:7B:43:E8:6A:56:4C:46:92:10:F8:5F:DC:2E:2F:27:1B:7D:B9"
)


def classify_release_channel(version_name: str) -> str:
    lower = version_name.lower()
    if "alpha" in lower:
        return "Alpha"
    if "beta" in lower or "rc" in lower:
        return "Beta"
    return "Stable"


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest()


def parse_sha256sums(text: str) -> Dict[str, str]:
    out: Dict[str, str] = {}
    for line in text.splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        parts = line.split()
        if len(parts) >= 2 and re.fullmatch(r"[0-9a-fA-F]{64}", parts[0]):
            fname = parts[1].lstrip("*")
            out[fname] = parts[0].lower()
    return out


def github_api_json(url: str, token: Optional[str]) -> Any:
    headers = {
        "Accept": "application/vnd.github+json",
        "User-Agent": "akshar-fdroid-repo-builder/1.0",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode("utf-8"))


def download_file(url: str, dest: Path, token: Optional[str] = None) -> None:
    headers = {"User-Agent": "akshar-fdroid-repo-builder/1.0"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(req, timeout=60) as resp, dest.open("wb") as out:
        shutil.copyfileobj(resp, out)


def extract_signer_cert_sha256(sig_out: str) -> Optional[str]:
    """Extracts the primary signer certificate SHA-256 hex digest from apksigner output."""
    m = re.search(r"certificate\s+SHA-256\s+digest:\s*([0-9a-fA-F:]{64,95})", sig_out, re.IGNORECASE)
    if not m:
        return None
    clean = m.group(1).replace(":", "").lower()
    return clean if len(clean) == 64 else None


def extract_keytool_sha256(keytool_out: str) -> Optional[str]:
    """Extracts the SHA-256 certificate fingerprint (64 uppercase hex chars) from keytool -list -v."""
    m = re.search(r"SHA-?256:\s*([0-9A-Fa-f:]{95})", keytool_out, re.IGNORECASE)
    if not m:
        return None
    clean = m.group(1).replace(":", "").upper()
    return clean if len(clean) == 64 else None


def verify_apk_permissions_and_signing(apk_path: Path, aapt2_bin: str, apksigner_bin: str, expected_cert_sha256: str) -> None:
    badging = subprocess.check_output([aapt2_bin, "dump", "badging", str(apk_path)], text=True, stderr=subprocess.STDOUT)
    if f"package: name='{APP_ID}'" not in badging:
        raise RuntimeError(f"{apk_path.name}: package ID mismatch (expected {APP_ID})")

    perms = subprocess.check_output([aapt2_bin, "dump", "permissions", str(apk_path)], text=True, stderr=subprocess.STDOUT)
    for forbidden in ("android.permission.INTERNET", "android.permission.RECORD_AUDIO"):
        if forbidden in perms:
            raise RuntimeError(f"{apk_path.name}: forbidden permission detected in Strict Offline APK: {forbidden}")

    sig_out = subprocess.check_output(
        [apksigner_bin, "verify", "--verbose", "--print-certs", str(apk_path)],
        text=True,
        stderr=subprocess.STDOUT,
    )
    actual_hex = extract_signer_cert_sha256(sig_out)
    if not actual_hex:
        snippet = sig_out.strip()[:1000]
        raise RuntimeError(
            f"{apk_path.name}: unable to read signer SHA-256 digest from {apksigner_bin}. Output:\n{snippet}"
        )
    expected_hex = expected_cert_sha256.replace(":", "").lower()
    if actual_hex != expected_hex:
        raise RuntimeError(
            f"{apk_path.name}: signing certificate mismatch (got {actual_hex}, expected {expected_hex})"
        )


def classify_keystore_file(path: Path) -> str:
    """Classifies keystore container format by public magic header without revealing content."""
    if not path.is_file():
        return "missing"
    data = path.read_bytes()
    if not data:
        return "empty (0 bytes)"
    if data.startswith(b"\xfe\xed\xfe\xed"):
        return "JKS"
    if data[0] == 0x30:
        return "PKCS12/DER"
    if all(b in (9, 10, 13) or 32 <= b <= 126 for b in data[:64]):
        return "ASCII text (not a binary PKCS12/JKS keystore - check base64 encoding)"
    return "unrecognized binary format"


def _redact_secrets(text: str, secrets: Sequence[str]) -> str:
    out = text
    for sec in secrets:
        if sec:
            out = out.replace(sec, "***")
    return out


def _keytool_opens(keystore_path: Path, password: str) -> bool:
    env = os.environ.copy()
    env["AKSHAR_FDROID_STOREPASS"] = password
    res = subprocess.run(
        ["keytool", "-list", "-keystore", str(keystore_path), "-storepass:env", "AKSHAR_FDROID_STOREPASS"],
        capture_output=True,
        text=True,
        env=env,
    )
    return res.returncode == 0


def resolve_store_password(keystore_path: Path, store_pass: str, key_pass: str) -> Optional[str]:
    """Finds which configured secret actually unlocks the keystore.

    PKCS12 keystores have a single password: keytool ignores a different -keypass when
    creating them, so FDROID_REPO_KEY_PASSWORD is frequently the value that really opens the
    file (or the two secrets were swapped). Stray surrounding whitespace from pasting is also
    tolerated. Logs only which secret matched, never its value.
    """
    candidates = [
        ("FDROID_REPO_KEYSTORE_PASSWORD", store_pass),
        ("FDROID_REPO_KEY_PASSWORD", key_pass),
        ("FDROID_REPO_KEYSTORE_PASSWORD (whitespace-trimmed)", store_pass.strip()),
        ("FDROID_REPO_KEY_PASSWORD (whitespace-trimmed)", key_pass.strip()),
    ]
    tried: set = set()
    for label, value in candidates:
        if not value or value in tried:
            continue
        tried.add(value)
        if _keytool_opens(keystore_path, value):
            print(f"[KEYSTORE] Keystore unlocked with {label}.", flush=True)
            return value
    return None


def validate_repo_keystore(keystore_path: Path, key_alias: str, store_pass: str) -> str:
    """Validates keystore readability, password, alias, and keytool -exportcert before fdroid update.

    Returns the 64-char uppercase SHA-256 certificate fingerprint on success.
    """
    fmt = classify_keystore_file(keystore_path)
    size = keystore_path.stat().st_size if keystore_path.is_file() else 0
    print(f"[KEYSTORE] Validating repo keystore ({size} bytes, detected format: {fmt})...", flush=True)
    if size < 32 or fmt.startswith(("missing", "empty", "ASCII text")):
        raise RuntimeError(
            f"Decoded FDROID_REPO_KEYSTORE_BASE64 is invalid ({size} bytes, format={fmt}). "
            "Re-encode akshar-fdroid-repo.p12 cleanly with: "
            "base64 < akshar-fdroid-repo.p12 | tr -d '\\n' > akshar-fdroid-repo.p12.b64"
        )

    env = os.environ.copy()
    env["AKSHAR_FDROID_STOREPASS"] = store_pass

    # 1. Open keystore without -alias to distinguish bad file/password from bad alias.
    list_all = subprocess.run(
        [
            "keytool",
            "-list",
            "-keystore",
            str(keystore_path),
            "-storepass:env",
            "AKSHAR_FDROID_STOREPASS",
        ],
        capture_output=True,
        text=True,
        env=env,
    )
    if list_all.returncode != 0:
        diag = _redact_secrets((list_all.stdout + "\n" + list_all.stderr).strip(), [store_pass])[:600]
        raise RuntimeError(
            f"Cannot open F-Droid repo keystore (size={size} bytes, format={fmt}). "
            f"Verify FDROID_REPO_KEYSTORE_BASE64 and FDROID_REPO_KEYSTORE_PASSWORD.\nkeytool diagnostic:\n{diag}"
        )

    # 2. Verify the configured alias exists and extract its SHA-256 fingerprint.
    list_alias = subprocess.run(
        [
            "keytool",
            "-list",
            "-v",
            "-keystore",
            str(keystore_path),
            "-alias",
            key_alias,
            "-storepass:env",
            "AKSHAR_FDROID_STOREPASS",
        ],
        capture_output=True,
        text=True,
        env=env,
    )
    if list_alias.returncode != 0:
        diag = _redact_secrets((list_alias.stdout + "\n" + list_alias.stderr).strip(), [store_pass, key_alias])[:600]
        raise RuntimeError(
            "Keystore opened OK (FDROID_REPO_KEYSTORE_BASE64 and FDROID_REPO_KEYSTORE_PASSWORD are valid), "
            "but FDROID_REPO_KEY_ALIAS does not match an entry in the keystore. "
            "Run 'keytool -list -keystore akshar-fdroid-repo.p12' locally to confirm the exact alias.\n"
            f"keytool diagnostic:\n{diag}"
        )

    fp = extract_keytool_sha256(list_alias.stdout + "\n" + list_alias.stderr)
    if not fp:
        raise RuntimeError(
            "Keystore opened OK, but could not parse SHA-256 fingerprint from keytool -list -v."
        )

    # 3. Verify keytool -exportcert (exact command fdroidserver uses in extract_pubkey()).
    export_res = subprocess.run(
        [
            "keytool",
            "-exportcert",
            "-alias",
            key_alias,
            "-keystore",
            str(keystore_path),
            "-storepass:env",
            "AKSHAR_FDROID_STOREPASS",
        ],
        capture_output=True,
        env=env,
    )
    if export_res.returncode != 0 or len(export_res.stdout) < 20:
        err_txt = _redact_secrets(export_res.stderr.decode("utf-8", errors="replace").strip(), [store_pass, key_alias])[:600]
        raise RuntimeError(
            f"keytool -exportcert failed (rc={export_res.returncode}, bytes={len(export_res.stdout)}):\n{err_txt}"
        )

    print(f"[KEYSTORE OK] Repo keystore valid (format={fmt}, SHA-256={format_colon_fingerprint(fp)})", flush=True)
    return fp


def extract_keystore_sha256_fingerprint(keystore_path: Path, key_alias: str, store_pass: str) -> str:
    return validate_repo_keystore(keystore_path=keystore_path, key_alias=key_alias, store_pass=store_pass)


def format_colon_fingerprint(hex64: str) -> str:
    clean = hex64.replace(":", "").upper()
    return ":".join(clean[i : i + 2] for i in range(0, len(clean), 2))


def generate_qr_svg(data: str) -> str:
    """Generates a real scannable SVG QR code using python `segno` or `qrcode` if installed."""
    try:
        import segno  # type: ignore

        qr = segno.make(data, error="m")
        return qr.svg_inline(scale=5, border=4, dark="#0f172a", light="#ffffff")
    except Exception:
        pass
    try:
        import io
        import qrcode  # type: ignore
        import qrcode.image.svg  # type: ignore

        img = qrcode.make(data, image_factory=qrcode.image.svg.SvgPathImage, box_size=10, border=4)
        buf = io.BytesIO()
        img.save(buf)
        return buf.getvalue().decode("utf-8")
    except Exception:
        return ""


def render_landing_html(
    repo_url: str,
    fingerprint_hex: str,
    releases: Sequence[Dict[str, str]],
) -> str:
    fdroid_uri = f"{repo_url.replace('https://', 'fdroidrepos://', 1)}?fingerprint={fingerprint_hex}"
    fp_colon = format_colon_fingerprint(fingerprint_hex)
    qr_svg = generate_qr_svg(fdroid_uri)

    rows_html = []
    for rel in releases:
        ch = html.escape(rel["channel"])
        ver = html.escape(rel["version"])
        tag = html.escape(rel["tag"])
        apk = html.escape(rel["filename"])
        sha = html.escape(rel["sha256"])
        rows_html.append(
            f"<tr>"
            f"<td><span class='badge badge-{ch.lower()}'>{ch}</span></td>"
            f"<td><code>{ver}</code></td>"
            f"<td><a href='https://github.com/{REPO_OWNER}/{REPO_NAME}/releases/tag/{tag}'>{tag}</a></td>"
            f"<td><code>{apk}</code></td>"
            f"<td><code class='sha'>{sha[:16]}...</code></td>"
            f"</tr>"
        )
    table_rows = "\n".join(rows_html) if rows_html else "<tr><td colspan='5'>No signed Strict Offline releases indexed yet.</td></tr>"
    qr_block = (
        f"<div class='qr-box'>{qr_svg}</div>"
        if qr_svg
        else "<p>Add the repository URL and SHA-256 fingerprint below inside the F-Droid app.</p>"
    )

    return f"""<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>Akshar (अक्षर) Official F-Droid Repository</title>
  <style>
    :root {{ color-scheme: light dark; font-family: system-ui, -apple-system, sans-serif; }}
    body {{ max-width: 880px; margin: 2rem auto; padding: 0 1.2rem; line-height: 1.6; }}
    .card {{ border: 1px solid #cbd5e1; border-radius: 12px; padding: 1.25rem; margin: 1rem 0; }}
    .qr-box {{ display: inline-block; padding: 12px; background: #fff; border-radius: 10px; border: 1px solid #cbd5e1; }}
    .qr-box svg {{ width: 220px; height: 220px; display: block; }}
    code {{ word-break: break-all; font-size: 0.9rem; }}
    .btn {{ display: inline-block; padding: 0.6rem 1rem; border-radius: 8px; background: #1f6f50; color: #fff; text-decoration: none; font-weight: 600; }}
    table {{ width: 100%; border-collapse: collapse; margin-top: 0.75rem; font-size: 0.9rem; }}
    th, td {{ text-align: left; padding: 0.55rem; border-bottom: 1px solid #cbd5e1; }}
    .badge {{ display: inline-block; padding: 0.15rem 0.5rem; border-radius: 999px; font-size: 0.78rem; font-weight: 700; }}
    .badge-alpha {{ background: #fef3c7; color: #92400e; }}
    .badge-beta {{ background: #dbeafe; color: #1e40af; }}
    .badge-stable {{ background: #dcfce7; color: #166534; }}
  </style>
</head>
<body>
  <h1>Akshar (अक्षर) Official F-Droid Repository</h1>
  <p>Your language. Your keyboard. Your privacy. This repository distributes permanently signed <strong>Strict Offline Edition</strong> APKs of Akshar Keyboard (<code>{APP_ID}</code> - zero <code>INTERNET</code>, zero <code>RECORD_AUDIO</code>, zero ads, zero trackers).</p>

  <div class="card">
    <h2>Add to F-Droid App</h2>
    <p><a class="btn" href="{html.escape(fdroid_uri)}">Open in F-Droid App</a></p>
    {qr_block}
    <p><strong>Repository URL:</strong><br><code>{html.escape(repo_url)}</code></p>
    <p><strong>Repository Signing Fingerprint (SHA-256):</strong><br><code>{html.escape(fp_colon)}</code></p>
  </div>

  <div class="card">
    <h2>Indexed Releases &amp; Channels</h2>
    <table>
      <thead>
        <tr><th>Channel</th><th>Version</th><th>Release</th><th>APK</th><th>SHA-256</th></tr>
      </thead>
      <tbody>
        {table_rows}
      </tbody>
    </table>
  </div>

  <div class="card">
    <h2>Signing &amp; Upgrade Compatibility</h2>
    <ul>
      <li><strong>Akshar F-Droid Repo &lt;-&gt; GitHub Releases:</strong> Same developer signing key (<code>org.projectakshar.keyboard</code>) - seamless in-place upgrades in either direction.</li>
      <li><strong>Google Play Closed Testing:</strong> Signed by Google Play App Signing - uninstall first before switching between Play and F-Droid/GitHub.</li>
      <li><strong>Official F-Droid.org Main Repo:</strong> Draft pure-FOSS recipe ready; not yet submitted pending compliance review and owner approval.</li>
    </ul>
    <p><a href="https://projectakshar.org/download#fdroid">projectakshar.org/download#fdroid</a> &middot; <a href="https://github.com/{REPO_OWNER}/{REPO_NAME}">GitHub Repository</a></p>
  </div>
</body>
</html>
"""


def write_fdroid_config(
    work_dir: Path,
    repo_url: str,
    keystore_path: Path,
    key_alias: str,
    store_pass: str,
    key_pass: str,
    apksigner_bin: Optional[str] = None,
) -> Path:
    cfg_path = work_dir / "config.yml"
    # Use JSON strings inside YAML to safely escape any special characters in passwords.
    cfg_lines = [
        f"repo_url: {json.dumps(repo_url)}",
        f"repo_name: {json.dumps('Akshar Official F-Droid Repository')}",
        f"repo_icon: {json.dumps('fdroid-icon.png')}",
        f"repo_description: {json.dumps('Official F-Droid repository for Akshar (अक्षर) - free, open-source, ad-free, Strict Offline Nepali and English keyboard for Android (org.projectakshar.keyboard).')}",
        "archive_older: 0",
        f"keystore: {json.dumps(str(keystore_path))}",
        f"repo_keyalias: {json.dumps(key_alias)}",
        f"keystorepass: {json.dumps(store_pass)}",
        f"keypass: {json.dumps(key_pass)}",
        "make_current_version_link: false",
    ]
    if apksigner_bin:
        cfg_lines.append(f"apksigner: {json.dumps(apksigner_bin)}")
    cfg_path.write_text("\n".join(cfg_lines) + "\n", encoding="utf-8")
    os.chmod(cfg_path, 0o600)
    return cfg_path


def parse_args(argv: Optional[Sequence[str]] = None) -> argparse.Namespace:
    p = argparse.ArgumentParser(description="Build self-hosted Akshar F-Droid repo for GitHub Pages.")
    p.add_argument("--repo-root", type=Path, default=Path("."))
    p.add_argument("--work-dir", type=Path, required=True)
    p.add_argument("--pages-dir", type=Path, required=True)
    p.add_argument("--repo-url", type=str, default=DEFAULT_REPO_URL)
    p.add_argument("--keystore", type=Path, required=True)
    p.add_argument("--key-alias", type=str, required=True)
    p.add_argument("--aapt2", type=str, required=True)
    p.add_argument("--apksigner", type=str, required=True)
    p.add_argument("--expected-apk-cert-sha256", type=str, default=EXPECTED_SIGNING_CERT_SHA256)
    p.add_argument("--max-releases", type=int, default=10)
    return p.parse_args(argv)


def main(argv: Optional[Sequence[str]] = None) -> int:
    args = parse_args(argv)
    store_pass = os.environ.get("FDROID_REPO_KEYSTORE_PASSWORD", "").rstrip("\r\n")
    key_pass = os.environ.get("FDROID_REPO_KEY_PASSWORD", "").rstrip("\r\n")
    key_alias = args.key_alias.strip()
    gh_token = os.environ.get("GITHUB_TOKEN") or os.environ.get("GH_TOKEN")
    if not store_pass or not key_pass or not key_alias:
        print("[ERROR] FDROID_REPO_KEYSTORE_PASSWORD, FDROID_REPO_KEY_PASSWORD, and FDROID_REPO_KEY_ALIAS must be set.", file=sys.stderr)
        return 1

    keystore_path = args.keystore.resolve()
    working_pass = resolve_store_password(keystore_path, store_pass, key_pass)
    if working_pass is None:
        print(
            "[ERROR] Neither FDROID_REPO_KEYSTORE_PASSWORD nor FDROID_REPO_KEY_PASSWORD unlocks the keystore in "
            "FDROID_REPO_KEYSTORE_BASE64. The password secret does not belong to this .p12 file.\n"
            "Fix: regenerate the key and set all four secrets automatically (no copy/paste) with:\n"
            "  bash tools/fdroid/setup_repo_key.sh\n"
            "See docs/FDROID.md.",
            file=sys.stderr,
        )
        return 1
    if classify_keystore_file(keystore_path) == "PKCS12/DER":
        # PKCS12 has one password for store and key; use it for both so fdroidserver signs successfully.
        store_pass = key_pass = working_pass
    else:
        store_pass = working_pass
    fingerprint_hex = validate_repo_keystore(
        keystore_path=keystore_path,
        key_alias=key_alias,
        store_pass=store_pass,
    )

    work_dir: Path = args.work_dir.resolve()
    pages_dir: Path = args.pages_dir.resolve()
    repo_root: Path = args.repo_root.resolve()
    work_dir.mkdir(parents=True, exist_ok=True)
    repo_subdir = work_dir / "repo"
    repo_subdir.mkdir(parents=True, exist_ok=True)
    meta_subdir = work_dir / "metadata"
    meta_subdir.mkdir(parents=True, exist_ok=True)

    icon_src = repo_root / "fastlane" / "metadata" / "android" / "en-US" / "images" / "icon.png"
    if icon_src.is_file():
        shutil.copyfile(icon_src, work_dir / "fdroid-icon.png")
        icons_dir = repo_subdir / "icons"
        icons_dir.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(icon_src, icons_dir / "fdroid-icon.png")

    # Copy Akshar Fastlane metadata into fdroidserver layout so icons, descriptions, screenshots & changelogs populate automatically.
    fastlane_src = repo_root / "fastlane" / "metadata" / "android"
    if fastlane_src.is_dir():
        app_meta_dir = meta_subdir / APP_ID
        if app_meta_dir.exists():
            shutil.rmtree(app_meta_dir)
        shutil.copytree(fastlane_src, app_meta_dir)

    # Copy descriptive metadata YAML (excluding Builds: which are for fdroiddata source builds).
    app_yml = meta_subdir / f"{APP_ID}.yml"
    app_yml.write_text(
        "\n".join(
            [
                "Categories:",
                "  - Writing",
                "License: Apache-2.0",
                "AuthorName: The Akshar Contributors",
                "WebSite: https://projectakshar.org",
                f"SourceCode: https://github.com/{REPO_OWNER}/{REPO_NAME}",
                f"IssueTracker: https://github.com/{REPO_OWNER}/{REPO_NAME}/issues",
                f"Changelog: https://github.com/{REPO_OWNER}/{REPO_NAME}/blob/main/CHANGELOG.md",
                "AutoName: Akshar - Nepali Keyboard",
            ]
        )
        + "\n",
        encoding="utf-8",
    )

    write_fdroid_config(
        work_dir=work_dir,
        repo_url=args.repo_url,
        keystore_path=keystore_path,
        key_alias=key_alias,
        store_pass=store_pass,
        key_pass=key_pass,
        apksigner_bin=args.apksigner,
    )

    releases_data = github_api_json(
        f"https://api.github.com/repos/{REPO_OWNER}/{REPO_NAME}/releases?per_page=30",
        gh_token,
    )

    indexed_releases: List[Dict[str, str]] = []
    for rel in releases_data:
        if rel.get("draft"):
            continue
        assets = {a["name"]: a["browser_download_url"] for a in rel.get("assets", [])}
        matching_apks = [name for name in assets if OFFLINE_RELEASE_APK_RE.match(name)]
        if not matching_apks:
            continue
        if "SHA256SUMS.txt" not in assets:
            print(f"[SKIP] Release {rel.get('tag_name')} missing SHA256SUMS.txt")
            continue

        sums_tmp = work_dir / f"SHA256SUMS_{rel['tag_name']}.txt"
        download_file(assets["SHA256SUMS.txt"], sums_tmp, gh_token)
        expected_sums = parse_sha256sums(sums_tmp.read_text(encoding="utf-8"))
        sums_tmp.unlink(missing_ok=True)

        for apk_name in sorted(matching_apks):
            m = OFFLINE_RELEASE_APK_RE.match(apk_name)
            assert m is not None
            version_name = m.group(1)
            apk_dest = repo_subdir / apk_name
            print(f"[FETCH] Downloading {apk_name} from {rel['tag_name']}...", flush=True)
            download_file(assets[apk_name], apk_dest, gh_token)

            actual_sha = sha256_file(apk_dest)
            expected_sha = expected_sums.get(apk_name)
            if not expected_sha or actual_sha != expected_sha:
                raise RuntimeError(
                    f"SHA-256 verification failed for {apk_name}: actual={actual_sha}, expected={expected_sha}"
                )

            verify_apk_permissions_and_signing(
                apk_path=apk_dest,
                aapt2_bin=args.aapt2,
                apksigner_bin=args.apksigner,
                expected_cert_sha256=args.expected_apk_cert_sha256,
            )
            print(f"[VERIFIED] {apk_name}: Strict Offline manifest & Akshar signing cert OK", flush=True)

            indexed_releases.append(
                {
                    "tag": str(rel["tag_name"]),
                    "version": version_name,
                    "channel": classify_release_channel(version_name),
                    "filename": apk_name,
                    "sha256": actual_sha,
                }
            )
        if len(indexed_releases) >= args.max_releases:
            break

    if not indexed_releases:
        print("[ERROR] No signed Strict Offline release APKs (org.projectakshar.keyboard) found on GitHub Releases.", file=sys.stderr)
        return 1

    subprocess.run(
        ["fdroid", "update", "--create-metadata", "--pretty", "--verbose"],
        cwd=str(work_dir),
        check=True,
    )

    # Assemble clean GitHub Pages output directory (never copying config.yml or keystore!).
    if pages_dir.exists():
        shutil.rmtree(pages_dir)
    fdroid_out = pages_dir / "fdroid"
    fdroid_out.mkdir(parents=True, exist_ok=True)
    shutil.copytree(work_dir / "repo", fdroid_out / "repo")
    if (work_dir / "archive").is_dir():
        shutil.copytree(work_dir / "archive", fdroid_out / "archive")

    landing = render_landing_html(
        repo_url=args.repo_url,
        fingerprint_hex=fingerprint_hex,
        releases=indexed_releases,
    )
    (pages_dir / "index.html").write_text(landing, encoding="utf-8")
    (fdroid_out / "index.html").write_text(landing, encoding="utf-8")
    (fdroid_out / "repo" / "fingerprint.txt").write_text(
        f"{format_colon_fingerprint(fingerprint_hex)}\n",
        encoding="utf-8",
    )
    (pages_dir / ".nojekyll").write_text("", encoding="utf-8")

    print(f"[FDROID REPO OK] Indexed {len(indexed_releases)} Strict Offline APK(s); fingerprint={format_colon_fingerprint(fingerprint_hex)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
