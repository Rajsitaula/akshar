package server_test

import (
	"encoding/json"
	"slices"
	"strings"
	"testing"
)

// TestSnapshotCarriesEveryModeAndTheVoiceManifest accepts one submission of each of the eight
// modes and checks that the frozen dataset holds them all, with what Shrota needs for audio and
// nothing that names the contributor.
func TestSnapshotCarriesEveryModeAndTheVoiceManifest(t *testing.T) {
	a := newApp(t)
	admin := a.staff("admin@example.org", "admin")
	author := a.signIn("speaker@example.org")

	text := map[string]map[string]any{
		"transliteration":         {"roman": "pani", "devanagari": "पानी"},
		"reverse_transliteration": {"devanagari": "आमा", "roman": "aama"},
		"translation":             {"sourceLang": "en", "sourceText": "The road is long", "targetText": "बाटो लामो छ"},
		"word_correction":         {"observed": "पानि", "corrected": "पानी"},
		"best_suggestion":         {"input": "ghar", "offered": []string{"घर", "घार"}, "chosen": "घर"},
		"sentence_improvement":    {"original": "म घर जान्छ", "improved": "म घर जान्छु"},
		"vocabulary_verify":       {"word": "आँगन", "verdict": "valid"},
	}
	for mode, payload := range text {
		r := author.want(author.post("/api/v1/lab/submissions", submission(mode, payload)), 201)
		admin.want(decision(admin, r.str("submission", "id"), "accept", 1), 200)
	}

	// A Romanized voice prompt: the Nepali reference is what is spoken.
	var taskID, shown, reference string
	for _, p := range author.want(author.get("/api/v1/voice/prompts?limit=50"), 200).list("prompts") {
		prompt := p.(map[string]any)
		data := prompt["payload"].(map[string]any)
		if data["kind"] == "romanized" {
			taskID = prompt["id"].(string)
			shown, _ = data["text"].(string)
			reference, _ = data["reference"].(string)
			break
		}
	}
	if taskID == "" || reference == "" {
		t.Fatal("no Romanized voice prompt with a reference was offered")
	}
	consent := author.want(author.get("/api/v1/voice/consent"), 200)
	made := author.want(author.post("/api/v1/voice/recordings", map[string]any{
		"taskId": taskID,
		"consent": map[string]any{"versionId": consent.str("consent", "versionId"), "locale": "en",
			"store": true, "trainingEval": true, "adultConfirmed": true},
	}), 201)
	recordingID := made.str("recording", "id")
	done := author.want(author.send(request{method: "PUT", path: "/api/v1/voice/recordings/" + recordingID + "/audio",
		contentType: "audio/wav", body: tone(16000, 2)}), 200)
	voiceID := done.str("submissionId")

	// The split and the held-out exclusion follow the Nepali that was spoken.
	spokenKey := a.text(`SELECT group_key FROM lab_submissions WHERE id = $1`, voiceID)
	if strings.ContainsAny(spokenKey, "abcdefghijklmnopqrstuvwxyz") {
		t.Fatalf("group key follows the Romanized text: %q", spokenKey)
	}
	queue := admin.want(admin.get("/api/v1/mod/queue?mode=voice_prompt"), 200)
	if !strings.Contains(string(queue.raw), reference) {
		t.Fatalf("the moderator cannot see what should have been said: %s", queue.raw)
	}
	admin.want(decision(admin, voiceID, "accept", 1), 200)

	modes := []string{"voice_prompt"}
	for mode := range text {
		modes = append(modes, mode)
	}
	slices.Sort(modes)
	snapshot := admin.want(admin.post("/api/v1/admin/snapshots", map[string]any{"name": "engines", "modes": modes}), 201)
	if snapshot.num("snapshot", "manifest", "itemCount") != 8 {
		t.Fatalf("snapshot: %s", snapshot.raw)
	}
	data := admin.want(admin.get("/api/v1/admin/snapshots/"+snapshot.str("snapshot", "id")+"/download?part=data"), 200)
	for _, private := range []string{author.userID, "speaker@example.org", "storage", "wrapped"} {
		if strings.Contains(string(data.raw), private) {
			t.Errorf("the dataset names %q", private)
		}
	}
	seen := map[string]bool{}
	for _, line := range strings.Split(strings.TrimSpace(string(data.raw)), "\n") {
		var item map[string]any
		if err := json.Unmarshal([]byte(line), &item); err != nil {
			t.Fatal(err)
		}
		payload, ok := item["payload"].(map[string]any)
		if !ok {
			payload = item
		}
		mode, _ := payload["mode"].(string)
		seen[mode] = true
		if mode != "voice_prompt" {
			continue
		}
		voice := payload["data"].(map[string]any)
		want := map[string]any{"recordingId": recordingID, "promptText": shown, "promptKind": "romanized",
			"transcript": reference, "language": "ne", "sampleRate": float64(16000), "durationMs": float64(2000),
			"audioPath": "/api/v1/mod/recordings/" + recordingID + "/audio", "allowPublicDataset": false}
		for key, value := range want {
			if voice[key] != value {
				t.Errorf("voice %s = %v, want %v", key, voice[key], value)
			}
		}
		if voice["pcmSha256"] == "" || voice["speaker"] == "" || voice["consentVersion"] == "" {
			t.Errorf("voice manifest is incomplete: %v", voice)
		}
	}
	for _, mode := range modes {
		if !seen[mode] {
			t.Errorf("mode %s is missing from the dataset: %s", mode, data.raw)
		}
	}
}

// TestVoiceTaskKinds checks what an administrator may publish as a voice prompt.
func TestVoiceTaskKinds(t *testing.T) {
	a := newApp(t)
	admin := a.staff("admin@example.org", "admin")
	task := func(key string, payload map[string]any) reply {
		return admin.post("/api/v1/admin/tasks", map[string]any{
			"taskKey": key, "mode": "voice_prompt", "payload": payload, "sourceId": "akshar-starter"})
	}
	with := func(extra map[string]any) map[string]any {
		payload := map[string]any{"text": "namaste sabai lai", "minSeconds": 1, "maxSeconds": 10}
		for key, value := range extra {
			payload[key] = value
		}
		return payload
	}
	made := admin.want(task("voice-ok", with(map[string]any{"kind": "romanized", "reference": "नमस्ते सबैलाई"})), 201)
	if got := a.text(`SELECT payload->>'reference' FROM lab_tasks WHERE id = $1`, made.str("task", "id")); got != "नमस्ते सबैलाई" {
		t.Fatalf("stored reference: %q", got)
	}
	admin.want(task("voice-kind", with(map[string]any{"kind": "singing"})), 400)
	admin.want(task("voice-none", with(map[string]any{"kind": "romanized"})), 400)
	admin.want(task("voice-latin", with(map[string]any{"kind": "romanized", "reference": "namaste"})), 400)
	admin.want(task("voice-extra", with(map[string]any{"kind": "english", "reference": "नमस्ते"})), 400)
}
