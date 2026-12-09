package uos.silentdial.sfx;

/**
 * 소리 이름표 (art/audio/*.ogg → assets/audio/, 안드로이드 없는 순수 Java).
 *
 * 한 번 나는 소리(sfx_*, vo_*)와 반복 소리(loop_*)를 번호로 부른다. 파일은 모두 선택 사항이라 없으면 그 소리만 안 난다.
 * 변형(_1.._n)은 AudioEngine이 폴더를 읽어 찾고 고를 때마다 바꿔 낸다.
 */
public final class Cue {
    private Cue() {}

    /** 묶음 (Mix의 묶음 크기). */
    public static final int BUS_SFX = 0, BUS_UI = 1, BUS_VOICE = 2, BUS_MUSIC = 3, BUS_AMB = 4;

    // ---- 한 번 나는 소리 ----
    public static final int STEP = 0, GSTEP = 1, DIAL_TICK = 2, DIAL_NEAR = 3, DIAL_SET = 4, DIAL_WRONG = 5,
            SAFE_UNLOCK = 6, SAFE_OPEN = 7, KEY_PRESS = 8, KEY_OK = 9, KEY_WRONG = 10, DOOR = 11, INSPECT = 12, BLOW = 13,
            HINT = 14, DECOY = 15, ITEM = 16, LIGHT_ON = 17, LIGHT_OFF = 18, NOISE = 19, GUARD_Q = 20, GUARD_ALERT = 21,
            CAUGHT = 22, CLEAR = 23, TIMEOUT = 24, ALARM_START = 25, UI_MOVE = 26, UI_OK = 27, UI_BACK = 28,
            RADIO_BEEP = 29, RADIO_LOCK = 30, HEARTBEAT = 31, READY = 32,
            VO_Q = 33, VO_LOST = 34, VO_ALERT = 35, VO_RADIO = 36,
            // 메인 금고 4단계 · 열림 연출 · 엔딩 (docs/upgrade.md §6)
            DRILL_START = 37, DRILL_STOP = 38, DRILL_THROUGH = 39, GLASS_BREAK = 40, BRUSH = 41, PICK_TING = 42, PICK_SET = 43,
            RELOCK_OPEN = 44, BOLT = 45, WHEEL = 46, DOOR_HEAVY = 47, LEDGER = 48, LETTER = 49;
    public static final int COUNT = 50;

    public static final String[] NAME = new String[COUNT];
    public static final int[] BUS = new int[COUNT];
    /** SoundPool 우선순위: 스트림이 모자라면 낮은 것부터 끊긴다 (발소리 < 메뉴 < 다이얼 < 알림·결과). */
    public static final int[] PRIORITY = new int[COUNT];
    /**
     * 기본 크기 (파일 사이 균형). 파일은 모두 약 -2 dBFS로 맞춰져 있어서, 소리를 만든 쪽이 정한 재생 크기
     * (art/audio/cues.json 의 post.vol)를 그대로 옮겨 적었다. LOOP_GAIN도 같다. 파일을 다시 만들면 여기도 맞춘다.
     */
    public static final float[] GAIN = new float[COUNT];
    /** 날 때마다 속도를 조금 흔듦 (같은 소리가 기계처럼 반복되지 않게). */
    public static final boolean[] JITTER = new boolean[COUNT];

    private static void def(int id, String name, int bus, int priority, float gain, boolean jitter) {
        NAME[id] = name; BUS[id] = bus; PRIORITY[id] = priority; GAIN[id] = gain; JITTER[id] = jitter;
    }

