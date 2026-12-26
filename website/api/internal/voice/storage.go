package voice

import (
	"bufio"
	"context"
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io/fs"
	"os"
	"path/filepath"
	"regexp"
	"syscall"
	"time"

	"github.com/Rajsitaula/akshar/website/api/internal/store"
)

// minFreeBytes keeps headroom on the volume; uploads are refused below it.
const minFreeBytes = 256 << 20

var storageKeyRe = regexp.MustCompile(`^[0-9a-f]{32}$`)

// Storage keeps recordings encrypted with AES-256-GCM: each file has its own random key, wrapped
// by the master key so destroying the wrapped key makes any leftover copy unreadable. When a
// dedicated private volume (Dir) is mounted and writable, ciphertext is stored on disk; otherwise
// ciphertext falls back to the encrypted voice_audio_blobs table in PostgreSQL (DB) so single-
// container deployments without a disk volume still persist encrypted recordings safely.
type Storage struct {
	Dir    string
	Master []byte
	DB     *store.Store
}

func (s *Storage) diskWritable() bool {
	if s.Dir == "" {
		return false
	}
	f, err := os.CreateTemp(s.Dir, ".probe-*")
	if err != nil {
		return false
	}
	name := f.Name()
	f.Close()
	if os.Remove(name) != nil {
		return false
	}
	var stat syscall.Statfs_t
	if err := syscall.Statfs(s.Dir, &stat); err != nil {
		return false
	}
	return uint64(stat.Bavail)*uint64(stat.Bsize) >= minFreeBytes
}

// Writable reports whether uploads can be stored now.
func (s *Storage) Writable() bool {
	if len(s.Master) != 32 {
		return false
	}
	return s.diskWritable() || s.DB != nil
}

func (s *Storage) path(key string) (string, error) {
	if !storageKeyRe.MatchString(key) {
		return "", errors.New("invalid storage key")
	}
	return filepath.Join(s.Dir, key[:2], key+".wav.enc"), nil
}

// seal returns nonce||ciphertext, bound to the storage key so files cannot be swapped.
func seal(key, plain []byte, binding string) ([]byte, error) {
	gcm, err := newGCM(key)
	if err != nil {
		return nil, err
	}
	nonce := make([]byte, gcm.NonceSize())
	if _, err := rand.Read(nonce); err != nil {
		return nil, err
	}
	return gcm.Seal(nonce, nonce, plain, []byte(binding)), nil
}

func open(key, sealed []byte, binding string) ([]byte, error) {
	gcm, err := newGCM(key)
	if err != nil {
		return nil, err
	}
	if len(sealed) < gcm.NonceSize() {
		return nil, errors.New("ciphertext is too short")
	}
	return gcm.Open(nil, sealed[:gcm.NonceSize()], sealed[gcm.NonceSize():], []byte(binding))
}

func newGCM(key []byte) (cipher.AEAD, error) {
	block, err := aes.NewCipher(key)
	if err != nil {
		return nil, err
	}
	return cipher.NewGCM(block)
}

// Save encrypts and stores a recording: atomic mode-0600 file on Dir when writable, or
// encrypted ciphertext row in voice_audio_blobs when running without a disk volume.
func (s *Storage) Save(ctx context.Context, plain []byte) (storageKey string, wrapped []byte, err error) {
	if len(s.Master) != 32 {
		return "", nil, errors.New("voice master key is not configured")
	}
	name, fileKey := make([]byte, 16), make([]byte, 32)
	if _, err = rand.Read(name); err != nil {
		return "", nil, err
	}
	if _, err = rand.Read(fileKey); err != nil {
		return "", nil, err
	}
	storageKey = hex.EncodeToString(name)
	sealed, err := seal(fileKey, plain, storageKey)
	if err != nil {
		return "", nil, err
	}
	if wrapped, err = seal(s.Master, fileKey, storageKey); err != nil {
		return "", nil, err
	}

	if s.diskWritable() {
		target, err := s.path(storageKey)
		if err != nil {
			return "", nil, err
		}
		dir := filepath.Dir(target)
		if err = os.MkdirAll(dir, 0o700); err != nil {
			return "", nil, err
		}
		tmp, err := os.CreateTemp(dir, ".upload-*") // created 0600
		if err != nil {
			return "", nil, err
		}
		defer os.Remove(tmp.Name())
		if _, err = tmp.Write(sealed); err == nil {
			err = tmp.Sync()
		}
		if closeErr := tmp.Close(); err == nil {
			err = closeErr
		}
		if err != nil {
			return "", nil, err
		}
		if err = os.Rename(tmp.Name(), target); err != nil {
			return "", nil, err
		}
		if handle, dirErr := os.Open(dir); dirErr == nil {
			_ = handle.Sync()
			handle.Close()
		}
		return storageKey, wrapped, nil
	}

	if s.DB != nil {
		_, err = s.DB.Exec(ctx, `INSERT INTO voice_audio_blobs (storage_key, ciphertext) VALUES ($1, $2)`, storageKey, sealed)
		if err != nil {
			return "", nil, err
		}
		return storageKey, wrapped, nil
	}

	return "", nil, errors.New("voice storage is not writable")
}

