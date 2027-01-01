# Akshar Backup and Recovery Runbook

This runbook documents backup custody, verification, rollback, and disaster recovery for Akshar's release signing keys, Language Lab database and voice storage, website container deployment, bundled dictionaries and data packs, self-hosted F-Droid repository, GitHub Wiki, and GitHub Project v2 board.

Every command below is grounded in scripts, workflows, and Compose files present in this repository (named next to each procedure). Where no automated backup or recovery tooling exists in the repository, or where a recovery drill has not been executed, that gap is stated plainly rather than invented.

Related operations documents:
- [docs/PRODUCTION_DEPLOYMENT.md](PRODUCTION_DEPLOYMENT.md)
- [docs/RELEASE_SIGNING.md](RELEASE_SIGNING.md)
- [docs/FDROID.md](FDROID.md)
- [docs/PROJECT_MANAGEMENT.md](PROJECT_MANAGEMENT.md)

---

## Inventory and Current Backup Coverage

| Asset | Source of truth / tooling in repository | Automated backup in repo | Recovery drill status |
| :--- | :--- | :--- | :--- |
| Android APK permanent release keystore | `docs/RELEASE_SIGNING.md`, `.github/workflows/release.yml`, `app/build.gradle.kts` | No automated backup found in this repository (manual offline encrypted copies only) | Key verification tested in CI; key loss/rotation recovery not tested |
| Google Play upload keystore | `.github/workflows/play-aab.yml`, `docs/PRODUCTION_DEPLOYMENT.md` | No automated backup found in this repository (manual offline encrypted copies only) | Play upload key reset not tested |
| Self-hosted F-Droid repository keystore | `tools/fdroid/setup_repo_key.sh`, `.github/workflows/fdroid-repo.yml`, `docs/FDROID.md` | No automated backup found in this repository (manual offline encrypted copies only) | Key rotation recovery not tested |
| Language Lab PostgreSQL (`akshar_lab`) | `deploy/rajlab/compose.yml`, `deploy/rajlab/deploy.sh`, `website/db/migrate.mjs` | Local pre-deploy `pg_dump -Fc` only (kept up to 30 days on the production host); no automated off-host backup found in this repository | Migrations and deletion-journal replay tested in CI/Go tests; live host disaster restore not tested |
| Language Lab encrypted voice recordings and `AKSHAR_VOICE_MASTER_KEY` | `deploy/rajlab/compose.yml`, `website/api/internal/voice/storage.go`, `website/api/internal/account/purge.go`, `website/scripts/start-container.mjs` | No automated backup found in this repository (by design, off-host voice backups are off by default; `deletions.journal` lives on the voice volume) | Deletion and journal replay tested in Go integration tests; live host volume restore not tested |
| Production environment file (`/opt/akshar/production.env`) | `docs/PRODUCTION_DEPLOYMENT.md`, `deploy/rajlab/compose.yml` | No automated backup found in this repository (manual encrypted off-host copy required) | Not tested |
| Website and Go API container image (`ghcr.io/rajsitaula/akshar-web`) | `deploy/rajlab/deploy.sh`, `deploy/rajlab/status.sh`, `.github/workflows/website-publish.yml`, `scripts/ci/publish-web.sh`, `scripts/ci/smoke-web.sh` | Immutable SHA-tagged digests retained in GHCR; local `current`/`previous` state files on production host | Smoke test runs in CI; `deploy.sh --rollback` verified by inspection, not tested on the live production host |
| Bundled dictionaries, language model, and neural/voice packs | `tools/dict-pipeline/`, `tools/lm/`, `tools/provenance/`, `scripts/web/build-core-js.sh`, `corpus/`, `.github/workflows/android.yml` | Versioned in Git with SHA-256 provenance manifests | Verification checks run in CI; full rollback release not tested |
| Self-hosted F-Droid repository (GitHub Pages) | `.github/workflows/fdroid-repo.yml`, `tools/fdroid/build_pages_repo.py`, `tools/fdroid/validate_fdroid.py` | Index is stateless and rebuilt from signed GitHub Releases; signing key has no automated backup | Metadata validation runs in CI; Pages recovery rebuild not tested from scratch |
| GitHub Wiki | `wiki/`, `.github/workflows/wiki-sync.yml`, `scripts/wiki/generate.py`, `scripts/wiki/validate.py`, `scripts/wiki/publish.sh` | Managed pages live in Git (`wiki/`); no automated backup of unmanaged manual Wiki pages found in this repository | Generation and 15 validation checks run in CI; recovery of a deleted Wiki repo not tested |
| GitHub Project v2 board, labels, milestones, declarative issues | `scripts/project/config.json`, `scripts/project/bootstrap_repo.py`, `scripts/project/sync_project_v2.py`, `scripts/project/reconcile_project.py`, `.github/workflows/project-*.yml` | Declarative schema in Git (`scripts/project/config.json`); no automated backup of manual issue comments, community issues, or Project v2 UI views found in this repository | Unit tests and offline reconcile run in CI; full board recreation not tested |

