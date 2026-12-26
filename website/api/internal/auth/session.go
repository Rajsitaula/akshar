// Package auth owns sign-in, sessions and account linking.
package auth

import (
	"context"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"net/http"
	"slices"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/config"
	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
)

const (
	// SessionCookie is used whenever the public origin is https.
	SessionCookie = "__Host-akshar_session"
	// DevSessionCookie is used only for a plain-http loopback origin, where __Host- cannot be set.
	DevSessionCookie = "akshar_session"

	idleLifetime       = 14 * 24 * time.Hour
	absoluteLifetime   = 30 * 24 * time.Hour
	privilegedLifetime = 12 * time.Hour
	recentSignIn       = 10 * time.Minute
)

// Principal is the signed-in caller of one request.
type Principal struct {
	UserID, SessionID string
	Status            string
	Roles             []string
	CSRF              string
	LastAuthAt        time.Time
}

// IsAdmin reports the admin role.
func (p *Principal) IsAdmin() bool { return p != nil && slices.Contains(p.Roles, "admin") }

// IsModerator reports the moderator or admin role.
func (p *Principal) IsModerator() bool {
	return p != nil && (slices.Contains(p.Roles, "moderator") || p.IsAdmin())
}

// Recent reports a sign-in within the last ten minutes.
func (p *Principal) Recent() bool { return p != nil && time.Since(p.LastAuthAt) < recentSignIn }

type principalKey struct{}

// WithPrincipal stores the caller on the request context.
func WithPrincipal(ctx context.Context, p *Principal) context.Context {
	return context.WithValue(ctx, principalKey{}, p)
}

// From returns the caller, or nil when anonymous.
func From(r *http.Request) *Principal {
	p, _ := r.Context().Value(principalKey{}).(*Principal)
	return p
}

// Random returns n random bytes as unpadded base64url.
func Random(n int) string {
	buf := make([]byte, n)
	if _, err := rand.Read(buf); err != nil {
		panic("system random source failed: " + err.Error())
	}
	return base64.RawURLEncoding.EncodeToString(buf)
}

func hashToken(token string) []byte {
	sum := sha256.Sum256([]byte(token))
	return sum[:]
}

// MAC is an HMAC keyed by AKSHAR_AUTH_SECRET, with a purpose so values cannot be swapped.
func MAC(secret []byte, purpose, value string) []byte {
	h := hmac.New(sha256.New, secret)
	h.Write([]byte(purpose + "\x00" + value))
	return h.Sum(nil)
}

// Fingerprint identifies an anonymous contributor without storing an address.
func Fingerprint(secret []byte, r *http.Request) string {
	agent := r.UserAgent()
	if len(agent) > 120 {
		agent = agent[:120]
	}
	return hex.EncodeToString(MAC(secret, "anon", httpx.ClientIP(r)+"|"+agent))[:32]
}

// Sessions creates, reads and revokes server-side sessions.
type Sessions struct {
	Cfg   *config.Config
	Store *store.Store
}

func (s *Sessions) cookieName() string {
	if s.Cfg.Dev {
		return DevSessionCookie
	}
	return SessionCookie
}

func (s *Sessions) cookie(name, value string, maxAge int) *http.Cookie {
	return &http.Cookie{
		Name: name, Value: value, Path: "/", MaxAge: maxAge,
		HttpOnly: true, Secure: !s.Cfg.Dev, SameSite: http.SameSiteLaxMode,
	}
}

// Roles lists a user's active roles.
func Roles(ctx context.Context, q store.Querier, userID string) ([]string, error) {
	rows, err := q.Query(ctx, `SELECT role FROM user_roles WHERE user_id = $1 AND revoked_at IS NULL ORDER BY role`, userID)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, pgx.RowTo[string])
}

// Start issues a new session token, replacing the one the browser sent.
func (s *Sessions) Start(w http.ResponseWriter, r *http.Request, userID, method string) error {
	ctx := r.Context()
	roles, err := Roles(ctx, s.Store, userID)
	if err != nil {
		return err
	}
	lifetime := absoluteLifetime
	if len(roles) > 0 {
		lifetime = privilegedLifetime
	}
	token := Random(32)
	now := time.Now().UTC()
	idle := min(idleLifetime, lifetime)
	_, err = s.Store.Exec(ctx, `INSERT INTO sessions
		(token_hash, user_id, csrf_token, auth_method, idle_expires_at, absolute_expires_at)
		VALUES ($1, $2, $3, $4, $5, $6)`,
		hashToken(token), userID, Random(32), method, now.Add(idle), now.Add(lifetime))
	if err != nil {
		return err
	}
	if old, err := r.Cookie(s.cookieName()); err == nil {
		if _, err := s.Store.Exec(ctx, `UPDATE sessions SET revoked_at = NOW() WHERE token_hash = $1 AND revoked_at IS NULL`,
			hashToken(old.Value)); err != nil {
			return err
		}
	}
	http.SetCookie(w, s.cookie(s.cookieName(), token, int(lifetime.Seconds())))
	return nil
}

// Load returns the caller for the request's cookie, or nil.
func (s *Sessions) Load(r *http.Request) (*Principal, error) {
	cookie, err := r.Cookie(s.cookieName())
	if err != nil || cookie.Value == "" || len(cookie.Value) > 100 {
		return nil, nil
	}
	p := &Principal{}
	var lastSeen time.Time
	err = s.Store.QueryRow(r.Context(), `
		SELECT s.id, s.user_id, u.status, s.csrf_token, s.last_auth_at, s.last_seen_at
		FROM sessions s JOIN users u ON u.id = s.user_id
		WHERE s.token_hash = $1 AND s.revoked_at IS NULL
		  AND s.idle_expires_at > NOW() AND s.absolute_expires_at > NOW()
		  AND u.status IN ('active', 'deletion_pending')`, hashToken(cookie.Value)).
		Scan(&p.SessionID, &p.UserID, &p.Status, &p.CSRF, &p.LastAuthAt, &lastSeen)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	if p.Roles, err = Roles(r.Context(), s.Store, p.UserID); err != nil {
		return nil, err
	}
	if time.Since(lastSeen) > 5*time.Minute {
		if _, err := s.Store.Exec(r.Context(), `UPDATE sessions SET last_seen_at = NOW(),
			idle_expires_at = LEAST(absolute_expires_at, NOW() + make_interval(secs => $2)) WHERE id = $1`,
			p.SessionID, idleLifetime.Seconds()); err != nil {
			return nil, err
		}
	}
	return p, nil
}

// ClearCookie removes the session cookie from the browser.
func (s *Sessions) ClearCookie(w http.ResponseWriter) {
	http.SetCookie(w, s.cookie(s.cookieName(), "", -1))
}

// CheckCSRF is the third CSRF layer for authenticated writes.
func CheckCSRF(r *http.Request, p *Principal) error {
	switch r.Method {
	case http.MethodGet, http.MethodHead, http.MethodOptions:
		return nil
	}
	got := r.Header.Get("X-CSRF-Token")
	if got != "" && subtle.ConstantTimeCompare([]byte(got), []byte(p.CSRF)) == 1 {
		return nil
	}
	return httpx.Fail(http.StatusForbidden, "csrf_failed", "The request token is missing or out of date. Reload the page.")
}

// SafeReturnTo accepts only a path on this site.
func SafeReturnTo(raw string) string {
	if len(raw) > 200 || !strings.HasPrefix(raw, "/") || strings.HasPrefix(raw, "//") || strings.ContainsRune(raw, '\\') {
		return "/"
	}
	for _, c := range raw {
		if c < 0x20 || c == 0x7f {
			return "/"
		}
	}
	return raw
}
