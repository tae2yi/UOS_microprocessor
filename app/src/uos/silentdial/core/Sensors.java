package uos.silentdial.core;

/**
 * 센서 스레드가 쓰는 판단 로직 (game-schema.md §8.3). 장치와 무관한 순수 코드라 PC에서 테스트한다.
 * 센서 스레드는 "무슨 일이 일어났는지"만 보고하고, 게임 판단은 GameEngine이 한다.
 */
public final class Sensors {
    private Sensors() {}

    /** VR raw → 다이얼 0..DIAL_MAX. 이동평균 + 칸 경계 히스테리시스 + 속도(칸/초). */
    public static final class DialFilter {
        private final int[] buf = new int[GameConfig.VR_FILTER_N];
        private int n, bi;
        private int value = -1;
        private long lastChangeMs;
        private float speed;

        /** 숫자가 바뀌면 true. */
        public boolean feed(int raw, long tMs) {
            if (raw < 0) return false;
            buf[bi] = raw; bi = (bi + 1) % buf.length; if (n < buf.length) n++;
            float avg = 0; for (int i = 0; i < n; i++) avg += buf[i]; avg /= n;
            float cf = (avg - GameConfig.VR_RAW_MIN) * GameConfig.DIAL_MAX / (float) (GameConfig.VR_RAW_MAX - GameConfig.VR_RAW_MIN);
            if (cf < 0) cf = 0; if (cf > GameConfig.DIAL_MAX) cf = GameConfig.DIAL_MAX;
            if (value < 0) { value = Math.round(cf); lastChangeMs = tMs; return true; }
            float h = 0.5f + GameConfig.DIAL_HYSTERESIS;
            if (cf > value + h || cf < value - h) {
                int nv = Math.round(cf);
                long dt = Math.max(1, tMs - lastChangeMs);
                speed = Math.abs(nv - value) * 1000f / dt;
                value = nv; lastChangeMs = tMs;
                return true;
            }
            return false;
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
