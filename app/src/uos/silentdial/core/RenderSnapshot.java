package uos.silentdial.core;

import java.util.List;

/**
 * GameEngine → 렌더 스레드 화면 상태 (game-schema.md §3.2, §4.3).
 * 엔진이 매번 새로 만들어 채운 뒤 volatile 참조로 넘긴다. 넘긴 뒤에는 아무도 고치지 않는다.
 */
public final class RenderSnapshot {
    public long tMs;
    public Types.Phase phase;
    public Types.Mode mode;
    public Types.Difficulty difficulty;
    public int menuIndex;              // TITLE: 0 시작 1 방법 2 랭킹 / DIFFICULTY: 난이도 순서
    public boolean presentation;       // 발표 모드 (§8.4)
    public boolean kernelButtons;      // 뗌 이벤트가 오는 수정 드라이버인지 (아니면 화면 구석 터치로 일시정지)

    // 금고
    public int lockIndex, lockCount;
    public int digitIndex, digitCount;
    public int[] entered;              // 지금 금고의 확정값, 미입력 -1
    public int dialValue;              // 0..DIAL_MAX
    public boolean lightCovered;       // 손전등 꺼짐 → 흑백 + 어둡게
    public float suspicion;            // 0..100
    public long timeLeftMs, timeLimitMs;
    public int guardLevel;             // 0..4 → 문틈 빛줄기 세기
    public boolean watching;           // 붉은 비네트
    // 다이얼 시험 모드 (12/17): 금고 화면 아래 조절 표. labVals = VibTuning.labGet 14개, labItem = 고른 칸, labZone = 지금 다이얼의 단계
    public boolean lab, labHidden;   // labHidden = 빨리 돌려서 거리를 숨기는 중 (VibTuning dial.fast)
    public int labItem, labZone, labDist, labProfile, labSpeed;   // labSpeed = 다이얼 속도 칸/초
    public int[] labVals, labBounds;   // labBounds = 단계 경계 far,low,mid (표의 칸 수 안내)
    public String hintText;            // 보이는 동안만 (예: "3x"), 아니면 null
    public long readyLeftMs;           // READY 남은 시간
    public long phaseMs;               // 지금 화면(phase)에 들어온 뒤 지난 시간 (화면 전환 연출)
    public int introShot;              // INTRO: 지금 샷 (IntroScript.of(map))
    public long introShotMs;           // INTRO: 지금 샷이 시작된 뒤 지난 시간
    public float openingFrac;          // OPENING 진행 0→1

    // 결과·랭킹
    public Types.Outcome outcome;
    public int score;
    // 온라인 기록 (web-server/PLAN.md §5, 12/11 EEPROM 랭킹을 대신함)
    public int post;                   // GameEngine.POST_*: 묻기 / 이름 입력 / 보내는 중 / 저장됨 / 나중에 보냄 / 거절 / 오프라인 판 / 안 올림
    public int postRank, postTotal;    // 저장됨: 그 종류에서 몇 등 / 몇 명
    public String nickname;            // 올린 이름 (없으면 지난번 이름)
    public Leaderboard board;          // 서버 기록판 (캐시)
    public int recordsTab;             // RECORDS 화면 탭 (Leaderboard.CATS 칸)
    public String recordCat;           // 이 판의 기록 종류 (Leaderboard.CATS), 올리지 않는 판이면 null
    public int pendingCount;           // 아직 못 보낸 기록 수
    public boolean boardFresh;         // 기록판을 방금 서버에서 받음 (false = 캐시·오프라인)

