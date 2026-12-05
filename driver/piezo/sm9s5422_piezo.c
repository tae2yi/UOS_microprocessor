/*
 * sm9s5422_piezo — 피에조 드라이버, silent-dial 수정판
 * 기준: docs/project-overview.md §6 우선순위 4, include/silentdial_ioctl.h
 *
 * - 하드웨어 PWM2 (GPB2[2] = TOUT2). DTS 노드 sm9s5422_piezo
 *   (compatible "sm9s5422-piezo", pwm_id = <2>, pinctrl peri_piezo)에 붙는 platform driver 라서
 *   probe 때 pinctrl 이 핀을 TOUT2 기능으로 바꾼다.
 * - 음 번호 0..23 = C4(261.63Hz)부터 반음씩 B5(987.77Hz)까지 평균율, duty 50%.
 * - PIEZO_IOC_TONE {note, ms}: 소리를 켜고 바로 반환, ms 뒤 hrtimer 가 끈다
 *   (끄는 일은 workqueue 에서). 새 소리는 진행 중인 소리를 바꾼다.
 *   ms == 0 이면 아무것도 하지 않고 0 반환 (앱이 수정 드라이버인지 확인하는 용도,
 *   진행 중인 소리는 그대로). note > 23 이면 -EINVAL, ms > 60000 이면 -EINVAL.
 * - write(int note): 기존 동작 유지 — 500ms 울리고 그동안 블록. 반환값은 length
 *   (기존은 0). length 1..3 이면 첫 바이트를 음 번호로 쓴다.
 * - 마지막 close 와 드라이버 내림 때 소리를 끈다.
 */
#include <linux/atomic.h>
#include <linux/delay.h>
#include <linux/err.h>
#include <linux/fs.h>
#include <linux/hrtimer.h>
#include <linux/init.h>
#include <linux/ktime.h>
#include <linux/miscdevice.h>
#include <linux/module.h>
#include <linux/mutex.h>
#include <linux/of.h>
#include <linux/platform_device.h>
#include <linux/pwm.h>
#include <linux/uaccess.h>
#include <linux/workqueue.h>

#include "silentdial_ioctl.h"

#define DRV_NAME	"sm9s5422_piezo"
#define NOTES		24
#define LEGACY_MS	500
#define MAX_TONE_MS	60000

/* 주기 ns, 평균율 A4 = 440Hz */
static const unsigned int note_period_ns[NOTES] = {
	3822256,	/*  0 C4    261.63 Hz */
	3607730,	/*  1 C#4   277.18 Hz */
	3405243,	/*  2 D4    293.66 Hz */
	3214122,	/*  3 D#4   311.13 Hz */
	3033727,	/*  4 E4    329.63 Hz */
	2863457,	/*  5 F4    349.23 Hz */
	2702743,	/*  6 F#4   369.99 Hz */
	2551050,	/*  7 G4    392.00 Hz */
	2407871,	/*  8 G#4   415.30 Hz */
	2272727,	/*  9 A4    440.00 Hz */
	2145169,	/* 10 A#4   466.16 Hz */
	2024770,	/* 11 B4    493.88 Hz */
	1911128,	/* 12 C5    523.25 Hz */
	1803865,	/* 13 C#5   554.37 Hz */
	1702622,	/* 14 D5    587.33 Hz */
	1607061,	/* 15 D#5   622.25 Hz */
	1516863,	/* 16 E5    659.26 Hz */
	1431728,	/* 17 F5    698.46 Hz */
	1351372,	/* 18 F#5   739.99 Hz */
	1275525,	/* 19 G5    783.99 Hz */
	1203935,	/* 20 G#5   830.61 Hz */
	1136364,	/* 21 A5    880.00 Hz */
	1072584,	/* 22 A#5   932.33 Hz */
	1012385,	/* 23 B5    987.77 Hz */
};

static struct pwm_device *pwm;
static DEFINE_MUTEX(tone_lock);		/* pwm 조작과 stop_timer 시작을 묶는다 */
static atomic_t open_count = ATOMIC_INIT(0);
static struct hrtimer stop_timer;
static struct work_struct stop_work;
static bool sounding;			/* tone_lock 보호 */
static ktime_t tone_end;		/* tone_lock 보호: 지금 소리가 끝날 시각 */

/* tone_lock 보유 */
static void tone_off(void)
{
	if (sounding) {
		pwm_config(pwm, 0, note_period_ns[0]);
		pwm_disable(pwm);
		sounding = false;
	}
}

/* tone_lock 보유 */
static int tone_on(unsigned int note, unsigned int ms)
{
	unsigned int period = note_period_ns[note];
	int err;

	err = pwm_config(pwm, period / 2, period);
	if (err)
		return err;
	err = pwm_enable(pwm);
	if (err)
		return err;
	sounding = true;
	tone_end = ktime_add_ns(ktime_get(), (u64)ms * NSEC_PER_MSEC);
	hrtimer_start(&stop_timer, tone_end, HRTIMER_MODE_ABS);
	return 0;
}

static enum hrtimer_restart stop_timer_fn(struct hrtimer *t)
{
	schedule_work(&stop_work);
	return HRTIMER_NORESTART;
}

