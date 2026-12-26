package voice

import (
	"context"
	"regexp"
	"slices"
	"strings"
	"unicode"

	"golang.org/x/text/unicode/norm"

	"github.com/Rajsitaula/akshar/website/api/internal/nepali"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
)

// ModerationTerm is one entry of the dictionary administrators edit in voice_moderation_terms.
type ModerationTerm struct {
	ID             string `json:"id"`
	Term           string `json:"term"`
	NormalizedTerm string `json:"normalizedTerm"`
	Language       string `json:"language"`
	Category       string `json:"category"`
	Severity       string `json:"severity"`
	MatchMode      string `json:"matchMode"`
	Notes          string `json:"notes"`
	Active         bool   `json:"active"`
}

// ModerationMatch is one finding. Snippet is the matching words after normalization; for personal
// information it names the kind only, so the flags never hold a second copy of a phone number.
type ModerationMatch struct {
	Term     string `json:"term"`
	Language string `json:"language"`
	Category string `json:"category"`
	Severity string `json:"severity"`
	Source   string `json:"source"`
	Snippet  string `json:"snippet"`
}

// ModerationResult is what the transcripts of one recording contain. Quarantine hides the
// recording from community reviewers until a moderator has looked at it.
type ModerationResult struct {
	Flagged    bool              `json:"flagged"`
	Quarantine bool              `json:"quarantine"`
	Matches    []ModerationMatch `json:"matches"`
}

const (
	severityQuarantine = "quarantine"
	categoryPII        = "pii"
)

// benign are ordinary words that a short or stem term could catch by accident.
var benign = func() map[string]bool {
	set := map[string]bool{}
	for _, w := range strings.Fields(`
		class classes classic classical classroom glass grass mass pass passed passenger passport bass brass
		assess assessed assessment asset assets assign assigned assignment assist assistance assistant associate
		association assume assumed assumption assure assurance assembly assemble
		analysis analyst analyze analyse analytical analytics canal
		hello shell shells shelf title titles subtitle titan button document documents cucumber
		cocktail peacock hancock scunthorpe essex sussex therapist shuttle grandiose brandish randint random
		मुजिब मुजीब मुजिबुर मुजीबुर चिक्नेट`) {
		set[norm.NFC.String(w)] = true
	}
	return set
}()

var leet = map[rune]rune{
	'@': 'a', '0': 'o', '1': 'i', '!': 'i', '3': 'e', '4': 'a', '5': 's', '$': 's', '7': 't', '8': 'b',
}

func isLatin(c rune) bool { return unicode.Is(unicode.Latin, c) }

// isWordRune covers letters, vowel signs and digits of every script.
func isWordRune(c rune) bool { return unicode.IsLetter(c) || unicode.IsMark(c) || unicode.IsDigit(c) }

// unleet reads digits and symbols as letters, only in a word that has Latin letters: 2083 and ५०
// stay numbers. Exclamation marks that end a word are punctuation.
func unleet(token string) string {
	if strings.IndexFunc(token, isLatin) < 0 {
		return token
	}
	body := strings.TrimRight(token, "!")
	return strings.Map(func(c rune) rune {
		if to, ok := leet[c]; ok {
			return to
		}
		return c
	}, body) + token[len(body):]
}

// collapseRuns turns three or more of the same letter into one. Numbers keep their zeros.
func collapseRuns(s string) string {
	chars := []rune(s)
	out := make([]rune, 0, len(chars))
	for i := 0; i < len(chars); {
		j := i
		for j < len(chars) && chars[j] == chars[i] {
			j++
		}
		if j-i >= 3 && (unicode.IsLetter(chars[i]) || unicode.IsMark(chars[i])) {
			out = append(out, chars[i])
		} else {
			out = append(out, chars[i:j]...)
		}
		i = j
	}
	return string(out)
}

// clusters counts written letters: a base character with its vowel signs, and conjuncts, are one.
func clusters(s string) int {
	n := 0
	var prev rune
	for _, c := range s {
		if !unicode.IsMark(c) && prev != 0x094d {
			n++
		}
		prev = c
	}
	return n
}

