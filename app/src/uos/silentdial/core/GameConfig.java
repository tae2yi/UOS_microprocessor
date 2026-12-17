package uos.silentdial.core;

/** 모든 수치를 한 곳에. 이름은 docs/game-schema.md §2와 같게 둔다. (잠정) 값은 밸런스 조정 대상. */
public final class GameConfig {
    private GameConfig() {}

    // 판 구성
    public static final boolean MAP_ENABLED = true;       // 맵 데이터가 없으면 금고만 버전 (타이틀의 SAFES ONLY 항목은 12/06에 없앰)
    public static final boolean KEYPAD_ENABLED = true;    // false: 작은 금고를 열면 키패드 문도 열림
    public static final boolean ESCAPE_ENABLED = true;    // false: 메인 금고를 열면 바로 CLEAR
    public static final boolean RADIO_ENABLED = true;     // false: 경비원 책상을 조사하면 바로 PATROL 
    public static final int SAFE_COUNT = 3;
    public static final int DIAL_MAX = 99;
    public static final int CODE_MIN = 3, CODE_MAX = 96; // 다이얼 양 끝은 손으로 맞추기 어려워 피함 (잠정)

    // 센서
    public static final int VR_CHANNEL = 4, CDS_CHANNEL = 3;
    public static final int VR_RAW_MIN = 54, VR_RAW_MAX = 3739;
    public static final int VR_FILTER_N = 4;
    public static final float DIAL_HYSTERESIS = 0.4f;
    public static final int DIAL_IDLE_MS = 300;
    public static final int DIAL_SPEED_WINDOW_MS = 200;   // 속도 = 이 시간 동안 움직인 칸 ÷ 시간 (#31)
    public static final float CDS_COVER_RATIO = 0.6f, CDS_EXPOSE_RATIO = 0.8f;
    public static final float BREATH_DELTA_RH = 8f, BREATH_REARM_RH = 8f;
    public static final int BREATH_BASELINE_SEC = 10;
    public static final int BREATH_REARM_MS = 30000;      // 입김 뒤 습도가 내려가 다시 감지되기까지 (추정, 화면 안내용)

    // 스레드 주기 (ms)
    public static final int DIAL_POLL_MS = 20, CDS_POLL_MS = 50, CLIMATE_POLL_MS = 500;
    public static final int ENGINE_TICK_MS = 25;          // 12/11: 50 → 25. 걷기가 틱마다라 방향키 반응·움직임이 늦고 끊겨 보였음 (화면 35~40fps)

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

    // 진동 수치는 여기 두지 않는다: 전부 core/VibTuning (재빌드 없이 vib.properties로 바꿈, app/README.md "진동 조정"). 청진기는 12/09에 없앰

    // 연출 시간
    public static final int READY_MS = 3000;
    public static final int OPENING_MS = 2000;
    public static final int HINT_SHOW_MS = 3000;
    public static final int LONG_PRESS_MS = 1000;
    public static final int OPEN_STEPS = 25;              // 반 바퀴 (잠정)
    public static final int STEP_INTERVAL_MS = 5;         // 3ms부터 탈조 (실측)

