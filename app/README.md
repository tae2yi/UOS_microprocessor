# app — 사일런트 다이얼 앱

규칙과 수치는 [docs/game-schema.md](../docs/game-schema.md)가 기준입니다. 맵 버전(방 4개, `MAP_ENABLED = true`)과 금고만 버전(금고 3개)이 같은 엔진에 들어 있습니다. 타이틀에서 **START** = 맵 버전, **SAFES ONLY** = 금고만 버전 (발표 중 맵에 문제가 생기면 바로 넘어갈 수 있게). 맵 좌표표(`art/map`, `art/inspect`)가 apk에 없으면 금고만 버전만 뜹니다.

## 빌드와 실행

Gradle 없이 SDK build-tools와 NDK로 만듭니다 (다운로드 없음, [board-check/gpubench](../board-check/gpubench/build.sh)와 같은 방식).

```bash
sh app/test.sh            # PC에서 규칙 테스트 (안드로이드 없이 GameEngine + 소리 규칙 AudioDirector)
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
  sfx/                   안드로이드 스피커 소리 (보드 피에조와 따로, 아래 "소리")
    Mix, Cue             크기·박자 상수, 소리 이름표 (순수 Java)
    AudioDirector        OutputCmd + RenderSnapshot 변화 → 어떤 소리를 언제 (순수 Java, PC 테스트 대상)
    AudioEngine          SoundPool(효과음) + MediaPlayer(반복 배경), assets/audio 읽기
    GameAudio            소리 스레드 하나 (40ms 주기), 생명주기, 시험 방송
jni/JNIDriver.c          수정 드라이버가 있으면 ioctl, 없으면 기존 드라이버 방식으로 대신
test/                    CoreTest + MapTest + AudioTest (JUnit 없이 main, 실제 좌표표를 읽음)
```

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
| 결과 (성공 / 잡힘 / 시간 끝) | `sfx_clear` / `sfx_caught` / `sfx_timeout` |
| 맵에서 걷기, 가구에 부딪힘·소음 | `sfx_step` (322ms마다), `sfx_noise` |
| 손전등 가림 / 켬 | `sfx_light_off` / `sfx_light_on` |
| 방 이동, 경비원이 방에 들어옴·나감, 키패드 안쪽 문 | `sfx_door` |
| 조사·금고·키패드 화면 열기 / 맵으로 돌아오기 | `sfx_inspect` / `sfx_ui_back` |
| 다이얼 한 칸 (VIB_TICK) | `sfx_dial_tick` |
| 청진기로 가까움 (CLICK) / 자리 확정 (OK) / 틀림 (FAIL) | `sfx_dial_near` / `sfx_dial_set` / `sfx_dial_wrong` |
| 금고 열림 (OPEN) | `sfx_safe_unlock` → 0.65초 뒤 `sfx_safe_open` |
| 키패드 누름 / 맞음 / 틀림 | `sfx_key_press` / `sfx_key_ok` / `sfx_key_wrong` |
| 입김으로 먼지 걷기, 힌트 / 가짜 힌트 | `sfx_blow`, `sfx_hint` / `sfx_decoy` |
| 청진기 얻음·대기 | `sfx_item` |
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
| 진동 | 사용자 공간 소프트 PWM 스레드 (진동 중 코어 1개). `adb shell "echo 1 4 1 7 > /proc/sys/kernel/printk"` 먼저 | hrtimer PWM + 틱 패턴 ioctl |
| 버튼 | 눌림만 → 가운데는 바로 확정, 일시정지는 오른쪽 위 구석 터치 | 눌림·뗌 → 가운데 길게 = 일시정지 |
| FND | 계속 쓰는 스레드 (코어 1개) | 열 때 write가 빠르면 자동으로 스레드 안 만듦 |
| 피에조 | 소리마다 500ms 블록, 짧은 소리(틱·딸깍·발소리) 생략 | 길이 지정 ioctl |
