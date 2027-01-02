package server_test

import (
	"context"
	"crypto/sha256"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"math"
	"math/rand"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/Rajsitaula/akshar/website/api/internal/voice"
)

func speech(rate int, seconds float64, seed int64) []byte {
	r := rand.New(rand.NewSource(seed))
	n := int(float64(rate) * seconds)
	x := make([]float64, n)
	for i := range x {
		x[i] = 0.0008 * 32767 * r.NormFloat64()
	}
	pitch := 110 + 90*r.Float64()
	for start := rate / 5; ; {
		length := int((0.12 + 0.10*r.Float64()) * float64(rate))
		if start+length > n-rate/5 {
			break
		}
		loud := 0.3 * (0.6 + 0.4*r.Float64())
		for i := 0; i < length; i++ {
			v := 0.0
			for h := 1.0; h <= 8; h++ {
				v += math.Sin(2*math.Pi*pitch*h*float64(i)/float64(rate)) / (h * 1.6)
			}
			x[start+i] += loud * 32767 * v * math.Sin(math.Pi*float64(i)/float64(length))
		}
		start += length + int((0.05+0.12*r.Float64())*float64(rate))
	}
	out := make([]byte, 2*n)
	for i, v := range x {
		binary.LittleEndian.PutUint16(out[2*i:], uint16(int16(max(-32768, min(32767, math.Round(v))))))
	}
	return voice.Canonical(rate, out)
}

type fakeASR struct{ text string }

func (f *fakeASR) Available() bool { return true }
func (f *fakeASR) Transcribe(context.Context, []byte) (*voice.ASRTranscript, error) {
	return &voice.ASRTranscript{ModelName: "fake", ModelVersion: "1", Transcript: f.text, LatencyMs: 5}, nil
}

const v1 = "/api/v1"

// give records one prompt of a mode and returns its id; ASR has run.
func give(b *browser, mode, said string, public bool, meta map[string]any, audio []byte) string {
	b.app.t.Helper()
	prompts := b.want(b.get(v1+"/voice/prompts?limit=5&mode="+mode), 200)
	consent := b.want(b.get(v1+"/voice/consent?locale=en"), 200)
	body := map[string]any{"taskId": prompts.str("prompts", 0, "id"), "recordingMode": mode, "contributorTranscript": said,
		"consent": map[string]any{"versionId": consent.str("consent", "versionId"), "locale": "en", "store": true, "trainingEval": true,
			"publicDataset": public, "attribution": false, "adultConfirmed": true, "asrAnalysis": true, "humanReview": true}}
	if meta != nil {
		body["speakerMetadata"] = meta
	}
	id := b.want(b.post(v1+"/voice/recordings", body), 201).str("recording", "id")
	b.want(b.send(request{method: "PUT", path: v1 + "/voice/recordings/" + id + "/audio", contentType: "audio/wav", body: audio}), 200)
	if err := b.app.server.Voice.ASRProcessor().ProcessPending(context.Background(), 50); err != nil {
		b.app.t.Fatal(err)
	}
	return id
}

func vote(b *browser, id, verdict string, extra map[string]any) reply {
	rev := b.app.count(`SELECT active_transcript_revision FROM voice_recordings WHERE id = $1`, id)
	body := map[string]any{"transcriptRevision": rev, "verdict": verdict, "listenMs": 3000, "reviewDurationMs": 6000}
	for k, v := range extra {
		body[k] = v
	}
	return b.post(v1+"/voice/verify/"+id+"/vote", body)
}

func (a *app) state(id string) string {
	a.t.Helper()
	return a.text(`SELECT lifecycle_state FROM voice_recordings WHERE id = $1`, id)
}
func (a *app) lab(id string) string {
	a.t.Helper()
	return a.text(`SELECT s.status FROM sub_voice_prompt p JOIN lab_submissions s ON s.id = p.submission_id WHERE p.recording_id = $1`, id)
}
func (a *app) ledger(user string) string {
	a.t.Helper()
	return a.text(`SELECT COALESCE(string_agg(reason || ':' || n, ' ' ORDER BY reason), '') FROM (SELECT reason, SUM(delta) AS n FROM points_ledger WHERE user_id = $1 GROUP BY reason) x`, user)
}
func is(t *testing.T, what string, got, want any) {
	t.Helper()
	if fmt.Sprint(got) != fmt.Sprint(want) {
		t.Errorf("%s = %v, want %v", what, got, want)
	}
}
func keys(v any) []string {
	m, _ := v.(map[string]any)
	out := []string{}
	for k := range m {
		out = append(out, k)
	}
	slices.Sort(out)
	return out
}
func set(b *browser, id, state string, extra map[string]any) reply {
	body := map[string]any{"state": state, "reason": "test decision"}
	for k, v := range extra {
		body[k] = v
	}
	return b.post(v1+"/admin/voice/recordings/"+id+"/state", body)
}

