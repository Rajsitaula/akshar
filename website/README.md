# Akshar (अक्षर) Website & Akshar Language Lab

Official web portal, interactive Romanized Nepali Playground, and community-driven **Akshar Language Lab** for [Akshar (अक्षर)](https://github.com/Rajsitaula/akshar) - *"Your language. Your keyboard. Your privacy."*

## Stack

- **Framework:** SvelteKit 2 + Svelte 5 + TypeScript (strict mode)
- **Adapter:** `@sveltejs/adapter-node` (portable for self-hosted Linux and Docker)
- **Database:** PostgreSQL (`pg`) with SQL migrations (`db/migrations/`) and an automatic in-memory fallback store when `DATABASE_URL` is unset (for local dev, previews, and Vitest)
- **Testing:** Vitest (`src/lib/engine/parity.test.ts`, `src/lib/server/*.test.ts`) + `svelte-check`
- **Security:** Cloudflare Turnstile (optional in dev, strict when configured), sliding-window rate limiting, NFC Devanagari normalization, automated PII blocking, constant-time admin authentication, signed `HttpOnly` `SameSite=Strict` admin sessions

## Local Development

Requires **Node.js 22+** and **npm 10+**.

```bash
cd website
cp .env.example .env
npm install
npm run dev
```

Without `DATABASE_URL`, Akshar Lab automatically starts with a seeded in-memory store so every route - including `/lab`, `/lab/verify`, `/contributors`, and `/admin` - works out of the box.

To test the `/admin` moderation console locally, set `ADMIN_API_TOKEN` in `.env` (for example, `ADMIN_API_TOKEN=local-dev-token-change-me`).

## PostgreSQL Setup & Migrations

1. Set `DATABASE_URL` in `.env`, e.g.:
   ```bash
   DATABASE_URL=postgres://akshar:akshar@localhost:5432/akshar_lab
   ```
2. Apply schema migrations:
   ```bash
   npm run db:migrate
   ```

The initial migration lives at [db/migrations/001_init.sql](db/migrations/001_init.sql) and creates `schema_migrations`, `contributions`, `contribution_votes`, `abuse_reports`, and `moderation_events`.

`003_vocabulary_validation.sql` adds the word review tables (`vocab_items`, `vocab_votes`,
`vocab_events`); run `npm run db:migrate` before serving `/lab/words` against an existing database. See
[docs/linguistics/COMMUNITY_VALIDATION.md](../docs/linguistics/COMMUNITY_VALIDATION.md).

## Verification & Automated Tests

```bash
npm run check   # svelte-kit sync + svelte-check (0 errors)
npm test        # vitest run (transliteration parity, PII, validation, moderation, rate limiting)
npm run build   # production adapter-node build in ./build
```

## Docker Deployment (Production)

No production domain is hardcoded anywhere in this project. Configure `PUBLIC_APP_URL`, `ORIGIN`, `ADMIN_API_TOKEN`, `ADMIN_SESSION_SECRET`, `POSTGRES_PASSWORD`, and optional Cloudflare Turnstile keys via environment variables before deploying:

```bash
cd website
export PUBLIC_APP_URL=https://your-domain.example
export ORIGIN=https://your-domain.example
export POSTGRES_PASSWORD=$(openssl rand -hex 24)
export ADMIN_API_TOKEN=$(openssl rand -hex 32)
export ADMIN_SESSION_SECRET=$(openssl rand -hex 32)
# Optional anti-spam:
# export PUBLIC_TURNSTILE_SITE_KEY=...
# export TURNSTILE_SECRET_KEY=...

docker compose up -d --build
```

Health check endpoint: `GET /api/health`

## Environment Variables

| Variable | Required in Prod? | Purpose |
| --- | --- | --- |
| `PUBLIC_APP_URL` | Recommended | Public base URL (never hardcoded) |
| `ORIGIN` | Yes (SvelteKit Node) | Deployed origin for SvelteKit CSRF checks |
| `PUBLIC_GITHUB_REPO_URL` | Optional | Defaults to `https://github.com/Rajsitaula/akshar` |
| `DATABASE_URL` | **Yes** | PostgreSQL connection URL (falls back to in-memory with a warning if unset) |
| `PUBLIC_TURNSTILE_SITE_KEY` | Recommended | Cloudflare Turnstile widget site key |
| `TURNSTILE_SECRET_KEY` | Recommended | Cloudflare Turnstile server verification secret |
| `ADMIN_API_TOKEN` | **Yes** (for `/admin`) | Constant-time verified maintainer token (also accepted as `Authorization: Bearer`) |
| `ADMIN_SESSION_SECRET` | Recommended | HMAC signing key for admin session cookie (defaults to `ADMIN_API_TOKEN`) |

## License

- Website & playground source code: **Apache License 2.0**
- Verified community linguistic datasets submitted through Akshar Lab: **CC0-1.0 (Public Domain)**

## Official production deployment

For projectakshar.org, use the [rajlab/GHCR production runbook](../docs/PRODUCTION_DEPLOYMENT.md).
The Compose example above remains for local development/self-hosting; the
production timer uses the dedicated image-based stack, migrations, persistent
volume and rollback.
