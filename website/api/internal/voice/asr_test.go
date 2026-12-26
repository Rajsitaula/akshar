package voice

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/config"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
)

// fakeASR answers with a fixed transcript or error.
type fakeASR struct {
	text  string
	err   error
	calls int
	wav   []byte
	hook  func()
}

func (f *fakeASR) Available() bool { return true }
func (f *fakeASR) Transcribe(_ context.Context, wav []byte) (*ASRTranscript, error) {
	f.calls++
	f.wav = wav
	if f.hook != nil {
		f.hook()
	}
	if f.err != nil {
		return nil, f.err
	}
	return &ASRTranscript{ModelName: "fake", ModelVersion: "1", Transcript: f.text, LatencyMs: 5}, nil
}

const tenWords = "एक दुई तीन चार पाँच छ सात आठ नौ दश"

// heard is tenWords with the first n words misheard.
func heard(n int) string {
	words := strings.Fields(tenWords)
	for i := 0; i < n; i++ {
		words[i] = "अर्कै"
	}
	return strings.Join(words, " ")
}

var testSettings = pipelineSettings{thresholds: DefaultThresholds(), usualReviews: 2, hardReviews: 3}

var tierCases = []struct {
	wrong   int
	tier    string
	reviews int
}{
	{0, TierHigh, 2}, {1, TierHigh, 2}, {2, TierNormal, 2}, {3, TierNormal, 2},
	{4, TierPriority, 3}, {5, TierPriority, 3}, {6, TierSuspicious, 3}, {10, TierSuspicious, 3},
}

func TestTiersNeverReject(t *testing.T) {
	s := subject{mode: "read_aloud", lifecycle: "PROCESSING", expected: tenWords}
	for _, tc := range tierCases {
		a := assess(s, &recognition{primary: &ASRTranscript{Transcript: heard(tc.wrong)}}, testSettings, nil)
		if a.tier == nil || *a.tier != tc.tier || a.reviews != tc.reviews || a.lifecycle != "PENDING_VERIFICATION" || a.status != "completed" {
			t.Errorf("%d wrong: %+v", tc.wrong, a)
		}
	}
	for name, r := range map[string]*recognition{
		"unavailable": {}, "failed": {failed: true}, "nothing heard": {primary: &ASRTranscript{}},
	} {
		if a := assess(s, r, testSettings, nil); a.lifecycle != "PENDING_VERIFICATION" {
			t.Errorf("%s: %s", name, a.lifecycle)
		}
	}
	if a := assess(s, &recognition{}, testSettings, nil); *a.tier != TierUnavailable || a.status != "unavailable" || a.reviews != 2 {
		t.Errorf("unavailable: %+v", a)
	}
	// Whatever is heard, a state that a person set stays.
	for _, state := range []string{"NEEDS_ADDITIONAL_REVIEW", "TRANSCRIPT_CORRECTION_REQUIRED", "QUARANTINED", "HUMAN_VERIFIED",
		"REJECTED", "TRAINING_APPROVED", "EVALUATION_RESERVED"} {
		s := s
		s.lifecycle = state
		if a := assess(s, &recognition{primary: &ASRTranscript{Transcript: "m.u.j.i"}}, testSettings, seededTerms(t)); a.lifecycle != state {
			t.Errorf("%s became %s", state, a.lifecycle)
		}
	}
}

