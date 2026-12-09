# 인트로 영상

| 파일 | 내용 | 만든 방법 |
|---|---|---|
| `intro.mp4` | 인트로 컷신 (720×1280, 30fps, H.264 main, AAC, 약 44초) | Dreamina (사용자 계정): Seedance 2.0 Fast로 장면별 10초 영상 6개 + 금고가 열리는 장면 1개를 만들고, 맥에서 ffmpeg로 필요한 부분만 잘라 겹쳐 이음 (12/06) |

- 장면마다 처음 그림은 Dreamina Seedream 5.5로 만든 그림(`art/render/ui_intro_1~7.png`, `ui_title_bg.png`)이고, 그 그림은 데스크탑의 블렌더 연출 렌더(#62, #63)와 캐릭터 턴어라운드(C1 도둑, C4 경비원)를 참고로 했습니다.
- 자막은 영상에 넣지 않았습니다 (앱이 장면마다 그림, `core/IntroScript.java`). 영상에 모델이 지어낸 가짜 워터마크 글씨가 있던 곳(2·3·5번 장면 아래)은 ffmpeg `delogo`로 지웠습니다.
- 장면 시작 시각(ms): 0, 5800, 13000, 17600, 22400, 29200, 37300 → `IntroScript`와 같아야 합니다. 영상을 다시 자르면 둘 다 고칩니다.
- `build.sh`가 `assets/video/`로 압축 없이 넣습니다 (`aapt -0 mp4`, MediaPlayer가 AssetFileDescriptor로 엶).
- **12/09 수집가(악역) 컷 추가**: 장부 장면 뒤(17.6초)에 6초 컷을 끼움. Dreamina Seedream 5.5 그림(`art/render/ui_intro_8.png`) + Seedance 2.0 Fast 영상, 데스크탑에서 Blender로 다시 이음 (`tools/make_ending_video.py`). 앞뒤 장면과 0.5초씩 겹쳐 녹아들게 이음 (원본 0~17.6초 + 수집가 6초 + 원본 18.3초~끝, 명령: `out.mp4 "orig|17.6" "collector|6||0.5" "orig||18.3|0.5"`). 지금 파일은 약 48.2초, H.264 **high** (원래 main), 장면 시작 시각(ms): 0, 5800, 13000, 17350(수집가), 22850, 26700, 33500, 41600.

# 엔딩 영상

| 파일 | 내용 | 만든 방법 |
|---|---|---|
| `ending.mp4` | 엔딩 컷 5개를 이은 것 (720×1280, 30fps, H.264 high, AAC, 27초) | Dreamina (사용자 계정): Seedance 2.0 Fast로 컷마다 5~6초 영상(원본 60fps)을 만들고, 데스크탑에서 Blender로 30fps에 맞춰 이음 (`tools/make_ending_video.py`, 12/08) |

- 컷마다 처음 그림은 Dreamina Seedream 5.5로 만든 그림(`art/render/ui_end_1~5.png`)이고, 인트로 그림(`ui_intro_1·3·5·6`)을 참고로 넣어 주인공·경비원·금고 모습을 맞췄습니다.
- 컷 시작 시각(ms)과 길이: 탈출 0 / 5000, 새벽 편지 5000 / 6000, 떠나는 뒷모습 11000 / 6000, 붙잡힘 17000 / 5000, 시간 초과 22000 / 5000 → `core/EndingScript.java`와 같아야 합니다. 성공은 앞의 세 컷, 붙잡힘·시간 초과는 각각 한 컷만 씁니다.
- 자막·편지 글은 영상에 없습니다 (앱이 그림). 소리는 Seedance가 컷마다 같이 만든 효과음 그대로입니다.
- **프로파일이 high입니다** (Blender는 프로파일을 고를 수 없음). 인트로는 main이라, 보드(Android 4.4)에서 재생이 안 되면 ffmpeg로 `-profile:v main`으로 다시 인코딩합니다. 영상을 못 틀면 앱은 `ui_end_*` 그림으로 대신합니다.
