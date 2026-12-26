// Package voice is the Voice Lab: audio validation, encrypted storage and the endpoints.
package voice

import (
	"crypto/sha256"
	"encoding/binary"
	"encoding/hex"
	"math"
	"slices"
	"strings"
	"sync"
)

// MaxBytes is the largest upload accepted (the database has the same bound).
const MaxBytes = 3 << 20

// standardRate is the rate of every stored recording and the only one the speech models read.
const standardRate = 16000

// Thresholds of the automatic checks; to be tuned on real recordings.
const (
	minSeconds     = 0.5
	maxSeconds     = 30.0
	silenceDBFS    = -50.0
	minVoicedShare = 0.20
	rejectClipped  = 0.01
	flagClipped    = 0.001
	maxDCOffset    = 0.10

	lowRMSDBFS     = -44.0
	lowPeakDBFS    = -24.0
	lowWarnDBFS    = -36.0
	loudNoiseDBFS  = -26.0
	rejectSNRDB    = 6.0
	flagSNRDB      = 10.0
	cutoffMarginDB = 4.0
	flagOverlap    = 0.70
)

// Pace bounds for read-aloud prompts, in seconds per written word. Conversational Nepali runs at
// two to four words a second, so the floor is about twice the fastest speech and the ceilings leave
// room for people who read slowly or pause. They catch recordings of something else, not accents.
const (
	floorPerWord      = 0.14
	slowPerWord       = 1.5
	slowLead          = 4.0
	abnormalPerWord   = 2.5
	abnormalLead      = 10.0
	speechPerWord     = 0.08
	minWordsForSpeech = 4
)

// Flags ask a person to listen; none of them refuses a recording.
const (
	FlagClipping       = "flag_clipping"
	FlagLowVolume      = "low_volume_warn"
	FlagNoisy          = "noisy_background"
	FlagPossibleCutoff = "possible_cutoff"
	FlagOverlap        = "possible_overlapping_speakers"
)

// Rejection is why a recording was refused, in English and Nepali. Refused audio is never written.
type Rejection struct{ Code, Message, MessageNe string }

func (r *Rejection) Error() string { return r.Code + ": " + r.Message }

func reject(code, message, messageNe string) *Rejection {
	return &Rejection{Code: code, Message: message, MessageNe: messageNe}
}

func rejectTooLarge() *Rejection {
	return reject("too_large", "The recording is larger than 3 MiB. Please record a shorter clip.",
		"रेकर्डिङ ३ एमबीभन्दा ठूलो भयो। कृपया छोटो रेकर्डिङ पठाउनुहोस्।")
}

func rejectFormat() *Rejection {
	return reject("wrong_format", "The file must be a mono 16-bit PCM WAV at 16 or 48 kHz.",
		"फाइल १६ वा ४८ kHz को मोनो १६-बिट PCM WAV हुनुपर्छ।")
}

func rejectTruncated() *Rejection {
	return reject("truncated", "The recording did not arrive completely. Please send it again.",
		"रेकर्डिङ पूरा आइपुगेन। कृपया फेरि पठाउनुहोस्।")
}

func rejectShort() *Rejection {
	return reject("too_short", "The recording is too short for this prompt. Please read all of it.",
		"यो वाक्यका लागि रेकर्डिङ धेरै छोटो भयो। कृपया पूरा वाक्य पढ्नुहोस्।")
}

func rejectLong() *Rejection {
	return reject("too_long", "The recording is too long for this prompt. Please stop soon after you finish speaking.",
		"यो वाक्यका लागि रेकर्डिङ धेरै लामो भयो। बोलिसकेपछि चाँडै रोक्नुहोस्।")
}

func rejectConstant() *Rejection {
	return reject("corrupt", "The recording holds no sound, only a constant signal. Please check your microphone.",
		"रेकर्डिङमा आवाज छैन, एकनासको सङ्केत मात्र छ। कृपया माइक्रोफोन जाँच्नुहोस्।")
}

func rejectOffset() *Rejection {
	return reject("corrupt", "The recording is damaged by a large DC offset. Please try another microphone.",
		"माइक्रोफोनको सङ्केत बिग्रिएको छ। कृपया अर्को माइक्रोफोन प्रयोग गर्नुहोस्।")
}

