package auth

import (
	"context"
	"crypto/rand"
	"crypto/subtle"
	"errors"
	"fmt"
	"log/slog"
	"math/big"
	"net/http"
	"sync"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/config"
	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
	"github.com/Rajsitaula/akshar/website/api/internal/mail"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
	"github.com/Rajsitaula/akshar/website/api/internal/turnstile"
)

const (
	challengeLifetime = 10 * time.Minute
	maxCodeAttempts   = 5
	mailPerAddress    = 3
	mailPerDay        = 200
)

var (
	ruleMailIP   = httpx.Rule{Name: "email_start_ip", Max: 10, Window: time.Hour}
	ruleVerifyIP = httpx.Rule{Name: "email_verify_ip", Max: 30, Window: 10 * time.Minute}
)

// Service handles the sign-in endpoints.
type Service struct {
	Cfg       *config.Config
	Store     *store.Store
	Sessions  *Sessions
	Limiter   *httpx.Limiter
	Turnstile *turnstile.Verifier
	Mail          mail.Sender
	OAuth         *Providers
	HasVoiceGuest func(*http.Request) bool

	sending sync.WaitGroup
}

// Wait blocks until queued sign-in messages have been handed to the mail server.
func (s *Service) Wait() { s.sending.Wait() }

var errMailOff = httpx.Unavailable("E-mail sign-in is not configured.")

func sixDigits() string {
	n, err := rand.Int(rand.Reader, big.NewInt(1_000_000))
	if err != nil {
		panic("system random source failed: " + err.Error())
	}
	return fmt.Sprintf("%06d", n.Int64())
}

// EmailStart sends a link and a code. It answers 202 whether or not the address has an account.
func (s *Service) EmailStart(w http.ResponseWriter, r *http.Request) error {
	if !s.Cfg.EmailEnabled() || s.Mail == nil {
		return errMailOff
	}
	var in struct {
		Email          string `json:"email"`
		Locale         string `json:"locale"`
		ReturnTo       string `json:"returnTo"`
		TurnstileToken string `json:"turnstileToken"`
	}
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	email, ok := NormalizeEmail(in.Email)
	if !ok {
		return httpx.Invalid("Enter a valid e-mail address.")
	}
	if in.Locale == "" {
		in.Locale = "en"
	}
	if in.Locale != "en" && in.Locale != "ne" {
		return httpx.Invalid("locale must be en or ne.")
	}
	ip := httpx.ClientIP(r)
	if err := s.Limiter.Allow(ruleMailIP, ip); err != nil {
		return err
	}
	if err := s.Turnstile.Verify(r.Context(), in.TurnstileToken, ip); err != nil {
		return err
	}

	// Counted in the database, so a restart does not reset them.
	var recent, today int
	if err := s.Store.QueryRow(r.Context(), `SELECT
		COUNT(*) FILTER (WHERE email = $1 AND created_at > NOW() - INTERVAL '15 minutes'),
		COUNT(*)
		FROM auth_challenges WHERE kind = 'email_link' AND created_at > NOW() - INTERVAL '1 day'`, email).
		Scan(&recent, &today); err != nil {
		return err
	}
	if recent >= mailPerAddress {
		return httpx.TooMany(int((15 * time.Minute).Seconds()))
	}
	if today >= mailPerDay {
		return httpx.TooMany(int(time.Hour.Seconds()))
	}

	token, code := Random(32), sixDigits()
	if _, err := s.Store.Exec(r.Context(), `INSERT INTO auth_challenges (kind, secret_hash, otp_hash, email, data, expires_at)
		VALUES ('email_link', $1, $2, $3, $4, $5)`,
		hashToken(token), MAC(s.Cfg.AuthSecret, "otp", email+"|"+code), email,
		map[string]string{"returnTo": SafeReturnTo(in.ReturnTo)}, time.Now().Add(challengeLifetime)); err != nil {
		return err
	}

	// The token is in the fragment, so it never reaches a server or edge log, and the page
	// consumes it only on a button press, so a mail scanner cannot.
	message := mail.SignIn{To: email, Locale: in.Locale, Code: code, Link: s.Cfg.PublicOrigin + "/auth/confirm#t=" + token}
	s.sending.Add(1)
	go func() {
		defer s.sending.Done()
		ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
		defer cancel()
		if err := s.Mail.Send(ctx, message); err != nil {
			slog.Error("sign-in message could not be sent")
		}
	}()
	return httpx.JSON(w, http.StatusAccepted, nil)
}