---

## 1. Release Signing Keys

Akshar uses three distinct signing keys. Keep them separate, never commit any keystore or password to Git, and store encrypted offline copies in at least two independent locations (for example, a password manager plus an encrypted offline drive). **No automated backup for any signing key exists in this repository.**

### 1.1 Android APK Permanent Release Keystore

- **Files in repository:** `docs/RELEASE_SIGNING.md`, `.github/workflows/release.yml`, `app/build.gradle.kts`, `tools/fdroid/build_pages_repo.py`.
- **GitHub Actions secrets (repository-level):** `AKSHAR_KEYSTORE_BASE64`, `AKSHAR_KEYSTORE_PASSWORD`, `AKSHAR_KEY_ALIAS`, `AKSHAR_KEY_PASSWORD`.
- **Public fingerprint:** Recorded as `EXPECTED_SIGNING_CERT_SHA256` in `tools/fdroid/build_pages_repo.py` and attached to every signed release as `SIGNING_CERT_SHA256.txt`.
- **Verify a backup copy (read-only):**

```bash
keytool -list -v -keystore <backup-keystore.jks> -alias <alias> | grep -E "Alias name:|Valid from:|SHA256:"
apksigner verify --verbose --print-certs <akshar-release.apk>
```

- **Recovery if GitHub Actions secrets are wiped (offline backup intact):**
  1. Verify the backup keystore fingerprint matches `SIGNING_CERT_SHA256.txt` from the latest GitHub Release and `EXPECTED_SIGNING_CERT_SHA256` in `tools/fdroid/build_pages_repo.py`.
  2. Base64-encode the keystore on a trusted offline-capable machine (`base64 -w 0 <keystore> > /tmp/ks.b64` on Linux or `base64 -i <keystore> | tr -d '\n' > /tmp/ks.b64` on macOS), restore all four GitHub Actions secrets, and immediately shred/delete the temporary base64 file.
  3. Validate by running `.github/workflows/release.yml` via `workflow_dispatch` with `dry_run: true` and checking that `SIGNING_CERT_SHA256.txt` in the dry-run artifact matches the expected fingerprint.
- **If the keystore is permanently lost or compromised:**
  - Android refuses in-place upgrades on `org.projectakshar.keyboard` if the signing certificate changes. No automated key-rotation workflow exists in this repository, and key-loss recovery is **not tested**.
  - Users on GitHub Releases, the self-hosted F-Droid repository, and Obtainium would need to export in-app settings (**Settings -> Other -> Back up & Restore**), uninstall the old build, install the build signed with the new key, and update `EXPECTED_SIGNING_CERT_SHA256` in `tools/fdroid/build_pages_repo.py`.

### 1.2 Google Play Upload Keystore

- **Files in repository:** `.github/workflows/play-aab.yml`, `docs/PRODUCTION_DEPLOYMENT.md`.
- **GitHub Actions secrets (`google-play` environment):** `PLAY_UPLOAD_KEYSTORE_BASE64`, `PLAY_UPLOAD_KEYSTORE_PASSWORD`, `PLAY_UPLOAD_KEY_ALIAS`, `PLAY_UPLOAD_KEY_PASSWORD`.
- **Recovery:**
  - If GitHub environment secrets are lost while the offline backup exists, re-upload the four secrets to the `google-play` environment and verify with a manual `workflow_dispatch` run of `.github/workflows/play-aab.yml` (which signs the AAB and checks `jarsigner -verify` without uploading to Play).
  - If the upload key itself is lost or compromised, request an upload key reset in Google Play Console. Google Play retains its own app-signing key so existing Play users still receive in-place updates. **Not tested** in this repository.

### 1.3 Self-Hosted F-Droid Repository Keystore

- **Files in repository:** `tools/fdroid/setup_repo_key.sh`, `.github/workflows/fdroid-repo.yml`, `docs/FDROID.md`.
- **GitHub Actions secrets:** `FDROID_REPO_KEYSTORE_BASE64`, `FDROID_REPO_KEYSTORE_PASSWORD`, `FDROID_REPO_KEY_ALIAS`, `FDROID_REPO_KEY_PASSWORD`.
- See Section 5 below for recovery and key-rotation consequences.