func rejectSilent() *Rejection {
	return reject("silent", "We could not hear any speech. Check that the microphone is on and try again.",
		"आवाज सुनिएन। माइक्रोफोन खुला छ कि छैन जाँचेर फेरि प्रयास गर्नुहोस्।")
}

func rejectQuiet() *Rejection {
	return reject("low_volume", "The recording is too quiet. Move closer to the microphone or speak a little louder.",
		"आवाज धेरै सानो छ। माइक्रोफोन नजिक गएर वा अलि ठूलो स्वरमा बोल्नुहोस्।")
}

func rejectClipping() *Rejection {
	return reject("clipped", "The recording is distorted. Move back from the microphone and try again.",
		"आवाज फाटेको छ। माइक्रोफोनबाट अलि टाढा बसेर फेरि प्रयास गर्नुहोस्।")
}

func rejectNoise() *Rejection {
	return reject("excessive_noise", "The background noise is as loud as the speech. Please record in a quieter place.",
		"पछाडिको हल्ला बोलीजत्तिकै ठूलो छ। कृपया शान्त ठाउँमा रेकर्ड गर्नुहोस्।")
}

func rejectIncomplete() *Rejection {
	return reject("incomplete", "Only a small part of the prompt was spoken. Please read the whole sentence.",
		"वाक्यको थोरै भाग मात्र सुनियो। कृपया पूरा वाक्य पढ्नुहोस्।")
}

// Audio is a validated recording.
type Audio struct {
	// SampleRate is the rate of File, always 16 kHz; OriginalSampleRate is the rate of the upload.
	SampleRate         int
	OriginalSampleRate int
	DurationMs         int
	RMSDBFS            float64
	PeakDBFS           float64
	// NoiseFloorDBFS is the 15th percentile of the frame levels; SNRDB is how far the 90th
	// percentile lies above it.
	NoiseFloorDBFS float64
	SNRDB          float64
	ClippedRatio   float64
	// VoicedRatio is the share of 30 ms frames above the silence threshold.
	VoicedRatio float64
	DCOffset    float64
	// OverlapRisk is a 0..1 heuristic for more than one simultaneous speaker.
	OverlapRisk float64
	// Flagged asks a person to listen; Flags says for what.
	Flagged bool
	Flags   []string
	// PCMSHA256 identifies the samples in File, whatever the container held.
	PCMSHA256 string
	// OriginalSHA256 identifies the uploaded bytes.
	OriginalSHA256   string
	AudioFingerprint string
	// File is the recording as 16 kHz mono 16-bit PCM with a canonical header: every metadata
	// chunk is dropped.
	File []byte
	// OriginalFile is the upload, byte for byte, metadata chunks included.
	OriginalFile []byte
}

func dbfs(sumSquares float64, n int) float64 {
	if n == 0 || sumSquares == 0 {
		return -120
	}
	return max(-120, 10*math.Log10(sumSquares/float64(n)/(32768*32768)))
}

// pcm returns the sample rate and data chunk of a mono 16-bit PCM RIFF/WAVE file.
func pcm(data []byte) (int, []byte, error) {
	if len(data) < 44 || string(data[0:4]) != "RIFF" || string(data[8:12]) != "WAVE" {
		return 0, nil, rejectFormat()
	}
	if size := int64(binary.LittleEndian.Uint32(data[4:8])); size+8 != int64(len(data)) {
		return 0, nil, rejectTruncated()
	}
	rate := 0
	var samples []byte
	for offset := 12; offset < len(data); {
		if offset+8 > len(data) {
			return 0, nil, rejectTruncated()
		}
		id := string(data[offset : offset+4])
		size := int64(binary.LittleEndian.Uint32(data[offset+4 : offset+8]))
		offset += 8
		if size > int64(len(data)-offset) {
			return 0, nil, rejectTruncated()
		}
		body := data[offset : offset+int(size)]
		switch id {
		case "fmt ":
			if rate != 0 || len(body) < 16 {
				return 0, nil, rejectFormat()
			}
			le := binary.LittleEndian
			r := int(le.Uint32(body[4:8]))
			if le.Uint16(body[0:2]) != 1 || le.Uint16(body[2:4]) != 1 || le.Uint16(body[14:16]) != 16 ||
				le.Uint16(body[12:14]) != 2 || (r != 16000 && r != 48000) || int(le.Uint32(body[8:12])) != r*2 {
				return 0, nil, rejectFormat()
			}
			rate = r
		case "data":
			if rate == 0 || samples != nil {
				return 0, nil, rejectFormat()
			}
			samples = body
		}
		offset += int(size) + int(size&1) // chunks are word aligned
	}
	if rate == 0 || samples == nil {
		return 0, nil, rejectFormat()
	}
	if len(samples)%2 != 0 {
		return 0, nil, rejectTruncated()
	}
	return rate, samples, nil
}

