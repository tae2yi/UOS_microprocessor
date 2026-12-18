# 사일런트 다이얼 (Silent Dial)

<p align="center">
  <img src="docs/readme/hero_title.jpg" width="300" alt="사일런트 다이얼 타이틀 화면">
</p>

<p align="center"><b>눈이 아니라 손끝으로 여는 금고</b></p>

> 마이크로프로세스응용실습 팀 프로젝트 · 한백전자 **HBE-SM9-Smart** 보드에서 도는 Android 잠입 게임

화면을 보는 게임이 아니라 **손끝(진동)과 귀(소리)로 금고를 여는** 잠입 게임입니다.
가변저항 다이얼을 돌리면 정답에 가까울수록 진동이 달라지고, 경비원이 다가오면 조도센서를 손으로 가려 손전등을 끄고, 먼지 쌓인 단서에는 온습도센서에 입김을 불어 할아버지의 표식을 드러냅니다.

| 항목 | 내용 |
|---|---|
| 보드 | 한백전자 HBE-SM9-Smart (Exynos 5422, Mali-T628 GPU, 800×1280 터치 화면) |
| OS / 커널 | Android 4.4 KitKat / 리눅스 커널 3.10.9 |
| 언어 | Java (앱, Gradle 없이 빌드), C (JNI·커널 드라이버), Python (도구·기록 서버), JavaScript (관제사 폰 화면) |
| 과제 조건 | 센서 2개 이상, **센서마다 전용 스레드**, 앱 + JNI + 커널 드라이버 수정 허용 |
| 쓰는 장치 | 센서 3종(가변저항·조도·온습도), 버튼 5개, 출력 5종(진동·LED 8개·FND·Text LCD·스텝모터) |
| 직접 만든 것 | Android 앱, JNI 라이브러리, 수정 커널 드라이버 5개, 보드 안 웹서버(2인 대전), 온라인 기록 서버, 블렌더 렌더 파이프라인과 에셋 검사기 |
| 일정 | 발표·데모 12/18, 보고서 12/20 |

