package auth

import (
	"net/http/httptest"
	"testing"
)

func TestFingerprintIsTheNetworkOnly(t *testing.T) {
	of := func(ip, agent string) string {
		r := httptest.NewRequest("POST", "/", nil)
		r.Header.Set("X-Akshar-Client-IP", ip)
		r.Header.Set("User-Agent", agent)
		return Fingerprint([]byte("secret"), r)
	}
	base := of("203.0.113.7", "one")
	if base != of("203.0.113.7", "two") || base != of("::ffff:203.0.113.7", "one") {
		t.Error("the User-Agent or the address form changed the fingerprint")
	}
	if base == of("203.0.113.8", "one") {
		t.Error("two IPv4 addresses share a fingerprint")
	}
	v6 := of("2001:db8:1:2::1", "one")
	if v6 != of("2001:db8:1:2:ffff::9", "two") || v6 == of("2001:db8:1:3::1", "one") {
		t.Error("an IPv6 visitor must be the /64")
	}
}
