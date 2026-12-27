// Package account is the signed-in person's own data: profile, sign-in methods, sessions, export
// and deletion.
package account

import (
	"encoding/json"
	"errors"
	"net/http"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/auth"
	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
	"github.com/Rajsitaula/akshar/website/api/internal/lab"
	"github.com/Rajsitaula/akshar/website/api/internal/nepali"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
	"github.com/Rajsitaula/akshar/website/api/internal/voice"
)

// Handlers serves /me.
type Handlers struct {
	Store    *store.Store
	Sessions *auth.Sessions
	Voice    *voice.Service
	Limiter  *httpx.Limiter
}

type profile struct {
	ID               string     `json:"id"`
	Status           string     `json:"status"`
	Email            *string    `json:"email"`
	DisplayName      *string    `json:"displayName"`
	Locale           string     `json:"locale"`
	LeaderboardOptIn bool       `json:"leaderboardOptIn"`
	LeaderboardName  *string    `json:"leaderboardName"`
	CreatedAt        time.Time  `json:"createdAt"`
	DeletionDue      *time.Time `json:"deletionDue"`
}

func (h *Handlers) profile(r *http.Request, userID string) (profile, error) {
	var p profile
	err := h.Store.QueryRow(r.Context(), `SELECT u.id, u.status, u.primary_email, u.display_name, u.locale,
			u.leaderboard_opt_in, u.leaderboard_name, u.created_at,
			(SELECT execute_after FROM account_deletions d WHERE d.user_id = u.id AND d.cancelled_at IS NULL AND d.completed_at IS NULL)
		FROM users u WHERE u.id = $1`, userID).Scan(&p.ID, &p.Status, &p.Email, &p.DisplayName, &p.Locale,
		&p.LeaderboardOptIn, &p.LeaderboardName, &p.CreatedAt, &p.DeletionDue)
	return p, err
}

// Get answers GET /me.
func (h *Handlers) Get(w http.ResponseWriter, r *http.Request) error {
	caller := auth.From(r)
	p, err := h.profile(r, caller.UserID)
	if err != nil {
		return err
	}
	roles := caller.Roles
	if roles == nil {
		roles = []string{}
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"user": p, "roles": roles})
}

// publicName cleans a name that other people will see.
func publicName(raw string, minLen, maxLen int) (string, error) {
	name := nepali.Clean(raw)
	n := len([]rune(name))
	if n < minLen || n > maxLen {
		return "", httpx.Invalid("The name is too short or too long.")
	}
	return name, lab.Screen(name)
}

// Patch answers PATCH /me: display name, locale, leaderboard opt-in and name.
func (h *Handlers) Patch(w http.ResponseWriter, r *http.Request) error {
	var in struct {
		DisplayName      *string `json:"displayName"`
		Locale           *string `json:"locale"`
		LeaderboardOptIn *bool   `json:"leaderboardOptIn"`
		LeaderboardName  *string `json:"leaderboardName"`
	}
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	ctx, userID := r.Context(), auth.From(r).UserID
	err := h.Store.Tx(ctx, func(tx pgx.Tx) error {
		var displayName, leaderboardName *string
		var locale string
		var optIn bool
		if err := tx.QueryRow(ctx, `SELECT display_name, locale, leaderboard_opt_in, leaderboard_name FROM users WHERE id = $1 FOR UPDATE`,
			userID).Scan(&displayName, &locale, &optIn, &leaderboardName); err != nil {
			return err
		}
		if in.DisplayName != nil {
			displayName = nil
			if *in.DisplayName != "" {
				name, err := publicName(*in.DisplayName, 1, 60)
				if err != nil {
					return err
				}
				displayName = &name
			}
		}
		if in.LeaderboardName != nil {
			leaderboardName = nil
			if *in.LeaderboardName != "" {
				name, err := publicName(*in.LeaderboardName, 2, 30)
				if err != nil {
					return err
				}
				leaderboardName = &name
			}
		}
		if in.Locale != nil {
			if *in.Locale != "en" && *in.Locale != "ne" {
				return httpx.Invalid("locale must be en or ne.")
			}
			locale = *in.Locale
		}
		if in.LeaderboardOptIn != nil {
			optIn = *in.LeaderboardOptIn
		}
		if optIn && leaderboardName == nil {
			return httpx.Invalid("Choose a leaderboard name before opting in.")
		}
		_, err := tx.Exec(ctx, `UPDATE users SET display_name = $2, locale = $3, leaderboard_opt_in = $4, leaderboard_name = $5,
			updated_at = NOW() WHERE id = $1`, userID, displayName, locale, optIn, leaderboardName)
		return err
	})
	if store.IsUnique(err, "users_leaderboard_name_uq") {
		return httpx.Fail(http.StatusConflict, "name_taken", "That leaderboard name is taken.")
	}
	if err != nil {
		return err
	}
	p, err := h.profile(r, userID)
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"user": p})
}

