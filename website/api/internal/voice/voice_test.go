package voice

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/binary"
	"encoding/hex"
	"errors"
	"io/fs"
	"math"
	"math/rand"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
	"time"
	"unicode"
)

// tone is a sine wave; amplitude is a fraction of full scale.
func tone(rate int, seconds, amplitude float64) []byte {
	n := int(float64(rate) * seconds)
	out := make([]byte, 2*n)
	for i := 0; i < n; i++ {
		v := amplitude * 32767 * math.Sin(2*math.Pi*220*float64(i)/float64(rate))
		binary.LittleEndian.PutUint16(out[2*i:], uint16(int16(max(-32767, min(32767, v)))))
	}
	return out
}

func wav(rate int, samples []byte) []byte { return Canonical(rate, samples) }

func code(t *testing.T, data []byte, lo, hi float64) string {
	t.Helper()
	_, err := Validate(data, lo, hi)
	if err == nil {
		return ""
	}
	var r *Rejection
	if !errors.As(err, &r) {
		t.Fatal(err)
	}
	return r.Code
}

func TestValidateAudioFixtures(t *testing.T) {
	good := wav(16000, tone(16000, 2, 0.3))
	a, err := Validate(good, 1, 15)
	if err != nil {
		t.Fatal(err)
	}
	if a.DurationMs != 2000 || a.SampleRate != 16000 || a.Flagged || len(a.PCMSHA256) != 64 || !bytes.Equal(a.File, good) {
		t.Fatalf("%+v", a)
	}
	if code(t, wav(48000, tone(48000, 1, 0.3)), 0, 0) != "" {
		t.Error("48 kHz refused")
	}
	if a.OriginalSampleRate != 16000 || a.PCMSHA256 == a.OriginalSHA256 || !bytes.Equal(a.OriginalFile, good) {
		t.Error("the original is not described")
	}

	dc := tone(16000, 2, 0.1)
	for i := 0; i < len(dc); i += 2 {
		binary.LittleEndian.PutUint16(dc[i:], uint16(int16(binary.LittleEndian.Uint16(dc[i:]))+8000))
	}
	constant := bytes.Repeat([]byte{0x10, 0x27}, 32000)
	mostlySilent := append(tone(16000, 0.3, 0.5), make([]byte, 16000*2*2)...)
	stereo := wav(16000, tone(16000, 1, 0.3))
	stereo[22] = 2
	mp3 := append([]byte("ID3"), make([]byte, 100)...)

	for name, tc := range map[string]struct {
		data []byte
		want string
	}{
		"silent":        {wav(16000, make([]byte, 64000)), "silent"},
		"near silent":   {wav(16000, tone(16000, 2, 0.001)), "silent"},
		"mostly silent": {wav(16000, mostlySilent), "silent"},
		"clipped":       {wav(16000, tone(16000, 2, 3)), "clipped"},
		"constant":      {wav(16000, constant), "corrupt"},
		"dc offset":     {wav(16000, dc), "corrupt"},
		"truncated":     {good[:len(good)-100], "truncated"},
		"oversized":     {wav(48000, tone(48000, 34, 0.3)), "too_large"},
		"too short":     {wav(16000, tone(16000, 0.2, 0.3)), "too_short"},
		"too long":      {wav(16000, tone(16000, 31, 0.3)), "too_long"},
		"8 kHz":         {wav(8000, tone(8000, 2, 0.3)), "wrong_format"},
		"stereo":        {stereo, "wrong_format"},
		"not wav":       {mp3, "wrong_format"},
	} {
		if got := code(t, tc.data, 0, 0); got != tc.want {
			t.Errorf("%s: got %q, want %q", name, got, tc.want)
		}
	}
	if code(t, good, 3, 15) != "too_short" || code(t, good, 0.5, 1) != "too_long" {
		t.Error("prompt bounds ignored")
	}
}

func TestMetadataChunksAreDropped(t *testing.T) {
	samples := tone(16000, 1, 0.3)
	base := wav(16000, samples)
	extra := append([]byte("LIST"), 6, 0, 0, 0)
	extra = append(extra, "secret"...)
	with := append(append(append([]byte{}, base[:36]...), extra...), base[36:]...)
	binary.LittleEndian.PutUint32(with[4:], uint32(len(with)-8))
	a, err := Validate(with, 0, 0)
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(a.File, base) || bytes.Contains(a.File, []byte("secret")) {
		t.Error("metadata survived")
	}
}

