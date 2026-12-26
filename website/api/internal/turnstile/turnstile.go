// Package turnstile verifies Cloudflare Turnstile tokens for anonymous writes.
package turnstile

import (
	"context"
	"encoding/json"
	"net/http"
	"net/url"
	"strings"
	"time"

	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
)

// SiteverifyURL is Cloudflare's verification endpoint.
const SiteverifyURL = "https://challenges.cloudflare.com/turnstile/v0/siteverify"

// Verifier fails closed: with no secret, only a dev configuration passes.
type Verifier struct {
	Secret string
	Dev    bool
	URL    string
	Client *http.Client
}

// Verify returns nil when the token is good.
func (v *Verifier) Verify(ctx context.Context, token, remoteIP string) error {
	if v.Secret == "" {
		if v.Dev {
			return nil
		}
		return httpx.Unavailable("Anonymous submissions are not available. Sign in to contribute.")
	}
	token = strings.TrimSpace(token)
	if token == "" || len(token) > 2048 {
		return httpx.Fail(http.StatusBadRequest, "turnstile_failed", "Please complete the human verification challenge.")
	}
	form := url.Values{"secret": {v.Secret}, "response": {token}}
	if remoteIP != "" {
		form.Set("remoteip", remoteIP)
	}
	ctx, cancel := context.WithTimeout(ctx, 4*time.Second)
	defer cancel()
	target := v.URL
	if target == "" {
		target = SiteverifyURL
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, target, strings.NewReader(form.Encode()))
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	client := v.Client
	if client == nil {
		client = http.DefaultClient
	}
	unreachable := httpx.Fail(http.StatusServiceUnavailable, "turnstile_unreachable",
		"Unable to reach the human verification service. Please retry.")
	res, err := client.Do(req)
	if err != nil {
		return unreachable
	}
	defer res.Body.Close()
	var payload struct {
		Success bool `json:"success"`
	}
	if res.StatusCode != http.StatusOK || json.NewDecoder(res.Body).Decode(&payload) != nil {
		return unreachable
	}
	if !payload.Success {
		return httpx.Fail(http.StatusBadRequest, "turnstile_failed", "Human verification failed or expired. Please retry.")
	}
	return nil
}
