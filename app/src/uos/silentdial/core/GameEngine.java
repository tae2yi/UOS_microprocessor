package uos.silentdial.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import uos.silentdial.core.Types.Difficulty;
import uos.silentdial.core.Types.HintKind;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Outcome;
import uos.silentdial.core.Types.Phase;
import uos.silentdial.core.Types.SafeStage;
import uos.silentdial.core.Types.Sound;

import static uos.silentdial.core.GameConfig.*;
import static uos.silentdial.core.Types.*;

/**
 * 게임 규칙 전부 (game-schema.md §5). 금고만 버전과 맵 버전을 같은 엔진이 돌린다.
 *
 * 한 스레드(EngineThread)만 handle()을 부른다. 입력은 GameEvent, 출력은 OutputCmd.Sink와 RenderSnapshot뿐이다.
 * 시각은 이벤트의 tMs만 쓰고 난수는 시드로 만들어서, 같은 시드와 입력이면 같은 판이 나온다 (§3.2).
 */
public final class GameEngine {

    /** 장치 출력이 아닌 요청 (센서 보정). 테스트에서는 null이어도 된다. */
    public interface Host { void calibrateLight(boolean begin); }

    public static final long PRESENTATION_SEED = 20261205L;
    public static final String[] TITLE_SAFE = { "SINGLE PLAY", "HOW TO PLAY", "RECORDS" };
    /**
     * 맵 버전 타이틀 (12/11 사용자 결정). SINGLE PLAY = 난이도 화면(DIFFICULTY)이 그 안의 메뉴: DEMO · NORMAL · HIGH.
     * MULTI PLAY = 관제실 대전 (docs/multiplayer.md): 보드 = 도둑, 폰 브라우저 = 관제사. LOBBY에서 관제사를 기다림.
     */
    public static final String[] TITLE_MAP = { "SINGLE PLAY", "MULTI PLAY", "HOW TO PLAY", "RECORDS" };
    /**
     * SINGLE PLAY 안의 항목. DEMO = 발표용 고정 시나리오 (§5.14, 인트로 → 시작), NORMAL = Difficulty.EASY, HIGH = Difficulty.HARD.
     * 금고만 버전(맵 데이터 없음)에는 DEMO가 없다.
     */
    public static final String[] SINGLE_MAP = { "DEMO", "NORMAL", "HIGH" };
    public static final String[] SINGLE_SAFE = { "NORMAL", "HIGH" };
    public static String[] singleMenu(boolean map) { return map ? SINGLE_MAP : SINGLE_SAFE; }
    /** 화면·LCD에 보이는 난이도 이름 (안에서는 EASY·HARD 그대로). */
    public static String levelName(Difficulty d) { return d == Difficulty.HARD ? "HIGH" : "NORMAL"; }
    /** HOW TO PLAY 쪽 수 (게임 화면 그림 + 짧은 글, 12/11, 그림·글은 gfx/HowTo). menuIndex가 쪽. */
    public static final int HOW_PAGES_MAP = 7, HOW_PAGES_SAFE = 3;   // gfx/HowTo.MAP·SAFE 길이와 같게
    /** 금고만 버전 타이틀 항목 수 (맵 데이터가 없을 때). */
    public static final int TITLE_ITEMS = TITLE_SAFE.length;
    /** 한 판의 경비원 수 상한 (Difficulty.mapGuards). */
    public static final int MAX_GUARDS = 2;
    /** 데모 안내 단계 수 (RenderSnapshot.tutSteps). */
    public static final int DEMO_STEPS = 34;   // 12/11: 금고 방 방문(23~26)을 넣어 30 → 34

    public static final class Lock {
        public final String name, objId;   // S1 / K / M (금고만 버전은 1..3)
        public final boolean keypad;
        public final int[] code;           // DIAL: 숫자 / KEYPAD: 버튼 id 3개
        public final VibProfile profile;   // DIAL만
        public final int[] entered;
        public boolean opened, tensHintUsed;

        Lock(int[] code, VibProfile profile) { this(null, null, false, code, profile); }

        Lock(String name, String objId, boolean keypad, int[] code, VibProfile profile) {
            this.name = name; this.objId = objId; this.keypad = keypad;
            this.code = code; this.profile = profile;
            entered = new int[code.length];
            java.util.Arrays.fill(entered, -1);
        }
    }

    public static final class Stats {
        public long playMs;
        public int safesOpened, wrongCount, keypadWrong, caughtCount, hintCount;
        public float maxSuspicion;
        public boolean escaped;
    }

    private static final class Noise {
        final String room; final float x, y; final int radius; long t;
        final float bx, by;   // 대전: 관제사에게 보내는 흐린 자리 (소음마다 한 번 정함). 아니면 x, y
        Noise(String room, float x, float y, int radius, long t, float bx, float by) {
            this.room = room; this.x = x; this.y = y; this.radius = radius; this.t = t; this.bx = bx; this.by = by;
        }
    }

    private final OutputCmd.Sink out;
    private final Host host;
    private final Random seeder;
    private Leaderboard board;          // 서버 기록판 (캐시, NET_TOP으로 바뀜)
    private final MapData map;          // null이면 금고만 버전만

    // ---- 상태 (§3.1) ----
    private Phase phase = Phase.BOOT, pausedFrom = Phase.PLAYING;
    private Mode mode = Mode.SAFE;
    private Difficulty difficulty = Difficulty.EASY;
    private int menuIndex;
    private boolean presentation, kernelButtons;
    private boolean mapMode;            // 이 판이 맵 버전
    private boolean radioEnabled = RADIO_ENABLED;
    private long seed;
    private Lock[] locks;
    private int lockIndex, digitIndex;
    private int dialValue;
    private float dialSpeed;
    private long lastDialMs;
    private boolean lightCovered;
    private float suspicion;
    private long timeLeftMs, escapeLeftMs;
    private final CycleGuard guard = new CycleGuard();
    private Stats stats = new Stats();
    private Outcome outcome = Outcome.NONE;
    private int score;
    // 온라인 기록 (web-server/PLAN.md §5). post = POST_* (결과 화면의 기록판 칸)
    public static final int POST_NONE = 0, POST_ASK = 1, POST_NAMING = 2, POST_SENDING = 3, POST_SAVED = 4, POST_QUEUED = 5,
            POST_REJECTED = 6, POST_OFFLINE = 7, POST_DECLINED = 8;
    private int round;                  // 판 번호 (늦게 온 티켓이 다음 판에 붙지 않게)
    private String ticket;              // 이 판의 티켓 (판 시작 때 받음, 못 받으면 기록하지 않음)
    private Record record;              // 탈출한 판의 기록 (닉네임은 입력 뒤에)
    private int post = POST_NONE, postRank, postTotal;
    private String lastName;            // 지난번 닉네임 (입력 창에 미리 채움)
    private int recordsTab;             // RECORDS 화면의 탭 (Leaderboard.CATS 칸)
    private int pendingCount;           // 아직 못 보낸 기록 수
    private boolean boardFresh;         // 기록판을 방금 서버에서 받음 (false = 캐시·오프라인)
    private static final java.security.SecureRandom RID = new java.security.SecureRandom();
    private String hintText;
    private long hintUntilMs;

    // ---- 맵 버전 상태 (§5.7~§5.12) ----
    private final MapGuard[] guards = new MapGuard[MAX_GUARDS];   // 맵이 있으면 늘 다 만들어 두고, 판마다 guardCount명만 씀
    private int guardCount = 1;
    private boolean lightNoticed;       // 어느 경비원이든 켜진 손전등을 알아챔
    private final MapGuard.View view = new MapGuard.View();

    // ---- 데모 (§5.14): 고정 시나리오 + 단계 안내 ----
    private boolean demo;
    private Difficulty difficultyBeforeDemo;
    private int demoPass;               // 데모 복도 들르기 (§5.14): 0 기다림, 1 들어옴, 2 둘러봄, 3 돌아감, 4 자리에 섬
    private boolean demoPassOver, demoChase;   // demoPassOver: 경비원이 둘러보고 복도를 나감 (안내가 다음으로)
    private long demoPassAtMs = -1;     // 출발 시각 (첫 PLAYING 틱 + DEMO_PASS_DELAY_MS, 멈춘 시간만큼 밀림)
    /** 데모 금고 방 방문 (GameConfig.DEMO_VISIT_*): 0 아직, 1 들어오는 중, 2 둘러봄, 3 돌아가는 중, 4 끝. demoVisitOver = 안내가 금고로 돌아옴. */
    private int demoVisit;
    private boolean demoVisitOver;
    private int tutStep;
    private String tutText, tutObjId;
    private final Map<String, NavGrid> grids = new HashMap<String, NavGrid>();
    private String room;
    private float px, py;
    private int facing = 3;
    private boolean moving;
    private long walkUntilMs;
    private long walkFromMs;                  // 방향키를 처음 누른 시각 (수정 드라이버). 그 전 틱 시간만큼 더 걷지 않게
    private final boolean[] held = new boolean[6];
    private long lastBumpMs = -1000000, lastDialNoiseMs = -1000000;
    private boolean toolsOwned, keypadOpen;   // toolsOwned: 작은 금고에서 할아버지의 연장 주머니(드릴·철사)를 얻음 (12/09, 청진기 대신)
    private MapData.Obj focus;
    private Map<String, MapHints.Hint> hintSlots = new HashMap<String, MapHints.Hint>();
    private final List<MapHints.Hint> gained = new ArrayList<MapHints.Hint>();
    private final Set<String> revealed = new HashSet<String>();
    private final List<Integer> keyEntered = new ArrayList<Integer>();
    private long keypadLastMs, dustStartMs = -1, doorFadeMs = -1000000, patrolShowUntilMs, toastUntilMs;
    private String toast;
    private int radioTarget;
    private long radioHoldMs = -1, nextBeepMs;
    private final List<Noise> noises = new ArrayList<Noise>();
    private final Map<String, List<float[]>> patrolSegs = new HashMap<String, List<float[]>>();
    private int mapLevel;
    private boolean seen;
    private long breathReadyAtMs, pausedAtMs;

    // ---- 메인 금고 4단계 (docs/upgrade.md §3). 진행은 금고 화면을 나갔다 와도 남는다 ----
    private static final float[] NO_WIRES = new float[0];
    private static final long NO_ATTEMPT_MS = 1L << 30;
    private SafeStage mainStage = SafeStage.DRILL;
    private long stageStartMs;              // 이 단계에 들어온 시각 (금고 화면에 다시 들어오면 그때로)
    private Random drillRnd;                // 판 시드에서 갈라 낸 난수: 시도마다 75% 뒤의 속도 배율
    private boolean drillOn, drillThrough;
    private float drillProgress, drillHeat, drillRate = 1f;
    private float drillZoneC, drillZoneW;   // 적정 구간 가운데(움직이기 전)와 폭
    private float drillSwing, drillPhaseA, drillPhaseB;   // 구간이 떠다니는 폭과 두 물결의 위상 (판 시드)
    private int drillPeriodMs;
    private long drillLockUntilMs = -1;    // 과열 잠금이 끝나는 시각 (-1 = 잠기지 않음). 열도 DRILL_UNLOCK_HEAT 아래여야 풀림
    private long drillRunMs, drillThroughMs;
    private int glassBreaks;
    private int brushCount, lastBrushBtn;
    private long chipsClearMs = -1;         // 쇳가루가 걷히기 시작한 시각 (-1 = 아직)
    private int[] pickAngles = new int[0];
    private float[] wireAngles = NO_WIRES;  // 고정될 때마다 새 배열 (스냅샷이 그대로 들고 감)
    private int wireIndex, pickAttempts;
    private float pickTurn;
    private static final int[] NO_HIST = new int[0];
    private int[] pickHistAngles = NO_HIST;  // 지금 철사의 지난 빗나간 시도 (오래된 것부터, PICK_HISTORY개까지). 바뀔 때마다 새 배열
    private float[] pickHistTurn = NO_WIRES; // 그때의 pickTurn
    private long pickAttemptAtMs = -1, relockAtMs = -1;
    private boolean relockOpen, openDoorSent;
    private int lastStepIv, lastPat = -1;   // 보낸 스텝모터 간격(0 = 멈춤)과 드릴 진동 패턴(-1 = 없음): 바뀔 때만 보냄

    // ---- 관제실 대전 (docs/multiplayer.md): 보드 = 도둑, 폰 = 관제사. 판단은 모두 여기서 (net 스레드는 이벤트만 넣음) ----
    private static final long NO_TIME = Long.MIN_VALUE / 4;   // "한 번도 없음" 시각 (더하고 빼도 넘치지 않게)
    private static final String[] NO_ORDERS = new String[0];
    private boolean versus;                 // LOBBY와 대전 판 (타이틀로 돌아갈 때까지)
    private Difficulty difficultyBeforeVs;
    private boolean netSeen;                // NET_LINK를 받았음 → 스냅샷에 vs를 늘 담음
    private int vsLink, vsIp, vsPort, vsOperator;   // 연결 (VsState.link 값), 보드 주소, 관제사 client id (0 = 없음)
    private long vsHeardMs;                 // 관제사 신호를 마지막으로 받은 시각 (실제 시각: 일시정지와 무관)
    private int vsPower;
    private String vsPunchRoom;             // 순찰 시계를 마지막으로 찍은 방 (판 시작은 null)
    private String vsRepeatRoom;            // 마지막으로 지시한 방과 그 시각 (VS_REPEAT_MS 안에 같은 방이면 비용 2배)
    private long vsRepeatAtMs = NO_TIME;
    private long vsJamUntilMs = NO_TIME, vsJamStartMs = NO_TIME, vsJamVibMs;   // 교란 끝·시작 시각, 다음 엉터리 진동 시각
    private final List<String> vsOrders = new ArrayList<String>();   // 새것부터 VS_ORDER_KEEP개
    private String[] vsOrdersArr = NO_ORDERS;   // 바뀔 때만 새 배열 (스냅샷이 그대로 들고 감)
    private String vsMsg;
    private int vsMsgTo, vsMsgSeq;
    private Random vsRnd = new Random(0);   // 소음 흐림·교란 진동 (판 시드에서)
    private VsState vsLast;                 // 마지막 대전 판 상태 (타이틀로 나가도 나머지는 이 값)
    private VsState vsIdle;                 // 대전 판이 아닐 때 마지막으로 내보낸 것 (연결·응답이 그대로면 다시 씀)
    private List<MapData.Obj> vsRoute;      // 관제사가 정한 순찰 경로 (§4.7, null = 기본 map.patrol()). LOBBY에 새로 들어올 때 기본으로
    private long vsRouteAtMs = NO_TIME;     // 판 중에 경로를 마지막으로 바꾼 시각 (VS_ROUTE_COOLDOWN_MS)
    private final int[] vsRouteBuf = new int[VsRoute.PACK_MAX];   // NET_ROUTE로 받는 중인 점들
    private int vsRouteN, vsRouteGot = -1;  // 받을 점 수, 받은 점 수 (-1 = 받는 중 아님)
    private String[] vsRouteRoom = new String[0];   // 폰에 보낼 경로 (바뀔 때만 새 배열, 스냅샷이 그대로 들고 감)
    private int[] vsRouteX = new int[0], vsRouteY = new int[0];
    private Object vsRouteArrOf;            // vsRouteRoom 등을 만든 경로 (기본 경로면 map)
    private List<MapData.Obj> segsRoute;    // patrolSegs를 만든 경로 (대전: 경비원이 새 경로로 바꾸면 다시 만듦)

    // ---- 엔딩 컷 (Phase.ENDING, EndingScript) ----
    private int endShot;
    private long endShotStartMs;            // 지금 장면이 시작한 (첫 장면은 리드인이 끝나는) 시각
    private long endInputAtMs;              // 엔딩 버튼을 받기 시작하는 시각 (리드인 + ENDING_INPUT_GUARD_MS)
    private boolean endStingSent;           // 성공 소리(CLEAR)를 냈음 (DAWN 시작, 또는 그 전에 건너뛰면 결과 화면에서)

    // ---- 시각 ----
    private long now, lastTickMs = -1, phaseStartMs, modeStartMs;
    private int introShot; private long shotStartMs;   // INTRO 샷 (IntroScript)
    private long centerDownMs = -1;
    private boolean stepReturned;

    // ---- 보드 출력 중복 제거 (상태성 장치는 바뀔 때만) ----
    private int lastLed = -1, lastDuty = -1;
    private String lastFnd, lastL1, lastL2;

    private volatile RenderSnapshot snapshot;

    public GameEngine(OutputCmd.Sink out, Host host, long seed, Leaderboard board) { this(out, host, seed, board, null); }

    /** board = 켤 때 읽은 기록판 캐시 (없으면 null). */
    public GameEngine(OutputCmd.Sink out, Host host, long seed, Leaderboard board, MapData map) {
        this.out = out; this.host = host;
        this.seeder = new Random(seed);
        this.board = board != null ? board : Leaderboard.EMPTY;
        this.map = MAP_ENABLED ? map : null;
        if (this.map != null) for (int i = 0; i < MAX_GUARDS; i++) guards[i] = new MapGuard(this.map);
        snapshot = buildSnapshot();
    }

    public RenderSnapshot snapshot() { return snapshot; }

    /**
     * 다이얼 시험 모드 (12/17, 진동 감도 다시 맞추기): 금고만 버전(맵 없이 만든 엔진)에서 경비원·의심도·제한 시간을 끄고,
     * 금고 화면 아래 표와 보드 버튼으로 진동 값을 바꾸고 LCD에 정답까지 거리·단계를 보여 준다 (app/README.md "진동 조정"의 다이얼 시험 모드).
     * 엔진 스레드가 돌기 전에만 부른다.
     */
    public void setDialLab(boolean on) { dialLab = on && map == null; }
    private boolean dialLab;
    private int labItem = 3;   // 처음 고른 칸 = S1 길이 (말하는 "1단계")

    /** 다이얼 시험 모드 금고 화면: 위·아래 = 칸 고르기, 왼쪽·오른쪽 = 값 −/+ (바꾸면 그 단계 틱을 한 번 떨고 보드 파일에 저장). */
    private void labPress(int id) {
        int n = VibTuning.LAB_ITEMS;
        if (id == BTN_UP) { labItem = (labItem + n - 1) % n; return; }
        if (id == BTN_DOWN) { labItem = (labItem + 1) % n; return; }
        if (id != BTN_LEFT && id != BTN_RIGHT) return;
        int p = profile().ordinal();
        VibTuning.labNudge(p, labItem, id == BTN_RIGHT ? 1 : -1);
        vibTuningChanged();
        int z = VibTuning.labZone(labItem);
        out.send(VibTuning.dialTickZone(p, z >= 0 ? z : VibTuning.dialZone(p, distance())));   // 미리 떨어 봄 (소리 크기를 바꿨으면 그 소리로)
        out.send(OutputCmd.vibSave(VibTuning.dumpChanged("보드 금고만 버전 다이얼 시험 모드에서 버튼으로 맞춘 값 (기본값과 다른 것만, 지우면 기본값)")));
    }

    /** 지난번 닉네임 (Hub가 시작 전에 /sdcard/silentdial/names.txt에서). 입력 창에 미리 채운다. */
    public void setLastNickname(String name) { lastName = name; }

    /** false면 무전 대신 순찰 일지 (§5.12). 예전에는 기존 피에조 드라이버일 때 Hub가 껐음 (피에조는 12/17에 없앰, 지금은 시험에서만). */
    public void setRadioEnabled(boolean on) { radioEnabled = RADIO_ENABLED && on; }

    private String[] titleMenu() { return map != null ? TITLE_MAP : TITLE_SAFE; }

    // =====================================================================
    // 입력
    // =====================================================================

