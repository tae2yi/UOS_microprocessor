/* silentdial_ioctl.h — 수정 드라이버와 JNI(app/jni/JNIDriver.c)가 같이 쓰는 인터페이스
 * 기준 문서: docs/game-schema.md §7. 매직·명령 번호는 잠정.
 * 커널(3.10.9)과 사용자 공간 양쪽에서 include 할 수 있게 __KERNEL__ 로 나눈다. */
#ifndef SILENTDIAL_IOCTL_H
#define SILENTDIAL_IOCTL_H

#ifdef __KERNEL__
#include <linux/types.h>
#include <linux/ioctl.h>
#else
#include <stdint.h>
#include <sys/ioctl.h>
typedef uint8_t  __u8;
typedef uint16_t __u16;
typedef uint32_t __u32;
typedef int32_t  __s32;
#endif

/* ---- 진동 /dev/sm9s5422_perivib (§7.1) ----
 * SET_DUTY: 지속 진동 세기 0..100 (0 = 정지). hrtimer 소프트 PWM.
 * PATTERN : on_ms 켜고 off_ms 끄기를 repeat 번 (0 = 무한). 패턴이 끝나면 마지막 SET_DUTY 세기로 돌아간다.
 *           다이얼 틱은 {on_ms=10, off_ms=0, repeat=1, duty=100}. */
#define VIB_IOC_MAGIC 'v'
struct vib_pattern {
    __u16 on_ms;
    __u16 off_ms;
    __u16 repeat;
    __u8  duty;
    __u8  reserved;
};
#define VIB_IOC_SET_DUTY  _IOW(VIB_IOC_MAGIC, 1, __u8)
#define VIB_IOC_SET_FREQ  _IOW(VIB_IOC_MAGIC, 2, __u32)
#define VIB_IOC_PATTERN   _IOW(VIB_IOC_MAGIC, 3, struct vib_pattern)
#define VIB_IOC_STOP      _IO (VIB_IOC_MAGIC, 4)

/* ---- 버튼 /dev/sm9s5422_interrupt (§7.2) ----
 * 수정 드라이버의 read()는 struct btn_event 를 1개 이상 돌려준다 (12바이트 단위).
 * 기존 드라이버는 "Up" 같은 문자열만 돌려주므로 JNI가 길이와 첫 바이트로 구분한다. */
struct btn_event {
    __u8  id;        /* 1 Center, 2 Up, 3 Right, 4 Down, 5 Left (schema §8.1) */
    __u8  pressed;   /* 1 눌림, 0 뗌 */
    __u16 reserved;
    __u32 t_sec;
    __u32 t_usec;
};

/* ---- 스텝모터 /dev/sm9s5422_step (§7.3, 여유 시) ---- */
#define STEP_IOC_MAGIC 's'
struct step_move {
    __s32 steps;        /* 부호 = 방향 */
    __u32 interval_us;  /* 최소 5000 */
};
#define STEP_IOC_MOVE  _IOW(STEP_IOC_MAGIC, 1, struct step_move)
#define STEP_IOC_STOP  _IO (STEP_IOC_MAGIC, 2)

/* ---- 피에조 /dev/sm9s5422_piezo (개요 §6 우선순위 4) ---- */
#define PIEZO_IOC_MAGIC 'p'
struct piezo_tone {
    __u32 note;   /* 0..23 */
    __u32 ms;     /* 울리는 길이 */
};
#define PIEZO_IOC_TONE _IOW(PIEZO_IOC_MAGIC, 1, struct piezo_tone)

#endif /* SILENTDIAL_IOCTL_H */
