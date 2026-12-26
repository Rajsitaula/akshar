package nepali

import (
	"regexp"
	"strings"
	"unicode"

	"golang.org/x/text/unicode/norm"
)

var (
	emailRe      = regexp.MustCompile(`(?i)\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b`)
	phoneNepalRe = regexp.MustCompile(`(?:\+977[\s-]?|00977[\s-]?|0)?(?:9[678]\d[\s-]?\d{3}[\s-]?\d{4})\b`)
	phoneIntlRe  = regexp.MustCompile(`\+\d{1,3}[\s.-]?(?:\(?\d{2,4}\)?[\s.-]?){2,4}\d{2,4}\b`)
	phoneRe      = regexp.MustCompile(`\b\d{3}[\s.-]\d{3}[\s.-]\d{4}\b`)
	cardRe       = regexp.MustCompile(`(?:\d[\s-]?){13,19}`)
	secretRe     = regexp.MustCompile(`(?i)\b(?:password|passwd|pwd|secret|api[_-]?key|access[_-]?token|otp|pin)\s*[:=]\s*\S+`)
	tokenRe      = regexp.MustCompile(`\b(?:ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|sk-[A-Za-z0-9]{16,}|AKIA[0-9A-Z]{16}|Bearer\s+[A-Za-z0-9._-]{20,}|eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,})\b`)
	urlRe        = regexp.MustCompile(`(?i)https?://\S+|www\.\S+`)
	halantaRunRe = regexp.MustCompile("\u094D{2,}")
)

// NormalizeText is the contribution form's normalizeDevanagariText.
func NormalizeText(raw string) string {
	return collapseSpace(halantaRunRe.ReplaceAllString(norm.NFC.String(raw), "\u094D"))
}

// Clean trims, collapses white space and NFC-normalises free text.
func Clean(raw string) string { return collapseSpace(norm.NFC.String(raw)) }

// DetectPII names the kinds of personal or secret data found in text.
func DetectPII(text string) []string {
	if text == "" {
		return nil
	}
	// Phone and card numbers are as readable in Nepali digits as in ASCII ones. RE2's \s is
	// ASCII only, so other white space is folded first.
	text = strings.Map(func(c rune) rune {
		if c >= 0x0966 && c <= 0x096f {
			return '0' + (c - 0x0966)
		}
		if isSpace(c) {
			return ' '
		}
		return c
	}, text)

	var reasons []string
	if emailRe.MatchString(text) {
		reasons = append(reasons, "email address")
	}
	if phoneNepalRe.MatchString(text) || phoneIntlRe.MatchString(text) || phoneRe.MatchString(text) {
		reasons = append(reasons, "phone number")
	}
	for _, candidate := range cardRe.FindAllString(text, -1) {
		digits := 0
		for _, c := range candidate {
			if c >= '0' && c <= '9' {
				digits++
			}
		}
		if digits >= 13 && digits <= 19 {
			reasons = append(reasons, "payment card or long numeric identifier")
			break
		}
	}
	if secretRe.MatchString(text) || tokenRe.MatchString(text) {
		reasons = append(reasons, "password, secret, or API token")
	}
	return reasons
}

// hasRepeatedRun reports eight or more identical characters in a row. RE2 has no
// backreferences, so this is the loop form of /(.)\1{7,}/u.
func hasRepeatedRun(text string) bool {
	var prev rune = -1
	run := 0
	for _, c := range text {
		if c == '\n' || c == '\r' || c == 0x2028 || c == 0x2029 {
			prev, run = -1, 0
			continue
		}
		if c == prev {
			run++
		} else {
			prev, run = c, 1
		}
		if run >= 8 {
			return true
		}
	}
	return false
}

// DetectSpam returns "" for acceptable text, otherwise the reason shown to the person.
func DetectSpam(text string) string {
	if text == "" {
		return ""
	}
	for _, c := range text {
		if c <= 0x08 || c == 0x0b || c == 0x0c || (c >= 0x0e && c <= 0x1f) || c == 0x7f {
			return "Contains unsupported control characters."
		}
	}
	if hasRepeatedRun(text) {
		return "Contains excessive repeated characters."
	}
	urls := urlRe.FindAllString(text, -1)
	if len(urls) >= 2 {
		return "Multiple URLs are not permitted in language submissions."
	}
	if len(urls) == 1 && utf16Len(text) < 40 {
		return "Standalone links are not permitted as linguistic submissions."
	}
	return ""
}

// HasDevanagari reports whether text contains a character of the Devanagari block.
func HasDevanagari(text string) bool { return hasDevanagariBlock(text) }

// HasLatin reports whether text contains an ASCII letter.
func HasLatin(text string) bool {
	for _, c := range text {
		if c < 0x80 && unicode.IsLetter(c) {
			return true
		}
	}
	return false
}
