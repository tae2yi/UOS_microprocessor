/* JNIDriver.c — 사일런트 다이얼 장치 접근 (libsilentdial.so)
 * Java 쪽: uos.silentdial.hw.Native. 기준 문서: docs/game-schema.md §7, §8.
 *
 * 수정 드라이버(ioctl)가 있으면 그것을 쓰고, 없으면 기존 드라이버 방식으로 대신한다.
 *  - 진동: VIB_IOC_SET_DUTY 가 실패하면 사용자 공간 소프트 PWM 스레드(5kHz 바쁜 대기, 진동 중에만 코어 1개 사용).
 *          기존 드라이버는 write마다 printk를 해서 느리므로, 시연 전에
 *          adb shell "echo 1 4 1 7 > /proc/sys/kernel/printk" 로 콘솔 로그 수준을 낮춰야 고르게 떤다.
 *          패턴(vibPattern: 드릴 해머 타격, 유리 파손 …)도 같은 스레드가 낸다. 쉬는 구간은 잠을 자서 코어를 놓는다.
 *  - 스텝: STEP_IOC_STOP 이 실패하면 기존 드라이버. 연속 회전(stepRun)은 사용자 공간 스레드가 write로 돌린다.
 *          수정 드라이버면 STEP_IOC_MOVE(큰 스텝 수) / STEP_IOC_STOP. stepMove(정해진 스텝, 블로킹)는 둘 다 write.
 *  - 버튼: 12바이트 struct btn_event 면 수정 드라이버, 문자열("Up")이면 기존 드라이버(눌림만 옴).
 *  - FND : fndLoop=1 이면 기존 드라이버처럼 전용 스레드가 계속 write (코어 1개를 거의 씀).
 *  - 피에조: PIEZO_IOC_TONE 이 실패하면 기존 write(int) (500ms 고정, 호출 스레드 블록).
 */
#define _GNU_SOURCE
#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <fcntl.h>
#include <errno.h>
#include <time.h>
#include <pthread.h>
#include <sys/ioctl.h>
#include <android/log.h>
#include "silentdial_ioctl.h"

#define TAG "SilentDialJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)

#define ADC_FMT  "/sys/devices/12d10000.adc/iio:device0/in_voltage%d_raw"
#define ADC_FMT2 "/sys/bus/iio/devices/iio:device0/in_voltage%d_raw"

/* Text LCD ioctl (M2_TEXTLCD_*, board-check/sm9check.c 와 같음) */
#define LCD_BASE 0x56
#define LCD_DISPLAY_ON    _IO(LCD_BASE, 0x32)
#define LCD_CURSOR_OFF    _IO(LCD_BASE, 0x35)
#define LCD_CLEAR         _IO(LCD_BASE, 0x3a)
#define LCD_DD_ADDR_1     _IO(LCD_BASE, 0x3b)
#define LCD_DD_ADDR_2     _IO(LCD_BASE, 0x3c)
#define LCD_WRITE_BYTE    _IO(LCD_BASE, 0x3d)

/* open() 결과 비트 (Java Native.DEV_* 와 같음) */
enum { D_VR = 1, D_CDS = 2, D_SHT = 4, D_BTN = 8, D_VIB = 16, D_LED = 32, D_FND = 64,
       D_LCD = 128, D_PIEZO = 256, D_STEP = 512, D_EEPROM = 1024 };

/* 보드 피에조는 쓰지 않는다 (12/11): 원본 드라이버로 판 끝 경보를 울리던 중, 수정 드라이버로 바꾸던 중에 보드가 두 번 꺼졌다.
 * 게임 소리는 스피커(sfx.GameAudio)가 같은 PIEZO 명령으로 내므로 빠지는 소리는 없다. 다시 쓰려면 1로. */
#define USE_BOARD_PIEZO 0

static int adc_fd[8] = { -1, -1, -1, -1, -1, -1, -1, -1 };
static int sht_fd = -1, btn_fd = -1, vib_fd = -1, led_fd = -1, fnd_fd = -1, lcd_fd = -1,
           piezo_fd = -1, step_fd = -1, ee_fd = -1;
static int vib_kernel = 0;   /* 1이면 수정 드라이버의 ioctl 사용 */
static int piezo_kernel = -1;/* -1 모름, 0 기존, 1 수정 */

