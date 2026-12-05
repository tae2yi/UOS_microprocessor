# U1. 환경 확인과 기존 드라이버 조사 (2026-12-05, utm-7d)

## 1. 빌드 환경

| 항목 | 상태 |
|---|---|
| `~/.cache/sm9s5422/linux` | 있음. 3.10.9, `UTS_RELEASE "3.10.9"`, `.config` 있음 |
| `~/.cache/sm9s5422/arm-eabi-4.6` | 있음 |
| vermagic (시험 빌드) | `3.10.9 SMP preempt mod_unload ARMv7 p2v8` — 보드 `uname` "3.10.9 PREEMPT"와 맞음 |
| 커널 설정 | `CONFIG_HZ=200`(jiffies 5ms), `CONFIG_HIGH_RES_TIMERS=y`, `CONFIG_PREEMPT=y`, `CONFIG_MODVERSIONS` 꺼짐, `CONFIG_PWM_SAMSUNG=y` |
| 커널 빌드 산출물 | `vmlinux`, `Module.symvers` 없음 (커널 전체 빌드 안 됨) |

week10 드라이버로 시험 빌드: 컴파일러 경고 0개. 단, modpost가 매번
`WARNING: Symbol version dump .../linux/Module.symvers is missing` 1줄을 냅니다.
커널 전체를 빌드하지 않는 한 없앨 수 없는 환경 경고이고 (MODVERSIONS 꺼짐이라 적재에는 영향 없음),
각 모듈 `build.log`에서 이 1줄은 "환경 경고"로 따로 셉니다. 경고 수 = **컴파일러 경고 수**.

HZ=200이므로 5ms보다 짧은 시간(PWM, 틱, 디바운싱 20ms의 정밀도)은 전부 hrtimer/ktime으로 처리합니다.

## 2. 커널 소스에서 찾은 것

보드 커널 소스(`drivers/hanback/`)에 있는 보드 전용 드라이버는 아래 3개뿐이고 모두 내장(`=y`)입니다.

| 파일 | 설정 | 하는 일 | 우리와 충돌 |
|---|---|---|---|
| `sm9s5422_gpio.c` | `CONFIG_SM9S5422_EXYNOS5_GPIO=y` | DTS `peri_gpios`(m2-gpios 44개)의 GPIO 번호를 읽어 `sm9s5422_peri_gpio()`로 내보냄. **gpio_request 안 함** | 없음. 우리 모듈이 `hanback/gpios.h`로 이 함수를 씀 |
| `sm9s5422_vib.c` | `CONFIG_SM9S5422_EXYNOS5_VIBRATOR=y` | misc `/dev/vibdev`, **GPC4[1]** (보드 본체 진동). open 때만 gpio_request | 없음. perivib 핀(GPB0[4])과 다른 핀 |
| `sm9s5422_backlight.c` | `=y` | LCD 백라이트 PWM0 | 없음 |

**perivib, interrupt, segment, piezo, step, textlcd의 소스는 커널 트리에 없습니다.**
`.config`에도 해당 항목이 없고, DTS의 `sm9s5422-piezo` compatible을 매칭하는 드라이버도 트리에 없습니다.
→ 보드 커널이 이 트리로 빌드된 것이라면, 보드의 `/dev/sm9s5422_*`는 **내장이 아니라 부팅 때 insmod 되는 외부 모듈**입니다
(실습서 드라이버를 모듈로 올린 것으로 보임). week10 설치 스크립트도 같은 이름 모듈을 `rmmod` 후 교체하는 방식입니다.
다만 보드 lsmod 기록이 공유 폴더에 없어서 **보드에서 확인 필요** (아래 4절 명령).

## 3. 장치별 정리 (DTS `exynos5422_evt0-sm9s5422.dts` + week 소스 + 12/04 실측)

