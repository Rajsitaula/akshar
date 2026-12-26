// Package nepali ports the Lab's word rules and privacy filters from
// website/src/lib/server/{devanagari,validation}.ts. website/spec/nepali-validation-vectors.json
// is run by both test suites; change the two implementations together.
package nepali

import (
	"sort"
	"strings"
	"unicode"
	"unicode/utf16"

	"golang.org/x/text/unicode/norm"
)

const (
	// MaxWordLength is the longest single word, in UTF-16 code units as in the TypeScript.
	MaxWordLength = 40
	// MaxPhraseLength is the longest headword or phrase.
	MaxPhraseLength = 80

	zwnj    = '\u200C'
	zwj     = '\u200D'
	halanta = 0x094d
	nukta   = 0x093c
	letterA = 0x0905
)

var fakeVowels = [][2]string{
	{"\u0905\u093E", "\u0906"},
	{"\u0905\u094B", "\u0913"},
	{"\u0905\u094C", "\u0914"},
	{"\u0905\u0947", "\u090F"},
	{"\u0905\u0948", "\u0910"},
	{"\u090F\u0947", "\u0910"},
}

func between(c, lo, hi rune) bool { return c >= lo && c <= hi }

func isConsonant(c rune) bool {
	return between(c, 0x0915, 0x0939) || between(c, 0x0958, 0x095f) || between(c, 0x0979, 0x097f)
}

func isLetter(c rune) bool {
	return isConsonant(c) || between(c, 0x0904, 0x0914) || c == 0x0960 || c == 0x0961 ||
		between(c, 0x0972, 0x0977) || c == 0x0950
}

func isMatra(c rune) bool {
	return c == 0x093a || c == 0x093b || between(c, 0x093e, 0x094c) || c == 0x094e || c == 0x094f ||
		between(c, 0x0955, 0x0957) || c == 0x0962 || c == 0x0963
}

func isSign(c rune) bool  { return between(c, 0x0900, 0x0903) }
func isVedic(c rune) bool { return between(c, 0x0951, 0x0954) || between(c, 0xa8e0, 0xa8f1) }

func isCombining(c rune) bool {
	return isSign(c) || c == nukta || isMatra(c) || c == halanta || isVedic(c)
}

func isDigit(c rune) bool { return between(c, 0x30, 0x39) || between(c, 0x0966, 0x096f) }

// isSpace matches JavaScript's \s, which is wider than RE2's and unicode.IsSpace.
func isSpace(c rune) bool {
	return c == 0xfeff || (c != 0x85 && unicode.IsSpace(c))
}

// collapseSpace is JavaScript's replace(/\s+/g, ' ').trim().
func collapseSpace(s string) string {
	return strings.Join(strings.FieldsFunc(s, isSpace), " ")
}

func utf16Len(s string) int { return len(utf16.Encode([]rune(s))) }

func markRank(c rune) int {
	switch {
	case c == nukta:
		return 0
	case c == halanta || isMatra(c):
		return 1
	case isSign(c):
		return 2
	case isVedic(c):
		return 3
	}
	return 1
}

func reorderMarks(text string) string {
	chars := []rune(text)
	for i := 0; i < len(chars); {
		if !isCombining(chars[i]) {
			i++
			continue
		}
		j := i
		for j < len(chars) && isCombining(chars[j]) {
			j++
		}
		if j-i > 1 {
			run := chars[i:j]
			sort.SliceStable(run, func(a, b int) bool { return markRank(run[a]) < markRank(run[b]) })
		}
		i = j
	}
	return string(chars)
}

func isJoiner(c rune) bool { return c == zwj || c == zwnj }

// cleanJoiners keeps a joiner only when it is inside a word and next to a halanta.
func cleanJoiners(token string) string {
	if !strings.ContainsRune(token, zwj) && !strings.ContainsRune(token, zwnj) {
		return token
	}
	all := []rune(token)
	collapsed := make([]rune, 0, len(all))
	for i, c := range all {
		if isJoiner(c) && i > 0 && isJoiner(all[i-1]) {
			continue
		}
		collapsed = append(collapsed, c)
	}
	out := make([]rune, 0, len(collapsed))
	for i, c := range collapsed {
		if isJoiner(c) {
			if i == 0 || i == len(collapsed)-1 {
				continue
			}
			if collapsed[i-1] != halanta && collapsed[i+1] != halanta {
				continue
			}
		}
		out = append(out, c)
	}
	return string(out)
}

func hasDevanagariBlock(s string) bool {
	for _, c := range s {
		if between(c, 0x0900, 0x097f) {
			return true
		}
	}
	return false
}

