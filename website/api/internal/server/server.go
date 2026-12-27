// Package server wires the services together and declares every route with its access level in
// one table, so authorisation is decided in one place.
package server

import (
	"context"
	"log/slog"
	"net/http"
	"time"

	"github.com/Rajsitaula/akshar/website/api/internal/account"
	"github.com/Rajsitaula/akshar/website/api/internal/auth"
	"github.com/Rajsitaula/akshar/website/api/internal/config"
	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
	"github.com/Rajsitaula/akshar/website/api/internal/lab"
	"github.com/Rajsitaula/akshar/website/api/internal/mail"
	"github.com/Rajsitaula/akshar/website/api/internal/moderate"
	"github.com/Rajsitaula/akshar/website/api/internal/points"
	"github.com/Rajsitaula/akshar/website/api/internal/snapshot"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
	"github.com/Rajsitaula/akshar/website/api/internal/translit"
	"github.com/Rajsitaula/akshar/website/api/internal/turnstile"
	"github.com/Rajsitaula/akshar/website/api/internal/voice"
)

// Level is who may call a route.
type Level int

// The access levels of the API.
const (
	Anyone    Level = iota // A: anonymous; writes need Turnstile
	User                   // U: signed in, account active
	Recent                 // R: U with a sign-in in the last ten minutes
	Moderator              // M: role moderator or admin
	Admin                  // Ad: role admin
)

// Route is one row of the API table.
type Route struct {
	Method, Path string
	Level        Level
	// BodyCap bounds the request body in bytes.
	BodyCap int64
	// Timeout bounds the request context; zero means five seconds.
	Timeout time.Duration
	// PendingDeletionOK lets an account awaiting deletion use the route.
	PendingDeletionOK bool
	Handler           httpx.Handler
}

// Server holds the services. Fields are exported so tests can substitute fakes.
type Server struct {
	Cfg      *config.Config
	Store    *store.Store // nil when DATABASE_URL is unset
	Limiter  *httpx.Limiter
	Sessions *auth.Sessions
	Auth     *auth.Service
	Voice    *voice.Service
	Translit *translit.Service
}

// New builds a server from configuration and an optional store.
func New(cfg *config.Config, db *store.Store) *Server {
	limiter := httpx.NewLimiter()
	sessions := &auth.Sessions{Cfg: cfg, Store: db}
	verifier := &turnstile.Verifier{Secret: cfg.TurnstileSecret, Dev: cfg.Dev}
	voiceSvc := &voice.Service{
		Cfg: cfg, Store: db, Limiter: limiter, Turnstile: verifier,
		Storage:    &voice.Storage{Dir: cfg.VoiceDir, Master: cfg.VoiceMasterKey, DB: db},
		PrimaryASR: voice.NewShrotaRunner(cfg), SecondaryASR: voice.NewSecondaryASRRunner(cfg),
	}
	authSvc := &auth.Service{
		Cfg: cfg, Store: db, Sessions: sessions, Limiter: limiter, Turnstile: verifier,
		Mail: mail.New(cfg), OAuth: auth.DefaultProviders(),
		HasVoiceGuest: voiceSvc.HasGuestSession,
	}
	return &Server{
		Cfg: cfg, Store: db, Limiter: limiter, Sessions: sessions,
		Auth:     authSvc,
		Voice:    voiceSvc,
		Translit: &translit.Service{Store: db, Limiter: limiter},
	}
}

const (
	kib = 1 << 10
)

