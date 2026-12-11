/*
 * sm9s5422_interrupt — 버튼 5개 드라이버, silent-dial 수정판
 * 기준: docs/game-schema.md §7.2, include/silentdial_ioctl.h (struct btn_event)
 *
 * - 버튼마다 양쪽 엣지 IRQ. 눌림 = 핀 high (2026-12-09 보드 실측: 아무것도 안 누르면
 *   /sys/kernel/debug/gpio 에서 다섯 핀 모두 lo). 기존 드라이버의 FALLING 은 뗄 때였다.
 *   다른 보드에서 반대면 insmod ... active_low=1.
 * - 이벤트 = struct btn_event { id, pressed, t_sec, t_usec }. 시각은 ktime_get()
 *   (CLOCK_MONOTONIC, Android System.nanoTime()/clock_gettime(CLOCK_MONOTONIC)와 같은 시계).
 * - 커널 링버퍼 16개. 가득 차면 가장 오래된 이벤트를 버린다 (최근 상태를 남기기 위해).
 * - read(): 이벤트가 생길 때까지 블록, length 에 들어가는 만큼 여러 개를 한 번에 준다
 *   (12바이트 단위, length < 12 이면 -EINVAL). O_NONBLOCK 이고 비었으면 -EAGAIN. poll 지원.
 * - 디바운싱: 버튼마다 마지막으로 받아들인 변화 뒤 20ms 동안 같은 버튼의 엣지는 무시한다.
 *   20ms 가 끝날 때 hrtimer 가 핀을 다시 읽어, 무시한 사이에 상태가 바뀌어 있으면
 *   그때 이벤트를 낸다 (뗌을 놓쳐 '눌린 채'로 남는 일을 막음).
 * - 버튼 번호: 1 Center GPX1[7], 2 Up GPX0[3], 3 Right GPX1[6], 4 Down GPX0[4], 5 Left GPX0[5]
 *   (기존 드라이버 문자열과 같은 핀, week6/week10 소스 기준).
 * - 첫 open 때 큐를 비운다 (그 전에 쌓인 이벤트는 버림). 여러 번 open 할 수 있고 큐는 공유.
 */
#include <linux/atomic.h>
#include <linux/fs.h>
#include <linux/gpio.h>
#include <linux/hrtimer.h>
#include <linux/init.h>
#include <linux/interrupt.h>
#include <linux/ktime.h>
#include <linux/miscdevice.h>
#include <linux/module.h>
#include <linux/mutex.h>
#include <linux/poll.h>
#include <linux/sched.h>
#include <linux/spinlock.h>
#include <linux/uaccess.h>
#include <linux/wait.h>
#include <hanback/gpios.h>

#include "silentdial_ioctl.h"

#define DRV_NAME	"sm9s5422_interrupt"
#define BUTTONS		5
#define QUEUE_LEN	16		/* 2의 거듭제곱 */
#define DEBOUNCE_NS	(20 * NSEC_PER_MSEC)

struct button {
	u8 id;			/* 1..5 */
	const char *label;
	int gpio;
	int irq;
	bool irq_ok;
	bool gpio_ok;
	bool reported;		/* 마지막으로 낸 상태 (true = 눌림) */
	bool locked;		/* 디바운싱 20ms 구간 */
	struct hrtimer timer;
};

static struct button buttons[BUTTONS] = {
	{ .id = 1, .label = "Center" },
	{ .id = 2, .label = "Up" },
	{ .id = 3, .label = "Right" },
	{ .id = 4, .label = "Down" },
	{ .id = 5, .label = "Left" },
};

static DEFINE_SPINLOCK(q_lock);
static DEFINE_MUTEX(read_lock);
static DECLARE_WAIT_QUEUE_HEAD(q_wait);
static atomic_t open_count = ATOMIC_INIT(0);

/* q_lock 으로 보호 */
static struct btn_event queue[QUEUE_LEN];
static unsigned int q_head, q_tail;	/* head - tail = 개수 */
static unsigned long q_dropped;