// Normalize is the canonical form of a word or phrase, as the dictionary pipeline stores it.
func Normalize(raw string) string {
	text := strings.Map(func(c rune) rune {
		if c == 0xfeff || c == 0x200b || c == 0x00ad {
			return -1
		}
		return c
	}, raw)
	text = norm.NFC.String(collapseSpace(text))
	for _, pair := range fakeVowels {
		text = strings.ReplaceAll(text, pair[0], pair[1])
	}
	if hasDevanagariBlock(text) {
		text = strings.ReplaceAll(text, "\u2013", "-")
		text = strings.ReplaceAll(text, ":", "\u0903")
		text = reorderMarks(text)
	}
	words := strings.Split(text, " ")
	for i, word := range words {
		parts := strings.Split(word, "-")
		for j, part := range parts {
			parts[j] = cleanJoiners(part)
		}
		words[i] = strings.Join(parts, "-")
	}
	return strings.Join(words, " ")
}

// CheckToken returns "" for a well-formed word, otherwise the pipeline's rejection reason.
func CheckToken(token string) string {
	if token == "" {
		return "empty"
	}
	if utf16Len(token) > MaxWordLength {
		return "too_long"
	}
	cps := []rune(token)
	hasLetter := false
	prev := rune(-1)
	for i, c := range cps {
		if isDigit(c) {
			return "contains_digit"
		}
		if isJoiner(c) {
			if i == 0 || i == len(cps)-1 {
				return "dangling_joiner"
			}
			if cps[i-1] != halanta && cps[i+1] != halanta {
				return "dangling_joiner"
			}
			prev = c
			continue
		}
		if between(c, 0x0964, 0x0965) || c == 0x0970 || c == 0x0971 {
			return "contains_punctuation"
		}
		if !between(c, 0x0900, 0x097f) {
			return "non_devanagari"
		}
		if isLetter(c) {
			hasLetter = true
		}
		if i == 0 && (isMatra(c) || isSign(c) || isVedic(c) || c == halanta || c == nukta || c == 0x093d) {
			return "leading_combining_mark"
		}
		switch {
		case c == halanta:
			if prev == halanta {
				return "double_halant"
			}
			if isMatra(prev) {
				return "matra_plus_halant"
			}
			if !isConsonant(prev) && prev != nukta && prev != letterA {
				return "invalid_halant_sequence"
			}
		case isMatra(c):
			if prev == halanta {
				return "halant_plus_matra"
			}
			if !isConsonant(prev) && prev != nukta {
				return "invalid_matra_sequence"
			}
		case c == nukta && !isConsonant(prev):
			return "invalid_nukta_sequence"
		}
		prev = c
	}
	if !hasLetter {
		return "no_devanagari_letter"
	}
	return ""
}

// CheckEntry is the strict check for a normalized word, hyphen compound or phrase.
func CheckEntry(entry string) string {
	if entry == "" {
		return "empty"
	}
	if utf16Len(entry) > MaxPhraseLength {
		return "too_long"
	}
	for _, word := range strings.Split(entry, " ") {
		for _, part := range strings.Split(word, "-") {
			if reason := CheckToken(part); reason != "" {
				return reason
			}
		}
	}
	return ""
}

// CheckJudgedText is the lenient check for text that is itself under judgement.
func CheckJudgedText(entry string) string {
	if entry == "" {
		return "empty"
	}
	if utf16Len(entry) > MaxPhraseLength {
		return "too_long"
	}
	punct := false
	for _, c := range entry {
		if !(between(c, 0x0900, 0x097f) || between(c, 0xa8e0, 0xa8ff) || isJoiner(c) || c == ' ' || c == '-') {
			return "non_devanagari"
		}
		if between(c, 0x0964, 0x096f) {
			punct = true
		}
	}
	if punct {
		return "contains_punctuation_or_digit"
	}
	return ""
}

// NearDuplicateKey collides spellings that Nepali writers commonly confuse. It flags and groups;
// it never merges or blocks.
func NearDuplicateKey(entry string) string {
	return strings.Map(func(c rune) rune {
		switch c {
		case zwj, zwnj, ' ', '-':
			return -1
		case 0x0901:
			return 0x0902
		case 0x0940:
			return 0x093f
		case 0x0942:
			return 0x0941
		case 0x0908:
			return 0x0907
		case 0x090a:
			return 0x0909
		case 0x0935:
			return 0x092c
		case 0x0936, 0x0937:
			return 0x0938
		}
		return c
	}, Normalize(entry))
}

// GroupKey is the near-duplicate key of the Nepali side with punctuation removed. It decides the
// dataset split, so that the same sentence with different punctuation never crosses splits.
func GroupKey(text string) string {
	stripped := strings.Map(func(c rune) rune {
		if c == 0x0964 || c == 0x0965 || c == 0x0970 {
			return ' '
		}
		if c != zwj && c != zwnj && (unicode.IsPunct(c) || unicode.IsSymbol(c)) {
			return ' '
		}
		return unicode.ToLower(c)
	}, text)
	return NearDuplicateKey(stripped)
}
