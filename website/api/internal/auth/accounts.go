package auth

import (
	"context"
	"errors"
	"net/http"
	netmail "net/mail"
	"strings"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
	"github.com/Rajsitaula/akshar/website/api/internal/nepali"
)

// NormalizeEmail trims and lower-cases an address; dots and + suffixes are left alone.
func NormalizeEmail(raw string) (string, bool) {
	email := strings.ToLower(strings.TrimSpace(raw))
	if len(email) > 254 {
		return "", false
	}
	parsed, err := netmail.ParseAddress(email)
	if err != nil || parsed.Address != email || strings.Count(email, "@") != 1 {
		return "", false
	}
	return email, true
}

// identity is a sign-in method the caller has just proven control of. Email is verified.
type identity struct {
	Provider, Subject, Email, Name string
}

var (
	// errLinkRequired: the address belongs to an account that must be signed in to first.
	errLinkRequired = httpx.Fail(http.StatusConflict, "link_required",
		"An account with this address already exists. Sign in the way you did before, then link this method.")
	errRecentSignIn = httpx.Fail(http.StatusForbidden, "recent_sign_in_required",
		"Sign in again to change your sign-in methods.")
	errIdentityInUse = httpx.Fail(http.StatusConflict, "identity_in_use",
		"That sign-in method belongs to another account.")
	errProviderLinked = httpx.Fail(http.StatusConflict, "provider_already_linked",
		"A sign-in method of that kind is already linked.")
	errAccountDisabled = httpx.Fail(http.StatusForbidden, "account_disabled", "This account is disabled.")
)

// resolve maps a proven identity to an account, following the linking rules: never a second
// account for an address that already has one, and never a silent link from an OAuth provider.
func resolve(ctx context.Context, tx pgx.Tx, id identity, current *Principal, link bool) (string, error) {
	var userID, status string
	err := tx.QueryRow(ctx, `SELECT u.id, u.status FROM auth_identities i JOIN users u ON u.id = i.user_id
		WHERE i.provider = $1 AND i.provider_subject = $2`, id.Provider, id.Subject).Scan(&userID, &status)
	switch {
	case err == nil:
		if status == "disabled" || status == "deleted" {
			return "", errAccountDisabled
		}
		if link && current != nil && current.UserID != userID {
			return "", errIdentityInUse
		}
		_, err = tx.Exec(ctx, `UPDATE auth_identities SET last_used_at = NOW() WHERE provider = $1 AND provider_subject = $2`,
			id.Provider, id.Subject)
		return userID, err
	case !errors.Is(err, pgx.ErrNoRows):
		return "", err
	}

	add := func(userID string) (string, error) {
		tag, err := tx.Exec(ctx, `INSERT INTO auth_identities (user_id, provider, provider_subject, email, email_verified, last_used_at)
			VALUES ($1, $2, $3, $4, TRUE, NOW()) ON CONFLICT (user_id, provider) DO NOTHING`,
			userID, id.Provider, id.Subject, id.Email)
		if err != nil {
			return "", err
		}
		if tag.RowsAffected() == 0 {
			// A second e-mail address cannot replace the first, but the account holder has
			// proven control of this one, so signing in still works.
			if id.Provider == "email" && !link {
				return userID, nil
			}
			return "", errProviderLinked
		}
		return userID, nil
	}

	if link && current != nil {
		if !current.Recent() {
			return "", errRecentSignIn
		}
		return add(current.UserID)
	}

	err = tx.QueryRow(ctx, `SELECT id, status FROM users WHERE lower(primary_email) = $1`, id.Email).Scan(&userID, &status)
	switch {
	case err == nil:
		if status == "disabled" || status == "deleted" {
			return "", errAccountDisabled
		}
		if id.Provider != "email" {
			return "", errLinkRequired
		}
		return add(userID)
	case !errors.Is(err, pgx.ErrNoRows):
		return "", err
	}

	if current != nil {
		// Signed in, and the identity is new: linking it is the only reading that does not
		// silently create a duplicate account.
		if id.Provider != "email" {
			return "", errLinkRequired
		}
		if !current.Recent() {
			return "", errRecentSignIn
		}
		return add(current.UserID)
	}

	var displayName *string
	if name := nepali.Clean(id.Name); name != "" && len([]rune(name)) <= 60 && len(nepali.DetectPII(name)) == 0 {
		displayName = &name
	}
	if err := tx.QueryRow(ctx, `INSERT INTO users (primary_email, email_verified_at, display_name)
		VALUES ($1, NOW(), $2) RETURNING id`, id.Email, displayName).Scan(&userID); err != nil {
		return "", err
	}
	return add(userID)
}
