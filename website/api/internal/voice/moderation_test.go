package voice

import (
	"os"
	"path/filepath"
	"regexp"
	"testing"
)

const migrationsDir = "../../../db/migrations"

func migration(t *testing.T, name string) string {
	t.Helper()
	sql, err := os.ReadFile(filepath.Join(migrationsDir, name))
	if err != nil {
		t.Fatal(err)
	}
	return string(sql)
}

// seededTerms are the dictionary entries a new installation starts with.
func seededTerms(t *testing.T) []ModerationTerm {
	t.Helper()
	row := regexp.MustCompile(`\('([^']+)', '([^']+)', '(ne_deva|ne_roman|hi|en)', '(\w+)', '(flag|quarantine)', '(word|stem|obfuscated)'`)
	var terms []ModerationTerm
	for _, m := range row.FindAllStringSubmatch(migration(t, "011_voice_verification_pipeline.sql"), -1) {
		terms = append(terms, ModerationTerm{Term: m[1], NormalizedTerm: m[2], Language: m[3], Category: m[4],
			Severity: m[5], MatchMode: m[6], Active: true})
	}
	if len(terms) < 20 {
		t.Fatalf("found only %d seeded terms", len(terms))
	}
	return terms
}

func TestNormalizeForModeration(t *testing.T) {
	for in, want := range map[string]string{
		"m u j i":      "muji",
		"m.u.j.i":      "muji",
		"f*u*c*k":      "fuck",
		"muuuuji":      "muji",
		"MUJ1":         "muji",
		"b!tch":        "bitch",
		"@$$hole":      "asshole",
		"मुुुुजी":      "मुजी",
		"मु.जी":        "मुजी",
		"मु\u200bजी":   "मुजी",
		"सन् 2083 १००": "सन् 2083 १००",
		"a b":          "a b",
		"well-known":   "well-known",
	} {
		if got := NormalizeForModeration(in); got != want {
			t.Errorf("%q: got %q, want %q", in, got, want)
		}
	}
}

func TestProfanityIsFound(t *testing.T) {
	terms := seededTerms(t)
	for _, text := range []string{
		"त मुजी होस्", "मुजीहरू आए", "मूजी", "मु.जी", "मुुुजी", "माचिक्नेले भन्यो", "चूतिया", "मादरचोदहरू", "बहनचोद",
		"ta muji hos", "MUJI!", "m.u.j.i", "m u j i", "m*u*j*i", "muuuji", "mujji", "muj1", "muj!", "mujiharu", "mu-ji",
		"madarchod", "chut1ya", "bhenchod",
		"fuck", "f***", "f**k", "f*ck", "f*u*c*k", "f u c k you", "fuuuuck", "fucking", "FUCK!!!", "f***ing", "b!tch", "@sshole",
		"just kill yourself.",
	} {
		got := ModerateTranscripts(terms, map[string]string{"contributor": text})
		if !got.Flagged || !got.Quarantine || len(got.Matches) == 0 || got.Matches[0].Source != "contributor" {
			t.Errorf("%q: %+v", text, got)
		}
	}
}

func TestOrdinaryWordsAreNotFlagged(t *testing.T) {
	short := func(term, mode string) ModerationTerm {
		return ModerationTerm{Term: term, NormalizedTerm: term, Language: "en", Category: "profanity",
			Severity: "quarantine", MatchMode: mode, Active: true}
	}
	terms := append(seededTerms(t),
		short("ass", "stem"), short("ass", "obfuscated"), short("hell", "obfuscated"), short("hell", "stem"),
		short("tit", "stem"), short("anal", "stem"))
	for _, text := range []string{
		"class assess analysis assistant hello shell title", "Hello! I will assess the class.", "as if", "a glass shell",
		"he will tell us", "shuttle document cocktail", "C# is a language",
		"खाता खोल्नुहोस्", "पुतली र पुतलीसडक", "मुजिबुर रहमान", "माछा मासु", "यो चिकनी माटो हो",
		"brandish a grandiose title", "putali bazar", "मेरो कक्षामा दश जना छन्", "", "   ",
	} {
		if got := ModerateTranscripts(terms, map[string]string{"asr_shrota": text}); got.Flagged {
			t.Errorf("%q: %+v", text, got.Matches)
		}
	}
}