// Load decrypts a stored recording from disk or, if not on disk, from voice_audio_blobs.
func (s *Storage) Load(ctx context.Context, storageKey string, wrapped []byte) ([]byte, error) {
	if !storageKeyRe.MatchString(storageKey) {
		return nil, errors.New("invalid storage key")
	}
	var sealed []byte
	var err error
	if s.Dir != "" {
		target, pErr := s.path(storageKey)
		if pErr != nil {
			return nil, pErr
		}
		sealed, err = os.ReadFile(target)
	}
	if len(sealed) == 0 && s.DB != nil && (s.Dir == "" || errors.Is(err, fs.ErrNotExist)) {
		err = s.DB.QueryRow(ctx, `SELECT ciphertext FROM voice_audio_blobs WHERE storage_key = $1`, storageKey).Scan(&sealed)
	}
	if err != nil {
		return nil, err
	}
	if len(sealed) == 0 {
		return nil, fs.ErrNotExist
	}
	fileKey, err := open(s.Master, wrapped, storageKey)
	if err != nil {
		return nil, errors.New("the file key cannot be unwrapped with this master key")
	}
	return open(fileKey, sealed, storageKey)
}

// Delete removes ciphertext from disk and/or voice_audio_blobs; a missing copy is not an error.
func (s *Storage) Delete(ctx context.Context, storageKey string) error {
	if !storageKeyRe.MatchString(storageKey) {
		return errors.New("invalid storage key")
	}
	if s.Dir != "" {
		target, err := s.path(storageKey)
		if err != nil {
			return err
		}
		if err := os.Remove(target); err != nil && !errors.Is(err, fs.ErrNotExist) {
			return err
		}
	}
	if s.DB != nil {
		if _, err := s.DB.Exec(ctx, `DELETE FROM voice_audio_blobs WHERE storage_key = $1`, storageKey); err != nil {
			return err
		}
	}
	return nil
}

// Sweep removes orphaned ciphertext older than an hour that no recording row refers to.
func (s *Storage) Sweep(ctx context.Context, referenced map[string]bool) error {
	if s.Dir != "" {
		matches, err := filepath.Glob(filepath.Join(s.Dir, "??", "*"))
		if err != nil {
			return err
		}
		for _, path := range matches {
			name := filepath.Base(path)
			if len(name) >= 32 && referenced[name[:32]] {
				continue
			}
			if info, err := os.Stat(path); err == nil && time.Since(info.ModTime()) > time.Hour {
				if err := os.Remove(path); err != nil {
					return err
				}
			}
		}
	}
	if s.DB != nil {
		if _, err := s.DB.Exec(ctx, `DELETE FROM voice_audio_blobs b
			WHERE b.created_at < NOW() - INTERVAL '1 hour'
			  AND NOT EXISTS (
				SELECT 1 FROM voice_recordings v
				WHERE v.storage_key = b.storage_key OR v.original_storage_key = b.storage_key
			  )`); err != nil {
			return err
		}
	}
	return nil
}

// Deletion is one executed account deletion: an id and a time, nothing else.
type Deletion struct {
	UserID string    `json:"userId"`
	At     time.Time `json:"at"`
}

const journalName = "deletions.journal"

// AppendJournal records a deletion outside the database, so that it can be replayed after a
// restore from a backup taken before it.
func (s *Storage) AppendJournal(d Deletion) error {
	if s.Dir == "" {
		return nil
	}
	f, err := os.OpenFile(filepath.Join(s.Dir, journalName), os.O_APPEND|os.O_CREATE|os.O_WRONLY, 0o600)
	if errors.Is(err, fs.ErrNotExist) || errors.Is(err, syscall.EROFS) {
		return nil // no writable volume mounted
	}
	if err != nil {
		return err
	}
	defer f.Close()
	line, err := json.Marshal(d)
	if err != nil {
		return err
	}
	if _, err := f.Write(append(line, '\n')); err != nil {
		return err
	}
	return f.Sync()
}

// Journal reads every recorded deletion.
func (s *Storage) Journal() ([]Deletion, error) {
	if s.Dir == "" {
		return nil, nil
	}
	f, err := os.Open(filepath.Join(s.Dir, journalName))
	if errors.Is(err, fs.ErrNotExist) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	defer f.Close()
	var out []Deletion
	scanner := bufio.NewScanner(f)
	for scanner.Scan() {
		var d Deletion
		if json.Unmarshal(scanner.Bytes(), &d) == nil && d.UserID != "" {
			out = append(out, d)
		}
	}
	return out, scanner.Err()
}