func TestStorageEncryptsAndDeletes(t *testing.T) {
	master := bytes.Repeat([]byte{7}, 32)
	s := &Storage{Dir: t.TempDir(), Master: master}
	if !s.Writable() {
		t.Skip("volume has less than the required free space")
	}
	ctx := context.Background()
	plain := wav(16000, tone(16000, 1, 0.3))
	key, wrapped, err := s.Save(ctx, plain)
	if err != nil {
		t.Fatal(err)
	}
	path := filepath.Join(s.Dir, key[:2], key+".wav.enc")
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	if bytes.Contains(raw, []byte("RIFF")) || bytes.Contains(raw, plain[44:144]) {
		t.Fatal("plaintext on disk")
	}
	if info, _ := os.Stat(path); info.Mode().Perm() != 0o600 {
		t.Errorf("mode %v", info.Mode())
	}
	got, err := s.Load(ctx, key, wrapped)
	if err != nil || !bytes.Equal(got, plain) {
		t.Fatal("round trip failed", err)
	}
	if _, err := (&Storage{Dir: s.Dir, Master: bytes.Repeat([]byte{8}, 32)}).Load(ctx, key, wrapped); err == nil {
		t.Error("another master key opened the file")
	}
	other, _, err := s.Save(ctx, plain)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := s.Load(ctx, other, wrapped); err == nil {
		t.Error("a wrapped key opened another file")
	}
	old := time.Now().Add(-2 * time.Hour)
	_ = os.Chtimes(filepath.Join(s.Dir, other[:2], other+".wav.enc"), old, old)
	if err := s.Sweep(ctx, map[string]bool{key: true}); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Stat(filepath.Join(s.Dir, other[:2], other+".wav.enc")); !errors.Is(err, fs.ErrNotExist) {
		t.Error("orphan not swept")
	}
	if err := s.Delete(ctx, key); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Stat(path); !errors.Is(err, fs.ErrNotExist) {
		t.Error("file survived deletion")
	}
	if _, err := s.Load(ctx, "../../etc/passwd", wrapped); err == nil {
		t.Error("path traversal accepted")
	}
}

// speech imitates one voice: syllables of a harmonic buzz at the given pitch, some opening with a
// hiss, with pauses between them. Levels are fractions of full scale; noise is steady.
func speech(rate int, seconds, amplitude, noise float64, seed int64) []float64 {
	r := rand.New(rand.NewSource(seed))
	n := int(float64(rate) * seconds)
	out := make([]float64, n)
	for i := range out {
		out[i] = noise * 32767 * r.NormFloat64()
	}
	pitch := 110 + 90*r.Float64()
	for start := rate / 5; ; {
		length := int((0.12 + 0.10*r.Float64()) * float64(rate))
		if start+length > n-rate/5 {
			return out
		}
		loud := amplitude * (0.6 + 0.4*r.Float64())
		hiss := r.Float64() < 0.4
		for i := 0; i < length; i++ {
			at := float64(i) / float64(length)
			v := 0.0
			if hiss && at < 0.35 {
				v = 0.25 * r.NormFloat64()
			} else {
				for h := 1.0; h <= 8; h++ {
					v += math.Sin(2*math.Pi*pitch*h*float64(i)/float64(rate)) / (h * 1.6)
				}
			}
			out[start+i] += loud * 32767 * v * math.Sin(math.Pi*at)
		}
		start += length + int((0.05+0.12*r.Float64())*float64(rate))
	}
}

func encode(x []float64) []byte {
	out := make([]byte, 2*len(x))
	for i, v := range x {
		binary.LittleEndian.PutUint16(out[2*i:], uint16(int16(max(-32768, min(32767, math.Round(v))))))
	}
	return out
}

func scale(x []float64, gain float64) []float64 {
	out := slices.Clone(x)
	for i := range out {
		out[i] *= gain
	}
	return out
}

const sentence = "आजको मौसम निकै राम्रो छ" // five words

func check(t *testing.T, data []byte, prompt string, lo, hi float64, mode string) (*Audio, *Rejection) {
	t.Helper()
	a, err := ValidateForPrompt(data, prompt, lo, hi, mode)
	var r *Rejection
	if err != nil && !errors.As(err, &r) {
		t.Fatal(err)
	}
	return a, r
}