    // 메인 금고 열림 박자 (docs/upgrade.md, 잠정): 빗장 → 손잡이 휠 → 문 → 장부·편지 → 경보. 엔진·그리기·소리가 같이 읽는다
    public static final int MAIN_OPEN_BOLT_MS = 0, MAIN_OPEN_WHEEL_MS = 1200, MAIN_OPEN_DOOR_MS = 3000,
            MAIN_OPEN_LEDGER_MS = 6000, MAIN_OPEN_ALARM_MS = 8000, MAIN_OPENING_MS = 9000;
    public static final float DRILL_BLUR_FROM = 0.75f;    // 천공 진행 게이지가 흐려지기 시작하는 진행도 (잠정)
    public static final boolean ENDING_ENABLED = true;    // false: 판이 끝나면 엔딩 컷 없이 바로 결과 화면
    /**
     * 온라인 기록판 (12/11 사용자 결정, web-server/PLAN.md §5): 탈출한 판을 닉네임과 함께 leaderboard.example.com에 올림. EEPROM 랭킹은 없앰.
     * false: 묻지 않고 결과 화면에서 끝 (발표 직전 문제가 생길 때). 키 파일 없이 빌드하면 net/RecordSync가 보내지 못해 큐에만 쌓임.
     */
    public static final boolean LEADERBOARD_ENABLED = true;
    public static final int MAIN_OPEN_SKIP_MS = 1500;     // 메인 금고 열림 연출: 이 뒤부터 CENTER로 건너뜀
    public static final int MAIN_OPEN_STEP_MS = 20;       // 문이 열리는 박자(MAIN_OPEN_DOOR_MS)에 스텝모터 한 바퀴, 스텝 간격 (50스텝 = 1초)
    public static final int ENDING_INPUT_GUARD_MS = 800;  // 엔딩 컷이 시작된 직후의 버튼은 무시 (탈출하며 누르던 버튼이 장면을 넘기지 않게)

