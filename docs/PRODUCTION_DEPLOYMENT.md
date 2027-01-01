# Production deployment: projectakshar.org

## Architecture and trust boundary

Raspberry Pi (development tailnet) -> GitHub PR -> protected main -> GitHub-hosted
CI -> GHCR (linux/amd64) <- rajlab outbound HTTPS pull every five minutes.
Cloudflare edge -> existing rajlab cloudflared connector -> HTTP loopback
127.0.0.1:8090 -> website container -> private PostgreSQL network.

No tailnet peering, inbound SSH, public Docker socket, public Portainer, or
self-hosted Actions runner is needed. GitHub Actions never receives rajlab
credentials. The installer is intentionally manual; the timer only updates
the website image, not its own privileged script, Compose file, or PostgreSQL.

## One-time GitHub setup (before merging infrastructure PR)

1. Settings -> Rules -> Rulesets: create/activate a ruleset targeting main;
   require pull requests, approval by a distinct reviewer, dismissal of stale
   approvals, and the status check **Akshar required validation**. Require
   branches to be up to date; block force-push/deletion, and do not allow
   bypass. If the check is not selectable yet, run PR CI first. Enable squash
   or merge commits (not rebase merges for deployment). The workflow checks
   that main is protected and that the exact commit is an associated merged
   main PR. Ruleset configuration is an owner prerequisite, not set by code.
2. Settings -> Environments: create **website-production** and restrict
   deployment branches to main. Optionally require a reviewer for each
   promotion. The default intended flow is automatic after approved PR merge
   and successful CI. Create **google-play** with main-only deployment and
   required reviewers; optionally prevent self-review when another reviewer exists.
3. After the first validated main deployment, open the GHCR package
   akshar-web, confirm it is linked to this repository, and set visibility Public
   if intended (recommended for this public open-source website and anonymous
   rajlab pulls). Otherwise provision a dedicated read:packages classic PAT on
   rajlab only; never use a write token. Do not delete current/previous digests.
   SHA tags are write-once by workflow policy; registry administrators can still
   overwrite them, so restrict package write access.
4. PR CI always supplies one required validation result; component jobs are
   selectively skipped. Website-only changes do not run Android or iOS;
   core, Gradle, shared corpora/specs/benchmarks, SBOM tooling and unknown paths
   conservatively validate all. Manual CI dispatch validates everything and
   only promotes an eligible merged main commit.

## One-time rajlab installation (after PR merge and successful GHCR publish)

Run these commands yourself over your personal Tailscale SSH connection to
rajlab. Docker Engine, Compose v2 (supporting --wait), curl, Python 3,
flock, OpenSSL and systemd are prerequisites. Do not run on the development Pi.

```bash
uname -m                       # must show x86_64
docker compose version
sudo ss -ltnp | grep ':8090 ' || true  # must be free
sudo apt-get update
sudo apt-get install -y git curl python3 util-linux openssl
git clone --branch main --single-branch https://github.com/Rajsitaula/akshar.git "$HOME/akshar-deployment"
cd "$HOME/akshar-deployment"
# Review git log and these files before installing as root.
sudo install -d -m 0750 /opt/akshar
sudo install -d -m 0700 /var/lib/akshar-deploy
sudo install -m 0644 deploy/rajlab/compose.yml /opt/akshar/compose.yml
sudo install -m 0750 deploy/rajlab/deploy.sh /opt/akshar/deploy.sh
sudo install -m 0750 deploy/rajlab/status.sh /usr/local/sbin/akshar-status
sudo install -m 0644 deploy/rajlab/akshar-deploy.service /etc/systemd/system/
sudo install -m 0644 deploy/rajlab/akshar-deploy.timer /etc/systemd/system/
sudo docker volume create akshar-production-pg
```

If an existing Akshar Lab holds data, stop here and plan a pg_dump/restore
into the external volume. Do not create a fresh deployment over existing
data. Never change the PostgreSQL password in the env file without rotating
the actual DB role.

Generate secrets once (do not rerun on an existing installation). Create
a Cloudflare Turnstile widget restricted to projectakshar.org, and enter its
keys interactively; production Compose fails closed if unset. Values for
POSTGRES_PASSWORD must be URL-safe hex as generated below.

