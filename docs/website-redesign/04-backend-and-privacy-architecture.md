# 04 · Backend, Data, Privacy and Voice Architecture

**Scope:** `website/` rebuild on `feat/website-interactive-revamp`: Go API, PostgreSQL 16, accounts, Language Lab, moderation, points, Voice Lab, deployment on rajlab.
**Status:** implemented on `feat/website-interactive-revamp`, not merged or deployed (2026-12-25). Where the code differs from this specification, §14.3 says so.
**Words used:** "must" is a release gate. "proposal" is a default the owner can change.

---

## 1. Decisions in brief

| Topic | Decision |
| --- | --- |
| Topology | **One GHCR image, two Compose services**: `website` (SvelteKit, unchanged public port) and `api` (Go, no published port) from the same digest. |
| Browser → API | Same origin. SvelteKit forwards `/api/v1/*` to `http://api:8080`. No tunnel, DNS or CORS change. |
| Existing APIs | `/api/health`, `/api/contributions*`, `/api/vocabulary*`, `/api/admin*` stay in SvelteKit, with their tables. Go owns only `/api/v1/*`. No dual writes, no row migration. |
| Migrations | Forward-only `004`–`008`. No existing table is altered, so the previous image keeps working against the new schema. |
| Accounts | Optional. Google, GitHub, email link/OTP. Opaque server-side sessions. Anonymous contribution stays possible for text modes. |
| Points | Append-only server ledger; pending and verified are separate buckets. |
| Voice | Off by default. Signed-in adults only. Encrypted files on a private volume that only `api` mounts. |
| Unconfigured | Every new variable is optional. With none set, the new image behaves like today's. |

## 2. What the current system does that this design has to deal with

Read from the repository; the live host was not inspected.

| # | Finding | Evidence | Action | When |
| --- | --- | --- | --- | --- |
| F1 | **Fixed on this branch.** An access-control defect in the legacy contributions read path (details withheld until the fix is live). | `lib/server/contributionsPrivacy.test.ts` | Public callers are limited to public statuses and fields, in the API and in the server-rendered Lab pages. | Live once deployed |
| F2 | `ADDRESS_HEADER` is not set, so `getClientAddress()` is the socket peer. Behind cloudflared and a published Docker port that is most likely one bridge address for every visitor: shared rate-limit buckets and colliding voter fingerprints. **Confirm on rajlab.** | `deploy/rajlab/compose.yml`, `lib/server/{auth,vocabHttp}.ts` | `ADDRESS_HEADER: CF-Connecting-IP` (§3.4). | Phase 0 |
| F3 | `Permissions-Policy: microphone=()` on every response, and CSP `default-src 'self'` with no `media-src`, would block recording and local playback. | `hooks.server.ts`, `svelte.config.js` | §11.3 | Phase 3 |
| F4 | The deploy timer replaces only the website image. `compose.yml`, `deploy.sh` and new env values are installed by hand. `up -d --no-deps website` would never start a new service. | `deploy/rajlab/deploy.sh`, `docs/PRODUCTION_DEPLOYMENT.md` | §3.5 | Phase 1 |
| F5 | Migrations run automatically on the next deploy after merge, before the new image is active. The runner takes no lock. | `deploy.sh`, `website/db/migrate.mjs` | Expand-only rule; advisory lock (§8.1). | Phase 0 |
| F6 | Pre-deploy dumps are pruned by count (seven), so they can live indefinitely. Once accounts exist they contain email addresses. | `deploy.sh` | Also expire by age (§7.5). | Phase 1 |
| F7 | The Playground "report" link puts typed text into a query string, which reaches server and edge logs on a full page load. | `lib/playgroundReport.ts` | Replace with an in-page modal (§2.1). | Rebuild |

### 2.1 Privacy boundary (non-negotiable)

Ordinary typing in the Hero Keyboard, `/keyboard` and `/transliteration` stays in the browser. Only three explicit actions call the API: sending the correction report modal, submitting a Lab game answer, and submitting a reviewed Voice Lab recording.

It is enforced in code, not only promised:

1. **One network module.** `$lib/client/api.ts` is the only file that calls `/api/`. A Vitest test walks the import graph of the keyboard, transliteration and `$lib/engine` modules and fails if it reaches that module, or finds `fetch`, `XMLHttpRequest`, `sendBeacon`, `WebSocket` or `EventSource`.
2. **Browser test.** Type on `/`, `/keyboard` and `/transliteration`; after load there must be no request at all except same-origin static assets.
3. **CSP** keeps `connect-src 'self'`. No analytics. Cloudflare Web Analytics, Rocket Loader and similar injections stay off for this hostname.
4. **Typed text never travels in a URL.** No endpoint accepts it as a query or path parameter.
5. **Correction modal:** opened by a click, pre-filled from page memory, shows exactly what will be sent, editable, CC0 box unchecked, nothing sent before "Submit".
6. **Third-party script:** Turnstile is loaded only when a submit form is opened, never on page load of a keyboard page, because a script in the page can read the DOM.
7. **Server:** no request bodies, query strings, cookies, emails or IP addresses in logs. Cloudflare still sees request metadata at the edge; the privacy page says so.
8. Drafts may stay in `localStorage`; they are never synced.

## 3. Topology and deployment

### 3.1 Options

| Option | For | Against |
| --- | --- | --- |
| A. Separate `akshar-api` image and service | Smallest images; independent releases | Two digests to promote and roll back together; `publish-web.sh`, `deploy.sh`, ancestry and label checks all change; skew between web and API is possible |
| **B. One image, two services (chosen)** | One digest, atomic promote and rollback; `publish-web.sh` unchanged; OAuth, SMTP and voice keys and the voice volume exist only in `api`, not in the server-rendering process | Larger image (Go binary adds some tens of MB); `compose.yml` and `deploy.sh` need one manual install |
| C. One container running Node and Go under a supervisor | No new service | Both processes share every secret and the voice volume; hand-written supervision; one memory limit. Its advantage is gone anyway: new env values and a volume already require editing Compose |
| D. No Go, all in SvelteKit | Least work | Does not meet the requirement |

### 3.2 Shape

```text
Cloudflare edge ─ tunnel ─ 127.0.0.1:8090
                              │
                  website (node build, :3000)          read-only, cap_drop ALL
                     │ /api/v1/* forwarded             no new secrets, no voice volume
                     ▼
                  api (akshar-api serve, :8080)        read-only, cap_drop ALL, uid 10001
                     │            │
                  postgres     voice_data volume       egress: OAuth, SMTP, Turnstile
```

`website` must not `depend_on` `api`: the site and keyboards stay up when the API is down.

### 3.3 Image

Add to `website/Dockerfile` (Go source in `website/api/`, inside the existing build context and CI path filters):

```dockerfile
FROM --platform=$BUILDPLATFORM golang:1.25-bookworm AS api   # pin by digest
WORKDIR /src
COPY api/go.mod api/go.sum ./
RUN go mod download
COPY api/ ./
RUN CGO_ENABLED=0 GOOS=linux GOARCH=amd64 go build -trimpath -ldflags="-s -w" -o /out/akshar-api ./cmd/akshar-api

# in the runner stage, before USER node
COPY --from=api /out/akshar-api /app/bin/akshar-api
COPY --from=api /etc/ssl/certs/ca-certificates.crt /etc/ssl/certs/ca-certificates.crt
RUN install -d -o 10001 -g 10001 -m 0700 /var/lib/akshar/voice
```

The CA bundle is copied explicitly: Go needs system roots and the design must not depend on the slim base shipping them. `CMD ["node","build"]` and the web `HEALTHCHECK` stay. `smoke-web.sh` adds the label `org.projectakshar.api=1`.

### 3.4 Compose additions

Every new interpolation uses `${NAME:-}`, **never** `${NAME:?}`: the installed `production.env` does not have these names.

```yaml
  website:
    environment:                      # added to the existing list
      AKSHAR_API_ORIGIN: http://api:8080
      ADDRESS_HEADER: CF-Connecting-IP
      BODY_SIZE_LIMIT: 4M             # for audio; hooks.server.ts keeps every other write at 512 KiB or less

  api:
    image: ${AKSHAR_IMAGE:-ghcr.io/rajsitaula/akshar-web:stable}
    platform: linux/amd64
    command: ["/app/bin/akshar-api", "serve"]
    restart: unless-stopped
    init: true
    read_only: true
    user: "10001:10001"
    tmpfs: [/tmp]
    security_opt: [no-new-privileges:true]
    cap_drop: [ALL]
    pids_limit: 128
    mem_limit: 256m
    depends_on:
      postgres: { condition: service_healthy }
    volumes:
      - voice_data:/var/lib/akshar/voice
    healthcheck:
      test: ["CMD", "/app/bin/akshar-api", "healthcheck"]
      interval: 10s
      timeout: 5s
      start_period: 15s
      retries: 6
    environment:
      DATABASE_URL: postgres://akshar:${POSTGRES_PASSWORD:?Set POSTGRES_PASSWORD}@postgres:5432/akshar_lab
      AKSHAR_PUBLIC_ORIGIN: https://projectakshar.org
      AKSHAR_AUTH_SECRET: ${AKSHAR_AUTH_SECRET:-}
      GOOGLE_OAUTH_CLIENT_ID: ${GOOGLE_OAUTH_CLIENT_ID:-}
      GOOGLE_OAUTH_CLIENT_SECRET: ${GOOGLE_OAUTH_CLIENT_SECRET:-}
      GITHUB_OAUTH_CLIENT_ID: ${GITHUB_OAUTH_CLIENT_ID:-}
      GITHUB_OAUTH_CLIENT_SECRET: ${GITHUB_OAUTH_CLIENT_SECRET:-}
      AKSHAR_SMTP_HOST: ${AKSHAR_SMTP_HOST:-}
      AKSHAR_SMTP_PORT: ${AKSHAR_SMTP_PORT:-587}
      AKSHAR_SMTP_USERNAME: ${AKSHAR_SMTP_USERNAME:-}
      AKSHAR_SMTP_PASSWORD: ${AKSHAR_SMTP_PASSWORD:-}
      AKSHAR_SMTP_FROM: ${AKSHAR_SMTP_FROM:-}
      PUBLIC_TURNSTILE_SITE_KEY: ${PUBLIC_TURNSTILE_SITE_KEY:-}
      TURNSTILE_SECRET_KEY: ${TURNSTILE_SECRET_KEY:-}
      AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED: ${AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED:-false}
      AKSHAR_VOICE_DIR: /var/lib/akshar/voice
      AKSHAR_VOICE_MASTER_KEY: ${AKSHAR_VOICE_MASTER_KEY:-}
      AKSHAR_VOICE_MAX_TOTAL_BYTES: ${AKSHAR_VOICE_MAX_TOTAL_BYTES:-5368709120}
    logging:
      driver: json-file
      options: { max-size: "10m", max-file: "3" }

volumes:
  voice_data:
    name: ${AKSHAR_VOICE_VOLUME:-akshar-production-voice}
```

