package server_test

import (
	"context"
	"encoding/json"
	"io/fs"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/Rajsitaula/akshar/website/api/internal/config"
	"github.com/Rajsitaula/akshar/website/api/internal/server"
	"github.com/Rajsitaula/akshar/website/api/internal/voice"
)

const zeroID = "00000000-0000-0000-0000-000000000000"

func TestHealthFeaturesAndUnknownRoutes(t *testing.T) {
	a := newApp(t)
	b := a.browser()
	for _, path := range []string{"/healthz", "/readyz", "/api/v1/health"} {
		b.want(b.get(path), 200)
	}
	f := b.want(b.get("/api/v1/features"), 200)
	if f.at("accounts") != true || f.at("signIn", "email") != true || f.at("signIn", "google") != false {
		t.Fatalf("features: %s", f.raw)
	}
	// Collection stays closed until somebody can moderate it.
	if f.at("voice", "collection") != false {
		t.Fatalf("voice open without a moderator: %s", f.raw)
	}
	a.staff("mod@example.org", "moderator")
	if f := b.get("/api/v1/features"); f.at("voice", "collection") != true {
		t.Fatalf("voice should be open: %s", f.raw)
	}
	r := b.want(b.get("/api/v1/nothing"), 404)
	if r.at("ok") != false {
		t.Fatalf("not a JSON error: %s", r.raw)
	}
}

func TestEveryProtectedRouteRefusesTheWrongCaller(t *testing.T) {
	a := newApp(t)
	anonymous := a.browser()
	user := a.signIn("user@example.org")
	moderator := a.staff("mod@example.org", "moderator")

	covered := map[server.Level]int{}
	for _, route := range a.server.Routes() {
		if route.Level == server.Anyone {
			continue
		}
		covered[route.Level]++
		path := strings.ReplaceAll(route.Path, "{id}", zeroID)
		try := func(b *browser) reply {
			if route.Method == "GET" {
				return b.get(path)
			}
			contentType := "application/json"
			if strings.HasSuffix(path, "/audio") {
				contentType = "audio/wav"
			}
			return b.send(request{method: route.Method, path: path, contentType: contentType, body: []byte("{}")})
		}
		name := route.Method + " " + route.Path
		if r := try(anonymous); r.status != 401 {
			t.Errorf("%s anonymous: %d %s", name, r.status, r.raw)
		}
		if route.Level >= server.Moderator {
			if r := try(user); r.status != 403 {
				t.Errorf("%s plain user: %d %s", name, r.status, r.raw)
			}
		}
		if route.Level == server.Admin {
			if r := try(moderator); r.status != 403 {
				t.Errorf("%s moderator: %d %s", name, r.status, r.raw)
			}
		}
	}
	for _, level := range []server.Level{server.User, server.Recent, server.Moderator, server.Admin} {
		if covered[level] == 0 {
			t.Errorf("no route at level %d", level)
		}
	}

	// A sign-in older than ten minutes cannot export or delete.
	a.exec(`UPDATE sessions SET last_auth_at = NOW() - INTERVAL '1 hour' WHERE user_id = $1`, user.userID)
	for _, r := range []reply{user.get("/api/v1/me/export"), user.post("/api/v1/me/deletion", nil)} {
		if r.status != 403 || !strings.Contains(string(r.raw), "recent_sign_in_required") {
			t.Errorf("stale sign-in: %d %s", r.status, r.raw)
		}
	}
}

func TestCrossOriginAndCSRF(t *testing.T) {
	a := newApp(t)
	user := a.signIn("user@example.org")
	patch := func(header map[string]string, contentType string) reply {
		return user.send(request{method: "PATCH", path: "/api/v1/me", contentType: contentType,
			body: []byte(`{"locale":"ne"}`), header: header})
	}
	cases := []struct {
		name   string
		header map[string]string
		status int
	}{
		{"other origin, no fetch metadata", map[string]string{"Origin": "https://evil.example", "Sec-Fetch-Site": ""}, 403},
		{"cross site", map[string]string{"Origin": "https://evil.example", "Sec-Fetch-Site": "cross-site"}, 403},
		{"cross site, no origin", map[string]string{"Origin": "", "Sec-Fetch-Site": "cross-site"}, 403},
		{"same site, other host", map[string]string{"Sec-Fetch-Site": "same-site", "Origin": "https://evil.example"}, 403},
		{"no token", map[string]string{"X-CSRF-Token": ""}, 403},
		{"wrong token", map[string]string{"X-CSRF-Token": "nope"}, 403},
		{"correct", nil, 200},
	}
	for _, c := range cases {
		if r := patch(c.header, "application/json"); r.status != c.status {
			t.Errorf("%s: %d, want %d: %s", c.name, r.status, c.status, r.raw)
		}
	}
	if r := patch(nil, "text/plain"); r.status != 415 {
		t.Errorf("form-style content type: %d %s", r.status, r.raw)
	}
	big := user.send(request{method: "PATCH", path: "/api/v1/me", contentType: "application/json",
		body: []byte(`{"displayName":"` + strings.Repeat("a", 8<<10) + `"}`)})
	if big.status != 413 {
		t.Errorf("oversized body: %d %s", big.status, big.raw)
	}
}

