# 사일런트 다이얼 — 게임 Schema

> 게임 상태 구조, 이벤트/메시지, 상태 전이, 장치별 입출력 매핑, 저장 데이터 형식을 정의합니다.
> 개요는 [project-overview.md](project-overview.md)를 봅니다.
>
> 표시 규칙: **[확정 필요]** 는 보드 점검 후 정할 값, **(잠정)** 은 밸런스 조정으로 바뀔 수 있는 값입니다.
> 코드에서는 모든 수치를 `GameConfig` 한 곳에 모아 두고 이 문서와 같은 이름을 씁니다.

---

## 1. 게임 규칙 요약

1. 금고 3개를 순서대로 연다. 금고마다 숫자 1~2개(각 0~99, **난이도에 따라**, §5.6)를 차례로 맞춘다.
2. 다이얼(VR)을 돌리면 현재 숫자와 정답의 거리에 따라 진동이 달라진다. 정답이라 생각하면 **확정 버튼**.
   - 맞으면 다음 숫자로, 틀리면 의심도 +`WRONG_PENALTY`.
3. 다이얼 회전 속도가 `NOISE_SPEED` 를 넘으면 소음 → 의심도가 오른다.
4. 경비원이 무작위로 순찰한다. LED가 하나씩 켜지며 다가오고(경고), 4개가 모두 켜지면 손전등이 비친다(감시).
   감시 동안 **CDS를 가리고, 다이얼을 멈춰야** 한다. 어기면 의심도가 크게 오른다.
5. 온습도센서에 입김을 불면 지문 힌트(금고당 1회): 현재 숫자의 **십의 자리**를 LCD에 보여 준다 (잠정).
6. **청진기** 아이템(버튼): `STETHO_DURATION` 동안 진동 차이가 커지고 정답 칸에서 피에조 '딸깍' 소리가 난다. 게임당 `STETHO_COUNT` 회.
7. 종료 조건: 3개 모두 열기(클리어) / 의심도 100(체포) / 시간 0(시간 초과).

---

## 2. 게임 설정값 (`GameConfig`)

| 이름 | 기본값 | 단위 | 비고 |
|---|---|---|---|
| `SAFE_COUNT` | 3 | 개 | |
| `DIFFICULTY` | NORMAL | — | EASY / NORMAL / HARD / EXTREME. TITLE에서 선택 (§5.6, §8.1) |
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
| `NOISE_GAIN` | 0.5 | 의심도/칸 | 초과 속도에 비례 (잠정) |
| `WRONG_PENALTY` | 10 | 의심도 | (잠정) |
| `CAUGHT_MOVE_PENALTY` | 30 | 의심도 | 감시 중 다이얼 움직임 (잠정) |
| `CAUGHT_LIGHT_PENALTY` | 30 | 의심도 | 감시 중 CDS 노출 (잠정) |
| `SUSPICION_DECAY` | 1 | 의심도/초 | 조용히 있으면 서서히 감소 (잠정) |
| `GUARD_INTERVAL_SEC` | 15 ~ 30 | 초 | 순찰 간격 무작위 (잠정) |
| `GUARD_WARN_STEP_MS` | 1000 | ms | LED 한 단계(2개)씩 켜지는 간격, 후반 금고일수록 짧게 (잠정) |
| `GUARD_WATCH_MS` | 3000 | ms | 손전등 감시 시간 (잠정) |
| `BREATH_DELTA_RH` | 8 | %RH | 실측: 입김 1회 +38.6%RH, +8% 도달 0.6초 (12/04) |
| `BREATH_REARM_RH` | 8 | %RH | 기준선+이 값 아래로 내려오면 다시 감지 가능 (실측 약 29초). 기준선 완전 복귀는 46초 |
| `BREATH_BASELINE_SEC` | 10 | 초 | 습도 기준선(이동평균) 창 |
| `STETHO_COUNT` / `STETHO_DURATION` | 2 / 5000 | 회 / ms | (잠정) |
| `VIB_LEVELS` | 3 | 단계 | 실측: 40% vs 70% 블라인드 6/6 (12/04) |
| `VIB_PROFILE` | §5.5 P1~P4 | — | 거리별 진동 방식. 처음 생각한 30/50/70%는 체험 결과 "너무 쉬움"이라 폐기 (12/04 dialsim) |
| `VIB_PWM_PERIOD_US` | 100 | us | 10kHz. 주파수가 높을수록 PWM 소리가 작고 10kHz가 가장 조용 (12/04) |
| `VIB_TICK_MS` | 10 | ms | 칸 넘어갈 때 틱(세기 100%). 5ms부터 느껴지고, 체험상 세기 적당 (12/04) |
| `VIB_MIN_DUTY` | 20 | % | 200Hz에서 20%부터 느껴짐. 10kHz 커널 PWM에서 재확인 |

