package voice

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"slices"
	"strconv"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/auth"
	"github.com/Rajsitaula/akshar/website/api/internal/config"
	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
	"github.com/Rajsitaula/akshar/website/api/internal/lab"
	"github.com/Rajsitaula/akshar/website/api/internal/nepali"
	"github.com/Rajsitaula/akshar/website/api/internal/points"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
)

const (
	reservationLifetime = 15 * time.Minute
	uploadsPerDay       = 30
	bytesPerUser        = 100 << 20
)

var ruleUpload = httpx.Rule{Name: "voice_upload", Max: 10, Window: 10 * time.Minute}

// Service holds what the endpoints, the jobs and account deletion share.
type Service struct {
	Cfg     *config.Config
	Store   *store.Store
	Storage *Storage
	Limiter *httpx.Limiter
}

var errDisabled = httpx.Fail(http.StatusForbidden, "voice_collection_disabled", "Voice collection is not open.")

// Enabled is true only when the flag, the key, the volume, a published consent text and an
// active moderator are all there. Listing, download, deletion and withdrawal never depend on it.
func (s *Service) Enabled(ctx context.Context) bool {
	if !s.Cfg.VoiceCollectionFlag || !s.Cfg.AccountsEnabled() || !s.Storage.Writable() {
		return false
	}
	var ready bool
	err := s.Store.QueryRow(ctx, `SELECT
		EXISTS (SELECT 1 FROM consent_versions WHERE retired_at IS NULL)
		AND EXISTS (SELECT 1 FROM user_roles r JOIN users u ON u.id = r.user_id
			WHERE r.revoked_at IS NULL AND u.status = 'active')`).Scan(&ready)
	return err == nil && ready
}

func currentConsent(ctx context.Context, q store.Querier, locale string) (id string, body json.RawMessage, digest string, err error) {
	err = q.QueryRow(ctx, `SELECT id, body, body_sha256 FROM consent_versions
		WHERE locale = $1 AND retired_at IS NULL ORDER BY published_at DESC, id DESC LIMIT 1`, locale).Scan(&id, &body, &digest)
	if errors.Is(err, pgx.ErrNoRows) {
		err = httpx.NotFound()
	}
	return id, body, digest, err
}

// Consent answers GET /voice/consent?locale=.
func (s *Service) Consent(w http.ResponseWriter, r *http.Request) error {
	locale := r.URL.Query().Get("locale")
	if locale == "" {
		locale = "en"
	}
	if locale != "en" && locale != "ne" {
		return httpx.Invalid("locale must be en or ne.")
	}
	id, body, digest, err := currentConsent(r.Context(), s.Store, locale)
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{
		"consent": map[string]any{"versionId": id, "locale": locale, "body": body, "bodySha256": digest},
	})
}

// Prompts answers GET /voice/prompts with tasks the caller has not recorded.
func (s *Service) Prompts(w http.ResponseWriter, r *http.Request) error {
	if !s.Enabled(r.Context()) {
		return errDisabled
	}
	_, limit, err := httpx.Page(r)
	if err != nil {
		return err
	}
	rows, err := s.Store.Query(r.Context(), `SELECT t.id, t.payload, t.variety FROM lab_tasks t
		WHERE t.mode = 'voice_prompt' AND t.status = 'published' AND NOT EXISTS (
			SELECT 1 FROM voice_recordings v WHERE v.task_id = t.id AND v.user_id = $1 AND v.state = 'stored')
		ORDER BY random() LIMIT $2`, auth.From(r).UserID, limit)
	if err != nil {
		return err
	}
	type prompt struct {
		ID      string          `json:"id"`
		Payload json.RawMessage `json:"payload"`
		Variety *string         `json:"variety"`
	}
	prompts, err := pgx.CollectRows(rows, pgx.RowToStructByPos[prompt])
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"prompts": prompts})
}

type consentInput struct {
	VersionID      string `json:"versionId"`
	Locale         string `json:"locale"`
	Store          bool   `json:"store"`
	TrainingEval   bool   `json:"trainingEval"`
	PublicDataset  bool   `json:"publicDataset"`
	Attribution    bool   `json:"attribution"`
	AdultConfirmed bool   `json:"adultConfirmed"`
}

