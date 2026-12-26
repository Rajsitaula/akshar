package voice

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/config"
	"github.com/Rajsitaula/akshar/website/api/internal/nepali"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
)

// ASRTranscript is what one model heard.
type ASRTranscript struct {
	ModelName    string `json:"model"`
	ModelVersion string `json:"modelVersion"`
	Transcript   string `json:"transcript"`
	LatencyMs    int    `json:"latencyMs"`
}

// ASRRunner turns a 16 kHz mono 16-bit WAV into text.
type ASRRunner interface {
	Available() bool
	Transcribe(ctx context.Context, wav16k []byte) (*ASRTranscript, error)
}

const (
	asrTimeout     = 2 * time.Minute
	asrMaxOutput   = 64 << 10
	asrMaxAttempts = 3
	// asrLease is how long a claimed recording belongs to one worker. It outlasts both models, so
	// only a recording whose worker died is claimed again.
	asrLease       = 10 * time.Minute
	asrFirstRetry  = time.Minute
	asrRetryFactor = 4
	asrModelFile   = "model.int8.onnx"
)

var errASRUnavailable = errors.New("speech recognition is not configured")

// parseASR reads a worker's JSON answer.
func parseASR(data []byte, started time.Time) (*ASRTranscript, error) {
	var out struct {
		ASRTranscript
		Transcript *string `json:"transcript"`
	}
	if err := json.Unmarshal(data, &out); err != nil {
		return nil, errors.New("the speech recognition worker did not answer with JSON")
	}
	if out.Transcript == nil {
		return nil, errors.New("the speech recognition worker answered without a transcript")
	}
	t := out.ASRTranscript
	// PostgreSQL text cannot hold a NUL.
	t.Transcript = nepali.Clean(strings.ReplaceAll(strings.ToValidUTF8(*out.Transcript, ""), "\x00", ""))
	if t.ModelName == "" {
		t.ModelName = "unknown"
	}
	if t.ModelVersion == "" {
		t.ModelVersion = "unknown"
	}
	if t.LatencyMs <= 0 {
		t.LatencyMs = int(time.Since(started).Milliseconds())
	}
	return &t, nil
}

type noASR struct{}

func (noASR) Available() bool { return false }
func (noASR) Transcribe(context.Context, []byte) (*ASRTranscript, error) {
	return nil, errASRUnavailable
}

// httpASR posts the recording to a self-hosted worker.
type httpASR struct {
	url    string
	client *http.Client
}

func newHTTPASR(url string) *httpASR {
	return &httpASR{url: url, client: &http.Client{
		Timeout: asrTimeout,
		// A redirect could send a recording to a host nobody configured.
		CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
	}}
}

func (r *httpASR) Available() bool { return true }

func (r *httpASR) Transcribe(ctx context.Context, wav16k []byte) (*ASRTranscript, error) {
	started := time.Now()
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, r.url, bytes.NewReader(wav16k))
	if err != nil {
		return nil, err
	}
	req.Header.Set("Content-Type", "audio/wav")
	req.Header.Set("Accept", "application/json")
	res, err := r.client.Do(req)
	if err != nil {
		return nil, err
	}
	defer res.Body.Close()
	if res.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("the speech recognition worker answered %d", res.StatusCode)
	}
	body, err := io.ReadAll(io.LimitReader(res.Body, asrMaxOutput))
	if err != nil {
		return nil, err
	}
	return parseASR(body, started)
}

// inference lets one model process run at a time in this service, whichever runner starts it: each
// loads its own copy of the model.
var inference sync.Mutex

// commandASR runs a program that reads the WAV on stdin and prints JSON.
type commandASR struct {
	args []string
	env  []string
}

func (r *commandASR) Available() bool { return true }