// Routes is the /api/v1 table of the design, section 6.2.
func (s *Server) Routes() []Route {
	a, v, t := s.Auth, s.Voice, s.Translit
	labs := &lab.Handlers{Cfg: s.Cfg, Store: s.Store, Limiter: s.Limiter, Turnstile: a.Turnstile}
	me := &account.Handlers{Store: s.Store, Sessions: s.Sessions, Voice: v, Limiter: s.Limiter}
	mod := &moderate.Handlers{Store: s.Store, Limiter: s.Limiter}
	score := &points.Handlers{Store: s.Store}
	snap := &snapshot.Handlers{Store: s.Store}

	r := func(method, path string, level Level, capBytes int64, h httpx.Handler) Route {
		return Route{Method: method, Path: "/api/v1" + path, Level: level, BodyCap: capBytes, Handler: h}
	}
	pendingOK := func(route Route) Route { route.PendingDeletionOK = true; return route }
	within := func(d time.Duration, route Route) Route { route.Timeout = d; return route }

	return []Route{
		r("GET", "/health", Anyone, 0, s.ready),
		r("GET", "/features", Anyone, 0, s.features),

		r("GET", "/auth/google/start", Anyone, 0, a.OAuthStart("google")),
		within(10*time.Second, r("GET", "/auth/google/callback", Anyone, 0, a.OAuthCallback("google"))),
		r("GET", "/auth/github/start", Anyone, 0, a.OAuthStart("github")),
		within(10*time.Second, r("GET", "/auth/github/callback", Anyone, 0, a.OAuthCallback("github"))),
		// Signing in again is how a deletion is cancelled.
		pendingOK(r("POST", "/auth/email/start", Anyone, 4*kib, a.EmailStart)),
		pendingOK(r("POST", "/auth/email/verify", Anyone, 4*kib, a.EmailVerify)),
		r("GET", "/auth/session", Anyone, 0, a.Session),
		pendingOK(r("POST", "/auth/logout", User, kib, a.Logout)),

		pendingOK(r("GET", "/me", User, 0, me.Get)),
		r("PATCH", "/me", User, 4*kib, me.Patch),
		r("GET", "/me/identities", User, 0, me.Identities),
		r("DELETE", "/me/identities/{id}", Recent, kib, me.Unlink),
		pendingOK(r("GET", "/me/sessions", User, 0, me.ListSessions)),
		pendingOK(r("DELETE", "/me/sessions/{id}", User, kib, me.Revoke)),
		pendingOK(within(30*time.Second, r("GET", "/me/export", Recent, 0, me.Export))),
		within(30*time.Second, r("POST", "/me/deletion", Recent, kib, me.RequestDeletion)),
		pendingOK(r("DELETE", "/me/deletion", User, kib, me.CancelDeletion)),

		r("GET", "/me/submissions", User, 0, labs.Mine),
		r("POST", "/me/submissions/{id}/withdraw", User, kib, labs.WithdrawMine),
		r("POST", "/me/submissions/{id}/appeal", User, 4*kib, labs.Appeal),
		r("GET", "/me/points", User, 0, score.Mine),

		r("GET", "/lab/tasks", Anyone, 0, labs.Tasks),
		r("POST", "/lab/submissions", Anyone, 16*kib, labs.Submit),
		r("GET", "/lab/review-queue", Anyone, 0, labs.ReviewQueue),
		r("POST", "/lab/submissions/{id}/reviews", Anyone, 4*kib, labs.Review),
		r("POST", "/lab/submissions/{id}/reports", Anyone, 4*kib, labs.Report),

		r("GET", "/leaderboard", Anyone, 0, score.Leaderboard),
		r("GET", "/daily-challenges", Anyone, 0, score.DailyChallenges),

		r("GET", "/voice/consent", Anyone, 0, v.Consent),
		r("GET", "/voice/prompts", Anyone, 0, v.Prompts),
		within(60*time.Second, r("POST", "/voice/transcribe", User, voice.MaxBytes, v.Transcribe)),
		r("POST", "/voice/recordings", Anyone, 8*kib, v.Create),
		within(60*time.Second, r("PUT", "/voice/recordings/{id}/audio", Anyone, voice.MaxBytes, v.Upload)),
		r("GET", "/voice/stats/diversity", Anyone, 0, v.DiversityStats),
		r("GET", "/voice/verify/queue", User, 0, v.VerifyQueue),
		within(30*time.Second, r("GET", "/voice/verify/{id}/audio", User, 0, v.VerifyAudio)),
		within(10*time.Second, r("POST", "/voice/verify/{id}/vote", User, 8*kib, v.SubmitVote)),
		r("GET", "/me/speaker-profile", User, 0, v.GetSpeakerProfile),
		r("PUT", "/me/speaker-profile", User, 2*kib, v.UpdateSpeakerProfile),
		r("GET", "/me/recordings", Anyone, 0, v.Mine),
		within(30*time.Second, r("GET", "/me/recordings/{id}/audio", Anyone, 0, v.MyAudio)),
		within(30*time.Second, r("DELETE", "/me/recordings/{id}", Anyone, 2*kib, v.Delete)),
		within(30*time.Second, r("POST", "/me/voice/withdrawals", Anyone, 2*kib, v.Withdraw)),

		r("GET", "/mod/queue", Moderator, 0, mod.Queue),
		r("GET", "/mod/submissions/{id}", Moderator, 0, mod.Submission),
		r("POST", "/mod/submissions/{id}/decision", Moderator, 8*kib, mod.Decide),
		within(30*time.Second, r("GET", "/mod/recordings/{id}/audio", Moderator, 0, v.ModeratorAudio)),

		within(10*time.Second, r("GET", "/admin/voice/analytics", Moderator, 0, v.AdminAnalytics)),
		r("GET", "/admin/voice/recordings", Moderator, 0, v.AdminListRecordings),
		within(60*time.Second, r("POST", "/admin/voice/recordings/bulk", Moderator, 16*kib, v.AdminBulkAction)),
		r("GET", "/admin/voice/recordings/{id}", Moderator, 0, v.AdminGetRecording),
		within(30*time.Second, r("POST", "/admin/voice/recordings/{id}/state", Moderator, 4*kib, v.AdminSetState)),
		r("PATCH", "/admin/voice/recordings/{id}/transcript", Moderator, 8*kib, v.AdminEditTranscript),

		within(60*time.Second, r("POST", "/admin/voice/users/{id}/reevaluate", Admin, 4*kib, v.AdminReevaluateUser)),
		r("GET", "/admin/voice/moderation-terms", Admin, 0, v.AdminModerationTerms),
		r("POST", "/admin/voice/moderation-terms", Admin, 4*kib, v.AdminCreateModerationTerm),
		r("PATCH", "/admin/voice/moderation-terms/{id}", Admin, 4*kib, v.AdminUpdateModerationTerm),
		r("DELETE", "/admin/voice/moderation-terms/{id}", Admin, kib, v.AdminDeleteModerationTerm),
		r("GET", "/admin/voice/config", Admin, 0, v.AdminGetConfig),
		r("PATCH", "/admin/voice/config", Admin, 2*kib, v.AdminUpdateConfig),
		r("GET", "/admin/voice/exports", Admin, 0, v.AdminListExports),
		within(120*time.Second, r("POST", "/admin/voice/exports", Admin, 2*kib, v.AdminCreateExport)),
		within(120*time.Second, r("GET", "/admin/voice/exports/{id}/download", Admin, 0, v.AdminDownloadExport)),

		r("GET", "/translit/queue", User, 0, t.Queue),
		within(10*time.Second, r("POST", "/translit/{id}/review", User, 16*kib, t.Review)),
		r("GET", "/translit/stats", Anyone, 0, t.Stats),

		within(10*time.Second, r("GET", "/admin/translit/analytics", Moderator, 0, t.AdminAnalytics)),
		r("GET", "/admin/translit/sentences", Moderator, 0, t.AdminList),
		r("GET", "/admin/translit/sentences/{id}", Moderator, 0, t.AdminGet),
		within(30*time.Second, r("POST", "/admin/translit/sentences/{id}/state", Moderator, 4*kib, t.AdminSetState)),
		r("PATCH", "/admin/translit/sentences/{id}/edit", Moderator, 64*kib, t.AdminEdit),
		within(60*time.Second, r("POST", "/admin/translit/batches", Admin, 4*kib*kib, t.AdminIngest)),
		r("GET", "/admin/translit/config", Admin, 0, t.AdminGetConfig),
		r("PATCH", "/admin/translit/config", Admin, 2*kib, t.AdminUpdateConfig),
		r("PUT", "/admin/translit/reviewers/{id}", Admin, kib, t.AdminSetReviewer),
		r("GET", "/admin/translit/exports", Admin, 0, t.AdminListExports),
		within(120*time.Second, r("POST", "/admin/translit/exports", Admin, 2*kib, t.AdminCreateExport)),
		within(120*time.Second, r("GET", "/admin/translit/exports/{id}/download", Admin, 0, t.AdminDownloadExport)),

		r("POST", "/admin/tasks", Admin, 64*kib, mod.CreateTask),
		r("POST", "/admin/tasks/{id}/publish", Admin, kib, mod.TaskAction("publish")),
		r("POST", "/admin/tasks/{id}/retire", Admin, kib, mod.TaskAction("retire")),
		r("GET", "/admin/snapshots", Admin, 0, snap.List),
		within(120*time.Second, r("POST", "/admin/snapshots", Admin, 8*kib, snap.Create)),
		within(120*time.Second, r("GET", "/admin/snapshots/{id}/download", Admin, 0, snap.Download)),
		r("PUT", "/admin/users/{id}/roles", Admin, kib, mod.SetRoles),
	}
}