// Identities answers GET /me/identities: methods, never secrets or provider ids.
func (h *Handlers) Identities(w http.ResponseWriter, r *http.Request) error {
	rows, err := h.Store.Query(r.Context(), `SELECT id, provider, email, created_at, last_used_at FROM auth_identities
		WHERE user_id = $1 ORDER BY created_at`, auth.From(r).UserID)
	if err != nil {
		return err
	}
	type identity struct {
		ID         string     `json:"id"`
		Provider   string     `json:"provider"`
		Email      *string    `json:"email"`
		CreatedAt  time.Time  `json:"createdAt"`
		LastUsedAt *time.Time `json:"lastUsedAt"`
	}
	items, err := pgx.CollectRows(rows, pgx.RowToStructByPos[identity])
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"items": items})
}

// Unlink answers DELETE /me/identities/{id}; the last method cannot be removed.
func (h *Handlers) Unlink(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	ctx, userID := r.Context(), auth.From(r).UserID
	if err := h.Store.Tx(ctx, func(tx pgx.Tx) error {
		if _, err := tx.Exec(ctx, `SELECT 1 FROM users WHERE id = $1 FOR UPDATE`, userID); err != nil {
			return err
		}
		var owned bool
		var total int
		if err := tx.QueryRow(ctx, `SELECT COALESCE(bool_or(id = $2), FALSE), COUNT(*) FROM auth_identities WHERE user_id = $1`,
			userID, id).Scan(&owned, &total); err != nil {
			return err
		}
		if !owned {
			return httpx.NotFound()
		}
		if total < 2 {
			return httpx.Fail(http.StatusConflict, "last_identity", "You cannot remove your only sign-in method.")
		}
		_, err := tx.Exec(ctx, `DELETE FROM auth_identities WHERE id = $1`, id)
		return err
	}); err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, nil)
}

// ListSessions answers GET /me/sessions.
func (h *Handlers) ListSessions(w http.ResponseWriter, r *http.Request) error {
	caller := auth.From(r)
	rows, err := h.Store.Query(r.Context(), `SELECT id, auth_method, created_at, last_seen_at, id = $2 FROM sessions
		WHERE user_id = $1 AND revoked_at IS NULL AND idle_expires_at > NOW() AND absolute_expires_at > NOW()
		ORDER BY last_seen_at DESC`, caller.UserID, caller.SessionID)
	if err != nil {
		return err
	}
	type session struct {
		ID         string    `json:"id"`
		AuthMethod string    `json:"authMethod"`
		CreatedAt  time.Time `json:"createdAt"`
		LastSeenAt time.Time `json:"lastSeenAt"`
		Current    bool      `json:"current"`
	}
	items, err := pgx.CollectRows(rows, pgx.RowToStructByPos[session])
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"items": items})
}

// Revoke answers DELETE /me/sessions/{id}.
func (h *Handlers) Revoke(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	caller := auth.From(r)
	tag, err := h.Store.Exec(r.Context(), `UPDATE sessions SET revoked_at = NOW() WHERE id = $1 AND user_id = $2 AND revoked_at IS NULL`,
		id, caller.UserID)
	if err != nil {
		return err
	}
	if tag.RowsAffected() == 0 {
		return httpx.NotFound()
	}
	if id == caller.SessionID {
		h.Sessions.ClearCookie(w)
	}
	return httpx.JSON(w, http.StatusOK, nil)
}

