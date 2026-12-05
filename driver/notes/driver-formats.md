# 수정 드라이버 입출력 형식 (utm-7d, 2026-12-05)

공통: 모두 misc 장치(major 10, minor 동적), 기존 이름 `/dev/sm9s5422_*`. ioctl 인자는 `_IOW` 관례대로 **포인터**.
어느 모듈도 평소 동작에서 printk 하지 않음 (insmod 실패 때만 pr_err).

## perivib `/dev/sm9s5422_perivib`
- `VIB_IOC_SET_DUTY` (&u8 0..100): 진행 중인 패턴을 취소하고 바로 적용. 0/100은 핀 고정, 그 사이는 hrtimer PWM.
- `VIB_IOC_SET_FREQ` (&u32 주기 us 50..100000, 기본 100): 다음 PWM 구간부터 적용.
- `VIB_IOC_PATTERN` (&struct vib_pattern): on_ms 0 또는 duty > 100 이면 -EINVAL. 끝나면 마지막 SET_DUTY 세기로.
- `VIB_IOC_STOP`: 패턴·PWM 정지, 세기 0.
- `write`: 첫 바이트 1 또는 '1' → 세기 100, 그 밖 → 0. 반환 length.

## interrupt `/dev/sm9s5422_interrupt`
- `read`: `struct btn_event` 12바이트 단위로 1개 이상. 블록 / O_NONBLOCK이면 -EAGAIN / length < 12면 -EINVAL. `poll` POLLIN.
- id 1 Center, 2 Up, 3 Right, 4 Down, 5 Left. 시각 = CLOCK_MONOTONIC.
- 큐 16개, 넘치면 가장 오래된 것부터 버림. 첫 open 때 큐 비움. 디바운싱 20ms (끝에서 핀 다시 확인).

## segment `/dev/sm9s5422_segment`
- `write`: 6바이트 이진 코드, 왼쪽 자리부터 (week4/week10과 같음, ASCII 아님). 바로 반환, 반환 length.
  length < 6 → -EINVAL, 6 넘으면 앞 6바이트만 사용.
- 코드: 0..9 숫자, 10..15 = week10 표의 A, (11은 모든 획 `8.`), C, D(`0.`), E, F 비슷한 패턴, 16 이상 `8.`.
  빈칸 코드는 없음 (기존과 같음).
- 첫 write부터 2ms마다 자리 순환(한 바퀴 12ms), 마지막 close 때 끔.

## step `/dev/sm9s5422_step`
- `STEP_IOC_MOVE` (&struct step_move): 1상 여자, + 방향 = A→B→/A→/B. 첫 스텝은 바로, 이후 interval_us마다. 바로 반환.
  움직이는 중에 다시 부르면 남은 스텝·방향·간격을 바꿈. interval_us 5000..1000000 밖은 -EINVAL. steps 0 = STOP.
  마지막 스텝 뒤 한 간격 기다렸다가 코일을 모두 끔(전부 1).
- `STEP_IOC_STOP`: 즉시 멈추고 코일 끔.
- `write({A,B,/A,/B}, 4)`: 기존과 같이 바이트 값을 그대로 핀에 씀 (0 = 켜짐). 진행 중인 MOVE는 멈춤. length < 4면 -EINVAL, 반환 length.

## 설치
- 맥: `sh driver/scripts/install.sh [모듈...]` → SHA256SUMS 확인, adb root, push, 보드에서 `load-on-board.sh`.
- 보드: `/proc/modules`에서 키워드(perivib/vib, interrupt/switch, segment/fnd, piezo/buzzer, step/motor)로 원본 모듈을 찾아 rmmod.
  그 뒤에도 `/proc/misc`·`/proc/devices`에 장치 이름이 남으면(내장) 멈추고 알림. insmod → ueventd 노드 최대 2초 대기 →
  major:minor 다르면 다시 만듦 → chmod 666. 성공 표시 `SILENTDIAL_READY`.
- 내림: `sh driver/scripts/uninstall.sh` (버전 2.0인 우리 모듈만 rmmod). 원본 복구는 재부팅.

## piezo `/dev/sm9s5422_piezo`
- `PIEZO_IOC_TONE` (&struct piezo_tone {note, ms}): 바로 반환, ms 뒤 꺼짐. 새 소리는 진행 중인 소리를 바꿈.
  ms == 0 → 아무것도 안 하고 0 (수정 드라이버 확인용). note > 23 또는 ms > 60000 → -EINVAL.
- `write(int note)`: 500ms 울리고 그동안 블록 (기존과 같음), 반환 length (기존은 0). length 1..3이면 첫 바이트를 음 번호로.
- 하드웨어 PWM2(GPB2[2]), duty 50%. DTS `sm9s5422-piezo` 노드에 붙는 platform driver.

음 번호 표 (평균율, A4 = 440Hz). 기존 보드 드라이버의 표는 원본이 없어 모름 → 보드에서 소리 비교 필요.

| note | 음 | Hz | note | 음 | Hz |
|---|---|---|---|---|---|
| 0 | C4 | 261.63 | 12 | C5 | 523.25 |
| 1 | C#4 | 277.18 | 13 | C#5 | 554.37 |
| 2 | D4 | 293.66 | 14 | D5 | 587.33 |
| 3 | D#4 | 311.13 | 15 | D#5 | 622.25 |
| 4 | E4 | 329.63 | 16 | E5 | 659.26 |
| 5 | F4 | 349.23 | 17 | F5 | 698.46 |
| 6 | F#4 | 369.99 | 18 | F#5 | 739.99 |
| 7 | G4 | 392.00 | 19 | G5 | 783.99 |
| 8 | G#4 | 415.30 | 20 | G#5 | 830.61 |
| 9 | A4 | 440.00 | 21 | A5 | 880.00 |
| 10 | A#4 | 466.16 | 22 | A#5 | 932.33 |
| 11 | B4 | 493.88 | 23 | B5 | 987.77 |