// Create answers POST /voice/recordings: it records consent and reserves one upload.
func (s *Service) Create(w http.ResponseWriter, r *http.Request) error {
	ctx, userID := r.Context(), auth.From(r).UserID
	if !s.Enabled(ctx) {
		return errDisabled
	}
	var in struct {
		TaskID  string       `json:"taskId"`
		Variety string       `json:"variety"`
		Consent consentInput `json:"consent"`
	}
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	if !lab.UUID(in.TaskID) {
		return httpx.Invalid("taskId is not a valid id.")
	}
	if in.Variety != "" && !slices.Contains(lab.Regions, in.Variety) {
		return httpx.Invalid("variety is not known.")
	}
	c := in.Consent
	if !c.Store || !c.TrainingEval || !c.AdultConfirmed {
		return httpx.Fail(http.StatusBadRequest, "consent_required",
			"Storage, training and evaluation, and the age confirmation are required to upload.")
	}
	if c.Locale != "en" && c.Locale != "ne" {
		return httpx.Invalid("consent.locale must be en or ne.")
	}
	if err := s.Limiter.Allow(ruleUpload, userID); err != nil {
		return err
	}
	var id string
	var expires time.Time
	if err := s.Store.Tx(ctx, func(tx pgx.Tx) error {
		current, _, _, err := currentConsent(ctx, tx, c.Locale)
		if err != nil {
			return err
		}
		if current != c.VersionID {
			return httpx.Fail(http.StatusConflict, "consent_outdated", "The consent text has changed. Please read it again.")
		}
		var taskOK bool
		if err := tx.QueryRow(ctx, `SELECT EXISTS (SELECT 1 FROM lab_tasks WHERE id = $1 AND mode = 'voice_prompt' AND status = 'published')`,
			in.TaskID).Scan(&taskOK); err != nil {
			return err
		}
		if !taskOK {
			return httpx.Fail(http.StatusConflict, "task_unavailable", "That prompt is no longer open.")
		}
		// The user row lock makes the quota hold under concurrent reservations.
		if _, err := tx.Exec(ctx, `UPDATE users SET adult_attested_at = COALESCE(adult_attested_at, NOW()) WHERE id = $1`, userID); err != nil {
			return err
		}
		var today int
		var mine, total int64
		if err := tx.QueryRow(ctx, `SELECT
			(SELECT COUNT(*) FROM voice_recordings WHERE user_id = $1 AND created_at > NOW() - INTERVAL '1 day'),
			(SELECT COALESCE(SUM(bytes), 0) FROM voice_recordings WHERE user_id = $1 AND state = 'stored'),
			(SELECT COALESCE(SUM(bytes), 0) FROM voice_recordings WHERE state = 'stored')`, userID).Scan(&today, &mine, &total); err != nil {
			return err
		}
		if today >= uploadsPerDay {
			return httpx.TooMany(3600)
		}
		if mine >= bytesPerUser {
			return httpx.Fail(http.StatusConflict, "quota_exceeded", "Your recording storage is full.")
		}
		if total >= s.Cfg.VoiceMaxTotalBytes {
			return httpx.Unavailable("Voice storage is full.")
		}
		var consentID string
		if err := tx.QueryRow(ctx, `INSERT INTO voice_consents
			(user_id, version_id, locale, allow_store, allow_training_eval, allow_public_dataset, allow_attribution, adult_confirmed)
			VALUES ($1, $2, $3, $4, $5, $6, $7, $8) RETURNING id`,
			userID, c.VersionID, c.Locale, c.Store, c.TrainingEval, c.PublicDataset, c.Attribution, c.AdultConfirmed).Scan(&consentID); err != nil {
			return err
		}
		var created time.Time
		err = tx.QueryRow(ctx, `INSERT INTO voice_recordings (user_id, consent_id, task_id, variety)
			VALUES ($1, $2, $3, NULLIF($4, '')) RETURNING id, created_at`, userID, consentID, in.TaskID, in.Variety).Scan(&id, &created)
		expires = created.Add(reservationLifetime)
		return err
	}); err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusCreated, map[string]any{"recording": map[string]any{
		"id": id, "uploadPath": "/api/v1/voice/recordings/" + id + "/audio", "expiresAt": expires.UTC(), "maxBytes": MaxBytes,
	}})
}