var exportQueries = map[string]string{
	"signInMethods": `SELECT provider, email, created_at AS "createdAt", last_used_at AS "lastUsedAt" FROM auth_identities WHERE user_id = $1`,
	"sessions": `SELECT auth_method AS "authMethod", created_at AS "createdAt", last_seen_at AS "lastSeenAt", revoked_at AS "revokedAt"
		FROM sessions WHERE user_id = $1 ORDER BY created_at`,
	"submissions": `SELECT s.id, s.mode, s.status, s.revision, ` + lab.PayloadSQL + ` AS payload, s.variety, s.cc0_consent AS "cc0Consent",
		s.consent_text_version AS "consentTextVersion", s.created_at AS "createdAt",
		(SELECT jsonb_agg(jsonb_build_object('from', e.from_status, 'to', e.to_status, 'reason', e.reason, 'at', e.created_at) ORDER BY e.seq)
		 FROM lab_moderation_events e WHERE e.submission_id = s.id) AS history
		FROM lab_submissions s WHERE s.user_id = $1 ORDER BY s.created_at`,
	"reviews": `SELECT submission_id AS "submissionId", verdict, comment, created_at AS "createdAt" FROM lab_reviews WHERE reviewer_user_id = $1 ORDER BY created_at`,
	"appeals": `SELECT submission_id AS "submissionId", statement, outcome, created_at AS "createdAt" FROM lab_appeals WHERE user_id = $1`,
	"reports": `SELECT submission_id AS "submissionId", reason, details, created_at AS "createdAt" FROM lab_reports WHERE reporter_key = 'u:' || $1::uuid::text`,
	"pointsLedger": `SELECT bucket, delta, reason, source_type AS "sourceType", source_id AS "sourceId", rule_version AS "ruleVersion",
		created_at AS "createdAt" FROM points_ledger WHERE user_id = $1 ORDER BY seq`,
	"badges":        `SELECT badge_key AS "badge", awarded_at AS "awardedAt", revoked_at AS "revokedAt" FROM user_badges WHERE user_id = $1`,
	"voiceConsents": `SELECT version_id AS "versionId", locale, allow_store AS "store", allow_training_eval AS "trainingEval", allow_public_dataset AS "publicDataset", allow_attribution AS "attribution", created_at AS "createdAt" FROM voice_consents WHERE user_id = $1 ORDER BY created_at`,
	"voiceRecordings": `SELECT id, state, duration_ms AS "durationMs", variety, created_at AS "createdAt",
		CASE WHEN state = 'stored' THEN '/api/v1/me/recordings/' || id || '/audio' END AS "downloadPath"
		FROM voice_recordings WHERE user_id = $1 ORDER BY created_at`,
	"voiceRequests": `SELECT recording_id AS "recordingId", kind, requested_at AS "requestedAt", completed_at AS "completedAt" FROM voice_requests WHERE user_id = $1`,
	"translitReviews": `SELECT sentence_id AS "sentenceId", revision_no AS "revisionNo", review_mode AS "reviewMode", verdict,
		proposed_unicode AS "proposedUnicode", proposed_roman AS "proposedRoman", accepted_targets AS "acceptedTargets",
		corrected_grammar AS "correctedGrammar", notes, created_at AS "createdAt"
		FROM translit_reviews WHERE reviewer_user_id = $1 ORDER BY created_at`,
	"translitRomanContributions": `SELECT sentence_id AS "sentenceId", roman_text AS "romanText", created_at AS "createdAt"
		FROM translit_roman_contributions WHERE user_id = $1 ORDER BY created_at`,
}

const exportsPerDay = 3