func (s *Server) alive(w http.ResponseWriter, _ *http.Request) error {
	return httpx.JSON(w, http.StatusOK, nil)
}

func (s *Server) ready(w http.ResponseWriter, r *http.Request) error {
	if s.Store == nil {
		return httpx.Unavailable("The database is not configured.")
	}
	if err := s.Store.Ready(r.Context()); err != nil {
		slog.Warn("readiness check failed", "error", err)
		return httpx.Unavailable("The database is not ready.")
	}
	return httpx.JSON(w, http.StatusOK, nil)
}

func (s *Server) features(w http.ResponseWriter, r *http.Request) error {
	var siteKey any
	if s.Cfg.TurnstileSiteKey != "" && s.Cfg.TurnstileSecret != "" {
		siteKey = s.Cfg.TurnstileSiteKey
	}
	w.Header().Set("Cache-Control", "public, max-age=60")
	voiceOpen := s.Store != nil && s.Voice.Enabled(r.Context())
	return httpx.JSON(w, http.StatusOK, map[string]any{
		"accounts": s.Cfg.AccountsEnabled(),
		"signIn": map[string]bool{
			"google": s.Cfg.GoogleEnabled(), "github": s.Cfg.GitHubEnabled(), "email": s.Cfg.EmailEnabled(),
		},
		"voice":            map[string]bool{"collection": voiceOpen, "guestCollection": voiceOpen && !s.Cfg.VoiceSignedInOnly},
		"turnstileSiteKey": siteKey,
	})
}

