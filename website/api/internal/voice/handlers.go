package voice

import (
	"bytes"
	"context"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"math"
	"net/http"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"sync"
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
var (
	ruleUpload     = httpx.Rule{Name: "voice_upload", Max: 60, Window: 1 * time.Minute}
	ruleTranscribe = httpx.Rule{Name: "voice_transcribe", Max: 12, Window: 1 * time.Minute}
)

const (
	modeReadAloud = "read_aloud"
	modeNatural   = "natural_speech"

	// repeatedAudio is the fingerprint similarity above which two recordings are the same take.
	repeatedAudio = 0.985
	// shareMinTotal is the dataset size below which no speaker is held back.
	shareMinTotal = 50
	// maxTranscript is the database's bound on a transcript, in characters.
	maxTranscript = 1000
)

// storedBytes is what one recording occupies: the standardized file, and the original when it is
// a separate one.
const storedBytes = `COALESCE(bytes, 0)::bigint + CASE WHEN original_storage_key IS DISTINCT FROM storage_key
	THEN COALESCE(original_bytes, 0) ELSE 0 END`

// Service holds what the endpoints, the jobs and account deletion share.
type Service struct {
	Cfg       *config.Config
	Store     *store.Store
	Storage   *Storage
	Limiter   *httpx.Limiter
	Turnstile *turnstile.Verifier

	// PrimaryASR is Shrota; SecondaryASR is an optional cross-check. Either may be unavailable.
	PrimaryASR   ASRRunner
	SecondaryASR ASRRunner

	asrOnce sync.Once
	asrWake chan struct{}
}

func (s *Service) wake() chan struct{} {
	s.asrOnce.Do(func() { s.asrWake = make(chan struct{}, 1) })
	return s.asrWake
}

// TriggerAsyncASR asks the worker to look at the queue now. It never blocks: one waiting signal
// is enough, since the worker reads the queue from the database.
func (s *Service) TriggerAsyncASR() {
	select {
	case s.wake() <- struct{}{}:
	default:
	}
}

// ASRProcessor builds the processor from the service's parts, so tests can replace any of them.
func (s *Service) ASRProcessor() *ASRProcessor {
	return &ASRProcessor{Store: s.Store, Storage: s.Storage, Primary: s.PrimaryASR, Secondary: s.SecondaryASR}
}

// RunASRWorker transcribes and routes new recordings until ctx ends.
func (s *Service) RunASRWorker(ctx context.Context) {
	ticker := time.NewTicker(5 * time.Second)
	defer ticker.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-s.wake():
		case <-ticker.C:
		}
		if err := s.ASRProcessor().ProcessPending(ctx, 10); err != nil && ctx.Err() == nil {
			slog.Warn("voice ASR worker failed", "error", err)
		}
	}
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

var categoryRe = regexp.MustCompile(`^[a-z][a-z_]{1,39}$`)

// Prompts answers GET /voice/prompts with published voice tasks the caller has not yet recorded,
// the least recorded first. Prompts that reached their target come last, never not at all.
func (s *Service) Prompts(w http.ResponseWriter, r *http.Request) error {
	if s.Cfg.VoiceSignedInOnly && auth.From(r) == nil {
		return errUnauthorized
	}
	ctx := r.Context()
	if !s.Enabled(ctx) {
		return errDisabled
	}
	mode, category := r.URL.Query().Get("mode"), r.URL.Query().Get("category")
	if mode == "" {
		mode = modeReadAloud
	}
	if mode != modeReadAloud && mode != modeNatural {
		return httpx.Invalid("mode must be read_aloud or natural_speech.")
	}
	if category != "" && !categoryRe.MatchString(category) {
		return httpx.Invalid("category is not valid.")
	}
	_, limit, err := httpx.Page(r)
	if err != nil {
		return err
	}
	settings, err := loadSettings(ctx, s.Store)
	if err != nil {
		return err
	}
	var userID, guestHash *string
	if a := s.actorFrom(r); a != nil {
		userID, guestHash = a.userID, a.guestHash
	}
	rows, err := s.Store.Query(ctx, `WITH open AS (
			SELECT t.id, t.payload, t.variety, COALESCE(NULLIF(t.payload->>'category', ''), 'everyday') AS category,
				(SELECT COUNT(*) FROM voice_recordings v WHERE v.task_id = t.id AND v.state = 'stored'
					AND v.lifecycle_state NOT IN ('REJECTED', 'WITHDRAWN')) AS stored_count
			FROM lab_tasks t
			WHERE t.mode = 'voice_prompt' AND t.status = 'published'
			  AND COALESCE(NULLIF(t.payload->>'promptMode', ''), 'read_aloud') = $3
			  AND NOT EXISTS (
				SELECT 1 FROM voice_recordings v WHERE v.task_id = t.id AND v.state = 'stored' AND v.lifecycle_state <> 'REJECTED' AND (
					($1::uuid IS NOT NULL AND v.user_id = $1::uuid)
					OR ($2::text IS NOT NULL AND v.contributor_hash = $2::text)
				)
			  ))
		SELECT id, payload, variety, category, stored_count FROM open WHERE $4 = '' OR category = $4
		ORDER BY (stored_count >= $5) ASC, stored_count ASC, random() LIMIT $6`,
		userID, guestHash, mode, category, settings.MaxRecordingsPerPrompt, limit)
	if err != nil {
		return err
	}
	type prompt struct {
		ID             string          `json:"id"`
		Payload        json.RawMessage `json:"payload"`
		Variety        *string         `json:"variety"`
		Category       string          `json:"category"`
		RecordedCount  int             `json:"recordedCount"`
		TargetCount    int             `json:"targetCount" db:"-"`
		RecordingCount int             `json:"recordingCount" db:"-"`
		RecordingMode  string          `json:"recordingMode" db:"-"`
	}
	prompts, err := pgx.CollectRows(rows, func(row pgx.CollectableRow) (prompt, error) {
		p := prompt{TargetCount: settings.MaxRecordingsPerPrompt, RecordingMode: mode}
		err := row.Scan(&p.ID, &p.Payload, &p.Variety, &p.Category, &p.RecordedCount)
		p.RecordingCount = p.RecordedCount
		return p, err
	})
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"prompts": prompts})
}