func TestEmailSignInIsSingleUseAndLimited(t *testing.T) {
	a := newApp(t)
	b := a.browser()
	start := func(email string) reply { return b.post("/api/v1/auth/email/start", map[string]any{"email": email}) }
	b.want(start("Person@Example.org "), 202)
	a.server.Auth.Wait()
	message := a.mail.last["person@example.org"]
	_, token, _ := strings.Cut(message.Link, "#t=")

	// Only hashes are stored.
	if a.count(`SELECT COUNT(*) FROM auth_challenges WHERE encode(secret_hash, 'escape') = $1`, token) != 0 {
		t.Fatal("the raw token is stored")
	}
	wrong := "000000"
	if message.Code == wrong {
		wrong = "111111"
	}
	for range 5 {
		b.want(b.post("/api/v1/auth/email/verify", map[string]any{"email": "person@example.org", "code": wrong}), 400)
	}
	b.want(b.post("/api/v1/auth/email/verify", map[string]any{"email": "person@example.org", "code": message.Code}), 429)

	b.want(start("person@example.org"), 202)
	a.server.Auth.Wait()
	_, token, _ = strings.Cut(a.mail.last["person@example.org"].Link, "#t=")
	b.want(b.post("/api/v1/auth/email/verify", map[string]any{"token": token}), 200)
	b.session()
	first := b.cookies["akshar_session"]
	if first == "" {
		t.Fatalf("no development session cookie: %v", cookieNames(b))
	}
	if a.count(`SELECT COUNT(*) FROM sessions WHERE encode(token_hash, 'escape') = $1`, first) != 0 {
		t.Fatal("the raw session token is stored")
	}
	b.want(a.browser().post("/api/v1/auth/email/verify", map[string]any{"token": token}), 400)

	b.want(start("person@example.org"), 202)
	b.want(start("person@example.org"), 429)
	if a.count(`SELECT COUNT(*) FROM users`) != 1 {
		t.Fatal("more than one account")
	}

	b.want(b.post("/api/v1/auth/logout", nil), 200)
	b.cookies["akshar_session"] = first
	if r := b.get("/api/v1/auth/session"); r.at("user") != nil {
		t.Fatalf("a revoked token still works: %s", r.raw)
	}
}

func TestAnonymousWritesFailClosedWithoutTurnstile(t *testing.T) {
	a := newApp(t, env("AKSHAR_PUBLIC_ORIGIN", "https://akshar.example"), env("AKSHAR_SMTP_HOST", "localhost"),
		env("AKSHAR_SMTP_FROM", "no-reply@akshar.example"), env("AKSHAR_TURNSTILE_SITE_KEY", ""))
	req := httptest.NewRequest("POST", "/api/v1/auth/email/start", strings.NewReader(`{"email":"a@example.org"}`))
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Origin", "https://akshar.example")
	rec := httptest.NewRecorder()
	a.handler.ServeHTTP(rec, req)
	// Without a Turnstile secret an anonymous write is refused outside development.
	if rec.Code < 400 {
		t.Fatalf("anonymous write without a verifier: %d %s", rec.Code, rec.Body)
	}
}