// joinSeparated undoes f*u*c*k, m.u.j.i and मु.जी: single letters held apart by symbols. Words with
// an ordinary hyphen or full stop have longer parts and stay as they are.
func joinSeparated(token string) string {
	parts := strings.FieldsFunc(token, func(c rune) bool { return !isWordRune(c) })
	enough := 3
	if strings.IndexFunc(token, isLatin) < 0 {
		enough = 2
	}
	if len(parts) < enough {
		return token
	}
	for _, part := range parts {
		if clusters(part) != 1 || strings.IndexFunc(part, unicode.IsLetter) < 0 {
			return token
		}
	}
	return strings.Join(parts, "")
}

// NormalizeForModeration undoes common ways of hiding a word: look-alike digits and symbols,
// stretched letters, and letters separated by symbols or spaces. It serves matching only; the
// transcripts themselves are never changed.
func NormalizeForModeration(s string) string {
	s = strings.Map(func(c rune) rune {
		switch c {
		case '\u200b', '\u200c', '\u200d', '\u2060', '\ufeff', '\u00ad':
			return -1
		}
		return unicode.ToLower(c)
	}, norm.NFC.String(s))
	var out []string
	var single []string // a run of one-letter Latin tokens
	flush := func() {
		if len(single) >= 3 {
			out = append(out, collapseRuns(strings.Join(single, "")))
		} else {
			out = append(out, single...)
		}
		single = nil
	}
	for _, token := range strings.Fields(s) {
		token = collapseRuns(joinSeparated(unleet(token)))
		if chars := []rune(token); len(chars) == 1 && isLatin(chars[0]) {
			single = append(single, token)
			continue
		}
		flush()
		out = append(out, token)
	}
	flush()
	return strings.Join(out, " ")
}