---

## 2. Language Lab PostgreSQL and Voice Recordings

- **Files in repository:** `deploy/rajlab/compose.yml`, `deploy/rajlab/deploy.sh`, `deploy/rajlab/status.sh`, `deploy/rajlab/akshar-deploy.service`, `deploy/rajlab/akshar-deploy.timer`, `website/docker-compose.yml`, `website/db/migrate.mjs`, `website/db/migrations/` (`001_init.sql` through `013_abuse_report_identity.sql`), `website/api/cmd/akshar-api/main.go`, `website/api/internal/voice/storage.go`, `website/api/internal/account/purge.go`, `website/scripts/start-container.mjs`.

### 2.1 What Is Backed Up Today and What Is Not

1. **PostgreSQL (`akshar_lab` on external volume `akshar-production-pg`):**
   - On every website image update, `deploy/rajlab/deploy.sh` runs `pg_dump -U akshar -d akshar_lab -Fc` into `/var/lib/akshar-deploy/backups/<YYYYMMDDTHHMMSSZ>-<digest12>.dump` before applying `website/db/migrate.mjs`.
   - `expire_backups()` in `deploy/rajlab/deploy.sh` retains the newest dump plus dumps younger than 30 days (`-mmin +43200`) and deletes older dumps because dumps contain personal data.
   - **No automated periodic dump outside deploys and no automated off-host backup script exist in this repository.** Operators must copy encrypted dumps off-host separately and keep off-host retention aligned with the 30-day policy in `docs/website-redesign/04-backend-and-privacy-architecture.md`.
2. **Encrypted Voice Recordings (`akshar-production-voice` volume mounted at `/var/lib/akshar/voice`):**
   - `website/api/internal/voice/storage.go` encrypts each recording with a random per-file AES-256-GCM key wrapped by `AKSHAR_VOICE_MASTER_KEY`, writing `<2-hex>/<32-hex>.wav.enc` (mode `0600`) to `AKSHAR_VOICE_DIR` (`/var/lib/akshar/voice`). If no writable disk volume is mounted, ciphertext falls back to the `voice_audio_blobs` table in PostgreSQL.
   - **No automated backup for `akshar-production-voice` exists in this repository.** By privacy design (`docs/website-redesign/04-backend-and-privacy-architecture.md`), off-host backups of voice audio are off by default; if ever enabled by the owner, they must be encrypted and expire within 30 days.
   - **Key custody requirement:** Losing `AKSHAR_VOICE_MASTER_KEY` (or losing `ADMIN_SESSION_SECRET` when running single-container fallback derivation in `website/scripts/start-container.mjs`) renders every stored `.wav.enc` file and `voice_audio_blobs` row permanently unreadable. Keep an encrypted off-host backup of `/opt/akshar/production.env`.
3. **Account Deletion Journal (`/var/lib/akshar/voice/deletions.journal`):**
   - `website/api/internal/voice/storage.go` appends executed account deletions (account ID and timestamp only) to `/var/lib/akshar/voice/deletions.journal`.
   - After any PostgreSQL restore from an older dump, running `/app/bin/akshar-api jobs run` (`website/api/cmd/akshar-api/main.go` -> `account.RunDeletions` in `website/api/internal/account/purge.go`) replays `deletions.journal` so erased accounts are not resurrected.

### 2.2 Non-Destructive Backup Inspection and Throwaway Restore Test

The backup folder is readable by root only, and `<` and `>` are opened by your own shell, not by `sudo`. Run the commands of sections 2.2 and 2.3 in a root shell (`sudo -i`).

Run on the production host (to list and inspect) and on a disposable test host or isolated container (to test restore):

```bash
# 1. List available pre-deploy dumps on the production host
sudo ls -lht /var/lib/akshar-deploy/backups/

# 2. Verify archive integrity and table list without writing to production
DUMP=/var/lib/akshar-deploy/backups/<chosen>.dump
sudo docker compose --project-name akshar-production \
  --env-file /opt/akshar/production.env \
  -f /opt/akshar/compose.yml \
  exec -T postgres pg_restore -l < "${DUMP}" | head -n 40
```

Before relying on any dump for production recovery, test restoring it into an isolated throwaway `postgres:16-alpine` container (matching the `postgres:16-alpine` image in `deploy/rajlab/compose.yml`):