func TestOAuthLinkingNeverDuplicatesAnAccount(t *testing.T) {
	email := "octo@example.org"
	verified := true
	fake := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		switch r.URL.Path {
		case "/token":
			_ = r.ParseForm()
			if r.Form.Get("code_verifier") == "" {
				http.Error(w, "no PKCE verifier", 400)
				return
			}
			_, _ = w.Write([]byte(`{"access_token":"t","token_type":"bearer"}`))
		case "/user":
			_, _ = w.Write([]byte(`{"id":4242,"name":"Octo"}`))
		case "/user/emails":
			_ = json.NewEncoder(w).Encode([]map[string]any{{"email": email, "primary": true, "verified": verified}})
		}
	}))
	defer fake.Close()
	a := newApp(t, env("GITHUB_OAUTH_CLIENT_ID", "id"), env("GITHUB_OAUTH_CLIENT_SECRET", "secret"))
	providers := a.server.Auth.OAuth
	providers.GitHubAuthURL, providers.GitHubTokenURL, providers.GitHubAPI = fake.URL+"/authorize", fake.URL+"/token", fake.URL

	flow := func(b *browser, query string) (location string) {
		start := b.want(b.get("/api/v1/auth/github/start"+query), 303)
		to, err := url.Parse(start.header.Get("Location"))
		if err != nil || to.Query().Get("code_challenge_method") != "S256" {
			t.Fatalf("redirect without PKCE: %v %v", to, err)
		}
		done := b.want(b.get("/api/v1/auth/github/callback?code=c&state="+url.QueryEscape(to.Query().Get("state"))), 303)
		return done.header.Get("Location")
	}

	// A callback without this browser's state cookie signs nobody in.
	stranger := a.browser()
	r := stranger.want(stranger.get("/api/v1/auth/github/callback?code=c&state=forged"), 303)
	if !strings.Contains(r.header.Get("Location"), "auth=expired") {
		t.Fatal(r.header.Get("Location"))
	}

	owner := a.signIn(email)
	// The address already has an account: no second one, and no silent link.
	other := a.browser()
	if to := flow(other, ""); !strings.Contains(to, "auth=link_required") {
		t.Fatalf("expected link_required, got %s", to)
	}
	if other.get("/api/v1/auth/session").at("user") != nil {
		t.Fatal("signed in without linking")
	}
	// Signed in, the same method links to the same account.
	if to := flow(owner, "?link=1&returnTo=/account"); to != "/account" {
		t.Fatalf("link: %s", to)
	}
	owner.session()
	if a.count(`SELECT COUNT(*) FROM users`) != 1 || a.count(`SELECT COUNT(*) FROM auth_identities WHERE user_id = $1`, owner.userID) != 2 {
		t.Fatal("linking created a duplicate or lost an identity")
	}
	again := a.browser()
	if to := flow(again, "?returnTo=//evil.example"); to != "/" {
		t.Fatalf("open redirect or failure: %s", to)
	}
	again.session()
	if again.userID != owner.userID {
		t.Fatal("GitHub sign-in reached another account")
	}

	// An unverified address is refused.
	verified, email = false, "new@example.org"
	a.exec(`DELETE FROM auth_identities WHERE provider = 'github'`)
	if to := flow(a.browser(), ""); !strings.Contains(to, "auth=email_unverified") {
		t.Fatalf("unverified: %s", to)
	}
}

func submission(mode string, payload map[string]any) map[string]any {
	return map[string]any{"mode": mode, "payload": payload, "cc0Consent": true, "consentTextVersion": "cc0-v1"}
}

func translit(roman, devanagari string) map[string]any {
	return submission("transliteration", map[string]any{"roman": roman, "devanagari": devanagari})
}

func balances(b *browser) (pending, verified int) {
	b.app.t.Helper()
	r := b.want(b.get("/api/v1/me/points"), 200)
	return r.num("balances", "pending"), r.num("balances", "verified")
}

func decision(m *browser, id, what string, revision int) reply {
	return m.post("/api/v1/mod/submissions/"+id+"/decision",
		map[string]any{"decision": what, "revision": revision, "reason": "checked by a person"})
}

