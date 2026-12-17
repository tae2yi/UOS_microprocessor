# 사일런트 다이얼 — 게임 Schema

> 게임 상태 구조, 이벤트/메시지, 상태 전이, 장치별 입출력 매핑, 저장 데이터 형식을 정의합니다.
> 개요는 [project-overview.md](project-overview.md)를 봅니다.
>
> 표시 규칙: **[확정 필요]** 는 보드 점검 후 정할 값, **(잠정)** 은 밸런스 조정으로 바뀔 수 있는 값입니다.
> 코드에서는 모든 수치를 `GameConfig` 한 곳에 모아 두고 이 문서와 같은 이름을 씁니다.
>
> **12/05 최종 설계:** [story.md](story.md)의 맵 버전을 반영했습니다. 이번에 정한 것의 목록은 [project-overview.md §10](project-overview.md#10-최종-설계-결정-1205), 그림·좌표와의 약속은 [interface-contract.md](interface-contract.md)에 있습니다.

---

## 1. 게임 규칙 요약

같은 `GameEngine`이 설정값 `MAP_ENABLED`에 따라 두 가지 판으로 돕니다. **금고만 버전을 먼저 완성**하고, 맵 버전을 그 위에 얹습니다 ([story.md §8](story.md#8-제작-우선순위-1205-확정)).

| | 금고만 버전 (`MAP_ENABLED=false`) | 맵 버전 (`MAP_ENABLED=true`) |
|---|---|---|
| 용도 | 첫 완성 목표. 이것만으로 발표 가능 | 최종 목표 |
| 잠금 | 다이얼 금고 3개를 차례로 | 작은 금고(다이얼) · 키패드 문 · 메인 금고(다이얼) (§5.10) |
| 이동 | 없음 (금고 화면만) | 방 4개를 버튼으로 걸어 다님 (§5.7) |
| 경비원 | 고정 주기 순찰 `CycleGuard` (§5.3.1) | 맵 위를 순찰하는 `MapGuard` (§5.3.2) |
| 힌트 | 금고에 입김 → 현재 숫자의 십의 자리 (금고당 1회) | 물건을 살피고 입김 → 범위·자릿수 등, LCD에 메모로 남음 (§5.9) |
| 청진기 | 없음 (12/09에 없앰) | 없음. 작은 금고 보상은 할아버지의 연장 주머니(드릴·철사, 12/09) |
| 끝 | 3개 열면 CLEAR (마지막 금고에 마스터 장부) | 메인 금고(마스터 장부) → 경보 → 탈출 (§5.11) → 출구 도착 시 CLEAR |
| 무전 도청 | 없음 | 경비원 책상의 무전기를 다이얼로 맞춰 순찰 경로 힌트 (§5.12, 우선순위 3) |

공통 규칙:

1. 다이얼(VR)을 돌리면 현재 숫자와 정답의 거리에 따라 진동이 달라진다 (§5.5). 정답이라 생각하면 **확정 버튼**. 맞으면 다음 숫자로, 틀리면 의심도 +`WRONG_PENALTY`.
2. 다이얼 회전 속도가 `NOISE_SPEED`를 넘으면 소음 → 의심도가 오른다. 금고만 버전은 순찰 시계가 당겨지고, 맵 버전은 경비원이 소리를 듣고 온다.
3. CDS는 플레이어의 **손전등**이다. 가리면 꺼진다. 꺼져 있으면 경비원에게 잘 보이지 않지만 화면도 거의 보이지 않는다.
4. 경비원이 지켜보는 동안 **CDS를 가리고 다이얼을 멈춰야** 한다. 어기면 의심도가 크게 오른다. 맵 버전에서는 경비원 시야 안에서 보이는 동안에도 의심도가 오른다.
5. ~~청진기~~: 12/09에 없앴습니다 (금고 화면의 위 버튼은 아무것도 안 함). 아래 절의 청진기 언급(`STETHO_*`, `stetho*` 필드, 점수 감점)은 모두 옛 기록이고, EEPROM `flags` bit1은 자리만 남아 늘 0입니다.
6. 종료 조건: CLEAR / 의심도 100 또는 탈출 중 경비원에게 닿음 (CAUGHT) / 남은 시간 0 (TIMEOUT).
7. 화면 글자는 **영어**입니다 (12/05 변경, 한글 글꼴을 넣지 않기 위해). LCD·FND는 원래부터 영문·숫자.

---

## 2. 게임 설정값 (`GameConfig`)

| 이름 | 기본값 | 단위 | 비고 |
|---|---|---|---|
| `SAFE_COUNT` | 3 | 개 | |
| `DIFFICULTY` | NORMAL | — | EASY / NORMAL / HARD (12/06: EXTREME을 없애고 그 내용이 HARD가 됨). TITLE에서 선택 (§5.6, §5.10, §8.1). 타이틀의 DEMO는 EASY 고정 (§5.14) |
| `DIGITS_PER_SAFE` | 난이도별 1~2 | 개 | **최대 2** (12/04 결정). 값은 §5.6 |
| `DIAL_MAX` | 99 | — | 실측: VR 노이즈 표준편차 1.9, 칸 폭 37 → 99 유지 (12/04) |
| `TIME_LIMIT_SEC` | 300 | 초 | 난이도별 (§5.6, 잠정) |
| `VR_CHANNEL` | 4 | ADC ch | 실측 확정 (12/04) |
| `VR_RAW_MIN` / `VR_RAW_MAX` | 54 / 3739 | raw | 실측 양 끝값 (12/04) |
| `VR_FILTER_N` | 4 | 샘플 | 이동평균 길이. 실측상 필터 없이도 떨림이 없어 2로 줄여도 됨 |
| `DIAL_HYSTERESIS` | 0.4 | 칸 | 칸 경계에서 숫자가 떨리는 것 방지 |
| `CDS_CHANNEL` | 3 | ADC ch | 실측 확정 (ch0 아님, 12/04) |
| `CDS_COVER_RATIO` / `CDS_EXPOSE_RATIO` | 0.6 / 0.8 | 밝음 기준 대비 | 고정 raw 대신 READY 단계에서 밝음 기준(`cdsBright`)을 재고 `raw < 0.6×기준` 가림, `raw > 0.8×기준` 노출. 실측 밝음 약 3450 → 약 2070 / 2760. 반쯤 가리면 1600~2000, 손 그림자만으로 3140 (12/04) |
| `NOISE_SPEED` | 40 | 칸/초 | (잠정) |
| `DIAL_SPEED_WINDOW_MS` | 200 | ms | 다이얼 속도 = 이 시간 동안 움직인 칸 ÷ 시간 (#31) |
| `NOISE_GAIN` | 0.5 | 의심도/칸 | 초과 속도에 비례 (잠정) |
| `WRONG_PENALTY` | 10 | 의심도 | (잠정) |
| `CAUGHT_MOVE_PENALTY` | 30 | 의심도 | 감시 중 다이얼 움직임 (잠정) |
| `CAUGHT_LIGHT_PENALTY` | 30 | 의심도 | 감시 중 CDS 노출 (잠정) |
| `SUSPICION_DECAY` | 1 | 의심도/초 | 조용히 있으면 서서히 감소 (잠정) |
| ~~`GUARD_INTERVAL_SEC`~~ | ~~15 ~ 30~~ | 초 | **12/05 폐기.** 금고만 버전은 고정 주기 `CYCLE_GUARD_*`(§2.1), 맵 버전은 `MapGuard` |
| ~~`GUARD_WARN_STEP_MS`~~ | ~~1000~~ | ms | **12/05 폐기.** `CYCLE_GUARD_STEPS_MS`로 대체 |
| ~~`GUARD_WATCH_MS`~~ | ~~3000~~ | ms | **12/05 폐기.** 금고만 버전은 주기의 마지막 구간(26~28.4초)이 감시 |
| `BREATH_DELTA_RH` | 8 | %RH | 실측: 입김 1회 +38.6%RH, +8% 도달 0.6초 (12/04) |
| `BREATH_REARM_RH` | 8 | %RH | 기준선+이 값 아래로 내려오면 다시 감지 가능 (실측 약 29초). 기준선 완전 복귀는 46초 |
| `BREATH_BASELINE_SEC` | 10 | 초 | 습도 기준선(이동평균) 창 |
| ~~`STETHO_COUNT` / `STETHO_DURATION`~~ | — | — | 12/09에 없앰 |
| `VIB_LEVELS` | 3 | 단계 | 실측: 40% vs 70% 블라인드 6/6 (12/04) |
| `VIB_PROFILE` | §5.5 P1~P4 | — | 거리별 진동 방식. 처음 생각한 30/50/70%는 체험 결과 "너무 쉬움"이라 폐기 (12/04 dialsim) |
| `VIB_PWM_PERIOD_US` | 100 | us | 10kHz. 주파수가 높을수록 PWM 소리가 작고 10kHz가 가장 조용 (12/04) |
| `VIB_TICK_MS` | 10 | ms | 칸 넘어갈 때 틱(세기 100%). 5ms부터 느껴지고, 체험상 세기 적당 (12/04) |
| `VIB_MIN_DUTY` | 20 | % | 200Hz에서 20%부터 느껴짐. 10kHz 커널 PWM에서 재확인 |


### 2.1 맵 버전과 새 규칙 설정값 (12/05)

| 이름 | 기본값 | 단위 | 비고 |
|---|---|---|---|
| `MAP_ENABLED` | true | — | false면 금고만 버전 |
| `KEYPAD_ENABLED` | true | — | false면 작은 금고를 열 때 키패드 문도 같이 열림 (우선순위 2) |
| `ESCAPE_ENABLED` | true | — | false면 메인 금고를 열면 바로 CLEAR (우선순위 2) |
| `ENGINE_TICK_MS` | 25 | ms | 12/11: 50 → 25. 렌더 스레드는 최신 스냅샷을 그대로 그려서 (보간 없음) 걷기가 틱마다 끊기고 늦었음 (§3.2) |
| `PLAYER_SPEED` | 220 | px/초 | 화면 가로 기준. 세로는 × `VERTICAL_SCALE` (잠정) |
| `VERTICAL_SCALE` | 0.82 | — | 카메라 55° 기준 ([work-split.md §5.1.1](work-split.md#511-맵-시점-규칙-1205-확정)) |
| `PLAYER_FOOT_W` / `PLAYER_FOOT_H` | 40 / 20 | px | 플레이어 발 충돌 상자 |
| `STEP_PX` | 40 | px | 버튼 드라이버 수정 전(뗌 이벤트 없음) 한 번 누를 때 이동 거리 |
| `INTERACT_PX` | 60 | px | 물건 발자국과 이 거리 안이면 조사·열기 가능 |
| `LIGHT_RADIUS_PX` | 260 | px | 손전등이 켜져 있을 때 밝은 원 반경 (화면 효과) |
| `BUMP_NOISE_PX` / `BUMP_COOLDOWN_MS` | 300 / 1000 | px / ms | 장애물에 부딪힐 때 소음 반경, 최소 간격 (손전등과 상관없이, 잠정) |
| `DIAL_NOISE_PX` | 400 | px | 금고 앞 빠른 회전, 키패드 오답 소음 반경 (잠정) |
| `ROOM_HOP_PX` | 500 | px | 다른 방까지 거리를 셀 때 방 하나를 건널 때마다 더하는 값 (§5.7) |
| `GUARD_SPEED` / `GUARD_CHASE_SPEED` | 120 / 200 | px/초 | 추격은 플레이어(220)보다 느리게 (잠정) |
| `GUARD_VIEW_DIST` / `GUARD_VIEW_ANGLE` | 380 / 70 | px / 도 | 시야 원뿔 거리와 전체 각도 (잠정) |
| `GUARD_NEAR_PX` | 120 | px | 손전등을 꺼도 들키는 거리 |
| `GUARD_LOOK_MS` | 3000 | ms | 소리 난 곳에서 둘러보는 시간 |
| `GUARD_LOSE_MS` | 3000 | ms | 추격 중 이 시간 동안 안 보이면 놓침 |
| `LED_DIST_PX` | 1400 / 1000 / 650 / 350 | px | 경비원 거리 → LED 단계 1·2·3·4가 되는 경계 (잠정) |
| `SEEN_GAIN` | 25 | 의심도/초 | 맵에서 경비원에게 보이는 동안 (잠정) |
| `LIGHT_NOTICE_DIST` / `LIGHT_NOTICE_ANGLE` | 1000 / 120 | px / 도 | 켜진 손전등을 알아채는 넓은 시야 (몸을 보는 원뿔보다 멀고 넓음, 12/05 결정 A) |
| `LIGHT_NOTICE_MS` | 1000 | ms | 빛이 이만큼 계속 보여야 알아챔 (마주 보고 시작해도 끌 틈) |
| `LIGHT_GAIN` | 8 | 의심도/초 | 몸은 안 보이고 빛만 알아챈 동안 (잠정) |
| `BEAM_SPOT_M` / `BEAM_REACH_M` / `BEAM_HALF_ANGLE` | 1.3·2.6·3.9 / 6.2 / 25 | m / m / 도 | 플레이어 빛이 닿는 바닥 점(빛 방향으로 이 거리마다), 빛이 사람을 비추는 거리와 반각 |
| `CATCH_PX` | 60 | px | 탈출 중 경비원과 이 거리 안이면 체포 |
| `ESCAPE_SEC` | 40 | 초 | 탈출 제한 시간 |
| `KEYPAD_LEN` / `KEYPAD_PENALTY` | 3 / 15 | 키 / 의심도 | 키패드 코드 길이, 오답 벌점 (잠정) |
| `KEYPAD_IDLE_MS` | 5000 | ms | 키패드 화면에서 입력이 없으면 맵으로 돌아감 |
| `HINT_RANGE_WIDTH` | 20 / 20 / 30 | 칸 | 범위 힌트 폭, EASY / NORMAL / HARD (잠정) |
| `HINT_CYCLE_MS` | 3000 | ms | 맵에서 LCD 1줄이 얻은 힌트를 돌아가며 보여 주는 간격 |
| `CYCLE_GUARD_PERIOD_MS` | 28400 | ms | 금고만 버전 순찰 주기 ([story.md §4.4](story.md#44-경비원), PC 시제품 값) |
| `CYCLE_GUARD_STEPS_MS` | 8000 / 15000 / 21000 / 26000 | ms | 주기 안에서 LED 단계 1·2·3·4가 시작되는 시각 |
| `CYCLE_GUARD_PULL_MS` | 200 | ms | 빠른 회전 1회에 순찰 시계를 당기는 최대값. 단계 3 전까지만 |
| `LONG_PRESS_MS` | 1000 | ms | 가운데 길게 = 한 화면 뒤로 (맵에서는 일시정지, 12/11) |
| `RADIO_ENABLED` | true | — | false면 경비원 책상은 예전처럼 순찰 일지(조사하면 바로 PATROL) (우선순위 3) |
| `RADIO_RANGE` | 2 | 칸 | 목표 ±이 범위 안이면 수신 중 ([story.md](story.md) §6.1) |
| `RADIO_HOLD_MS` | 650 | ms | 범위 안에 이만큼 머물면 수신 성공. 벗어나면 처음부터 |
| `RADIO_SIGNAL_CELLS` | 6 | 칸 | 신호 세기 `1/sqrt(1+(d/RADIO_SIGNAL_CELLS·0.98)²)`, 6칸에서 약 70% (시제품 식을 0~99로 옮김) |
| `RADIO_BEEP_MS` | 600 → 80 | ms | 삑 간격. 세기 0이면 600, 1이면 80 (잠정) |
| `RADIO_NOTE` | 0 → 23 | 음 번호 | 삑 음높이. 세기에 비례 (스피커 무전 삑 소리 높이) |
| `PATROL_SHOW_MS` | 20000 | ms | 수신 성공 후 맵에 순찰 경로를 그리는 시간 |

---

## 3. 게임 상태 구조

### 3.1 `GameState` (GameEngine 스레드만 수정)

```java
class GameState {
    Phase   phase;            // §5.1
    Mode    mode;             // §5.2, PLAYING·ESCAPE 안에서 지금 보이는 화면 (MAP, INSPECT, SAFE, KEYPAD, RADIO, OPENING)
    Difficulty difficulty;    // §5.6, 게임 시작 시 고정
    long    seed;             // 정답·힌트 생성용. 발표 모드에서는 고정 시드 (§8.4)
    Lock[]  locks;            // 금고만: DIAL×3 / 맵: [작은 금고 DIAL, 키패드 문 KEYPAD, 메인 금고 DIAL]
    int     lockIndex;        // 금고만 버전: 지금 푸는 금고. 맵 버전은 focus로 정함
    int     digitIndex;       // 지금 맞추는 숫자 (DIAL 잠금 안에서)
    int     dialValue;        // 0..DIAL_MAX
    float   dialSpeed;        // 칸/초 (부호 없음)
    boolean lightCovered;     // CDS 가림 = 손전등 꺼짐
    float   suspicion;        // 0..100
    long    timeLeftMs;       // 남은 시간
    long    escapeLeftMs;     // 탈출 남은 시간 (ESCAPE 단계만)
    boolean stethoOwned;      // 맵 버전은 작은 금고를 열어야 true
    int     stethoLeft;
    long    stethoUntilMs;    // 0이면 비활성
    Player  player;           // 맵 버전만
    String  roomId;           // 플레이어가 있는 방
    MapObj  focus;            // 조사 중인 물건 / 열고 있는 잠금 (MAP 모드면 null)
    GuardModel guard;         // CycleGuard 또는 MapGuard (§5.3)
    List<Hint> hints;         // 얻은 힌트 (LCD 메모, §5.9)
    long    breathReadyAtMs;  // 입김을 다시 감지할 수 있는 예상 시각 (게이지 표시용)
    Stats   stats;
}

enum LockKind { DIAL, KEYPAD }
class Lock {
    LockKind kind;
    String  objId;            // objects.csv id (금고만 버전은 safe1..safe3)
    int[]   code;             // DIAL: 0..99 숫자 1~2개 / KEYPAD: 서로 다른 키 id 3개 (§5.10)
    VibProfile profile;       // DIAL만. §5.5 P1~P4, §5.6에서 결정
    int[]   entered;          // 입력 확정값, 미입력 -1
    boolean opened;
    boolean tensHintUsed;     // 금고만 버전의 입김 힌트 (금고당 1회)
}

class Player { float x, y; Dir facing; boolean moving; long lastBumpMs; }   // 발바닥 가운데, 방 픽셀 좌표

class MapObj {                // objects.csv 한 줄 (불변, interface-contract.md §4.2)
    String id, kind, room, inspect, hint, target;
    int x, y, w, h, order;
    boolean blocksMove, blocksSight;
    boolean revealed;         // 조사 물건: 힌트를 이미 봤는지 (이 값만 바뀜)
}

enum HintKind { RANGE, DIGIT, RELATION, EXCLUDE, SMUDGE, ORDER, PATROL, DECOY, TENS }
class Hint {
    String lockId;            // S1, M, K
    HintKind kind;
    String memo;              // LCD용, 7자 이내 (§5.9)
    String text;              // 화면용 영어 문구 (12/05: 화면 글자는 영어)
    boolean real;             // DECOY는 false (점수의 힌트 수에 안 셈)
}

class Noise { String room; float x, y; int radiusPx; long tMs; }

interface GuardModel {        // 두 구현이 같은 결과를 내서 출력·화면 코드는 하나
    int     ledLevel();       // 0..4
    boolean watching();       // 지금 플레이어를 지켜보는 중 (적발 판정, 금고 화면 효과)
    void    tick(GameState s, long nowMs, float dt);
    void    onNoise(Noise n, long nowMs);
}
class CycleGuard implements GuardModel { long cycleStartMs; boolean violated; }               // §5.3.1
class MapGuard   implements GuardModel {                                                     // §5.3.2
    String room; float x, y, dirDeg; GuardState state;
    int waypoint; String targetRoom; float tx, ty; long lookUntilMs, lastSeenMs; boolean violated;
}
enum GuardState { PATROL, INVESTIGATE, LOOK, RETURN, CHASE }

class Stats {
    long startMs, clearMs;
    int  wrongCount, keypadWrong, caughtCount, hintCount, stethoUsed;
    float maxSuspicion;
    boolean escaped;
}
```

- 12/05 변경: `Safe` → `Lock`(다이얼·키패드 공용), `Guard` → `GuardModel` 두 구현, 맵·힌트 필드 추가.

### 3.2 공유 원칙
- `GameState`는 GameEngine 스레드 소유입니다. 다른 스레드는 읽지도 쓰지 않고, **이벤트(§4.1)로만 입력**하고 **메시지(§4.2, §4.3)로만 결과를 받습니다.**
- 렌더 스레드(GLSurfaceView)에는 매 틱(`ENGINE_TICK_MS`)마다 불변 스냅샷 `RenderSnapshot`을 만들어 `volatile` 참조로 바꿔 끼웁니다. 렌더 스레드는 가장 최근 스냅샷을 그립니다 (12/11 확인: 스냅샷 사이 보간은 하지 않음. 그래서 틱을 25ms로 줄임). 잠금이나 큐가 필요 없습니다.
- `GameEngine`은 시각(`Clock`)과 난수(`Random(seed)`)를 밖에서 받습니다. 같은 시드와 입력이면 같은 판이 나와서, 발표용 판을 고정하거나 PC에서 규칙만 따로 돌려 볼 수 있습니다 ([story.md §10](story.md#10-pc-시제품에서-가져온-아이디어) 4번).

---

## 4. 이벤트와 메시지

### 4.1 입력 이벤트 `GameEvent` (센서·버튼 스레드 → GameEngine)

큐: `BlockingQueue<GameEvent> eventQueue` (`LinkedBlockingQueue`)

| type | 보내는 스레드 | 데이터 | 발생 조건 |
|---|---|---|---|
| `DIAL_CHANGED` | DialThread | `value`(0..DIAL_MAX), `speed`(칸/초), `tMs` | 필터 후 숫자가 바뀔 때 |
| `DIAL_IDLE` | DialThread | `tMs` | 300ms 동안 변화 없음 |
| `LIGHT_COVERED` | CdsThread | `raw`, `tMs` | raw가 `CDS_COVER_RATIO × cdsBright` 아래로 (가리면 raw가 내려감, 실측 확정) |
| `LIGHT_EXPOSED` | CdsThread | `raw`, `tMs` | raw가 `CDS_EXPOSE_RATIO × cdsBright` 위로 |
| `BREATH_DETECTED` | ClimateThread | `rh`, `baselineRh`, `tMs` | `rh - baselineRh ≥ BREATH_DELTA_RH` (재무장: `rh < baselineRh + BREATH_REARM_RH`, 약 30초) |
| `CLIMATE_SAMPLE` | ClimateThread | `rh`, `tempC` | 매 주기 (UI 디버그 표시용) |
| `BUTTON` | ButtonThread | `id`(1..5), `pressed`, `tKernelUs` | 커널 드라이버 read (§7.2) |
| `TICK` | GameEngine 자체 | `nowMs` | 50ms 마다 (큐 poll 타임아웃) |
| `TOUCH` | UI 스레드 | `kind` (`TOUCH_PAUSE`, `TOUCH_PRESENTATION`) | 버튼 드라이버 수정 전 오른쪽 위 구석 터치 = 일시정지·재개 (§8.1), 타이틀 왼쪽 위 세 번 = 발표 모드 (§8.4) |
| `NET_*` | NetThread (확장) | §8 참고 | 2인 대전 |

- **터치 대체 입력**(발표 모드, §8.4)은 UI 스레드가 같은 이벤트(`LIGHT_COVERED`, `LIGHT_EXPOSED`, `BREATH_DETECTED`)를 보냅니다. GameEngine은 출처를 구분하지 않습니다.
- 맵 이동은 `BUTTON`의 눌림·뗌으로 판단합니다. 뗌 이벤트는 버튼 드라이버 수정(§7.2)이 있어야 오므로, 수정 전에는 한 번 누를 때 `STEP_PX`씩 움직입니다.

```java
final class GameEvent {
    final EventType type;
    final long tMs;          // SystemClock.uptimeMillis()
    final int  a, b;         // value/raw/id 등
    final float f;           // speed/rh 등
}
```

### 4.2 출력 명령 `OutputCmd` (GameEngine → OutputThread)

큐: `BlockingQueue<OutputCmd> outputQueue`. 같은 장치에 대한 명령이 쌓이면 마지막 것만 실행(상태성 장치: FND, LCD, LED, 진동 세기).

| type | 데이터 | 장치 |
|---|---|---|
| `VIB_LEVEL` | `duty`(0..100) | perivib (PWM 지속) |
| `VIB_PATTERN` | `onMs`, `offMs`, `repeat`, `duty` | perivib |
| `VIB_STOP` | — | perivib |
| `LED_SET` | `mask`(8bit, bit0 = 오른쪽 끝) | led |
| `FND_SHOW` | `digits`(6자리, 각 0~9/A~F) | segment (기존 드라이버는 계속 write해야 표시 유지, §8.2) |
| `LCD_SHOW` | `line1`, `line2`(각 16자) | textlcd |
| `TONE` | `note`(0..23), `ms` | 스피커 (무전 삑·철사 소리 높이, sfx.AudioDirector). 12/17 전 이름 `PIEZO_TONE` |
| `SOUND` | `SoundId` (TICK, CLICK, WARN, SIREN, OPEN, CLEAR, FAIL …) | 스피커 (sfx.AudioDirector가 화면에 맞는 소리로). 12/17 전 이름 `PIEZO` |
| `STEP_MOVE` | `steps`, `dir`, `intervalUs` | step |
| `TICKET_FETCH` · `RECORD_SUBMIT` · `RECORDS_FETCH` · `NAME_PROMPT` | 기록 종류·판 번호 / `Record` / — / 미리 채울 이름 | 온라인 기록판 (§6, `net/RecordSync`·닉네임 창). 12/11에 `EEPROM_SAVE`를 대신함 |

### 4.3 화면 출력 (GameEngine → 렌더 스레드 / UI)

| 통로 | 내용 | 용도 |
|---|---|---|
| `RenderSnapshot` (volatile 참조, 매 틱) | phase, mode, 방, 플레이어·경비원 위치와 방향, 손전등, 경비원 상태(`?`/`!`), 소음 원, 조사 아이콘, 다이얼 값, 금고 화면 효과 세기, 탈출 시간, 보드 출력 미러(발표 모드) | 모든 게임 화면 |
| `GameEvent.NICKNAME` · `NET_TICKET` · `NET_RECORD` · `NET_TOP` | 이름 / 티켓 / 보낸 결과 / 기록판 | 온라인 기록판 (§6). 닉네임은 화면 키보드 창 (12/11, 이니셜 입력을 대신함) |
| `MSG_ERROR` (Handler) | `String` | 장치 열기 실패 등, 안드로이드 기본 대화상자 |

---

## 5. 상태 전이

### 5.1 게임 단계 `Phase`

```
 BOOT ─▶ TITLE ──SINGLE PLAY──▶ DIFFICULTY ──가운데──▶ INTRO ──끝나면 / 아래──▶ READY (3초) ──▶ PLAYING ──┐
  │        │  ▲          (DEMO · NORMAL · HIGH)                                                       │ 메인 금고 열림
  │        │  └── HOW_TO / RANKING / LOBBY(MULTI PLAY)                                               │ (맵 버전, ESCAPE_ENABLED)
  ▼        │                                                                                 ▼
 ERROR     │                                                                              ESCAPE
           │   CLEAR   : 금고만 버전 3개 열림 / 맵 버전 출구 도착 (ESCAPE 꺼짐이면 메인 금고 열림)
           │   CAUGHT  : 의심도 100 / 탈출 중 경비원에게 닿음
           │   TIMEOUT : timeLeft 0 / escapeLeft 0
           └────────── RESULT (점수, 탈출이면 기록판에 올릴지 묻기 → 닉네임) ◀───────────────────┘

 PLAYING·ESCAPE 에서 가운데 버튼 길게(LONG_PRESS_MS): 금고·살펴보기·무전·키패드 화면이면 맵으로, 맵이면 ─▶ PAUSED  (가운데: 재개 / 아래: 재시작 / 왼쪽: 타이틀로)
```

- READY 3초 동안 CDS 밝음 기준(`cdsBright`)과 습도 기준선을 잽니다. 이때 CDS를 가리지 말라는 안내를 띄웁니다.
- INTRO (12/06 사용자 결정, [story.md §3.3](story.md#33-표현-방법)): 영상 한 편(`assets/video/intro.mp4`, 약 48초)을 장면 8개(`IntroScript.MAP` / `SAFE`, 같은 영상에 자막만 다름)로 나눠 컷신처럼 보여 줍니다. 장면은 제 길이(`Shot.durMs`)만큼 지나면 저절로 넘어가고, **마지막 장면(금고가 열리며 빛 → 어둠)이 끝나면 바로 READY.** **가운데 = 다음 장면 (마지막이면 시작), 아래 = 건너뛰고 바로 시작, 왼쪽 = 난이도로 (DEMO는 타이틀로, §5.14).** 스냅샷: `introShot`, `introShotMs`, `phaseMs`. LCD: `THE WORKSHOP 1/7` / `C:NEXT  D:SKIP`.
- 화면 연출 (앱 `gfx/Stage`, `gfx/Overlay`, 규칙에는 영향 없음): 화면이 바뀌면 글자 층이 아래에서 떠오르며 나타남, 인트로·준비·결과로 들어갈 때 검정에서 밝아짐, 잡히면 붉게·금고가 열리면 금빛으로 번쩍, 타이틀은 키아트를 천천히 줌 + 먼지 + 비네트.

### 5.2 PLAYING 내부: 화면 모드 `Mode`

| Mode | 화면 | 들어가기 | 나가기 |
|---|---|---|---|
| MAP | 방 (세미 탑뷰) | 시작, 다른 모드에서 나옴 | 조사 물건 앞 가운데 → INSPECT, 경비원 책상 앞 → RADIO, 금고 앞 → SAFE, 키패드 문 앞 → KEYPAD |
| INSPECT | 물건 확대 | 조사 물건 앞에서 가운데 | 가운데 → MAP |
| RADIO | 경비원 책상 무전기 확대 (`obj_c_guard_desk`) | 경비원 책상(`hint=PATROL`) 앞에서 가운데 (`RADIO_ENABLED`) | 수신 성공 → MAP (순찰 경로 표시), 가운데 → MAP |
| SAFE | 금고 화면 (다이얼) | 잠긴 금고 앞에서 가운데 | 아래 → MAP, 잠금이 풀리면 OPENING |
| KEYPAD | 키패드 확대 | 잠긴 키패드 문 앞에서 가운데 | 3키 입력 후 판정 → MAP 또는 OPENING, `KEYPAD_IDLE_MS` 무입력 → MAP |
| OPENING | 금고·문 열림 연출 (약 2초) | 잠금이 풀림 | MAP. 메인 금고면 ESCAPE (`ESCAPE_ENABLED`) |

- 금고만 버전은 SAFE와 OPENING만 씁니다. OPENING이 끝나면 다음 금고의 SAFE로 갑니다.
- OPENING 동안에는 타이머와 경비원이 멈춥니다.
- 맵 버전에서 작은 금고와 키패드 문은 아무 순서로 풀어도 됩니다. 메인 금고는 키패드 문이 열려야 갈 수 있습니다.

SAFE 안에서 다이얼 진행:

```
DIALING ──BUTTON(확정), 정답──▶ (digitIndex+1)
   │                               └─ 이 잠금의 숫자(1~2개) 모두 맞음 ─▶ OPENING (스텝모터·성공음, 약 2초)
   └──BUTTON(확정), 오답──▶ suspicion += WRONG_PENALTY, 실패음, DIALING 유지
```

금고 화면 효과 ([reference/README.md](reference/README.md#화면-ui-원칙-1204-결정), 시안 07~09):

| 조건 | 효과 |
|---|---|
| `guard.ledLevel()` 3 이상 또는 `watching()` | 왼쪽 문틈 빛줄기(세기 ∝ 단계) + 가장자리 붉은 비네트 |
| 손전등 꺼짐 (`lightCovered`) | 흑백 + 어둡게 |
| 청진기 사용 중 | 화면 위쪽에 청진기 아이콘과 남은 시간 막대 |

### 5.3 경비원

두 구현 모두 `ledLevel()`(0..4)과 `watching()`을 내고, LED·화면 효과·적발 판정은 이 두 값만 봅니다.

#### 5.3.1 `CycleGuard` (금고만 버전)

12/05 결정: 무작위 간격 대신 **고정 주기**로 돕니다. 발표 리허설에서 타이밍을 맞추기 쉽습니다 ([story.md §4.4](story.md#44-경비원)).

| 주기 안 시각 | LED 단계 | 상태 | 출력 |
|---|---|---|---|
| 0 ~ 8초 | 0 | 조용 | — |
| 8 ~ 15초 | 1 | 접근 | LED 2개, 발소리 (스피커) |
| 15 ~ 21초 | 2 | 접근 | LED 4개 |
| 21 ~ 26초 | 3 | 접근 | LED 6개 |
| 26 ~ 28.4초 | 4 | **감시** (`watching()=true`) | LED 8개 깜빡임, 진동 정지 |

- 감시 중 `DIAL_CHANGED` 또는 CDS 노출(첫 1회) → `CAUGHT_MOVE_PENALTY` / `CAUGHT_LIGHT_PENALTY`, 경고음 (`violated`로 중복 방지). 감시 시작 0.5초는 유예 (잠정).
- 다이얼을 `NOISE_SPEED`보다 빨리 돌리면 그때마다 주기 시계를 최대 `CYCLE_GUARD_PULL_MS` 앞당깁니다. 단계 3이 되기 전까지만 적용합니다. 당김은 맵 버전 소음처럼 `DIAL_NOISE_COOLDOWN_MS`(500ms)마다 최대 1번입니다 (#31: 숫자 변화 이벤트마다 당기면 1초에 수십 번이 되어 순찰이 몇 배 빨라짐).

#### 5.3.2 `MapGuard` (맵 버전)

| 상태 | 하는 일 | 다음 |
|---|---|---|
| PATROL | `patrol` 순찰점을 `order` 순서대로 돌기 (`GUARD_SPEED`) | 소음을 들음 → INVESTIGATE / 플레이어를 봄 → INVESTIGATE(플레이어 위치), 탈출 중이면 CHASE |
| INVESTIGATE | 소음 위치로 이동. 방이 다르면 문을 거쳐 감 | 도착 → LOOK / 도중에 플레이어를 봄 → 그 위치로 목표 변경 |
| LOOK | `GUARD_LOOK_MS` 동안 좌우로 둘러봄 | 끝 → RETURN |
| RETURN | 가장 가까운 순찰점으로 | 도착 → PATROL |
| CHASE | 탈출 중 플레이어 쪽으로 `GUARD_CHASE_SPEED` | `GUARD_LOSE_MS` 동안 못 보면 → INVESTIGATE(마지막 본 위치) |

- **듣기:** 소음 반경 안이면 듣습니다. 거리는 §5.7의 방 거리.
- **보기:** 같은 방 + 시야 원뿔 안(거리 `GUARD_VIEW_DIST`, 정면 ±`GUARD_VIEW_ANGLE`/2) + 시선이 `blocks_sight` 사각형에 막히지 않음 + (손전등 켜짐 또는 거리 < `GUARD_NEAR_PX`).
- **보이는 동안:** `suspicion += SEEN_GAIN × dt`, 경비원 머리 위 `!`. 소리를 듣고 오는 중에는 `?`.
- **빛 알아챔 (12/05 사용자 결정 A):** 켜진 손전등은 몸보다 멀리서 보입니다. 같은 방에서 다음 중 하나가 `LIGHT_NOTICE_MS` 동안 계속되면 알아챕니다. 한 번 알아채면 보이는 동안 계속입니다.
  1. 플레이어(렌즈)가 넓은 시야(거리 `LIGHT_NOTICE_DIST`, 정면 ±`LIGHT_NOTICE_ANGLE`/2, `blocks_sight`에 안 막힘) 안에 있음
  2. 플레이어 빛이 닿는 바닥 점(바라보는 쪽 `BEAM_SPOT_M`마다, 벽·가구에 막히면 그 뒤는 없음)이 넓은 시야 안에 있음
  3. 플레이어 빛이 경비원을 비춤 (바라보는 쪽 ±`BEAM_HALF_ANGLE`, `BEAM_REACH_M` 안, 시선이 안 막힘). 등 뒤에서 비춰도 알아챔
  - 알아채면 몸은 못 봤으므로 `?`를 띄우고 빛이 있던 자리(1·3은 플레이어 자리, 2는 그 바닥 점)로 조사하러 옵니다. 빛이 움직이면 따라 고칩니다. 그동안 `suspicion += LIGHT_GAIN × dt`. 다가와서 원뿔 안에 들어오면 위의 "보기"(`!`)가 됩니다.
  - 손전등을 끄면(CDS 가림) 바로 끝나고, 경비원은 마지막으로 본 빛 자리까지 와서 둘러본 뒤 돌아갑니다.
  - 꺼진 화면은 흑백 26%에 발밑 약 1m만 조금 더 밝아 걸을 수는 있습니다. 부딪히면 소음(`BUMP_NOISE_PX`)이 납니다 (손전등을 켜도 마찬가지). 깨끗한 물건의 힌트와 키패드 지문은 빛이 있어야 보입니다.
- **금고·키패드 앞에서:** `watching()`(같은 방, 플레이어가 시야각 안)이면 CycleGuard의 감시와 같은 규칙으로 다이얼 움직임·CDS 노출을 1회 적발합니다.
- **LED:** 플레이어까지 거리를 `LED_DIST_PX` 경계로 나눠 0~4단계 (멀면 0). 보는 중이면 4단계로 깜빡임.
- **문:** 문에 닿으면 상대 방의 도착점에 나타납니다. 경비원도 화면에는 같은 방에 있을 때만 보입니다.
- 순찰점 사이는 곧게 걷습니다. 그래서 배치에서 순찰점 사이 직선에 장애물이 없어야 합니다 ([interface-contract.md §4.2](interface-contract.md#42-artmapobjectscsv)).

### 5.4 의심도 갱신 (매 TICK)

```
suspicion += max(0, dialSpeed - NOISE_SPEED) * NOISE_GAIN * dt
suspicion -= SUSPICION_DECAY * dt         // guard.ledLevel()==0 이고 소음·적발이 없을 때만
suspicion += SEEN_GAIN * dt               // 맵 버전, 경비원에게 보이는 동안 (§5.3.2)
suspicion += LIGHT_GAIN * dt              // 맵 버전, 몸은 안 보이고 켜진 손전등만 알아챈 동안 (§5.3.2). 이때는 줄지 않음
// ESCAPE 단계에서는 의심도를 갱신하지 않음 (§5.11)
suspicion  = clamp(suspicion, 0, 100)
if suspicion ≥ 100 → CAUGHT (사이렌, LED 전체 점멸)
```

### 5.5 다이얼 → 진동 매핑

정답과의 거리 `d = |dialValue - code[digitIndex]|` (0~99 원형이 아닌 직선 거리, 잠정).
모든 프로필에서 다이얼이 **칸을 넘을 때마다 틱**(`VIB_TICK_MS` 10ms, 세기 100%)이 옵니다. 진동 PWM은 10kHz(§7.1).

**진동 프로필** (12/04 보드 체험 `sm9check dialsim`으로 정함, 결과는 `board-check/점검절차.md`)

| 프로필 | 방식 | 먼 곳 | 약 구간 | 중 구간 | 정답 칸 | 체험 결과 (숫자 1개) |
|---|---|---|---|---|---|---|
| **P1** | 연속 진동 | 틱만 (d ≥ 10) | 25% (3 ≤ d < 10) | 35% (1 ≤ d < 3) | 45% | 2/3 정확, 나머지 1칸 차, 약 19초 |
| **P2** | 연속 진동 | 틱만 (d ≥ 10) | 25% (3 ≤ d < 10) | 35% (1 ≤ d < 3) | 35% (옆 칸과 같음) | 3/3 정확, 약 24초. 구간 양 끝을 느껴 가운데를 찾음 |
| **P3** | 연속 진동 | 틱만 (d ≥ 12) | 25% (5 ≤ d < 12) | 30% (1 ≤ d < 5) | 30% (옆 칸과 같음) | 2/3 정확, 1판 시간 초과, 약 30초 |
| **P4** | **틱 전용** (멈추면 진동 없음) | 틱 10ms (d ≥ 10) | 틱 14ms (3 ≤ d < 10) | 틱 18ms (1 ≤ d < 3) | 틱 22ms | 1/2 정확, 약 55초. 가장 어려움 |

- 연속 진동은 다이얼을 멈춰도 위치를 알려 주는 가장 큰 힌트입니다. P4는 이것을 없애고 **틱 길이**로만 거리를 알려 줍니다.
- 틱 길이 단계는 **4ms 간격이 하한**입니다. 2ms 간격(10/12/14/16ms)은 구분하지 못했습니다. 틱 세기를 바꾸는 방식(30ms 고정, 20/25/35/40%)보다 길이를 바꾸는 방식이 낫다고 판단했습니다.
- 처음 생각한 30/50/70%는 정답 칸 진동이 너무 커서 "모를 수가 없음"이었습니다. 손은 세기 **경계**를 잘 느껴서, 세기를 줄이면 정확도보다 **걸리는 시간**이 늘어납니다.
- **청진기** 사용 중에는 한 단계 쉬운 프로필(P2→P1, P3→P2, P4→P2)로 바꾸고, 정답 칸에서 피에조 `CLICK`을 냅니다.
- 위 수치는 1명이 몇 판씩 해 본 결과입니다. 팀원 체험과 커널 hrtimer PWM으로 바꾼 뒤 다시 확인합니다.
- **12/11·12/17 보드 다시 맞추기:** P4 틱은 12/11에 10/16/22/28ms(6ms 간격, 세기 85%), 12/17 다이얼 시험 모드(app/README.md "진동 조정")에서 사용자가 **10/16/20/26ms, 세기 100/90/70/75%** 로 정했습니다. 이 값은 발표에서 너무 어려워서 **데모 메인 금고는 따로 P5(틱 전용, 10/16/20/28ms, 세기 95/95/80/80%)** 를 씁니다 (12/17 사용자 결정). P4는 HIGH 금고와 HIGH 맵 판 메인 금고에 그대로 씁니다. 스피커 다이얼 틱 소리가 100%이면 1단계(약 구간) 진동이 소리에 묻혀서 **30%** 로 낮췄습니다. 실제 값은 모두 `core/VibTuning` (재빌드 없이 `vib.properties`로 바꿈).
- **빨리 돌리면 거리를 숨김 (12/17 사용자 결정):** 다이얼을 `dial.fast` 15칸/초보다 빨리 돌리는 동안과 그 뒤 300ms에는 칸 틱이 늘 먼 곳 틱(소리도 같음)이고 연속 진동도 꺼집니다. 막 돌리며 진동으로 정답 근처를 훑어 찾는 방법을 막습니다 (소음·의심도만으로는 막지 못한다고 봄). 모든 프로필·모드에 적용됩니다.

### 5.6 난이도 (금고만 버전)

맵 버전의 배분은 §5.10에 따로 있습니다.

| 난이도 | 금고당 숫자 | 금고 1 / 2 / 3 프로필 | 제한 시간 | 비고 |
|---|---|---|---|---|
| EASY | 1 | P1 / P1 / P2 | 300초 | 숫자 3개 |
| NORMAL | 1 / 2 / 2 | P1 / P2 / P3 | 300초 | 숫자 5개, 약 2분 + 경비원 대응 |
| HARD | 2 | P4 / P4 / P4 | 420초 | 숫자 6개 × 약 55초 ≈ 5.5분이라 시간을 늘림. 연속 진동 없이 틱 길이만 |

- 12/06 사용자 결정: 난이도는 셋. 예전 EXTREME이 HARD가 되었고, 예전 HARD(P2 / P3 / P3, 300초)는 없앴습니다. EASY·NORMAL은 그대로입니다.

- 금고당 숫자는 **최대 2개**로 고정 결정(12/04)입니다. 위 배분과 제한 시간은 잠정이며 밸런스 조정 대상입니다.
- 온라인 기록판은 난이도별로 따로입니다 (§6, 기록 종류 EASY·HARD·VERSUS·DEMO).


### 5.7 맵 이동과 충돌 (맵 버전)

- 방은 `corridor` · `workroom` · `storage` · `vault` 4개이고, 한 방이 한 화면입니다. 좌표는 방 그림(800×1280)의 픽셀입니다 ([interface-contract.md §4](interface-contract.md#4-좌표표)).
- **걷기:** 방향 버튼을 누르고 있는 동안 `PLAYER_SPEED`로 걷고, 세로 성분은 × `VERTICAL_SCALE`. 두 버튼을 함께 누르면 대각선(속도 정규화).
- **충돌:** 발 상자(`PLAYER_FOOT_W×H`)와 `blocks_move` 사각형. x와 y를 따로 움직여 벽을 따라 미끄러집니다.
- **부딪힘 소음:** 이동이 막히면 손전등이 켜져 있든 꺼져 있든 `BUMP_NOISE_PX` 소음 (`BUMP_COOLDOWN_MS`마다 최대 1번). 12/17 전에는 손전등이 꺼졌을 때만 났습니다.
- **문:** 발 상자가 `door`에 닿으면 `target` 방의 도착점으로 옮기고, 0.3초 어두워졌다 밝아집니다. `keypad_door`는 열리기 전까지 벽입니다.
- **조사:** 가운데 버튼을 누르면 `INTERACT_PX` 안의 가장 가까운 조사 물건·금고·키패드 문을 엽니다. 그 거리 안에 들어가면 물건 위에 아이콘이 뜹니다.
- **방 거리** (소음 듣기, LED): 같은 방이면 직선거리. 다르면 `내 위치→내 방 문` + `ROOM_HOP_PX × (건너는 방 수 − 1)` + `상대 방 문→상대 위치`. 방 연결은 `door` 물체로 찾습니다.
- **화면:** 손전등이 켜져 있으면 플레이어 둘레 `LIGHT_RADIUS_PX`와 바라보는 쪽 원뿔만 밝고, 꺼져 있으면 화면 전체가 어둡고 흑백입니다. 경비원의 손전등 원뿔은 항상 색이 남습니다. 플레이어 빛은 주황, 경비원 빛은 흰색·파랑입니다.
- **그리는 순서:** `bg_room` → (`fg` 물체와 캐릭터를 발자국 아래쪽 y 순으로) → 어둠·손전등 → 아이콘·소음 원 → 화면 효과 ([work-split.md §5.1.1](work-split.md#511-맵-시점-규칙-1205-확정)).

### 5.8 조사 (INSPECT)

- 먼지 물건(`inspect_dust`): 확대 화면에서 `BREATH_DETECTED`가 오면 먼지 레이어가 1초에 걸쳐 걷히고 힌트가 드러납니다. 입김을 다시 감지할 수 있을 때까지 화면 아래에 "숨 고르는 중" 게이지를 보여 줍니다 (`breathReadyAtMs`).
- 깨끗한 물건(`inspect_clean`): 손전등이 켜져 있으면 바로 보입니다. 꺼져 있으면 "너무 어둡다"는 한 줄만.
- 한 번 드러난 물건은 `revealed`가 되어 다시 볼 때 바로 보입니다.

### 5.9 힌트 (맵 버전)

판이 시작될 때 정답과 시드로 힌트를 만들어 `objects.csv`의 `hint` 자리(`S1`, `M`, `K`, `PATROL`, `DECOY`)에 넣습니다. 그림에는 글씨 자리만 비어 있고, 글씨는 앱이 `inspect.csv`의 사각형에 그립니다.

| 종류 | 내용 | LCD 메모 | 화면 문구 예시 |
|---|---|---|---|
| RANGE | 답을 포함하는 폭 `HINT_RANGE_WIDTH` 구간 (위치는 무작위로 밀림) | `S1 40-59` | 40 ~ 59 |
| DIGIT | 끝자리 | `S1 _7` | 끝자리 7 |
| RELATION | 숫자 2개짜리: 크기 관계 또는 합 | `M 1<2`, `M +87` | 둘째가 더 크다 / 두 수의 합 87 |
| EXCLUDE | 답이 없는 쪽 구간 (수집가가 고용한 열쇠공 메모) | `S1 !<40` | 40 아래는 전부 해 봄 |
| SMUDGE | 키패드 지문 자국 (키패드 화면에서 손전등으로 보임, §5.10) | `K UDC` | — |
| ORDER | 키패드 누르는 순서 (화살표 표식) | `K C>U>D` | 화살표 그림 |
| PATROL | 경비원 순찰 경로를 `PATROL_SHOW_MS`(20초) 동안 맵에 점선으로 표시 | `PATROL` | 무전 도청 성공 (§5.12). `RADIO_ENABLED=false`면 순찰 일지를 조사하면 바로 |
| DECOY | 단서 없음, 할아버지의 한마디 | — | "잘 왔다" 같은 한 줄 |
| TENS | 금고만 버전: 금고에 입김 → 십의 자리 | `HINT: 3x` | — |

종류 배정 (같은 잠금의 자리가 여럿이면 표의 순서대로 채움):

| 난이도 | 작은 금고 `S1` | 메인 금고 `M` |
|---|---|---|
| EASY | RANGE, DIGIT | RANGE, DIGIT |
| NORMAL | RANGE, DIGIT | RANGE, RELATION |
| HARD | EXCLUDE, RANGE | RELATION, EXCLUDE |

- 진짜 힌트(DECOY가 아닌 것)를 하나 얻을 때마다 `hintCount`가 1 오릅니다.
- 김 서린 유리 진열장(4초만 보이고 LCD에 안 남는 힌트)은 우선순위 3입니다 ([story.md §4.3](story.md#43-먼지-불기-습도센서)).

### 5.10 잠금 구성과 키패드 (맵 버전)

| 잠금 | 위치 | 방식 | 열면 |
|---|---|---|---|
| 작은 금고 `safe_small` (DIAL) | workroom | §5.5 | 연장 주머니 획득 (`toolsOwned`, 12/09. 예전 청진기) |
| 키패드 문 `keypad_door` (KEYPAD) | storage ↔ vault | 아래 | vault로 가는 길이 열림 |
| 메인 금고 `safe_main` (DIAL) | vault | §5.5 | 마스터 장부·편지 획득 → ESCAPE ([story.md](story.md) §3.1) |

맵 버전 난이도 (§5.6의 금고만 버전 표와 따로 둠, 잠정):

| 난이도 | 경비원 | 작은 금고 | 메인 금고 | 제한 시간 |
|---|---|---|---|---|
| EASY | 1명 | 숫자 1개, P1 | 숫자 1개, P2 | 300초 |
| NORMAL | 1명 | 숫자 1개, P1 | 숫자 2개, P2 | 300초 |
| HARD | **2명** | 숫자 2개, P4 | 숫자 2개, P4 | 420초 |

- 12/06 사용자 결정: 예전 EXTREME이 HARD가 되고 경비원이 2명 (`Difficulty.mapGuards`, 둘째의 순찰은 §5.13 "경비원 2명"). 예전 HARD(P2 / P3, 300초)는 없앴습니다.
- 난이도 화면은 난이도마다 이 표의 값(경비원 수, 제한 시간, 금고별 숫자 수, 진동 방식)을 두 줄로 보여 줍니다 (`Overlay.difficultyLines`, 값은 `Types.Difficulty`에서 읽음).
- 데모(§5.14)는 EASY에서 메인 금고를 P1, 정답 고정으로 바꾼 판입니다.

키패드:
- 화면의 키패드는 **보드 버튼과 같은 십자 배치 5키**(U, D, L, R, C)입니다. 보드 버튼 하나가 키 하나입니다.
- 코드는 **서로 다른 키 3개의 순서**(60가지)입니다.
- 손전등이 켜져 있으면 코드에 든 3개 키에 지문 자국이 보입니다(SMUDGE, 깨끗한 흔적이라 입김이 필요 없음). 순서는 다른 방 먼지 물건의 화살표 표식(`hint=K`, ORDER)에서 얻습니다.
- 키 3개를 누르면 판정합니다. 맞으면 OPENING. 틀리면 의심도 +`KEYPAD_PENALTY`, `DIAL_NOISE_PX` 소음, 실패음, MAP으로 돌아갑니다.
- 키패드 화면에서는 버튼이 모두 키라서 나가기 버튼이 없습니다. `KEYPAD_IDLE_MS` 동안 입력이 없으면 MAP으로 돌아갑니다.

### 5.11 탈출 (ESCAPE)

1. 메인 금고 OPENING: 스텝모터 한 바퀴(50스텝), 성공 멜로디.
2. ESCAPE 시작: `escapeLeftMs = ESCAPE_SEC`, FND가 탈출 시간으로 바뀜, LED 8개 전부 깜빡임, 화면 전체 붉은 톤 + 화면 위쪽에 탈출 시간 (이때만 화면에 시간을 그림).
3. 의심도는 갱신하지 않습니다. `MapGuard`는 플레이어 위치를 알고 CHASE로 바뀝니다.
4. 경비원과 거리 < `CATCH_PX` → CAUGHT. 손전등을 끄고 시야에서 벗어나 `GUARD_LOSE_MS`가 지나면 경비원이 놓칩니다.
5. `corridor`의 `exit`에 닿으면 CLEAR(`escaped=true`). `escapeLeftMs`가 0이면 TIMEOUT.
6. 지름길 다이얼(뒷문, 숫자 1개)은 우선순위 3입니다 ([story.md §7.3](story.md#73-메인-금고)).

### 5.12 무전 도청 (RADIO, 맵 버전, 우선순위 3)

[story.md](story.md) §6.1 (12/05 채택). 잠금이 아니라 PATROL 힌트를 얻는 화면입니다.

- 판이 시작될 때 목표 주파수 `radioTarget`를 정합니다 (`CODE_MIN`~`CODE_MAX`, 금고 정답과 따로).
- RADIO 화면에서는 다이얼 값이 주파수입니다. 진동은 쓰지 않고 **스피커 삑 소리**로만 알려 줍니다: 거리 `d = |dial - radioTarget|`에서 세기를 구해 삑 간격(`RADIO_BEEP_MS`)과 음높이(`RADIO_NOTE`)를 정합니다. 피에조 수정 드라이버(길이 지정, §7.3.2)가 있어야 제대로 들리며, 기존 드라이버면 RADIO 대신 순찰 일지로 둡니다 (`RADIO_ENABLED=false`처럼).
- `d ≤ RADIO_RANGE`로 `RADIO_HOLD_MS` 머물면 수신 성공: 무전 소리(짧은 3음), PATROL 힌트 획득(`hintCount` +1), MAP으로 돌아가 `PATROL_SHOW_MS` 동안 순찰 경로 표시. 범위를 벗어나면 머문 시간을 처음부터 셉니다.
- 틀린 확정이 없어 의심도 벌점은 없습니다. 다만 맵 위에 서 있는 것과 같아서 경비원·시간은 계속 흐르고, 다이얼을 `NOISE_SPEED`보다 빨리 돌리면 평소처럼 소음(`DIAL_NOISE_PX`)이 납니다.
- 한 번 성공하면 다시 들어가도 바로 순찰 경로를 다시 보여 줍니다 (`revealed`).

### 5.13 맵 버전 구현 메모 (12/05, 앱 첫 구현)

위 규칙이 정하지 않은 부분을 앱에서 이렇게 정했습니다. 바꾸려면 이 절을 고치고 `app/test/.../MapTest.java`를 같이 고칩니다.

| 항목 | 구현 |
|---|---|
| 타이틀 (12/11) | `SINGLE PLAY · MULTI PLAY · HOW TO PLAY · RECORDS`. SINGLE PLAY는 DIFFICULTY 단계(화면 제목 "Choose the Night")로 가고, 그 안이 `DEMO`(발표용 고정 시나리오, §5.14) · `NORMAL`(= `Difficulty.EASY`) · `HIGH`(= `Difficulty.HARD`). 처음 커서는 고르던 난이도. 안에서는 EASY·HARD 이름을 그대로 쓰고 화면·LCD·기록에만 NORMAL·HIGH로 보임 (`GameEngine.levelName`). MULTI PLAY = 관제실 대전 ([multiplayer.md](multiplayer.md)). 하위 화면에서 왼쪽으로 나오면 타이틀 커서는 나온 항목에. 좌표표가 없으면 `SINGLE PLAY · HOW TO PLAY · RECORDS`, SINGLE PLAY 안은 `NORMAL · HIGH`이고 금고만 버전. 예전 `START`·`DEMO`·`VERSUS` 타이틀 항목은 12/11에 이렇게 묶음 |
| HOW TO PLAY (12/11) | 글 대신 실제 게임 화면 그림 7쪽 (금고만 버전 3쪽): 숨어 다니기 · 손전등 · 입김(전·후 비교) · 금고 · 키패드 · 무전기 · 탈출. 쪽마다 제목, 설명 세 줄 안팎, 쓰는 버튼 줄. 오른쪽·아래·가운데 = 다음 쪽, 왼쪽·위 = 앞 쪽, 마지막 쪽에서 다음·첫 쪽에서 앞 = 타이틀. 그림은 에뮬레이터에서 찍어 자른 `app/howto/ui_howto_*.png` (640×700, 쪽 내용은 `gfx/HowTo`). LCD는 `HOW TO PLAY / PAGE n/7`. 검사 `MapTest.howToPages` |
| 경비원 2명 (HARD) | 둘째는 같은 순찰 길을 반 바퀴 어긋나게 돎: 순찰점 절반째부터 찾아 플레이어가 시작하는 방이 아닌 첫 점(창고 `p5`)에서 출발. 보기·듣기·감시·추격·잡기는 한 명씩 따로 판정하고, LED 단계는 가까운 쪽, 의심도는 누구든 보면(빛을 알아채면) 오름. 소음은 둘 다 들음. 탈출 때는 둘 다 CHASE. 스냅샷의 `gx`·`gy`·`guardIcon`…은 "대표" 경비원(같은 방에 있는 쪽 → '?'·'!'가 뜬 쪽 → 가까운 쪽), 같은 방에 둘 다 있으면 나머지는 `guard2Visible`·`g2x`… 화면은 대표의 손전등·시야만 빛 셰이더가 그리고 둘째는 몸 + 시야 테두리 선 + '?'·'!' |
| 발 상자 | 발 위치 `(x, y)`가 상자의 가운데 (40×20). 막히면 이동량을 절반씩 줄여 벽에 붙음 |
| 경비원 길찾기 | 방마다 20px 격자 A* (발 상자 기준으로 막힌 칸 계산) 후 곧게 닿는 점만 남김. 순찰점 사이 직선 규칙(contract §4.2)이 깨져도 벽을 뚫지 않음. 문은 가운데까지 걸어가 닿으면 건너편 도착점 |
| 경비원 둘러보기 | LOOK 동안 바라보던 방향 ±60°를 1.5초 주기로 |
| 지켜봄 (`watching`) | 같은 방 + 시야 원뿔 + 시선이 `blocks_sight`에 안 막힘. 손전등과 무관 (보임 `seeing`은 여기에 손전등 켜짐 또는 `GUARD_NEAR_PX` 조건). 금고·키패드 화면에서만 적발에 씀, 유예 `WATCH_GRACE_MS` |
| 키패드 감시 | 지켜보는 중 키를 누르면 다이얼을 돌린 것과 같이 `CAUGHT_MOVE_PENALTY` (1회) |
| 빠른 회전 소음 | 금고·무전 화면에서 `NOISE_SPEED` 초과 시 그 물건 자리에서 `DIAL_NOISE_PX` 소음, 최대 `DIAL_NOISE_COOLDOWN_MS`(500ms)마다 1번 |
| 숫자 2개짜리 잠금의 힌트 | 같은 잠금 자리 중 첫째 → 1번째 숫자, 둘째 → 2번째 숫자 (RELATION은 둘 다). LCD 메모에 `1:`/`2:`를 붙임: `S1 1:40-59`, `S1 2:_7`. 숫자 1개짜리는 그대로 `S1 40-59` |
| RELATION | 판마다 크기 관계(`M 1<2`)와 합(`M +87`) 중 하나 |
| EXCLUDE | 답이 30 이상이면 "X 아래는 다 해 봄"(X = 답보다 2~11 작은 10의 배수, 최소 10), 아니면 "X 위는 다 해 봄"(최대 90) |
| 지문 메모 | 순서 정보가 없도록 키패드 배치 순서(위·왼쪽·가운데·오른쪽·아래)로: `K URD` |
| 순서 표식 글씨 | `1 ↓   2 ←   3 ↑` (키 그림과 같은 화살표, 가운데는 ●) |
| DECOY 문구 | 짧은 영어 한 줄 5개 중 판마다 무작위 |
| 무전 | 삑 한 번 30ms, 수신 성공음 `RADIO` (짧은 3음). 화면은 `obj_c_guard_desk`의 `lcd` 자리에 주파수와 신호 막대 8칸, 머문 시간 막대 |
| 경비원 걷기 | 플레이어처럼 세로 이동은 × `VERTICAL_SCALE` (추격 200px/초도 세로로는 164px/초라 플레이어 180보다 느림) |
| 일시정지 | 시각으로 저장한 마감(청진기, 키패드 무입력, 무전 유지, 순찰 경로 표시, 경비원 둘러보기·추격 놓침 등)을 멈춘 시간만큼 뒤로 미룸 |
| 화면 전환 | 모드가 바뀌면 누르고 있던 버튼은 잊음 (금고에서 아래로 나오거나 키패드 셋째 키가 방향이어도 맵에서 걷지 않음) |
| 입김 대기 | 입김 이벤트 뒤 `BREATH_REARM_MS`(30초, 추정) 동안 조사 화면에 "숨 고르는 중" 남은 초, LCD 2줄 `BREATH 23s` |
| 문 지나기 | 0.3초 검게 (`DOOR_FADE_MS`) |
| 먼지 걷힘 | 입김 즉시 힌트를 얻고 먼지 층은 1초에 걸쳐 투명 (`DUST_CLEAR_MS`) |
| 메인 금고 열림 | 스텝모터 50스텝 한 바퀴만 (되돌리지 않음). 작은 금고·키패드는 금고만 버전처럼 반 바퀴 갔다가 1초 뒤 되돌림 |
| 맵 카메라 | 게임 좌표(예전 800×1280 방 그림 픽셀)는 그대로이고, 그릴 때 방마다 `MapCamera`로 화면에 옮김 (contract §3.2·§4.4). `camera.csv`에 있는 방은 카메라 B: 방 그림이 화면보다 커서 플레이어 발 위 0.9m를 가운데에 두고 밀며 방 끝에서 멈춤. 없는 방은 예전 55° 카메라 (밀지 않고 fg 잘라 낸 그림을 먼 것부터). 캐릭터 그리는 순서는 발의 깊이가 먼 것부터 |
| 가림 | 카메라 B 방은 방 깊이 그림(`_z`, §3.8)으로 GL이 화소마다 정함: 캐릭터를 발에 선 세로 판으로 보고 그 화소의 방 깊이가 0.2m 넘게 가까우면 버림 (발밑 그림자도). Canvas 렌더러는 가리지 않음 |
| 손전등 화면 | 화소마다 월드 위치를 되살려 빛을 계산 (깊이 버퍼: 방 `_z` + 캐릭터 세로 판. 깊이가 없는 곳은 바닥). 플레이어: 몸 둘레 빛(발에서 수평 1.2~2.9m, 방향 없이 고르게) + 렌즈(발 앞 0.3m, 오른손 쪽 0.15m, 높이 1.05m, 12° 아래로)에서 원뿔(약 ±25°, 3.3~6.2m). 경비원 원뿔(±35°, 3.2~4.4m)은 항상 색. 원뿔 빛에는 N·L × 2.2 (0~1.2)를 곱해 렌즈 앞 바닥이 가장 밝고 멀수록, 비스듬할수록 어두움. 바깥 밝기 16%, 꺼지면 전체 흑백 26% + 발밑 수평 0.5~1.3m만 +22%. 방 밖(깊이 그림의 빈 곳)은 검정 |
| 노멀맵 조명 | `_n` 노멀맵(contract §3.7)이 하나라도 있으면 같은 순서로 노멀 버퍼를 한 번 더 그림. 노멀맵이 없는 물체는 바닥 노멀, 사람은 카메라를 보는 노멀 (128,128,255). Canvas 렌더러는 노멀맵을 쓰지 않음 |
| 빛줄기·그림자 | 손전등 원뿔 안쪽에 공기 중 빛줄기(플레이어 10%, 경비원 18%, 화면 좌표로 표면 색과 상관없이 더함)와 렌즈 반짝임(등을 보이면 안 보임, 렌즈 자리는 `lens.csv` → 예전 128칸 표 → 월드 렌즈를 비춘 자리). 사람 발밑에 부드러운 타원 그림자. 다른 사람 그림자: 빛에서 그 화소로 가는 선이 그 사람(세로 원기둥, 반지름 약 0.25m, 키 1.8m)을 지나면 그 빛만 85% 줄임 (자기 몸 0.6m 안은 빼서 몸 위에는 안 생김). Canvas 렌더러는 렌즈 반짝임과 발밑 그림자만 |
| 결과 (맵 CLEAR) | `ui_letter_bg` 위에 할아버지 편지. 힌트를 하나도 안 썼으면 한 줄 추가 (story §7.4) |

### 5.14 데모 (타이틀 `DEMO`, 12/06 사용자 결정)

12/18 발표용 판입니다. 맵 버전 엔진을 그대로 쓰되 **대본이 고정**이고 화면이 다음에 할 일을 알려 줍니다. SINGLE PLAY 메뉴의 첫 항목이고 (12/11, 예전에는 타이틀 항목), EASY 고정으로 **인트로 컷신을 NORMAL·HIGH와 똑같이** 보고 시작합니다: `TITLE → DIFFICULTY(DEMO) → INTRO → READY → PLAYING`. 인트로에서 가운데 = 다음 장면, 아래 = 건너뛰기, 왼쪽 = SINGLE PLAY 메뉴의 DEMO로 (고르던 난이도는 되돌림). 인트로 영상은 **타이틀에서 SINGLE PLAY를 가리키는 동안**과 SINGLE PLAY 메뉴에서 미리 준비합니다 (`gfx/Stage.demoHover`, 다른 항목으로 옮기면 내려놓음). 값은 `GameConfig.DEMO_*`, 검사는 `MapTest.demo*`·`AudioTest.audioDemo`.

- **늘 같은 판:** 시드 `DEMO_SEED`, 난이도 EASY, 메인 금고 정답 `DEMO_MAIN_CODE`(30, **숫자 1개**, 프로필 P1), 작은 금고 `DEMO_SMALL_CODE`(62, 대본 밖), 무전 주파수 `DEMO_RADIO_TARGET`(다이얼 72 = 95.2 MHz), 키패드 순서 `DEMO_KEYPAD_CODE`(위 → 오른쪽 → 가운데), 가족사진(`c_photo`) 힌트 `M 25-34`, 창고 나무 상자 메모(`s_crate_note`, 보통 판에서는 가짜 메모)에 키패드 순서 `1 ↑   2 →   3 ●` (작업실 공구함에도 같은 순서가 그대로 있음). 나머지 힌트도 같은 시드로 정해집니다. 같은 입력이면 틱마다 상태가 같습니다.
- **정답을 알려 주지 않음 (12/06 사용자 결정):** 안내 글에는 메인 금고 정답도, 돌릴 방향도, 키패드 순서도 나오지 않습니다. 금고 단계의 글은 다이얼이 어디에 있든 같고 ("천천히 돌리며 진동을 느끼고 가운데로 확정"), 정답 위에 있다고 글이 바뀌지도 않습니다. 금고 화면·LCD·FND도 보통 판과 같은 것만 보여 줍니다 (LCD `M __ 25-34`, 진동, 청진기). 키패드 순서는 게임 안 메모(화면과 LCD `K U>R>C`)로 안내합니다. 발표자는 정답을 알고 있습니다 (이 문서).
- **쉽게:** 연장 주머니는 처음부터 있습니다 (작은 금고는 대본 밖). 의심도와 경비원은 보통 판과 같습니다 (12/09: 의심도 100이면 CAUGHT → 붙잡힘 엔딩, 경비원은 소음·손전등에 반응. 조용히 안내대로 하면 순찰·정답·힌트 자리가 고정이라 매번 같은 판). 제한 시간 `DEMO_TIME_SEC`(600초, 설명하면서 해도 남게), 탈출 `DEMO_ESCAPE_SEC`(90초), 탈출 때 경비원 속도 `DEMO_CHASE_SPEED`(110px/초). 입김이 감지되지 않아도 먼지 낀 물건을 `DEMO_BREATH_AUTO_MS`(8초) 보고 있으면 걷힙니다. 키패드 화면은 `DEMO_KEYPAD_IDLE_MS`(30초) 동안 입력이 없어야 맵으로 돌아갑니다. 결과는 랭킹에 넣지 않습니다.
- **경비원 (1명, `MapGuard.script`):** 순찰하지 않고 작업실 문 옆(`DEMO_POST_*`)에 서 있습니다. **판 시작 5초 뒤(`DEMO_PASS_DELAY_MS`) 스스로 시작 방인 복도에 들어와** `DEMO_PASS` 두 점을 걷고, 끝점에서 시작 자리 쪽(아래)을 보며 3초(`DEMO_PASS_LOOK_MS`) 둘러본 뒤 제자리로 돌아갑니다 (복도에 약 10초). 손전등 끄기를 시연하려는 것입니다 (12/17 사용자 결정, 전에는 손전등을 꺼야 출발). 보는 것은 평소와 같아서, 도중에 손전등을 켜면 알아채고 조사한 뒤 걷던 길을 이어 갑니다. **소음(빠른 다이얼, 키패드 오답, 어둠 속 부딪힘)은 화면의 고리와 소리로만 나오고 경비원은 들으러 오지 않습니다** (대본 자리를 지킴). 탈출이 시작돼도 바로 쫓지 않고, 플레이어가 복도에 나오는 순간 작업실에서 뛰어나옵니다 (막다른 방에서 마주치지 않게).
- **금고 방 방문 (12/11 사용자 결정, `GameConfig.DEMO_VISIT_*`):** 메인 금고 드릴이 관통하면 경비원이 자리에서 출발해 (걸음 `DEMO_VISIT_SPEED` 170px/초) 안쪽 방으로 들어와 (`DEMO_VISIT_X/Y` = 400, 640) 금고 쪽(위)을 보며 `DEMO_VISIT_LOOK_MS`(4초) 둘러보고 자리로 돌아갑니다. 오는 동안 LED가 1 → 4단계로 오르고 화면 테두리가 붉어집니다. 발표자는 금고에서 물러나(아래) 빛 센서를 가려 손전등을 끄고 기둥(`v_pillar`, 시야를 막음) 뒤에 숨었다가, 경비원이 방을 나가면 손전등을 켜고 금고로 돌아와 쇳가루부터 이어 갑니다. 보기·빛 알아채기는 평소 AI 그대로라 손전등을 켠 채 금고 앞에 있으면 들킵니다 (`MapTest.demoVisitSpotsTheLight`). 방문이 끝나기 전에 탈출이 시작되면 (대본에서는 없음) 경비원은 자리로 돌아갑니다.
- **안내:** `RenderSnapshot.tutorial`(영어 2줄, 한 줄 38자 이내)·`tutStep`/`tutSteps`·목적지 `tutTarget`·`tutX`·`tutY`. 화면 아래쪽 상자("DEMO · STEP n / 34")와 목적지의 금색 고리·화살표로 그립니다 (GL·Canvas 같음). **12/09 사용자 결정: 아래쪽 상자와 버튼 안내 줄은 데모에서 그리지 않습니다 (`GameConfig.DEMO_GUIDE_BOX = false`, 켜면 상자가 다시 나옴). 금색 고리·화살표는 그대로.** 단계는 지금 상태(무전 수신, 사진 힌트, 메모, 안쪽 문)에서 바로 정하므로 순서를 벗어나도 맞는 안내가 나옵니다.

| 단계 | 안내 | 넘어가는 조건 | 쓰는 보드 장치 |
|---|---|---|---|
| 1 | 경비원이 들어오면 빛 센서를 가려 손전등 끄기 | 판 시작 5초 뒤 경비원이 복도에 들어옴, CDS 가림 | CDS |
| 2 | 어둠 속에서 경비원이 둘러보고 나가길 기다림 | 경비원이 복도를 나감 | LED (거리 2 → 8개), 스피커 (발소리) |
| 3 | 센서에서 손을 떼 손전등 켜기 | CDS 노출 | CDS |
| 4 | 복도 왼쪽 위 경비원 책상으로 걷기 | `c_guard_desk`가 가까운 물건이 됨 | 버튼 (방향) |
| 5 | 가운데 버튼으로 무전기 들기 | RADIO | 버튼 (가운데) |
| 6 | 다이얼을 돌려 삑이 빠르고 높아지는 곳에서 멈춤 | ±2칸에 0.65초 → MAP, 순찰 경로 20초 표시 | VR 다이얼, 스피커 (음 높이·간격), LCD (`RADIO 95.2 MHz` / `SIG ####`) |
| 7 | 복도 오른쪽 사진 탁자로 걷기 | `c_photo`가 가까운 물건이 됨 | 버튼 |
| 8 | 가운데 버튼으로 사진 조사 | INSPECT | 버튼 |
| 9 | 습도 센서에 입김 | 먼지가 걷혀 힌트 (8초 지나면 저절로) | SHT20, LCD (`BREATHE ON IT`) |
| 10 | 가운데 버튼으로 돌아오기 | MAP | LCD (메모 `M 25-34`) |
| 11 | 오른쪽 문으로 창고에 | 방 = storage | 버튼 |
| 12 | 오른쪽 아래 나무 상자 위 메모로 걷기 | `s_crate_note`가 가까운 물건이 됨 | 버튼 |
| 13 | 가운데 버튼으로 메모 읽기 (손전등이 켜져 있어야 보임) | INSPECT, 키 순서가 보임 | CDS (켜 둠) |
| 14 | 순서를 외우고 가운데 버튼으로 돌아오기 | MAP | LCD (메모 `K U>R>C`) |
| 15 | 위쪽 안쪽 문으로 걷기 | `s_keypad`가 가까운 물건이 됨 | 버튼 |
| 16 | 가운데 버튼으로 키패드 | KEYPAD | LCD (`KEYPAD _ _ _`) |
| 17 | 메모의 순서대로 키 3개 | 맞으면 OPENING (틀리면 맵으로, 다시 16) | 버튼 (위·오른쪽·가운데), 스피커 (키 소리) |
| 18 | 안쪽 문 열림 (2초) | MAP, 문 열림 | 스텝모터 (반 바퀴 갔다 옴), FND 맨 앞 `1` |
| 19 | 문을 지나 금고 방, 메인 금고 앞으로 | `safe_main`이 가까운 물건이 됨 | 버튼 |
| 20 | 가운데 버튼으로 금고 화면 | SAFE | 버튼 |
| 21 | 다이얼을 천천히 돌리며 진동을 느끼고, 가장 센 곳에서 가운데 | 정답이면 OPENING (틀리면 의심도 +10, 그대로) | VR 다이얼, 진동 모터 (칸 틱 + 연속 25/35/45%), LCD (`M __ 25-34`) |
| 22 | 금고 열림 (2초) | ESCAPE | 스텝모터 (한 바퀴), 스피커 (열림), FND 맨 앞 `2` |
| 23 | 경보: 아래쪽 문으로 창고에 | 방 = storage | LED (8개 깜빡임), FND (`E000` + 남은 초), LCD (`!! ALARM !!`), 스피커 (경고) |
| 24 | 왼쪽 문으로 복도에 | 방 = corridor → 경비원 추격 시작 | 버튼 |
| 25 | 아래쪽 출구로 달리기 | CLEAR | 스피커 (성공), FND (점수) |

장치별로 보면 (`MapTest.demoUsesEveryDevice`):

| 장치 | 데모에서 쓰는 곳 |
|---|---|
| VR 다이얼 (ADC ch4) | 6 무전 주파수, 21 금고 |
| CDS (ADC ch3) | READY 3초 밝기 기준, 1·3 손전등 끄기·켜기, 13 메모는 켜져 있어야 보임 |
| SHT20 (습도) | 9 입김 |
| 버튼 5개 | 걷기(방향 4개), 조사·확정(가운데), 17 키패드 (위·오른쪽·가운데), 가운데 길게 = 한 화면 뒤로 (맵에서는 일시정지) |
| 진동 모터 | 21 칸 틱과 정답 근처 연속 진동 |
| LED 8개 | 2 경비원 거리 (2·4·6·8개), 23~25 경보 깜빡임 |
| FND | 내내 `연 잠금 수 + 0 + 분분초초`, 탈출 중 `E000` + 초, 결과 화면 점수 |
| 텍스트 LCD | 타이틀·인트로·준비, 힌트 메모 돌려 보기, 무전 주파수·신호, 입김 안내, 키패드 입력, 금고 입력·힌트, 경보, 결과 |
| 스피커 | 2 발소리, 6 무전 삑 (음 0~23)과 수신음, 힌트 얻음, 17 키 소리, 18·22 열림, 23 경보, 25 성공 |
| 스텝모터 | 18 안쪽 문 (25스텝 갔다 옴), 22 메인 금고 (50스텝) |
| EEPROM | **12/11부터 쓰지 않음** (기록은 온라인 기록판 §6, 데모는 DEMO 종류로 따로). 아래는 옛 기록: 앱을 켤 때 EEPROM에서 읽은 랭킹은 타이틀 `RECORDS`에서 보입니다 |

- (12/17 피에조를 없애 지금은 해당 없음) 예전에는 기존 피에조 드라이버(500ms 고정)인 보드에서 무전을 쓸 수 없어 (§5.12) 5~6단계가 "책상의 순찰 일지 조사 → 돌아오기"로 바뀌었습니다. 이때는 6단계에서 다이얼·무전 삑을 쓰지 않습니다.
- 작은 금고(작업실)는 대본에 넣지 않았습니다: 장치를 새로 쓰는 곳이 아니고, 경비원이 서 있는 방이라 대본이 길어집니다. 작업실에 들어가면 문 옆의 경비원에게 바로 보여 의심도가 오르고 (12/09부터 데모도 100이면 잡힘) 안내는 복도로 돌아가라고 합니다.

걸리는 시간 (READY 뒤 PLAYING부터 결과 화면까지, `MapTest.demoScenario`): 쉬지 않고 하면 약 70초, 단계마다 4초씩 읽으면 약 2분 30초. 인트로 컷신은 다 보면 약 48초가 더 들고 장면마다 넘기거나 건너뛸 수 있습니다.

---

### 5.15 메인 금고 4단계와 엔딩 (12/08)

메인 금고(`safe_main`)는 숫자 앞에 세 단계가 더 있고, 열린 뒤에는 엔딩 컷으로 이어집니다. 정한 내용과 값은 [upgrade.md §5](upgrade.md)에 모았고, 기준은 코드입니다. **이 문서의 앞 절과 다른 곳은 이 절이 우선합니다.**

- **난이도는 EASY / HARD 둘** (NORMAL 없앰, EEPROM 난이도 코드 EASY=0, HARD=2, 예전 1은 읽을 때 EASY로 봄). 맵 제한 시간 420초 / 540초.
- `Mode`는 `SAFE` 그대로이고 그 안에 `SafeStage { DRILL, BLOW, PICK, DIAL }`. 작은 금고는 항상 `DIAL`. 맵으로 나갔다 와도 단계 진행은 남습니다.
- `Phase`에 `ENDING` 추가: 판이 끝나면 `ENDING` → `RESULT`. 장면 표는 `core/EndingScript` (가운데 = 다음, 아래 = 결과로, 처음 800ms는 버튼 무시). 붙잡힘은 어디서 잡히든 `ENDING`(붙잡힘 컷)을 거칩니다. 성공은 첫 장면 앞에 리드인 `EndingScript.LEAD_IN_MS`(600ms, `RenderSnapshot.endLeadMs`)가 있고 장면 시계·버튼 무시 시간은 그 뒤부터, 성공 소리 `CLEAR`는 DAWN 장면에서 (12/09).
- `RenderSnapshot`에 메인 금고·엔딩 필드 추가 (`mainSafe`, `safeStage`, `drill*`, `chipsAlpha`, `brush*`, `wire*`, `pick*`, `relockOpen`, `opening*`, `endShot*`).
- `OutputCmd`에 `VIB_PATTERN`(on_ms, off_ms, repeat, duty), `STEP_RUN`(interval_us), `STEP_STOP` 추가. JNI는 `vibPattern` / `stepRun` / `stepStop` (§7.1 `VIB_IOC_PATTERN`, §7.3 `STEP_IOC_MOVE`·`STEP_IOC_STOP`을 그대로 씀, 커널 재빌드 없음. 기존 드라이버에서는 소프트 PWM·쓰기 반복으로 대신함).
- 진동 숫자는 `core/VibTuning` 한 곳이고 보드의 `vib.properties`로 덮어씁니다 (`app/README.md` "진동 조정"). §5.5의 표는 기본값입니다.
- PICK의 찔러 보기는 진동을 쓰지 않습니다 (12/09, DIAL의 틱과 겹침): 스피커 `TONE` 음 높이와 `STEP_MOVE` 스텝 수가 가까운 정도(`pickTurn`)를 따라가고, 진동은 철사가 고정될 때 한 번과 걸쇠 해제뿐.
- DRILL (12/09): 적정 구간은 드릴을 돌리는 동안 모든 난이도에서 떠다니고, 열이 1.0이면 과열 잠금 (`drillLocked`, `drillLockFrac`, 진동 `drill.overheat` 한 번).
- FND 둘째 자리 = 메인 금고 단계 1~4. LCD: `M DRILL  42%` (75% 뒤 `??%`), `M BLOW THE DUST`, `M PICK  1/2`.
- DEMO는 34단계 (§5.14 표의 메인 금고 부분이 DRILL(21~22) → 경비원 방문(23 물러나기 · 24 손전등 끄기 · 25 기둥 뒤에 숨기 · 26 다시 금고로, 12/11) → BLOW(27) → PICK(28~29) → DIAL(30)로 늘어남, 31 열림 · 32~34 탈출), 메인 금고 프로필 P4(틱). P4 틱 길이는 12/11 보드 시험으로 10/16/22/28ms, 틱 세기 85% (`VibTuning` 기본값).

---

## 6. 기록 (12/11: 온라인 기록판, EEPROM 랭킹은 없앰)

**12/11 사용자 결정:** 기록은 보드 EEPROM이 아니라 온라인 기록판 **https://leaderboard.example.com** 에 닉네임과 함께 올립니다. 서버·API·검증·보드 쪽 설계는 [web-server/PLAN.md](../web-server/PLAN.md) (§4 API, §5 보드 앱)가 기준이고, 서버 코드는 `web-server/` 입니다.

- **올리는 판:** 탈출(CLEAR)한 맵 판만 (싱글 NORMAL·HIGH, DEMO, 대전의 도둑 승. 기록 종류 `EASY`·`HARD`·`DEMO`·`VERSUS`는 서로 섞지 않음). 금고만 버전은 올리지 않습니다. 잡힘·시간 초과는 묻지 않습니다.
- **티켓:** 판이 시작될 때(READY) `TICKET_FETCH` → `net/RecordSync`가 서버에서 티켓을 받아 `NET_TICKET`. 판이 끝날 때까지 못 받으면 그 판은 **오프라인 판** (결과 화면 `OFFLINE RUN · NOT RECORDED`, 묻지 않음). 서버는 티켓을 준 뒤 실제로 흐른 시간을 보고 너무 빠른 기록을 거릅니다.
- **결과 화면 (`RenderSnapshot.post`, `GameEngine.POST_*`):** 묻기 `POST TO THE LEDGER?` (가운데 = 예, 왼쪽 = 아니오) → 예면 `NAME_PROMPT`로 화면 키보드 창 (A-Z·0-9, 2~10자, 금칙어·예약어 막음 `core/Names`, 지난 이름을 미리 채움) → `NICKNAME` → `RECORD_SUBMIT(Record)` → 보내는 중 → `NET_RECORD`: 순위(`RANK 3 OF 41`) / 나중에 보냄 / 거절. 창을 닫으면 다시 묻기, 이름 창이 떠 있는 동안 왼쪽 = 다시 묻기.
- **보내기:** `RecordSync` 스레드 하나 (낮은 우선순위). 평문 HTTP + HMAC-SHA256 서명 (`core/Sign`, Android 4.4 TLS·보드 시계 문제 때문). 못 보낸 기록은 `/sdcard/silentdial/pending.json` 큐에 남아 15초 → … 5분 간격으로 다시 보냄 (같은 `rid`는 서버가 한 번만 저장). 키는 git에 없는 `app/leaderboard.properties`에서 빌드가 나눠 넣음 (`app/README.md` "온라인 기록판").
- **점수 요소:** `Record`에 `GameEngine.score()`의 입력을 그대로 넣고 서버가 다시 계산해 맞춰 봅니다. 점수식을 바꾸면 `Record.RULES`와 서버 `rules.py`를 같이 올립니다. 잠금 수는 2~3 (키패드 문·메인 금고는 열어야 탈출, 작은 금고는 건너뛸 수 있고 DEMO는 대본에서 건너뜀).
- **RECORDS 화면:** `The Ledger`, 탭 NORMAL · HIGH · VERSUS · DEMO (왼쪽·오른쪽), 상위 10명 (닉네임별 최고). 들어갈 때 `RECORDS_FETCH`로 다시 받고, 앱을 켤 때는 캐시(`/sdcard/silentdial/top.json`)를 먼저 보여 줌. 아래에 주소·서버 갱신 시각, 오프라인이면 `OFFLINE · CACHED`, 못 보낸 기록 수. LCD `RECORDS  NORMAL` / `1 VIZ       5181`.
- 스위치 `GameConfig.LEADERBOARD_ENABLED` (끄면 묻지 않음).

### 6.1 옛 EEPROM 랭킹 형식 (12/11까지, 기록으로 남김)

EEPROM 시작 주소 `0x000`부터 64바이트 사용. 리틀 엔디언.

| 오프셋 | 크기 | 필드 | 설명 |
|---|---|---|---|
| 0x00 | 4 | `magic` | `'S','D','I','L'` |
| 0x04 | 1 | `version` | 1 |
| 0x05 | 1 | `count` | 유효 기록 수 0..5 |
| 0x06 | 2 | `reserved` | 0 |
| 0x08 | 10 × 5 | `entries[5]` | 점수 내림차순 |
| 0x3A | 2 | `reserved` | 0 |
| 0x3C | 4 | `crc32` | 0x00~0x3B 의 CRC32 |

`entry` (10바이트):

| 오프셋 | 크기 | 필드 | 설명 |
|---|---|---|---|
| 0 | 3 | `initials` | 영문 대문자 3자 (버튼/다이얼로 입력) |
| 3 | 1 | `safesOpened` | 연 잠금 수 0..3 (맵 버전은 키패드 문 포함) |
| 4 | 2 | `clearSec` | 걸린 시간(초), 미클리어 시 0xFFFF |
| 6 | 1 | `maxSuspicion` | 0..100 |
| 7 | 1 | `flags` | bit0 힌트 사용, bit1 청진기 사용(12/09부터 늘 0), bit2 2인 모드, bit3~4 난이도(0 EASY, 1 NORMAL, 2 HARD. 3은 12/06 전의 EXTREME 기록이며 화면에는 HARD로 보임), bit5 맵 버전, bit6 탈출 성공 |
| 8 | 2 | `score` | 0..65535 |

- magic 또는 CRC가 맞지 않으면 빈 랭킹으로 초기화합니다.
- 장치 노드는 **`/dev/sm9_eeprom`** (매뉴얼의 `/dev/sm9s5422_eeprom` 아님, 12/04 실측).
- 용량 **2KB**(주소 0~2047), 기존 드라이버는 1바이트씩 쓰기(WREN → WRITE → 완료 대기 → WRDI). 쓰기 완료 약 1.8ms, 읽기 약 0.9ms/바이트 → 랭킹 64바이트 저장 약 0.2초, 읽기 약 60ms (12/04 실측). 쓰기 완료는 고정 대기 대신 상태 레지스터(RDSR) bit0을 확인.
- 보드 EEPROM의 0x00~0x3F에는 이전 실습 값이 남아 있음(0x01·0x0C·0x19) → magic/CRC 검사로 초기화되는 경로가 실제로 쓰임.

**점수 (잠정)**
```
score = safesOpened × 1000
      + (탈출 성공) 1000
      + (CLEAR일 때) timeLeftSec × 5 + escapeLeftSec × 10
      + (100 - maxSuspicion) × 3
      - wrongCount × 30 - keypadWrong × 30 - hintCount × 100   (청진기 감점은 12/09에 없앰)
```
- 금고만 버전은 `escapeLeftSec = 0`, 탈출 보너스 없음. 0 미만이면 0.
- 힌트를 하나도 쓰지 않고 탈출하면 결과 화면 편지에 한 줄이 더 붙습니다 ([story.md §7.4](story.md#74-결과)).

---

## 7. 커널 인터페이스 (ioctl / read 형식)

공통 헤더 `silentdial_ioctl.h` 를 드라이버와 JNI가 같이 씁니다. 매직 번호와 명령 번호는 잠정입니다.

### 7.1 진동 `/dev/sm9s5422_perivib` (수정)

```c
#define VIB_IOC_MAGIC 'v'
struct vib_pattern {
    __u16 on_ms;      /* 켜짐 시간 */
    __u16 off_ms;     /* 꺼짐 시간 */
    __u16 repeat;     /* 0 = 무한 */
    __u8  duty;       /* 켜짐 구간의 PWM 세기 0..100 */
    __u8  reserved;
};
#define VIB_IOC_SET_DUTY  _IOW(VIB_IOC_MAGIC, 1, __u8)              /* 지속 진동 세기, 0 = 정지 */
#define VIB_IOC_SET_FREQ  _IOW(VIB_IOC_MAGIC, 2, __u32)             /* PWM 주기 us (기본 100 = 10kHz, 실측으로 확정) */
#define VIB_IOC_PATTERN   _IOW(VIB_IOC_MAGIC, 3, struct vib_pattern)
#define VIB_IOC_STOP      _IO (VIB_IOC_MAGIC, 4)
```
- 구현: hrtimer 콜백에서 GPB0[4] 를 duty 비율로 토글 (`gpio_set_value()`만 사용). duty 0/100이면 타이머 정지. 10kHz면 인터럽트 초당 2만 번, 코어 1개의 약 4~10% (진동 중에만).
- **기존 드라이버의 `printk` 제거 필수**: 보드 드라이버는 write마다 `printk`를 해 시리얼 콘솔(115200bps) 때문에 write 1회가 2.6~4ms 걸림(실측). write는 `return length`, 길이 검사(`cbuf[8]` 오버플로) 추가. 패턴은 두 번째 hrtimer(또는 같은 타이머의 상태)로 on/off 구간 전환.
- 기존 `write()` on/off 동작은 호환을 위해 유지합니다.
- 구현됨 (12/05, `driver/perivib`): `SET_DUTY`·`STOP`·`write`는 진행 중인 패턴을 취소하고 바로 적용, 패턴이 끝나면 마지막 `SET_DUTY` 세기로 돌아감. 그래서 앱은 **세기를 먼저, 틱(패턴 1회)을 나중에** 보냅니다. `SET_FREQ`는 50~100000us. ioctl 인자는 모두 포인터.

### 7.2 버튼 `/dev/sm9s5422_interrupt` (수정)

```c
struct btn_event {
    __u8  id;         /* 1..5 */
    __u8  pressed;    /* 1 눌림, 0 뗌 */
    __u16 reserved;
    __u32 t_sec;      /* ktime 기준 */
    __u32 t_usec;
};
```
- `read()` 는 이벤트가 생길 때까지 블록, 한 번에 `struct btn_event` 1개 이상 반환 (커널 링버퍼 16개).
- 디바운싱: 마지막 변화 후 `20ms`(잠정) 안의 같은 버튼 변화는 무시. 기존 드라이버로 측정한 채터링은 없었음(연타 최소 간격 81ms, 12/04).
- 구현됨 (12/05, `driver/interrupt`): 양쪽 엣지, 시각은 `ktime_get()` = CLOCK_MONOTONIC (안드로이드 `SystemClock.uptimeMillis()`와 같은 시계), 큐가 차면 가장 오래된 것을 버림, 디바운싱 끝에 핀을 다시 읽어 짧은 탭의 뗌을 놓치지 않음, `poll` 지원.
- 기존 드라이버는 FALLING 엣지만 받아 **뗌 이벤트가 없음** → 맵에서 누르고 있는 동안 걷기와 가운데 길게(일시정지)는 이 수정이 있어야 가능 (12/05, 맵 버전의 전제). 이벤트 큐도 없어 read 중이 아닐 때 누른 버튼은 사라짐(실측).
- 이 보드의 버튼은 **누르면 핀 high** (아무것도 안 누르면 다섯 핀 모두 lo, 12/09 실측). 그래서 기존 드라이버의 FALLING은 **뗄 때** 옵니다. 수정 드라이버는 high = 눌림이 기본이고, 반대인 보드는 `insmod ... active_low=1` (12/11: 저장소에 이 수정이 늦게 들어와 눌림·뗌이 거꾸로 오던 문제를 고침).

### 7.3 스텝모터 `/dev/sm9s5422_step` (여유 시)

```c
#define STEP_IOC_MAGIC 's'
struct step_move {
    __s32 steps;        /* 부호 = 방향 */
    __u32 interval_us;  /* 스텝 간격, 최소 5000 (3000부터 탈조, 12/04 실측) */
};
#define STEP_IOC_MOVE  _IOW(STEP_IOC_MAGIC, 1, struct step_move)
#define STEP_IOC_STOP  _IO (STEP_IOC_MAGIC, 2)
```
금고 열림 = `+OPEN_STEPS` 후 1초 대기 후 `-OPEN_STEPS`. 실측: 1상 여자 **50스텝/바퀴(7.2°/스텝)**, 1-2상 여자(반 스텝)면 100반스텝/바퀴 → 다이얼 0~99칸과 1:1로 맞출 수 있음. `OPEN_STEPS` = 25(반 바퀴, 잠정).
기존 드라이버 쓰기: `write(fd, {A,B,/A,/B}, 4)`, **0이 켜짐**(실습서 예제와 동일), write 0.05ms.

- 구현됨 (12/05, `driver/step`): ioctl은 바로 반환, `interval_us` 5000~1000000, `steps` 0은 STOP과 같음, 마지막 스텝 뒤 코일을 모두 끔.

### 7.3.1 FND `/dev/sm9s5422_segment` (수정)

- `write()`: **6바이트 이진 코드 0..15** (ASCII 아님), 왼쪽 자리부터. 값만 바꾸고 바로 반환. 커널 hrtimer가 2ms마다 자리를 돌며 표시 (한 바퀴 12ms).
- 앱은 열 때 한 번 써 보고 10ms 안에 돌아오면 수정 드라이버로 보고 계속 쓰는 스레드를 만들지 않습니다 (기존 드라이버는 write 1회 약 29ms).

### 7.3.2 피에조 `/dev/sm9s5422_piezo` (수정)

> **12/17: 앱에서 피에조를 없앴습니다.** 12/11 보드가 피에조를 울리다 두 번 꺼진 뒤 쓰지 않았고, 12/17에 앱 코드(JNI 열기·확인, `Native.piezoKernel/piezoTone`, Hub의 PiezoWorker)도 지웠습니다. 게임 소리는 모두 패드 스피커(`sfx.GameAudio`)로 냅니다. 아래는 드라이버 기록으로 남겨 둡니다.

```c
#define PIEZO_IOC_MAGIC 'p'
struct piezo_tone {
    __u32 note;   /* 0..23: 0 = C4 261.63Hz 부터 반음씩, 23 = B5 987.77Hz (평균율) */
    __u32 ms;     /* 1..60000. 0 = 소리 없이 0 반환 (앱이 수정 드라이버인지 확인하는 용도) */
};
#define PIEZO_IOC_TONE _IOW(PIEZO_IOC_MAGIC, 1, struct piezo_tone)
```
- 하드웨어 PWM2(GPB2[2] = TOUT2), DTS `sm9s5422-piezo` 노드에 붙는 platform driver (GPL). ioctl은 바로 반환하고 hrtimer가 끝 시각에 끔. 새 소리는 진행 중인 소리를 바꿈.
- 기존 `write(int note)`(500ms 블록)는 유지.

드라이버 소스·빌드 기록·설치 스크립트는 `driver/` ([driver/notes/driver-formats.md](../driver/notes/driver-formats.md)). UTM에서 빌드, 보드 확인 항목은 PR에 정리.

### 7.4 JNI 함수 (`JNIDriver.c`)

| Java native | 설명 |
|---|---|
| `int adcRead(int ch)` | sysfs `in_voltage<ch>_raw` 읽기 |
| `int[] sht20Read()` | `{rh×10, temp×10}` |
| `int open(int vrCh, int cdsCh, boolean fndLoop)` / `void close()` | 장치를 열고 있는 것을 비트로 반환 (`Native.D_*`). 진동·FND는 수정 드라이버 여부를 여기서 판단 (피에조는 12/17에 없앰, 열지 않음) |
| `int buttonWait(int[] out)` | blocking, `out = {id, pressed, tSec, tUsec, kernelDriver}`. 수정 드라이버가 한 번에 여러 개를 주면 다음 호출에 나눠 줌 |
| `void vibDuty(int duty)` / `vibTick(ms, duty)` / `vibStop()` | §7.1. `vibTick` = 패턴 1회. 수정 드라이버가 없으면 사용자 공간 소프트 PWM |
| `void ledSet(int mask)` / `fndShow(String)` / `lcdShow(String, String)` | |
| `void stepMove(int steps, int intervalMs)` | 기존 드라이버 write 방식 (스텝마다 블록, StepWorker 스레드에서) |
| ~~`eepromRead` / `eepromWrite`~~ | 12/11에 없앰 (온라인 기록판, §6) |

---

## 8. 장치별 입출력 매핑

### 8.1 버튼

12/05 결정: 맵에서는 네 방향 버튼이 모두 걷기라서 **일시정지는 가운데 길게**, 재시작은 일시정지 메뉴 안으로 옮겼습니다.
12/11 결정 (사용자): **가운데 길게 = 한 화면 뒤로** (기기의 뒤로 가기처럼). 금고·살펴보기·무전·키패드에서는 맵으로 돌아가고, 맵에서는 갈 곳이 없으니 일시정지입니다. 방향키는 누르고 있는 동안만 걷습니다 (뗀 순간 멈춤).

| 버튼 | 메뉴 (TITLE·DIFFICULTY) | MAP | INSPECT | SAFE | KEYPAD | PAUSED | RESULT (기록판, §6) |
|---|---|---|---|---|---|---|---|
| B1 가운데 (`Center`) | 확정 | 조사·열기 / 길게: 일시정지 | 돌아가기 / 길게: 맵으로 | 숫자 확정 / 길게: 맵으로 | 키 C / 길게: 맵으로 | 재개 | 올리기 (묻는 중) / 타이틀 |
| B2 위 (`Up`) | 위 항목 | 위로 걷기 | — | 청진기 | 키 U | — | — |
| B3 오른쪽 (`Right`) | — | 오른쪽으로 걷기 | — | — | 키 R | — | — |
| B4 아래 (`Down`) | 아래 항목 | 아래로 걷기 | — | 금고에서 나가기 (맵 버전) | 키 D | 재시작 | — |
| B5 왼쪽 (`Left`) | — | 왼쪽으로 걷기 | — | 직전 확정 취소 (의심도 +5, 잠정) | 키 L | 타이틀로 | 안 올림 (묻는 중) / 이름 창 그만둠 |

- RADIO(무전 도청, §5.12): 다이얼로 주파수를 맞추고, 가운데 = 맵으로 돌아가기, 가운데 길게도 맵으로 (12/11). 다른 버튼은 쓰지 않습니다.
- 닉네임은 화면 키보드 창으로 받습니다 (12/11, 예전 이니셜은 다이얼로 A~Z). RECORDS 화면은 왼쪽·오른쪽 = 기록 종류 탭, 가운데 = 타이틀.
- "길게"와 "짧게"를 구분하려면 뗌 이벤트가 필요합니다 (버튼 드라이버 수정, §7.2). 수정 전에는 화면 구석 터치로 일시정지합니다.
- 드라이버 문자열과 실제 위치가 일치함을 확인했습니다 (12/04). 수정 드라이버의 `id`는 B번호와 같게 맞춥니다.

### 8.2 출력 장치 표시 형식

| 장치 | 형식 | 예시 |
|---|---|---|
| FND 6자리 | `[금고 1자리][숫자 순서 1자리][분 2자리][초 2자리]` | `210437` = 금고2·숫자1·4분37초. 기존 드라이버는 빈칸 코드가 없어(숫자 외 코드는 `8.`) 공백 없이 씀 |
| Text LCD 1줄 | `SAFE n  ab-cd-ef` (입력 완료 숫자, 미입력 `--`) | `SAFE 2  37-__-__` |
| Text LCD 2줄 | `SUS ` + 퍼센트(4자) + 공백 + 의심도 막대 7칸 = 16자 (12/11: 자주 바뀌는 % 를 앞으로, LCD는 바뀐 곳까지만 다시 쓰고 초당 4번까지) | `SUS  62% ####   ` |
| Text LCD 힌트 | 2줄을 3초간 `HINT: 3x` 로 교체 | `HINT: 3x` |
| LED 8개 | 경비원 `ledLevel()` 단계당 2개씩 오른쪽(bit0)부터. 감시·발견 시 깜빡임, 탈출 중·CAUGHT 시 전체 점멸 | `00001111` = 2단계 |
| FND (맵 버전) | `[연 잠금 수][0][분 2자리][초 2자리]`, 탈출 중 `[E][0][00][초 2자리]` | `100215`, `E00032` |
| Text LCD (맵) | 1줄: 얻은 힌트 메모를 `HINT_CYCLE_MS`마다 돌아가며, 없으면 `NO CLUE YET`. 2줄: 의심도 막대 | `S1 40-59` / `SUS  31% ##     ` |
| Text LCD (금고, 맵 버전) | 1줄: 잠금 id, 입력한 숫자, 지금 숫자의 힌트 | `S1 37-__ 40-59` |
| Text LCD (키패드) | 1줄: 입력 진행 | `KEYPAD  * * _` |
| Text LCD (조사) | 1줄: 물건 이름(영문), 2줄: 입김 상태 | `WORKBENCH` / `BREATH 23s` |
| Text LCD (탈출) | 고정 문구 | `!! ALARM !!` / `RUN TO EXIT` |
| Text LCD (무전) | 1줄: 주파수 (다이얼 0~99를 88.0~97.9로 보여 줌), 2줄: 신호 막대 8칸 | `RADIO  93.7 MHz` / `SIG ######     ` |
| 스피커 (피에조는 12/17에 없앰) | TICK 짧은 고음, WARN 저음 2회, SIREN 두 음 반복, OPEN 상승 3음, CLEAR 멜로디 → `sfx` 소리 파일 | |
| 진동 | §5.5 | |
| 스텝모터 | 금고 열림 회전 | |

**기존 드라이버의 출력 제약 (12/04 실측)**
- FND: write 1회에 6자리를 5ms씩 켜고(29ms) 끝나면 꺼짐 → 기존 드라이버를 쓰면 OutputThread와 별도로 **FND 전용 스레드가 계속 write**해야 하고, 그동안 커널 `mdelay`로 코어 1개를 거의 다 씀. 드라이버 수정(커널 타이머로 자리 순환, write는 값만 갱신)을 권장.
- 피에조 (12/17 앱에서 없앰, 기록): write 1회 = 500ms 고정 소리, 그동안 호출 스레드 블록, 반환 0. TICK/CLICK 같은 짧은 소리는 **드라이버에 길이 지정 ioctl 추가** 필요(하드웨어 PWM 채널 2를 쓰므로 hrtimer로 끄기만 하면 됨).
- Text LCD: 글자당 약 4ms라 의심도 막대는 바뀔 때만 다시 씀.

### 8.3 센서 처리 파이프라인

| 센서 | 원시값 | 처리 | 결과 |
|---|---|---|---|
| VR | ADC raw (12bit, 실측 54~3739) | 이동평균 `VR_FILTER_N` → 정규화 → 0..DIAL_MAX 양자화 + 히스테리시스 → 속도 = 최근 `DIAL_SPEED_WINDOW_MS` 동안의 Δ칸 ÷ 시간 (직전 변화와의 시간 차로 재면 20ms 읽기 간격 때문에 50·25·16.7칸/초로만 나옴, #31) | `DIAL_CHANGED` |
| CDS | ADC raw | 히스테리시스 2임계 | `LIGHT_COVERED/EXPOSED` |
| SHT20 | %RH, ℃ (`ioctl(fd,0)`=온도 65ms, `ioctl(fd,1)`=습도 22ms 블록) | open 직후 첫 값은 버림(쓰레기 값, 실측). 기준선 = 최근 `BREATH_BASELINE_SEC` 이동평균 (급상승 구간 제외) | `BREATH_DETECTED` |
| 버튼 | `btn_event` | 길게 누름 판정은 GameEngine(눌림/뗌 시각 차) | `BUTTON` |


### 8.4 발표 모드 (숨김)

발표장에서 청중은 보드의 LED·FND·LCD가 잘 보이지 않고, 센서가 말썽일 수도 있습니다 ([story.md §10](story.md#10-pc-시제품에서-가져온-아이디어) 5·6번).

- 켜는 법: 타이틀 화면 왼쪽 위 구석을 세 번 터치. 평소에는 꺼져 있습니다.
- 켜지면:
  - 화면 위쪽에 **보드 미러** 띠(LED 8개, FND 시간, LCD 두 줄)를 그립니다. 평소 원칙("화면에 보드 정보를 다시 그리지 않음")의 예외입니다.
  - 화면 아래에 **터치 대체 입력** 버튼(손전등 가리기, 입김)을 띄웁니다. §4.1처럼 같은 이벤트를 보냅니다.
  - **고정 시드**로 시작해 정답과 힌트 배치가 매번 같습니다.

---

## 9. 확장 기능 메시지 (2인 대전, 잠정)

> **12/11: 이 절은 [multiplayer.md](multiplayer.md)(관제실 대전, 보드가 웹서버)로 바뀌었습니다.** 아래는 옛 잠정안 기록입니다.

보드 ↔ 오라클 서버 ↔ 상대 브라우저, WebSocket JSON. 보드 쪽은 평문 연결이 필요할 수 있음 **[확정 필요]**.

| 방향 | `type` | 필드 | 의미 |
|---|---|---|---|
| 보드→서버 | `hello` | `room`, `role:"thief"` | 방 입장 |
| 브라우저→서버 | `hello` | `room`, `role:"guard"` | |
| 서버→양쪽 | `start` | `seed`, `timeLimit` | 시작 (금고 정답은 보드에서만 생성) |
| 보드→서버 | `state` | `safe`, `digit`, `suspicion`, `noise`, `covered`, `timeLeft` | 200ms 마다, 상대 화면 표시용 (정답은 보내지 않음) |
| 브라우저→서버 | `patrol` | — | 경비원 순찰 시작 (쿨다운 10초, 잠정) |
| 브라우저→서버 | `flash` | — | 감시 중 손전등 비추기 |
| 서버→보드 | `patrol` / `flash` | — | `NET_PATROL` / `NET_FLASH` 이벤트로 변환 |
| 보드→서버 | `result` | `outcome`, `score` | 종료 |

- 연결 실패나 3초 이상 응답 없음이면 즉시 **오프라인 모드**(§5.3 컴퓨터 경비원)로 전환합니다. 기본 게임은 네트워크 없이 완전히 동작해야 합니다.
- CCTV 확장: 카메라 프레임 차이 비율이 임계를 넘으면 `MOTION_DETECTED` 이벤트 → 감시 중이면 적발 처리.

---

## 10. 보드 점검 후 확정할 항목 모음

| 항목 | 관련 절 | 점검 방법 |
|---|---|---|
| ✅ VR/CDS ADC 채널 번호 → VR=ch4, CDS=ch3 | §2, §8.3 | `sm9check adcwatch` |
| ✅ VR 범위·노이즈 → 54~3739, DIAL_MAX 99 | §2 | `sm9check adcrate` |
| ✅ CDS 가림/밝음 임계와 방향 → 가리면 내려감, 비율 보정 | §2, §4.1 | `sm9check adcwatch` |
| ✅ 진동 구분 단계 수, PWM 주기 → 3단계, 10kHz (최소 duty는 커널 PWM에서 재확인) | §5.5, §7.1 | `vibsteps`, `vibhf`, `vibab` |
| ✅ 거리별 진동 프로필·난이도 → P1~P4, §5.6 | §5.5, §5.6 | `sm9check dialsim` |
| ✅ 입김 습도 상승폭과 복귀 시간 → +38.6%RH, 재무장 약 30초 | §2 | `sm9check sht20` |
| ✅ 스레드 주기 지연 → 최악 0.18ms | 개요 §5 | `sm9check jitter` |
| ✅ 버튼 위치↔이름, 채터링 → 일치, 채터링 없음 | §8.1 | `sm9check btn` |
| 스텝모터 각도·탈조 간격 | §7.3 | step 테스트 프로그램 |
| ✅ EEPROM 용량·쓰기 시간 → 2KB, 1.8ms/바이트 | §6 | `sm9check eeprom` |
| ✅ 스텝모터 각도·탈조 → 7.2°/스텝, 최소 5ms | §7.3 | `sm9check step`, `stepspeed` |
| ✅ FND·LCD·피에조·LED 동작 → 모두 동작 (FND 상시 write, 피에조 500ms 고정) | §8.2 | `sm9check fnd/lcd/piezo/led` |
| ✅ 카메라 → 후면만 동작, CCTV 확장 제외 | — | 사용자 확인 (12/04) |
| ✅ 3D 렌더링 예산 → 드로우콜 150, 삼각형 30만, 픽셀 광원 2~4 (60fps) | 개요 §8.1 | `sm9check cpu/mem/cpuload`, `gpubench` |
| HTTPS 가능 여부 (네트워크 미연결) | §9 | 점검절차 7번 |
| A15 켜기·CheckJNI 끄기 시 성능 향상 (보드 설정 변경, 팀 확인 필요) | 개요 §8.1 | `cpuload`, `gpubench` |