```bash
docker run -d --name akshar-restore-test \
  -e POSTGRES_USER=akshar -e POSTGRES_PASSWORD=disposable -e POSTGRES_DB=akshar_lab \
  postgres:16-alpine
until docker exec akshar-restore-test pg_isready -U akshar -d akshar_lab; do sleep 1; done

docker exec -i akshar-restore-test pg_restore \
  -U akshar -d akshar_lab --no-owner --single-transaction --exit-on-error < "${DUMP}"

docker exec akshar-restore-test psql -U akshar -d akshar_lab -Atc \
  "SELECT version FROM schema_migrations ORDER BY version;"

docker rm -f akshar-restore-test
```

### 2.3 Destructive Production PostgreSQL Restore (Last Resort Only)

> [!CAUTION]
> **DESTRUCTIVE OPERATION:** Restoring a PostgreSQL dump overwrites the live `akshar_lab` database and discards all community submissions, reviews, accounts, and moderation events created after the dump timestamp. **Never** restore a database dump for a normal application rollback (use Section 3 instead).
> **Never run `docker compose down -v`**: that destroys both `akshar-production-pg` and `akshar-production-voice`.

**Required checks before running `pg_restore` against production:**
1. Confirm the chosen dump passed `pg_restore -l` and restored cleanly into a throwaway `postgres:16-alpine` container (Section 2.2).
2. Confirm whether `/var/lib/akshar/voice/deletions.journal` is present on `akshar-production-voice` so deleted accounts can be re-erased before reopening traffic.
3. Pause automatic deploys and verify no deploy is currently running (`sudo systemctl stop akshar-deploy.timer && sudo systemctl status akshar-deploy.service`).
4. Stop both writers (`website` and `api`) and capture a safety dump of the current database state first.

```bash
# Pre-flight checks and writer shutdown (uses deploy/rajlab/compose.yml)
sudo systemctl stop akshar-deploy.timer
sudo systemctl status akshar-deploy.service --no-pager || true
CURRENT=$(sudo cat /var/lib/akshar-deploy/current)
echo "Pinned image: ${CURRENT}"

AKSHAR_IMAGE="${CURRENT}" sudo -E docker compose \
  --project-name akshar-production \
  --env-file /opt/akshar/production.env \
  -f /opt/akshar/compose.yml stop website api

# Safety dump of current database before overwriting
SAFETY="/var/lib/akshar-deploy/backups/pre-restore-$(date -u +%Y%m%dT%H%M%SZ).dump"
AKSHAR_IMAGE="${CURRENT}" sudo -E docker compose \
  --project-name akshar-production \
  --env-file /opt/akshar/production.env \
  -f /opt/akshar/compose.yml \
  exec -T postgres pg_dump -U akshar -d akshar_lab -Fc > "${SAFETY}.tmp"
test -s "${SAFETY}.tmp" && sudo mv "${SAFETY}.tmp" "${SAFETY}"
sudo ls -lh "${SAFETY}"

# Check deletions.journal inside the voice volume before restoring
AKSHAR_IMAGE="${CURRENT}" sudo -E docker compose \
  --project-name akshar-production \
  --env-file /opt/akshar/production.env \
  -f /opt/akshar/compose.yml \
  run --rm --no-deps --entrypoint sh api -c 'ls -la /var/lib/akshar/voice/deletions.journal || true'
```

After confirming the safety dump is non-empty and the target dump path is exact:

```bash
# WARNING: Destructive overwrite of production akshar_lab database
DUMP=/var/lib/akshar-deploy/backups/<chosen>.dump
test -s "${DUMP}"

AKSHAR_IMAGE="${CURRENT}" sudo -E docker compose \
  --project-name akshar-production \
  --env-file /opt/akshar/production.env \
  -f /opt/akshar/compose.yml \
  exec -T postgres pg_restore -U akshar -d akshar_lab \
    --clean --if-exists --no-owner --single-transaction --exit-on-error < "${DUMP}"
```

**Mandatory post-restore steps before reopening public traffic:**

```bash
# 1. Apply any migrations newer than the restored dump (website/db/migrate.mjs)
AKSHAR_IMAGE="${CURRENT}" sudo -E docker compose \
  --project-name akshar-production \
  --env-file /opt/akshar/production.env \
  -f /opt/akshar/compose.yml \
  run --rm --no-deps website node db/migrate.mjs

# 2. Replay /var/lib/akshar/voice/deletions.journal so deleted accounts stay erased
#    (website/api/cmd/akshar-api/main.go -> account.RunDeletions)
AKSHAR_IMAGE="${CURRENT}" sudo -E docker compose \
  --project-name akshar-production \
  --env-file /opt/akshar/production.env \
  -f /opt/akshar/compose.yml \
  run --rm --no-deps api /app/bin/akshar-api jobs run

# 3. Inspect schema_migrations, restart services, verify health, then re-enable timer
AKSHAR_IMAGE="${CURRENT}" sudo -E docker compose \
  --project-name akshar-production \
  --env-file /opt/akshar/production.env \
  -f /opt/akshar/compose.yml \
  exec -T postgres psql -U akshar -d akshar_lab -Atc "SELECT version FROM schema_migrations ORDER BY version;"

AKSHAR_IMAGE="${CURRENT}" sudo -E docker compose \
  --project-name akshar-production \
  --env-file /opt/akshar/production.env \
  -f /opt/akshar/compose.yml up -d --no-deps --wait --wait-timeout 150 website api

curl -fsS --max-time 8 http://127.0.0.1:8090/api/health
curl -fsS --max-time 8 http://127.0.0.1:8090/api/v1/health
sudo systemctl enable --now akshar-deploy.timer
```