func TestSubmissionReviewModerationAndPoints(t *testing.T) {
	a := newApp(t)
	author := a.signIn("author@example.org")
	a.backdate(author.userID)
	moderator := a.staff("mod@example.org", "moderator")

	// All eight seeded modes are served; voice prompts never through the text list.
	tasks := author.want(author.get("/api/v1/lab/tasks?mode=translation"), 200)
	if len(tasks.list("tasks")) == 0 {
		t.Fatalf("no seeded tasks: %s", tasks.raw)
	}

	bad := translit("phone", "मेरो नम्बर 9812345678 हो")
	author.want(author.post("/api/v1/lab/submissions", bad), 422)
	noConsent := translit("ghar", "घर")
	noConsent["cc0Consent"] = false
	author.want(author.post("/api/v1/lab/submissions", noConsent), 400)

	created := author.want(author.post("/api/v1/lab/submissions", translit("kitab", "किताब")), 201)
	id := created.str("submission", "id")
	if created.num("pointsPending") != 5 {
		t.Fatalf("pending points: %s", created.raw)
	}
	author.want(author.post("/api/v1/lab/submissions", translit("kitab", "किताब")), 409)
	if p, v := balances(author); p != 5 || v != 0 {
		t.Fatalf("balances %d %d", p, v)
	}
	author.want(author.post("/api/v1/lab/submissions/"+id+"/reviews", map[string]any{"verdict": "agree"}), 403)

	// The queue shows the answer without its author.
	reviewer := a.signIn("reviewer@example.org")
	queue := reviewer.want(reviewer.get("/api/v1/lab/review-queue"), 200)
	if queue.str("items", 0, "id") != id || strings.Contains(string(queue.raw), author.userID) {
		t.Fatalf("queue: %s", queue.raw)
	}
	reviewer.want(reviewer.post("/api/v1/lab/submissions/"+id+"/reviews", map[string]any{"verdict": "agree"}), 201)
	reviewer.want(reviewer.post("/api/v1/lab/submissions/"+id+"/reviews", map[string]any{"verdict": "agree"}), 409)
	for range 2 {
		anonymous := a.browser()
		anonymous.want(anonymous.post("/api/v1/lab/submissions/"+id+"/reviews", map[string]any{"verdict": "agree"}), 201)
	}
	if status := a.text(`SELECT status FROM lab_submissions WHERE id = $1`, id); status != "validated" {
		t.Fatalf("status after agreement: %s", status)
	}

	stale := decision(moderator, id, "accept", 9)
	moderator.want(stale, 409)
	moderator.want(decision(moderator, id, "accept", 1), 200)
	p, v := balances(author)
	if p != 0 || v != 5 {
		t.Fatalf("after accept: pending %d verified %d", p, v)
	}
	if _, v := balances(reviewer); v != 1 {
		t.Fatalf("reviewer point: %d", v)
	}
	mine := author.want(author.get("/api/v1/me/points"), 200)
	if !strings.Contains(string(mine.raw), "submission_accepted") {
		t.Fatalf("ledger: %s", mine.raw)
	}

	// Reopening reverses by a new row; the ledger cannot be edited.
	moderator.want(decision(moderator, id, "reopen", 1), 200)
	if _, v := balances(author); v != 0 {
		t.Fatalf("not reversed: %d", v)
	}
	for _, statement := range []string{
		`UPDATE points_ledger SET delta = 100`, `DELETE FROM points_ledger`,
		`DELETE FROM lab_moderation_events`, `UPDATE lab_reviews SET verdict = 'disagree'`,
		`UPDATE lab_submissions SET status = 'appealed' WHERE status = 'moderated'`,
	} {
		if _, err := a.db.Exec(context.Background(), statement); err == nil {
			t.Errorf("the database accepted: %s", statement)
		}
	}
	moderator.want(decision(moderator, id, "reject", 2), 200)

	// One appeal, decided again.
	author.want(author.post("/api/v1/me/submissions/"+id+"/appeal", map[string]any{"statement": "यो सही छ"}), 200)
	author.want(author.post("/api/v1/me/submissions/"+id+"/appeal", nil), 409)
	second := a.staff("mod2@example.org", "moderator")
	revision := a.count(`SELECT revision FROM lab_submissions WHERE id = $1`, id)
	moderator.want(decision(moderator, id, "accept", revision), 409)
	second.want(decision(second, id, "accept", revision), 200)

	// Nobody decides their own entry, in the handler or in the database.
	own := moderator.want(moderator.post("/api/v1/lab/submissions", translit("phul", "फूल")), 201)
	ownID := own.str("submission", "id")
	moderator.want(decision(moderator, ownID, "accept", 1), 403)
	if _, err := a.db.Exec(context.Background(), `INSERT INTO lab_moderation_events
		(submission_id, actor_kind, actor_user_id, to_status) VALUES ($1, 'moderator', $2, 'accepted')`,
		ownID, moderator.userID); err == nil {
		t.Error("the database let a moderator decide their own entry")
	}

	// The queue gives a moderator's own entry to the others and only says that it waits.
	for _, query := range []string{"", "?status=pending", "?mode=transliteration"} {
		if mine := moderator.want(moderator.get("/api/v1/mod/queue"+query), 200); strings.Contains(string(mine.raw), ownID) {
			t.Errorf("queue%s offers the moderator their own entry", query)
		} else if mine.num("ownWaiting") != 1 {
			t.Errorf("queue%s: own entries waiting: %s", query, mine.raw)
		}
	}
	if others := second.want(second.get("/api/v1/mod/queue"), 200); !strings.Contains(string(others.raw), ownID) {
		t.Error("the other moderator does not get the entry")
	} else if others.num("ownWaiting") != 0 {
		t.Errorf("the other moderator has no own entries: %s", others.raw)
	}
	moderator.want(moderator.get("/api/v1/mod/submissions/"+id), 200)

	// Withdrawal takes back the points.
	author.want(author.post("/api/v1/me/submissions/"+id+"/withdraw", nil), 200)
	if p, v := balances(author); p != 0 || v != 0 {
		t.Fatalf("after withdraw: %d %d", p, v)
	}
	author.want(author.get("/api/v1/me/submissions"), 200)
}

func TestAnonymousSubmission(t *testing.T) {
	a := newApp(t)
	anonymous := a.browser()
	r := anonymous.want(anonymous.post("/api/v1/lab/submissions", translit("ban", "वन")), 201)
	if r.num("pointsPending") != 0 {
		t.Fatalf("anonymous points: %s", r.raw)
	}
	anonymous.want(anonymous.post("/api/v1/lab/submissions", translit("ban", "वन")), 409)
	other := a.browser()
	if merged := other.want(other.post("/api/v1/lab/submissions", translit("ban", "वन")), 200); merged.at("merged") != true {
		t.Fatalf("not merged: %s", merged.raw)
	}
	if a.count(`SELECT COUNT(*) FROM lab_submissions WHERE anon_fingerprint LIKE '%203.0.113%'`) != 0 {
		t.Fatal("an address is stored")
	}
}