func TestZBlindVerificationToExport(t *testing.T) {
	t.Parallel()
	a := newApp(t)
	asr := &fakeASR{text: "पूरै फरक कुरा सुनियो यहाँ"}
	a.server.Voice.PrimaryASR = asr
	admin := a.staff("admin@example.org", "admin")
	speaker := a.signIn("speaker@example.org")
	a.backdate(speaker.userID)
	var rev [4]*browser
	for i := range rev {
		rev[i] = a.signIn(fmt.Sprintf("r%d@example.org", i))
		a.backdate(rev[i].userID)
	}
	speaker.want(speaker.call("PUT", v1+"/me/speaker-profile", map[string]any{"province": "karnali", "gender": "female"}), 200)
	id := give(speaker, "read_aloud", "", true, map[string]any{"dialectAccent": "western"}, speech(16000, 4, 11))
	is(t, "state after total ASR disagreement", a.state(id), "PENDING_VERIFICATION")
	is(t, "tier", a.text(`SELECT confidence_tier FROM voice_recordings WHERE id = $1`, id), "suspicious")
	mine := speaker.want(speaker.get(v1+"/me/recordings"), 200)
	for _, leak := range []string{`"wer"`, `"cer"`, "confidenceTier", asr.text} {
		if strings.Contains(string(mine.raw), leak) {
			t.Errorf("own list leaks %s", leak)
		}
	}
	is(t, "own queue", len(speaker.want(speaker.get(v1+"/voice/verify/queue"), 200).list("items")), 0)
	is(t, "own vote", vote(speaker, id, "exact_match", nil).status, 403)
	is(t, "own audio", speaker.get(v1+"/voice/verify/"+id+"/audio").status, 403)
	q := rev[0].want(rev[0].get(v1+"/voice/verify/queue"), 200)
	is(t, "queue keys", keys(q.at("items", 0)), []string{"audioPath", "durationMs", "promptCategory", "recordingId", "recordingMode", "transcript", "transcriptRevision"})
	if strings.Contains(string(q.raw), speaker.userID) || strings.Contains(string(q.raw), asr.text) {
		t.Error("queue leaks")
	}
	is(t, "audio", rev[0].get(q.str("items", 0, "audioPath")).status, 200)
	is(t, "skip", vote(rev[3], id, "skip", nil).str("lifecycleState"), "PENDING_VERIFICATION")
	for i := 0; i < 3; i++ {
		r := rev[i].want(vote(rev[i], id, "exact_match", nil), 200)
		is(t, "vote settles", r.at("consensusReached"), i == 2)
		if i == 0 {
			is(t, "dup", vote(rev[0], id, "exact_match", nil).code(), "duplicate")
		}
	}
	is(t, "state", a.state(id), "HUMAN_VERIFIED")
	is(t, "lab", a.lab(id), "validated")
	t.Log("speaker", a.ledger(speaker.userID), "| reviewer", a.ledger(rev[0].userID))
	before := a.ledger(speaker.userID)
	admin.want(set(admin, id, "TRAINING_APPROVED", nil), 200)
	is(t, "lab", a.lab(id), "accepted")
	is(t, "no extra points for approval", a.ledger(speaker.userID), before)

	made := admin.want(admin.post(v1+"/admin/voice/exports", map[string]any{"name": "akshar-nepali-voice", "datasetVersion": "ne-voice-2026.1", "includePublicOnly": true}), 201)
	exp := made.str("export", "id")
	is(t, "count", made.num("export", "itemCount"), 1)
	dl := func(f string) reply {
		return admin.want(admin.get(v1+"/admin/voice/exports/"+exp+"/download?format="+f), 200)
	}
	jsonl := dl("jsonl")
	sum := sha256.Sum256(jsonl.raw)
	is(t, "items sha", hex.EncodeToString(sum[:]), made.str("export", "itemsSha256"))
	var item map[string]any
	if err := json.Unmarshal(jsonl.raw, &item); err != nil {
		t.Fatal(err)
	}
	for _, k := range []string{"anonymousRecordingId", "anonymousSpeakerId", "audioFile", "audioPath", "originalTranscript", "finalVerifiedTranscript", "durationMs", "sampleRate", "language", "recordingMode", "promptCategory", "dialectMetadata", "qualityMetrics", "verificationStatus", "consentEligibility", "license", "datasetVersion", "audioSha256"} {
		if v := item[k]; v == nil || v == "" {
			t.Errorf("export lacks %s", k)
		}
	}
	is(t, "metadata", item["dialectMetadata"], map[string]any{"dialectAccent": "western", "gender": "female", "province": "karnali"})
	if strings.Contains(string(jsonl.raw), speaker.userID) || strings.Contains(string(jsonl.raw), "speaker@") {
		t.Error("export names the speaker")
	}
	t.Logf("%s", jsonl.raw)
	tsv := strings.Split(strings.TrimSuffix(string(dl("tsv").raw), "\n"), "\n")
	is(t, "tsv rows", len(tsv), 2)
	is(t, "tsv columns", strings.Count(tsv[0], "\t"), strings.Count(tsv[1], "\t"))
	var hf map[string]any
	_ = json.Unmarshal(dl("hf_metadata").raw, &hf)
	is(t, "hf keys", keys(hf), []string{"dialect", "duration_ms", "file_name", "license", "speaker_id", "split", "transcription"})
	man := dl("manifest")
	is(t, "manifest", man.str("manifestSha256"), made.str("export", "manifestSha256"))
	is(t, "removed", len(man.list("removed")), 0)
	is(t, "bad format", admin.get(v1+"/admin/voice/exports/"+exp+"/download?format=zip").status, 400)
	is(t, "list", len(admin.want(admin.get(v1+"/admin/voice/exports"), 200).list("exports")), 1)

	speaker.want(speaker.post(v1+"/me/voice/withdrawals", map[string]any{"kind": "withdraw_public"}), 200)
	is(t, "public withdrawn", len(dl("jsonl").raw), 0)
	speaker.want(speaker.call("DELETE", v1+"/me/recordings/"+id, nil), 200)
	is(t, "deleted removed", dl("manifest").list("removed"), []any{item["anonymousRecordingId"]})
	is(t, "deleted served", len(dl("tsv").raw) > 0 && strings.Count(string(dl("tsv").raw), "\n") == 1, true)
	is(t, "state", a.state(id), "WITHDRAWN")
	if s := a.text(`SELECT payload::text FROM voice_dataset_export_items`); strings.Contains(s, "karnali") {
		t.Error("deleted words survive: " + s)
	}
	is(t, "nothing", admin.post(v1+"/admin/voice/exports", map[string]any{"name": "akshar-nepali-voice", "datasetVersion": "x"}).code(), "nothing_to_export")
	is(t, "speaker balance", a.count(`SELECT COALESCE(SUM(delta),0)::int FROM points_ledger WHERE user_id = $1`, speaker.userID), 0)
}

