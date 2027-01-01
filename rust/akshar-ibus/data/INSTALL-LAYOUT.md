# Akshar IBus Install Layout (.deb and .rpm)

This file defines the installation paths and permissions for packaging
`ibus-engine-akshar` into future `.deb` (Debian/Ubuntu) and `.rpm`
(Fedora/RHEL/openSUSE) packages. No system install or package build is
performed here.

## Build Command (Production)

Always build release packages with default features (never enable
`dev-word-table-engine`):

```sh
cargo build --release -p akshar-ibus --manifest-path rust/Cargo.toml
```

## Installed Files and Modes

| Destination path | Mode | Source | Notes |
| --- | --- | --- | --- |
| `/usr/libexec/ibus-engine-akshar` | `0755` | `target/release/ibus-engine-akshar` | Single native binary; Debian 12 and older may use `/usr/lib/ibus/ibus-engine-akshar` by substituting `@LIBEXECDIR@` in `akshar.xml.in`. |
| `/usr/share/ibus/component/akshar.xml` | `0644` | `rust/akshar-ibus/data/akshar.xml` | Rendered from `akshar.xml.in` with matching `@LIBEXECDIR@` and `@VERSION@`. |
| `/usr/share/akshar/dict/ne_NP/akshar_ne_v1.akd` | `0644` | `app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.akd` | Read-only binary Nepali lexicon (mmapped). |
| `/usr/share/akshar/dict/ne_NP/akshar_ne_aliases_v1.tsv` | `0644` | `app/src/main/assets/ime/dict/ne_NP/akshar_ne_aliases_v1.tsv` | Correction alias table. |
| `/usr/share/akshar/dict/ne_NP/akshar_ne_roman_v1.tsv` | `0644` | `app/src/main/assets/ime/dict/ne_NP/akshar_ne_roman_v1.tsv` | Curated Roman spellings. |
| `/usr/share/akshar/dict/en_US/akshar_en_v1.tsv` | `0644` | `app/src/main/assets/ime/dict/en_US/akshar_en_v1.tsv` | Mixed-mode English vocabulary. |
| `/usr/share/akshar/dict/names/akshar_names_v1.txt` | `0644` | `app/src/main/assets/ime/dict/names/akshar_names_v1.txt` | Mixed-case names list. |
| `/usr/share/akshar/lm/ne_NP/open-sa/ne-open-sa-3g-p1e-6g.aklm` | `0644` | `app/src/main/assets/ime/lm/ne_NP/open-sa/ne-open-sa-3g-p1e-6g.aklm` | Optional bundled open-sa Nepali n-gram LM. |
| `/usr/share/doc/akshar-ibus/copyright` (`.deb`) or `/usr/share/licenses/akshar-ibus/LICENSE` (`.rpm`) | `0644` | Repository `LICENSE` + third-party notices | Apache-2.0 plus permissive crate notices. |

## User Runtime Files (Created On Demand, Never Packaged)

| Path | Mode | Purpose |
| --- | --- | --- |
| `$XDG_CONFIG_HOME/akshar/` (`~/.config/akshar/`) | `0700` | User settings directory |
| `$XDG_CONFIG_HOME/akshar/settings.toml` | `0600` | Human-readable settings |
| `$XDG_STATE_HOME/akshar/personalization/` (`~/.local/share/akshar/personalization/`) | `0700` | User learning directory |
| `$XDG_STATE_HOME/akshar/personalization/learned-v1.tsv` | `0600` | Learned TSV overlay (same format as Android) |

## Package Metadata Notes

- **Debian (`.deb`)**: `Depends: ibus (>= 1.5.24), libc6`. `postinst` / `postrm` can run `ibus write-cache --system` if `ibus` is present.
- **RPM (`.rpm`)**: `Requires: ibus >= 1.5.24`. `%post` / `%postun` can refresh the IBus component cache with `ibus write-cache --system` when present.
- **No network permissions or systemd system services**: `ibus-engine-akshar` is launched on demand by `ibus-daemon` inside the user session only.