// Upload answers PUT /voice/recordings/{id}/audio: validate in memory, then encrypt and store.
func (s *Service) Upload(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	ctx, userID := r.Context(), auth.From(r).UserID
	if !s.Enabled(ctx) {
		return errDisabled
	}
	if r.Header.Get("Content-Type") != "audio/wav" {
		return httpx.Fail(http.StatusUnsupportedMediaType, "unsupported_media_type", "Content-Type must be audio/wav.")
	}
	if r.ContentLength < 0 {
		return httpx.Fail(http.StatusLengthRequired, "length_required", "Content-Length is required.")
	}
	if r.ContentLength > MaxBytes {
		return httpx.Fail(http.StatusRequestEntityTooLarge, "too_large", "The recording is larger than 3 MiB.")
	}
	if err := s.Limiter.Allow(ruleUpload, "put:"+userID); err != nil {
		return err
	}

	var state, versionID string
	var created time.Time
	var promptText, reference string
	var promptMin, promptMax float64
	err = s.Store.QueryRow(ctx, `SELECT v.state, v.created_at, c.version_id, t.payload->>'text',
			COALESCE(t.payload->>'reference', ''), COALESCE((t.payload->>'minSeconds')::float8, 0), COALESCE((t.payload->>'maxSeconds')::float8, 0)
		FROM voice_recordings v JOIN voice_consents c ON c.id = v.consent_id JOIN lab_tasks t ON t.id = v.task_id
		WHERE v.id = $1 AND v.user_id = $2`, id, userID).Scan(&state, &created, &versionID, &promptText, &reference, &promptMin, &promptMax)
	if errors.Is(err, pgx.ErrNoRows) {
		return httpx.NotFound()
	}
	if err != nil {
		return err
	}
	if state != "awaiting_upload" {
		return httpx.Fail(http.StatusConflict, "state_conflict", "This reservation has already been used.")
	}
	if time.Since(created) > reservationLifetime {
		return httpx.Fail(http.StatusConflict, "reservation_expired", "The upload window has passed. Please submit again.")
	}

	data, err := io.ReadAll(r.Body)
	if err != nil {
		return err
	}
	refuse := func(code string) error {
		_, err := s.Store.Exec(ctx, `UPDATE voice_recordings SET state = 'invalid', failure_code = $2
			WHERE id = $1 AND state = 'awaiting_upload'`, id, code)
		return err
	}
	audio, err := Validate(data, promptMin, promptMax)
	var rejected *Rejection
	if errors.As(err, &rejected) {
		if err := refuse(rejected.Code); err != nil {
			return err
		}
		return httpx.Fail(http.StatusUnprocessableEntity, "audio_rejected", rejected.Message)
	}
	if err != nil {
		return err
	}
	duplicate := httpx.Fail(http.StatusConflict, "duplicate", "This exact recording has already been uploaded.")
	var exists bool
	if err := s.Store.QueryRow(ctx, `SELECT EXISTS (SELECT 1 FROM voice_recordings WHERE pcm_sha256 = $1 AND state = 'stored')`,
		audio.PCMSHA256).Scan(&exists); err != nil {
		return err
	}
	if exists {
		if err := refuse("duplicate"); err != nil {
			return err
		}
		return duplicate
	}

	storageKey, wrapped, err := s.Storage.Save(audio.File)
	if err != nil {
		return err
	}
	var submissionID string
	pendingPoints := 0
	err = s.Store.Tx(ctx, func(tx pgx.Tx) error {
		tag, err := tx.Exec(ctx, `UPDATE voice_recordings SET state = 'stored', storage_key = $2, wrapped_key = $3, bytes = $4,
			sample_rate = $5, duration_ms = $6, pcm_sha256 = $7, rms_dbfs = $8, clipped_ratio = $9,
			failure_code = $10, stored_at = NOW() WHERE id = $1 AND state = 'awaiting_upload'`,
			id, storageKey, wrapped, len(audio.File), audio.SampleRate, audio.DurationMs, audio.PCMSHA256,
			audio.RMSDBFS, audio.ClippedRatio, flag(audio.Flagged))
		if err != nil {
			return err
		}
		if tag.RowsAffected() != 1 {
			return httpx.Fail(http.StatusConflict, "state_conflict", "This reservation has already been used.")
		}
		// The Nepali that is spoken decides the split and the held-out exclusion, also when the
		// prompt on screen is Romanized.
		spoken := promptText
		if reference != "" {
			spoken = reference
		}
		group := nepali.GroupKey(spoken)
		if group == "" {
			group = audio.PCMSHA256
		}
		if err := tx.QueryRow(ctx, `INSERT INTO lab_submissions
			(mode, task_id, user_id, content_hash, group_key, source_id, variety, cc0_consent, consent_text_version)
			SELECT 'voice_prompt', task_id, user_id, $2, $3, 'community-voice', variety, FALSE, $4
			FROM voice_recordings WHERE id = $1 RETURNING id`, id, audio.PCMSHA256, group, versionID).Scan(&submissionID); err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, `INSERT INTO sub_voice_prompt (submission_id, prompt_text, recording_id) VALUES ($1, $2, $3)`,
			submissionID, promptText, id); err != nil {
			return err
		}
		if err := lab.Event(ctx, tx, submissionID, "system", nil, nil, "pending", "passed automatic audio checks"); err != nil {
			return err
		}
		pendingPoints, err = points.CreditPending(ctx, tx, userID, submissionID, "voice_prompt", 1)
		return err
	})
	if err != nil {
		_ = s.Storage.Delete(storageKey)
		if store.IsUnique(err, "") {
			return duplicate
		}
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{
		"recording":    map[string]any{"id": id, "state": "stored", "durationMs": audio.DurationMs},
		"submissionId": submissionID, "pointsPending": pendingPoints,
	})
}

