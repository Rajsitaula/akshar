package points

import (
	"testing"
	"time"
)

func TestStreaks(t *testing.T) {
	day := func(s string) time.Time { d, _ := time.Parse(time.DateOnly, s); return d }
	days := []time.Time{day("2026-01-01"), day("2026-01-02"), day("2026-01-03"), day("2026-01-10"), day("2026-01-11")}
	for today, want := range map[string][2]int{"2026-01-11": {2, 3}, "2026-01-12": {2, 3}, "2026-01-13": {0, 3}} {
		current, longest := Streaks(days, day(today))
		if current != want[0] || longest != want[1] {
			t.Errorf("%s: got %d/%d, want %v", today, current, longest, want)
		}
	}
	if c, l := Streaks(nil, day("2026-01-01")); c != 0 || l != 0 {
		t.Error("empty history has a streak")
	}
}