// Canonical builds the only header this service ever stores.
func Canonical(rate int, samples []byte) []byte {
	out := make([]byte, 44+len(samples))
	le := binary.LittleEndian
	copy(out[0:], "RIFF")
	le.PutUint32(out[4:], uint32(36+len(samples)))
	copy(out[8:], "WAVEfmt ")
	le.PutUint32(out[16:], 16)
	le.PutUint16(out[20:], 1) // PCM
	le.PutUint16(out[22:], 1) // mono
	le.PutUint32(out[24:], uint32(rate))
	le.PutUint32(out[28:], uint32(rate*2))
	le.PutUint16(out[32:], 2)
	le.PutUint16(out[34:], 16)
	copy(out[36:], "data")
	le.PutUint32(out[40:], uint32(len(samples)))
	copy(out[44:], samples)
	return out
}

func decode(samples []byte) []float64 {
	out := make([]float64, len(samples)/2)
	for i := range out {
		out[i] = float64(int16(binary.LittleEndian.Uint16(samples[2*i:])))
	}
	return out
}

// decimationTaps is half of a symmetric 301-tap Kaiser low-pass at 48 kHz: flat to 7.2 kHz and
// about 80 dB down from 8 kHz, so nothing above the new Nyquist frequency folds back.
var decimationTaps = sync.OnceValue(func() []float64 {
	const (
		half   = 150
		cutoff = 7600.0 / 48000
		beta   = 7.857
	)
	bessel := func(x float64) float64 {
		sum, term := 1.0, 1.0
		for k := 1.0; term > 1e-12*sum; k++ {
			term *= (x / (2 * k)) * (x / (2 * k))
			sum += term
		}
		return sum
	}
	taps := make([]float64, half+1)
	total := 0.0
	for i := range taps {
		x := float64(i)
		sinc := 2 * cutoff
		if i > 0 {
			sinc = math.Sin(2*math.Pi*cutoff*x) / (math.Pi * x)
		}
		taps[i] = sinc * bessel(beta*math.Sqrt(1-x*x/(half*half))) / bessel(beta)
		total += taps[i]
		if i > 0 {
			total += taps[i]
		}
	}
	for i := range taps {
		taps[i] /= total
	}
	return taps
})

// decimate3 turns 48 kHz samples into 16 kHz PCM. It filters only against aliasing: no gain, noise
// reduction or trimming. The filter is symmetric, so the timing does not shift.
func decimate3(in []float64) []byte {
	taps := decimationTaps()
	at := func(i int) float64 {
		if i < 0 || i >= len(in) {
			return 0
		}
		return in[i]
	}
	n := len(in) / 3
	out := make([]byte, 2*n)
	for i := 0; i < n; i++ {
		center := 3 * i
		v := taps[0] * in[center]
		if center >= len(taps) && center+len(taps) <= len(in) {
			for k := 1; k < len(taps); k++ {
				v += taps[k] * (in[center-k] + in[center+k])
			}
		} else {
			for k := 1; k < len(taps); k++ {
				v += taps[k] * (at(center-k) + at(center+k))
			}
		}
		v = math.Round(max(math.MinInt16, min(math.MaxInt16, v)))
		binary.LittleEndian.PutUint16(out[2*i:], uint16(int16(v)))
	}
	return out
}

// standardize returns 16 kHz mono PCM for a checked upload.
func standardize(rate int, samples []byte) []byte {
	if rate == standardRate {
		return samples
	}
	return decimate3(decode(samples))
}

// frameLevels returns the level of every whole frame of the given length.
func frameLevels(x []float64, frame int) []float64 {
	out := make([]float64, 0, len(x)/frame)
	for start := 0; start+frame <= len(x); start += frame {
		sum := 0.0
		for _, v := range x[start : start+frame] {
			sum += v * v
		}
		out = append(out, dbfs(sum, frame))
	}
	return out
}