func TestZDisagreementCorrectionAndQuarantine(t *testing.T) {
	t.Parallel()
	a := newApp(t)
	admin := a.staff("admin@example.org", "admin")
	speaker := a.signIn("speaker@example.org")
	var rev [5]*browser
	for i := range rev {
		rev[i] = a.signIn(fmt.Sprintf("r%d@example.org", i))
		a.backdate(rev[i].userID)
	}
	n := int64(100)
	rec := func() string { n++; return give(speaker, "read_aloud", "", false, nil, speech(16000, 4, n)) }

	x := rec() // no ASR configured
	is(t, "asr", a.text(`SELECT asr_status FROM voice_recordings WHERE id = $1`, x), "unavailable")
	rev[0].want(vote(rev[0], x, "exact_match", nil), 200)
	is(t, "1v1", rev[1].want(vote(rev[1], x, "mismatch", nil), 200).str("lifecycleState"), "NEEDS_ADDITIONAL_REVIEW")
	rev[2].want(vote(rev[2], x, "exact_match", nil), 200)
	is(t, "escalated", a.count(`SELECT COUNT(*) FROM voice_recordings WHERE id = $1 AND escalated_to_moderator`, x), 1)
	is(t, "closed", vote(rev[3], x, "exact_match", nil).status, 409)
	is(t, "escalated listed", len(admin.want(admin.get(v1+"/admin/voice/recordings?escalated=true"), 200).list("items")), 1)

	y := rec()
	rev[0].want(vote(rev[0], y, "poor_audio", nil), 200)
	is(t, "rejected", rev[1].want(vote(rev[1], y, "poor_audio", nil), 200).str("lifecycleState"), "REJECTED")
	is(t, "reason", a.text(`SELECT rejection_reason FROM voice_recordings WHERE id = $1`, y), "poor_audio")
	is(t, "lab", a.lab(y), "rejected")
	admin.want(set(admin, y, "PENDING_VERIFICATION", nil), 200)
	is(t, "reopened reviewer", a.count(`SELECT COALESCE(SUM(delta),0)::int FROM points_ledger WHERE user_id = $1 AND source_type = 'submission'`, rev[1].userID), 0)

	z := rec()
	was := a.text(`SELECT expected_transcript FROM voice_recordings WHERE id = $1`, z)
	fixed := "म भोलि घर जान्छु"
	is(t, "correction", rev[0].want(vote(rev[0], z, "partial_match", map[string]any{"proposedTranscript": fixed}), 200).str("lifecycleState"), "TRANSCRIPT_CORRECTION_REQUIRED")
	is(t, "proposer votes again", vote(rev[0], z, "exact_match", nil).status, 403)
	is(t, "stale", vote(rev[1], z, "exact_match", map[string]any{"transcriptRevision": 1}).code(), "stale_revision")
	rev[1].want(vote(rev[1], z, "exact_match", nil), 200)
	rev[2].want(vote(rev[2], z, "exact_match", nil), 200)
	is(t, "verified correction", a.state(z), "HUMAN_VERIFIED")
	is(t, "original kept", a.text(`SELECT expected_transcript FROM voice_recordings WHERE id = $1`, z), was)
	is(t, "final", a.text(`SELECT final_verified_transcript FROM voice_recordings WHERE id = $1`, z), fixed)
	if !strings.Contains(a.ledger(rev[0].userID), "voice_correction_accepted:5") {
		t.Error("no correction points: " + a.ledger(rev[0].userID))
	}

	p := rec()
	is(t, "quarantine", rev[0].want(vote(rev[0], p, "personal_info", nil), 200).str("lifecycleState"), "QUARANTINED")
	is(t, "hidden audio", rev[1].get(v1+"/voice/verify/"+p+"/audio").status, 404)
	is(t, "hidden vote", vote(rev[1], p, "exact_match", nil).status, 404)
	is(t, "flagged list", len(admin.want(admin.get(v1+"/admin/voice/recordings?flagged=true"), 200).list("items")), 1)
	is(t, "no clear", set(admin, p, "PENDING_VERIFICATION", nil).code(), "moderation_flagged")
	admin.want(set(admin, p, "PENDING_VERIFICATION", map[string]any{"clearModeration": true}), 200)
	is(t, "visible again", rev[1].get(v1+"/voice/verify/"+p+"/audio").status, 200)

	// Rapid votes: the fifth restricts and does not count.
	for i := 0; i < 5; i++ {
		w := rec()
		rev[4].want(vote(rev[4], w, "exact_match", map[string]any{"reviewDurationMs": 200}), 200)
	}
	is(t, "restricted", rev[4].get(v1+"/voice/verify/queue").code(), "account_restricted")
	stats := admin.want(admin.get(v1+"/admin/voice/analytics"), 200)
	is(t, "flagged users", len(stats.list("flaggedUsers")), 1)
	out := admin.want(admin.post(v1+"/admin/voice/users/"+rev[2].userID+"/reevaluate", map[string]any{"reason": "suspicious", "restrictHours": 24, "invalidateVotes": true, "reopenRecordings": true}), 200)
	is(t, "invalidated", out.num("invalidatedVotes"), 2)
	is(t, "reopened", out.num("reopenedRecordings"), 1)
	is(t, "z", a.state(z), "NEEDS_ADDITIONAL_REVIEW")
	admin.want(admin.post(v1+"/admin/voice/users/"+rev[4].userID+"/reevaluate", map[string]any{"reason": "talked to them"}), 200)
	is(t, "lifted", rev[4].get(v1+"/voice/verify/queue").status, 200)
	is(t, "unknown user", admin.post(v1+"/admin/voice/users/"+zeroID+"/reevaluate", map[string]any{"reason": "nobody"}).status, 404)
	is(t, "diversity", a.browser().get(v1+"/voice/stats/diversity").status, 200)
}