func TestEveryTextModeAndReports(t *testing.T) {
	a := newApp(t)
	author := a.signIn("author@example.org")
	payloads := map[string]map[string]any{
		"transliteration":         {"roman": "pani", "devanagari": "पानी"},
		"reverse_transliteration": {"devanagari": "आमा", "roman": "aama"},
		"translation":             {"sourceLang": "en", "sourceText": "The road is long", "targetText": "बाटो लामो छ"},
		"word_correction":         {"observed": "पानि", "corrected": "पानी"},
		"best_suggestion":         {"input": "ghar", "offered": []string{"घर", "घार"}, "chosen": "घर"},
		"sentence_improvement":    {"original": "म घर जान्छ", "improved": "म घर जान्छु", "categories": []string{"grammar"}},
		"vocabulary_verify":       {"word": "आँगन", "verdict": "valid"},
	}
	var ids []string
	for mode, payload := range payloads {
		r := author.want(author.post("/api/v1/lab/submissions", submission(mode, payload)), 201)
		ids = append(ids, r.str("submission", "id"))
	}
	queue := a.browser().get("/api/v1/lab/review-queue?limit=20")
	if len(queue.list("items")) != len(payloads) {
		t.Fatalf("queue: %s", queue.raw)
	}
	for _, item := range queue.list("items") {
		if item.(map[string]any)["payload"] == nil {
			t.Fatalf("missing payload: %v", item)
		}
	}
	// A report of personal data hides the entry from the public at once.
	reporter := a.browser()
	reporter.want(reporter.post("/api/v1/lab/submissions/"+ids[0]+"/reports", map[string]any{"reason": "pii"}), 201)
	if left := a.browser().get("/api/v1/lab/review-queue?limit=20"); len(left.list("items")) != len(payloads)-1 {
		t.Fatalf("reported entry still public: %s", left.raw)
	}
}

func tone(rate int, seconds float64) []byte { return speech(rate, seconds, 1) }

func files(t *testing.T, dir string) []string {
	t.Helper()
	var out []string
	_ = filepath.WalkDir(dir, func(path string, d fs.DirEntry, err error) error {
		if err == nil && strings.HasSuffix(path, ".wav.enc") {
			out = append(out, path)
		}
		return nil
	})
	return out
}

// record consents to a prompt and uploads audio, returning the upload reply and recording id.
func record(b *browser, attribution bool, audio []byte) (reply, string) {
	b.app.t.Helper()
	prompts := b.want(b.get("/api/v1/voice/prompts"), 200)
	consent := b.want(b.get("/api/v1/voice/consent?locale=ne"), 200)
	made := b.want(b.post("/api/v1/voice/recordings", map[string]any{
		"taskId": prompts.str("prompts", 0, "id"),
		"consent": map[string]any{
			"versionId": consent.str("consent", "versionId"), "locale": "ne", "store": true,
			"trainingEval": true, "publicDataset": false, "attribution": attribution, "adultConfirmed": true,
		},
	}), 201)
	id := made.str("recording", "id")
	return b.send(request{method: "PUT", path: "/api/v1/voice/recordings/" + id + "/audio", contentType: "audio/wav", body: audio}), id
}

