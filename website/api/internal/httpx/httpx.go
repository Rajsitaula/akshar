// Package httpx holds the request and response conventions shared by every /api/v1 handler.
package httpx

import (
	"encoding/base64"
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"net"
	"net/http"
	"net/netip"
	"strconv"
	"strings"
	"unicode/utf8"
)

// Handler is an endpoint that reports failure by returning an error.
type Handler func(w http.ResponseWriter, r *http.Request) error

// Error is a failure the client is told about. Anything else becomes a plain 500.
type Error struct {
	Status     int
	Code       string
	Messages   []string
	ExistingID string
	RetryAfter int
}

func (e *Error) Error() string { return e.Code + ": " + strings.Join(e.Messages, "; ") }

// Fail builds a client-facing error.
func Fail(status int, code string, messages ...string) *Error {
	return &Error{Status: status, Code: code, Messages: messages}
}

// Invalid is a 400 validation failure.
func Invalid(messages ...string) *Error {
	return Fail(http.StatusBadRequest, "validation_failed", messages...)
}

// NotFound is the 404 used both for missing records and for records the caller may not see.
func NotFound() *Error { return Fail(http.StatusNotFound, "not_found", "Not found.") }

// Unavailable is returned while a feature is not configured.
func Unavailable(message string) *Error {
	return Fail(http.StatusServiceUnavailable, "feature_unavailable", message)
}

// TooMany is a 429 with Retry-After.
func TooMany(retryAfterSeconds int) *Error {
	e := Fail(http.StatusTooManyRequests, "rate_limited", "Too many requests. Please wait and try again.")
	e.RetryAfter = retryAfterSeconds
	return e
}

// JSON writes a success body; "ok": true is added.
func JSON(w http.ResponseWriter, status int, body map[string]any) error {
	if body == nil {
		body = map[string]any{}
	}
	body["ok"] = true
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	return json.NewEncoder(w).Encode(body)
}

// WriteError writes the failure shape the website already uses.
func WriteError(w http.ResponseWriter, route string, err error) {
	var e *Error
	if !errors.As(err, &e) {
		var tooLarge *http.MaxBytesError
		if errors.As(err, &tooLarge) {
			e = Fail(http.StatusRequestEntityTooLarge, "too_large", "Request body is too large.")
		} else {
			// The route pattern only: never the path, query, body or caller.
			slog.Error("request failed", "route", route, "error", err)
			e = Fail(http.StatusInternalServerError, "internal_error", "Something went wrong.")
		}
	}
	var existing any
	if e.ExistingID != "" {
		existing = e.ExistingID
	}
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	if e.RetryAfter > 0 {
		w.Header().Set("Retry-After", strconv.Itoa(e.RetryAfter))
	}
	w.WriteHeader(e.Status)
	_ = json.NewEncoder(w).Encode(map[string]any{
		"ok": false, "code": e.Code, "errors": e.Messages, "existingId": existing,
	})
}

// Decode reads exactly one JSON object with no unknown fields. The caller sets the size cap.
func Decode(r *http.Request, into any) error {
	raw, err := io.ReadAll(r.Body)
	if err != nil {
		return err
	}
	return DecodeBytes(raw, into)
}

// DecodeBytes is Decode for a body already read, such as a submission payload.
func DecodeBytes(raw []byte, into any) error {
	if !utf8.Valid(raw) {
		return Fail(http.StatusBadRequest, "invalid_json", "Request body must be UTF-8 JSON.")
	}
	dec := json.NewDecoder(strings.NewReader(string(raw)))
	dec.DisallowUnknownFields()
	if err := dec.Decode(into); err != nil {
		return Fail(http.StatusBadRequest, "invalid_json", "Request body must be valid JSON with known fields only.")
	}
	if _, err := dec.Token(); err != io.EOF {
		return Fail(http.StatusBadRequest, "invalid_json", "Request body must be a single JSON value.")
	}
	return nil
}

// ClientIP is the address the website's forwarder saw. The api has no published port, so only the
// forwarder can set the header.
func ClientIP(r *http.Request) string {
	if ip := strings.TrimSpace(r.Header.Get("X-Akshar-Client-IP")); ip != "" && net.ParseIP(ip) != nil {
		return ip
	}
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return host
}

// ClientNetwork is the part of the client address that one visitor cannot change at will: an IPv4
// address whole, an IPv6 address cut to the /64 that a single connection is normally given.
func ClientNetwork(r *http.Request) string {
	ip := ClientIP(r)
	addr, err := netip.ParseAddr(ip)
	if err != nil {
		return ip
	}
	addr = addr.Unmap().WithZone("")
	if addr.Is4() {
		return addr.String()
	}
	return netip.PrefixFrom(addr, 64).Masked().String()
}

// Page reads ?cursor=&limit= (default 20, at most 100).
func Page(r *http.Request) (offset, limit int, err error) {
	limit = 20
	if raw := r.URL.Query().Get("limit"); raw != "" {
		n, convErr := strconv.Atoi(raw)
		if convErr != nil || n < 1 {
			return 0, 0, Invalid("limit must be a positive integer.")
		}
		limit = min(n, 100)
	}
	if raw := r.URL.Query().Get("cursor"); raw != "" {
		decoded, decErr := base64.RawURLEncoding.DecodeString(raw)
		n, convErr := strconv.Atoi(string(decoded))
		if decErr != nil || convErr != nil || n < 0 || n > 1_000_000 {
			return 0, 0, Invalid("cursor is not valid.")
		}
		offset = n
	}
	return offset, limit, nil
}

// NextCursor is non-nil when the query, asked for limit+1 rows, returned more than limit.
func NextCursor(offset, limit, got int) any {
	if got <= limit {
		return nil
	}
	return base64.RawURLEncoding.EncodeToString([]byte(strconv.Itoa(offset + limit)))
}
