/* test_segment.c — /dev/sm9s5422_segment 시험
 * 실행: ./test_segment [장치]
 * - write 형식: 6바이트 이진 코드 0..15 (왼쪽 자리부터). write 가 바로 반환하는지 시간을 잰다.
 * - 값을 한 번만 써도 계속 켜져 있어야 한다 (눈으로 확인).
 * - 6초 동안 초시계(분2·초2)를 0.25초마다 갱신, 마지막에 close → 표시가 꺼져야 한다. */
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

static double now_us(void)
{
	struct timespec ts;
	clock_gettime(CLOCK_MONOTONIC, &ts);
	return ts.tv_sec * 1e6 + ts.tv_nsec / 1e3;
}

static int fails;

static void show(int fd, const unsigned char d[6], const char *what)
{
	double t0 = now_us();
	ssize_t r = write(fd, d, 6);
	double t1 = now_us();

	if (r != 6) {
		fails++;
		printf("FAIL write %-22s r=%zd errno=%d (%s)\n", what, r, errno, strerror(errno));
	} else {
		printf("ok   write %-22s %.1f us\n", what, t1 - t0);
	}
}

int main(int argc, char **argv)
{
	const char *dev = argc > 1 ? argv[1] : "/dev/sm9s5422_segment";
	unsigned char a[6] = { 0, 1, 2, 3, 4, 5 };
	unsigned char b[6] = { 6, 7, 8, 9, 10, 11 };
	unsigned char e[6] = { 14, 0, 0, 0, 3, 2 };	/* 맵 버전 탈출 표시 E00032 */
	unsigned char seven[7] = { 2, 1, 0, 4, 3, 7, 0 };	/* 7바이트(NUL 포함)도 받음 */
	unsigned char t[6];
	int fd, i;
	ssize_t r;

	fd = open(dev, O_WRONLY);
	if (fd < 0) {
		printf("open %s: %s\n", dev, strerror(errno));
		return 1;
	}
	show(fd, a, "012345");
	sleep(2);
	show(fd, b, "6789AB (10,11)");
	sleep(2);
	show(fd, e, "E00032");
	sleep(2);
	r = write(fd, seven, sizeof(seven));
	printf("%s write 7 bytes -> r=%zd (expect 7, shows 210437)\n", r == 7 ? "ok  " : "FAIL", r);
	if (r != 7)
		fails++;
	sleep(2);
	r = write(fd, a, 3);
	if (r < 0 && errno == EINVAL) {
		printf("ok   write 3 bytes -> EINVAL\n");
	} else {
		printf("FAIL write 3 bytes -> r=%zd errno=%d\n", r, errno);
		fails++;
	}

	for (i = 0; i < 24; i++) {	/* 6초 */
		int s = i / 4;
		t[0] = 1; t[1] = 0; t[2] = 0; t[3] = 0;
		t[4] = (unsigned char)(s / 10);
		t[5] = (unsigned char)(s % 10);
		if (write(fd, t, 6) != 6) {
			fails++;
			printf("FAIL write in clock loop errno=%d\n", errno);
			break;
		}
		usleep(250000);
	}
	printf("closing: display should turn off\n");
	close(fd);
	printf("%s (%d failures)\n", fails ? "FAILED" : "PASSED", fails);
	return fails ? 1 : 0;
}