func TestMatchModesAndSeverity(t *testing.T) {
	term := func(mode, severity string) []ModerationTerm {
		return []ModerationTerm{{Term: "खाते", NormalizedTerm: "खाते", Category: "harassment", Severity: severity, MatchMode: mode, Active: true}}
	}
	find := func(terms []ModerationTerm, text string) ModerationResult {
		return ModerateTranscripts(terms, map[string]string{"expected": text})
	}
	if find(term("word", "flag"), "खातेहरू").Flagged || !find(term("stem", "flag"), "खातेहरू").Flagged {
		t.Error("word and stem boundaries differ from their meaning")
	}
	if find(term("stem", "flag"), "नखाते").Flagged {
		t.Error("a stem matched inside a word")
	}
	if got := find(term("word", "flag"), "खाते"); !got.Flagged || got.Quarantine {
		t.Errorf("flag severity: %+v", got)
	}
	off := term("word", "quarantine")
	off[0].Active = false
	if find(off, "खाते").Flagged {
		t.Error("an inactive term matched")
	}
	if got := find(nil, "मुजी"); got.Flagged || got.Matches == nil {
		t.Errorf("empty dictionary: %+v", got)
	}
}

func TestEverySourceIsCheckedAndNothingIsChanged(t *testing.T) {
	sources := map[string]string{
		"expected": "नमस्ते", "contributor": "m.u.j.i", "asr_shrota": "मुजी", "asr_secondary": "९८४१२३४५६७",
	}
	before := map[string]string{}
	for k, v := range sources {
		before[k] = v
	}
	got := ModerateTranscripts(seededTerms(t), sources)
	found := map[string]string{}
	for _, m := range got.Matches {
		found[m.Source] = m.Category
	}
	if len(found) != 3 || found["contributor"] != "profanity" || found["asr_shrota"] != "profanity" || found["asr_secondary"] != "pii" {
		t.Errorf("%+v", got.Matches)
	}
	for k, v := range before {
		if sources[k] != v {
			t.Errorf("%s was changed to %q", k, sources[k])
		}
	}
}

func TestPersonalInformation(t *testing.T) {
	for _, text := range []string{
		"मेरो नम्बर 9841234567 हो", "९८४१२३४५६७ मा फोन गर", "9712345678", "+977 9841234567", "98 41 23 45 67",
		"मेल ram@example.com", "नागरिकता नम्बर २७-०१-७५-०१२३४", "खाता नम्बर 012345678901", "9 8 4 1 2 3 4 5 6 7",
		"नौ आठ चार एक दुई तीन चार पाँच छ सात", "4111 1111 1111 1111",
	} {
		got := ModerateTranscripts(nil, map[string]string{"contributor": text})
		if !got.Quarantine || got.Matches[0].Category != "pii" || got.Matches[0].Severity != "quarantine" {
			t.Errorf("%q: %+v", text, got)
		}
		for _, m := range got.Matches {
			if regexp.MustCompile(`[0-9०-९@]`).MatchString(m.Snippet) {
				t.Errorf("%q: the snippet %q repeats the value", text, m.Snippet)
			}
		}
	}
	for _, text := range []string{
		"वि.सं. २०८३ पुस ११ गते बिहान ८ बजेर ४५ मिनेट", "2083-09-11", "१०,००,००,००० रुपैयाँ", "एक दुई तीन",
		"एक हजार सात सय पचास", "एक, दुई, तीन, चार, पाँच, छ, सात, आठ, नौ, दस", "1 2 3 4 5 6 7 8 9", "सन् 2024 2025 र 2026", "१६ लाख 50000",
	} {
		if got := ModerateTranscripts(nil, map[string]string{"contributor": text}); got.Flagged {
			t.Errorf("%q: %+v", text, got.Matches)
		}
	}
}

// No sentence that we ask people to read may send their recording to quarantine.
func TestSeededPromptsAreClean(t *testing.T) {
	terms := seededTerms(t)
	files, _ := filepath.Glob(filepath.Join(migrationsDir, "*.sql"))
	text := regexp.MustCompile(`"(?:text|reference|word|devanagari|roman|sourceText)":"([^"]+)"`)
	n := 0
	for _, file := range files {
		for _, m := range text.FindAllStringSubmatch(migration(t, filepath.Base(file)), -1) {
			n++
			if got := ModerateTranscripts(terms, map[string]string{"expected": m[1]}); got.Flagged {
				t.Errorf("%s: %q: %+v", filepath.Base(file), m[1], got.Matches)
			}
		}
	}
	if n < 60 {
		t.Errorf("only %d prompts found", n)
	}
}
