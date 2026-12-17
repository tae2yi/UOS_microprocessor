# app — 사일런트 다이얼 앱

규칙과 수치는 [docs/game-schema.md](../docs/game-schema.md)가 기준입니다. 맵 버전(방 4개, `MAP_ENABLED = true`)과 금고만 버전(금고 3개)이 같은 엔진에 들어 있습니다. 타이틀 (12/11): **SINGLE PLAY** = 그 안에서 **DEMO** (발표용 고정 시나리오, 아래 "데모와 난이도") · **NORMAL** · **HIGH** (안에서는 `Difficulty.EASY` / `HARD`), **MULTI PLAY** = 폰 브라우저 관제사와 2인 대전 (아래 "관제실 대전"), **HOW TO PLAY** = 게임 화면 그림 7쪽 (좌우로 넘김, 그림은 `app/howto/`, 쪽 내용은 `gfx/HowTo`), **RECORDS**. 금고만 버전은 맵 좌표표(`art/map`, `art/inspect`)가 apk에 없을 때만 뜹니다 (그때는 MULTI PLAY·DEMO 없음).

HOW TO PLAY 그림을 다시 찍을 때: 에뮬레이터(`sh build.sh emu`)에서 판을 시작하고 `adb shell am broadcast -a uos.silentdial.CAPTURE --es place <방>,<x>,<y>` (플레이어 자리), `--es guard <방>,<x>,<y>,<각도>` (첫 경비원), `--ez escape true` (경보·탈출)로 장면을 만든 뒤 `adb exec-out screencap -p`로 찍고 `sips`로 800×875를 잘라 640×700으로 줄입니다. 이 방송은 adb 셸(DUMP 권한)만 보낼 수 있고 화면이 켜져 있는 동안만 받습니다 (`MainActivity.capture`).

## 데모와 난이도

**DEMO** (12/18 발표용, [game-schema §5.14](../docs/game-schema.md)): SINGLE PLAY 메뉴의 첫 항목. EASY 고정으로 NORMAL·HIGH와 같은 인트로 컷신을 보고 시작합니다 (가운데 = 다음 장면, 아래 = 건너뛰기, 왼쪽 = SINGLE PLAY 메뉴로). 인트로 영상은 타이틀에서 SINGLE PLAY를 가리키는 동안 미리 준비합니다. 기록(RECORDS)에는 남지 않습니다. 시드·정답·무전 주파수·키패드 순서·힌트 자리·경비원 동선이 고정이라 할 때마다 같은 판이고, 금색 목적지 표시가 다음에 할 일을 알려 줍니다 (아래쪽 "DEMO · STEP n / 34" 상자는 12/09부터 끔). 메인 금고 드릴이 관통하면 경비원이 금고 방에 한 번 들어와 둘러보고 나갑니다 (12/11): 금고에서 물러나 손전등을 끄고 기둥 뒤에 숨었다가 나가면 이어 갑니다. 컷신 뒤 게임 부분은 쉬지 않으면 약 70초, 단계마다 4초씩 읽으면 약 2분 30초입니다.

보드 장치를 모두 한 번씩 씁니다 (장치별 표는 §5.14):

1. 빛 센서를 가려 손전등 끄기 (CDS) → 2. 경비원이 복도를 한 번 돌고 갈 때까지 기다리기 (LED 2 → 8개, 피에조 발소리) → 3. 손전등 켜기 → 4~6. 복도 왼쪽 위 경비원 책상의 무전기: 다이얼을 돌려 삑이 빠르고 높아지는 곳에서 멈춤 (VR, 피에조, LCD 주파수·신호) → 7~10. 복도 오른쪽 사진 탁자를 조사하고 입김으로 먼지 걷기 (SHT20, 메인 금고 범위 힌트) → 11~14. 오른쪽 문으로 창고, 오른쪽 아래 나무 상자 위 메모에서 키패드 순서 읽기 → 15~18. 위쪽 안쪽 문 키패드에 버튼 3개 (버튼, 스텝모터, FND 맨 앞 숫자) → 19~27. 메인 금고 4단계: 드릴(다이얼 = 강도, 가운데 버튼을 누르고 있기, 관통하면 바로 놓기. 진동 패턴, 스텝모터 연속 회전) → 쇳가루 불기(SHT20, 또는 좌·우 버튼) → 철사 따기(다이얼 각도 + 가운데 버튼, 높아지는 팅·스텝모터·화면 막대) → 다이얼(진동 틱이 가장 긴 곳에서 확정, 문이 열릴 때 스텝모터 한 바퀴) → 28~30. 경보가 울리면 창고 → 복도 → 아래쪽 출구로 달리기 (LED 깜빡임, FND 탈출 초, 복도에 나오면 경비원이 작업실에서 쫓아 나옴).

**정답은 화면에 나오지 않습니다.** 안내 글에는 메인 금고 숫자도, 돌릴 방향도, 키패드 순서도 없고, 다이얼이 정답 위에 있어도 글이 바뀌지 않습니다. 금고 화면·LCD·FND는 보통 판과 같습니다 (LCD `M __ 25-34`, 진동). 발표자용: 메인 금고 30, 무전 95.2 MHz (다이얼 72), 키패드 위 → 오른쪽 → 가운데 (`GameConfig.DEMO_MAIN_CODE` / `DEMO_RADIO_TARGET` / `DEMO_KEYPAD_CODE`). 키패드 순서는 메모를 읽은 뒤 맵 화면의 LCD에도 `K U>R>C`로 돌아가며 나옵니다.

EEPROM은 12/11부터 쓰지 않습니다. 기록은 온라인 기록판(아래 "온라인 기록판")에 올리고, 데모 기록은 DEMO 종류로 따로 쌓입니다.

데모 화면에는 아래 버튼 안내 줄이 없고 조작은 DEMO 안내 상자에만 나옵니다 (12/09). 봐주는 것: 제한 시간 10분, 탈출 90초에 경비원이 느림, 입김이 감지되지 않아도 8초 보고 있으면 먼지가 걷힘, 키패드 화면은 30초 동안 안 눌러야 닫힘, 틀려도 다시 하면 됨, 랭킹에 안 들어감. 값은 `core/GameConfig.java`의 `DEMO_*`. 의심도와 경비원은 보통 판과 같음 (12/09: 의심도 100이면 붙잡힘 엔딩, 경비원은 소음·손전등에 반응. 조용히 안내대로 하면 순찰·정답·힌트 자리가 고정이라 매번 같은 판).

| 난이도 (맵 버전) | 경비원 | 작은 금고 / 메인 금고 숫자 | 진동 | 제한 시간 |
|---|---|---|---|---|
| EASY | 1 | 1 / 1 | P1 / P2 (정답 근처 연속 진동) | 7분 |
| HARD | 2 | 2 / 2 | P4 / P4 (틱 길이만) | 9분 |

