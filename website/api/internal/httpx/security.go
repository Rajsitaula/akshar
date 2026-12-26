package httpx

import (
	"mime"
	"net/http"
	"net/url"
)

// CrossOriginProtection refuses cross-site state-changing requests, following the algorithm of
// Go 1.25's http.CrossOriginProtection (not available on the Go 1.22 this module targets).
// trustedOrigin is AKSHAR_PUBLIC_ORIGIN: the forwarder changes Host, so a same-origin browser
// request is recognised by its Origin.
type CrossOriginProtection struct{ TrustedOrigin string }

// Check returns nil when the request may proceed.
func (c CrossOriginProtection) Check(r *http.Request) error {
	switch r.Method {
	case http.MethodGet, http.MethodHead, http.MethodOptions:
		return nil
	}
	origin := r.Header.Get("Origin")
	trusted := origin != "" && origin == c.TrustedOrigin

	switch r.Header.Get("Sec-Fetch-Site") {
	case "":
		// No fetch metadata: an older browser sends Origin, a non-browser client sends neither.
		if origin == "" || trusted {
			return nil
		}
		if u, err := url.Parse(origin); err == nil && u.Host == r.Host {
			return nil
		}
	case "same-origin", "none":
		return nil
	default:
		if trusted {
			return nil
		}
	}
	return Fail(http.StatusForbidden, "csrf_failed", "Cross-origin request refused.")
}

// RequireContentType is the second CSRF layer: a form post cannot send these types.
func RequireContentType(r *http.Request) error {
	switch r.Method {
	case http.MethodPost, http.MethodPut, http.MethodPatch:
	case http.MethodDelete:
		if r.ContentLength == 0 && r.Header.Get("Content-Type") == "" {
			return nil
		}
	default:
		return nil
	}
	mediaType, _, err := mime.ParseMediaType(r.Header.Get("Content-Type"))
	if err == nil && (mediaType == "application/json" || mediaType == "audio/wav") {
		return nil
	}
	return Fail(http.StatusUnsupportedMediaType, "unsupported_media_type",
		"Content-Type must be application/json or audio/wav.")
}
