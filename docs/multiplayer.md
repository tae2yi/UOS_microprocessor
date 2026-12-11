# 사일런트 다이얼 — 관제실 대전 (VERSUS, 12/11)

> 보드 = 도둑, 폰 = 저택 보안 관제사. 같은 와이파이(폰 핫스팟)에서 **보드가 직접 웹서버**가 되어 관제사 폰 브라우저가 접속합니다 (마인크래프트 "LAN에 열기"처럼).
> 브랜치 `work/multiplayer`. 보드 Wi-Fi 확인 전이라 **실습실 확인 전까지는 이 브랜치에서만** 진행합니다.
> 이 문서가 규격의 기준이고, [game-schema.md §9](game-schema.md#9-확장-기능-메시지-2인-대전-잠정)의 옛 잠정안을 대신합니다. 수치는 모두 잠정입니다.

---

## 1. 한눈에

| | 도둑 (보드) | 관제사 (폰 브라우저) |
|---|---|---|
| 하는 일 | 평소 맵 판 (EASY 규칙, 경비원 1명)을 그대로 | 경비원에게 **무전 지시**, 진동 교란, **순찰 경로 편집** (§4.7) |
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

관제사는 순찰 경로를 고칠 수 있지만(§4.7) 같은 이유로 제한이 있습니다: 안쪽 방(메인 금고)에는 점 1개, 다른 방은 2개까지, 이웃한 두 점은 걸어서 `VS_ROUTE_MIN_PX` 이상 떨어져야 합니다. 경로를 키패드 문 앞에 몰아 두면 순찰 시계가 같은 방에서만 찍혀 전력이 차지 않습니다 (규칙 2).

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
| `VS_ROUTE_CAP` | 2, 2, 2, 1 | 순찰 경로의 방마다 최대 점 수 (corridor, workroom, storage, vault) |
| `VS_ROUTE_MIN` / `VS_ROUTE_MAX` | 2 / 7 | 순찰 경로 점 수 (최대 = 방 상한의 합) |
| `VS_ROUTE_MIN_PX` | 350 | 이웃한 두 점(마지막→처음 포함) 사이 최소 걸음 거리 (`MapData.roomDistance`) |
| `VS_ROUTE_COOLDOWN_MS` | 10000 | 판 중 경로 변경 뒤 다음 변경까지 (LOBBY는 없음) |

### 4.2 관제사 명령

명령은 관제사(§5.3) 것만, `Phase.PLAYING`에서만 받습니다. 결과는 상태의 `msg`/`msgSeq`로 돌려줍니다 (`OK`, `NO POWER`, `COOLDOWN`, `NOT NOW`, `NOT HQ`). `msg`는 **명령을 보낸 폰에만** 담기고 다른 폰에는 같은 `msgSeq`에 `"msg":null`입니다 (폰은 `msgSeq`가 바뀌고 `msg`가 있을 때만 토스트).

- 경비원이 도둑을 보는 중이거나 빛을 알아챈 중이면 지시는 `NOT NOW` (전력 안 씀. AI가 어차피 덮어씀).
- 일시정지 중에는 교란·쿨다운·반복 시간이 멈춥니다. 연결 시간 초과만 실제 시간으로 셉니다.

| 명령 | 비용 | 효과 |
|---|---|---|
| `order(room)` | 20 (반복 40) | 경비원이 그 방 **지시 지점**으로 가서 둘러보고 순찰로 복귀. 경비원 머리 위 아이콘은 없음 (`?` 아님). 경비원이 도둑을 보면 평소처럼 AI가 우선 |
| `jam` | 35 | `VS_JAM_MS` 동안 진동 교란. 도둑이 금고 화면(Mode.SAFE, 어느 단계든)이면 진동이 거리와 상관없는 엉터리(200ms마다 무작위 세기)로 바뀜. 교란 중에는 모드와 상관없이 LCD 2줄 `!! JAMMED 4s` (도둑도 공정하게 알 수 있게). 관제사에게는 맞았는지 알려 주지 않음 |
| `ignore` | 10 | 경비원이 **소음을 듣고** 가는 중(INVESTIGATE/LOOK, 지시가 아님, 도둑을 보는 중 아님)이면 바로 RETURN. 아니면 `NOT NOW` |
| `route(pts)` / `route_reset` | 0 | 순찰 경로 바꾸기 / 기본 경로로 (§4.7). 판 중에는 `VS_ROUTE_COOLDOWN_MS`마다 한 번 (`COOLDOWN`). LOBBY에서도 받음 |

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

대전 판에서 무전 도청(§5.12)에 성공하면 기존 순찰 경로 표시와 함께 `PATROL_SHOW_MS` 동안 보드 화면에 `HQ> WORKROOM, JAM` (최근 지시 `VS_ORDER_LOG`개, 새것부터)을 띄웁니다 (`RenderSnapshot.vsHq`). 도청한 뒤에 들어온 지시도 그 시간 안이면 갱신해서 보여 줍니다. 지시가 아직 없으면 `HQ> NO ORDERS`. 기록에는 `JAM`, `IGNORE`, 판 중 경로 변경 `ROUTE`도 들어가고, 안쪽 방 지시는 키패드 앞으로 갔더라도 `VAULT`로 남습니다.
함께 그리는 순찰 경로는 **경비원이 지금 걷는 경로**입니다 (관제사가 고쳤으면 그 경로, 안쪽 방 점은 키패드 문을 지나는 선). 판 중에 바꾼 경로는 경비원이 실제로 새 경로로 넘어간 뒤에 바뀝니다.

### 4.6 연결

- 관제사 신호(`NET_CMD` 아무거나, 스트림이 살아 있으면 1초마다 `ALIVE`)가 `VS_LINK_TIMEOUT_MS` 동안 없으면 `link=3 (LOST)`. 판은 AI만으로 계속되고 보드에 `HQ OFFLINE` 토스트.
- LOST 뒤에 같은 관제사의 신호(`ALIVE` 포함)가 오면 다시 `link=2`. 관제사가 `leave`하면 `link=1`이고 판 중이면 `HQ OFFLINE` 토스트.
- 결과 화면의 LCD는 점수 대신 `THIEF WINS` / `HQ WINS`와 `CENTER: TITLE`.
- LOST이거나 관제사가 없을 때 들어온 `join`은 그 클라이언트를 새 관제사로 받습니다 (같은 폰이 다시 붙는 경우 포함). 관제사가 살아 있는데 다른 클라이언트가 `join`하면 관전자(명령은 `NOT HQ`).

### 4.7 순찰 경로 편집 (12/11)

관제사가 경비원의 순찰 경로(기본: `objects.csv`의 `patrol` p1..p6)를 새로 그립니다. 판정은 보드 엔진(`VsRoute.check`)이 하고, 폰의 검사는 안내일 뿐입니다.

**규칙** (어기면 응답 하나, 경로는 그대로):

| 규칙 | 응답 |
|---|---|
| 점 수 `VS_ROUTE_MIN`(2) ~ `VS_ROUTE_MAX`(7) | `TOO SHORT` / `TOO LONG` |
| 점은 경비원이 설 수 있는 자리 (`NavGrid.free`, 키패드 문 닫힘 기준: 방 안, 가구·벽과 안 겹침) | `BLOCKED` |
| 방마다 점 수: **안쪽 방(vault, 메인 금고) 1개**, 복도·작업실·창고 2개 (`VS_ROUTE_CAP`) | `ROOM FULL` |
| **이웃한 두 점**(마지막→처음 포함)의 걸음 거리 `MapData.roomDistance` ≥ `VS_ROUTE_MIN_PX`(350) | `TOO CLOSE` |
| 읽을 수 없는 `pts` (모르는 방, 좌표 범위 밖 등) | `BAD ROUTE` |

- 350의 근거: 방은 약 800×1280, `ROOM_HOP_PX` = 500. 기본 순찰의 가장 짧은 구간(p5→p6 약 379)은 통과하고, 한 방에서 이웃한 두 점은 방 폭의 절반쯤 떨어져야 합니다. 이웃하지 않은 두 점은 보지 않습니다 (기본 경로도 복도의 p1·p4가 240).
- 문 너머 거리는 소리와 같은 `roomDistance`라서 키패드 문도 지나 셉니다. 안쪽 방 점은 문 반대쪽(그림 아래쪽 키패드 문)에서 재므로 창고 점과는 늘 멉니다. 그래서 안쪽 방은 점 수(1개)로 막습니다.

**언제:**
- **LOBBY:** 언제든, 몇 번이든. 판이 시작되면 경비원이 시작 자리에서 그 경로의 1번 점부터 걷습니다.
- **판 중 (PLAYING):** `VS_ROUTE_COOLDOWN_MS`(10초)마다 한 번, 전력은 안 씀. 경비원은 **지금 가던 순찰점에 닿은 뒤**(또는 지시·소음 뒤 순찰로 돌아갈 때) 새 경로의 가장 가까운 점부터 걷습니다 (이미 그 점에 서 있으면 그다음 점). 그동안 상태의 `routeWait`가 `true`. 기록에 `ROUTE`가 남아 도청하면 도둑도 압니다.
- READY·일시정지·탈출·연출·결과 화면에서는 `NOT NOW`. 일시정지 중에는 쿨다운도 멈춥니다.
- 판마다 쿨다운은 새로. 경로는 그 대전(LOBBY에서 타이틀로 나갈 때까지) 동안 유지되고, 타이틀에서 MULTI PLAY로 새로 들어오면 기본 경로입니다.

**안쪽 방 점:** 키패드 문이 닫혀 있으면 경비원은 그 점 대신 창고의 키패드 문 앞 `VS_KEYPAD_POINT`로 갑니다 (지시와 같음, 문 상태를 알려 주지 않으려고). 그 자리에 닿아도 안쪽 방이 아니므로 순찰 시계는 찍히지 않습니다. 문이 열리면 안으로 들어가 그 점을 찍습니다.

**지시(order)와의 관계:** 그대로 둡니다. 지시는 잠깐 다른 곳에 보내는 것이고, 경로는 평소 순찰입니다. 지시가 끝나면 경비원은 (새) 경로의 가장 가까운 점으로 돌아갑니다. 폰에서 경로는 따로 여는 **순찰 계획 화면**(§6)에서만 고치고, 그 화면에서는 방을 눌러도 지시가 나가지 않습니다 (12/11: 판 중에 방 누르기가 지시와 점 추가로 겹쳐 헷갈렸음).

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
- `op`: `join`, `order`(+`"room"`), `jam`, `ignore`, `leave`, `route`(+`"pts"`), `route_reset` (§4.7).
- `route`의 `pts`: `"corridor:400:620,workroom:450:640,…"` (방 이름:x:y, 순서대로, 정수 방 좌표). 예: `{"id":48213,"op":"route","pts":"storage:300:720,vault:400:440"}`.

**엔진 이벤트로 (`GameEvent` 필드는 그대로):** `NetServer`가 `pts`를 `VsRoute.parse`로 읽어 **점마다 `NET_CMD` 한 건** (op `NET_ROUTE` = 7)을 차례로 넣습니다. `arg`는 31비트 묶음 `점 수 4비트 | 순서 4비트 | 방 2비트 (VsState.ROOMS 번호) | x 10비트 | y 11비트` (`VsRoute.pack`). 엔진은 순서 0부터 모아 점 수만큼 차면 검사합니다. 읽을 수 없으면 `arg` -1 한 건 (`BAD ROUTE`), 점이 0개면 `arg` 0 한 건 (`TOO SHORT`). `route_reset`은 `NET_ROUTE_RESET` (8) 한 건. 한 요청의 점들은 NetThread가 이어서 넣으므로 사이에 끼는 것은 ALIVE 같은 다른 명령뿐입니다.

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
  "route": [ { "room": "corridor", "x": 400, "y": 620 }, { "room": "storage", "x": 300, "y": 720 } ],
  "routeCustom": true, "routeWait": false, "routeCooldown": 4200,
  "routeRule": { "min": 2, "max": 7, "dist": 350, "cooldown": 10000,
                 "cap": { "corridor": 2, "workroom": 2, "storage": 2, "vault": 1 } },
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
- `route`: 관제사가 정한 순찰 경로 (안 고쳤으면 기본 p1..p6). 판 중에 바꿨으면 경비원이 아직 옛 경로여도 새 경로 (`routeWait` = `true`). `routeCustom`: 기본이 아님. `routeCooldown`: 다음 변경까지 ms (판 중에만). `routeRule`: §4.7 규칙 값 (폰 안내용).
- `msg`에 경로 응답이 더해짐: `TOO SHORT`, `TOO LONG`, `BLOCKED`, `ROOM FULL`, `TOO CLOSE`, `BAD ROUTE`.

## 6. 폰 화면 (`app/web/`)

- 한 장짜리 페이지 (`index.html`, `app.js`, `style.css`), 라이브러리 없음. 세로 폰 기준, 글자는 영어 (게임과 같게).
- 지도는 `/map/objects.csv`를 읽어 **설계도 모양**으로 그림: 방 4개를 `작업실 | 복도 | 창고` 가로로, 안쪽 방은 창고 위. 가구(`blocks_move`)는 윤곽 사각형, 문·출구·금고·키패드·순찰점 표시.
- 방을 누르면 그 방 지시 (비용 표시, 반복이면 2배 강조). 아래에 `JAM`, `IGNORE` 버튼 (비용·쿨다운), 전력 막대, 위에 남은 시간·의심도·연결 상태, 최근 지시, `msg` 토스트.
- LOBBY: `JOIN AS HQ` 버튼. 관제사가 이미 있으면 관전 화면. 결과: `HQ WINS` / `THIEF WINS`.
- 순찰 경로 (§4.7): 지도에 늘 `state.route`를 번호와 점선으로 그림. 관제사는 LOBBY 카드의 `PLAN THE PATROL` 또는 판 중 `ROUTE` 버튼(JAM·IGNORE 옆, 쿨다운 막대)으로 **순찰 계획 화면(Patrol Planner)**을 엶.
  - 따로 된 화면 (12/11): 머리 제목이 `Patrol Planner`, 지도에 금색 테두리, 시간·무전 기록 자리에 계획 안내(`BEFORE THE ROUND` / 판 중이면 빨간 `GAME RUNNING · 2:42`)와 규칙. 판은 계속 흐르고 경비원도 지도에 그대로 보임. **방 버튼은 꺼져 있어 지시가 나가지 않음**. 지시는 `CANCEL`이나 `SEND`로 닫은 뒤 평소 화면에서.
  - 정류점(stop)을 **끌어서 옮김**: 잡은 자리에서 손가락과 함께 움직이고(점프 없음) 다른 방으로도 넘어감. 끄는 동안 점 위에 `STOP 6 · STORAGE` 꼬리표. 가구 위면 내려놓을 자리를 점선 고리로 보여 주고, 놓으면 300px 안의 가장 가까운 빈 자리로 (그래도 없으면 제자리로, `NO ROOM TO STAND`).
  - 점을 누르면 선택 (금색 고리, 앞뒤 구간 굵게), 다시 누르거나 빈 곳을 누르면 해제. `+ ADD STOP`: 선택한 점(없으면 마지막) 뒤에, 그 구간의 방에서 두 새 구간이 모두 넉넉히 긴 자리 중 돌아가는 길이 가장 짧은 곳에 넣고 선택. `− REMOVE`: 선택한 점을 뺌 (최소 수 아래로는 안 됨).
  - 방 이름 옆에 `1/2`처럼 쓴 수. 끌어서 상한을 넘겨도 일단 놓을 수 있음: 그 방 수가 빨간 `3/2 OVER`, 그 방 점이 빨강, 아래 줄 `CORRIDOR HAS 3 · MAX 2 · MOVE ONE OUT`, `SEND`가 멈춤 (예전처럼 튕겨 돌아가지 않게).
  - 너무 가까운 구간은 빨간 점선과 빨간 점, 아래 줄에 `STOPS 3 & 4 TOO CLOSE`. `SEND` 버튼은 문제나 쿨다운이 있으면 흐리게 이유를 보임.
  - 버튼 `SEND` (기본 경로와 같으면 `route_reset`을 보냄), `DEFAULT` (기본 경로로), `CANCEL`. 보드가 `OK`하면 계획 화면을 닫고 `ROUTE SET`.

## 7. 개발과 시험

| 할 일 | 방법 |
|---|---|
| 규칙 테스트 (PC) | `sh app/test.sh` (`VersusTest` 포함) |
| 폰 화면만 | `py tools/vs_mock.py` → `http://localhost:8080` (가짜 상태로 움직이는 경비원·소음, 명령 반응, 경로 편집). 경로 편집을 LOBBY에서 보려면 `--lobby-wait 9999` 뒤 `/mock/start` |
| 에뮬레이터 전체 | `sh app/build.sh emu` → `adb forward tcp:8080 tcp:8080` → PC 브라우저 `http://localhost:8080` |
| 보드 (Wi-Fi) | 폰 핫스팟 **WPA2 · 2.4GHz** → 보드 연결 → LOBBY에 뜬 주소를 폰에서 열기 |
| 보드 (Wi-Fi 없음) | 노트북을 핫스팟에 연결, 보드는 USB: `adb forward tcp:18080 tcp:8080` + `py tools/lan_bridge.py` (노트북 0.0.0.0:8080 → 127.0.0.1:18080). 폰은 노트북 주소로 |

실습실에서 확인할 것: ① 보드 설정에 Wi-Fi가 있는지, 핫스팟에 붙는지 ② 폰 브라우저로 보드 주소가 열리는지 (핫스팟의 기기 간 통신 차단) ③ 2인 한 판 밸런스 (전력·비용).