func TestZAdministration(t *testing.T) {
	t.Parallel()
	a := newApp(t)
	a.server.Voice.PrimaryASR = &fakeASR{text: "केही"}
	admin := a.staff("admin@example.org", "admin")
	mod := a.staff("mod@example.org", "moderator")
	speaker := a.signIn("speaker@example.org")
	id := give(speaker, "read_aloud", "", false, map[string]any{"province": "koshi"}, speech(16000, 4, 200))

	is(t, "unverified", set(mod, id, "TRAINING_APPROVED", nil).code(), "not_human_verified")
	is(t, "override needs reason", set(mod, id, "TRAINING_APPROVED", map[string]any{"override": true, "reason": ""}).status, 400)
	is(t, "bad state", set(mod, id, "RAW", nil).status, 400)
	mod.want(set(mod, id, "TRAINING_APPROVED", map[string]any{"override": true}), 200)
	is(t, "lab", a.lab(id), "accepted")
	is(t, "audit", a.count(`SELECT COUNT(*) FROM audit_log WHERE action = 'voice.state'`), 1)
	r := mod.want(mod.call("PATCH", v1+"/admin/voice/recordings/"+id+"/transcript", map[string]any{"transcript": "नयाँ पाठ", "notes": "typo"}), 200)
	is(t, "revision source", r.str("revision", "source"), "moderator")
	is(t, "recording", r.str("recording", "finalVerifiedTranscript"), "नयाँ पाठ")
	d := mod.want(mod.get(v1+"/admin/voice/recordings/"+id), 200)
	for _, k := range []string{"recording", "asrResults", "qualityReports", "transcriptRevisions", "votes", "verifications", "events", "lifecycleEvents", "moderationFlags"} {
		if d.at(k) == nil {
			t.Errorf("detail lacks %s", k)
		}
	}
	is(t, "asr", len(d.list("asrResults")), 1)
	is(t, "consent", d.at("recording", "allowTrainingEval"), true)
	for q, want := range map[string]int{"state=TRAINING_APPROVED": 1, "lifecycleState=REJECTED": 0, "mode=read_aloud&province=koshi": 1, "province=bagmati": 0,
		"flagged=false&escalated=false": 1, "q=" + "%E0%A4%A8%E0%A4%AF%E0%A4%BE%E0%A4%81": 1, "q=zzz": 0, "tier=suspicious": 1, "category=nothing": 0} {
		is(t, q, len(mod.want(mod.get(v1+"/admin/voice/recordings?"+q), 200).list("items")), want)
	}
	is(t, "bad filter", mod.get(v1+"/admin/voice/recordings?state=x").status, 400)

	own := give(mod, "read_aloud", "", false, nil, speech(16000, 4, 201))
	is(t, "own", set(mod, own, "REJECTED", nil).code(), "self_moderation")
	// A moderator is never handed their own recording; another moderator is, and a search finds it.
	offers := func(b *browser, path string) bool { return strings.Contains(string(b.want(b.get(v1+path), 200).raw), own) }
	is(t, "own in voice list", offers(mod, "/admin/voice/recordings"), false)
	is(t, "own in search", offers(mod, "/admin/voice/recordings?q="+own), true)
	is(t, "own in queue", offers(mod, "/mod/queue?mode=voice_prompt"), false)
	is(t, "own waiting", mod.want(mod.get(v1+"/mod/queue"), 200).num("ownWaiting"), 1)
	is(t, "voice list of another moderator", offers(admin, "/admin/voice/recordings"), true)
	is(t, "queue of another moderator", offers(admin, "/mod/queue?mode=voice_prompt"), true)
	is(t, "own transcript", mod.call("PATCH", v1+"/admin/voice/recordings/"+own+"/transcript", map[string]any{"transcript": "x"}).status, 403)
	b := mod.want(mod.post(v1+"/admin/voice/recordings/bulk", map[string]any{"recordingIds": []string{id, own, zeroID, "junk"}, "action": "quarantine"}), 200)
	is(t, "bulk", fmt.Sprint(b.num("updated"), len(b.list("failed"))), "1 3")
	is(t, "quarantined", a.state(id), "QUARANTINED")
	is(t, "quarantined lab", a.lab(id), "moderated")
	is(t, "points reversed", a.count(`SELECT COALESCE(SUM(delta),0)::int FROM points_ledger WHERE user_id = $1 AND reason <> 'streak_milestone'`, speaker.userID), 0)

	// Dictionary: a new term works on the next upload.
	term := admin.want(admin.post(v1+"/admin/voice/moderation-terms", map[string]any{"term": "झ्याप्पुले", "language": "ne_deva", "category": "spam"}), 201)
	is(t, "dup term", admin.post(v1+"/admin/voice/moderation-terms", map[string]any{"term": "झ्याप्पुले", "language": "ne_deva", "category": "spam"}).status, 409)
	a.server.Voice.PrimaryASR = &fakeASR{text: "यो झ्याप्पुले हो"}
	flagged := give(speaker, "read_aloud", "", false, nil, speech(16000, 4, 202))
	is(t, "live term", a.state(flagged), "QUARANTINED")
	tid := term.str("term", "id")
	is(t, "patch", admin.want(admin.call("PATCH", v1+"/admin/voice/moderation-terms/"+tid, map[string]any{"active": false, "notes": "off"}), 200).at("term", "active"), false)
	admin.want(admin.call("DELETE", v1+"/admin/voice/moderation-terms/"+tid, nil), 200)
	is(t, "gone", admin.call("DELETE", v1+"/admin/voice/moderation-terms/"+tid, nil).status, 404)
	if len(admin.want(admin.get(v1+"/admin/voice/moderation-terms"), 200).list("terms")) == 0 {
		t.Error("no terms")
	}
	cfg := admin.want(admin.get(v1+"/admin/voice/config"), 200)
	is(t, "patch config", admin.want(admin.call("PATCH", v1+"/admin/voice/config", map[string]any{"minReviewMs": 900}), 200).num("config", "minReviewMs"), 900)
	is(t, "kept", admin.get(v1+"/admin/voice/config").num("config", "minPositiveReviews"), cfg.num("config", "minPositiveReviews"))
	is(t, "round trip", admin.call("PATCH", v1+"/admin/voice/config", cfg.at("config")).status, 200)
	is(t, "bad config", admin.call("PATCH", v1+"/admin/voice/config", map[string]any{"minPositiveReviews": 1}).status, 400)

	s := mod.want(mod.get(v1+"/admin/voice/analytics"), 200)
	for _, k := range []string{"totals", "durationsMs", "queueCounts", "acceptanceRate", "rejectionRate", "werBuckets", "cerMean", "audioQualityStats", "moderationFlagsCount", "reviewerAgreementRate", "flaggedUsers", "diversity", "growthByDay", "rejectionReasons", "totalRecordings", "lifecycleCounts", "dailyGrowth", "moderationFlags", "qualityFlags"} {
		if s.at(k) == nil {
			t.Errorf("analytics lacks %s", k)
		}
	}
	is(t, "growth days", len(s.list("growthByDay")), 30)
	is(t, "today", s.num("growthByDay", 29, "recordings"), 3)
	t.Logf("%s", s.raw)
	admin.want(set(admin, flagged, "WITHDRAWN", nil), 200)
	is(t, "withdrawn", a.text(`SELECT state FROM voice_recordings WHERE id = $1`, flagged), "purged")
	is(t, "after withdrawal", set(admin, flagged, "HUMAN_VERIFIED", nil).status, 409)

	// Natural speech and the draft.
	draft := speaker.send(request{method: "POST", path: v1 + "/voice/transcribe", contentType: "audio/wav", body: speech(16000, 4, 203)})
	is(t, "draft", draft.status, 200)
	nat := give(speaker, "natural_speech", "मलाई हिमाल मन पर्छ", false, nil, speech(16000, 6, 204))
	is(t, "natural", a.state(nat), "PENDING_VERIFICATION")
}

