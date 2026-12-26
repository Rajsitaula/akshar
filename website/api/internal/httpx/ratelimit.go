package httpx

import (
	"math"
	"sync"
	"time"
)

// Rule allows Max events per Window.
type Rule struct {
	Name   string
	Max    int
	Window time.Duration
}

// maxKeys bounds the limiter's memory; one instance serves the site.
const maxKeys = 10_000

// Limiter is an in-memory sliding-window limiter.
type Limiter struct {
	mu      sync.Mutex
	buckets map[string][]time.Time
	Now     func() time.Time
}

// NewLimiter returns an empty limiter.
func NewLimiter() *Limiter {
	return &Limiter{buckets: map[string][]time.Time{}, Now: time.Now}
}

// Allow records an event for key and returns a 429 error when the rule is exhausted.
func (l *Limiter) Allow(rule Rule, key string) error {
	l.mu.Lock()
	defer l.mu.Unlock()

	now := l.Now()
	id := rule.Name + "\x00" + key
	active := l.buckets[id][:0]
	for _, at := range l.buckets[id] {
		if now.Sub(at) < rule.Window {
			active = append(active, at)
		}
	}
	if len(active) >= rule.Max {
		l.buckets[id] = active
		return TooMany(max(1, int(math.Ceil(active[0].Add(rule.Window).Sub(now).Seconds()))))
	}
	if _, known := l.buckets[id]; !known && len(l.buckets) >= maxKeys {
		l.evict(now)
	}
	l.buckets[id] = append(active, now)
	return nil
}

// evict drops idle keys, and arbitrary ones if the map is still full.
func (l *Limiter) evict(now time.Time) {
	for key, times := range l.buckets {
		if len(times) == 0 || now.Sub(times[len(times)-1]) > 24*time.Hour {
			delete(l.buckets, key)
		}
	}
	for key := range l.buckets {
		if len(l.buckets) < maxKeys*9/10 {
			return
		}
		delete(l.buckets, key)
	}
}
