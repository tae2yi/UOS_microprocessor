"""메모리 토큰 버킷. PLAN.md §4.5. 서버를 다시 켜면 비워집니다 (그래도 됨)."""

import threading


class Limiter:
    def __init__(self, per_min, burst, clock):
        self.rate = per_min / 60.0
        self.burst = float(burst)
        self.clock = clock
        self.buckets = {}
        self.lock = threading.Lock()

    def take(self, key):
        """한 번 쓸 수 있으면 0, 아니면 기다릴 초(올림)."""
        now = self.clock()
        with self.lock:
            tokens, last = self.buckets.get(key, (self.burst, now))
            tokens = min(self.burst, tokens + (now - last) * self.rate)
            if tokens >= 1:
                self.buckets[key] = (tokens - 1, now)
                if len(self.buckets) > 5000:
                    self._prune(now)
                return 0
            self.buckets[key] = (tokens, now)
            return int((1 - tokens) / self.rate) + 1

    def _prune(self, now):
        full = [k for k, (t, last) in self.buckets.items() if t + (now - last) * self.rate >= self.burst]
        for k in full:
            del self.buckets[k]
