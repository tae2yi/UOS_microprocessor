/* test_step.c — /dev/sm9s5422_step 시험
 * 실행: ./test_step [장치]
 * - MOVE +25 (반 바퀴) 5ms → 바로 반환하는지, 1초 뒤 -25 로 되돌림 (금고 열림 동작)
 * - MOVE 도중 STOP, interval 3000 → EINVAL, 기존 write({A,B,/A,/B}) 4스텝 */
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <string.h>
#include <sys/ioctl.h>
#include <time.h>
#include <unistd.h>

#include "silentdial_ioctl.h"

static int fails;

static double now_ms(void)
{
	struct timespec ts;
	clock_gettime(CLOCK_MONOTONIC, &ts);
	return ts.tv_sec * 1e3 + ts.tv_nsec / 1e6;
}

static void move(int fd, int steps, unsigned interval_us, const char *what)
{
	struct step_move m = { steps, interval_us };
	double t0 = now_ms();
	int r = ioctl(fd, STEP_IOC_MOVE, &m);
	double t1 = now_ms();

	if (r < 0) {
		fails++;
		printf("FAIL MOVE %-28s errno=%d (%s)\n", what, errno, strerror(errno));
	} else {
		printf("ok   MOVE %-28s ioctl %.2f ms (must return at once)\n", what, t1 - t0);
	}
}

int main(int argc, char **argv)
{
	const char *dev = argc > 1 ? argv[1] : "/dev/sm9s5422_step";
	struct step_move bad = { 10, 3000 };
	unsigned char seq[4][4] = {	/* 0 = 켜짐 */
		{ 0, 1, 1, 1 }, { 1, 0, 1, 1 }, { 1, 1, 0, 1 }, { 1, 1, 1, 0 },
	};
	unsigned char off[4] = { 1, 1, 1, 1 };
	int fd, i, r;

	fd = open(dev, O_RDWR);
	if (fd < 0) {
		printf("open %s: %s\n", dev, strerror(errno));
		return 1;
	}

	move(fd, 25, 5000, "+25 steps @5ms (half turn)");
	usleep(25 * 5000 + 1000000);
	move(fd, -25, 5000, "-25 steps @5ms (back)");
	usleep(25 * 5000 + 500000);

	move(fd, 50, 10000, "+50 @10ms, STOP after 200ms");
	usleep(200000);
	r = ioctl(fd, STEP_IOC_STOP);
	printf("%s STOP -> %d (motor should stop at ~20 steps)\n", r == 0 ? "ok  " : "FAIL", r);
	if (r != 0)
		fails++;

	r = ioctl(fd, STEP_IOC_MOVE, &bad);
	if (r < 0 && errno == EINVAL) {
		printf("ok   MOVE interval 3000us -> EINVAL\n");
	} else {
		printf("FAIL MOVE interval 3000us -> %d errno=%d\n", r, errno);
		fails++;
	}

	printf("     legacy write: 8 steps forward @10ms\n");
	for (i = 0; i < 8; i++) {
		if (write(fd, seq[i % 4], 4) != 4) {
			printf("FAIL legacy write errno=%d\n", errno);
			fails++;
			break;
		}
		usleep(10000);
	}
	write(fd, off, 4);

	close(fd);
	printf("%s (%d failures)\n", fails ? "FAILED" : "PASSED", fails);
	return fails ? 1 : 0;
}
