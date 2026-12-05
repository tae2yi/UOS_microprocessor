/* test_piezo.c — /dev/sm9s5422_piezo 시험
 * 실행: ./test_piezo [장치] [legacy]
 *   legacy: write(int)만으로 기준음 6개를 낸다 (원본 드라이버와 음높이 비교용, ioctl 안 씀)
 * - TONE ms=0 → 0 (수정 드라이버 확인), 범위 밖 note → EINVAL
 * - TONE 이 바로 반환하는지 시간 측정, 짧은 틱 30ms / 상승 3음 / 0..23 음계
 * - 기존 write(int) 가 약 500ms 블록하고 length(4)를 반환하는지 */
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

static int tone(int fd, unsigned note, unsigned ms)
{
	struct piezo_tone t = { note, ms };
	return ioctl(fd, PIEZO_IOC_TONE, &t);
}

static void pause_ms(int ms)
{
	struct timespec ts = { ms / 1000, (ms % 1000) * 1000000L };
	nanosleep(&ts, NULL);
}

int main(int argc, char **argv)
{
	const char *dev = "/dev/sm9s5422_piezo";
	static const int ref_notes[] = { 0, 4, 7, 9, 12, 23 };
	double t0, t1;
	int fd, i, r, note, legacy = 0;

	for (i = 1; i < argc; i++) {
		if (strcmp(argv[i], "legacy") == 0)
			legacy = 1;
		else
			dev = argv[i];
	}
	fd = open(dev, O_RDWR);
	if (fd < 0) {
		printf("open %s: %s\n", dev, strerror(errno));
		return 1;
	}
	if (legacy) {
		/* 원본·수정 드라이버 모두에서 도는 음높이 비교용: write(int) 만 쓴다 */
		printf("legacy write: notes 0 4 7 9 12 23 (C4 E4 G4 A4 C5 B5 in the new table)\n");
		for (i = 0; i < (int)(sizeof(ref_notes) / sizeof(ref_notes[0])); i++) {
			note = ref_notes[i];
			t0 = now_ms();
			r = (int)write(fd, &note, sizeof(note));
			t1 = now_ms();
			printf("  note %2d -> write %d, %.0f ms\n", note, r, t1 - t0);
			pause_ms(300);
		}
		close(fd);
		return 0;
	}

	r = tone(fd, 0, 0);
	printf("%s TONE ms=0 -> %d (expect 0: modified driver)\n", r == 0 ? "ok  " : "FAIL", r);
	if (r != 0)
		fails++;
	r = tone(fd, 24, 100);
	if (r < 0 && errno == EINVAL) {
		printf("ok   TONE note=24 -> EINVAL\n");
	} else {
		printf("FAIL TONE note=24 -> %d errno=%d\n", r, errno);
		fails++;
	}

	t0 = now_ms();
	r = tone(fd, 21, 30);		/* TICK: 짧은 고음 */
	t1 = now_ms();
	printf("%s TONE A5 30ms -> %d, ioctl took %.2f ms (must be << 30)\n",
	       r == 0 ? "ok  " : "FAIL", r, t1 - t0);
	if (r != 0)
		fails++;
	pause_ms(300);

	/* OPEN: 상승 3음, 앞 소리를 끊고 바로 다음 소리 */
	tone(fd, 12, 120); pause_ms(120);
	tone(fd, 16, 120); pause_ms(120);
	tone(fd, 19, 250); pause_ms(500);

	/* 새 소리가 앞 소리의 끄기를 막는지: 길게 켜고 50ms 뒤 짧게 바꿈 → 짧은 쪽에서 꺼져야 함 */
	tone(fd, 0, 2000); pause_ms(50);
	tone(fd, 7, 100);
	printf("     expect: C4 50ms then G4 100ms then silence (not 2s)\n");
	pause_ms(800);

	printf("     scale 0..23, 80ms each\n");
	for (note = 0; note < 24; note++) {
		if (tone(fd, note, 80) != 0) {
			printf("FAIL TONE note=%d errno=%d\n", note, errno);
			fails++;
		}
		pause_ms(100);
	}
	pause_ms(300);

	note = 9;
	t0 = now_ms();
	r = (int)write(fd, &note, sizeof(note));
	t1 = now_ms();
	printf("%s legacy write(int 9) -> %d (expect 4), blocked %.0f ms (expect ~500)\n",
	       r == 4 ? "ok  " : "FAIL", r, t1 - t0);
	if (r != 4)
		fails++;

	for (i = 0; i < 2; i++) {	/* WARN: 저음 2회 */
		tone(fd, 0, 150);
		pause_ms(250);
	}
	close(fd);
	printf("%s (%d failures)\n", fails ? "FAILED" : "PASSED", fails);
	return fails ? 1 : 0;
}