    // 맵 버전 (game-schema §5.7~§5.12). map=false면 아래는 비어 있음
    public boolean map;                // 이 판(또는 고른 메뉴)이 맵 버전
    public String[] titleMenu;
    public String room;
    public float px, py;               // 플레이어 발 위치 (방 픽셀)
    public int facing;                 // 0 아래 1 왼쪽 2 오른쪽 3 위 (스프라이트 줄)
    public boolean moving;
    public boolean guardVisible;       // 경비원이 같은 방에 있음
    public float gx, gy, gDirDeg;
    public int gFacing, guardIcon;     // guardIcon: 0 없음 1 '?' 2 '!'
    public boolean gMoving;
    public boolean seen;               // 경비원에게 보이는 중
    public String iconObj, iconKind;   // 가까운 물건과 아이콘 (inspect, safe, keypad, exit)
    public float iconX, iconY;
    public String focusId, focusKind;  // INSPECT / SAFE / KEYPAD / RADIO 대상
    public boolean focusDust, focusRevealed, focusDecoy;
    public float dustAlpha;            // 먼지 층 불투명도 1→0
    public String focusText;           // 드러난 힌트 글씨 (없으면 null)
    public MapData.Spot focusSpot;     // inspect.csv 글씨 자리
    public String focusName;           // 영어 이름
    public int[] keypadEntered;        // 누른 키 (버튼 id)
    public int smudgeMask;             // 손전등이 켜져 있을 때 지문이 보이는 키 (bit = 버튼 id)
    public float radioSignal, radioHold;   // 0..1
    public float[] patrolSegs;         // 지금 방의 순찰 경로 선분 x1,y1,x2,y2,... (표시 중일 때만)
    public float[] noises;             // 지금 방의 소음 원 x,y,반경,나이(0..1),...
    public float fade;                 // 문을 지날 때 어두워짐 0..1
    public long escapeLeftMs;
    public boolean escape;             // 탈출 중
    public boolean toolsOwned, keypadOpen;   // toolsOwned: 작은 금고의 연장 주머니(드릴·철사)를 얻음 (12/09, 청진기 없앰)
    public String safeName;            // SAFE 화면 그림: safe_small / safe_main
    public String toast;               // 잠깐 보이는 한 줄 (힌트 기록, 연장 주머니 획득)
    public int hintsUsed;
    public boolean escaped;
    public long breathWaitMs;          // 입김을 다시 감지할 수 있을 때까지 (0이면 준비됨, §5.8)

    // 그리기 연출용 (읽기만, 규칙에는 쓰지 않음)
    public String iconName;            // 가까운 물건(iconObj)의 영어 이름 (안내 칩)
    public int hintsTotal;             // 이 판의 진짜 힌트 수 (HUD: 찾은 수 hintsUsed / 전체)
    public int wrongs;                 // 틀린 횟수 (금고 + 키패드): 늘어나는 순간 화면이 흔들림
    public int violations;             // 감시 중 적발 횟수: 늘어나는 순간 붉게 번쩍

    // 경비원이 2명일 때 (HARD). 위의 gx·gy·guardIcon…은 "대표" 경비원: 같은 방에 있는 경비원(둘 다면 번호가 앞선 쪽),
    // 같은 방에 없으면 '?'·'!'가 뜬 쪽 → 가까운 쪽. 아래는 같은 방에 둘 다 있을 때의 나머지 한 명.
    public int guardCount;             // 이 판의 경비원 수
    public int guardIdx;               // 대표 경비원 번호 (바뀌면 그리기 쪽이 캐릭터를 맞바꿈)
    public boolean guard2Visible;
    public float g2x, g2y, g2DirDeg;
    public int g2Facing, guard2Icon;
    public boolean g2Moving;

    // 데모 (타이틀 DEMO, §5.14): 지금 할 일 안내
    public boolean demo;
    public String tutorial;            // 안내 글 (줄 바꿈 '\n', 최대 2줄). 없으면 null
    public int tutStep, tutSteps;      // 지금 단계 / 전체 (1부터)
    public boolean tutTarget;          // 지금 방에 가야 할 곳이 있음
    public float tutX, tutY;           // 그 자리 (방 픽셀)
    public String tutObj;              // 그 물건 id (가까이 가서 안내 칩이 뜨면 표시를 겹치지 않게)