    // ---- 메인 금고 4단계: DRILL → BLOW → PICK → DIAL (docs/upgrade.md §3). 모두 (잠정). 배열은 { EASY, HARD }, 데모는 DEMO_* ----
    // DRILL: CENTER = 방아쇠, 다이얼 0..DIAL_MAX = 강도 0..1
    public static final float[] DRILL_ZONE_W = { 0.26f, 0.16f };      // 적정(녹색) 구간 폭
    public static final float DRILL_ZONE_EDGE = 0.15f;                // 구간은 강도 양 끝 이만큼을 피해서 잡는다 (시드로 정함)
    // 구간은 드릴을 돌리는 동안 모든 난이도에서 떠다닌다 (12/09): 가운데 = 0.5 + 폭 × (0.65 sin(2πt/P + a) + 0.35 sin(2πt/(0.61P) + b)),
    // t = 드릴을 돌린 시간 (놓으면 멈춤), a·b = 판 시드. 폭은 구간 끝이 DRILL_ZONE_EDGE..1−EDGE 안에 머물게 (잠정)
    public static final float[] DRILL_ZONE_SWING = { 0.22f, 0.27f };   // 가운데가 0.5에서 ±이만큼
    public static final int[] DRILL_ZONE_PERIOD_MS = { 14000, 8000 };  // 큰 물결 주기: EASY 끝에서 끝까지 약 7초 (다이얼 1칸씩 따라갈 수 있게), HARD 빠름
    public static final int[] DRILL_TIME_MS = { 8000, 11000 };        // 구간 안에서만 돌렸을 때 전체 천공 시간 (난수 배율 1 기준, 과열로 쉬는 시간 빼고) (잠정)
    public static final float DRILL_OVER_RATE = 0.25f;                // 구간 초과: 진행은 이 비율로만
    public static final float DRILL_OVER_SUS = 6f;                    // 구간 초과: 의심도/초 (+ DIAL_NOISE_COOLDOWN_MS마다 소음)
    public static final int DRILL_HEAT_UP_MS = 2500, DRILL_HEAT_DOWN_MS = 4000;   // 과열 0→1 (구간 초과일 때) / 1→0 (놓았거나 헛돌 때)
    public static final float DRILL_HEAT_IN_RATE = 1f / 3;            // 구간 안에서도 초과의 이 비율로 달아오름 (계속 누르면 7.5초에 과열 → 쉬어 가며 뚫기) (잠정)
    public static final int[] DRILL_LOCK_MS = { 2500, 3500 };         // 과열(열 1.0)되면 드릴이 꺼지고 이 시간 동안 안 돎 (잠정)
    public static final float DRILL_UNLOCK_HEAT = 0.4f;               // 그리고 열이 이 아래로 식어야 풀림 (둘 중 늦은 쪽)
    public static final float DRILL_BLUR_SPAN = 0.08f;                // DRILL_BLUR_FROM 뒤 이만큼 더 가면 게이지가 완전히 흐려짐
    public static final float DRILL_RATE_MIN = 0.7f, DRILL_RATE_MAX = 1.3f;   // DRILL_BLUR_FROM 뒤의 진행 속도 배율 (시도마다 시드 난수)
    public static final int[] DRILL_REACT_MS = { 900, 600 };          // 관통 뒤 이 안에 방아쇠를 놓아야 함 (넘기면 유리 파손)
    public static final int GLASS_PENALTY = 35;                       // 유리 파손: 의심도
    public static final int GLASS_NOISE_PX = 900;                     // 유리 파손: 소음 반경 (DIAL_NOISE_PX의 두 배 남짓)
    public static final int[] GLASS_CAUGHT_AT = { 0, 2 };             // 이 횟수째 파손이면 바로 CAUGHT (0 = 없음)
    public static final float DRILL_RETRY_PROGRESS = 0.6f;            // 유리 파손 뒤 진행도를 여기로 되돌리고 다시 뚫음
    // 스텝모터 간격 ms/step: 구간 미만(헛돎) / 구간 안(부하) / 초과 / 관통 뒤(저항 없음, STEP_INTERVAL_MS와 같은 하한)
    public static final int DRILL_STEP_IDLE_MS = 60, DRILL_STEP_LOAD_MS = 42, DRILL_STEP_OVER_MS = 30, DRILL_STEP_FREE_MS = 5;
    // BLOW: 입김 또는 LEFT·RIGHT 번갈아 누르기
    public static final int BLOW_CLEAR_MS = 900;                      // 쇳가루가 걷히는 시간, 지나면 PICK
    public static final int BLOW_BRUSH_PRESSES = 10;                  // 쓸어 내기: 번갈아 누르는 횟수
    public static final float BLOW_BRUSH_SUS = 1.5f;                  // 쓸 때마다 의심도
    public static final int BLOW_BRUSH_NOISE_PX = 200;                // 쓸 때 작은 소음 (DIAL_NOISE_COOLDOWN_MS마다 최대 1번)
    // PICK: 다이얼 = 철사 각도, CENTER = 텐션 렌치
    public static final int[] PICK_WIRES = { 2, 3 };                  // 철사 수
    public static final int PICK_MIN_GAP = 12;                        // 철사 정답 각도끼리 떨어진 칸 수
    public static final int[] PICK_TOL = { 2, 1 };                    // 정답 ± 이 칸 안이면 고정
    public static final int PICK_RANGE = 30;                          // 실린더가 돌아가는 정도 = 1 − 거리 / PICK_RANGE
    public static final float PICK_TURN_MIN = 0.06f, PICK_TURN_MAX = 0.92f;   // 빗나간 시도의 pickTurn 범위 (1은 고정뿐)
    public static final int PICK_ATTEMPT_MS = 450;                    // 한 번 돌려 본 뒤 다음 시도까지
    public static final float[] PICK_MISS_SUS = { 1f, 2f };           // 빗나갈 때마다 의심도
    public static final int PICK_RELEASE_STEPS = 12;                  // 보조 걸쇠가 풀릴 때 스텝모터 (STEP_INTERVAL_MS 간격)
    public static final int PICK_DONE_MS = 1200;                      // 마지막 철사 고정 뒤 DIAL 단계까지
    // PICK의 단서 (12/09 사용자 결정: 진동은 DIAL과 겹치므로 안 씀 → 소리 높이 + 스텝모터 + 화면 막대). 가까운 정도 = pickTurn
    public static final int PICK_STEP_MIN = 2, PICK_STEP_MAX = 24;    // 찔러 볼 때마다 스텝모터: 먼 곳 → 고정 (STEP_INTERVAL_MS 간격) (잠정)
    public static final int PICK_TONE_LO = 5, PICK_TONE_HI = 23;      // 찔러 볼 때 철사 소리 음 번호 (0 = C4 … 23 = B5): 먼 곳 → 고정 (잠정)
    public static final int PICK_TONE_MS = 70;
    public static final int[] PICK_HISTORY = { 4, 0 };                // 화면 고리에 남기는 지난 시도 수 (지금 철사만, 고정되면 지움). HARD는 없음