func level(x []float64) float64 {
	sum := 0.0
	for _, v := range x {
		sum += v * v
	}
	return dbfs(sum, len(x))
}

// percentile reads a value from an ascending slice.
func percentile(sorted []float64, p float64) float64 {
	if len(sorted) == 0 {
		return -120
	}
	return sorted[int(math.Round(p*float64(len(sorted)-1)))]
}

// promptWords counts the words a reader has to say.
func promptWords(text string) int { return len(strings.Fields(NormalizeNepali(text))) }

// Validate checks a recording in memory. promptMin and promptMax are the prompt's own bounds in
// seconds; zero means none. It measures everything but refuses only for damage, silence, clipping
// and duration, and Flagged reports clipping alone; ValidateForPrompt adds the other checks.
func Validate(data []byte, promptMin, promptMax float64) (*Audio, error) {
	lo := max(minSeconds, promptMin)
	hi := maxSeconds
	if promptMax > 0 {
		hi = min(hi, promptMax)
	}
	a, _, err := inspect(data, lo, hi, false)
	if err != nil {
		return nil, err
	}
	a.Flagged = a.ClippedRatio > flagClipped
	return a, nil
}

// paceBounds combines the prompt's own limits with what its length makes plausible. The ceiling is
// raised above promptMax when a slow reader would need longer.
func paceBounds(words int, promptMin, promptMax float64) (lo, hi float64) {
	lo, hi = max(minSeconds, promptMin), maxSeconds
	if promptMax > 0 {
		hi = min(hi, promptMax)
	}
	if words > 0 {
		w := float64(words)
		lo = max(lo, floorPerWord*w)
		hi = min(hi, abnormalLead+abnormalPerWord*w)
		hi = min(maxSeconds, max(hi, slowLead+slowPerWord*w))
	}
	return min(lo, hi), hi
}

// ValidateForPrompt runs every automatic check. In read_aloud mode promptText is what the person
// reads and its length bounds the duration; in natural_speech mode it is only a topic.
func ValidateForPrompt(data []byte, promptText string, promptMin, promptMax float64, recordingMode string) (*Audio, error) {
	words := 0
	if recordingMode == "read_aloud" {
		words = promptWords(promptText)
	}
	lo, hi := paceBounds(words, promptMin, promptMax)
	a, m, err := inspect(data, lo, hi, true)
	if err != nil {
		return nil, err
	}
	if a.NoiseFloorDBFS > loudNoiseDBFS && a.SNRDB < rejectSNRDB {
		return nil, rejectNoise()
	}
	if words >= minWordsForSpeech && m.speechSeconds < speechPerWord*float64(words) {
		return nil, rejectIncomplete()
	}
	if m.cutTail(a, lo) {
		a.Flags = append(a.Flags, FlagPossibleCutoff)
	}
	a.Flagged = len(a.Flags) > 0
	return a, nil
}

// measurement holds what the prompt-dependent checks need beyond Audio.
type measurement struct {
	pcm           []float64 // 16 kHz
	speechDBFS    float64
	speechSeconds float64
}