func TestAssessRouting(t *testing.T) {
	terms := seededTerms(t)
	hear := func(text string) *recognition { return &recognition{primary: &ASRTranscript{Transcript: text}} }
	natural := subject{mode: "natural_speech", lifecycle: "PROCESSING", expected: "तपाईंको दिन कस्तो बित्यो?"}

	a := assess(natural, hear("राम्रो बित्यो"), testSettings, terms)
	if a.lifecycle != "TRANSCRIPT_CORRECTION_REQUIRED" || a.tier != nil || a.primary != nil {
		t.Errorf("natural speech was scored against its topic: %+v", a)
	}
	natural.contributor = "राम्रो बित्यो"
	if a = assess(natural, hear("राम्रो बित्यो"), testSettings, terms); a.lifecycle != "PENDING_VERIFICATION" || *a.tier != TierHigh {
		t.Errorf("transcribed natural speech: %+v", a)
	}
	if a = assess(natural, hear("मुजी"), testSettings, terms); a.lifecycle != "QUARANTINED" || !a.moderation.Quarantine {
		t.Errorf("profanity heard: %+v", a)
	}
	natural.moderationCleared = true
	if a = assess(natural, hear("मुजी"), testSettings, terms); a.lifecycle != "PENDING_VERIFICATION" {
		t.Errorf("a moderator's clearance was undone: %s", a.lifecycle)
	}
	flagged := subject{mode: "read_aloud", lifecycle: "RAW", expected: "खाते", contributor: "खाते"}
	if a = assess(flagged, hear("खाते"), testSettings, terms); a.lifecycle != "PENDING_VERIFICATION" || !a.moderation.Flagged {
		t.Errorf("flag severity: %+v", a)
	}
	// The best transcript is the reference.
	s := subject{mode: "read_aloud", lifecycle: "RAW", expected: "क", contributor: "ख", final: "ग"}
	if s.reference() != "ग" {
		t.Error("the verified transcript is not the reference")
	}
	if s.final = " "; s.reference() != "ख" {
		t.Error("the contributor's transcript is not next")
	}
	// The secondary model stands in only when the primary one gave nothing.
	r := &recognition{secondary: &ASRTranscript{Transcript: tenWords}}
	s = subject{mode: "read_aloud", lifecycle: "RAW", expected: tenWords}
	if a = assess(s, r, testSettings, nil); *a.tier != TierHigh || a.status != "completed" {
		t.Errorf("secondary alone: %+v", a)
	}
	r.primary = &ASRTranscript{Transcript: heard(8)}
	if a = assess(s, r, testSettings, nil); *a.tier != TierSuspicious || a.secondary.WER != 0 {
		t.Errorf("primary does not decide: %+v", a)
	}
}

func TestDetailQuotesNoTranscript(t *testing.T) {
	r := &recognition{primary: &ASRTranscript{Transcript: "मुजी 9841234567"}}
	a := assess(subject{mode: "read_aloud", lifecycle: "RAW", expected: "नमस्ते"}, r, testSettings, seededTerms(t))
	raw, _ := json.Marshal(a.detail(r))
	if strings.Contains(string(raw), "मुजी") || strings.Contains(string(raw), "9841234567") || !strings.Contains(string(raw), "pii") {
		t.Errorf("%s", raw)
	}
}

func TestRunnersAreOffUnlessConfigured(t *testing.T) {
	empty := t.TempDir()
	for name, r := range map[string]ASRRunner{
		"shrota":            NewShrotaRunner(&config.Config{}),
		"empty model dir":   NewShrotaRunner(&config.Config{ShrotaModelDir: empty}),
		"missing command":   NewShrotaRunner(&config.Config{ShrotaCmd: "no-such-program-here --x"}),
		"secondary":         NewSecondaryASRRunner(&config.Config{ShrotaURL: "http://127.0.0.1:1"}),
		"secondary command": NewSecondaryASRRunner(&config.Config{SecondaryASRCmd: "no-such-program-here"}),
	} {
		if r.Available() {
			t.Errorf("%s is available", name)
		}
		if _, err := r.Transcribe(context.Background(), nil); err == nil {
			t.Errorf("%s transcribed", name)
		}
	}
}