---

## 3. 게임 상태 구조

### 3.1 `GameState` (GameEngine 스레드만 수정)

```java
class GameState {
    Phase   phase;            // §5 상태 머신
    Difficulty difficulty;    // §5.6, 게임 시작 시 고정
    int     safeIndex;        // 0..SAFE_COUNT-1, 현재 금고
    int     digitIndex;       // 0..safes[safeIndex].code.length-1, 현재 맞추는 숫자
    Safe[]  safes;            // SAFE_COUNT 개
    int     dialValue;        // 0..DIAL_MAX, 현재 다이얼 숫자
    float   dialSpeed;        // 칸/초 (부호 없음)
    boolean lightCovered;     // CDS 가림 여부
    float   suspicion;        // 0..100
    long    timeLeftMs;       // 남은 시간
    Guard   guard;
    int     stethoLeft;       // 남은 청진기 횟수
    long    stethoUntilMs;    // 청진기 효과 종료 시각 (0이면 비활성)
    Stats   stats;            // 점수 계산용 기록
}

class Safe {
    int[]   code;                            // 정답 (게임 시작 시 무작위), 길이 = 난이도별 숫자 개수(1~2)
    VibProfile profile;                      // §5.5 P1~P4, 난이도와 금고 순서로 결정 (§5.6)
    int[]   entered;                         // 입력 확정값, 미입력 -1
    boolean opened;
    boolean hintUsed;                        // 입김 힌트 사용 여부 (금고당 1회)
}

class Guard {
    GuardPhase phase;         // IDLE, WARNING, WATCHING, LEAVING
    int     ledLevel;         // 0..4, 경비원 거리 단계 (LED는 8개라 단계당 2개씩: mask 0x03, 0x0F, 0x3F, 0xFF)
    long    nextEventMs;      // 다음 단계 전환 시각
    boolean violated;         // 이번 감시에서 이미 적발됐는지 (중복 감점 방지)
}

class Stats {
    long startMs, clearMs;
    int  wrongCount, caughtCount, hintCount, stethoUsed;
    float maxSuspicion;
}
```

### 3.2 공유 원칙
- `GameState`는 GameEngine 스레드 소유입니다. 다른 스레드는 읽지도 쓰지 않고, **이벤트(§4.1)로만 입력**하고 **메시지(§4.2, §4.3)로만 결과를 받습니다.**
- UI에는 매 틱마다 불변 스냅샷(`UiSnapshot`)을 복사해 Handler로 보냅니다.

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
| `NET_*` | NetThread (확장) | §8 참고 | 2인 대전 |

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
| `PIEZO_TONE` | `note`(0..23), `ms` | piezo (기존 드라이버는 길이 500ms 고정, §8.2) |
| `PIEZO_SEQ` | `SoundId` (TICK, CLICK, WARN, SIREN, OPEN, CLEAR, FAIL) | piezo |
| `STEP_MOVE` | `steps`, `dir`, `intervalUs` | step |
| `EEPROM_SAVE` | `Ranking` | eeprom (§6) |

