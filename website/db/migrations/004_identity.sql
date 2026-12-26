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