func TestHTTPRunner(t *testing.T) {
	recording := wav(16000, tone(16000, 0.5, 0.3))
	var leaked atomic.Bool
	mux := http.NewServeMux()
	mux.HandleFunc("/ok", func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		if r.Method != http.MethodPost || r.Header.Get("Content-Type") != "audio/wav" || !bytes.Equal(body, recording) {
			t.Errorf("%s %s, %d bytes", r.Method, r.Header.Get("Content-Type"), len(body))
		}
		fmt.Fprint(w, `{"transcript":" नमस्ते\u0000  संसार ","model":"shrota-tiny-v9","modelVersion":"v9-int8","latencyMs":42}`)
	})
	mux.HandleFunc("/down", func(w http.ResponseWriter, _ *http.Request) { w.WriteHeader(http.StatusServiceUnavailable) })
	mux.HandleFunc("/html", func(w http.ResponseWriter, _ *http.Request) { fmt.Fprint(w, "<html>") })
	mux.HandleFunc("/empty", func(w http.ResponseWriter, _ *http.Request) { fmt.Fprint(w, "{}") })
	mux.HandleFunc("/redirect", func(w http.ResponseWriter, r *http.Request) {
		http.Redirect(w, r, "/elsewhere", http.StatusTemporaryRedirect)
	})
	mux.HandleFunc("/elsewhere", func(http.ResponseWriter, *http.Request) { leaked.Store(true) })
	srv := httptest.NewServer(mux)
	defer srv.Close()

	r := NewShrotaRunner(&config.Config{ShrotaURL: srv.URL + "/ok", ShrotaCmd: "false"})
	got, err := r.Transcribe(context.Background(), recording)
	if err != nil || !r.Available() || *got != (ASRTranscript{"shrota-tiny-v9", "v9-int8", "नमस्ते संसार", 42}) {
		t.Fatalf("%+v %v", got, err)
	}
	for _, path := range []string{"/down", "/html", "/empty", "/redirect"} {
		if _, err := NewSecondaryASRRunner(&config.Config{SecondaryASRURL: srv.URL + path}).Transcribe(context.Background(), recording); err == nil {
			t.Errorf("%s succeeded", path)
		}
	}
	if leaked.Load() {
		t.Error("the recording followed a redirect")
	}
}

func script(t *testing.T, body string) string {
	t.Helper()
	path := filepath.Join(t.TempDir(), "worker.sh")
	if err := os.WriteFile(path, []byte("#!/bin/sh\n"+body), 0o700); err != nil {
		t.Fatal(err)
	}
	return "sh " + path
}