func TestVoiceConsentUploadEncryptionAndDeletion(t *testing.T) {
	a := newApp(t, env("AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED", "signed-in"))
	moderator := a.staff("mod@example.org", "moderator")
	speaker := a.signIn("speaker@example.org")

	guest := a.browser()
	features := guest.want(guest.get("/api/v1/features"), 200)
	if features.at("voice", "collection") != true || features.at("voice", "guestCollection") != false {
		t.Fatal("wrong signed-in voice flags")
	}
	guest.want(guest.get("/api/v1/voice/prompts"), 401)
	guest.want(guest.post("/api/v1/voice/recordings", map[string]any{}), 401)
	guest.want(guest.send(request{method: "PUT", path: "/api/v1/voice/recordings/" + zeroID + "/audio", contentType: "audio/wav", body: tone(16000, 1)}), 401)
	// Every required box, and nothing else, opens an upload.
	prompts := speaker.want(speaker.get("/api/v1/voice/prompts"), 200)
	consent := speaker.want(speaker.get("/api/v1/voice/consent"), 200)
	speaker.want(speaker.post("/api/v1/voice/recordings", map[string]any{
		"taskId":  prompts.str("prompts", 0, "id"),
		"consent": map[string]any{"versionId": consent.str("consent", "versionId"), "locale": "en", "store": true, "trainingEval": true},
	}), 400)

	for _, field := range []string{"trainingEval", "store", "versionId"} {
		c := map[string]any{"versionId": consent.str("consent", "versionId"), "locale": "en", "store": true, "trainingEval": true, "adultConfirmed": true}
		if field == "versionId" {
			c[field] = "stale-version"
		} else {
			c[field] = false
		}
		x := speaker.post("/api/v1/voice/recordings", map[string]any{"taskId": prompts.str("prompts", 0, "id"), "consent": c})
		if x.status != 400 && x.status != 409 {
			t.Fatalf("invalid consent %s: %d", field, x.status)
		}
	}
	if a.count("SELECT COUNT(*) FROM voice_consents") != 0 {
		t.Fatal("stored invalid consent")
	}
	audio := tone(16000, 3)
	done, id := record(speaker, false, audio)
	speaker.want(done, 200)
	submissionID := done.str("submissionId")

	stored := files(t, a.voice)
	if len(stored) != 1 {
		t.Fatalf("files: %v", stored)
	}
	raw, err := os.ReadFile(stored[0])
	if err != nil || strings.Contains(string(raw), "WAVE") {
		t.Fatal("plaintext audio on disk", err)
	}
	if a.count(`SELECT COUNT(*) FROM voice_recordings WHERE octet_length(wrapped_key) > 128`) != 0 ||
		a.count(`SELECT COUNT(*) FROM information_schema.columns WHERE table_name = 'voice_recordings'
			AND data_type = 'bytea' AND column_name NOT IN ('wrapped_key', 'original_wrapped_key')`) != 0 {
		t.Fatal("audio may be in the database")
	}
	mine := speaker.want(speaker.get("/api/v1/me/recordings/"+id+"/audio"), 200)
	if string(mine.raw) != string(audio) || mine.header.Get("Content-Type") != "audio/wav" {
		t.Fatal("download differs")
	}
	listen := moderator.want(moderator.get("/api/v1/mod/recordings/"+id+"/audio"), 200)
	if len(listen.raw) != len(audio) || a.count(`SELECT COUNT(*) FROM audit_log WHERE action = 'voice.listen'`) != 1 {
		t.Fatal("moderator listen not audited")
	}
	stranger := a.signIn("other@example.org")
	stranger.want(stranger.get("/api/v1/me/recordings/"+id+"/audio"), 404)
	stranger.want(stranger.call("DELETE", "/api/v1/me/recordings/"+id, nil), 404)

	again, _ := record(speaker, false, audio)
	speaker.want(again, 409)
	silent, _ := record(speaker, false, voice.Canonical(16000, make([]byte, 64000)))
	speaker.want(silent, 422)
	if len(files(t, a.voice)) != 1 {
		t.Fatal("a refused upload left a file")
	}

	speaker.want(speaker.post("/api/v1/me/voice/withdrawals", map[string]any{"kind": "withdraw_public"}), 200)
	speaker.want(speaker.call("DELETE", "/api/v1/me/recordings/"+id, nil), 200)
	if len(files(t, a.voice)) != 0 {
		t.Fatal("the file survived deletion")
	}
	speaker.want(speaker.get("/api/v1/me/recordings/"+id+"/audio"), 404)
	if a.text(`SELECT status FROM lab_submissions WHERE id = $1`, submissionID) != "withdrawn" {
		t.Fatal("the submission was not withdrawn")
	}
	if a.count(`SELECT COUNT(*) FROM voice_recordings WHERE id = $1 AND wrapped_key IS NULL AND storage_key IS NULL`, id) != 1 {
		t.Fatal("the key survived")
	}
	if p, v := balances(speaker); p != 0 || v != 0 {
		t.Fatalf("points after deletion: %d %d", p, v)
	}
}

func TestVoiceCollectionClosedByDefault(t *testing.T) {
	a := newApp(t, env("AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED", ""))
	a.staff("mod@example.org", "moderator")
	user := a.signIn("user@example.org")
	user.want(user.get("/api/v1/voice/prompts"), 403)
	user.want(user.post("/api/v1/voice/recordings", map[string]any{"taskId": zeroID}), 403)
	user.want(user.send(request{method: "PUT", path: "/api/v1/voice/recordings/" + zeroID + "/audio",
		contentType: "audio/wav", body: tone(16000, 1)}), 403)
	// Listing and withdrawal never depend on the flag.
	user.want(user.get("/api/v1/me/recordings"), 200)
	user.want(user.post("/api/v1/me/voice/withdrawals", map[string]any{"kind": "withdraw_training"}), 200)

	withoutKey := newApp(t, env("AKSHAR_VOICE_MASTER_KEY", ""))
	withoutKey.staff("mod@example.org", "moderator")
	other := withoutKey.signIn("user@example.org")
	other.want(other.get("/api/v1/voice/prompts"), 403)
}