    public void handle(GameEvent e) {
        now = e.tMs;
        switch (e.type) {
            case TICK: onTick(); break;
            case BUTTON:
                if (e.c == 1) kernelButtons = true;
                if (e.b == 1) onPress(e.a); else onRelease(e.a);
                break;
            case DIAL_CHANGED: onDial(e.a, e.f); break;
            case DIAL_IDLE: dialSpeed = 0; break;
            case LIGHT_COVERED: lightCovered = true; break;
            case LIGHT_EXPOSED: lightCovered = false; break;
            case BREATH_DETECTED: onBreath(); break;
            case CLIMATE_SAMPLE: break;   // 화면 디버그용, 규칙에는 안 씀
            case TOUCH: onTouch(e.a); break;
            case NET_LINK: onNetLink(e.a, e.b); break;
            case NET_CMD: onNetCmd(e.a, e.b, e.c); break;
            case DEBUG_PLACE: debugPlace(e); break;
            case NICKNAME: onNickname(e.s); break;
            case NET_TICKET: if (e.a == round && e.s != null) ticket = e.s; break;
            case NET_RECORD:
                if (record != null && record.rid.equals(e.s)) {
                    post = e.a == GameEvent.REC_SAVED ? POST_SAVED : e.a == GameEvent.REC_QUEUED ? POST_QUEUED : POST_REJECTED;
                    postRank = e.b; postTotal = e.c;
                }
                break;
            case NET_TOP:
                if (e.o instanceof Leaderboard) board = (Leaderboard) e.o;
                pendingCount = e.a; boardFresh = e.b == 1;
                break;
        }
        if (netSeen) vsLinkCheck();
        if (mapMode && inPlay()) lightReveal();
        if (demo && mapMode && inPlay()) demoStep();
        if (inPlay()) feelTick();
        // 오답·적발로 100이 되면 다음 틱을 기다리지 않고 바로 CAUGHT (탈출 중에는 의심도 무관)
        if (phase == Phase.PLAYING && mode != Mode.OPENING && suspicion >= 100) finish(Outcome.CAUGHT);
        refreshBoard();
        snapshot = buildSnapshot();
    }

    private boolean inPlay() { return phase == Phase.PLAYING || phase == Phase.ESCAPE; }

    private void onTick() {
        long dt = lastTickMs < 0 ? 0 : Math.max(0, Math.min(250, now - lastTickMs));
        lastTickMs = now;
        if (now - lastDialMs > DIAL_IDLE_MS) dialSpeed = 0;
        switch (phase) {
            case BOOT: enter(Phase.TITLE); break;
            case INTRO:   // 장면 길이만큼 지나면 다음 장면, 마지막 장면이 끝나면 게임 시작
                if (now - shotStartMs >= IntroScript.of(mapMode)[introShot].durMs) nextShot();
                break;
            case READY:
                if (now - phaseStartMs >= READY_MS) {
                    if (host != null) host.calibrateLight(false);
                    enter(Phase.PLAYING);
                }
                break;
            case PLAYING:
            case ESCAPE:
                if (centerDownMs >= 0 && now - centerDownMs >= LONG_PRESS_MS) { centerDownMs = -1; centerLong(); break; }
                if (mapMode) mapTick(dt); else playTick(dt);
                break;
            case ENDING:   // 장면 길이만큼 지나면 다음 장면, 마지막 장면이 끝나면 결과 화면
                if (now - endShotStartMs >= EndingScript.of(outcome)[endShot].durMs) nextEndShot();
                break;
            default: break;
        }
    }

    private void onPress(int id) {
        if (id > 0 && id < held.length) held[id] = true;
        switch (phase) {
            case TITLE: {
                int n = titleMenu().length;
                if (id == BTN_UP) menuIndex = (menuIndex + n - 1) % n;
                else if (id == BTN_DOWN) menuIndex = (menuIndex + 1) % n;
                else if (id == BTN_CENTER) {
                    String item = titleMenu()[menuIndex];
                    if (item.equals("SINGLE PLAY")) {
                        demo = false;
                        mapMode = map != null;   // 맵 좌표표가 없으면 금고만 버전
                        enter(Phase.DIFFICULTY); menuIndex = singleIndex(difficulty);
                    } else if (item.equals("MULTI PLAY")) {
                        // 관제실 대전 대기 화면: EASY 고정 (데모처럼 타이틀로 돌아오면 고르던 난이도로), 경비원 1명, 인트로 없음
                        demo = false; versus = true; mapMode = true;
                        difficultyBeforeVs = difficulty;
                        difficulty = Difficulty.EASY;
                        vsRoute = null; vsRouteGot = -1;   // 새 대전: 순찰 경로는 기본부터 (LOBBY에서 고친 것은 그 판에 씀)
                        vsResetGame();
                        enter(Phase.LOBBY);
                    } else if (item.equals("HOW TO PLAY")) { enter(Phase.HOW_TO); menuIndex = 0; }
                    else enterRecords();
                }
                break;
            }
            case LOBBY:   // 가운데: 관제사가 접속해 있으면 시작 (인트로 없이 READY), 왼쪽: 타이틀
                if (id == BTN_CENTER && vsLink == VsState.LINK_CONNECTED) newGame();
                else if (id == BTN_LEFT) enterTitle("MULTI PLAY");
                break;
            case HOW_TO: {   // 쪽 넘기기: 오른쪽·아래·가운데 = 다음 (마지막 쪽이면 타이틀), 왼쪽·위 = 앞 (첫 쪽이면 타이틀)
                int last = (map != null ? HOW_PAGES_MAP : HOW_PAGES_SAFE) - 1;
                if (id == BTN_RIGHT || id == BTN_DOWN || id == BTN_CENTER) { if (menuIndex < last) menuIndex++; else enterTitle("HOW TO PLAY"); }
                else if (id == BTN_LEFT || id == BTN_UP) { if (menuIndex > 0) menuIndex--; else enterTitle("HOW TO PLAY"); }
                break;
            }
            case RANKING: {   // 왼쪽·오른쪽(위·아래) = 기록 종류 탭, 가운데 = 타이틀
                int n = Leaderboard.CATS.length;
                if (id == BTN_RIGHT || id == BTN_DOWN) recordsTab = (recordsTab + 1) % n;
                else if (id == BTN_LEFT || id == BTN_UP) recordsTab = (recordsTab + n - 1) % n;
                else if (id == BTN_CENTER) enterTitle("RECORDS");
                break;
            }
            case DIFFICULTY: {   // SINGLE PLAY 메뉴
                String[] m = singleMenu(map != null);
                int n = m.length;
                if (id == BTN_UP) menuIndex = (menuIndex + n - 1) % n;
                else if (id == BTN_DOWN) menuIndex = (menuIndex + 1) % n;
                else if (id == BTN_LEFT) enterTitle("SINGLE PLAY");
                else if (id == BTN_CENTER) {
                    String item = m[Math.min(menuIndex, n - 1)];
                    if (item.equals("DEMO")) {
                        // 인트로로: EASY 고정 (끝나고 타이틀로 돌아오면 고르던 난이도로 되돌림)
                        demo = true; mapMode = true;
                        difficultyBeforeDemo = difficulty;
                        difficulty = Difficulty.EASY;
                        enter(Phase.INTRO);
                    } else { difficulty = item.equals("HIGH") ? Difficulty.HARD : Difficulty.EASY; enter(Phase.INTRO); }
                }
                break;
            }
            case INTRO:
                if (id == BTN_CENTER) nextShot();
                else if (id == BTN_DOWN) newGame();          // 건너뛰기
                else if (id == BTN_LEFT) {   // SINGLE PLAY 메뉴로 (데모면 고르던 난이도로 되돌리고 DEMO에)
                    if (demo) { demo = false; if (difficultyBeforeDemo != null) difficulty = difficultyBeforeDemo; enter(Phase.DIFFICULTY); menuIndex = 0; }
                    else { enter(Phase.DIFFICULTY); menuIndex = singleIndex(difficulty); }
                }
                break;
            case PLAYING:
            case ESCAPE:
                if (mapMode) { mapPress(id); break; }
                if (mode != Mode.SAFE) break;
                if (id == BTN_CENTER) centerDown();
                else if (dialLab) labPress(id);
                else if (id == BTN_LEFT) cancelDigit();
                break;
            case PAUSED:
                if (id == BTN_CENTER) resume();
                else if (id == BTN_DOWN) newGame();
                else if (id == BTN_LEFT) enterTitle();
                break;
            case ENDING:   // CENTER = 다음 장면, DOWN = 결과 화면으로. 시작 직후의 버튼은 무시 (탈출하며 누르던 버튼)
                if (now < endInputAtMs) break;   // 리드인 + 시작 직후
                if (id == BTN_CENTER) nextEndShot();
                else if (id == BTN_DOWN) endToResult();
                break;
            case RESULT:
                resultPress(id);
                break;
            default: break;
        }
    }

    /** 수정 드라이버면 뗄 때 짧게/길게를 가린다. 기존 드라이버는 눌림만 오므로 바로 짧게. */
    private void centerDown() {
        if (kernelButtons) centerDownMs = now; else centerShort();
    }

    /** 가운데 길게 = 한 화면 뒤로 (12/11, 기기의 뒤로 가기처럼): 금고·살펴보기·무전·키패드 → 맵. 맵(과 금고만 버전)에서는 일시정지. */
    private void centerLong() {
        if (mapMode && (mode == Mode.INSPECT || mode == Mode.RADIO || mode == Mode.SAFE || mode == Mode.KEYPAD)) leaveToMap();
        else pause();
    }

    private static boolean isDirection(int id) { return id == BTN_UP || id == BTN_RIGHT || id == BTN_DOWN || id == BTN_LEFT; }

    /** 수정 드라이버 맵 걷기에서 방향키를 누르거나 뗀 순간: 다음 틱을 기다리지 않고 방향·걷는 모습을 바로 바꾼다. */
    private void walkPose() {
        int dx = (held[BTN_RIGHT] ? 1 : 0) - (held[BTN_LEFT] ? 1 : 0);
        int dy = (held[BTN_DOWN] ? 1 : 0) - (held[BTN_UP] ? 1 : 0);
        moving = dx != 0 || dy != 0;
        if (moving) face(dx, dy);
    }

    private boolean heldWalk() { return mapMode && inPlay() && mode == Mode.MAP && kernelButtons; }

    private void onRelease(int id) {
        if (id > 0 && id < held.length) held[id] = false;
        if (isDirection(id) && heldWalk()) walkPose();   // 떼면 바로 멈춤 (다음 틱까지 걷는 모습이 남지 않게)
        if (id == BTN_CENTER && drillOn) { drillRelease(); return; }   // 드릴: 떼면 바로 뺌 (수정 버튼 드라이버)
        if (id != BTN_CENTER || centerDownMs < 0) return;
        long heldMs = now - centerDownMs;
        centerDownMs = -1;
        if (inPlay() && heldMs < LONG_PRESS_MS) centerShort();
    }

    /** 가운데 짧게: 모드마다 뜻이 다름 (§8.1). */
    private void centerShort() {
        if (!mapMode) { if (mode == Mode.SAFE) confirm(); return; }
        switch (mode) {
            case MAP: interact(); break;
            case INSPECT:
            case RADIO: leaveToMap(); break;
            case SAFE: if (dialing()) confirm(); break;   // 메인 금고의 DRILL·PICK은 누르는 순간 동작 (stagePress), BLOW는 가운데를 안 씀
            case KEYPAD: keypadKey(BTN_CENTER); break;
            default: break;
        }
    }

    private void onTouch(int kind) {
        if (kind == GameEvent.TOUCH_PAUSE) {
            if (inPlay()) pause();
            else if (phase == Phase.PAUSED) resume();
        } else if (kind == GameEvent.TOUCH_PRESENTATION && phase == Phase.TITLE) {
            presentation = !presentation;
        }
    }

    // =====================================================================
    // 금고 (§5.2, §5.5)
    // =====================================================================

    /** 금고 다이얼로 숫자를 찾는 중 (메인 금고는 DIAL 단계에서만). */
    private boolean dialing() { return inPlay() && mode == Mode.SAFE && stage() == SafeStage.DIAL; }

    /** 지금 금고의 단계: 맵 버전 메인 금고만 4단계, 나머지는 늘 DIAL. */
    private SafeStage stage() { return mapMode && lockIndex == 2 ? mainStage : SafeStage.DIAL; }

    /** 메인 금고 화면에서 DIAL 앞 단계(DRILL·BLOW·PICK)를 하는 중. */
    private boolean staging() { return mapMode && inPlay() && mode == Mode.SAFE && lockIndex == 2 && mainStage != SafeStage.DIAL; }

    private void onDial(int value, float speed) {
        dialValue = value; dialSpeed = speed; lastDialMs = now;
        if (speed > VibTuning.fastSpeed()) lastFastMs = now;   // 막 돌리는 중: 거리를 숨김 (feelHidden)
        if (drillOn) updateVib();   // 드릴 강도가 구간을 넘나들면 진동 패턴·스텝모터 속도가 바로 바뀜
        if (mapMode && inPlay() && (mode == Mode.SAFE || mode == Mode.RADIO) && speed > NOISE_SPEED
                && now - lastDialNoiseMs >= DIAL_NOISE_COOLDOWN_MS) {
            lastDialNoiseMs = now;
            noise(room, focus != null ? focus.cx() : px, focus != null ? focus.cy() : py, DIAL_NOISE_PX);
        }
        if (!dialing()) return;
        // 금고만 버전: 빠른 회전 1번 = 순찰 당김 1번. 맵 버전 소음과 같이 DIAL_NOISE_COOLDOWN_MS마다 최대 1번 (#31)
        if (!mapMode && !dialLab && speed > NOISE_SPEED && now - lastDialNoiseMs >= DIAL_NOISE_COOLDOWN_MS) {
            lastDialNoiseMs = now;
            guard.pull();
        }
        if (watchingNow()) {
            if (canViolate()) violate(CAUGHT_MOVE_PENALTY);
            return;   // 감시 중에는 진동 정지
        }
        // 세기를 먼저 바꾸고 틱을 보낸다: 커널 드라이버는 SET_DUTY가 진행 중인 패턴(틱)을 취소하고,
        // 패턴이 끝나면 마지막 SET_DUTY 세기로 돌아간다 (§7.1).
        updateVib();
        // 대전 진동 교란 중: 칸 틱은 그대로 오되 길이는 거리와 상관없이 늘 가장 짧은 틱
        // 빨리 돌리는 중(과 그 뒤 잠깐): 거리와 상관없이 far 밖 틱 → 진동·소리로 정답 근처를 훑어 찾지 못함 (12/17)
        int p = profile().ordinal();
        out.send(jamVib() ? OutputCmd.vibTick(VibTuning.baseTickMs(), VibTuning.tickDuty())
                : feelHidden() ? VibTuning.dialTickZone(p, 0) : VibTuning.dialTick(p, distance()));
    }

    private void confirm() {
        Lock l = locks[lockIndex];
        if (dialValue == l.code[digitIndex]) {
            l.entered[digitIndex] = dialValue;
            digitIndex++;
            if (digitIndex >= l.code.length) { openLock(); return; }
            out.send(OutputCmd.sound(Sound.OK));
            updateVib();
        } else {
            suspicion = clamp(suspicion + WRONG_PENALTY);
            stats.wrongCount++;
            out.send(OutputCmd.sound(Sound.FAIL));
        }
    }

    private void cancelDigit() {
        if (digitIndex == 0) return;
        digitIndex--;
        locks[lockIndex].entered[digitIndex] = -1;
        suspicion = clamp(suspicion + CANCEL_PENALTY);
        updateVib();
    }


    private void onBreath() {
        breathReadyAtMs = now + BREATH_REARM_MS;   // 센서가 다시 감지할 수 있을 때까지 (화면·LCD 안내용 추정)
        if (mapMode) {
            // 메인 금고 BLOW 단계: 구멍을 덮은 쇳가루를 날림
            if (staging() && mainStage == SafeStage.BLOW) { clearChips(); return; }
            // 맵 버전: 먼지 물건 확대 화면에서만 (§5.8)
            if (inPlay() && mode == Mode.INSPECT && focus != null && "inspect_dust".equals(focus.kind) && !revealed.contains(focus.id)) {
                dustStartMs = now;
                reveal(focus);
            }
            return;
        }
        // 금고만 버전 입김 힌트: 지금 숫자의 십의 자리 (금고당 1회)
        if (!dialing()) return;
        Lock l = locks[lockIndex];
        if (l.tensHintUsed) return;
        l.tensHintUsed = true;
        stats.hintCount++;
        hintText = (l.code[digitIndex] / 10) + "x";
        hintUntilMs = now + HINT_SHOW_MS;
        out.send(OutputCmd.sound(Sound.OK));
    }

    private void openLock() {
        locks[lockIndex].opened = true;
        stats.safesOpened++;
        mode = Mode.OPENING;
        modeStartMs = now;
        stepReturned = false;
        hintText = null;
        updateVib();
        out.send(OutputCmd.sound(Sound.OPEN));
        if (mapMode && lockIndex == 2) {
            // 메인 금고: 긴 연출 (빗장 → 휠 → 문 → 장부 → 경보). 스텝모터 한 바퀴는 문이 열리는 박자에 (mapTick, §5.11)
            openDoorSent = false;
            stepReturned = true;
            out.send(VibTuning.openBolt());
        } else {
            out.send(OutputCmd.step(OPEN_STEPS, STEP_INTERVAL_MS));
        }
    }

    /** 지금 열리는 것이 메인 금고 (긴 OPENING). */
    private boolean mainOpening() { return mapMode && mode == Mode.OPENING && lockIndex == 2; }

    /** 메인 금고가 열릴 때 스텝모터 한 바퀴. 건너뛰면 빠르게라도 돌린다. */
    private void sendOpenTurn(int intervalMs) {
        if (openDoorSent) return;
        openDoorSent = true;
        out.send(OutputCmd.step(ESCAPE_OPEN_STEPS, intervalMs));
    }

    private void violate(int penalty) {
        if (mapMode) { for (int i = 0; i < guardCount; i++) if (guards[i].watching()) guards[i].markViolated(); }
        else guard.markViolated();
        stats.caughtCount++;
        suspicion = clamp(suspicion + penalty);
        out.send(OutputCmd.sound(Sound.WARN));
    }

    /** 감시 중 (금고만: CycleGuard 4단계 / 맵: 금고·키패드 앞에서 경비원 시야 안). */
    private boolean watchingNow() {
        if (!mapMode) return guard.watching();
        if (mode != Mode.SAFE && mode != Mode.KEYPAD) return false;
        for (int i = 0; i < guardCount; i++) if (guards[i].watching()) return true;
        return false;
    }

    private boolean canViolate() {
        if (!mapMode) return guard.canViolate();
        if (mode != Mode.SAFE && mode != Mode.KEYPAD) return false;
        for (int i = 0; i < guardCount; i++) if (guards[i].canViolate(now)) return true;
        return false;
    }

    private VibProfile profile() { return locks[lockIndex].profile; }

    private int distance() { return Math.abs(dialValue - locks[lockIndex].code[digitIndex]); }

    /** 다이얼을 VibTuning.fastSpeed()보다 빨리 돌리는 중이거나 그 뒤 settleMs가 안 지남: 진동이 거리를 알려 주지 않는다 (12/17). */
    private boolean feelHidden() { return now - lastFastMs < VibTuning.settleMs(); }
    private long lastFastMs = -1000000;
    private boolean lastFeelHidden;