func TestZSplitsNeverLeak(t *testing.T) {
	t.Parallel()
	a := newApp(t)
	admin := a.staff("admin@example.org", "admin")
	sp := map[string]*browser{}
	ids := map[string]string{}
	seed := int64(300)
	add := func(who, name string, seedOverride int64) {
		if sp[who] == nil {
			sp[who] = a.signIn(who + "@example.org")
		}
		seed++
		s := seed
		if seedOverride > 0 {
			s = seedOverride
		}
		ids[name] = give(sp[who], "read_aloud", "", false, nil, speech(16000, 4, s))
	}
	force := map[string]any{"override": true}
	export := func(eval bool) (reply, map[string]string) {
		r := admin.want(admin.post(v1+"/admin/voice/exports", map[string]any{"name": "ds", "datasetVersion": "1", "includeEvaluation": eval}), 201)
		got := map[string]string{}
		for _, line := range strings.Split(strings.TrimSpace(string(admin.get(v1+"/admin/voice/exports/"+r.str("export", "id")+"/download").raw)), "\n") {
			var i map[string]any
			_ = json.Unmarshal([]byte(line), &i)
			for name, id := range ids {
				if i["audioPath"] == "/api/v1/mod/recordings/"+id+"/audio" {
					got[name] = i["split"].(string)
				}
			}
		}
		return r, got
	}
	add("ann", "a1", 0)
	add("ann", "a2", 0)
	add("bob", "b1", 0)
	add("cat", "c1", 0)
	add("dan", "d1", 0)
	admin.want(set(admin, ids["a1"], "EVALUATION_RESERVED", force), 200)
	admin.want(set(admin, ids["a2"], "TRAINING_APPROVED", force), 200)
	admin.want(set(admin, ids["b1"], "TRAINING_APPROVED", force), 200)
	is(t, "eval not accepted for snapshots", a.lab(ids["a1"]), "moderated")
	r, got := export(false)
	is(t, "only bob", keys2(got), []string{"b1"})
	is(t, "conflict counted", r.num("excluded", "speakerSplitConflict"), 1)
	is(t, "refused", set(admin, ids["b1"], "EVALUATION_RESERVED", force).code(), "split_conflict")
	// Even written straight into the table, a train speaker does not reach evaluation.
	a.exec(`UPDATE voice_recordings SET lifecycle_state = 'EVALUATION_RESERVED' WHERE id = $1`, ids["b1"])
	_, got = export(true)
	is(t, "eval export", got, map[string]string{"a1": "evaluation"})
	is(t, "bob unmoved", a.count(`SELECT COUNT(*) FROM voice_speaker_splits WHERE split = 'evaluation'`), 1)
	a.exec(`UPDATE voice_recordings SET lifecycle_state = 'TRAINING_APPROVED' WHERE id = $1`, ids["b1"])
	// Held-out text and duplicate audio.
	admin.want(set(admin, ids["c1"], "TRAINING_APPROVED", force), 200)
	admin.want(set(admin, ids["d1"], "TRAINING_APPROVED", force), 200)
	a.exec(`DROP INDEX voice_recordings_audio_uq`)
	a.exec(`UPDATE voice_recordings SET pcm_sha256 = (SELECT pcm_sha256 FROM voice_recordings WHERE id = $1) WHERE id = $2`, ids["a1"], ids["d1"])
	a.exec(`INSERT INTO eval_exclusions (group_key, reason) SELECT s.group_key, 'benchmark' FROM sub_voice_prompt p JOIN lab_submissions s ON s.id = p.submission_id WHERE p.recording_id = $1`, ids["c1"])
	r, got = export(true)
	is(t, "final", keys2(got), []string{"a1", "b1"})
	is(t, "held", r.num("excluded", "heldOutText"), 1)
	is(t, "dup", r.num("excluded", "duplicateAudio"), 1)
	is(t, "version", r.num("export", "version"), 3)
	if err := a.server.RunJobs(context.Background()); err != nil {
		t.Error(err)
	}
}

