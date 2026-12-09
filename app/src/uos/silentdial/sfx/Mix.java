package uos.silentdial.sfx;

/**
 * 소리 크기와 박자를 한 곳에 (안드로이드 없는 순수 Java).
 *
 * 실제 크기 = MASTER × 묶음(SFX·UI·VOICE·MUSIC·AMBIENCE) × 소리마다의 기본 크기(Cue.GAIN / Cue.LOOP_GAIN) × 그때그때의 크기(AudioDirector).
 * 값은 0..1. 소리마다의 기본 크기는 art/audio/cues.json의 값(소리를 만든 쪽이 정한 균형)이라 묶음은 모두 1에서 시작한다.
 * 보드 스피커로 들어 보고 "음악만 작게" 같은 조정은 여기 묶음 값만 고치면 된다.
 */
public final class Mix {
    private Mix() {}

    /** true면 소리가 날 때마다 logcat(SilentDialAudio)에 한 줄. 꺼 둬도 `adb shell setprop log.tag.SilentDialAudio DEBUG`로 켤 수 있다. */
    public static final boolean DEBUG = false;

    // ---- 묶음 크기 ----
    /** 전체. */
    public static final float MASTER = 1.0f;
    /** 효과음 (발소리, 다이얼, 금고, 문, 경비원 알림음, 결과음). */
    public static final float SFX = 1.0f;
    /** 메뉴 소리. */
    public static final float UI = 1.0f;
    /** 경비원 목소리. */
    public static final float VOICE = 1.0f;
    /** 배경 음악 (타이틀, 잠입, 긴장, 탈출). */
    public static final float MUSIC = 1.0f;
    /** 환경음 (밤 실내, 경보 종, 무전 잡음). */
    public static final float AMBIENCE = 1.0f;

    // ---- 음악 줄이기 (듣는 게임이라 다이얼 틱이 묻히지 않게) ----
    /** 금고 화면에서 음악 × 이 값. */
    public static final float DUCK_SAFE = 0.45f;
    /** 키패드 화면. */
    public static final float DUCK_KEYPAD = 0.6f;
    /** 무전 화면 (잡음과 삑 소리를 들어야 함). */
    public static final float DUCK_RADIO = 0.3f;
    /** 조사 화면. */
    public static final float DUCK_INSPECT = 0.8f;
    /** 금고가 열리는 동안. */
    public static final float DUCK_OPENING = 0.6f;
    /** 일시정지: 모든 반복 소리 × 이 값. */
    public static final float PAUSE_DUCK = 0.3f;
    /** 금고 화면에서 환경음 × 이 값. */
    public static final float AMB_SAFE = 0.7f;
    /** 탈출 중 환경음, 경보 종, 탈출 음악. */
    public static final float ESCAPE_AMB = 0.4f, ESCAPE_ALARM = 0.6f, ESCAPE_MUSIC = 1.0f;   // 경보 종은 날카로워서 음악 아래에 낮게
    /** 결과 화면: 결과음이 끝난 뒤(RESULT_MUSIC_AFTER_MS) 타이틀 음악을 이 크기로. */
    public static final float RESULT_MUSIC = 0.5f;
    public static final int RESULT_MUSIC_AFTER_MS = 5000;
    /** 인트로 영상이 없을 때(Canvas 렌더러) 인트로 동안 타이틀 음악. 영상이 있으면 영상 소리만 난다. */
    public static final float INTRO_MUSIC_NO_VIDEO = 0.6f;
    /** 엔딩 컷 동안 타이틀 음악 (결과음이 끝난 뒤). 영상 컷이 제 소리를 내면 그 아래에 깔린다. */
    public static final float ENDING_MUSIC = 0.4f;
    /** 드릴 반복 소리 크기: 강도가 약함 / 적정 / 과함 / 관통해 헛돎. 바뀔 때 DRILL_FADE_MS, 멈출 때 DRILL_STOP_FADE_MS에 걸쳐. */
    public static final float DRILL_UNDER = 0.4f, DRILL_IN = 0.75f, DRILL_OVER = 1.0f, DRILL_FREE = 0.9f;
    public static final int DRILL_FADE_MS = 90, DRILL_STOP_FADE_MS = 140;
    /** 드릴 과열 잠금의 '치익' (sfx_blow를 빌려 씀): 크기·속도. */
    /** 성공 엔딩의 OUT 장면 동안 경보 반복 소리 (탈출 때 크기의 이 비율, DAWN에서 꺼짐). */
    public static final float ENDING_OUT_ALARM = 0.5f;
    public static final float OVERHEAT_HISS_GAIN = 0.55f, OVERHEAT_HISS_RATE = 1.6f;
    /** 철사 '팅': 실린더가 조금 돌았을 때(멀다) → 거의 다 돌았을 때(가깝다)의 크기·속도. */
    public static final float PICK_TING_GAIN_MIN = 0.6f, PICK_TING_RATE_MIN = 0.75f, PICK_TING_RATE_MAX = 1.5f;
    /** 무전 잡음: 신호가 약할 때 1, 맞췄을 때 이 값. */
    public static final float RADIO_STATIC_LOCKED = 0.25f;

