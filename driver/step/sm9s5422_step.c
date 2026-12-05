/*
 * sm9s5422_step — 스텝모터 드라이버, silent-dial 수정판
 * 기준: docs/game-schema.md §7.3, include/silentdial_ioctl.h
 *
 * - 핀: GPB0[0..3] = A, B, /A, /B. 0 이 켜짐 (12/04 실측, 실습서 예제와 같음).
 * - STEP_IOC_MOVE {steps, interval_us}: 1상 여자, steps 부호 = 방향
 *   (+ 는 A→B→/A→/B 순서). 첫 스텝은 바로, 이후 interval_us 마다 hrtimer 로 한 스텝.
 *   ioctl 은 바로 반환. 움직이는 중에 다시 부르면 남은 스텝·방향·간격을 바꾼다.
 *   interval_us < 5000 (3ms부터 탈조) 또는 > 1000000 이면 -EINVAL. steps == 0 은 STOP 과 같다.
 *   마지막 스텝 뒤 한 간격을 기다렸다가 코일을 모두 끈다 (발열 방지).
 * - STEP_IOC_STOP: 즉시 멈추고 코일을 끈다.
 * - write({A,B,/A,/B}, 4): 기존 동작 유지 — 각 바이트 값을 그대로 핀에 쓴다 (0 = 켜짐).
 *   진행 중인 MOVE 는 멈춘다. length < 4 이면 -EINVAL, 반환 length.
 * - 마지막 close 와 모듈 내림 때 멈추고 코일을 끈다.
 * 실측: 1상 여자 50스텝/바퀴 (7.2°/스텝).
 */
#include <linux/atomic.h>
#include <linux/fs.h>
#include <linux/gpio.h>
#include <linux/hrtimer.h>
#include <linux/init.h>
#include <linux/ktime.h>
#include <linux/miscdevice.h>
#include <linux/module.h>
#include <linux/mutex.h>
#include <linux/spinlock.h>
#include <linux/uaccess.h>
#include <hanback/gpios.h>

#include "silentdial_ioctl.h"

#define DRV_NAME		"sm9s5422_step"
#define COILS			4
#define COIL_ON			0
#define COIL_OFF		1
#define STEP_MIN_INTERVAL_US	5000
#define STEP_MAX_INTERVAL_US	1000000

static int coil_gpios[COILS];
static int coil_count;

static DEFINE_SPINLOCK(step_lock);
static DEFINE_MUTEX(dev_lock);
static atomic_t open_count = ATOMIC_INIT(0);
static struct hrtimer step_timer;

/* step_lock 으로 보호 */
static bool running;
static u32 remaining;		/* 남은 스텝 수 */
static int direction;		/* +1 / -1 */
static u32 interval_us = STEP_MIN_INTERVAL_US;
static unsigned int phase;	/* 0..3, 지금 켜진 코일 */

static void coils_off(void)
{
	int i;

	for (i = 0; i < COILS; i++)
		gpio_set_value(coil_gpios[i], COIL_OFF);
}

static void energize(unsigned int p)
{
	int i;

	for (i = 0; i < COILS; i++)
		gpio_set_value(coil_gpios[i], i == p ? COIL_ON : COIL_OFF);
}

static enum hrtimer_restart step_fn(struct hrtimer *t)
{
	enum hrtimer_restart ret = HRTIMER_NORESTART;
	unsigned long flags;

	spin_lock_irqsave(&step_lock, flags);
	if (!running)
		goto out;
	if (remaining == 0) {
		/* 마지막 스텝 뒤 한 간격이 지났다 */
		running = false;
		coils_off();
		goto out;
	}
	phase = (phase + COILS + direction) % COILS;
	energize(phase);
	remaining--;
	hrtimer_forward_now(t, ns_to_ktime((u64)interval_us * NSEC_PER_USEC));
	ret = HRTIMER_RESTART;
out:
	spin_unlock_irqrestore(&step_lock, flags);
	return ret;
}

/* dev_lock 보유 */
static void step_stop(void)
{
	unsigned long flags;

	spin_lock_irqsave(&step_lock, flags);
	running = false;
	remaining = 0;
	spin_unlock_irqrestore(&step_lock, flags);
	hrtimer_cancel(&step_timer);
	spin_lock_irqsave(&step_lock, flags);
	coils_off();
	spin_unlock_irqrestore(&step_lock, flags);
}

