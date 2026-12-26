package auth

import "testing"

func TestSafeReturnTo(t *testing.T) {
	for in, want := range map[string]string{
		"/lab?x=1": "/lab?x=1", "/": "/", "": "/", "//evil.example": "/", "/\\evil.example": "/",
		"https://evil.example": "/", "javascript:alert(1)": "/", "/a\r\nSet-Cookie: x": "/", "lab": "/",
	} {
		if got := SafeReturnTo(in); got != want {
			t.Errorf("SafeReturnTo(%q) = %q, want %q", in, got, want)
		}
	}
}

func TestNormalizeEmail(t *testing.T) {
	if got, ok := NormalizeEmail("  Some.One+tag@Example.COM "); !ok || got != "some.one+tag@example.com" {
		t.Errorf("dots and plus must survive: %q %v", got, ok)
	}
	for _, bad := range []string{"", "a", "a@", "Name <a@b.co>", "a@b@c", "a b@c.co"} {
		if _, ok := NormalizeEmail(bad); ok {
			t.Errorf("accepted %q", bad)
		}
	}
}