func TestCommandRunner(t *testing.T) {
	t.Setenv("AKSHAR_AUTH_SECRET", "do-not-pass-on")
	recording := wav(16000, tone(16000, 0.5, 0.3))
	ok := script(t, `bytes=$(wc -c | tr -d ' ')
[ -z "$AKSHAR_AUTH_SECRET" ] || exit 9
printf '{"transcript":"%s %s","model":"m"}' "$bytes" "$AKSHAR_SHROTA_MODEL_DIR"`)
	r := NewShrotaRunner(&config.Config{ShrotaCmd: ok, ShrotaModelDir: "/models"})
	got, err := r.Transcribe(context.Background(), recording)
	if err != nil || got.Transcript != strconv.Itoa(len(recording))+" /models" || got.ModelVersion != "unknown" {
		t.Fatalf("%+v %v", got, err)
	}
	failing := NewShrotaRunner(&config.Config{ShrotaCmd: script(t, "echo no model >&2; exit 3")})
	if _, err := failing.Transcribe(context.Background(), recording); err == nil || !strings.Contains(err.Error(), "no model") {
		t.Errorf("failure: %v", err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 100*time.Millisecond)
	defer cancel()
	if _, err := NewShrotaRunner(&config.Config{ShrotaCmd: script(t, "exec sleep 20")}).Transcribe(ctx, recording); !errors.Is(err, context.DeadlineExceeded) {
		t.Errorf("timeout: %v", err)
	}
	capped := &cappedBuffer{limit: 10}
	if n, err := io.Copy(capped, strings.NewReader(strings.Repeat("x", 100))); n != 100 || err != nil || capped.kept.Len() != 10 {
		t.Errorf("copied %d, kept %d, %v", n, capped.kept.Len(), err)
	}
}

func TestOnlyOneInferenceRuns(t *testing.T) {
	dir := t.TempDir()
	// mkdir fails while another worker holds the directory.
	line := script(t, `mkdir "`+dir+`/busy" || exit 1
sleep 0.05
rmdir "`+dir+`/busy"
echo '{"transcript":"x"}'`)
	runners := []ASRRunner{NewShrotaRunner(&config.Config{ShrotaCmd: line}), NewSecondaryASRRunner(&config.Config{SecondaryASRCmd: line})}
	errs := make(chan error)
	for i := 0; i < 6; i++ {
		go func() {
			_, err := runners[i%2].Transcribe(context.Background(), nil)
			errs <- err
		}()
	}
	for i := 0; i < 6; i++ {
		if err := <-errs; err != nil {
			t.Error("two models ran at once:", err)
		}
	}
}

func TestBundledScript(t *testing.T) {
	node, err := exec.LookPath("node")
	if err != nil {
		t.Skip("node is not installed")
	}
	const path = "../../../scripts/shrota-asr.mjs"
	recording := wav(16000, tone(16000, 0.5, 0.3))
	for name, tc := range map[string]struct {
		dir   string
		input []byte
		want  string
	}{
		"no model dir": {"", recording, "AKSHAR_SHROTA_MODEL_DIR"},
		"no model":     {t.TempDir(), recording, "cannot read"},
		"not a wav":    {t.TempDir(), []byte("hello"), "RIFF"},
		"48 kHz":       {t.TempDir(), wav(48000, tone(48000, 0.5, 0.3)), "16 kHz"},
	} {
		cmd := exec.Command(node, path)
		cmd.Env = []string{"PATH=" + os.Getenv("PATH"), "AKSHAR_SHROTA_MODEL_DIR=" + tc.dir}
		cmd.Stdin = bytes.NewReader(tc.input)
		var stdout, stderr bytes.Buffer
		cmd.Stdout, cmd.Stderr = &stdout, &stderr
		if err := cmd.Run(); err == nil || stdout.Len() != 0 || !strings.Contains(stderr.String(), tc.want) {
			t.Errorf("%s: %v, stdout %q, stderr %q", name, err, stdout.String(), stderr.String())
		}
	}
}

// The tests below need PostgreSQL: AKSHAR_TEST_DATABASE_URL is a superuser connection, and each
// test uses its own throwaway database.

var databaseSeq atomic.Int32

type bench struct {
	t         *testing.T
	db        *store.Store
	storage   *Storage
	processor *ASRProcessor
	seq       int
}

func newBench(t *testing.T) *bench {
	t.Helper()
	adminURL := os.Getenv("AKSHAR_TEST_DATABASE_URL")
	if adminURL == "" {
		t.Skip("AKSHAR_TEST_DATABASE_URL is not set")
	}
	ctx := context.Background()
	admin, err := pgx.Connect(ctx, adminURL)
	if err != nil {
		t.Fatal(err)
	}
	name := "akshar_asr_test_" + strconv.Itoa(os.Getpid()) + "_" + strconv.Itoa(int(databaseSeq.Add(1)))
	if _, err := admin.Exec(ctx, "CREATE DATABASE "+name); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() {
		_, _ = admin.Exec(ctx, "DROP DATABASE "+name+" WITH (FORCE)")
		_ = admin.Close(ctx)
	})
	u, err := url.Parse(adminURL)
	if err != nil {
		t.Fatal(err)
	}
	u.Path = "/" + name
	db, err := store.Open(ctx, u.String())
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(db.Close)
	files, _ := filepath.Glob(filepath.Join(migrationsDir, "*.sql"))
	slices.Sort(files)
	conn, err := pgx.Connect(ctx, u.String())
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close(ctx)
	for _, file := range files {
		if _, err := conn.Exec(ctx, "BEGIN;\n"+migration(t, filepath.Base(file))+"\nCOMMIT;"); err != nil {
			t.Fatalf("%s: %v", filepath.Base(file), err)
		}
	}
	storage := &Storage{Dir: t.TempDir(), Master: bytes.Repeat([]byte{5}, 32), DB: db}
	return &bench{t: t, db: db, storage: storage,
		processor: &ASRProcessor{Store: db, Storage: storage, Primary: noASR{}, Secondary: noASR{}}}
}