난이도는 둘입니다 (12/08, NORMAL 없앰). 메인 금고는 숫자 앞에 세 단계가 더 있습니다 (`docs/upgrade.md` §3, 값은 `GameConfig`의 `DRILL_*`·`BLOW_*`·`PICK_*`, { EASY, HARD } 순서, 모두 잠정):

| 단계 | 조작 | EASY / HARD |
|---|---|---|
| 1 DRILL | 다이얼 = 드릴 강도, 가운데 버튼을 누르는 동안 돎. 녹색 구간은 드릴을 돌리는 동안 계속 떠다니므로 다이얼로 따라가야 함 (12/09). 구간 안에서만 제 속도로 뚫리고, 약하면 헛돌고, 세면 느리고 빨리 달아오르고 의심도. 구간 안에서도 천천히 달아올라 열이 다 차면 드릴이 꺼지고 잠시 안 돎 (과열 잠금, 쉬어 가며 뚫기). 75%부터 게이지가 흐려지고 빠르기가 시도마다 다름. 관통하면 바로 놓아야 함 (늦으면 유리 파손: 의심도 +35, 진행도 60%로) | 구간 폭 26% / 16%, 끝에서 끝까지 약 7초 / 4초, 전체 8초 / 11초 (쉬는 시간 빼고), 과열 잠금 2.5초 / 3.5초 (DEMO 2초, 열 0.4 아래까지), 놓을 시간 0.9초 / 0.6초, HARD는 유리 2번이면 잡힘 |
| 2 BLOW | 입김 한 번, 또는 왼쪽·오른쪽 버튼 번갈아 10번 (의심도 조금) | 같음 |
| 3 PICK | 다이얼 = 철사 각도 (화면 눈금 고리의 바늘·숫자), 가운데 = 찔러 보기. 정답에 가까울수록 실린더·보드 스텝모터가 많이 돌고 '팅'이 높고 가까움 막대가 김 (찔러 볼 때 진동 없음, 고정될 때만 한 번). 오차 안이면 고정 | 철사 2개 ±2칸 / 3개 ±1칸, 지난 시도 점 4개 / 없음 |
| 4 DIAL | 예전과 같은 숫자 맞추기 | 숫자 1개 / 2개 |

기존 버튼 드라이버(뗌 이벤트 없음)에서는 드릴이 가운데 버튼을 누를 때마다 켜짐/꺼짐으로 바뀝니다. 판이 끝나면 결과 화면 앞에 엔딩 컷(`core/EndingScript`, 가운데 = 다음, 아래 = 건너뛰기)이 나옵니다.

HARD의 둘째 경비원은 같은 순찰 길을 반 바퀴 어긋나게 돕니다 (첫째가 작업실 쪽일 때 둘째는 창고 쪽, 복도에서 엇갈림). 같은 방에 둘이 같이 있으면 화면의 손전등 빛·시야는 한 명 것만 빛 셰이더가 그리고, 다른 한 명은 몸과 시야 테두리 선, '?'·'!'로 보입니다. 난이도 화면은 이 표의 값을 `Types.Difficulty`에서 읽어 두 줄로 보여 줍니다.

## 관제실 대전 (VERSUS)

규격은 [docs/multiplayer.md](../docs/multiplayer.md). 보드 = 도둑, 폰 브라우저 = 관제사. 앱이 켜지면 `net/NetServer`가 웹서버를 엽니다 (포트 8080, 쓰는 중이면 8081..8089, 맵 데이터가 있을 때만). 폰 화면은 `app/web/*` → `assets/web/` (build.sh가 복사).

- 타이틀 **VERSUS** → LOBBY: 접속 주소 (`http://<보드 IP>:8080`)와 관제사 상태 (WAITING FOR HQ / HQ CONNECTED / HQ LOST). 와이파이 주소가 없거나 서버를 못 열면 `NO NETWORK`. 주소는 5초마다 다시 찾으므로 앱을 켠 뒤 핫스팟에 붙어도 됩니다. 가운데 = 시작 (관제사가 접속해 있을 때만), 왼쪽 = 타이틀.
- 판 중에는 왼쪽 위 `HQ ONLINE` / `HQ OFFLINE`, 진동 교란 중 `JAMMED 4s` (금고 화면은 잡음), 무전 도청에 성공하면 맵 아래 `RADIO INTERCEPT` 줄. 결과 화면 맨 위 `THIEF WINS` / `HQ WINS`.
- HTTP: `GET /` · `/<파일>` (assets/web), `/map/objects.csv` · `/map/rooms.csv`, `GET /api/state?id=N`, `GET /api/stream?id=N` (SSE, 200ms마다), `POST /api/cmd` (본문 `{"id":N,"op":"join|order|jam|ignore|leave","room":"workroom"}`, 응답 204, 결과는 다음 상태의 `msg`).
- 스레드: `NetThread` (논블로킹 accept·요청, 요청은 3초 안에 다 와야 함) + `NetPushThread` (SSE 200ms, 관제사 스트림이 살아 있으면 1초마다 `NET_ALIVE`, IP 다시 찾기). 판단은 엔진만 합니다. 로그 태그 `SilentDial` (`versus: ...`).

에뮬레이터에서 시험 (호스트 8080은 `tools/vs_mock.py`가 쓸 수 있어 18080으로):

```bash
sh app/build.sh emu
adb forward tcp:18080 tcp:8080
curl "http://127.0.0.1:18080/api/state?id=5"
curl -N --max-time 2 "http://127.0.0.1:18080/api/stream?id=5"                         # data: {...} 줄이 초당 5번
curl -H 'Content-Type: text/plain' -d '{"id":5,"op":"join"}' http://127.0.0.1:18080/api/cmd   # → operator 5, link 2
# PC 브라우저로 http://localhost:18080 을 열면 폰 화면 (관제사)
adb shell input keyevent KEYCODE_DPAD_DOWN   # 타이틀에서 한 번 → MULTI PLAY, KEYCODE_DPAD_CENTER → LOBBY → (접속 뒤) 시작
```

스트림 없이 `join`만 하면 3초 뒤 `link 3` (LOST)이 됩니다 (관제사 신호 = 명령 또는 열린 스트림). 보드: 폰 핫스팟(WPA2, 2.4GHz)에 보드를 붙이고 LOBBY 주소를 폰에서 엽니다. 보드에 와이파이가 없으면 USB로 `adb forward tcp:18080 tcp:8080` + `py tools/lan_bridge.py`, 폰은 노트북 주소로 (LOBBY에는 `NO NETWORK`와 USB 안내가 뜨지만 서버는 돕니다).

## 온라인 기록판

12/11 사용자 결정: 탈출한 판을 닉네임과 함께 **https://leaderboard.example.com** 에 올립니다 (EEPROM 랭킹은 없앰). 서버는 `web-server/` ([web-server/README.md](../web-server/README.md), [PLAN.md](../web-server/PLAN.md)), 규칙은 [game-schema §6](../docs/game-schema.md).