func TestSnapshotsAreReproducibleAndKeepHeldOutDataOut(t *testing.T) {
	a := newApp(t)
	author := a.signIn("author@example.org")
	admin := a.staff("admin@example.org", "admin")
	accept := func(roman, devanagari string) string {
		r := author.want(author.post("/api/v1/lab/submissions", translit(roman, devanagari)), 201)
		id := r.str("submission", "id")
		admin.want(decision(admin, id, "accept", 1), 200)
		return id
	}
	kept := accept("kalam", "कलम")
	held := accept("sagarmatha", "सगरमाथा")
	a.exec(`INSERT INTO eval_exclusions (group_key, reason) SELECT group_key, 'benchmark' FROM lab_submissions WHERE id = $1`, held)

	made := admin.want(admin.post("/api/v1/admin/snapshots",
		map[string]any{"name": "first", "modes": []string{"transliteration"}}), 201)
	id := made.str("snapshot", "id")
	if made.num("snapshot", "manifest", "itemCount") != 1 || made.num("snapshot", "heldOutExcluded") != 1 {
		t.Fatalf("snapshot: %s", made.raw)
	}
	one := admin.want(admin.get("/api/v1/admin/snapshots/"+id+"/download"), 200)
	two := admin.want(admin.get("/api/v1/admin/snapshots/"+id+"/download?part=data"), 200)
	if string(one.raw) != string(two.raw) || !strings.Contains(string(one.raw), kept) ||
		strings.Contains(string(one.raw), held) || strings.Contains(string(one.raw), author.userID) {
		t.Fatalf("download: %s", one.raw)
	}
	manifest := admin.want(admin.get("/api/v1/admin/snapshots/"+id+"/download?part=manifest"), 200)
	if !strings.Contains(string(manifest.raw), made.str("snapshot", "manifest", "itemsSha256")) {
		t.Fatalf("manifest differs from the sealed one: %s", manifest.raw)
	}
	for _, statement := range []string{
		`UPDATE dataset_snapshots SET item_count = 9`, `DELETE FROM dataset_snapshot_items`,
		`UPDATE lab_split_assignments SET split = 'test'`,
	} {
		if _, err := a.db.Exec(context.Background(), statement); err == nil {
			t.Errorf("sealed data accepted: %s", statement)
		}
	}
	admin.want(admin.get("/api/v1/admin/snapshots"), 200)
}

func TestTasksAndRoles(t *testing.T) {
	a := newApp(t)
	admin := a.staff("admin@example.org", "admin")
	user := a.signIn("user@example.org")

	draft := admin.want(admin.post("/api/v1/admin/tasks", map[string]any{
		"taskKey": "new-word", "mode": "vocabulary_verify", "payload": map[string]any{"word": "झरना"}, "sourceId": "akshar-starter",
	}), 201)
	id := draft.str("task", "id")
	admin.want(admin.post("/api/v1/admin/tasks/"+id+"/publish", nil), 200)
	admin.want(admin.post("/api/v1/admin/tasks/"+id+"/publish", nil), 409)
	admin.want(admin.post("/api/v1/admin/tasks/"+id+"/retire", nil), 200)

	admin.want(admin.call("PUT", "/api/v1/admin/users/"+user.userID+"/roles", map[string]any{"roles": []string{"moderator"}}), 200)
	if user.get("/api/v1/auth/session").at("user") != nil {
		t.Fatal("the session survived a role change")
	}
	admin.want(admin.call("PUT", "/api/v1/admin/users/"+admin.userID+"/roles", map[string]any{"roles": []string{}}), 409)
}

func TestProfileExportDeletionAndJobs(t *testing.T) {
	a := newApp(t)
	a.staff("mod@example.org", "moderator")
	user := a.signIn("leaving@example.org")
	other := a.signIn("staying@example.org")

	user.want(user.call("PATCH", "/api/v1/me", map[string]any{"leaderboardName": "हिमाल", "leaderboardOptIn": true}), 200)
	other.want(other.call("PATCH", "/api/v1/me", map[string]any{"leaderboardName": "हिमाल", "leaderboardOptIn": true}), 409)
	board := a.browser().get("/api/v1/leaderboard?period=30d")
	if board.status != 200 || strings.Contains(string(board.raw), "leaving@example.org") {
		t.Fatalf("leaderboard: %s", board.raw)
	}
	a.browser().want(a.browser().get("/api/v1/daily-challenges"), 200)
	user.want(user.get("/api/v1/me/identities"), 200)
	sessions := user.want(user.get("/api/v1/me/sessions"), 200)
	if len(sessions.list("items")) != 1 {
		t.Fatalf("sessions: %s", sessions.raw)
	}
	identity := user.get("/api/v1/me/identities").str("items", 0, "id")
	user.want(user.call("DELETE", "/api/v1/me/identities/"+identity, nil), 409)

	created := user.want(user.post("/api/v1/lab/submissions", translit("nadi", "नदी")), 201)
	done, _ := record(user, true, tone(16000, 3))
	user.want(done, 200)

	export := user.want(user.get("/api/v1/me/export"), 200)
	for _, want := range []string{"leaving@example.org", "नदी", "pointsLedger", "voiceConsents", "/audio"} {
		if !strings.Contains(string(export.raw), want) {
			t.Errorf("export lacks %q", want)
		}
	}
	if strings.Contains(string(export.raw), "staying@example.org") || strings.Contains(string(export.raw), user.cookies["akshar_session"]) {
		t.Error("export holds another person's data or a secret")
	}

	user.want(user.post("/api/v1/me/deletion", map[string]any{"deleteRecordingsNow": false}), 202)
	back := a.signIn("leaving@example.org")
	back.want(back.post("/api/v1/lab/submissions", translit("tal", "ताल")), 403)
	back.want(back.call("DELETE", "/api/v1/me/deletion", nil), 200)
	back.want(back.post("/api/v1/me/deletion", nil), 202)

	a.exec(`UPDATE account_deletions SET execute_after = $1 WHERE cancelled_at IS NULL`, time.Now().Add(-time.Minute))
	if err := a.server.RunJobs(context.Background()); err != nil {
		t.Fatal(err)
	}
	if a.count(`SELECT COUNT(*) FROM users WHERE id = $1 AND status = 'deleted' AND primary_email IS NULL AND display_name IS NULL`, user.userID) != 1 {
		t.Fatal("not erased")
	}
	if a.count(`SELECT COUNT(*) FROM sub_transliteration WHERE submission_id = $1`, created.str("submission", "id")) != 0 {
		t.Fatal("never-accepted text survived")
	}
	if len(files(t, a.voice)) != 0 || a.count(`SELECT COUNT(*) FROM auth_identities WHERE user_id = $1`, user.userID) != 0 {
		t.Fatal("recordings or identities survived")
	}

	// A restore from an older backup brings the row back; the journal erases it again.
	a.exec(`UPDATE users SET status = 'active', primary_email = 'leaving@example.org' WHERE id = $1`, user.userID)
	if err := a.server.RunJobs(context.Background()); err != nil {
		t.Fatal(err)
	}
	if a.count(`SELECT COUNT(*) FROM users WHERE id = $1 AND status = 'deleted'`, user.userID) != 1 {
		t.Fatal("the deletion journal was not replayed")
	}
}