func (r *commandASR) Transcribe(ctx context.Context, wav16k []byte) (*ASRTranscript, error) {
	inference.Lock()
	defer inference.Unlock()
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	ctx, cancel := context.WithTimeout(ctx, asrTimeout)
	defer cancel()
	started := time.Now()
	cmd := exec.CommandContext(ctx, r.args[0], r.args[1:]...)
	cmd.Env = r.env
	cmd.Stdin = bytes.NewReader(wav16k)
	stdout, stderr := &cappedBuffer{limit: asrMaxOutput}, &cappedBuffer{limit: 512}
	cmd.Stdout, cmd.Stderr = stdout, stderr
	cmd.WaitDelay = 5 * time.Second
	if err := cmd.Run(); err != nil {
		if ctx.Err() != nil {
			return nil, ctx.Err()
		}
		return nil, fmt.Errorf("the speech recognition command failed: %w: %s", err, strings.TrimSpace(stderr.kept.String()))
	}
	return parseASR(stdout.kept.Bytes(), started)
}

// cappedBuffer keeps the first limit bytes and discards the rest. The buffer is not embedded:
// its ReadFrom would let io.Copy go round the limit.
type cappedBuffer struct {
	kept  bytes.Buffer
	limit int
}

func (b *cappedBuffer) Write(p []byte) (int, error) {
	if room := b.limit - b.kept.Len(); room > 0 {
		b.kept.Write(p[:min(room, len(p))])
	}
	return len(p), nil
}

// newCommandASR prepares a command. The line is split on spaces and never passes through a shell.
func newCommandASR(line, modelDir string) ASRRunner {
	args := strings.Fields(line)
	if len(args) == 0 {
		return noASR{}
	}
	if _, err := exec.LookPath(args[0]); err != nil {
		return noASR{}
	}
	// The child gets what it needs to start, and none of this service's secrets.
	var env []string
	for _, name := range []string{"PATH", "HOME", "TMPDIR", "LANG", "LD_LIBRARY_PATH", "NODE_PATH", "AKSHAR_SHROTA_THREADS"} {
		if value, ok := os.LookupEnv(name); ok {
			env = append(env, name+"="+value)
		}
	}
	if modelDir != "" {
		env = append(env, "AKSHAR_SHROTA_MODEL_DIR="+modelDir)
	}
	return &commandASR{args: args, env: env}
}

// shrotaScripts are where the bundled worker lives: in the image, and in a checkout seen from
// website/ and from website/api/.
var shrotaScripts = []string{"/app/scripts/shrota-asr.mjs", "scripts/shrota-asr.mjs", "../scripts/shrota-asr.mjs"}

func isFile(path string) bool {
	info, err := os.Stat(path)
	return err == nil && info.Mode().IsRegular()
}

// NewShrotaRunner picks the Shrota worker: an HTTP endpoint, a command, or the bundled script when
// the model directory is complete. Without any of them the runner reports itself unavailable.
func NewShrotaRunner(cfg *config.Config) ASRRunner {
	switch {
	case cfg.ShrotaURL != "":
		return newHTTPASR(cfg.ShrotaURL)
	case cfg.ShrotaCmd != "":
		return newCommandASR(cfg.ShrotaCmd, cfg.ShrotaModelDir)
	case cfg.ShrotaModelDir == "":
		return noASR{}
	}
	for _, name := range []string{asrModelFile, "cmvn.json", "tokenizer.json"} {
		if !isFile(filepath.Join(cfg.ShrotaModelDir, name)) {
			return noASR{}
		}
	}
	if i := slices.IndexFunc(shrotaScripts, isFile); i >= 0 {
		return newCommandASR("node "+shrotaScripts[i], cfg.ShrotaModelDir)
	}
	return noASR{}
}

// NewSecondaryASRRunner is the optional cross-check, off unless it is configured.
func NewSecondaryASRRunner(cfg *config.Config) ASRRunner {
	if cfg.SecondaryASRURL != "" {
		return newHTTPASR(cfg.SecondaryASRURL)
	}
	return newCommandASR(cfg.SecondaryASRCmd, "")
}