### 4.3 UI 메시지 `UiMsg` (GameEngine → UI Handler)

| what | obj | 용도 |
|---|---|---|
| `MSG_SNAPSHOT` | `UiSnapshot` | 상태 표시(디버그 값 포함) |
| `MSG_PHASE` | `Phase` | 화면 전환 |
| `MSG_RANK_INPUT` | `score` | 이니셜 입력 화면 표시 |
| `MSG_ERROR` | `String` | 장치 열기 실패 등 |

---

## 5. 상태 전이

### 5.1 게임 단계 `Phase`

```
           BUTTON(확정)                 3초 카운트다운
 BOOT ──▶ TITLE ─────────────▶ READY ─────────────────▶ PLAYING ◀──────┐
  │                                                     │  │  ▲        │
  │ 장치 열기 실패                         BUTTON(일시정지)│  │  │ BUTTON(일시정지)
  ▼                                                     │  ▼  │        │
 ERROR                                                  │ PAUSED       │
                                                        │              │
                    금고 3개 열림 ──────────────────────┼──▶ CLEAR ───┐ │
                    suspicion ≥ 100 ───────────────────┼──▶ CAUGHT ──┤ │
                    timeLeft ≤ 0 ──────────────────────┴──▶ TIMEOUT ─┤ │
                                                                      ▼ │
                              RESULT (점수, 랭킹 진입 시 이니셜 입력) ──▶ TITLE
 어느 단계에서든 BUTTON(재시작) 길게 1초 ──▶ READY
```

### 5.2 PLAYING 내부: 금고 진행

```
DIALING ──BUTTON(확정), 정답──▶ (digitIndex+1)
   │                               └─ 금고의 숫자(1~2개) 모두 맞음 ─▶ SAFE_OPENING (스텝모터·성공음, 약 2초) ─▶ 다음 금고 DIALING
   └──BUTTON(확정), 오답──▶ suspicion += WRONG_PENALTY, 실패음, DIALING 유지
```
SAFE_OPENING 동안에는 타이머와 경비원이 멈춥니다.

### 5.3 경비원 `GuardPhase`

| 현재 | 조건 | 다음 | 출력 |
|---|---|---|---|
| IDLE | `now ≥ nextEventMs` | WARNING (ledLevel=1) | LED 1개, 발소리 피에조 |
| WARNING | `GUARD_WARN_STEP_MS` 경과, ledLevel<4 | WARNING (ledLevel+1) | LED 하나 더 |
| WARNING | ledLevel==4 | WATCHING | LED 4개 깜빡임, 진동 정지 |
| WATCHING | `DIAL_CHANGED` 또는 `!lightCovered` (첫 1회) | WATCHING (violated=true) | 의심도 += 해당 페널티, 경고음 |
| WATCHING | `GUARD_WATCH_MS` 경과 | LEAVING | LED 하나씩 꺼짐 |
| LEAVING | ledLevel==0 | IDLE (`nextEventMs` = now + 무작위 간격) | — |

WATCHING 진입 순간 CDS가 이미 가려져 있지 않아도 0.5초 유예(잠정)를 줍니다.

### 5.4 의심도 갱신 (매 TICK)