    /** 매 틱: 숨김이 풀리거나 걸리는 순간 연속 진동(P1~P3)을 다시 맞춘다. */
    private void feelTick() {
        boolean h = feelHidden();
        if (h != lastFeelHidden) { lastFeelHidden = h; if (dialing()) updateVib(); }
    }

    /**
     * 상태성 진동과 드릴 스텝모터를 지금 상태에 맞춘다 (값이 바뀔 때만 명령을 보냄).
     * 드릴이 도는 중이면 해머 패턴 + 연속 회전, 아니면 다이얼의 연속 진동 세기 (금고를 돌리는 중이 아니거나 감시 중이면 0).
     */
    private void updateVib() {
        boolean on = drillOn && staging() && mainStage == SafeStage.DRILL;
        int band = drillBand();
        int iv = !on ? 0 : drillThrough ? DRILL_STEP_FREE_MS : band < 0 ? DRILL_STEP_IDLE_MS : band == 0 ? DRILL_STEP_LOAD_MS : DRILL_STEP_OVER_MS;
        if (iv != lastStepIv) {
            out.send(iv == 0 ? OutputCmd.stepStop() : OutputCmd.stepRun(iv, 1));
            lastStepIv = iv;
        }
        if (jamVib()) {   // 대전 진동 교란 (금고 화면, 어느 단계든): 거리·구간과 상관없는 엉터리 진동. 스텝모터는 그대로
            if (now >= vsJamVibMs) { vsJamVibMs = now + VS_JAM_VIB_MS; out.send(jamNoise()); }
            lastPat = -2; lastDuty = -1;   // 교란이 끝나면 지금 상태의 진동을 다시 보냄
            return;
        }
        int pat = !on ? -1 : drillThrough ? VibTuning.DRILL_FREE : band < 0 ? VibTuning.DRILL_UNDER : band == 0 ? VibTuning.DRILL_IN : VibTuning.DRILL_OVER;
        if (pat != lastPat) {
            lastPat = pat;
            if (pat >= 0) { out.send(VibTuning.drill(pat)); return; }
            out.send(OutputCmd.vibStop());   // 패턴은 다른 진동 명령이 올 때까지 계속되므로 끝낼 때 꼭 멈춤
            lastDuty = 0;
        }
        if (pat >= 0) return;
        int duty = dialing() && !watchingNow() && !feelHidden() ? profile().duty(distance()) : 0;
        if (duty != lastDuty) {
            out.send(duty == 0 ? OutputCmd.vibStop() : OutputCmd.vibLevel(duty));
            lastDuty = duty;
        }
    }

    /** 진동 수치(VibTuning)가 바뀜 (조정 파일을 다시 읽음): 지금 나고 있는 진동을 새 값으로 다시 보낸다. 엔진 스레드에서만. */
    public void vibTuningChanged() {
        lastDuty = -1;
        lastPat = -2;
        updateVib();
    }

    // =====================================================================
    // 메인 금고 4단계: DRILL → BLOW → PICK → DIAL (docs/upgrade.md §3)
    // =====================================================================

    /** { EASY, HARD } 배열의 칸. */
    private int di() { return difficulty.ordinal(); }

    private float drillPressure() { return dialValue / (float) DIAL_MAX; }

    /** 적정 구간의 가운데: 모든 난이도에서 드릴을 돌린 시간(drillRunMs)에 따라 떠다닌다. 놓으면 멈춤. 두 물결의 합 (시드 위상). */
    private float drillZoneCenter() {
        double w = 2 * Math.PI * drillRunMs / drillPeriodMs;
        return drillZoneC + drillSwing * (float) (0.65 * Math.sin(w + drillPhaseA) + 0.35 * Math.sin(w / 0.61 + drillPhaseB));
    }

    /** 과열 잠금 중 (드릴이 안 돎). */
    private boolean drillLocked() { return drillLockUntilMs >= 0; }

    private int drillLockMs() { return demo ? DEMO_DRILL_LOCK_MS : DRILL_LOCK_MS[di()]; }

    /** 강도가 구간보다 낮음 -1 / 안 0 / 높음 +1. */
    private int drillBand() {
        float p = drillPressure(), c = drillZoneCenter();
        return p < c - drillZoneW / 2 ? -1 : p > c + drillZoneW / 2 ? 1 : 0;
    }

    private int drillReactMs() { return demo ? DEMO_DRILL_REACT_MS : DRILL_REACT_MS[di()]; }

    private void enterStage(SafeStage st) {
        mainStage = st;
        stageStartMs = now;
        if (st == SafeStage.BLOW) { brushCount = 0; lastBrushBtn = 0; chipsClearMs = -1; }
        updateVib();
    }

    /** 메인 금고 DRILL·BLOW·PICK 단계의 버튼. DRILL·PICK의 가운데는 누르는 순간 동작한다 (길게 눌러 일시정지 없음, 화면 터치로). */
    private void stagePress(int id) {
        if (id == BTN_DOWN) { leaveToMap(); return; }
        switch (mainStage) {
            case DRILL:
                if (id != BTN_CENTER) break;
                // 수정 버튼 드라이버: 누르고 있는 동안 (떼면 onRelease). 기존 드라이버는 뗌이 안 오므로 누를 때마다 켬/끔
                if (drillOn && !kernelButtons) drillRelease();
                else if (!drillLocked()) drillOn = true;   // 과열 잠금 중에는 안 돎
                updateVib();
                break;
            case BLOW:
                if (id == BTN_CENTER) centerDown();   // 이 단계는 가운데를 안 쓰므로 길게 눌러 일시정지 그대로
                else if (id == BTN_LEFT || id == BTN_RIGHT) brush(id);
                break;
            case PICK:
                if (id == BTN_CENTER) pickAttempt();
                break;
            default: break;
        }
    }

    /** 방아쇠를 놓음 (버튼을 뗌, 토글로 끔, 금고 화면을 나감, 일시정지). 관통한 뒤 제때 놓았으면 다음 단계. */
    private void drillRelease() {
        if (!drillOn) return;
        drillOn = false;
        if (drillThrough) {
            if (now - drillThroughMs <= drillReactMs()) {
                drillThrough = false;
                enterStage(SafeStage.BLOW);
                return;
            }
            breakGlass();   // 늦게 놓음 (틱보다 뗌 이벤트가 먼저 온 경우)
        }
        updateVib();
    }

    /** DRILL 단계의 매 틱 (금고 화면에 있을 때). 감시 중에 돌리면 위반이고 진행하지 않는다. */
    private void drillTick(float s, long dt) {
        int band = drillBand();
        // 열: 구간 초과면 빨리, 구간 안이면 그 1/3로 오르고, 놓았거나 헛돌거나 약하면 식는다
        if (!drillOn || drillThrough || band < 0) drillHeat = Math.max(0, drillHeat - dt / (float) DRILL_HEAT_DOWN_MS);
        if (drillLocked() && now >= drillLockUntilMs && drillHeat <= DRILL_UNLOCK_HEAT) drillLockUntilMs = -1;
        if (!drillOn) return;
        if (drillThrough) {   // 날이 헛도는 중: 놓지 않으면 보호 유리를 민다
            if (now - drillThroughMs > drillReactMs()) breakGlass();
            return;
        }
        if (watchingNow()) {
            if (canViolate()) violate(CAUGHT_MOVE_PENALTY);
            return;
        }
        drillRunMs += dt;
        float rate = 1f / (demo ? DEMO_DRILL_TIME_MS : DRILL_TIME_MS[di()]);
        if (drillProgress >= DRILL_BLUR_FROM) rate *= drillRate;   // 흐려진 뒤로는 시도마다 다른 빠르기: 관통 시점을 외울 수 없음
        if (band == 0) {
            drillProgress += dt * rate;
            drillHeat = Math.min(1, drillHeat + dt * DRILL_HEAT_IN_RATE / DRILL_HEAT_UP_MS);
        } else if (band > 0) {
            drillProgress += dt * rate * DRILL_OVER_RATE;
            drillHeat = Math.min(1, drillHeat + dt / (float) DRILL_HEAT_UP_MS);
            suspicion = clamp(suspicion + DRILL_OVER_SUS * s);
            if (now - lastDialNoiseMs >= DIAL_NOISE_COOLDOWN_MS) {
                lastDialNoiseMs = now;
                noise(room, focus != null ? focus.cx() : px, focus != null ? focus.cy() : py, DIAL_NOISE_PX);
                out.send(OutputCmd.sound(Sound.GRIND));
            }
        }
        if (drillProgress >= 1f) {   // 관통: 스텝모터 급가속 + 진동 패턴 급변 (updateVib). 이제 놓아야 함
            drillProgress = 1f;
            drillThrough = true;
            drillThroughMs = now;
            return;
        }
        if (drillHeat >= 1f) overheat();
    }

    /** 과열: 드릴이 꺼지고 DRILL_LOCK_MS 동안 (그리고 열이 DRILL_UNLOCK_HEAT 아래로 식을 때까지) 다시 안 돎. */
    private void overheat() {
        drillOn = false;
        drillLockUntilMs = now + drillLockMs();
        updateVib();                            // 드릴 진동·스텝모터를 먼저 멈추고
        out.send(VibTuning.drillOverheat());    // 짧게 한 번
        out.send(OutputCmd.sound(Sound.GRIND));
    }

    /** 보호 유리 파손: 의심도·큰 소음, 진행도를 되돌리고 다시 뚫음. 난이도에 따라 n번째면 바로 잡힘. */
    private void breakGlass() {
        glassBreaks++;
        drillOn = false; drillThrough = false;
        drillProgress = DRILL_RETRY_PROGRESS;
        drillRate = nextDrillRate();
        updateVib();                           // 드릴 진동·스텝모터를 먼저 멈추고
        out.send(VibTuning.glass());           // 그 위에 파손 진동
        out.send(OutputCmd.sound(Sound.GLASS));
        suspicion = clamp(suspicion + GLASS_PENALTY);
        if (suspicion > stats.maxSuspicion) stats.maxSuspicion = suspicion;
        noise(room, focus != null ? focus.cx() : px, focus != null ? focus.cy() : py, GLASS_NOISE_PX);
        int limit = demo ? 0 : GLASS_CAUGHT_AT[di()];
        if (limit > 0 && glassBreaks >= limit && phase == Phase.PLAYING) finish(Outcome.CAUGHT);
    }

    private float nextDrillRate() { return DRILL_RATE_MIN + drillRnd.nextFloat() * (DRILL_RATE_MAX - DRILL_RATE_MIN); }

    /** BLOW: 쇳가루가 걷히기 시작 (입김, 다 쓸어 냄, 데모의 자동). BLOW_CLEAR_MS 뒤 PICK. */
    private void clearChips() {
        if (chipsClearMs >= 0) return;
        chipsClearMs = now;
        out.send(OutputCmd.sound(Sound.SWEEP));
    }

    /** BLOW의 느린 대안: LEFT와 RIGHT를 번갈아 누를 때마다 한 번 쓸림 (같은 버튼 연타는 안 셈). */
    private void brush(int id) {
        if (chipsClearMs >= 0 || id == lastBrushBtn) return;
        lastBrushBtn = id;
        brushCount++;
        suspicion = clamp(suspicion + BLOW_BRUSH_SUS);
        out.send(VibTuning.brushTick());
        if (now - lastDialNoiseMs >= DIAL_NOISE_COOLDOWN_MS) {
            lastDialNoiseMs = now;
            noise(room, focus != null ? focus.cx() : px, focus != null ? focus.cy() : py, BLOW_BRUSH_NOISE_PX);
        }
        if (brushCount >= BLOW_BRUSH_PRESSES) clearChips();
    }

    /** 구멍을 덮은 쇳가루 1 → 0: 뚫는 동안 쌓이고(진행도), BLOW에서 쓸어 낸 만큼 줄고, 걷히기 시작하면 BLOW_CLEAR_MS 동안 사라진다. */
    private float chipsAlpha() {
        if (mainStage == SafeStage.DRILL) return drillProgress;
        if (mainStage != SafeStage.BLOW) return 0;
        float a = Math.max(0, 1 - brushCount / (float) BLOW_BRUSH_PRESSES);
        if (chipsClearMs >= 0) a *= Math.max(0, 1 - (now - chipsClearMs) / (float) BLOW_CLEAR_MS);
        return a;
    }

    /** PICK: 텐션 렌치로 실린더를 돌려 본다. 정답 각도면 철사가 고정되고, 아니면 가까울수록 많이 돌다 멈춘다. */
    private void pickAttempt() {
        if (relockOpen || wireIndex >= pickAngles.length) return;
        if (pickAttemptAtMs >= 0 && now - pickAttemptAtMs < PICK_ATTEMPT_MS) return;
        if (watchingNow()) {   // 감시 중 시도는 위반 (다이얼·드릴과 같음)
            if (canViolate()) violate(CAUGHT_MOVE_PENALTY);
            return;
        }
        pickAttempts++;
        pickAttemptAtMs = now;
        int d = Math.abs(dialValue - pickAngles[wireIndex]);
        if (d > PICK_TOL[di()]) {
            // 빗나감: 진동은 없다 (DIAL의 틱과 겹치지 않게). 가까울수록 높은 '팅'과 스텝모터가 더 많이 돎, 화면 막대
            pickTurn = Math.max(PICK_TURN_MIN, Math.min(PICK_TURN_MAX, 1 - d / (float) PICK_RANGE));
            out.send(OutputCmd.tone(pickNote(pickTurn), PICK_TONE_MS));
            out.send(OutputCmd.step(pickSteps(pickTurn), STEP_INTERVAL_MS));
            suspicion = clamp(suspicion + PICK_MISS_SUS[di()]);
            int keep = PICK_HISTORY[di()];
            if (keep > 0) {   // 지난 시도 (새 배열: 스냅샷이 그대로 들고 감. 시도마다 한 번, 프레임마다가 아님)
                int n = Math.min(keep, pickHistAngles.length + 1), drop = pickHistAngles.length + 1 - n;
                int[] ha = new int[n];
                float[] ht = new float[n];
                System.arraycopy(pickHistAngles, drop, ha, 0, n - 1);
                System.arraycopy(pickHistTurn, drop, ht, 0, n - 1);
                ha[n - 1] = dialValue; ht[n - 1] = pickTurn;
                pickHistAngles = ha; pickHistTurn = ht;
            }
            return;
        }
        pickTurn = 1;
        pickHistAngles = NO_HIST; pickHistTurn = NO_WIRES;   // 고정되면 이 철사의 기록은 지움
        float[] w = new float[wireIndex + 1];   // 철사는 돌려 놓은 그 각도에 남는다
        System.arraycopy(wireAngles, 0, w, 0, wireIndex);
        w[wireIndex] = dialValue;
        wireAngles = w;
        wireIndex++;
        out.send(VibTuning.pickSet());   // 진동은 고정되는 순간 한 번뿐
        if (wireIndex < pickAngles.length) {
            out.send(OutputCmd.sound(Sound.SET));
            out.send(OutputCmd.step(PICK_STEP_MAX, STEP_INTERVAL_MS));
            return;
        }
        relockOpen = true;   // 마지막 철사: 보조 걸쇠가 풀림 → PICK_DONE_MS 뒤 DIAL
        relockAtMs = now;
        out.send(VibTuning.pickRelease());
        out.send(OutputCmd.sound(Sound.RELOCK));
        out.send(OutputCmd.step(PICK_RELEASE_STEPS, STEP_INTERVAL_MS));
    }

    /** PICK: 가까운 정도(pickTurn 0..1)의 음 번호 (스피커 철사 소리 높이). 가까울수록 높다. */
    static int pickNote(float turn) {
        float k = turn < 0 ? 0 : turn > 1 ? 1 : turn;
        return PICK_TONE_LO + Math.round((PICK_TONE_HI - PICK_TONE_LO) * k);
    }

    /** PICK: 가까운 정도(pickTurn 0..1)만큼 스텝모터를 돌릴 스텝 수 (화면의 실린더도 같은 비율로 돎). */
    static int pickSteps(float turn) {
        float k = turn < 0 ? 0 : turn > 1 ? 1 : turn;
        return PICK_STEP_MIN + Math.round((PICK_STEP_MAX - PICK_STEP_MIN) * k);
    }

    /** 메인 금고 화면의 매 틱 (경비원을 움직인 뒤). */
    private void stageTick(float s, long dt) {
        switch (mainStage) {
            case DRILL: drillTick(s, dt); break;
            case BLOW:
                // 데모: 입김 센서가 반응하지 않아도 잠시 보고 있으면 걷힘 (발표가 막히지 않게)
                if (demo && chipsClearMs < 0 && now - stageStartMs >= DEMO_BREATH_AUTO_MS) clearChips();
                if (chipsClearMs >= 0 && now - chipsClearMs >= BLOW_CLEAR_MS) enterStage(SafeStage.PICK);
                break;
            case PICK:
                if (relockOpen && now - relockAtMs >= PICK_DONE_MS) enterStage(SafeStage.DIAL);
                break;
            default: break;
        }
        updateVib();
    }

    // =====================================================================
    // 금고만 버전 매 TICK (§5.3.1, §5.4)
    // =====================================================================

    private void playTick(long dt) {
        if (mode == Mode.OPENING) {   // 타이머와 경비원 멈춤
            long t = now - modeStartMs;
            if (!stepReturned && t >= 1000) { out.send(OutputCmd.step(-OPEN_STEPS, STEP_INTERVAL_MS)); stepReturned = true; }
            if (t >= OPENING_MS) nextLock();
            return;
        }
        stats.playMs += dt;
        if (dialLab) {   // 다이얼 시험 모드: 시간·경비원·의심도 없음
            if (hintText != null && now >= hintUntilMs) hintText = null;
            return;
        }
        timeLeftMs -= dt;

        int level = guard.tick(dt);
        if (level == 1) out.send(OutputCmd.sound(Sound.STEP));
        if (level >= 0) updateVib();   // 감시 시작·끝에서 진동 정지·재개
        if (guard.canViolate() && !lightCovered) violate(CAUGHT_LIGHT_PENALTY);

        float s = dt / 1000f;
        if (dialSpeed > NOISE_SPEED) suspicion += (dialSpeed - NOISE_SPEED) * NOISE_GAIN * s;
        else if (guard.level() == 0) suspicion -= SUSPICION_DECAY * s;
        suspicion = clamp(suspicion);
        if (suspicion > stats.maxSuspicion) stats.maxSuspicion = suspicion;

        if (hintText != null && now >= hintUntilMs) hintText = null;

        if (suspicion >= 100) finish(Outcome.CAUGHT);
        else if (timeLeftMs <= 0) { timeLeftMs = 0; finish(Outcome.TIMEOUT); }
    }

    private void nextLock() {
        if (lockIndex + 1 >= locks.length) { finish(Outcome.CLEAR); return; }
        lockIndex++;
        digitIndex = 0;
        mode = Mode.SAFE;
        modeStartMs = now;
        updateVib();
    }

    // =====================================================================
    // 맵 버전 (§5.7~§5.12)
    // =====================================================================

    private void mapPress(int id) {
        switch (mode) {
            case MAP:
                if (id == BTN_CENTER) centerDown();
                else if (!kernelButtons) stepMove(id);   // 기존 드라이버: 누를 때마다 STEP_PX
                else if (isDirection(id)) {               // 수정 드라이버: 누르고 있는 동안만 걷기 (moveHeld). 방향은 바로 바꿈
                    if (!moving) walkFromMs = now;
                    walkPose();
                }
                break;
            case INSPECT:
            case RADIO:
                if (id == BTN_CENTER) centerDown();
                break;
            case SAFE:
                if (staging()) { stagePress(id); break; }
                if (id == BTN_CENTER) centerDown();
                else if (id == BTN_LEFT) cancelDigit();
                else if (id == BTN_DOWN) leaveToMap();
                break;
            case KEYPAD:
                if (id == BTN_CENTER) centerDown(); else keypadKey(id);
                break;
            case OPENING:   // 메인 금고의 긴 연출은 조금 본 뒤 가운데로 건너뜀
                if (id == BTN_CENTER && mainOpening() && now - modeStartMs >= MAIN_OPEN_SKIP_MS) {
                    sendOpenTurn(STEP_INTERVAL_MS);
                    afterOpen();
                }
                break;
            default: break;
        }
    }