- **빌드할 때 키가 있어야 올라갑니다.** `leaderboard.properties.example`을 `leaderboard.properties`로 복사하고 `key=`를 채웁니다 (git에 안 넣음, `.gitignore`). 키는 서버에서 받습니다 (예시 파일 주석의 ssh 명령). `build.sh`가 키를 빌드마다 새 무작위 mask와 XOR해 자바 클래스(`build/gen`)와 `assets/lbm.bin`으로 나눠 넣으므로 apk에 키가 그대로 들어가지 않습니다. 파일이 없으면 경고 한 줄과 함께 기록판 없이 빌드됩니다 (판은 그대로, 기록은 보드 큐에만).
- **보드 파일** (`/sdcard/silentdial/`, 앱을 다시 깔아도 남음): `board.id`(보드 id), `pending.json`(못 보낸 기록), `top.json`(기록판 캐시), `names.txt`(최근 이름 3개).
- **흐름:** 판 시작 때 티켓을 받고(못 받으면 그 판은 오프라인 판), 탈출하면 결과 화면에서 `POST TO THE LEDGER?` (가운데 = 예, 왼쪽 = 아니오) → 화면 키보드로 이름 → 보내고 순위를 보여 줍니다. 연결이 안 되면 큐에 두었다가 다시 보냅니다.
- **시험할 때 주의:** 기록판에는 지우는 기능이 없습니다. 실제 서버로 시험 기록을 보내지 마세요 (이름 창까지 보고 CANCEL). 로그는 `adb logcat -s SilentDialNet`.
- 끄려면 `GameConfig.LEADERBOARD_ENABLED = false`.

## 진동 조정

진동 수치는 전부 `core/VibTuning.java` 한 곳에 있고, **보드의 글 파일로 덮어쓸 수 있습니다** (재빌드·재설치·앱 재시작 없음). 실습실에서는 이렇게 합니다.

```bash
cp app/vib.properties.example vib.properties      # 기본값이 다 적혀 있음. 고칠 숫자만 고침 (나머지 줄은 지워도 됨)
adb shell mkdir -p /sdcard/silentdial
adb push vib.properties /sdcard/silentdial/vib.properties
adb logcat -s SilentDial                          # "vib tuning: read /sdcard/silentdial/vib.properties" 와 적용된 값 전체, 틀린 줄은 경고
# 앱이 켜져 있으면 1초 안에 적용됨. 게임 안에서 바로 느껴 보고, 숫자를 고쳐 다시 push
adb shell rm /sdcard/silentdial/vib.properties    # 지우면 기본값으로 돌아감
```

- 앱은 켤 때와 그 뒤 1초마다 `/sdcard/silentdial/vib.properties`, 없으면 `/data/local/tmp/silentdial_vib.properties`를 봅니다 (`hw/Hub`). `/sdcard`가 안 읽히는 보드면 둘째 경로에 push 하세요 (`adb push vib.properties /data/local/tmp/silentdial_vib.properties`).
- 형식은 `키=값,값,...`, `#`은 주석. 키와 뜻·범위는 `vib.properties.example`의 주석 그대로입니다: `p1..p4.zone/duty/tick/tickduty/pulse`(다이얼 프로필: 단계마다 틱 길이·세기·떠는 횟수), `tick.duty`(대전 교란 중 틱), `tick.gap`(떠는 사이 ms), `tick.sound`(스피커 틱 소리 %), `dial.fast`(이 칸/초보다 빨리 돌리면 거리를 숨김, 느려진 뒤 다시 느껴지기까지 ms), `drill.under/in/over/free`(드릴 해머 on_ms,off_ms,세기), `drill.overheat`(과열 잠금 한 번 ms,세기), `pick.set/release` (찔러 볼 때의 `pick.tick/duty`는 없앰, 12/09), `brush.tick`, `glass`, `open.bolt`, `open.door`.
- 모르는 키, 개수가 틀린 값, 범위 밖 값은 그 줄만 버리고 기본값을 씁니다 (logcat 경고). 드릴을 돌리는 중에 바꾸면 지금 패턴이 새 값으로 다시 나갑니다.
- 마음에 드는 값이 정해지면 `VibTuning.java`의 기본값을 그 숫자로 고치고 `vib.properties.example`을 `VibTuning.dump()` 결과로 바꿉니다 (`sh app/test.sh`의 `vibExampleFile`이 둘이 같은지 봄).
- **빨리 돌리면 거리를 숨김 (12/17, 게임 규칙):** 다이얼을 `dial.fast`(기본 15칸/초)보다 빨리 돌리는 동안과 그 뒤 300ms는 칸 틱이 늘 S0 틱(소리도 같음)이고 정답 근처 연속 진동(p1~p3)도 꺼집니다. 막 돌리며 진동으로 정답 근처를 훑어 찾지 못하게 하는 장치입니다. 모든 금고·모드에 적용됩니다.
- **12/17 기본값:** 다이얼 시험 모드에서 사용자가 맞춘 p4(HIGH) 틱 길이 10·16·20·26ms, 세기 100·90·70·75%, p5(데모 메인 금고, p4보다 쉽게) 10·16·20·28ms, 95·95·80·80%, 스피커 틱 소리 30% (100%이면 1단계 진동이 소리에 묻힘. 소리는 모든 금고에 적용), 간격 15ms.
- **다이얼 시험 모드 (12/17):** 금고만 버전에서 다이얼 틱을 보드 버튼으로 바로 맞춥니다. 경비원·제한 시간·의심도가 없습니다.
  - 켜기: `adb shell am start -n uos.silentdial/.MainActivity --ez dial_lab true` → SINGLE PLAY → **Normal = 데모 메인 금고 p5**, **High = p4** (HIGH 금고·HIGH 맵 판 메인 금고). 세 금고 모두 그 프로필
  - 금고 화면 아래 표: 단계 S0(정답에서 10칸 이상)·S1(3~9칸)·S2(1~2칸)·S3(정답)마다 **길이 ms · 세기 % · 떠는 횟수**, 그리고 **떠는 사이 간격 ms**, **스피커 틱 소리 %**, **FAST >**(이보다 빨리 돌리면 거리를 숨기는 칸/초), **SETTLE**(느려진 뒤 다시 느껴지기까지 ms). 지금 다이얼이 있는 단계 줄에 ◆, 빨리 돌리는 중이면 위에 빨간 `TOO FAST`와 지금 속도
  - ▲▼ = 칸 고르기, ◀▶ = 값 −/+ (길이 2ms, 세기 5%, 횟수 1, 간격 5ms, 소리 10%씩). 바꾸면 그 단계 틱을 한 번 떨어 보여 줌. ● = 숫자 확정 (평소대로), ● 길게 = 일시정지
  - LCD: 1줄 `LAB P4 d=05 S1` (정답까지 칸, 단계), 2줄 고른 칸 `> S1 LEN 16ms`
  - 바꾼 값은 기본값과 다른 것만 `/sdcard/silentdial/vib.properties`에 저장됩니다 (위 조정 파일과 같은 파일이라 **보통 게임에도 그대로 적용**). 기본값으로 돌리려면 그 파일을 지웁니다. 정한 값은 `VibTuning.java` 기본값으로 옮깁니다.
