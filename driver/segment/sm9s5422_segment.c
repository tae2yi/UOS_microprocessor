/*
 * sm9s5422_segment — 6자리 FND 드라이버, silent-dial 수정판
 * 기준: docs/project-overview.md §6 우선순위 3, docs/game-schema.md §8.2
 *
 * - hrtimer 가 2ms 마다 다음 자리로 넘어가며 6자리를 순환 표시한다 (한 바퀴 12ms, 약 83Hz).
 *   커널 mdelay 로 호출 스레드를 붙잡던 기존 방식(write 1회 29ms, 쓰는 동안만 켜짐)을 대체.
 * - write(): 기존 형식 그대로 6바이트 이진 코드 0..15, 왼쪽 자리부터 (ASCII 아님).
 *   표시할 값만 바꾸고 바로 반환한다. length < 6 이면 -EINVAL, 6 넘게 오면 앞 6바이트만 쓰고
 *   반환값은 length (Java FileOutputStream 이 반복하지 않도록).
 *   16 이상 코드는 기존 보드 드라이버처럼 '8.'(모든 획)으로 표시한다.
 * - 첫 write 부터 표시를 시작하고, 마지막 close 때 타이머를 멈추고 표시를 끈다.
 * - 핀: 자리 선택 GPG1[0..4], GPG1[6] (active low, GPG1[5]는 쓰지 않음),
 *   데이터 GPE0[0..7] = a,b,c,d,e,f,g,dp (high = 켜짐). week4/week10 소스와 같다.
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

#define DRV_NAME	"sm9s5422_segment"
#define DIGITS		6
#define LINES		8
#define SCAN_NS		(2 * NSEC_PER_MSEC)

/* week10 Getsegmentcode_base() 의 패턴을 비트로 옮긴 것 (bit0 = a ... bit7 = dp) */
static const u8 seg_code[16] = {
	0x3f, 0x06, 0x5b, 0x4f, 0x66, 0x6d, 0x7c, 0x27,	/* 0..7 */
	0x7f, 0x6f, 0xf7, 0xff, 0xb9, 0xbf, 0xf9, 0xf1,	/* 8, 9, A..F 자리 */
};
#define SEG_ALL		0xff	/* 16 이상: '8.' */

static const unsigned int select_pins[DIGITS] = { 0, 1, 2, 3, 4, 6 };
static int select_gpios[DIGITS];
static int data_gpios[LINES];
static int select_count, data_count;	/* 잡은 GPIO 수 (실패 시 정리용) */

static DEFINE_SPINLOCK(seg_lock);
static DEFINE_MUTEX(dev_lock);
static atomic_t open_count = ATOMIC_INIT(0);
static struct hrtimer scan_timer;

/* seg_lock 으로 보호 */
static u8 shown[DIGITS];	/* 자리별 획 비트 */
static unsigned int cur_digit;
static bool scanning;

static void blank_all(void)
{
	int i;

	for (i = 0; i < DIGITS; i++)
		gpio_set_value(select_gpios[i], 1);
	for (i = 0; i < LINES; i++)
		gpio_set_value(data_gpios[i], 0);
}

static enum hrtimer_restart scan_fn(struct hrtimer *t)
{
	enum hrtimer_restart ret = HRTIMER_NORESTART;
	unsigned long flags;
	unsigned int next;
	u8 bits;
	int i;

	spin_lock_irqsave(&seg_lock, flags);
	if (!scanning)
		goto out;
	/* 지금 자리를 끄고 데이터를 바꾼 뒤 다음 자리를 켠다 (잔상 방지) */
	gpio_set_value(select_gpios[cur_digit], 1);
	next = (cur_digit + 1) % DIGITS;
	bits = shown[next];
	for (i = 0; i < LINES; i++)
		gpio_set_value(data_gpios[i], (bits >> i) & 1);
	gpio_set_value(select_gpios[next], 0);
	cur_digit = next;
	hrtimer_forward_now(t, ns_to_ktime(SCAN_NS));
	ret = HRTIMER_RESTART;
out:
	spin_unlock_irqrestore(&seg_lock, flags);
	return ret;
}