// add stores a recording as an upload does.
func (b *bench) add(mode, expected, contributor string) string {
	b.t.Helper()
	ctx := context.Background()
	b.seq++
	plain := wav(16000, tone(16000, 0.5+float64(b.seq)/100, 0.3))
	key, wrapped, err := b.storage.Save(ctx, plain)
	if err != nil {
		b.t.Fatal(err)
	}
	var id string
	err = b.db.QueryRow(ctx, `WITH consent AS (
			INSERT INTO voice_consents (contributor_hash, version_id, locale, allow_store, allow_training_eval, adult_confirmed)
			VALUES ('guest', 'voice-v2', 'en', TRUE, TRUE, TRUE) RETURNING id)
		INSERT INTO voice_recordings (contributor_hash, consent_id, task_id, state, storage_key, wrapped_key, bytes, sample_rate,
			duration_ms, pcm_sha256, recording_mode, expected_transcript, contributor_transcript)
		SELECT 'guest', consent.id, (SELECT id FROM lab_tasks WHERE mode = 'voice_prompt' LIMIT 1), 'stored', $1, $2, $3, 16000, 1000,
			$4, $5, NULLIF($6, ''), NULLIF($7, '') FROM consent RETURNING id::text`,
		key, wrapped, len(plain), key, mode, expected, contributor).Scan(&id)
	if err != nil {
		b.t.Fatal(err)
	}
	return id
}

type row struct {
	Status, Lifecycle, Tier string
	Attempts, Reviews       int
	Flagged                 bool
	Waiting                 bool
}

func (b *bench) row(id string) row {
	b.t.Helper()
	var r row
	if err := b.db.QueryRow(context.Background(), `SELECT asr_status, lifecycle_state, COALESCE(confidence_tier, ''), asr_attempts,
		required_positive_reviews, moderation_flagged, COALESCE(asr_next_attempt_at > NOW(), FALSE) FROM voice_recordings WHERE id = $1`, id).
		Scan(&r.Status, &r.Lifecycle, &r.Tier, &r.Attempts, &r.Reviews, &r.Flagged, &r.Waiting); err != nil {
		b.t.Fatal(err)
	}
	return r
}

func (b *bench) text(query string, args ...any) string {
	b.t.Helper()
	var s string
	if err := b.db.QueryRow(context.Background(), query, args...).Scan(&s); err != nil {
		b.t.Fatal(err)
	}
	return s
}

func (b *bench) exec(query string, args ...any) {
	b.t.Helper()
	if _, err := b.db.Exec(context.Background(), query, args...); err != nil {
		b.t.Fatal(err)
	}
}

func (b *bench) process(id string) {
	b.t.Helper()
	if err := b.processor.ProcessOne(context.Background(), id); err != nil {
		b.t.Fatal(err)
	}
}

const (
	revisionsOf = `SELECT COALESCE(string_agg(revision_no || ':' || source, ',' ORDER BY revision_no), '') FROM voice_transcript_revisions WHERE recording_id = $1`
	eventsOf    = `SELECT COALESCE(string_agg(actor_kind || ':' || from_state || '>' || to_state, ',' ORDER BY seq), '') FROM voice_lifecycle_events WHERE recording_id = $1`
	resultsOf   = `SELECT COUNT(*)::text FROM voice_asr_results WHERE recording_id = $1`
)