```bash
sudo bash -c '
  set -eu
  umask 077
  test ! -e /opt/akshar/production.env
  read -rp "Turnstile site key: " site
  read -rsp "Turnstile secret: " secret; echo
  test -n "$site" && test -n "$secret"
  printf "POSTGRES_PASSWORD=%s\nADMIN_API_TOKEN=%s\nADMIN_SESSION_SECRET=%s\nPUBLIC_TURNSTILE_SITE_KEY=%s\nTURNSTILE_SECRET_KEY=%s\n" \
    "$(openssl rand -hex 24)" "$(openssl rand -hex 32)" "$(openssl rand -hex 32)" "$site" "$secret" > /opt/akshar/production.env
'
# For PRIVATE GHCR package only:
# read -rsp 'Read-only GHCR PAT: ' pat; echo
# printf '%s' "$pat" | sudo docker login ghcr.io -u Rajsitaula --password-stdin
# unset pat
sudo docker pull --platform linux/amd64 ghcr.io/rajsitaula/akshar-web:stable
sudo systemctl daemon-reload
sudo systemctl start akshar-deploy.service
sudo journalctl -u akshar-deploy.service -n 100 --no-pager
curl -fsS http://127.0.0.1:8090/api/health
sudo systemctl enable --now akshar-deploy.timer
systemctl list-timers akshar-deploy.timer
```

Portainer can monitor the Compose project **akshar-production** and its
containers/volumes. Use the host timer as the sole deployment owner; do not
redeploy the stack from Portainer, run Watchtower, or reset image tags there.
The Compose file is compatible with standalone Docker Compose stacks, but
the host timer is the recommended installation method because it performs
migration, backup, rollback and digest selection. The database has no
published port. Website uses loopback only. Never use compose down -v.

## Cloudflare Tunnel