**Testing status:** `website/db/migrate.mjs` repeatability and `deletions.journal` replay are verified by automated tests (`scripts/ci/smoke-web.sh` and `website/api/internal/server/integration_test.go`). End-to-end production host restore of PostgreSQL plus `akshar-production-voice` is **not tested**.

---

## 3. Rollback of the Website and Go API Image

- **Files in repository:** `deploy/rajlab/deploy.sh`, `deploy/rajlab/status.sh`, `deploy/rajlab/compose.yml`, `deploy/rajlab/akshar-deploy.service`, `deploy/rajlab/akshar-deploy.timer`, `.github/workflows/website-publish.yml`, `scripts/ci/publish-web.sh`, `scripts/ci/smoke-web.sh`.
- **Single-image atomic model:** Both `website` (SvelteKit) and `api` (`/app/bin/akshar-api`) run from one immutable `ghcr.io/rajsitaula/akshar-web@sha256:...` digest. Database migrations under `website/db/migrations/` are expand-only so the previous image remains compatible with the migrated schema.

### 3.1 Automatic Rollback Built Into `deploy/rajlab/deploy.sh`

When `akshar-deploy.timer` pulls a new `:stable` digest:
- If `node db/migrate.mjs` or `activate()` (checks `/api/health`, `/`, and `/api/v1/health` when image label `org.projectakshar.api == 1`) fails, `deploy/rajlab/deploy.sh` automatically restores `/var/lib/akshar-deploy/current`, records the broken digest in `/var/lib/akshar-deploy/failed`, and refuses to retry that digest until a newer `:stable` digest is published.

### 3.2 Manual Rollback on the Production Host

> [!WARNING]
> **Service impact:** Running `deploy.sh --rollback` stops and recreates the `website` (and `api`) containers, briefly interrupting active HTTP requests. It does **not** roll back database migrations or user data.

**Pre-rollback checks (mandatory before rolling back):**

```bash
# 1. Inspect current, previous, and failed digests, container status, and health
#    (installed from deploy/rajlab/status.sh)
sudo akshar-status

# 2. Pause automatic polls and verify no deployment is currently executing
sudo systemctl stop akshar-deploy.timer
sudo systemctl status akshar-deploy.service --no-pager || true

# 3. Verify that /var/lib/akshar-deploy/previous holds a valid sha256 digest
sudo cat /var/lib/akshar-deploy/previous
```

**Execute rollback (checked directly against `deploy/rajlab/deploy.sh` lines 60-68):**

```bash
sudo bash /opt/akshar/deploy.sh --rollback
```

What `deploy/rajlab/deploy.sh --rollback` performs:
1. Acquires `/var/lib/akshar-deploy/lock` (`flock -n`).
2. Reads and validates `/var/lib/akshar-deploy/previous`.
3. Runs `activate "$previous"` (starts `website` and `api` if `org.projectakshar.api == 1`, or removes `api` via `compose rm -sf api` and starts `website` if rolling back to a pre-API digest), then verifies `/api/health`, `/`, and `/api/v1/health`.
4. Writes the rolled-back bad digest to `/var/lib/akshar-deploy/failed` so the timer will not re-deploy it, and swaps `current` and `previous`.

**Post-rollback verification:**

```bash
sudo akshar-status
curl -fsS --max-time 8 http://127.0.0.1:8090/api/health
curl -fsS --max-time 8 http://127.0.0.1:8090/api/v1/health   # when api service is active
```

**Permanent fix in Git and GHCR:**
- `scripts/ci/publish-web.sh` enforces forward ancestry (`git merge-base --is-ancestor "$old" "$sha"`) and refuses to move `ghcr.io/rajsitaula/akshar-web:stable` backward to an older commit.
- To make a rollback permanent, merge a forward `git revert` PR into `main` so `.github/workflows/website-publish.yml` builds, smoke-tests (`scripts/ci/smoke-web.sh`), and promotes a new `:stable` digest, then re-enable the timer (`sudo systemctl enable --now akshar-deploy.timer`).
- **Testing status:** `deploy/rajlab/deploy.sh --rollback` was checked against the actual script and Compose file; live rollback execution on the production host is **not tested** from this environment.

