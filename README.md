# 사일런트 다이얼 (Silent Dial)

> 마이크로프로세스응용실습 팀 프로젝트 · 한백전자 **HBE-SM9-Smart** (Exynos 5422, Android 4.4 KitKat, 리눅스 커널 3.10.9)

화면을 보는 게임이 아니라 **손끝(진동)과 귀(소리)로 금고를 여는** 잠입 게임입니다.
가변저항 다이얼을 돌리면 정답에 가까울수록 진동이 달라지고, 경비원이 다가오면 조도센서를 손으로 가려 손전등을 끄고, 먼지 쌓인 단서에는 온습도센서에 입김을 불어 할아버지의 표식을 드러냅니다.

| 항목 | 내용 |
|---|---|
| 과제 조건 | 센서 2개 이상, **센서마다 전용 스레드**, 앱 + JNI + 커널 드라이버 수정 허용 |
| 쓰는 장치 | 센서 3종(가변저항·조도·온습도), 버튼 5개, 출력 6종(진동·LED 8개·FND·Text LCD·피에조·스텝모터), EEPROM |
| 직접 만든 것 | Android 앱(Java, Gradle 없이 빌드), JNI 라이브러리, 수정 커널 드라이버 5개, 블렌더 렌더 파이프라인과 에셋 검사기 |
| 일정 | 발표·데모 12/18, 보고서 12/20 |

## 목차