    private void mapTick(long dt) {
        if (mode == Mode.OPENING) {   // 타이머와 경비원 멈춤
            long t = now - modeStartMs;
            if (mainOpening()) {   // 빗장 → 휠 → 문(스텝모터 한 바퀴) → 장부 → 경보 (MAIN_OPEN_*_MS)
                if (!openDoorSent && t >= MAIN_OPEN_DOOR_MS) { sendOpenTurn(MAIN_OPEN_STEP_MS); out.send(VibTuning.openDoor()); }
                if (t >= MAIN_OPENING_MS) afterOpen();
                return;
            }
            if (!stepReturned && t >= 1000) { out.send(OutputCmd.step(-OPEN_STEPS, STEP_INTERVAL_MS)); stepReturned = true; }
            if (t >= OPENING_MS) afterOpen();
            return;
        }
        float s = dt / 1000f;
        stats.playMs += dt;
        if (phase == Phase.ESCAPE) escapeLeftMs -= dt; else timeLeftMs -= dt;

        if (mode == Mode.MAP && kernelButtons) moveHeld(s);
        else if (now >= walkUntilMs) moving = false;
        if (!inPlay()) return;   // 출구에 닿아 끝남

        fillView();
        int before = mapLevel;
        // 경비원이 여럿이면 가장 가까운 단계, 누구든 보면 seen, 누구든 빛을 알아채면 lightNoticed
        mapLevel = 0; seen = false; lightNoticed = false;
        float nearest = Float.MAX_VALUE;
        for (int i = 0; i < guardCount; i++) {
            MapGuard g = guards[i];
            g.tick(now, s, view);
            mapLevel = Math.max(mapLevel, g.ledLevel(view));
            seen |= g.seeing();
            lightNoticed |= g.lightSeen();
            nearest = Math.min(nearest, g.distanceTo(view));
        }
        if (versus) vsPunch();
        if (before == 0 && mapLevel > 0) out.send(OutputCmd.sound(Sound.STEP));
        updateVib();   // 감시 시작·끝에서 진동 정지·재개 (같은 값이면 안 보냄)
        if (canViolate() && !lightCovered) violate(CAUGHT_LIGHT_PENALTY);

        if (phase == Phase.PLAYING) {   // 탈출 중에는 의심도를 갱신하지 않음 (§5.11)
            boolean dialMode = mode == Mode.SAFE || mode == Mode.RADIO;
            if (dialMode && dialSpeed > NOISE_SPEED) suspicion += (dialSpeed - NOISE_SPEED) * NOISE_GAIN * s;
            else if (mapLevel == 0 && !seen && !lightNoticed) suspicion -= SUSPICION_DECAY * s;
            if (seen) suspicion += SEEN_GAIN * s;
            else if (lightNoticed) suspicion += LIGHT_GAIN * s;   // 빛만 들킴: 천천히 (§5.3.2)
            suspicion = clamp(suspicion);
            if (staging()) stageTick(s, dt);   // 메인 금고 DRILL·BLOW·PICK (유리 파손으로 판이 끝날 수 있음)
            if (suspicion > stats.maxSuspicion) stats.maxSuspicion = suspicion;
        }

        if (mode == Mode.RADIO) radioTick();
        if (mode == Mode.KEYPAD && now - keypadLastMs >= (demo ? DEMO_KEYPAD_IDLE_MS : KEYPAD_IDLE_MS)) leaveToMap();
        for (int i = noises.size() - 1; i >= 0; i--) if (now - noises.get(i).t > NOISE_SHOW_MS) noises.remove(i);

        if (phase == Phase.ESCAPE && nearest < CATCH_PX) finish(Outcome.CAUGHT);
        else if (phase == Phase.PLAYING && suspicion >= 100) finish(Outcome.CAUGHT);
        else if (phase == Phase.ESCAPE && escapeLeftMs <= 0) { escapeLeftMs = 0; finish(Outcome.TIMEOUT); }
        else if (phase == Phase.PLAYING && timeLeftMs <= 0) { timeLeftMs = 0; finish(Outcome.TIMEOUT); }
    }

    private void fillView() {
        view.room = room; view.x = px; view.y = py;
        view.lightOn = !lightCovered; view.keypadOpen = keypadOpen; view.escape = phase == Phase.ESCAPE;
        view.facing = facing;
    }

    private NavGrid grid(String r) {
        NavGrid g = grids.get(r);
        if (g == null) { g = new NavGrid(map.in(r), keypadOpen); grids.put(r, g); }
        return g;
    }

    /** 수정 드라이버: 누르고 있는 방향으로 걷기 (§5.7). */
    private void moveHeld(float s) {
        int dx = (held[BTN_RIGHT] ? 1 : 0) - (held[BTN_LEFT] ? 1 : 0);
        int dy = (held[BTN_DOWN] ? 1 : 0) - (held[BTN_UP] ? 1 : 0);
        moving = dx != 0 || dy != 0;
        if (!moving) return;
        s = Math.min(s, Math.max(0, now - walkFromMs) / 1000f);   // 누르기 전의 틱 시간만큼은 걷지 않음
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        face(dx, dy);
        movePlayer(dx / len * PLAYER_SPEED * s, dy / len * PLAYER_SPEED * VERTICAL_SCALE * s);
    }

    /** 기존 드라이버: 한 번 누를 때 STEP_PX (뗌 이벤트가 없어서). */
    private void stepMove(int id) {
        int dx = id == BTN_RIGHT ? 1 : id == BTN_LEFT ? -1 : 0, dy = id == BTN_DOWN ? 1 : id == BTN_UP ? -1 : 0;
        if (dx == 0 && dy == 0) return;
        face(dx, dy);
        moving = true;
        walkUntilMs = now + 250;
        for (int i = 0; i < 4 && mode == Mode.MAP && inPlay(); i++)
            movePlayer(dx * STEP_PX / 4f, dy * STEP_PX * VERTICAL_SCALE / 4f);
    }

    private void face(int dx, int dy) {
        if (dx != 0 && dy != 0) {   // 대각선이면 지금 보는 쪽이 둘 중 하나면 유지
            boolean ok = (dx < 0 && facing == 1) || (dx > 0 && facing == 2) || (dy < 0 && facing == 3) || (dy > 0 && facing == 0);
            if (ok) return;
        }
        facing = dx < 0 ? 1 : dx > 0 ? 2 : dy < 0 ? 3 : 0;
    }

    /** x, y 따로 움직여 벽을 따라 미끄러짐. 막히면 부딪힘 소음 (12/17부터 손전등이 켜져 있어도). */
    private void movePlayer(float dx, float dy) {
        NavGrid g = grid(room);
        boolean blocked = false;
        if (dx != 0) { float m = slide(g, dx, true); if (m != dx) blocked = true; px += m; }
        if (dy != 0) { float m = slide(g, dy, false); if (m != dy) blocked = true; py += m; }
        if (blocked && now - lastBumpMs >= BUMP_COOLDOWN_MS) {
            lastBumpMs = now;
            noise(room, px, py, BUMP_NOISE_PX);
        }
        checkDoors();
    }

    /** 갈 수 있는 만큼 (절반씩 줄여 가며). */
    private float slide(NavGrid g, float d, boolean xAxis) {
        for (int i = 0; i < 4; i++) {
            if (xAxis ? g.free(px + d, py) : g.free(px, py + d)) return d;
            d /= 2;
        }
        return 0;
    }

    private boolean touches(MapData.Obj o) {
        return o.overlaps(px - PLAYER_FOOT_W / 2f, py - PLAYER_FOOT_H / 2f, px + PLAYER_FOOT_W / 2f, py + PLAYER_FOOT_H / 2f);
    }

    private void checkDoors() {
        for (MapData.Obj o : map.in(room)) {
            boolean door = "door".equals(o.kind) || ("keypad_door".equals(o.kind) && keypadOpen);
            if (door && touches(o)) {
                MapData.Obj a = map.arrival(o);
                room = map.targetRoom(o);
                if (a != null) { px = a.x; py = a.y; }
                doorFadeMs = now;
                return;
            }
            if ("exit".equals(o.kind) && phase == Phase.ESCAPE && touches(o)) {
                stats.escaped = true;
                finish(Outcome.CLEAR);
                return;
            }
        }
    }

    private void noise(String r, float x, float y, int radius) {
        float bx = x, by = y;
        if (versus) {   // 관제사에게는 VS_NOISE_BLUR_PX 원 안의 아무 자리 (원 안에 고르게, 방 그림 밖으로는 안 나감)
            double a = vsRnd.nextDouble() * 2 * Math.PI, d = VS_NOISE_BLUR_PX * Math.sqrt(vsRnd.nextDouble());
            bx = Math.max(0, Math.min(NavGrid.W, x + (float) (Math.cos(a) * d)));
            by = Math.max(0, Math.min(NavGrid.H, y + (float) (Math.sin(a) * d)));
        }
        noises.add(new Noise(r, x, y, radius, now, bx, by));   // 데모 경비원도 보통 판처럼 소리를 들으러 온다 (12/09, 조용하면 대본대로)
        for (int i = 0; i < guardCount; i++) guards[i].onNoise(r, x, y, radius, now);
    }

    /** INTERACT_PX 안의 가장 가까운 조사 물건·금고·키패드 문 (§5.7). */
    private MapData.Obj nearestInteractable() {
        if (phase != Phase.PLAYING) return null;
        MapData.Obj best = null;
        float bd = INTERACT_PX;
        for (MapData.Obj o : map.in(room)) {
            if (!interactable(o)) continue;
            float d = o.dist(px, py);
            if (d <= bd) { bd = d; best = o; }
        }
        return best;
    }

    private boolean interactable(MapData.Obj o) {
        String k = o.kind;
        if (k.equals("inspect_dust") || k.equals("inspect_clean")) return true;
        if (k.equals("safe_small")) return !locks[0].opened;
        if (k.equals("safe_main")) return !locks[2].opened;
        if (k.equals("keypad_door")) return !keypadOpen;
        return false;
    }

    private void interact() {
        MapData.Obj o = nearestInteractable();
        if (o == null) return;
        moving = false;
        String k = o.kind;
        if (k.equals("safe_small")) enterSafe(0, o);
        else if (k.equals("safe_main")) enterSafe(2, o);
        else if (k.equals("keypad_door")) enterKeypad(o);
        else if ("PATROL".equals(o.hint) && radioEnabled) enterRadio(o);
        else enterInspect(o);
    }

    private void setMode(Mode m, MapData.Obj f) {
        drillRelease();   // 금고 화면을 나가면 드릴을 뺀다 (관통 뒤 제때면 성공으로 침). mode를 바꾸기 전에: 소음 자리가 금고라서
        mode = m; focus = f; modeStartMs = now;
        // 화면이 바뀌면 누르고 있던 버튼은 잊는다: 금고에서 아래로 나오거나 키패드 셋째 키가 방향이어도
        // 맵에서 걷지 않게 (걸으려면 맵에서 새로 누름)
        java.util.Arrays.fill(held, false);
        moving = false;
        updateVib();
    }

    private void leaveToMap() {
        keyEntered.clear();
        radioHoldMs = -1;
        setMode(Mode.MAP, null);
    }

    private void enterInspect(MapData.Obj o) {
        dustStartMs = -1;
        setMode(Mode.INSPECT, o);
        lightReveal();
    }

    private void enterSafe(int idx, MapData.Obj o) {
        lockIndex = idx;
        int n = 0;
        for (int v : locks[idx].entered) if (v >= 0) n++;
        digitIndex = Math.min(n, locks[idx].code.length - 1);
        stageStartMs = now;   // 단계는 그대로, 화면에 다시 들어온 때부터 (카메라 연출, 데모 자동 입김)
        setMode(Mode.SAFE, o);
    }

    private void enterKeypad(MapData.Obj o) {
        lockIndex = 1;
        keyEntered.clear();
        keypadLastMs = now;
        setMode(Mode.KEYPAD, o);
        lightReveal();
    }

    private void enterRadio(MapData.Obj o) {
        if (revealed.contains(o.id)) {   // 한 번 성공했으면 바로 다시 보여 줌 (§5.12)
            patrolShowUntilMs = now + PATROL_SHOW_MS;
            showToast("Patrol route on the map");
            return;
        }
        radioHoldMs = -1;
        nextBeepMs = now;
        setMode(Mode.RADIO, o);
    }

    /** 깨끗한 물건·키패드 지문은 손전등이 켜져 있으면 보인다 (§5.8, §5.10). */
    private void lightReveal() {
        if (lightCovered || focus == null) return;
        if (mode == Mode.INSPECT && "inspect_clean".equals(focus.kind)) reveal(focus);
        else if (mode == Mode.KEYPAD) {
            MapHints.Hint h = hintSlots.get("s_keypad");
            if (h != null) gain(h);
        }
    }

    private void reveal(MapData.Obj o) {
        if (!revealed.add(o.id)) return;
        MapHints.Hint h = hintSlots.get(o.id);
        if (h != null) gain(h);
    }

    private void gain(MapHints.Hint h) {
        if (gained.contains(h)) return;
        gained.add(h);
        if (h.real) stats.hintCount++;
        if (h.kind == HintKind.PATROL) patrolShowUntilMs = now + PATROL_SHOW_MS;
        out.send(OutputCmd.sound(h.real ? Sound.OK : Sound.TICK));
        showToast(h.kind == HintKind.DECOY ? "Just an old note" : h.kind == HintKind.PATROL ? "Patrol route on the map" : "Clue noted on the LCD");
    }

    private void showToast(String s) { toast = s; toastUntilMs = now + CLUE_TOAST_MS; }

    private void keypadKey(int id) {
        if (focus == null) return;
        keypadLastMs = now;
        if (canViolate()) violate(CAUGHT_MOVE_PENALTY);
        keyEntered.add(id);
        out.send(OutputCmd.sound(Sound.KEY));
        if (keyEntered.size() < KEYPAD_LEN) return;
        Lock l = locks[1];
        boolean ok = true;
        for (int i = 0; i < KEYPAD_LEN; i++) if (keyEntered.get(i) != l.code[i]) ok = false;
        if (ok) {
            for (int i = 0; i < KEYPAD_LEN; i++) l.entered[i] = l.code[i];
            keyEntered.clear();
            openLock();
        } else {
            suspicion = clamp(suspicion + KEYPAD_PENALTY);
            stats.keypadWrong++;
            out.send(OutputCmd.sound(Sound.FAIL));
            noise(room, focus.cx(), focus.cy(), DIAL_NOISE_PX);
            leaveToMap();
        }
    }

    /** 무전 도청 (§5.12): 삑 간격·음높이로 거리, ±RADIO_RANGE에 RADIO_HOLD_MS 머물면 수신. */
    private void radioTick() {
        float sig = radioSignal();
        if (now >= nextBeepMs) {
            out.send(OutputCmd.tone(Math.round(RADIO_NOTE_MAX * sig), RADIO_BEEP_LEN_MS));
            nextBeepMs = now + Math.round(RADIO_BEEP_SLOW_MS - (RADIO_BEEP_SLOW_MS - RADIO_BEEP_FAST_MS) * sig);
        }
        if (Math.abs(dialValue - radioTarget) <= RADIO_RANGE) {
            if (radioHoldMs < 0) radioHoldMs = now;
            else if (now - radioHoldMs >= RADIO_HOLD_MS) {
                out.send(OutputCmd.sound(Sound.RADIO));
                MapData.Obj o = focus;
                leaveToMap();
                reveal(o);
            }
        } else radioHoldMs = -1;
    }

    private float radioSignal() {
        float d = Math.abs(dialValue - radioTarget) / (RADIO_SIGNAL_CELLS * 0.98f);
        return (float) (1 / Math.sqrt(1 + d * d));
    }

    private void afterOpen() {
        int idx = lockIndex;
        if (idx == 0) {
            toolsOwned = true;   // 메인 금고의 드릴·철사 (진행 순서는 그대로: 작은 금고 → 키패드 → 메인 금고)
            showToast("Grandfather's tool roll: a drill and picks");
            if (!KEYPAD_ENABLED) openKeypad();
        } else if (idx == 1) {
            openKeypad();
            showToast("The inner door is open");
        } else if (idx == 2) {
            if (!ESCAPE_ENABLED) { finish(Outcome.CLEAR); return; }
            leaveToMap();
            startEscape();
            return;
        }
        leaveToMap();
    }

    private void openKeypad() {
        keypadOpen = true;
        locks[1].opened = true;
        grids.clear();
    }

    private void startEscape() {
        enter(Phase.ESCAPE);
        escapeLeftMs = (demo ? DEMO_ESCAPE_SEC : ESCAPE_SEC) * 1000L;
        fillView();
        // 데모: 경비원은 플레이어가 복도에 나올 때 작업실에서 뛰어나온다 (demoStep). 막다른 방에서 마주치지 않게
        if (!demo) for (int i = 0; i < guardCount; i++) guards[i].startChase(now, view);
        out.send(OutputCmd.sound(Sound.WARN));
        showToast("Silent alarm! Run to the exit");
    }

    // =====================================================================
    // 단계 전이 (§5.1)
    // =====================================================================

    private void enter(Phase p) {
        phase = p;
        phaseStartMs = now;
        if (p == Phase.INTRO) { introShot = 0; shotStartMs = now; }
        if (p != Phase.PLAYING && p != Phase.ESCAPE) { centerDownMs = -1; drillOn = false; }
        updateVib();
    }

    /** SINGLE PLAY 메뉴에서 그 난이도의 칸 (맵 버전은 0번이 DEMO). */
    private int singleIndex(Difficulty d) { return (map != null ? 1 : 0) + d.ordinal(); }

    /** 타이틀로 돌아오며 그 항목을 가리킴 (하위 화면에서 왼쪽으로 나왔을 때 제자리). */
    private void enterTitle(String item) {
        enterTitle();
        String[] m = titleMenu();
        for (int i = 0; i < m.length; i++) if (m[i].equals(item)) menuIndex = i;
    }

    private void enterTitle() {
        enter(Phase.TITLE); menuIndex = 0;
        if (demo) {   // 데모가 끝남: 고르던 난이도로 되돌림
            demo = false;
            if (difficultyBeforeDemo != null) difficulty = difficultyBeforeDemo;
        }
        if (versus) {   // 대전이 끝남 (LOBBY에서 나가거나 판을 마침): 데모와 같이 고르던 난이도로
            versus = false;
            if (difficultyBeforeVs != null) difficulty = difficultyBeforeVs;
        }
        tutText = null; tutObjId = null; tutStep = 0;
    }

    /** 인트로 다음 샷. 마지막 샷이면 게임 시작. */
    private void nextShot() {
        if (introShot + 1 >= IntroScript.of(mapMode).length) { newGame(); return; }
        introShot++; shotStartMs = now;
    }

    private static int[] dialCode(Random r, int n) {
        int[] code = new int[n];
        for (int k = 0; k < n; k++) {
            int v;
            do { v = CODE_MIN + r.nextInt(CODE_MAX - CODE_MIN + 1); } while (k > 0 && v == code[k - 1]);
            code[k] = v;
        }
        return code;
    }

