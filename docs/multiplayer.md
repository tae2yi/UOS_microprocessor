# 사일런트 다이얼 — 관제실 대전 (VERSUS, 12/11)

> 보드 = 도둑, 폰 = 저택 보안 관제사. 같은 와이파이(폰 핫스팟)에서 **보드가 직접 웹서버**가 되어 관제사 폰 브라우저가 접속합니다 (마인크래프트 "LAN에 열기"처럼).
> 브랜치 `work/multiplayer`. 보드 Wi-Fi 확인 전이라 **실습실 확인 전까지는 이 브랜치에서만** 진행합니다.
> 이 문서가 규격의 기준이고, [game-schema.md §9](game-schema.md#9-확장-기능-메시지-2인-대전-잠정)의 옛 잠정안을 대신합니다. 수치는 모두 잠정입니다.

---

## 1. 한눈에

| | 도둑 (보드) | 관제사 (폰 브라우저) |
|---|---|---|
| 하는 일 | 평소 맵 판 (EASY 규칙, 경비원 1명)을 그대로 | 경비원에게 **무전 지시**, 진동 교란 |
| 보는 것 | 평소 화면·LED·LCD·진동 | 설계도 지도, 경비원 위치·시야, **소음 고리**, 들킨 순간의 도둑 위치 |
| 이김 | 탈출 (CLEAR) | 붙잡음 (CAUGHT) 또는 시간 초과 (TIMEOUT) |

- **경비원은 관제사의 캐릭터가 아닙니다.** 지금 `MapGuard` AI가 그대로 순찰·듣기·보기를 하고, 관제사는 지시만 내립니다.
- 판정은 전부 보드 엔진(`GameEngine`)이 합니다. 폰은 상태를 받아 그리고 명령을 보낼 뿐입니다. 연결이 끊기면 그냥 평소 AI 판으로 이어집니다.

## 2. 경비원 붙잡아 두기 막기 (설계 이유)

맵은 `작업실 ─ 복도(출구) ─ 창고 ═키패드═ 안쪽 방(막다른 곳)` 이라, 경비원을 직접 조종하면 창고 키패드 문 앞에 세워 두는 것으로 끝납니다. 그래서 세 규칙을 둡니다.

1. **지시는 잠깐만:** 지시를 받은 경비원은 그 방의 지시 지점까지 가서 `GUARD_LOOK_MS` 둘러본 뒤 순찰로 돌아갑니다 (기존 INVESTIGATE → LOOK → RETURN). "서 있어" 명령은 없습니다. 같은 방을 `VS_REPEAT_MS` 안에 다시 지시하면 비용이 2배입니다.
2. **순찰 시계:** 관제사 전력은 경비원이 순찰하며 **방을 옮겨 순찰점에 닿을 때만** 찹니다 (`VS_PUNCH_POWER`). 붙잡아 두면 전력이 바닥납니다.
3. **안개:** 관제사는 도둑을 보지 못합니다. 소음 고리(위치가 흐려짐), 경비원이 보거나 빛을 알아챈 순간, 탈출 중에만 도둑 위치가 나옵니다. 키패드 문이 열렸는지도 알려 주지 않습니다.

덤: 도둑이 경비원 책상 무전기를 도청(§5.12)하는 데 성공하면 관제사의 최근 지시가 보드에 보입니다 (§4.5).

## 3. 흐름

```
TITLE ─VERSUS─▶ LOBBY ─(관제사 접속 + 가운데)─▶ READY(3초, CDS 기준) ─▶ PLAYING ─▶ (ESCAPE) ─▶ ENDING ─▶ RESULT
          ◀─왼쪽──┘
```

- 타이틀 항목 (12/11): `SINGLE PLAY, MULTI PLAY, HOW TO PLAY, RECORDS`. 대전은 **MULTI PLAY** (맵 데이터가 있을 때만). 화면·LCD의 대전 글자(`VERSUS`)는 그대로.
- **LOBBY (새 Phase):** 보드 화면에 접속 주소 `http://<IP>:<port>`와 관제사 상태(WAITING / CONNECTED / LOST)를 크게. LCD 1줄 `VERSUS  :8080`, 2줄 IP (`192.168.43.23`), 와이파이 주소가 없으면(`ip=0`, USB 포워딩으로는 됨) `NO WI-FI  USB OK`. 네트워크가 없으면(`link=0`) `NO NETWORK`.
  - 가운데: 관제사가 접속해 있으면(`link` 2) 시작. 아니면 아무 일 없음.
  - 왼쪽: 타이틀.
- 인트로 컷신은 건너뜁니다. 난이도는 EASY 고정 (끝나면 고르던 난이도로 되돌림, DEMO와 같은 방식). 경비원 1명, 제한 시간 `VS_TIME_SEC`.
- 결과는 랭킹에 넣지 않습니다 (DEMO처럼). 결과 화면에 `THIEF WINS` / `HQ WINS` 한 줄.

## 4. 규칙 (엔진)

### 4.1 설정값 (`GameConfig`, 잠정)

| 이름 | 값 | 뜻 |
|---|---|---|
| `VS_PORT` | 8080 | 웹서버 포트 (쓰는 중이면 8081..8089) |
| `VS_TIME_SEC` | 300 | 대전 제한 시간 |
| `VS_POWER_START` / `VS_POWER_MAX` | 40 / 100 | 관제사 전력 |
| `VS_PUNCH_POWER` | 20 | 순찰 시계 한 번 |
| `VS_ORDER_COST` | 20 | 확인 지시 (같은 방 반복이면 ×2) |
| `VS_REPEAT_MS` | 30000 | 같은 방 반복 판정 시간 |
| `VS_JAM_COST` / `VS_JAM_MS` / `VS_JAM_COOLDOWN_MS` | 35 / 5000 / 20000 | 진동 교란 (쿨다운은 교란 시작부터) |
| `VS_IGNORE_COST` | 10 | 무시해 |
| `VS_NOISE_BLUR_PX` | 80 | 관제사에게 보내는 소음 위치를 이만큼 안에서 흐림 (판 시드 난수) |
| `VS_LINK_TIMEOUT_MS` | 3000 | 관제사 신호가 이만큼 없으면 LOST |
| `VS_ORDER_LOG` | 2 | 도청으로 보이는 최근 지시 수 |

### 4.2 관제사 명령

명령은 관제사(§5.3) 것만, `Phase.PLAYING`에서만 받습니다. 결과는 상태의 `msg`/`msgSeq`로 돌려줍니다 (`OK`, `NO POWER`, `COOLDOWN`, `NOT NOW`, `NOT HQ`). `msg`는 **명령을 보낸 폰에만** 담기고 다른 폰에는 같은 `msgSeq`에 `"msg":null`입니다 (폰은 `msgSeq`가 바뀌고 `msg`가 있을 때만 토스트).

- 경비원이 도둑을 보는 중이거나 빛을 알아챈 중이면 지시는 `NOT NOW` (전력 안 씀. AI가 어차피 덮어씀).
- 일시정지 중에는 교란·쿨다운·반복 시간이 멈춥니다. 연결 시간 초과만 실제 시간으로 셉니다.

| 명령 | 비용 | 효과 |
|---|---|---|
| `order(room)` | 20 (반복 40) | 경비원이 그 방 **지시 지점**으로 가서 둘러보고 순찰로 복귀. 경비원 머리 위 아이콘은 없음 (`?` 아님). 경비원이 도둑을 보면 평소처럼 AI가 우선 |
| `jam` | 35 | `VS_JAM_MS` 동안 진동 교란. 도둑이 금고 화면(Mode.SAFE, 어느 단계든)이면 진동이 거리와 상관없는 엉터리(200ms마다 무작위 세기)로 바뀜. 교란 중에는 모드와 상관없이 LCD 2줄 `!! JAMMED 4s` (도둑도 공정하게 알 수 있게). 관제사에게는 맞았는지 알려 주지 않음 |
| `ignore` | 10 | 경비원이 **소음을 듣고** 가는 중(INVESTIGATE/LOOK, 지시가 아님, 도둑을 보는 중 아님)이면 바로 RETURN. 아니면 `NOT NOW` |

방 지시 지점 (방 좌표, 걸을 수 있는지 `NavGrid`로 테스트에서 확인. 막혀 있으면 가장 가까운 빈 칸):

| 방 | 지점 | 비고 |
|---|---|---|
| corridor | (400, 740) | p1·p4 사이 |
| workroom | (450, 640) | p2 |
| storage | (300, 720) | p5 |
| vault | (400, 440) | 메인 금고 앞. **키패드 문이 닫혀 있으면 창고의 키패드 문 앞 (400, 330)** 으로 감 (관제사에게 문 상태를 알려 주지 않으려고) |

### 4.3 전력과 순찰 시계

- 시작 `VS_POWER_START`, 최대 `VS_POWER_MAX`.
- 경비원이 **PATROL 상태로 순찰점에 닿았고 그 방이 마지막으로 찍은 방과 다르면** `+VS_PUNCH_POWER`. 지금 순찰(p1 복도 → p2·p3 작업실 → p4 복도 → p5·p6 창고)이면 한 바퀴(약 35초)에 4번 = +80.
- 판이 시작될 때 마지막으로 찍은 방은 없음 (첫 순찰점부터 찍힘).

### 4.4 관제사가 보는 것 (안개)

| 항목 | 언제 |
|---|---|
| 경비원 방·위치·방향·상태·아이콘 | 늘 |
| 소음 고리 (모든 방) | 소음이 날 때마다, `NOISE_SHOW_MS` 동안. 위치는 `VS_NOISE_BLUR_PX` 안에서 흐림 (소음마다 한 번 정해 고정) |
| 도둑 위치 | 경비원이 보는 중(`SEEN`) · 빛을 알아챈 중(`LIGHT`) · 탈출 중(`ESCAPE`) 에만 |
| 의심도, 남은 시간 | 늘 |
| 키패드 문, 금고 진행, 힌트 | **보내지 않음** |

### 4.5 도청 (도둑의 반격)

대전 판에서 무전 도청(§5.12)에 성공하면 기존 순찰 경로 표시와 함께 `PATROL_SHOW_MS` 동안 보드 화면에 `HQ> WORKROOM, JAM` (최근 지시 `VS_ORDER_LOG`개, 새것부터)을 띄웁니다 (`RenderSnapshot.vsHq`). 도청한 뒤에 들어온 지시도 그 시간 안이면 갱신해서 보여 줍니다. 지시가 아직 없으면 `HQ> NO ORDERS`. 기록에는 `JAM`, `IGNORE`도 들어가고, 안쪽 방 지시는 키패드 앞으로 갔더라도 `VAULT`로 남습니다.

### 4.6 연결

- 관제사 신호(`NET_CMD` 아무거나, 스트림이 살아 있으면 1초마다 `ALIVE`)가 `VS_LINK_TIMEOUT_MS` 동안 없으면 `link=3 (LOST)`. 판은 AI만으로 계속되고 보드에 `HQ OFFLINE` 토스트.
- LOST 뒤에 같은 관제사의 신호(`ALIVE` 포함)가 오면 다시 `link=2`. 관제사가 `leave`하면 `link=1`이고 판 중이면 `HQ OFFLINE` 토스트.
- 결과 화면의 LCD는 점수 대신 `THIEF WINS` / `HQ WINS`와 `CENTER: TITLE`.
- LOST이거나 관제사가 없을 때 들어온 `join`은 그 클라이언트를 새 관제사로 받습니다 (같은 폰이 다시 붙는 경우 포함). 관제사가 살아 있는데 다른 클라이언트가 `join`하면 관전자(명령은 `NOT HQ`).

## 5. 보드 ↔ 폰 통신

### 5.1 보드 쪽 스레드 (`uos.silentdial.net.NetServer`)

| 스레드 | 하는 일 |
|---|---|
| `NetThread` | `ServerSocket` accept, 짧은 요청(파일·명령) 처리. 시작할 때 IP를 찾아 `GameEvent.netLink` 한 번 |
| `NetPushThread` | 200ms마다 최신 스냅샷의 `vs`를 JSON으로 만들어 모든 스트림 연결에 씀. 관제사 스트림이 살아 있으면 1초마다 `ALIVE` |

- 판단은 하지 않습니다. 받은 명령은 `GameEvent.netCmd`로 엔진 큐에 넣고, 보내는 JSON은 엔진이 만든 `VsState`를 그대로 씁니다 (`VsState.toJson`). 센서 스레드와 같은 원칙입니다.
- Dalvik GC를 피하려고 `StringBuilder`·버퍼는 다시 씁니다. 두 스레드 모두 낮은 우선순위.
- 권한: `android.permission.INTERNET`.

### 5.2 HTTP

| 요청 | 응답 |
|---|---|
| `GET /` | `assets/web/index.html` |
| `GET /<파일>` | `assets/web/` 아래 (html, js, css, png, svg, json만) |
| `GET /map/objects.csv`, `/map/rooms.csv` | `assets/map/` (지도는 이 좌표표로 그림) |
| `GET /api/state?id=N` | 상태 JSON 한 번 (디버그·폴링 대체) |
| `GET /api/stream?id=N` | Server-Sent Events. 200ms마다 `data: <상태 JSON>\n\n` |
| `POST /api/cmd` | 본문 JSON `{"id":N,"op":"join"}` 등. `204`. 결과는 다음 상태의 `msg` |

- `id`는 폰이 처음 열 때 만든 무작위 양의 정수 (`localStorage`). 같은 폰이면 다시 붙어도 같은 관제사입니다.
- `POST`는 `Content-Type: text/plain`으로 보냅니다 (미리 보내는 OPTIONS 요청 없이). 모든 응답에 `Access-Control-Allow-Origin: *`, `Cache-Control: no-store`(api만).
- `op`: `join`, `order`(+`"room"`), `jam`, `ignore`, `leave`.

### 5.3 상태 JSON (`VsState.toJson(sb, forClient)`)

```json
{
  "v": 1,
  "phase": "PLAYING",
  "you": 48213, "operator": 48213, "link": 2,
  "timeLeft": 287000, "timeLimit": 300000, "escapeLeft": 0,
  "suspicion": 12,
  "power": 40, "powerMax": 100,
  "cost": { "order": 20, "jam": 35, "ignore": 10 },
  "repeatRoom": "workroom", "repeatLeft": 12000,
  "jamLeft": 0, "jamCooldown": 0,
  "guard": { "room": "corridor", "x": 400, "y": 620, "dir": 90, "state": "PATROL", "icon": 0, "ordered": false },
  "view": { "dist": 380, "angle": 70 },
  "noises": [ { "room": "workroom", "x": 420, "y": 330, "r": 400, "age": 0.3 } ],
  "thief": null,
  "orders": [ "WORKROOM", "JAM" ],
  "msg": "NO POWER", "msgSeq": 7,
  "outcome": null
}
```

- `phase`: `Types.Phase` 이름. LOBBY·PLAYING·PAUSED·ESCAPE·ENDING·RESULT 등. 대전 판이 아니면(타이틀로 나감 등) `"phase":"TITLE"`로 두고 나머지는 마지막 값.
- `link`: 0 서버 없음(보드 화면용) / 1 기다림 / 2 관제사 접속 / 3 LOST.
- `thief`: `null` 또는 `{ "room", "x", "y", "why": "SEEN" | "LIGHT" | "ESCAPE" }`.
- `guard.state`: `MapGuard.State` 이름. `icon`: 0 없음 1 `?` 2 `!`.
- 좌표는 방마다 방 그림 픽셀 (800×1280, objects.csv와 같음). `age`는 0(방금)→1(사라짐).
- `orders`: 새것부터, 최대 `VS_ORDER_LOG`개가 아니라 **최근 5개** (관제사 화면용. 보드 도청은 앞의 2개만).
- `outcome`: `null` 또는 `CLEAR` / `CAUGHT` / `TIMEOUT`.

## 6. 폰 화면 (`app/web/`)

- 한 장짜리 페이지 (`index.html`, `app.js`, `style.css`), 라이브러리 없음. 세로 폰 기준, 글자는 영어 (게임과 같게).
- 지도는 `/map/objects.csv`를 읽어 **설계도 모양**으로 그림: 방 4개를 `작업실 | 복도 | 창고` 가로로, 안쪽 방은 창고 위. 가구(`blocks_move`)는 윤곽 사각형, 문·출구·금고·키패드·순찰점 표시.
- 방을 누르면 그 방 지시 (비용 표시, 반복이면 2배 강조). 아래에 `JAM`, `IGNORE` 버튼 (비용·쿨다운), 전력 막대, 위에 남은 시간·의심도·연결 상태, 최근 지시, `msg` 토스트.
- LOBBY: `JOIN AS HQ` 버튼. 관제사가 이미 있으면 관전 화면. 결과: `HQ WINS` / `THIEF WINS`.

## 7. 개발과 시험

| 할 일 | 방법 |
|---|---|
| 규칙 테스트 (PC) | `sh app/test.sh` (`VersusTest` 포함) |
| 폰 화면만 | `py tools/vs_mock.py` → `http://localhost:8080` (가짜 상태로 움직이는 경비원·소음, 명령 반응) |
| 에뮬레이터 전체 | `sh app/build.sh emu` → `adb forward tcp:8080 tcp:8080` → PC 브라우저 `http://localhost:8080` |
| 보드 (Wi-Fi) | 폰 핫스팟 **WPA2 · 2.4GHz** → 보드 연결 → LOBBY에 뜬 주소를 폰에서 열기 |
| 보드 (Wi-Fi 없음) | 노트북을 핫스팟에 연결, 보드는 USB: `adb forward tcp:18080 tcp:8080` + `py tools/lan_bridge.py` (노트북 0.0.0.0:8080 → 127.0.0.1:18080). 폰은 노트북 주소로 |

실습실에서 확인할 것: ① 보드 설정에 Wi-Fi가 있는지, 핫스팟에 붙는지 ② 폰 브라우저로 보드 주소가 열리는지 (핫스팟의 기기 간 통신 차단) ③ 2인 한 판 밸런스 (전력·비용).