// LoadModerationTerms reads the active dictionary.
func LoadModerationTerms(ctx context.Context, q store.Querier) ([]ModerationTerm, error) {
	rows, err := q.Query(ctx, `SELECT id::text, term, normalized_term, language, category, severity, match_mode,
		COALESCE(notes, ''), active FROM voice_moderation_terms WHERE active ORDER BY language, normalized_term`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var terms []ModerationTerm
	for rows.Next() {
		var t ModerationTerm
		if err := rows.Scan(&t.ID, &t.Term, &t.NormalizedTerm, &t.Language, &t.Category, &t.Severity,
			&t.MatchMode, &t.Notes, &t.Active); err != nil {
			return nil, err
		}
		terms = append(terms, t)
	}
	return terms, rows.Err()
}

// token is one word of a transcript. Masked words keep their asterisks: f***.
type token struct {
	text   string
	masked bool
}

func tokenize(normalized string) []token {
	var out []token
	for _, field := range strings.Fields(normalized) {
		trimmed := strings.TrimFunc(field, func(c rune) bool { return !isWordRune(c) && c != '*' && c != '#' })
		if isMasked(trimmed) {
			out = append(out, token{trimmed, true})
			continue
		}
		parts := strings.FieldsFunc(field, func(c rune) bool { return !isWordRune(c) })
		for _, part := range parts {
			out = append(out, token{text: part})
		}
	}
	return out
}

// isMasked recognises a word that starts with a letter and hides others behind * or #.
func isMasked(s string) bool {
	hidden := false
	for i, c := range s {
		switch {
		case c == '*' || c == '#':
			if i == 0 {
				return false
			}
			hidden = true
		case !unicode.IsLetter(c) && !unicode.IsMark(c):
			return false
		}
	}
	return hidden
}

// unmask reports whether a masked word can stand for the term: same length, same visible letters.
func unmask(masked, term string) bool {
	a, b := []rune(masked), []rune(term)
	if len(a) > len(b) {
		for _, ending := range endings { // f***ing
			if stem, ok := strings.CutSuffix(masked, ending); ok && isMasked(stem) && unmask(stem, term) {
				return true
			}
		}
	}
	if len(a) != len(b) {
		return false
	}
	for i := range a {
		if a[i] != '*' && a[i] != '#' && a[i] != b[i] {
			return false
		}
	}
	return true
}

type run struct {
	char  rune
	count int
}

func runs(s string) []run {
	var out []run
	for _, c := range s {
		if n := len(out); n > 0 && out[n-1].char == c {
			out[n-1].count++
		} else {
			out = append(out, run{c, 1})
		}
	}
	return out
}

// stretched reports whether word is term with letters doubled, as in mujji. It never matches a word
// with fewer letters than the term, so "as" is not "ass", and short terms need the exact word.
func stretched(word, term string) bool {
	a, b := runs(word), runs(term)
	if len(a) != len(b) || len([]rune(term)) < 4 {
		return false
	}
	for i := range a {
		if a[i].char != b[i].char || a[i].count < b[i].count {
			return false
		}
	}
	return true
}

// endings are the inflections an obfuscated term may carry.
var endings = strings.Fields(`s es ed er ers in ing y haru haruko harule harulai ko ka ki le lai ma sanga
	हरू हरु हरूको हरूले हरूलाई को का की ले लाई मा`)

func matchObfuscated(word, term string) bool {
	if word == term || stretched(word, term) {
		return true
	}
	if len([]rune(term)) < 4 {
		return false
	}
	for _, ending := range endings {
		if stem, ok := strings.CutSuffix(word, ending); ok && (stem == term || stretched(stem, term)) {
			return true
		}
	}
	return false
}

func matchWord(w token, term, mode string) bool {
	if w.masked {
		return mode == "obfuscated" && unmask(w.text, term)
	}
	if w.text == term {
		return true
	}
	if benign[w.text] {
		return false
	}
	switch mode {
	case "stem":
		return strings.HasPrefix(w.text, term) || sameDevanagari(w.text, term)
	case "obfuscated":
		return matchObfuscated(w.text, term) || sameDevanagari(w.text, term)
	}
	return false
}

// sameDevanagari compares whole words with the vowel lengths and sibilants writers confuse folded:
// मूजी is मुजी.
func sameDevanagari(word, term string) bool {
	return nepali.HasDevanagari(term) && nepali.NearDuplicateKey(word) == nepali.NearDuplicateKey(term)
}

// matchTerm looks for a one- or many-word term and returns the words that matched.
func matchTerm(words []token, term []string, mode string) (string, bool) {
	for i := 0; i+len(term) <= len(words); i++ {
		matched := make([]string, 0, len(term))
		for j, t := range term {
			if !matchWord(words[i+j], t, mode) {
				break
			}
			matched = append(matched, words[i+j].text)
		}
		if len(matched) == len(term) {
			return strings.Join(matched, " "), true
		}
	}
	return "", false
}

// readings are the forms of one transcript to search. An exclamation mark that ends a word is
// punctuation first and an i second (muj!), and a word broken by symbols (fu-ck) is also read whole.
type readings struct{ plain, joined []token }

func read(text string) readings {
	normalized := NormalizeForModeration(text)
	r := readings{plain: tokenize(normalized)}
	for _, field := range strings.Fields(normalized) {
		letters := strings.Map(func(c rune) rune {
			if c == '!' {
				return 'i'
			}
			if !isWordRune(c) {
				return -1
			}
			return c
		}, field)
		r.joined = append(r.joined, token{text: letters})
	}
	return r
}

func (r readings) find(term []string, mode string) (string, bool) {
	if snippet, ok := matchTerm(r.plain, term, mode); ok || mode != "obfuscated" {
		return snippet, ok
	}
	return matchTerm(r.joined, term, mode)
}

var (
	citizenshipRe = regexp.MustCompile(`(?:^|[^0-9])\d{1,2}[-/]\d{1,2}[-/]\d{2,3}[-/]\d{3,6}(?:$|[^0-9])`)
	longNumberRe  = regexp.MustCompile(`\d{9,}`)
	// A mobile number dictated in any grouping: 98 41 23 45 67.
	mobileRe = regexp.MustCompile(`(?:^|[^0-9])(?:\+?977[\s.-]*)?9[678](?:[\s.-]?\d){8}(?:$|[^0-9])`)
)

// digitWords are the spoken digits, because speech recognition writes a dictated number as words.
var digitWords = func() map[string]int {
	set := map[string]int{}
	for value, words := range []string{
		"शून्य सुन्य sunya zero oh", "एक ek one", "दुई dui two", "तीन तिन tin teen three", "चार char four",
		"पाँच पाच paanch panch five", "छ छः chha six", "सात saat sat seven", "आठ aath aat eight", "नौ nau nine",
	} {
		set[string(rune('0'+value))] = value
		for _, w := range strings.Fields(words) {
			set[norm.NFC.String(w)] = value
		}
	}
	return set
}()

const minSpokenDigits = 7

// dictatesNumber reports seven or more single digits in a row, spoken or written. Counting up, as
// one of the prompts asks people to do, is not a number.
func dictatesNumber(text string) bool {
	run, counting, previous := 0, true, 0
	for _, word := range strings.FieldsFunc(norm.NFC.String(strings.ToLower(text)), func(c rune) bool { return !isWordRune(c) }) {
		value, ok := digitWords[word]
		if !ok {
			run, counting = 0, true
			continue
		}
		if run > 0 && value != previous+1 {
			counting = false
		}
		run++
		previous = value
		if run >= minSpokenDigits && !counting {
			return true
		}
	}
	return false
}

// findPII names the kinds of personal information in a transcript.
func findPII(text string) []string {
	kinds := nepali.DetectPII(text)
	add := func(kind string) {
		if !slices.Contains(kinds, kind) {
			kinds = append(kinds, kind)
		}
	}
	digits := strings.Map(func(c rune) rune {
		switch {
		case c >= '०' && c <= '९':
			return '0' + c - '०'
		case unicode.IsSpace(c):
			return ' '
		case unicode.Is(unicode.Pd, c):
			return '-'
		}
		return c
	}, text)
	if mobileRe.MatchString(digits) {
		add("phone number")
	}
	if citizenshipRe.MatchString(digits) {
		add("citizenship number")
	}
	if longNumberRe.MatchString(digits) && len(kinds) == 0 {
		add("account or identity number")
	}
	if len(kinds) == 0 && dictatesNumber(digits) {
		add("dictated number")
	}
	return kinds
}

// sources in the order moderators see them; any other source follows alphabetically.
var sourceOrder = []string{"expected", "contributor", "asr_shrota", "asr_secondary"}

func orderedSources(sources map[string]string) []string {
	names := make([]string, 0, len(sources))
	for _, name := range sourceOrder {
		if _, ok := sources[name]; ok {
			names = append(names, name)
		}
	}
	var others []string
	for name := range sources {
		if !slices.Contains(sourceOrder, name) {
			others = append(others, name)
		}
	}
	slices.Sort(others)
	return append(names, others...)
}

// ModerateTranscripts searches every transcript of a recording for dictionary terms and personal
// information. It reports; it never changes or censors a transcript.
func ModerateTranscripts(terms []ModerationTerm, sources map[string]string) ModerationResult {
	type entry struct {
		ModerationTerm
		words []string
	}
	entries := make([]entry, 0, len(terms))
	for _, t := range terms {
		if !t.Active {
			continue
		}
		text := t.NormalizedTerm
		if strings.TrimSpace(text) == "" {
			text = t.Term
		}
		if words := strings.Fields(NormalizeForModeration(text)); len(words) > 0 {
			entries = append(entries, entry{t, words})
		}
	}
	result := ModerationResult{Matches: []ModerationMatch{}}
	add := func(m ModerationMatch) {
		result.Matches = append(result.Matches, m)
		result.Flagged = true
		result.Quarantine = result.Quarantine || m.Severity == severityQuarantine
	}
	for _, source := range orderedSources(sources) {
		text := sources[source]
		if strings.TrimSpace(text) == "" {
			continue
		}
		r := read(text)
		for _, e := range entries {
			if snippet, ok := r.find(e.words, e.MatchMode); ok {
				add(ModerationMatch{Term: e.Term, Language: e.Language, Category: e.Category, Severity: e.Severity,
					Source: source, Snippet: snippet})
			}
		}
		for _, kind := range findPII(text) {
			add(ModerationMatch{Term: kind, Category: categoryPII, Severity: severityQuarantine,
				Source: source, Snippet: "[" + kind + "]"})
		}
	}
	return result
}