func TestProcessorTiers(t *testing.T) {
	b := newBench(t)
	for _, tc := range tierCases {
		id := b.add("read_aloud", tenWords, "")
		b.processor.Primary = &fakeASR{text: heard(tc.wrong)}
		b.process(id)
		if got, want := b.row(id), (row{"completed", "PENDING_VERIFICATION", tc.tier, 0, tc.reviews, false, false}); got != want {
			t.Errorf("%d wrong: got %+v, want %+v", tc.wrong, got, want)
		}
		if got := b.text(eventsOf, id); got != "system:RAW>PROCESSING,asr:PROCESSING>PENDING_VERIFICATION" {
			t.Errorf("events %s", got)
		}
		if got := b.text(revisionsOf, id); got != "2:asr_shrota" {
			t.Errorf("revisions %s; the active revision must not become a model's output", got)
		}
	}
	// Thresholds and review counts are live settings.
	b.exec(`UPDATE voice_pipeline_config SET wer_high_max = 0.4, wer_normal_max = 0.6, wer_priority_max = 0.9, min_positive_reviews = 4`)
	id := b.add("read_aloud", tenWords, "")
	b.processor.Primary = &fakeASR{text: heard(4)}
	b.process(id)
	if got := b.row(id); got.Tier != TierHigh || got.Reviews != 4 {
		t.Errorf("%+v", got)
	}
}

func TestProcessorBothModelsAndLegacyRate(t *testing.T) {
	b := newBench(t)
	primary, secondary := &fakeASR{text: tenWords}, &fakeASR{text: heard(7)}
	b.processor.Primary, b.processor.Secondary = primary, secondary
	id := b.add("read_aloud", tenWords, "")
	key, wrapped, err := b.storage.Save(context.Background(), wav(48000, tone(48000, 1, 0.3)))
	if err != nil {
		t.Fatal(err)
	}
	b.exec(`UPDATE voice_recordings SET storage_key = $2, wrapped_key = $3, sample_rate = 48000 WHERE id = $1`, id, key, wrapped)
	b.exec(`INSERT INTO voice_transcript_revisions (recording_id, revision_no, source, transcript) VALUES ($1, 1, 'prompt', $2)`, id, tenWords)
	b.process(id)
	if got := b.row(id); got.Tier != TierHigh || got.Status != "completed" {
		t.Errorf("%+v", got)
	}
	if got := b.text(revisionsOf, id); got != "1:prompt,2:asr_shrota,3:asr_secondary" {
		t.Error(got)
	}
	if got := b.text(resultsOf+` AND ((is_primary AND wer = 0) OR (NOT is_primary AND substitutions = 7))`, id); got != "2" {
		t.Error("results", got)
	}
	if rate, samples, err := pcm(primary.wav); err != nil || rate != 16000 || len(samples) != 32000 {
		t.Errorf("the model got %d Hz, %d bytes, %v", rate, len(samples), err)
	}
	// A broken cross-check does not hold up the recording.
	secondary.err = errors.New("down")
	id = b.add("read_aloud", tenWords, "")
	b.process(id)
	if got := b.row(id); got.Status != "completed" || got.Tier != TierHigh || got.Attempts != 0 {
		t.Errorf("%+v", got)
	}
}

func TestProcessorModeration(t *testing.T) {
	b := newBench(t)
	b.processor.Primary = &fakeASR{text: "त मुजी होस् 9841234567"}
	id := b.add("read_aloud", "त राम्रो होस्", "")
	b.process(id)
	if got := b.row(id); got.Lifecycle != "QUARANTINED" || !got.Flagged {
		t.Errorf("%+v", got)
	}
	flags := b.text(`SELECT moderation_flags::text FROM voice_recordings WHERE id = $1`, id)
	if !strings.Contains(flags, `"profanity"`) || !strings.Contains(flags, `"pii"`) || strings.Contains(flags, "9841234567") {
		t.Error(flags)
	}
	if got := b.text(`SELECT transcript FROM voice_asr_results WHERE recording_id = $1`, id); got != "त मुजी होस् 9841234567" {
		t.Errorf("the transcript was altered: %q", got)
	}
	if got := b.text(eventsOf, id); !strings.HasSuffix(got, "moderation:PROCESSING>QUARANTINED") {
		t.Error(got)
	}
	// Without any model the contributor's own words are still checked.
	b.processor.Primary = noASR{}
	id = b.add("natural_speech", "", "m.u.j.i")
	b.process(id)
	if got := b.row(id); got.Lifecycle != "QUARANTINED" || got.Status != "unavailable" || got.Tier != TierUnavailable {
		t.Errorf("%+v", got)
	}
}