static double now_us(void) {
    struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1e6 + t.tv_nsec / 1e3;
}

/* ---------------- ADC ---------------- */
static int adc_open(int ch) {
    char p[128]; int fd;
    snprintf(p, sizeof p, ADC_FMT, ch); fd = open(p, O_RDONLY); if (fd >= 0) return fd;
    snprintf(p, sizeof p, ADC_FMT2, ch); return open(p, O_RDONLY);
}

JNIEXPORT jint JNICALL Java_uos_silentdial_hw_Native_adcRead(JNIEnv *e, jclass c, jint ch) {
    char b[16]; int n;
    if (ch < 0 || ch > 7) return -1;
    if (adc_fd[ch] < 0) adc_fd[ch] = adc_open(ch);
    if (adc_fd[ch] < 0) return -1;
    n = pread(adc_fd[ch], b, sizeof b - 1, 0);
    if (n <= 0) return -1;
    b[n] = 0; return atoi(b);
}

/* ---------------- SHT20 ---------------- */
JNIEXPORT jintArray JNICALL Java_uos_silentdial_hw_Native_sht20Read(JNIEnv *e, jclass c) {
    int rt, rh; jint v[2]; jintArray a;
    if (sht_fd < 0) return NULL;
    rt = ioctl(sht_fd, 0, 0);
    rh = ioctl(sht_fd, 1, 0);
    if (rt < 0 || rh < 0) return NULL;
    v[0] = (jint) ((-6.0 + 125.0 * rh / 65536.0) * 10.0);      /* %RH ×10 */
    v[1] = (jint) ((-46.85 + 175.72 * rt / 65536.0) * 10.0);   /* ℃ ×10 */
    a = (*e)->NewIntArray(e, 2);
    (*e)->SetIntArrayRegion(e, a, 0, 2, v);
    return a;
}

/* ---------------- 버튼 ---------------- */
static int name_to_id(const char *s) {
    if (!strncmp(s, "Center", 6)) return 1;
    if (!strncmp(s, "Up", 2))     return 2;
    if (!strncmp(s, "Right", 5))  return 3;
    if (!strncmp(s, "Down", 4))   return 4;
    if (!strncmp(s, "Left", 4))   return 5;
    return 0;
}

/* blocking. out = {id, pressed, tSec, tUsec, kernelDriver(1/0)}. 반환 1 = 이벤트, -1 = 오류
 * 수정 드라이버는 read 한 번에 struct btn_event를 여러 개 줄 수 있어서, 남은 것은 다음 호출에 돌려준다. */
static unsigned char btn_pend[8 * sizeof(struct btn_event)];
static int btn_pend_n = 0, btn_pend_i = 0;

JNIEXPORT jint JNICALL Java_uos_silentdial_hw_Native_buttonWait(JNIEnv *e, jclass c, jintArray out) {
    unsigned char buf[sizeof btn_pend + 1]; int r; jint v[5];
    if (btn_fd < 0) return -1;
    for (;;) {
        if (btn_pend_i < btn_pend_n) {
            struct btn_event ev; memcpy(&ev, btn_pend + btn_pend_i, sizeof ev);
            btn_pend_i += sizeof ev;
            if (ev.id < 1 || ev.id > 5) continue;
            v[0] = ev.id; v[1] = ev.pressed ? 1 : 0; v[2] = (jint) ev.t_sec; v[3] = (jint) ev.t_usec; v[4] = 1;
            break;
        }
        memset(buf, 0, sizeof buf);
        r = read(btn_fd, buf, sizeof btn_pend);
        if (r < 0) { if (errno == EINTR) continue; return -1; }
        if (r >= (int) sizeof(struct btn_event) && r % (int) sizeof(struct btn_event) == 0
                && buf[0] >= 1 && buf[0] <= 5 && buf[1] <= 1) {
            memcpy(btn_pend, buf, r); btn_pend_n = r; btn_pend_i = 0;
            continue;
        } else {
            double t = now_us(); buf[16] = 0;
            v[0] = name_to_id((const char *) buf); if (v[0] == 0) continue;
            v[1] = 1; v[2] = (jint) (t / 1e6); v[3] = (jint) ((long long) t % 1000000); v[4] = 0;
            break;
        }
    }
    (*e)->SetIntArrayRegion(e, out, 0, 5, v);
    return 1;
}

