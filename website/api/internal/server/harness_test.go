// Integration tests run against a real PostgreSQL. Set AKSHAR_TEST_DATABASE_URL to a superuser
// connection; each test creates and drops its own database, so no existing data is touched.
package server_test

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/config"
	"github.com/Rajsitaula/akshar/website/api/internal/mail"
	"github.com/Rajsitaula/akshar/website/api/internal/server"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
)

const (
	origin        = "http://localhost:3000"
	migrationsDir = "../../../db/migrations"
)

var databaseSeq atomic.Int32

// database creates an empty throwaway database and returns its URL.
func database(t *testing.T) string {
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
	name := "akshar_test_" + strconv.Itoa(os.Getpid()) + "_" + strconv.Itoa(int(databaseSeq.Add(1)))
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
	return u.String()
}

// migrate applies the files whose name passes keep, one transaction each, as migrate.mjs does.
func migrate(t *testing.T, databaseURL string, keep func(string) bool) {
	t.Helper()
	ctx := context.Background()
	conn, err := pgx.Connect(ctx, databaseURL)
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close(ctx)
	files, err := filepath.Glob(filepath.Join(migrationsDir, "*.sql"))
	if err != nil || len(files) < 8 {
		t.Fatalf("migrations not found: %v %v", files, err)
	}
	slices.Sort(files)
	for _, file := range files {
		if !keep(filepath.Base(file)) {
			continue
		}
		sql, err := os.ReadFile(file)
		if err != nil {
			t.Fatal(err)
		}
		if _, err := conn.Exec(ctx, "BEGIN;\n"+string(sql)+"\nCOMMIT;"); err != nil {
			t.Fatalf("%s: %v", filepath.Base(file), err)
		}
	}
}

type mailbox struct {
	mu   sync.Mutex
	last map[string]mail.SignIn
	sent int
}

func (m *mailbox) Send(_ context.Context, message mail.SignIn) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.last[message.To] = message
	m.sent++
	return nil
}

type app struct {
	t       *testing.T
	server  *server.Server
	handler http.Handler
	db      *store.Store
	mail    *mailbox
	voice   string
}

type option func(map[string]string)

func env(name, value string) option { return func(m map[string]string) { m[name] = value } }

func newApp(t *testing.T, options ...option) *app {
	t.Helper()
	databaseURL := database(t)
	migrate(t, databaseURL, func(string) bool { return true })
	voiceDir := t.TempDir()
	vars := map[string]string{
		"DATABASE_URL":                           databaseURL,
		"AKSHAR_PUBLIC_ORIGIN":                   origin,
		"AKSHAR_AUTH_SECRET":                     strings.Repeat("test-secret-", 4),
		"AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED": "true",
		"AKSHAR_VOICE_DIR":                       voiceDir,
		"AKSHAR_VOICE_MASTER_KEY":                base64.StdEncoding.EncodeToString(bytes.Repeat([]byte{3}, 32)),
	}
	for _, o := range options {
		o(vars)
	}
	cfg, err := config.Load(func(name string) string { return vars[name] })
	if err != nil {
		t.Fatal(err)
	}
	db, err := store.Open(context.Background(), databaseURL)
	if err != nil {
		t.Fatal(err)
	}
	s := server.New(cfg, db)
	box := &mailbox{last: map[string]mail.SignIn{}}
	s.Auth.Mail = box
	t.Cleanup(func() {
		s.Auth.Wait()
		db.Close()
	})
	return &app{t: t, server: s, handler: s.Handler(), db: db, mail: box, voice: voiceDir}
}

func (a *app) exec(query string, args ...any) {
	a.t.Helper()
	if _, err := a.db.Exec(context.Background(), query, args...); err != nil {
		a.t.Fatal(err)
	}
}

func (a *app) count(query string, args ...any) int {
	a.t.Helper()
	var n int
	if err := a.db.QueryRow(context.Background(), query, args...).Scan(&n); err != nil {
		a.t.Fatal(err)
	}
	return n
}

func (a *app) text(query string, args ...any) string {
	a.t.Helper()
	var s string
	if err := a.db.QueryRow(context.Background(), query, args...).Scan(&s); err != nil {
		a.t.Fatal(err)
	}
	return s
}

// browser is one client: its own address, cookies and CSRF token.
type browser struct {
	app     *app
	ip      string
	cookies map[string]string
	csrf    string
	userID  string
}

var addressSeq atomic.Int32

func (a *app) browser() *browser {
	n := addressSeq.Add(1)
	return &browser{app: a, ip: "203.0.113." + strconv.Itoa(int(n%250+1)), cookies: map[string]string{}}
}

type reply struct {
	status int
	header http.Header
	raw    []byte
	body   map[string]any
}

// code is the error code of a failed reply.
func (r reply) code() string {
	s, _ := r.body["code"].(string)
	if s == "" {
		if e, ok := r.body["error"].(map[string]any); ok {
			s, _ = e["code"].(string)
		}
	}
	return s
}

// at walks a path of object keys and array indexes.
func (r reply) at(path ...any) any {
	var v any = r.body
	for _, p := range path {
		switch key := p.(type) {
		case string:
			m, _ := v.(map[string]any)
			v = m[key]
		case int:
			l, _ := v.([]any)
			if key >= len(l) {
				return nil
			}
			v = l[key]
		}
	}
	return v
}