// inspect parses, measures and standardizes a recording that should last lo to hi seconds.
func inspect(data []byte, lo, hi float64, volumeCheck bool) (*Audio, *measurement, error) {
	if len(data) > MaxBytes {
		return nil, nil, rejectTooLarge()
	}
	rate, samples, err := pcm(data)
	if err != nil {
		return nil, nil, err
	}
	x := decode(samples)
	n := len(x)
	seconds := float64(n) / float64(rate)
	if seconds < lo {
		return nil, nil, rejectShort()
	}
	if seconds > hi {
		return nil, nil, rejectLong()
	}

	// Damage and loudness are measured on the upload itself, before any resampling.
	var sum, sumSquares, peak float64
	clipped, constant := 0, true
	for _, v := range x {
		sum += v
		sumSquares += v * v
		peak = max(peak, math.Abs(v))
		if v == math.MaxInt16 || v <= math.MinInt16+1 {
			clipped++
		}
		if v != x[0] {
			constant = false
		}
	}
	levels := frameLevels(x, rate*30/1000)
	voiced := 0
	for _, l := range levels {
		if l > silenceDBFS {
			voiced++
		}
	}
	slices.Sort(levels)
	a := &Audio{
		SampleRate: standardRate, OriginalSampleRate: rate,
		DurationMs:     int(math.Round(seconds * 1000)),
		RMSDBFS:        dbfs(sumSquares, n),
		PeakDBFS:       dbfs(peak*peak, 1),
		NoiseFloorDBFS: percentile(levels, 0.15),
		ClippedRatio:   float64(clipped) / float64(n),
		DCOffset:       sum / float64(n) / 32768,
	}
	if len(levels) > 0 {
		a.VoicedRatio = float64(voiced) / float64(len(levels))
	}
	speech := percentile(levels, 0.90)
	a.SNRDB = speech - a.NoiseFloorDBFS

	switch {
	case constant && x[0] != 0:
		return nil, nil, rejectConstant()
	case a.RMSDBFS < silenceDBFS:
		return nil, nil, rejectSilent()
	case math.Abs(a.DCOffset) > maxDCOffset:
		return nil, nil, rejectOffset()
	case a.ClippedRatio > rejectClipped:
		return nil, nil, rejectClipping()
	case volumeCheck && (a.RMSDBFS < lowRMSDBFS || a.PeakDBFS < lowPeakDBFS):
		return nil, nil, rejectQuiet()
	case a.VoicedRatio < minVoicedShare:
		return nil, nil, rejectSilent()
	}

	standard := standardize(rate, samples)
	m := &measurement{pcm: decode(standard), speechDBFS: speech}
	active := 0
	for _, l := range levels {
		if l > max(silenceDBFS, speech-25) {
			active++
		}
	}
	m.speechSeconds = float64(active) * 0.03
	a.OverlapRisk = overlapRisk(m.pcm)
	a.AudioFingerprint = fingerprint(m.pcm)

	if a.ClippedRatio > flagClipped {
		a.Flags = append(a.Flags, FlagClipping)
	}
	if a.RMSDBFS < lowWarnDBFS {
		a.Flags = append(a.Flags, FlagLowVolume)
	}
	if a.SNRDB < flagSNRDB {
		a.Flags = append(a.Flags, FlagNoisy)
	}
	if a.OverlapRisk > flagOverlap {
		a.Flags = append(a.Flags, FlagOverlap)
	}

	digest, original := sha256.Sum256(standard), sha256.Sum256(data)
	a.PCMSHA256 = hex.EncodeToString(digest[:])
	a.OriginalSHA256 = hex.EncodeToString(original[:])
	a.File = Canonical(standardRate, standard)
	a.OriginalFile = data
	return a, m, nil
}

// cutTail reports a recording that seems to stop in the middle of a word: its last 60 ms are as
// loud as the speech, and either nothing shows the voice falling away or the whole recording is
// close to the shortest plausible length.
func (m *measurement) cutTail(a *Audio, shortest float64) bool {
	x := m.pcm
	// Digital silence after the voice is padding, not a decay.
	for len(x) > 0 && math.Abs(x[len(x)-1]) <= 1 {
		x = x[:len(x)-1]
	}
	const tail, before = standardRate * 60 / 1000, standardRate * 120 / 1000
	if len(x) < tail+before {
		return false
	}
	end := level(x[len(x)-tail:])
	if end < m.speechDBFS-cutoffMarginDB {
		return false
	}
	abrupt := end > level(x[len(x)-tail-before:len(x)-tail])-3
	return abrupt || float64(a.DurationMs)/1000 < 1.25*shortest
}

const fingerprintBuckets = 32

// fingerprint describes how the energy of a recording moves in time: 32 buckets between the first
// and the last loud frame, each a level relative to the loudest one. Volume, resampling, re-encoding
// and leading or trailing silence hardly change it.
func fingerprint(x []float64) string {
	const hop = standardRate / 100
	levels := frameLevels(x, hop)
	if len(levels) == 0 {
		return ""
	}
	loudest := slices.Max(levels)
	first, last := 0, len(levels)-1
	for first < last && levels[first] < loudest-20 {
		first++
	}
	for last > first && levels[last] < loudest-20 {
		last--
	}
	active := x[first*hop : (last+1)*hop]
	buckets := make([]float64, fingerprintBuckets)
	for i := range buckets {
		start := i * len(active) / fingerprintBuckets
		buckets[i] = level(active[start:max(start+1, (i+1)*len(active)/fingerprintBuckets)])
	}
	top := slices.Max(buckets)
	raw := make([]byte, fingerprintBuckets)
	for i, b := range buckets {
		raw[i] = byte(math.Round(255 * max(0, 1+(b-top)/40)))
	}
	return hex.EncodeToString(raw)
}