- 발표 자료: [presentation/silent_dial_v6.pptx](presentation/silent_dial_v6.pptx) (그림 설명은 [presentation/README.md](presentation/README.md))
- 온라인 기록판: [leaderboard.example.com](https://leaderboard.example.com)

## 목차

1. [한눈에 보기](#1-한눈에-보기)
2. [스토리](#2-스토리)
3. [게임 흐름](#3-게임-흐름)
4. [보드 장치와 역할](#4-보드-장치와-역할)
5. [멀티플레이와 온라인 기록판](#5-멀티플레이와-온라인-기록판)
6. [설계 아키텍처](#6-설계-아키텍처)
7. [구현](#7-구현)
8. [프로젝트 구조](#8-프로젝트-구조)
9. [빌드와 실행](#9-빌드와-실행)
10. [개발 방식](#10-개발-방식)
11. [문서](#11-문서)

---

## 1. 한눈에 보기

<table>
  <tr>
    <td align="center"><img src="docs/readme/play_walk.gif" width="200" alt="걷기"><br><sub>방향 버튼을 누르는 동안 걷기</sub></td>
    <td align="center"><img src="docs/readme/play_flashlight.gif" width="200" alt="손전등 끄기"><br><sub>조도센서를 가려 손전등 끄기</sub></td>
    <td align="center"><img src="docs/readme/play_dial.gif" width="200" alt="다이얼"><br><sub>다이얼을 돌려 진동으로 숫자 찾기</sub></td>
    <td align="center"><img src="docs/readme/play_escape.gif" width="200" alt="탈출"><br><sub>경보 속에 출구로 탈출</sub></td>
  </tr>
</table>

<p align="center">
  <img src="docs/readme/board_multi.jpg" width="720" alt="보드, 게임 화면, 관제사 폰">
  <br><sub>왼손은 보드의 다이얼, 가운데는 보드 화면(도둑), 오른쪽은 같은 판을 보는 관제사 폰 브라우저 (2인 대전)</sub>
</p>

| 손이 하는 일 | 보드 장치 | 게임에서 |
|---|---|---|
| 다이얼을 천천히 돌림 | 가변저항 → 진동 모터 | 정답에 가까울수록 진동이 달라짐 |
| 손으로 덮음 | 조도센서 | 손전등이 꺼져 경비원 눈을 피함 |
| 입김을 붊 | 온습도센서 | 먼지가 걷혀 단서가 드러남, 쇳가루를 날림 |
| 버튼을 누르고 있음 | 버튼 5개 | 걷기, 살펴보기, 드릴 방아쇠 |
| 보드를 흘끗 봄 | FND · LED · Text LCD | 남은 시간, 경비원과의 거리, 모은 힌트 |

## 2. 스토리

<p align="center">
  <img src="docs/readme/story_strip.jpg" width="100%" alt="인트로 컷신 5장면">
</p>

평생 금고를 만든 장인의 손녀가 주인공입니다. 어릴 때 할아버지에게서 **"금고는 눈이 아니라 손끝으로 여는 것"** 이라고 배웠습니다.

할아버지가 갑자기 돌아가신 뒤, 한 수집가가 사기로 공방을 건물째 넘겨받았습니다. 노리는 것은 메인 금고 안의 **마스터 장부**, 할아버지가 만든 모든 금고(은행·박물관·개인 고객)를 여는 법이 적힌 단 한 권의 책입니다. 수집가도 금고를 열지 못해 공방을 봉인하고 경비만 세워 두었는데, **내일 아침 해체 업자들이 금고를 통째로 뜯어 갑니다.**

오늘 밤, 주인공은 전기가 끊긴 공방에 숨어듭니다. 번호는 모르지만 할아버지는 손녀와 보물찾기를 하던 사람이라 물건 곳곳에 표식을 남겨 두었습니다. 경비원의 손전등을 피해 단서를 모으고, 손끝으로 다이얼을 읽어 장부를 되찾아 새벽이 오기 전에 빠져나가야 합니다.

<table>
  <tr>
    <td width="240" align="center"><img src="docs/readme/story_intro.gif" width="200" alt="인트로 컷신"><br><sub>인트로 컷신 (약 48초 영상을 장면 8개로)</sub></td>
    <td>

| 게임 장치 | 스토리상의 이유 |
|---|---|
| 진동으로 번호 찾기 | 할아버지에게 배운 "손끝으로 여는 법" |
| 제한 시간 | 날이 밝으면 해체 업자가 도착 |
| 손전등을 가려 숨기 (조도센서) | 봉인된 공방이라 전기가 끊김 |
| 입김으로 먼지 불기 (온습도센서) | 몇 년간 닫혀 있어 먼지가 쌓임 |
| 경비원 | 수집가가 고용한 야간 경비 |
| 탈출 | 메인 금고를 열면 무음 경보가 울림 |

</td>
  </tr>
</table>

자세한 내용은 [docs/story.md](docs/story.md)에 있습니다.

## 3. 게임 흐름

```mermaid
flowchart TD
    A["인트로 컷신"] --> B["복도로 잠입"]
    B --> C["방 4개 탐색<br/>단서 · 무전 도청"]
    C --> D["작은 금고 · 키패드 문"]
    D --> E["메인 금고 4단계<br/>DRILL → BLOW → PICK → DIAL"]
    E --> F["경보 · 탈출"]
    F -->|"출구 도착"| W["탈출 성공"]
    C -.->|"의심도 100"| X["체포"]
    E -.->|"의심도 100"| X
    F -.->|"경비원에게 닿음"| X
    C -.->|"남은 시간 0"| T["시간 초과"]
    F -.->|"탈출 시간 0"| T
    W --> G["결말별 엔딩 컷"]
    X --> G
    T --> G
    G --> R["결과 화면"]
    R -->|"탈출 성공이면"| L["온라인 기록판에 올리기<br/>닉네임 입력"]
```

할아버지의 공방은 방 4개입니다. 비스듬히 내려다보는 시점으로 걸어 다니며, 화면이 플레이어를 따라갑니다.

| 방 | 있는 것 |
|---|---|
| 복도 | 입구이자 탈출 출구, 경비원 책상의 무전기(주파수를 맞춰 순찰 경로를 엿들음), 괘종시계, 가족사진 탁자 |
| 작업실 | 작은 금고(다이얼), 작업대의 눈금 자국, 공구함 |
| 창고 | 안쪽 방으로 가는 **키패드 문**, 벽 달력, 나무 상자 위 메모 |
| 안쪽 방 | **메인 금고** |

<table>
  <tr>
    <td align="center"><img src="docs/readme/play_walk.gif" width="200" alt="잠입"><br><sub>방향 버튼으로 걸으며 물건 살펴보기</sub></td>
    <td align="center"><img src="docs/readme/play_flashlight.gif" width="200" alt="손전등"><br><sub>경비원이 오면 조도센서를 가려 손전등 끄기</sub></td>
    <td align="center"><img src="docs/readme/play_radio.gif" width="200" alt="무전"><br><sub>다이얼로 무전 주파수를 맞춰 순찰 엿듣기</sub></td>
    <td align="center"><img src="docs/readme/play_keypad.gif" width="200" alt="키패드"><br><sub>메모에서 찾은 순서대로 버튼을 눌러 키패드 문 열기</sub></td>
  </tr>
</table>

### 메인 금고 4단계

수집가가 억지로 열려다 보조 걸쇠가 걸린 금고라, 다이얼 앞에 세 단계가 더 있습니다 ([docs/upgrade.md](docs/upgrade.md)). 메인 금고 화면만 실시간 1인칭 3D입니다.

| 단계 | 조작 | 보드 반응 |
|---|---|---|
| 1. DRILL 드릴 | 다이얼 = 드릴 세기(떠다니는 녹색 구간을 따라감), 가운데 버튼을 누르는 동안 뚫림, 관통하면 바로 놓기. 계속 누르면 과열로 잠시 멈춤 | 진동 = 해머 타격, 스텝모터가 느리게 돌다 관통 순간 급가속 |
| 2. BLOW 쇳가루 | 온습도센서에 입김 (또는 좌·우 버튼 번갈아 쓸기) | 스피커 바람 소리, 쓸 때마다 짧은 진동 |
| 3. PICK 철사 | 다이얼 = 철사 각도, 가운데 = 찔러 보기. 철사 2~3개를 차례로 고정 | 가까울수록 '팅' 소리가 높고 스텝모터가 많이 돎, 고정되면 진동 |
| 4. DIAL 다이얼 | 진동으로 숫자를 찾고 가운데로 확정 | 10kHz PWM 진동 세기·틱 길이 |

<table>
  <tr>
    <td align="center"><img src="docs/readme/play_drill.gif" width="200" alt="DRILL"><br><sub>1. DRILL: 다이얼로 세기를 맞추며 가운데 버튼</sub></td>
    <td align="center"><img src="docs/readme/play_blow.gif" width="200" alt="BLOW"><br><sub>2. BLOW: 온습도센서에 입김을 불어 쇳가루 날리기</sub></td>
    <td align="center"><img src="docs/readme/play_pick.gif" width="200" alt="PICK"><br><sub>3. PICK: 다이얼로 철사 각도 맞추기</sub></td>
    <td align="center"><img src="docs/readme/play_dial.gif" width="200" alt="DIAL"><br><sub>4. DIAL: 진동으로 숫자를 찾아 확정</sub></td>
  </tr>
</table>

<table>
  <tr>
    <td align="center"><img src="docs/readme/play_hide.gif" width="200" alt="숨기"><br><sub>드릴 소리에 온 경비원을 손전등 끄고 피하기</sub></td>
    <td align="center"><img src="docs/readme/play_open.gif" width="200" alt="금고 열림"><br><sub>스텝모터와 함께 금고 문이 열리고 장부, 경보</sub></td>
    <td align="center"><img src="docs/readme/play_escape.gif" width="200" alt="탈출"><br><sub>LED가 모두 깜빡이는 경보 속 탈출</sub></td>
    <td align="center"><img src="docs/readme/play_result.gif" width="200" alt="결과"><br><sub>결과 화면과 점수</sub></td>
  </tr>
</table>

### 결과, 메뉴, 난이도

**결과**는 셋입니다: 출구에 닿으면 **탈출 성공**(점수, 닉네임과 함께 온라인 기록판에 올릴지 묻기), 의심도 100이나 탈출 중 경비원에게 닿으면 **체포**, 시간이 다 되면 **시간 초과**. 결과마다 다른 엔딩 컷이 나온 뒤 결과 화면으로 갑니다.

타이틀 메뉴는 **SINGLE PLAY** (그 안에 DEMO · NORMAL · HIGH) · **MULTI PLAY** (폰 브라우저 관제사와 2인 대전) · **HOW TO PLAY** (실제 게임 화면 그림 7쪽) · **RECORDS** (온라인 기록판 상위 기록) 입니다.

| 난이도 | 경비원 | 작은 금고 / 메인 금고 숫자 | 진동 힌트 | 제한 시간 |
|---|---|---|---|---|
| NORMAL (코드 `EASY`) | 1명 | 1개 / 1개 | 정답 근처에서 연속 진동 (P1 / P2) | 7분 |
| HIGH (코드 `HARD`) | 2명 (같은 길을 반 바퀴 어긋나게) | 2개 / 2개 | 연속 진동 없이 틱 길이만 (P4) | 9분 |
| DEMO | 1명 (시작 5초 뒤 복도에 들렀다 감, 드릴 뒤 금고 방에 한 번 옴) | 고정 | 발표용 고정 시나리오 34단계, 메인 금고는 틱 길이만 (P5) | 10분 |

<details>
<summary>HOW TO PLAY 화면 (1/7)</summary>

<p align="center"><img src="presentation/gameplay/howto.png" width="360" alt="HOW TO PLAY 1쪽"></p>

</details>

## 4. 보드 장치와 역할

<p align="center">
  <img src="docs/readme/board_parts.jpg" width="720" alt="보드에서 쓰는 장치 번호">
</p>

| 번호 | 구분 | 장치 | 접근 경로 | 게임에서의 역할 |
|---|---|---|---|---|
| 1 | 센서 | 가변저항 (V/R 다이얼) | ADC ch4 `in_voltage4_raw` | 금고 다이얼 0~99, 드릴 세기, 철사 각도, 무전 주파수. 빨리 돌리면 소음 |
| 2 | 센서 | 조도센서 (CDS) | ADC ch3 `in_voltage3_raw` | 손으로 가리면 손전등이 꺼짐 (숨기) |
| 3 | 센서 | 온습도 SHT20 (Temp/humi, I2C) | `/dev/sm9s5422_sht20` | 입김 → 먼지 걷기, 쇳가루 날리기 |
| 4 | 입력 | 푸시버튼 5개 | `/dev/sm9s5422_interrupt` | 걷기(누르고 있는 동안), 조사·확정, 가운데 길게 = 뒤로 (맵에서는 일시정지) |
| 5 | 출력 | 진동 모터 (VIBRATOR) | `/dev/sm9s5422_perivib` | 정답과의 거리, 드릴 타격, 철사 고정 |
| 6 | 출력 | LED 8개 | `/dev/sm9s5422_led` | 경비원과의 거리 (단계당 2개), 경보 중 전체 점멸 |
| 7 | 출력 | FND 6자리 | `/dev/sm9s5422_segment` | 남은 시간, 연 잠금 수, 탈출 초 |
| 8 | 출력 | Text LCD 2×16 | `/dev/sm9s5422_textlcd` | 얻은 힌트 메모(도둑의 수첩), 의심도, 무전 주파수, 대전 접속 주소 |
| 9 | 출력 | 스텝모터 | `/dev/sm9s5422_step` | 금고 문 열림, 드릴 회전, 철사 실린더 |

- 보드의 **피에조와 EEPROM은 쓰지 않습니다.** 피에조는 12/11 보드가 꺼지는 문제 뒤 꺼 두었다가 12/17 앱에서 코드까지 없앴습니다 (`JNIDriver.c`의 장치 목록, `driver/scripts/no-piezo.sh`). 소리는 모두 안드로이드 스피커가 냅니다. EEPROM 랭킹은 12/11 온라인 기록판(`web-server/`, `net/RecordSync`)으로 바꿨습니다.
- 처음 원칙은 **"화면은 장면, 보드는 계기판"** 이었습니다. 지금은 화면 위쪽 작은 띠에도 남은 시간과 의심도가 나오지만, 경비원과의 거리는 LED, 모은 힌트는 LCD, 정답과의 거리는 진동으로만 알려 줍니다. 그래서 금고 앞에서는 LED와 발소리만 믿고 버티는 장면이 됩니다.

## 5. 멀티플레이와 온라인 기록판

### 관제실 대전 (MULTI PLAY)

보드 = 도둑, 폰 = 공방 보안 관제사입니다. 같은 와이파이(폰 핫스팟)에서 **보드가 직접 웹서버**(포트 8080)가 되고, 관제사는 폰 브라우저로 주소만 열면 됩니다. 폰 화면 파일(HTML·JS)도 APK 안에 들어 있어 앱 설치가 필요 없습니다.

<table>
  <tr>
    <td width="240" align="center"><img src="docs/readme/multi_hq.gif" width="220" alt="관제사 폰 화면"><br><sub>관제사 폰 화면 (Security HQ)</sub></td>
    <td>

| | 도둑 (보드) | 관제사 (폰 브라우저) |
|---|---|---|
| 하는 일 | 평소 맵 판 (NORMAL 규칙, 경비원 1명) | 경비원에게 방 지시, 진동 교란(JAM), 무시해(IGNORE), 순찰 경로 편집(ROUTE) |
| 보는 것 | 평소 화면·LED·LCD·진동 | 설계도 지도, 경비원 위치·시야, 흐린 소음 고리, 들킨 순간의 도둑 위치 |
| 이김 | 탈출 | 붙잡음 또는 시간 초과 (5분) |

- 경비원은 관제사의 캐릭터가 아닙니다. 경비원 AI가 그대로 돌고, 관제사는 전력을 써서 지시만 내립니다.
- 전력은 경비원이 방을 옮겨 순찰점에 닿을 때만 찹니다. 경비원을 키패드 문 앞에 붙잡아 두면 전력이 바닥납니다.
- 판정은 전부 보드 엔진이 합니다. 폰 명령은 센서와 같은 `GameEvent`로 엔진 큐에 들어갑니다.

</td>
  </tr>
</table>

자세한 규칙과 통신 형식은 [docs/multiplayer.md](docs/multiplayer.md)에 있습니다.

### 온라인 기록판

탈출에 성공하면 보드가 기록판에 올릴지 묻고, 닉네임과 함께 기록 서버로 보냅니다. 누구나 [leaderboard.example.com](https://leaderboard.example.com)에서 NORMAL · HIGH · VERSUS · DEMO 기록을 봅니다.

<p align="center">
  <img src="presentation/multi/leaderboard_desktop.png" width="720" alt="온라인 기록판">
</p>

<p align="center">
  <img src="presentation/tech/07_net_server_anticheat.png" width="100%" alt="보드 안 웹서버와 기록 서버의 사기 방지">
</p>

- **평문 HTTP + HMAC-SHA256 서명:** Android 4.4에는 Let's Encrypt 루트 인증서가 없고 TLS 1.2가 기본으로 꺼져 있으며, 보드 시계가 2013-01-01이라 어떤 인증서든 검증에 실패합니다. 기록은 공개 정보라 필요한 것은 기밀성보다 위변조 방지입니다. 관람객이 보는 웹페이지는 HTTPS입니다.
- **서버 검사 6가지:** 서명 확인, 같은 기록 중복 차단, 점수 다시 계산, 판 시작 티켓(서버 시계로 흐른 시간 ≥ 플레이 시간), 키를 쪼개 APK에 섞어 넣기, 요청 속도 제한.
- 게임은 네트워크를 기다리지 않습니다. 전용 스레드(`RecordSync`)가 보내고, 끊기면 큐에 두었다가 다시 보냅니다.
- 서버 코드와 운영 방법은 [web-server/README.md](web-server/README.md), 설계는 [web-server/PLAN.md](web-server/PLAN.md)에 있습니다.

## 6. 설계 아키텍처

### 6.1 전체 구성

과제 템플릿의 `MainActivity → JNIDriver.c → /dev/sm9s5422_*` 구조를 그대로 따르되, 게임 규칙을 `GameEngine` 한 곳으로 모으고 스레드끼리는 **큐와 스냅샷으로만** 주고받게 했습니다.

<p align="center">
  <img src="presentation/diagrams/01_structure_integrated.png" width="100%" alt="스레드와 기능 구조">
</p>

| 층 | 내용 |
|---|---|
| Android 앱 (Java) | 입력 스레드 → 이벤트 큐 → `EngineThread` → 렌더 · 소리 · 출력 · 네트워크 |
| JNI | `hw/Native` ↔ `jni/JNIDriver.c` (`libsilentdial.so`). 장치마다 수정 드라이버인지 확인하고, 아니면 원본 방식으로 대신함 |
| 커널 (수정) | perivib (hrtimer PWM 10kHz) · interrupt (눌림/뗌 + 시각) · segment · step (+ piezo, 지금은 앱에서 안 씀) |
| 커널 (원본) | led · textlcd · sht20 |
| ADC | `/sys/devices/12d10000.adc/iio:device0/in_voltage{3,4}_raw` |

다이얼 한 칸이 진동이 되기까지는 이렇게 흐릅니다.

```mermaid
sequenceDiagram
    participant D as DialThread
    participant Q as 이벤트 큐
    participant E as EngineThread
    participant O as OutputThread
    participant V as 진동 드라이버
    participant A as AudioThread
    participant R as 렌더 스레드
    D->>Q: DIAL_CHANGED (칸 번호, 속도)
    Q->>E: GameEvent
    E->>E: 정답과의 거리 → 구간
    E->>O: OutputCmd VIB_TICK (길이, 세기)
    O->>V: ioctl 패턴 (커널 hrtimer PWM)
    E->>A: 같은 명령 + 직전·직후 스냅샷
    A->>A: 스피커 다이얼 틱 소리
    E-->>R: RenderSnapshot (volatile, 읽기만)
```

### 6.2 스레드 구조

| 스레드 | 주기 / 방식 | 하는 일 | 보내는 것 |
|---|---|---|---|
| DialThread | 20ms 폴링 | 가변저항 ADC → 이동평균 → 0~99 + 히스테리시스, 회전 속도 | `DIAL_CHANGED` |
| CdsThread | 50ms 폴링 | 조도 ADC → 두 임계값 히스테리시스로 가림/밝음 판정 | `LIGHT_COVERED` / `LIGHT_EXPOSED` |
| ClimateThread | 500ms 폴링 | SHT20 습도 → 기준선 대비 급상승 감지. 장치는 첫 읽기 때 엶 (I2C가 막혀도 시작이 멈추지 않게) | `BREATH_DETECTED` |
| ButtonThread | 인터럽트 (blocking read) | 버튼 번호·눌림/뗌·커널 시각 수신 | `BUTTON` |
| UI 스레드 | 터치·키, 닉네임 입력 | 대체 입력도 같은 큐로 | `TOUCH`, `BUTTON`, `NICKNAME` |
| **EngineThread** | 이벤트 큐 + **25ms TICK** | `GameEngine`: 상태 머신, 타이머, 의심도, 경비원 AI, 힌트, 점수 | `OutputCmd`, `RenderSnapshot` |
| OutputThread | 출력 큐 소비 | 진동·LED·FND·스텝모터 연속 회전을 바로 씀. 느린 장치는 작업자 스레드에 넘김 | — |
| └ LcdWorker | 큐, 최신 것만 | Text LCD (글자당 4ms, 바뀐 곳까지만, 초당 최대 4번) | — |
| └ StepWorker | 큐 | 스텝모터 N스텝 (스텝마다 5ms) | — |
| RecordSync | 큐, 낮은 우선순위 | 온라인 기록: 판 시작 티켓, 기록 보내기, 상위 기록 받기. 끊기면 다시 보냄 | `NET_TICKET`, `NET_RECORD`, `NET_TOP` |
| NetThread | 웹서버 :8080 | 관제사 폰에 화면 파일을 주고 명령을 받음 | `NET_LINK`, `NET_CMD` |
| NetPushThread | 200ms | 폰이 상태 스트림을 열면 최신 스냅샷의 대전 상태를 Server-Sent Events로 보냄 | — |
| 렌더 스레드 | GLSurfaceView (vsync) | 최신 스냅샷을 읽어 그리기만 함. 판 중에는 vsync 두 번에 한 장 = 고른 30fps | — |
| AudioThread | 40ms | 엔진 출력과 스냅샷 변화로 스피커 효과음·배경음 (`sfx/GameAudio`) | — |
| VibTuneThread | 1초 | 보드의 진동 조정 파일을 다시 읽음 (재빌드 없이 진동 수치 조정) | — |

이 밖에 켤 때 에셋을 불러오는 스레드, PNG 디코드 스레드, 영상 재생 스레드가 있습니다.

### 6.3 설계 원칙

- **센서 스레드는 판단하지 않습니다.** "다이얼이 37이 됐다", "빛이 가려졌다"처럼 일어난 일만 보고하고, 판단은 `GameEngine` 한 곳에서만 합니다. 폰 명령과 서버 응답도 같은 큐로 들어옵니다.
- **장치 쓰기는 OutputThread 하나만** 합니다. 여러 스레드가 같은 장치 파일에 동시에 쓰는 문제를 피하고, LCD·스텝모터처럼 오래 걸리는 장치는 작업자 스레드로 떼어 다른 출력이 밀리지 않게 합니다.
- **규칙은 안드로이드와 분리합니다.** `core/`는 순수 Java이고, 현재 시각과 난수 시드를 밖에서 넣어 줍니다. 그래서 PC에서 테스트할 수 있고, 같은 시드로 같은 판을 재현할 수 있습니다 (DEMO).
- **렌더러는 규칙에 관여하지 않습니다.** 엔진이 만든 불변 `RenderSnapshot`을 `volatile`로 넘기고, 렌더 스레드는 읽기만 합니다.
- **네트워크는 게임을 멈추지 않습니다.** 웹서버·기록 전송은 모두 따로 스레드이고 엔진은 네트워크를 모릅니다.
- **장치가 없으면 그 스레드를 만들지 않습니다.** 터치·키보드 입력이 같은 `GameEvent` 큐로 들어가서, 에뮬레이터에서도 같은 게임이 돌고 발표 중 센서가 말썽이어도 대체 입력으로 진행할 수 있습니다.

### 6.4 게임 상태

`GameEngine`의 상태는 세 겹입니다: 게임 단계 `Phase`, PLAYING 안의 화면 모드 `Mode` (MAP · INSPECT · RADIO · SAFE · KEYPAD · OPENING), 메인 금고 SAFE 안의 단계 `SafeStage` ([docs/game-schema.md §5](docs/game-schema.md#5-상태-전이)).

```mermaid
stateDiagram-v2
    [*] --> BOOT
    BOOT --> TITLE
    TITLE --> DIFFICULTY: SINGLE PLAY
    TITLE --> LOBBY: MULTI PLAY
    TITLE --> HOW_TO: HOW TO PLAY
    TITLE --> RANKING: RECORDS
    HOW_TO --> TITLE
    RANKING --> TITLE
    DIFFICULTY --> INTRO
    INTRO --> READY
    LOBBY --> READY: 관제사 접속
    READY --> PLAYING: 3초 기준값 측정
    PLAYING --> PAUSED: 가운데 길게
    PAUSED --> PLAYING: 가운데
    PLAYING --> ESCAPE: 메인 금고 열림
    PLAYING --> ENDING: 체포 또는 시간 초과
    ESCAPE --> ENDING: 탈출 또는 체포
    ENDING --> RESULT
    RESULT --> TITLE
```

```mermaid
flowchart LR
    S1["DRILL<br/>드릴로 보호 유리 뚫기"] --> S2["BLOW<br/>쇳가루 불기"]
    S2 --> S3["PICK<br/>철사로 보조 걸쇠 풀기"]
    S3 --> S4["DIAL<br/>진동으로 숫자 찾기"]
    S4 --> S5["OPENING<br/>문 열림 · 경보"]
```

의심도는 매 TICK마다 갱신됩니다: 다이얼을 `NOISE_SPEED`(초당 40칸)보다 빨리 돌리면 오르고, 경비원에게 보이거나 켜진 손전등을 들키면 오르고, 조용하면 천천히 내려갑니다. 100이 되면 체포입니다. 빨리 돌린 다이얼이나 벽·가구에 부딪힌 소리는 소음이 되어 경비원이 그쪽으로 조사하러 옵니다.

## 7. 구현

### 7.1 센서 입력

| 센서 | 처리 |
|---|---|
| 가변저항 | ADC 12bit(실측 54~3739, 흔들림 표준편차 1.9 = 칸 폭의 1/19) → 이동평균 → 0~99 양자화 + 히스테리시스. 속도는 최근 200ms 동안 바뀐 칸 수 ÷ 시간으로 잼 (20ms 간격 그대로 나누면 50·25·16.7칸/초로만 나와서) |
| 조도(CDS) | READY 3초 동안 밝은 기준값을 잰 뒤, 두 임계값(기준의 60% / 80%) 히스테리시스로 가림/밝음을 판정해 깜빡임을 막음 |
| 온습도(SHT20) | open 직후 첫 값은 버림(쓰레기 값, 실측). 급상승 구간을 뺀 이동평균을 기준선으로 두고 8%RH 이상 오르면 입김. 다시 감지되기까지 약 30초라 한 판에 서너 번뿐인 기회로 설계 |
| 버튼 | 수정 드라이버가 눌림·뗌을 모두 주므로 "누르고 있는 동안 걷기", "가운데 1초 길게 = 뒤로 (맵에서는 일시정지)"를 엔진이 판정 |

### 7.2 다이얼과 진동 (촉각 피드백)

이 게임의 핵심입니다. 다이얼이 **칸을 넘을 때마다 짧은 틱**이 오고, 정답과의 거리에 따라 진동이 달라집니다. 프로필은 보드에서 직접 손으로 느껴 보며(`sm9check dialsim`, 다이얼 시험 모드) 정했습니다.

<p align="center">
  <img src="presentation/tech/04_vib_profiles.png" width="100%" alt="NORMAL 연속 진동 세기, HIGH 틱 길이">
</p>

게임에서 쓰는 프로필은 거리 구간이 같습니다: 10칸 이상 / 3~9칸 / 1~2칸 / 정답.

| 프로필 | 쓰는 곳 | 방식 | 먼 곳 → 정답 |
|---|---|---|---|
| P1 | NORMAL 작은 금고 | 연속 진동 + 10ms 틱 | 틱만 → 25% → 35% → 정답 칸 45% |
| P2 | NORMAL 메인 금고 | 연속 진동 + 10ms 틱 | 틱만 → 25% → 35% → 정답 칸도 35% (구간 양 끝을 느껴 가운데를 찾음) |
| P4 | HIGH | **틱 길이만** (멈추면 진동 없음) | 틱 10 → 16 → 20 → 26ms, 세기 100 / 90 / 70 / 75% |
| P5 | DEMO 메인 금고 | 틱 길이만 (P4보다 쉽게) | 틱 10 → 16 → 20 → 28ms, 세기 95 / 95 / 80 / 80% |

- 손은 세기 자체보다 세기가 바뀌는 **경계**를 잘 느끼고, 틱 길이는 **4ms 차이**부터 구분했습니다 (2ms 차이는 구분 못 함). 처음 정한 30/50/70%는 너무 쉬워서 25/35/45%로 낮췄습니다.
- 다이얼을 막 돌려 찾는 것을 막으려고 **초당 15칸보다 빨리 돌리는 동안에는 거리 정보를 숨기고**, 다시 느리게 돌린 뒤 300ms가 지나야 진짜 틱이 돌아옵니다.
- 칸을 넘을 때 스피커에서도 작은 틱 소리(30%)가 납니다. 100%로 하면 가장 약한 진동이 소리에 묻혔습니다.
- 진동 수치는 모두 `core/VibTuning.java` 한 곳에 있고, 보드의 `/sdcard/silentdial/vib.properties`로 덮어쓰면 앱이 1초 안에 반영합니다 ([app/README.md "진동 조정"](app/README.md#진동-조정)).

<p align="center">
  <img src="docs/readme/dial_lab.jpg" width="560" alt="DIAL LAB 진동 조정 화면">
  <br><sub>다이얼 시험 모드 (DIAL LAB): 거리 구간마다 틱 길이·세기·횟수를 보드 버튼으로 바꾸며 바로 느껴 보고 파일로 저장</sub>
</p>

다이얼 시험 모드는 `adb shell am start -n uos.silentdial/.MainActivity --ez dial_lab true`로 켭니다. 경비원·제한 시간·의심도 없이 금고만 나옵니다.

### 7.3 커널 드라이버 수정

원본 드라이버는 게임에 쓰기에 제약이 있어서 5개를 고쳤습니다. 모두 같은 장치 이름의 misc 장치로 만들고 원본 write 동작도 유지해, 기존 앱도 그대로 돕니다.

<p align="center">
  <img src="presentation/tech/03_vib_driver_pwm.png" width="100%" alt="진동 드라이버: 켜기/끄기만 → 커널 PWM 10kHz">
</p>

| 드라이버 | 원본의 문제 (실측) | 바꾼 점 |
|---|---|---|
| perivib (진동) | 켜고 끄기만 됨. 진동 핀이 일반 GPIO라 하드웨어 PWM이 없고, write마다 printk로 1회 2.6~4ms. 앱에서 on/off를 반복하면 스레드 지터로 고르지 않음 | **hrtimer 소프트웨어 PWM(10kHz)** 으로 세기 0~100%, 패턴 ioctl(on_ms·off_ms·반복·세기). 30Hz가 가장 거슬리고 10kHz가 가장 조용했음 |
| interrupt (버튼) | 눌림만 오고, read 중이 아닐 때 누른 버튼은 사라짐 | 눌림·뗌 + 커널 시각, 링버퍼 16칸, 20ms 디바운싱, poll |
| segment (FND) | write하는 29ms 동안만 켜져 있어 스레드가 계속 write해야 하고 코어 하나를 거의 다 씀 | 커널 hrtimer로 6자리를 순환 표시, write는 값만 갱신 |
| step (스텝모터) | 스텝마다 write | N스텝·방향·간격 ioctl, 커널 타이머 구동, 동작 중 간격 변경(드릴 급가속)·즉시 정지 |
| piezo | 소리 길이가 500ms 고정, 그동안 호출 스레드 블록 | 소리 길이 지정 ioctl (하드웨어 PWM2, hrtimer로 끄기). **12/17부터 앱에서 쓰지 않음** |

- 앱과 드라이버는 [driver/include/silentdial_ioctl.h](driver/include/silentdial_ioctl.h) 하나를 같이 씁니다.
- **JNI가 장치마다 수정 드라이버인지 따로 판단**하고, 원본이면 원본 방식으로 대신합니다: 진동은 사용자 공간 소프트 PWM 스레드, FND는 전용 write 스레드, 버튼은 문자열 읽기(이때 드릴은 누를 때마다 켜짐/꺼짐). 그래서 드라이버를 못 올린 보드에서도 게임이 돕니다.
- 보드에서 알게 된 것: 원본 피에조 모듈은 rmmod 하면 misc 등록이 남아 커널 Oops → 패닉으로 보드가 멈춥니다. 설치 스크립트는 이런 모듈을 건너뜁니다 ([driver/README.md](driver/README.md)).

### 7.4 화면: 블렌더로 굽고 셰이더로 비추기

보드는 Cortex-A7 4코어만 켜져 있고 Dalvik + CheckJNI 상태라 무거운 3D 엔진을 얹을 수 없습니다 (언리얼 등은 Android 4.4를 지원하지 않음). 그래서 **비싼 것은 블렌더에서 미리 굽고, 보드는 손전등 빛과 그림자만 실시간으로 계산**합니다.

<p align="center">
  <img src="presentation/tech/05_gfx_baked_layers.png" width="100%" alt="방마다 색, 노멀, 깊이, 밤 빛 4장을 구워 보드에서 합성">
</p>

1. **블렌더에서 방을 렌더**합니다. 정사영 카메라(바닥에서 50°, 20° 돌림, 1m = 95px)로 방마다 네 장을 뽑습니다: 색, 노멀(`_n`), 깊이(`_z`, 16bit를 RG에), 밤 빛(`_a`). 카메라 정보는 `art/map/camera.csv`에 씁니다.
2. **앱은 OpenGL ES 2.0으로 한 프레임을 이렇게 그립니다.**
   - 색·노멀·깊이 FBO에 방 그림과 3D 캐릭터를 그림 (캐릭터가 가구 뒤로 가려지는 것을 깊이로 화소마다 판정)
   - 절반 해상도 그림자 패스: 화소에서 손전등 쪽으로 깊이 버퍼를 따라 걸어 빛이 닿는지 계산
   - 빛·합성 패스 한 번: 밤 빛 + 노멀에 맞춘 손전등 스폿 × 그림자 + 빛줄기·렌즈 번짐·비네트·필름 잡음
   - 그 위에 먼지·안내 표시·HUD·글자 층. 맵 한 프레임의 드로우콜은 15~30번
3. **성능 규칙**: 보드 실측(`gpubench`)으로 예산(드로우콜 150, 삼각형 30만, 전체화면 광원 2~4개)을 정했고, 프레임마다 `new` 금지(GC 한 번에 10~14ms 멈춤), PNG 디코드는 별도 스레드, 글자 층은 바뀐 줄만 올립니다.
4. GLES 2.0이 없는 환경(Android-x86 VM)에서는 같은 화면을 Canvas로 근사해 그립니다 (`gfx/CanvasView`).

<p align="center">
  <img src="presentation/tech/06_gfx_perf_wide.png" width="100%" alt="맵 화면 12.5fps → 36~40fps, 빛 패스 65ms → 15ms">
</p>

빛 셰이더 최적화(mediump, 빛이 닿는 화소만 계산, 계산을 정점 셰이더로 옮기기)로 맵 화면이 보드에서 **12.5fps → 36~40fps**, 빛 패스가 **65ms → 15ms**가 됐습니다. 판 중에는 발열과 끊김 때문에 고른 30fps로 고정합니다.

**3D 캐릭터**는 MakeHuman/MPFB2 리깅 모델의 애니메이션을 정점 키프레임으로 구운 자체 형식(SDM)입니다. 보드는 뼈 계산을 하지 않습니다. 키프레임 전체를 VBO 하나에 올려 두고 프레임마다 정점 속성 시작 위치만 바꾸며, 동작이 바뀔 때는 정점 셰이더에서 두 클립을 섞습니다.

<p align="center">
  <img src="presentation/tech/08_characters_3d.png" width="560" alt="주인공과 경비원 3D 모델">
  <br><sub>주인공(위)과 경비원(아래)</sub>
</p>

### 7.5 메인 금고 1인칭 3D

메인 금고 화면만 실시간 1인칭 3D입니다 (`gfx/Safe3D`). 블렌더 모델을 부품 16개짜리 자체 형식(SDS)으로 내보내고, 깊이 버퍼를 쓰는 한 패스에 부품마다 드로우콜 1번으로 그립니다. 행렬은 직접 계산해 `android.opengl.Matrix`의 JNI 호출(CheckJNI 때문에 직접 짠 곱셈보다 6배 느림)을 피했고, 불티·쇳가루·유리 파편은 미리 만든 배열에서 꺼내 씁니다. 카메라는 단계마다 드릴 겨냥 → 구멍 접근 → 구멍 정면 → 다이얼 정면으로 부드럽게 옮겨 갑니다.

### 7.6 경비원 AI와 힌트

- **맵 경비원** (`core/MapGuard`): 순찰 → 소리 난 곳 조사 → 둘러보기 → 복귀, 플레이어를 보면 추격. 방 안 길찾기는 20px 격자 A*(`NavGrid`), 방 사이는 문을 따라 BFS(`MapData`). 시야는 원뿔이고, 손전등을 켜 두면 멀리서도 알아챕니다.
- **금고만 버전 경비원** (`core/CycleGuard`): 28.4초 고정 주기로 다가오고, 다이얼을 빨리 돌리면 순찰 시계가 당겨집니다. 맵 데이터가 없을 때 쓰는 판입니다.
- **힌트** (`core/MapHints`): 정답이 판마다 무작위라 힌트도 그 숫자에서 코드가 만듭니다 (범위, 자릿수, 관계, 제외, 키패드 순서, 지문, 꽝). 힌트는 정답을 알려 주지 않고 **찾는 범위만 줄이며**, 마지막에는 항상 손끝으로 찾습니다. 그림에는 글씨 자리만 비워 두고 앱이 글자를 그립니다.

### 7.7 소리와 영상

- 소리는 모두 **안드로이드 스피커**가 냅니다 (12/17 보드 피에조를 없앰). `sfx/AudioDirector`가 엔진의 출력 명령과 스냅샷 변화를 보고 어떤 소리를 언제 낼지 정하며, 순수 Java라 PC에서 테스트합니다.
- 효과음 57개·경비원 대사 10개·배경음 8개(모두 75개)는 ElevenLabs로 만들어 `tools/make_audio.py`로 후처리했습니다 (Android 4.4 SoundPool 1MB 제한에 맞춰 효과음은 4.5초 이하).
- 인트로(약 48초)와 엔딩은 Dreamina로 만든 영상을 `MediaPlayer → SurfaceTexture → GL`로 틀고 그 위에 자막·장면 라벨을 그립니다. 영상을 못 틀면 정지 그림을 줌·패닝해서 대신합니다.

### 7.8 에셋 파이프라인

```mermaid
flowchart LR
    A["art/blender/*.blend"] -->|"tools/render.py<br/>(blender -b)"| B["art/render/*.png<br/>art/map/camera.csv"]
    B --> C{"tools/check_assets.py"}
    K["docs/interface-contract.md"] -.->|"규칙"| C
    C -->|"통과"| D["app/build.sh"]
    D --> E["silentdial.apk<br/>assets/"]
```

- 그림과 코드가 맞물리는 부분(파일 이름, 크기, 좌표표 열, 카메라 식)은 [docs/interface-contract.md](docs/interface-contract.md)에 약속으로 정하고, `check_assets.py`가 그 약속(크기·투명·노멀·깊이·좌표표 규칙)을 코드로 검사합니다.
- **좌표표가 그림보다 먼저** 나옵니다. 그림이 없으면 앱은 `objects.csv`의 사각형을 색으로 칠해 보여 주므로, 그림을 기다리지 않고 게임을 만들 수 있었습니다.
- 재질·모델은 CC0(Poly Haven 등)를 먼저 쓰고 출처를 `art/CREDITS.md`에 적습니다.

### 7.9 테스트

| 대상 | 방법 |
|---|---|
| 게임 규칙·맵·소리 규칙·대전 | `sh app/test.sh`: 안드로이드 없이 PC에서 `CoreTest`(안에서 `MapTest`·`AudioTest`·`VersusTest`까지, 실제 좌표표를 읽음) |
| 에셋 | `python3 tools/check_assets.py`, 검사기 자체 시험 `tools/test_check_assets.py` |
| 드라이버 | `driver/scripts/board-test.sh`: 원본 상태 기록 → 설치 → 모듈별 시험 프로그램 → 결과 파일 |
| 보드 없이 화면 | Android-x86 4.4 VM(Canvas 렌더러), arm64 에뮬레이터(GLES 2.0 렌더러). 키보드로 버튼·다이얼·손전등·입김을 흉내 |
| 관제사 폰 화면 | `tools/vs_mock.py` (가짜 보드), 보드에 와이파이가 없을 때 `tools/lan_bridge.py` |
| 기록 서버 | `python3 -m unittest discover -s web-server/tests` |
| 보드 성능 | `board-check/`의 `sm9check`(ADC·주기·진동 체험), `gpubench`(드로우콜·삼각형·광원 예산) |

## 8. 프로젝트 구조

```
UOS_microprocessor/
├── app/                      Android 앱 (Java + JNI, Gradle 없이 build.sh로 빌드)
│   ├── src/uos/silentdial/
│   │   ├── MainActivity.java 화면 하나 (GLES 2.0 또는 Canvas), 터치·키 → GameEvent
│   │   ├── core/             게임 규칙. 안드로이드 없는 순수 Java라 PC에서 테스트
│   │   │                     (GameEngine, MapGuard, NavGrid, MapHints, VibTuning, VsState …)
│   │   ├── hw/               스레드 묶음(Hub)과 JNI 입구(Native)
│   │   ├── net/              보드 안 웹서버(NetServer), 온라인 기록(RecordSync)
│   │   ├── gfx/              GLES 2.0 렌더러, 셰이더, 3D 캐릭터·금고, Canvas 대체 화면, 글자 층
│   │   └── sfx/              스피커 소리 (효과음·배경음, 소리 규칙 AudioDirector)
│   ├── jni/JNIDriver.c       장치 접근 → libsilentdial.so (수정 드라이버면 ioctl, 아니면 원본 방식)
│   ├── web/                  관제사 폰 화면 (HTML·JS, APK 안에 넣어 보드가 줌)
│   ├── test/                 규칙·맵·소리·대전 테스트 (JUnit 없이 main)
│   ├── media/                인트로·엔딩 영상
│   ├── howto/ · fonts/       HOW TO PLAY 그림, 화면 글꼴
│   ├── build.sh · test.sh    빌드, PC 테스트
│   └── README.md             앱 상세 (조작, 진동 조정, 렌더링, 소리)
├── driver/                   수정 커널 드라이버 (커널 3.10.9용, UTM 리눅스 VM에서 크로스 컴파일)
│   ├── include/silentdial_ioctl.h   앱과 드라이버가 같이 쓰는 ioctl 정의
│   ├── perivib/ interrupt/ segment/ step/ piezo/   소스, .ko, 시험 프로그램
│   ├── scripts/              빌드·설치·제거·보드 시험 스크립트
│   └── notes/                원본 드라이버 조사, 보드 확인 목록
├── web-server/               온라인 기록 서버 (Python 표준 라이브러리 + SQLite, 기록판 페이지)
├── art/                      그림·3D·소리 에셋
│   ├── blender/              .blend 원본과 렌더 자동화 스크립트 (scripts/)
│   ├── render/               앱에 들어가는 PNG (방 그림 + 노멀·깊이·밤 빛, 금고, UI)
│   ├── map/                  방·물건·카메라·렌즈 좌표표 (csv)
│   ├── inspect/              물건 확대 화면의 힌트 글씨 자리 (csv)
│   ├── model/                3D 캐릭터(.sdm), 메인 금고 3D 장면(.sds)
│   ├── audio/                효과음·경비원 대사·배경음 (.ogg)
│   └── preview/              PR 미리보기 그림
├── tools/                    에셋 검사기, 블렌더 렌더 도우미, 모델 검사, 소리·영상 만들기, 대전 시험 도구
├── board-check/              보드 점검 도구(sm9check, gpubench)와 실측 결과
├── presentation/             발표 자료 (덱, 구조·기술 그림, 게임 캡처)
├── docs/                     설계 문서 (아래 §11), README 그림 (readme/)
└── component/                과제 안내서, 보드 매뉴얼·실습서 (PDF)
```

## 9. 빌드와 실행

필요한 것: JDK 11, Android SDK `platforms/android-19` + build-tools 33, NDK r25 (r26부터 API 19 미지원). Gradle은 쓰지 않습니다.

```bash
sh app/test.sh              # PC에서 규칙 테스트
sh app/build.sh             # app/silentdial.apk
sh app/build.sh install     # 빌드 후 보드에 설치·실행 (adb)
sh app/build.sh emu         # 장치 라이브러리를 뺀 에뮬레이터용 apk
```

```bash
sh driver/scripts/build-utm.sh      # (UTM 리눅스 VM) 드라이버 → .ko
sh driver/scripts/install.sh        # (맥, adb) 보드에 설치
sh driver/scripts/uninstall.sh      # 우리 모듈만 내림. 원본 복구는 재부팅
sh driver/scripts/no-piezo.sh       # 보드 부팅 스크립트의 피에조 모듈 줄을 주석으로 (--undo로 되돌림)
```

```bash
python3 tools/check_assets.py           # 에셋 검사
python3 tools/render.py room workroom   # 방 하나 렌더 (색·노멀·깊이·밤 빛 + camera.csv)
```

- 온라인 기록판에 올리려면 빌드 전에 `app/leaderboard.properties.example`을 `app/leaderboard.properties`로 복사해 키를 채웁니다 (git에 넣지 않음). 없으면 기록판 없이 빌드됩니다.
- 보드 저장 공간이 모자랄 때의 설치 방법, 에뮬레이터 키 배치, 대전 시험, 진동 조정은 [app/README.md](app/README.md)에 있습니다.

## 10. 개발 방식

환경마다 잘하는 일이 달라서 세 곳에서 나눠 만들고 git으로 합쳤습니다 ([docs/work-split.md](docs/work-split.md), [docs/collab.md](docs/collab.md)).

```mermaid
flowchart LR
    W["윈도우 데스크탑<br/>블렌더 모델링·렌더, 맵 좌표표<br/>art/ · tools/"] -->|"브랜치 → PR"| G["GitHub PR"]
    U["UTM 리눅스 VM<br/>커널 3.10.9 드라이버<br/>크로스 컴파일"] -->|".ko"| M["맥<br/>앱·JNI, 보드 테스트<br/>app/ · driver/ · board-check/"]
    M -->|"브랜치 → PR"| G
    G -->|"맥에서 검토 · 합치기"| MAIN["main"]
    M -->|"adb 설치 · 실습실 시험"| B["HBE-SM9 보드"]
```

| 환경 | 맡은 일 | 고치는 폴더 |
|---|---|---|
| 맥 | 앱·JNI, 보드 테스트(실습실), PR 검토와 합치기 | `app/`, `driver/`, `board-check/` |
| 윈도우 데스크탑 | 블렌더 모델링·렌더, 맵 배치와 좌표표, 에셋 검사기 | `art/`, `tools/` |
| UTM 리눅스 VM (맥 안) | 커널 3.10.9용 드라이버 작성·크로스 컴파일 | 결과를 맥이 `driver/`로 옮김 |

- 각 환경에서 Claude Code 세션이 맡은 일을 하고, 모든 변경은 브랜치 → PR → 맥에서 검토 → 합치기로 들어갑니다.
- 결정과 넘겨줄 내용은 메시지가 아니라 문서와 PR에 남깁니다. 두 환경이 맞물리는 규칙은 [interface-contract.md](docs/interface-contract.md)가 기준이고, 바꿀 때는 양쪽 확인이 필요합니다.
- 맵이 늦어져도 발표할 수 있게 **금고만 버전 → 맵 버전** 순서로 만들었고, 두 판은 같은 `GameEngine`을 설정값(`MAP_ENABLED`, 좌표표 유무)으로 나눕니다.

## 11. 문서

| 문서 | 내용 |
|---|---|
| [docs/project-overview.md](docs/project-overview.md) | 과제 요약, 장치, 아키텍처, 드라이버 수정 계획, 성능 예산, 최종 설계 결정 |
| [docs/game-schema.md](docs/game-schema.md) | 규칙·설정값·상태 구조·이벤트·상태 전이·기록 형식·ioctl 형식·장치별 표시 형식 (구현 기준) |
| [docs/story.md](docs/story.md) | 스토리, 맵, 힌트, 잠금 종류, 결말 |
| [docs/upgrade.md](docs/upgrade.md) | 메인 금고 4단계(드릴·쇳가루·철사·다이얼)와 1인칭 3D 설계 |
| [docs/multiplayer.md](docs/multiplayer.md) | 관제실 대전 규칙, 보드 ↔ 폰 통신, 폰 화면 |
| [docs/interface-contract.md](docs/interface-contract.md) | 에셋 규격 (데스크탑 ↔ 맥 약속) |
| [docs/work-split.md](docs/work-split.md) · [docs/collab.md](docs/collab.md) | 작업 배분, 협업 규칙 |
| [docs/reference/README.md](docs/reference/README.md) | 참고 이미지와 스토리보드 |
| [app/README.md](app/README.md) | 앱 상세: 데모·난이도, 대전, 기록판, 진동 조정, 빌드, 코드 구조, 렌더링, 소리 |
| [driver/README.md](driver/README.md) | 드라이버 빌드·설치, 보드에서 알게 된 것 |
| [web-server/PLAN.md](web-server/PLAN.md) · [web-server/README.md](web-server/README.md) | 온라인 기록판 설계, 서버 운영 |
| [art/blender/scripts/README.md](art/blender/scripts/README.md) · [art/audio/README.md](art/audio/README.md) | 렌더 파이프라인, 소리 규격 |
| [board-check/점검절차.md](board-check/점검절차.md) | 보드 점검 절차와 실측 결과 |
| [presentation/README.md](presentation/README.md) | 발표 자료 그림·GIF 목록과 발표 내용 |