func (r reply) str(path ...any) string { s, _ := r.at(path...).(string); return s }
func (r reply) num(path ...any) int    { n, _ := r.at(path...).(float64); return int(n) }
func (r reply) list(path ...any) []any { l, _ := r.at(path...).([]any); return l }

type request struct {
	method, path, contentType string
	body                      []byte
	header                    map[string]string
}

func (b *browser) send(in request) reply {
	b.app.t.Helper()
	req := httptest.NewRequest(in.method, in.path, bytes.NewReader(in.body))
	req.Header.Set("X-Akshar-Client-IP", b.ip)
	req.Header.Set("User-Agent", "integration-test "+b.ip)
	if in.method != http.MethodGet {
		req.Header.Set("Origin", origin)
		req.Header.Set("Sec-Fetch-Site", "same-origin")
		if in.contentType != "" {
			req.Header.Set("Content-Type", in.contentType)
		}
		if b.csrf != "" {
			req.Header.Set("X-CSRF-Token", b.csrf)
		}
	}
	for name, value := range in.header {
		if value == "" {
			req.Header.Del(name)
		} else {
			req.Header.Set(name, value)
		}
	}
	for name, value := range b.cookies {
		req.AddCookie(&http.Cookie{Name: name, Value: value})
	}
	rec := httptest.NewRecorder()
	b.app.handler.ServeHTTP(rec, req)
	res := rec.Result()
	for _, c := range res.Cookies() {
		if c.MaxAge < 0 || c.Value == "" {
			delete(b.cookies, c.Name)
		} else {
			b.cookies[c.Name] = c.Value
		}
	}
	raw, err := io.ReadAll(res.Body)
	if err != nil {
		b.app.t.Fatal(err)
	}
	out := reply{status: res.StatusCode, header: res.Header, raw: raw}
	_ = json.Unmarshal(raw, &out.body)
	return out
}

func (b *browser) get(path string) reply { return b.send(request{method: "GET", path: path}) }

func (b *browser) call(method, path string, body any) reply {
	b.app.t.Helper()
	if body == nil {
		body = map[string]any{}
	}
	encoded, err := json.Marshal(body)
	if err != nil {
		b.app.t.Fatal(err)
	}
	return b.send(request{method: method, path: path, contentType: "application/json", body: encoded})
}

func (b *browser) post(path string, body any) reply { return b.call("POST", path, body) }

func (b *browser) want(r reply, status int) reply {
	b.app.t.Helper()
	if r.status != status {
		b.app.t.Fatalf("status %d, want %d: %s", r.status, status, r.raw)
	}
	return r
}

// session reloads the CSRF token and user id.
func (b *browser) session() reply {
	b.app.t.Helper()
	r := b.want(b.get("/api/v1/auth/session"), 200)
	b.csrf = r.str("csrfToken")
	b.userID = r.str("user", "id")
	return r
}

// signIn signs in by e-mail link.
func (a *app) signIn(email string) *browser {
	a.t.Helper()
	// Tests sign the same address in repeatedly; the per-address mail limit has its own test.
	a.exec(`DELETE FROM auth_challenges WHERE email = $1`, email)
	b := a.browser()
	b.want(b.post("/api/v1/auth/email/start", map[string]any{"email": email}), 202)
	a.server.Auth.Wait()
	a.mail.mu.Lock()
	link := a.mail.last[email].Link
	a.mail.mu.Unlock()
	_, token, ok := strings.Cut(link, "#t=")
	if !ok {
		a.t.Fatal("no link was sent")
	}
	b.want(b.post("/api/v1/auth/email/verify", map[string]any{"token": token}), 200)
	b.session()
	return b
}

// staff signs a user in, grants a role and signs in again, since a role change ends sessions.
func (a *app) staff(email, role string) *browser {
	a.t.Helper()
	first := a.signIn(email)
	a.exec(`INSERT INTO user_roles (user_id, role, granted_by) VALUES ($1, $2, 'test')`, first.userID, role)
	a.exec(`UPDATE sessions SET revoked_at = NOW() WHERE user_id = $1`, first.userID)
	return a.signIn(email)
}

// backdate makes an account old enough for the full daily point caps.
func (a *app) backdate(userID string) {
	a.exec(`UPDATE users SET created_at = $2 WHERE id = $1`, userID, time.Now().Add(-72*time.Hour))
}

// raw is a direct connection for tests that run before the service schema exists.
type raw struct {
	t    *testing.T
	conn *pgx.Conn
}

func connect(t *testing.T, databaseURL string) raw {
	t.Helper()
	conn, err := pgx.Connect(context.Background(), databaseURL)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = conn.Close(context.Background()) })
	return raw{t, conn}
}

func (r raw) exec(query string, args ...any) {
	r.t.Helper()
	if _, err := r.conn.Exec(context.Background(), query, args...); err != nil {
		r.t.Fatal(err)
	}
}

func (r raw) text(query string, args ...any) string {
	r.t.Helper()
	var s string
	if err := r.conn.QueryRow(context.Background(), query, args...).Scan(&s); err != nil {
		r.t.Fatal(err)
	}
	return s
}

func cookieNames(b *browser) []string {
	names := []string{}
	for name := range b.cookies {
		names = append(names, name)
	}
	slices.Sort(names)
	return names
}