`ADDRESS_HEADER` is trustworthy only because 8090 is bound to loopback and only cloudflared reaches it. A self-host without Cloudflare must not copy that line. Existing routes already catch a missing header.

**Variable behaviour**

| Variable | When empty |
| --- | --- |
| `AKSHAR_API_ORIGIN` (website) | `/api/v1/*` answers `503 feature_unavailable` |
| `AKSHAR_AUTH_SECRET` (≥ 32 random bytes; HMAC key for codes and anonymous fingerprints) | accounts and `/api/v1` writes are off; the API still starts |
| Provider ID and secret pairs, SMTP | that sign-in method is not offered |
| `TURNSTILE_SECRET_KEY` | anonymous writes are refused in production (fail closed) |
| `AKSHAR_VOICE_MASTER_KEY` (32 bytes, base64) | voice collection is off whatever the flag says |

### 3.5 Deployment, rollout and rollback

`deploy.sh` changes (manual install):

```bash
has_api() { [[ $(docker image inspect --format '{{index .Config.Labels "org.projectakshar.api"}}' "$1") == 1 ]]; }
# activate(): start what the image can run
services=(website)
if has_api "$1"; then services+=(api); else compose "$1" rm -sf api || return 1; fi
compose "$1" up -d --no-deps --wait --wait-timeout 150 "${services[@]}" || return 1
# healthy(): keep both existing checks; for an API image also require /api/v1/health {ok:true}
```

**Order**

1. Merge the first API PR **after CI is green**. The timer deploys the image onto the old Compose file: `004` runs, the site behaves as before, the binary sits unused.
2. The owner installs the new `compose.yml` and `deploy.sh`, adds env values, then runs `up -d --wait website api` once. Without that manual step nothing starts `api`: the script exits early with "Already current".
3. Later releases deploy both services from one digest.

| Situation | Result |
| --- | --- |
| New image, old Compose | Works; API features unavailable |
| New image, new Compose | Full |
| Rollback to a pre-API image | `has_api` false: `api` removed, `/api/v1` unavailable, legacy features work, new tables idle |
| Rollback between API images | Both services return to the previous digest; schema stays (expand-only) |
| `api` unhealthy at deploy | Whole deploy rolls back to the previous digest |

`publish-web.sh` needs no change. Never run `compose down -v`.

### 3.6 CI and smoke test

- `website-publish.yml` `validate`: add `actions/setup-go`, `go vet`, `go test ./...` with a `postgres:16-alpine` service, pinned by SHA like the other actions.
- `smoke-web.sh` additionally: set a CI-unique `AKSHAR_VOICE_VOLUME` and remove it in `cleanup`; start `api` with `--wait`; assert `/api/v1/health` through port 18090; assert `/api/v1/features` reports `voice.collection=false`; assert a voice upload is refused; assert `/api/health` is still 200 with `api` stopped.
- Upgrade test: apply `001`–`003`, seed rows, apply the rest, compare row checksums.
- Rollback test: run the current `stable` image against the migrated database and require a healthy `/api/health`.

## 4. Go service

**Stack:** Go 1.25+, `net/http` `ServeMux` (method patterns), `pgx/v5` with `pgxpool`, `golang.org/x/oauth2`, `github.com/coreos/go-oidc/v3`, `golang.org/x/text/unicode/norm`. No ORM, no web framework.

```text
website/api/
  cmd/akshar-api/     serve | healthcheck | admin grant-role | jobs run
  internal/           config httpx auth account lab moderate points voice snapshot nepali store turnstile mail
```

**Forwarder** (`routes/api/v1/[...path]/+server.ts`, `fallback` handler):

- drops inbound `X-Akshar-*` and `X-Forwarded-*`; sets `X-Akshar-Client-IP` from `getClientAddress()`;
- passes method, path, body (streamed, `duplex: 'half'`), `Content-Type`, `Content-Length`, `Cookie`, `Origin`, `Sec-Fetch-Site`, `X-CSRF-Token`, `User-Agent`;
- `redirect: 'manual'` for OAuth; timeout 10 s, 65 s for audio upload;
- requires `Content-Length` on writes and caps it at 16 KiB (3 MiB for audio);
- returns `new Response(upstream.body, { status, headers: new Headers(upstream.headers) })`; a raw `fetch` response has immutable headers and `hooks.server.ts` sets headers on it.

**Limits and timeouts**

| Setting | Value |
| --- | --- |
| `ReadHeaderTimeout` / `ReadTimeout` / `WriteTimeout` / `IdleTimeout` | 5 s / 15 s / 30 s / 60 s (upload handler extends its read deadline to 60 s) |
| `MaxHeaderBytes` | 16 KiB |
| Request context | 5 s (export 30 s, snapshot build 120 s) |
| Pool | max 10, min 1, lifetime 1 h, idle 5 min, acquire within 2 s |
| Session settings | `statement_timeout=5s`, `lock_timeout=2s`, `idle_in_transaction_session_timeout=10s` |
| Shutdown | drain 10 s |

With Node's existing pools (10 + 5) the total stays far below PostgreSQL's default 100.

**Health:** `GET /healthz` (process), `GET /readyz` (database reachable and the newest migration it needs is recorded); public `GET /api/v1/health` maps to `readyz`. The website's `/api/health` is unchanged and does not depend on the API.

**Background jobs** run in `serve`, each under a PostgreSQL advisory lock: expire challenges and sessions, drop abandoned uploads, execute due account deletions, purge expired recordings, apply pending withdrawals.

**Validation parity:** `internal/nepali` ports `devanagari.ts` and the PII and spam filters of `validation.ts`. A shared vector file (`website/spec/nepali-validation-vectors.json`) is run by both Vitest and `go test`. Go's RE2 has no backreferences, so the repeated-character check must be written as a loop. All stored text is NFC.

## 5. Security

### 5.1 Sessions

- 256-bit random token; only its SHA-256 is stored. Cookie `__Host-akshar_session`; `HttpOnly; Secure; SameSite=Lax; Path=/` (`Lax` so the OAuth return works).
- Idle 14 days, absolute 30 days; 12 hours absolute for moderator and admin sessions.
- New token at sign-in and on role change. Users can list and revoke sessions.
- "Recent sign-in" (`last_auth_at` < 10 min) is required to export data, delete the account, or link and unlink a sign-in method.

### 5.2 CSRF, three layers

1. Go's `http.CrossOriginProtection` (checks `Sec-Fetch-Site` / `Origin`), with `AKSHAR_PUBLIC_ORIGIN` as a trusted origin because the forwarder changes `Host`.
2. Writes require `Content-Type: application/json` or `audio/wav`.
3. Authenticated writes require `X-CSRF-Token`, returned by `GET /api/v1/auth/session`.

OAuth start is a link (`GET`), not a form post: the CSP has `form-action 'self'`.

### 5.3 Authorisation

| Level | Means |
| --- | --- |
| A | anonymous; writes need Turnstile |
| U | signed in, account `active` |
| R | U with recent sign-in |
| M | role `moderator` or `admin` |
| Ad | role `admin` |

The shared `ADMIN_API_TOKEN` keeps working for the legacy `/admin` only; `/api/v1/mod/*` and `/admin/*` need a named account, so the audit trail names a person. The first admin is created after their first sign-in:
`docker compose ... exec api /app/bin/akshar-api admin grant-role --email <address> --role admin`.
Recommended in addition: Cloudflare Access on `/admin*`, `/api/admin/*`, `/moderate*`, `/api/v1/mod/*`, `/api/v1/admin/*`.

### 5.4 Rate limits (proposals)

Per-IP limits are in memory (one instance, bounded to 10,000 keys). Daily and e-mail limits are counted in the database so a restart does not reset them.

| Action | Limit |
| --- | --- |
| Sign-in e-mail | 3 / 15 min per address, 10 / h per IP, 200 / day total |
| OTP attempts | 5 per code |
| OAuth start | 20 / 10 min per IP |
| Submissions | anonymous 12 / 10 min per IP; signed in 60 / 10 min and 300 / day |
| Reviews | 45 / 10 min |
| Reports | 10 / 10 min |
| Voice uploads | 10 / 10 min, 30 / day, 100 MiB stored per user |
| Export, deletion requests | 3 / day |
| Moderation actions | 300 / 10 min |