// ASRProcessor transcribes stored recordings, scores and moderates them, and moves them to human
// review. It never rejects a recording.
type ASRProcessor struct {
	Store     *store.Store
	Storage   *Storage
	Primary   ASRRunner
	Secondary ASRRunner
}

func available(r ASRRunner) bool { return r != nil && r.Available() }

// ProcessPending works through the recordings that are due, oldest first. A failure of one does
// not hold up the others.
func (p *ASRProcessor) ProcessPending(ctx context.Context, limit int) error {
	rows, err := p.Store.Query(ctx, `SELECT id::text FROM voice_recordings
		WHERE state = 'stored' AND asr_status IN ('pending', 'failed', 'running')
		  AND (asr_next_attempt_at IS NULL OR asr_next_attempt_at <= NOW())
		ORDER BY created_at LIMIT $1`, limit)
	if err != nil {
		return err
	}
	ids, err := pgx.CollectRows(rows, pgx.RowTo[string])
	if err != nil {
		return err
	}
	var failures []error
	for _, id := range ids {
		if ctx.Err() != nil {
			break
		}
		if err := p.ProcessOne(ctx, id); err != nil {
			failures = append(failures, fmt.Errorf("recording %s: %w", id, err))
		}
	}
	return errors.Join(failures...)
}

// ProcessOne handles one recording. It does nothing when the recording is not waiting for speech
// recognition or another worker has it. A failed transcription is recorded and retried later, and
// is not an error here.
func (p *ASRProcessor) ProcessOne(ctx context.Context, recordingID string) error {
	claim, err := p.claim(ctx, recordingID)
	if err != nil || claim == nil {
		return err
	}
	outcome, err := p.recognize(ctx, claim)
	if err == nil {
		err = p.finish(ctx, recordingID, outcome)
	}
	if err == nil {
		return nil
	}

	// A shutdown cancels ctx, but the recording still has to be given back.
	after, cancel := context.WithTimeout(context.WithoutCancel(ctx), 10*time.Second)
	defer cancel()
	if ctx.Err() != nil {
		_, releaseErr := p.Store.Exec(after, `UPDATE voice_recordings SET asr_status = 'pending', asr_next_attempt_at = NULL
			WHERE id = $1 AND asr_status = 'running'`, recordingID)
		return errors.Join(ctx.Err(), releaseErr)
	}
	attempts := claim.attempts + 1
	slog.Warn("voice transcription failed", "recording", recordingID, "attempt", attempts, "error", err)
	if attempts < asrMaxAttempts {
		wait := asrFirstRetry
		for i := 1; i < attempts; i++ {
			wait *= asrRetryFactor
		}
		_, err := p.Store.Exec(after, `UPDATE voice_recordings SET asr_status = 'failed', asr_attempts = $2,
			asr_next_attempt_at = NOW() + $3 * INTERVAL '1 second'
			WHERE id = $1 AND asr_status = 'running'`, recordingID, attempts, wait.Seconds())
		return err
	}
	return p.finish(after, recordingID, &recognition{attempts: attempts, failed: true})
}

type claimed struct {
	storageKey string
	wrapped    []byte
	attempts   int
}