    // 맵 버전 (§2.1)
    public static final float PLAYER_SPEED = 220f, VERTICAL_SCALE = 0.82f;
    public static final int PLAYER_FOOT_W = 40, PLAYER_FOOT_H = 20;
    public static final int STEP_PX = 40, INTERACT_PX = 60, LIGHT_RADIUS_PX = 260;
    public static final int BUMP_NOISE_PX = 300, BUMP_COOLDOWN_MS = 1000, DIAL_NOISE_PX = 400, ROOM_HOP_PX = 500;
    public static final int DIAL_NOISE_COOLDOWN_MS = 500;  // 빠른 회전 소음은 이 간격마다 1번 (잠정)
    public static final float GUARD_SPEED = 120f, GUARD_CHASE_SPEED = 200f;
    public static final int GUARD_VIEW_DIST = 380, GUARD_VIEW_ANGLE = 70, GUARD_NEAR_PX = 120;
    public static final int GUARD_LOOK_MS = 3000, GUARD_LOSE_MS = 3000;
    public static final int[] LED_DIST_PX = { 1400, 1000, 650, 350 };
    public static final float SEEN_GAIN = 25f;
    /**
     * 손전등을 알아챔 (game-schema §5.3.2, 12/05 사용자 결정 A): 켜진 손전등은 몸보다 멀리서 보인다.
     * 경비원 정면 ±LIGHT_NOTICE_ANGLE/2, LIGHT_NOTICE_DIST 안에 렌즈나 빛이 닿은 바닥이 보이거나, 플레이어 빛이 경비원을 비추면
     * '?'를 띄우고 그쪽으로 조사하러 온다. 그동안 의심도 += LIGHT_GAIN/초 (몸이 보이면 SEEN_GAIN).
     */
    public static final int LIGHT_NOTICE_ANGLE = 120, LIGHT_NOTICE_DIST = 1000;
    /** 빛이 이만큼 계속 보여야 알아챈다 (처음 시작처럼 경비원이 마주 보고 있어도 끌 틈을 줌). 한 번 알아채면 보이는 동안 계속. */
    public static final int LIGHT_NOTICE_MS = 1000;
    public static final float LIGHT_GAIN = 8f;
    /** 플레이어 빛이 닿는 바닥 (빛 원뿔 가운데 줄, m): 이 거리마다 점을 찍어 본다. 빛이 사람을 비추는 거리는 BEAM_REACH_M. */
    public static final float[] BEAM_SPOT_M = { 1.3f, 2.6f, 3.9f };
    public static final float BEAM_REACH_M = 6.2f, BEAM_HALF_ANGLE = 25f;
    public static final int CATCH_PX = 60, ESCAPE_SEC = 40;
    public static final int KEYPAD_LEN = 3, KEYPAD_PENALTY = 15, KEYPAD_IDLE_MS = 5000;
    public static final int[] HINT_RANGE_WIDTH = { 20, 30 };       // EASY / HARD
    public static final int HINT_CYCLE_MS = 3000;
    public static final int RADIO_RANGE = 2, RADIO_HOLD_MS = 650, RADIO_SIGNAL_CELLS = 6;
    public static final int RADIO_BEEP_SLOW_MS = 600, RADIO_BEEP_FAST_MS = 80, RADIO_NOTE_MAX = 23, RADIO_BEEP_LEN_MS = 30;
    public static final int PATROL_SHOW_MS = 20000;
    public static final int DOOR_FADE_MS = 300, DUST_CLEAR_MS = 1000, NOISE_SHOW_MS = 900, CLUE_TOAST_MS = 2500;
    public static final int ESCAPE_OPEN_STEPS = 50;       // 메인 금고: 한 바퀴 (§5.11)