- 진동 모터가 약해서 짧은 on_ms(10ms 안팎)가 안 느껴지면 on_ms를 먼저 늘리고, 드릴 네 가지는 on/off 비율과 주기가 서로 확실히 다르게 잡으세요 (기본: 약함 12/90, 파고듦 28/42, 과열 40/20, 관통 10/10).

## 빌드와 실행

Gradle 없이 SDK build-tools와 NDK로 만듭니다 (다운로드 없음, [board-check/gpubench](../board-check/gpubench/build.sh)와 같은 방식).

```bash
sh app/test.sh            # PC에서 규칙 테스트 (안드로이드 없이 GameEngine + 소리 규칙 AudioDirector)
sh app/build.sh           # app/silentdial.apk
sh app/build.sh install   # 빌드 후 adb install -r, 실행
```

**보드에 설치가 `INSTALL_FAILED_INSUFFICIENT_STORAGE`로 실패할 때** (실습실 공용 보드라 `/data` 여유가 300MB 안팎, apk는 약 110MB): `-r`로 바꿔 끼우려면 옛 apk와 새 apk가 같이 있어야 해서 모자랍니다. 지우고 설치하면 됩니다 (앱 데이터는 cache뿐. 랭킹은 EEPROM, 진동 조정은 `/sdcard`). 실패한 `adb install`은 `/data/local/tmp/silentdial.apk`를 남기고, 런처·구글 검색이 지운 apk를 열어 둔 채라 공간이 안 풀릴 수 있으니 그것도 정리합니다.

```bash
adb shell rm -f /data/local/tmp/silentdial.apk
adb uninstall uos.silentdial
adb shell 'for p in /proc/[0-9]*; do ls -l $p/fd 2>/dev/null | grep -q "silentdial.*apk (deleted)" && kill ${p#/proc/}; done'   # 지운 apk를 쥔 프로세스(런처 등) 다시 시작
adb push app/silentdial.apk /cache/sd.apk && adb shell pm install /cache/sd.apk && adb shell rm /cache/sd.apk   # /cache 파티션(250MB)을 거쳐 설치
```

필요: JDK 11, SDK `platforms/android-19`, build-tools 33, NDK r25 (r26부터 API 19 미지원). `art/render/*.png`가 있으면 `tools/check_assets.py`를 통과해야 apk에 들어갑니다. 좌표표 `art/map/*.csv`, `art/inspect/inspect.csv`는 `assets/map/`으로 들어갑니다.

보드 없이 확인할 때는 Android-x86 4.4 VM(`~/Documents/UTM/ubuntu20/AVD`의 `Start KitKat API 19.command` → `Connect KitKat ADB.command`)에 설치합니다. VM은 x86이라 JNI 라이브러리가 안 올라가고 GLES 2.0이 없어서, **장치 없이 Canvas 렌더러로 화면만** 돕니다.

| 키 (VM·USB 키보드) | 동작 |
|---|---|
| 방향키, Enter | 버튼 B2~B5, B1 (누르고 떼기가 와서 맵에서 누르고 있는 동안만 걷기, 가운데 길게 = 한 화면 뒤로, 맵에서는 일시정지) |
| Q / E | 다이얼 -1 / +1 (다이얼 VR이 없을 때는 화면을 돌려도 됨) |
| C | 손전등(CDS) 가리기·켜기 |
| B | 입김 |

GLES 2.0 렌더러(손전등 셰이더)는 arm64 에뮬레이터 `SilentDial_GL`에서 확인합니다. 이 에뮬레이터는 armeabi-v7a를 못 돌려서 `lib/armeabi-v7a/libsilentdial.so`를 뺀 사본을 설치합니다. `adb shell input keyevent`로는 키를 누르고 있을 수 없어서, 걷기 시험은 `adb root` 후 가상 키보드 장치에 `sendevent`로 눌림·뗌을 보냅니다.

## 구조

```
src/uos/silentdial/
  MainActivity.java      화면 하나 (GL 또는 Canvas), 터치·키 → GameEvent
  core/                  안드로이드 없는 순수 Java (PC 테스트 대상)
    GameEngine           규칙 전부 (금고만·맵). 입력 GameEvent, 출력 OutputCmd + RenderSnapshot
    CycleGuard           금고만 버전 경비원 (28.4초 주기)
    MapData              맵 좌표표 (rooms/objects/inspect.csv) 읽기, 문 경로(BFS), 방 거리
    MapCamera            맵 카메라 (게임 좌표 ↔ 월드 m ↔ 방 그림 픽셀, camera.csv, 따라가는 화면)
    NavGrid              방 하나의 발 상자 충돌, 20px 격자 A* 길찾기 (경비원)
    MapGuard             맵 경비원: 순찰·소리 조사·둘러보기·복귀·추격, 시야 원뿔
    MapHints             판마다 힌트 만들기 (RANGE·DIGIT·RELATION·EXCLUDE·ORDER·SMUDGE·DECOY)
    Sensors              다이얼 필터, CDS 가림 판정, 입김 판정
    Record·Leaderboard   온라인 기록 한 건 (서버로 보내는 JSON) · 받아 온 기록판 (12/11, EEPROM 랭킹을 대신함)
    Names·Sign           닉네임 규칙(서버와 같은 금칙어) · HMAC 서명 (web-server/api와 같은 형식)
    VibTuning            진동 수치 전부 (다이얼 프로필, 드릴·철사·유리·열림 패턴). 글 파일로 덮어씀 (위 "진동 조정")
    EndingScript         엔딩 컷 장면표 (영상 구간, 편지 글)
    GameConfig, Types, VibProfile, GameEvent, OutputCmd, RenderSnapshot
  hw/
    Native               JNI 입구 (jni/JNIDriver.c → libsilentdial.so)
    Hub                  스레드: Engine, Output(+LCD·피에조·스텝 작업자, 온라인 기록은 net/RecordSync로), Dial, Cds, Climate, Button
  net/
    NetServer            관제실 대전 웹서버 (NetThread: 요청, NetPushThread: SSE·ALIVE·IP). 명령은 GameEvent.netCmd로 엔진에
  gfx/
    SceneRenderer        GLES 2.0. 맵은 색·노멀·깊이 FBO(깊이 렌더버퍼 하나를 같이 씀)에 방 그림과 3D 캐릭터를 그리고,
                         절반 해상도 그림자 패스 → 빛·합성 패스 한 번으로 화면에 낸다. 금고 화면은 흑백·어둡게, 문틈 빛줄기, 붉은 비네트
    Shaders              GLSL ES 1.00 모음 (캐릭터, 그림자 걷기, 빛·합성). 확장 없이, mediump에서도 돌게 highp는 #ifdef로
    Sdm, Actor           3D 캐릭터: assets/model/<name>.sdm(+.png) 읽기·검사 / 스냅샷 위치 보간, 방향 돌리기, 클립 고르기·겹치기
    CanvasView           GLES 2.0이 없을 때 같은 화면을 Canvas로 (손전등은 saveLayer로 근사, 캐릭터는 스프라이트)
    MapScene, Painter    맵·조사·키패드·무전기 화면. GL과 Canvas가 Painter로 같은 순서를 그림. 카메라(따라가기·다가가기·흔들림),
                         경비원 시야·'?'·'!', 가까운 물건 고리와 안내 칩, 먼지, 문 지나기
    Hud                  맵 HUD (남은 시간, 의심 게이지, 찾은 단서, 손전등). 매 프레임 바뀌는 것은 사각형으로
    SafeFx               금고 화면 연출 (다이얼 스프링·딸깍 불빛, 확정·틀림, 문 열림 빛)
    Stage                메뉴·인트로·엔딩 배경과 화면 전환 (잡힘 = 푸른 흰빛 번쩍, 탈출 = 따뜻한 빛)
    EndingFx             엔딩 컷 (영상 장면의 자막, 편지 장면의 글 써지기. 영상을 못 틀면 정지 그림)
    IntroMovie           인트로·엔딩 영상 공용 (MediaPlayer → SurfaceTexture → GL). 난이도 화면에서 미리 준비하고, 처음 틀 때와 장면을 넘길 때는
                         Stage가 검게 덮고(소리도 줄임) 탐색한 뒤 새 장면의 프레임이 올라오면 걷는다 (API 26+는 정확한 위치로 탐색)
    Overlay, Fonts       영어 글자 층 (그림에 글자를 굽지 않음, 내용이 바뀔 때만 다시 그리고 바뀐 줄만 올림)
    Art                  art/render PNG, 없으면 같은 규격으로 대신 그림
    Decoder              PNG 디코드 스레드 (렌더 스레드는 미리 부탁하고, 다 된 것을 프레임마다 띠 몇 줄씩 올림)
  sfx/                   안드로이드 스피커 소리 (보드 피에조와 따로, 아래 "소리")
    Mix, Cue             크기·박자 상수, 소리 이름표 (순수 Java)
    AudioDirector        OutputCmd + RenderSnapshot 변화 → 어떤 소리를 언제 (순수 Java, PC 테스트 대상)
    AudioEngine          SoundPool(효과음) + MediaPlayer(반복 배경), assets/audio 읽기
    GameAudio            소리 스레드 하나 (40ms 주기), 생명주기, 시험 방송
jni/JNIDriver.c          수정 드라이버가 있으면 ioctl, 없으면 기존 드라이버 방식으로 대신
test/                    CoreTest + MapTest + AudioTest (JUnit 없이 main, 실제 좌표표를 읽음)
```