    // ---- 박자 ----
    /** AudioDirector 갱신 주기 (25Hz). */
    public static final int TICK_MS = 40;
    /** 플레이어 발소리 간격: 2.44 m/s 조깅 ≈ 초당 3.1걸음. */
    public static final int STEP_MS = 322;
    /** 경비원 발소리: 순찰 1.33 m/s ≈ 초당 1.9걸음, 추격 2.22 m/s ≈ 초당 3걸음. */
    public static final int GSTEP_WALK_MS = 520, GSTEP_RUN_MS = 330;
    /** 금고만 버전 경비원 발소리 (위치가 없어서 단계 1~3에 따라 커지기만 함). */
    public static final int GSTEP_CYCLE_MS = 580;
    /** 심장 소리 간격: 긴장 HEART_ON에서 느리게 → 긴장 1에서 빠르게. */
    public static final int HEART_SLOW_MS = 1100, HEART_FAST_MS = 450;
    public static final float HEART_ON = 0.42f, HEART_OFF = 0.32f;
    /** 심장 소리 크기: 느릴 때 이 값 → 가장 빠를 때 1. */
    public static final float HEART_GAIN_MIN = 0.7f;
    /** 긴장(0..1)이 오르고 내리는 빠르기 (초당). 오를 때는 빨리, 내릴 때는 천천히. */
    public static final float TENSION_UP = 2.5f, TENSION_DOWN = 0.3f;
    /**
     * 경비원 단계(0..4)별 긴장. '?' 는 TENSION_Q, 보이거나 감시 중이면 1. 의심도 100이면 +0.3.
     * 맵 버전은 방이 작아 단계 3(650px 안)이 흔하다 → 심장 소리(HEART_ON)는 단계 4(350px 안)부터, 그 전에는 음악만 조금 긴장.
     * 금고만 버전(CYCLE)은 단계가 곧 다가오는 시간이라 단계 3부터 심장 소리.
     */
    public static final float[] LEVEL_TENSION = { 0f, 0.1f, 0.2f, 0.38f, 0.6f };
    public static final float[] LEVEL_TENSION_CYCLE = { 0f, 0.1f, 0.3f, 0.6f, 1f };
    public static final float TENSION_Q = 0.7f;
    /** 긴장이 이 구간을 지나는 동안 잠입 음악 → 긴장 음악으로 겹쳐 바꿈. */
    public static final float TENSE_FROM = 0.3f, TENSE_TO = 0.75f;

    // ---- 경비원 소리의 거리·방향 ----
    /** 같은 방: 이 거리(px)에서 크기가 절반, 아무리 멀어도 GUARD_MIN_GAIN (같은 방이면 들림). */
    public static final float GUARD_HALF_PX = 500f, GUARD_MIN_GAIN = 0.3f;
    /** 좌우로 이만큼(px) 떨어지면 한쪽 끝. 끝이라도 PAN_MAX까지만 (한쪽 귀로만 나지 않게). */
    public static final float PAN_PX = 420f, PAN_MAX = 0.85f;
    /** 다른 방 경비원 발소리: 단계(0..4)별 크기, 낮게(먹먹하게) 들리도록 속도 × MUFFLE_RATE. */
    public static final float[] GSTEP_FAR_GAIN = { 0f, 0.08f, 0.13f, 0.19f, 0.25f };
    public static final float MUFFLE_RATE = 0.86f;
    /** 금고만 버전: 단계 1~3별 크기. */
    public static final float[] GSTEP_CYCLE_GAIN = { 0f, 0.22f, 0.42f, 0.68f, 0f };

    // ---- 다시 나기까지 (같은 알림이 연달아 겹치지 않게) ----
    public static final int ALERT_STING_GAP_MS = 2500, Q_STING_GAP_MS = 2000, GUARD_VOICE_GAP_MS = 5000;
    /** 알림음 뒤에 목소리가 나오기까지. */
    public static final int VOICE_AFTER_STING_MS = 220;
    /** 금고 빗장 소리 뒤 문 열리는 소리까지. */
    public static final int SAFE_OPEN_AFTER_MS = 650;
    /** 마지막 철사 '찰칵' 뒤 보조 걸쇠가 풀리는 소리까지. */
    public static final int RELOCK_AFTER_SET_MS = 260;
    /** 경보 시작음이 이 안에 이미 났으면 (메인 금고 열림 연출의 끝) 탈출 시작에서 다시 안 냄. */
    public static final int ALARM_START_GAP_MS = 3000;
    /** 입김 소리 뒤 힌트 소리까지. */
    public static final int HINT_AFTER_BLOW_MS = 450;
    /** 다이얼 틱 사이 최소 간격 (빨리 돌려도 스트림이 넘치지 않게). */
    public static final int DIAL_TICK_GAP_MS = 12;

    // ---- 엔진 (AudioEngine) ----
    /** SoundPool 동시 재생 수. 4.4 보드는 8개를 넘게 겹치면 끊겨서 8로 막고 우선순위(Cue.PRIORITY)로 고른다. */
    public static final int MAX_STREAMS = 8;
    /** 발소리·다이얼 틱의 재생 속도 흔들기 (±4%). */
    public static final float RATE_JITTER = 0.04f;
    /** 4.4 SoundPool은 풀어 놓은 소리가 1MB를 넘으면 잘린다. 이보다 크면 MediaPlayer로 한 번만 틀기. */
    public static final int SOUNDPOOL_MAX_BYTES = 1000000;
    /** 반복 소리가 0이 된 뒤 이만큼 지나면 멈춤 (다시 필요하면 이어서 틂). */
    public static final int LOOP_IDLE_PAUSE_MS = 400;
    /** 박자가 같은 음악 묶음(Cue.SYNC_LOOPS)의 재생 위치를 견줘 보는 간격, 이보다 어긋났으면 안 들리는 쪽을 옮김. */
    public static final int SYNC_CHECK_MS = 4000, SYNC_TOLERANCE_MS = 50;
}