func TestUpgradeLeavesExistingRowsUntouched(t *testing.T) {
	databaseURL := database(t)
	migrate(t, databaseURL, func(name string) bool { return name < "004" })
	legacy := connect(t, databaseURL)
	legacy.exec(`INSERT INTO contributions (id, kind, romanized_input, devanagari_text, is_anonymous, cc0_consent, content_hash)
		VALUES ('c1', 'transliteration', 'ghar', 'घर', TRUE, TRUE, 'h1')`)
	before := legacy.text(`SELECT to_jsonb(c)::text FROM contributions c`)
	columns := `SELECT string_agg(table_name || '.' || column_name || ':' || data_type, ',' ORDER BY table_name, ordinal_position)
		FROM information_schema.columns WHERE table_schema = 'public' AND table_name = ANY($1)`
	var tables []string
	if err := legacy.conn.QueryRow(context.Background(), `SELECT array_agg(table_name::text) FROM information_schema.tables
		WHERE table_schema = 'public'`).Scan(&tables); err != nil {
		t.Fatal(err)
	}
	shape := legacy.text(columns, tables)

	migrate(t, databaseURL, func(name string) bool { return name >= "004" })
	if after := legacy.text(`SELECT to_jsonb(c)::text FROM contributions c`); after != before {
		t.Fatalf("row changed:\n%s\n%s", before, after)
	}
	if now := legacy.text(columns, tables); now != shape {
		t.Fatal("an existing table changed shape")
	}
	if legacy.text(`SELECT string_agg(DISTINCT mode, ',' ORDER BY mode) FROM lab_tasks WHERE status = 'published'`) !=
		"best_suggestion,reverse_transliteration,sentence_improvement,translation,transliteration,vocabulary_verify,voice_prompt,word_correction" {
		t.Fatal("a mode has no starter task")
	}
	if legacy.text(`SELECT count(*)::text FROM consent_versions WHERE retired_at IS NULL`) != "2" {
		t.Fatal("consent texts missing")
	}
}

func TestAnonymousSubmissionsAreRateLimited(t *testing.T) {
	a := newApp(t)
	b := a.browser()
	var last reply
	for range 13 {
		// Invalid on purpose: the limit applies before anything is stored.
		last = b.post("/api/v1/lab/submissions", translit("ghar", "घर"))
	}
	if last.status != 429 || last.header.Get("Retry-After") == "" {
		t.Fatalf("not limited: %d %s", last.status, last.raw)
	}
}

func TestWithoutADatabaseEverythingAnswers503(t *testing.T) {
	cfg, err := config.Load(func(string) string { return "" })
	if err != nil {
		t.Fatal(err)
	}
	handler := server.New(cfg, nil).Handler()
	for _, c := range []struct {
		method, path string
		status       int
	}{
		{"GET", "/healthz", 200}, {"GET", "/readyz", 503}, {"GET", "/api/v1/health", 503},
		{"GET", "/api/v1/features", 200}, {"GET", "/api/v1/lab/tasks", 503},
		{"POST", "/api/v1/lab/submissions", 503}, {"GET", "/api/v1/me", 503},
	} {
		req := httptest.NewRequest(c.method, c.path, strings.NewReader("{}"))
		req.Header.Set("Content-Type", "application/json")
		rec := httptest.NewRecorder()
		handler.ServeHTTP(rec, req)
		if rec.Code != c.status {
			t.Errorf("%s %s: %d, want %d: %s", c.method, c.path, rec.Code, c.status, rec.Body)
		}
	}
}
