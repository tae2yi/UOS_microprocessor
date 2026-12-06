# 렌더 파이프라인과 에셋 검사기

데스크탑 세션이 블렌더로 그림을 뽑고 검사하는 방법입니다. 규격은 [interface-contract.md](../../../docs/interface-contract.md)가 기준이고, 여기 값은 그 규격을 코드로 옮긴 것입니다.

## 명령

```
python3 tools/check_assets.py                # art/ 검사 (에셋 PR 전에 꼭)
python3 tools/check_assets.py --strict       # 표에서 가리키는 그림이 하나라도 없으면 실패 (최종 확인)
python3 tools/test_check_assets.py -v        # 검사기 시험 (예시 통과 + 일부러 틀린 예시 60여 개 실패, 노멀맵·카메라 B·밤 분위기 층 포함)

python3 tools/render.py room workroom        # art/blender/room_workroom.blend → bg_room_workroom.png + _n + _z + _a(밤 분위기 층), camera.csv 의 workroom 줄
python3 tools/render.py room workroom --only-ambient      # 밤 분위기 층(_a)만 다시 (조명만 고쳤을 때. 색·노멀·깊이·좌표표는 그대로)
python3 tools/render.py room workroom --sync-footprints   # objects.csv 의 x, y, w, h 도 블렌더 물체에서 다시 씀
python3 tools/render.py still art/blender/safe_small.blend safe_small_bg
python3 tools/render.py selftest             # 카메라 B·노멀·깊이 자체 시험 (임시 폴더)
```

- 윈도우에서는 `python3` 대신 `py`를 씁니다.
- `tools/render.py`는 블렌더를 `BLENDER` 환경 변수 → PATH → 기본 설치 위치 순서로 찾습니다.
- 렌더 결과는 기본으로 `art/render/`에 바로 씁니다. 다른 곳에 뽑으려면 `--out 폴더`를 붙이고, 시험 렌더는 `--samples 16`처럼 줄여서 빨리 봅니다.

## 공통 설정 (`render.py` 맨 위)

| 값 | 내용 | 근거 |
|---|---|---|
| 화면 | 800×1280, PNG 8bit. 투명이 없으면 RGB, 있으면 RGBA. 방 그림만 방 전체 크기 (2048 이하) | contract §2, §3.2 |
| 맵 카메라 (카메라 B) | 정사영, `rotation_euler (40°, 0, 20°)` (바닥에서 50°, 20° 돌림), **1m = 95px**. 방과 스프라이트가 같음 (`CAM_B_*`, `SD_MapCamera`를 스크립트가 만들거나 고쳐 씀) | contract §3.2 (12/05 사용자 결정) |
| 게임 좌표 | 예전 55° 카메라의 800×1280 픽셀 그대로: `X = x/90`, `Y = (1280 − y)/73.72` (`px_to_floor`, `world_to_px`). `objects.csv`는 이 좌표 | contract §3.2, §4 |
| 색 변환 | **AgX** (Filmic/AgX 중 하나로 통일, 첫 렌더 때 확정) **(잠정)** | contract §2 |
| 엔진 | Cycles, GPU(OptiX 등) 자동, 노이즈 제거 켬, 시드 고정 | |

## 맵 장면 만드는 규칙 (`room_<방>.blend`)

- **좌표:** 바닥이 z=0, x는 오른쪽, y는 뒤쪽 벽 쪽. 방의 앞쪽 왼쪽 모서리(게임 좌표 (0, 1280))가 바닥 원점 (0, 0)이고, 방은 가로 8.89m × 깊이 14.1m입니다.
- **카메라 B (contract §3.2):** `render.py room`이 보이는 메시 전체가 들어가게(가장자리 검정 24px) 카메라를 놓고 그림 크기를 정합니다. 월드 점 P가 찍히는 픽셀은 `(u0 + 95·P·r, v0 − 95·P·u)`이고, `u0, v0`(정수가 되게 맞춤)와 크기, 깊이 범위를 `art/map/camera.csv`에 씁니다. 픽셀은 연속 좌표 (그림 왼쪽 위 모서리 (0, 0)).
  - 방 밖은 검정입니다. 월드 빛은 물체를 그대로 비추고, 카메라가 곧바로 보는 배경만 검정으로 바꿉니다 (`black_outside`).
- **카메라 쪽 벽(앞쪽, 오른쪽)은 낮게 잘라 냅니다.** 카메라가 오른쪽에서 비스듬히 보므로 오른쪽 벽이 높으면 그 옆 바닥 약 0.9m를 가립니다.
- **가구는 모두 방 그림에 넣습니다.** 잘라 낸 전경(`fg_*`)은 카메라 B에서 쓰지 않고, 캐릭터를 가리는 것은 앱이 깊이 그림(`_z`)으로 화소마다 정합니다. `render.py room`은 그 방의 `objects.csv` `fg, fg_x, fg_y`를 비웁니다.
- **깊이 (contract §3.8):** 같은 렌더의 Depth 패스(정사영: 카메라 평면까지 거리)에 카메라 위치의 `P·f`를 더해 `d = P·f`를 만들고, `q = (d − zmin)/(zmax − zmin) × 65535`를 R(위 8bit)·G(아래 8bit)에, B = 0으로 `bg_room_<방>_z.png`에 씁니다. 빈 곳은 (255, 255, 255). Depth 패스는 화소마다 한 샘플이라 가장자리에서 섞이지 않습니다.
  - 블렌더 5.3의 File Output(멀티레이어 EXR)은 Normal과 Depth를 서로 다른 부분 그림(subimage)에 씁니다. `_read_exr`이 모두 읽습니다.
  - 깊이에서 화소의 높이를 되살릴 수 있습니다: `z = sin40°·(v0 − v)/95 − cos40°·d`. 바닥(깔개 포함)은 z ≈ 0이라 캐릭터를 가리지 않게 거를 수 있습니다 (`preview_room.py`가 이 규칙으로 가림).