type statusRecorder struct {
	http.ResponseWriter
	status int
}

func (s *statusRecorder) WriteHeader(code int) {
	s.status = code
	s.ResponseWriter.WriteHeader(code)
}

// Unwrap lets http.ResponseController reach the connection.
func (s *statusRecorder) Unwrap() http.ResponseWriter { return s.ResponseWriter }

func isWrite(method string) bool {
	return method != http.MethodGet && method != http.MethodHead && method != http.MethodOptions
}

// authorise applies the route's level to the caller.
func authorise(route Route, p *auth.Principal) error {
	// An account awaiting deletion changes nothing, even on routes open to anyone.
	pending := p != nil && p.Status != "active" && !route.PendingDeletionOK
	if route.Level == Anyone && !(pending && isWrite(route.Method)) {
		return nil
	}
	if p == nil {
		return httpx.Fail(http.StatusUnauthorized, "unauthorized", "Sign in to continue.")
	}
	if p.Status != "active" && !route.PendingDeletionOK {
		return httpx.Fail(http.StatusForbidden, "deletion_pending", "This account is scheduled for deletion. Cancel it to continue.")
	}
	forbidden := httpx.Fail(http.StatusForbidden, "forbidden", "You do not have access to this.")
	switch {
	case route.Level == Recent && !p.Recent():
		return httpx.Fail(http.StatusForbidden, "recent_sign_in_required", "Sign in again to continue.")
	case route.Level == Moderator && !p.IsModerator():
		return forbidden
	case route.Level == Admin && !p.IsAdmin():
		return forbidden
	}
	return nil
}

