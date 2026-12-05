package uos.silentdial.core;

/** 모든 수치를 한 곳에. 이름은 docs/game-schema.md §2와 같게 둔다. (잠정) 값은 밸런스 조정 대상. */
public final class GameConfig {
    private GameConfig() {}

    // 판 구성
    public static final boolean MAP_ENABLED = false;      // 이번 골격은 금고만 버전
    public static final int SAFE_COUNT = 3;
    public static final int DIAL_MAX = 99;
    public static final int CODE_MIN = 3, CODE_MAX = 96; // 다이얼 양 끝은 손으로 맞추기 어려워 피함 (잠정)

    // 센서
    public static final int VR_CHANNEL = 4, CDS_CHANNEL = 3;
    public static final int VR_RAW_MIN = 54, VR_RAW_MAX = 3739;
    public static final int VR_FILTER_N = 4;
    public static final float DIAL_HYSTERESIS = 0.4f;
    public static final int DIAL_IDLE_MS = 300;
    public static final float CDS_COVER_RATIO = 0.6f, CDS_EXPOSE_RATIO = 0.8f;
    public static final float BREATH_DELTA_RH = 8f, BREATH_REARM_RH = 8f;
    public static final int BREATH_BASELINE_SEC = 10;

    // 스레드 주기 (ms)
    public static final int DIAL_POLL_MS = 20, CDS_POLL_MS = 50, CLIMATE_POLL_MS = 500;
    public static final int ENGINE_TICK_MS = 50;

    // 의심도
    public static final float NOISE_SPEED = 40f;          // 칸/초 (잠정)
    public static final float NOISE_GAIN = 0.5f;          // 의심도/칸 (잠정)
    public static final int WRONG_PENALTY = 10;           // (잠정)
    public static final int CANCEL_PENALTY = 5;           // (잠정)
    public static final int CAUGHT_MOVE_PENALTY = 30;     // (잠정)
    public static final int CAUGHT_LIGHT_PENALTY = 30;    // (잠정)
    public static final float SUSPICION_DECAY = 1f;       // 의심도/초 (잠정)

    // 금고만 버전 경비원 (§5.3.1)
    public static final long CYCLE_GUARD_PERIOD_MS = 28400;
    public static final long[] CYCLE_GUARD_STEPS_MS = { 8000, 15000, 21000, 26000 };
    public static final long CYCLE_GUARD_PULL_MS = 200;
    public static final long WATCH_GRACE_MS = 500;        // (잠정)

    // 청진기, 진동
    public static final int STETHO_COUNT = 2, STETHO_DURATION_MS = 5000;   // (잠정)
    public static final int VIB_TICK_MS = 10;

    // 연출 시간
    public static final int READY_MS = 3000;
    public static final int OPENING_MS = 2000;
    public static final int HINT_SHOW_MS = 3000;
    public static final int LONG_PRESS_MS = 1000;
    public static final int OPEN_STEPS = 25;              // 반 바퀴 (잠정)
    public static final int STEP_INTERVAL_MS = 5;         // 3ms부터 탈조 (실측)
}