## 맵 화면 그리기 (GL)

한 프레임: ① 색 버퍼(방 그림 + 캐릭터, 알파 0 = 캐릭터 화소) ② 노멀 버퍼 ③ 깊이 버퍼(16bit를 RG에, B = 0 방 / 0.25 플레이어 / 0.35 경비원 / 1 빈 곳)
④ 그림자 버퍼(화면의 1/`GFX_SHADOW_DIV`, R = 플레이어 빛, G = 경비원 빛이 닿는 정도: 화소에서 렌즈 쪽으로 깊이 버퍼를 따라 걸음)
⑤ 빛·합성 (밤 빛 `bg_room_<room>_a` × 세기 + 방 그림 × 손전등 × 그림자 + 되비침·테두리 빛·시야·빛줄기·렌즈 번짐·색 보정·비네트·필름 잡음, 화면 확대·흔들림도 여기서)
⑥ 그 위에 먼지·안내 칩·표시·HUD·글자 층. 맵 한 프레임의 드로우콜은 15~30번입니다.

- **3D 캐릭터**: `art/model/<name>.sdm`(+`.png`)이 apk의 `assets/model/`에 있으면 씁니다 (`py tools/sdm_info.py`로 검사). 없거나 규격에 안 맞으면 로그 한 줄 남기고 스프라이트로 그립니다.
  키프레임 전체를 VBO 하나에 올려 두고 프레임마다 정점 속성의 시작 위치만 바꿉니다. 클립이 바뀔 때는 위치 4줄기(지금 클립 2 + 이전 클립 2)를 정점 셰이더에서 섞어 0.12~0.2초 겹칩니다.
- **밤 빛 `_a`**: 없으면 셰이더가 방 그림 × 푸른 40%로 대신합니다 (그림 파일은 만들지 않음). 손전등을 끄면 밤 빛만, 조금 탈색해서.
- **손전등을 껐을 때의 어둠**: 밤 빛에 `가까움 = mix(1, FAR + (1 − FAR) × (1 − smoothstep(0.25R, R, 발에서의 수평 거리)), 꺼진 정도)`를 곱합니다 (빛·합성 셰이더의 `uDk`, 패스 추가 없음).
  발 둘레 R = `GFX_DARK_RADIUS_M`(1.4m) 안만 보이고 그 밖은 밤 빛의 `GFX_DARK_FAR`(4%)만 남습니다. 꺼진 정도는 `GFX_DARK_FADE_MS`(320ms) 동안 0↔1로 부드럽게 바뀝니다.
  캐릭터도 같은 식(자기 화소의 월드 위치)이라 플레이어는 보이고, 멀리 있는 경비원은 옅은 테두리 빛(30%)만 남습니다. 경비원 손전등·시야 표시·렌즈 번짐·가까운 물건 고리는 줄이지 않습니다. Canvas는 검은 덮개를 96%까지 올리고 같은 반지름의 구멍을 냅니다.
- 품질 스위치는 `core/GameConfig.java`의 `GFX_*`:

| 상수 | 기본 | 뜻 |
|---|---|---|
| `GFX_MODELS` | true | 3D 캐릭터. false면 늘 스프라이트 |
| `GFX_SHADOW_MARCH` | true | 깊이 버퍼를 따라 걷는 손전등 그림자 (가구·사람). false면 사람만 원기둥 그림자 (그림자 패스 없음) |
| `GFX_SHADOW_DIV` | 2 | 그림자 버퍼 = 화면 ÷ 이 값 |
| `GFX_SHADOW_STEPS` | 12 | 플레이어 빛의 걸음 수 (경비원 빛은 2 적게) |
| `GFX_AMBIENT_HALF` | true | `_a`를 절반 해상도로 올림 (방마다 약 1.9MB) |
| `GFX_GRAIN` | true | 필름 잡음 |
| `GFX_DARK_RADIUS_M`, `GFX_DARK_FAR`, `GFX_DARK_FADE_MS` | 1.4, 0.04, 320 | 손전등을 껐을 때 보이는 발 둘레 반지름(m), 그 밖에 남기는 밤 빛의 비율, 켬↔끔 전환 시간(ms) |
| `GFX_AUTO_FALLBACK`, `GFX_SLOW_FRAME_MS` | true, 34 | 맵 프레임의 70%가 34ms(30fps)보다 느린 구간(2초)이 세 번 이어지면 그림자를 원기둥 식으로 낮춤. 낮춰도 20% 넘게 빨라지지 않으면 되돌림. 낮출 때 쓰는 셰이더는 시작할 때 미리 만듦 |

