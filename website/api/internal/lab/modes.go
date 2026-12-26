// Package lab is the Language Lab: one submission envelope and eight typed modes.
package lab

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"net/http"
	"slices"
	"strings"
	"unicode/utf8"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
	"github.com/Rajsitaula/akshar/website/api/internal/nepali"
)

// Regions are the REGION_OPTIONS ids of src/lib/vocabTaxonomy.ts.
var Regions = []string{
	"acch1238", "bait1246", "bajh1238", "baju1244", "darj1238", "dote1238", "gork1241", "sora1251",
	"doty1234", "juml1238", "koshi", "madhesh", "bagmati", "gandaki", "lumbini", "karnali", "sudurpashchim", "other",
}

// TextModes are the modes accepted by POST /lab/submissions; voice_prompt comes from the upload.
var TextModes = []string{
	"transliteration", "reverse_transliteration", "translation", "word_correction",
	"best_suggestion", "sentence_improvement", "vocabulary_verify",
}

// PayloadSQL renders the typed payload of the submission aliased s as camelCase JSON.
const PayloadSQL = `CASE s.mode
	WHEN 'transliteration' THEN (SELECT jsonb_build_object('roman', roman, 'devanagari', devanagari, 'alternatives', alternatives) FROM sub_transliteration p WHERE p.submission_id = s.id)
	WHEN 'reverse_transliteration' THEN (SELECT jsonb_build_object('devanagari', devanagari, 'roman', roman, 'alternatives', alternatives) FROM sub_reverse_transliteration p WHERE p.submission_id = s.id)
	WHEN 'translation' THEN (SELECT jsonb_build_object('sourceLang', source_lang, 'sourceText', source_text, 'targetLang', target_lang, 'targetText', target_text) FROM sub_translation p WHERE p.submission_id = s.id)
	WHEN 'word_correction' THEN (SELECT jsonb_build_object('observed', observed, 'corrected', corrected, 'roman', roman, 'context', context) FROM sub_word_correction p WHERE p.submission_id = s.id)
	WHEN 'best_suggestion' THEN (SELECT jsonb_build_object('input', input_text, 'offered', offered, 'chosen', chosen, 'chosenRank', chosen_rank, 'noneFit', none_fit) FROM sub_best_suggestion p WHERE p.submission_id = s.id)
	WHEN 'sentence_improvement' THEN (SELECT jsonb_build_object('original', original, 'improved', improved, 'categories', categories) FROM sub_sentence_improvement p WHERE p.submission_id = s.id)
	WHEN 'vocabulary_verify' THEN (SELECT jsonb_build_object('word', word, 'verdict', verdict, 'correction', correction, 'region', region) FROM sub_vocabulary_verify p WHERE p.submission_id = s.id)
	WHEN 'voice_prompt' THEN (SELECT jsonb_strip_nulls(jsonb_build_object('promptText', p.prompt_text, 'recordingId', p.recording_id,
		'kind', (SELECT t.payload->>'kind' FROM lab_tasks t WHERE t.id = s.task_id),
		'reference', (SELECT t.payload->>'reference' FROM lab_tasks t WHERE t.id = s.task_id))) FROM sub_voice_prompt p WHERE p.submission_id = s.id)
END`

// Prepared is a validated, canonical submission ready to store.
type Prepared struct {
	Mode string
	// Hash is the SHA-256 of the canonical NFC form.
	Hash string
	// GroupKey is the near-duplicate key of the Nepali side.
	GroupKey string
	// Strings are every client-supplied text, for the privacy and spam filters.
	Strings []string
	// Insert writes the typed row.
	Insert func(ctx context.Context, tx pgx.Tx, submissionID string) error
	// Roman and Devanagari are set for the two transliteration modes (legacy duplicate check).
	Roman, Devanagari string
}

// ContentHash hashes the canonical fields of a mode.
func ContentHash(mode string, fields ...string) string {
	sum := sha256.Sum256([]byte(mode + "\x1f" + strings.Join(fields, "\x1f")))
	return hex.EncodeToString(sum[:])
}

type checker struct{ errors []string }

func (c *checker) fail(message string) { c.errors = append(c.errors, message) }