func (s *Server) wrap(route Route) http.HandlerFunc {
	guard := httpx.CrossOriginProtection{TrustedOrigin: s.Cfg.PublicOrigin}
	pattern := route.Method + " " + route.Path
	public := route.Path == "/api/v1/health" || route.Path == "/api/v1/features"

	serve := func(w http.ResponseWriter, r *http.Request) error {
		write := isWrite(route.Method)
		if write {
			if err := guard.Check(r); err != nil {
				return err
			}
			if err := httpx.RequireContentType(r); err != nil {
				return err
			}
		}
		if !public {
			if s.Store == nil {
				return httpx.Unavailable("The database is not configured.")
			}
			if (write || route.Level != Anyone) && !s.Cfg.AccountsEnabled() {
				return httpx.Unavailable("Accounts and contributions are not configured.")
			}
		}

		timeout := route.Timeout
		if timeout == 0 {
			timeout = 5 * time.Second
		}
		if timeout > 15*time.Second {
			// Longer than the server's read and write deadlines.
			control := http.NewResponseController(w)
			_ = control.SetReadDeadline(time.Now().Add(timeout))
			_ = control.SetWriteDeadline(time.Now().Add(timeout + 5*time.Second))
		}
		ctx, cancel := context.WithTimeout(r.Context(), timeout)
		defer cancel()
		r = r.WithContext(ctx)

		if !public && s.Cfg.AccountsEnabled() {
			p, err := s.Sessions.Load(r)
			if err != nil {
				return err
			}
			if p != nil {
				if write {
					if err := auth.CheckCSRF(r, p); err != nil {
						return err
					}
				}
				r = r.WithContext(auth.WithPrincipal(r.Context(), p))
			}
		}
		if err := authorise(route, auth.From(r)); err != nil {
			return err
		}
		if route.BodyCap > 0 {
			r.Body = http.MaxBytesReader(w, r.Body, route.BodyCap)
		} else if write {
			r.Body = http.MaxBytesReader(w, r.Body, kib)
		}
		return route.Handler(w, r)
	}

	return func(w http.ResponseWriter, r *http.Request) {
		started := time.Now()
		rec := &statusRecorder{ResponseWriter: w, status: http.StatusOK}
		rec.Header().Set("Cache-Control", "no-store")
		rec.Header().Set("X-Content-Type-Options", "nosniff")
		defer func() {
			if v := recover(); v != nil {
				slog.Error("panic", "route", pattern, "value", v)
				httpx.WriteError(rec, pattern, httpx.Fail(http.StatusInternalServerError, "internal_error", "Something went wrong."))
			}
			// Route pattern, status and time only: no path, query, body, cookie, address or e-mail.
			slog.Info("request", "route", pattern, "status", rec.status, "ms", time.Since(started).Milliseconds())
		}()
		if err := serve(rec, r); err != nil {
			httpx.WriteError(rec, pattern, err)
		}
	}
}

// Handler builds the HTTP handler.
func (s *Server) Handler() http.Handler {
	mux := http.NewServeMux()
	for _, route := range s.Routes() {
		mux.HandleFunc(route.Method+" "+route.Path, s.wrap(route))
	}
	health := func(path string, h httpx.Handler) {
		mux.HandleFunc("GET "+path, func(w http.ResponseWriter, r *http.Request) {
			w.Header().Set("Cache-Control", "no-store")
			ctx, cancel := context.WithTimeout(r.Context(), 3*time.Second)
			defer cancel()
			if err := h(w, r.WithContext(ctx)); err != nil {
				httpx.WriteError(w, path, err)
			}
		})
	}
	health("/healthz", s.alive)
	health("/readyz", s.ready)
	mux.HandleFunc("/", func(w http.ResponseWriter, _ *http.Request) {
		httpx.WriteError(w, "/", httpx.NotFound())
	})
	return mux
}