func TestProcessorNaturalSpeech(t *testing.T) {
	b := newBench(t)
	b.processor.Primary = &fakeASR{text: "राम्रो बित्यो"}
	id := b.add("natural_speech", "तपाईंको दिन कस्तो बित्यो?", "")
	b.process(id)
	if got, want := b.row(id), (row{"completed", "TRANSCRIPT_CORRECTION_REQUIRED", "", 0, 2, false, false}); got != want {
		t.Errorf("%+v", got)
	}
	if got := b.text(resultsOf+` AND wer IS NULL`, id); got != "1" {
		t.Error("natural speech was scored against its topic")
	}
}

func TestProcessorRetriesThenHandsOver(t *testing.T) {
	b := newBench(t)
	broken := &fakeASR{err: errors.New("out of memory")}
	b.processor.Primary = broken
	id := b.add("read_aloud", tenWords, "")
	ctx := context.Background()
	for attempt := 1; attempt <= 2; attempt++ {
		if err := b.processor.ProcessPending(ctx, 10); err != nil {
			t.Fatal(err)
		}
		if got, want := b.row(id), (row{"failed", "PROCESSING", "", attempt, 2, false, true}); got != want {
			t.Fatalf("attempt %d: %+v", attempt, got)
		}
		if err := b.processor.ProcessPending(ctx, 10); err != nil || broken.calls != attempt {
			t.Fatalf("the back-off was ignored: %d calls, %v", broken.calls, err)
		}
		b.exec(`UPDATE voice_recordings SET asr_next_attempt_at = NOW() - INTERVAL '1 second' WHERE id = $1`, id)
	}
	if err := b.processor.ProcessPending(ctx, 10); err != nil {
		t.Fatal(err)
	}
	if got, want := b.row(id), (row{"unavailable", "PENDING_VERIFICATION", TierUnavailable, 3, 2, false, false}); got != want {
		t.Errorf("%+v", got)
	}
	if err := b.processor.ProcessPending(ctx, 10); err != nil || broken.calls != 3 {
		t.Errorf("%d calls, %v", broken.calls, err)
	}

	// An unreadable file ends with people too, and does not hold up the next recording.
	b.processor.Primary = &fakeASR{text: tenWords}
	lost, fine := b.add("read_aloud", tenWords, ""), b.add("read_aloud", tenWords, "")
	b.exec(`UPDATE voice_recordings SET storage_key = $2, asr_attempts = 2 WHERE id = $1`, lost, strings.Repeat("0", 32))
	if err := b.processor.ProcessPending(ctx, 10); err != nil {
		t.Fatal(err)
	}
	if got := b.row(lost); got.Lifecycle != "PENDING_VERIFICATION" || got.Tier != TierUnavailable {
		t.Errorf("lost: %+v", got)
	}
	if got := b.row(fine); got.Tier != TierHigh {
		t.Errorf("fine: %+v", got)
	}
}

