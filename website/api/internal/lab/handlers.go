package lab

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"regexp"
	"slices"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/auth"
	"github.com/Rajsitaula/akshar/website/api/internal/config"
	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
	"github.com/Rajsitaula/akshar/website/api/internal/nepali"
	"github.com/Rajsitaula/akshar/website/api/internal/points"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
	"github.com/Rajsitaula/akshar/website/api/internal/turnstile"
)

var (
	ruleSubmitAnon   = httpx.Rule{Name: "submit_anon", Max: 12, Window: 10 * time.Minute}
	ruleSubmitSigned = httpx.Rule{Name: "submit_user", Max: 120, Window: 1 * time.Minute}
	ruleReview       = httpx.Rule{Name: "review", Max: 120, Window: 1 * time.Minute}
	ruleReport       = httpx.Rule{Name: "report", Max: 10, Window: 10 * time.Minute}
)

const submissionsPerDay = 1000

var uuidRe = regexp.MustCompile(`^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$`)

// UUID reports whether s can be used as an id, so a bad one is a 404 and not a database error.
func UUID(s string) bool { return uuidRe.MatchString(s) }

// PathID reads the {id} path segment.
func PathID(r *http.Request) (string, error) {
	if id := r.PathValue("id"); UUID(id) {
		return id, nil
	}
	return "", httpx.NotFound()
}

// Handlers serves the Language Lab.
type Handlers struct {
	Cfg       *config.Config
	Store     *store.Store
	Limiter   *httpx.Limiter
	Turnstile *turnstile.Verifier
}

// caller identifies who is writing: a signed-in user or an anonymous fingerprint.
type caller struct {
	userID      *string
	fingerprint *string
	key         string // 'u:<id>' or 'a:<fingerprint>'
	rateKey     string
}

// who resolves the caller. An anonymous write must pass Turnstile.
func (h *Handlers) who(r *http.Request, rule httpx.Rule, anonRule *httpx.Rule, token string) (caller, error) {
	if p := auth.From(r); p != nil && p.Status == "active" {
		return caller{userID: &p.UserID, key: "u:" + p.UserID, rateKey: p.UserID}, h.Limiter.Allow(rule, p.UserID)
	}
	ip, network := httpx.ClientIP(r), httpx.ClientNetwork(r)
	applied := rule
	if anonRule != nil {
		applied = *anonRule
	}
	if err := h.Limiter.Allow(applied, network); err != nil {
		return caller{}, err
	}
	if err := h.Turnstile.Verify(r.Context(), token, ip); err != nil {
		return caller{}, err
	}
	fp := auth.Fingerprint(h.Cfg.AuthSecret, r)
	return caller{fingerprint: &fp, key: "a:" + fp, rateKey: network}, nil
}

// reader identifies the caller of a read, without any verification.
func (h *Handlers) reader(r *http.Request) (userID, fingerprint *string, key string) {
	if p := auth.From(r); p != nil {
		return &p.UserID, nil, "u:" + p.UserID
	}
	fp := auth.Fingerprint(h.Cfg.AuthSecret, r)
	return nil, &fp, "a:" + fp
}

type task struct {
	ID             string          `json:"id"`
	Mode           string          `json:"mode"`
	Payload        json.RawMessage `json:"payload"`
	Variety        *string         `json:"variety"`
	EngineVersion  *string         `json:"engineVersion"`
	DatasetVersion *string         `json:"datasetVersion"`
}