// claim marks a waiting recording as running and returns nil when there is nothing to do. A
// recording still running after its lease was abandoned, for example by a process killed for
// memory; taking it over counts as a failed attempt so it cannot loop for ever.
func (p *ASRProcessor) claim(ctx context.Context, id string) (*claimed, error) {
	var c claimed
	err := p.Store.Tx(ctx, func(tx pgx.Tx) error {
		var from string
		err := tx.QueryRow(ctx, `UPDATE voice_recordings v SET asr_status = 'running',
				asr_next_attempt_at = NOW() + $2 * INTERVAL '1 second',
				asr_attempts = v.asr_attempts + CASE WHEN old.asr_status = 'running' THEN 1 ELSE 0 END,
				lifecycle_state = CASE WHEN old.lifecycle_state = 'RAW' THEN 'PROCESSING' ELSE old.lifecycle_state END
			FROM (SELECT id, asr_status, lifecycle_state FROM voice_recordings
				WHERE id = $1 AND state = 'stored' AND (asr_status IN ('pending', 'failed') OR
					(asr_status = 'running' AND (asr_next_attempt_at IS NULL OR asr_next_attempt_at <= NOW())))
				FOR UPDATE) old
			WHERE v.id = old.id
			RETURNING old.lifecycle_state, v.storage_key, v.wrapped_key, v.asr_attempts`, id, asrLease.Seconds()).
			Scan(&from, &c.storageKey, &c.wrapped, &c.attempts)
		if err != nil {
			return err
		}
		if from != "RAW" {
			return nil
		}
		return logTransition(ctx, tx, id, "system", from, "PROCESSING", "speech recognition started", nil)
	})
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	return &c, nil
}

// recognition is the outcome of the models for one recording.
type recognition struct {
	primary, secondary *ASRTranscript
	attempts           int
	failed             bool
}

// recognize runs the configured models. Only the primary model decides whether to try again; the
// secondary one is a cross-check and its failure is logged.
func (p *ASRProcessor) recognize(ctx context.Context, c *claimed) (*recognition, error) {
	out := &recognition{attempts: c.attempts}
	if c.attempts >= asrMaxAttempts {
		out.failed = true
		return out, nil
	}
	if !available(p.Primary) && !available(p.Secondary) {
		return out, nil
	}
	stored, err := p.Storage.Load(ctx, c.storageKey, c.wrapped)
	if err != nil {
		return nil, err
	}
	// Recordings from before the standard format may be stored at 48 kHz.
	rate, samples, err := pcm(stored)
	if err != nil {
		return nil, err
	}
	wav := Canonical(standardRate, standardize(rate, samples))
	if available(p.Primary) {
		if out.primary, err = p.Primary.Transcribe(ctx, wav); err != nil {
			return nil, err
		}
	}
	if available(p.Secondary) {
		if out.secondary, err = p.Secondary.Transcribe(ctx, wav); err != nil {
			if out.primary == nil || ctx.Err() != nil {
				return nil, err
			}
			slog.Warn("secondary voice transcription failed", "error", err)
			out.secondary = nil
		}
	}
	return out, nil
}

// subject is the part of a recording that the assessment depends on.
type subject struct {
	mode                         string
	lifecycle                    string
	expected, contributor, final string
	moderationCleared            bool
}

// reference is the best known transcript. The prompt of natural speech is a topic, not something
// the person said, so it never counts.
func (s subject) reference() string {
	candidates := []string{s.final, s.contributor}
	if s.mode != "natural_speech" {
		candidates = append(candidates, s.expected)
	}
	for _, text := range candidates {
		if strings.TrimSpace(text) != "" {
			return text
		}
	}
	return ""
}

type pipelineSettings struct {
	thresholds                Thresholds
	usualReviews, hardReviews int
}

// assessment is what follows from the transcripts of one recording.
type assessment struct {
	status             string
	tier               *string
	reviews            int
	primary, secondary *TranscriptMetrics
	moderation         ModerationResult
	lifecycle          string
}

