// Package moderate is the named-moderator queue and the admin actions on tasks and roles.
package moderate

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"slices"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/auth"
	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
	"github.com/Rajsitaula/akshar/website/api/internal/lab"
	"github.com/Rajsitaula/akshar/website/api/internal/nepali"
	"github.com/Rajsitaula/akshar/website/api/internal/points"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
	"github.com/Rajsitaula/akshar/website/api/internal/voice"
)

var ruleModeration = httpx.Rule{Name: "moderation", Max: 300, Window: 10 * time.Minute}

// Handlers serves /mod/* and the task and role parts of /admin/*.
type Handlers struct {
	Store   *store.Store
	Limiter *httpx.Limiter
}

const flagCounts = `
	(SELECT COUNT(*) FROM lab_reports x WHERE x.submission_id = s.id AND x.resolved_at IS NULL) AS reports,
	EXISTS (SELECT 1 FROM lab_reports x WHERE x.submission_id = s.id AND x.resolved_at IS NULL AND x.reason = 'pii') AS pii,
	(SELECT COUNT(*) FROM lab_reviews v WHERE v.submission_id = s.id AND v.revision = s.revision AND v.verdict = 'agree') AS agree,
	(SELECT COUNT(*) FROM lab_reviews v WHERE v.submission_id = s.id AND v.revision = s.revision AND v.verdict = 'disagree') AS disagree`

type queueItem struct {
	ID        string          `json:"id"`
	Mode      string          `json:"mode"`
	Status    string          `json:"status"`
	Revision  int             `json:"revision"`
	Payload   json.RawMessage `json:"payload"`
	CreatedAt time.Time       `json:"createdAt"`
	Reports   int             `json:"reports"`
	PII       bool            `json:"pii"`
	Agree     int             `json:"agree"`
	Disagree  int             `json:"disagree"`
}

var queueStatuses = []string{"pending", "validated", "moderated", "accepted", "rejected", "appealed", "withdrawn"}

// notOwn keeps a moderator's own entries out of a list: nobody may decide their own entry, so
// another moderator gets it. $1 is the moderator. A voice entry also counts as own by its recording.
const notOwn = `s.user_id IS DISTINCT FROM $1::uuid AND NOT EXISTS (SELECT 1 FROM sub_voice_prompt p
	JOIN voice_recordings v ON v.id = p.recording_id WHERE p.submission_id = s.id AND v.user_id = $1::uuid)`

// Queue answers GET /mod/queue: disputed and reported items first, then appeals. The moderator's
// own entries are left out; ownWaiting says how many of them wait for somebody else.
func (h *Handlers) Queue(w http.ResponseWriter, r *http.Request) error {
	status, mode := r.URL.Query().Get("status"), r.URL.Query().Get("mode")
	if status != "" && !slices.Contains(queueStatuses, status) {
		return httpx.Invalid("status is not known.")
	}
	offset, limit, err := httpx.Page(r)
	if err != nil {
		return err
	}
	moderator := auth.From(r).UserID
	rows, err := h.Store.Query(r.Context(), `WITH q AS (
			SELECT s.id, s.mode, s.status, s.revision, `+lab.PayloadSQL+` AS payload, s.created_at, `+flagCounts+`
			FROM lab_submissions s
			WHERE CASE WHEN $2 = '' THEN s.status IN ('pending', 'validated', 'moderated', 'appealed') ELSE s.status = $2 END
			  AND ($3 = '' OR s.mode = $3) AND `+notOwn+`)
		SELECT * FROM q ORDER BY (pii OR disagree > 0 OR reports >= 2) DESC,
			status = 'appealed' DESC, status = 'validated' DESC, created_at, id LIMIT $4 OFFSET $5`,
		moderator, status, mode, limit+1, offset)
	if err != nil {
		return err
	}
	items, err := pgx.CollectRows(rows, pgx.RowToStructByPos[queueItem])
	if err != nil {
		return err
	}
	var ownWaiting int
	if err := h.Store.QueryRow(r.Context(), `SELECT COUNT(*) FROM lab_submissions s
		WHERE s.status IN ('pending', 'validated', 'moderated', 'appealed') AND NOT (`+notOwn+`)`, moderator).Scan(&ownWaiting); err != nil {
		return err
	}
	next := httpx.NextCursor(offset, limit, len(items))
	return httpx.JSON(w, http.StatusOK, map[string]any{
		"items": items[:min(limit, len(items))], "nextCursor": next, "ownWaiting": ownWaiting,
	})
}