// Tasks answers GET /lab/tasks: published tasks the caller has not answered, least-answered first.
func (h *Handlers) Tasks(w http.ResponseWriter, r *http.Request) error {
	mode, variety := r.URL.Query().Get("mode"), r.URL.Query().Get("variety")
	if mode != "" && !slices.Contains(TextModes, mode) {
		return httpx.Invalid("mode is not one of the text modes.")
	}
	if variety != "" && !slices.Contains(Regions, variety) {
		return httpx.Invalid("variety is not known.")
	}
	_, limit, err := httpx.Page(r)
	if err != nil {
		return err
	}
	userID, fingerprint, key := h.reader(r)
	rows, err := h.Store.Query(r.Context(), `SELECT t.id, t.mode, t.payload, t.variety, t.engine_version, t.dataset_version
		FROM lab_tasks t
		WHERE t.status = 'published' AND t.mode <> 'voice_prompt'
		  AND ($1 = '' OR t.mode = $1) AND ($2 = '' OR t.variety IS NULL OR t.variety = $2)
		  AND NOT EXISTS (SELECT 1 FROM lab_submissions s WHERE s.task_id = t.id
		      AND (s.user_id = $3::uuid OR s.anon_fingerprint = $4
		           OR EXISTS (SELECT 1 FROM lab_reviews v WHERE v.submission_id = s.id AND v.reviewer_key = $5)))
		ORDER BY (SELECT COUNT(*) FROM lab_submissions s2
			WHERE s2.task_id = t.id AND s2.status NOT IN ('rejected', 'withdrawn')) ASC, random()
		LIMIT $6`, mode, variety, userID, fingerprint, key, limit)
	if err != nil {
		return err
	}
	tasks, err := pgx.CollectRows(rows, pgx.RowToStructByPos[task])
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"tasks": tasks})
}

type submissionRequest struct {
	Mode               string          `json:"mode"`
	TaskID             *string         `json:"taskId"`
	Payload            json.RawMessage `json:"payload"`
	Variety            *string         `json:"variety"`
	CC0Consent         bool            `json:"cc0Consent"`
	ConsentTextVersion string          `json:"consentTextVersion"`
	EngineVersion      string          `json:"engineVersion"`
	DatasetVersion     string          `json:"datasetVersion"`
	ClientBuild        string          `json:"clientBuild"`
	TurnstileToken     string          `json:"turnstileToken"`
}

func deref(s *string) string {
	if s == nil {
		return ""
	}
	return *s
}

