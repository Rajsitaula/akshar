package auth

import (
	"context"
	"crypto/subtle"
	"encoding/json"
	"errors"
	"log/slog"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/coreos/go-oidc/v3/oidc"
	"github.com/jackc/pgx/v5"
	"golang.org/x/oauth2"

	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
)

const (
	oauthCookie    = "__Host-akshar_oauth"
	devOauthCookie = "akshar_oauth"
)

var ruleOAuthStart = httpx.Rule{Name: "oauth_start_ip", Max: 20, Window: 10 * time.Minute}

// Providers holds the provider endpoints. They are fields so tests can point them at a fake.
type Providers struct {
	GoogleIssuer   string
	GitHubAuthURL  string
	GitHubTokenURL string
	GitHubAPI      string
	Client         *http.Client

	mu     sync.Mutex
	google *oidc.Provider
}

// DefaultProviders are the real Google and GitHub endpoints.
func DefaultProviders() *Providers {
	return &Providers{
		GoogleIssuer:   "https://accounts.google.com",
		GitHubAuthURL:  "https://github.com/login/oauth/authorize",
		GitHubTokenURL: "https://github.com/login/oauth/access_token",
		GitHubAPI:      "https://api.github.com",
		Client:         &http.Client{Timeout: 8 * time.Second},
	}
}

func (p *Providers) googleProvider(ctx context.Context) (*oidc.Provider, error) {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.google != nil {
		return p.google, nil
	}
	// The provider keeps this context for later key refreshes, so it must outlive the request.
	provider, err := oidc.NewProvider(oidc.ClientContext(context.WithoutCancel(ctx), p.Client), p.GoogleIssuer)
	if err != nil {
		return nil, err
	}
	p.google = provider
	return provider, nil
}

func (s *Service) oauthConfig(ctx context.Context, provider string) (*oauth2.Config, error) {
	redirect := s.Cfg.PublicOrigin + "/api/v1/auth/" + provider + "/callback"
	switch {
	case provider == "google" && s.Cfg.GoogleEnabled():
		discovered, err := s.OAuth.googleProvider(ctx)
		if err != nil {
			return nil, httpx.Unavailable("Google sign-in cannot be reached.")
		}
		return &oauth2.Config{
			ClientID: s.Cfg.Google.ClientID, ClientSecret: s.Cfg.Google.ClientSecret, RedirectURL: redirect,
			Endpoint: discovered.Endpoint(), Scopes: []string{oidc.ScopeOpenID, "email", "profile"},
		}, nil
	case provider == "github" && s.Cfg.GitHubEnabled():
		return &oauth2.Config{
			ClientID: s.Cfg.GitHub.ClientID, ClientSecret: s.Cfg.GitHub.ClientSecret, RedirectURL: redirect,
			Endpoint: oauth2.Endpoint{AuthURL: s.OAuth.GitHubAuthURL, TokenURL: s.OAuth.GitHubTokenURL},
			Scopes:   []string{"read:user", "user:email"},
		}, nil
	}
	return nil, httpx.Unavailable("That sign-in method is not configured.")
}

func (s *Service) stateCookie(value string, maxAge int) *http.Cookie {
	name := oauthCookie
	if s.Cfg.Dev {
		name = devOauthCookie
	}
	c := s.Sessions.cookie(name, value, maxAge)
	return c
}

type oauthData struct {
	Verifier string `json:"verifier"`
	Nonce    string `json:"nonce"`
	ReturnTo string `json:"returnTo"`
	Link     bool   `json:"link"`
}

// OAuthStart redirects to the provider. ?link=1 adds a method to the signed-in account.
func (s *Service) OAuthStart(provider string) httpx.Handler {
	return func(w http.ResponseWriter, r *http.Request) error {
		if err := s.Limiter.Allow(ruleOAuthStart, httpx.ClientIP(r)); err != nil {
			return err
		}
		conf, err := s.oauthConfig(r.Context(), provider)
		if err != nil {
			return err
		}
		data := oauthData{
			Verifier: oauth2.GenerateVerifier(),
			Nonce:    Random(16),
			ReturnTo: SafeReturnTo(r.URL.Query().Get("returnTo")),
			Link:     r.URL.Query().Get("link") == "1",
		}
		var userID *string
		if data.Link {
			// Linking must be asked for from this site, by someone who has just signed in.
			if site := r.Header.Get("Sec-Fetch-Site"); site != "" && site != "same-origin" && site != "none" {
				return httpx.Fail(http.StatusForbidden, "csrf_failed", "Cross-origin request refused.")
			}
			current := From(r)
			if current == nil {
				return httpx.Fail(http.StatusUnauthorized, "unauthorized", "Sign in first.")
			}
			if !current.Recent() {
				return errRecentSignIn
			}
			userID = &current.UserID
		}
		state := Random(32)
		if _, err := s.Store.Exec(r.Context(), `INSERT INTO auth_challenges (kind, secret_hash, provider, user_id, data, expires_at)
			VALUES ('oauth_state', $1, $2, $3, $4, $5)`,
			hashToken(state), provider, userID, data, time.Now().Add(challengeLifetime)); err != nil {
			return err
		}
		// Binds the state to this browser, so a callback URL cannot sign someone else in.
		http.SetCookie(w, s.stateCookie(state, int(challengeLifetime.Seconds())))
		options := []oauth2.AuthCodeOption{oauth2.S256ChallengeOption(data.Verifier)}
		if provider == "google" {
			options = append(options, oidc.Nonce(data.Nonce))
		}
		http.Redirect(w, r, conf.AuthCodeURL(state, options...), http.StatusSeeOther)
		return nil
	}
}

