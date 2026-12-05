/*
 * sm9s5422_perivib — 진동 모터(ERM, GPB0[4]) 드라이버, silent-dial 수정판
 * 기준: docs/game-schema.md §7.1, include/silentdial_ioctl.h
 *
 * - hrtimer 소프트웨어 PWM: 켜짐/꺼짐 구간마다 gpio_set_value()로 핀을 토글한다.
 *   세기 0 / 100 이면 핀을 고정하고 PWM 타이머는 멈춘다.
 * - 패턴: 두 번째 hrtimer가 on_ms / off_ms 구간을 바꾸고, repeat 번 끝나면
 *   마지막 SET_DUTY 세기로 돌아간다 (repeat 0 = 무한).
 * - SET_DUTY / STOP / write 는 진행 중인 패턴을 취소하고 바로 적용한다.
 * - write(): 기존 동작 유지. 첫 바이트가 1(또는 '1')이면 세기 100, 아니면 0.
 *   printk 없음, 길이 제한 없음(첫 바이트만 읽음), 반환값 = length.
 * - 마지막 close 와 모듈 내림 때 타이머를 멈추고 핀을 끈다.
 *
 * 잠금: vib_lock(spinlock)이 출력 상태를, ioctl_lock(mutex)이 ioctl/write 끼리의
 * 순서를 지킨다. 패턴 타이머는 mutex 안에서만 cancel/start 하므로 콜백과 겹치지 않는다.
 * PWM 타이머는 pwm_running 플래그로 시작/정지를 정한다: 콜백은 플래그가 참일 때만
 * RESTART 하고, 밖에서는 플래그가 거짓일 때만 hrtimer_start 한다.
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

#define DRV_NAME		"sm9s5422_perivib"
#define VIB_DEFAULT_PERIOD_US	100	/* 10kHz, 12/04 실측에서 가장 조용함 */
#define VIB_MIN_PERIOD_US	50	/* 20kHz: 이보다 빠르면 IRQ 부하만 늘어남 */
#define VIB_MAX_PERIOD_US	100000	/* 10Hz */
#define VIB_MIN_HALF_NS		2000	/* 한 구간 최소 2us */

static int vib_gpio;

static DEFINE_SPINLOCK(vib_lock);
static DEFINE_MUTEX(ioctl_lock);
static atomic_t open_count = ATOMIC_INIT(0);

static struct hrtimer pwm_timer;
static struct hrtimer pat_timer;

/* vib_lock 으로 보호 */
static unsigned int base_duty;		/* 마지막 SET_DUTY (0..100) */
static unsigned int period_us = VIB_DEFAULT_PERIOD_US;
static bool pwm_running;
static bool pin_high;
static bool pat_active;
static bool pat_on_phase;
static struct vib_pattern pat;
static unsigned int pat_left;		/* 남은 반복 수, pat.repeat == 0 이면 무시 */

/* 3.10 에는 ms_to_ktime() 이 없다 */
static inline ktime_t ms_kt(unsigned int ms)
{
	return ns_to_ktime((u64)ms * NSEC_PER_MSEC);
}

static void set_pin(bool high)
{
	pin_high = high;
	gpio_set_value(vib_gpio, high ? 1 : 0);
}

/* 지금 걸려야 하는 세기 (vib_lock 보유) */
static unsigned int effective_duty(void)
{
	if (pat_active)
		return pat_on_phase ? pat.duty : 0;
	return base_duty;
}

static u64 half_ns(unsigned int duty, bool on)
{
	u64 period_ns = (u64)period_us * NSEC_PER_USEC;
	u64 ns = period_ns * (on ? duty : 100 - duty);

	do_div(ns, 100);
	return ns < VIB_MIN_HALF_NS ? VIB_MIN_HALF_NS : ns;
}

/* 세기가 바뀐 뒤 출력을 맞춘다 (vib_lock 보유) */
static void update_output(void)
{
	unsigned int duty = effective_duty();

	if (duty == 0 || duty >= 100) {
		/* PWM 콜백이 돌고 있으면 다음 구간에서 스스로 멈춘다. */
		set_pin(duty >= 100);
		return;
	}
	if (!pwm_running) {
		pwm_running = true;
		set_pin(true);
		hrtimer_start(&pwm_timer, ns_to_ktime(half_ns(duty, true)),
			      HRTIMER_MODE_REL);
	}
	/* 이미 돌고 있으면 다음 구간부터 새 세기가 적용된다. */
}