// text normalises one field and checks its length in characters.
func (c *checker) text(name, raw string, minLen, maxLen int) string {
	value := nepali.Clean(raw)
	n := utf8.RuneCountInString(value)
	switch {
	case n == 0 && minLen > 0:
		c.fail(name + " is required.")
	case n > 0 && n < minLen:
		c.fail(name + " is too short.")
	case n > maxLen:
		c.fail(name + " is too long.")
	}
	return value
}

func (c *checker) devanagari(name, value string) {
	if value != "" && !nepali.HasDevanagari(value) {
		c.fail(name + " must be written in Devanagari.")
	}
}

func (c *checker) latin(name, value string) {
	if value != "" && !nepali.HasLatin(value) {
		c.fail(name + " must contain Latin letters.")
	}
}

func (c *checker) list(name string, raw []string, maxItems, maxLen int) []string {
	if len(raw) > maxItems {
		c.fail(name + " has too many entries.")
		return nil
	}
	seen := map[string]bool{}
	out := []string{}
	for _, item := range raw {
		value := c.text(name, item, 0, maxLen)
		if value != "" && !seen[strings.ToLower(value)] {
			seen[strings.ToLower(value)] = true
			out = append(out, value)
		}
	}
	return out
}

func (c *checker) err() error {
	if len(c.errors) > 0 {
		return httpx.Invalid(c.errors...)
	}
	return nil
}

func optional(s string) *string {
	if s == "" {
		return nil
	}
	return &s
}

// payload is the union of every mode's fields; each mode accepts only its own.
type payload struct {
	Roman        string   `json:"roman,omitempty"`
	Devanagari   string   `json:"devanagari,omitempty"`
	Alternatives []string `json:"alternatives,omitempty"`
	SourceLang   string   `json:"sourceLang,omitempty"`
	SourceText   string   `json:"sourceText,omitempty"`
	TargetText   string   `json:"targetText,omitempty"`
	Observed     string   `json:"observed,omitempty"`
	Corrected    string   `json:"corrected,omitempty"`
	Context      string   `json:"context,omitempty"`
	Input        string   `json:"input,omitempty"`
	Offered      []string `json:"offered,omitempty"`
	Chosen       *string  `json:"chosen,omitempty"`
	NoneFit      bool     `json:"noneFit,omitempty"`
	Original     string   `json:"original,omitempty"`
	Improved     string   `json:"improved,omitempty"`
	Categories   []string `json:"categories,omitempty"`
	Word         string   `json:"word,omitempty"`
	Verdict      string   `json:"verdict,omitempty"`
	Correction   string   `json:"correction,omitempty"`
	Region       string   `json:"region,omitempty"`
}

var allowedFields = map[string][]string{
	"transliteration":         {"roman", "devanagari", "alternatives"},
	"reverse_transliteration": {"devanagari", "roman", "alternatives"},
	"translation":             {"sourceLang", "sourceText", "targetText"},
	"word_correction":         {"observed", "corrected", "roman", "context"},
	"best_suggestion":         {"input", "offered", "chosen", "noneFit"},
	"sentence_improvement":    {"original", "improved", "categories"},
	"vocabulary_verify":       {"word", "verdict", "correction", "region"},
}

// taskFields are taken from the task, not the client, when a submission answers one.
var taskFields = map[string][]string{
	"transliteration":         {"roman"},
	"reverse_transliteration": {"devanagari"},
	"translation":             {"sourceLang", "sourceText"},
	"word_correction":         {"observed"},
	"best_suggestion":         {"input", "offered"},
	"sentence_improvement":    {"original"},
	"vocabulary_verify":       {"word"},
}

var categories = []string{"spelling", "grammar", "word_choice", "punctuation", "naturalness"}