func TestProcessorRecoversAbandonedWork(t *testing.T) {
	b := newBench(t)
	model := &fakeASR{text: tenWords}
	b.processor.Primary = model
	id := b.add("read_aloud", tenWords, "")
	b.exec(`UPDATE voice_recordings SET asr_status = 'running', lifecycle_state = 'PROCESSING', asr_next_attempt_at = NOW() + INTERVAL '5 minutes' WHERE id = $1`, id)
	b.process(id)
	if model.calls != 0 {
		t.Fatal("took a recording that another worker holds")
	}
	b.exec(`UPDATE voice_recordings SET asr_next_attempt_at = NOW() - INTERVAL '1 second' WHERE id = $1`, id)
	if err := b.processor.ProcessPending(context.Background(), 10); err != nil {
		t.Fatal(err)
	}
	if got := b.row(id); got.Status != "completed" || got.Attempts != 1 {
		t.Errorf("%+v", got)
	}
	// One that keeps killing its worker is handed to people without another try.
	id = b.add("read_aloud", tenWords, "")
	b.exec(`UPDATE voice_recordings SET asr_status = 'running', asr_attempts = 2, asr_next_attempt_at = NOW() - INTERVAL '1 second' WHERE id = $1`, id)
	b.process(id)
	if got := b.row(id); model.calls != 1 || got.Status != "unavailable" || got.Lifecycle != "PENDING_VERIFICATION" {
		t.Errorf("%d calls, %+v", model.calls, got)
	}
}

func TestProcessorShutdownAndWithdrawal(t *testing.T) {
	b := newBench(t)
	ctx, cancel := context.WithCancel(context.Background())
	b.processor.Primary = &fakeASR{err: context.Canceled, hook: cancel}
	id := b.add("read_aloud", tenWords, "")
	if err := b.processor.ProcessOne(ctx, id); !errors.Is(err, context.Canceled) {
		t.Fatal(err)
	}
	if got := b.row(id); got.Status != "pending" || got.Attempts != 0 || got.Waiting {
		t.Errorf("a shutdown counted as a failure: %+v", got)
	}

	b.processor.Primary = &fakeASR{text: tenWords, hook: func() {
		b.exec(`UPDATE voice_recordings SET state = 'withdrawn', lifecycle_state = 'WITHDRAWN' WHERE id = $1`, id)
	}}
	b.process(id)
	if got := b.row(id); got.Lifecycle != "WITHDRAWN" || b.text(resultsOf, id) != "0" || b.text(revisionsOf, id) != "" {
		t.Errorf("a withdrawn recording was written to: %+v", got)
	}

	// People's decisions and the findings of the upload are kept.
	b.processor.Primary = &fakeASR{text: heard(9)}
	id = b.add("read_aloud", tenWords, "")
	b.exec(`UPDATE voice_recordings SET lifecycle_state = 'HUMAN_VERIFIED', moderation_flagged = TRUE,
		moderation_flags = '[{"term":"x"}]', required_positive_reviews = 5 WHERE id = $1`, id)
	b.process(id)
	if got, want := b.row(id), (row{"completed", "HUMAN_VERIFIED", TierSuspicious, 0, 5, true, false}); got != want {
		t.Errorf("%+v", got)
	}
	if got := b.text(`SELECT moderation_flags::text FROM voice_recordings WHERE id = $1`, id); got != `[{"term": "x"}]` {
		t.Error(got)
	}
}

func TestLoadModerationTerms(t *testing.T) {
	b := newBench(t)
	b.exec(`UPDATE voice_moderation_terms SET active = FALSE WHERE term = 'fuck'`)
	b.exec(`INSERT INTO voice_moderation_terms (term, normalized_term, language, category) VALUES ('झुर', 'झुर', 'ne_deva', 'spam')`)
	terms, err := LoadModerationTerms(context.Background(), b.db)
	if err != nil || len(terms) != len(seededTerms(t)) {
		t.Fatalf("%d terms, %v", len(terms), err)
	}
	find := func(text string) bool {
		return ModerateTranscripts(terms, map[string]string{"contributor": text}).Flagged
	}
	if find("fuck") || !find("झुर") || !find("मुजी") {
		t.Error("the live dictionary is not used")
	}
}