// flag is stored in failure_code of an accepted upload that a moderator should listen to closely.
func flag(clipping bool) *string {
	if !clipping {
		return nil
	}
	code := "flag_clipping"
	return &code
}

// Recording is one of a user's recordings, without any storage detail.
type Recording struct {
	ID               string    `json:"id"`
	State            string    `json:"state"`
	TaskID           string    `json:"taskId"`
	PromptText       string    `json:"promptText"`
	DurationMs       *int      `json:"durationMs"`
	Variety          *string   `json:"variety"`
	CreatedAt        time.Time `json:"createdAt"`
	ReviewStatus     *string   `json:"reviewStatus"`
	ConsentVersion   string    `json:"consentVersion"`
	AllowTraining    bool      `json:"allowTrainingEval"`
	AllowPublic      bool      `json:"allowPublicDataset"`
	AllowAttribution bool      `json:"allowAttribution"`
}

// List returns a user's recordings; also used by the account export.
func List(ctx context.Context, q store.Querier, userID string, limit, offset int) ([]Recording, error) {
	rows, err := q.Query(ctx, `SELECT v.id, v.state, v.task_id, t.payload->>'text', v.duration_ms, v.variety, v.created_at,
			(SELECT s.status FROM sub_voice_prompt p JOIN lab_submissions s ON s.id = p.submission_id WHERE p.recording_id = v.id),
			c.version_id,
			c.allow_training_eval AND NOT EXISTS (SELECT 1 FROM voice_requests q WHERE q.user_id = v.user_id AND q.kind = 'withdraw_training' AND (q.recording_id IS NULL OR q.recording_id = v.id)),
			c.allow_public_dataset AND NOT EXISTS (SELECT 1 FROM voice_requests q WHERE q.user_id = v.user_id AND q.kind = 'withdraw_public' AND (q.recording_id IS NULL OR q.recording_id = v.id)),
			c.allow_attribution AND NOT EXISTS (SELECT 1 FROM voice_requests q WHERE q.user_id = v.user_id AND q.kind = 'withdraw_attribution' AND (q.recording_id IS NULL OR q.recording_id = v.id))
		FROM voice_recordings v JOIN voice_consents c ON c.id = v.consent_id JOIN lab_tasks t ON t.id = v.task_id
		WHERE v.user_id = $1 ORDER BY v.created_at DESC, v.id LIMIT $2 OFFSET $3`, userID, limit, offset)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, pgx.RowToStructByPos[Recording])
}

// Mine answers GET /me/recordings.
func (s *Service) Mine(w http.ResponseWriter, r *http.Request) error {
	offset, limit, err := httpx.Page(r)
	if err != nil {
		return err
	}
	items, err := List(r.Context(), s.Store, auth.From(r).UserID, limit+1, offset)
	if err != nil {
		return err
	}
	next := httpx.NextCursor(offset, limit, len(items))
	return httpx.JSON(w, http.StatusOK, map[string]any{"items": items[:min(limit, len(items))], "nextCursor": next})
}

func (s *Service) serve(w http.ResponseWriter, storageKey string, wrapped []byte) error {
	data, err := s.Storage.Load(storageKey, wrapped)
	if err != nil {
		return httpx.Unavailable("The recording cannot be read right now.")
	}
	h := w.Header()
	h.Set("Content-Type", "audio/wav")
	h.Set("Content-Length", strconv.Itoa(len(data)))
	h.Set("Cache-Control", "private, no-store")
	h.Set("X-Content-Type-Options", "nosniff")
	_, err = w.Write(data)
	return err
}

