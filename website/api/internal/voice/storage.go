package voice

import (
	"bufio"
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
)

// minFreeBytes keeps headroom on the volume; uploads are refused below it.
const minFreeBytes = 256 << 20

var storageKeyRe = regexp.MustCompile(`^[0-9a-f]{32}$`)

// Storage keeps recordings as AES-256-GCM files on a private volume, never in the database.
// Each file has its own random key, wrapped by the master key: destroying the wrapped key makes
// any leftover copy of the file unreadable. Losing the master key loses every recording.
type Storage struct {
	Dir    string
	Master []byte
}

// Writable reports whether uploads can be stored now.
func (s *Storage) Writable() bool {
	if s.Dir == "" || len(s.Master) != 32 {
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

// Save encrypts and writes a file: temp file, fsync, rename, mode 0600.
func (s *Storage) Save(plain []byte) (storageKey string, wrapped []byte, err error) {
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

// Load decrypts a stored file.
func (s *Storage) Load(storageKey string, wrapped []byte) ([]byte, error) {
	target, err := s.path(storageKey)
	if err != nil {
		return nil, err
	}
	sealed, err := os.ReadFile(target)
	if err != nil {
		return nil, err
	}
	fileKey, err := open(s.Master, wrapped, storageKey)
	if err != nil {
		return nil, errors.New("the file key cannot be unwrapped with this master key")
	}
	return open(fileKey, sealed, storageKey)
}

// Delete removes a file; a missing one is not an error.
func (s *Storage) Delete(storageKey string) error {
	if s.Dir == "" {
		return nil
	}
	target, err := s.path(storageKey)
	if err != nil {
		return err
	}
	if err := os.Remove(target); err != nil && !errors.Is(err, fs.ErrNotExist) {
		return err
	}
	return nil
}

// Sweep removes files older than an hour that no row refers to: what a crash can leave behind.
func (s *Storage) Sweep(referenced map[string]bool) error {
	if s.Dir == "" {
		return nil
	}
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
	if errors.Is(err, fs.ErrNotExist) {
		return nil // no volume mounted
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