- **발자국 맞추기 (`--sync-footprints`):** `objects.csv`의 `id`와 이름이 같은 컬렉션(먼저) 또는 물체를 찾아, 월드 경계 상자의 x·y 범위를 바닥 발자국 `x, y, w, h`로 씁니다. 순찰점·도착점처럼 점인 것은 같은 이름의 **빈 물체(Empty)** 위치를 씁니다. 보이지 않는 벽 상자는 렌더에서 빼려면 물체의 `Visibility > Renderable`을 끕니다(발자국에는 그대로 쓰임).

## 그 밖의 그림 (`still`)

- 금고 화면, 확대 그림, UI처럼 맵 카메라를 쓰지 않는 그림은 장면에 직접 둔 카메라로 렌더합니다.
- 이름만 주면 크기·투명 여부를 `check_assets.py`의 계약 규칙에서 가져옵니다. 크기가 정해지지 않은 그림(`fx_`, `ui_logo`)은 `--size 너비x높이`를 줍니다.

## 자체 시험 결과 (selftest)

빈 장면에 바닥, 뒤쪽 벽, 0.6×0.6×2.4m 기둥(`pillar_test` 컬렉션)을 만들어 카메라 B로 room 렌더를 돌리고, 계산값과 비교합니다 (12/05).

| 항목 | 계산 | 렌더 결과 |
|---|---|---|
| 기둥 발자국 x, y, w, h (게임 좌표) | 180, 940.9, 54, 44.2 | 180, 941, 54, 44 |
| objects.csv fg 열 | 비움 | 비움 |
| 그림 크기 | camera.csv 1289×1378 | 색·_n·_z 모두 1289×1378 RGB 8bit |
| 픽셀 식 `(u0 + 95·P·r, v0 − 95·P·u)` | 블렌더 투영 | 최대 차이 0.0001px |
| 방 밖 (왼쪽 위 픽셀) | 색 (0,0,0), 깊이 (255,255,255), 노멀 (128,128,255) | 같음 |
| 노멀맵 평평한 바닥 | (128, 209, 225) | (128, 209, 225) |
| 깊이 그림에서 읽은 d | P·f | 최대 차이 0.004m |

## 금고 화면 (`build_safe.py`, `preview_safe.py`)

금고 화면은 모델링부터 스크립트로 만듭니다. 고칠 때는 `build_safe.py`를 고치고 다시 만듭니다 (`.blend`를 손으로 고치면 다음에 다시 만들 때 사라짐).

```
blender -b --factory-startup -P art/blender/scripts/build_safe.py -- small      # → art/blender/safe_small.blend
blender -b --factory-startup -P art/blender/scripts/build_safe.py -- main       # → art/blender/safe_main.blend
py tools/render.py still art/blender/safe_small.blend safe_small_bg --samples 256      # 장면 이름 = 그림 이름
py tools/render.py still art/blender/safe_small.blend safe_small_open --samples 256
py tools/render.py still art/blender/safe_small.blend safe_dial_knob --samples 256
py tools/render.py still art/blender/safe_main.blend safe_main_bg --samples 256
py tools/render.py still art/blender/safe_main.blend safe_main_open --samples 256
blender -b --factory-startup -P art/blender/scripts/preview_safe.py -- \
    art/render/safe_small_bg.png art/render/safe_dial_knob.png art/preview/safe_small.jpg 0 37
blender -b --factory-startup -P art/blender/scripts/preview_safe.py -- --all art/preview/safes.jpg
```