func (s *Service) stored(ctx context.Context, id string, owner *string) (string, []byte, error) {
	var key string
	var wrapped []byte
	err := s.Store.QueryRow(ctx, `SELECT storage_key, wrapped_key FROM voice_recordings
		WHERE id = $1 AND state = 'stored' AND ($2::uuid IS NULL OR user_id = $2)`, id, owner).Scan(&key, &wrapped)
	if errors.Is(err, pgx.ErrNoRows) {
		err = httpx.NotFound()
	}
	return key, wrapped, err
}

// MyAudio answers GET /me/recordings/{id}/audio; it works with collection off.
func (s *Service) MyAudio(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	userID := auth.From(r).UserID
	key, wrapped, err := s.stored(r.Context(), id, &userID)
	if err != nil {
		return err
	}
	return s.serve(w, key, wrapped)
}

// ModeratorAudio answers GET /mod/recordings/{id}/audio; every listen is audited.
func (s *Service) ModeratorAudio(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	ctx, moderator := r.Context(), auth.From(r).UserID
	key, wrapped, err := s.stored(ctx, id, nil)
	if err != nil {
		return err
	}
	// Audited before the bytes leave, so a listen is never unrecorded.
	if err := store.Audit(ctx, s.Store, &moderator, "moderator", "voice.listen", "voice_recording", id, nil); err != nil {
		return err
	}
	return s.serve(w, key, wrapped)
}

// Purge destroys a recording's file and key and keeps the row without audio data. withdraw also
// takes the submission out of review and future datasets.
func (s *Service) Purge(ctx context.Context, recordingID string, withdraw bool) error {
	var storageKey *string
	err := s.Store.Tx(ctx, func(tx pgx.Tx) error {
		var userID, state string
		err := tx.QueryRow(ctx, `SELECT user_id, state, storage_key FROM voice_recordings WHERE id = $1 FOR UPDATE`, recordingID).
			Scan(&userID, &state, &storageKey)
		if err != nil {
			return err
		}
		if state == "purged" {
			return nil
		}
		if _, err := tx.Exec(ctx, `UPDATE voice_recordings SET state = 'purged', storage_key = NULL, wrapped_key = NULL,
			pcm_sha256 = NULL, purged_at = NOW() WHERE id = $1`, recordingID); err != nil {
			return err
		}
		if !withdraw {
			return nil
		}
		var submissionID, status string
		var revision int
		err = tx.QueryRow(ctx, `SELECT s.id, s.status, s.revision FROM sub_voice_prompt p
			JOIN lab_submissions s ON s.id = p.submission_id WHERE p.recording_id = $1 FOR UPDATE OF s`, recordingID).
			Scan(&submissionID, &status, &revision)
		if errors.Is(err, pgx.ErrNoRows) || status == "withdrawn" {
			return nil
		}
		if err != nil {
			return err
		}
		return lab.Withdraw(ctx, tx, userID, submissionID, status, revision)
	})
	if err != nil {
		return err
	}
	// The key is already destroyed, so a file left behind by a failure here is unreadable; the
	// sweep job removes it.
	if storageKey != nil {
		return s.Storage.Delete(*storageKey)
	}
	return nil
}

func (s *Service) ids(ctx context.Context, query string, args ...any) ([]string, error) {
	rows, err := s.Store.Query(ctx, query, args...)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, pgx.RowTo[string])
}

// PurgeUser deletes every recording of a user.
func (s *Service) PurgeUser(ctx context.Context, userID string) error {
	ids, err := s.ids(ctx, `SELECT id FROM voice_recordings WHERE user_id = $1 AND state <> 'purged'`, userID)
	if err != nil {
		return err
	}
	for _, id := range ids {
		if err := s.Purge(ctx, id, true); err != nil {
			return err
		}
	}
	return nil
}

func (s *Service) mustOwn(ctx context.Context, id, userID string) error {
	var owns bool
	if err := s.Store.QueryRow(ctx, `SELECT EXISTS (SELECT 1 FROM voice_recordings WHERE id = $1 AND user_id = $2)`, id, userID).
		Scan(&owns); err != nil {
		return err
	}
	if !owns {
		return httpx.NotFound()
	}
	return nil
}