In Cloudflare Zero Trust -> Networks -> Tunnels, select an existing
healthy rajlab tunnel (or create a remotely managed tunnel and install the
connector using the dashboard's Linux instructions). Add a published
application route with hostname projectakshar.org, service HTTP,
URL 127.0.0.1:8090. The domain must be active in Cloudflare DNS.
If an existing cloudflared is a Docker container, loopback refers to that
container, not the host: use an existing host-network connector on Linux
or a host-installed cloudflared service; do not expose port 8090 publicly.
Do not replace an existing tunnel used by other sites. Enable HTTPS
redirects; bypass edge caching for /api/*, /admin* and contribution routes.
Never publish tunnel tokens or set a public SSH or Portainer route.

For www.projectakshar.org, add the proxied hostname and a Cloudflare Redirect
Rule matching only that host, redirecting permanently to
https://projectakshar.org with the path and query preserved. Do not use
a blanket zone redirect or modify unrelated tunnels. Separately consider
Cloudflare Access for /admin and /api/admin/* only, leaving the public site
and Lab public. Enable appropriate security headers (test CSP before enforcing).
Future docs/lab/corpus/api subdomains can be added as isolated routes later;
no placeholder DNS records are required.

Verify:
```bash
curl -fsS https://projectakshar.org/api/health
curl -fsSI https://projectakshar.org/
curl -fsSI https://www.projectakshar.org/
```

## Operating and rollback

Each poll pulls the `stable` tag, resolves its immutable registry digest,
locks with flock, backs up PostgreSQL (custom format), applies versioned
migrations and waits for actual DB-backed readiness. Failure restores the
last successful image (or stops the website on first install); a failed
digest is quarantined until a new production digest arrives. An interrupted
deployment is recovered on the next run. Updates may briefly interrupt
requests; no zero-downtime promise. Schema migrations must remain backward
compatible with the previous image; review migrations for expand/contract.
Image rollback never rolls back committed user data or automatically restores
a database snapshot. Copy backups off-host securely; seven local pre-deploy
backups are retained, not a substitute for periodic offsite backups.

```bash
sudo akshar-status
sudo systemctl status akshar-deploy.timer
sudo journalctl -u akshar-deploy.service -f
sudo docker compose -p akshar-production --env-file /opt/akshar/production.env -f /opt/akshar/compose.yml ps
sudo systemctl stop akshar-deploy.timer
# Wait for any active deployment service to finish before manual rollback.
sudo systemctl status akshar-deploy.service
sudo bash /opt/akshar/deploy.sh --rollback
# After diagnosis and a new production image:
sudo systemctl enable --now akshar-deploy.timer
# To retry a failed digest explicitly, stop timer/service first:
# sudo rm /var/lib/akshar-deploy/failed
# sudo systemctl start akshar-deploy.service
```

If GHCR pull fails, confirm package visibility/credentials and registry
reachability. For failed migration inspect journal and PostgreSQL logs.
For 502 check tunnel health, local curl and host networking; for 503 check
PostgreSQL readiness and migrations. Never paste environment contents or
raw database dumps into issue reports. If restoring a backup, stop website
and timer, take a fresh backup of current data, validate restore in another
database/volume first, then perform a supervised restore.

## Android / Google Play

Existing tag-driven APK/SBOM release is unchanged. The separate **Prepare
signed Google Play bundle** action is manual and main-only. In the google-play
environment set PLAY_UPLOAD_KEYSTORE_BASE64, PLAY_UPLOAD_KEYSTORE_PASSWORD,
PLAY_UPLOAD_KEY_ALIAS, PLAY_UPLOAD_KEY_PASSWORD from your Play upload key
(not Google Play's app-signing private key). From `v0.9.0-alpha.1` Google
Play ships the Offline Complete Edition (`edition=voice`, the default of the
workflow) under `org.projectakshar.keyboard`; uploads up to `v0.8.0-alpha.1`
were the Strict Offline Edition (`edition=offline`, still selectable). The
workflow verifies that the merged manifest of the chosen edition declares
zero `INTERNET`, and for Offline Complete that it declares `RECORD_AUDIO` and
cannot reach a system speech service (for Strict Offline: zero `RECORD_AUDIO`).
The Play Console steps of a release are written down per release, see
[`docs/releases/PLAY_CONSOLE_v0.9.0-alpha.1.md`](releases/PLAY_CONSOLE_v0.9.0-alpha.1.md).
Confirm the versionCode is strictly greater than every previous Play upload. Download the verified
AAB/checksum artifact
and upload manually to your personal Play Console's internal or closed
testing track; review all policy/permission declarations and manually
promote to production only when ready. No Google service credentials or
automatic publishing are used.

References: [GHCR](https://docs.github.com/en/packages/working-with-a-github-packages-registry/working-with-the-container-registry),
[GitHub rulesets](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-rulesets),
[Cloudflare published applications](https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/routing-to-tunnel/),
[Play App Signing](https://developer.android.com/studio/publish/app-signing).


## Developer and disaster recovery notes

Developers push feature branches and open PRs normally from either tailnet;
neither network needs access to the other. Review PR checks and merge only
approved changes. GitHub hosts the build and rajlab pulls it. Never provide
a development agent with runtime, tunnel, signing or Play credentials.

To restart only Akshar web, first pause the deployment timer and wait for
any running deployment, then run:

```bash
sudo docker compose -p akshar-production --env-file /opt/akshar/production.env -f /opt/akshar/compose.yml restart website
sudo systemctl enable --now akshar-deploy.timer
```

Retain encrypted off-host copies of /opt/akshar/production.env, /opt/akshar
configuration, the state files and PostgreSQL dumps. Test restore into an
isolated PostgreSQL database using pg_restore before relying on backups.
After hardware replacement, reinstall Docker and the approved deployment
files, restore configuration and data to the external volume, verify health,
then reconnect the tunnel and timer. Do not prune Docker globally; review
only unused Akshar image IDs and retain the current and previous digests.


For a nondestructive backup test, use a separate temporary database in an
isolated disposable PostgreSQL 16 container or a separate test machine.
Check archive contents first:

```bash
sudo ls -lh /var/lib/akshar-deploy/backups
# Choose the exact backup filename from the listing.
sudo docker compose -p akshar-production --env-file /opt/akshar/production.env -f /opt/akshar/compose.yml exec -T postgres pg_restore -l < BACKUP.dump
```

Use a shell that has read privileges for the chosen backup (the backup
directory is root-only). For production restore, get explicit operator
approval, stop writes, preserve the current DB, verify the selected archive
in an isolated database, and restore according to the incident-specific plan.

See [docs/BACKUP_AND_RECOVERY.md](BACKUP_AND_RECOVERY.md) for the consolidated
backup custody, rollback, and disaster recovery runbook covering signing keys,
PostgreSQL and voice storage, website images, dictionaries/data packs, F-Droid,
Wiki, and the Project v2 board.
