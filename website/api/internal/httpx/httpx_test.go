package httpx

import (
	"errors"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestCrossOriginProtection(t *testing.T) {
	guard := CrossOriginProtection{TrustedOrigin: "https://projectakshar.org"}
	cases := []struct {
		name, method, origin, site string
		ok                         bool
	}{
		{"safe method from anywhere", "GET", "https://evil.example", "cross-site", true},
		{"same-origin fetch", "POST", "https://projectakshar.org", "same-origin", true},
		{"user initiated", "POST", "", "none", true},
		{"cross-site", "POST", "https://evil.example", "cross-site", false},
		{"sibling subdomain", "POST", "https://evil.projectakshar.org", "same-site", false},
		{"trusted origin, cross-site label", "POST", "https://projectakshar.org", "cross-site", true},
		{"old browser, trusted", "POST", "https://projectakshar.org", "", true},
		{"old browser, foreign", "POST", "https://evil.example", "", false},
		{"old browser, host match", "DELETE", "http://api:8080", "", true},
		{"null origin", "POST", "null", "", false},
		{"non-browser client", "PUT", "", "", true},
	}
	for _, tc := range cases {
		r := httptest.NewRequest(tc.method, "http://api:8080/api/v1/x", nil)
		if tc.origin != "" {
			r.Header.Set("Origin", tc.origin)
		}
		if tc.site != "" {
			r.Header.Set("Sec-Fetch-Site", tc.site)
		}
		if err := guard.Check(r); (err == nil) != tc.ok {
			t.Errorf("%s: err=%v, want ok=%v", tc.name, err, tc.ok)
		}
	}
}

func TestRequireContentType(t *testing.T) {
	for contentType, ok := range map[string]bool{
		"application/json": true, "application/json; charset=utf-8": true, "audio/wav": true,
		"text/plain": false, "application/x-www-form-urlencoded": false, "multipart/form-data; boundary=x": false, "": false,
	} {
		r := httptest.NewRequest(http.MethodPost, "/", strings.NewReader("{}"))
		if contentType != "" {
			r.Header.Set("Content-Type", contentType)
		}
		if err := RequireContentType(r); (err == nil) != ok {
			t.Errorf("%q: %v", contentType, err)
		}
	}
	if err := RequireContentType(httptest.NewRequest(http.MethodDelete, "/", nil)); err != nil {
		t.Errorf("bodyless DELETE refused: %v", err)
	}
}

func TestLimiter(t *testing.T) {
	now := time.Unix(1_700_000_000, 0)
	l := NewLimiter()
	l.Now = func() time.Time { return now }
	rule := Rule{Name: "t", Max: 2, Window: time.Minute}
	for i := 0; i < 2; i++ {
		if err := l.Allow(rule, "a"); err != nil {
			t.Fatal(err)
		}
	}
	var limited *Error
	if err := l.Allow(rule, "a"); !errors.As(err, &limited) || limited.Status != 429 || limited.RetryAfter != 60 {
		t.Fatalf("want 429 with Retry-After 60, got %v", err)
	}
	if err := l.Allow(rule, "b"); err != nil {
		t.Fatal("another key shares the bucket")
	}
	now = now.Add(61 * time.Second)
	if err := l.Allow(rule, "a"); err != nil {
		t.Fatal("window did not slide")
	}
}

func TestDecodeRejectsUnknownFieldsAndTrailingData(t *testing.T) {
	var into struct {
		A string `json:"a"`
	}
	for _, body := range []string{`{"a":"x","b":1}`, `{"a":"x"}{"a":"y"}`, `nonsense`, "{\"a\":\"\xff\"}"} {
		if err := DecodeBytes([]byte(body), &into); err == nil {
			t.Errorf("accepted %q", body)
		}
	}
	if err := DecodeBytes([]byte(`{"a":"x"}`), &into); err != nil || into.A != "x" {
		t.Fatal(err)
	}
}