// Prepare validates a payload. task, when not nil, is the published task's payload.
func Prepare(mode string, raw []byte, task map[string]any) (*Prepared, error) {
	allowed, known := allowedFields[mode]
	if !known {
		return nil, httpx.Invalid("mode is not one of the text modes.")
	}
	var fields map[string]json.RawMessage
	if err := json.Unmarshal(raw, &fields); err != nil || fields == nil {
		return nil, httpx.Invalid("payload must be an object.")
	}
	for name := range fields {
		if !slices.Contains(allowed, name) {
			return nil, httpx.Invalid("payload has a field this mode does not take.")
		}
	}
	if task != nil {
		for _, name := range taskFields[mode] {
			value, err := json.Marshal(task[name])
			if err != nil {
				return nil, err
			}
			fields[name] = value
		}
	}
	merged, err := json.Marshal(fields)
	if err != nil {
		return nil, err
	}
	var in payload
	if err := httpx.DecodeBytes(merged, &in); err != nil {
		return nil, httpx.Invalid("payload has a field of the wrong type.")
	}

	c := &checker{}
	p := &Prepared{Mode: mode}
	var nepaliSide string
	var canonical []string

	switch mode {
	case "transliteration", "reverse_transliteration":
		roman := c.text("roman", in.Roman, 1, 400)
		deva := c.text("devanagari", in.Devanagari, 1, 500)
		c.latin("roman", roman)
		c.devanagari("devanagari", deva)
		alternatives := c.list("alternatives", in.Alternatives, 12, 80)
		nepaliSide, p.Roman, p.Devanagari = deva, roman, deva
		p.Strings = append([]string{roman, deva}, alternatives...)
		table := "sub_transliteration"
		canonical = []string{strings.ToLower(roman), deva}
		if mode == "reverse_transliteration" {
			table = "sub_reverse_transliteration"
			canonical = []string{deva, strings.ToLower(roman)}
		}
		p.Insert = func(ctx context.Context, tx pgx.Tx, id string) error {
			_, err := tx.Exec(ctx, `INSERT INTO `+table+` (submission_id, roman, devanagari, alternatives) VALUES ($1, $2, $3, $4)`,
				id, roman, deva, alternatives)
			return err
		}
	case "translation":
		if in.SourceLang != "en" && in.SourceLang != "ne" {
			c.fail("sourceLang must be en or ne.")
		}
		target := "ne"
		if in.SourceLang == "ne" {
			target = "en"
		}
		source := c.text("sourceText", in.SourceText, 1, 500)
		translated := c.text("targetText", in.TargetText, 1, 500)
		ne, en := translated, source
		if in.SourceLang == "ne" {
			ne, en = source, translated
		}
		c.devanagari("The Nepali text", ne)
		c.latin("The English text", en)
		nepaliSide = ne
		p.Strings = []string{source, translated}
		canonical = []string{in.SourceLang, target, source, translated}
		p.Insert = func(ctx context.Context, tx pgx.Tx, id string) error {
			_, err := tx.Exec(ctx, `INSERT INTO sub_translation (submission_id, source_lang, source_text, target_lang, target_text)
				VALUES ($1, $2, $3, $4, $5)`, id, in.SourceLang, source, target, translated)
			return err
		}
	case "word_correction":
		observed := c.text("observed", in.Observed, 1, 120)
		corrected := nepali.Normalize(c.text("corrected", in.Corrected, 1, 120))
		roman := c.text("roman", in.Roman, 0, 80)
		note := c.text("context", in.Context, 0, 240)
		if observed != "" && nepali.CheckJudgedText(observed) != "" {
			c.fail("observed must be Devanagari text of word length.")
		}
		if corrected != "" {
			if reason := nepali.CheckEntry(corrected); reason != "" {
				c.fail("corrected is not well-formed Nepali (" + strings.ReplaceAll(reason, "_", " ") + ").")
			}
		}
		if observed == corrected {
			c.fail("corrected must differ from observed.")
		}
		nepaliSide = corrected
		p.Strings = []string{observed, corrected, roman, note}
		canonical = []string{observed, corrected}
		p.Insert = func(ctx context.Context, tx pgx.Tx, id string) error {
			_, err := tx.Exec(ctx, `INSERT INTO sub_word_correction (submission_id, observed, corrected, roman, context)
				VALUES ($1, $2, $3, $4, $5)`, id, observed, corrected, optional(roman), optional(note))
			return err
		}
	case "best_suggestion":
		input := c.text("input", in.Input, 1, 120)
		if len(in.Offered) == 0 || len(in.Offered) > 10 {
			c.fail("offered must hold 1 to 10 suggestions.")
		}
		offered := []string{}
		for _, o := range in.Offered {
			offered = append(offered, c.text("offered", o, 1, 120))
		}
		var chosen *string
		var rank *int
		if in.Chosen != nil {
			value := nepali.Clean(*in.Chosen)
			if i := slices.Index(offered, value); i >= 0 {
				chosen, rank = &value, new(int)
				*rank = i + 1
			} else {
				c.fail("chosen must be one of the offered suggestions.")
			}
		}
		if in.NoneFit == (in.Chosen != nil) {
			c.fail("Send either chosen or noneFit.")
		}
		nepaliSide = strings.Join(offered, " ")
		if chosen != nil {
			nepaliSide = *chosen
		}
		p.Strings = append([]string{input}, offered...)
		choice := "\x00none"
		if chosen != nil {
			choice = *chosen
		}
		canonical = []string{input, choice}
		p.Insert = func(ctx context.Context, tx pgx.Tx, id string) error {
			_, err := tx.Exec(ctx, `INSERT INTO sub_best_suggestion (submission_id, input_text, offered, chosen, chosen_rank, none_fit)
				VALUES ($1, $2, $3, $4, $5, $6)`, id, input, offered, chosen, rank, in.NoneFit)
			return err
		}
	case "sentence_improvement":
		original := c.text("original", in.Original, 3, 500)
		improved := c.text("improved", in.Improved, 3, 500)
		c.devanagari("improved", improved)
		if original == improved {
			c.fail("improved must differ from the original.")
		}
		chosen := c.list("categories", in.Categories, 5, 20)
		for _, value := range chosen {
			if !slices.Contains(categories, value) {
				c.fail("categories holds an unknown value.")
			}
		}
		nepaliSide = improved
		p.Strings = []string{original, improved}
		canonical = []string{original, improved}
		p.Insert = func(ctx context.Context, tx pgx.Tx, id string) error {
			_, err := tx.Exec(ctx, `INSERT INTO sub_sentence_improvement (submission_id, original, improved, categories)
				VALUES ($1, $2, $3, $4)`, id, original, improved, chosen)
			return err
		}
	case "vocabulary_verify":
		word := c.text("word", in.Word, 1, 80)
		correction := nepali.Normalize(c.text("correction", in.Correction, 0, 80))
		c.devanagari("word", word)
		if !slices.Contains([]string{"valid", "misspelling", "not_a_word", "regional"}, in.Verdict) {
			c.fail("verdict must be valid, misspelling, not_a_word or regional.")
		}
		if in.Verdict == "misspelling" && correction == "" {
			c.fail("correction is required for a misspelling.")
		}
		if correction != "" && nepali.CheckEntry(correction) != "" {
			c.fail("correction is not well-formed Nepali.")
		}
		if in.Verdict == "regional" && in.Region == "" {
			c.fail("region is required for a regional word.")
		}
		if in.Region != "" && !slices.Contains(Regions, in.Region) {
			c.fail("region is not known.")
		}
		nepaliSide = word
		p.Strings = []string{word, correction}
		canonical = []string{word, in.Verdict, correction, in.Region}
		p.Insert = func(ctx context.Context, tx pgx.Tx, id string) error {
			_, err := tx.Exec(ctx, `INSERT INTO sub_vocabulary_verify (submission_id, word, verdict, correction, region)
				VALUES ($1, $2, $3, $4, $5)`, id, word, in.Verdict, optional(correction), optional(in.Region))
			return err
		}
	}
	if err := c.err(); err != nil {
		return nil, err
	}
	p.Hash = ContentHash(mode, canonical...)
	p.GroupKey = nepali.GroupKey(nepaliSide)
	if p.GroupKey == "" {
		p.GroupKey = p.Hash
	}
	return p, nil
}

// Screen applies the privacy and spam filters to every client string.
func Screen(values ...string) error {
	for _, value := range values {
		if value == "" {
			continue
		}
		if reasons := nepali.DetectPII(value); len(reasons) > 0 {
			return httpx.Fail(http.StatusUnprocessableEntity, "pii_detected",
				"Blocked for privacy protection: the text appears to contain "+strings.Join(reasons, ", ")+".")
		}
		if reason := nepali.DetectSpam(value); reason != "" {
			return httpx.Fail(http.StatusBadRequest, "spam_detected", reason)
		}
	}
	return nil
}