`429` carries `Retry-After`.

## 6. REST API (`/api/v1`)

### 6.1 Conventions

- JSON, UTF-8, camelCase. Unknown fields are rejected. UUID identifiers. RFC 3339 UTC times.
- Success `{"ok":true,...}`; failure keeps today's shape: `{"ok":false,"code":"snake_case","errors":["..."],"existingId":null}`.
- Codes: 400 invalid, 401, 403 (`csrf_failed`, `forbidden`, `voice_collection_disabled`), 404, 409 (duplicate, state conflict), 413, 415, 422 (`pii_detected`, `audio_rejected`), 429, 503.
- Lists use `?cursor=&limit=` (default 20, max 100).
- `Cache-Control: no-store` unless noted.

### 6.2 Endpoints

| Method and path | Auth | Body cap | Notes |
| --- | --- | --- | --- |
| `GET /health` | A | | |
| `GET /features` | A | | `public, max-age=60`: sign-in methods, `accounts`, `voice.collection`, Turnstile site key |
| `GET /auth/{google\|github}/start?returnTo=` | A | | 303; `returnTo` must be a relative path |
| `GET /auth/{google\|github}/callback` | A | | `Referrer-Policy: no-referrer` |
| `POST /auth/email/start` | A + Turnstile | 4 KiB | always 202, whether or not the address has an account |
| `POST /auth/email/verify` | A | 4 KiB | link token or e-mail + 6-digit code |
| `GET /auth/session` | A | | `{user\|null, csrfToken, roles}` |
| `POST /auth/logout` | U | | |
| `GET`, `PATCH /me` | U | 4 KiB | display name, locale, leaderboard opt-in and name |
| `GET /me/identities`, `DELETE /me/identities/{id}` | U / R | | the last method cannot be removed |
| `GET /me/sessions`, `DELETE /me/sessions/{id}` | U | | |
| `GET /me/export` | R | | attachment |
| `POST`, `DELETE /me/deletion` | R / U | 1 KiB | request, cancel |
| `GET /me/submissions` | U | | |
| `POST /me/submissions/{id}/withdraw` | U | 1 KiB | |
| `POST /me/submissions/{id}/appeal` | U | 4 KiB | once |
| `GET /me/points` | U | | balances, ledger page, badges, streak |
| `GET /lab/tasks?mode=&variety=` | A | | excludes tasks the caller has answered |
| `POST /lab/submissions` | A or U | 16 KiB | all text modes and correction reports |
| `GET /lab/review-queue?mode=` | A or U | | no author, tallies or model labels |
| `POST /lab/submissions/{id}/reviews` | A or U | 4 KiB | |
| `POST /lab/submissions/{id}/reports` | A or U | 4 KiB | |
| `GET /leaderboard?period=all\|30d` | A | | `public, max-age=300`, opted-in only |
| `GET /daily-challenges` | A | | |
| `GET /voice/consent?locale=` | A | | current consent text and version |
| `GET /voice/prompts` | U | | 403 while collection is off |
| `POST /voice/recordings` | U | 8 KiB | records consent, reserves an upload |
| `PUT /voice/recordings/{id}/audio` | U (owner) | 3 MiB | `audio/wav`, once, within 15 min |
| `GET /me/recordings`, `GET /me/recordings/{id}/audio` | U | | works with collection off |
| `DELETE /me/recordings/{id}`, `POST /me/voice/withdrawals` | U | 2 KiB | works with collection off |
| `GET /mod/queue`, `GET /mod/submissions/{id}` | M | | the queue leaves out the moderator's own entries and counts them in `ownWaiting`; a submission includes its history |
| `POST /mod/submissions/{id}/decision` | M | 8 KiB | |
| `GET /mod/recordings/{id}/audio` | M | | each listen is audited |
| `POST /admin/tasks`, `POST /admin/tasks/{id}/publish\|retire` | Ad | 64 KiB | |
| `GET`, `POST /admin/snapshots`; `GET /admin/snapshots/{id}/download` | Ad | 8 KiB | JSONL + manifest |
| `PUT /admin/users/{id}/roles` | Ad | 1 KiB | |

### 6.3 Request schemas

```json
{
  "$id": "SubmissionRequest",
  "type": "object",
  "additionalProperties": false,
  "required": ["mode", "payload", "cc0Consent", "consentTextVersion"],
  "properties": {
    "mode": { "enum": ["transliteration","reverse_transliteration","translation","word_correction","best_suggestion","sentence_improvement","vocabulary_verify"] },
    "taskId": { "type": ["string","null"], "format": "uuid" },
    "payload": { "type": "object" },
    "variety": { "type": ["string","null"], "maxLength": 32, "description": "REGION_OPTIONS id from vocabTaxonomy" },
    "cc0Consent": { "const": true },
    "consentTextVersion": { "type": "string", "maxLength": 32 },
    "engineVersion": { "type": "string", "maxLength": 40 },
    "datasetVersion": { "type": "string", "maxLength": 40 },
    "clientBuild": { "type": "string", "maxLength": 40 },
    "turnstileToken": { "type": "string", "maxLength": 2048, "description": "required when anonymous" }
  }
}
```

`payload` by mode (`additionalProperties: false`; strings are trimmed and NFC-normalised before length checks):

| Mode | Fields (`*` required) | With `taskId`, taken from the task, not the client |
| --- | --- | --- |
| `transliteration` | `roman*`≤400, `devanagari*`≤500, `alternatives`≤12×80 | `roman` |
| `reverse_transliteration` | `devanagari*`≤500, `roman*`≤400, `alternatives`≤12×80 | `devanagari` |
| `translation` | `sourceLang*`, `sourceText*`≤500, `targetText*`≤500 | source language and text |
| `word_correction` | `observed*`≤120, `corrected*`≤120, `roman`≤80, `context`≤240 | `observed` |
| `best_suggestion` | `input*`≤120, `offered*`≤10, `chosen`≤120 or `noneFit:true` | `input`, `offered` |
| `sentence_improvement` | `original*`≤500, `improved*`≤500, `categories`≤5 of spelling, grammar, word_choice, punctuation, naturalness | `original` |
| `vocabulary_verify` | `word*`≤80, `verdict*`, `correction`≤80, `region` | `word` |

`voice_prompt` is not accepted here; it is created by the audio upload.

Response:

```json
{ "ok": true, "submission": { "id": "uuid", "mode": "translation", "status": "pending", "revision": 1 },
  "merged": false, "pointsPending": 10 }
```

`merged: true` means an identical live answer existed and this one was recorded as agreement with it. An identical entry in the legacy `contributions` table returns `409` with `existingId`.

```json
{ "$id": "Review", "additionalProperties": false, "required": ["verdict"],
  "properties": { "verdict": { "enum": ["agree","disagree","unsure"] }, "comment": { "type": "string", "maxLength": 300 }, "turnstileToken": { "type": "string" } } }

{ "$id": "Decision", "additionalProperties": false, "required": ["decision","revision","reason"],
  "properties": { "decision": { "enum": ["accept","reject","reopen","release"] }, "revision": { "type": "integer" },
                  "reason": { "type": "string", "minLength": 3, "maxLength": 600 } } }

{ "$id": "EmailStart", "additionalProperties": false, "required": ["email","turnstileToken"],
  "properties": { "email": { "type": "string", "format": "email", "maxLength": 254 }, "locale": { "enum": ["en","ne"] },
                  "returnTo": { "type": "string", "maxLength": 200 }, "turnstileToken": { "type": "string" } } }

{ "$id": "VoiceRecordingCreate", "additionalProperties": false, "required": ["taskId","consent"],
  "properties": { "taskId": { "type": "string", "format": "uuid" }, "variety": { "type": "string" },
    "consent": { "type": "object", "additionalProperties": false,
      "required": ["versionId","locale","store","trainingEval","publicDataset","attribution","adultConfirmed"],
      "properties": { "versionId": { "type": "string" }, "locale": { "enum": ["en","ne"] },
        "store": { "const": true }, "trainingEval": { "const": true }, "publicDataset": { "type": "boolean" },
        "attribution": { "type": "boolean" }, "adultConfirmed": { "const": true } } } } }
```

`Decision.revision` must equal the current revision, or `409 stale_revision`.

## 7. Accounts

### 7.1 Sign-in flows

- **Google:** OpenID Connect code flow with PKCE, `state` and `nonce`; scopes `openid email profile`; identity is `sub`; `email_verified` must be true.
- **GitHub:** OAuth code flow with `state` (and PKCE); scopes `read:user user:email`; identity is the numeric id; only the primary **verified** address is used. Provider access tokens are discarded after sign-in.
- **E-mail:** one message with a link and a 6-digit code, 10 minutes, single use. The link is `/auth/confirm#t=<token>`; the page consumes it only when the person presses the button, so mail scanners cannot, and the fragment stays out of logs.

Redirect URIs: `https://projectakshar.org/api/v1/auth/{google,github}/callback`.

### 7.2 Linking without duplicates

1. Known `(provider, subject)` → that account.
2. Unknown OAuth identity, verified e-mail matches an existing account → **no new account and no silent link.** Ask the person to sign in the way they did before, then confirm the link.
3. E-mail sign-in to the address of an existing account → sign in and add the `email` identity (control of the address is proven).
4. Otherwise create the account.