// FingerprintSimilarity compares two fingerprints: 1 for the same energy pattern, near 0 for
// unrelated ones. It is the cosine of the angle between the envelopes after their averages are
// removed, because the raw values are all positive and would look alike for any two recordings.
// Anything that is not a fingerprint is similar to nothing.
func FingerprintSimilarity(a, b string) float64 {
	p, errA := hex.DecodeString(a)
	q, errB := hex.DecodeString(b)
	if errA != nil || errB != nil || len(p) != fingerprintBuckets || len(q) != fingerprintBuckets {
		return 0
	}
	if a == b {
		return 1
	}
	var meanP, meanQ float64
	for i := range p {
		meanP += float64(p[i]) / fingerprintBuckets
		meanQ += float64(q[i]) / fingerprintBuckets
	}
	var dot, pp, qq float64
	for i := range p {
		u, v := float64(p[i])-meanP, float64(q[i])-meanQ
		dot += u * v
		pp += u * u
		qq += v * v
	}
	if pp == 0 || qq == 0 {
		return 0
	}
	return max(0, min(1, dot/math.Sqrt(pp*qq)))
}

// overlapRisk estimates from 0 to 1 whether several people speak at once. One voice leaves gaps
// between syllables and rarely fills the low (vowel) and high (fricative) bands in the same moment;
// two voices fill each other's gaps in both. Steady background noise also fills gaps, but its quiet
// frames are all equally loud, which counts against it.
//
// The weights are a logistic fit on 600 FLEURS Nepali clips, alone, with added noise, and mixed in
// pairs. On the half not used for fitting, risk exceeded flagOverlap for 0.3% of single speakers and
// 53% of equally loud pairs, so a high value is a reason to listen and a low one proves nothing.
func overlapRisk(x []float64) float64 {
	const (
		frame     = standardRate * 30 / 1000
		minFrames = 100 // three seconds; less is too little evidence
	)
	levels := frameLevels(x, frame)
	if len(levels) == 0 {
		return 0
	}
	sorted := func(v []float64) []float64 {
		v = slices.Clone(v)
		slices.Sort(v)
		return v
	}
	top := percentile(sorted(levels), 0.90)
	first, last := 0, len(levels)-1
	for first < last && levels[first] < top-20 {
		first++
	}
	for last > first && levels[last] < top-20 {
		last--
	}
	x, levels = x[first*frame:(last+1)*frame], levels[first:last+1]
	n := len(levels)

	low, high := make([]float64, n), make([]float64, n)
	lowGain, highGain := 1-math.Exp(-2*math.Pi*1000/standardRate), 1-math.Exp(-2*math.Pi*3000/standardRate)
	var lowState, highState float64
	for i := range levels {
		var lowSum, highSum float64
		for _, v := range x[i*frame : (i+1)*frame] {
			lowState += lowGain * (v - lowState)
			highState += highGain * (v - highState)
			lowSum += lowState * lowState
			highSum += (v - highState) * (v - highState)
		}
		low[i], high[i] = dbfs(lowSum, frame), dbfs(highSum, frame)
	}
	lowTop, highTop := percentile(sorted(low), 0.90), percentile(sorted(high), 0.90)
	var filled, lowBusy, highBusy, bothBusy float64
	for i, l := range levels {
		if l >= top-15 {
			filled++
		}
		inLow, inHigh := low[i] > lowTop-10, high[i] > highTop-10
		if inLow {
			lowBusy++
		}
		if inHigh {
			highBusy++
		}
		if inLow && inHigh {
			bothBusy++
		}
	}
	ordered := sorted(levels)
	spread := min(20, percentile(ordered, 0.40)-percentile(ordered, 0.05)) / 20
	total := float64(n)
	score := 50.28*filled/total + 35.30*bothBusy/total + 44.99*lowBusy/total - 29.44*highBusy/total +
		12.08*spread - 88.98
	return min(1, total/minFrames) / (1 + math.Exp(-score))
}