func TestCleanSpeechPasses(t *testing.T) {
	for seed := int64(1); seed <= 10; seed++ {
		data := wav(16000, encode(speech(16000, 4, 0.4, 0.0005, seed)))
		a, r := check(t, data, sentence, 1, 15, "read_aloud")
		if r != nil {
			t.Fatalf("seed %d: %v", seed, r)
		}
		if a.Flagged || len(a.Flags) != 0 {
			t.Errorf("seed %d flagged: %v overlap %.2f snr %.1f", seed, a.Flags, a.OverlapRisk, a.SNRDB)
		}
		if a.SNRDB < 20 || a.NoiseFloorDBFS > -50 || a.PeakDBFS <= a.RMSDBFS || a.VoicedRatio <= 0.2 ||
			math.Abs(a.DCOffset) > 0.01 || a.DurationMs != 4000 {
			t.Errorf("seed %d: implausible metrics %+v", seed, a.Flags)
		}
	}
}

func TestQualityRejections(t *testing.T) {
	good := speech(16000, 4, 0.4, 0.0005, 1)
	hum := speech(16000, 4, 0.05, 0.12, 2)
	loud := scale(good, 6)
	// One second of speech in a four second recording of a twenty word prompt.
	partial := append(slices.Clone(good[:16000*3/2]), speech(16000, 2.5, 0, 0.0005, 5)...)
	long := strings.Repeat("शब्द ", 20)
	for name, tc := range map[string]struct {
		data   []float64
		prompt string
		want   string
	}{
		"silent":     {make([]float64, 64000), sentence, "silent"},
		"low volume": {scale(good, 0.04), sentence, "low_volume"},
		"low peak":   {scale(good, 0.09), sentence, "low_volume"},
		"noise":      {hum, sentence, "excessive_noise"},
		"clipped":    {loud, sentence, "clipped"},
		"too short":  {good[:16000*2], long, "too_short"},
		"too long":   {speech(16000, 25, 0.4, 0.0005, 3), "नमस्ते", "too_long"},
		"incomplete": {partial, long, "incomplete"},
	} {
		a, r := check(t, wav(16000, encode(tc.data)), tc.prompt, 0, 0, "read_aloud")
		if r == nil {
			t.Errorf("%s accepted: rms %.1f peak %.1f floor %.1f snr %.1f", name, a.RMSDBFS, a.PeakDBFS, a.NoiseFloorDBFS, a.SNRDB)
		} else if r.Code != tc.want {
			t.Errorf("%s: got %s, want %s", name, r.Code, tc.want)
		}
	}
}

func TestQualityFlags(t *testing.T) {
	good := speech(16000, 4, 0.4, 0.0005, 1)
	spiky := slices.Clone(good)
	for i := 0; i < len(spiky)/200; i++ { // 0.5 % of the samples
		spiky[i*200] = 32767
	}
	for name, tc := range map[string]struct {
		data []float64
		want string
	}{
		"quiet":    {scale(append(slices.Clone(good), speech(16000, 4, 0, 0.0005, 6)...), 0.18), FlagLowVolume},
		"noisy":    {speech(16000, 4, 0.12, 0.02, 2), FlagNoisy},
		"clipping": {spiky, FlagClipping},
	} {
		a, r := check(t, wav(16000, encode(tc.data)), sentence, 0, 0, "read_aloud")
		if r != nil {
			t.Errorf("%s refused: %v", name, r)
		} else if !a.Flagged || !slices.Contains(a.Flags, tc.want) {
			t.Errorf("%s: flags %v, rms %.1f floor %.1f snr %.1f", name, a.Flags, a.RMSDBFS, a.NoiseFloorDBFS, a.SNRDB)
		}
	}
}

func TestCutoffIsFlaggedNotRefused(t *testing.T) {
	x := speech(16000, 4, 0.4, 0.0005, 1)
	levels := frameLevels(x, 160)
	// Stop at the loudest moment of the last syllables.
	at := 300
	for i := 300; i < 370; i++ {
		if levels[i] > levels[at] {
			at = i
		}
	}
	cut := x[:160*(at+1)]
	for name, data := range map[string][]float64{"cut": cut, "cut and padded": append(slices.Clone(cut), make([]float64, 8000)...)} {
		a, r := check(t, wav(16000, encode(data)), sentence, 0, 0, "read_aloud")
		if r != nil || !slices.Contains(a.Flags, FlagPossibleCutoff) {
			t.Errorf("%s: %v %+v", name, r, a)
		}
	}
	if a, _ := check(t, wav(16000, encode(x)), sentence, 0, 0, "read_aloud"); slices.Contains(a.Flags, FlagPossibleCutoff) {
		t.Error("a complete recording is flagged")
	}
}

