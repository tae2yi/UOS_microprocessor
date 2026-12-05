# driver — 수정 커널 드라이버 (보드 커널 3.10.9)

인터페이스는 [docs/game-schema.md §7](../docs/game-schema.md#7-커널-인터페이스-ioctl--read-형식)과 공통 헤더 [include/silentdial_ioctl.h](include/silentdial_ioctl.h)가 기준입니다.
UTM 리눅스 VM(silent-dial-utm 세션)에서 작성·빌드했고, 맥 세션이 저장소로 옮겼습니다.

| 모듈 | 바뀐 점 | 형식 |
|---|---|---|
| `perivib` | hrtimer 소프트웨어 PWM(기본 10kHz), 패턴 ioctl, write의 printk 제거 | §7.1 |
| `interrupt` | 눌림·뗌, 커널 시각, 링버퍼 16, 20ms 디바운싱, poll | §7.2 |
| `segment` | 커널 hrtimer로 6자리 순환 표시, write는 값만 갱신 | §7.3.1 |
| `piezo` | 소리 길이 ioctl (하드웨어 PWM2, platform driver) | §7.3.2 |
| `step` | N스텝 이동 ioctl, 커널 타이머 구동 | §7.3 |

모두 기존 장치 이름(`/dev/sm9s5422_*`) 그대로, misc 장치(major 10)로 만듭니다. 기존 write 동작은 유지해서 기존 앱도 그대로 돕니다.
조사 결과와 형식 정리는 [notes/driver-survey.md](notes/driver-survey.md), [notes/driver-formats.md](notes/driver-formats.md).

## 빌드 (UTM)

```bash
sh driver/scripts/build-utm.sh            # 공유 폴더에서. 다섯 모듈 → 각 폴더에 .ko, build.log, SHA256SUMS
```

`.ko`는 UTM에서만 만들 수 있어서 저장소에 같이 올립니다. 경고 수는 `build.log` 끝에 있습니다 (컴파일러 경고 0, `Module.symvers` 없음 환경 경고 1은 커널 전체를 빌드하지 않아서 항상 나옴).

## 보드 (맥, adb)

```bash
sh driver/scripts/build-tests-mac.sh      # 시험 프로그램 5개를 NDK r25로 (git에는 안 올림)
sh driver/scripts/board-test.sh           # 원본 상태 기록 → 설치 → 모듈별 시험 → driver/notes/board-test-<날짜>.txt
sh driver/scripts/install.sh              # 설치만 (원본 rmmod → insmod → 노드 권한)
sh driver/scripts/uninstall.sh            # 우리 모듈만 내림. 원본 복구는 재부팅
```

처음 보드에 올릴 때 확인할 것은 [notes/board-checklist.md](notes/board-checklist.md)에 있습니다.
특히 원본 드라이버가 모듈이 아니라 커널 내장이면 같은 이름으로 바꿀 수 없어서 새 이름이 필요합니다 (`board-test.sh`가 멈추고 알려 줌).