static void stop_work_fn(struct work_struct *w)
{
	mutex_lock(&tone_lock);
	/* 그사이 새 소리가 끝 시각을 늦췄으면 끄지 않는다 (그 소리의 타이머가 다시 부른다) */
	if (ktime_compare(ktime_get(), tone_end) >= 0)
		tone_off();
	mutex_unlock(&tone_lock);
}

/* 지금 소리를 끄고 타이머·work 를 정리한다. tone_lock 미보유로 부른다. */
static void tone_stop_sync(void)
{
	hrtimer_cancel(&stop_timer);
	cancel_work_sync(&stop_work);
	mutex_lock(&tone_lock);
	hrtimer_cancel(&stop_timer);
	tone_off();
	mutex_unlock(&tone_lock);
}

static long piezo_ioctl(struct file *file, unsigned int cmd, unsigned long arg)
{
	struct piezo_tone tone;
	long ret;

	if (cmd != PIEZO_IOC_TONE)
		return -ENOTTY;
	if (copy_from_user(&tone, (void __user *)arg, sizeof(tone)))
		return -EFAULT;
	if (tone.note >= NOTES || tone.ms > MAX_TONE_MS)
		return -EINVAL;
	if (tone.ms == 0)
		return 0;	/* 수정 드라이버 확인용: 아무것도 하지 않음 */
	if (mutex_lock_interruptible(&tone_lock))
		return -ERESTARTSYS;
	ret = tone_on(tone.note, tone.ms);
	mutex_unlock(&tone_lock);
	return ret;
}

static ssize_t piezo_write(struct file *file, const char __user *buf,
			   size_t length, loff_t *offset)
{
	unsigned int note;
	int value;
	u8 byte;
	int err;

	if (length == 0)
		return 0;
	if (length >= sizeof(int)) {
		if (copy_from_user(&value, buf, sizeof(int)))
			return -EFAULT;
		if (value < 0)
			return -EINVAL;
		note = value;
	} else {
		if (get_user(byte, (const u8 __user *)buf))
			return -EFAULT;
		note = byte;
	}
	if (note >= NOTES)
		return -EINVAL;

	if (mutex_lock_interruptible(&tone_lock))
		return -ERESTARTSYS;
	err = tone_on(note, LEGACY_MS);
	mutex_unlock(&tone_lock);
	if (err)
		return err;
	/* 기존 드라이버처럼 소리가 끝날 때까지 블록 (mdelay 대신 sleep) */
	msleep(LEGACY_MS);
	return length;
}

static int piezo_open(struct inode *inode, struct file *file)
{
	atomic_inc(&open_count);
	return nonseekable_open(inode, file);
}

static int piezo_release(struct inode *inode, struct file *file)
{
	if (atomic_dec_and_test(&open_count))
		tone_stop_sync();
	return 0;
}

static const struct file_operations piezo_fops = {
	.owner		= THIS_MODULE,
	.open		= piezo_open,
	.release	= piezo_release,
	.write		= piezo_write,
	.unlocked_ioctl	= piezo_ioctl,
	.llseek		= no_llseek,
};

static struct miscdevice piezo_dev = {
	.minor	= MISC_DYNAMIC_MINOR,
	.name	= DRV_NAME,
	.fops	= &piezo_fops,
};

static int piezo_probe(struct platform_device *pdev)
{
	u32 pwm_id = 2;
	int err;

	if (pdev->dev.of_node)
		of_property_read_u32(pdev->dev.of_node, "pwm_id", &pwm_id);

	pwm = pwm_request(pwm_id, DRV_NAME);
	if (IS_ERR(pwm)) {
		err = PTR_ERR(pwm);
		dev_err(&pdev->dev, "pwm_request(%u) failed: %d\n", pwm_id, err);
		pwm = NULL;
		return err;
	}
	pwm_disable(pwm);

	hrtimer_init(&stop_timer, CLOCK_MONOTONIC, HRTIMER_MODE_ABS);
	stop_timer.function = stop_timer_fn;
	INIT_WORK(&stop_work, stop_work_fn);

	err = misc_register(&piezo_dev);
	if (err) {
		pwm_free(pwm);
		pwm = NULL;
		return err;
	}
	return 0;
}

static int piezo_remove(struct platform_device *pdev)
{
	misc_deregister(&piezo_dev);
	tone_stop_sync();
	pwm_free(pwm);
	pwm = NULL;
	return 0;
}

static const struct of_device_id piezo_of_match[] = {
	{ .compatible = "sm9s5422-piezo" },
	{ }
};
MODULE_DEVICE_TABLE(of, piezo_of_match);

static struct platform_driver piezo_driver = {
	.probe	= piezo_probe,
	.remove	= piezo_remove,
	.driver	= {
		.name		= DRV_NAME,
		.owner		= THIS_MODULE,
		.of_match_table	= piezo_of_match,
	},
};

module_platform_driver(piezo_driver);
MODULE_LICENSE("GPL");
MODULE_AUTHOR("silent-dial");
MODULE_DESCRIPTION("SM9S5422 piezo on PWM2: tone ioctl with hrtimer stop");
MODULE_VERSION("2.0");