    private void newGame() {
        seed = demo ? DEMO_SEED : presentation ? PRESENTATION_SEED : seeder.nextLong();
        Random r = new Random(seed);
        if (mapMode) newMapGame(r);
        else {
            locks = new Lock[SAFE_COUNT];
            // 다이얼 시험 모드: Normal = 데모 메인 금고 프로필 P5, High = P4 (보드에서 둘 다 맞춰 보게, 12/17)
            for (int i = 0; i < SAFE_COUNT; i++)
                locks[i] = new Lock(dialCode(r, difficulty.digits[i]), dialLab && difficulty == Difficulty.EASY ? VibProfile.P5 : difficulty.profiles[i]);
            lockIndex = 0; digitIndex = 0;
            mode = Mode.SAFE;
            timeLeftMs = difficulty.timeLimitSec * 1000L;
            guard.reset();
        }
        suspicion = 0;
        stats = new Stats();
        outcome = Outcome.NONE; score = 0;
        hintText = null; hintUntilMs = 0; breathReadyAtMs = 0;
        java.util.Arrays.fill(held, false);
        enter(Phase.READY);
        // 온라인 기록: 판마다 서버 티켓 (기다리지 않음. 판이 끝날 때까지 못 받으면 이 판은 기록하지 않음)
        round++; ticket = null; record = null; post = POST_NONE; postRank = postTotal = 0;
        if (uploads()) out.send(OutputCmd.ticketFetch(recordCat(), round));
        if (host != null) host.calibrateLight(true);   // READY 3초 동안 CDS 밝음 기준
    }

    private void newMapGame(Random r) {
        int[] sc = dialCode(r, difficulty.mapDigits[0]);
        int[] mc = dialCode(r, difficulty.mapDigits[1]);
        if (demo) { sc = new int[] { DEMO_SMALL_CODE }; mc = new int[] { DEMO_MAIN_CODE }; }   // 정답 고정, 숫자 1개씩
        List<Integer> keys = new ArrayList<Integer>();
        for (int k : MapHints.LAYOUT) keys.add(k);
        int[] kc = new int[KEYPAD_LEN];
        for (int i = 0; i < KEYPAD_LEN; i++) kc[i] = keys.remove(r.nextInt(keys.size()));
        if (demo) kc = DEMO_KEYPAD_CODE.clone();   // 키패드 순서 고정
        locks = new Lock[] {
                new Lock("S1", "safe_small", false, sc, difficulty.mapProfiles[0]),
                new Lock("K", "s_keypad", true, kc, null),
                new Lock("M", "safe_main", false, mc, difficulty.mapProfiles[1]),
        };
        radioTarget = CODE_MIN + r.nextInt(CODE_MAX - CODE_MIN + 1);
        if (demo) radioTarget = DEMO_RADIO_TARGET;   // 무전 주파수 고정
        hintSlots = MapHints.generate(map, sc, mc, KEYPAD_ENABLED ? kc : null, difficulty, r);
        gained.clear(); revealed.clear(); noises.clear(); keyEntered.clear(); grids.clear();
        MapData.Obj st = map.get("player_start");
        room = st.room; px = st.x; py = st.y; facing = 3; moving = false;
        keypadOpen = false; toolsOwned = false;
        focus = null; toast = null; patrolShowUntilMs = 0; doorFadeMs = -1000000;
        lockIndex = 0; digitIndex = 0;
        mode = Mode.MAP;
        timeLeftMs = (versus ? VS_TIME_SEC : difficulty.mapTimeSec) * 1000L;
        escapeLeftMs = 0;
        guardCount = Math.max(1, Math.min(MAX_GUARDS, demo || versus ? 1 : difficulty.mapGuards));
        if (versus) vsResetGame();
        guards[0].reset();
        // 대전: 관제사가 정한 순찰 경로 (§4.7), 닫힌 키패드 문 너머 순찰점 대신 키패드 문 앞
        guards[0].setBlockedFallback(versus ? MapData.Obj.point("storage", VS_KEYPAD_POINT[0], VS_KEYPAD_POINT[1]) : null);
        if (versus && vsRoute != null) guards[0].useRoute(vsRoute);
        // 둘째부터는 같은 순찰 길을 반 바퀴 어긋나게 (플레이어가 시작하는 방은 피해서 시작)
        for (int i = 1; i < guardCount; i++) guards[i].resetOffset(map.patrol().size() * i / guardCount, st.room);
        mapLevel = 0; seen = false; lightNoticed = false;
        buildPatrolSegs();
        demoPass = 0; demoPassOver = demoChase = false; demoPassAtMs = -1;
        demoVisit = 0; demoVisitOver = false;
        tutText = null; tutObjId = null; tutStep = 0;
        newMainStages(r);
        if (demo) setUpDemo();
    }

    /** 메인 금고 4단계의 판 시작 값. 난수는 모두 판 시드에서 (기존 값들을 다 뽑은 뒤에 이어서 뽑으므로 정답·힌트는 예전과 같다). */
    private void newMainStages(Random r) {
        mainStage = SafeStage.DRILL;
        stageStartMs = now;
        drillOn = drillThrough = false;
        drillProgress = 0; drillHeat = 0; drillRunMs = 0; drillThroughMs = 0; glassBreaks = 0;
        int d = di();
        drillZoneW = DRILL_ZONE_W[d];
        drillZoneC = 0.5f; drillSwing = DRILL_ZONE_SWING[d]; drillPeriodMs = DRILL_ZONE_PERIOD_MS[d];
        drillPhaseA = (float) (r.nextFloat() * 2 * Math.PI); drillPhaseB = (float) (r.nextFloat() * 2 * Math.PI);
        drillLockUntilMs = -1;
        int n = PICK_WIRES[d];
        pickAngles = new int[n];
        for (int i = 0; i < n; i++) {
            boolean ok;
            do {
                pickAngles[i] = CODE_MIN + r.nextInt(CODE_MAX - CODE_MIN + 1);
                ok = true;
                for (int k = 0; k < i; k++) if (Math.abs(pickAngles[i] - pickAngles[k]) < PICK_MIN_GAP) ok = false;
            } while (!ok);
        }
        drillRnd = new Random(r.nextLong());
        if (demo) {   // 데모: 구간은 넓고 자리 고정, 철사 각도 고정
            drillZoneW = DEMO_DRILL_ZONE_W; drillZoneC = DEMO_DRILL_ZONE_C;
            drillSwing = DEMO_DRILL_ZONE_SWING; drillPeriodMs = DEMO_DRILL_ZONE_PERIOD_MS; drillPhaseA = 0; drillPhaseB = 0;
            pickAngles = DEMO_PICK_ANGLES.clone();
        }
        drillRate = nextDrillRate();
        brushCount = 0; lastBrushBtn = 0; chipsClearMs = -1;
        wireAngles = NO_WIRES; wireIndex = 0; pickAttempts = 0; pickTurn = 0; pickAttemptAtMs = -1;
        pickHistAngles = NO_HIST; pickHistTurn = NO_WIRES;
        relockOpen = false; relockAtMs = -1; openDoorSent = false;
    }

    // =====================================================================
    // 데모 (§5.14): 발표용 고정 시나리오. 같은 입력이면 늘 같은 판 (시드·정답·힌트·경비원 동선 고정)
    // =====================================================================

    /**
     * 대본: 손전등 끄기 → 경비원이 복도를 한 번 돌고 감 → 손전등 켜기 → 경비원 책상 무전기(다이얼로 주파수) → 가족사진(먼지, 입김) →
     * 창고 → 나무 상자 위 메모(키패드 순서) → 안쪽 문 키패드 → 메인 금고 4단계 (드릴 → 쇳가루 → 철사 2개 → 숫자 1개, 틱 길이로) →
     * 경보, 창고·복도를 지나 출구로.
     * 보드 장치를 모두 한 번씩 쓴다 (§5.14 표). 작은 금고(작업실)는 대본 밖이고 연장 주머니는 처음부터 갖고 있다.
     * 안내 글에는 메인 금고 정답도 철사 각도도 키패드 순서도 넣지 않는다 (게임 안 힌트와 손끝으로 안내).
     */
    private void setUpDemo() {
        toolsOwned = true;
        // 키패드 순서 쪽지: 보통 판에서는 작업실 공구함(먼지)에 있지만, 데모는 가는 길에 있는 창고 메모(손전등만 켜면 보임)에도 둔다
        MapHints.Hint order = null;
        for (MapHints.Hint h : hintSlots.values()) if (h.kind == HintKind.ORDER) order = h;
        if (order != null) hintSlots.put(DEMO_KEY_OBJ, new MapHints.Hint(DEMO_KEY_OBJ, "K", HintKind.ORDER, order.memo, order.text, true, -1));
        timeLeftMs = DEMO_TIME_SEC * 1000L;
        locks[2] = new Lock("M", "safe_main", false, locks[2].code, VibProfile.P5);   // 틱으로만 (12/08 결정 P4 → 12/17 데모 전용 P5, P4보다 쉽게)
        hintSlots.put(DEMO_CLUE_OBJ, new MapHints.Hint(DEMO_CLUE_OBJ, "M", HintKind.RANGE,
                "M " + DEMO_HINT_LO + "-" + DEMO_HINT_HI, DEMO_HINT_LO + " ~ " + DEMO_HINT_HI, true, 0));
        // 경비원: 작업실 문 옆에 서 있다가(순찰 안 함) 대본에 따라 움직인다
        MapGuard g = guards[0];
        g.placeAt(DEMO_POST_ROOM, DEMO_POST_X, DEMO_POST_Y, 0);
        List<MapData.Obj> post = new ArrayList<MapData.Obj>();
        post.add(MapData.Obj.point(DEMO_POST_ROOM, DEMO_POST_X, DEMO_POST_Y));
        g.script(post, 0);
        g.setChaseSpeed(DEMO_CHASE_SPEED);
    }

    /** 대본의 사건(경비원 출발·추격)과 지금 보여 줄 안내. 상태에서 바로 정하므로 순서를 벗어나도 맞는 안내가 나온다. */
    private void demoStep() {
        MapGuard g = guards[0];
        demoPassStep(g);
        demoVisitStep(g);
        if (phase == Phase.ESCAPE && !demoChase && DEMO_PASS_ROOM.equals(room)) {
            demoChase = true;
            fillView();
            g.startChase(now, view);
        }
        // 먼지 낀 물건: 입김 센서가 반응하지 않아도 잠시 보고 있으면 걷힘 (발표가 막히지 않게)
        if (mode == Mode.INSPECT && focus != null && "inspect_dust".equals(focus.kind) && !revealed.contains(focus.id)
                && now - modeStartMs >= DEMO_BREATH_AUTO_MS) {
            dustStartMs = now;
            reveal(focus);
        }

        // 한 일: 무전(순찰 경로) → 사진(메인 금고 범위) → 메모(키패드 순서) → 안쪽 문. 안내 글에는 정답·순서를 쓰지 않는다
        boolean radio = revealed.contains(DEMO_RADIO_OBJ), clue = revealed.contains(DEMO_CLUE_OBJ), note = revealed.contains(DEMO_KEY_OBJ);
        int goal = keypadOpen ? 19 : !radio ? 4 : !clue ? 7 : !note ? 11 : 15;   // 지금 향하는 단계 (대본 밖 화면에서 쓸 번호)
        MapData.Obj near = mode == Mode.MAP ? nearestInteractable() : null;
        String nearId = near != null ? near.id : null;
        String focusId = focus != null ? focus.id : null;
        boolean corridor = DEMO_PASS_ROOM.equals(room), storage = "storage".equals(room);
        String back = storage ? "s_to_corr" : "vault".equals(room) ? "v_keypad" : "w_to_corr";   // 복도 쪽으로 나가는 문
        if (phase == Phase.ESCAPE) {
            if ("vault".equals(room)) tut(32, "ALARM! Run back out\nthrough the door at the bottom", "v_keypad");
            else if (storage) tut(33, "Keep running: LEFT door\nto the corridor", "s_to_corr");
            else if (corridor) tut(34, "The guard is coming!\nRun DOWN to the EXIT", "c_exit");
            else tut(34, "Wrong room: back to the corridor,\nthen DOWN to the EXIT", "w_to_corr");
        } else if (mode == Mode.OPENING) {
            if (lockIndex == 2) tut(31, "The safe is open:\nGrandfather's ledger!", null);
            else if (lockIndex == 1) tut(18, "Code accepted:\nthe inner door unlocks", null);
            else tut(goal, "The small safe is open", null);
        } else if (!demoPassOver) {
            // 복도 들르기 (1~2): 5초 뒤 경비원이 들어옴 → 손전등 끄고 가만히 → 나가면 3
            if (demoPass == 0) tut(1, "A guard patrols these halls.\nWhen he comes in: COVER the sensor", null);
            else if (!lightCovered) tut(1, "The guard is here!\nCOVER the light sensor: flashlight OFF", null);
            else tut(2, "Stay dark and still\nuntil the guard walks away", null);
        } else if (demoVisit > 0 && !demoVisitOver && phase == Phase.PLAYING) {
            // 금고 방 방문 (23~26): 물러나기 → 손전등 끄기 → 기둥 뒤에 숨기 → 나가면 다시 금고로
            boolean gone = demoVisit >= 3 && !DEMO_VISIT_ROOM.equals(g.room);
            if (gone) tut(26, lightCovered ? "He is gone. UNCOVER the sensor\nand go back to the safe" : "All clear.\nBack to the main safe", "safe_main");
            else if (mode == Mode.SAFE) tut(23, "Footsteps! Watch the LEDs.\nPress DOWN to step away from the safe", null);
            else if (!lightCovered) tut(24, "The guard is coming!\nCOVER the sensor: flashlight OFF", null);
            else tut(25, "Hide behind the pillar\nand keep still until he leaves", DEMO_VISIT_HIDE_OBJ);
        } else if (mode == Mode.MAP && lightCovered) {
            tut(3, "All clear.\nUNCOVER the sensor: flashlight ON", null);
        } else if (mode == Mode.RADIO) {
            tut(6, "Turn the dial: faster, higher beeps\nare closer. Hold the strongest signal", null);
        } else if (mode == Mode.INSPECT) {
            boolean shown = focusId != null && revealed.contains(focusId);
            if (DEMO_CLUE_OBJ.equals(focusId)) {
                if (shown) tut(10, "A clue for the main safe!\nPress CENTER to step back", null);
                else tut(9, "Covered in dust.\nBREATHE on the humidity sensor", null);
            } else if (DEMO_KEY_OBJ.equals(focusId)) {
                if (shown) tut(14, "The door code: three keys, in order.\nRemember it, then CENTER to step back", null);
                else tut(13, "Too dark to read.\nUNCOVER the light sensor", null);
            } else if (DEMO_RADIO_OBJ.equals(focusId)) {   // 무전을 끈 판(setRadioEnabled false): 순찰 일지
                if (shown) tut(6, "Patrol log: his route is on the map.\nPress CENTER to step back", null);
                else tut(6, "Too dark to read.\nUNCOVER the light sensor", null);
            } else tut(goal, "Not this one.\nPress CENTER to step back", null);
        } else if (mode == Mode.KEYPAD) {
            tut(17, "Press the 3 keys in the note's order.\nWorn keys shine in your light", null);
        } else if (mode == Mode.SAFE) {
            if (lockIndex != 2) tut(goal, "This is the small safe.\nPress DOWN to step back", null);
            else demoSafeStep();
        } else if (keypadOpen) {
            if ("vault".equals(room)) {
                if ("safe_main".equals(nearId)) tut(20, "Press CENTER\nto crack the main safe", "safe_main");
                else tut(19, "Walk up to the main safe", "safe_main");
            } else if (storage) tut(19, "The inner door is open.\nWalk through it", "s_keypad");
            else if (corridor) tut(19, "Go through the RIGHT door\nto the storage room", "c_to_store");
            else tut(19, "Wrong room: go back\nto the corridor", back);
        } else if (!radio) {
            if (!corridor) tut(4, "Go back to the corridor:\nthe guard's desk is at the top left", back);
            else if (DEMO_RADIO_OBJ.equals(nearId)) tut(5, "Press CENTER\nto pick up the guard's radio", DEMO_RADIO_OBJ);
            else tut(4, "Walk with the arrow buttons to the\nguard's desk, top left of the corridor", DEMO_RADIO_OBJ);
        } else if (!clue) {
            if (!corridor) tut(7, "Go back to the corridor\nand find the photo table", back);
            else if (DEMO_CLUE_OBJ.equals(nearId)) tut(8, "Press CENTER\nto inspect the photo", DEMO_CLUE_OBJ);
            else tut(7, "Walk to the photo table\non the right side of the corridor", DEMO_CLUE_OBJ);
        } else if (!note) {
            if (corridor) tut(11, "Go through the RIGHT door\nto the storage room", "c_to_store");
            else if (!storage) tut(11, "Wrong room: go back\nto the corridor", back);
            else if (DEMO_KEY_OBJ.equals(nearId)) tut(13, "Press CENTER\nto read the note", DEMO_KEY_OBJ);
            else tut(12, "Walk to the note on the crate\nat the bottom right", DEMO_KEY_OBJ);
        } else {
            if (corridor) tut(15, "Go through the RIGHT door\nto the storage room", "c_to_store");
            else if (!storage) tut(15, "Wrong room: go back\nto the corridor", back);
            else if ("s_keypad".equals(nearId)) tut(16, "Press CENTER\nto use the keypad", "s_keypad");
            else tut(15, "Walk to the inner door\nat the TOP of the room", "s_keypad");
        }
    }

    /**
     * 데모의 금고 방 방문 (GameConfig.DEMO_VISIT_*, 12/11). 드릴이 관통하면 경비원이 자리에서 안쪽 방으로 와서 금고 쪽을 둘러보고
     * 돌아간다. 보기·빛 알아채기·소음은 평소 AI 그대로라 손전등을 켜 두거나 가까이 있으면 들킨다.
     */
    /**
     * 데모 복도 들르기 (12/17 사용자 결정, 손전등 끄기 시연): 판 시작 DEMO_PASS_DELAY_MS 뒤 경비원이 작업실 자리에서 나와
     * 복도(시작 방)의 DEMO_PASS를 걷고, 끝점에서 시작 자리 쪽을 보며 DEMO_PASS_LOOK_MS 둘러본 뒤 자리로 돌아간다.
     * 빛을 보면 보통처럼 살피러 오고, 다 살핀 뒤 대본의 지금 점으로 돌아와 이어 간다 (scriptDone은 순찰 중일 때만 true).
     */
    private void demoPassStep(MapGuard g) {
        if (phase != Phase.PLAYING) return;
        switch (demoPass) {
            case 0:
                if (demoPassAtMs < 0) demoPassAtMs = now + DEMO_PASS_DELAY_MS;
                if (now < demoPassAtMs) return;
                List<MapData.Obj> in = new ArrayList<MapData.Obj>();
                for (int[] p : DEMO_PASS) in.add(MapData.Obj.point(DEMO_PASS_ROOM, p[0], p[1]));
                g.script(in, DEMO_PASS_DEG);
                demoPass = 1;
                break;
            case 1:
                if (g.scriptDone() && DEMO_PASS_ROOM.equals(g.room)) { g.look(now, DEMO_PASS_LOOK_MS); demoPass = 2; }
                break;
            case 2:
                if (g.scriptDone()) {
                    List<MapData.Obj> back = new ArrayList<MapData.Obj>();
                    back.add(MapData.Obj.point(DEMO_POST_ROOM, DEMO_POST_X, DEMO_POST_Y));
                    g.script(back, 0);
                    demoPass = 3;
                }
                break;
            case 3:
                if (g.scriptDone()) demoPass = 4;
                break;
            default: break;
        }
        if (!demoPassOver && demoPass >= 3 && !DEMO_PASS_ROOM.equals(g.room)) demoPassOver = true;
    }

