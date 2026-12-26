// Package voice is the Voice Lab: audio validation, encrypted storage and the endpoints.
package voice

import (
	"crypto/sha256"
	"encoding/binary"
	"encoding/hex"
	"math"
)

// MaxBytes is the largest upload accepted (the database has the same bound).
const MaxBytes = 3 << 20

// Thresholds of the automatic checks; to be tuned on real recordings.
const (
	minSeconds     = 0.5
	maxSeconds     = 30.0
	silenceDBFS    = -50.0
	minVoicedShare = 0.20
	rejectClipped  = 0.01
	flagClipped    = 0.001
	maxDCOffset    = 0.10
)

// Rejection is why a recording was refused. Refused audio is never written.
type Rejection struct{ Code, Message string }

func (r *Rejection) Error() string { return r.Code + ": " + r.Message }

func reject(code, message string) *Rejection { return &Rejection{code, message} }

// Audio is a validated recording.
type Audio struct {
	SampleRate   int
	DurationMs   int
	RMSDBFS      float64
	ClippedRatio float64
	// Flagged asks the moderator to listen for distortion.
	Flagged bool
	// PCMSHA256 identifies the samples, whatever the container held.
	PCMSHA256 string
	// File is the recording rewritten with a canonical header: every metadata chunk is dropped.
	File []byte
}

func dbfs(sumSquares float64, n int) float64 {
	if n == 0 || sumSquares == 0 {
		return -120
	}
	return max(-120, 10*math.Log10(sumSquares/float64(n)/(32768*32768)))
}

// pcm returns the sample rate and data chunk of a mono 16-bit PCM RIFF/WAVE file.
func pcm(data []byte) (int, []byte, error) {
	format := reject("wrong_format", "The file must be a mono 16-bit PCM WAV at 16 or 48 kHz.")
	truncated := reject("truncated", "The recording is incomplete.")
	if len(data) < 44 || string(data[0:4]) != "RIFF" || string(data[8:12]) != "WAVE" {
		return 0, nil, format
	}
	if size := int64(binary.LittleEndian.Uint32(data[4:8])); size+8 != int64(len(data)) {
		return 0, nil, truncated
	}
	rate := 0
	var samples []byte
	for offset := 12; offset < len(data); {
		if offset+8 > len(data) {
			return 0, nil, truncated
		}
		id := string(data[offset : offset+4])
		size := int64(binary.LittleEndian.Uint32(data[offset+4 : offset+8]))
		offset += 8
		if size > int64(len(data)-offset) {
			return 0, nil, truncated
		}
		body := data[offset : offset+int(size)]
		switch id {
		case "fmt ":
			if rate != 0 || len(body) < 16 {
				return 0, nil, format
			}
			le := binary.LittleEndian
			r := int(le.Uint32(body[4:8]))
			if le.Uint16(body[0:2]) != 1 || le.Uint16(body[2:4]) != 1 || le.Uint16(body[14:16]) != 16 ||
				le.Uint16(body[12:14]) != 2 || (r != 16000 && r != 48000) || int(le.Uint32(body[8:12])) != r*2 {
				return 0, nil, format
			}
			rate = r
		case "data":
			if rate == 0 || samples != nil {
				return 0, nil, format
			}
			samples = body
		}
		offset += int(size) + int(size&1) // chunks are word aligned
	}
	if rate == 0 || samples == nil {
		return 0, nil, format
	}
	if len(samples)%2 != 0 {
		return 0, nil, truncated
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

// Validate checks a recording in memory. promptMin and promptMax are the prompt's own bounds in
// seconds; zero means none.
func Validate(data []byte, promptMin, promptMax float64) (*Audio, error) {
	if len(data) > MaxBytes {
		return nil, reject("too_large", "The recording is larger than 3 MiB.")
	}
	rate, samples, err := pcm(data)
	if err != nil {
		return nil, err
	}
	n := len(samples) / 2
	seconds := float64(n) / float64(rate)
	if seconds < max(minSeconds, promptMin) {
		return nil, reject("too_short", "The recording is too short for this prompt.")
	}
	limit := maxSeconds
	if promptMax > 0 {
		limit = min(limit, promptMax)
	}
	if seconds > limit {
		return nil, reject("too_long", "The recording is too long for this prompt.")
	}

	frame := rate * 30 / 1000
	var sum, sumSquares, frameSquares float64
	var clipped, frames, voiced, inFrame int
	first := int16(binary.LittleEndian.Uint16(samples))
	constant := true
	for i := 0; i < n; i++ {
		s := int16(binary.LittleEndian.Uint16(samples[2*i:]))
		v := float64(s)
		sum += v
		sumSquares += v * v
		frameSquares += v * v
		if s == math.MaxInt16 || s <= math.MinInt16+1 {
			clipped++
		}
		if s != first {
			constant = false
		}
		if inFrame++; inFrame == frame {
			frames++
			if dbfs(frameSquares, frame) > silenceDBFS {
				voiced++
			}
			inFrame, frameSquares = 0, 0
		}
	}
	rms := dbfs(sumSquares, n)
	ratio := float64(clipped) / float64(n)
	switch {
	case constant && first != 0:
		return nil, reject("corrupt", "The recording holds a constant signal.")
	case rms < silenceDBFS:
		return nil, reject("silent", "The recording is silent.")
	case math.Abs(sum/float64(n))/32768 > maxDCOffset:
		return nil, reject("corrupt", "The recording has a large DC offset.")
	case ratio > rejectClipped:
		return nil, reject("clipped", "The recording is distorted. Move back from the microphone and try again.")
	case frames > 0 && float64(voiced)/float64(frames) < minVoicedShare:
		return nil, reject("silent", "The recording is mostly silence.")
	}
	digest := sha256.Sum256(samples)
	return &Audio{
		SampleRate: rate, DurationMs: int(math.Round(seconds * 1000)), RMSDBFS: rms, ClippedRatio: ratio,
		Flagged: ratio > flagClipped, PCMSHA256: hex.EncodeToString(digest[:]), File: Canonical(rate, samples),
	}, nil
}
