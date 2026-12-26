package voice

import (
	"bytes"
	"context"
	"encoding/binary"
	"errors"
	"io/fs"
	"math"
	"os"
	"path/filepath"
	"testing"
	"time"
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