func audioBody(r *http.Request) error {
	if r.Header.Get("Content-Type") != "audio/wav" {
		return httpx.Fail(http.StatusUnsupportedMediaType, "unsupported_media_type", "Content-Type must be audio/wav.")
	}
	if r.ContentLength < 0 {
		return httpx.Fail(http.StatusLengthRequired, "length_required", "Content-Length is required.")
	}
	if r.ContentLength > MaxBytes {
		return httpx.Fail(http.StatusRequestEntityTooLarge, "too_large", "The recording is larger than 3 MiB.")
	}
	return nil
}

// refused answers 422 with the reason in both languages; httpx.Error carries only one.
func refused(w http.ResponseWriter, r *Rejection) error {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(http.StatusUnprocessableEntity)
	return json.NewEncoder(w).Encode(map[string]any{
		"ok": false, "code": "audio_rejected", "reasonCode": r.Code,
		"errors": []string{r.Message}, "errorsNe": []string{r.MessageNe},
	})
}

// Transcribe answers POST /voice/transcribe: a draft transcript for the contributor to correct.
// The audio is held in memory for this request only.
func (s *Service) Transcribe(w http.ResponseWriter, r *http.Request) error {
	ctx := r.Context()
	if !s.Enabled(ctx) {
		return errDisabled
	}
	if err := audioBody(r); err != nil {
		return err
	}
	if err := s.Limiter.Allow(ruleTranscribe, auth.From(r).UserID); err != nil {
		return err
	}
	none := map[string]any{"available": false, "transcript": ""}
	if s.PrimaryASR == nil || !s.PrimaryASR.Available() {
		return httpx.JSON(w, http.StatusOK, none)
	}
	data, err := io.ReadAll(r.Body)
	if err != nil {
		return err
	}
	audio, err := Validate(data, 0, 0)
	var rejected *Rejection
	if errors.As(err, &rejected) {
		return refused(w, rejected)
	}
	if err != nil {
		return err
	}
	draft, err := s.PrimaryASR.Transcribe(ctx, audio.File)
	if err != nil {
		// A draft is a convenience: the contributor can always type the transcript.
		slog.Warn("voice draft transcription failed", "error", err)
		return httpx.JSON(w, http.StatusOK, none)
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{
		"available": true, "transcript": draft.Transcript, "model": draft.ModelName,
	})
}

type consentInput struct {
	VersionID      string `json:"versionId"`
	Locale         string `json:"locale"`
	Store          bool   `json:"store"`
	TrainingEval   bool   `json:"trainingEval"`
	PublicDataset  bool   `json:"publicDataset"`
	Attribution    bool   `json:"attribution"`
	AdultConfirmed bool   `json:"adultConfirmed"`
	// Both are part of the wording a contributor agrees to. A client that asks for them
	// separately must send true.
	ASRAnalysis *bool `json:"asrAnalysis"`
	HumanReview *bool `json:"humanReview"`
}

func declined(answer *bool) bool { return answer != nil && !*answer }