// Submit answers POST /lab/submissions: every text mode and the correction report.
func (h *Handlers) Submit(w http.ResponseWriter, r *http.Request) error {
	var in submissionRequest
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	if !slices.Contains(TextModes, in.Mode) {
		return httpx.Invalid("mode is not one of the text modes.")
	}
	if !in.CC0Consent {
		return httpx.Invalid("Explicit CC0-1.0 public domain dedication consent is required.")
	}
	if in.ConsentTextVersion == "" || len(in.ConsentTextVersion) > 32 {
		return httpx.Invalid("consentTextVersion is required.")
	}
	if len(in.EngineVersion) > 40 || len(in.DatasetVersion) > 40 || len(in.ClientBuild) > 40 {
		return httpx.Invalid("A version field is too long.")
	}
	if v := deref(in.Variety); v != "" && !slices.Contains(Regions, v) {
		return httpx.Invalid("variety is not known.")
	}
	if in.TaskID != nil && !UUID(*in.TaskID) {
		return httpx.Invalid("taskId is not a valid id.")
	}
	who, err := h.who(r, ruleSubmitSigned, &ruleSubmitAnon, in.TurnstileToken)
	if err != nil {
		return err
	}
	ctx := r.Context()
	if who.userID != nil {
		var today int
		if err := h.Store.QueryRow(ctx, `SELECT COUNT(*) FROM lab_submissions WHERE user_id = $1 AND created_at > NOW() - INTERVAL '1 day'`,
			*who.userID).Scan(&today); err != nil {
			return err
		}
		if today >= submissionsPerDay {
			return httpx.TooMany(3600)
		}
	}

	var taskPayload map[string]any
	sourceID := "community-cc0"
	variety, engine, dataset := deref(in.Variety), in.EngineVersion, in.DatasetVersion
	if in.TaskID != nil {
		var taskVariety, taskEngine, taskDataset *string
		var mode, status string
		err := h.Store.QueryRow(ctx, `SELECT mode, status, payload, variety, engine_version, dataset_version FROM lab_tasks WHERE id = $1`,
			*in.TaskID).Scan(&mode, &status, &taskPayload, &taskVariety, &taskEngine, &taskDataset)
		if errors.Is(err, pgx.ErrNoRows) || (err == nil && (status != "published" || mode != in.Mode)) {
			return httpx.Fail(http.StatusConflict, "task_unavailable", "That task is no longer open for this mode.")
		}
		if err != nil {
			return err
		}
		// The task's versions win: a judgement about one engine is never read as about another.
		if taskEngine != nil {
			engine = *taskEngine
		}
		if taskDataset != nil {
			dataset = *taskDataset
		}
		if variety == "" {
			variety = deref(taskVariety)
		}
	}
	prepared, err := Prepare(in.Mode, in.Payload, taskPayload)
	if err != nil {
		return err
	}
	if err := Screen(prepared.Strings...); err != nil {
		return err
	}

	// The same pair may already be in the legacy queue; it is not collected twice.
	if prepared.Roman != "" {
		var existing string
		err := h.Store.QueryRow(ctx, `SELECT id FROM contributions WHERE kind IN ('transliteration', 'sentence')
			AND lower(romanized_input) = lower($1) AND devanagari_text = $2 AND status <> 'rejected' LIMIT 1`,
			prepared.Roman, prepared.Devanagari).Scan(&existing)
		if err == nil {
			e := httpx.Fail(http.StatusConflict, "duplicate", "An identical entry is already in the Akshar Lab review queue.")
			e.ExistingID = existing
			return e
		}
		if !errors.Is(err, pgx.ErrNoRows) {
			return err
		}
	}

	var id, status string
	revision, pendingPoints, merged := 1, 0, false
	err = h.Store.Tx(ctx, func(tx pgx.Tx) error {
		var owner, fingerprint *string
		err := tx.QueryRow(ctx, `SELECT id, status, revision, user_id, anon_fingerprint FROM lab_submissions
			WHERE mode = $1 AND content_hash = $2 AND task_id IS NOT DISTINCT FROM $3::uuid
			  AND status NOT IN ('rejected', 'withdrawn') FOR UPDATE`, in.Mode, prepared.Hash, in.TaskID).
			Scan(&id, &status, &revision, &owner, &fingerprint)
		switch {
		case err == nil:
			// An identical live answer is agreement with it, not a second row.
			duplicate := httpx.Fail(http.StatusConflict, "duplicate", "You have already sent this answer.")
			duplicate.ExistingID = id
			if (who.userID != nil && deref(owner) == *who.userID) || (who.fingerprint != nil && deref(fingerprint) == *who.fingerprint) {
				return duplicate
			}
			if err := insertReview(ctx, tx, id, revision, who, "agree", ""); err != nil {
				return err
			}
			merged = true
			status, err = Consensus(ctx, tx, id)
			return err
		case !errors.Is(err, pgx.ErrNoRows):
			return err
		}

		status, revision = "pending", 1
		if err := tx.QueryRow(ctx, `INSERT INTO lab_submissions
			(mode, task_id, user_id, anon_fingerprint, content_hash, group_key, source_id, variety,
			 engine_version, dataset_version, client_build, cc0_consent, consent_text_version)
			VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, TRUE, $12) RETURNING id`,
			in.Mode, in.TaskID, who.userID, who.fingerprint, prepared.Hash, prepared.GroupKey, sourceID, optional(variety),
			optional(engine), optional(dataset), optional(in.ClientBuild), in.ConsentTextVersion).Scan(&id); err != nil {
			return err
		}
		if err := prepared.Insert(ctx, tx, id); err != nil {
			return err
		}
		if err := Event(ctx, tx, id, "system", nil, nil, "pending", "passed automatic checks"); err != nil {
			return err
		}
		if who.userID != nil {
			pendingPoints, err = points.CreditPending(ctx, tx, *who.userID, id, in.Mode, revision)
			return err
		}
		return nil
	})
	if store.IsUnique(err, "lab_submissions_live_uq") {
		return httpx.Fail(http.StatusConflict, "duplicate", "The same answer was just received. Please retry.")
	}
	if err != nil {
		return err
	}
	code := http.StatusCreated
	if merged {
		code = http.StatusOK
	}
	return httpx.JSON(w, code, map[string]any{
		"submission": map[string]any{"id": id, "mode": in.Mode, "status": status, "revision": revision},
		"merged":     merged, "pointsPending": pendingPoints,
	})
}