    private void demoVisitStep(MapGuard g) {
        if (phase != Phase.PLAYING && demoVisit > 0 && demoVisit < 4) {
            // 방문이 끝나기 전에 탈출이 시작됨 (보통 대본에서는 없음): 경비원은 자리(작업실)로. 보이지 않는 방에 있으면 바로 옮김 —
            // 탈출 길(창고·복도)을 걸어오다 막히지 않고, 복도에 나오면 작업실에서 뛰어나오는 대본 그대로 되게
            if (!g.room.equals(room)) g.placeAt(DEMO_POST_ROOM, DEMO_POST_X, DEMO_POST_Y, 0);
            List<MapData.Obj> post = new ArrayList<MapData.Obj>();
            post.add(MapData.Obj.point(DEMO_POST_ROOM, DEMO_POST_X, DEMO_POST_Y));
            g.script(post, 0);
            g.setWalkSpeed(GUARD_SPEED);
            demoVisit = 4;
            return;
        }
        if (phase != Phase.PLAYING) return;
        switch (demoVisit) {
            case 0:
                if (mainStage == SafeStage.DRILL) return;
                List<MapData.Obj> in = new ArrayList<MapData.Obj>();
                in.add(MapData.Obj.point(DEMO_VISIT_ROOM, DEMO_VISIT_X, DEMO_VISIT_Y));
                g.setWalkSpeed(DEMO_VISIT_SPEED);
                g.script(in, DEMO_VISIT_DEG);
                demoVisit = 1;
                break;
            case 1:
                if (g.scriptDone() && DEMO_VISIT_ROOM.equals(g.room)) { g.look(now, DEMO_VISIT_LOOK_MS); demoVisit = 2; }
                break;
            case 2:
                if (g.scriptDone()) {
                    List<MapData.Obj> back = new ArrayList<MapData.Obj>();
                    back.add(MapData.Obj.point(DEMO_POST_ROOM, DEMO_POST_X, DEMO_POST_Y));
                    g.script(back, 0);
                    demoVisit = 3;
                }
                break;
            case 3:
                if (g.scriptDone()) { g.setWalkSpeed(GUARD_SPEED); demoVisit = 4; }
                break;
            default: break;
        }
        // 안내가 금고로 돌아오는 때: 경비원이 방을 나간 뒤 금고 화면에 다시 들어감 (물러나지 않고 버텼다면 나가자마자)
        if (!demoVisitOver && demoVisit >= 3 && !DEMO_VISIT_ROOM.equals(g.room) && mode == Mode.SAFE) demoVisitOver = true;
    }

    /** 메인 금고 4단계의 안내 (21~22, 27~30). 정답·각도·구간 자리는 말하지 않는다. 23~26은 경비원 방문 (demoStep). */
    private void demoSafeStep() {
        switch (mainStage) {
            case DRILL:
                if (drillProgress >= DRILL_BLUR_FROM) tut(22, "Watch the MOTOR on the board:\nwhen it races, LET GO at once", null);
                else if (glassBreaks > 0) tut(21, "Too late: the glass cracked.\nDrill again and let go sooner", null);
                else if (drillLocked()) tut(21, "Too hot: the drill stopped.\nWait for it to cool, then hold CENTER", null);
                else tut(21, "Hold CENTER to drill. Keep turning\nthe dial to follow the moving green", null);
                break;
            case BLOW:
                tut(27, "Metal dust covers the hole.\nBREATHE on it, or tap LEFT / RIGHT", null);
                break;
            case PICK:
                if (relockOpen) tut(29, "Click! The relocker lets go.\nNow the main dial will turn", null);
                else if (pickAttempts == 0) tut(28, "Turn the dial to aim the wire,\nCENTER to test it", null);
                else tut(28, "Higher ting, longer bar, more MOTOR\nturn = closer. Reach SET to lock it", null);
                break;
            default:
                tut(30, "Turn the dial slowly: the ticks get\nlonger near the number. Then CENTER", null);
                break;
        }
    }

    private void tut(int step, String text, String targetObj) { tutStep = step; tutText = text; tutObjId = targetObj; }

    /**
     * 순찰 경로를 방별 선분으로 (문을 지나는 구간은 문 가운데까지). 무전 도청 성공 후 화면에 그림.
     * 대전이면 경비원이 지금 걷는 경로 (관제사가 고친 경로, §4.7). 안쪽 방 순찰점은 키패드 문을 지나는 선으로.
     */
    private void buildPatrolSegs() {
        patrolSegs.clear();
        List<MapData.Obj> pts = versus ? guards[0].route() : map.patrol();
        segsRoute = pts;
        for (int i = 0; i < pts.size(); i++) {
            MapData.Obj a = pts.get(i), b = pts.get((i + 1) % pts.size());
            String r = a.room; float x = a.x, y = a.y;
            List<MapData.Obj> doors = map.doorPath(a.room, b.room, versus);
            if (doors == null) continue;
            for (MapData.Obj d : doors) {
                seg(r, x, y, d.cx(), d.cy());
                MapData.Obj arr = map.arrival(d);
                r = map.targetRoom(d); x = arr.x; y = arr.y;
            }
            seg(r, x, y, b.x, b.y);
        }
    }

    private void seg(String r, float x1, float y1, float x2, float y2) {
        List<float[]> l = patrolSegs.get(r);
        if (l == null) { l = new ArrayList<float[]>(); patrolSegs.put(r, l); }
        l.add(new float[] { x1, y1, x2, y2 });
    }

    private void pause() {
        drillRelease();          // 멈추면 드릴을 뺀다 (늦게 놓은 것이면 유리가 깨지고, 그걸로 판이 끝날 수 있음)
        if (!inPlay()) return;
        pausedFrom = phase;
        pausedAtMs = now;
        java.util.Arrays.fill(held, false);
        moving = false;
        enter(Phase.PAUSED);
    }

    /** 화면에 내보내는 연출 시계용: 일시정지 중에는 멈춘 시각 (다시 시작하면 shiftClock이 그만큼 민다). */
    private long clock() { return phase == Phase.PAUSED ? pausedAtMs : now; }

    private void resume() {
        phase = pausedFrom;   // 상태는 그대로, 타이머만 다시 흐름
        shiftClock(now - pausedAtMs);
        updateVib();
    }

    /** 시각으로 저장한 마감·시작을 멈춘 시간만큼 뒤로 (키패드 무입력, 무전, 경비원 추격 등). */
    private void shiftClock(long d) {
        if (d <= 0) return;
        if (hintUntilMs != 0) hintUntilMs += d;
        if (drillLockUntilMs >= 0) drillLockUntilMs += d;
        modeStartMs += d;
        keypadLastMs += d;
        if (radioHoldMs >= 0) radioHoldMs += d;
        nextBeepMs += d;
        if (patrolShowUntilMs != 0) patrolShowUntilMs += d;
        if (toastUntilMs != 0) toastUntilMs += d;
        if (dustStartMs >= 0) dustStartMs += d;
        if (breathReadyAtMs != 0) breathReadyAtMs += d;
        doorFadeMs += d; lastBumpMs += d; lastDialNoiseMs += d; lastFastMs += d;
        if (demoPassAtMs >= 0) demoPassAtMs += d;
        stageStartMs += d; drillThroughMs += d;
        if (chipsClearMs >= 0) chipsClearMs += d;
        if (pickAttemptAtMs >= 0) pickAttemptAtMs += d;
        if (relockAtMs >= 0) relockAtMs += d;
        for (Noise z : noises) z.t += d;
        for (MapGuard g : guards) if (g != null) g.shiftClock(d);
        vsJamUntilMs += d; vsJamStartMs += d; vsJamVibMs += d; vsRepeatAtMs += d;   // 대전: 교란·쿨다운·반복 판정도 멈춤 (연결 시간은 실제 시각)
        vsRouteAtMs += d;
    }

    private int opened() {
        int n = 0;
        if (locks != null) for (Lock l : locks) if (l.opened) n++;
        return n;
    }

    private void finish(Outcome o) {
        outcome = o;
        boolean clear = o == Outcome.CLEAR;
        score = score(opened(), clear, (int) (timeLeftMs / 1000), mapMode ? (int) (escapeLeftMs / 1000) : 0, stats.escaped,
                Math.round(stats.maxSuspicion), stats.wrongCount, stats.keypadWrong, stats.hintCount);
        // 온라인 기록 (12/11): 탈출한 맵 판만 (싱글·데모·대전 모두, 기록 종류는 따로). 티켓이 없으면 오프라인 판
        if (clear && uploads()) {
            if (ticket == null) post = POST_OFFLINE;
            else {
                byte[] b = new byte[16];
                RID.nextBytes(b);
                StringBuilder rid = new StringBuilder(32);
                for (byte x : b) rid.append(String.format("%02x", x & 0xff));
                record = new Record(rid.toString(), recordCat(), ticket, null, score, opened(), stats.escaped, (int) (timeLeftMs / 1000),
                        (int) (escapeLeftMs / 1000), Math.round(stats.maxSuspicion), stats.wrongCount, stats.keypadWrong, stats.hintCount,
                        (int) (stats.playMs / 1000), seed, now);
                post = POST_ASK;
            }
        }
        // 맵 버전은 결과 화면 앞에 엔딩 컷 (EndingScript). 금고만 버전은 바로 결과
        boolean ending = mapMode && ENDING_ENABLED;
        if (ending) {
            // 성공은 리드인 뒤에 첫 장면 (문을 밀고 나가며 화면이 닫힘). 성공 소리는 DAWN이 시작될 때 (nextEndShot)
            endShot = 0; endShotStartMs = now + EndingScript.leadInMs(o); endInputAtMs = endShotStartMs + ENDING_INPUT_GUARD_MS;
            endStingSent = !clear;
            enter(Phase.ENDING);
        } else enter(Phase.RESULT);
        if (!(ending && clear)) out.send(OutputCmd.sound(clear ? Sound.CLEAR : o == Outcome.CAUGHT ? Sound.SIREN : Sound.FAIL));
    }

    /** 엔딩을 건너뛰거나 다 봄 → 결과 화면. 성공 소리를 아직 안 냈으면 (DAWN 전에 건너뜀) 여기서. */
    private void endToResult() {
        if (!endStingSent) { endStingSent = true; out.send(OutputCmd.sound(Sound.CLEAR)); }
        enter(Phase.RESULT);
    }

    /** 엔딩 다음 장면. 마지막 장면이면 결과 화면. */
    private void nextEndShot() {
        if (endShot + 1 >= EndingScript.of(outcome).length) { endToResult(); return; }
        if (now < endShotStartMs) return;   // 리드인 중
        endShot++; endShotStartMs = now;
        if (outcome == Outcome.CLEAR && endShot == EndingScript.CLEAR_STING_SHOT && !endStingSent) {   // 안도하는 장면(DAWN)에서 성공음
            endStingSent = true;
            out.send(OutputCmd.sound(Sound.CLEAR));
        }
    }

    /**
     * 결과 화면 버튼. 묻는 중: 가운데 = 올리기 (닉네임 창), 왼쪽 = 안 올림. 이름 입력 중에는 화면 키보드가 받고,
     * 왼쪽은 입력을 그만둠 (창이 닫히지 않은 채 막히지 않게). 그 밖에는 가운데 = 타이틀.
     */
    private void resultPress(int id) {
        if (post == POST_ASK) {
            if (id == BTN_CENTER) { post = POST_NAMING; out.send(OutputCmd.namePrompt(lastName)); }
            else if (id == BTN_LEFT) post = POST_DECLINED;
            return;
        }
        if (post == POST_NAMING) { if (id == BTN_LEFT) post = POST_ASK; return; }
        if (id == BTN_CENTER) enterTitle();
    }

    /** 닉네임 창의 결과 (null = 취소 → 다시 묻는 화면). 규칙에 맞지 않으면 창이 이미 막지만 한 번 더 본다. */
    private void onNickname(String raw) {
        if (post != POST_NAMING || record == null) return;
        String name = Names.normalize(raw);
        if (raw == null || Names.problem(name) != null) { post = POST_ASK; return; }
        lastName = name;
        record = record.withNickname(name);
        post = POST_SENDING;
        out.send(OutputCmd.recordSubmit(record));
    }

    /** RECORDS 화면: 고르던 난이도 탭부터, 서버 목록을 다시 받음 (캐시를 먼저 보여 줌). */
    private void enterRecords() {
        enter(Phase.RANKING);
        recordsTab = difficulty == Difficulty.HARD ? 1 : 0;
        if (LEADERBOARD_ENABLED) out.send(OutputCmd.recordsFetch());
    }

    /** 이 판을 온라인 기록 대상으로 보는지: 맵 판만 (금고만 버전은 안 보냄). */
    private boolean uploads() { return LEADERBOARD_ENABLED && mapMode && map != null; }

    /** 서버의 기록 종류 (Leaderboard.CATS). 싱글은 난이도 이름 그대로 (EASY = 화면의 NORMAL). */
    private String recordCat() { return versus ? "VERSUS" : demo ? "DEMO" : difficulty.name(); }

    /** 점수 (§6, 잠정). 금고만 버전은 escapeLeftSec=0, escaped=false. */
    public static int score(int opened, boolean clear, int timeLeftSec, int escapeLeftSec, boolean escaped,
                            int maxSuspicion, int wrong, int keypadWrong, int hints) {
        int s = opened * 1000 + (escaped ? 1000 : 0)
                + (clear ? timeLeftSec * 5 + escapeLeftSec * 10 : 0)
                + (100 - maxSuspicion) * 3
                - wrong * 30 - keypadWrong * 30 - hints * 100;
        return Math.max(0, Math.min(65535, s));
    }

    /** 의심도 범위 0..100. 데모도 같다 (12/09: 발표에서 잡히는 장면도 보여 줄 수 있게). */
    private float clamp(float v) { return v < 0 ? 0 : v > 100 ? 100 : v; }

    // =====================================================================
    // 보드 출력 (§8.2)
    // =====================================================================

    private void refreshBoard() {
        int led = 0;
        if (inPlay()) {
            if (mapMode) {
                boolean alarm = mainOpening() && now - modeStartMs >= MAIN_OPEN_ALARM_MS;   // 장부를 꺼내자 경보
                if (phase == Phase.ESCAPE || seen || watchingNow() || alarm) led = blink(250) ? 0xFF : 0;
                else led = (1 << (2 * mapLevel)) - 1;
            } else if (guard.watching()) led = blink(250) ? 0xFF : 0;
            else led = (1 << (2 * guard.level())) - 1;
        } else if ((phase == Phase.RESULT || phase == Phase.ENDING) && outcome == Outcome.CAUGHT) {
            led = blink(250) ? 0xFF : 0;
        }
        if (led != lastLed) { out.send(OutputCmd.led(led)); lastLed = led; }

        String fnd = fndText();
        if (!fnd.equals(lastFnd)) { out.send(OutputCmd.fnd(fnd)); lastFnd = fnd; }

        String[] lcd = lcdText();
        String l1 = pad(lcd[0]), l2 = pad(lcd[1]);
        if (!l1.equals(lastL1) || !l2.equals(lastL2)) { out.send(OutputCmd.lcd(l1, l2)); lastL1 = l1; lastL2 = l2; }
    }

    private boolean blink(int ms) { return (now / ms) % 2 == 0; }

    private boolean escapeShown() { return phase == Phase.ESCAPE || (phase == Phase.PAUSED && pausedFrom == Phase.ESCAPE); }

    private String fndText() {
        switch (phase) {
            case PLAYING: case ESCAPE: case PAUSED: {
                if (mapMode) {
                    if (escapeShown()) return "E000" + two(Math.min(99, (escapeLeftMs + 999) / 1000));
                    long sec = (timeLeftMs + 999) / 1000;
                    // 둘째 자리: 메인 금고 화면에서는 단계 번호 1 DRILL … 4 DIAL (천공 진행도는 FND에 안 나옴), 그 밖에는 0
                    int st = mode == Mode.SAFE && lockIndex == 2 ? mainStage.ordinal() + 1 : 0;
                    return "" + opened() + st + two(sec / 60) + two(sec % 60);
                }
                long sec = (timeLeftMs + 999) / 1000;
                int digit = Math.min(digitIndex, locks[lockIndex].code.length - 1);
                return "" + (lockIndex + 1) + (digit + 1) + two(sec / 60) + two(sec % 60);
            }
            case ENDING:
            case RESULT: return String.valueOf(1000000 + Math.min(score, 999999)).substring(1);
            default: return "000000";
        }
    }

    /** 다이얼 시험 모드 LCD: 1줄 "LAB P4 d=05 S1" (프로필, 정답까지 칸, 단계 S0 = far 밖 … S3 = 정답 근처), 2줄 고른 칸 "> S1 LEN 16ms". */
    private String[] labLcd() {
        int p = profile().ordinal(), d = distance();
        String l1 = String.format(java.util.Locale.US, "LAB P%d d=%02d ", p + 1, d) + (feelHidden() ? "FAST" : "S" + VibTuning.dialZone(p, d));
        return new String[] { l1, "> " + VibTuning.labLabel(labItem, VibTuning.labGet(p, labItem)) };
    }

    private String[] lcdText() {
        switch (phase) {
            case BOOT:
            case TITLE: return new String[] { "  SILENT  DIAL", "> " + titleMenu()[Math.min(menuIndex, titleMenu().length - 1)] };
            case HOW_TO: return new String[] { "HOW TO PLAY", "PAGE " + (menuIndex + 1) + "/" + (map != null ? HOW_PAGES_MAP : HOW_PAGES_SAFE) };
            case RANKING: {
                String cat = Leaderboard.CATS[recordsTab];
                Leaderboard.Table t = board.table(cat);
                String l1 = "RECORDS  " + Leaderboard.LABELS[recordsTab];
                if (t == null || t.rows.isEmpty()) return new String[] { l1, boardFresh || t != null ? "NO RECORD" : "OFFLINE" };
                Leaderboard.Row row = t.rows.get(0);
                String a = "1 " + row.nickname, b = String.valueOf(row.score);
                StringBuilder l2 = new StringBuilder(a);
                while (l2.length() + b.length() < 16) l2.append(' ');
                return new String[] { l1, l2.append(b).toString() };
            }
            case DIFFICULTY: { String[] m = singleMenu(map != null); return new String[] { "SINGLE PLAY", "> " + m[Math.min(menuIndex, m.length - 1)] }; }
            case INTRO: return new String[] { (mapMode ? "THE WORKSHOP " : "THE VAULT ") + (introShot + 1) + "/" + IntroScript.of(mapMode).length,
                    "C:NEXT  D:SKIP" };
            case READY: return new String[] { "GET READY  " + Math.max(1, (READY_MS - (now - phaseStartMs) + 999) / 1000), "DON'T COVER CDS" };
            case LOBBY:   // 관제사가 폰 브라우저로 열 주소 (서버가 없으면 NO NETWORK)
                if (!netSeen || vsLink == VsState.LINK_NONE) return new String[] { "VERSUS", "NO NETWORK" };
                // 서버는 열렸는데 와이파이 주소가 아직 없음: USB(adb forward)로는 붙을 수 있음. 주소가 생기면 netLink가 다시 와서 IP로 바뀜
                return new String[] { "VERSUS  :" + vsPort, vsIp == 0 ? "NO WI-FI  USB OK" : VsState.ipString(vsIp) };
            case PLAYING:
            case ESCAPE: {
                if (mapMode) {
                    String[] l = mapLcd();
                    long jam = vsJamLeft();   // 대전 진동 교란 중에는 모드와 상관없이 2줄에 남은 초 (도둑도 알 수 있게)
                    if (jam > 0) l[1] = "!! JAMMED " + (jam + 999) / 1000 + "s";
                    return l;
                }
                if (dialLab && dialing()) return labLcd();
                String l1 = mode == Mode.OPENING ? "SAFE " + (lockIndex + 1) + "  OPEN!" : "SAFE " + (lockIndex + 1) + "  " + enteredText();
                String l2 = hintText != null ? "HINT: " + hintText : susBar();
                return new String[] { l1, l2 };
            }
            case PAUSED: return new String[] { "PAUSED", "C:GO D:RE L:MENU" };
            case ENDING: return new String[] { (outcome == Outcome.CLEAR ? "THE END" : outcome.name()) + "  " + (endShot + 1) + "/" + EndingScript.of(outcome).length,
                    "C:NEXT  D:SKIP" };
            case RESULT: {
                // 대전은 랭킹이 없으므로 점수 대신 누가 이겼는지 (탈출 = 도둑, 붙잡힘·시간 초과 = 관제사)
                if (versus) return new String[] { outcome == Outcome.CLEAR ? "THIEF WINS" : "HQ WINS", "CENTER: TITLE" };
                if (post == POST_ASK) return new String[] { "POST TO LEDGER?", "C:YES  L:NO" };
                if (post == POST_NAMING) return new String[] { "ENTER NAME", "ON THE SCREEN" };
                String l2 = post == POST_SAVED ? "RANK " + postRank + "/" + postTotal : post == POST_QUEUED ? "SENDS LATER"
                        : post == POST_SENDING ? "SENDING..." : post == POST_OFFLINE ? "OFFLINE RUN" : "CENTER: TITLE";
                return new String[] { outcome.name() + "  " + score, l2 };
            }
            default: return new String[] { "", "" };
        }
    }