    // ---- 메인 금고 4단계 (docs/upgrade.md §3). mainSafe=false면 아래는 기본값 ----
    public boolean mainSafe;           // 지금 금고 화면(SAFE/OPENING)이 맵 버전 메인 금고 → 1인칭 3D 장면
    public Types.SafeStage safeStage;  // SAFE 화면의 단계 (작은 금고·금고만 버전은 늘 DIAL). null 아님
    public long stageMs;               // 이 단계에 들어온 뒤 지난 시간 (단계 전환 카메라 연출)
    // DRILL
    public boolean drillOn;            // 드릴 방아쇠를 누르고 있음 (날이 돌고 있음)
    public float drillPressure;        // 다이얼로 정한 드릴 강도 0..1
    public float drillZoneLo, drillZoneHi;   // 적정(녹색) 구간 0..1 (HARD는 천천히 움직임)
    public int drillBand;              // 강도가 구간보다 −1 낮음 / 0 안 / +1 높음 (drillOn일 때만 뜻이 있음)
    public float drillProgress;        // 천공 진행 0..1 (참값). drillBlur > 0이면 화면에는 흐리게만 보여 줄 것
    public float drillBlur;            // 0 = 또렷 → 1 = 판별 불가 (DRILL_BLUR_FROM 뒤)
    public boolean drillThrough;       // 관통함: 날이 헛돌고 있고 아직 빼지 않음 (이 상태가 길면 유리 파손)
    public float drillHeat;            // 과열 0..1 (구간 안이면 천천히, 구간보다 세면 빨리 오름)
    public boolean drillLocked;        // 과열 잠금: 드릴이 꺼졌고 잠시 안 돎 (12/09)
    public float drillLockFrac;        // 잠금이 풀릴 때까지 남은 비율 1 → 0 (시간·식는 열 가운데 늦은 쪽)
    public int glassBreaks;            // 보호 유리를 깬 횟수: 늘어나는 순간 파손 연출
    // BLOW
    public float chipsAlpha;           // 구멍을 덮은 쇳가루 1 → 0
    public int brushCount, brushNeeded;   // 좌·우 버튼으로 쓸어 낸 횟수 / 필요한 횟수
    // PICK
    public int wireCount, wireIndex;   // 철사 전체 수 / 지금 잡고 있는 철사 (= 고정된 수)
    public float[] wireAngles;         // 이미 고정된 철사들의 각도 (다이얼 값 0..DIAL_MAX). 없으면 길이 0
    public int pickAttempts;           // 텐션 렌치로 돌려 본 횟수: 늘어나는 순간 실린더 회전 연출
    public float pickTurn;             // 마지막 시도에서 실린더가 돌아간 정도 0..1 (1 = 끝까지 = 고정)
    public long pickAttemptMs;         // 마지막 시도 뒤 지난 시간 (시도가 없었으면 큰 값)
    public float pickSetTurn = 1;      // 이 가까운 정도(pickTurn) 이상이면 고정됨 (= 1 − 허용 오차 / PICK_RANGE): 막대의 "SET" 눈금
    private static final int[] NO_INTS = new int[0];
    private static final float[] NO_FLOATS = new float[0];
    // 지금 철사의 지난 빗나간 시도 (오래된 것부터, 고정되면 지움). EASY·DEMO만, HARD는 늘 0개. 엔진이 시도마다 새로 만든 배열을 같이 씀
    public int[] pickHistAngles = NO_INTS;   // 그때의 다이얼 값
    public float[] pickHistTurn = NO_FLOATS; // 그때의 pickTurn (= 점의 밝기)
    public int pickHistCount;
    public boolean relockOpen;         // 보조 걸쇠가 풀림 (DIAL 단계)
    // OPENING (메인 금고는 길고 여러 박자: 빗장 → 손잡이 → 문 → 장부·편지 → 경보)
    public long openingMs, openingTotalMs;

    // ---- 엔딩 컷 (Phase.ENDING, core/EndingScript) ----
    public int endShot;                // EndingScript.of(outcome)의 지금 장면
    public long endShotMs;             // 그 장면이 시작된 뒤 지난 시간 (리드인 동안은 0)
    public long endLeadMs;             // 성공 엔딩의 리드인이 남은 시간 (EndingScript.LEAD_IN_MS → 0, 그 밖에는 0): 게임 장면이 검게 닫히는 중
    public boolean endNoHints;         // 힌트 없이 성공 (편지에 한 줄 더)

    // 보드 출력 미러 (발표 모드에서 화면 위쪽 띠)
    public int led;
    public String fnd, lcd1, lcd2;

    // ---- 관제실 대전 (타이틀 VERSUS, docs/multiplayer.md) ----
    public boolean versus;             // LOBBY와 대전 판 동안 (타이틀로 돌아갈 때까지). 결과 화면은 outcome으로 THIEF WINS(CLEAR) / HQ WINS
    public VsState vs;                 // 엔진이 NET_LINK를 한 번이라도 받았으면 늘 있음 (대전 판이 아니면 vs.phase = "TITLE"). 없으면 null
    public String vsHq;                // 무전 도청 성공 뒤 PATROL_SHOW_MS 동안 "HQ> WORKROOM, JAM" (최근 지시 VS_ORDER_LOG개), 아니면 null
    public long vsJamLeftMs;           // 진동 교란이 남은 시간 (없으면 0)
}
