package uos.silentdial.core;

/**
 * 앱을 켤 때 불러오기 진행 (12/11, 첫 화면의 로딩 바 gfx/BootView). 단계마다 몫이 있고 끝난 단계의 몫을 더한 것이 진행률.
 * 단계는 순서와 상관없이 끝날 수 있다 (소리는 소리 스레드, 그래픽은 GL 스레드). 어느 스레드에서나 부른다.
 * 몫은 보드에서 잰 시간에 맞춤: 장치 0.1초, GL 준비 약 0.5초, 3D 모델·금고 장면 약 2초, 소리 약 1초, 타이틀 그림 약 0.5초.
 */
public final class BootProgress {
    public enum Step {
        MAP("Reading the floor plan", 4, 300),
        DEVICES("Waking the board", 8, 600),
        GRAPHICS("Lighting the lamps", 14, 800),
        MODELS("Calling in the guard", 34, 2200),
        SOUND("Tuning the sounds", 22, 1400),
        PICTURES("Hanging the pictures", 18, 900);

        public final String label;
        public final int weight;
        /** 보드에서 보통 걸리는 시간 (ms): 그동안 바가 그 몫 안에서 조금씩 차오름. */
        public final int expectMs;

        Step(String label, int weight, int expectMs) { this.label = label; this.weight = weight; this.expectMs = expectMs; }
    }

    private static final Step[] STEPS = Step.values();
    private static final int TOTAL;
    static {
        int t = 0;
        for (Step s : STEPS) t += s.weight;
        TOTAL = t;
    }

    private static int doneMask;
    private static long startMs = -1, lastDoneMs = -1;

    private BootProgress() {}

    /** 새로 켤 때 (Activity.onCreate). now = 시계 (ms). */
    public static synchronized void reset(long now) { doneMask = 0; startMs = now; lastDoneMs = now; }

    public static synchronized void done(Step s, long now) {
        int bit = 1 << s.ordinal();
        if ((doneMask & bit) != 0) return;
        doneMask |= bit;
        lastDoneMs = now;
    }

    public static synchronized boolean isDone(Step s) { return (doneMask & (1 << s.ordinal())) != 0; }

    public static synchronized boolean finished() { return doneMask == (1 << STEPS.length) - 1; }

    /** 끝난 단계들의 몫 0..1. */
    public static synchronized float fraction() {
        int w = 0;
        for (Step s : STEPS) if ((doneMask & (1 << s.ordinal())) != 0) w += s.weight;
        return w / (float) TOTAL;
    }

    /** 아직 안 끝난 첫 단계 (화면에 이름을 보여 줄 단계). 다 끝났으면 null. */
    public static synchronized Step current() {
        for (Step s : STEPS) if ((doneMask & (1 << s.ordinal())) == 0) return s;
        return null;
    }

    /**
     * 화면에 보일 값 0..1: 끝난 몫 + 지금 단계의 몫 안에서 시간에 따라 천천히 (예상 시간쯤에 그 몫의 70%, 끝나기 전에는 90%를 넘지 않음).
     * 오래 걸리는 단계에서도 바가 멈춰 보이지 않게, 그렇다고 끝나지 않았는데 다 찬 것처럼 보이지 않게.
     */
    public static synchronized float shown(long now) {
        float f = fraction();
        Step c = current();
        if (c == null) return 1f;
        long t = Math.max(0, now - lastDoneMs);
        float k = 0.9f * (1f - (float) Math.exp(-t * 1.34 / c.expectMs));
        return Math.min(1f, f + k * c.weight / TOTAL);
    }

    /** 켠 뒤 지난 시간 (ms). reset 전이면 0. */
    public static synchronized long elapsed(long now) { return startMs < 0 ? 0 : now - startMs; }
}
