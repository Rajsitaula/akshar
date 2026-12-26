package voice

import (
	"context"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"slices"
	"strconv"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/auth"
	"github.com/Rajsitaula/akshar/website/api/internal/config"
	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
	"github.com/Rajsitaula/akshar/website/api/internal/lab"
	"github.com/Rajsitaula/akshar/website/api/internal/nepali"
	"github.com/Rajsitaula/akshar/website/api/internal/points"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
	"github.com/Rajsitaula/akshar/website/api/internal/turnstile"
)

const (
	reservationLifetime = 15 * time.Minute
	uploadsPerDay       = 1000
	bytesPerUser        = 1 << 30

	guestCookieName    = "__Host-akshar_voice_guest"
	devGuestCookieName = "akshar_voice_guest"
	guestCookieMaxAge  = 30 * 24 * 60 * 60
)

// Burst guard against automated flooding only; generous enough that a human recording sentences
// back-to-back never hits a multi-minute lockout.
var ruleUpload = httpx.Rule{Name: "voice_upload", Max: 60, Window: 1 * time.Minute}

// Service holds what the endpoints, the jobs and account deletion share.
type Service struct {
	Cfg       *config.Config
	Store     *store.Store
	Storage   *Storage
	Limiter   *httpx.Limiter
	Turnstile *turnstile.Verifier
}

var (
	errDisabled     = httpx.Fail(http.StatusForbidden, "voice_collection_disabled", "Voice collection is not open.")
	errUnauthorized = httpx.Fail(http.StatusUnauthorized, "unauthorized", "Sign in to continue.")
)

type actor struct {
	userID    *string
	guestHash *string
}

func (a actor) isUser() bool { return a.userID != nil && *a.userID != "" }

func (s *Service) guestCookie() string {
	if s.Cfg.Dev {
		return devGuestCookieName
	}
	return guestCookieName
}

func (s *Service) readGuestHash(r *http.Request) string {
	if len(s.Cfg.AuthSecret) == 0 {
		return ""
	}
	cookie, err := r.Cookie(s.guestCookie())
	if err != nil || cookie.Value == "" || len(cookie.Value) > 160 {
		return ""
	}
	rawID, sig, ok := strings.Cut(cookie.Value, ".")
	if !ok || rawID == "" || sig == "" {
		return ""
	}
	expected := base64.RawURLEncoding.EncodeToString(auth.MAC(s.Cfg.AuthSecret, "voice-guest-cookie", rawID))
	if subtle.ConstantTimeCompare([]byte(sig), []byte(expected)) != 1 {
		return ""
	}
	return hex.EncodeToString(auth.MAC(s.Cfg.AuthSecret, "voice-guest-id", rawID))[:32]
}

// HasGuestSession reports whether the browser carries a valid guest voice contributor cookie.
func (s *Service) HasGuestSession(r *http.Request) bool {
	return s.readGuestHash(r) != ""
}

func (s *Service) newGuestToken() (cookieValue, contributorHash string) {
	rawID := auth.Random(24)
	sig := base64.RawURLEncoding.EncodeToString(auth.MAC(s.Cfg.AuthSecret, "voice-guest-cookie", rawID))
	hash := hex.EncodeToString(auth.MAC(s.Cfg.AuthSecret, "voice-guest-id", rawID))[:32]
	return rawID + "." + sig, hash
}

func (s *Service) setGuestCookie(w http.ResponseWriter, value string) {
	http.SetCookie(w, &http.Cookie{
		Name:     s.guestCookie(),
		Value:    value,
		Path:     "/",
		MaxAge:   guestCookieMaxAge,
		HttpOnly: true,
		Secure:   !s.Cfg.Dev,
		SameSite: http.SameSiteLaxMode,
	})
}

func (s *Service) actorFrom(r *http.Request) *actor {
	if p := auth.From(r); p != nil {
		id := p.UserID
		return &actor{userID: &id}
	}
	if gh := s.readGuestHash(r); gh != "" {
		return &actor{guestHash: &gh}
	}
	return nil
}