// speakerShareReached holds back one voice only when the dataset is big enough, and has enough
// speakers, for the limit to be reachable at all: seven people cannot each stay under 10 %.
func speakerShareReached(mine, total, speakers int, maxPct float64) bool {
	if total < shareMinTotal || float64(speakers) <= math.Ceil(100/maxPct) {
		return false
	}
	return 100*float64(mine+1)/float64(total+1) > maxPct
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
		TaskID                string              `json:"taskId"`
		RecordingMode         string              `json:"recordingMode"`
		ContributorTranscript string              `json:"contributorTranscript"`
		Variety               string              `json:"variety"`
		SpeakerMetadata       speakerProfileInput `json:"speakerMetadata"`
		Consent               consentInput        `json:"consent"`
		TurnstileToken        string              `json:"turnstileToken"`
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
	if !slices.Contains([]string{"", modeReadAloud, modeNatural}, in.RecordingMode) {
		return httpx.Invalid("recordingMode must be read_aloud or natural_speech.")
	}
	transcript := nepali.Clean(in.ContributorTranscript)
	if len([]rune(transcript)) > maxTranscript {
		return httpx.Invalid("contributorTranscript must be 1000 characters or fewer.")
	}
	if err := in.SpeakerMetadata.validate(); err != nil {
		return err
	}
	c := in.Consent
	if !c.Store || !c.TrainingEval || !c.AdultConfirmed || declined(c.ASRAnalysis) || declined(c.HumanReview) {
		return httpx.Fail(http.StatusBadRequest, "consent_required",
			"Storage, automatic and human checks, training and evaluation, and the age confirmation are required to upload.")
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
	if userID != nil {
		if err := checkRestricted(ctx, s.Store, *userID); err != nil {
			return err
		}
	}
	settings, err := loadSettings(ctx, s.Store)
	if err != nil {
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
		var mode, category, spoken string
		err = tx.QueryRow(ctx, `SELECT COALESCE(NULLIF(payload->>'promptMode', ''), 'read_aloud'),
				COALESCE(NULLIF(payload->>'category', ''), 'everyday'),
				COALESCE(NULLIF(payload->>'reference', ''), payload->>'text', '')
			FROM lab_tasks WHERE id = $1 AND mode = 'voice_prompt' AND status = 'published'`, in.TaskID).Scan(&mode, &category, &spoken)
		if errors.Is(err, pgx.ErrNoRows) {
			return httpx.Fail(http.StatusConflict, "task_unavailable", "That prompt is no longer open.")
		}
		if err != nil {
			return err
		}
		if in.RecordingMode != "" && in.RecordingMode != mode {
			return httpx.Invalid("recordingMode does not match this prompt.")
		}
		// A topic is a question, not what was said, so it is never the expected transcript.
		expected := &spoken
		if mode == modeNatural {
			expected = nil
			if transcript == "" {
				return httpx.Invalid("contributorTranscript is required for natural speech.")
			}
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
		var today, myRecordings, recordings, speakers int
		var mine, total int64
		if err := tx.QueryRow(ctx, `SELECT
				COUNT(*) FILTER (WHERE own AND created_at > NOW() - INTERVAL '1 day'),
				COALESCE(SUM(size) FILTER (WHERE own), 0)::bigint, COALESCE(SUM(size), 0)::bigint,
				COUNT(*) FILTER (WHERE own AND live), COUNT(*) FILTER (WHERE live),
				COUNT(DISTINCT speaker) FILTER (WHERE live)
			FROM (SELECT created_at, `+storedBytes+` AS size, lifecycle_state <> 'REJECTED' AS live,
					COALESCE(user_id::text, contributor_hash) AS speaker,
					(($1::uuid IS NOT NULL AND user_id = $1::uuid) OR ($2::text IS NOT NULL AND contributor_hash = $2::text)) IS TRUE AS own
				FROM voice_recordings WHERE state = 'stored') v`, userID, guestHash).
			Scan(&today, &mine, &total, &myRecordings, &recordings, &speakers); err != nil {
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
		if speakerShareReached(myRecordings, recordings, speakers, settings.MaxSpeakerSharePct) {
			return httpx.Fail(http.StatusConflict, "speaker_share_reached",
				"Thank you! The dataset already holds many of your recordings. Please help by verifying others' recordings for now.")
		}
		metadata := map[string]string{}
		if userID != nil {
			profile, err := loadSpeakerProfile(ctx, tx, *userID)
			if err != nil {
				return err
			}
			metadata = profile.metadata()
		}
		in.SpeakerMetadata.merge(metadata)
		var consentID string
		if err := tx.QueryRow(ctx, `INSERT INTO voice_consents
			(user_id, contributor_hash, version_id, locale, allow_store, allow_training_eval, allow_public_dataset, allow_attribution, adult_confirmed)
			VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9) RETURNING id`,
			userID, guestHash, c.VersionID, c.Locale, c.Store, c.TrainingEval, c.PublicDataset, c.Attribution, c.AdultConfirmed).Scan(&consentID); err != nil {
			return err
		}
		var created time.Time
		if err := tx.QueryRow(ctx, `INSERT INTO voice_recordings (user_id, contributor_hash, consent_id, task_id, variety,
				recording_mode, prompt_category, expected_transcript, contributor_transcript, speaker_metadata)
			VALUES ($1, $2, $3, $4, NULLIF($5, ''), $6, $7, $8, NULLIF($9, ''), $10) RETURNING id, created_at`,
			userID, guestHash, consentID, in.TaskID, in.Variety, mode, category, expected, transcript, metadata).Scan(&id, &created); err != nil {
			return err
		}
		expires = created.Add(reservationLifetime)
		return lifecycleEvent(ctx, tx, id, nil, stateRaw, "user", userID, "upload reserved", nil)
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
	if err := audioBody(r); err != nil {
		return err
	}
	rateKey := "put:guest:" + auth.Fingerprint(s.Cfg.AuthSecret, r)
	if a.isUser() {
		rateKey = "put:" + *a.userID
	}
	if err := s.Limiter.Allow(ruleUpload, rateKey); err != nil {
		return err
	}

	var state, versionID, mode string
	var created time.Time
	var promptText string
	var expected, contributed *string
	var promptMin, promptMax float64
	err = s.Store.QueryRow(ctx, `SELECT v.state, v.created_at, c.version_id, t.payload->>'text', v.recording_mode,
			v.expected_transcript, v.contributor_transcript,
			COALESCE((t.payload->>'minSeconds')::float8, 0), COALESCE((t.payload->>'maxSeconds')::float8, 0)
		FROM voice_recordings v JOIN voice_consents c ON c.id = v.consent_id JOIN lab_tasks t ON t.id = v.task_id
		WHERE v.id = $1 AND (($2::uuid IS NOT NULL AND v.user_id = $2::uuid) OR ($3::text IS NOT NULL AND v.contributor_hash = $3::text))`,
		id, a.userID, a.guestHash).Scan(&state, &created, &versionID, &promptText, &mode, &expected, &contributed, &promptMin, &promptMax)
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

	// What was said, as far as anyone has written it down: the transcript reviewers will check.
	var spoken, source string
	switch {
	case contributed != nil:
		spoken, source = *contributed, "contributor"
	case expected != nil:
		spoken, source = *expected, "prompt"
	default:
		spoken, source = promptText, "prompt"
	}

	data, err := io.ReadAll(r.Body)
	if err != nil {
		return err
	}
	refuse := func(code string) error {
		return s.Store.Tx(ctx, func(tx pgx.Tx) error {
			tag, err := tx.Exec(ctx, `UPDATE voice_recordings SET state = 'invalid', failure_code = $2,
				lifecycle_state = 'REJECTED', rejection_reason = $2 WHERE id = $1 AND state = 'awaiting_upload'`, id, code)
			if err != nil || tag.RowsAffected() == 0 {
				return err
			}
			if _, err := tx.Exec(ctx, `INSERT INTO voice_quality_reports (recording_id, passed, rejection_code)
				VALUES ($1, FALSE, $2)`, id, code); err != nil {
				return err
			}
			from := stateRaw
			return lifecycleEvent(ctx, tx, id, &from, stateRejected, "system", nil, code, nil)
		})
	}
	prompt := promptText
	if expected != nil {
		prompt = *expected
	}
	audio, err := ValidateForPrompt(data, prompt, promptMin, promptMax, mode)
	var rejected *Rejection
	if errors.As(err, &rejected) {
		if err := refuse(rejected.Code); err != nil {
			return err
		}
		return refused(w, rejected)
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
	repeats, err := s.repeatedTake(ctx, *a, audio.AudioFingerprint)
	if err != nil {
		return err
	}
	settings, err := loadSettings(ctx, s.Store)
	if err != nil {
		return err
	}
	terms, err := LoadModerationTerms(ctx, s.Store)
	if err != nil {
		return err
	}
	sources := map[string]string{}
	if expected != nil {
		sources["expected"] = *expected
	}
	if contributed != nil {
		sources["contributor"] = *contributed
	}
	moderation := ModerateTranscripts(terms, sources)
	qualityFlags := append([]string{}, audio.Flags...)
	required := settings.MinPositiveReviews
	if repeats != "" {
		qualityFlags = append(qualityFlags, "repeated_audio_pattern")
	}
	if repeats != "" || audio.Flagged {
		required = max(required, settings.DifficultPositiveReviews)
	}

	storageKey, wrapped, err := s.Storage.Save(ctx, audio.File)
	if err != nil {
		return err
	}
	// An upload that already is the standard file is not kept twice.
	originalKey, originalWrapped, original := storageKey, wrapped, audio.OriginalFile
	if len(original) == 0 {
		original = audio.File
	}
	if !bytes.Equal(original, audio.File) {
		if originalKey, originalWrapped, err = s.Storage.Save(ctx, original); err != nil {
			_ = s.Storage.Delete(ctx, storageKey)
			return err
		}
	}
	var submissionID string
	pendingPoints := 0
	current := stateProcessing
	err = s.Store.Tx(ctx, func(tx pgx.Tx) error {
		tag, err := tx.Exec(ctx, `UPDATE voice_recordings SET state = 'stored', storage_key = $2, wrapped_key = $3, bytes = $4,
			sample_rate = $5, duration_ms = $6, pcm_sha256 = $7, rms_dbfs = $8, clipped_ratio = $9,
			failure_code = $10, stored_at = NOW(), original_storage_key = $11, original_wrapped_key = $12, original_bytes = $13,
			original_sample_rate = $14, original_sha256 = $15, audio_fingerprint = NULLIF($16, ''), snr_db = $17,
			noise_floor_dbfs = $18, peak_dbfs = $19, voiced_ratio = $20, overlap_risk = $21, quality_flags = $22,
			lifecycle_state = 'PROCESSING', asr_status = 'pending', asr_next_attempt_at = NULL,
			active_transcript_revision = 1, required_positive_reviews = $23
			WHERE id = $1 AND state = 'awaiting_upload'`,
			id, storageKey, wrapped, len(audio.File), audio.SampleRate, audio.DurationMs, audio.PCMSHA256,
			audio.RMSDBFS, audio.ClippedRatio, flag(slices.Contains(audio.Flags, FlagClipping)), originalKey, originalWrapped, len(original),
			audio.OriginalSampleRate, audio.OriginalSHA256, audio.AudioFingerprint, audio.SNRDB,
			audio.NoiseFloorDBFS, audio.PeakDBFS, audio.VoicedRatio, audio.OverlapRisk, qualityFlags, required)
		if err != nil {
			return err
		}
		if tag.RowsAffected() != 1 {
			return httpx.Fail(http.StatusConflict, "state_conflict", "This reservation has already been used.")
		}
		if _, err := tx.Exec(ctx, `INSERT INTO voice_quality_reports (recording_id, passed, duration_ms, rms_dbfs, peak_dbfs,
				noise_floor_dbfs, snr_db, clipped_ratio, voiced_ratio, dc_offset, overlap_risk, flags)
			VALUES ($1, TRUE, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11)`, id, audio.DurationMs, audio.RMSDBFS, audio.PeakDBFS,
			audio.NoiseFloorDBFS, audio.SNRDB, audio.ClippedRatio, audio.VoicedRatio, audio.DCOffset, audio.OverlapRisk, qualityFlags); err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, `INSERT INTO voice_transcript_revisions (recording_id, revision_no, source, transcript, author_user_id, author_hash)
			VALUES ($1, 1, $2::text, $3, CASE WHEN $2::text = 'contributor' THEN $4::uuid END, CASE WHEN $2::text = 'contributor' THEN $5::text END)`,
			id, source, spoken, a.userID, a.guestHash); err != nil {
			return err
		}
		from := stateRaw
		if err := lifecycleEvent(ctx, tx, id, &from, stateProcessing, "system", nil, "passed automatic audio checks", nil); err != nil {
			return err
		}
		if moderation.Flagged {
			// Either severity keeps it from the community; only "quarantine" ends processing here.
			if moderation.Quarantine {
				current = stateQuarantined
			}
			if _, err := tx.Exec(ctx, `UPDATE voice_recordings SET moderation_flagged = TRUE, moderation_flags = $2,
				lifecycle_state = $3 WHERE id = $1`, id, moderation.Matches, current); err != nil {
				return err
			}
		}
		if current == stateQuarantined {
			from = stateProcessing
			if err := lifecycleEvent(ctx, tx, id, &from, current, "moderation", nil, "transcript needs a moderator",
				map[string]any{"flags": moderation.Matches}); err != nil {
				return err
			}
		}
		// The Nepali that is spoken decides the split and the held-out exclusion, also when the
		// prompt on screen is Romanized.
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
		if !a.isUser() {
			return nil
		}
		// Metrics before points: votes take these two locks in the same order.
		if _, err := tx.Exec(ctx, `INSERT INTO voice_user_metrics (user_id, recordings_submitted) VALUES ($1, 1)
			ON CONFLICT (user_id) DO UPDATE SET recordings_submitted = voice_user_metrics.recordings_submitted + 1, updated_at = NOW()`,
			*a.userID); err != nil {
			return err
		}
		if repeats != "" {
			if err := abuseEvent(ctx, tx, *a.userID, nil, "repeated_audio_pattern", "warning",
				map[string]any{"recordingId": id, "resembles": repeats}); err != nil {
				return err
			}
		}
		pendingPoints, err = points.CreditVoicePending(ctx, tx, *a.userID, submissionID, 1)
		return err
	})
	if err != nil {
		_ = s.Storage.Delete(ctx, storageKey)
		if originalKey != storageKey {
			_ = s.Storage.Delete(ctx, originalKey)
		}
		if store.IsUnique(err, "") {
			return duplicate
		}
		return err
	}
	s.TriggerAsyncASR()
	return httpx.JSON(w, http.StatusOK, map[string]any{
		"recording": map[string]any{"id": id, "state": "stored", "lifecycleState": current,
			"durationMs": audio.DurationMs, "qualityFlags": qualityFlags},
		"submissionId": submissionID, "pointsPending": pendingPoints,
	})
}

// repeatedTake returns the caller's recent recording that sounds the same as this one, if any.
func (s *Service) repeatedTake(ctx context.Context, a actor, fingerprint string) (string, error) {
	if fingerprint == "" {
		return "", nil
	}
	rows, err := s.Store.Query(ctx, `SELECT id, audio_fingerprint FROM voice_recordings
		WHERE state = 'stored' AND audio_fingerprint IS NOT NULL
		  AND (($1::uuid IS NOT NULL AND user_id = $1::uuid) OR ($2::text IS NOT NULL AND contributor_hash = $2::text))
		ORDER BY created_at DESC LIMIT 50`, a.userID, a.guestHash)
	if err != nil {
		return "", err
	}
	type take struct{ ID, Fingerprint string }
	takes, err := pgx.CollectRows(rows, pgx.RowToStructByPos[take])
	if err != nil {
		return "", err
	}
	for _, t := range takes {
		if FingerprintSimilarity(fingerprint, t.Fingerprint) >= repeatedAudio {
			return t.ID, nil
		}
	}
	return "", nil
}

// flag is stored in failure_code of an accepted upload that a moderator should listen to closely.
func flag(clipping bool) *string {
	if !clipping {
		return nil
	}
	code := "flag_clipping"
	return &code
}

// Recording is one of a contributor's recordings, without any storage detail and without the
// automatic recogniser's score, which says nothing about how well someone speaks.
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

	LifecycleState          string   `json:"lifecycleState"`
	RecordingMode           string   `json:"recordingMode"`
	PromptCategory          string   `json:"promptCategory"`
	ExpectedTranscript      *string  `json:"expectedTranscript"`
	ContributorTranscript   *string  `json:"contributorTranscript"`
	FinalVerifiedTranscript *string  `json:"finalVerifiedTranscript"`
	ASRStatus               string   `json:"asrStatus"`
	QualityFlags            []string `json:"qualityFlags"`
	RejectionReason         *string  `json:"rejectionReason"`
}

func listByActor(ctx context.Context, q store.Querier, a actor, limit, offset int) ([]Recording, error) {
	rows, err := q.Query(ctx, `SELECT v.id, v.state, v.task_id, t.payload->>'text', v.duration_ms, v.variety, v.created_at,
			(SELECT s.status FROM sub_voice_prompt p JOIN lab_submissions s ON s.id = p.submission_id WHERE p.recording_id = v.id),
			c.version_id,
			c.allow_training_eval AND NOT EXISTS (SELECT 1 FROM voice_requests q WHERE (
				($1::uuid IS NOT NULL AND q.user_id = $1::uuid) OR ($2::text IS NOT NULL AND q.contributor_hash = $2::text)
			) AND q.kind = 'withdraw_training' AND (q.recording_id IS NULL OR q.recording_id = v.id) AND q.requested_at >= v.created_at),
			c.allow_public_dataset AND NOT EXISTS (SELECT 1 FROM voice_requests q WHERE (
				($1::uuid IS NOT NULL AND q.user_id = $1::uuid) OR ($2::text IS NOT NULL AND q.contributor_hash = $2::text)
			) AND q.kind = 'withdraw_public' AND (q.recording_id IS NULL OR q.recording_id = v.id) AND q.requested_at >= v.created_at),
			c.allow_attribution AND NOT EXISTS (SELECT 1 FROM voice_requests q WHERE (
				($1::uuid IS NOT NULL AND q.user_id = $1::uuid) OR ($2::text IS NOT NULL AND q.contributor_hash = $2::text)
			) AND q.kind = 'withdraw_attribution' AND (q.recording_id IS NULL OR q.recording_id = v.id) AND q.requested_at >= v.created_at),
			v.lifecycle_state, v.recording_mode, v.prompt_category, v.expected_transcript, v.contributor_transcript,
			CASE WHEN v.lifecycle_state IN ('HUMAN_VERIFIED', 'TRAINING_APPROVED', 'EVALUATION_RESERVED') THEN v.final_verified_transcript END,
			v.asr_status, v.quality_flags, v.rejection_reason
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

// Purge destroys a recording's ciphertext and wrapped keys and keeps the row without audio data.
// withdraw also takes the submission out of review and future datasets, and erases what was said.
func (s *Service) Purge(ctx context.Context, recordingID string, withdraw bool) error {
	return s.purge(ctx, recordingID, withdraw, "user", nil)
}

// purge is Purge on behalf of a named actor; a nil actor of kind "user" is the contributor.
func (s *Service) purge(ctx context.Context, recordingID string, withdraw bool, actorKind string, actorID *string) error {
	var storageKey, originalKey *string
	err := s.Store.Tx(ctx, func(tx pgx.Tx) error {
		if err := lockConsensus(ctx, tx); err != nil {
			return err
		}
		var userID *string
		var state, from string
		err := tx.QueryRow(ctx, `SELECT user_id, state, lifecycle_state, storage_key, original_storage_key
			FROM voice_recordings WHERE id = $1 FOR UPDATE`, recordingID).
			Scan(&userID, &state, &from, &storageKey, &originalKey)
		if err != nil {
			return err
		}
		if state == "purged" && (!withdraw || from == stateWithdrawn) {
			return nil
		}
		if _, err := tx.Exec(ctx, `UPDATE voice_recordings SET state = 'purged', storage_key = NULL, wrapped_key = NULL,
			original_storage_key = NULL, original_wrapped_key = NULL, original_sha256 = NULL, audio_fingerprint = NULL,
			pcm_sha256 = NULL, purged_at = COALESCE(purged_at, NOW()) WHERE id = $1`, recordingID); err != nil {
			return err
		}
		if !withdraw {
			return nil // rejected long ago: the decision stands, only the audio goes
		}
		if err := eraseWords(ctx, tx, recordingID); err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, `UPDATE voice_recordings SET lifecycle_state = 'WITHDRAWN', escalated_to_moderator = FALSE,
			verified_at = NULL, training_approved_at = NULL, training_approved_by = NULL WHERE id = $1`, recordingID); err != nil {
			return err
		}
		if actorKind == "user" && actorID == nil {
			actorID = userID
		}
		if err := lifecycleEvent(ctx, tx, recordingID, &from, stateWithdrawn, actorKind, actorID, "recording deleted", nil); err != nil {
			return err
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
		if err := lab.WithdrawByActor(ctx, tx, userID, submissionID, status, revision); err != nil {
			return err
		}
		// The withdrawal reversed every point this recording earned, the reviewers' included.
		return refreshParticipants(ctx, tx, recordingID, stateWithdrawn)
	})
	if err != nil {
		return err
	}
	// The keys are already destroyed, so a copy left behind by a failure here is unreadable; the
	// sweep job removes it.
	if storageKey != nil {
		if err := s.Storage.Delete(ctx, *storageKey); err != nil {
			return err
		}
	}
	if originalKey != nil && (storageKey == nil || *originalKey != *storageKey) {
		return s.Storage.Delete(ctx, *originalKey)
	}
	return nil
}

// eraseWords removes every copy of what a person said and told about themselves. The decisions
// and their history stay, without the text.
func eraseWords(ctx context.Context, tx pgx.Tx, recordingID string) error {
	for _, statement := range []string{
		// The only way past the append-only triggers, for these statements only.
		`SET LOCAL akshar.purge = 'on'`,
		`DELETE FROM voice_asr_results WHERE recording_id = $1`,
		`DELETE FROM voice_transcript_revisions WHERE recording_id = $1`,
		`UPDATE voice_verifications SET proposed_transcript = NULL, notes = NULL WHERE recording_id = $1`,
		`UPDATE voice_lifecycle_events SET detail = '{}' WHERE recording_id = $1 AND detail <> '{}'`,
		`UPDATE voice_dataset_export_items SET payload = jsonb_build_object('anonymousRecordingId', payload->'anonymousRecordingId')
			WHERE recording_id = $1`,
		`UPDATE voice_recordings SET contributor_transcript = NULL, final_verified_transcript = NULL,
			speaker_metadata = '{}', moderation_flags = '[]' WHERE id = $1`,
		`SET LOCAL akshar.purge = 'off'`,
	} {
		var args []any
		if strings.Contains(statement, "$1") {
			args = append(args, recordingID)
		}
		if _, err := tx.Exec(ctx, statement, args...); err != nil {
			return err
		}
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

// PurgeUser deletes every recording of a signed-in user, and what they told about their voice.
func (s *Service) PurgeUser(ctx context.Context, userID string) error {
	ids, err := s.ids(ctx, `SELECT id FROM voice_recordings WHERE user_id = $1 AND lifecycle_state <> 'WITHDRAWN'`, userID)
	if err != nil {
		return err
	}
	for _, id := range ids {
		if err := s.Purge(ctx, id, true); err != nil {
			return err
		}
	}
	_, err = s.Store.Exec(ctx, `DELETE FROM voice_speaker_profiles WHERE user_id = $1`, userID)
	return err
}

func (s *Service) purgeGuest(ctx context.Context, guestHash string) error {
	ids, err := s.ids(ctx, `SELECT id FROM voice_recordings WHERE contributor_hash = $1 AND lifecycle_state <> 'WITHDRAWN'`, guestHash)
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
	keys, err := s.ids(ctx, `SELECT storage_key FROM voice_recordings WHERE storage_key IS NOT NULL
		UNION SELECT original_storage_key FROM voice_recordings WHERE original_storage_key IS NOT NULL`)
	if err != nil {
		return err
	}
	referenced := make(map[string]bool, len(keys))
	for _, k := range keys {
		referenced[k] = true
	}
	return s.Storage.Sweep(ctx, referenced)
}

// Speaker profile: every answer is voluntary, and "prefer_not_to_say" is what no answer means.

const notSaid = "prefer_not_to_say"

var speakerFields = map[string][]string{
	"ageRange": {"18-24", "25-34", "35-44", "45-54", "55-64", "65+", notSaid},
	"gender":   {"female", "male", "non_binary", "other", notSaid},
	"province": {"koshi", "madhesh", "bagmati", "gandaki", "lumbini", "karnali", "sudurpashchim", "diaspora", notSaid},
	"nativeLanguage": {"nepali", "maithili", "bhojpuri", "tharu", "tamang", "nepal_bhasha", "magar", "gurung",
		"rai_kirat", "limbu", "doteli", "sherpa", "other", notSaid},
	"dialectAccent": {"khas_central", "eastern", "western", "far_western_doteli", "madhesh_terai", "himalayan",
		"kathmandu_valley", "diaspora", "other", notSaid},
	"recordingEnvironment": {"quiet_indoor", "normal_room", "outdoor", "public_noisy", notSaid},
}

type speakerProfile struct {
	AgeRange             string     `json:"ageRange"`
	Gender               string     `json:"gender"`
	Province             string     `json:"province"`
	NativeLanguage       string     `json:"nativeLanguage"`
	DialectAccent        string     `json:"dialectAccent"`
	RecordingEnvironment string     `json:"recordingEnvironment"`
	UpdatedAt            *time.Time `json:"updatedAt"`
}

// metadata is the profile as it is copied onto a recording: only what was actually answered.
func (p speakerProfile) metadata() map[string]string {
	out := map[string]string{}
	for key, value := range map[string]string{
		"ageRange": p.AgeRange, "gender": p.Gender, "province": p.Province, "nativeLanguage": p.NativeLanguage,
		"dialectAccent": p.DialectAccent, "recordingEnvironment": p.RecordingEnvironment,
	} {
		if value != "" && value != notSaid {
			out[key] = value
		}
	}
	return out
}

// speakerProfileInput holds the answers of one request; an absent one changes nothing.
type speakerProfileInput struct {
	AgeRange             *string `json:"ageRange"`
	Gender               *string `json:"gender"`
	Province             *string `json:"province"`
	NativeLanguage       *string `json:"nativeLanguage"`
	DialectAccent        *string `json:"dialectAccent"`
	RecordingEnvironment *string `json:"recordingEnvironment"`
	// Accepted so that a client may send back what it read; ignored.
	UpdatedAt *time.Time `json:"updatedAt"`
}

func (in speakerProfileInput) answers() map[string]*string {
	return map[string]*string{
		"ageRange": in.AgeRange, "gender": in.Gender, "province": in.Province, "nativeLanguage": in.NativeLanguage,
		"dialectAccent": in.DialectAccent, "recordingEnvironment": in.RecordingEnvironment,
	}
}

func (in speakerProfileInput) validate() error {
	for field, value := range in.answers() {
		if value != nil && *value != "" && !slices.Contains(speakerFields[field], *value) {
			return httpx.Invalid(field + " is not a known value.")
		}
	}
	return nil
}

// merge lets the answers given with one recording win over the profile.
func (in speakerProfileInput) merge(metadata map[string]string) {
	for field, value := range in.answers() {
		switch {
		case value == nil || *value == "":
		case *value == notSaid:
			delete(metadata, field)
		default:
			metadata[field] = *value
		}
	}
}

func loadSpeakerProfile(ctx context.Context, q store.Querier, userID string) (speakerProfile, error) {
	p := speakerProfile{notSaid, notSaid, notSaid, notSaid, notSaid, notSaid, nil}
	err := q.QueryRow(ctx, `SELECT age_range, gender, province, native_language, dialect_accent, recording_environment, updated_at
		FROM voice_speaker_profiles WHERE user_id = $1`, userID).
		Scan(&p.AgeRange, &p.Gender, &p.Province, &p.NativeLanguage, &p.DialectAccent, &p.RecordingEnvironment, &p.UpdatedAt)
	if errors.Is(err, pgx.ErrNoRows) {
		err = nil
	}
	return p, err
}

// GetSpeakerProfile answers GET /me/speaker-profile.
func (s *Service) GetSpeakerProfile(w http.ResponseWriter, r *http.Request) error {
	profile, err := loadSpeakerProfile(r.Context(), s.Store, auth.From(r).UserID)
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"profile": profile})
}

// UpdateSpeakerProfile answers PUT /me/speaker-profile. Recordings already made keep the answers
// they were made with.
func (s *Service) UpdateSpeakerProfile(w http.ResponseWriter, r *http.Request) error {
	var in speakerProfileInput
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	if err := in.validate(); err != nil {
		return err
	}
	ctx, userID := r.Context(), auth.From(r).UserID
	if _, err := s.Store.Exec(ctx, `INSERT INTO voice_speaker_profiles AS p
			(user_id, age_range, gender, province, native_language, dialect_accent, recording_environment)
		VALUES ($1, COALESCE(NULLIF($2::text, ''), 'prefer_not_to_say'), COALESCE(NULLIF($3::text, ''), 'prefer_not_to_say'),
			COALESCE(NULLIF($4::text, ''), 'prefer_not_to_say'), COALESCE(NULLIF($5::text, ''), 'prefer_not_to_say'),
			COALESCE(NULLIF($6::text, ''), 'prefer_not_to_say'), COALESCE(NULLIF($7::text, ''), 'prefer_not_to_say'))
		ON CONFLICT (user_id) DO UPDATE SET
			age_range = COALESCE(NULLIF($2::text, ''), p.age_range), gender = COALESCE(NULLIF($3::text, ''), p.gender),
			province = COALESCE(NULLIF($4::text, ''), p.province), native_language = COALESCE(NULLIF($5::text, ''), p.native_language),
			dialect_accent = COALESCE(NULLIF($6::text, ''), p.dialect_accent),
			recording_environment = COALESCE(NULLIF($7::text, ''), p.recording_environment), updated_at = NOW()`,
		userID, in.AgeRange, in.Gender, in.Province, in.NativeLanguage, in.DialectAccent, in.RecordingEnvironment); err != nil {
		return err
	}
	return s.GetSpeakerProfile(w, r)
}