    // 데모 (타이틀 DEMO, game-schema §5.14): 발표용 고정 시나리오. 난이도 EASY, 시드·정답·힌트·경비원 동선 고정
    public static final long DEMO_SEED = 20261218L;
    /** 데모 화면 아래 "DEMO · STEP n / N" 안내 상자를 그릴지. 12/09 사용자 결정으로 끔 (시연 때 화면을 가림). 단계 진행 자체는 그대로. */
    public static final boolean DEMO_GUIDE_BOX = false;
    public static final int DEMO_MAIN_CODE = 30, DEMO_SMALL_CODE = 62;   // 메인 금고 숫자 1개 (대본, 안내 글에는 안 나옴). 작은 금고는 대본 밖
    public static final int DEMO_HINT_LO = 25, DEMO_HINT_HI = 34;        // 가족사진 힌트 "25 ~ 34"
    public static final String DEMO_CLUE_OBJ = "c_photo";
    /** 무전기: 경비원 책상, 주파수(다이얼 값) 고정. 안쪽 문 키패드: 순서 고정 (위 → 오른쪽 → 가운데), 순서 쪽지는 창고 나무 상자 위 메모. */
    public static final String DEMO_RADIO_OBJ = "c_guard_desk", DEMO_KEY_OBJ = "s_crate_note";
    public static final int DEMO_RADIO_TARGET = 72;
    public static final int[] DEMO_KEYPAD_CODE = { Types.BTN_UP, Types.BTN_RIGHT, Types.BTN_CENTER };
    public static final int DEMO_KEYPAD_IDLE_MS = 30000;                 // 키패드 화면에서 설명하다가 맵으로 튕기지 않게 (보통은 KEYPAD_IDLE_MS)
    public static final int DEMO_TIME_SEC = 600, DEMO_ESCAPE_SEC = 90;   // 넉넉하게 (설명하면서 해도 시간 초과가 안 나게)
    public static final float DEMO_CHASE_SPEED = 110f;                   // 탈출 때 경비원 속도 (보통은 GUARD_CHASE_SPEED)
    public static final int DEMO_BREATH_AUTO_MS = 8000;                  // 입김이 감지되지 않아도 이만큼 보고 있으면 먼지가 걷힘 (메인 금고 쇳가루도)
    // 데모의 메인 금고 4단계 (EASY 기준에서 더 봐줌): 드릴 구간은 넓고 자리 고정, 빨리 뚫리고, 놓을 시간이 김. 철사 2개 각도 고정 (안내 글에는 안 나옴)
    public static final float DEMO_DRILL_ZONE_W = 0.36f, DEMO_DRILL_ZONE_C = 0.55f;
    public static final int DEMO_DRILL_TIME_MS = 6000, DEMO_DRILL_REACT_MS = 1500;
    public static final float DEMO_DRILL_ZONE_SWING = 0.12f;          // 데모 구간도 떠다님: 가운데 DEMO_DRILL_ZONE_C에서 ±이만큼, 주기 DEMO_DRILL_ZONE_PERIOD_MS
    public static final int DEMO_DRILL_ZONE_PERIOD_MS = 16000, DEMO_DRILL_LOCK_MS = 2000;
    public static final int[] DEMO_PICK_ANGLES = { 22, 64 };
    /**
     * 데모 경비원: 서 있는 자리(작업실 문 옆)와 복도(시작 방) 들르기 (12/17 사용자 결정, 손전등 끄기 시연).
     * 판 시작 DEMO_PASS_DELAY_MS 뒤 자리에서 출발해 DEMO_PASS 점들을 걷고, 끝점에서 시작 자리 쪽(아래, DEMO_PASS_DEG)을 보며
     * DEMO_PASS_LOOK_MS 둘러본 뒤 자리로 돌아간다. 손전등이 켜져 있으면 보통 판처럼 알아챈다. 전에는 손전등을 꺼야 출발했다.
     */
    public static final String DEMO_POST_ROOM = "workroom", DEMO_PASS_ROOM = "corridor";
    public static final int DEMO_POST_X = 640, DEMO_POST_Y = 680;
    public static final int[][] DEMO_PASS = { { 400, 700 }, { 400, 860 } };
    public static final int DEMO_PASS_DELAY_MS = 5000, DEMO_PASS_DEG = 90, DEMO_PASS_LOOK_MS = 3000;
    /**
     * 데모 경비원의 금고 방 방문 (12/11 사용자 결정): 메인 금고 드릴이 관통하면 자리에서 출발해 안쪽 방에 들어와
     * (DEMO_VISIT_X, DEMO_VISIT_Y)에서 금고 쪽(위, 270°)을 보며 DEMO_VISIT_LOOK_MS 둘러본 뒤 자리로 돌아간다.
     * 발표자는 LED·화면 붉은 테두리가 가까워지는 걸 보여 주고, 금고에서 물러나(아래) 손전등을 끄고(빛 센서 가림) 기둥 뒤에 숨는다.
     * 방문 동안의 걸음은 DEMO_VISIT_SPEED (기다림이 길지 않게, 보통 GUARD_SPEED).
     */
    public static final String DEMO_VISIT_ROOM = "vault", DEMO_VISIT_HIDE_OBJ = "v_pillar";
    public static final int DEMO_VISIT_X = 400, DEMO_VISIT_Y = 640, DEMO_VISIT_DEG = 270, DEMO_VISIT_LOOK_MS = 4000;
    public static final float DEMO_VISIT_SPEED = 170f;