- **프레임 시간·드로우콜 보기**: `adb shell setprop log.tag.SilentDialFps DEBUG` 뒤 `adb logcat -s SilentDialFps SilentDial` (2초마다 fps, 프레임 ms, 렌더 스레드 ms, 드로우콜 수, 그림자 방식, GL 오류). 끄려면 `INFO`로.
- **패스별 GPU 시간 보기**: `adb shell setprop log.tag.SilentDialGpu DEBUG` → 2초마다 `gpu ms/frame (map): pre color normal depth shadow light marks hud text front`. 패스 끝마다 `glFinish`로 기다려 재므로 켜 두면 전체가 느려지고, 화면 버퍼 안에서 끊어 재는 뒤쪽 항목(marks·hud·text)은 렌더 패스를 쪼개는 비용 때문에 부풀려집니다. 비율과 앞뒤 비교로만 보세요. GPU가 느슨해지면 DVFS가 클럭을 내리므로 잴 때만 `adb shell "echo 543 > /sys/devices/11800000.mali/dvfs_min_lock"`로 고정하고 끝나면 `echo 0`으로 풉니다.

### 보드 성능 (HBE-SM9 = Exynos 5422, Mali-T628 MP6 543MHz, 800×1280)

맵 화면은 GPU가 병목입니다 (렌더 스레드 CPU는 프레임당 약 9ms). 화소가 100만 개라 빛·합성 패스의 화소 셰이더 비용이 프레임을 정합니다.

| 맵 프레임 (DEMO 시작 장면) | 빛 패스 | 프레임 |
|---|---|---|
| 처음 (highp, 모든 효과를 모든 화소에서) | 약 65ms | 12.5fps |
| 지금 (mediump + 효과가 닿는 화소에서만) | 약 15ms | 36~40fps |

**12/11 보드에서 찾은 것 (GPU 클럭과 화면 주기)**
- **GPU가 177MHz에 묶여 있었음**: 커널 열 관리 IPA(목표 81°C, 전력 예산 3.5W)가 부팅 때 `gpu_max_power`를 0으로 잡아, 51°C가 넘으면(늘) GPU 몫이 0 → 가장 낮은 클럭. 판이 12~15fps였음. `/system/etc/init.hanback.sh` 끝에 `echo 3110 > /sys/kernel/debug/ipa/gpu_max_power`(커널 기본값)를 넣어 32~36fps (보드 원본은 `init.hanback.sh.orig`). 확인: `cat /sys/devices/11800000.mali/dvfs_max_lock`이 177이 아니어야 하고 `cat /sys/kernel/debug/ipa/gpu_max_power`가 3110.
- **판 중에는 고른 30fps** (`GameConfig.GFX_PLAY_SWAP_INTERVAL = 2`, `MainActivity.vsyncTick`): 32~36fps는 60Hz 화면에서 vsync 한 번·두 번이 섞여 끊겨 보였음. GLSurfaceView를 요청할 때만 그리게 하고 Choreographer가 vsync 두 번에 한 번 `requestRender`. `eglSwapInterval(2)`는 이 보드 드라이버가 무시함. 메뉴는 그대로 60.
- **영상 컷신(인트로·엔딩)도 30fps** (12/11): 60fps로 그리면 영상이 나올 때 패널의 60%쯤이 검게 깜빡였음 (GPU 클럭 고친 뒤, 하드웨어 디코더와 GPU가 같이 돌 때 패널로 나가는 쪽이 모자라는 것으로 봄. `screenrecord`에는 안 잡힘). 영상이 30fps라 더 그려도 새 그림이 없음. 30fps로 묶은 뒤 보드에서 깜빡임 없음 확인.
- **켤 때 로딩 바** (12/11, `gfx/BootView`, `core/BootProgress`): 불러오기(맵 좌표표 → 장치 → 셰이더·화면 버퍼 → 3D 모델·금고 장면 → 소리 → 타이틀 그림)를 배경 스레드·GL 스레드·소리 스레드에서 하고, 첫 화면부터 황동색 바와 단계 이름·%를 보여 준 뒤 다 되면 걷힘. 단계마다 몫(보드에서 잰 시간)이 있고 오래 걸리는 단계에서는 그 몫의 90%까지 천천히 참. 예전에는 onCreate 안에서 다 해서 그동안 화면이 없었음.
- **장치 열 때 온습도 센서를 미리 읽지 않음** (12/11): 첫 값 버리기를 `Native.open`에서 하다가, 보드 온습도 센서 I2C가 막히면(`s3c-i2c 12c90000.i2c: cannot get bus`) 읽기 한 번에 약 12초라 앱 시작이 24초 멈췄음. 이제 ClimateThread가 첫 값을 버림. 센서 장치를 여는 것도 ClimateThread의 첫 읽기 때로 미룸: 기존 드라이버는 open에서 센서와 I2C로 주고받아 버스가 막히면 열기만 약 11초 (보드에서 첫 화면이 8.8초 → 1.1초). 불러오기가 끝난 뒤에 열고, 답이 없거나 한 번에 1.5초 넘게 걸리는 일이 세 번 이어지면 센서를 놓는다 (입김은 발표 모드 터치·키보드 B).
- **대전에서 경비원에게 들킬 때 보드가 느려지다 멈춤** (12/11): 기존 textlcd 드라이버가 ioctl마다 커널 로그를 남기고, 보드 콘솔(시리얼 115200, printk 7)로 나가는 동안 CPU 하나가 인터럽트를 끈 채 약 5ms 묶임 (200줄 1.04초, 콘솔을 끄면 0.07초). 의심도 % 가 1%마다 바뀌어 LCD를 두 줄 통째로(ioctl 34번, 약 170ms) 쉬지 않고 다시 썼음. 고친 것: LCD는 바뀐 줄의 바뀐 곳까지만 쓰고(1% 바뀌면 8번), 초당 4번까지 (`GameConfig.LCD_MIN_INTERVAL_MS`), 의심도 % 를 줄 앞으로 (`SUS  45% ###    `). 보드 쪽: `sh driver/scripts/quiet-console.sh`로 콘솔 수준 1 (부팅 스크립트). 보드에서 다시 확인 필요.
- **열**: 30fps로 묶어도 맵은 GPU가 480MHz에서 85~100% 바빠 판 동안 85~90°C (금고 화면은 177MHz로 내려가 식음). GPU 센서 90°C·95°C에서 커널이 GPU를 480·266MHz로 내리므로 맵 GPU 일을 더 줄여야 여유가 생김.
- 재기: `GPU 클럭·사용률` = `/sys/devices/11800000.mali/clock`, `utilization`, 센서 = `/sys/devices/10060000.tmu/temp` (sensor4 = GPU).