// EmailVerify consumes a link token, or an address and its six-digit code.
func (s *Service) EmailVerify(w http.ResponseWriter, r *http.Request) error {
	if !s.Cfg.EmailEnabled() {
		return errMailOff
	}
	var in struct {
		Token string `json:"token"`
		Email string `json:"email"`
		Code  string `json:"code"`
	}
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	if err := s.Limiter.Allow(ruleVerifyIP, httpx.ClientIP(r)); err != nil {
		return err
	}
	invalid := httpx.Fail(http.StatusBadRequest, "invalid_code", "That link or code is wrong or has expired.")
	ctx := r.Context()

	var email, returnTo string
	switch {
	case in.Token != "" && in.Email == "" && in.Code == "":
		var data map[string]string
		err := s.Store.QueryRow(ctx, `UPDATE auth_challenges SET consumed_at = NOW()
			WHERE kind = 'email_link' AND secret_hash = $1 AND consumed_at IS NULL AND expires_at > NOW()
			RETURNING email, data`, hashToken(in.Token)).Scan(&email, &data)
		if errors.Is(err, pgx.ErrNoRows) {
			return invalid
		}
		if err != nil {
			return err
		}
		returnTo = data["returnTo"]
	case in.Token == "" && in.Email != "" && len(in.Code) == 6:
		address, ok := NormalizeEmail(in.Email)
		if !ok {
			return invalid
		}
		var outcome error
		// The attempt count must be committed even when the code is wrong.
		err := s.Store.Tx(ctx, func(tx pgx.Tx) error {
			var challengeID string
			var want []byte
			var attempts int
			var data map[string]string
			err := tx.QueryRow(ctx, `SELECT id, otp_hash, attempts, data FROM auth_challenges
				WHERE kind = 'email_link' AND email = $1 AND consumed_at IS NULL AND expires_at > NOW()
				ORDER BY created_at DESC LIMIT 1 FOR UPDATE`, address).Scan(&challengeID, &want, &attempts, &data)
			if errors.Is(err, pgx.ErrNoRows) {
				outcome = invalid
				return nil
			}
			if err != nil {
				return err
			}
			if attempts >= maxCodeAttempts {
				outcome = httpx.Fail(http.StatusTooManyRequests, "too_many_attempts", "Too many wrong codes. Ask for a new one.")
				return nil
			}
			right := subtle.ConstantTimeCompare(want, MAC(s.Cfg.AuthSecret, "otp", address+"|"+in.Code)) == 1
			if !right {
				outcome = invalid
			}
			email, returnTo = address, data["returnTo"]
			_, err = tx.Exec(ctx, `UPDATE auth_challenges SET attempts = attempts + 1,
				consumed_at = CASE WHEN $2 THEN NOW() END WHERE id = $1`, challengeID, right)
			return err
		})
		if err != nil {
			return err
		}
		if outcome != nil {
			return outcome
		}
	default:
		return httpx.Invalid("Send either token, or email and a six-digit code.")
	}

	current := From(r)
	var userID string
	if err := s.Store.Tx(ctx, func(tx pgx.Tx) (err error) {
		userID, err = resolve(ctx, tx, identity{Provider: "email", Subject: email, Email: email}, current, false)
		return err
	}); err != nil {
		return err
	}
	if err := s.Sessions.Start(w, r, userID, "email"); err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"returnTo": SafeReturnTo(returnTo)})
}
