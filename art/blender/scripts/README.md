# 렌더 파이프라인과 에셋 검사기

데스크탑 세션이 블렌더로 그림을 뽑고 검사하는 방법입니다. 규격은 [interface-contract.md](../../../docs/interface-contract.md)가 기준이고, 여기 값은 그 규격을 코드로 옮긴 것입니다.

## 명령

```
python3 tools/check_assets.py                # art/ 검사 (에셋 PR 전에 꼭)
python3 tools/check_assets.py --strict       # 표에서 가리키는 그림이 하나라도 없으면 실패 (최종 확인)
python3 tools/test_check_assets.py -v        # 검사기 시험 (예시 통과 + 일부러 틀린 예시 50여 개 실패, 노멀맵·카메라 B 포함)

python3 tools/render.py room workroom        # art/blender/room_workroom.blend → bg_room_workroom.png + _n + _z, camera.csv 의 workroom 줄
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
py tools/render.py still art/blender/safe_small.blend safe_small_bg            # 장면 이름 = 그림 이름
py tools/render.py still art/blender/safe_small.blend safe_small_open
py tools/render.py still art/blender/safe_small.blend safe_dial_knob
py tools/render.py still art/blender/safe_main.blend safe_main_bg
py tools/render.py still art/blender/safe_main.blend safe_main_open
blender -b --factory-startup -P art/blender/scripts/preview_safe.py -- \
    art/render/safe_small_bg.png art/render/safe_dial_knob.png art/preview/safe_small.jpg 0 37
blender -b --factory-startup -P art/blender/scripts/preview_safe.py -- --all art/preview/safes.jpg
```

- 배경 장면은 1px = 1mm, 다이얼 중심이 월드 원점이고 화면 픽셀 (400, 620)입니다.
- **손잡이 그림의 약속:** 512×512 캔버스를 손잡이 원이 꽉 채우고(지름 504px, 가장자리 4px 여유), 앱은 이 캔버스 전체를 지름 400px로 줄여 그립니다. 숫자 n은 12시에서 시계 방향 n×3.6° 자리이므로, 값 n을 위쪽 고정 눈금에 맞추려면 **반시계 방향 n×3.6°** 돌립니다.
- 손잡이는 정면에서 고르게 비춰서 돌려도 빛 방향이 어색하지 않습니다. 배경에는 손잡이 대신 보이지 않는 대역 물체가 그림자만 드리웁니다 (둥글어서 돌려도 그림자가 같음).
- 링 안쪽 반지름은 207px라 손잡이(200px)와 링 사이에 7px 어두운 홈이 보입니다.
- 메인 금고(`main`)는 같은 다이얼 자리와 링 안쪽 반지름에 두꺼운 문, 문 둘레 테두리, 왼쪽 큰 경첩 2개, 리벳, 글씨 없는 이름판, 다이얼 아래 바퀴 손잡이를 더했습니다. 손잡이 그림(`safe_dial_knob.png`)은 두 금고가 같이 씁니다.
- 열린 그림(`safe_*_open`)은 닫힌 문을 그대로 만든 뒤 왼쪽 경첩 축으로 70° 돌립니다. 원근 카메라로 살짝 위에서 내려다보므로 닫힌 그림과 구도가 다릅니다 (스토리보드 sb_12 구도). 문 옆면에는 잠금 막대가 보입니다.
- 열린 그림의 빛은 오른쪽 위 손전등(스포트; 열린 문이 왼쪽 빛을 가림), 문 바깥면을 비추는 왼쪽 앞 빛, 금고 천장의 은은한 빛입니다.
- 작은 금고 선반에는 청진기, 메인 금고 선반에는 노트(가죽 표지, 고무줄)와 밀랍 봉인 편지 봉투가 있고 글씨는 없습니다. 메인 금고 선반 아래에는 서랍 두 칸이 있습니다.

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
py tools/fetch_assets.py                                                        # 처음 한 번: Poly Haven CC0 에셋 (약 146MB, 저장소 밖)
blender -b --factory-startup -P art/blender/scripts/build_rooms.py              # → art/blender/room_<방>.blend (4개)
py tools/render.py room corridor                                                # → bg_room_corridor.png + _n + _z, camera.csv 복도 줄, objects.csv 복도 fg 열 비움
blender -b --factory-startup -P art/blender/scripts/preview_room.py -- art/preview/room_corridor_b.jpg corridor
```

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