func (s *Service) delete(ctx context.Context, userID string, recordingID *string) error {
	var requestID string
	if err := s.Store.QueryRow(ctx, `INSERT INTO voice_requests (user_id, recording_id, kind) VALUES ($1, $2, 'delete') RETURNING id`,
		userID, recordingID).Scan(&requestID); err != nil {
		return err
	}
	var err error
	if recordingID != nil {
		err = s.Purge(ctx, *recordingID, true)
	} else {
		err = s.PurgeUser(ctx, userID)
	}
	if err != nil {
		return err // the request stays open and the job finishes it
	}
	_, err = s.Store.Exec(ctx, `UPDATE voice_requests SET completed_at = NOW() WHERE id = $1`, requestID)
	return err
}

// Delete answers DELETE /me/recordings/{id}; it works with collection off.
func (s *Service) Delete(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	ctx, userID := r.Context(), auth.From(r).UserID
	if err := s.mustOwn(ctx, id, userID); err != nil {
		return err
	}
	if err := s.delete(ctx, userID, &id); err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, nil)
}

// Withdraw answers POST /me/voice/withdrawals; no recordingId means every recording.
func (s *Service) Withdraw(w http.ResponseWriter, r *http.Request) error {
	var in struct {
		Kind        string  `json:"kind"`
		RecordingID *string `json:"recordingId"`
	}
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	if !slices.Contains([]string{"delete", "withdraw_training", "withdraw_public", "withdraw_attribution"}, in.Kind) {
		return httpx.Invalid("kind is not known.")
	}
	ctx, userID := r.Context(), auth.From(r).UserID
	if in.RecordingID != nil {
		if !lab.UUID(*in.RecordingID) {
			return httpx.NotFound()
		}
		if err := s.mustOwn(ctx, *in.RecordingID, userID); err != nil {
			return err
		}
	}
	if in.Kind == "delete" {
		if err := s.delete(ctx, userID, in.RecordingID); err != nil {
			return err
		}
	} else if _, err := s.Store.Exec(ctx, `INSERT INTO voice_requests (user_id, recording_id, kind, completed_at)
		VALUES ($1, $2, $3, NOW())`, userID, in.RecordingID, in.Kind); err != nil {
		// Applied where data is read: every later snapshot filters on these rows.
		return err
	}
	return httpx.JSON(w, http.StatusOK, nil)
}

// Jobs drops abandoned reservations, finishes open deletion requests, purges recordings 30 days
// after rejection and sweeps orphaned files.
func (s *Service) Jobs(ctx context.Context) error {
	if _, err := s.Store.Exec(ctx, `UPDATE voice_recordings SET state = 'invalid', failure_code = 'expired'
		WHERE state = 'awaiting_upload' AND created_at < NOW() - make_interval(secs => $1)`, reservationLifetime.Seconds()); err != nil {
		return err
	}
	rows, err := s.Store.Query(ctx, `SELECT id, user_id, recording_id FROM voice_requests WHERE kind = 'delete' AND completed_at IS NULL`)
	if err != nil {
		return err
	}
	type request struct {
		ID, UserID  string
		RecordingID *string
	}
	open, err := pgx.CollectRows(rows, pgx.RowToStructByPos[request])
	if err != nil {
		return err
	}
	for _, q := range open {
		if q.RecordingID != nil {
			err = s.Purge(ctx, *q.RecordingID, true)
		} else {
			err = s.PurgeUser(ctx, q.UserID)
		}
		if err != nil {
			return err
		}
		if _, err := s.Store.Exec(ctx, `UPDATE voice_requests SET completed_at = NOW() WHERE id = $1`, q.ID); err != nil {
			return err
		}
	}
	rejected, err := s.ids(ctx, `SELECT v.id FROM voice_recordings v
		JOIN sub_voice_prompt p ON p.recording_id = v.id JOIN lab_submissions s ON s.id = p.submission_id
		WHERE v.state = 'stored' AND s.status = 'rejected' AND s.decided_at < NOW() - INTERVAL '30 days'`)
	if err != nil {
		return err
	}
	for _, id := range rejected {
		if err := s.Purge(ctx, id, false); err != nil {
			return err
		}
	}
	keys, err := s.ids(ctx, `SELECT storage_key FROM voice_recordings WHERE storage_key IS NOT NULL`)
	if err != nil {
		return err
	}
	referenced := make(map[string]bool, len(keys))
	for _, k := range keys {
		referenced[k] = true
	}
	return s.Storage.Sweep(referenced)
}