// jsonList returns the rows of a query as a JSON array, built by the database.
func (h *Handlers) jsonList(ctx context.Context, query string, args ...any) (json.RawMessage, error) {
	var out json.RawMessage
	err := h.Store.QueryRow(ctx, `SELECT COALESCE(jsonb_agg(t), '[]'::jsonb) FROM (`+query+`) t`, args...).Scan(&out)
	return out, err
}

// Submission answers GET /mod/submissions/{id}, with its whole history.
func (h *Handlers) Submission(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	ctx := r.Context()
	var submission json.RawMessage
	err = h.Store.QueryRow(ctx, `SELECT jsonb_build_object('id', s.id, 'mode', s.mode, 'status', s.status, 'revision', s.revision,
			'payload', `+lab.PayloadSQL+`, 'taskId', s.task_id, 'authorUserId', s.user_id, 'variety', s.variety,
			'engineVersion', s.engine_version, 'datasetVersion', s.dataset_version, 'sourceId', s.source_id,
			'createdAt', s.created_at, 'decidedAt', s.decided_at)
		FROM lab_submissions s WHERE s.id = $1`, id).Scan(&submission)
	if errors.Is(err, pgx.ErrNoRows) {
		return httpx.NotFound()
	}
	if err != nil {
		return err
	}
	events, err := h.jsonList(ctx, `SELECT actor_kind AS "actorKind", actor_user_id AS "actorUserId", from_status AS "from",
		to_status AS "to", reason, created_at AS "createdAt" FROM lab_moderation_events WHERE submission_id = $1 ORDER BY seq`, id)
	if err != nil {
		return err
	}
	reviews, err := h.jsonList(ctx, `SELECT revision, verdict, comment, reviewer_user_id IS NOT NULL AS "signedIn",
		created_at AS "createdAt" FROM lab_reviews WHERE submission_id = $1 ORDER BY created_at`, id)
	if err != nil {
		return err
	}
	reports, err := h.jsonList(ctx, `SELECT reason, details, resolved_at AS "resolvedAt", created_at AS "createdAt"
		FROM lab_reports WHERE submission_id = $1 ORDER BY created_at`, id)
	if err != nil {
		return err
	}
	appeals, err := h.jsonList(ctx, `SELECT revision, statement, outcome, created_at AS "createdAt", resolved_at AS "resolvedAt"
		FROM lab_appeals WHERE submission_id = $1 ORDER BY created_at`, id)
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{
		"submission": submission, "events": events, "reviews": reviews, "reports": reports, "appeals": appeals,
	})
}

type subject struct {
	id, status, mode string
	revision         int
	author           *string
}

// appealGuard refuses the moderator who rejected an entry deciding its appeal, when another
// moderator exists. With a single moderator this cannot be enforced.
func appealGuard(ctx context.Context, tx pgx.Tx, id, moderator string) error {
	var blocked bool
	err := tx.QueryRow(ctx, `SELECT EXISTS (SELECT 1 FROM lab_appeals WHERE submission_id = $1 AND resolved_at IS NULL)
		AND (SELECT actor_user_id FROM lab_moderation_events
		     WHERE submission_id = $1 AND actor_kind = 'moderator' AND to_status = 'rejected' ORDER BY seq DESC LIMIT 1) = $2
		AND EXISTS (SELECT 1 FROM user_roles ur JOIN users u ON u.id = ur.user_id
		     WHERE ur.revoked_at IS NULL AND u.status = 'active' AND ur.user_id <> $2
		       AND ur.user_id IS DISTINCT FROM (SELECT user_id FROM lab_submissions WHERE id = $1))`,
		id, moderator).Scan(&blocked)
	if err != nil {
		return err
	}
	if blocked {
		return httpx.Fail(http.StatusConflict, "other_moderator_required", "Another moderator must decide this appeal.")
	}
	return nil
}