/* ---------------- 진동 ---------------- */
static pthread_t vib_th;
static pthread_mutex_t vib_mx = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t vib_cv = PTHREAD_COND_INITIALIZER;
static volatile int vib_duty = 0, vib_quit = 0;
/* 패턴 (vib_mx 를 쥐고만 바꾼다): pat_on_us 켜고 pat_off_us 끄기를 pat_rep 번 (0 = 무한). pat_t0 < 0 이면 없음.
 * 수정 드라이버와 같게: 패턴이 끝나면 vib_duty 로 돌아가고, vibDuty / vibStop / 새 패턴이 오면 끊긴다. 다이얼 틱은 {ms, 0, 1}. */
static double pat_t0 = -1;
static long long pat_on_us = 0, pat_off_us = 0;
static int pat_rep = 1, pat_duty = 0;
static int vib_state = -1;

static void vib_raw(int on) {
    if (on != vib_state) { char ch = on ? 1 : 0; if (write(vib_fd, &ch, 1) < 0) {} vib_state = on; }
}
static void spin_until(double t) { while (now_us() < t) {} }

/* vib_mx 보유. 지금 낼 세기를 돌려준다. 패턴의 쉬는 구간이면 0 이고 *rest_us 에 다음 켜짐까지 남은 시간(us)을 준다. */
static int vib_level(double now, long long *rest_us) {
    *rest_us = 0;
    if (pat_t0 >= 0) {
        long long el = (long long) (now - pat_t0), cyc = pat_on_us + pat_off_us, k, ph;
        if (el < 0) el = 0;
        k = el / cyc; ph = el - k * cyc;
        if (pat_rep > 0 && (k >= pat_rep || (k == pat_rep - 1 && ph >= pat_on_us))) pat_t0 = -1;   /* 끝: 마지막 쉼은 건너뜀 */
        else if (ph < pat_on_us) return pat_duty;
        else { *rest_us = cyc - ph; return 0; }
    }
    return vib_duty;
}

static void *vib_loop(void *arg) {
    const double period = 200.0;  /* 5kHz, board-check dialsim 과 같은 조건 */
    for (;;) {
        double now; long long rest = 0; int d;
        pthread_mutex_lock(&vib_mx);
        for (;;) {
            now = now_us();
            d = vib_quit ? 0 : vib_level(now, &rest);
            if (vib_quit || d > 0 || rest > 0) break;
            vib_raw(0);
            pthread_cond_wait(&vib_cv, &vib_mx);
        }
        pthread_mutex_unlock(&vib_mx);
        if (vib_quit) break;
        if (d >= 100) { vib_raw(1); spin_until(now + period); }
        else if (d > 0) { vib_raw(1); spin_until(now + period * d / 100); vib_raw(0); spin_until(now + period); }
        else {
            /* 패턴의 쉬는 구간: 길면 2ms 씩 자고(새 명령은 다음 바퀴에서 봄), 끝이 가까우면 바쁜 대기로 박자를 맞춘다 */
            vib_raw(0);
            if (rest > 3000) usleep(2000); else spin_until(now + (rest < period ? (double) rest : period));
        }
    }
    vib_raw(0);
    return NULL;
}