    // 관제실 대전 (타이틀 VERSUS, docs/multiplayer.md §4.1). 보드 = 도둑, 폰 = 관제사. 모두 (잠정)
    /** Text LCD를 바꾸는 최소 간격 (ms). 밀린 것은 마지막 것만 (Hub LcdWorker). 기존 드라이버는 글자마다 커널 로그가 콘솔로 나가 CPU를
     *  약 5ms 묶으므로, 의심도 % 처럼 계속 바뀌는 글을 그대로 따라 쓰면 보드가 느려지다 멈췄음 (12/11). 초당 4번이면 눈으로는 같음. */
    public static final int LCD_MIN_INTERVAL_MS = 250;
    public static final int VS_PORT = 8080;               // 웹서버 포트 (쓰는 중이면 8081..8089, net이 고름)
    public static final int VS_TIME_SEC = 300;            // 대전 제한 시간
    public static final int VS_POWER_START = 40, VS_POWER_MAX = 100;   // 관제사 전력
    public static final int VS_PUNCH_POWER = 20;          // 순찰 시계 한 번 (경비원이 PATROL로 다른 방의 순찰점에 닿음)
    public static final int VS_ORDER_COST = 20;           // 확인 지시 (같은 방을 VS_REPEAT_MS 안에 다시 지시하면 ×2)
    public static final int VS_REPEAT_MS = 30000;
    public static final int VS_JAM_COST = 35, VS_JAM_MS = 5000, VS_JAM_COOLDOWN_MS = 20000;   // 진동 교란 (쿨다운은 교란 시작부터)
    public static final int VS_JAM_VIB_MS = 200;          // 교란 중 금고 화면 진동을 이 간격마다 무작위로 바꿈
    public static final int VS_IGNORE_COST = 10;          // 무시해 (소음을 듣고 가는 경비원을 순찰로)
    public static final int VS_NOISE_BLUR_PX = 80;        // 관제사에게 보내는 소음 위치를 이 반지름 안에서 흐림 (소음마다 한 번, 판 시드 난수)
    public static final int VS_LINK_TIMEOUT_MS = 3000;    // 관제사 신호가 이만큼 없으면 LOST
    public static final int VS_ORDER_LOG = 2;             // 무전 도청으로 보드에 보이는 최근 지시 수 (폰에는 VS_ORDER_KEEP개)
    public static final int VS_ORDER_KEEP = 5;
    // 관제사 순찰 경로 편집 (multiplayer.md §4.7). 방 순서는 VsState.ROOMS (corridor, workroom, storage, vault)
    public static final int[] VS_ROUTE_CAP = { 2, 2, 2, 1 };   // 방마다 최대 점 수: 안쪽 방(메인 금고)은 1개, 나머지는 2개
    public static final int VS_ROUTE_MIN = 2, VS_ROUTE_MAX = 7;   // 점 수 (최대 = 방 상한의 합 2+2+2+1)
    // 이웃한 두 점(마지막→처음 포함)은 이만큼 떨어져야 함 (MapData.roomDistance, 문을 지나는 걸음 거리).
    // 방은 약 800×1280, ROOM_HOP_PX = 500. 기본 순찰의 가장 짧은 구간(p5→p6 약 379)은 통과하고, 점을 한곳에 몰아 두지 못하게
    // (방 하나의 두 점이 이웃이면 방 폭의 절반쯤은 떨어져야 함)
    public static final int VS_ROUTE_MIN_PX = 350;
    public static final int VS_ROUTE_COOLDOWN_MS = 10000;   // 판 중에 경로를 바꾼 뒤 다음 변경까지 (LOBBY에서는 없음, 일시정지 중 멈춤)
    /** 방 지시 지점 {x, y} (VsState.ROOMS 순서: corridor, workroom, storage, vault). 모두 NavGrid로 걸을 수 있음 (VersusTest). */
    public static final int[][] VS_ORDER_POINTS = { { 400, 740 }, { 450, 640 }, { 300, 720 }, { 400, 440 } };
    /** vault 지시인데 키패드 문이 닫혀 있으면 창고의 키패드 문 앞으로 (관제사에게 문 상태를 알려 주지 않으려고). */
    public static final int[] VS_KEYPAD_POINT = { 400, 330 };