---

## 4. Rollback of a Dictionary or Data Pack

- **Files in repository:**
  - Nepali/English dictionaries and mixed-case names: `app/src/main/assets/ime/dict/`, `tools/dict-pipeline/build_dictionaries.py`, `tools/dict-pipeline/build_names.py`, `tools/dict-pipeline/pack_manifests.py`, `tools/provenance/sync.py`.
  - Website compiled engine and gzipped dictionary copies: `website/static/engine/`, `website/src/lib/engine/generated/`, `scripts/web/build-core-js.sh`, `scripts/web/bundle-core-js.mjs`.
  - Bundled Nepali word language model pack (`open-sa`, CC BY-SA 4.0): `app/src/main/assets/ime/lm/ne_NP/open-sa/`, `tools/lm/lmbuild.py`, `tools/provenance/language_model.py`.
  - Bundled transliteration neural model (`tlm-v8-compact`): `app/src/neuralModel/assets/ime/translit/tlm-v8-compact/`, `tools/provenance/translit_model.py`.
  - Bundled Shrota on-device voice model: `app/src/shrota/assets/voice/`, `tools/provenance/voice_model.py`.
  - Emoji Studio pack and corpus manifests: `app/src/main/assets/ime/emojistudio/`, `tools/emoji-studio/test_build_pack.py`, `corpus/manifests/`, `tools/corpus/akshar_corpus.py`.
  - Keyboard layouts, themes, stickers, and website copies: `scripts/web/sync-keyboard-assets.mjs`.
  - CI and SBOM compliance: `.github/workflows/android.yml`, `tools/sbom/validate_compliance.py`.

### 4.1 Rollback Architecture

Akshar bundles all dictionaries and data packs directly inside the Android APK/AAB and website container image. **No over-the-air data-pack updater or runtime pack-rollback mechanism exists in this repository.** Rolling back a bad dictionary or data pack requires reverting the offending commit(s) in Git on a branch, resyncing every derived provenance and website artifact, passing all verification gates, and releasing a new version.

> [!WARNING]
> **Before reverting or shipping a rollback release:**
> - Never force-push `main` or delete/overwrite a published Git tag.
> - Never reuse or lower `projectVersionCode` in `gradle.properties`: Android refuses package downgrades, and Google Play rejects non-increasing `versionCode` values.
> - Inspect the exact commit range with `git log` and `git show --stat` before running `git revert`.

### 4.2 Rollback and Verification Procedure

```bash
# 1. Pre-flight check: find the exact commit(s) that changed the dictionary or data pack
git log -n 10 --oneline -- \
  app/src/main/assets/ime/dict/ \
  app/src/main/assets/ime/lm/ \
  app/src/neuralModel/assets/ \
  app/src/shrota/assets/ \
  corpus/

# 2. On a clean rollback branch from origin/main, revert the bad commit(s)
git checkout -b revert/data-pack-<id> origin/main
git revert --no-commit <bad-commit-sha>
git status --short

# 3. Resync derived provenance records and website copies as applicable
python3 -B tools/provenance/sync.py
# Run whichever of these match the reverted pack:
# python3 -B tools/provenance/language_model.py
# python3 -B tools/provenance/translit_model.py
# python3 -B tools/provenance/voice_model.py
# bash scripts/web/build-core-js.sh          # requires JDK 17, Node 22, website/node_modules/.bin/esbuild
# node scripts/web/sync-keyboard-assets.mjs  # if layouts/themes/stickers/emoji changed

# 4. Run all provenance, integrity, corpus, SBOM, and asset checks (matching .github/workflows/android.yml)
python3 -B tools/dict-pipeline/build_dictionaries.py --verify-only
python3 -B tools/dict-pipeline/build_names.py verify
python3 -B tools/dict-pipeline/pack_manifests.py --check
python3 -B tools/provenance/sync.py --check
python3 -B tools/provenance/language_model.py --check
python3 -B tools/provenance/translit_model.py --check
python3 -B tools/provenance/voice_model.py --check
python3 -B tools/corpus/akshar_corpus.py validate --corpus-dir corpus
python3 -B tools/sbom/validate_compliance.py
node scripts/web/sync-keyboard-assets.mjs --check
bash scripts/web/build-core-js.sh --check
```