func TestPaceBoundsAreFair(t *testing.T) {
	for _, words := range []int{1, 3, 5, 10, 16} {
		lo, hi := paceBounds(words, 1, 12)
		// Six words a second is faster than anyone reads; one a second is very slow.
		if fast := float64(words) / 6; fast > 1 && lo > fast {
			t.Errorf("%d words: a fast reader needs %.1f s, the floor is %.1f s", words, fast, lo)
		}
		if slow := min(maxSeconds, float64(words)+2); hi < slow {
			t.Errorf("%d words: a slow reader needs %.1f s, the ceiling is %.1f s", words, slow, hi)
		}
	}
	// The topic of natural speech says nothing about the length of the answer.
	x := wav(16000, encode(speech(16000, 2.5, 0.4, 0.0005, 1)))
	if _, r := check(t, x, strings.Repeat("शब्द ", 40), 2, 25, "natural_speech"); r != nil {
		t.Errorf("natural speech measured against its topic: %v", r)
	}
	if _, r := check(t, x, strings.Repeat("शब्द ", 40), 2, 25, "read_aloud"); r == nil || r.Code != "too_short" {
		t.Errorf("forty words in 2.5 s: %v", r)
	}
}

func TestDecimationKeepsTheOriginal(t *testing.T) {
	x := speech(48000, 3, 0.4, 0.0005, 4)
	data := wav(48000, encode(x))
	before := bytes.Clone(data)
	a, r := check(t, data, sentence, 0, 0, "read_aloud")
	if r != nil {
		t.Fatal(r)
	}
	sum := sha256.Sum256(before)
	if !bytes.Equal(a.OriginalFile, before) || a.OriginalSHA256 != hex.EncodeToString(sum[:]) {
		t.Error("the original upload changed")
	}
	rate, samples, err := pcm(a.File)
	if err != nil || rate != 16000 || a.SampleRate != 16000 || a.OriginalSampleRate != 48000 || a.DurationMs != 3000 {
		t.Fatalf("rate %d, %+v, %v", rate, a, err)
	}
	if len(a.File) != 44+2*16000*3 {
		t.Errorf("%d bytes", len(a.File))
	}
	sum = sha256.Sum256(samples)
	if a.PCMSHA256 != hex.EncodeToString(sum[:]) {
		t.Error("the PCM digest does not describe the stored file")
	}

	sine := func(hz float64) []float64 {
		out := make([]float64, 48000)
		for i := range out {
			out[i] = 10000 * math.Sin(2*math.Pi*hz*float64(i)/48000)
		}
		return out
	}
	// Speech frequencies pass unchanged and in time; those above 8 kHz vanish instead of aliasing.
	for _, hz := range []float64{100, 1000, 4000, 7000} {
		got := decode(decimate3(sine(hz)))
		for i := 200; i < len(got)-200; i++ {
			if want := 10000 * math.Sin(2*math.Pi*hz*float64(i)/16000); math.Abs(got[i]-want) > 20 {
				t.Fatalf("%v Hz sample %d: %v, want %v", hz, i, got[i], want)
			}
		}
	}
	for _, hz := range []float64{8100, 9000, 12000, 15000, 20000} {
		if got := level(decode(decimate3(sine(hz)))[200:15800]); got > -80 {
			t.Errorf("%v Hz leaks at %.1f dBFS", hz, got)
		}
	}
}