// Export answers GET /me/export with everything held about the caller, as an attachment.
func (h *Handlers) Export(w http.ResponseWriter, r *http.Request) error {
	ctx, userID := r.Context(), auth.From(r).UserID
	var today int
	if err := h.Store.QueryRow(ctx, `SELECT COUNT(*) FROM audit_log WHERE actor_user_id = $1 AND action = 'account.export'
		AND created_at > NOW() - INTERVAL '1 day'`, userID).Scan(&today); err != nil {
		return err
	}
	if today >= exportsPerDay {
		return httpx.TooMany(86400)
	}
	p, err := h.profile(r, userID)
	if err != nil {
		return err
	}
	out := map[string]any{"exportVersion": 1, "generatedAt": time.Now().UTC(), "profile": p}
	for name, query := range exportQueries {
		var rows json.RawMessage
		if err := h.Store.QueryRow(ctx, `SELECT COALESCE(jsonb_agg(t), '[]'::jsonb) FROM (`+query+`) t`, userID).Scan(&rows); err != nil {
			return err
		}
		out[name] = rows
	}
	if err := store.Audit(ctx, h.Store, &userID, "user", "account.export", "user", userID, nil); err != nil {
		return err
	}
	w.Header().Set("Content-Disposition", `attachment; filename="akshar-data-export.json"`)
	return httpx.JSON(w, http.StatusOK, out)
}

var ruleDeletion = httpx.Rule{Name: "deletion", Max: 3, Window: 24 * time.Hour}

// DeletionGrace is how long a request can be cancelled by signing in again.
const DeletionGrace = 7 * 24 * time.Hour

// RequestDeletion answers POST /me/deletion: sessions end at once, erasure follows the grace.
func (h *Handlers) RequestDeletion(w http.ResponseWriter, r *http.Request) error {
	var in struct {
		DeleteRecordingsNow bool `json:"deleteRecordingsNow"`
	}
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	ctx, userID := r.Context(), auth.From(r).UserID
	if err := h.Limiter.Allow(ruleDeletion, userID); err != nil {
		return err
	}
	due := time.Now().UTC().Add(DeletionGrace)
	err := h.Store.Tx(ctx, func(tx pgx.Tx) error {
		if _, err := tx.Exec(ctx, `INSERT INTO account_deletions (user_id, execute_after) VALUES ($1, $2)`, userID, due); err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, `UPDATE users SET status = 'deletion_pending', updated_at = NOW() WHERE id = $1`, userID); err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, `UPDATE sessions SET revoked_at = NOW() WHERE user_id = $1 AND revoked_at IS NULL`, userID); err != nil {
			return err
		}
		return store.Audit(ctx, tx, &userID, "user", "account.deletion_requested", "user", userID, nil)
	})
	if store.IsUnique(err, "account_deletions_open_uq") {
		return httpx.Fail(http.StatusConflict, "state_conflict", "Deletion has already been requested.")
	}
	if err != nil {
		return err
	}
	if in.DeleteRecordingsNow {
		if err := h.Voice.PurgeUser(ctx, userID); err != nil {
			return err
		}
	}
	h.Sessions.ClearCookie(w)
	return httpx.JSON(w, http.StatusAccepted, map[string]any{"deletionDue": due})
}

// CancelDeletion answers DELETE /me/deletion.
func (h *Handlers) CancelDeletion(w http.ResponseWriter, r *http.Request) error {
	ctx, userID := r.Context(), auth.From(r).UserID
	err := h.Store.Tx(ctx, func(tx pgx.Tx) error {
		var id string
		err := tx.QueryRow(ctx, `UPDATE account_deletions SET cancelled_at = NOW()
			WHERE user_id = $1 AND cancelled_at IS NULL AND completed_at IS NULL RETURNING id`, userID).Scan(&id)
		if errors.Is(err, pgx.ErrNoRows) {
			return httpx.NotFound()
		}
		if err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, `UPDATE users SET status = 'active', updated_at = NOW() WHERE id = $1`, userID); err != nil {
			return err
		}
		return store.Audit(ctx, tx, &userID, "user", "account.deletion_cancelled", "user", userID, nil)
	})
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, nil)
}