5. Review `git diff --stat`, commit, open a PR to `main`, wait for `.github/workflows/android.yml` and `.github/workflows/website-publish.yml` to pass, merge, and cut a new Android release tag with a strictly higher `projectVersionCode` in `gradle.properties` (`.github/workflows/release.yml`, `.github/workflows/play-aab.yml`, `.github/workflows/fdroid-repo.yml`).
- **Testing status:** All verification commands above run in `.github/workflows/android.yml` and were verified against the current tree; a full end-to-end dictionary/data-pack rollback release is **not tested**.

---

## 5. Self-Hosted F-Droid Repository (GitHub Pages)

- **Files in repository:** `.github/workflows/fdroid-repo.yml`, `tools/fdroid/build_pages_repo.py`, `tools/fdroid/setup_repo_key.sh`, `tools/fdroid/validate_fdroid.py`, `tools/fdroid/test_fdroid.py`, `docs/FDROID.md`, `website/src/lib/releases.ts`.
- **Published URL:** `https://rajsitaula.github.io/akshar/fdroid/repo`.

### 5.1 Backup Custody

- The GitHub Pages site (`index-v2.json`, `entry.jar`, icons, QR code) is **stateless** and rebuilt cleanly from GitHub Releases by `tools/fdroid/build_pages_repo.py` on every run of `.github/workflows/fdroid-repo.yml`.
- The only irreplaceable state is the dedicated F-Droid repository keystore (`akshar-fdroid-repo.p12`) and its password file generated by `tools/fdroid/setup_repo_key.sh`, stored in GitHub Actions secrets `FDROID_REPO_KEYSTORE_BASE64`, `FDROID_REPO_KEYSTORE_PASSWORD`, `FDROID_REPO_KEY_ALIAS`, and `FDROID_REPO_KEY_PASSWORD`. **No automated backup found in this repository**; back up both files offline in encrypted storage.

### 5.2 Recovery Procedures

**Scenario A: Broken or stale GitHub Pages deployment (keystore intact)**
1. Run local compliance validation first:
   ```bash
   python3 -B tools/fdroid/validate_fdroid.py
   python3 -B -m unittest -v tools/fdroid/test_fdroid.py
   ```
2. Re-trigger `.github/workflows/fdroid-repo.yml` via GitHub Actions `workflow_dispatch` (or `gh workflow run fdroid-repo.yml --ref main`, optional `max_releases`, default `10`).
3. Confirm the workflow summary prints the expected SHA-256 fingerprint matching `FDROID_DISTRIBUTION.repoFingerprint` in `website/src/lib/releases.ts` and that `index-v2.json` and `entry.jar` are live.

**Scenario B: Defective Strict Offline APK indexed in F-Droid**
- Prefer publishing a new fixed GitHub Release with a strictly higher `versionCode`; `.github/workflows/fdroid-repo.yml` triggers automatically on `release: [published, edited]`.
- > [!CAUTION]
  > **Destructive action if pulling a release:** Deleting a GitHub Release permanently removes its attached APKs and `SHA256SUMS.txt`. Check the exact release tag and confirm replacement assets exist before editing or deleting a release, then re-run `.github/workflows/fdroid-repo.yml`.

**Scenario C: F-Droid repository keystore lost or compromised (key rotation)**
- > [!CAUTION]
  > **DESTRUCTIVE FOR EXISTING F-DROID CLIENTS:** Generating a new repository signing keystore changes the repository fingerprint. Every existing F-Droid client will fail signature verification until the user manually removes and re-adds the repository. Check all offline backups before proceeding.
- If no backup exists:
  1. Run `bash tools/fdroid/setup_repo_key.sh` using a clean `AKSHAR_FDROID_KEY_DIR` (the script reuses an existing keystore if found in the directory) to generate a new PKCS12 keystore and update all four GitHub Actions secrets.
  2. Immediately back up the generated `.p12` keystore and password file offline.
  3. Trigger `.github/workflows/fdroid-repo.yml` (`workflow_dispatch`).
  4. Update `FDROID_DISTRIBUTION.repoFingerprint` in `website/src/lib/releases.ts` via PR so the website QR code matches the new fingerprint, and publish a notice for F-Droid users.
- **Testing status:** `tools/fdroid/validate_fdroid.py` and `tools/fdroid/test_fdroid.py` run in CI; full Pages rebuild after outage and key-loss rotation are **not tested**.

---

## 6. GitHub Wiki and Project v2 Board

### 6.1 GitHub Wiki