```
suspicion += max(0, dialSpeed - NOISE_SPEED) * NOISE_GAIN * dt
suspicion -= SUSPICION_DECAY * dt         // guard가 IDLE이고 소음 없을 때만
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

### 5.6 난이도

| 난이도 | 금고당 숫자 | 금고 1 / 2 / 3 프로필 | 제한 시간 | 비고 |
|---|---|---|---|---|
| EASY | 1 | P1 / P1 / P2 | 300초 | 숫자 3개 |
| NORMAL | 1 / 2 / 2 | P1 / P2 / P3 | 300초 | 숫자 5개, 약 2분 + 경비원 대응 |
| HARD | 2 | P2 / P3 / P3 | 300초 | 숫자 6개, 약 2.8분 + 경비원 대응 |
| EXTREME | 2 | P4 / P4 / P4 | 420초 | 숫자 6개 × 약 55초 ≈ 5.5분이라 시간을 늘림 |

- 금고당 숫자는 **최대 2개**로 고정 결정(12/04)입니다. 위 배분과 제한 시간은 잠정이며 밸런스 조정 대상입니다.
- 난이도는 랭킹에 같이 저장합니다(§6 `flags` bit3~4).

---

## 6. 저장 데이터 형식 (EEPROM 랭킹)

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
| 3 | 1 | `safesOpened` | 0..3 |
| 4 | 2 | `clearSec` | 걸린 시간(초), 미클리어 시 0xFFFF |
| 6 | 1 | `maxSuspicion` | 0..100 |
| 7 | 1 | `flags` | bit0 힌트 사용, bit1 청진기 사용, bit2 2인 모드, bit3~4 난이도(0 EASY ~ 3 EXTREME) |
| 8 | 2 | `score` | 0..65535 |

- magic 또는 CRC가 맞지 않으면 빈 랭킹으로 초기화합니다.
- 장치 노드는 **`/dev/sm9_eeprom`** (매뉴얼의 `/dev/sm9s5422_eeprom` 아님, 12/04 실측).
- 용량 **2KB**(주소 0~2047), 기존 드라이버는 1바이트씩 쓰기(WREN → WRITE → 완료 대기 → WRDI). 쓰기 완료 약 1.8ms, 읽기 약 0.9ms/바이트 → 랭킹 64바이트 저장 약 0.2초, 읽기 약 60ms (12/04 실측). 쓰기 완료는 고정 대기 대신 상태 레지스터(RDSR) bit0을 확인.
- 보드 EEPROM의 0x00~0x3F에는 이전 실습 값이 남아 있음(0x01·0x0C·0x19) → magic/CRC 검사로 초기화되는 경로가 실제로 쓰임.

**점수 (잠정)**
```
score = safesOpened × 1000
      + (CLEAR일 때) timeLeftSec × 5
      + (100 - maxSuspicion) × 3
      - wrongCount × 30 - hintCount × 100 - stethoUsed × 50