| 장치 | 노드 | 핀 (DTS) | IRQ | 기존 read/write | 근거 |
|---|---|---|---|---|---|
| perivib | `/dev/sm9s5422_perivib` | **GPB0[4]** = `gpb0(4)` (출력) | 없음 | write 첫 바이트 1이면 high, 아니면 low. `cbuf[8]` 오버플로, 반환 0, printk | 실측·점검절차.md |
| interrupt | `/dev/sm9s5422_interrupt` | Up GPX0[3], Down GPX0[4], Left GPX0[5], Right GPX1[6], Center GPX1[7] | `gpio_to_irq()` (EINT, 번호 동적) | read → "Up" 등 문자열, FALLING만, 큐 없음 | week6/week10 소스, 실측 |
| segment | `/dev/sm9s5422_segment` | 자리 선택 GPG1[0..4], GPG1[6] (active low, GPG1[5] 미사용) / 데이터 GPE0[0..7] (a..g, dp, high=켜짐) | 없음 | **write 6바이트 = 이진 코드 0..15** (ASCII 아님), 왼쪽 자리부터. 코드 10..15는 A..F 비슷한 패턴, 16 이상은 `8.` | week4/week10 소스. 보드 원본은 6×5ms mdelay(실측 29ms) |
| piezo | `/dev/sm9s5422_piezo` | **GPB2[2] = TOUT2 (하드웨어 PWM2)**, DTS 노드 `sm9s5422_piezo { compatible="sm9s5422-piezo"; pwm_id=<2>; pinctrl peri_piezo(function 2) }` | 없음 | write(int note 0..23), 500ms 블록 | DTS, 실측. **음→주파수 표 원본 없음** |
| step | `/dev/sm9s5422_step` | GPB0[0..3] (A, B, /A, /B) | 없음 | write 4바이트 {A,B,/A,/B}, 0이 켜짐 | 실측. week13은 `sm9s5422_motor`(ioctl식, 다른 이름) |
| textlcd | `/dev/sm9s5422_textlcd` | 제어 GPB1[0..2], 데이터 GPF1[0..7] | 없음 | (이번 작업 범위 밖) | DTS |

- 모든 노드는 우리 모듈에서 **misc 장치(major 10, minor 동적)** 로 만듭니다. 보드 원본의 major는 소스가 없어 알 수 없음 → 보드에서 `cat /proc/misc`, `cat /proc/devices`로 확인.
- GPB0[0..4]는 step(0..3)과 perivib(4)가 같은 뱅크지만 핀이 달라 충돌 없음.
- 피에조 핀은 GPIO가 아니라 PWM 기능(function 2)이므로, 우리 piezo 모듈은 `sm9s5422-piezo` DTS 노드에 붙는 platform driver로 만들어 pinctrl이 적용되게 하고 `pwm_request(2)`를 씁니다 (GPL 심볼 → 모듈 라이선스 GPL).
- 피에조 음 번호(0..23) → 주파수 표는 원본이 없어서 새로 정합니다 (U5에서 표를 notes에 적음). 보드 확인 때 기존 소리와 비교 필요.

## 4. 결론: 장치 이름

- 소스 근거로는 기존 드라이버가 **모듈**이므로 **기존 장치 이름을 그대로 쓰고 rmmod 후 교체**하는 쪽을 제안합니다 (앱/JNI 경로 변경 없음).
- 내장 드라이버(vibdev, gpio, backlight)는 우리 핀을 gpio_request 하지 않으므로 GPIO·IRQ 충돌 없음.
- 위험: 보드 원본 모듈 이름을 모름 (`rmmod` 대상). 설치 스크립트는 `/proc/modules`에서 같은 장치를 가진 모듈을 찾아 내리고, 내리지 못하면(내장이었다면) 멈추고 알리게 만듭니다.

보드가 생기면 맥 세션에서 한 번 확인할 것:

```sh
adb shell lsmod
adb shell cat /proc/misc
adb shell cat /proc/devices
adb shell ls -l /dev/sm9s5422_*
adb shell ls /system/lib/modules /lib/modules 2>/dev/null
adb shell grep -rl insmod /*.rc
```

판정: `lsmod`에 perivib/interrupt 등 모듈이 보이면 → 같은 이름 교체 확정.
보이지 않고 `/proc/misc` 또는 `/proc/devices`에 있으면 → 내장 → 새 이름(`silentdial_*`) 필요.
