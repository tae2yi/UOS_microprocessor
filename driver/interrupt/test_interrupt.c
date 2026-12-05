/* test_interrupt.c — /dev/sm9s5422_interrupt 시험
 * 실행: ./test_interrupt [초=20] [장치]
 * 1) O_NONBLOCK read → EAGAIN, 짧은 버퍼 → EINVAL 확인
 * 2) poll + read 로 지정한 시간 동안 이벤트를 출력 (버튼을 누르고 떼어 볼 것)
 *    누름 시간(눌림→뗌)도 함께 출력한다.
 * 3) 마지막에 2초간 read 하지 않고 기다린 뒤 한 번에 읽어 큐(최대 16)를 확인한다. */
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#include "silentdial_ioctl.h"

static const char *names[6] = { "?", "Center", "Up", "Right", "Down", "Left" };

static double ev_ms(const struct btn_event *e)
{
	return e->t_sec * 1000.0 + e->t_usec / 1000.0;
}

static double mono_ms(void)
{
	struct timespec ts;
	clock_gettime(CLOCK_MONOTONIC, &ts);
	return ts.tv_sec * 1000.0 + ts.tv_nsec / 1e6;
}

static void print_events(const struct btn_event *ev, int n, double *down_at)
{
	int i;

	for (i = 0; i < n; i++) {
		const struct btn_event *e = &ev[i];
		int id = e->id <= 5 ? e->id : 0;

		printf("  id=%d %-6s %-7s t=%u.%06u (latency %.2f ms)",
		       e->id, names[id], e->pressed ? "pressed" : "release",
		       e->t_sec, e->t_usec, mono_ms() - ev_ms(e));
		if (e->pressed)
			down_at[id] = ev_ms(e);
		else if (down_at[id] > 0)
			printf("  held %.1f ms", ev_ms(e) - down_at[id]);
		printf("\n");
	}
}

int main(int argc, char **argv)
{
	int seconds = argc > 1 ? atoi(argv[1]) : 20;
	const char *dev = argc > 2 ? argv[2] : "/dev/sm9s5422_interrupt";
	struct btn_event ev[32];
	double down_at[6] = { 0 }, end;
	char small[4];
	int fd, fails = 0, total = 0;
	ssize_t r;

	printf("sizeof(struct btn_event) = %zu (expect 12)\n", sizeof(struct btn_event));
	if (sizeof(struct btn_event) != 12)
		fails++;

	fd = open(dev, O_RDONLY | O_NONBLOCK);
	if (fd < 0) {
		printf("open %s: %s\n", dev, strerror(errno));
		return 1;
	}
	r = read(fd, ev, sizeof(ev));
	if (r < 0 && errno == EAGAIN) {
		printf("ok   O_NONBLOCK read on empty queue -> EAGAIN\n");
	} else {
		printf("FAIL O_NONBLOCK read: r=%zd errno=%d (buttons pressed already?)\n", r, errno);
		fails++;
	}
	r = read(fd, small, sizeof(small));
	if (r < 0 && errno == EINVAL) {
		printf("ok   read with 4-byte buffer -> EINVAL\n");
	} else {
		printf("FAIL short read: r=%zd errno=%d\n", r, errno);
		fails++;
	}

	printf("press/release buttons for %d s ...\n", seconds);
	end = mono_ms() + seconds * 1000.0;
	while (mono_ms() < end) {
		struct pollfd p = { fd, POLLIN, 0 };
		int left = (int)(end - mono_ms());
		int pr = poll(&p, 1, left > 0 ? left : 0);

		if (pr < 0) {
			perror("poll");
			fails++;
			break;
		}
		if (pr == 0)
			break;
		r = read(fd, ev, sizeof(ev));
		if (r < 0) {
			if (errno == EAGAIN)
				continue;
			perror("read");
			fails++;
			break;
		}
		if (r % sizeof(struct btn_event)) {
			printf("FAIL read returned %zd, not a multiple of 12\n", r);
			fails++;
			break;
		}
		printf("read %zd bytes = %zd event(s)\n", r, r / (ssize_t)sizeof(struct btn_event));
		print_events(ev, (int)(r / sizeof(struct btn_event)), down_at);
		total += (int)(r / sizeof(struct btn_event));
	}

	printf("queue test: press several buttons in the next 3 s (not reading) ...\n");
	sleep(3);
	r = read(fd, ev, sizeof(ev));
	if (r > 0) {
		printf("read %zd bytes = %zd event(s) in one call (max 16)\n", r,
		       r / (ssize_t)sizeof(struct btn_event));
		print_events(ev, (int)(r / sizeof(struct btn_event)), down_at);
		total += (int)(r / sizeof(struct btn_event));
	} else {
		printf("no events queued (r=%zd errno=%d)\n", r, errno);
	}

	/* 블로킹 read 1회 (O_NONBLOCK 해제) */
	fcntl(fd, F_SETFL, 0);
	printf("blocking read: press any button once ...\n");
	r = read(fd, ev, sizeof(ev[0]));
	if (r == (ssize_t)sizeof(ev[0])) {
		print_events(ev, 1, down_at);
		total++;
	} else {
		printf("FAIL blocking read r=%zd errno=%d\n", r, errno);
		fails++;
	}

	close(fd);
	printf("%d events, %s (%d failures)\n", total, fails ? "FAILED" : "PASSED", fails);
	return fails ? 1 : 0;
}