```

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
- 기존 드라이버는 FALLING 엣지만 받아 **뗌 이벤트가 없음** → 길게 누르기(B4 재시작)는 이 수정이 있어야 가능. 이벤트 큐도 없어 read 중이 아닐 때 누른 버튼은 사라짐(실측).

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

### 7.4 JNI 함수 (`JNIDriver.c`)

| Java native | 설명 |
|---|---|
| `int adcRead(int ch)` | sysfs `in_voltage<ch>_raw` 읽기 |
| `int[] sht20Read()` | `{rh×10, temp×10}` |
| `int buttonWait(int[] out)` | blocking, `out = {id, pressed, tSec, tUsec}` |
| `void vibDuty(int duty)` / `vibPattern(on, off, rep, duty)` / `vibStop()` | §7.1 |
| `void ledSet(int mask)` / `fndShow(String)` / `lcdShow(String, String)` | |
| `void piezoTone(int note, int ms)` | |
| `void stepMove(int steps, int intervalUs)` | |
| `byte[] eepromRead(int addr, int len)` / `void eepromWrite(int addr, byte[])` | |

---

## 8. 장치별 입출력 매핑

### 8.1 버튼

| 버튼 | 위치 (기존 드라이버 문자열) | TITLE | PLAYING | PAUSED | RESULT(이니셜 입력) |
|---|---|---|---|---|---|
| B1 | 가운데 (`Center`) | 시작 | 숫자 확정 | — | 글자 확정 |
| B2 | 위 (`Up`) | 난이도 올림 | 청진기 사용 | — | — |
| B3 | 오른쪽 (`Right`) | — | 일시정지 | 재개 | — |
| B4 | 아래 (`Down`) | 난이도 내림 | 길게 1초: 재시작 | 길게 1초: 재시작 | 건너뛰기 |
| B5 | 왼쪽 (`Left`) | 랭킹 보기 | 직전 확정 취소(의심도 +5, 잠정) | — | 이전 글자 |

드라이버 문자열과 실제 위치가 일치함을 확인했습니다 (12/04). 위치↔B번호 배정은 제안이며 조작감 보고 바꿔도 됩니다. 수정 드라이버의 `id`는 B번호와 같게 맞춥니다.

### 8.2 출력 장치 표시 형식

| 장치 | 형식 | 예시 |
|---|---|---|
| FND 6자리 | `[금고 1자리][숫자 순서 1자리][분 2자리][초 2자리]` | `210437` = 금고2·숫자1·4분37초. 기존 드라이버는 빈칸 코드가 없어(숫자 외 코드는 `8.`) 공백 없이 씀 |
| Text LCD 1줄 | `SAFE n  ab-cd-ef` (입력 완료 숫자, 미입력 `--`) | `SAFE 2  37-__-__` |
| Text LCD 2줄 | `SUS` + 의심도 막대 10칸 + 퍼센트 | `SUS ######   62%` |
| Text LCD 힌트 | 2줄을 3초간 `HINT: 3x` 로 교체 | `HINT: 3x` |
| LED 8개 | 경비원 거리(§5.3) 단계당 2개씩 오른쪽(bit0)부터, CAUGHT 시 전체 점멸 | `00001111` = 2단계 |
| 피에조 | TICK 짧은 고음, WARN 저음 2회, SIREN 두 음 반복, OPEN 상승 3음, CLEAR 멜로디 | |
| 진동 | §5.5 | |
| 스텝모터 | 금고 열림 회전 | |

**기존 드라이버의 출력 제약 (12/04 실측)**
- FND: write 1회에 6자리를 5ms씩 켜고(29ms) 끝나면 꺼짐 → 기존 드라이버를 쓰면 OutputThread와 별도로 **FND 전용 스레드가 계속 write**해야 하고, 그동안 커널 `mdelay`로 코어 1개를 거의 다 씀. 드라이버 수정(커널 타이머로 자리 순환, write는 값만 갱신)을 권장.
- 피에조: write 1회 = 500ms 고정 소리, 그동안 호출 스레드 블록, 반환 0. TICK/CLICK 같은 짧은 소리는 **드라이버에 길이 지정 ioctl 추가** 필요(하드웨어 PWM 채널 2를 쓰므로 hrtimer로 끄기만 하면 됨).
- Text LCD: 글자당 약 4ms라 의심도 막대는 바뀔 때만 다시 씀.

### 8.3 센서 처리 파이프라인

| 센서 | 원시값 | 처리 | 결과 |
|---|---|---|---|
| VR | ADC raw (12bit, 실측 54~3739) | 이동평균 `VR_FILTER_N` → 정규화 → 0..DIAL_MAX 양자화 + 히스테리시스 → 속도 = Δ칸/Δt | `DIAL_CHANGED` |
| CDS | ADC raw | 히스테리시스 2임계 | `LIGHT_COVERED/EXPOSED` |
| SHT20 | %RH, ℃ (`ioctl(fd,0)`=온도 65ms, `ioctl(fd,1)`=습도 22ms 블록) | open 직후 첫 값은 버림(쓰레기 값, 실측). 기준선 = 최근 `BREATH_BASELINE_SEC` 이동평균 (급상승 구간 제외) | `BREATH_DETECTED` |
| 버튼 | `btn_event` | 길게 누름 판정은 GameEngine(눌림/뗌 시각 차) | `BUTTON` |

---

## 9. 확장 기능 메시지 (2인 대전, 잠정)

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