빛 셰이더(`Shaders.light`)를 고칠 때 지킬 것:
- **mediump로 계산** (Mali Midgard에서 highp의 두 배 빠름). 위치 P만 highp로 되살린 뒤 mediump로 내려 씁니다. 깊이 풀기(`zdec`)와 방 밖 격자는 highp.
- **효과는 닿는 화소에서만**: 손전등 원뿔·경비원 원뿔·시야·물건 고리·빛줄기·렌즈 번짐·캐릭터(테두리 빛, 발밑 밤 빛)는 `if`로 범위 밖을 건너뜁니다. Midgard는 화소마다 따로 분기하므로(GPU 묶음 분기가 아님) 손해가 거의 없습니다.
- **화소마다 일차인 값은 정점 셰이더에서** (`VS_L`의 vT·vA·vS·vN·vP), **프레임 상수는 CPU에서** (시간 위상 `uPh`는 2π로 접어 넘김: mediump `sin`이 큰 각도에서 틀어지므로), 비네트 모양은 64×64 텍스처 `uVig`.
- 원래 셰이더와 화면을 비교하면 평균 화소 차이 약 2.6/255 (필름 잡음·캐릭터 움직임 포함)로 눈으로는 구분되지 않습니다.

**끊김 (렌더 스레드를 멈추던 것)**: 보드 CPU(Cortex-A7)에서는 아래가 한 번에 수십~수백 ms라 화면이 멈췄습니다. 지금은 모두 렌더 스레드 밖이거나 나눠서 합니다.

| 일 | 예전 | 지금 |
|---|---|---|
| 앱 시작 (방 그림 16장 디코드·올리기) | 검은 화면 약 11초 | 타이틀까지 약 4초, 방 그림은 타이틀 동안 배경에서 |
| 타이틀에서 SINGLE PLAY를 가리킴 (인트로 그림 8장, 1080×1728) | 약 4초 동안 1.5fps | 50~60fps |
| 영상 준비 / 정지 (MediaPlayer `setDataSource` / `release`) | 0.1초 / 0.2초 멈춤 | 영상 스레드 (`IntroMovie`) |
| 물건을 처음 조사 (확대 그림 디코드) | 0.3~0.6초 멈춤 | 가까이 가면 미리 (`MapScene.prefetchNear`) |
| 그림 디코드마다 7.5MB 새로 잡기 → Dalvik GC가 모든 스레드를 13~19ms씩 멈춤 | 0.6초마다 2~3번 | 디코드는 같은 비트맵에(`inBitmap`), 바이트는 같은 버퍼에 |
| 글자 층 다시 올리기 (자막 타이핑·카운트다운 동안 매 프레임) | 4MB 통째로 8~15ms | 바뀐 줄만, 텍스처 둘을 번갈아 5~6ms. 화면 전체를 덮는 어둡게(`screenDim`)는 GL 사각형으로 |

- **그림 불러오기**: `Painter.prefetch(이름)`으로 미리 부탁하면 `Decoder` 스레드가 디코드해 두고, 렌더 스레드는 프레임마다 0.5MB씩(`STRIP_BYTES`) 텍스처에 올립니다 (7.5MB 그림의 텍스처 자리 잡기 약 20ms + 띠마다 1~3ms). 다 올리기 전에 그 그림이 필요해지면 그 자리에서 마저 올리고, 부탁하지 않았던 그림은 예전처럼 그 자리에서 디코드합니다. 새로 보이는 큰 그림을 넣을 때는 보이기 전에 `prefetch`를 부를 곳을 정하세요.
- **글자 층**: `Overlay.BandCanvas`가 그린 것의 세로 범위를 모읍니다. Overlay에서 새 Canvas 그리기 함수를 쓰게 되면 `BandCanvas`에도 넣어야 그 줄이 올라갑니다 (안 넣으면 화면에 안 바뀌어 보임).
- **느린 프레임 보기**: `SilentDialFps` 태그를 DEBUG로 켜면 60ms가 넘는 프레임마다 `slow frame N ms: upload … before scene … scene … preload … rest …`를 냅니다. 2초마다 줄에는 글자 층을 다시 그린 횟수와 그리기·올리기 시간도 나옵니다.
- 에뮬레이터에서 걷기: `adb shell input keyevent --duration 1500 KEYCODE_DPAD_UP` (누르고 있기가 되는 버전일 때).

## 소리

`art/audio/*.ogg`가 apk의 `assets/audio/`로 들어가고(`build.sh`), 앱이 그 폴더를 읽어 있는 파일만 씁니다. **파일은 모두 선택 사항**이라 하나도 없어도 앱은 그대로 돌고 그 소리만 안 납니다. 보드 피에조·진동(`hw/Hub`의 Output 스레드)은 그대로이고, 스피커 소리는 그 위에 따로 얹습니다.

- **흐름**: 엔진 스레드가 `engine.handle()` 한 번에서 나온 PIEZO·PIEZO_TONE·VIB_TICK 명령을 그 직전·직후 `RenderSnapshot`과 함께 `Hub.OutputTap`으로 넘김 → `GameAudio`가 소리 스레드(`AudioThread`)로 옮김 → `AudioDirector`가 명령과 40ms마다의 스냅샷 변화로 소리를 고름 → `AudioEngine`이 냄. 엔진·그리기 스레드는 소리 때문에 멈추지 않습니다.
- **효과음** (`sfx_*`, `vo_*`): `SoundPool`(동시 8개, 우선순위는 `Cue.PRIORITY`). 변형 `_1.._n`은 번갈아(같은 것 연달아 안 냄), 발소리·다이얼 틱·소음은 속도 ±4%. 풀어서 1MB가 넘는 파일은 4.4에서 잘리므로 `MediaPlayer`로 한 번만 틉니다.
- **반복 배경** (`loop_*`): `MediaPlayer`, 크기는 소리 스레드가 부드럽게 바꿉니다. 잠입·긴장·탈출 음악(D단조 100 BPM 48초)은 같이 시작해 같이 돌리고 크기만 겹쳐 바꿉니다 (`Cue.SYNC_LOOPS`).
- **크기 조정**: `sfx/Mix.java`의 묶음 값(`MASTER`, `SFX`, `UI`, `VOICE`, `MUSIC`, `AMBIENCE`)과 음악 줄이기(`DUCK_*`). 소리마다의 기본 크기는 `Cue.GAIN`·`Cue.LOOP_GAIN` (`art/audio/cues.json`의 `vol`을 옮긴 것, 파일을 다시 만들면 같이 고침).
- **긴장**: 경비원 단계·'?'·'!'·감시에서 0..1 값을 만들어 심장 소리 간격(1.1초 → 0.45초)과 잠입 ↔ 긴장 음악 비율에 씁니다.
- **경비원**: 같은 방이면 거리로 크기, 좌우 위치로 방향. 다른 방이면 작고 낮게(속도 × 0.86).