func redirectWith(w http.ResponseWriter, r *http.Request, returnTo, result, provider string) {
	u, err := url.Parse(SafeReturnTo(returnTo))
	if err != nil {
		u = &url.URL{Path: "/"}
	}
	if result != "" {
		q := u.Query()
		q.Set("auth", result)
		q.Set("provider", provider)
		u.RawQuery = q.Encode()
	}
	http.Redirect(w, r, u.String(), http.StatusSeeOther)
}

// OAuthCallback completes the code flow. Failures return to the page with ?auth=<reason>.
func (s *Service) OAuthCallback(provider string) httpx.Handler {
	return func(w http.ResponseWriter, r *http.Request) error {
		w.Header().Set("Referrer-Policy", "no-referrer")
		ctx := r.Context()
		conf, err := s.oauthConfig(ctx, provider)
		if err != nil {
			return err
		}
		http.SetCookie(w, s.stateCookie("", -1))
		state := r.URL.Query().Get("state")
		cookie, cookieErr := r.Cookie(s.stateCookie("", 0).Name)
		if state == "" || cookieErr != nil || subtle.ConstantTimeCompare([]byte(cookie.Value), []byte(state)) != 1 {
			redirectWith(w, r, "/", "expired", provider)
			return nil
		}
		var data oauthData
		var raw []byte
		var linkUser *string
		err = s.Store.QueryRow(ctx, `UPDATE auth_challenges SET consumed_at = NOW()
			WHERE kind = 'oauth_state' AND provider = $1 AND secret_hash = $2 AND consumed_at IS NULL AND expires_at > NOW()
			RETURNING data, user_id`, provider, hashToken(state)).Scan(&raw, &linkUser)
		if errors.Is(err, pgx.ErrNoRows) {
			redirectWith(w, r, "/", "expired", provider)
			return nil
		}
		if err != nil {
			return err
		}
		if err := json.Unmarshal(raw, &data); err != nil {
			return err
		}
		code := r.URL.Query().Get("code")
		if code == "" {
			redirectWith(w, r, data.ReturnTo, "cancelled", provider)
			return nil
		}

		id, err := s.fetchIdentity(ctx, conf, provider, code, data)
		if err != nil {
			slog.Warn("oauth exchange failed", "provider", provider)
			result := "failed"
			if errors.Is(err, errEmailUnverified) {
				result = "email_unverified"
			}
			redirectWith(w, r, data.ReturnTo, result, provider)
			return nil
		}

		current := From(r)
		if data.Link && (current == nil || linkUser == nil || current.UserID != *linkUser) {
			redirectWith(w, r, data.ReturnTo, "expired", provider)
			return nil
		}
		var userID string
		err = s.Store.Tx(ctx, func(tx pgx.Tx) (err error) {
			userID, err = resolve(ctx, tx, id, current, data.Link)
			return err
		})
		var refused *httpx.Error
		if errors.As(err, &refused) {
			redirectWith(w, r, data.ReturnTo, refused.Code, provider)
			return nil
		}
		if err != nil {
			return err
		}
		if err := s.Sessions.Start(w, r, userID, provider); err != nil {
			return err
		}
		redirectWith(w, r, data.ReturnTo, "", provider)
		return nil
	}
}

var errEmailUnverified = errors.New("provider has no verified e-mail address")

