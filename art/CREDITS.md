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
| Side Table 01 | https://polyhaven.com/a/side_table_01 | James Ray Cock | 복도 화분 탁자 (`c_plant2`), 금고 방 촛대 탁자 (`v_side`) |
| Potted Plant 01 | https://polyhaven.com/a/potted_plant_01 | Rico Cilliers | 복도 구석 화분 (`c_plant`) |
| Potted Plant 02 | https://polyhaven.com/a/potted_plant_02 | Rico Cilliers | 복도 작은 탁자 위 화분 (`c_plant2`) |
| Painted Wooden Chair 01 | https://polyhaven.com/a/painted_wooden_chair_01 | Kuutti Siitonen | 복도 경비원 의자 (`c_chair`) |
| Hanging Picture Frame 01 | https://polyhaven.com/a/hanging_picture_frame_01 | James Ray Cock | 복도 뒤쪽·왼쪽 벽, 금고 방 왼쪽 벽 액자 |
| Hanging Picture Frame 02 | https://polyhaven.com/a/hanging_picture_frame_02 | James Ray Cock | 복도 왼쪽 벽, 금고 방 뒤쪽 벽 액자 |
| Fancy Picture Frame 02 | https://polyhaven.com/a/fancy_picture_frame_02 | Rico Cilliers, Rob Tuytel | 복도 왼쪽 벽 액자 |
| Ornate Mirror 01 | https://polyhaven.com/a/ornate_mirror_01 | James Ray Cock | 복도·금고 방 왼쪽 벽 거울 |
| Fire Alarm | https://polyhaven.com/a/fire_alarm | Slinc | 복도·창고 왼쪽 벽 화재 경보기 |
| Ceramic Vase 01 | https://polyhaven.com/a/ceramic_vase_01 | James Ray Cock | 복도 장식장 위 꽃병 |
| Brass Vase 01 | https://polyhaven.com/a/brass_vase_01 | Rico Cilliers | 복도 사진 탁자 위, 금고 방 서랍장 위 |
| Hanging Industrial Lamp | https://polyhaven.com/a/hanging_industrial_lamp | Kuutti Siitonen | 작업대 위 켜 둔 작업등 |
| Wall Clock | https://polyhaven.com/a/wall_clock | PierreB3D | 작업실 뒤쪽 벽 시계 |
| Handsaw Wood | https://polyhaven.com/a/handsaw_wood | Konrad Szałankiewicz | 작업실 공구판의 톱 |
| Cross Pein Hammer | https://polyhaven.com/a/cross_pein_hammer | Tics | 작업실 공구판의 망치 |
| Pipe Wrench | https://polyhaven.com/a/pipe_wrench | Will Evarts | 작업실 공구판, 공구 수레 위 |
| Dartboard | https://polyhaven.com/a/dartboard | Satyaki Mandal | 작업실 왼쪽 벽 다트판 |
| Power Box 01 | https://polyhaven.com/a/power_box_01 | Rico Cilliers, Yann Kervran | 작업실 뒤쪽 벽 분전함 |
| Metal Stool 01 | https://polyhaven.com/a/metal_stool_01 | Ulan Cabanilla | 작업대 옆 의자 (`w_stool`) |
| Metal Trash Can | https://polyhaven.com/a/metal_trash_can | GurJas Studios | 작업실 구석 쓰레기통 (`w_bin`, 녹슨 것) |
| Wooden Broom | https://polyhaven.com/a/wooden_broom | Balen | 쓰레기통 옆 빗자루 (`w_bin`) |
| Tool Cart | https://polyhaven.com/a/tool_cart | Savva Zakharov | 작업실 공구 수레 (`w_cart`) |
| Metal Jerrycan | https://polyhaven.com/a/metal_jerrycan | Sean Buckley | 공구 수레 위, 공구함 위 기름통 |
| Propane Tank | https://polyhaven.com/a/propane_tank | Slinc | 작업실 구석 판자 더미 옆 (`w_stock`) |
| Wooden Military Crate | https://polyhaven.com/a/wooden_military_crate | Prabhjinder Singh | 작업실 공구판 아래 부품 상자 (`w_parts`), 창고 군용 상자 더미 (`s_crates2`) |
| Worn Metal Rack | https://polyhaven.com/a/worn_metal_rack | Luca B | 창고 뒤쪽 벽 철제 선반 (`s_rack`) |
| Cement Bag | https://polyhaven.com/a/cement_bag | PierreB3D | 창고 포대 더미 (`s_sacks`) |
| Wooden Ladder | https://polyhaven.com/a/wooden_ladder | Miroslav Turura | 창고 사다리 (`s_junk`) |
| Old Tyre | https://polyhaven.com/a/old_tyre | MP | 창고 타이어 더미 (`s_junk`) |
| Trashbag | https://polyhaven.com/a/trashbag | Benny Weimer | 창고 쓰레기 봉투 (`s_bags`) |
| Utility Box 01 | https://polyhaven.com/a/utility_box_01 | James Ray Cock | 창고 뒤쪽 벽 배전함 |
| Korean Fire Extinguisher 01 | https://polyhaven.com/a/korean_fire_extinguisher_01 | UM JOORIN | 창고 뒤쪽 벽 소화기 |
| Drawer Cabinet | https://polyhaven.com/a/drawer_cabinet | Ulan Cabanilla | 금고 방 서류 서랍장 (`v_drawers`) |
| Book Encyclopedia Set 01 | https://polyhaven.com/a/book_encyclopedia_set_01 | John Malcolm | 금고 방 책상·서랍장 위 책 |
| Marble Bust 01 | https://polyhaven.com/a/marble_bust_01 | Rico Cilliers | 금고 방 받침대 위 흉상 (`v_bust`) |
| Brass Candleholders | https://polyhaven.com/a/brass_candleholders | Tina | 금고 방 촛대 탁자 (`v_side`) |
| Arm Chair 01 | https://polyhaven.com/a/ArmChair_01 | Kirill Sannikov | 금고 방 안락의자 (`v_chair`) |
| Vintage Suitcase | https://polyhaven.com/a/vintage_suitcase | Maximilian Schuster | 금고 방 여행 가방 더미 (`v_cases`) |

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
| Old Wood Floor | https://polyhaven.com/a/old_wood_floor | Guillaume Monsergent | 작업실 바닥 (12/06, 콘크리트에서 바꿈), 복도 문 너머로 보이는 작업실 바닥 |
| Decrepit Wallpaper | https://polyhaven.com/a/decrepit_wallpaper | Rob Tuytel | 금고 방 벽 (바랜 녹색 벽지) |
| Wooden Panels | https://polyhaven.com/a/wooden_panels | Dimitrios Savva | 열어 둔 문짝, 창 아래 판 |
| Dirty Carpet | https://polyhaven.com/a/dirty_carpet | Rohit Seervi | 복도·금고 방 양탄자, 작업대 밑 깔개, 복도 커튼 (굴곡·거칠기만 쓰고 색은 직접 칠함) |
| Rusty Metal 02 | https://polyhaven.com/a/rusty_metal_02 | Rob Tuytel | 작업실·창고의 가는 녹슨 배관 |
| Green Metal Rust | https://polyhaven.com/a/green_metal_rust | Rob Tuytel | 작업실·창고 배관, 선반 기계의 초록 칠 |