- **모습 (12/06 다시 만듦):** 밤의 작업실에서 손전등으로 비춘 오래된 금고. 초록 에나멜 칠이 모서리와 군데군데 벗겨져 붉은 밑칠·쇠·녹이 보이고, 다이얼 둘레에는 둥글게 긁힌 자국과 기름 묻어 번들거리는 곳, 틈에는 때와 먼지가 있습니다. 황동은 변색되고 닳은 곳만 반짝입니다. 재질은 모두 노드로 만든 절차적 재질이라 외부 텍스처가 필요 없습니다 (`mat_paint`, `mat_metal`, `mat_enamel`). 모서리 닳음은 Bevel 노드 + Pointiness, 구석의 때는 AO 노드로 잡습니다.
- **좌표:** "배치 px" = 화면 800×1280 기준 좌표, 1 배치 px = 1mm, 다이얼 중심이 월드 원점이고 배치 px (400, 620)입니다.
- **닫힌 그림은 화면보다 큽니다: 1200×1920** (배치 × 1.5, `BG_SCALE`). 그림 픽셀로 다이얼 중심 (600, 930), 손잡이 자리 지름 600px, 링 안쪽 반지름 310.5px. 앱이 이 그림을 1.25배쯤 확대해 800×1280 창으로 보고 카메라를 움직입니다 (`app/.../gfx/SafeFx.java` 의 상수, contract §3.1). `preview_safe.py --all` 의 가운데 칸이 앱 화면에 보이는 모습입니다 (`APP_ZOOM`, `APP_DIAL_Y` 를 SafeFx 와 같게).
- 닫힌 그림 카메라는 정면의 약한 원근(거리 1.8m)입니다. 카메라 축이 문에 수직이고 다이얼 링 안쪽 테 높이에서 정확히 1px = 1mm 라, 다이얼 자리는 찌그러지지 않은 원이고 리벳·손잡이 옆면만 살짝 보입니다.
- 빛: 보는 사람 쪽 왼쪽 위의 따뜻한 손전등(좁은 중심 + 넓은 주변 스포트), 오른쪽 아래에서 스치는 희미한 찬 빛. 가장자리는 어둠으로 잦아듭니다. 필름 그레인은 장면 속성 `sd_grain` 을 `render.py still` 이 읽어 렌더 뒤에 더합니다 (씨앗 고정, 어두운 그러데이션의 띠도 가려 줌).
- **손잡이 그림의 약속:** 640×640 캔버스를 손잡이 원이 꽉 채우고(지름 630px, 가장자리 5px 여유), 앱은 이 캔버스 전체를 배치 지름 400px로 그립니다. 숫자 n은 12시에서 시계 방향 n×3.6° 자리이므로, 값 n을 위쪽 고정 눈금에 맞추려면 **반시계 방향 n×3.6°** 돌립니다.
- 손잡이: 황동 테, 비스듬한 검은 에나멜 눈금 띠(새겨서 크림색으로 채운 눈금 100개와 10마다 숫자), 톱니 낸 황동 손잡이. 빛은 축을 둘러싼 고리 모양이라(가까운 고리·먼 고리·낮은 고리) 돌려도 빛 방향이 어색하지 않습니다. 축 바로 위의 빛은 평평한 면이 하얗게 날아가서 쓰지 않고, 손전등이 비친 반짝임은 앱이 화면에 고정해 덧그립니다. 배경에는 손잡이 대신 보이지 않는 대역 물체가 그림자만 드리웁니다.
- 다이얼 자리: 나사 8개로 고정한 받침 테 → 볼록한 바깥 벽 → 윗면 → 안쪽 빗면 → 깎아 낸 안쪽 턱(반지름 207px) → 우묵한 바닥. 위쪽 고정 눈금은 빗면에 새긴 검은 화살표입니다. 손잡이(그림에서 반지름 197px)와 턱 사이에 어두운 홈이 보입니다.
- 작은 금고(`small`): 바랜 올리브색, 칠이 많이 벗겨짐, 낮은 문틀 턱, 타원 이름판, 레버 손잡이, 열쇠 구멍 덮개, 작은 경첩 2개. 메인 금고(`main`): 짙은 초록, 육각 볼트를 박은 두꺼운 문틀, 문 가장자리 리벳 줄과 닳은 금색 줄, 네모 이름판, 살 5개 바퀴 손잡이, 큰 경첩 2개. 이름판에는 글씨가 없습니다 (contract §2). 손잡이 그림(`safe_dial_knob.png`)은 두 금고가 같이 씁니다.
- 열린 그림(`safe_*_open`, 800×1280)은 닫힌 문을 그대로 만든 뒤 왼쪽 경첩 축으로 70° 돌립니다. 원근 카메라로 살짝 위에서 내려다보므로 닫힌 그림과 구도가 다릅니다 (스토리보드 sb_12 구도). 손전등이 선반 위 물건을 비추고 나머지는 어둡습니다.
- 작은 금고 선반에는 청진기, 메인 금고 선반에는 노트(가죽 표지, 고무줄)와 밀랍 봉인 편지 봉투가 있고 글씨는 없습니다. 메인 금고 선반 아래에는 서랍이 있습니다.
- 눈금 숫자 글꼴은 Windows 의 Bahnschrift(`C:\Windows\Fonts\bahnschrift.ttf`)를 쓰고, 없으면 블렌더 기본 글꼴로 만듭니다 (`FONT`).
- 최종 렌더는 `--samples 256` 으로 했습니다 (RTX 5060 Ti 에서 장당 1분쯤).

## 조사 물건 확대 그림 (`build_inspect.py`, `preview_inspect.py`)

```
blender -b --factory-startup -P art/blender/scripts/build_inspect.py            # 8개 전부 → obj_*.png, inspect.csv, inspect.blend
blender -b --factory-startup -P art/blender/scripts/build_inspect.py -- workbench --samples 24 --out 임시폴더 --no-save
blender -b --factory-startup -P art/blender/scripts/preview_inspect.py -- art/preview/inspect.jpg
```