// assess decides the review tier and the next state. No outcome of speech recognition, however
// bad, leads to a rejection: a person decides that.
func assess(s subject, r *recognition, cfg pipelineSettings, terms []ModerationTerm) assessment {
	out := assessment{status: "completed", reviews: cfg.usualReviews, lifecycle: s.lifecycle}
	reference := s.reference()
	sources := map[string]string{"expected": s.expected, "contributor": s.contributor}
	score := func(t *ASRTranscript) *TranscriptMetrics {
		if t == nil || reference == "" {
			return nil
		}
		m := CompareTranscripts(reference, t.Transcript, cfg.thresholds)
		return &m
	}
	if r.primary != nil {
		sources["asr_shrota"] = r.primary.Transcript
	}
	if r.secondary != nil {
		sources["asr_secondary"] = r.secondary.Transcript
	}
	out.primary, out.secondary = score(r.primary), score(r.secondary)

	tier := TierUnavailable
	switch {
	case r.primary == nil && r.secondary == nil:
		out.status = "unavailable"
		out.tier = &tier
	case out.primary != nil:
		out.tier = &out.primary.ConfidenceTier
	case out.secondary != nil:
		out.tier = &out.secondary.ConfidenceTier
	}
	if out.tier != nil && (*out.tier == TierPriority || *out.tier == TierSuspicious) {
		out.reviews = max(cfg.usualReviews, cfg.hardReviews)
	}

	out.moderation = ModerateTranscripts(terms, sources)
	switch s.lifecycle {
	case "RAW", "PROCESSING", "PENDING_VERIFICATION":
	default:
		return out // a person has already moved it on
	}
	switch {
	case out.moderation.Quarantine && !s.moderationCleared:
		out.lifecycle = "QUARANTINED"
	case s.mode == "natural_speech" && reference == "":
		out.lifecycle = "TRANSCRIPT_CORRECTION_REQUIRED"
	default:
		out.lifecycle = "PENDING_VERIFICATION"
	}
	return out
}

// finish stores the outcome in one transaction. The transcripts are read again under the lock,
// since the contributor may have edited theirs while the model was running.
func (p *ASRProcessor) finish(ctx context.Context, id string, r *recognition) error {
	return p.Store.Tx(ctx, func(tx pgx.Tx) error {
		var s subject
		var state, status string
		err := tx.QueryRow(ctx, `SELECT state, asr_status, recording_mode, lifecycle_state, COALESCE(expected_transcript, ''),
				COALESCE(contributor_transcript, ''), COALESCE(final_verified_transcript, ''), moderation_cleared_at IS NOT NULL
			FROM voice_recordings WHERE id = $1 FOR UPDATE`, id).
			Scan(&state, &status, &s.mode, &s.lifecycle, &s.expected, &s.contributor, &s.final, &s.moderationCleared)
		if err != nil {
			return err
		}
		if state != "stored" || status != "running" {
			return nil // withdrawn, or finished by another worker
		}
		cfg, err := loadPipelineSettings(ctx, tx)
		if err != nil {
			return err
		}
		terms, err := LoadModerationTerms(ctx, tx)
		if err != nil {
			return err
		}
		a := assess(s, r, cfg, terms)

		if r.primary != nil {
			if err := saveTranscript(ctx, tx, id, "asr_shrota", r.primary, a.primary); err != nil {
				return err
			}
		}
		if r.secondary != nil {
			if err := saveTranscript(ctx, tx, id, "asr_secondary", r.secondary, a.secondary); err != nil {
				return err
			}
		}
		// Findings from the upload stay, and a moderator's clearance is not undone.
		if _, err := tx.Exec(ctx, `UPDATE voice_recordings SET asr_status = $2, asr_attempts = $3, asr_next_attempt_at = NULL,
				confidence_tier = $4, required_positive_reviews = GREATEST(required_positive_reviews, $5), lifecycle_state = $6,
				moderation_flagged = moderation_flagged OR ($7 AND moderation_cleared_at IS NULL),
				moderation_flags = CASE WHEN $7 AND moderation_cleared_at IS NULL THEN $8::jsonb ELSE moderation_flags END
			WHERE id = $1`, id, a.status, r.attempts, a.tier, a.reviews, a.lifecycle,
			a.moderation.Flagged, a.moderation.Matches); err != nil {
			return err
		}
		if a.lifecycle == s.lifecycle {
			return nil
		}
		actor, reason := "asr", "speech recognition completed"
		switch {
		case a.lifecycle == "QUARANTINED":
			actor, reason = "moderation", "a transcript needs a moderator"
		case r.failed:
			reason = "speech recognition failed; people review the recording without it"
		case a.status == "unavailable":
			reason = "speech recognition is not configured"
		}
		return logTransition(ctx, tx, id, actor, s.lifecycle, a.lifecycle, reason, a.detail(r))
	})
}