    static {
        def(STEP, "sfx_step", BUS_SFX, 1, 0.45f, true);
        def(GSTEP, "sfx_gstep", BUS_SFX, 2, 0.70f, true);
        def(DIAL_TICK, "sfx_dial_tick", BUS_SFX, 6, 0.60f, true);
        def(DIAL_NEAR, "sfx_dial_near", BUS_SFX, 7, 0.80f, false);
        def(DIAL_SET, "sfx_dial_set", BUS_SFX, 7, 0.90f, false);
        def(DIAL_WRONG, "sfx_dial_wrong", BUS_SFX, 7, 0.80f, false);
        def(SAFE_UNLOCK, "sfx_safe_unlock", BUS_SFX, 8, 1.00f, false);
        def(SAFE_OPEN, "sfx_safe_open", BUS_SFX, 8, 0.90f, false);
        def(KEY_PRESS, "sfx_key_press", BUS_SFX, 6, 0.60f, false);
        def(KEY_OK, "sfx_key_ok", BUS_SFX, 7, 0.80f, false);
        def(KEY_WRONG, "sfx_key_wrong", BUS_SFX, 7, 0.70f, false);
        def(DOOR, "sfx_door", BUS_SFX, 4, 0.70f, false);
        def(INSPECT, "sfx_inspect", BUS_SFX, 3, 0.60f, false);
        def(BLOW, "sfx_blow", BUS_SFX, 4, 0.80f, false);
        def(HINT, "sfx_hint", BUS_SFX, 7, 0.70f, false);
        def(DECOY, "sfx_decoy", BUS_SFX, 7, 0.60f, false);
        def(ITEM, "sfx_item", BUS_SFX, 7, 0.80f, false);
        def(LIGHT_ON, "sfx_light_on", BUS_SFX, 4, 0.60f, false);
        def(LIGHT_OFF, "sfx_light_off", BUS_SFX, 4, 0.60f, false);
        def(NOISE, "sfx_noise", BUS_SFX, 3, 0.90f, true);
        def(GUARD_Q, "sfx_guard_q", BUS_SFX, 9, 0.80f, false);
        def(GUARD_ALERT, "sfx_guard_alert", BUS_SFX, 9, 1.00f, false);
        def(CAUGHT, "sfx_caught", BUS_SFX, 10, 1.00f, false);
        def(CLEAR, "sfx_clear", BUS_SFX, 10, 0.90f, false);
        def(TIMEOUT, "sfx_timeout", BUS_SFX, 10, 0.90f, false);
        def(ALARM_START, "sfx_alarm_start", BUS_SFX, 9, 1.00f, false);
        def(UI_MOVE, "sfx_ui_move", BUS_UI, 5, 0.50f, false);
        def(UI_OK, "sfx_ui_ok", BUS_UI, 5, 0.60f, false);
        def(UI_BACK, "sfx_ui_back", BUS_UI, 5, 0.60f, false);
        def(RADIO_BEEP, "sfx_radio_beep", BUS_SFX, 4, 0.60f, false);
        def(RADIO_LOCK, "sfx_radio_lock", BUS_SFX, 8, 0.70f, false);
        def(HEARTBEAT, "sfx_heartbeat", BUS_SFX, 2, 1.00f, false);   // 낮은 소리뿐이라 작은 스피커에서 약함 → 크게
        def(READY, "sfx_ready", BUS_SFX, 8, 0.80f, false);
        def(VO_Q, "vo_guard_q", BUS_VOICE, 8, 0.90f, false);
        def(VO_LOST, "vo_guard_lost", BUS_VOICE, 8, 0.90f, false);
        def(VO_ALERT, "vo_guard_alert", BUS_VOICE, 8, 1.00f, false);
        def(VO_RADIO, "vo_guard_radio", BUS_VOICE, 8, 0.80f, false);
        def(DRILL_START, "sfx_drill_start", BUS_SFX, 6, 0.70f, false);
        def(DRILL_STOP, "sfx_drill_stop", BUS_SFX, 6, 0.60f, false);
        def(DRILL_THROUGH, "sfx_drill_through", BUS_SFX, 9, 1.00f, false);
        def(GLASS_BREAK, "sfx_glass_break", BUS_SFX, 10, 1.00f, false);
        def(BRUSH, "sfx_brush", BUS_SFX, 5, 0.50f, true);
        def(PICK_TING, "sfx_pick_ting", BUS_SFX, 6, 0.60f, false);   // 속도(높이)로 가까운 정도를 알리므로 흔들지 않음
        def(PICK_SET, "sfx_pick_set", BUS_SFX, 8, 0.85f, false);
        def(RELOCK_OPEN, "sfx_relock_open", BUS_SFX, 8, 0.90f, false);
        def(BOLT, "sfx_bolt", BUS_SFX, 9, 1.00f, false);
        def(WHEEL, "sfx_wheel", BUS_SFX, 8, 0.80f, false);
        def(DOOR_HEAVY, "sfx_door_heavy", BUS_SFX, 8, 0.80f, false);
        def(LEDGER, "sfx_ledger", BUS_SFX, 8, 0.60f, false);
        def(LETTER, "sfx_letter", BUS_SFX, 8, 0.70f, false);
    }

    // ---- 반복 소리 (MediaPlayer) ----
    public static final int L_AMB = 0, L_TITLE = 1, L_STEALTH = 2, L_TENSE = 3, L_ESCAPE = 4, L_ALARM = 5, L_RADIO = 6,
            L_DRILL = 7;
    public static final int LOOP_COUNT = 8;

    public static final String[] LOOP_NAME = {
            "loop_amb_night", "loop_music_title", "loop_music_stealth", "loop_music_tense", "loop_music_escape", "loop_alarm", "loop_radio_static",
            "loop_drill" };
    /**
     * 박자가 같은 음악 (D단조 · 100 BPM · 48초 · 첫 박에서 시작): 같이 시작해 같이 돌리고 크기만 겹쳐 바꾼다.
     * 안 들리는 동안에도 디코더가 돌므로, 보드가 버거우면 L_ESCAPE를 빼도 된다 (탈출 음악은 그때 처음부터 틀어짐).
     */
    public static final int[] SYNC_LOOPS = { L_STEALTH, L_TENSE, L_ESCAPE };
    public static final int[] LOOP_BUS ={ BUS_AMB, BUS_MUSIC, BUS_MUSIC, BUS_MUSIC, BUS_MUSIC, BUS_AMB, BUS_AMB, BUS_SFX };
    public static final float[] LOOP_GAIN = { 0.60f, 0.60f, 0.45f, 0.50f, 0.60f, 0.50f, 0.50f, 0.70f };

    /** 묶음 크기 × MASTER. */
    public static float bus(int bus) {
        switch (bus) {
            case BUS_UI: return Mix.MASTER * Mix.UI;
            case BUS_VOICE: return Mix.MASTER * Mix.VOICE;
            case BUS_MUSIC: return Mix.MASTER * Mix.MUSIC;
            case BUS_AMB: return Mix.MASTER * Mix.AMBIENCE;
            default: return Mix.MASTER * Mix.SFX;
        }
    }

    /** 이름으로 찾기 (시험 방송용). 없으면 -1. */
    public static int find(String name) {
        for (int i = 0; i < COUNT; i++) if (NAME[i].equals(name)) return i;
        return -1;
    }

    public static int findLoop(String name) {
        for (int i = 0; i < LOOP_COUNT; i++) if (LOOP_NAME[i].equals(name)) return i;
        return -1;
    }
}
