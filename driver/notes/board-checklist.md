# 보드 확인 체크리스트 (수정 드라이버, U1~U7)

보드가 생기면 맥에서 `sh driver/scripts/board-test.sh` 한 번으로 대부분 기록됩니다
(결과: `driver/notes/board-test-<날짜>.txt`). 각 항목 옆 "기록 위치"는 그 파일의 절 번호입니다.
**0절(설치 전)은 설치하면 다시 볼 수 없으니** 첫 실행 때 꼭 남깁니다.

## A. 원본 드라이버 (설치 전, 0절)

- [ ] **원본이 모듈인가 내장인가** — `cat /proc/modules`에 perivib·interrupt·segment·piezo·step 계열 모듈이 있는가.
      없는데 `/proc/misc`나 `/proc/devices`에 `sm9s5422_*`가 있으면 내장 → 장치 이름을 `silentdial_*`로 바꿔야 함 (U1 결론 뒤집힘).
- [ ] **원본 모듈 이름** — 0절 lsmod. 설치 스크립트의 rmmod 키워드(perivib|vib, interrupt|switch, segment|fnd, piezo|buzzer, step|motor)에 걸리는 이름인가.
- [ ] **원본 major/minor** — 0절 `/proc/misc`(misc면 major 10) / `/proc/devices`, `ls -l /dev/sm9s5422_*`. misc가 아니면 노드가 init 스크립트의 mknod로 만들어졌을 수 있음 → 설치 스크립트가 major:minor 불일치 노드를 다시 만드는지 2절에서 확인.
- [ ] **원본 .ko 위치와 적재 방법** — 0절 `ls /system/lib/modules ...`, init*.rc의 insmod 줄. (재부팅으로 원본이 돌아오는지 판단 근거)
- [ ] **원본 PWM2 점유** — 0절 `/sys/kernel/debug/pwm` (debugfs가 있으면). 원본 piezo가 pwm-2를 잡고 있는지.

## B. 설치 (1·2절)

- [ ] `SILENTDIAL_READY`가 찍혔는가.
- [ ] **rmmod 키워드가 잡은 모듈** — 1절 `rmmod ... (matches ...)` 줄. 원본 주변장치 드라이버만 잡았는가 (무관한 모듈을 내렸으면 키워드 수정).
- [ ] 2절: 노드 5개가 `crw-rw-rw-`, major 10, `/sys/module/sm9s5422_*/version` = 2.0.
- [ ] 2절 `/sys/kernel/debug/pwm`에 pwm-2가 `sm9s5422_piezo`로 잡혔는가 (PWM2 점유가 우리로 넘어왔는지).
- [ ] 2절 debugfs gpio: GPB0[0..4], GPX0[3..5], GPX1[6..7], GPG1, GPE0가 우리 라벨로 잡혔는가.
- [ ] insmod 실패 시 `dmesg | tail` (4절): `gpio_request ... failed: -16` = 아직 누가 핀을 잡고 있음, `pwm_request(2) failed: -16` = 원본 piezo가 남아 있음.

## C. 모듈별 (3절)

### perivib
- [ ] test_perivib PASSED, PATTERN ioctl이 바로 반환 (수십 us).
- [ ] 40% / 70% 세기 구분, 10ms 틱 느껴짐, 패턴 3번 뒤 30%로 복귀.
- [ ] legacy write 1회 시간이 수십 us 이하 (기존 2.6~4ms → printk 제거 확인).
- [ ] 10kHz PWM 중 CPU 사용률 (3절 top). 설계 예상: 코어 1개의 4~10%.

### interrupt
- [ ] **버튼 레벨 읽기** — 버튼마다 pressed/release가 번갈아 나옴. 눌림만 계속 나오거나 아무것도 안 나오면 EINT 모드에서 `gpio_get_value()`가 레벨을 못 읽는 것 → 드라이버 수정 필요 (상태 토글 방식 등).
- [ ] 이름 ↔ 위치 (id 1 Center, 2 Up, 3 Right, 4 Down, 5 Left).
- [ ] 1초 길게 누름의 held ≈ 1000ms (뗌 이벤트·시각 정상).
- [ ] queue test: 읽지 않는 동안 누른 것이 한 번에 여러 개 나옴 (최대 16).
- [ ] latency 값이 작음 (이벤트 시각이 CLOCK_MONOTONIC과 같은 시계인지 — 값이 수 ms 이내면 OK).
- [ ] 빠른 연타에서 이벤트가 빠지거나 '눌린 채'로 남지 않음.

### segment
- [ ] 012345 / 6789AB / E00032 / 210437 / 초시계가 올바른 자리에 표시.
- [ ] **밝기·깜빡임·잔상** — 2ms 순환(약 83Hz). 어두우면 `SCAN_NS`↑, 깜빡이면↓, 옆 자리 잔상이면 자리 전환 사이 공백 필요.
- [ ] write가 바로 반환 (수십 us) — 앱이 10ms 기준으로 수정 드라이버를 판별함.
- [ ] **CPU 사용률** (3절 top, 초당 500회 hrtimer).
- [ ] close 뒤 꺼짐.

### piezo
- [ ] **음높이** — 0절(원본)과 3절(수정)의 기준음 6개 비교. 수정판은 0=C4 261.63Hz … 23=B5 987.77Hz 평균율.
- [ ] TONE ms=0 → 0 (앱의 수정 드라이버 판별), note 24 → EINVAL.
- [ ] 30ms 틱이 짧게 들림, 새 소리가 앞 소리를 바꾸고 앞 소리의 타이머가 새 소리를 일찍 끄지 않음 (C4 50ms → G4 100ms → 조용).
- [ ] legacy write ≈ 500ms 블록, 반환 4.

### step
- [ ] +25 / −25로 반 바퀴 갔다가 제자리, ioctl 바로 반환.
- [ ] STOP 즉시 멈춤.
- [ ] 끝난 뒤 코일 꺼짐 (모터가 손으로 쉽게 돌고 뜨겁지 않음) — "0이 켜짐" 가정 확인. 반대로 동작하면 `COIL_ON/OFF` 뒤집기.
- [ ] legacy write 8스텝 정상.

## D. 마무리

- [ ] 4절 dmesg에 경고·oops 없음.
- [ ] `sh driver/scripts/uninstall.sh` 후 재부팅하면 원본 드라이버가 돌아오는가 (A의 적재 방법과 맞는지).
- [ ] 결과 파일을 utm-7d에 알려 주면 실패 항목을 드라이버에 반영.