func insertReview(ctx context.Context, tx pgx.Tx, id string, revision int, who caller, verdict, comment string) error {
	_, err := tx.Exec(ctx, `INSERT INTO lab_reviews (submission_id, revision, reviewer_key, reviewer_user_id, verdict, comment)
		VALUES ($1, $2, $3, $4, $5, $6)`, id, revision, who.key, who.userID, verdict, optional(comment))
	if store.IsUnique(err, "") {
		return httpx.Fail(http.StatusConflict, "already_reviewed", "You have already reviewed this entry.")
	}
	if err == nil && who.userID != nil {
		err = points.Activity(ctx, tx, *who.userID)
	}
	return err
}

// hiddenByReport: text reported as personal information is for moderators only, at once.
const hiddenByReport = `EXISTS (SELECT 1 FROM lab_reports x WHERE x.submission_id = s.id AND x.reason = 'pii' AND x.resolved_at IS NULL)`

// ReviewQueue shows candidates without their author, tallies or any model label.
func (h *Handlers) ReviewQueue(w http.ResponseWriter, r *http.Request) error {
	mode := r.URL.Query().Get("mode")
	if mode != "" && !slices.Contains(TextModes, mode) {
		return httpx.Invalid("mode is not one of the text modes.")
	}
	_, limit, err := httpx.Page(r)
	if err != nil {
		return err
	}
	userID, fingerprint, key := h.reader(r)
	rows, err := h.Store.Query(r.Context(), `SELECT s.id, s.mode, s.revision, s.variety, `+PayloadSQL+`
		FROM lab_submissions s
		WHERE s.status = 'pending' AND s.mode <> 'voice_prompt' AND ($1 = '' OR s.mode = $1)
		  AND s.user_id IS DISTINCT FROM $2::uuid AND (s.anon_fingerprint IS NULL OR s.anon_fingerprint IS DISTINCT FROM $3)
		  AND NOT EXISTS (SELECT 1 FROM lab_reviews v WHERE v.submission_id = s.id AND v.revision = s.revision AND v.reviewer_key = $4)
		  AND NOT `+hiddenByReport+`
		  AND (SELECT COUNT(*) FROM lab_reports x WHERE x.submission_id = s.id AND x.resolved_at IS NULL) < $5
		ORDER BY s.created_at LIMIT $6`, mode, userID, fingerprint, key, ReportThreshold, limit)
	if err != nil {
		return err
	}
	type item struct {
		ID       string          `json:"id"`
		Mode     string          `json:"mode"`
		Revision int             `json:"revision"`
		Variety  *string         `json:"variety"`
		Payload  json.RawMessage `json:"payload"`
	}
	items, err := pgx.CollectRows(rows, pgx.RowToStructByPos[item])
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"items": items})
}

// reviewable loads a submission the public may act on; hidden and voice items are not found.
func reviewable(ctx context.Context, tx pgx.Tx, id string) (status string, revision int, owner, fingerprint string, err error) {
	var o, f *string
	var hidden bool
	var mode string
	err = tx.QueryRow(ctx, `SELECT s.status, s.revision, s.user_id, s.anon_fingerprint, s.mode, `+hiddenByReport+`
		FROM lab_submissions s WHERE s.id = $1 FOR UPDATE`, id).Scan(&status, &revision, &o, &f, &mode, &hidden)
	if errors.Is(err, pgx.ErrNoRows) || (err == nil && (hidden || mode == "voice_prompt" || status == "withdrawn")) {
		return "", 0, "", "", httpx.NotFound()
	}
	return status, revision, deref(o), deref(f), err
}

