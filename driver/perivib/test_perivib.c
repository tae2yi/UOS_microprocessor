/* test_perivib.c — /dev/sm9s5422_perivib 시험 (ioctl 각 1회 + 기존 write)
 * 빌드(맥 NDK): include 경로에 ../include 추가. 실행: ./test_perivib [장치]
 * 각 단계 사이에 잠깐 쉬므로 손으로 진동을 확인할 수 있다. */
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <string.h>
#include <sys/ioctl.h>
#include <time.h>
#include <unistd.h>

#include "silentdial_ioctl.h"

static int fails;

static void check(const char *what, int ret)
{
	if (ret < 0) {
		fails++;
		printf("FAIL %-36s errno=%d (%s)\n", what, errno, strerror(errno));
	} else {
		printf("ok   %-36s ret=%d\n", what, ret);
	}
}

static void expect_errno(const char *what, int ret, int want)
{
	if (ret < 0 && errno == want) {
		printf("ok   %-36s errno=%d as expected\n", what, errno);
	} else {
		fails++;
		printf("FAIL %-36s ret=%d errno=%d, want errno=%d\n", what, ret, errno, want);
	}
}

static void pause_ms(int ms)
{
	struct timespec ts = { ms / 1000, (ms % 1000) * 1000000L };
	nanosleep(&ts, NULL);
}

static double now_us(void)
{
	struct timespec ts;
	clock_gettime(CLOCK_MONOTONIC, &ts);
	return ts.tv_sec * 1e6 + ts.tv_nsec / 1e3;
}

int main(int argc, char **argv)
{
	const char *dev = argc > 1 ? argv[1] : "/dev/sm9s5422_perivib";
	struct vib_pattern tick = { 10, 0, 1, 100, 0 };     /* 다이얼 틱 */
	struct vib_pattern blink = { 100, 100, 3, 60, 0 };  /* 60% 3번 */
	struct vib_pattern bad = { 0, 0, 1, 100, 0 };
	__u8 duty;
	__u32 period;
	char on = 1, off = 0, big[64];
	double t0, t1;
	int fd, i;

	fd = open(dev, O_RDWR);
	if (fd < 0) {
		printf("open %s: %s\n", dev, strerror(errno));
		return 1;
	}
	printf("opened %s\n", dev);

	period = 100;
	check("VIB_IOC_SET_FREQ 100us (10kHz)", ioctl(fd, VIB_IOC_SET_FREQ, &period));
	duty = 40;
	check("VIB_IOC_SET_DUTY 40", ioctl(fd, VIB_IOC_SET_DUTY, &duty));
	pause_ms(1000);
	duty = 70;
	check("VIB_IOC_SET_DUTY 70", ioctl(fd, VIB_IOC_SET_DUTY, &duty));
	pause_ms(1000);
	duty = 100;
	check("VIB_IOC_SET_DUTY 100", ioctl(fd, VIB_IOC_SET_DUTY, &duty));
	pause_ms(500);
	check("VIB_IOC_STOP", ioctl(fd, VIB_IOC_STOP));
	pause_ms(500);

	check("VIB_IOC_PATTERN tick 10ms", ioctl(fd, VIB_IOC_PATTERN, &tick));
	pause_ms(500);
	duty = 30;
	check("VIB_IOC_SET_DUTY 30 (pattern base)", ioctl(fd, VIB_IOC_SET_DUTY, &duty));
	t0 = now_us();
	check("VIB_IOC_PATTERN 100/100ms x3 @60%", ioctl(fd, VIB_IOC_PATTERN, &blink));
	t1 = now_us();
	printf("     PATTERN ioctl took %.0f us (must return at once)\n", t1 - t0);
	printf("     expect 3 pulses, then back to 30%%\n");
	pause_ms(1500);
	check("VIB_IOC_STOP", ioctl(fd, VIB_IOC_STOP));

	/* 잘못된 값 */
	duty = 101;
	expect_errno("SET_DUTY 101", ioctl(fd, VIB_IOC_SET_DUTY, &duty), EINVAL);
	period = 10;
	expect_errno("SET_FREQ 10us", ioctl(fd, VIB_IOC_SET_FREQ, &period), EINVAL);
	expect_errno("PATTERN on_ms=0", ioctl(fd, VIB_IOC_PATTERN, &bad), EINVAL);
	expect_errno("unknown ioctl", ioctl(fd, _IO('v', 99)), ENOTTY);

	/* 기존 write on/off: 반환값 = length, printk 없음 → 빠름 */
	t0 = now_us();
	for (i = 0; i < 100; i++) {
		if (write(fd, &on, 1) != 1 || write(fd, &off, 1) != 1) {
			fails++;
			printf("FAIL write returned short\n");
			break;
		}
	}
	t1 = now_us();
	printf("ok   200 legacy writes, %.1f us each\n", (t1 - t0) / 200);
	memset(big, 0, sizeof(big));
	big[0] = 1;
	check("write 64 bytes (old cbuf[8] overflow)", (int)write(fd, big, sizeof(big)));
	pause_ms(300);
	check("write off", (int)write(fd, &off, 1));

	close(fd);
	printf("%s (%d failures)\n", fails ? "FAILED" : "PASSED", fails);
	return fails ? 1 : 0;
}