    /** 맵 버전 LCD (§8.2). */
    private String[] mapLcd() {
        if (phase == Phase.ESCAPE) return new String[] { "!! ALARM !!", "RUN TO EXIT" };
        switch (mode) {
            case OPENING: {
                if (!mainOpening()) return new String[] { locks[lockIndex].name + "  OPEN!", susBar() };
                long t = now - modeStartMs;
                return new String[] { "M  OPEN!", t >= MAIN_OPEN_ALARM_MS ? "!! ALARM !!" : t >= MAIN_OPEN_LEDGER_MS ? "THE LEDGER!"
                        : t >= MAIN_OPEN_DOOR_MS ? "DOOR OPENS" : t >= MAIN_OPEN_WHEEL_MS ? "TURN THE WHEEL" : "BOLTS BACK" };
            }
            case SAFE: {
                if (staging()) return stageLcd();
                Lock l = locks[lockIndex];
                String h = safeHint(l);
                return new String[] { l.name + " " + enteredText() + (h.isEmpty() ? "" : " " + h), susBar() };
            }
            case KEYPAD: {
                StringBuilder b = new StringBuilder("KEYPAD  ");
                for (int i = 0; i < KEYPAD_LEN; i++) { if (i > 0) b.append(' '); b.append(i < keyEntered.size() ? '*' : '_'); }
                return new String[] { b.toString(), susBar() };
            }
            case INSPECT: {
                boolean rev = focus != null && revealed.contains(focus.id);
                MapHints.Hint h = focus != null ? hintSlots.get(focus.id) : null;
                long wait = (breathReadyAtMs - now + 999) / 1000;
                String l2 = rev ? (h != null && h.real ? "CLUE NOTED" : "NOTHING USEFUL")
                        : "inspect_dust".equals(focus.kind) ? (wait > 0 ? "BREATH " + wait + "s" : "BREATHE ON IT")
                        : lightCovered ? "TOO DARK" : "";
                return new String[] { englishName(focus), l2 };
            }
            case RADIO: {
                int f = 880 + dialValue;   // 0..99 → 88.0..97.9
                StringBuilder sig = new StringBuilder("SIG ");
                int cells = Math.round(radioSignal() * 8);
                for (int i = 0; i < 8; i++) sig.append(i < cells ? '#' : ' ');
                return new String[] { "RADIO  " + f / 10 + "." + f % 10 + " MHz", sig.toString() };
            }
            default: {
                List<MapHints.Hint> memos = memos();
                String l1 = memos.isEmpty() ? "NO CLUE YET" : memos.get((int) ((now / HINT_CYCLE_MS) % memos.size())).memo;
                return new String[] { l1, susBar() };
            }
        }
    }

    /** 메인 금고 DRILL·BLOW·PICK의 LCD. 천공 진행도는 DRILL_BLUR_FROM 뒤로 숨긴다 (화면 게이지와 같이: 스텝모터를 보고 놓아야 함). */
    private String[] stageLcd() {
        switch (mainStage) {
            case DRILL: {
                String pct = drillProgress >= DRILL_BLUR_FROM ? "??" : two((int) (drillProgress * 100));
                return new String[] { "M DRILL  " + pct + "%" + (glassBreaks > 0 ? " G" + Math.min(9, glassBreaks) : ""), susBar() };
            }
            case BLOW: {
                long wait = (breathReadyAtMs - now + 999) / 1000;
                return new String[] { "M BLOW THE DUST", wait > 0 ? "BREATH " + wait + "s L/R" : "BREATHE  or L/R" };
            }
            default:
                return new String[] { relockOpen ? "M RELOCK OPEN" : "M PICK  " + Math.min(wireIndex + 1, pickAngles.length) + "/" + pickAngles.length, susBar() };
        }
    }

    private List<MapHints.Hint> memos() {
        List<MapHints.Hint> l = new ArrayList<MapHints.Hint>();
        for (MapHints.Hint h : gained) if (h.memo != null) l.add(h);
        return l;
    }

    /** 금고 화면 LCD 1줄 끝: 지금 숫자에 해당하는 힌트 (없으면 다른 힌트). */
    private String safeHint(Lock l) {
        MapHints.Hint both = null, any = null;
        for (MapHints.Hint h : gained) {
            if (!l.name.equals(h.lock)) continue;
            if (h.digit == digitIndex) return h.body();
            if (h.digit < 0 && both == null) both = h;   // RELATION: 두 숫자 모두에 해당
            if (any == null) any = h;
        }
        return both != null ? both.body() : any != null ? any.body() : "";
    }

    static String englishName(MapData.Obj o) {
        if (o == null) return "";
        String id = o.id;
        if (id.equals("c_guard_desk")) return "GUARD DESK";
        if (id.equals("s_crate_note")) return "CRATE NOTE";
        if (id.equals("w_toolchest")) return "TOOL CHEST";
        int i = id.indexOf('_');
        String base = i == 1 ? id.substring(2) : id;
        return base.replace('_', ' ').toUpperCase(java.util.Locale.US);
    }

    private String enteredText() {
        StringBuilder b = new StringBuilder();
        int[] en = locks[lockIndex].entered;
        for (int i = 0; i < en.length; i++) {
            if (i > 0) b.append('-');
            b.append(en[i] < 0 ? "__" : two(en[i]));
        }
        return b.toString();
    }

    /** "SUS " + 막대 8칸 + 퍼센트 = 16자. */
    /**
     * LCD 2줄의 의심도: "SUS  45% #######" (16자). 12/11: % 를 앞에 둠. LCD는 줄 처음부터 바뀐 곳까지 다시 쓰므로(JNIDriver lcd_line),
     * 1%마다 바뀌는 숫자가 앞에 있으면 8글자만 쓴다 (예전 "SUS ########  45%"는 매번 16자).
     */
    private String susBar() {
        int pct = Math.round(suspicion);
        String p = pct + "%";
        while (p.length() < 4) p = " " + p;
        StringBuilder b = new StringBuilder("SUS ").append(p).append(' ');
        int cells = Math.round(suspicion * 7 / 100f);
        for (int i = 0; i < 7; i++) b.append(i < cells ? '#' : ' ');
        return b.toString();
    }

    private static String two(long v) { return v < 10 ? "0" + v : String.valueOf(v); }

    private static String pad(String s) {
        if (s.length() >= 16) return s.substring(0, 16);
        StringBuilder b = new StringBuilder(s);
        while (b.length() < 16) b.append(' ');
        return b.toString();
    }

    // =====================================================================
    // 화면 스냅샷 (§4.3)
    // =====================================================================

    private RenderSnapshot buildSnapshot() {
        RenderSnapshot r = new RenderSnapshot();
        r.tMs = now;
        r.phase = phase; r.mode = mode; r.difficulty = difficulty; r.menuIndex = menuIndex;
        r.presentation = presentation; r.kernelButtons = kernelButtons;
        r.titleMenu = titleMenu();
        r.map = mapMode;
        r.lockCount = locks != null ? locks.length : SAFE_COUNT; r.lockIndex = lockIndex;
        if (locks != null && !locks[lockIndex].keypad) {
            Lock l = locks[lockIndex];
            r.digitIndex = digitIndex; r.digitCount = l.code.length;
            r.entered = l.entered.clone();
        } else {
            r.entered = new int[0];
        }
        r.dialValue = dialValue;
        r.lightCovered = lightCovered;
        if (dialLab && inPlay() && mode == Mode.SAFE) {
            int p = profile().ordinal();
            r.lab = true; r.labItem = labItem; r.labProfile = p + 1; r.labDist = distance(); r.labZone = VibTuning.dialZone(p, r.labDist);
            r.labHidden = feelHidden(); r.labSpeed = Math.round(dialSpeed);
            r.labBounds = VibTuning.dialZoneBounds(p);
            r.labVals = new int[VibTuning.LAB_ITEMS];
            for (int i = 0; i < r.labVals.length; i++) r.labVals[i] = VibTuning.labGet(p, i);
        }
        r.suspicion = suspicion;
        r.timeLeftMs = timeLeftMs;
        r.timeLimitMs = (demo ? DEMO_TIME_SEC : versus ? VS_TIME_SEC : mapMode ? difficulty.mapTimeSec : difficulty.timeLimitSec) * 1000L;
        r.demo = demo;
        r.versus = versus;
        if (versus) { r.vsJamLeftMs = vsJamLeft(); r.vsHq = vsHqText(); }
        if (netSeen) r.vs = buildVs();
        boolean playing = inPlay() || phase == Phase.PAUSED;
        if (mapMode) {
            r.guardLevel = playing ? mapLevel : 0;
            r.watching = playing && (seen || watchingNow() || escapeShown());
        } else {
            r.guardLevel = playing ? guard.level() : 0;
            r.watching = playing && guard.watching();
        }
        r.hintText = hintText;
        r.readyLeftMs = phase == Phase.READY ? Math.max(0, READY_MS - (now - phaseStartMs)) : 0;
        r.phaseMs = now - phaseStartMs;
        if (phase == Phase.INTRO) { r.introShot = introShot; r.introShotMs = now - shotStartMs; }
        r.safeStage = SafeStage.DIAL;
        r.wireAngles = NO_WIRES;
        r.pickAttemptMs = NO_ATTEMPT_MS;
        if (mode == Mode.OPENING) {
            r.openingTotalMs = mainOpening() ? MAIN_OPENING_MS : OPENING_MS;
            r.openingMs = Math.min(r.openingTotalMs, clock() - modeStartMs);
            r.openingFrac = r.openingMs / (float) r.openingTotalMs;
        }
        if (phase == Phase.ENDING) {
            r.endShot = endShot; r.endShotMs = Math.max(0, now - endShotStartMs);
            r.endLeadMs = Math.max(0, endShotStartMs - now);
            r.endNoHints = stats.hintCount == 0 && outcome == Outcome.CLEAR;
        }
        r.outcome = outcome; r.score = score;
        r.post = post; r.postRank = postRank; r.postTotal = postTotal;
        r.nickname = record != null && record.nickname != null ? record.nickname : lastName;
        r.board = board; r.recordsTab = recordsTab; r.recordCat = uploads() || phase == Phase.RANKING ? recordCat() : null;
        r.pendingCount = pendingCount; r.boardFresh = boardFresh;
        r.led = lastLed; r.fnd = lastFnd; r.lcd1 = lastL1; r.lcd2 = lastL2;
        r.hintsUsed = stats.hintCount; r.escaped = stats.escaped;
        r.breathWaitMs = inPlay() ? Math.max(0, breathReadyAtMs - now) : 0;
        r.wrongs = stats.wrongCount + stats.keypadWrong; r.violations = stats.caughtCount;
        if (mapMode && room != null) mapSnapshot(r);
        return r;
    }

    private void mapSnapshot(RenderSnapshot r) {
        r.room = room; r.px = px; r.py = py; r.facing = facing; r.moving = moving;
        // 대표 경비원: 같은 방에 있는 첫 경비원, 없으면 '?'·'!'가 뜬 쪽 → 방 거리가 가까운 쪽 (RenderSnapshot 설명)
        int pi = 0, second = -1;
        boolean inRoom = false;
        float best = Float.MAX_VALUE;
        for (int i = 0; i < guardCount; i++) {
            MapGuard g = guards[i];
            if (room.equals(g.room)) {
                if (!inRoom) { inRoom = true; pi = i; } else if (second < 0) second = i;
                continue;
            }
            if (inRoom || guardCount == 1) continue;
            float d = map.roomDistance(g.room, g.x, g.y, room, px, py) - g.icon() * 100000f;
            if (d < best) { best = d; pi = i; }
        }
        MapGuard mguard = guards[pi];
        r.guardCount = guardCount; r.guardIdx = pi;
        r.guardVisible = inRoom;
        r.gx = mguard.x; r.gy = mguard.y; r.gDirDeg = mguard.dirDeg; r.gFacing = mguard.facing(); r.gMoving = mguard.moving;
        r.guardIcon = mguard.icon();
        if (second >= 0) {
            MapGuard g2 = guards[second];
            r.guard2Visible = true;
            r.g2x = g2.x; r.g2y = g2.y; r.g2DirDeg = g2.dirDeg; r.g2Facing = g2.facing(); r.g2Moving = g2.moving;
            r.guard2Icon = g2.icon();
        }
        if (demo && tutText != null && (phase == Phase.PLAYING || phase == Phase.ESCAPE)) {
            r.tutorial = tutText; r.tutStep = tutStep; r.tutSteps = DEMO_STEPS;
            MapData.Obj t = tutObjId != null ? map.get(tutObjId) : null;
            if (t != null && t.room.equals(room)) { r.tutTarget = true; r.tutX = t.cx(); r.tutY = t.cy(); r.tutObj = t.id; }
        }
        r.seen = seen;
        r.escape = escapeShown();
        r.escapeLeftMs = escapeLeftMs;
        r.toolsOwned = toolsOwned; r.keypadOpen = keypadOpen;
        r.toast = toast != null && now < toastUntilMs ? toast : null;
        r.fade = Math.max(0, 1 - (now - doorFadeMs) / (float) DOOR_FADE_MS);
        if (mode == Mode.MAP) {
            MapData.Obj o = nearestInteractable();
            if (o != null) {
                r.iconObj = o.id; r.iconName = englishName(o);
                r.iconKind = o.kind.startsWith("safe") ? "safe" : o.kind.equals("keypad_door") ? "keypad" : "inspect";
                r.iconX = o.cx(); r.iconY = o.y;
            } else if (phase == Phase.ESCAPE) {
                for (MapData.Obj e : map.in(room)) if ("exit".equals(e.kind)) {
                    r.iconObj = e.id; r.iconKind = "exit"; r.iconX = e.cx(); r.iconY = e.y - 20;
                }
            }
        }
        if (focus != null) {
            r.focusId = focus.id; r.focusKind = focus.kind;
            r.focusName = englishName(focus);
            r.focusDust = "inspect_dust".equals(focus.kind);
            r.focusRevealed = revealed.contains(focus.id);
            MapHints.Hint h = hintSlots.get(focus.id);
            r.focusDecoy = h != null && !h.real;
            r.focusText = r.focusRevealed && h != null ? h.text : null;
            r.focusSpot = map.spots.get(focus.inspect != null ? focus.inspect : focus.id);
            if (r.focusDust) {
                if (!r.focusRevealed) r.dustAlpha = 1;
                else if (dustStartMs >= 0) r.dustAlpha = Math.max(0, 1 - (now - dustStartMs) / (float) DUST_CLEAR_MS);
                else r.dustAlpha = 0;
            }
        }
        if (locks != null) r.safeName = lockIndex == 2 ? "safe_main" : "safe_small";
        if (lockIndex == 2 && (mode == Mode.SAFE || mode == Mode.OPENING) && (inPlay() || phase == Phase.PAUSED)) stageSnapshot(r);
        for (MapHints.Hint h : hintSlots.values()) if (h.real) r.hintsTotal++;
        if (mode == Mode.KEYPAD) {
            r.keypadEntered = new int[keyEntered.size()];
            for (int i = 0; i < keyEntered.size(); i++) r.keypadEntered[i] = keyEntered.get(i);
            if (!lightCovered && KEYPAD_ENABLED) for (int k : locks[1].code) r.smudgeMask |= 1 << k;
        }
        if (mode == Mode.RADIO) {
            r.radioSignal = radioSignal();
            r.radioHold = radioHoldMs < 0 ? 0 : Math.min(1f, (now - radioHoldMs) / (float) RADIO_HOLD_MS);
        }
        if (now < patrolShowUntilMs) {
            List<float[]> segs = patrolSegs.get(room);
            if (segs != null) {
                r.patrolSegs = new float[segs.size() * 4];
                for (int i = 0; i < segs.size(); i++) System.arraycopy(segs.get(i), 0, r.patrolSegs, i * 4, 4);
            }
        }
        int n = 0;
        for (Noise z : noises) if (z.room.equals(room)) n++;
        if (n > 0) {
            r.noises = new float[n * 4];
            int i = 0;
            for (Noise z : noises) if (z.room.equals(room)) {
                r.noises[i++] = z.x; r.noises[i++] = z.y; r.noises[i++] = z.radius;
                r.noises[i++] = Math.min(1f, (now - z.t) / (float) NOISE_SHOW_MS);
            }
        }
    }

    /** 메인 금고 화면(1인칭 3D 장면)의 단계 상태. */
    private void stageSnapshot(RenderSnapshot r) {
        r.mainSafe = true;
        r.safeStage = mainStage;
        r.stageMs = clock() - stageStartMs;
        r.drillOn = drillOn;
        r.drillPressure = drillPressure();
        float c = drillZoneCenter();
        r.drillZoneLo = c - drillZoneW / 2; r.drillZoneHi = c + drillZoneW / 2;
        r.drillBand = drillBand();
        r.drillProgress = drillProgress;
        float blur = (drillProgress - DRILL_BLUR_FROM) / DRILL_BLUR_SPAN;
        r.drillBlur = blur < 0 ? 0 : blur > 1 ? 1 : blur;
        r.drillThrough = drillThrough;
        r.drillHeat = drillHeat;
        r.drillLocked = drillLocked();
        r.drillLockFrac = !drillLocked() ? 0 : Math.max(Math.max(0, drillLockUntilMs - now) / (float) drillLockMs(),
                Math.max(0, drillHeat - DRILL_UNLOCK_HEAT) / (1 - DRILL_UNLOCK_HEAT));
        r.glassBreaks = glassBreaks;
        r.chipsAlpha = chipsAlpha();
        r.brushCount = brushCount; r.brushNeeded = BLOW_BRUSH_PRESSES;
        r.wireCount = pickAngles.length; r.wireIndex = wireIndex;
        r.wireAngles = wireAngles;
        r.pickAttempts = pickAttempts; r.pickTurn = pickTurn;
        r.pickSetTurn = 1 - PICK_TOL[di()] / (float) PICK_RANGE;
        r.pickHistAngles = pickHistAngles; r.pickHistTurn = pickHistTurn; r.pickHistCount = pickHistAngles.length;
        if (pickAttemptAtMs >= 0) r.pickAttemptMs = clock() - pickAttemptAtMs;
        r.relockOpen = relockOpen;
    }