1. [스토리](#1-스토리)
2. [게임 흐름](#2-게임-흐름)
3. [보드 장치와 역할](#3-보드-장치와-역할)
4. [프로젝트 구조](#4-프로젝트-구조)
5. [설계 아키텍처](#5-설계-아키텍처)
6. [구현 방법](#6-구현-방법)
7. [빌드와 실행](#7-빌드와-실행)
8. [개발 방식](#8-개발-방식)
9. [문서](#9-문서)

---

## 1. 스토리

평생 금고를 만든 장인의 손녀가 주인공입니다. 어릴 때 할아버지에게서 **"금고는 눈이 아니라 손끝으로 여는 것"** 이라고 배웠습니다.

할아버지가 갑자기 돌아가신 뒤, 한 수집가가 사기로 공방을 건물째 넘겨받았습니다. 노리는 것은 메인 금고 안의 **마스터 장부**, 할아버지가 만든 모든 금고(은행·박물관·개인 고객)를 여는 법이 적힌 단 한 권의 책입니다. 수집가도 금고를 열지 못해 공방을 봉인하고 경비만 세워 두었는데, **내일 아침 해체 업자들이 금고를 통째로 뜯어 갑니다.**

오늘 밤, 주인공은 전기가 끊긴 공방에 숨어듭니다. 번호는 모르지만 할아버지는 손녀와 보물찾기를 하던 사람이라 물건 곳곳에 표식을 남겨 두었습니다. 경비원의 손전등을 피해 단서를 모으고, 손끝으로 다이얼을 읽어 장부를 되찾아 새벽이 오기 전에 빠져나가야 합니다.

| 게임 장치 | 스토리상의 이유 |
|---|---|
| 진동으로 번호 찾기 | 할아버지에게 배운 "손끝으로 여는 법" |
| 제한 시간 | 날이 밝으면 해체 업자가 도착 |
| 손전등을 가려 숨기 (조도센서) | 봉인된 공방이라 전기가 끊김 |
| 입김으로 먼지 불기 (온습도센서) | 몇 년간 닫혀 있어 먼지가 쌓임 |
| 경비원 | 수집가가 고용한 야간 경비 |
| 탈출 | 메인 금고를 열면 무음 경보가 울림 |

자세한 내용은 [docs/story.md](docs/story.md)에 있습니다.

## 2. 게임 흐름

```
인트로 컷신 → 복도로 잠입 → 방 4개 탐색 (단서 · 무전 도청) → 작은 금고 · 키패드 문
           → 메인 금고 4단계 → 경보 · 탈출 → 엔딩 컷 → 결과 · 온라인 기록판(닉네임)
```

할아버지의 공방은 방 4개입니다. 비스듬히 내려다보는 시점으로 걸어 다니며, 화면이 플레이어를 따라갑니다.

| 방 | 있는 것 |
|---|---|
| 복도 | 입구이자 탈출 출구, 경비원 책상의 무전기(주파수를 맞춰 순찰 경로를 엿들음), 괘종시계, 가족사진 탁자 |
| 작업실 | 작은 금고(다이얼), 작업대의 눈금 자국, 공구함 |
| 창고 | 안쪽 방으로 가는 **키패드 문**, 벽 달력, 나무 상자 위 메모 |
| 안쪽 방 | **메인 금고** |

**메인 금고 4단계**: 수집가가 억지로 열려다 보조 걸쇠가 걸린 금고라, 다이얼 앞에 세 단계가 더 있습니다 ([docs/upgrade.md](docs/upgrade.md)).

| 단계 | 조작 | 보드 반응 |
|---|---|---|
| 1. DRILL 드릴 | 다이얼 = 드릴 세기(떠다니는 녹색 구간을 따라감), 가운데 버튼을 누르는 동안 뚫림, 관통하면 바로 놓기 | 진동 = 해머 타격, 스텝모터가 느리게 돌다 관통 순간 급가속 |
| 2. BLOW 쇳가루 | 온습도센서에 입김 (또는 좌·우 버튼 번갈아) | 피에조 바람 소리 |
| 3. PICK 철사 | 다이얼 = 철사 각도, 가운데 = 찔러 보기. 철사 2~3개를 차례로 고정 | 가까울수록 '팅' 음이 높고 스텝모터가 많이 돎 |
| 4. DIAL 다이얼 | 진동으로 숫자를 찾고 가운데로 확정 | 10kHz PWM 진동 세기·틱 길이 |

**결과**는 셋입니다: 출구에 닿으면 **탈출 성공**(점수, 닉네임과 함께 온라인 기록판 [leaderboard.example.com](https://leaderboard.example.com)에 올릴지 묻기), 의심도 100이나 탈출 중 경비원에게 닿으면 **체포**, 시간이 다 되면 **시간 초과**.

타이틀 메뉴는 **SINGLE PLAY** (그 안에 DEMO · NORMAL · HIGH) · **MULTI PLAY** (폰 브라우저 관제사와 2인 대전, [docs/multiplayer.md](docs/multiplayer.md)) · **HOW TO PLAY** (실제 게임 화면 그림 7쪽) · **RECORDS** 입니다 (12/11).

| 난이도 | 경비원 | 작은 금고 / 메인 금고 숫자 | 진동 힌트 | 제한 시간 |
|---|---|---|---|---|
| NORMAL (코드 `EASY`) | 1명 | 1개 / 1개 | 정답 근처에서 연속 진동 (P1 / P2) | 7분 |
| HIGH (코드 `HARD`) | 2명 (같은 길을 반 바퀴 어긋나게) | 2개 / 2개 | 연속 진동 없이 틱 길이만 (P4) | 9분 |
| DEMO | 1명 | 고정 | 발표용 고정 시나리오, 34단계 안내 (드릴 뒤 경비원이 금고 방에 한 번 옴) | 10분 |

## 3. 보드 장치와 역할

| 구분 | 장치 | 접근 경로 | 게임에서의 역할 |
|---|---|---|---|
| 센서 | 가변저항(조그 다이얼) | ADC ch4 `in_voltage4_raw` | 금고 다이얼 0~99, 드릴 세기, 철사 각도, 무전 주파수. 빨리 돌리면 소음 |
| 센서 | 조도센서(CDS) | ADC ch3 `in_voltage3_raw` | 손으로 가리면 손전등이 꺼짐 (숨기) |
| 센서 | 온습도(SHT20, I2C) | `/dev/sm9s5422_sht20` | 입김 → 먼지 걷기, 쇳가루 날리기 |
| 입력 | 푸시버튼 5개 | `/dev/sm9s5422_interrupt` | 걷기(누르고 있는 동안), 조사·확정, 가운데 길게 = 뒤로 (맵에서는 일시정지) |
| 출력 | 진동 모터 | `/dev/sm9s5422_perivib` | 정답과의 거리, 드릴 타격, 철사 고정 |
| 출력 | LED 8개 | `/dev/sm9s5422_led` | 경비원과의 거리 (단계당 2개), 경보 중 전체 점멸 |
| 출력 | 6자리 FND | `/dev/sm9s5422_segment` | 남은 시간, 연 잠금 수, 탈출 초 |
| 출력 | Text LCD 2×16 | `/dev/sm9s5422_textlcd` | 얻은 힌트 메모(도둑의 수첩), 의심도 막대, 무전 주파수 |
| 출력 | 피에조 | `/dev/sm9s5422_piezo` | 다이얼 틱, 경고음, 무전 삑, 사이렌, 성공음. **팀 보드에서는 끔** (12/11 보드가 꺼지는 문제, `JNIDriver.c`의 `USE_BOARD_PIEZO`): 같은 소리를 안드로이드 스피커가 냄 |
| 출력 | 스텝모터 | `/dev/sm9s5422_step` | 금고 문 열림, 드릴 회전, 철사 실린더 |
| ~~저장~~ | ~~EEPROM (SPI)~~ | `/dev/sm9_eeprom` | 12/11부터 쓰지 않음: 기록은 온라인 기록판 (`web-server/`, `net/RecordSync`) |

**화면은 장면, 보드는 계기판**입니다. 남은 시간·의심도·경비원 거리는 화면에 다시 그리지 않고 FND·LCD·LED로만 보여 줍니다. 그래서 금고 앞에서는 LED와 발소리만 믿고 버티는 장면이 됩니다.

## 4. 프로젝트 구조

```
UOS_microprocessor/
├── app/                      Android 앱 (Java + JNI, Gradle 없이 build.sh로 빌드)
│   ├── src/uos/silentdial/
│   │   ├── MainActivity.java 화면 하나 (GLES 2.0 또는 Canvas), 터치·키 → GameEvent
│   │   ├── core/             게임 규칙. 안드로이드 없는 순수 Java라 PC에서 테스트
│   │   │                     (GameEngine, MapGuard, NavGrid, MapHints, Sensors, Record, Leaderboard, VibTuning …)
│   │   ├── hw/               스레드 묶음(Hub)과 JNI 입구(Native)
│   │   ├── gfx/              GLES 2.0 렌더러, 셰이더, 3D 캐릭터·금고, Canvas 대체 화면, 글자 층
│   │   └── sfx/              스피커 소리 (효과음·배경음, 소리 규칙 AudioDirector)
│   ├── jni/JNIDriver.c       장치 접근 → libsilentdial.so (수정 드라이버면 ioctl, 아니면 원본 방식)
│   ├── test/                 규칙·맵·소리 테스트 (JUnit 없이 main)
│   ├── media/                인트로·엔딩 영상
│   ├── fonts/                화면 글꼴
│   ├── build.sh · test.sh    빌드, PC 테스트
│   └── README.md             앱 상세 (조작, 진동 조정, 렌더링)
├── driver/                   수정 커널 드라이버 (커널 3.10.9용, UTM 리눅스 VM에서 크로스 컴파일)
│   ├── include/silentdial_ioctl.h   앱과 드라이버가 같이 쓰는 ioctl 정의
│   ├── perivib/ interrupt/ segment/ piezo/ step/   소스, .ko, 시험 프로그램
│   ├── scripts/              빌드·설치·제거·보드 시험 스크립트
│   └── notes/                원본 드라이버 조사, 보드 확인 목록
├── art/                      그림·3D·소리 에셋
│   ├── blender/              .blend 원본과 렌더 자동화 스크립트 (scripts/)
│   ├── render/               앱에 들어가는 PNG (방 그림 + 노멀·깊이·밤 빛, 금고, UI)
│   ├── map/                  방·물건·카메라·렌즈 좌표표 (csv)
│   ├── inspect/              물건 확대 화면의 힌트 글씨 자리 (csv)
│   ├── model/                3D 캐릭터(.sdm), 메인 금고 3D 장면(.sds)
│   ├── audio/                효과음·경비원 대사·배경음 (.ogg)
│   └── preview/              PR 미리보기 그림
├── tools/                    에셋 검사기, 블렌더 렌더 도우미, 모델 검사, 소리·영상 만들기
├── board-check/              보드 점검 도구(sm9check, gpubench)와 실측 결과
├── docs/                     설계 문서 (아래 §9)
└── component/                과제 안내서, 보드 매뉴얼·실습서 (PDF)
```

## 5. 설계 아키텍처

### 5.1 전체 구성

과제 템플릿의 `MainActivity → JNIDriver.c → /dev/sm9s5422_*` 구조를 그대로 따르되, 게임 규칙을 `GameEngine` 한 곳으로 모으고 스레드끼리는 **큐와 스냅샷으로만** 주고받게 했습니다.

```
 ┌ Android app (Java) ───────────────────────────────────────────────────────────────────────────────
 │
 │  sensor threads              rules                         outputs
 │  DialThread    20ms   ─┐
 │  CdsThread     50ms   ─┤                                ┌─▶ OutputThread ─▶ vib · LED · FND · step(run)
 │  ClimateThread 500ms  ─┼─ GameEvent ─▶ EngineThread ────┤      └─ LcdWorker · PiezoWorker · StepWorker · EepromWorker
 │  ButtonThread  IRQ    ─┤  (queue)      GameEngine       ├─▶ RenderSnapshot (volatile) ─▶ GL render thread
 │  UI thread (touch/key)─┘               50ms TICK        └─▶ GameAudio (speaker)
 │
 └──────────────┬─────────────────────────────────────────────────────────────────────────────────────
                │ JNI: hw/Native ↔ jni/JNIDriver.c (libsilentdial.so)
                ▼
 ┌ Linux kernel 3.10.9 ──────────────────────────────────────────────────────────────────────────────
 │  modified : perivib (hrtimer PWM 10kHz) · interrupt (press/release + time) · segment · piezo · step
 │  original : led · textlcd · sht20 · eeprom
 │  ADC      : /sys/devices/12d10000.adc/iio:device0/in_voltage{3,4}_raw
 └───────────────────────────────────────────────────────────────────────────────────────────────────
```

### 5.2 스레드 구조

| 스레드 | 주기 / 방식 | 하는 일 | 보내는 것 |
|---|---|---|---|
| DialThread | 20ms 폴링 | 가변저항 ADC → 이동평균 → 0~99 + 히스테리시스, 회전 속도 | `DIAL_CHANGED` |
| CdsThread | 50ms 폴링 | 조도 ADC → 두 임계값 히스테리시스로 가림/밝음 판정 | `LIGHT_COVERED` / `LIGHT_EXPOSED` |
| ClimateThread | 500ms 폴링 | SHT20 습도 → 기준선 대비 급상승 감지 | `BREATH_DETECTED` |
| ButtonThread | 인터럽트 (blocking read) | 버튼 번호·눌림/뗌·커널 시각 수신 | `BUTTON` |
| EngineThread | 이벤트 큐 + 50ms TICK | `GameEngine`: 상태 머신, 타이머, 의심도, 경비원 AI, 힌트, 점수 | `OutputCmd`, `RenderSnapshot` |
| OutputThread | 출력 큐 소비 | 진동·LED·FND·스텝모터 바로 쓰기. 느린 장치는 작업자 스레드에 넘김 | — |
| └ 작업자 4개 | 큐 | LCD(글자당 4ms, 최신 것만), 피에조, 스텝모터(스텝마다 5ms), 온라인 기록 `RecordSync`(낮은 우선순위) | — |
| 렌더 스레드 | GLSurfaceView (vsync) | 최신 스냅샷을 읽어 그리기만 함 | — |
| GameAudio | 40ms | 엔진 출력과 스냅샷 변화로 스피커 효과음·배경음 | — |
| VibTuneThread | 1초 | 보드의 진동 조정 파일을 다시 읽음 (재빌드 없이 진동 수치 조정) | — |

### 5.3 설계 원칙

- **센서 스레드는 판단하지 않습니다.** "다이얼이 37이 됐다", "빛이 가려졌다"처럼 일어난 일만 보고하고, 판단은 `GameEngine` 한 곳에서만 합니다.
- **장치 쓰기는 OutputThread 하나만** 합니다. 여러 스레드가 같은 장치 파일에 동시에 쓰는 문제를 피하고, LCD·피에조처럼 블록되는 장치는 작업자 스레드로 떼어 다른 출력이 밀리지 않게 합니다.
- **규칙은 안드로이드와 분리합니다.** `core/`는 순수 Java이고, 현재 시각과 난수 시드를 밖에서 넣어 줍니다. 그래서 PC에서 테스트할 수 있고, 같은 시드로 같은 판을 재현할 수 있습니다 (DEMO).
- **렌더러는 규칙에 관여하지 않습니다.** 엔진이 만든 불변 `RenderSnapshot`을 `volatile`로 넘기고, 렌더 스레드는 읽기만 합니다.
- **장치가 없으면 그 스레드를 만들지 않습니다.** 터치·키보드 입력이 같은 `GameEvent` 큐로 들어가서, 에뮬레이터에서도 같은 게임이 돌고 발표 중 센서가 말썽이어도 대체 입력으로 진행할 수 있습니다.

### 5.4 게임 상태

`GameEngine`의 상태는 세 겹입니다 ([docs/game-schema.md §5](docs/game-schema.md#5-상태-전이)).

```
Phase     BOOT → TITLE → DIFFICULTY → INTRO → READY → PLAYING ⇄ PAUSED → ESCAPE → ENDING → RESULT
Mode      (PLAYING 안)  MAP · INSPECT(물건 확대) · RADIO(무전) · SAFE(금고) · KEYPAD · OPENING(열림 연출)
SafeStage (메인 금고 SAFE 안)  DRILL → BLOW → PICK → DIAL
```

의심도는 매 TICK마다 갱신됩니다: 다이얼을 `NOISE_SPEED`보다 빨리 돌리면 오르고, 경비원에게 보이거나 켜진 손전등을 들키면 오르고, 조용하면 천천히 내려갑니다. 100이 되면 체포입니다.

## 6. 구현 방법

### 6.1 센서 입력

| 센서 | 처리 |
|---|---|
| 가변저항 | ADC 12bit(실측 54~3739) → 이동평균 → 0~99 양자화 + 히스테리시스. 속도는 최근 구간 동안 바뀐 칸 수 ÷ 시간으로 잼 (20ms 간격 그대로 나누면 50·25·16.7칸/초로만 나와서) |
| 조도(CDS) | READY 3초 동안 밝은 기준값을 잰 뒤, 두 임계값 히스테리시스로 가림/밝음을 판정해 깜빡임을 막음 |
| 온습도(SHT20) | open 직후 첫 값은 버림(쓰레기 값, 실측). 급상승 구간을 뺀 이동평균을 기준선으로 두고 8%RH 이상 오르면 입김. 다시 감지되기까지 약 30초라 한 판에 서너 번뿐인 기회로 설계 |
| 버튼 | 수정 드라이버가 눌림·뗌을 모두 주므로 "누르고 있는 동안 걷기", "가운데 1초 길게 = 뒤로 (맵에서는 일시정지)"를 엔진이 판정 |

### 6.2 다이얼 → 진동 (촉각 피드백)

이 게임의 핵심입니다. 다이얼이 **칸을 넘을 때마다 10ms 틱**이 오고, 정답과의 거리에 따라 진동이 달라집니다. 프로필은 보드에서 직접 체험해(`sm9check dialsim`) 정했습니다.

| 프로필 | 방식 | 정답에서 멀 때 → 가까울 때 |
|---|---|---|
| P1 | 연속 진동 | 틱만 → 25% → 35% → 정답 칸 45% |
| P2 | 연속 진동 | 틱만 → 25% → 35% → 정답 칸도 35% (구간 양 끝을 느껴 가운데를 찾음) |
| P4 | **틱 길이만** (멈추면 진동 없음) | 틱 10ms → 14ms → 18ms → 22ms |

- 손은 세기의 **경계**를 잘 느끼고, 틱 길이는 **4ms 간격**이 구분의 하한이었습니다 (2ms 간격은 구분 못 함).
- 진동 수치는 모두 `core/VibTuning.java` 한 곳에 있고, 보드의 `/sdcard/silentdial/vib.properties`로 덮어쓰면 앱이 1초 안에 반영합니다. 실습실에서 재빌드 없이 손으로 느끼며 조정하기 위해서입니다 ([app/README.md "진동 조정"](app/README.md#진동-조정)).

### 6.3 커널 드라이버 수정

원본 드라이버는 게임에 쓰기에 제약이 있어서 5개를 고쳤습니다. 모두 같은 장치 이름의 misc 장치로 만들고 원본 write 동작도 유지해, 기존 앱도 그대로 돕니다.

| 드라이버 | 원본의 문제 (실측) | 바꾼 점 |
|---|---|---|
| perivib (진동) | 켜고 끄기만 됨. 진동 핀이 일반 GPIO라 하드웨어 PWM이 없고, 앱에서 on/off를 반복하면 스레드 지터로 고르지 않음 | **hrtimer 소프트웨어 PWM(10kHz)** 으로 세기 0~100%, 패턴 ioctl(on_ms·off_ms·반복·세기) |
| interrupt (버튼) | 눌림만 오고, read 중이 아닐 때 누른 버튼은 사라짐 | 눌림·뗌 + 커널 시각, 링버퍼 16칸, 20ms 디바운싱, poll |
| segment (FND) | write하는 29ms 동안만 켜져 있어 스레드가 계속 write해야 하고 코어 하나를 거의 다 씀 | 커널 hrtimer로 6자리를 순환 표시, write는 값만 갱신 |
| piezo | 소리 길이가 500ms 고정이라 틱·딸깍 같은 짧은 소리가 불가, 그동안 호출 스레드 블록 | 소리 길이 지정 ioctl (하드웨어 PWM2, hrtimer로 끄기) |
| step (스텝모터) | 스텝마다 write | N스텝·방향·간격 ioctl, 커널 타이머 구동, 동작 중 간격 변경(드릴 급가속)·즉시 정지 |

- 앱과 드라이버는 [driver/include/silentdial_ioctl.h](driver/include/silentdial_ioctl.h) 하나를 같이 씁니다.
- **JNI가 장치마다 수정 드라이버인지 따로 판단**하고, 원본이면 원본 방식으로 대신합니다: 진동은 사용자 공간 소프트 PWM 스레드, FND는 전용 write 스레드, 피에조는 500ms 소리, 버튼은 문자열 읽기(이때 드릴은 누를 때마다 켜짐/꺼짐). 그래서 드라이버를 못 올린 보드에서도 게임이 돕니다.
- 보드에서 알게 된 것: 원본 피에조 모듈은 rmmod 하면 misc 등록이 남아 커널 Oops → 패닉으로 보드가 멈춥니다. 설치 스크립트는 이런 모듈을 건너뜁니다 ([driver/README.md](driver/README.md)).

### 6.4 화면: 블렌더로 굽고 셰이더로 비추기

보드는 Cortex-A7 4코어만 켜져 있고 Dalvik + CheckJNI 상태라 무거운 3D 엔진을 얹을 수 없습니다 (언리얼은 Android 8 이상만 지원). 그래서 **비싼 것은 블렌더에서 미리 굽고, 보드는 빛만 실시간으로 계산**합니다.

1. **블렌더에서 방을 렌더**합니다. 정사영 카메라(바닥에서 50°, 20° 돌림, 1m = 95px)로 방마다 네 장을 뽑습니다: 색, 노멀(`_n`), 깊이(`_z`, 16bit를 RG에), 밤 빛(`_a`). 카메라 정보는 `art/map/camera.csv`에 씁니다.
2. **앱은 OpenGL ES 2.0으로 한 프레임을 이렇게 그립니다.**
   - 색·노멀·깊이 FBO에 방 그림과 3D 캐릭터를 그림 (캐릭터가 가구 뒤로 가려지는 것을 깊이로 화소마다 판정)
   - 절반 해상도 그림자 패스: 화소에서 손전등 쪽으로 깊이 버퍼를 따라 걸어 빛이 닿는지 계산
   - 빛·합성 패스 한 번: 밤 빛 + 노멀에 맞춘 손전등 스폿 × 그림자 + 빛줄기·렌즈 번짐·비네트·필름 잡음
   - 그 위에 먼지·안내 표시·HUD·글자 층. 맵 한 프레임의 드로우콜은 15~30번
3. **3D 캐릭터**는 MakeHuman/MPFB2 리깅 모델의 애니메이션을 정점 키프레임으로 구운 자체 형식(SDM)입니다. 키프레임 전체를 VBO 하나에 올려 두고 프레임마다 정점 속성 시작 위치만 바꾸며, 동작이 바뀔 때는 정점 셰이더에서 두 클립을 섞습니다.
4. **성능 규칙**: 보드 실측으로 예산(드로우콜 150, 삼각형 30만, 전체화면 광원 2~4개)을 정했고, 프레임마다 `new` 금지(GC 한 번에 10~14ms 멈춤), PNG 디코드는 별도 스레드, 글자 층은 바뀐 줄만 올립니다. 빛 셰이더 최적화로 맵 화면이 보드에서 **12.5fps → 36~40fps**가 됐습니다.
5. GLES 2.0이 없는 환경(Android-x86 VM)에서는 같은 화면을 Canvas로 근사해 그립니다 (`gfx/CanvasView`).

### 6.5 메인 금고 1인칭 3D

메인 금고 화면만 실시간 1인칭 3D입니다 (`gfx/Safe3D`). 블렌더 모델을 부품 16개짜리 자체 형식(SDS)으로 내보내고, 깊이 버퍼를 쓰는 한 패스에 부품마다 드로우콜 1번으로 그립니다. 행렬은 직접 계산해 `android.opengl.Matrix`의 JNI 호출(CheckJNI 때문에 느림)을 피했고, 불티·쇳가루·유리 파편은 미리 만든 배열에서 꺼내 씁니다. 카메라는 단계마다 드릴 겨냥 → 구멍 접근 → 구멍 정면 → 다이얼 정면으로 부드럽게 옮겨 갑니다.

### 6.6 경비원 AI와 힌트

- **맵 경비원** (`core/MapGuard`): 순찰 → 소리 난 곳 조사 → 둘러보기 → 복귀, 플레이어를 보면 추격. 방 안 길찾기는 20px 격자 A*(`NavGrid`), 방 사이는 문을 따라 BFS(`MapData`). 시야는 원뿔이고, 손전등을 켜 두면 멀리서도 알아챕니다.
- **금고만 버전 경비원** (`core/CycleGuard`): 28.4초 고정 주기로 다가오고, 다이얼을 빨리 돌리면 순찰 시계가 당겨집니다. 맵 데이터가 없을 때 쓰는 판입니다.
- **힌트** (`core/MapHints`): 정답이 판마다 무작위라 힌트도 그 숫자에서 코드가 만듭니다 (범위, 자릿수, 관계, 제외, 키패드 순서, 지문, 꽝). 힌트는 정답을 알려 주지 않고 **찾는 범위만 줄이며**, 마지막에는 항상 손끝으로 찾습니다. 그림에는 글씨 자리만 비워 두고 앱이 글자를 그립니다.

### 6.7 소리와 영상

- 소리는 두 갈래입니다. **보드 피에조**는 게임 정보(틱, 경고, 무전 삑, 사이렌)를, **안드로이드 스피커**는 분위기(발소리, 드릴, 경비원 대사, 배경음)를 맡습니다. `sfx/AudioDirector`가 엔진의 출력 명령과 스냅샷 변화를 보고 어떤 소리를 언제 낼지 정하며, 순수 Java라 PC에서 테스트합니다.
- 효과음·대사·배경음 75개는 ElevenLabs로 만들어 `tools/make_audio.py`로 후처리했습니다 (SoundPool 1MB 제한에 맞춰 4.5초 이하).
- 인트로(약 48초)와 엔딩은 Dreamina로 만든 영상을 `MediaPlayer → SurfaceTexture → GL`로 틀고 그 위에 자막·장면 라벨을 그립니다. 영상을 못 틀면 정지 그림을 줌·패닝해서 대신합니다.

### 6.8 에셋 파이프라인

```
art/blender/*.blend ──(tools/render.py, blender -b)──▶ art/render/*.png + art/map/camera.csv
                                                           │
                                  tools/check_assets.py ◀──┤  (크기·투명·노멀·깊이·좌표표 규칙 검사)
                                                           ▼
                                  app/build.sh ──▶ apk의 assets/ (그림·좌표표·모델·소리)
```

- 그림과 코드가 맞물리는 부분(파일 이름, 크기, 좌표표 열, 카메라 식)은 [docs/interface-contract.md](docs/interface-contract.md)에 약속으로 정하고, `check_assets.py`가 그 약속을 코드로 검사합니다.
- **좌표표가 그림보다 먼저** 나옵니다. 그림이 없으면 앱은 `objects.csv`의 사각형을 색으로 칠해 보여 주므로, 그림을 기다리지 않고 게임을 만들 수 있었습니다.
- 재질·모델은 CC0(Poly Haven 등)를 먼저 쓰고 출처를 `art/CREDITS.md`에 적습니다.

### 6.9 테스트

| 대상 | 방법 |
|---|---|
| 게임 규칙·맵·소리 규칙 | `sh app/test.sh`: 안드로이드 없이 PC에서 `CoreTest`·`MapTest`·`AudioTest` (실제 좌표표를 읽음) |
| 에셋 | `python3 tools/check_assets.py`, 검사기 자체 시험 `tools/test_check_assets.py` |
| 드라이버 | `driver/scripts/board-test.sh`: 원본 상태 기록 → 설치 → 모듈별 시험 프로그램 → 결과 파일 |
| 보드 없이 화면 | Android-x86 4.4 VM(Canvas 렌더러), arm64 에뮬레이터(GLES 2.0 렌더러). 키보드로 버튼·다이얼·손전등·입김을 흉내 |
| 보드 성능 | `board-check/`의 `sm9check`(ADC·주기·진동 체험), `gpubench`(드로우콜·삼각형·광원 예산) |

## 7. 빌드와 실행

필요한 것: JDK 11, Android SDK `platforms/android-19` + build-tools 33, NDK r25 (r26부터 API 19 미지원). Gradle은 쓰지 않습니다.

```bash
sh app/test.sh              # PC에서 규칙 테스트
sh app/build.sh             # app/silentdial.apk
sh app/build.sh install     # 빌드 후 보드에 설치·실행 (adb)
sh app/build.sh emu         # 장치 라이브러리를 뺀 에뮬레이터용 apk
```

```bash
sh driver/scripts/build-utm.sh      # (UTM 리눅스 VM) 드라이버 5개 → .ko
sh driver/scripts/install.sh        # (맥, adb) 보드에 설치
sh driver/scripts/uninstall.sh      # 우리 모듈만 내림. 원본 복구는 재부팅
```

```bash
python3 tools/check_assets.py           # 에셋 검사
python3 tools/render.py room workroom   # 방 하나 렌더 (색·노멀·깊이·밤 빛 + camera.csv)
```

보드 저장 공간이 모자랄 때의 설치 방법, 에뮬레이터 키 배치, 진동 조정은 [app/README.md](app/README.md)에 있습니다.

## 8. 개발 방식

환경마다 잘하는 일이 달라서 세 곳에서 나눠 만들고 git으로 합쳤습니다 ([docs/work-split.md](docs/work-split.md), [docs/collab.md](docs/collab.md)).

| 환경 | 맡은 일 | 고치는 폴더 |
|---|---|---|
| 맥 | 앱·JNI, 보드 테스트(실습실), PR 검토와 합치기 | `app/`, `driver/`, `board-check/` |
| 윈도우 데스크탑 | 블렌더 모델링·렌더, 맵 배치와 좌표표, 에셋 검사기 | `art/`, `tools/` |
| UTM 리눅스 VM (맥 안) | 커널 3.10.9용 드라이버 작성·크로스 컴파일 | 결과를 맥이 `driver/`로 옮김 |

- 각 환경에서 Claude Code 세션이 맡은 일을 하고, 모든 변경은 브랜치 → PR → 맥에서 검토 → 합치기로 들어갑니다.
- 결정과 넘겨줄 내용은 메시지가 아니라 문서와 PR에 남깁니다. 두 환경이 맞물리는 규칙은 [interface-contract.md](docs/interface-contract.md)가 기준이고, 바꿀 때는 양쪽 확인이 필요합니다.
- 맵이 늦어져도 발표할 수 있게 **금고만 버전 → 맵 버전** 순서로 만들었고, 두 판은 같은 `GameEngine`을 설정값(`MAP_ENABLED`, 좌표표 유무)으로 나눕니다.

## 9. 문서

| 문서 | 내용 |
|---|---|
| [docs/project-overview.md](docs/project-overview.md) | 과제 요약, 장치, 아키텍처, 드라이버 수정 계획, 성능 예산, 최종 설계 결정 |
| [docs/game-schema.md](docs/game-schema.md) | 규칙·설정값·상태 구조·이벤트·상태 전이·EEPROM 형식·ioctl 형식·장치별 표시 형식 (구현 기준) |
| [docs/story.md](docs/story.md) | 스토리, 맵, 힌트, 잠금 종류, 결말 |
| [docs/upgrade.md](docs/upgrade.md) | 메인 금고 4단계(드릴·쇳가루·철사·다이얼)와 1인칭 3D 설계 |
| [docs/interface-contract.md](docs/interface-contract.md) | 에셋 규격 (데스크탑 ↔ 맥 약속) |
| [docs/work-split.md](docs/work-split.md) · [docs/collab.md](docs/collab.md) | 작업 배분, 협업 규칙 |
| [docs/reference/README.md](docs/reference/README.md) | 참고 이미지와 스토리보드 |
| [app/README.md](app/README.md) | 앱 상세: 데모·난이도, 진동 조정, 빌드, 코드 구조, 렌더링 |
| [driver/README.md](driver/README.md) | 드라이버 빌드·설치, 보드에서 알게 된 것 |
| [art/blender/scripts/README.md](art/blender/scripts/README.md) · [art/audio/README.md](art/audio/README.md) | 렌더 파이프라인, 소리 규격 |
| [board-check/점검절차.md](board-check/점검절차.md) | 보드 점검 절차와 실측 결과 |
