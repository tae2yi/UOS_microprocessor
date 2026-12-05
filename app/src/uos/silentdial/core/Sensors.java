package uos.silentdial.core;

/**
 * 센서 스레드가 쓰는 판단 로직 (game-schema.md §8.3). 장치와 무관한 순수 코드라 PC에서 테스트한다.
 * 센서 스레드는 "무슨 일이 일어났는지"만 보고하고, 게임 판단은 GameEngine이 한다.
 */
public final class Sensors {
    private Sensors() {}

    /**
     * VR raw → 다이얼 0..DIAL_MAX. 이동평균 + 칸 경계 히스테리시스 + 속도(칸/초).
     * 속도는 최근 DIAL_SPEED_WINDOW_MS 동안 움직인 칸 수 ÷ 시간 (#31: 직전 변화와의 시간 차로 재면
     * 20ms 읽기 간격 때문에 50, 25, 16.7…칸/초로만 나와 30칸/초도 소음 기준 40을 넘었음).
     */
    public static final class DialFilter {
        private static final int HIST = GameConfig.DIAL_SPEED_WINDOW_MS / GameConfig.DIAL_POLL_MS + 4;
        private final int[] buf = new int[GameConfig.VR_FILTER_N];
        private int n, bi;
        private int value = -1;
        private long lastChangeMs;
        private float speed;
        private final long[] ht = new long[HIST];   // 읽을 때마다 (시각, 그때 숫자)
        private final int[] hv = new int[HIST];
        private int hn, hi;

        /** 숫자가 바뀌면 true. */
        public boolean feed(int raw, long tMs) {
            if (raw < 0) return false;
            buf[bi] = raw; bi = (bi + 1) % buf.length; if (n < buf.length) n++;
            float avg = 0; for (int i = 0; i < n; i++) avg += buf[i]; avg /= n;
            float cf = (avg - GameConfig.VR_RAW_MIN) * GameConfig.DIAL_MAX / (float) (GameConfig.VR_RAW_MAX - GameConfig.VR_RAW_MIN);
            if (cf < 0) cf = 0; if (cf > GameConfig.DIAL_MAX) cf = GameConfig.DIAL_MAX;
            boolean changed = false;
            if (value < 0) { value = Math.round(cf); lastChangeMs = tMs; changed = true; }
            else {
                float h = 0.5f + GameConfig.DIAL_HYSTERESIS;
                if (cf > value + h || cf < value - h) {
                    int nv = Math.round(cf);
                    speed = windowSpeed(nv, tMs);
                    value = nv; lastChangeMs = tMs;
                    changed = true;
                }
            }
            ht[hi] = tMs; hv[hi] = value; hi = (hi + 1) % HIST; if (hn < HIST) hn++;
            return changed;
        }

        /** 창 시작(tMs - WINDOW) 무렵의 숫자와 비교. 기록이 창보다 짧으면 가장 오래된 기록과. */
        private float windowSpeed(int nv, long tMs) {
            long from = tMs - GameConfig.DIAL_SPEED_WINDOW_MS;
            long t0 = -1; int v0 = value;
            for (int k = 0; k < hn; k++) {
                int i = ((hi - 1 - k) % HIST + HIST) % HIST;   // 최신 → 오래된
                t0 = ht[i]; v0 = hv[i];
                if (ht[i] <= from) break;
            }
            if (t0 < 0) return 0;
            return Math.abs(nv - v0) * 1000f / Math.max(GameConfig.DIAL_POLL_MS, tMs - t0);
        }

        public int value() { return value; }
        public float speed() { return speed; }
        public long lastChangeMs() { return lastChangeMs; }
    }

    /** CDS: 밝음 기준 대비 비율 두 개로 가림/노출 판정 (가리면 raw가 내려감, 실측). */
    public static final class LightDetector {
        private float bright = -1;
        private boolean covered;
        private boolean calibrating;
        private float calSum; private int calN;

        public void startCalibration() { calibrating = true; calSum = 0; calN = 0; }
        public void endCalibration() { if (calN > 0) bright = calSum / calN; calibrating = false; }
        public float bright() { return bright; }

        /** 상태가 바뀌면 true. */
        public boolean feed(int raw) {
            if (raw < 0) return false;
            if (calibrating) { calSum += raw; calN++; }
            if (bright < 0) { bright = raw; return false; }   // 첫 값을 임시 기준으로
            if (!covered && raw < GameConfig.CDS_COVER_RATIO * bright) { covered = true; return true; }
            if (covered && raw > GameConfig.CDS_EXPOSE_RATIO * bright) { covered = false; return true; }
            return false;
        }

        public boolean covered() { return covered; }
    }

    /** 입김: 기준선(이동평균) 대비 급상승. 한 번 감지하면 기준선+REARM 아래로 내려올 때까지 다시 감지하지 않음. */
    public static final class BreathDetector {
        private final float[] hist;
        private int n, hi;
        private boolean armed = true;
        private float baseline = Float.NaN;

        public BreathDetector(int pollMs) { hist = new float[Math.max(1, GameConfig.BREATH_BASELINE_SEC * 1000 / pollMs)]; }

        /** 감지하면 true. */
        public boolean feed(float rh) {
            if (!Float.isNaN(baseline) && rh - baseline >= GameConfig.BREATH_DELTA_RH && armed) {
                armed = false;
                return true;
            }
            if (!armed && rh < baseline + GameConfig.BREATH_REARM_RH) armed = true;
            if (armed && (Float.isNaN(baseline) || rh - baseline < GameConfig.BREATH_DELTA_RH / 2)) {  // 급상승 구간은 기준선에서 뺌
                hist[hi] = rh; hi = (hi + 1) % hist.length; if (n < hist.length) n++;
                float s = 0; for (int i = 0; i < n; i++) s += hist[i]; baseline = s / n;
            }
            return false;
        }

        public float baseline() { return baseline; }
        public boolean armed() { return armed; }
    }
}