// Review answers POST /lab/submissions/{id}/reviews.
func (h *Handlers) Review(w http.ResponseWriter, r *http.Request) error {
	id, err := PathID(r)
	if err != nil {
		return err
	}
	var in struct {
		Verdict        string `json:"verdict"`
		Comment        string `json:"comment"`
		TurnstileToken string `json:"turnstileToken"`
	}
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	if !slices.Contains([]string{"agree", "disagree", "unsure"}, in.Verdict) {
		return httpx.Invalid("verdict must be agree, disagree or unsure.")
	}
	comment := nepali.Clean(in.Comment)
	if len([]rune(comment)) > 300 {
		return httpx.Invalid("comment must be 300 characters or fewer.")
	}
	if err := Screen(comment); err != nil {
		return err
	}
	who, err := h.who(r, ruleReview, nil, in.TurnstileToken)
	if err != nil {
		return err
	}
	ctx := r.Context()
	if err := h.Store.Tx(ctx, func(tx pgx.Tx) error {
		status, revision, owner, fingerprint, err := reviewable(ctx, tx, id)
		if err != nil {
			return err
		}
		if (who.userID != nil && owner == *who.userID) || (who.fingerprint != nil && fingerprint == *who.fingerprint) {
			return httpx.Fail(http.StatusForbidden, "self_review", "You cannot review your own entry.")
		}
		if status != "pending" && status != "validated" {
			return httpx.Fail(http.StatusConflict, "state_conflict", "This entry is no longer open for review.")
		}
		if err := insertReview(ctx, tx, id, revision, who, in.Verdict, comment); err != nil {
			return err
		}
		_, err = Consensus(ctx, tx, id)
		return err
	}); err != nil {
		return err
	}
	// No tallies: a reviewer is not told how others voted.
	return httpx.JSON(w, http.StatusCreated, nil)
}

var reportReasons = []string{"spam", "pii", "abusive", "wrong_language", "copyright", "other"}

// Report answers POST /lab/submissions/{id}/reports.
func (h *Handlers) Report(w http.ResponseWriter, r *http.Request) error {
	id, err := PathID(r)
	if err != nil {
		return err
	}
	var in struct {
		Reason         string `json:"reason"`
		Details        string `json:"details"`
		TurnstileToken string `json:"turnstileToken"`
	}
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	if !slices.Contains(reportReasons, in.Reason) {
		return httpx.Invalid("reason must be spam, pii, abusive, wrong_language, copyright or other.")
	}
	details := nepali.Clean(in.Details)
	if len([]rune(details)) > 400 {
		return httpx.Invalid("details must be 400 characters or fewer.")
	}
	who, err := h.who(r, ruleReport, nil, in.TurnstileToken)
	if err != nil {
		return err
	}
	ctx := r.Context()
	if err := h.Store.Tx(ctx, func(tx pgx.Tx) error {
		if _, _, _, _, err := reviewable(ctx, tx, id); err != nil {
			return err
		}
		_, err := tx.Exec(ctx, `INSERT INTO lab_reports (submission_id, reporter_key, reason, details) VALUES ($1, $2, $3, $4)`,
			id, who.key, in.Reason, optional(details))
		if store.IsUnique(err, "") {
			return httpx.Fail(http.StatusConflict, "already_reported", "You have already reported this entry.")
		}
		return err
	}); err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusCreated, nil)
}

// Mine answers GET /me/submissions.
func (h *Handlers) Mine(w http.ResponseWriter, r *http.Request) error {
	offset, limit, err := httpx.Page(r)
	if err != nil {
		return err
	}
	rows, err := h.Store.Query(r.Context(), `SELECT s.id, s.mode, s.status, s.revision, `+PayloadSQL+`,
			s.created_at, s.updated_at, s.decided_at,
			s.status = 'rejected' AND NOT EXISTS (SELECT 1 FROM lab_appeals a WHERE a.submission_id = s.id),
			(SELECT e.reason FROM lab_moderation_events e WHERE e.submission_id = s.id AND e.actor_kind = 'moderator' ORDER BY e.seq DESC LIMIT 1)
		FROM lab_submissions s WHERE s.user_id = $1 ORDER BY s.created_at DESC, s.id LIMIT $2 OFFSET $3`,
		auth.From(r).UserID, limit+1, offset)
	if err != nil {
		return err
	}
	type item struct {
		ID             string          `json:"id"`
		Mode           string          `json:"mode"`
		Status         string          `json:"status"`
		Revision       int             `json:"revision"`
		Payload        json.RawMessage `json:"payload"`
		CreatedAt      time.Time       `json:"createdAt"`
		UpdatedAt      time.Time       `json:"updatedAt"`
		DecidedAt      *time.Time      `json:"decidedAt"`
		CanAppeal      bool            `json:"canAppeal"`
		DecisionReason *string         `json:"decisionReason"`
	}
	items, err := pgx.CollectRows(rows, pgx.RowToStructByPos[item])
	if err != nil {
		return err
	}
	next := httpx.NextCursor(offset, limit, len(items))
	return httpx.JSON(w, http.StatusOK, map[string]any{"items": items[:min(limit, len(items))], "nextCursor": next})
}