static bool active_low;
module_param(active_low, bool, 0444);
MODULE_PARM_DESC(active_low, "buttons read low when pressed (default: high when pressed, as measured on the HBE-SM9 board)");

static bool button_pressed(const struct button *b)
{
	return (gpio_get_value(b->gpio) != 0) != active_low;
}

/* q_lock 보유 */
static void push_event(const struct button *b, bool pressed, ktime_t t)
{
	struct btn_event *e;
	struct timeval tv = ktime_to_timeval(t);

	if (q_head - q_tail >= QUEUE_LEN) {
		q_tail++;		/* 가장 오래된 것을 버린다 */
		q_dropped++;
	}
	e = &queue[q_head % QUEUE_LEN];
	e->id = b->id;
	e->pressed = pressed ? 1 : 0;
	e->reserved = 0;
	e->t_sec = (__u32)tv.tv_sec;
	e->t_usec = (__u32)tv.tv_usec;
	q_head++;
}

static irqreturn_t button_irq(int irq, void *data)
{
	struct button *b = data;
	ktime_t now = ktime_get();
	unsigned long flags;
	bool pressed, woke = false;

	spin_lock_irqsave(&q_lock, flags);
	if (!b->locked) {
		pressed = button_pressed(b);
		if (pressed != b->reported) {
			b->reported = pressed;
			push_event(b, pressed, now);
			b->locked = true;
			hrtimer_start(&b->timer, ns_to_ktime(DEBOUNCE_NS),
				      HRTIMER_MODE_REL);
			woke = true;
		}
	}
	spin_unlock_irqrestore(&q_lock, flags);
	if (woke)
		wake_up_interruptible(&q_wait);
	return IRQ_HANDLED;
}

/* 디바운싱 구간 끝: 무시한 엣지 사이에 상태가 바뀌었는지 확인 */
static enum hrtimer_restart debounce_end(struct hrtimer *t)
{
	struct button *b = container_of(t, struct button, timer);
	enum hrtimer_restart ret = HRTIMER_NORESTART;
	unsigned long flags;
	bool pressed, woke = false;

	spin_lock_irqsave(&q_lock, flags);
	pressed = button_pressed(b);
	if (pressed != b->reported) {
		b->reported = pressed;
		push_event(b, pressed, ktime_get());
		hrtimer_forward_now(t, ns_to_ktime(DEBOUNCE_NS));
		ret = HRTIMER_RESTART;	/* 새 변화이므로 구간을 다시 시작 */
		woke = true;
	} else {
		b->locked = false;
	}
	spin_unlock_irqrestore(&q_lock, flags);
	if (woke)
		wake_up_interruptible(&q_wait);
	return ret;
}

static bool queue_empty(void)
{
	unsigned long flags;
	bool empty;

	spin_lock_irqsave(&q_lock, flags);
	empty = q_head == q_tail;
	spin_unlock_irqrestore(&q_lock, flags);
	return empty;
}

static ssize_t interrupt_read(struct file *file, char __user *buf,
			      size_t length, loff_t *offset)
{
	struct btn_event out[QUEUE_LEN];
	size_t want = length / sizeof(struct btn_event);
	unsigned long flags;
	unsigned int n = 0;
	ssize_t ret;

	if (want == 0)
		return -EINVAL;
	if (want > QUEUE_LEN)
		want = QUEUE_LEN;
	if (mutex_lock_interruptible(&read_lock))
		return -ERESTARTSYS;
	for (;;) {
		spin_lock_irqsave(&q_lock, flags);
		while (n < want && q_tail != q_head) {
			out[n++] = queue[q_tail % QUEUE_LEN];
			q_tail++;
		}
		spin_unlock_irqrestore(&q_lock, flags);
		if (n)
			break;
		if (file->f_flags & O_NONBLOCK) {
			ret = -EAGAIN;
			goto out;
		}
		if (wait_event_interruptible(q_wait, !queue_empty())) {
			ret = -ERESTARTSYS;
			goto out;
		}
	}
	ret = n * sizeof(struct btn_event);
	if (copy_to_user(buf, out, ret))
		ret = -EFAULT;
out:
	mutex_unlock(&read_lock);
	return ret;
}