- **힌트 자리 표(`build_inspect.py`의 `HINTS`)가 원본**이고, 실행하면 `art/inspect/inspect.csv`를 그 표대로 씁니다. 자리를 바꿀 때는 표를 고치고 다시 렌더합니다 (물건의 빈 종이·판도 같은 값으로 놓임).
- 카메라는 정면으로 내려다보는 정사영, 1px = 1mm, 화면 가운데 (400, 640)이 월드 원점입니다.
- `rotate_deg`는 **양수 = 화면에서 시계 방향** (Android `Canvas.rotate`와 같은 방향)이고, 사각형 가운데를 중심으로 돕니다.
- 먼지 레이어(`obj_<id>_dust.png`)는 먼지 판만 보이게 하고 나머지는 holdout으로 뚫어 렌더합니다. 표면 전체는 알파 0.3~0.6이라 물건 모양이 비칩니다. 힌트 자리에는 가장자리가 부드러운 두꺼운 먼지가 한 겹 더 있어 **힌트 사각형 안 알파가 0.97 이상**입니다 (글씨가 비치지 않음). 앱은 깨끗한 그림 → 힌트 글씨 → 먼지 레이어 순서로 그립니다.
- 먼지 없는 물건(`c_guard_desk`, `s_crate_note`)은 `_dust` 그림이 없습니다.
- 맵에 Poly Haven 모델로 놓인 물건은 확대 그림에도 같은 모델을 씁니다 (이슈 #45). `lay_asset()`이 모델을 보이는 면(`face="front"`: 앞면, `"top"`: 윗면)이 카메라를 향하게 놓고 화면 픽셀 너비로 맞춥니다. 재질도 그 방 장면과 같습니다 (`ROOM_OF`).
  - 복도: `c_clock`은 괘종시계 머리와 몸통 윗부분(몸통 문의 놋쇠 명판이 힌트 자리), `c_photo`는 콘솔 위에 선 액자와 기대 세운 카드(카드가 힌트 자리), `c_guard_desk`는 맵 책상의 나무 상판과 클립보드 모델.
  - 작업실: `w_toolchest`는 빨간 철제 공구함을 앞에서(뚜껑 앞판이 분필 힌트 자리), `workbench`는 나무 상판 위에 바이스·공구 상자 모델과 직접 지은 자·망치·연필·나사.
  - 창고: `s_crate_note`는 창고 바닥 위 나무 상자 모델을 위에서(뚜껑 위 쪽지가 힌트 자리), `s_calendar`는 창고 벽(칠한 벽돌) 위 달력 (달력은 맵처럼 직접 지음).
  - 금고 방: `v_portrait`는 금고 방 벽(회벽) 위 놋쇠 액자 초상화와 아래 명판(힌트 자리). 맵처럼 직접 지은 액자이고, 그림은 `portrait_image()`가 렌더한 노인의 가슴 위(얼굴 없음, 갈색 유화 색조)입니다.
  - 액자 사진은 `family_photo()`가 작은 장면(할아버지·어머니·아이, 얼굴 없음)을 렌더해 바랜 갈색 사진으로 만들고, 액자 모델의 원래 그림 자리에 끼웁니다. 두 그림 모두 `inspect.blend` 안에 담깁니다. 일부 id만 렌더하면 `inspect.blend`에는 그 장면만 남으니, 커밋할 때는 id 없이 8개 전부 돌립니다.
- `c_guard_desk`는 경비원 책상의 휴대용 무전기입니다 (무전 도청). 표시창은 비워 두고, 표시창 사각형이 곧 힌트 자리이며 style은 `lcd`입니다 (앱이 7세그먼트 느낌 숫자로 그림). 무전기 위치·기울기는 `RADIO`, 표시창은 `RADIO_LCD` 상수이고 `HINTS` 값은 여기서 계산합니다. 맵의 복도 책상(`build_rooms.py`)에도 작은 무전기가 있습니다.
- 물건 하나만 미리 보려면 `preview_inspect.py -- art/preview/guard_radio.jpg c_guard_desk`처럼 id를 붙입니다.
- 미리보기는 물건마다 [먼지 얹은 모습 | 깨끗한 모습 + 힌트 자리 빨간 테두리]를 나란히 둡니다.

## 맵 블록아웃 (`build_map.py`)

**좌표표(`art/map/objects.csv`)가 원본**입니다. 배치를 바꿀 때는 표를 고치고 스크립트를 다시 돌립니다.

```
blender -b --factory-startup -P art/blender/scripts/build_map.py              # 방 4개 전부
blender -b --factory-startup -P art/blender/scripts/build_map.py -- storage   # 방 하나
```

- 결과: `art/blender/room_<방>_blockout.blend`(좌표표 그대로의 상자 장면)와 `art/map/layout_<방>.png`(배치도).
- 장면 안의 물체 이름은 좌표표 `id`와 같고, 점(spawn·patrol)은 같은 이름의 빈 물체입니다. 전경 물체는 `fg_<방>_<물체>` 컬렉션에 들어 있어서 `tools/render.py room <방>`을 바로 돌릴 수 있습니다.
- 배치도 표시는 `layout_overlay` 컬렉션에 있고 렌더에서 꺼져 있습니다. 그래서 같은 장면으로 `bg_room`을 뽑아도 나오지 않습니다.
- 색: 회색 벽, 갈색 장애물(block), 청록 숨을 곳(hide), 주황 먼지 물건, 하늘색 깨끗한 물건, 노랑 금고, 보라 키패드 문, 하늘색 바닥판 문, 빨강 출구, 초록 도착점, 노랑 순찰점·경로.
- 블록아웃 높이(m)는 스크립트 맨 위 `HEIGHT_BY_KIND`, `HEIGHT_BY_ID`에 있습니다. 벽 3.2m, 앞쪽 벽은 0.15m(잘라 냄).

## 미리보기 모아 보기 (`contact_sheet.py`)

```
blender -b --factory-startup -P art/blender/scripts/contact_sheet.py -- art/preview/<이름>.jpg <열 수> 그림1 그림2 ...
```
투명한 그림은 체크무늬 위에 얹고, 가로 1200px 이하 JPG로 저장합니다.

## 방 배경 (`build_rooms.py`, `preview_room.py`)

진짜 방 장면도 좌표표에서 만듭니다. 가구는 발자국(x, y, w, h) 안에 짓고, 높이는 스크립트 맨 위 `HEIGHT` 표에 있습니다.

```
py tools/fetch_assets.py                                                        # 처음 한 번: Poly Haven CC0 에셋 (약 424MB, 저장소 밖. 없는 것만 받음)
blender -b --factory-startup -P art/blender/scripts/build_rooms.py              # → art/blender/room_<방>.blend (4개)
blender -b --factory-startup -P art/blender/scripts/build_rooms.py -- vault     # 방 하나만
py tools/render.py room corridor                                                # → bg_room_corridor.png + _n + _z + _a, camera.csv 복도 줄, objects.csv 복도 fg 열 비움
blender -b --factory-startup -P art/blender/scripts/preview_room.py -- art/preview/room_corridor_b.jpg corridor
blender -b --factory-startup -P art/blender/scripts/preview_night.py -- art/preview/rooms_night.jpg     # 방마다 [색 | 밤 | 게임 화면 흉내]
```

방 넷을 처음부터 다시 뽑는 데 RTX 5060 Ti(OptiX)에서 약 2분 반입니다 (짓기 약 20초 + 평평한 렌더 128샘플 + 밤 렌더 768샘플, 방마다).

- **고품질 (contract §2, 12/05):** 바닥·벽은 Poly Haven 텍스처(`ROOM_SURF`, `pbr()`), 가구는 Poly Haven 모델(`HQ_BUILDERS`, `place_asset()`)입니다. 모델은 발자국 너비·깊이와 `HEIGHT` 중 가장 작은 비율로 고르게 줄이고, 뒤쪽(벽 쪽)에 붙입니다. 너비가 모자란 긴 의자 같은 것은 `stretch_x`로 x 방향만 늘립니다.
  - 에셋은 저장소 밖에 둡니다: 환경 변수 `SD_ASSETS`, 없으면 저장소 옆 `../UOS_assets/polyhaven`. 출처는 [art/CREDITS.md](../../CREDITS.md).
  - 에셋 폴더가 없거나 `-- --simple`을 주면 예전의 단순한 모델·노이즈 재질로 짓습니다.
  - 조사 그림과 모양이 이어져야 하는 것(복도 책상의 무전기)은 직접 지은 모델을 둡니다.
  - 빛은 넓은 천장 빛과 주변광뿐입니다. 방향이 보이는 그림자(예전의 해)는 뺐고, 물체 밑·구석의 은은한 어둠만 남습니다. 바닥·벽은 반사를 낮춰 천장 빛이 번들거리지 않게 했습니다.
- **노멀맵 (contract §3.7):** `render.py room`이 같은 렌더의 Normal 패스(월드 공간, 텍스처 노멀맵 굴곡 포함)를 합성의 File Output으로 EXR에 쓰고, 카메라 오브젝트의 회전으로 카메라 공간으로 바꿔 `bg_room_<방>_n.png`를 저장합니다. 색 관리 없이 `n × 0.5 + 0.5`. 카메라 B에서 평평한 바닥 (128, 209, 225), 뒤쪽 벽 (84, 36, 205), 왼쪽 벽 안쪽 (247, 94, 156). 방 밖은 (128, 128, 255). `--no-normals`로 노멀·깊이를 끕니다.
  - 블렌더 Vector Transform의 Camera 공간은 Z가 반대라 쓰지 않습니다. Geometry 노드의 Normal에는 노멀맵 굴곡이 없습니다.
  - 바닥 텍스처는 노멀맵 세기를 `FLOOR_NORMAL`(2.5)로 올려 90px/m에서도 널 이음새·결이 남게 했습니다.
- 물건마다 만드는 함수가 `BUILDERS`(id별)와 `KIND_BUILDERS`(kind별)에 있습니다. 없으면 상자로 대신합니다.
- 카메라는 물체의 **윗면, 앞면(−y), 오른쪽 면(+x)** 을 봅니다.
- 바닥은 방 바깥 테두리(벽 바깥 면)까지만 깝니다. 뒤쪽 벽 오른쪽 끝처럼 잘린 단면은 어둡게 칠합니다.
- **소품과 충돌 (12/06):** 걷는 바닥을 막거나 가리는 소품은 `objects.csv`에 `block` 줄을 두고 그 발자국 안에 짓습니다 (`HQ_BUILDERS`의 `c_chair` … `v_cases`, 높이는 `HEIGHT`). 줄이 없는 장식(`DECO`의 `deco_<방>()`)은 벽에 붙이거나(`Wall("back"|"left")`의 `.box()`, `.asset()`), 이미 있는 가구 발자국 안·위에 놓거나, 바닥에 납작하게(3cm 아래: 양탄자 `rug()`, 표시선 `floor_line()`, 얼룩 `stain()`, 종이 `papers()`) 둡니다. 높이 h인 물건은 화면에서 바닥을 위쪽(−0.29h, +0.79h m)까지 가리므로, 줄 없는 장식은 걷는 바닥 위로 솟지 않게 합니다.
  - 창은 `WINDOWS` 표(방, 벽, 게임 좌표 범위, 높이, 모양)에 있고 `m_wall()`이 벽을 그 자리만 비우고 짓습니다. 건물 배치는 작업실 | 복도 | 창고, 창고 뒤가 금고 방이라 바깥 벽은 복도 뒤쪽, 작업실 뒤쪽·왼쪽, 금고 방 뒤쪽·왼쪽입니다. 창고는 바깥 벽이 없어 천창으로 달빛이 듭니다.
  - 왼쪽 벽의 문(`m_door`)은 문 위 벽, 건너편 방 바닥 한 줄(x −0.33~0m, `NEIGHBOUR_FLOOR`), 활짝 열어 벽에 붙인 문짝 둘을 짓습니다. 오른쪽 벽의 문은 벽을 낮게 잘라 내므로 문턱과 낮은 문틀뿐입니다.
  - 다른 좌표표로 지어 보려면 환경 변수 `SD_OBJECTS=다른 objects.csv` (렌더 쪽은 `--csv`, `--camera-csv`, `--out`).
- **밤 분위기 층 `bg_room_<방>_a.png` (12/06, ingame spec §2):** 손전등을 끈 밤의 방입니다. 앱은 `최종 = _a × ambientGain + 색 그림 × Σ 손전등`으로 합칩니다. 색 그림(평평한 빛, 그림자 없음)과 **같은 장면·같은 카메라**로 렌더하므로 화소가 그대로 겹칩니다 (`render.py`가 두 렌더의 방 윤곽 차이를 세어 출력: 0이어야 함).
  - 장면 약속: 평평한 렌더의 천장 빛은 `sd_flat` 컬렉션, 밤의 빛과 빛 가리개는 `sd_night` 컬렉션(평소 렌더에서 꺼 둠), 빛나는 재질(`glow()`: 창 유리, 전구, 등갓, 표시등)의 방출은 노드 그룹 `SD_Night`의 값 노드 `sd_night_value`(0 평평 / 1 밤)에 곱해져 있고, 밤 월드는 `world_night`입니다. `render.py`의 `night_mode()`가 이 넷을 한꺼번에 바꿉니다.
  - 밤의 빛 (`night_setup()`, 방마다 세기는 `NIGHT_ROOM`): 달(`MOON_DIR`, 모든 방 같은 방향: 뒤쪽 왼쪽 위에서, 고도 약 24°)이 창으로 들어 창살 그림자를 바닥에 떨구고, 천장 아래 넓은 청록 빛(`FILL_COLOR`)이 방 전체를 어둡게 채웁니다. 실제 등은 켜 둔 벽등·책상 등·작업등·표시등(`sconce()`, `banker_lamp()`, `pendant()`, `bulkhead()`, `led()`), 옆방 빛이 문으로 새는 `door_spill`(복도: 왼쪽 작업실 문·오른쪽 창고 문, 작업실·창고: 복도 쪽 문), 복도 출구 위 비상구 등의 초록 빛입니다.
  - 빛 가리개(`shell()`)는 카메라에 안 보이고 빛만 막는 상자입니다: 천장(창고는 천창 구멍과 살), 잘라 낸 앞벽·오른쪽 벽, 옆방. 이것이 없으면 달빛이 잘라 낸 벽 쪽에서 그대로 들어옵니다. 천장은 벽 바깥 면까지만 덮습니다 (더 나가면 처마가 되어 창으로 드는 달빛을 막음).
  - 마무리(`finish_ambient()`): 벽·기둥의 잘린 윗면(높이 3.15m 위, 천장에 닿아 빛이 안 듦)은 색 그림을 어둡고 푸르게 한 값으로 바꾸고, 밝은 곳 둘레에 빛 번짐을 조금 더하고, 방 밖은 검정으로 지운 뒤 8bit RGB로 씁니다. 렌더는 OptiX 노이즈 제거를 거쳐 매끈합니다 (디더링 없음).
  - 밝기 기준: 그늘진 바닥 약 6~14%, 달빛이 떨어진 자리 35~50% (sRGB 값). 방 안 평균은 8~12%이고 `check_assets.py`가 1.5% 아래·25% 위를 경고합니다. 지금 값: 복도 11.5%, 작업실 8.6%, 창고 10.7%, 금고 방 7.9%.
- `preview_night.py`는 방마다 [색 그림 | `_a` | 게임 화면 흉내]를 나란히 붙입니다. 흉내는 앱의 합성식 그대로이고, 손전등은 깊이 그림에서 되살린 화소 위치와 노멀맵으로 계산한 따뜻한 원뿔 빛(가구 그림자는 깊이 그림을 따라가는 화면 공간 광선)입니다. 앱 셰이더와 값이 같지는 않습니다. `--dir 폴더`(다른 곳의 렌더), `--full 폴더`(방마다 원래 크기 JPG).
- `preview_room.py`는 방 그림에 실제 스프라이트를 세우고 앱처럼 깊이 그림으로 화소마다 가린 그림, 노멀맵, 깊이(노랑 가까움 → 파랑 멂), 깊이에서 되살린 높이(회색 = 바닥)를 2×2로 붙입니다. 가림 규칙: 캐릭터는 발 위치에 선 세로 판(`d = F·f − cos40°·h`), 높이 3cm 아래 화소(바닥)는 가리지 않고, 그 밖은 방 화소가 2cm 넘게 가까우면 가림.

## 스프라이트 (`build_characters.py`, `build_sprites.py`, `preview_sprites.py`)

```
py tools/fetch_mpfb.py                                                           # MPFB2 + MakeHuman 기본 에셋 (한 번만, 저장소 밖)
$env:BLENDER_USER_RESOURCES = "C:/github/UOS_assets/mpfb/blender_user"           # PowerShell (fetch_mpfb.py 가 알려 주는 폴더)
blender -b -P art/blender/scripts/build_characters.py                            # → art/blender/characters.blend (리깅 캐릭터 2명)
blender -b --factory-startup -P art/blender/scripts/build_sprites.py            # → art/render/spr_player.png, spr_guard.png + _n, art/map/lens.csv
blender -b --factory-startup -P art/blender/scripts/preview_sprites.py -- art/preview/sprites.jpg art/preview/sprites_turnaround.jpg
```

- **리깅 캐릭터 (이슈 #40, 12/05)**: `build_characters.py`가 MPFB2(MakeHuman 블렌더 확장)로 사람 몸 + 기본 리그(뼈 163개) + 옷·머리카락·신발을 짓고, 후드·배낭·정모·벨트·손전등은 직접 지어 뼈에 붙입니다. MPFB2는 애드온이라 `--factory-startup` 없이, 따로 둔 블렌더 사용자 폴더(`BLENDER_USER_RESOURCES`)에서 돕니다 (사용자의 원래 블렌더 설정은 그대로).
  - 옷은 MakeHuman 옷 한 벌(윗옷+바지가 메시 하나)을 허리 높이로 재질을 둘로 나눠 시안 색으로 칠합니다. 원래 무늬(로고, 청바지 색)는 버리고 노멀맵(주름)만 씁니다.
  - `build_sprites.py`는 `characters.blend`가 있으면 그것을 읽어 뼈 방향을 프레임마다 정하고 렌더합니다 (`pose_rigged`: 예전 각도표와 같은 걸음, 오른손 손가락을 굽혀 손전등을 쥠, 손전등은 손 자리에 앞을 보고 살짝 아래로). 예전 직접 지은 모델은 `--simple`.
  - MakeHuman 쉼 자세(A 자세)는 다리가 벌어져 있고 신발이 길어, 그대로면 카메라 B에서 발이 칸 아래로 나갑니다. 다리를 모으고(`LEG_IN`), 발 뼈를 짧게(`FOOT_SCALE`), 몸을 3cm 뒤로(`FOOT_BACK`, 기준점이 발바닥 가운데), 옆 걸음 앞발은 조금만 내밉니다. 몸 여백 최소 2px, 칸 가장자리 알파 0.
  - 키는 `RIG_SCALE`로 예전 시트와 같게 (도둑 127px, 경비원 132px).

- 모델 기준은 턴어라운드 시안 `docs/reference/characters/thief_turnaround.jpg`, `guard_turnaround.jpg`입니다 (꼭 살릴 특징은 `docs/reference/README.md`의 "캐릭터 턴어라운드" 절).
  - 도둑: 약 7등신, 흑갈색 단발, 남색 후드(모자 내림), 검은 작은 배낭, 검은 바지·운동화(회색 밑창), 오른손 작은 손전등.
  - 경비원: 다부진 체격, 회색 반팔 제복(견장·가슴 주머니·이름표), 짙은 회색 바지, 납작한 정모, 검은 벨트·주머니·무전기, 오른손 큰 손전등. 머리·손이 조금 큼.
- (예전 모델, `--simple`) 실제 사람 치수(m, 표 `DIMS`)로 도형을 조립하고 root 배율(`SCALE`)로 키를 맞춥니다 (카메라 B에서 도둑 127px, 경비원 132px. 발바닥 가운데에서 머리 끝까지). 관절은 엉덩이·무릎·발목, 어깨·팔꿈치이고, 손전등은 손 관절이 팔 각도를 되돌려 늘 앞쪽 살짝 아래를 향합니다.
- 방향마다 돌려 방과 같은 카메라 B(정사영, `rotation_euler (40°, 0, 20°)`, 1m = 95px)로 192×192 칸을 렌더합니다 (시트 960×768). 기준점(발바닥 가운데)은 칸 안 (96, 172). 행은 게임 좌표 방향(0 아래 = 월드 −Y, 1 왼쪽, 2 오른쪽, 3 위)이라 화면에서는 비스듬히 보입니다. 빛도 카메라와 같이 20° 돌려 두었습니다.
- 같은 렌더의 Normal 패스로 `spr_*_n.png`(카메라 공간, 시트와 같은 알파)를 만듭니다.
- 서 있기 프레임마다 손전등 렌즈 원판 가운데가 찍히는 칸 픽셀을 `art/map/lens.csv`(`sprite,facing,x,y`)에 씁니다 (contract §3.3).
- 렌더가 끝나면 키(서 있는 아래 방향 칸), 몸과 칸 경계 사이 최소 여백, 칸 가장자리 알파를 출력합니다. **가장자리 알파가 0이 아니면 칸 밖으로 잘린 것**입니다.
- 카메라가 20° 돌아가 있어 옆으로 걸을 때 +X 쪽 발이 기준점 아래 14px까지 내려옵니다 (아래 여유 19px). 두 발을 붙여 세우고 신발 앞뒤를 짧게 둡니다. 옆 방향 걷기는 다리를 앞뒤로 흔들고 뒤 다리 무릎을 굽히며, 앞·뒤 방향은 엉덩이와 무릎을 같이 굽혀 발을 제자리에서 번갈아 들어 올립니다. 신발은 발목 관절로 늘 바닥과 평행합니다.
- 미리보기(`sprites.jpg`)는 복도에 캐릭터를 세워 깊이로 가린 그림과 시트(빨간 점 기준점, 초록 점 렌즈 자리)입니다. 비교 미리보기(`sprites_turnaround.jpg`)는 시안 아래에 같은 방향의 서 있는 칸을 2배로 놓습니다.
- 발밑 그림자는 넣지 않습니다 (앱이 기준점에 타원을 그리는 쪽이 싸고 칸 경계 문제가 없음).

## 키패드·UI (`build_ui.py`, `preview_ui.py`)

```
blender -b --factory-startup -P art/blender/scripts/build_ui.py      # → fx_smudge.png, ui_icon_*.png (바로 그림) + art/blender/ui.blend
py tools/render.py still art/blender/ui.blend bg_keypad
py tools/render.py still art/blender/ui.blend ui_title_bg
py tools/render.py still art/blender/ui.blend ui_letter_bg
py tools/render.py still art/blender/ui.blend ui_logo --size 640x118   # 크기는 build_ui.py 가 출력
blender -b --factory-startup -P art/blender/scripts/preview_ui.py -- art/preview/ui.jpg
```

- `bg_keypad`: 나무 문 위 금속 키패드. 키는 계약 §3.5 좌표(지름 120px)의 둥근 버튼이고 바깥을 가리키는 화살표와 가운데 점만 있습니다. 정면 정사영 1px = 1mm라 키 자리 픽셀이 그대로 장면 좌표입니다.
- `fx_smudge`: 128×128 투명. 소용돌이 지문 무늬를 numpy로 그립니다 (알파 최대 약 0.6, 가장자리 0). 앱이 코드에 든 키 가운데에 겹칩니다.
- `ui_title_bg`: 어두운 공방 구석의 녹색 금고(작은 금고 문을 그대로 씀), 바닥에 세운 손전등, 배낭. 위쪽은 로고, 아래쪽은 글자 자리로 비워 둡니다. 스토리보드 sb_01의 인물은 넣지 않았습니다 (큰 화면에서 도형 인물은 어색함).
- `ui_letter_bg`: 세 번 접었다 편 오래된 편지지. 왼쪽 위에서 비스듬한 빛으로 접힌 자국이 보이고, 가장자리가 바랬습니다. 글은 앱이 씁니다.
- `ui_logo`: "SILENT DIAL" 황동 글자 (Noto Serif Bold, OFL, 작은 대문자). 글꼴은 윈도우·맥 기본 위치에서 찾고, 그림으로 굳혀 넣으므로 앱에는 필요 없습니다.
- `ui_icon_*`: 64×64 흰색 선(굵기 4px). 4배 격자에서 거리장으로 그린 뒤 줄입니다.

## 실시간 3D 캐릭터 (`build_models.py`, `model_anim.py`, `preview_models.py`)

```
blender -b --factory-startup -P art/blender/scripts/build_models.py                 # 동작만 다시: models.blend → art/model/player.sdm|png, guard.sdm|png
blender -b --factory-startup -P art/blender/scripts/build_models.py -- --mesh       # 메시·아틀라스부터 다시 (characters.blend + ../UOS_assets/mpfb 텍스처 필요)
blender -b --factory-startup -P art/blender/scripts/build_models.py -- guard --clips walk,run --out C:/tmp/out   # 일부만, 다른 폴더로
py tools/sdm_info.py art/model/player.sdm art/model/guard.sdm                        # 검사 (문제 있으면 종료 코드 1)
blender -b --factory-startup -P art/blender/scripts/preview_models.py               # → art/preview/models.jpg (내보낸 .sdm 을 다시 읽어 그림)
blender -b --factory-startup -P art/blender/scripts/preview_models.py -- C:/tmp/walk.jpg --rows player:walk:all:side guard:walk:8:game:90
```

- **형식**: SDM1 (ingame 규격 §1, 필드는 `tools/sdm_info.py` 머리말). 키프레임마다 꼭짓점 위치(int16)·노멀(int8)을 통째로 담고 앱이 꼭짓점 셰이더에서 두 키프레임을 섞습니다. 모델 공간은 m, Z 위, **−Y 가 앞**, 발바닥 Z=0, 제자리 동작.
- **메시** (`build_models.py --mesh`): `characters.blend`의 리깅 캐릭터에서 옷에 가린 몸을 지우고 부위별로 삼각형을 줄여 메시 하나로 합칩니다 (도둑 6560, 경비원 6088 삼각형). 텍스처는 1024² 한 장(`--tex 512` 가능)에 색 + 부드러운 AO만 굽습니다 (방향 있는 빛 없음). 머리카락은 알파 없이 양면 메시라 **불투명으로 그리고 뒷면 지우기는 켜도 꺼도 됩니다** (켜기 권장). 결과는 `art/blender/models.blend`(메시 + 리그 + 구운 아틀라스, 약 2.4 MB)에 남고, `--mesh` 없이 돌리면 이 파일을 그대로 씁니다.
- **장식** (12/06): 구울 때 쉼 자세의 위치·노멀·부위 번호도 같은 UV로 구워, 무늬를 3D 좌표로 아틀라스에 그립니다 (`paint`). 경비원은 넣어 입은 셔츠·넥타이·가슴 주머니 둘·왼가슴 금색 표장·이름표·바지 옆줄을 그리고, 실루엣이 필요한 것은 작은 메시로 붙입니다 (`guard_uniform`: 윗옷 겉면을 따라 두른 벨트 + 버클·무전기·주머니, 목둘레에서 접어 내린 깃, 견장, 모자 표장). 도둑은 앞머리를 눈썹 위로 올리고(`lift_fringe`), 회색 배낭 끈 + 버클, 후드 안감·끈, 소매 끝·밑단, 회색 밑창을 더합니다. 얼굴·목은 AO 바닥(`SKIN_AO`)을 두어 머리카락·깃 밑이 까맣게 죽지 않습니다.
- **크기**: 스프라이트와 같은 배율(`SCALE`, `build_sprites.RIG_SCALE`)이라 모델 키가 도둑 2.04 m, 경비원 2.07 m입니다 (카메라 B에서 127 / 132 px).
- **동작** (`model_anim.py`): 블렌더 제약 없이 파이썬으로 뼈대를 풉니다 (다리·오른팔 2뼈 IK, 발은 뒤꿈치/발가락 뼈 머리를 축으로 굴림, 손전등은 오른손에 고정하고 겨눈 방향에서 손 방향을 구함). 걷기·뛰기는 `Gait` 한 벌의 숫자(주기 `T`, 속도 `speed`, 디딤 비율 `beta`, 발 기울기 곡선 `pitch`, 골반·가슴·팔 흔들림)로 만들고, 디딘 발은 정확히 `speed`로 뒤로 갑니다 (보폭 × 걸음 수 = 속도. 빌드가 출력하고 `sdm_info.py`가 내보낸 꼭짓점으로 다시 잼).
- **클립** (`model_anim.CLIPS`): 도둑 `idle`(30키 12fps), `walk`(12키 20fps, 2.44 m/s), `interact`(11키 14fps, 한 번), `caught`(13키 15fps, 한 번) / 경비원 `idle`(28키 8.75fps), `walk`(16키 15fps, 1.33 m/s), `look`(30키 10fps), `run`(12키 18fps, 2.22 m/s), `alert`(10키 15fps, 한 번). 반복 클립은 위상의 주기 함수라 끝→처음이 그대로 이어집니다.
- **소켓**: `lens`(손전등 렌즈 가운데 위치 + 빛이 나가는 단위 방향, 모델 공간), `head`(머리 꼭대기 + 얼굴이 보는 방향).
- **미리보기**는 리그를 쓰지 않고 `.sdm`의 꼭짓점·노멀·UV·인덱스만으로 그립니다. 뒷면을 투명하게 그려 구멍이 있으면 보이고, 노란 막대가 `lens` 소켓입니다. 프레임에 `4.5`처럼 소수를 주면 앱처럼 두 키프레임 사이를 선형 보간한 모습을 봅니다. `--crop x0,y0,x1,y1`(0~1)로 시트의 한 부분만 크게 볼 수 있습니다 (`--ppm`을 올려서).
- 파일이 5 MB를 넘으면 `sdm_info.py`가 경고합니다 (키프레임 수 × 꼭짓점 수 × 12 B). 키를 늘릴 때는 fps 를 낮춰 길이를 맞춥니다.