Addresses are trimmed and lower-cased; dots and `+` suffixes are left alone. `lower(primary_email)` is unique. Legacy public handles are **not** claimable: anyone could have typed them.

### 7.3 Data export

`GET /me/export` returns a versioned JSON file: profile, sign-in methods (no secrets), sessions, submissions with payloads and history, reviews and comments, points ledger, badges, voice consents and recording metadata with download links.

### 7.4 Account deletion and withdrawal

Request (recent sign-in) → sessions revoked, status `deletion_pending`, 7-day grace during which signing in can cancel. Recordings are deleted at once if the person asks. Then, in one transaction with `SET LOCAL akshar.purge='on'`:

| Data | Outcome |
| --- | --- |
| Identities, sessions, challenges | deleted |
| E-mail, names, leaderboard entry | erased; the `users` row stays as a tombstone |
| Submissions not yet accepted | withdrawn; typed payload rows deleted |
| Accepted CC0 text | stays (CC0 cannot be taken back), no longer attributable to a name |
| Review comments, appeal statements | erased |
| Recordings | files and keys destroyed; rows kept as `purged` with no audio data |
| Points ledger | kept, linked only to the tombstone; badges and activity days deleted |

The consent screens state this before anyone contributes.

### 7.5 Backups

Pre-deploy dumps hold personal data: keep the newest one plus any younger than 30 days, delete the rest. Each executed deletion is also appended (account id and time only) to a journal on the voice volume; after any restore, replay it before reopening writes.

## 8. Data and migrations

### 8.1 Rules

1. Applied files are never edited. Each new file is `NNN_name.sql` and records itself, as `001`–`003` do.
2. **Expand only:** no `DROP`, rename, type change, new constraint or `NOT NULL` on a table the previous image uses.
3. Each file runs in one transaction: no `CREATE INDEX CONCURRENTLY`.
4. `migrate.mjs` takes `pg_advisory_lock(hashtext('akshar-migrate'))` before reading the applied set, and releases it at the end.
5. Ship each file with the phase that uses it, so an unreleased design can still change. A later fix is a new file.

### 8.2 Plan

| File | Adds | Phase |
| --- | --- | --- |
| `001`–`003` (existing) | contributions, votes, reports, events; vocabulary items, votes, events | unchanged |
| `004_identity` | users, identities, sessions, challenges, roles, deletions, audit log | 1 |
| `005_lab_tasks` | sources, versioned tasks, submission envelope, eight typed tables | 2 |
| `006_moderation` | reviews, events, appeals, reports, splits, held-out list, snapshots | 2 |
| `007_points` | ledger, balances view, badges, activity days, challenges | 2 |
| `008_voice` | consent versions, consents, recording metadata, withdrawal ledger | 3 |

New names avoid collisions: `moderation_events` belongs to `001`, so the new table is `lab_moderation_events`.

### 8.3 Two sources of language data

Legacy tables remain authoritative for what they already hold and for their existing screens. New submissions go to `lab_submissions`. Intake checks the legacy content hash so the same entry is not collected twice. Snapshots read both, tagged by `origin`, so one split rule and one held-out list cover everything.

## 9. Language Lab: one envelope, eight typed modes

`lab_submissions` holds what every mode shares (owner, state, provenance, engine and dataset version, variety, hashes, consent). Each mode has its own table, its own Go `Evaluator` (canonical form, validation, agreement) and its own UI. A composite key `(submission_id, mode)` prevents a row landing in the wrong table.

| Mode | Canonical form for `content_hash` | Automatic checks | Peer review | Base points |
| --- | --- | --- | --- | --- |
| `transliteration` | lower-cased roman + NFC Devanagari | Latin input, Devanagari output | 3 agree | 5 |
| `reverse_transliteration` | NFC Devanagari + lower-cased roman | same, direction kept separate | 3 agree | 5 |
| `translation` | languages + both NFC texts | scripts match languages, length ratio flag | 3 agree | 10 |
| `word_correction` | observed + normalised correction | `checkNepaliEntry` on the correction | 3 agree | 5 |
| `best_suggestion` | input + choice | choice is one of the task's offers | 3 identical choices | 2 |
| `sentence_improvement` | original + improved | differs after normalisation | 3 agree | 10 |
| `vocabulary_verify` | word + verdict + correction/region | as `vocabRules.ts` | 3 agree | 2 |
| `voice_prompt` | SHA-256 of the PCM samples | audio pipeline (§11.4) | none (audio is not public) | 8 |

`content_hash` includes the task's source text where there is a task, so two tasks never collide.

**Provenance.** Every task names a `lab_sources` row with its licence. A task can be published only from a source whose licence is cleared (`public_export_allowed`, or an explicit internal-only approval). Unlicensed material, including the quarantined Academy-derived lists (`docs/CORPUS_GOVERNANCE.md`), is never used as task text. Engine and dataset versions are recorded on both task and submission, so a judgement about an engine suggestion is never read as a judgement about a later engine.

## 10. Moderation, export and points

### 10.1 States

```text
pending ──► validated ──► moderated ──► accepted ──► (reopen) moderated
   │                          │
   └──► rejected ◄────────────┘──► appealed ──► moderated ──► accepted | rejected
any non-final or accepted state ──► withdrawn (by the author)
```

- `validated`: passed automatic checks **and**, where the mode has peer review, three agreeing and no disagreeing reviews. Unlike the legacy queue, community agreement never publishes by itself.
- `moderated`: claimed by a moderator. `release` returns it to `validated`.
- A moderator may fast-track a `pending` item; each step is still written as its own event.
- A database trigger refuses any other transition, and refuses a moderator deciding their own submission.
- Disagreement, a `pii` report, or two other reports keep an item out of `validated` and put it at the top of the queue. PII-reported text is hidden from everyone but moderators at once.
- One appeal per submission, decided by a different moderator when there is one. With a single moderator this cannot be enforced (owner decision).
- Every change writes `lab_moderation_events`; role, task, snapshot and audio-access actions write `audit_log`. Both are append-only.

### 10.2 Dataset snapshots and leakage

- A snapshot is immutable once sealed: frozen payloads, per-item hash, manifest hash, filters, author, `name@version`. The same text snapshot always downloads byte-identically. A voice snapshot refers to audio by id and hash; audio deleted since sealing is left out of the download and listed as removed.
- `group_key` = near-duplicate key of the **Nepali** side, punctuation removed, in every mode. A group is assigned `train`/`dev`/`test` (80/10/10, from a salted hash) once, for ever; the database refuses a snapshot item whose split differs.
- Held-out benchmark keys are imported into `eval_exclusions`; the database refuses them in `train`.
- Only `accepted` (legacy: `verified`) items with a cleared licence. No contributor identifiers in payloads.
- Limit: near-key grouping does not catch paraphrases. Evaluation reports must say so.
- **No silent model deployment:** the API has no path that writes a dictionary, weight or engine file, and the site serves no snapshot to the engine. A model or dictionary change is a pull request naming the snapshot `name@version` and manifest hash, with benchmark results.
- Withdrawal removes an item from later snapshots. Sealed and downloaded copies are listed in the withdrawal record; copies already released cannot be recalled.

### 10.3 Points ledger

Append-only; balances are sums. Never written by the browser. Every row has a unique `idempotency_key` and the `rule_version`.

| Event | Ledger rows |
| --- | --- |
| Submitted (signed in) | `+base` pending |
| Accepted | `−base` pending (`pending_released`), `+base` verified |
| Rejected or withdrawn | `−base` pending |
| Reopened after acceptance, account abuse | `moderator_reversal` rows negating the verified rows |
| Review later matching the final decision | `+1` verified (`review_confirmed`) |

Keys look like `sub:{id}:r{revision}:accept`; reopening and appeals raise `revision`.

**Anti-spam:** duplicates earn nothing separately; no self-review; 200 pending points per day; choose-one modes count at most 100 per day; accounts younger than 24 h get half the caps; anonymous contributions earn nothing and are not retroactively claimable.

**Streaks:** days in Asia/Kathmandu with a contribution. Milestone points (7 and 30 days, proposal) count only days with at least one accepted item.

**Daily challenge:** up to three per day; progress is computed from that day's submissions; points are paid once, when enough of them are accepted.

**Badges** (thresholds are proposals): पहिलो अक्षर (1 accepted), शब्द साथी (25 word tasks), भाषा सहयोगी (50 across 3 modes), स्वर साथी (10 recordings), वाक्य साधक (25 sentence or translation), अक्षर संरक्षक (200 across 4 modes, account ≥ 90 days). A reversal that drops below the threshold revokes the badge.

**Leaderboard:** opt-in, off by default; shows a chosen name, verified points and badges only. Never e-mail, ids or pending points. Opting out disappears within the cache time (5 min). The existing `/contributors` handle board is separate and unchanged.

## 11. Voice Lab

### 11.1 The flag

`AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED` defaults to `false`; only the exact string `true` enables. Collection is effective only if **all** hold: flag, valid master key, writable volume, a published consent version, at least one active moderator. Otherwise `/features` reports it off and upload endpoints return `403 voice_collection_disabled`. Listing, download, deletion and withdrawal always work.

With collection off, the page may still let a visitor record and play back locally, clearly labelled as not uploadable.

### 11.2 Consent

Signed-in users only, so that people can later find and delete their recordings. Four separate boxes, none pre-ticked, plus the age confirmation. English drafts for legal review and Nepali translation:

1. *Upload and store this recording so it can be checked.* (required)
2. *Let Akshar use it to train and evaluate Nepali speech technology.* (required)
3. *Also allow it in a future public dataset.* (optional, off)
4. *Credit me by my chosen name if it is published.* (optional, off)
5. *I am 18 or older.* (required)

Consent is versioned text with a hash, stored per recording, never edited. Changing the wording means a new version. Making box 2 required is a choice to confirm: a recording that may not be used has no purpose here.

### 11.3 Client flow and headers

Record → listen → re-record or continue → tick boxes → **Submit**. Nothing leaves the browser before Submit; the microphone is released when recording stops. The browser captures with an AudioWorklet and encodes **16 kHz mono 16-bit WAV**, so the server needs no `ffmpeg` or media libraries.

Header changes: `microphone=(self)` on the voice route only; `media-src 'self' blob:` in CSP. A document keeps its `Permissions-Policy` through client-side navigation, so links to the voice page must use `data-sveltekit-reload`.

### 11.4 Server validation (in memory, before anything is written)

| Step | Rule (proposal; tune on real recordings) |
| --- | --- |
| Request | `audio/wav`, `Content-Length` ≤ 3 MiB, one upload per reservation |
| Container | `RIFF/WAVE`, PCM format 1, mono, 16-bit, 16 000 or 48 000 Hz; chunk sizes consistent; rewritten to a canonical header, dropping all metadata chunks |
| Duration | 0.5–30 s and within the prompt's own bounds |
| Silence | reject below −50 dBFS RMS, or under 20 % of 30 ms frames above the noise floor |
| Clipping | reject if more than 1 % of samples are at full scale; flag above 0.1 % |
| Corruption | reject constant signal, large DC offset, truncated data |
| Duplicate | SHA-256 of the samples |

Automatic checks cannot tell whether the words match the prompt or whether a second person or private information is audible. A human moderator does; guidance tells them to reject and delete in those cases.

### 11.5 Storage

- Path `/var/lib/akshar/voice/<2 hex>/<random>.wav.enc`, mode 0600, temp file + fsync + rename. Never under `static/` or any served directory, never bytes in PostgreSQL.
- AES-256-GCM with a random key per file, wrapped by the master key. Deleting the row's key makes leftover copies unreadable. **Losing the master key loses all recordings**; keep it in the owner's secret store.
- Quotas: 100 MiB per user, 5 GiB total (configurable); refuse new uploads when the volume is nearly full.
- Served only to the owner or a moderator, `private, no-store`, `nosniff`.
- The volume is not part of the database dump. Default: not backed up (loss is acceptable, extra copies are not). Any off-host backup must be encrypted and expire within 30 days.
- Retention: rejected recordings purged after 30 days; unused upload reservations after 15 min; rejected-by-validation audio is never written.

### 11.6 Deletion and withdrawal

| Request | Effect |
| --- | --- |
| Delete | file and key destroyed (target: immediately, at most 24 h), submission withdrawn |
| Withdraw training | left out of every later snapshot and training set |
| Withdraw public release | left out of every later public release |
| Withdraw attribution | name removed from later releases |

Each request is a row in `voice_requests` with request and completion times. The page shows this wording:

> Deleting removes your recording from our storage and from future datasets. A model that has already been trained with it cannot be made to forget it, and copies in a public dataset that was already released cannot be recalled.

Public dataset releases contain only accepted recordings with box 3, a new speaker pseudonym per release, and a name only with box 4.

## 12. Documents that must change before accounts or voice ship

`PRIVACY.md` and `/privacy` (accounts, session cookie, providers, e-mail sender, retention, deletion, voice; "no account required" stays true), `SECURITY.md` and `docs/THREAT_MODEL.md` (API, auth, uploads), `docs/LAB_MODERATION.md` (new states), `docs/PRODUCTION_DEPLOYMENT.md` (§3.5, key custody, restore runbook). The privacy text also needs a contact for data requests; today the only channel is a GitHub security advisory.

## 13. Delivery phases

| Phase | Content | Exit test |
| --- | --- | --- |
| 0 | F1, F2, migration lock, backup expiry | legacy tests pass; two visitors get separate limits on rajlab |
| 1 | Go skeleton, forwarder, image and Compose, `004`, sign-in, export, deletion | smoke and rollback tests; export and purge tests |
| 2 | `005`–`007`, seven text modes, moderation, points, snapshots | state-machine, idempotency and split tests; privacy browser test |
| 3 | `008`, Voice Lab, flag **off** | audio fixtures; deletion leaves no readable file |
| 3b | Owner turns the flag on | moderators, legal review, restore drill done |
| 4 (optional) | Port legacy routes to Go | response parity tests |

## 14. Verification

### 14.1 Done for this document

On `postgres:16-alpine` (arm64, throwaway): `001`–`003` applied with the repo's `migrate.mjs`, legacy rows seeded, `004`–`008` applied and re-run; a checksum of the seeded legacy rows was identical before and after; the old health query still worked; all files also applied in order with `psql` to an empty database, as the dev Compose file does. Refused as intended: editing or deleting a published task, a payload in the wrong mode's table, a task of another mode, a duplicate live answer, `pending → accepted`, self-moderation, editing audit or ledger rows, a double award, a split mismatch, a held-out item in `train`, changing or extending a sealed snapshot, consent without the age confirmation.

When this document was written, no Go, Compose or Docker change had been built; see §14.3 for the implementation.

### 14.2 Required of the implementation

Go unit and integration tests; shared validation vectors; upgrade and rollback tests (§3.6); authorisation table test covering every endpoint and level; CSRF and rate-limit tests; OAuth with a fake provider; audio fixtures (valid, silent, clipped, truncated, oversized, wrong format); purge test that scans the database and volume for the deleted user's data; the browser privacy test (§2.1).

### 14.3 Done for the implementation, and where it differs

Checked on an arm64 Raspberry Pi with Go 1.22 and `postgres:16-alpine`: `go vet`, `go test -race` including the PostgreSQL integration tests (`AKSHAR_TEST_DATABASE_URL`), two concurrent and one repeated run of `migrate.mjs`, and `npm run check`, `npm test`, `npm run build`. Not checked: an amd64 image, the CI workflow, behaviour on rajlab, finding F2 on the live host, real Google, GitHub and SMTP providers, and the browser privacy test of §2.1.

Differences from the sections above:

- **Go 1.22**, not 1.25 (the version available for local checks). `http.CrossOriginProtection` is reimplemented in `internal/httpx`. Go 1.22 no longer receives security fixes; raise the builder image and `go.mod` before the API handles real accounts.
- **`BODY_SIZE_LIMIT`** is `4M` in Compose; `lib/server/bodyLimit.ts`, applied in `hooks.server.ts`, refuses (on `Content-Length`) anything over 512 KiB except `PUT /api/v1/voice/recordings/{id}/audio` (4 MiB), and any body with no declared length.
- **Voice submissions** store `cc0_consent = FALSE`, enforced by a check constraint: a recording is covered by its own consent row, not by a CC0 dedication that was never asked for.
- Migrations add triggers that freeze sealed snapshots and published consent texts.
- The `voice-v1` consent wording in `008` is a draft awaiting legal review (§15, item 11).
- `website-publish.yml` (§3.6) has not been changed: no Go checks run in CI yet, apart from the image build in the smoke test.
- The `/auth/confirm` page that the sign-in e-mail links to is not built.

## 15. Owner decisions

**Needed to build Phase 1–2**