- **Files in repository:** `wiki/`, `wiki/manifest.json`, `wiki/publish-exclude.json`, `.github/workflows/wiki-sync.yml`, `scripts/wiki/generate.py`, `scripts/wiki/validate.py`, `scripts/wiki/publish.sh`, `scripts/wiki/test_wiki.py`.
- **Backup model:** All managed Wiki pages and sidebar/footer chrome live in `wiki/` in the main repository and sync daily at `02:00 UTC` via `.github/workflows/wiki-sync.yml`. `scripts/wiki/publish.sh` preserves unmanaged manual Wiki pages and never runs `git push --force`. **No automated backup of unmanaged manual Wiki pages exists in this repository.**
- **Recovery (check and dry-run before publishing):**

```bash
# 1. Run unit tests, generate staging tree, and run all validation checks locally
python3 -B -m unittest -v scripts/wiki/test_wiki.py
python3 -B scripts/wiki/generate.py --repo-root . --wiki-dir wiki --output-dir .wiki-build
python3 -B scripts/wiki/validate.py --repo-root . --wiki-dir .wiki-build

# 2. Non-destructive dry-run against the Wiki remote (requires network + Wiki initialized)
bash scripts/wiki/publish.sh --repo-root . --source-dir .wiki-build --dry-run
```

3. If the Wiki repository (`*.wiki.git`) was deleted or disabled, re-enable GitHub Wiki in repository settings and create one initial placeholder page in the GitHub UI (required before `git clone` succeeds, as noted in `scripts/wiki/publish.sh`).
4. Trigger `.github/workflows/wiki-sync.yml` via `workflow_dispatch` with `dry_run: false` (requires `WIKI_PUSH_TOKEN` or `GITHUB_TOKEN` with `contents: write`). `publish.sh` automatically verifies byte-for-byte parity via `scripts/wiki/validate.py --compare-dir`.
5. Clean up local `.wiki-build` after local dry-runs (`rm -rf .wiki-build`).
- **Testing status:** `test_wiki.py`, `generate.py`, and `validate.py` run in CI; recovering a deleted GitHub Wiki remote is **not tested**.

### 6.2 GitHub Project v2 Board, Labels, Milestones, and Declarative Issues

- **Files in repository:** `scripts/project/config.json`, `scripts/project/bootstrap_repo.py`, `scripts/project/sync_project_v2.py`, `scripts/project/reconcile_project.py`, `scripts/project/test_project_automation.py`, `.github/workflows/project-bootstrap.yml`, `.github/workflows/project-sync.yml`, `.github/workflows/project-reconcile.yml`, `docs/PROJECT_MANAGEMENT.md`.
- **Backup model:** All 49 labels, 10 milestones, curated epics/sub-issues, and Project v2 field schemas are declaratively stored in `scripts/project/config.json`.
  - **What is NOT backed up in this repository:** Manual issue discussion comments, community-opened issues, manual edits to Project v2 date fields, and the 13 Project v2 UI views (GitHub's public Projects v2 GraphQL API does not support view export or creation; the 13 view filter queries are documented in `docs/PROJECT_MANAGEMENT.md` Section 4 for manual recreation).
- **Recovery (validate offline and preview with `--dry-run` before mutating GitHub):**

```bash
# 1. Validate declarative config and run unit tests offline
python3 -m json.tool scripts/project/config.json > /dev/null
python3 -B -m unittest -v scripts/project/test_project_automation.py
python3 -B scripts/project/reconcile_project.py --offline

# 2. Preview repository bootstrap changes without writing (requires GITHUB_TOKEN)
python3 -B scripts/project/bootstrap_repo.py --config scripts/project/config.json --dry-run
```

3. If `PROJECT_TOKEN` expired or was revoked, rotate the fine-grained PAT with the minimum scopes listed in `docs/PROJECT_MANAGEMENT.md` Section 10 (Account Projects: Read and write; Repository Issues: Read and write; Repository Metadata: Read-only) and update the `PROJECT_TOKEN` repository secret.
4. Trigger `.github/workflows/project-bootstrap.yml` via `workflow_dispatch` with `dry_run: false`. Both `bootstrap_repo.py` and `sync_project_v2.py --mode setup-project` are idempotent and preserve existing human edits (`<!-- akshar-issue-key: ... -->`).
5. Trigger `.github/workflows/project-reconcile.yml` (`workflow_dispatch`) to run the read-only 8-point anomaly audit.
6. If the Project v2 board itself was deleted, manually recreate its 13 views from the copy-paste filter table in `docs/PROJECT_MANAGEMENT.md` Section 4.
- **Testing status:** `test_project_automation.py` and `reconcile_project.py --offline` run in CI; full recovery from a deleted Project v2 board is **not tested**.
