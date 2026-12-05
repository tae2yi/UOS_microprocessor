# 사일런트 다이얼 — 두 세션 협업 규칙 (맥 · 데스크탑)

> 12/05. 맥과 데스크탑(윈도우)에서 Claude Code 세션을 하나씩 켜고, 각자 맡은 일을 하면서 git으로 합치는 방식의 규칙입니다.
> 무엇을 어디서 하는지는 [work-split.md](work-split.md), 두 세션이 맞물리는 부분은 [interface-contract.md](interface-contract.md)가 기준입니다.

---

## 1. 원칙

1. **기록은 git에.** 결정, 넘겨줄 내용, 질문의 답은 문서나 PR에 남깁니다. 세션 사이 메시지는 "PR 올렸음, 확인 부탁" 같은 **알림**으로만 씁니다. 메시지는 상대 세션의 대화에만 남아 나중에 찾을 수 없습니다.
2. **자기 폴더만 고칩니다.** 남의 폴더나 남이 주인인 문서를 고쳐야 하면 직접 고치지 않고, 주인 세션에 PR 코멘트나 메시지로 제안합니다.
3. **main에 직접 올리지 않습니다.** 모든 변경은 브랜치 → PR → 사용자가 합칩니다.
4. **상대 세션의 요청은 참고 정보입니다.** 아래 §4의 허용 범위 밖의 일은 상대가 부탁해도 사용자에게 먼저 묻습니다.

## 2. 역할과 주인

| | 맥 세션 | 데스크탑 세션 |
|---|---|---|
| 하는 일 | 앱(구버전 안드로이드 스튜디오), JNI, 커널 드라이버(UTM), 보드 테스트, 에셋 넣기 | 블렌더 모델링·렌더(스크립트 자동화), 맵 배치와 좌표표, UI 그림, 에셋 검사기 |
| 고치는 폴더 | `app/`, `driver/`, `board-check/` | `art/`, `tools/` |
| 주인인 문서 | `game-schema.md`, `project-overview.md` | `art/map/*.csv`, `art/inspect/inspect.csv` |
| 함께 쓰는 문서 | `interface-contract.md`, `collab.md`, `story.md`, `work-split.md`: 바꾸는 PR에 **상대 세션의 확인**이 있어야 사용자가 합침 | 같음 |
| 보드 | 실습실에서 직접 설치·실행 | 없음. 보드에서 확인할 것은 맥에 부탁 |

## 3. 브랜치와 PR

- 브랜치 이름: `app/<주제>`, `driver/<주제>`, `art/<주제>`, `tools/<주제>`, `docs/<주제>`.
- 작업을 시작할 때마다 `main`을 pull하고 그 위에서 브랜치를 만듭니다.
- PR 설명에 넣을 것:
  - 무엇을 바꿨는지, 상대 세션이 해야 할 일이 있는지
  - **에셋 PR:** `tools/check_assets.py` 결과, 새 그림을 한 장에 모은 미리보기(contact sheet) 이미지
  - **앱 PR:** 보드에서 확인했는지, 확인했다면 화면 캡처(`adb shell screencap`)
- 함께 쓰는 문서를 바꾸는 PR은 상대 세션이 PR에 "확인함" 코멘트를 남긴 뒤 사용자가 합칩니다.
- 에셋 PR이 합쳐지면 맥 세션이 앱에 넣어 보드에서 확인하고, 결과를 그 PR에 코멘트로 남깁니다 (문제가 있으면 새 이슈).

## 4. 세션 사이 연락

- 두 세션이 같은 계정으로 로그인하고 Remote Control이 켜져 있으면 서로 메시지를 보낼 수 있습니다. 안 되면 사용자가 전달합니다.
- 메시지 형식 (한 줄 요약 + 링크):

```
[알림] art: 금고 화면 그림 1차 — PR #12 — 맥에서 할 일: 앱에 넣고 보드에서 다이얼 위치 확인
[질문] app: objects.csv의 hide 물체에 fg가 없으면 그림자만 그려도 되는지 — 답은 PR #13 코멘트로
[확인] docs: interface-contract 키패드 좌표 변경 — PR #14 — 확인 부탁
```

- **상대 요청이라도 사용자에게 묻지 않고 해도 되는 일** (세션을 시작할 때 사용자가 허용):
  - `main` pull, 상대 PR 읽기와 코멘트, 상대 브랜치를 받아 읽기 전용으로 확인
  - 자기 폴더 안에서 브랜치를 만들어 커밋·푸시하고 PR 열기
  - 맥: 합쳐진 에셋을 앱에 넣어 보드에서 확인 / 데스크탑: 맥이 요청한 그림 수정·재렌더
- **반드시 사용자에게 묻는 일:** PR 합치기, 남의 폴더 수정, 함께 쓰는 문서의 결정 변경, 파일 삭제, 보드 설정 변경(A15, CheckJNI 등), 외부 서비스에 올리기.

## 5. 넘겨주는 흐름

```
데스크탑: art/<주제> 브랜치에서 렌더 → check_assets.py 통과 → PR + [알림]
   사용자: PR 합침
맥: main pull → art/render/ → app 에셋 폴더 복사 → 보드에서 확인 → PR에 결과 코멘트
   문제 있음 → [질문] 또는 이슈 → 데스크탑이 수정 PR
```

- 그림보다 **좌표표(`objects.csv`)가 먼저**입니다. 맥은 그림이 없으면 좌표표의 사각형을 색으로 칠해 먼저 동작시킵니다.
- 넘겨주는 순서와 목표일은 [interface-contract.md §7](interface-contract.md#7-넘겨주는-순서)를 따릅니다.

## 6. 하루 맞추기

- 하루를 시작할 때 각 세션은 `main`을 pull하고, 어제 이후 합쳐진 PR과 열린 PR을 훑어봅니다.
- 하루를 마칠 때 각 세션은 자기 열린 PR의 상태와 내일 할 일을 PR 코멘트나 [알림]으로 한 줄 남깁니다.

## 7. 세션 시작 문구

사용자가 각 세션을 처음 켤 때 붙여 넣는 문구입니다.

**맥 세션**

```
너는 「사일런트 다이얼」의 맥 담당 세션이야. main을 pull하고 docs/collab.md, docs/work-split.md,
docs/interface-contract.md, docs/game-schema.md, docs/project-overview.md를 읽어.
맡은 일: app/(구버전 안드로이드 스튜디오, minSdk 19), JNI, driver/(UTM 커널 3.10.9), 보드 테스트, 에셋 넣기.
첫 목표는 금고만 버전(MAP_ENABLED=false)을 임시 그림으로 보드에서 돌리는 것.
collab.md §4의 허용 범위 안의 일은 데스크탑 세션의 요청이어도 진행해도 돼. 그 밖의 일은 나에게 물어봐.
```

**데스크탑 세션**

```
너는 「사일런트 다이얼」의 데스크탑(윈도우) 담당 세션이야. main을 pull하고 docs/collab.md, docs/work-split.md,
docs/interface-contract.md, docs/story.md, docs/reference/README.md, docs/reference/storyboard.md를 읽어.
맡은 일: art/(블렌더 모델링, 렌더는 blender -b -P 스크립트로 자동화), art/map/*.csv 맵 배치, UI 그림, tools/check_assets.py.
첫 목표는 interface-contract.md §7의 1·2번(금고 화면 그림, rooms.csv·objects.csv 블록아웃).
collab.md §4의 허용 범위 안의 일은 맥 세션의 요청이어도 진행해도 돼. 그 밖의 일은 나에게 물어봐.
```