func decide(ctx context.Context, tx pgx.Tx, s subject, decision, reason, moderator string) (string, error) {
	conflict := httpx.Fail(http.StatusConflict, "state_conflict", "That decision is not possible from the current state.")
	step := func(to, why string) error {
		err := lab.Transition(ctx, tx, s.id, s.status, to, "moderator", &moderator, why)
		s.status = to
		return err
	}
	// Every step of a fast-tracked item is written as its own event.
	walk := func(path ...string) error {
		for _, to := range path {
			if err := step(to, reason); err != nil {
				return err
			}
		}
		return nil
	}
	finish := func(final, verdict, outcome string) error {
		if _, err := tx.Exec(ctx, `UPDATE lab_appeals SET resolved_at = NOW(), outcome = $2
			WHERE submission_id = $1 AND resolved_at IS NULL`, s.id, outcome); err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, `UPDATE lab_reports SET resolved_at = NOW() WHERE submission_id = $1 AND resolved_at IS NULL`, s.id); err != nil {
			return err
		}
		if s.author != nil {
			var err error
			if final == "accepted" {
				err = points.Accept(ctx, tx, *s.author, s.id, s.revision)
			} else {
				err = points.Release(ctx, tx, *s.author, s.id, s.revision)
			}
			if err != nil {
				return err
			}
		}
		if err := points.ConfirmReviews(ctx, tx, s.id, verdict); err != nil {
			return err
		}
		if s.author == nil {
			return nil
		}
		if err := points.Badges(ctx, tx, *s.author); err != nil {
			return err
		}
		if final == "accepted" {
			return points.Milestones(ctx, tx, *s.author, s.id)
		}
		return nil
	}

	if decision == "accept" || decision == "reject" {
		if err := appealGuard(ctx, tx, s.id, moderator); err != nil {
			return "", err
		}
	}
	var err error
	switch decision {
	case "accept":
		switch s.status {
		case "pending":
			err = walk("validated", "moderated", "accepted")
		case "validated", "appealed":
			err = walk("moderated", "accepted")
		case "moderated":
			err = walk("accepted")
		default:
			return "", conflict
		}
		if err == nil {
			err = finish("accepted", "agree", "overturned")
		}
	case "reject":
		switch s.status {
		case "pending", "moderated":
			err = walk("rejected")
		case "validated", "appealed":
			err = walk("moderated", "rejected")
		default:
			return "", conflict
		}
		if err == nil {
			err = finish("rejected", "disagree", "upheld")
		}
	case "reopen":
		if s.status != "accepted" {
			return "", conflict
		}
		if _, err = tx.Exec(ctx, `UPDATE lab_submissions SET revision = revision + 1 WHERE id = $1`, s.id); err != nil {
			return "", err
		}
		if err = walk("moderated"); err == nil {
			err = points.Reverse(ctx, tx, s.id)
		}
		if err == nil && s.author != nil {
			err = points.Badges(ctx, tx, *s.author)
		}
	case "release":
		if s.status != "moderated" {
			return "", conflict
		}
		err = walk("validated")
	default:
		return "", httpx.Invalid("decision must be accept, reject, reopen or release.")
	}
	return s.status, err
}

// Decide answers POST /mod/submissions/{id}/decision.
func (h *Handlers) Decide(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	var in struct {
		Decision string `json:"decision"`
		Revision int    `json:"revision"`
		Reason   string `json:"reason"`
	}
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	reason := nepali.Clean(in.Reason)
	if n := len([]rune(reason)); n < 3 || n > 600 {
		return httpx.Invalid("reason must be 3 to 600 characters.")
	}
	moderator := auth.From(r).UserID
	if err := h.Limiter.Allow(ruleModeration, moderator); err != nil {
		return err
	}
	ctx := r.Context()
	var status string
	var revision int
	if err := h.Store.Tx(ctx, func(tx pgx.Tx) error {
		s := subject{id: id}
		err := tx.QueryRow(ctx, `SELECT status, mode, revision, user_id FROM lab_submissions WHERE id = $1 FOR UPDATE`, id).
			Scan(&s.status, &s.mode, &s.revision, &s.author)
		if errors.Is(err, pgx.ErrNoRows) {
			return httpx.NotFound()
		}
		if err != nil {
			return err
		}
		if in.Revision != s.revision {
			return httpx.Fail(http.StatusConflict, "stale_revision", "This entry changed since you opened it.")
		}
		if s.author != nil && *s.author == moderator {
			return httpx.Fail(http.StatusForbidden, "self_moderation", "You cannot decide your own entry.")
		}
		if s.mode == "voice_prompt" {
			if err := voice.SyncSubmissionDecision(ctx, tx, s.id, in.Decision, moderator, reason); err != nil {
				return err
			}
		}
		if status, err = decide(ctx, tx, s, in.Decision, reason, moderator); err != nil {
			return err
		}
		return tx.QueryRow(ctx, `SELECT revision FROM lab_submissions WHERE id = $1`, id).Scan(&revision)
	}); err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{
		"submission": map[string]any{"id": id, "status": status, "revision": revision},
	})
}