    // 그리기 품질 (gfx, 규칙과 무관). 보드에서 느리면 여기서 낮춘다 (app/README.md "그리기 품질")
    public static final boolean GFX_MODELS = true;        // 3D 캐릭터 (assets/model/*.sdm). false면 늘 스프라이트
    public static final boolean GFX_SHADOW_MARCH = true;  // 손전등 그림자를 깊이 버퍼로 (가구·사람). false면 사람만 원기둥 그림자
    public static final int GFX_SHADOW_DIV = 2;           // 그림자 버퍼 = 화면 / 이 값 (2 → 400×640)
    public static final int GFX_SHADOW_STEPS = 12;        // 플레이어 빛의 걸음 수 (경비원 빛은 2 적게)
    public static final boolean GFX_AMBIENT_HALF = true;  // 밤 빛 그림(_a)을 절반 해상도로 올림 (방마다 약 1.9MB)
    public static final boolean GFX_GRAIN = true;         // 필름 잡음
    public static final boolean GFX_AUTO_FALLBACK = true; // 맵 프레임의 70%가 GFX_SLOW_FRAME_MS보다 느리면 그림자를 예전 식으로
    public static final int GFX_PLAY_SWAP_INTERVAL = 2;   // 판 중 vsync 몇 번에 한 장 (MainActivity.vsyncTick) (2 = 고른 30fps, 12/11 사용자 결정: 발열·끊김). 1이면 제한 없음
    public static final int GFX_SLOW_FRAME_MS = 34;       // 30fps 아래. 보드(Mali-T628)에서 맵은 약 25ms라 평소엔 안 낮춤 (그림자 패스는 그중 약 2ms)
    // 손전등을 껐을 때: 발 둘레 이 반지름(m) 안만 밤 빛이 보이고 (가장자리로 부드럽게), 그 밖은 밤 빛의 GFX_DARK_FAR배만 남김
    public static final float GFX_DARK_RADIUS_M = 1.4f;
    public static final float GFX_DARK_FAR = 0.04f;
    public static final int GFX_DARK_FADE_MS = 320;       // 켬 ↔ 끔 사이 어두워지는/밝아지는 시간
}