func TestOverlapIsOnlyAFlag(t *testing.T) {
	flagged := 0
	const pairs = 12
	for seed := int64(1); seed <= pairs; seed++ {
		one := speech(16000, 6, 0.3, 0.0005, seed)
		single, r := check(t, wav(16000, encode(one)), sentence, 0, 0, "read_aloud")
		if r != nil {
			t.Fatal(r)
		}
		if single.OverlapRisk > flagOverlap {
			t.Errorf("seed %d: one voice has risk %.2f", seed, single.OverlapRisk)
		}
		mixed := slices.Clone(one)
		for i, v := range speech(16000, 6, 0.3, 0.0005, seed+100) {
			mixed[i] += v
		}
		for i, v := range speech(16000, 6, 0.3, 0.0005, seed+200) {
			mixed[i] += v
		}
		a, r := check(t, wav(16000, encode(scale(mixed, 0.6))), sentence, 0, 0, "read_aloud")
		if r != nil {
			t.Fatalf("overlapping speech must reach a person: %v", r)
		}
		if a.OverlapRisk < 0 || a.OverlapRisk > 1 {
			t.Fatalf("risk %v", a.OverlapRisk)
		}
		if slices.Contains(a.Flags, FlagOverlap) != (a.OverlapRisk > flagOverlap) {
			t.Error("the flag does not follow the risk")
		}
		if a.OverlapRisk > flagOverlap {
			flagged++
		}
	}
	if flagged < pairs/2 {
		t.Errorf("only %d of %d three-voice mixes flagged", flagged, pairs)
	}
}

func TestFingerprintSimilarity(t *testing.T) {
	x := speech(16000, 4, 0.4, 0.0005, 5)
	base := fingerprint(x)
	if len(base) != 64 || FingerprintSimilarity(base, base) != 1 {
		t.Fatalf("fingerprint %q", base)
	}
	padded := append(make([]float64, 7000), scale(x, 0.5)...)
	r := rand.New(rand.NewSource(9))
	for i := range padded {
		padded[i] += 15 * r.NormFloat64()
	}
	if got := FingerprintSimilarity(base, fingerprint(padded)); got < 0.98 {
		t.Errorf("a quieter, shifted, noisier copy scores %.3f", got)
	}
	up := speech(48000, 4, 0.4, 0.0005, 5)
	if got := FingerprintSimilarity(fingerprint(decode(decimate3(up))), fingerprint(decode(decimate3(scale(up, 0.3))))); got < 0.98 {
		t.Errorf("a 48 kHz copy scores %.3f", got)
	}
	for seed := int64(20); seed < 40; seed++ {
		if got := FingerprintSimilarity(base, fingerprint(speech(16000, 4, 0.4, 0.0005, seed))); got > 0.9 {
			t.Errorf("unrelated speech %d scores %.3f", seed, got)
		}
	}
	for _, bad := range []string{"", "zz", "00ff", strings.Repeat("0", 63)} {
		if FingerprintSimilarity(base, bad) != 0 || FingerprintSimilarity(bad, bad) != 0 {
			t.Errorf("%q compared", bad)
		}
	}
}

func TestEveryRejectionIsBilingual(t *testing.T) {
	want := []string{"too_large", "wrong_format", "truncated", "too_short", "too_long", "corrupt", "silent",
		"low_volume", "clipped", "excessive_noise", "incomplete"}
	seen := map[string]bool{}
	for _, r := range []*Rejection{rejectTooLarge(), rejectFormat(), rejectTruncated(), rejectShort(), rejectLong(),
		rejectConstant(), rejectOffset(), rejectSilent(), rejectQuiet(), rejectClipping(), rejectNoise(), rejectIncomplete()} {
		seen[r.Code] = true
		devanagari := strings.IndexFunc(r.MessageNe, func(c rune) bool { return unicode.Is(unicode.Devanagari, c) }) >= 0
		if r.Message == "" || !devanagari {
			t.Errorf("%s: %q / %q", r.Code, r.Message, r.MessageNe)
		}
	}
	for _, code := range want {
		if !seen[code] {
			t.Errorf("no message for %s", code)
		}
	}
}

func TestDamagedContainersNeverPanic(t *testing.T) {
	good := wav(16000, tone(16000, 0.6, 0.3))
	r := rand.New(rand.NewSource(1))
	for i := 0; i < 1000; i++ {
		data := bytes.Clone(good)
		for j := 0; j <= r.Intn(4); j++ {
			data[r.Intn(60)] = byte(r.Intn(256))
		}
		_, _ = ValidateForPrompt(data[:r.Intn(len(data)+1)], sentence, 0, 0, "read_aloud")
		_, _ = ValidateForPrompt(data, sentence, 0, 0, "read_aloud")
	}
	odd := append(bytes.Clone(good), 0, 0)
	if code(t, odd, 0, 0) != "truncated" {
		t.Error("trailing bytes accepted")
	}
}