// own locks a submission of the caller; anyone else's is not found.
func own(ctx context.Context, tx pgx.Tx, id, userID string) (status, mode string, revision int, err error) {
	err = tx.QueryRow(ctx, `SELECT status, mode, revision FROM lab_submissions WHERE id = $1 AND user_id = $2 FOR UPDATE`,
		id, userID).Scan(&status, &mode, &revision)
	if errors.Is(err, pgx.ErrNoRows) {
		err = httpx.NotFound()
	}
	return status, mode, revision, err
}

// Withdraw takes a submission back and undoes the points it earned.
func Withdraw(ctx context.Context, tx pgx.Tx, userID, id, status string, revision int) error {
	return WithdrawByActor(ctx, tx, &userID, id, status, revision)
}

// WithdrawByActor withdraws a submission for either a signed-in user or a guest voice contributor.
func WithdrawByActor(ctx context.Context, tx pgx.Tx, userID *string, id, status string, revision int) error {
	if userID != nil && *userID == "" {
		userID = nil
	}
	if err := Transition(ctx, tx, id, status, "withdrawn", "user", userID, "withdrawn by the author"); err != nil {
		return err
	}
	if userID == nil {
		return nil
	}
	if err := points.Release(ctx, tx, *userID, id, revision); err != nil {
		return err
	}
	// Otherwise accept, withdraw and resubmit would pay again and again.
	if err := points.Reverse(ctx, tx, id); err != nil {
		return err
	}
	return points.Badges(ctx, tx, *userID)
}

// WithdrawMine answers POST /me/submissions/{id}/withdraw.
func (h *Handlers) WithdrawMine(w http.ResponseWriter, r *http.Request) error {
	id, err := PathID(r)
	if err != nil {
		return err
	}
	ctx, userID := r.Context(), auth.From(r).UserID
	if err := h.Store.Tx(ctx, func(tx pgx.Tx) error {
		status, mode, revision, err := own(ctx, tx, id, userID)
		if err != nil {
			return err
		}
		if status == "withdrawn" {
			return httpx.Fail(http.StatusConflict, "state_conflict", "Already withdrawn.")
		}
		if mode == "voice_prompt" {
			return httpx.Fail(http.StatusConflict, "state_conflict", "Delete the recording to withdraw it.")
		}
		return Withdraw(ctx, tx, userID, id, status, revision)
	}); err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, nil)
}

// Appeal answers POST /me/submissions/{id}/appeal; once per submission.
func (h *Handlers) Appeal(w http.ResponseWriter, r *http.Request) error {
	id, err := PathID(r)
	if err != nil {
		return err
	}
	var in struct {
		Statement string `json:"statement"`
	}
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	statement := nepali.Clean(in.Statement)
	if len([]rune(statement)) > 600 {
		return httpx.Invalid("statement must be 600 characters or fewer.")
	}
	if err := Screen(statement); err != nil {
		return err
	}
	ctx, userID := r.Context(), auth.From(r).UserID
	err = h.Store.Tx(ctx, func(tx pgx.Tx) error {
		status, _, revision, err := own(ctx, tx, id, userID)
		if err != nil {
			return err
		}
		if status != "rejected" {
			return httpx.Fail(http.StatusConflict, "state_conflict", "Only a rejected entry can be appealed.")
		}
		if _, err := tx.Exec(ctx, `INSERT INTO lab_appeals (submission_id, revision, user_id, statement) VALUES ($1, $2, $3, $4)`,
			id, revision, userID, optional(statement)); err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, `UPDATE lab_submissions SET revision = revision + 1 WHERE id = $1`, id); err != nil {
			return err
		}
		return Transition(ctx, tx, id, status, "appealed", "user", &userID, "")
	})
	switch {
	case store.IsUnique(err, "lab_appeals_submission_id_key"):
		return httpx.Fail(http.StatusConflict, "already_appealed", "This entry has already been appealed once.")
	case store.IsUnique(err, "lab_submissions_live_uq"):
		return httpx.Fail(http.StatusConflict, "duplicate", "The same answer is already live under another entry.")
	case err != nil:
		return err
	}
	return httpx.JSON(w, http.StatusOK, nil)
}
