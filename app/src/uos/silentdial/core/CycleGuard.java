package uos.silentdial.core;

/**
 * 금고만 버전 경비원 (game-schema.md §5.3.1): 28.4초 고정 주기.
 * 주기 안 시각에 따라 LED 단계 0~4, 마지막 구간(26~28.4초)이 감시.
 * 시각은 벽시계가 아니라 tick의 dt를 쌓아서 센다 (일시정지·금고 열림 동안 멈춤).
 */
public final class CycleGuard {
    private long t;          // 주기 안 경과 ms
    private boolean violated;

    public void reset() { t = 0; violated = false; }

    /** @return 단계가 바뀌었으면 새 단계, 아니면 -1 */
    public int tick(long dtMs) {
        int before = level();
        t += dtMs;
        if (t >= GameConfig.CYCLE_GUARD_PERIOD_MS) { t -= GameConfig.CYCLE_GUARD_PERIOD_MS; violated = false; }
        int after = level();
        return after != before ? after : -1;
    }

    /** 빠른 회전 1회: 단계 3 전까지만 순찰 시계를 최대 PULL_MS 당김. */
    public void pull() {
        if (level() < 3) t = Math.min(t + GameConfig.CYCLE_GUARD_PULL_MS, GameConfig.CYCLE_GUARD_STEPS_MS[2]);
    }

    public int level() {
        long[] s = GameConfig.CYCLE_GUARD_STEPS_MS;
        int l = 0;
        for (long v : s) if (t >= v) l++;
        return l;
    }

    public boolean watching() { return level() == 4; }

    /** 감시 시작 후 유예가 지났고 아직 적발되지 않았으면 true. */
    public boolean canViolate() {
        return watching() && !violated && t - GameConfig.CYCLE_GUARD_STEPS_MS[3] >= GameConfig.WATCH_GRACE_MS;
    }

    public void markViolated() { violated = true; }
    public long timeInCycle() { return t; }
    void setTimeForTest(long ms) { t = ms; }
}