static enum hrtimer_restart pwm_timer_fn(struct hrtimer *t)
{
	unsigned long flags;
	unsigned int duty;
	enum hrtimer_restart ret = HRTIMER_RESTART;

	spin_lock_irqsave(&vib_lock, flags);
	duty = effective_duty();
	if (!pwm_running || duty == 0 || duty >= 100) {
		pwm_running = false;
		set_pin(duty >= 100);
		ret = HRTIMER_NORESTART;
	} else {
		set_pin(!pin_high);
		hrtimer_forward_now(t, ns_to_ktime(half_ns(duty, pin_high)));
	}
	spin_unlock_irqrestore(&vib_lock, flags);
	return ret;
}

static enum hrtimer_restart pat_timer_fn(struct hrtimer *t)
{
	unsigned long flags;
	unsigned int next_ms = 0;
	enum hrtimer_restart ret = HRTIMER_NORESTART;

	spin_lock_irqsave(&vib_lock, flags);
	if (!pat_active)
		goto out;
	if (pat_on_phase && pat.off_ms) {
		pat_on_phase = false;
		next_ms = pat.off_ms;
	} else {
		/* 한 주기(on + off) 끝 */
		if (pat.repeat && --pat_left == 0) {
			pat_active = false;	/* base_duty 로 돌아감 */
		} else {
			pat_on_phase = true;
			next_ms = pat.on_ms;
		}
	}
	update_output();
	if (pat_active) {
		hrtimer_forward_now(t, ms_kt(next_ms));
		ret = HRTIMER_RESTART;
	}
out:
	spin_unlock_irqrestore(&vib_lock, flags);
	return ret;
}

/* 진행 중인 패턴을 끝낸다. ioctl_lock 보유, vib_lock 미보유로 부른다. */
static void cancel_pattern(void)
{
	unsigned long flags;

	spin_lock_irqsave(&vib_lock, flags);
	pat_active = false;
	spin_unlock_irqrestore(&vib_lock, flags);
	hrtimer_cancel(&pat_timer);
}

static void set_duty(unsigned int duty)
{
	unsigned long flags;

	cancel_pattern();
	spin_lock_irqsave(&vib_lock, flags);
	base_duty = duty;
	update_output();
	spin_unlock_irqrestore(&vib_lock, flags);
}

/* 모두 멈추고 핀을 끈다. ioctl_lock 보유로 부른다. */
static void vib_off(void)
{
	unsigned long flags;

	cancel_pattern();
	spin_lock_irqsave(&vib_lock, flags);
	base_duty = 0;
	pwm_running = false;
	set_pin(false);
	spin_unlock_irqrestore(&vib_lock, flags);
	hrtimer_cancel(&pwm_timer);
	/* 콜백이 cancel 직전에 핀을 바꿨을 수 있으므로 한 번 더 끈다. */
	spin_lock_irqsave(&vib_lock, flags);
	set_pin(false);
	spin_unlock_irqrestore(&vib_lock, flags);
}

static int start_pattern(const struct vib_pattern *p)
{
	unsigned long flags;

	if (p->on_ms == 0 || p->duty > 100)
		return -EINVAL;
	cancel_pattern();
	spin_lock_irqsave(&vib_lock, flags);
	pat = *p;
	pat_left = p->repeat;
	pat_on_phase = true;
	pat_active = true;
	update_output();
	hrtimer_start(&pat_timer, ms_kt(p->on_ms), HRTIMER_MODE_REL);
	spin_unlock_irqrestore(&vib_lock, flags);
	return 0;
}

