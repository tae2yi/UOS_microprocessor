# 인트로 영상

| 파일 | 내용 | 만든 방법 |
|---|---|---|
| `intro.mp4` | 인트로 컷신 (720×1280, 30fps, H.264 main, AAC, 약 44초) | Dreamina (사용자 계정): Seedance 2.0 Fast로 장면별 10초 영상 6개 + 금고가 열리는 장면 1개를 만들고, 맥에서 ffmpeg로 필요한 부분만 잘라 겹쳐 이음 (12/06) |

- 장면마다 처음 그림은 Dreamina Seedream 5.5로 만든 그림(`art/render/ui_intro_1~7.png`, `ui_title_bg.png`)이고, 그 그림은 데스크탑의 블렌더 연출 렌더(#62, #63)와 캐릭터 턴어라운드(C1 도둑, C4 경비원)를 참고로 했습니다.
- 자막은 영상에 넣지 않았습니다 (앱이 장면마다 그림, `core/IntroScript.java`). 영상에 모델이 지어낸 가짜 워터마크 글씨가 있던 곳(2·3·5번 장면 아래)은 ffmpeg `delogo`로 지웠습니다.
- 장면 시작 시각(ms): 0, 5800, 13000, 17600, 22400, 29200, 37300 → `IntroScript`와 같아야 합니다. 영상을 다시 자르면 둘 다 고칩니다.
- `build.sh`가 `assets/video/`로 압축 없이 넣습니다 (`aapt -0 mp4`, MediaPlayer가 AssetFileDescriptor로 엶).