1. Approve topology B and the one manual Compose/`deploy.sh` install.
2. Register OAuth apps and supply `GOOGLE_OAUTH_CLIENT_ID/SECRET` and `GITHUB_OAUTH_CLIENT_ID/SECRET` (GitHub app under the project's own account). Google's consent screen needs the published privacy policy URL.
3. Choose an e-mail sender (SMTP credentials, `AKSHAR_SMTP_*`, SPF/DKIM/DMARC for the domain).
4. Generate and keep `AKSHAR_AUTH_SECRET`.
5. Name the moderators; allow same-moderator appeals while there is only one?
6. Licence for new text modes: CC0-1.0 as today (assumed)?
7. Minimum age and terms for accounts.
8. Point values, badge thresholds, caps.
9. Retention: 7-day deletion grace, 30-day backups.
10. A contact address for privacy requests.

**Needed before the voice flag**

11. Legal review (GDPR and Nepal's Individual Privacy Act, 2075), consent wording in both languages, box 2 required.
12. Licence for a future public voice dataset (CC0 cannot be withdrawn; decide before collecting).
13. Master key custody, disk quota, whether to back up audio at all.

**`/support`**

14. Which methods to show (for example GitHub Sponsors, eSewa, Khalti, bank QR) and the exact account details or QR images. Recommended: static links and images only. The backend processes no payment, stores no card or donor data and needs no webhook. A payment integration would be a separate design.

---

## Appendix A: migration SQL (tested, see §14.1)


### `website/db/migrations/004_identity.sql`

```sql
-- 004_identity.sql: accounts, sign-in, sessions, roles, audit. Additive only.

-- Shared guard for append-only tables. The only way past it is the audited account/voice purge,
-- which sets akshar.purge for its own transaction (SET LOCAL akshar.purge = 'on').
CREATE OR REPLACE FUNCTION akshar_append_only() RETURNS trigger AS $$
BEGIN
    IF current_setting('akshar.purge', true) = 'on' THEN
        IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
        RETURN NEW;
    END IF;
    RAISE EXCEPTION '% is append-only', TG_TABLE_NAME;
END;
$$ LANGUAGE plpgsql;

CREATE TABLE users (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    status TEXT NOT NULL DEFAULT 'active'
        CHECK (status IN ('active', 'disabled', 'deletion_pending', 'deleted')),
    primary_email TEXT,
    email_verified_at TIMESTAMPTZ,
    display_name TEXT,
    locale TEXT NOT NULL DEFAULT 'en' CHECK (locale IN ('en', 'ne')),
    leaderboard_opt_in BOOLEAN NOT NULL DEFAULT FALSE,
    leaderboard_name TEXT,
    adult_attested_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    deleted_at TIMESTAMPTZ,
    CHECK (NOT leaderboard_opt_in OR leaderboard_name IS NOT NULL)
);
CREATE UNIQUE INDEX users_email_uq ON users (lower(primary_email)) WHERE primary_email IS NOT NULL;
CREATE UNIQUE INDEX users_leaderboard_name_uq ON users (lower(leaderboard_name))
    WHERE leaderboard_name IS NOT NULL;

CREATE TABLE auth_identities (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id),
    provider TEXT NOT NULL CHECK (provider IN ('google', 'github', 'email')),
    -- Google `sub`, GitHub numeric id, or the normalised address. Never a GitHub login name.
    provider_subject TEXT NOT NULL,
    email TEXT,
    email_verified BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_used_at TIMESTAMPTZ,
    UNIQUE (provider, provider_subject),
    UNIQUE (user_id, provider)
);

CREATE TABLE sessions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    token_hash BYTEA NOT NULL UNIQUE,      -- SHA-256 of the cookie value
    user_id UUID NOT NULL REFERENCES users(id),
    csrf_token TEXT NOT NULL,
    auth_method TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_auth_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_seen_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    idle_expires_at TIMESTAMPTZ NOT NULL,
    absolute_expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ
);
CREATE INDEX sessions_user_idx ON sessions (user_id) WHERE revoked_at IS NULL;

CREATE TABLE auth_challenges (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    kind TEXT NOT NULL CHECK (kind IN ('oauth_state', 'email_link', 'link_pending')),
    secret_hash BYTEA NOT NULL,            -- state, or magic-link token
    otp_hash BYTEA,                        -- HMAC of the 6-digit code
    provider TEXT,
    email TEXT,
    user_id UUID REFERENCES users(id),
    data JSONB NOT NULL DEFAULT '{}'::jsonb, -- PKCE verifier, OIDC nonce, relative return path
    attempts INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ
);
CREATE INDEX auth_challenges_secret_idx ON auth_challenges (secret_hash);
CREATE INDEX auth_challenges_email_idx ON auth_challenges (email, created_at DESC);

CREATE TABLE user_roles (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id),
    role TEXT NOT NULL CHECK (role IN ('moderator', 'admin')),
    granted_by TEXT NOT NULL,
    granted_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    revoked_at TIMESTAMPTZ
);
CREATE UNIQUE INDEX user_roles_active_uq ON user_roles (user_id, role) WHERE revoked_at IS NULL;

CREATE TABLE account_deletions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id),
    requested_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    execute_after TIMESTAMPTZ NOT NULL,
    cancelled_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ
);
CREATE UNIQUE INDEX account_deletions_open_uq ON account_deletions (user_id)
    WHERE cancelled_at IS NULL AND completed_at IS NULL;

CREATE TABLE audit_log (
    seq BIGSERIAL PRIMARY KEY,
    actor_user_id UUID REFERENCES users(id),
    actor_label TEXT NOT NULL,
    action TEXT NOT NULL,
    target_type TEXT NOT NULL,
    target_id TEXT NOT NULL,
    detail JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE TRIGGER audit_log_append_only BEFORE UPDATE OR DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION akshar_append_only();

INSERT INTO schema_migrations (version) VALUES ('004_identity.sql') ON CONFLICT (version) DO NOTHING;
```

### `website/db/migrations/005_lab_tasks.sql`

```sql
-- 005_lab_tasks.sql: versioned tasks, one submission envelope, one typed table per mode.
-- The tables of 001-003 are not altered; their rows stay where they are.

CREATE DOMAIN lab_mode AS TEXT CHECK (VALUE IN (
    'transliteration', 'reverse_transliteration', 'translation', 'word_correction',
    'best_suggestion', 'sentence_improvement', 'vocabulary_verify', 'voice_prompt'
));

CREATE TABLE lab_sources (
    id TEXT PRIMARY KEY,
    title TEXT NOT NULL,
    licence TEXT NOT NULL,
    attribution TEXT,
    url TEXT,
    public_export_allowed BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
INSERT INTO lab_sources (id, title, licence, public_export_allowed)
VALUES ('community-cc0', 'Akshar Lab community contribution', 'CC0-1.0', TRUE);

CREATE TABLE lab_tasks (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    task_key TEXT NOT NULL,
    version INTEGER NOT NULL CHECK (version >= 1),
    mode lab_mode NOT NULL,
    payload JSONB NOT NULL,
    source_id TEXT NOT NULL REFERENCES lab_sources(id),
    engine_version TEXT,
    dataset_version TEXT,
    variety TEXT,
    status TEXT NOT NULL DEFAULT 'draft' CHECK (status IN ('draft', 'published', 'retired')),
    created_by UUID REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    published_at TIMESTAMPTZ,
    UNIQUE (task_key, version),
    UNIQUE (id, mode)
);
CREATE INDEX lab_tasks_open_idx ON lab_tasks (mode, published_at DESC) WHERE status = 'published';

-- A published task never changes under the answers given to it; a change is a new version.
CREATE FUNCTION lab_task_frozen() RETURNS trigger AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF OLD.status <> 'draft' THEN
            RAISE EXCEPTION 'published lab_tasks cannot be deleted; retire them';
        END IF;
        RETURN OLD;
    END IF;
    IF OLD.status <> 'draft' AND (
        NEW.status <> 'retired' OR (to_jsonb(NEW) - 'status') <> (to_jsonb(OLD) - 'status')
    ) THEN
        RAISE EXCEPTION 'published lab_tasks are immutable; create a new version';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER lab_tasks_frozen BEFORE UPDATE OR DELETE ON lab_tasks
    FOR EACH ROW EXECUTE FUNCTION lab_task_frozen();

CREATE TABLE lab_submissions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    mode lab_mode NOT NULL,
    task_id UUID,                              -- NULL for free-form reports and contributions
    user_id UUID REFERENCES users(id),
    anon_fingerprint TEXT,
    status TEXT NOT NULL DEFAULT 'pending' CHECK (status IN (
        'pending', 'validated', 'moderated', 'accepted', 'rejected', 'appealed', 'withdrawn'
    )),
    revision INTEGER NOT NULL DEFAULT 1 CHECK (revision >= 1),
    content_hash TEXT NOT NULL,                -- SHA-256 of the canonical NFC form, per mode
    group_key TEXT NOT NULL,                   -- near-duplicate key; decides the dataset split
    source_id TEXT NOT NULL DEFAULT 'community-cc0' REFERENCES lab_sources(id),
    variety TEXT,
    engine_version TEXT,
    dataset_version TEXT,
    client_build TEXT,
    cc0_consent BOOLEAN NOT NULL CHECK (cc0_consent),
    consent_text_version TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    decided_at TIMESTAMPTZ,
    CHECK (user_id IS NOT NULL OR anon_fingerprint IS NOT NULL),
    UNIQUE (id, mode),
    FOREIGN KEY (task_id, mode) REFERENCES lab_tasks (id, mode)
);
-- One live candidate per content. A second contributor's identical answer is recorded as an
-- agreeing review of that candidate, not as a second row.
CREATE UNIQUE INDEX lab_submissions_live_uq
    ON lab_submissions (mode, content_hash, COALESCE(task_id, '00000000-0000-0000-0000-000000000000'))
    WHERE status NOT IN ('rejected', 'withdrawn');
CREATE INDEX lab_submissions_queue_idx ON lab_submissions (status, mode, created_at);
CREATE INDEX lab_submissions_user_idx ON lab_submissions (user_id, created_at DESC);
CREATE INDEX lab_submissions_group_idx ON lab_submissions (group_key);

-- Typed payloads. The (submission_id, mode) key makes a row in the wrong table impossible.
CREATE TABLE sub_transliteration (
    submission_id UUID PRIMARY KEY,
    mode lab_mode NOT NULL DEFAULT 'transliteration' CHECK (mode = 'transliteration'),
    roman TEXT NOT NULL CHECK (char_length(roman) BETWEEN 1 AND 400),
    devanagari TEXT NOT NULL CHECK (char_length(devanagari) BETWEEN 1 AND 500),
    alternatives JSONB NOT NULL DEFAULT '[]'::jsonb,
    FOREIGN KEY (submission_id, mode) REFERENCES lab_submissions (id, mode) ON DELETE CASCADE
);
CREATE TABLE sub_reverse_transliteration (
    submission_id UUID PRIMARY KEY,
    mode lab_mode NOT NULL DEFAULT 'reverse_transliteration' CHECK (mode = 'reverse_transliteration'),
    devanagari TEXT NOT NULL CHECK (char_length(devanagari) BETWEEN 1 AND 500),
    roman TEXT NOT NULL CHECK (char_length(roman) BETWEEN 1 AND 400),
    alternatives JSONB NOT NULL DEFAULT '[]'::jsonb,
    FOREIGN KEY (submission_id, mode) REFERENCES lab_submissions (id, mode) ON DELETE CASCADE
);
CREATE TABLE sub_translation (
    submission_id UUID PRIMARY KEY,
    mode lab_mode NOT NULL DEFAULT 'translation' CHECK (mode = 'translation'),
    source_lang TEXT NOT NULL CHECK (source_lang IN ('en', 'ne')),
    source_text TEXT NOT NULL CHECK (char_length(source_text) BETWEEN 1 AND 500),
    target_lang TEXT NOT NULL CHECK (target_lang IN ('en', 'ne')),
    target_text TEXT NOT NULL CHECK (char_length(target_text) BETWEEN 1 AND 500),
    CHECK (source_lang <> target_lang),
    FOREIGN KEY (submission_id, mode) REFERENCES lab_submissions (id, mode) ON DELETE CASCADE
);
CREATE TABLE sub_word_correction (
    submission_id UUID PRIMARY KEY,
    mode lab_mode NOT NULL DEFAULT 'word_correction' CHECK (mode = 'word_correction'),
    observed TEXT NOT NULL CHECK (char_length(observed) BETWEEN 1 AND 120),
    corrected TEXT NOT NULL CHECK (char_length(corrected) BETWEEN 1 AND 120),
    roman TEXT CHECK (char_length(roman) <= 80),
    context TEXT CHECK (char_length(context) <= 240),
    CHECK (observed <> corrected),
    FOREIGN KEY (submission_id, mode) REFERENCES lab_submissions (id, mode) ON DELETE CASCADE
);
CREATE TABLE sub_best_suggestion (
    submission_id UUID PRIMARY KEY,
    mode lab_mode NOT NULL DEFAULT 'best_suggestion' CHECK (mode = 'best_suggestion'),
    input_text TEXT NOT NULL CHECK (char_length(input_text) BETWEEN 1 AND 120),
    offered JSONB NOT NULL,                    -- in the order shown
    chosen TEXT CHECK (char_length(chosen) <= 120),
    chosen_rank INTEGER CHECK (chosen_rank BETWEEN 1 AND 10),
    none_fit BOOLEAN NOT NULL DEFAULT FALSE,
    CHECK (none_fit <> (chosen IS NOT NULL)),
    FOREIGN KEY (submission_id, mode) REFERENCES lab_submissions (id, mode) ON DELETE CASCADE
);
CREATE TABLE sub_sentence_improvement (
    submission_id UUID PRIMARY KEY,
    mode lab_mode NOT NULL DEFAULT 'sentence_improvement' CHECK (mode = 'sentence_improvement'),
    original TEXT NOT NULL CHECK (char_length(original) BETWEEN 3 AND 500),
    improved TEXT NOT NULL CHECK (char_length(improved) BETWEEN 3 AND 500),
    categories TEXT[] NOT NULL DEFAULT '{}',
    CHECK (original <> improved),
    FOREIGN KEY (submission_id, mode) REFERENCES lab_submissions (id, mode) ON DELETE CASCADE
);
CREATE TABLE sub_vocabulary_verify (
    submission_id UUID PRIMARY KEY,
    mode lab_mode NOT NULL DEFAULT 'vocabulary_verify' CHECK (mode = 'vocabulary_verify'),
    word TEXT NOT NULL CHECK (char_length(word) BETWEEN 1 AND 80),
    verdict TEXT NOT NULL CHECK (verdict IN ('valid', 'misspelling', 'not_a_word', 'regional')),
    correction TEXT CHECK (char_length(correction) <= 80),
    region TEXT,
    CHECK (verdict <> 'misspelling' OR correction IS NOT NULL),
    CHECK (verdict <> 'regional' OR region IS NOT NULL),
    FOREIGN KEY (submission_id, mode) REFERENCES lab_submissions (id, mode) ON DELETE CASCADE
);
CREATE TABLE sub_voice_prompt (
    submission_id UUID PRIMARY KEY,
    mode lab_mode NOT NULL DEFAULT 'voice_prompt' CHECK (mode = 'voice_prompt'),
    prompt_text TEXT NOT NULL CHECK (char_length(prompt_text) BETWEEN 1 AND 500),
    recording_id UUID NOT NULL UNIQUE,         -- foreign key added in 008
    FOREIGN KEY (submission_id, mode) REFERENCES lab_submissions (id, mode) ON DELETE CASCADE
);

INSERT INTO schema_migrations (version) VALUES ('005_lab_tasks.sql') ON CONFLICT (version) DO NOTHING;
```

### `website/db/migrations/006_moderation.sql`

```sql
-- 006_moderation.sql: review, moderation, appeals, audit trail, frozen dataset snapshots.
-- The new event table is lab_moderation_events; 001 already owns `moderation_events`.

CREATE TABLE lab_reviews (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    submission_id UUID NOT NULL REFERENCES lab_submissions(id),
    revision INTEGER NOT NULL,
    reviewer_key TEXT NOT NULL,                -- 'u:<user id>' or 'a:<fingerprint>'
    reviewer_user_id UUID REFERENCES users(id),
    verdict TEXT NOT NULL CHECK (verdict IN ('agree', 'disagree', 'unsure')),
    comment TEXT CHECK (char_length(comment) <= 300),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (submission_id, revision, reviewer_key)
);
CREATE TRIGGER lab_reviews_append_only BEFORE UPDATE OR DELETE ON lab_reviews
    FOR EACH ROW EXECUTE FUNCTION akshar_append_only();

CREATE TABLE lab_moderation_events (
    seq BIGSERIAL PRIMARY KEY,
    submission_id UUID NOT NULL REFERENCES lab_submissions(id),
    actor_kind TEXT NOT NULL CHECK (actor_kind IN ('system', 'community', 'moderator', 'user')),
    actor_user_id UUID REFERENCES users(id),
    from_status TEXT,
    to_status TEXT NOT NULL,
    reason TEXT,
    detail JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CHECK (actor_kind <> 'moderator' OR actor_user_id IS NOT NULL)
);
CREATE INDEX lab_moderation_events_sub_idx ON lab_moderation_events (submission_id, seq);
CREATE TRIGGER lab_moderation_events_append_only BEFORE UPDATE OR DELETE ON lab_moderation_events
    FOR EACH ROW EXECUTE FUNCTION akshar_append_only();

CREATE FUNCTION lab_no_self_moderation() RETURNS trigger AS $$
BEGIN
    IF NEW.actor_kind = 'moderator' AND EXISTS (
        SELECT 1 FROM lab_submissions s
        WHERE s.id = NEW.submission_id AND s.user_id = NEW.actor_user_id
    ) THEN
        RAISE EXCEPTION 'a moderator cannot decide their own submission';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER lab_moderation_events_no_self BEFORE INSERT ON lab_moderation_events
    FOR EACH ROW EXECUTE FUNCTION lab_no_self_moderation();

CREATE FUNCTION lab_status_transition() RETURNS trigger AS $$
BEGIN
    IF NEW.status = OLD.status THEN RETURN NEW; END IF;
    IF NOT (OLD.status || '>' || NEW.status = ANY (ARRAY[
        'pending>validated', 'pending>rejected', 'pending>withdrawn',
        'validated>moderated', 'validated>withdrawn',
        'moderated>accepted', 'moderated>rejected', 'moderated>validated', 'moderated>withdrawn',
        'accepted>moderated', 'accepted>withdrawn',
        'rejected>appealed', 'rejected>withdrawn',
        'appealed>moderated', 'appealed>withdrawn'
    ])) THEN
        RAISE EXCEPTION 'illegal submission transition % -> %', OLD.status, NEW.status;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER lab_submissions_transition BEFORE UPDATE OF status ON lab_submissions
    FOR EACH ROW EXECUTE FUNCTION lab_status_transition();

CREATE TABLE lab_appeals (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    submission_id UUID NOT NULL REFERENCES lab_submissions(id),
    revision INTEGER NOT NULL,
    user_id UUID NOT NULL REFERENCES users(id),
    statement TEXT CHECK (char_length(statement) <= 600),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    resolved_at TIMESTAMPTZ,
    outcome TEXT CHECK (outcome IN ('upheld', 'overturned')),
    UNIQUE (submission_id)                     -- one appeal per submission
);

CREATE TABLE lab_reports (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    submission_id UUID NOT NULL REFERENCES lab_submissions(id),
    reporter_key TEXT NOT NULL,
    reason TEXT NOT NULL CHECK (reason IN ('spam', 'pii', 'abusive', 'wrong_language', 'copyright', 'other')),
    details TEXT CHECK (char_length(details) <= 400),
    resolved_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (submission_id, reporter_key)
);

-- A near-duplicate group is put in one split once, for ever.
CREATE TABLE lab_split_assignments (
    group_key TEXT PRIMARY KEY,
    split TEXT NOT NULL CHECK (split IN ('train', 'dev', 'test')),
    assigned_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (group_key, split)
);
CREATE TRIGGER lab_split_append_only BEFORE UPDATE OR DELETE ON lab_split_assignments
    FOR EACH ROW EXECUTE FUNCTION akshar_append_only();

-- Held-out benchmark material: may never be exported for training.
CREATE TABLE eval_exclusions (
    group_key TEXT PRIMARY KEY,
    reason TEXT NOT NULL,
    added_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE dataset_snapshots (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name TEXT NOT NULL,
    version INTEGER NOT NULL CHECK (version >= 1),
    filters JSONB NOT NULL,
    status TEXT NOT NULL DEFAULT 'building' CHECK (status IN ('building', 'sealed')),
    item_count INTEGER,
    manifest_sha256 TEXT,
    created_by UUID NOT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    sealed_at TIMESTAMPTZ,
    UNIQUE (name, version),
    CHECK (status = 'building' OR (item_count IS NOT NULL AND manifest_sha256 IS NOT NULL))
);

CREATE TABLE dataset_snapshot_items (
    snapshot_id UUID NOT NULL REFERENCES dataset_snapshots(id),
    -- Legacy rows (001-003) can be snapshotted too, so one split rule covers all data.
    origin TEXT NOT NULL CHECK (origin IN ('lab', 'contributions', 'vocab_items')),
    origin_id TEXT NOT NULL,
    submission_id UUID REFERENCES lab_submissions(id),
    revision INTEGER NOT NULL,
    group_key TEXT NOT NULL,
    split TEXT NOT NULL,
    payload JSONB NOT NULL,                    -- frozen copy, no contributor identifiers
    content_sha256 TEXT NOT NULL,
    PRIMARY KEY (snapshot_id, origin, origin_id),
    CHECK ((origin = 'lab') = (submission_id IS NOT NULL)),
    FOREIGN KEY (group_key, split) REFERENCES lab_split_assignments (group_key, split)
);

CREATE FUNCTION snapshot_item_guard() RETURNS trigger AS $$
BEGIN
    IF current_setting('akshar.purge', true) = 'on' THEN
        IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
        RETURN NEW;
    END IF;
    IF TG_OP <> 'INSERT' THEN
        RAISE EXCEPTION 'dataset_snapshot_items is append-only';
    END IF;
    IF (SELECT status FROM dataset_snapshots WHERE id = NEW.snapshot_id) <> 'building' THEN
        RAISE EXCEPTION 'snapshot is sealed';
    END IF;
    IF NEW.split = 'train' AND EXISTS (SELECT 1 FROM eval_exclusions e WHERE e.group_key = NEW.group_key) THEN
        RAISE EXCEPTION 'held-out item cannot enter the training split';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER dataset_snapshot_items_guard BEFORE INSERT OR UPDATE OR DELETE ON dataset_snapshot_items
    FOR EACH ROW EXECUTE FUNCTION snapshot_item_guard();

INSERT INTO schema_migrations (version) VALUES ('006_moderation.sql') ON CONFLICT (version) DO NOTHING;
```

### `website/db/migrations/007_points.sql`

```sql
-- 007_points.sql: server-side append-only points, badges, activity days, daily challenges.

CREATE TABLE points_ledger (
    seq BIGSERIAL PRIMARY KEY,
    id UUID NOT NULL UNIQUE DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id),
    bucket TEXT NOT NULL CHECK (bucket IN ('pending', 'verified')),
    delta INTEGER NOT NULL CHECK (delta <> 0),
    reason TEXT NOT NULL CHECK (reason IN (
        'submission_pending', 'pending_released', 'submission_accepted', 'review_confirmed',
        'daily_challenge', 'streak_milestone', 'moderator_reversal'
    )),
    source_type TEXT NOT NULL,
    source_id TEXT NOT NULL,
    idempotency_key TEXT NOT NULL UNIQUE,
    reverses_id UUID UNIQUE REFERENCES points_ledger(id),
    rule_version TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CHECK ((reason = 'moderator_reversal') = (reverses_id IS NOT NULL))
);
CREATE INDEX points_ledger_user_idx ON points_ledger (user_id, seq);
CREATE TRIGGER points_ledger_append_only BEFORE UPDATE OR DELETE ON points_ledger
    FOR EACH ROW EXECUTE FUNCTION akshar_append_only();

CREATE VIEW points_balances AS
SELECT user_id,
       COALESCE(SUM(delta) FILTER (WHERE bucket = 'pending'), 0)::BIGINT AS pending,
       COALESCE(SUM(delta) FILTER (WHERE bucket = 'verified'), 0)::BIGINT AS verified
FROM points_ledger GROUP BY user_id;

CREATE TABLE badges (
    key TEXT PRIMARY KEY,
    name_ne TEXT NOT NULL,
    name_en TEXT NOT NULL,
    rule JSONB NOT NULL
);
INSERT INTO badges (key, name_ne, name_en, rule) VALUES
    ('first_letter',     'पहिलो अक्षर',    'First Letter',     '{"accepted":1}'),
    ('word_friend',      'शब्द साथी',      'Word Friend',      '{"accepted":25,"modes":["word_correction","vocabulary_verify","best_suggestion"]}'),
    ('language_helper',  'भाषा सहयोगी',    'Language Helper',  '{"accepted":50,"distinct_modes":3}'),
    ('voice_friend',     'स्वर साथी',      'Voice Friend',     '{"accepted":10,"modes":["voice_prompt"]}'),
    ('sentence_adept',   'वाक्य साधक',     'Sentence Adept',   '{"accepted":25,"modes":["sentence_improvement","translation"]}'),
    ('akshar_guardian',  'अक्षर संरक्षक',  'Akshar Guardian',  '{"accepted":200,"distinct_modes":4,"account_age_days":90}');

CREATE TABLE user_badges (
    user_id UUID NOT NULL REFERENCES users(id),
    badge_key TEXT NOT NULL REFERENCES badges(key),
    awarded_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    revoked_at TIMESTAMPTZ,
    PRIMARY KEY (user_id, badge_key)
);

-- Days (Asia/Kathmandu) on which a user made a contribution; streaks are computed from these.
CREATE TABLE user_activity_days (
    user_id UUID NOT NULL REFERENCES users(id),
    day DATE NOT NULL,
    PRIMARY KEY (user_id, day)
);

CREATE TABLE daily_challenges (
    day DATE NOT NULL,
    key TEXT NOT NULL,
    mode lab_mode NOT NULL,
    target INTEGER NOT NULL CHECK (target BETWEEN 1 AND 50),
    points INTEGER NOT NULL CHECK (points BETWEEN 1 AND 100),
    PRIMARY KEY (day, key)
);

INSERT INTO schema_migrations (version) VALUES ('007_points.sql') ON CONFLICT (version) DO NOTHING;
```

### `website/db/migrations/008_voice.sql`

```sql
-- 008_voice.sql: versioned consent, recording metadata (never audio bytes), withdrawal ledger.

CREATE TABLE consent_versions (
    id TEXT NOT NULL,                          -- e.g. 'voice-v1'
    locale TEXT NOT NULL CHECK (locale IN ('en', 'ne')),
    body JSONB NOT NULL,                       -- the four labels and the explanation, as shown
    body_sha256 TEXT NOT NULL,
    published_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    retired_at TIMESTAMPTZ,
    PRIMARY KEY (id, locale)
);

CREATE TABLE voice_consents (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id),
    version_id TEXT NOT NULL,
    locale TEXT NOT NULL,
    allow_store BOOLEAN NOT NULL CHECK (allow_store),
    allow_training_eval BOOLEAN NOT NULL,
    allow_public_dataset BOOLEAN NOT NULL DEFAULT FALSE,
    allow_attribution BOOLEAN NOT NULL DEFAULT FALSE,
    adult_confirmed BOOLEAN NOT NULL CHECK (adult_confirmed),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    FOREIGN KEY (version_id, locale) REFERENCES consent_versions (id, locale)
);
CREATE TRIGGER voice_consents_append_only BEFORE UPDATE OR DELETE ON voice_consents
    FOR EACH ROW EXECUTE FUNCTION akshar_append_only();

CREATE TABLE voice_recordings (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id),
    consent_id UUID NOT NULL REFERENCES voice_consents(id),
    task_id UUID NOT NULL REFERENCES lab_tasks(id),
    state TEXT NOT NULL DEFAULT 'awaiting_upload'
        CHECK (state IN ('awaiting_upload', 'stored', 'invalid', 'withdrawn', 'purged')),
    storage_key TEXT UNIQUE,                   -- random; never derived from the user
    wrapped_key BYTEA,                         -- per-file key, encrypted with the master key
    bytes INTEGER CHECK (bytes BETWEEN 44 AND 3145728),
    sample_rate INTEGER CHECK (sample_rate IN (16000, 48000)),
    duration_ms INTEGER CHECK (duration_ms BETWEEN 500 AND 30000),
    pcm_sha256 TEXT,
    rms_dbfs REAL,
    clipped_ratio REAL,
    failure_code TEXT,
    variety TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    stored_at TIMESTAMPTZ,
    purged_at TIMESTAMPTZ,
    CHECK (state <> 'stored' OR (storage_key IS NOT NULL AND pcm_sha256 IS NOT NULL)),
    CHECK (state <> 'purged' OR (storage_key IS NULL AND wrapped_key IS NULL AND purged_at IS NOT NULL))
);
CREATE UNIQUE INDEX voice_recordings_audio_uq ON voice_recordings (pcm_sha256)
    WHERE state = 'stored';
CREATE INDEX voice_recordings_user_idx ON voice_recordings (user_id, created_at DESC);

ALTER TABLE sub_voice_prompt
    ADD CONSTRAINT sub_voice_prompt_recording_fk
    FOREIGN KEY (recording_id) REFERENCES voice_recordings(id);

CREATE TABLE voice_requests (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id),
    recording_id UUID REFERENCES voice_recordings(id),  -- NULL = every recording of the user
    kind TEXT NOT NULL CHECK (kind IN (
        'delete', 'withdraw_training', 'withdraw_public', 'withdraw_attribution'
    )),
    requested_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at TIMESTAMPTZ
);
CREATE INDEX voice_requests_open_idx ON voice_requests (requested_at) WHERE completed_at IS NULL;

INSERT INTO schema_migrations (version) VALUES ('008_voice.sql') ON CONFLICT (version) DO NOTHING;
```