static long perivib_ioctl(struct file *file, unsigned int cmd, unsigned long arg)
{
	void __user *uarg = (void __user *)arg;
	struct vib_pattern p;
	unsigned long flags;
	__u32 period = 0;
	__u8 duty = 0;
	long ret = 0;

	if (_IOC_TYPE(cmd) != VIB_IOC_MAGIC)
		return -ENOTTY;

	switch (cmd) {
	case VIB_IOC_SET_DUTY:
		if (get_user(duty, (__u8 __user *)uarg))
			return -EFAULT;
		if (duty > 100)
			return -EINVAL;
		break;
	case VIB_IOC_SET_FREQ:
		if (get_user(period, (__u32 __user *)uarg))
			return -EFAULT;
		if (period < VIB_MIN_PERIOD_US || period > VIB_MAX_PERIOD_US)
			return -EINVAL;
		break;
	case VIB_IOC_PATTERN:
		if (copy_from_user(&p, uarg, sizeof(p)))
			return -EFAULT;
		break;
	case VIB_IOC_STOP:
		break;
	default:
		return -ENOTTY;
	}

	if (mutex_lock_interruptible(&ioctl_lock))
		return -ERESTARTSYS;
	switch (cmd) {
	case VIB_IOC_SET_DUTY:
		set_duty(duty);
		break;
	case VIB_IOC_SET_FREQ:
		spin_lock_irqsave(&vib_lock, flags);
		period_us = period;	/* 다음 구간부터 적용 */
		spin_unlock_irqrestore(&vib_lock, flags);
		break;
	case VIB_IOC_PATTERN:
		ret = start_pattern(&p);
		break;
	case VIB_IOC_STOP:
		vib_off();
		break;
	}
	mutex_unlock(&ioctl_lock);
	return ret;
}

static ssize_t perivib_write(struct file *file, const char __user *buf,
			     size_t length, loff_t *offset)
{
	char c;

	if (length == 0)
		return 0;
	/* 기존 드라이버는 cbuf[8]에 length 만큼 복사해 넘쳤다. 첫 바이트만 쓴다. */
	if (get_user(c, buf))
		return -EFAULT;
	if (mutex_lock_interruptible(&ioctl_lock))
		return -ERESTARTSYS;
	set_duty((c == 1 || c == '1') ? 100 : 0);
	mutex_unlock(&ioctl_lock);
	return length;
}

static int perivib_open(struct inode *inode, struct file *file)
{
	atomic_inc(&open_count);
	return nonseekable_open(inode, file);
}

static int perivib_release(struct inode *inode, struct file *file)
{
	if (atomic_dec_and_test(&open_count)) {
		mutex_lock(&ioctl_lock);
		vib_off();
		mutex_unlock(&ioctl_lock);
	}
	return 0;
}

static const struct file_operations perivib_fops = {
	.owner		= THIS_MODULE,
	.open		= perivib_open,
	.release	= perivib_release,
	.write		= perivib_write,
	.unlocked_ioctl	= perivib_ioctl,
	.llseek		= no_llseek,
};

static struct miscdevice perivib_dev = {
	.minor	= MISC_DYNAMIC_MINOR,
	.name	= DRV_NAME,
	.fops	= &perivib_fops,
};

static int __init perivib_init(void)
{
	int err;

	vib_gpio = gpb0(4);
	if (!gpio_is_valid(vib_gpio)) {
		pr_err(DRV_NAME ": invalid GPIO %d\n", vib_gpio);
		return -ENODEV;
	}
	err = gpio_request(vib_gpio, DRV_NAME);
	if (err) {
		pr_err(DRV_NAME ": gpio_request(%d) failed: %d\n", vib_gpio, err);
		return err;
	}
	err = gpio_direction_output(vib_gpio, 0);
	if (err)
		goto fail_gpio;

	hrtimer_init(&pwm_timer, CLOCK_MONOTONIC, HRTIMER_MODE_REL);
	pwm_timer.function = pwm_timer_fn;
	hrtimer_init(&pat_timer, CLOCK_MONOTONIC, HRTIMER_MODE_REL);
	pat_timer.function = pat_timer_fn;

	err = misc_register(&perivib_dev);
	if (err)
		goto fail_gpio;
	return 0;

fail_gpio:
	gpio_free(vib_gpio);
	return err;
}

static void __exit perivib_exit(void)
{
	misc_deregister(&perivib_dev);
	mutex_lock(&ioctl_lock);
	vib_off();
	mutex_unlock(&ioctl_lock);
	gpio_free(vib_gpio);
}

module_init(perivib_init);
module_exit(perivib_exit);
MODULE_LICENSE("GPL");
MODULE_AUTHOR("silent-dial");
MODULE_DESCRIPTION("SM9S5422 vibration motor: hrtimer software PWM + pattern ioctl");
MODULE_VERSION("2.0");