/* dev_lock 보유 */
static void stop_scan(void)
{
	unsigned long flags;

	spin_lock_irqsave(&seg_lock, flags);
	scanning = false;
	spin_unlock_irqrestore(&seg_lock, flags);
	hrtimer_cancel(&scan_timer);
	spin_lock_irqsave(&seg_lock, flags);
	blank_all();
	spin_unlock_irqrestore(&seg_lock, flags);
}

static ssize_t segment_write(struct file *file, const char __user *buf,
			     size_t length, loff_t *offset)
{
	unsigned char in[DIGITS];
	u8 bits[DIGITS];
	unsigned long flags;
	int i;

	if (length < DIGITS)
		return -EINVAL;
	if (copy_from_user(in, buf, DIGITS))
		return -EFAULT;
	for (i = 0; i < DIGITS; i++)
		bits[i] = in[i] < 16 ? seg_code[in[i]] : SEG_ALL;

	if (mutex_lock_interruptible(&dev_lock))
		return -ERESTARTSYS;
	spin_lock_irqsave(&seg_lock, flags);
	memcpy(shown, bits, sizeof(shown));
	if (!scanning) {
		scanning = true;
		cur_digit = DIGITS - 1;	/* 첫 콜백이 0번 자리부터 켠다 */
		hrtimer_start(&scan_timer, ktime_set(0, 0), HRTIMER_MODE_REL);
	}
	spin_unlock_irqrestore(&seg_lock, flags);
	mutex_unlock(&dev_lock);
	return length;
}

static int segment_open(struct inode *inode, struct file *file)
{
	atomic_inc(&open_count);
	return nonseekable_open(inode, file);
}

static int segment_release(struct inode *inode, struct file *file)
{
	if (atomic_dec_and_test(&open_count)) {
		mutex_lock(&dev_lock);
		stop_scan();
		mutex_unlock(&dev_lock);
	}
	return 0;
}

static const struct file_operations segment_fops = {
	.owner		= THIS_MODULE,
	.open		= segment_open,
	.release	= segment_release,
	.write		= segment_write,
	.llseek		= no_llseek,
};

static struct miscdevice segment_dev = {
	.minor	= MISC_DYNAMIC_MINOR,
	.name	= DRV_NAME,
	.fops	= &segment_fops,
};

static int request_output(int gpio, const char *label, int initial)
{
	int err;

	if (!gpio_is_valid(gpio)) {
		pr_err(DRV_NAME ": %s invalid GPIO %d\n", label, gpio);
		return -ENODEV;
	}
	err = gpio_request(gpio, label);
	if (err) {
		pr_err(DRV_NAME ": %s gpio_request(%d) failed: %d\n", label, gpio, err);
		return err;
	}
	err = gpio_direction_output(gpio, initial);
	if (err)
		gpio_free(gpio);
	return err;
}

static void free_gpios(void)
{
	while (data_count > 0)
		gpio_free(data_gpios[--data_count]);
	while (select_count > 0)
		gpio_free(select_gpios[--select_count]);
}

static int __init segment_init(void)
{
	int i, err;

	/* 자리 선택을 먼저 꺼진 상태(1)로 잡은 뒤 데이터 핀을 잡는다 */
	for (i = 0; i < DIGITS; i++) {
		select_gpios[i] = gpg1(select_pins[i]);
		err = request_output(select_gpios[i], "segment-select", 1);
		if (err)
			goto fail;
		select_count++;
	}
	for (i = 0; i < LINES; i++) {
		data_gpios[i] = gpe0(i);
		err = request_output(data_gpios[i], "segment-data", 0);
		if (err)
			goto fail;
		data_count++;
	}
	hrtimer_init(&scan_timer, CLOCK_MONOTONIC, HRTIMER_MODE_REL);
	scan_timer.function = scan_fn;

	err = misc_register(&segment_dev);
	if (err)
		goto fail;
	return 0;

fail:
	free_gpios();
	return err;
}

static void __exit segment_exit(void)
{
	misc_deregister(&segment_dev);
	mutex_lock(&dev_lock);
	stop_scan();
	mutex_unlock(&dev_lock);
	free_gpios();
}

module_init(segment_init);
module_exit(segment_exit);
MODULE_LICENSE("GPL");
MODULE_AUTHOR("silent-dial");
MODULE_DESCRIPTION("SM9S5422 six-digit FND, hrtimer multiplexed refresh");
MODULE_VERSION("2.0");