// Enabled is true only when the flag, the key, writable storage, a published consent text and an
// active moderator (a user_roles entry or the site's admin credentials) are all present.
// Listing, download, deletion and withdrawal never depend on it.
func (s *Service) Enabled(ctx context.Context) bool {
	if !s.Cfg.VoiceCollectionFlag || !s.Cfg.AccountsEnabled() || !s.Storage.Writable() {
		return false
	}
	var ready bool
	err := s.Store.QueryRow(ctx, `SELECT
		EXISTS (SELECT 1 FROM consent_versions WHERE retired_at IS NULL)
		AND ($1 OR EXISTS (SELECT 1 FROM user_roles r JOIN users u ON u.id = r.user_id
			WHERE r.revoked_at IS NULL AND u.status = 'active'))`, s.Cfg.AdminConfigured()).Scan(&ready)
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

// Prompts answers GET /voice/prompts with published voice tasks the caller has not yet recorded.
func (s *Service) Prompts(w http.ResponseWriter, r *http.Request) error {
	if s.Cfg.VoiceSignedInOnly && auth.From(r) == nil {
		return errUnauthorized
	}
	if !s.Enabled(r.Context()) {
		return errDisabled
	}
	_, limit, err := httpx.Page(r)
	if err != nil {
		return err
	}
	var userID, guestHash *string
	if a := s.actorFrom(r); a != nil {
		userID, guestHash = a.userID, a.guestHash
	}
	rows, err := s.Store.Query(r.Context(), `SELECT t.id, t.payload, t.variety FROM lab_tasks t
		WHERE t.mode = 'voice_prompt' AND t.status = 'published' AND NOT EXISTS (
			SELECT 1 FROM voice_recordings v WHERE v.task_id = t.id AND v.state = 'stored' AND (
				($1::uuid IS NOT NULL AND v.user_id = $1::uuid)
				OR ($2::text IS NOT NULL AND v.contributor_hash = $2::text)
			)
		)
		ORDER BY random() LIMIT $3`, userID, guestHash, limit)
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

// Create answers POST /voice/recordings: it records explicit consent and reserves one upload.
// Signed-in contributors attach to their account; guests must pass Cloudflare Turnstile and
// receive a signed HttpOnly receipt cookie so they can listen, withdraw, or delete their audio.
func (s *Service) Create(w http.ResponseWriter, r *http.Request) error {
	if s.Cfg.VoiceSignedInOnly && auth.From(r) == nil {
		return errUnauthorized
	}
	ctx := r.Context()
	if !s.Enabled(ctx) {
		return errDisabled
	}
	var in struct {
		TaskID         string       `json:"taskId"`
		Variety        string       `json:"variety"`
		Consent        consentInput `json:"consent"`
		TurnstileToken string       `json:"turnstileToken"`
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

	var userID, guestHash *string
	var newGuestCookie string
	var rateKey string

	if p := auth.From(r); p != nil {
		uid := p.UserID
		userID = &uid
		rateKey = "user:" + uid
	} else {
		if s.Turnstile != nil {
			if err := s.Turnstile.Verify(ctx, in.TurnstileToken, httpx.ClientIP(r)); err != nil {
				return err
			}
		}
		rateKey = "guest:" + auth.Fingerprint(s.Cfg.AuthSecret, r)
		if existing := s.readGuestHash(r); existing != "" {
			guestHash = &existing
		} else {
			cookieVal, gh := s.newGuestToken()
			newGuestCookie = cookieVal
			guestHash = &gh
		}
		c.Attribution = false
	}

	if err := s.Limiter.Allow(ruleUpload, rateKey); err != nil {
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
		if userID != nil {
			// The user row lock makes the quota hold under concurrent reservations.
			if _, err := tx.Exec(ctx, `UPDATE users SET adult_attested_at = COALESCE(adult_attested_at, NOW()) WHERE id = $1`, *userID); err != nil {
				return err
			}
		} else {
			if _, err := tx.Exec(ctx, `SELECT pg_advisory_xact_lock(hashtext($1))`, "voice-guest:"+*guestHash); err != nil {
				return err
			}
		}
		var today int
		var mine, total int64
		if userID != nil {
			if err := tx.QueryRow(ctx, `SELECT
				(SELECT COUNT(*) FROM voice_recordings WHERE user_id = $1 AND state = 'stored' AND created_at > NOW() - INTERVAL '1 day'),
				(SELECT COALESCE(SUM(bytes), 0) FROM voice_recordings WHERE user_id = $1 AND state = 'stored'),
				(SELECT COALESCE(SUM(bytes), 0) FROM voice_recordings WHERE state = 'stored')`, *userID).Scan(&today, &mine, &total); err != nil {
				return err
			}
		} else {
			if err := tx.QueryRow(ctx, `SELECT
				(SELECT COUNT(*) FROM voice_recordings WHERE contributor_hash = $1 AND state = 'stored' AND created_at > NOW() - INTERVAL '1 day'),
				(SELECT COALESCE(SUM(bytes), 0) FROM voice_recordings WHERE contributor_hash = $1 AND state = 'stored'),
				(SELECT COALESCE(SUM(bytes), 0) FROM voice_recordings WHERE state = 'stored')`, *guestHash).Scan(&today, &mine, &total); err != nil {
				return err
			}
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
			(user_id, contributor_hash, version_id, locale, allow_store, allow_training_eval, allow_public_dataset, allow_attribution, adult_confirmed)
			VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9) RETURNING id`,
			userID, guestHash, c.VersionID, c.Locale, c.Store, c.TrainingEval, c.PublicDataset, c.Attribution, c.AdultConfirmed).Scan(&consentID); err != nil {
			return err
		}
		var created time.Time
		err = tx.QueryRow(ctx, `INSERT INTO voice_recordings (user_id, contributor_hash, consent_id, task_id, variety)
			VALUES ($1, $2, $3, $4, NULLIF($5, '')) RETURNING id, created_at`,
			userID, guestHash, consentID, in.TaskID, in.Variety).Scan(&id, &created)
		expires = created.Add(reservationLifetime)
		return err
	}); err != nil {
		return err
	}
	if newGuestCookie != "" {
		s.setGuestCookie(w, newGuestCookie)
	}
	return httpx.JSON(w, http.StatusCreated, map[string]any{"recording": map[string]any{
		"id": id, "uploadPath": "/api/v1/voice/recordings/" + id + "/audio", "expiresAt": expires.UTC(), "maxBytes": MaxBytes,
	}})
}

// Upload answers PUT /voice/recordings/{id}/audio: validate in memory, then encrypt and store.
func (s *Service) Upload(w http.ResponseWriter, r *http.Request) error {
	if s.Cfg.VoiceSignedInOnly && auth.From(r) == nil {
		return errUnauthorized
	}
	a := s.actorFrom(r)
	if a == nil {
		return errUnauthorized
	}
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	ctx := r.Context()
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
	rateKey := "put:guest:" + auth.Fingerprint(s.Cfg.AuthSecret, r)
	if a.isUser() {
		rateKey = "put:" + *a.userID
	}
	if err := s.Limiter.Allow(ruleUpload, rateKey); err != nil {
		return err
	}

	var state, versionID string
	var created time.Time
	var promptText, reference string
	var promptMin, promptMax float64
	err = s.Store.QueryRow(ctx, `SELECT v.state, v.created_at, c.version_id, t.payload->>'text',
			COALESCE(t.payload->>'reference', ''), COALESCE((t.payload->>'minSeconds')::float8, 0), COALESCE((t.payload->>'maxSeconds')::float8, 0)
		FROM voice_recordings v JOIN voice_consents c ON c.id = v.consent_id JOIN lab_tasks t ON t.id = v.task_id
		WHERE v.id = $1 AND (($2::uuid IS NOT NULL AND v.user_id = $2::uuid) OR ($3::text IS NOT NULL AND v.contributor_hash = $3::text))`,
		id, a.userID, a.guestHash).Scan(&state, &created, &versionID, &promptText, &reference, &promptMin, &promptMax)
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

	storageKey, wrapped, err := s.Storage.Save(ctx, audio.File)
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
			(mode, task_id, user_id, anon_fingerprint, content_hash, group_key, source_id, variety, cc0_consent, consent_text_version)
			SELECT 'voice_prompt', task_id, user_id, contributor_hash, $2, $3, 'community-voice', variety, FALSE, $4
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
		if a.isUser() {
			pendingPoints, err = points.CreditPending(ctx, tx, *a.userID, submissionID, "voice_prompt", 1)
		}
		return err
	})
	if err != nil {
		_ = s.Storage.Delete(ctx, storageKey)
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

// Recording is one of a contributor's recordings, without any storage detail.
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

func listByActor(ctx context.Context, q store.Querier, a actor, limit, offset int) ([]Recording, error) {
	rows, err := q.Query(ctx, `SELECT v.id, v.state, v.task_id, t.payload->>'text', v.duration_ms, v.variety, v.created_at,
			(SELECT s.status FROM sub_voice_prompt p JOIN lab_submissions s ON s.id = p.submission_id WHERE p.recording_id = v.id),
			c.version_id,
			c.allow_training_eval AND NOT EXISTS (SELECT 1 FROM voice_requests q WHERE (
				($1::uuid IS NOT NULL AND q.user_id = $1::uuid) OR ($2::text IS NOT NULL AND q.contributor_hash = $2::text)
			) AND q.kind = 'withdraw_training' AND (q.recording_id IS NULL OR q.recording_id = v.id)),
			c.allow_public_dataset AND NOT EXISTS (SELECT 1 FROM voice_requests q WHERE (
				($1::uuid IS NOT NULL AND q.user_id = $1::uuid) OR ($2::text IS NOT NULL AND q.contributor_hash = $2::text)
			) AND q.kind = 'withdraw_public' AND (q.recording_id IS NULL OR q.recording_id = v.id)),
			c.allow_attribution AND NOT EXISTS (SELECT 1 FROM voice_requests q WHERE (
				($1::uuid IS NOT NULL AND q.user_id = $1::uuid) OR ($2::text IS NOT NULL AND q.contributor_hash = $2::text)
			) AND q.kind = 'withdraw_attribution' AND (q.recording_id IS NULL OR q.recording_id = v.id))
		FROM voice_recordings v JOIN voice_consents c ON c.id = v.consent_id JOIN lab_tasks t ON t.id = v.task_id
		WHERE ($1::uuid IS NOT NULL AND v.user_id = $1::uuid) OR ($2::text IS NOT NULL AND v.contributor_hash = $2::text)
		ORDER BY v.created_at DESC, v.id LIMIT $3 OFFSET $4`, a.userID, a.guestHash, limit, offset)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, pgx.RowToStructByPos[Recording])
}

// List returns a user's recordings; also used by the account export.
func List(ctx context.Context, q store.Querier, userID string, limit, offset int) ([]Recording, error) {
	return listByActor(ctx, q, actor{userID: &userID}, limit, offset)
}

// Mine answers GET /me/recordings for either a signed-in user or a guest voice cookie holder.
func (s *Service) Mine(w http.ResponseWriter, r *http.Request) error {
	a := s.actorFrom(r)
	if a == nil {
		return errUnauthorized
	}
	offset, limit, err := httpx.Page(r)
	if err != nil {
		return err
	}
	items, err := listByActor(r.Context(), s.Store, *a, limit+1, offset)
	if err != nil {
		return err
	}
	next := httpx.NextCursor(offset, limit, len(items))
	return httpx.JSON(w, http.StatusOK, map[string]any{"items": items[:min(limit, len(items))], "nextCursor": next})
}

func (s *Service) serve(ctx context.Context, w http.ResponseWriter, storageKey string, wrapped []byte) error {
	data, err := s.Storage.Load(ctx, storageKey, wrapped)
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

func (s *Service) stored(ctx context.Context, id string, owner *actor) (string, []byte, error) {
	var key string
	var wrapped []byte
	var userID, guestHash *string
	unrestricted := owner == nil
	if owner != nil {
		userID, guestHash = owner.userID, owner.guestHash
	}
	err := s.Store.QueryRow(ctx, `SELECT storage_key, wrapped_key FROM voice_recordings
		WHERE id = $1 AND state = 'stored' AND (
			$2
			OR ($3::uuid IS NOT NULL AND user_id = $3::uuid)
			OR ($4::text IS NOT NULL AND contributor_hash = $4::text)
		)`, id, unrestricted, userID, guestHash).Scan(&key, &wrapped)
	if errors.Is(err, pgx.ErrNoRows) {
		err = httpx.NotFound()
	}
	return key, wrapped, err
}

// MyAudio answers GET /me/recordings/{id}/audio; it works with collection off.
func (s *Service) MyAudio(w http.ResponseWriter, r *http.Request) error {
	a := s.actorFrom(r)
	if a == nil {
		return errUnauthorized
	}
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	ctx := r.Context()
	key, wrapped, err := s.stored(ctx, id, a)
	if err != nil {
		return err
	}
	return s.serve(ctx, w, key, wrapped)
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
	return s.serve(ctx, w, key, wrapped)
}

// Purge destroys a recording's ciphertext and wrapped key and keeps the row without audio data.
// withdraw also takes the submission out of review and future datasets.
func (s *Service) Purge(ctx context.Context, recordingID string, withdraw bool) error {
	var storageKey *string
	err := s.Store.Tx(ctx, func(tx pgx.Tx) error {
		var userID *string
		var state string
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
		return lab.WithdrawByActor(ctx, tx, userID, submissionID, status, revision)
	})
	if err != nil {
		return err
	}
	// The key is already destroyed, so a copy left behind by a failure here is unreadable; the
	// sweep job removes it.
	if storageKey != nil {
		return s.Storage.Delete(ctx, *storageKey)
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

// PurgeUser deletes every recording of a signed-in user.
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

func (s *Service) purgeGuest(ctx context.Context, guestHash string) error {
	ids, err := s.ids(ctx, `SELECT id FROM voice_recordings WHERE contributor_hash = $1 AND state <> 'purged'`, guestHash)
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

func (s *Service) mustOwn(ctx context.Context, id string, a actor) error {
	var owns bool
	if err := s.Store.QueryRow(ctx, `SELECT EXISTS (SELECT 1 FROM voice_recordings WHERE id = $1 AND (
		($2::uuid IS NOT NULL AND user_id = $2::uuid) OR ($3::text IS NOT NULL AND contributor_hash = $3::text)
	))`, id, a.userID, a.guestHash).Scan(&owns); err != nil {
		return err
	}
	if !owns {
		return httpx.NotFound()
	}
	return nil
}

func (s *Service) deleteForActor(ctx context.Context, a actor, recordingID *string) error {
	var requestID string
	if err := s.Store.QueryRow(ctx, `INSERT INTO voice_requests (user_id, contributor_hash, recording_id, kind)
		VALUES ($1, $2, $3, 'delete') RETURNING id`, a.userID, a.guestHash, recordingID).Scan(&requestID); err != nil {
		return err
	}
	var err error
	if recordingID != nil {
		err = s.Purge(ctx, *recordingID, true)
	} else if a.isUser() {
		err = s.PurgeUser(ctx, *a.userID)
	} else if a.guestHash != nil {
		err = s.purgeGuest(ctx, *a.guestHash)
	}
	if err != nil {
		return err // the request stays open and the job finishes it
	}
	_, err = s.Store.Exec(ctx, `UPDATE voice_requests SET completed_at = NOW() WHERE id = $1`, requestID)
	return err
}

// Delete answers DELETE /me/recordings/{id}; it works with collection off.
func (s *Service) Delete(w http.ResponseWriter, r *http.Request) error {
	a := s.actorFrom(r)
	if a == nil {
		return errUnauthorized
	}
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	ctx := r.Context()
	if err := s.mustOwn(ctx, id, *a); err != nil {
		return err
	}
	if err := s.deleteForActor(ctx, *a, &id); err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, nil)
}

// Withdraw answers POST /me/voice/withdrawals; no recordingId means every recording.
func (s *Service) Withdraw(w http.ResponseWriter, r *http.Request) error {
	a := s.actorFrom(r)
	if a == nil {
		return errUnauthorized
	}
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
	ctx := r.Context()
	if in.RecordingID != nil {
		if !lab.UUID(*in.RecordingID) {
			return httpx.NotFound()
		}
		if err := s.mustOwn(ctx, *in.RecordingID, *a); err != nil {
			return err
		}
	}
	if in.Kind == "delete" {
		if err := s.deleteForActor(ctx, *a, in.RecordingID); err != nil {
			return err
		}
	} else if _, err := s.Store.Exec(ctx, `INSERT INTO voice_requests (user_id, contributor_hash, recording_id, kind, completed_at)
		VALUES ($1, $2, $3, $4, NOW())`, a.userID, a.guestHash, in.RecordingID, in.Kind); err != nil {
		// Applied where data is read: every later snapshot filters on these rows.
		return err
	}
	return httpx.JSON(w, http.StatusOK, nil)
}

// Jobs drops abandoned reservations, finishes open deletion requests, purges recordings 30 days
// after rejection and sweeps orphaned files and blobs.
func (s *Service) Jobs(ctx context.Context) error {
	if _, err := s.Store.Exec(ctx, `UPDATE voice_recordings SET state = 'invalid', failure_code = 'expired'
		WHERE state = 'awaiting_upload' AND created_at < NOW() - make_interval(secs => $1)`, reservationLifetime.Seconds()); err != nil {
		return err
	}
	rows, err := s.Store.Query(ctx, `SELECT id, user_id, contributor_hash, recording_id FROM voice_requests WHERE kind = 'delete' AND completed_at IS NULL`)
	if err != nil {
		return err
	}
	type request struct {
		ID              string
		UserID          *string
		ContributorHash *string
		RecordingID     *string
	}
	open, err := pgx.CollectRows(rows, pgx.RowToStructByPos[request])
	if err != nil {
		return err
	}
	for _, q := range open {
		switch {
		case q.RecordingID != nil:
			err = s.Purge(ctx, *q.RecordingID, true)
		case q.UserID != nil:
			err = s.PurgeUser(ctx, *q.UserID)
		case q.ContributorHash != nil:
			err = s.purgeGuest(ctx, *q.ContributorHash)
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
	return s.Storage.Sweep(ctx, referenced)
}