// detail describes an assessment for the append-only history, so it must not quote a transcript.
func (a assessment) detail(r *recognition) map[string]any {
	detail := map[string]any{"asrStatus": a.status, "attempts": r.attempts}
	if a.tier != nil {
		detail["confidenceTier"] = *a.tier
	}
	if a.primary != nil {
		detail["wer"], detail["cer"] = a.primary.WER, a.primary.CER
	}
	var categories []string
	for _, m := range a.moderation.Matches {
		if !slices.Contains(categories, m.Category) {
			categories = append(categories, m.Category)
		}
	}
	if len(categories) > 0 {
		detail["moderationCategories"] = categories
	}
	return detail
}

func loadPipelineSettings(ctx context.Context, q store.Querier) (pipelineSettings, error) {
	cfg := pipelineSettings{thresholds: DefaultThresholds(), usualReviews: 2, hardReviews: 3}
	err := q.QueryRow(ctx, `SELECT wer_high_max, wer_normal_max, wer_priority_max, min_positive_reviews, difficult_positive_reviews
		FROM voice_pipeline_config WHERE id = 1`).Scan(&cfg.thresholds.WERHighMax, &cfg.thresholds.WERNormalMax,
		&cfg.thresholds.WERPriorityMax, &cfg.usualReviews, &cfg.hardReviews)
	if errors.Is(err, pgx.ErrNoRows) {
		err = nil
	}
	return cfg, err
}

// saveTranscript appends a model's output to the results and to the transcript history. The
// revision number stays above the active one, which reviewers vote on.
func saveTranscript(ctx context.Context, tx pgx.Tx, id, source string, t *ASRTranscript, m *TranscriptMetrics) error {
	var ref, hyp, tier *string
	var wer, cer, completeness *float64
	var counts TranscriptMetrics
	if m != nil {
		counts = *m
		ref, hyp, tier = &m.NormalizedRef, &m.NormalizedHyp, &m.ConfidenceTier
		wer, cer, completeness = &m.WER, &m.CER, &m.Completeness
	}
	if _, err := tx.Exec(ctx, `INSERT INTO voice_asr_results (recording_id, model_name, model_version, is_primary, transcript,
			normalized_ref, normalized_hyp, wer, cer, substitutions, deletions, insertions, completeness, confidence_tier, latency_ms)
		VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15)`,
		id, t.ModelName, t.ModelVersion, source == "asr_shrota", t.Transcript, ref, hyp, wer, cer,
		counts.Substitutions, counts.Deletions, counts.Insertions, completeness, tier, t.LatencyMs); err != nil {
		return err
	}
	text := []rune(t.Transcript)
	if len(text) == 0 {
		return nil // hearing nothing is a result, not a transcript
	}
	_, err := tx.Exec(ctx, `INSERT INTO voice_transcript_revisions (recording_id, revision_no, source, transcript)
		SELECT v.id, GREATEST(v.active_transcript_revision,
			(SELECT COALESCE(MAX(revision_no), 0) FROM voice_transcript_revisions WHERE recording_id = v.id)) + 1, $2, $3
		FROM voice_recordings v WHERE v.id = $1`, id, source, string(text[:min(len(text), 1000)]))
	return err
}

func logTransition(ctx context.Context, q store.Querier, id, actor, from, to, reason string, detail map[string]any) error {
	if detail == nil {
		detail = map[string]any{}
	}
	_, err := q.Exec(ctx, `INSERT INTO voice_lifecycle_events (recording_id, actor_kind, from_state, to_state, reason, detail)
		VALUES ($1, $2, $3, $4, $5, $6)`, id, actor, from, to, reason, detail)
	return err
}
