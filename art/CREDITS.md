# 에셋 출처

방을 고품질로 다시 렌더할 때 쓴 외부 에셋입니다 (interface-contract §2 에셋 출처, 이슈 #39).
원본(모델·텍스처 파일)은 저장소에 넣지 않고 저장소 밖에 받습니다: `py tools/fetch_assets.py`
(받는 곳: 환경 변수 `SD_ASSETS`, 없으면 저장소 옆 `../UOS_assets/polyhaven`).

`art/blender/room_*.blend` 안에는 붙여 넣은 모델의 메시만 들어 있고, 텍스처는 저장소 밖 파일을 가리킵니다.
커밋하는 결과물은 렌더한 PNG(`art/render/`)입니다.

## Poly Haven (CC0)

https://polyhaven.com: Creative Commons Zero (CC0). 출처 표시 의무는 없지만 감사의 뜻으로 적습니다.
모두 1K 해상도 판입니다.

### 모델

| 에셋 | 주소 | 만든 사람 | 쓴 곳 |
|---|---|---|---|
| Vintage Grandfather Clock 01 | https://polyhaven.com/a/vintage_grandfather_clock_01 | Yann Kervran, James Ray Cock | 복도 괘종시계 (`c_clock`, 확대 그림 `obj_c_clock`) |
| Metal Office Desk | https://polyhaven.com/a/metal_office_desk | Ulan Cabanilla | 복도 경비원 책상 (`c_guard_desk`, 나무 상판은 직접 얹음) |
| Clipboard | https://polyhaven.com/a/clipboard | ProgrammerOnCoffee | 경비원 책상 위, 확대 그림 `obj_c_guard_desk` |
| Vintage Cabinet 01 | https://polyhaven.com/a/vintage_cabinet_01 | Rico Cilliers | 복도 장식장 (`c_cabinet`) |
| Painted Wooden Bench | https://polyhaven.com/a/painted_wooden_bench | Kirill Sannikov | 복도 긴 의자 (`c_bench`, 길이 방향으로 늘림) |
| Classic Console 01 | https://polyhaven.com/a/ClassicConsole_01 | Kirill Sannikov | 복도 사진 탁자 (`c_photo`, 확대 그림 `obj_c_photo`) |
| Standing Picture Frame 01 | https://polyhaven.com/a/standing_picture_frame_01 | James Ray Cock | 사진 탁자 위 액자 2개, 확대 그림 `obj_c_photo` (사진은 직접 렌더한 가족사진으로 바꿈) |
| Fancy Picture Frame 01 | https://polyhaven.com/a/fancy_picture_frame_01 | Rob Tuytel, Rico Cilliers | 복도 뒤쪽 벽 풍경화, 금고 방 왼쪽 벽 그림 |
| Metal Tool Chest | https://polyhaven.com/a/metal_tool_chest | Yann Kervran, John Hutcheson | 작업실 공구함 (`w_toolchest`, 확대 그림 `obj_w_toolchest`) |
| Bench Vice 01 | https://polyhaven.com/a/bench_vice_01 | Yann Kervran, Antanas Kep | 작업대 위 바이스, 확대 그림 `obj_workbench` |
| Metal Toolbox | https://polyhaven.com/a/metal_toolbox | Mateusz Sadek | 작업대 위, 선반 위, 확대 그림 `obj_workbench` |
| Old Drill Press | https://polyhaven.com/a/old_drill_press | Harsh Vardhan Singh | 작업대 위 탁상 드릴 |
| Steel Frame Shelves 01 | https://polyhaven.com/a/steel_frame_shelves_01 | James Ray Cock | 작업실 키 큰 선반 (`w_shelf`, 두 개 나란히) |
| Cardboard Box 01 | https://polyhaven.com/a/cardboard_box_01 | Rahul Chaudhary | 작업실 선반 위, 창고 상자 더미·통 더미 |
| Wooden Crate 01 | https://polyhaven.com/a/wooden_crate_01 | James Ray Cock | 작업실 선반 위, 창고 통 더미 위 |
| Wooden Crate 02 | https://polyhaven.com/a/wooden_crate_02 | James Ray Cock, Jurita Burger | 창고 상자 더미 (`s_boxes`), 메모 놓인 나무 상자 (`s_crate_note`, 확대 그림 `obj_s_crate_note`) |
| Wooden Table 03 | https://polyhaven.com/a/WoodenTable_03 | Gabriel Radić | 금고 방 책상 (`v_desk`) |
| Wooden Barrels 01 | https://polyhaven.com/a/wooden_barrels_01 | James Ray Cock | 창고 통 더미 (`s_barrels`, 통 두 개만) |

### 텍스처

| 에셋 | 주소 | 만든 사람 | 쓴 곳 |
|---|---|---|---|
| Herringbone Parquet | https://polyhaven.com/a/herringbone_parquet | Jenelle van Heerden, Sergej Majboroda | 복도 바닥 |
| Plastered Wall 04 | https://polyhaven.com/a/plastered_wall_04 | Rob Tuytel | 복도 벽, 작업실 벽 (회색으로), 금고 방 벽과 기둥, 확대 그림 뒤 벽 (복도·작업실·금고 방) |
| Grey Plaster 02 | https://polyhaven.com/a/grey_plaster_02 | Rob Tuytel | 벽 윗면 마감, 금고 방 기둥 받침·머리 |
| Dark Wood | https://polyhaven.com/a/dark_wood | Dario Barresi, Dimitrios Savva, Rico Cilliers | 벽 아래 판자, 문틀, 직접 지은 나무 물건 |
| Metal Plate 02 | https://polyhaven.com/a/metal_plate_02 | Rob Tuytel | 직접 지은 금속 물건 (무전기 다이얼, 작은 금고, 선반 기계, 괘종시계 명판 나사 등) |
| Concrete Floor Worn 001 | https://polyhaven.com/a/concrete_floor_worn_001 | Dimitrios Savva, Rico Cilliers | 작업실 바닥 |
| Garage Floor | https://polyhaven.com/a/garage_floor | Jenelle van Heerden | 창고 바닥, 확대 그림 `obj_s_crate_note` 바닥 |
| Painted Brick | https://polyhaven.com/a/painted_brick | Amal Kumar | 창고 벽 (바랜 회갈색으로), 확대 그림 `obj_s_calendar` 벽 |
| Marble 01 | https://polyhaven.com/a/marble_01 | Rob Tuytel | 금고 방 바닥 |

방 4개(카메라 B) 모두 이 표의 에셋으로 렌더했습니다 (12/05). 조사 확대 그림 8장도 맵과 같은 모델·재질로 다시 렌더했습니다 (#45, 12/05). 에셋을 더 쓰면 이 표에 더합니다.

## MakeHuman (CC0) — 리깅 캐릭터 (#40)

http://www.makehumancommunity.org: MakeHuman 기본 에셋(`makehuman_system_assets_cc0`)은 Creative Commons Zero (CC0)입니다.
캐릭터는 블렌더 확장 **MPFB2** (MakeHuman Plugin For Blender, v2.0.18, 코드는 GPLv3, https://extensions.blender.org/add-ons/mpfb/)로 지었습니다.
MPFB2는 도구로만 쓰고 저장소에 넣지 않습니다. 받기: `py tools/fetch_mpfb.py` (받는 곳 `../UOS_assets/mpfb`).
렌더한 스프라이트(`spr_player*`, `spr_guard*`)와 `art/blender/characters.blend`(메시·리그, 텍스처는 저장소 밖을 가리킴)를 커밋합니다.

| 에셋 (기본 에셋 팩 안) | 쓴 곳 |
|---|---|
| 기본 몸(base mesh), 기본 리그 `default` | 도둑, 경비원 |
| 피부 `young_asian_female`, `middleage_caucasian_male` | 도둑, 경비원 |
| 머리카락 `bob02`, `short02` / 눈썹 `eyebrow001`, `eyebrow002` / 눈 `low-poly` | 도둑, 경비원 |
| 옷 `male_casualsuit02` (윗옷은 남색, 바지는 검정으로 칠함) | 도둑 |
| 옷 `male_casualsuit06` (윗옷은 회색, 바지는 짙은 회색으로 칠함) | 경비원 |
| 신발 `shoes06`, `shoes03` | 도둑, 경비원 |

후드·배낭·정모·벨트·주머니·손전등은 직접 지었습니다 (`build_characters.py`).

## 인트로·타이틀 그림 (12/06, 맥)

`render/ui_intro_1~6.png`, `render/ui_title_bg.png`는 Dreamina **Seedream 5.5**(사용자 계정)로 만들었습니다. 참고 그림은 데스크탑의 블렌더 연출 렌더(#62, #63)와 Dreamina 캔버스의 캐릭터 턴어라운드(C1 도둑, C4 경비원)입니다. 2:3로 받아 5:8로 가운데를 잘라 1080×1728로 줄였습니다.
`render/ui_intro_7.png`는 인트로 영상의 금고가 열리는 장면(Seedance 2.0 Fast)에서 뽑은 한 장면입니다. 영상은 [app/media/CREDITS.md](../app/media/CREDITS.md).