| 언제 | 소리 |
|---|---|
| 메뉴 이동 / 확정 / 뒤로, 일시정지·계속 | `sfx_ui_move` / `sfx_ui_ok` / `sfx_ui_back` |
| READY, 탈출 시작 | `sfx_ready`, `sfx_alarm_start` |
| 결과 (성공 / 잡힘 / 시간 끝) | `sfx_clear` / `sfx_caught` / `sfx_timeout` (맵 버전 성공은 출구에서 `sfx_door_heavy`, 엔딩의 DAWN 장면이 시작될 때 `sfx_clear`. OUT 장면 동안은 경보가 작게 계속, 12/09) |
| 맵에서 걷기, 가구에 부딪힘·소음 | `sfx_step` (322ms마다), `sfx_noise` |
| 손전등 가림 / 켬 | `sfx_light_off` / `sfx_light_on` |
| 방 이동, 경비원이 방에 들어옴·나감, 키패드 안쪽 문 | `sfx_door` |
| 조사·금고·키패드 화면 열기 / 맵으로 돌아오기 | `sfx_inspect` / `sfx_ui_back` |
| 다이얼 한 칸 (VIB_TICK, 메인 금고는 DIAL 단계만) | `sfx_dial_tick` |
| 드릴 켬 / 끔 / 관통, 도는 동안 (과열 잠금은 끔 소리 + `sfx_blow`를 높고 작게 '치익') | `sfx_drill_start` / `sfx_drill_stop` / `sfx_drill_through`, `loop_drill` (크기: 약함 0.4, 구간 안 0.75, 과열 1.0, 관통 0.9) |
| 유리 파손 (GLASS) | `sfx_glass_break` |
| 쇳가루 쓸기 (좌·우 번갈아) / 입김 | `sfx_brush` / `sfx_blow` |
| 철사 찔러 보기 (PICK 단계의 PIEZO_TONE, 가까울수록 높고 크게: 속도 0.75 → 1.5) / 고정 (SET) / 걸쇠 풀림 (RELOCK) | `sfx_pick_ting` / `sfx_pick_set` / `sfx_pick_set` → `sfx_relock_open` |
| 메인 금고 열림 (`GameConfig.MAIN_OPEN_*`: 0 / 1.2 / 3 / 6 / 8초) | `sfx_bolt` → `sfx_wheel` → `sfx_door_heavy` → `sfx_ledger` → `sfx_alarm_start` |
| 엔딩 컷: 영상 장면 / 편지 장면 | 음악 끔 (영상이 제 소리를 냄, Canvas는 타이틀 음악 작게) / `sfx_letter` + `loop_music_title` 작게 (`Mix.ENDING_MUSIC`) |
| 자리 확정 (OK) / 틀림 (FAIL) | `sfx_dial_set` / `sfx_dial_wrong` (`sfx_dial_near`는 청진기와 함께 안 씀, 12/09) |
| 작은 금고 열림 (OPEN) | `sfx_safe_unlock` → 0.65초 뒤 `sfx_safe_open` |
| 키패드 누름 / 맞음 / 틀림 | `sfx_key_press` / `sfx_key_ok` / `sfx_key_wrong` |
| 입김으로 먼지 걷기, 힌트 / 가짜 힌트 | `sfx_blow`, `sfx_hint` / `sfx_decoy` |
| 작은 금고의 연장 주머니 얻음 | `sfx_item` |
| 무전기 삑 (PIEZO_TONE, 음 높이 따라감) / 주파수 맞춤 | `sfx_radio_beep` / `sfx_radio_lock` + `vo_guard_radio` |
| 경비원 발소리 | `sfx_gstep` (걷기 520ms, 추격 330ms, 금고만 버전은 단계 1~3) |
| 경비원 '?' / 놓침 / '!'·감시 | `sfx_guard_q` + `vo_guard_q` / `vo_guard_lost` / `sfx_guard_alert` + `vo_guard_alert` |
| 긴장 0.42 이상 | `sfx_heartbeat` |
| 타이틀·메뉴 (결과 화면은 5초 뒤) | `loop_music_title` |
| 플레이 | `loop_amb_night` + `loop_music_stealth` ↔ `loop_music_tense` |
| 탈출 | `loop_music_escape` + `loop_alarm` (낮게) |
| 무전기 화면 | `loop_radio_static` (신호가 맞을수록 작게) |

**확인하기** (소리가 안 나는 에뮬레이터에서도): 기본은 조용하고, 켜면 소리마다 logcat 한 줄이 나옵니다.

```bash
adb shell setprop log.tag.SilentDialAudio DEBUG   # 앱을 다시 띄우면 적용 (Mix.DEBUG = true 도 같음)
adb logcat -s SilentDialAudio                     # 있는 파일·없는 파일 목록, "cue sfx_step#2 g=45 pan=0 rate=102", "loop loop_music_tense -> 40 in 600ms" (값은 %)
adb shell am broadcast -a uos.silentdial.AUDIO_TEST --es cue sfx_safe_open        # 소리 하나
adb shell am broadcast -a uos.silentdial.AUDIO_TEST --es loop loop_alarm --ef vol 0.5
adb shell am broadcast -a uos.silentdial.AUDIO_TEST --ez all true                 # 전부 한 번씩
```

시험 방송은 위 로그를 켰을 때만 받습니다. `sh app/test.sh`의 `audio*` 항목이 실제 `GameEngine`을 돌리며 위 표(메뉴, 금고만, 걷기, 경비원, 조사, 키패드, 무전기, 탈출, 결과)를 검사합니다.

## 기존 드라이버로 돌 때

| 장치 | 기존 드라이버에서 | 수정 드라이버 (`driver/`) |
|---|---|---|
| 진동 | 사용자 공간 소프트 PWM 스레드 (진동 중 코어 1개), 패턴(`vibPattern`: on/off/반복/세기)도 그 스레드가 만듦. `adb shell "echo 1 4 1 7 > /proc/sys/kernel/printk"` 먼저 | hrtimer PWM + 패턴 ioctl (`VIB_IOC_PATTERN`) |
| 스텝모터 | 연속 회전(`stepRun`/`stepStop`, 드릴)은 JNI 스레드가 write로 한 스텝씩 | `STEP_IOC_MOVE`(간격 지정) / `STEP_IOC_STOP` |
| 버튼 | 눌림만 → 가운데는 바로 확정, 일시정지는 오른쪽 위 구석 터치 | 눌림·뗌 → 가운데 길게 = 한 화면 뒤로 (맵에서는 일시정지) |
| FND | 계속 쓰는 스레드 (코어 1개) | 열 때 write가 빠르면 자동으로 스레드 안 만듦 |
| 피에조 | 소리마다 500ms 블록, 짧은 소리(틱·딸깍·발소리) 생략 | 길이 지정 ioctl |