/* dev_lock 보유 */
static void step_move(const struct step_move *m)
{
	unsigned long flags;

	spin_lock_irqsave(&step_lock, flags);
	remaining = m->steps < 0 ? (u32)(-(s64)m->steps) : (u32)m->steps;
	direction = m->steps < 0 ? -1 : 1;
	interval_us = m->interval_us;
	if (!running) {
		running = true;
		/* 첫 스텝은 바로 (콜백이 처리) */
		hrtimer_start(&step_timer, ktime_set(0, 0), HRTIMER_MODE_REL);
	}
	/* 이미 돌고 있으면 다음 콜백부터 새 값으로 움직인다 */
	spin_unlock_irqrestore(&step_lock, flags);
}

static long step_ioctl(struct file *file, unsigned int cmd, unsigned long arg)
{
	struct step_move m;

	switch (cmd) {
	case STEP_IOC_MOVE:
		if (copy_from_user(&m, (void __user *)arg, sizeof(m)))
			return -EFAULT;
		if (m.interval_us < STEP_MIN_INTERVAL_US ||
		    m.interval_us > STEP_MAX_INTERVAL_US)
			return -EINVAL;
		break;
	case STEP_IOC_STOP:
		break;
	default:
		return -ENOTTY;
	}

	if (mutex_lock_interruptible(&dev_lock))
		return -ERESTARTSYS;
	if (cmd == STEP_IOC_MOVE && m.steps != 0)
		step_move(&m);
	else
		step_stop();
	mutex_unlock(&dev_lock);
	return 0;
}

static ssize_t step_write(struct file *file, const char __user *buf,
			  size_t length, loff_t *offset)
{
	unsigned char v[COILS];
	unsigned long flags;
	int i;

	if (length < COILS)
		return -EINVAL;
	if (copy_from_user(v, buf, COILS))
		return -EFAULT;
	if (mutex_lock_interruptible(&dev_lock))
		return -ERESTARTSYS;
	step_stop();
	spin_lock_irqsave(&step_lock, flags);
	for (i = 0; i < COILS; i++)
		gpio_set_value(coil_gpios[i], v[i] ? 1 : 0);
	spin_unlock_irqrestore(&step_lock, flags);
	mutex_unlock(&dev_lock);
	return length;
}

static int step_open(struct inode *inode, struct file *file)
{
	atomic_inc(&open_count);
	return nonseekable_open(inode, file);
}

static int step_release(struct inode *inode, struct file *file)
{
	if (atomic_dec_and_test(&open_count)) {
		mutex_lock(&dev_lock);
		step_stop();
		mutex_unlock(&dev_lock);
	}
	return 0;
}

static const struct file_operations step_fops = {
	.owner		= THIS_MODULE,
	.open		= step_open,
	.release	= step_release,
	.write		= step_write,
	.unlocked_ioctl	= step_ioctl,
	.llseek		= no_llseek,
};

static struct miscdevice step_dev = {
	.minor	= MISC_DYNAMIC_MINOR,
	.name	= DRV_NAME,
	.fops	= &step_fops,
};

static void free_gpios(void)
{
	while (coil_count > 0)
		gpio_free(coil_gpios[--coil_count]);
}

static int __init step_init(void)
{
	int i, err;

	for (i = 0; i < COILS; i++) {
		coil_gpios[i] = gpb0(i);
		if (!gpio_is_valid(coil_gpios[i])) {
			pr_err(DRV_NAME ": invalid GPIO %d\n", coil_gpios[i]);
			err = -ENODEV;
			goto fail;
		}
		err = gpio_request(coil_gpios[i], DRV_NAME);
		if (err) {
			pr_err(DRV_NAME ": gpio_request(%d) failed: %d\n",
			       coil_gpios[i], err);
			goto fail;
		}
		coil_count++;
		err = gpio_direction_output(coil_gpios[i], COIL_OFF);
		if (err)
			goto fail;
	}
	hrtimer_init(&step_timer, CLOCK_MONOTONIC, HRTIMER_MODE_REL);
	step_timer.function = step_fn;

	err = misc_register(&step_dev);
	if (err)
		goto fail;
	return 0;

fail:
	free_gpios();
	return err;
}

static void __exit step_exit(void)
{
	misc_deregister(&step_dev);
	mutex_lock(&dev_lock);
	step_stop();
	mutex_unlock(&dev_lock);
	free_gpios();
}

module_init(step_init);
module_exit(step_exit);
MODULE_LICENSE("GPL");
MODULE_AUTHOR("silent-dial");
MODULE_DESCRIPTION("SM9S5422 stepper: non-blocking move ioctl with hrtimer");
MODULE_VERSION("2.0");