    // =====================================================================
    // 관제실 대전 (docs/multiplayer.md §4). net 스레드는 NET_LINK·NET_CMD만 넣고, 판단·응답은 모두 여기서
    // =====================================================================

    /** 웹서버를 열었음 (port 0 = 못 엶). 관제사는 그대로 (같은 서버를 다시 알린 경우). */
    private void onNetLink(int port, int ip) {
        netSeen = true;
        vsIp = ip; vsPort = port;
        if (port == 0) { vsLink = VsState.LINK_NONE; vsOperator = 0; }
        else if (vsOperator == 0) vsLink = VsState.LINK_WAITING;
        else if (vsLink == VsState.LINK_NONE) vsLink = VsState.LINK_CONNECTED;
    }

    /**
     * 폰 명령 (§4.2, §4.6). join: 관제사가 없거나 LOST면(같은 폰이 다시 붙는 경우 포함) 그 폰이 관제사, 아니면 관전자.
     * 관제사의 명령은 무엇이든 신호로 친다 (ALIVE 포함). 관전자의 명령은 NOT HQ.
     */
    private void onNetCmd(int op, int arg, int client) {
        boolean hq = client > 0 && client == vsOperator;
        if (op == GameEvent.NET_JOIN) {
            if (client > 0 && (hq || vsOperator == 0 || vsLink == VsState.LINK_LOST)) {
                vsOperator = client; vsLink = VsState.LINK_CONNECTED; vsHeardMs = now;
                vsReply(client, "OK");
            } else vsReply(client, "NOT HQ");
            return;
        }
        if (!hq) {
            if (op == GameEvent.NET_ORDER || op == GameEvent.NET_JAM || op == GameEvent.NET_IGNORE || op == GameEvent.NET_ROUTE_RESET
                    || (op == GameEvent.NET_ROUTE && (arg < 0 || VsRoute.index(arg) == 0))) vsReply(client, "NOT HQ");   // 경로는 첫 점에만 한 번
            return;   // 관전자의 ALIVE·LEAVE는 아무 일 없음
        }
        vsHeardMs = now;
        if (vsLink == VsState.LINK_LOST) vsLink = VsState.LINK_CONNECTED;   // 같은 관제사의 신호가 다시 옴
        switch (op) {
            case GameEvent.NET_LEAVE:
                vsOperator = 0;
                vsLink = vsPort != 0 ? VsState.LINK_WAITING : VsState.LINK_NONE;
                if (versus && inPlay()) showToast("HQ OFFLINE");
                break;
            case GameEvent.NET_ORDER: vsOrder(client, arg); break;
            case GameEvent.NET_JAM: vsJam(client); break;
            case GameEvent.NET_IGNORE: vsIgnore(client); break;
            case GameEvent.NET_ROUTE: vsRoutePart(client, arg); break;
            case GameEvent.NET_ROUTE_RESET: vsSetRoute(client, null); break;
            default: break;   // ALIVE: 신호만
        }
    }

    /** 관제사 신호가 VS_LINK_TIMEOUT_MS 없으면 LOST. 판은 AI만으로 계속되고 보드에 토스트. */
    private void vsLinkCheck() {
        if (vsLink != VsState.LINK_CONNECTED || now - vsHeardMs <= VS_LINK_TIMEOUT_MS) return;
        vsLink = VsState.LINK_LOST;
        if (versus && inPlay()) showToast("HQ OFFLINE");
    }

    private void vsReply(int client, String msg) { vsMsg = msg; vsMsgTo = client; vsMsgSeq++; }

    /** 관제사 명령을 받는 때: 대전 판의 PLAYING (탈출 중·일시정지·연출 화면은 NOT NOW). */
    private boolean vsCanCommand() { return versus && phase == Phase.PLAYING && guards[0] != null; }

    /** 판마다 (그리고 LOBBY에 들어갈 때) 새로: 전력, 순찰 시계, 반복 판정, 교란, 지시 기록, 난수 (판 시드에서). */
    private void vsResetGame() {
        vsPower = VS_POWER_START;
        vsPunchRoom = null;
        vsRepeatRoom = null; vsRepeatAtMs = NO_TIME;
        vsJamUntilMs = NO_TIME; vsJamStartMs = NO_TIME; vsJamVibMs = 0;
        vsOrders.clear(); vsOrdersArr = NO_ORDERS;
        vsRnd = new Random(seed ^ 0x5653L);
        vsRouteAtMs = NO_TIME;   // 경로 변경 쿨다운은 판마다 새로 (경로 자체는 LOBBY에서 고친 것을 그대로)
    }

    /**
     * NET_ROUTE 한 건 = 경로의 점 하나 (VsRoute.pack). 순서 0부터 차례로 다 모이면 vsSetRoute. 순서가 어긋나거나 arg가 -1이면 BAD ROUTE.
     * net 스레드가 한 요청의 점들을 이어서 넣으므로, 사이에 끼는 것은 다른 명령(ALIVE 등)뿐이다.
     */
    private void vsRoutePart(int client, int arg) {
        if (arg < 0) { vsRouteGot = -1; vsReply(client, "BAD ROUTE"); return; }
        int n = VsRoute.count(arg), i = VsRoute.index(arg);
        if (i == 0) { vsRouteN = n; vsRouteGot = 0; }
        if (n == 0) { vsRouteGot = -1; vsSetRoute(client, new int[0]); return; }   // 빈 경로 → TOO SHORT
        if (vsRouteGot != i || n != vsRouteN) { vsRouteGot = -1; vsReply(client, "BAD ROUTE"); return; }
        vsRouteBuf[vsRouteGot++] = arg;
        if (vsRouteGot < vsRouteN) return;
        vsRouteGot = -1;
        vsSetRoute(client, java.util.Arrays.copyOf(vsRouteBuf, vsRouteN));
    }

    /**
     * 순찰 경로 바꾸기 (§4.7). pts = null이면 기본 순찰로. LOBBY에서는 언제든 (판 시작에 씀), 판 중(PLAYING)에는
     * VS_ROUTE_COOLDOWN_MS마다 한 번, 경비원이 가던 순찰점에 닿은 뒤부터 새 경로. 전력은 안 씀.
     */
    private void vsSetRoute(int client, int[] pts) {
        boolean lobby = versus && phase == Phase.LOBBY;
        if (!lobby && !vsCanCommand()) { vsReply(client, "NOT NOW"); return; }
        if (!lobby && clock() - vsRouteAtMs < VS_ROUTE_COOLDOWN_MS) { vsReply(client, "COOLDOWN"); return; }
        if (pts != null) {
            String err = VsRoute.check(map, pts);
            if (err != null) { vsReply(client, err); return; }
        }
        vsRoute = pts == null ? null : VsRoute.points(pts);
        if (!lobby) {
            guards[0].setRoute(vsRoute != null ? vsRoute : map.patrol());
            vsRouteAtMs = now;
            vsLog("ROUTE");   // 도청하면 도둑에게도 보임 (경로 표시는 경비원이 실제로 바꾼 뒤에 새 경로로)
        }
        vsReply(client, "OK");
    }

    /** 지시 기록 (새것부터 VS_ORDER_KEEP개). 폰 화면과 보드 도청(vsHq)이 같이 씀. */
    private void vsLog(String s) {
        vsOrders.add(0, s);
        while (vsOrders.size() > VS_ORDER_KEEP) vsOrders.remove(vsOrders.size() - 1);
        vsOrdersArr = vsOrders.toArray(new String[vsOrders.size()]);
    }

    /** 같은 방을 VS_REPEAT_MS 안에 다시 지시하는 중. */
    private boolean vsRepeat(String r) { return r.equals(vsRepeatRoom) && clock() - vsRepeatAtMs < VS_REPEAT_MS; }

    /** order(room): 경비원이 그 방 지시 지점에 가서 둘러보고 순찰로. 경비원이 도둑이나 빛을 보는 중이면 AI가 먼저라 NOT NOW. */
    private void vsOrder(int client, int roomIdx) {
        MapGuard g = vsCanCommand() ? guards[0] : null;
        if (g == null || roomIdx < 0 || roomIdx >= VsState.ROOMS.length || g.seeing() || g.lightSeen() || g.state == MapGuard.State.CHASE) {
            vsReply(client, "NOT NOW");
            return;
        }
        String r = VsState.ROOMS[roomIdx];
        int cost = VS_ORDER_COST * (vsRepeat(r) ? 2 : 1);
        if (vsPower < cost) { vsReply(client, "NO POWER"); return; }
        vsPower -= cost;
        vsRepeatRoom = r; vsRepeatAtMs = now;
        // 안쪽 방(vault)인데 키패드 문이 닫혀 있으면 창고의 문 앞으로 (관제사에게 문 상태를 알려 주지 않음)
        boolean shut = "vault".equals(r) && !keypadOpen;
        int[] p = shut ? VS_KEYPAD_POINT : VS_ORDER_POINTS[roomIdx];
        g.order(shut ? "storage" : r, p[0], p[1], now);
        vsLog(r.toUpperCase(java.util.Locale.US));
        vsReply(client, "OK");
    }

    /** jam: VS_JAM_MS 동안 진동 교란 (쿨다운은 교란 시작부터). 맞았는지는 관제사에게 알려 주지 않음. */
    private void vsJam(int client) {
        if (!vsCanCommand()) { vsReply(client, "NOT NOW"); return; }
        if (now < vsJamStartMs + VS_JAM_COOLDOWN_MS) { vsReply(client, "COOLDOWN"); return; }
        if (vsPower < VS_JAM_COST) { vsReply(client, "NO POWER"); return; }
        vsPower -= VS_JAM_COST;
        vsJamStartMs = now; vsJamUntilMs = now + VS_JAM_MS; vsJamVibMs = now;
        vsLog("JAM");
        vsReply(client, "OK");
        updateVib();   // 금고 화면이면 바로 엉터리 진동
    }

    /** ignore: 경비원이 소음을 듣고 가는 중이면 바로 순찰로. 아니면 NOT NOW. */
    private void vsIgnore(int client) {
        if (!vsCanCommand() || !guards[0].noiseDriven()) { vsReply(client, "NOT NOW"); return; }
        if (vsPower < VS_IGNORE_COST) { vsReply(client, "NO POWER"); return; }
        vsPower -= VS_IGNORE_COST;
        guards[0].ignoreNoise();
        vsLog("IGNORE");
        vsReply(client, "OK");
    }

    /** 순찰 시계 (§4.3): 경비원이 PATROL로 순찰점에 닿았고 그 방이 마지막으로 찍은 방과 다르면 전력 +VS_PUNCH_POWER. */
    private void vsPunch() {
        if (guards[0].route() != segsRoute) buildPatrolSegs();   // 경비원이 새 경로로 바꿈: 도청 화면의 경로도
        String a = guards[0].popArrival();
        if (a == null || a.equals(vsPunchRoom)) return;
        vsPunchRoom = a;
        vsPower = Math.min(VS_POWER_MAX, vsPower + VS_PUNCH_POWER);
    }

    /** 진동 교란이 남은 시간 (대전 판 중에만, 일시정지 중에는 멈춤). */
    private long vsJamLeft() {
        if (!versus || !(inPlay() || phase == Phase.PAUSED)) return 0;
        return Math.max(0, vsJamUntilMs - clock());
    }

    /** 지금 금고 화면 진동을 교란 중 (Mode.SAFE, 어느 단계든). */
    private boolean jamVib() { return versus && inPlay() && mode == Mode.SAFE && now < vsJamUntilMs; }

    /** 교란 진동 하나: 멈춤 / 아무 세기 / 아무 박자 (판 시드 난수, 다이얼과 무관). VIB_TICK은 다이얼 틱 소리가 나므로 안 씀. */
    private OutputCmd jamNoise() {
        switch (vsRnd.nextInt(3)) {
            case 0: return OutputCmd.vibStop();
            case 1: return OutputCmd.vibLevel(15 + vsRnd.nextInt(76));
            default: return OutputCmd.vibPattern(10 + vsRnd.nextInt(70), 10 + vsRnd.nextInt(70), 0, 30 + vsRnd.nextInt(71));
        }
    }

    /** 무전 도청 (§4.5): 순찰 경로를 보여 주는 동안 "HQ> WORKROOM, JAM" (최근 VS_ORDER_LOG개, 새것부터). 그 뒤 지시도 바로 반영. */
    private String vsHqText() {
        if (!(inPlay() || phase == Phase.PAUSED) || clock() >= patrolShowUntilMs) return null;
        if (vsOrders.isEmpty()) return "HQ> NO ORDERS";
        StringBuilder b = new StringBuilder("HQ> ");
        for (int i = 0; i < Math.min(VS_ORDER_LOG, vsOrders.size()); i++) { if (i > 0) b.append(", "); b.append(vsOrders.get(i)); }
        return b.toString();
    }

    /** 폰에 보낼 상태 (§5.3). 대전 판이 아니면 마지막 판 값에 phase = "TITLE", 연결·응답만 새로. */
    private VsState buildVs() {
        VsState v = vsIdle;
        // 대전 판이 아니면 바뀐 것(연결·응답)이 없을 때 지난 것을 그대로 (보통 판에서 이벤트마다 새로 만들지 않게)
        if (!versus && v != null && v.link == vsLink && v.ip == vsIp && v.port == vsPort && v.operator == vsOperator && v.msgSeq == vsMsgSeq) return v;
        if (versus) { v = new VsState(); fillVs(v); vsLast = v; }
        else { v = vsLast != null ? vsLast.copy() : new VsState(); v.phase = "TITLE"; v.jamLeft = 0; }
        v.link = vsLink; v.ip = vsIp; v.port = vsPort; v.operator = vsOperator;
        v.msg = vsMsg; v.msgTo = vsMsgTo; v.msgSeq = vsMsgSeq;
        vsIdle = versus ? null : v;
        return v;
    }

    private void fillVs(VsState v) {
        boolean lobby = phase == Phase.LOBBY, playing = inPlay() || phase == Phase.PAUSED;
        long c = clock();
        v.phase = phase.name();
        v.timeLimit = VS_TIME_SEC * 1000L;
        v.timeLeft = lobby ? v.timeLimit : timeLeftMs;
        v.escapeLeft = lobby ? 0 : escapeLeftMs;
        v.suspicion = lobby ? 0 : Math.round(suspicion);
        v.power = vsPower;
        if (vsRepeatRoom != null && c - vsRepeatAtMs < VS_REPEAT_MS) { v.repeatRoom = vsRepeatRoom; v.repeatLeft = VS_REPEAT_MS - (c - vsRepeatAtMs); }
        v.jamLeft = vsJamLeft();
        v.jamCooldown = Math.max(0, vsJamStartMs + VS_JAM_COOLDOWN_MS - c);
        MapGuard g = guards[0];
        if (lobby || g.room == null) {   // 판 전: 경비원 시작 자리
            MapData.Obj s = map.get("guard_start");
            if (s == null) s = map.patrol().get(0);
            v.guardRoom = s.room; v.guardX = s.x; v.guardY = s.y; v.guardDir = 90;
        } else {
            v.guardRoom = g.room; v.guardX = Math.round(g.x); v.guardY = Math.round(g.y);
            v.guardDir = ((Math.round(g.dirDeg) % 360) + 360) % 360;
            v.guardState = g.state.name(); v.guardIcon = g.icon(); v.guardOrdered = g.ordered();
        }
        if (!lobby) {
            int n = 0;
            for (Noise z : noises) if (c - z.t <= NOISE_SHOW_MS) n++;
            if (n > 0) {
                v.noiseCount = n;
                v.noiseRoom = new String[n]; v.noiseX = new int[n]; v.noiseY = new int[n]; v.noiseR = new int[n]; v.noiseAge = new float[n];
                int i = 0;
                for (Noise z : noises) if (c - z.t <= NOISE_SHOW_MS) {
                    v.noiseRoom[i] = z.room; v.noiseX[i] = Math.round(z.bx); v.noiseY[i] = Math.round(z.by); v.noiseR[i] = z.radius;
                    v.noiseAge[i] = Math.max(0, Math.min(1f, (c - z.t) / (float) NOISE_SHOW_MS));
                    i++;
                }
            }
            // 안개: 경비원이 보는 중 · 빛을 알아챈 중 · 탈출 중에만 도둑 자리
            String why = !playing || room == null ? null : seen ? "SEEN" : lightNoticed ? "LIGHT" : escapeShown() ? "ESCAPE" : null;
            if (why != null) { v.thiefWhy = why; v.thiefRoom = room; v.thiefX = Math.round(px); v.thiefY = Math.round(py); }
            v.orders = vsOrdersArr;
            v.outcome = outcome == Outcome.NONE ? null : outcome.name();
        }
        // 순찰 경로 (§4.7): 관제사가 정한 것 (판 중에 바꿨으면 경비원이 아직 옛 경로여도 새 경로)
        List<MapData.Obj> rt = vsRoute != null ? vsRoute : map.patrol();
        Object key = vsRoute != null ? vsRoute : map;
        if (vsRouteArrOf != key) {
            vsRouteArrOf = key;
            int n = rt.size();
            vsRouteRoom = new String[n]; vsRouteX = new int[n]; vsRouteY = new int[n];
            for (int i = 0; i < n; i++) { MapData.Obj o = rt.get(i); vsRouteRoom[i] = o.room; vsRouteX[i] = o.x; vsRouteY[i] = o.y; }
        }
        v.routeRoom = vsRouteRoom; v.routeX = vsRouteX; v.routeY = vsRouteY;
        v.routeCustom = vsRoute != null;
        v.routeWait = playing && g.routePending();
        v.routeCooldown = playing ? Math.max(0, vsRouteAtMs + VS_ROUTE_COOLDOWN_MS - c) : 0;
    }

    // 테스트용
    int[] pickAnglesForTest() { return pickAngles; }
    float drillRateForTest() { return drillRate; }
    Lock lockForTest(int i) { return locks[i]; }
    CycleGuard guardForTest() { return guard; }
    MapGuard mapGuardForTest() { return guards[0]; }
    MapGuard mapGuardForTest(int i) { return guards[i]; }
    int guardCountForTest() { return guardCount; }
    Stats statsForTest() { return stats; }
    long seedForTest() { return seed; }
    int radioTargetForTest() { return radioTarget; }
    Map<String, MapHints.Hint> hintsForTest() { return hintSlots; }
    float[] playerForTest() { return new float[] { px, py }; }
    String roomForTest() { return room; }
    void placeForTest(String r, float x, float y) { room = r; px = x; py = y; }

    /** GameEvent.debugPlace: 맵 판에서만 (화면 캡처용). */
    private void debugPlace(GameEvent e) {
        if (map == null || !mapMode || !inPlay()) return;
        if (e.c == 2) { if (phase == Phase.PLAYING && mode == Mode.MAP) startEscape(); return; }   // 경보·탈출 장면
        if (e.a < 0 || e.a >= map.rooms.size()) return;
        String r = map.rooms.get(e.a);
        float x = e.b >> 16, y = e.b & 0xffff;
        if (e.c == 0) { if (mode == Mode.MAP) placeForTest(r, x, y); }
        else guards[0].placeForTest(r, x, y, e.f);
    }
    float suspicionForTest() { return suspicion; }
    void noiseForTest(String r, float x, float y, int radius) { noise(r, x, y, radius); }
    void openKeypadForTest() { openKeypad(); }
    void vsPowerForTest(int p) { vsPower = p; }
    Map<String, List<float[]>> patrolSegsForTest() { return patrolSegs; }
}