static unsigned int interrupt_poll(struct file *file, poll_table *wait)
{
	poll_wait(file, &q_wait, wait);
	return queue_empty() ? 0 : POLLIN | POLLRDNORM;
}

static int interrupt_open(struct inode *inode, struct file *file)
{
	unsigned long flags;

	if (atomic_inc_return(&open_count) == 1) {
		spin_lock_irqsave(&q_lock, flags);
		q_head = q_tail = 0;
		q_dropped = 0;
		spin_unlock_irqrestore(&q_lock, flags);
	}
	return nonseekable_open(inode, file);
}

static int interrupt_release(struct inode *inode, struct file *file)
{
	atomic_dec(&open_count);
	return 0;
}

static const struct file_operations interrupt_fops = {
	.owner		= THIS_MODULE,
	.open		= interrupt_open,
	.release	= interrupt_release,
	.read		= interrupt_read,
	.poll		= interrupt_poll,
	.llseek		= no_llseek,
};

static struct miscdevice interrupt_dev = {
	.minor	= MISC_DYNAMIC_MINOR,
	.name	= DRV_NAME,
	.fops	= &interrupt_fops,
};

static void release_buttons(void)
{
	int i;

	for (i = 0; i < BUTTONS; i++) {
		struct button *b = &buttons[i];

		if (b->irq_ok)
			free_irq(b->irq, b);
		b->irq_ok = false;
		hrtimer_cancel(&b->timer);
		if (b->gpio_ok)
			gpio_free(b->gpio);
		b->gpio_ok = false;
	}
}

static int __init interrupt_init(void)
{
	int i, err;

	buttons[0].gpio = gpx1(7);	/* Center */
	buttons[1].gpio = gpx0(3);	/* Up */
	buttons[2].gpio = gpx1(6);	/* Right */
	buttons[3].gpio = gpx0(4);	/* Down */
	buttons[4].gpio = gpx0(5);	/* Left */

	for (i = 0; i < BUTTONS; i++) {
		struct button *b = &buttons[i];

		hrtimer_init(&b->timer, CLOCK_MONOTONIC, HRTIMER_MODE_REL);
		b->timer.function = debounce_end;
	}
	for (i = 0; i < BUTTONS; i++) {
		struct button *b = &buttons[i];

		if (!gpio_is_valid(b->gpio)) {
			pr_err(DRV_NAME ": %s invalid GPIO %d\n", b->label, b->gpio);
			err = -ENODEV;
			goto fail;
		}
		/* 입력으로 잡은 뒤 request_irq 가 핀을 EINT 기능으로 바꾼다 (순서 중요). */
		err = gpio_request(b->gpio, b->label);
		if (err) {
			pr_err(DRV_NAME ": %s gpio_request(%d) failed: %d\n",
			       b->label, b->gpio, err);
			goto fail;
		}
		b->gpio_ok = true;
		err = gpio_direction_input(b->gpio);
		if (err)
			goto fail;
		b->reported = button_pressed(b);
		b->irq = gpio_to_irq(b->gpio);
		if (b->irq < 0) {
			err = b->irq;
			goto fail;
		}
		err = request_irq(b->irq, button_irq,
				  IRQF_TRIGGER_RISING | IRQF_TRIGGER_FALLING,
				  DRV_NAME, b);
		if (err) {
			pr_err(DRV_NAME ": %s request_irq(%d) failed: %d\n",
			       b->label, b->irq, err);
			goto fail;
		}
		b->irq_ok = true;
	}
	err = misc_register(&interrupt_dev);
	if (err)
		goto fail;
	return 0;

fail:
	release_buttons();
	return err;
}

static void __exit interrupt_exit(void)
{
	misc_deregister(&interrupt_dev);
	release_buttons();
}

module_init(interrupt_init);
module_exit(interrupt_exit);
MODULE_LICENSE("GPL");
MODULE_AUTHOR("silent-dial");
MODULE_DESCRIPTION("SM9S5422 buttons: both edges, timestamps, 16-event queue, 20ms debounce, poll");
MODULE_VERSION("2.0");