// fetchIdentity exchanges the code. The provider's access token is discarded on return.
func (s *Service) fetchIdentity(ctx context.Context, conf *oauth2.Config, provider, code string, data oauthData) (identity, error) {
	ctx, cancel := context.WithTimeout(context.WithValue(ctx, oauth2.HTTPClient, s.OAuth.Client), 8*time.Second)
	defer cancel()
	token, err := conf.Exchange(ctx, code, oauth2.VerifierOption(data.Verifier))
	if err != nil {
		return identity{}, err
	}
	if provider == "google" {
		discovered, err := s.OAuth.googleProvider(ctx)
		if err != nil {
			return identity{}, err
		}
		rawID, _ := token.Extra("id_token").(string)
		idToken, err := discovered.Verifier(&oidc.Config{ClientID: conf.ClientID}).Verify(ctx, rawID)
		if err != nil {
			return identity{}, err
		}
		var claims struct {
			Email         string `json:"email"`
			EmailVerified bool   `json:"email_verified"`
			Name          string `json:"name"`
		}
		if err := idToken.Claims(&claims); err != nil {
			return identity{}, err
		}
		if idToken.Nonce != data.Nonce || idToken.Subject == "" {
			return identity{}, errors.New("id token does not match this sign-in")
		}
		email, ok := NormalizeEmail(claims.Email)
		if !ok || !claims.EmailVerified {
			return identity{}, errEmailUnverified
		}
		return identity{Provider: "google", Subject: idToken.Subject, Email: email, Name: claims.Name}, nil
	}

	client := conf.Client(ctx, token)
	get := func(path string, into any) error {
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, strings.TrimRight(s.OAuth.GitHubAPI, "/")+path, nil)
		if err != nil {
			return err
		}
		req.Header.Set("Accept", "application/vnd.github+json")
		req.Header.Set("User-Agent", "akshar-api")
		res, err := client.Do(req)
		if err != nil {
			return err
		}
		defer res.Body.Close()
		if res.StatusCode != http.StatusOK {
			return errors.New("GitHub API status " + strconv.Itoa(res.StatusCode))
		}
		return json.NewDecoder(res.Body).Decode(into)
	}
	var user struct {
		ID   int64  `json:"id"`
		Name string `json:"name"`
	}
	var emails []struct {
		Email    string `json:"email"`
		Primary  bool   `json:"primary"`
		Verified bool   `json:"verified"`
	}
	if err := get("/user", &user); err != nil {
		return identity{}, err
	}
	if err := get("/user/emails", &emails); err != nil {
		return identity{}, err
	}
	if user.ID == 0 {
		return identity{}, errors.New("GitHub returned no user id")
	}
	for _, e := range emails {
		if !e.Primary || !e.Verified {
			continue
		}
		if email, ok := NormalizeEmail(e.Email); ok {
			// The numeric id, never the login name, which can be taken over after a rename.
			return identity{Provider: "github", Subject: strconv.FormatInt(user.ID, 10), Email: email, Name: user.Name}, nil
		}
	}
	return identity{}, errEmailUnverified
}

// Session answers GET /auth/session.
func (s *Service) Session(w http.ResponseWriter, r *http.Request) error {
	hasVoice := s.HasVoiceGuest != nil && s.HasVoiceGuest(r)
	p := From(r)
	if p == nil {
		return httpx.JSON(w, http.StatusOK, map[string]any{
			"user": nil, "csrfToken": nil, "roles": []string{}, "hasVoiceSession": hasVoice,
		})
	}
	var user struct {
		ID               string  `json:"id"`
		Email            *string `json:"email"`
		DisplayName      *string `json:"displayName"`
		Locale           string  `json:"locale"`
		Status           string  `json:"status"`
		LeaderboardOptIn bool    `json:"leaderboardOptIn"`
		LeaderboardName  *string `json:"leaderboardName"`
		RecentlySignedIn bool    `json:"recentlySignedIn"`
	}
	user.ID, user.Status, user.RecentlySignedIn = p.UserID, p.Status, p.Recent()
	if err := s.Store.QueryRow(r.Context(), `SELECT primary_email, display_name, locale, leaderboard_opt_in, leaderboard_name
		FROM users WHERE id = $1`, p.UserID).
		Scan(&user.Email, &user.DisplayName, &user.Locale, &user.LeaderboardOptIn, &user.LeaderboardName); err != nil {
		return err
	}
	roles := p.Roles
	if roles == nil {
		roles = []string{}
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{
		"user": user, "csrfToken": p.CSRF, "roles": roles, "hasVoiceSession": true,
	})
}

// Logout revokes the current session.
func (s *Service) Logout(w http.ResponseWriter, r *http.Request) error {
	if sid := From(r).SessionID; sid != "" {
		if _, err := s.Store.Exec(r.Context(), `UPDATE sessions SET revoked_at = NOW() WHERE id = $1`, sid); err != nil {
			return err
		}
	}
	s.Sessions.ClearCookie(w)
	return httpx.JSON(w, http.StatusOK, nil)
}
