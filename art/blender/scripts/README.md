# 렌더 파이프라인과 에셋 검사기

데스크탑 세션이 블렌더로 그림을 뽑고 검사하는 방법입니다. 규격은 [interface-contract.md](../../../docs/interface-contract.md)가 기준이고, 여기 값은 그 규격을 코드로 옮긴 것입니다.

## 명령

```
python3 tools/check_assets.py                # art/ 검사 (에셋 PR 전에 꼭)
python3 tools/check_assets.py --strict       # 표에서 가리키는 그림이 하나라도 없으면 실패 (최종 확인)
python3 tools/test_check_assets.py -v        # 검사기 시험 (예시 통과 + 일부러 틀린 예시 30여 개 실패)

python3 tools/render.py room workroom        # art/blender/room_workroom.blend → bg_room_workroom.png + fg_workroom_*.png
python3 tools/render.py room workroom --sync-footprints   # objects.csv 의 x, y, w, h 도 블렌더 물체에서 다시 씀
python3 tools/render.py still art/blender/safe_small.blend safe_small_bg
python3 tools/render.py selftest             # 카메라·fg 자르기 자체 시험 (임시 폴더)
```

- 윈도우에서는 `python3` 대신 `py`를 씁니다.
- `tools/render.py`는 블렌더를 `BLENDER` 환경 변수 → PATH → 기본 설치 위치 순서로 찾습니다.
- 렌더 결과는 기본으로 `art/render/`에 바로 씁니다. 다른 곳에 뽑으려면 `--out 폴더`를 붙이고, 시험 렌더는 `--samples 16`처럼 줄여서 빨리 봅니다.

## 공통 설정 (`render.py` 맨 위)

| 값 | 내용 | 근거 |
|---|---|---|
| 화면 | 800×1280, PNG 8bit. 투명이 없으면 RGB, 있으면 RGBA | contract §2 |
| 맵 카메라 | 정사영, 바닥에서 **55°**, 방의 벽과 축을 맞춤 (`SD_MapCamera`를 스크립트가 만들거나 고쳐 씀) | work-split §5.1.1 |
| 축척 | 바닥 **1m = 가로 90px** (세로는 0.82배 = 73.7px, 높이 1m는 화면에서 51.6px). 키 1.7m 캐릭터가 약 110px **(잠정)** | contract §3.3 |
| 색 변환 | **AgX** (Filmic/AgX 중 하나로 통일, 첫 렌더 때 확정) **(잠정)** | contract §2 |
| 엔진 | Cycles, GPU(OptiX 등) 자동, 노이즈 제거 켬, 시드 고정 | |

## 맵 장면 만드는 규칙 (`room_<방>.blend`)

- **좌표:** 바닥이 z=0, x는 오른쪽, y는 카메라에서 멀어지는 쪽(화면 위쪽). **화면 왼쪽 아래 모서리가 바닥 원점 (0, 0)** 이고, 화면에 들어가는 바닥은 가로 8.89m × 세로 17.4m입니다.
  - 픽셀 ↔ 월드: `px = x × 90`, `py = 1280 − (y × 0.819 + z × 0.574) × 90`
- **카메라 쪽 벽은 잘라 냅니다.** 카메라는 스크립트가 놓으므로 장면에 따로 둘 필요가 없습니다.
- **전경(fg) 물체:** 캐릭터를 가릴 수 있는 물체는 `fg_<방>_<물체>` 이름의 **컬렉션**에 넣습니다. 스크립트가 그 컬렉션만 카메라에 보이게 하고(나머지 물체는 그림자·반사에만 남음) 투명 배경으로 렌더한 뒤, 투명 여백을 잘라 `fg_<방>_<물체>.png`로 저장합니다. 그리고 `objects.csv`에서 `fg` 열이 그 파일인 행의 `fg_x, fg_y`를 채웁니다.
  - 배경(`bg_room_`)에는 fg 물체도 그대로 들어갑니다. 앱이 같은 자리에 fg를 다시 얹으므로 그림자까지 맞습니다.
- **발자국 맞추기 (`--sync-footprints`):** `objects.csv`의 `id`와 이름이 같은 컬렉션(먼저) 또는 물체를 찾아, 월드 경계 상자의 x·y 범위를 바닥 발자국 `x, y, w, h`로 씁니다. 순찰점·도착점처럼 점인 것은 같은 이름의 **빈 물체(Empty)** 위치를 씁니다. 보이지 않는 벽 상자는 렌더에서 빼려면 물체의 `Visibility > Renderable`을 끕니다(발자국에는 그대로 쓰임).

## 그 밖의 그림 (`still`)

- 금고 화면, 확대 그림, UI처럼 맵 카메라를 쓰지 않는 그림은 장면에 직접 둔 카메라로 렌더합니다.
- 이름만 주면 크기·투명 여부를 `check_assets.py`의 계약 규칙에서 가져옵니다. 크기가 정해지지 않은 그림(`fx_`, `ui_logo`)은 `--size 너비x높이`를 줍니다.

## 자체 시험 결과 (selftest)

빈 장면에 바닥, 뒤쪽 벽, 0.6×0.6×2.4m 기둥(`fg_test_pillar` 컬렉션)을 만들어 room 렌더를 돌리고, 계산값과 비교합니다.

| 항목 | 계산 | 렌더 결과 |
|---|---|---|
| 기둥 발자국 x, y, w, h | 180, 940.9, 54, 44.2 | 180, 941, 54, 44 |
| fg 그림 위치·크기 | 180, 817.0, 54×168.1 | 179, 816, 56×170 (안티에일리어싱 1px) |
| fg 픽셀과 배경 픽셀 차이 | — | 불투명 부분 평균 0.0006, 최대 0.02 (8bit 5단계, 노이즈 제거 차이) |
