# app — 사일런트 다이얼 앱

규칙과 수치는 [docs/game-schema.md](../docs/game-schema.md)가 기준입니다. 맵 버전(방 4개, `MAP_ENABLED = true`)과 금고만 버전(금고 3개)이 같은 엔진에 들어 있습니다. 타이틀에서 **START** = 맵 버전, **SAFES ONLY** = 금고만 버전 (발표 중 맵에 문제가 생기면 바로 넘어갈 수 있게). 맵 좌표표(`art/map`, `art/inspect`)가 apk에 없으면 금고만 버전만 뜹니다.

## 빌드와 실행

Gradle 없이 SDK build-tools와 NDK로 만듭니다 (다운로드 없음, [board-check/gpubench](../board-check/gpubench/build.sh)와 같은 방식).

```bash
sh app/test.sh            # PC에서 규칙 테스트 (안드로이드 없이 GameEngine만)
sh app/build.sh           # app/silentdial.apk
sh app/build.sh install   # 빌드 후 adb install -r, 실행
```

필요: JDK 11, SDK `platforms/android-19`, build-tools 33, NDK r25 (r26부터 API 19 미지원). `art/render/*.png`가 있으면 `tools/check_assets.py`를 통과해야 apk에 들어갑니다. 좌표표 `art/map/*.csv`, `art/inspect/inspect.csv`는 `assets/map/`으로 들어갑니다.

보드 없이 확인할 때는 Android-x86 4.4 VM(`~/Documents/UTM/ubuntu20/AVD`의 `Start KitKat API 19.command` → `Connect KitKat ADB.command`)에 설치합니다. VM은 x86이라 JNI 라이브러리가 안 올라가고 GLES 2.0이 없어서, **장치 없이 Canvas 렌더러로 화면만** 돕니다.

| 키 (VM·USB 키보드) | 동작 |
|---|---|
| 방향키, Enter | 버튼 B2~B5, B1 (누르고 떼기가 와서 맵에서 누르고 있으면 걷기, 가운데 길게 = 일시정지) |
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
    Ranking              EEPROM 64바이트 랭킹 (CRC32)
    GameConfig, Types, VibProfile, GameEvent, OutputCmd, RenderSnapshot
  hw/
    Native               JNI 입구 (jni/JNIDriver.c → libsilentdial.so)
    Hub                  스레드: Engine, Output(+LCD·피에조·스텝·EEPROM 작업자), Dial, Cds, Climate, Button
  gfx/
    SceneRenderer        GLES 2.0 (흑백·어둡게, 문틈 빛줄기, 붉은 비네트, 맵은 색·노멀·깊이 FBO + 손전등 셰이더(월드 위치로 빛 계산, 빛줄기, 렌즈 반짝임, 사람 그림자), 카메라 B 방은 따라가는 화면과 깊이 그림 가림)
    CanvasView           GLES 2.0이 없을 때 같은 화면을 Canvas로 (손전등은 saveLayer로 근사)
    MapScene, Painter    맵·조사·키패드·무전기 화면. GL과 Canvas가 Painter로 같은 순서를 그림
    Overlay              영어 글자 층 (그림에 글자를 굽지 않음)
    Art                  art/render PNG, 없으면 같은 규격으로 대신 그림
jni/JNIDriver.c          수정 드라이버가 있으면 ioctl, 없으면 기존 드라이버 방식으로 대신
test/                    CoreTest + MapTest (JUnit 없이 main, 실제 좌표표를 읽음)
```

## 기존 드라이버로 돌 때

| 장치 | 기존 드라이버에서 | 수정 드라이버 (`driver/`) |
|---|---|---|
| 진동 | 사용자 공간 소프트 PWM 스레드 (진동 중 코어 1개). `adb shell "echo 1 4 1 7 > /proc/sys/kernel/printk"` 먼저 | hrtimer PWM + 틱 패턴 ioctl |
| 버튼 | 눌림만 → 가운데는 바로 확정, 일시정지는 오른쪽 위 구석 터치 | 눌림·뗌 → 가운데 길게 = 일시정지 |
| FND | 계속 쓰는 스레드 (코어 1개) | 열 때 write가 빠르면 자동으로 스레드 안 만듦 |
| 피에조 | 소리마다 500ms 블록, 짧은 소리(틱·딸깍·발소리) 생략 | 길이 지정 ioctl |