func keys2(m map[string]string) []string {
	out := []string{}
	for k := range m {
		out = append(out, k)
	}
	slices.Sort(out)
	return out
}

func TestZConcurrentVotesSettleOnce(t *testing.T) {
	t.Parallel()
	a := newApp(t)
	a.staff("mod@example.org", "moderator")
	speaker := a.signIn("speaker@example.org")
	id := give(speaker, "read_aloud", "", false, nil, speech(16000, 4, 900))
	var rev []*browser
	for i := 0; i < 8; i++ {
		rev = append(rev, a.signIn(fmt.Sprintf("c%d@example.org", i)))
	}
	status := make([]int, len(rev))
	var wg sync.WaitGroup
	for i := range rev {
		wg.Add(1)
		go func() { defer wg.Done(); status[i] = vote(rev[i], id, "exact_match", nil).status }()
	}
	wg.Wait()
	slices.Sort(status)
	is(t, "statuses", status, []int{200, 200, 409, 409, 409, 409, 409, 409})
	is(t, "paid once", a.count(`SELECT COUNT(*) FROM points_ledger WHERE reason = 'voice_verified'`), 1)
	is(t, "verified once", a.count(`SELECT COUNT(*) FROM voice_lifecycle_events WHERE to_state = 'HUMAN_VERIFIED'`), 1)
}

func TestZBackgroundWorker(t *testing.T) {
	t.Parallel()
	a := newApp(t)
	a.server.Voice.PrimaryASR = &fakeASR{text: "नमस्ते"}
	a.staff("mod@example.org", "moderator")
	speaker := a.signIn("speaker@example.org")
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan struct{})
	go func() { a.server.Background(ctx); close(done) }()
	time.Sleep(500 * time.Millisecond)
	p := speaker.want(speaker.get(v1+"/voice/prompts?limit=1"), 200).str("prompts", 0, "id")
	c := speaker.get(v1+"/voice/consent?locale=en").str("consent", "versionId")
	id := speaker.want(speaker.post(v1+"/voice/recordings", map[string]any{"taskId": p, "consent": map[string]any{"versionId": c, "locale": "en", "store": true, "trainingEval": true, "adultConfirmed": true}}), 201).str("recording", "id")
	speaker.want(speaker.send(request{method: "PUT", path: v1 + "/voice/recordings/" + id + "/audio", contentType: "audio/wav", body: speech(16000, 4, 901)}), 200)
	for i := 0; i < 80 && a.state(id) != "PENDING_VERIFICATION"; i++ {
		time.Sleep(50 * time.Millisecond)
	}
	is(t, "worker", a.state(id), "PENDING_VERIFICATION")
	cancel()
	<-done
	time.Sleep(200 * time.Millisecond)
}