JNIEXPORT jboolean JNICALL Java_uos_silentdial_hw_Native_vibKernelPwm(JNIEnv *e, jclass c) {
    return vib_kernel ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_uos_silentdial_hw_Native_vibDuty(JNIEnv *e, jclass c, jint duty) {
    if (vib_fd < 0) return;
    if (duty < 0) duty = 0; if (duty > 100) duty = 100;
    if (vib_kernel) { __u8 d = (__u8) duty; ioctl(vib_fd, VIB_IOC_SET_DUTY, &d); return; }
    pthread_mutex_lock(&vib_mx); vib_duty = duty; pat_t0 = -1; pthread_cond_signal(&vib_cv); pthread_mutex_unlock(&vib_mx);
}

/* on_ms 켜고 off_ms 끄기를 repeat 번 (0 = 무한). 다이얼 틱은 {ms, 0, 1, duty}. */
static void vib_pattern(int on_ms, int off_ms, int repeat, int duty) {
    if (vib_fd < 0 || on_ms <= 0) return;
    if (on_ms > 60000) on_ms = 60000;
    if (off_ms < 0) off_ms = 0; if (off_ms > 60000) off_ms = 60000;
    if (repeat < 0) repeat = 0; if (repeat > 60000) repeat = 60000;
    if (duty < 0) duty = 0; if (duty > 100) duty = 100;
    if (vib_kernel) {
        struct vib_pattern p = { (__u16) on_ms, (__u16) off_ms, (__u16) repeat, (__u8) duty, 0 };
        ioctl(vib_fd, VIB_IOC_PATTERN, &p); return;
    }
    pthread_mutex_lock(&vib_mx);
    pat_on_us = on_ms * 1000LL; pat_off_us = off_ms * 1000LL; pat_rep = repeat; pat_duty = duty; pat_t0 = now_us();
    pthread_cond_signal(&vib_cv); pthread_mutex_unlock(&vib_mx);
}

JNIEXPORT void JNICALL Java_uos_silentdial_hw_Native_vibTick(JNIEnv *e, jclass c, jint ms, jint duty) {
    vib_pattern(ms, 0, 1, duty);
}

JNIEXPORT void JNICALL Java_uos_silentdial_hw_Native_vibPattern(JNIEnv *e, jclass c, jint onMs, jint offMs, jint repeat, jint duty) {
    vib_pattern(onMs, offMs, repeat, duty);
}

JNIEXPORT void JNICALL Java_uos_silentdial_hw_Native_vibStop(JNIEnv *e, jclass c) {
    if (vib_fd < 0) return;
    if (vib_kernel) { ioctl(vib_fd, VIB_IOC_STOP); return; }
    pthread_mutex_lock(&vib_mx); vib_duty = 0; pat_t0 = -1; pthread_cond_signal(&vib_cv); pthread_mutex_unlock(&vib_mx);
}

/* ---------------- LED / FND / LCD ---------------- */
JNIEXPORT void JNICALL Java_uos_silentdial_hw_Native_ledSet(JNIEnv *e, jclass c, jint mask) {
    char b[8]; int i;
    if (led_fd < 0) return;
    for (i = 0; i < 8; i++) b[i] = (mask >> i) & 1;
    if (write(led_fd, b, 8) < 0) {}
}

static pthread_t fnd_th;
static pthread_mutex_t fnd_mx = PTHREAD_MUTEX_INITIALIZER;
static unsigned char fnd_digits[6] = { 0, 0, 0, 0, 0, 0 };
static volatile int fnd_loop = 1, fnd_dirty = 0, fnd_quit = 0;

static void *fnd_loop_fn(void *arg) {
    unsigned char d[6];
    while (!fnd_quit) {
        pthread_mutex_lock(&fnd_mx); memcpy(d, fnd_digits, 6); fnd_dirty = 0; pthread_mutex_unlock(&fnd_mx);
        if (write(fnd_fd, d, 6) < 0) usleep(100000);  /* 기존 드라이버: write 동안(약 29ms)만 켜짐 */
    }
    return NULL;
}

JNIEXPORT void JNICALL Java_uos_silentdial_hw_Native_fndShow(JNIEnv *e, jclass c, jstring s) {
    const char *str; unsigned char d[6]; int i;
    if (fnd_fd < 0) return;
    str = (*e)->GetStringUTFChars(e, s, NULL);
    for (i = 0; i < 6; i++) {
        char ch = str[i] ? str[i] : '0';
        d[i] = ch >= '0' && ch <= '9' ? ch - '0' : ch >= 'a' && ch <= 'f' ? ch - 'a' + 10
             : ch >= 'A' && ch <= 'F' ? ch - 'A' + 10 : 0;
        if (!str[i]) break;
    }
    (*e)->ReleaseStringUTFChars(e, s, str);
    pthread_mutex_lock(&fnd_mx); memcpy(fnd_digits, d, 6); fnd_dirty = 1; pthread_mutex_unlock(&fnd_mx);
    if (!fnd_loop) { if (write(fnd_fd, d, 6) < 0) {} }   /* 수정 드라이버: 값만 갱신 */
}

static void lcd_line(int addr_cmd, const char *s) {
    int i;
    ioctl(lcd_fd, addr_cmd, 0);
    for (i = 0; i < 16; i++) {
        unsigned char ch = s[i] ? (unsigned char) s[i] : ' ';
        ioctl(lcd_fd, LCD_WRITE_BYTE, (unsigned long) ch);
        if (!s[i]) { for (i++; i < 16; i++) ioctl(lcd_fd, LCD_WRITE_BYTE, (unsigned long) ' '); break; }
    }
}

JNIEXPORT void JNICALL Java_uos_silentdial_hw_Native_lcdShow(JNIEnv *e, jclass c, jstring l1, jstring l2) {
    const char *a, *b;
    if (lcd_fd < 0) return;
    a = (*e)->GetStringUTFChars(e, l1, NULL); b = (*e)->GetStringUTFChars(e, l2, NULL);
    lcd_line(LCD_DD_ADDR_1, a); lcd_line(LCD_DD_ADDR_2, b);   /* 글자당 약 4ms */
    (*e)->ReleaseStringUTFChars(e, l1, a); (*e)->ReleaseStringUTFChars(e, l2, b);
}

/* ---------------- 피에조 / 스텝 ---------------- */
JNIEXPORT void JNICALL Java_uos_silentdial_hw_Native_piezoTone(JNIEnv *e, jclass c, jint note, jint ms) {
    if (piezo_fd < 0 || note < 0 || note > 23) return;
    if (piezo_kernel != 0) {
        struct piezo_tone t = { (__u32) note, (__u32) ms };
        if (ioctl(piezo_fd, PIEZO_IOC_TONE, &t) == 0) { piezo_kernel = 1; return; }
        piezo_kernel = 0;
    }
    { int n = note; if (write(piezo_fd, &n, sizeof n) < 0) {} }  /* 기존: 500ms 고정, 블록 */
}

/* 1 수정 드라이버(길이 지정), 0 기존(500ms 고정), -1 아직 모름(첫 소리 전) */
JNIEXPORT jint JNICALL Java_uos_silentdial_hw_Native_piezoKernel(JNIEnv *e, jclass c) {
    if (piezo_fd >= 0 && piezo_kernel < 0) {
        struct piezo_tone t = { 0, 0 };   /* 길이 0 = 소리 없이 지원 여부만 확인 */
        piezo_kernel = ioctl(piezo_fd, PIEZO_IOC_TONE, &t) == 0;
    }
    return piezo_kernel;
}

/* 스텝모터를 움직이는 길은 둘이다.
 *  - stepMove: 정해진 스텝 수 (금고 문, 걸쇠). 부른 스레드(StepWorker)가 write 로 한 스텝씩, 끝날 때까지 블록.
 *  - stepRun / stepStop: 연속 회전 (드릴). 바로 반환. 수정 드라이버는 STEP_IOC_MOVE(큰 스텝 수)를 hrtimer 가 돌리고,
 *    기존 드라이버는 step_loop 스레드가 write 로 돌린다.
 * 둘이 섞이지 않게 step_mx 로 묶는다: 연속 회전이 시작되면(step_gen 이 바뀜) 진행 중인 stepMove 는 그만두고,
 * stepMove 가 시작되면 연속 회전을 먼저 멈춘다. (수정 드라이버의 write 는 MOVE 를 멈추므로 섞이면 드릴이 꺼진다.) */
static const char step_ph[4][4] = { {0,1,1,1}, {1,0,1,1}, {1,1,0,1}, {1,1,1,0} };  /* 0 = 켜짐 */
static const char step_off[4] = { 1, 1, 1, 1 };
#define STEP_MIN_US 5000                  /* 3ms부터 탈조 (12/04 실측) */
#define STEP_FOREVER 0x3fffffff           /* 5ms 간격으로도 두 달 */
static pthread_t step_th;
static pthread_mutex_t step_mx = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t step_cv = PTHREAD_COND_INITIALIZER;
static int step_kernel = 0;               /* 1이면 수정 드라이버의 ioctl 사용 */
static volatile int step_run_us = 0;      /* 연속 회전 간격 (0 = 멈춤) */
static volatile int step_run_dir = 1, step_gen = 0, step_quit = 0;
static int step_th_on = 0, step_lit = 0;  /* step_lit: step_loop 가 켜 둔 코일이 있음 (step_mx 보유 중에만) */

/* 기존 드라이버용 연속 회전 스레드. 멈춰 있을 때는 잠든다. 간격이 바뀌거나 멈추면 5ms 안에 따른다. */
static void *step_loop(void *arg) {
    int k = 0;
    for (;;) {
        int us, gen; double t;
        pthread_mutex_lock(&step_mx);
        while (!step_quit && step_run_us == 0) pthread_cond_wait(&step_cv, &step_mx);
        if (step_quit) { pthread_mutex_unlock(&step_mx); break; }
        us = step_run_us; gen = step_gen;
        k = (k + (step_run_dir < 0 ? 3 : 1)) & 3;
        if (write(step_fd, step_ph[k], 4) < 0) {}
        step_lit = 1;
        pthread_mutex_unlock(&step_mx);
        t = now_us() + us;
        while (!step_quit && step_gen == gen) {
            double left = t - now_us();
            if (left <= 0) break;
            usleep(left > 5000 ? 5000 : (useconds_t) left);
        }
    }
    return NULL;
}

/* step_mx 보유. 연속 회전을 멈춘다. coils_off 면 코일도 끈다 (바로 이어서 stepMove 가 돌릴 때는 끄지 않음). */
static void step_run_halt(int coils_off) {
    if (step_run_us == 0) return;
    step_gen++; step_run_us = 0;
    if (step_kernel) ioctl(step_fd, STEP_IOC_STOP);        /* 드라이버가 코일도 끈다 */
    else if (coils_off && step_lit) { if (write(step_fd, step_off, 4) < 0) {} }
    step_lit = 0;
}

JNIEXPORT void JNICALL Java_uos_silentdial_hw_Native_stepRun(JNIEnv *e, jclass c, jint intervalUs, jint dir) {
    if (step_fd < 0) return;
    if (intervalUs < STEP_MIN_US) intervalUs = STEP_MIN_US;
    if (intervalUs > 1000000) intervalUs = 1000000;
    pthread_mutex_lock(&step_mx);
    step_gen++;                             /* 진행 중인 stepMove 는 그만둔다 */
    step_run_us = intervalUs; step_run_dir = dir < 0 ? -1 : 1;
    if (step_kernel) {
        struct step_move m = { dir < 0 ? -STEP_FOREVER : STEP_FOREVER, (__u32) intervalUs };
        ioctl(step_fd, STEP_IOC_MOVE, &m);  /* 도는 중이면 다음 스텝부터 새 간격 */
    } else pthread_cond_signal(&step_cv);
    pthread_mutex_unlock(&step_mx);
}

JNIEXPORT void JNICALL Java_uos_silentdial_hw_Native_stepStop(JNIEnv *e, jclass c) {
    if (step_fd < 0) return;
    pthread_mutex_lock(&step_mx);
    step_run_halt(1);
    pthread_mutex_unlock(&step_mx);
}

JNIEXPORT void JNICALL Java_uos_silentdial_hw_Native_stepMove(JNIEnv *e, jclass c, jint steps, jint intervalMs) {
    int i, gen, n = steps < 0 ? -steps : steps, dir = steps < 0 ? -1 : 1;
    if (step_fd < 0) return;
    if (intervalMs < 5) intervalMs = 5;   /* 3ms부터 탈조 (12/04 실측) */
    pthread_mutex_lock(&step_mx);
    step_run_halt(0);                     /* 연속 회전 중이면 먼저 멈춤 */
    gen = ++step_gen;
    pthread_mutex_unlock(&step_mx);
    for (i = 0; i < n; i++) {
        int k = dir > 0 ? i % 4 : 3 - (i % 4);
        pthread_mutex_lock(&step_mx);
        if (step_gen != gen) { pthread_mutex_unlock(&step_mx); return; }   /* 연속 회전이 시작됨: 코일은 그쪽이 맡음 */
        if (write(step_fd, step_ph[k], 4) < 0) {}
        pthread_mutex_unlock(&step_mx);
        usleep(intervalMs * 1000);
    }
    pthread_mutex_lock(&step_mx);
    if (step_gen == gen) { if (write(step_fd, step_off, 4) < 0) {} }
    pthread_mutex_unlock(&step_mx);
}

/* ---------------- EEPROM (/dev/sm9_eeprom, SPI 명령 직접) ---------------- */
static int ee_read1(int addr) {
    unsigned char p[3] = { 0x03, (unsigned char) (addr >> 8), (unsigned char) addr };
    return read(ee_fd, p, 3) & 0xff;   /* read() 반환값이 읽은 바이트 */
}
static int ee_status(void) { unsigned char p[1] = { 0x05 }; return read(ee_fd, p, 1); }
static void ee_write1(int addr, int v) {
    unsigned char wren[1] = { 0x06 }, wrdi[1] = { 0x04 };
    unsigned char w[4] = { 0x02, (unsigned char) (addr >> 8), (unsigned char) addr, (unsigned char) v };
    double t;
    if (write(ee_fd, wren, 1) < 0) {}
    if (write(ee_fd, w, 4) < 0) {}
    t = now_us(); while ((ee_status() & 1) && now_us() - t < 50000) {}   /* RDSR bit0 = 쓰는 중 */
    if (write(ee_fd, wrdi, 1) < 0) {}
}

JNIEXPORT jbyteArray JNICALL Java_uos_silentdial_hw_Native_eepromRead(JNIEnv *e, jclass c, jint addr, jint len) {
    jbyteArray a; jbyte *b; int i;
    if (ee_fd < 0 || len <= 0 || len > 2048) return NULL;
    b = (jbyte *) malloc(len);
    for (i = 0; i < len; i++) b[i] = (jbyte) ee_read1(addr + i);
    a = (*e)->NewByteArray(e, len); (*e)->SetByteArrayRegion(e, a, 0, len, b); free(b);
    return a;
}

JNIEXPORT jboolean JNICALL Java_uos_silentdial_hw_Native_eepromWrite(JNIEnv *e, jclass c, jint addr, jbyteArray data) {
    int i, len; jbyte *b;
    if (ee_fd < 0) return JNI_FALSE;
    len = (*e)->GetArrayLength(e, data);
    b = (*e)->GetByteArrayElements(e, data, NULL);
    for (i = 0; i < len; i++) if (ee_read1(addr + i) != (b[i] & 0xff)) ee_write1(addr + i, b[i] & 0xff);
    (*e)->ReleaseByteArrayElements(e, data, b, JNI_ABORT);
    return JNI_TRUE;
}

/* ---------------- 열기 / 닫기 ---------------- */
JNIEXPORT jint JNICALL Java_uos_silentdial_hw_Native_open(JNIEnv *e, jclass c, jint vrCh, jint cdsCh, jboolean fndLoop) {
    int ok = 0;
    if ((adc_fd[vrCh & 7] = adc_open(vrCh & 7)) >= 0) ok |= D_VR;
    if ((adc_fd[cdsCh & 7] = adc_open(cdsCh & 7)) >= 0) ok |= D_CDS;
    sht_fd = open("/dev/sm9s5422_sht20", O_RDWR);
    if (sht_fd >= 0) { usleep(20000); ioctl(sht_fd, 0, 0); ioctl(sht_fd, 1, 0); ok |= D_SHT; }  /* 첫 값은 버림 */
    if ((btn_fd = open("/dev/sm9s5422_interrupt", O_RDONLY)) >= 0) ok |= D_BTN;
    if ((vib_fd = open("/dev/sm9s5422_perivib", O_RDWR)) < 0) vib_fd = open("/dev/sm9s5422_perivib", O_WRONLY);
    if (vib_fd >= 0) {
        __u8 z = 0;
        ok |= D_VIB;
        vib_kernel = ioctl(vib_fd, VIB_IOC_SET_DUTY, &z) == 0;
        if (!vib_kernel) { vib_quit = 0; pthread_create(&vib_th, NULL, vib_loop, NULL); }
        LOGI("vibration: %s", vib_kernel ? "kernel hrtimer PWM" : "user-space soft PWM fallback");
    }
    if ((led_fd = open("/dev/sm9s5422_led", O_WRONLY)) >= 0) ok |= D_LED;
    if ((fnd_fd = open("/dev/sm9s5422_segment", O_RDWR)) >= 0) {
        /* 기존 드라이버는 write 1회가 약 29ms(mdelay), 수정 드라이버는 값만 바꾸고 바로 반환한다.
         * 한 번 써 보고 빠르면 수정 드라이버로 보고 계속 쓰는 스레드를 만들지 않는다. */
        double t0 = now_us(); unsigned char z[6] = { 0, 0, 0, 0, 0, 0 };
        if (write(fnd_fd, z, 6) < 0) {}
        ok |= D_FND; fnd_loop = fndLoop && now_us() - t0 > 10000 ? 1 : 0;
        LOGI("FND: %s", fnd_loop ? "stock driver, refresh thread" : "kernel refresh");
        if (fnd_loop) { fnd_quit = 0; pthread_create(&fnd_th, NULL, fnd_loop_fn, NULL); }
    }
    if ((lcd_fd = open("/dev/sm9s5422_textlcd", O_RDWR)) >= 0) {
        ok |= D_LCD;
        ioctl(lcd_fd, LCD_DISPLAY_ON, 0); ioctl(lcd_fd, LCD_CURSOR_OFF, 0); ioctl(lcd_fd, LCD_CLEAR, 0);
    }
    if (USE_BOARD_PIEZO && (piezo_fd = open("/dev/sm9s5422_piezo", O_WRONLY)) >= 0) ok |= D_PIEZO;
    if ((step_fd = open("/dev/sm9s5422_step", O_WRONLY)) >= 0) {
        ok |= D_STEP;
        step_run_us = 0;
        step_kernel = ioctl(step_fd, STEP_IOC_STOP) == 0;   /* 기존 드라이버는 ioctl 이 없다 (ENOTTY) */
        if (!step_kernel) { step_quit = 0; step_th_on = pthread_create(&step_th, NULL, step_loop, NULL) == 0; }
        LOGI("step: %s", step_kernel ? "kernel hrtimer move" : "user-space stepping fallback");
    }
    if ((ee_fd = open("/dev/sm9_eeprom", O_RDWR)) >= 0) ok |= D_EEPROM;
    LOGI("open: devices 0x%03x", ok);
    return ok;
}

JNIEXPORT void JNICALL Java_uos_silentdial_hw_Native_close(JNIEnv *e, jclass c) {
    int i;
    if (vib_fd >= 0 && !vib_kernel) {
        pthread_mutex_lock(&vib_mx); vib_quit = 1; pthread_cond_signal(&vib_cv); pthread_mutex_unlock(&vib_mx);
        pthread_join(vib_th, NULL);
    }
    if (vib_fd >= 0 && vib_kernel) ioctl(vib_fd, VIB_IOC_STOP);
    if (fnd_fd >= 0 && fnd_loop) { fnd_quit = 1; pthread_join(fnd_th, NULL); }
    if (step_fd >= 0) {
        pthread_mutex_lock(&step_mx);
        step_run_halt(1);
        step_gen++; step_quit = 1;           /* 진행 중인 stepMove 도 그만둔다 */
        pthread_cond_signal(&step_cv);
        pthread_mutex_unlock(&step_mx);
        if (step_th_on) { pthread_join(step_th, NULL); step_th_on = 0; }
    }
    if (led_fd >= 0) { char z[8] = { 0 }; if (write(led_fd, z, 8) < 0) {} }
    for (i = 0; i < 8; i++) if (adc_fd[i] >= 0) { close(adc_fd[i]); adc_fd[i] = -1; }
    if (sht_fd >= 0) close(sht_fd);
    if (btn_fd >= 0) close(btn_fd);
    if (vib_fd >= 0) close(vib_fd);
    if (led_fd >= 0) close(led_fd);
    if (fnd_fd >= 0) close(fnd_fd);
    if (lcd_fd >= 0) close(lcd_fd);
    if (piezo_fd >= 0) close(piezo_fd);
    if (step_fd >= 0) close(step_fd);
    if (ee_fd >= 0) close(ee_fd);
    sht_fd = btn_fd = vib_fd = led_fd = fnd_fd = lcd_fd = piezo_fd = step_fd = ee_fd = -1;
}