방 4개(카메라 B) 모두 이 표의 에셋으로 렌더했습니다 (12/05). 조사 확대 그림 8장도 맵과 같은 모델·재질로 다시 렌더했습니다 (#45, 12/05). 에셋을 더 쓰면 이 표에 더합니다.

12/06 인게임 그래픽 업그레이드: 방 4개의 색·노멀·깊이 그림을 소품을 더해 다시 렌더하고, 밤 분위기 층 `bg_room_<방>_a.png`를 같은 장면에서 새로 렌더했습니다. 위 표의 Side Table 01 아래 모델 37개와 Old Wood Floor 아래 텍스처 6개가 이때 더한 것입니다 (모두 Poly Haven CC0, 1K). 창·창틀·커튼·벽등·배관·양탄자·문짝·옷걸이·가스통·바닥 표시선 같은 나머지 소품과 밤 조명(달빛, 벽등, 문으로 새는 빛)은 `build_rooms.py`가 직접 지은 것입니다.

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

실시간 3D 모델(`art/model/player.sdm|png`, `guard.sdm|png`, 12/06)은 위와 같은 캐릭터를 줄여 구운 것이라 새 외부 에셋이 없습니다. 동작은 직접 만들었습니다 (`art/blender/scripts/model_anim.py`, 모션 캡처·외부 애니메이션 없음). `art/blender/models.blend`에는 MakeHuman 피부·옷 텍스처(CC0)를 구운 아틀라스가 들어 있습니다.

## 인트로·타이틀 그림 (12/06, 맥)

`render/ui_intro_1~6.png`, `render/ui_title_bg.png`는 Dreamina **Seedream 5.5**(사용자 계정)로 만들었습니다. 참고 그림은 데스크탑의 블렌더 연출 렌더(#62, #63)와 Dreamina 캔버스의 캐릭터 턴어라운드(C1 도둑, C4 경비원)입니다. 2:3로 받아 5:8로 가운데를 잘라 1080×1728로 줄였습니다.
`render/ui_intro_7.png`는 인트로 영상의 금고가 열리는 장면(Seedance 2.0 Fast)에서 뽑은 한 장면입니다. 영상은 [app/media/CREDITS.md](../app/media/CREDITS.md).

## 금고 화면 (`safe_*`, 12/06 다시 만듦)

외부 모델·텍스처를 쓰지 않았습니다. 모델과 재질은 모두 `art/blender/scripts/build_safe.py` 가 코드로 만듭니다 (절차적 재질).
다이얼 눈금 숫자만 Windows 에 들어 있는 글꼴 Bahnschrift 로 렌더했습니다 (글꼴 파일은 저장소에 넣지 않음. 없으면 블렌더 기본 글꼴).

메인 금고 1인칭 3D 장면(`art/model/safe_main.sds`, `safe_main.png`, `safe_main_m.png`, 12/08) 역시 외부 모델·텍스처 없이 `art/blender/scripts/build_safe3d.py` 가 코드로 생성·굽기합니다 (`build_safe.py` 의 절차적 재질과 Bahnschrift 눈금 글꼴 재사용).