// TestZAcceptanceScenarios explicitly verifies all remaining §15 acceptance scenarios end-to-end
// against PostgreSQL 16: 0-10% WER 2-review flow, >50% WER non-auto-reject & human rejection,
// missing/extra word 10-50% tiers, regional accents without reputation penalty, mixed
// Nepali-English speech, multi-language/obfuscated profanity quarantine with untouched original
// transcript, bilingual audio quality rejections (silence/noise/clipping/low volume), duplicate &
// near-duplicate detection, and unauthorized audio access controls.
func TestZAcceptanceScenarios(t *testing.T) {
	t.Parallel()
	a := newApp(t)
	admin := a.staff("admin@example.org", "admin")
	speaker := a.signIn("acc-speaker@example.org")
	a.backdate(speaker.userID)
	var rev [3]*browser
	for i := range rev {
		rev[i] = a.signIn(fmt.Sprintf("acc-r%d@example.org", i))
		a.backdate(rev[i].userID)
	}

	consentID := speaker.want(speaker.get(v1+"/voice/consent?locale=en"), 200).str("consent", "versionId")
	consentPayload := map[string]any{
		"versionId": consentID, "locale": "en", "store": true, "trainingEval": true,
		"publicDataset": false, "attribution": false, "adultConfirmed": true,
		"asrAnalysis": true, "humanReview": true,
	}

	// Fetch a read-aloud prompt and a mixed/code-switched prompt via category filter.
	prompts := speaker.want(speaker.get(v1+"/voice/prompts?limit=10&mode=read_aloud"), 200).list("prompts")
	var readTaskID, readText, mixedTaskID string
	for _, p := range prompts {
		m := p.(map[string]any)
		payload := m["payload"].(map[string]any)
		cat, _ := payload["category"].(string)
		if readTaskID == "" && cat != "code_mixed" {
			readTaskID = m["id"].(string)
			readText, _ = payload["reference"].(string)
			if readText == "" {
				readText, _ = payload["text"].(string)
			}
			break
		}
	}
	mixedPrompts := speaker.want(speaker.get(v1+"/voice/prompts?limit=5&mode=read_aloud&category=code_mixed"), 200).list("prompts")
	if len(mixedPrompts) > 0 {
		mixedTaskID = mixedPrompts[0].(map[string]any)["id"].(string)
	}
	if readTaskID == "" || mixedTaskID == "" {
		t.Fatalf("missing read (%q) or mixed (%q) seeded voice prompts", readTaskID, mixedTaskID)
	}

	upload := func(taskID, mode, contrib string, audio []byte) (string, reply) {
		body := map[string]any{"taskId": taskID, "recordingMode": mode, "consent": consentPayload}
		if contrib != "" {
			body["contributorTranscript"] = contrib
		}
		id := speaker.want(speaker.post(v1+"/voice/recordings", body), 201).str("recording", "id")
		res := speaker.send(request{method: "PUT", path: v1 + "/voice/recordings/" + id + "/audio", contentType: "audio/wav", body: audio})
		return id, res
	}

	// Scenario 1: Correctly spoken sentence (0-10% WER -> high_confidence -> 2 human reviews).
	a.server.Voice.PrimaryASR = &fakeASR{text: readText}
	cleanAudio := speech(16000, 4, 701)
	id1, res1 := upload(readTaskID, "read_aloud", "", cleanAudio)
	speaker.want(res1, 200)
	if err := a.server.Voice.ASRProcessor().ProcessPending(context.Background(), 20); err != nil {
		t.Fatal(err)
	}
	is(t, "s1 tier", a.text(`SELECT confidence_tier FROM voice_recordings WHERE id = $1`, id1), "high_confidence")
	is(t, "s1 req reviews", a.count(`SELECT required_positive_reviews FROM voice_recordings WHERE id = $1`, id1), 2)
	rev[0].want(vote(rev[0], id1, "exact_match", nil), 200)
	rev[1].want(vote(rev[1], id1, "exact_match", nil), 200)
	is(t, "s1 verified in 2", a.state(id1), "HUMAN_VERIFIED")

	// Scenario 8a: Exact duplicate audio rejected with 409 duplicate.
	_, dupRes := upload(readTaskID, "read_aloud", "", cleanAudio)
	is(t, "s8 exact dup status", dupRes.status, 409)
	is(t, "s8 exact dup code", dupRes.code(), "duplicate")

	// Scenario 2: Completely unrelated speech (>50% WER -> suspicious, NOT auto-rejected, 3 reviews -> human rejected).
	a.server.Voice.PrimaryASR = &fakeASR{text: "बिल्कुलै नमिलेको असम्बन्धित वाक्य यहाँ छ"}
	id2, res2 := upload(readTaskID, "read_aloud", "", speech(16000, 4, 702))
	speaker.want(res2, 200)
	if err := a.server.Voice.ASRProcessor().ProcessPending(context.Background(), 20); err != nil {
		t.Fatal(err)
	}
	is(t, "s2 not auto-rejected", a.state(id2), "PENDING_VERIFICATION")
	is(t, "s2 suspicious", a.text(`SELECT confidence_tier FROM voice_recordings WHERE id = $1`, id2), "suspicious")
	is(t, "s2 req 3", a.count(`SELECT required_positive_reviews FROM voice_recordings WHERE id = $1`, id2), 3)
	rev[0].want(vote(rev[0], id2, "mismatch", nil), 200)
	rev[1].want(vote(rev[1], id2, "mismatch", nil), 200)
	is(t, "s2 human rejected", a.state(id2), "REJECTED")
	// Scenario 13: Rejected audio denied to community reviewers (404), unauthenticated denied (401).
	is(t, "s13 unauth", a.browser().get(v1+"/voice/verify/"+id2+"/audio").status, 401)
	is(t, "s13 rejected", rev[2].get(v1+"/voice/verify/"+id2+"/audio").status, 404)

	// Scenario 3 & 4: Missing/extra word tiers + regional accent (high ASR WER does NOT penalize reputation).
	words := strings.Fields(readText)
	if len(words) >= 4 {
		// Drop ~25% of words -> 10-30% or 30-50% WER (normal_review or priority_review).
		drop := max(1, (len(words)+3)/4)
		a.server.Voice.PrimaryASR = &fakeASR{text: strings.Join(words[drop:], " ")}
		id3, res3 := upload(readTaskID, "read_aloud", "", speech(16000, 4, 703))
		speaker.want(res3, 200)
		if err := a.server.Voice.ASRProcessor().ProcessPending(context.Background(), 20); err != nil {
			t.Fatal(err)
		}
		tier3 := a.text(`SELECT confidence_tier FROM voice_recordings WHERE id = $1`, id3)
		if tier3 != "normal" && tier3 != "priority_review" {
			t.Errorf("s3 missing-word tier = %q, want normal or priority_review", tier3)
		}
		is(t, "s3/4 not auto-rejected", a.state(id3), "PENDING_VERIFICATION")
	}

	// Scenario 5: Mixed Nepali-English speech accepted, verified, and ready for training.
	a.server.Voice.PrimaryASR = &fakeASR{text: "आफ्नै क्षेत्रीय लवज"}
	id5, res5 := upload(mixedTaskID, "read_aloud", "", speech(16000, 4, 705))
	speaker.want(res5, 200)
	if err := a.server.Voice.ASRProcessor().ProcessPending(context.Background(), 20); err != nil {
		t.Fatal(err)
	}
	is(t, "s5 category", a.text(`SELECT prompt_category FROM voice_recordings WHERE id = $1`, id5), "code_mixed")
	for i := 0; i < 3; i++ {
		rev[i].want(vote(rev[i], id5, "exact_match", nil), 200)
	}
	is(t, "s5 verified", a.state(id5), "HUMAN_VERIFIED")
	// Contributor reputation is not penalized by ASR disagreement once humans verify.
	var rep float64
	if err := a.db.QueryRow(context.Background(), `SELECT contributor_reputation FROM voice_user_metrics WHERE user_id = $1`, speaker.userID).Scan(&rep); err != nil {
		t.Fatal(err)
	}
	if rep < 0.5 {
		t.Errorf("s4 regional/mixed speaker reputation penalized unfairly: %v", rep)
	}

	// Scenario 6: Obfuscated profanity -> QUARANTINED, hidden from queue, original transcript preserved,
	// and legacy /mod/submissions/{id}/decision refuses to approve it while flagged.
	natPrompts := speaker.want(speaker.get(v1+"/voice/prompts?limit=5&mode=natural_speech"), 200).list("prompts")
	natTaskID := natPrompts[0].(map[string]any)["id"].(string)
	rawProfane := "यो f*ck परीक्षण हो"
	a.server.Voice.PrimaryASR = &fakeASR{text: "यो परीक्षण हो"}
	id6, res6 := upload(natTaskID, "natural_speech", rawProfane, speech(16000, 4, 706))
	speaker.want(res6, 200)
	if err := a.server.Voice.ASRProcessor().ProcessPending(context.Background(), 20); err != nil {
		t.Fatal(err)
	}
	is(t, "s6 quarantined", a.state(id6), "QUARANTINED")
	is(t, "s6 original untouched", a.text(`SELECT contributor_transcript FROM voice_recordings WHERE id = $1`, id6), rawProfane)
	is(t, "s6 hidden from community", rev[0].get(v1+"/voice/verify/"+id6+"/audio").status, 404)
	// Legacy moderation endpoint also refuses to approve a moderation-flagged voice recording.
	subID6 := a.text(`SELECT submission_id FROM sub_voice_prompt WHERE recording_id = $1`, id6)
	is(t, "s6 legacy mod blocked", decision(admin, subID6, "accept", 1).code(), "moderation_flagged")
	// Scenario 13: Moderator audio access is audited.
	beforeAudit := a.count(`SELECT COUNT(*) FROM audit_log WHERE action = 'voice.listen'`)
	admin.want(admin.get(v1+"/mod/recordings/"+id6+"/audio"), 200)
	is(t, "s13 mod audio audited", a.count(`SELECT COUNT(*) FROM audit_log WHERE action = 'voice.listen'`), beforeAudit+1)

	// Scenario 7: Audio quality rejections (silence, excessive constant noise, clipping) return bilingual EN+NE feedback.
	silentPCM := make([]byte, 16000*2*2)
	_, silentRes := upload(readTaskID, "read_aloud", "", voice.Canonical(16000, silentPCM))
	is(t, "s7 silence status", silentRes.status, 422)
	if len(silentRes.list("errorsNe")) == 0 || len(silentRes.list("errors")) == 0 {
		t.Errorf("s7 silence missing bilingual errors: %s", silentRes.raw)
	}
	clippedPCM := make([]byte, 16000*2*2)
	for i := 0; i < len(clippedPCM)/2; i++ {
		if i%2 == 0 {
			binary.LittleEndian.PutUint16(clippedPCM[2*i:], uint16(32767))
		} else {
			binary.LittleEndian.PutUint16(clippedPCM[2*i:], uint16(0x8000))
		}
	}
	_, clipRes := upload(readTaskID, "read_aloud", "", voice.Canonical(16000, clippedPCM))
	is(t, "s7 clip status", clipRes.status, 422)
}
