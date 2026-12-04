/* sm9check: HBE-SM9-Smart 보드 점검 도구 (adb shell에서 실행)
 * 사용법: ./sm9check <명령> [인자...]   (인자 없이 실행하면 도움말)
 */
#define _GNU_SOURCE
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <fcntl.h>
#include <time.h>
#include <math.h>
#include <sched.h>
#include <errno.h>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <pthread.h>
#include <stdint.h>
#ifdef __ARM_NEON
#include <arm_neon.h>
#endif

#define ADC_FMT  "/sys/devices/12d10000.adc/iio:device0/in_voltage%d_raw"   /* 매뉴얼 경로 */
#define ADC_FMT2 "/sys/bus/iio/devices/iio:device0/in_voltage%d_raw"       /* 표준 경로(대체) */
#define VIB_DEV "/dev/sm9s5422_perivib"
#define SHT_DEV "/dev/sm9s5422_sht20"
#define BTN_DEV "/dev/sm9s5422_interrupt"

static double now_us(void){ struct timespec t; clock_gettime(CLOCK_MONOTONIC,&t); return t.tv_sec*1e6+t.tv_nsec/1e3; }
static void add_ns(struct timespec *t,long ns){ t->tv_nsec+=ns; while(t->tv_nsec>=1000000000L){t->tv_nsec-=1000000000L;t->tv_sec++;} }
static void sleep_until(struct timespec *t){ while(clock_nanosleep(CLOCK_MONOTONIC,TIMER_ABSTIME,t,NULL)==EINTR); }

static int adc_open(int ch){ char p[128]; int fd;
  snprintf(p,sizeof p,ADC_FMT,ch); fd=open(p,O_RDONLY); if(fd>=0) return fd;
  snprintf(p,sizeof p,ADC_FMT2,ch); return open(p,O_RDONLY); }
static int adc_pread(int fd){ char b[16]; int n=pread(fd,b,sizeof b-1,0); if(n<=0) return -1; b[n]=0; return atoi(b); }
static int adc_reopen(int ch){ int fd=adc_open(ch); if(fd<0) return -1; int v=adc_pread(fd); close(fd); return v; }

static void cmd_adc(void){
  int ch; printf("ch : raw\n");
  for(ch=0;ch<8;ch++){ int v=adc_reopen(ch); if(v>=0) printf("%2d : %d\n",ch,v); }
}

static void cmd_adcwatch(int ms,int sec){
  int ch, fds[8]; double end=now_us()+sec*1e6;
  for(ch=0;ch<8;ch++) fds[ch]=adc_open(ch);
  printf("t(s)  "); for(ch=0;ch<8;ch++) if(fds[ch]>=0) printf("  ch%d",ch); printf("\n");
  double t0=now_us();
  while(now_us()<end){
    printf("%5.1f ",(now_us()-t0)/1e6);
    for(ch=0;ch<8;ch++) if(fds[ch]>=0) printf(" %5d",adc_pread(fds[ch]));
    printf("\n"); fflush(stdout); usleep(ms*1000);
  }
}

static void cmd_adcrate(int ch,int n){
  int i, fd=adc_open(ch); if(fd<0){ perror("adc open"); return; }
  double sum=0,sq=0,worst=0; int mn=1<<30,mx=-1;
  double t0=now_us();
  for(i=0;i<n;i++){
    double a=now_us(); int v=adc_pread(fd); double d=now_us()-a;
    if(d>worst) worst=d; if(v<mn) mn=v; if(v>mx) mx=v; sum+=v; sq+=(double)v*v;
  }
  double tot=now_us()-t0; close(fd);
  double mean=sum/n, sd=sqrt(sq/n-mean*mean);
  printf("[ch%d, fd 유지(pread)] %d회: 평균 %.1f us/회 (최대 %.1f us) => 최대 약 %.0f Hz\n",ch,n,tot/n,worst,n/(tot/1e6));
  printf("  값: min %d  max %d  평균 %.1f  표준편차 %.2f  (가만히 둔 상태라면 이것이 노이즈)\n",mn,mx,mean,sd);
  t0=now_us(); for(i=0;i<n;i++) adc_reopen(ch); tot=now_us()-t0;
  printf("[ch%d, 매번 fopen/close (매뉴얼 방식)] 평균 %.1f us/회\n",ch,tot/n);
}

static void cmd_jitter(int ms,int n){
  int i; double prev,worst=0,sum=0;
  printf("usleep(%d ms) 반복 %d회 (상대 대기, 일반 스레드)\n",ms,n);
  prev=now_us();
  for(i=0;i<n;i++){ usleep(ms*1000); double t=now_us(),d=t-prev-ms*1000; prev=t; sum+=d; if(d>worst) worst=d; }
  printf("  평균 지연 +%.0f us, 최악 +%.0f us\n",sum/n,worst);
  struct timespec next; clock_gettime(CLOCK_MONOTONIC,&next); worst=0; sum=0;
  for(i=0;i<n;i++){ add_ns(&next,ms*1000000L); sleep_until(&next);
    struct timespec t; clock_gettime(CLOCK_MONOTONIC,&t);
    double d=(t.tv_sec-next.tv_sec)*1e6+(t.tv_nsec-next.tv_nsec)/1e3; sum+=d; if(d>worst) worst=d; }
  printf("clock_nanosleep 절대시각 %d ms 주기: 평균 늦음 %.0f us, 최악 %.0f us\n",ms,sum/n,worst);
}

static int vib_fd=-1;
static void vib(int on){ char c=on?1:0; if(write(vib_fd,&c,1)<0){} }
static int vib_open(void){ vib_fd=open(VIB_DEV,O_WRONLY); if(vib_fd<0){ perror(VIB_DEV); return -1; } vib(0); return 0; }

/* 사용자 공간 소프트웨어 PWM: 커널 수정 전에 '세기 차이가 느껴지는지' 확인용 */
static void vib_pwm(int duty,int hz,int ms){
  long period=1000000000L/hz, on_ns=period*duty/100;
  struct timespec t; clock_gettime(CLOCK_MONOTONIC,&t);
  double end=now_us()+ms*1000.0;
  while(now_us()<end){
    struct timespec s=t;
    if(on_ns>0){ vib(1); add_ns(&s,on_ns); sleep_until(&s); }
    if(on_ns<period){ vib(0); }
    add_ns(&t,period); sleep_until(&t);
  }
  vib(0);
}

static void rt(void){ struct sched_param p={.sched_priority=50}; if(sched_setscheduler(0,SCHED_FIFO,&p)==0) printf("(SCHED_FIFO 적용)\n"); }

static void cmd_vibpwm(int duty,int hz,int sec){ if(vib_open()) return; rt();
  printf("PWM duty %d%%, %d Hz, %d초\n",duty,hz,sec); vib_pwm(duty,hz,sec*1000); }

/* write(1)/write(0) 한 번에 걸리는 시간. 드라이버가 느리면 소프트웨어 PWM이 무너짐 */
static void cmd_vibwr(int n){ int i; if(vib_open()) return; rt();
  double on_sum=0,on_max=0,off_sum=0,off_max=0;
  for(i=0;i<n;i++){
    double a=now_us(); vib(1); double b=now_us(); vib(0); double c=now_us();
    on_sum+=b-a; off_sum+=c-b; if(b-a>on_max) on_max=b-a; if(c-b>off_max) off_max=c-b;
    usleep(2000);
  }
  printf("write %d회: 켜기 평균 %.1f us (최대 %.1f), 끄기 평균 %.1f us (최대 %.1f)\n",n,on_sum/n,on_max,off_sum/n,off_max);
}

static void cmd_vibsteps(int hz){ int d; if(vib_open()) return; rt();
  int ds[]={20,30,40,50,60,70,80,100};
  for(d=0;d<8;d++){ printf("단계 %d: duty %d%% (1.5초)\n",d+1,ds[d]); fflush(stdout); vib_pwm(ds[d],hz,1500); usleep(800000); }
}

/* 같은 duty에서 PWM 주파수만 바꿔 소리/진동 비교 (PWM 소리 vs 모터 회전 소리 구분) */
static void cmd_vibfreq(int duty){ int i; if(vib_open()) return; rt();
  int hz[]={30,50,100,200,500,1000};
  printf("기준: 100%% (PWM 없음, 모터 회전 소리만)\n"); fflush(stdout); vib(1); usleep(1500000); vib(0); usleep(1000000);
  for(i=0;i<6;i++){ printf("%d번: duty %d%%, %d Hz (1.5초)\n",i+1,duty,hz[i]); fflush(stdout); vib_pwm(duty,hz[i],1500); usleep(1000000); }
}

/* 바쁜 대기 PWM: sleep 지연(~0.1ms) 없이 kHz 대역 PWM을 흉내 냄 (커널 hrtimer PWM 미리 듣기용).
   write 1회가 약 30us라 on/off 구간이 각각 40us 이상이어야 의미 있음 */
static void vib_pwm_busy(int duty,int hz,int ms){
  double period=1e6/hz, on=period*duty/100, t=now_us(), end=t+ms*1000.0;
  while(t<end){
    if(on>0){ vib(1); while(now_us()<t+on); }
    if(on<period){ vib(0); }
    t+=period; while(now_us()<t);
  }
  vib(0);
}
static void cmd_vibhf(int duty){ int i; if(vib_open()) return; rt();
  int hz[]={1000,2000,5000,10000};
  printf("바쁜 대기 PWM, duty %d%%\n",duty);
  for(i=0;i<4;i++){ printf("%d번: %d Hz (1.5초)\n",i+1,hz[i]); fflush(stdout); vib_pwm_busy(duty,hz[i],1500); usleep(1000000); }
  printf("비교: 같은 duty, 1000Hz 단계 (2초)\n"); fflush(stdout); vib_pwm_busy(duty,1000,2000);
}

/* 다이얼 '틱' 후보: 짧은 펄스 길이 차이. ERM 모터는 기동이 느려 펄스 길이 자체가 세기 차이가 됨 */
static void cmd_vibticks(void){ int i,k; if(vib_open()) return; rt();
  int ms[]={5,10,15,20,30,40,60,80};
  for(i=0;i<8;i++){ printf("펄스 %d ms x 5회\n",ms[i]); fflush(stdout);
    for(k=0;k<5;k++){ vib(1); usleep(ms[i]*1000); vib(0); usleep(300000); } usleep(700000); }
}

/* 1kHz 이상은 sleep 지연 때문에 바쁜 대기 PWM 사용 */
static void vibp(int duty,int hz,int ms){ if(hz>=1000) vib_pwm_busy(duty,hz,ms); else vib_pwm(duty,hz,ms); }

static void cmd_vibab(int a,int b,int hz){ int k; if(vib_open()) return; rt();
  printf("블라인드 비교: duty %d%% vs %d%% 를 무작위 순서로 6쌍. 각 쌍마다 어느 쪽이 셌는지 적어두세요.\n",a,b);
  srand(time(NULL));
  char ans[7]={0};
  for(k=0;k<6;k++){ int sw=rand()&1; /* sw=1: 첫번째=A */
    ans[k]=(sw ? (a>b) : (b>a)) ? '1' : '2';
    printf("쌍 %d: 첫번째...",k+1); fflush(stdout); vibp(sw?a:b,hz,500); usleep(600000);
    printf(" 두번째\n"); fflush(stdout); vibp(sw?b:a,hz,500); usleep(1500000); }
  printf("정답(각 쌍에서 더 센 쪽): ");
  for(k=0;k<6;k++) printf("%c ",ans[k]);
  printf("\n");
}

static void cmd_bench(void){
  double t0=now_us(); volatile unsigned long x=1; long i;
  for(i=0;i<200000000L;i++) x=x*1103515245UL+12345UL;
  double t=now_us()-t0; printf("정수 연산 2억회: %.0f ms\n",t/1000);
  size_t sz=64<<20; char *a=malloc(sz),*b=malloc(sz); memset(a,1,sz); memset(b,0,sz);
  /* 결과를 쓰지 않으면 컴파일러가 memcpy를 지워 버리므로 메모리 배리어 + 결과 검사 */
  t0=now_us(); for(i=0;i<10;i++){ a[i]=(char)i; memcpy(b,a,sz); __asm__ volatile("" ::: "memory"); } t=now_us()-t0;
  printf("memcpy 대역폭: %.0f MB/s (검사 %d)\n",(10.0*sz/1048576)/(t/1e6),b[9]); free(a); free(b);
}

/* ---- CPU/RAM 성능 (3D 게임 예산용) ----
 * 이 보드는 big.LITTLE: cpu0~3 = Cortex-A7(KFC, 1.0~1.6GHz), cpu4~7 = Cortex-A15(최대 2.2GHz).
 * 평소 cpu4~7은 꺼져 있고, 핫플러그가 켜 주는지는 cpuload로 확인한다. */
/* 결과를 외부 링크 전역에 써야 컴파일러가 연산을 시간 측정(clock_gettime) 뒤로 옮기지 못함 */
volatile float g_fsink; volatile long g_lsink;
#define f_sink g_fsink
#define l_sink g_lsink
static int rd_int(const char *p){ char b[32]; int fd=open(p,O_RDONLY),n; if(fd<0) return -1; n=read(fd,b,31); close(fd); if(n<=0) return -1; b[n]=0; return atoi(b); }
static void rd_str(const char *p,char *o,int sz){ int fd=open(p,O_RDONLY),n=-1; if(fd>=0){ n=read(fd,o,sz-1); close(fd); } if(n<0) n=0; o[n]=0; while(n&&(o[n-1]=='\n'||o[n-1]=='\r')) o[--n]=0; }
static int cpu_freq(int c){ char p[96]; snprintf(p,sizeof p,"/sys/devices/system/cpu/cpu%d/cpufreq/scaling_cur_freq",c); return rd_int(p); }
static int soc_temp(void){ return rd_int("/sys/class/thermal/thermal_zone0/temp")/1000; }
static int pin_cpu(int c){ cpu_set_t s; CPU_ZERO(&s); CPU_SET(c,&s); return sched_setaffinity(0,sizeof s,&s); }

/* 독립 누적기 8개: 지연이 아닌 처리량을 잰다. 반복당 16 flop (VFP 스칼라) */
__attribute__((noinline)) static float flop_scalar(long n){
  /* 시작값이 컴파일 때 알려지면(1.0) 1*m+k=1.0 이 고정점이라 루프 전체가 상수로 접혀 사라짐 -> 실행 중 값으로 시작 */
  float a0=g_fsink+1.5f,a1=a0+0.1f,a2=a0+0.2f,a3=a0+0.3f,a4=a0+0.4f,a5=a0+0.5f,a6=a0+0.6f,a7=a0+0.7f; const float m=0.999999f,k=1e-6f; long i;
  for(i=0;i<n;i++){ a0=a0*m+k; a1=a1*m+k; a2=a2*m+k; a3=a3*m+k; a4=a4*m+k; a5=a5*m+k; a6=a6*m+k; a7=a7*m+k; }
  return a0+a1+a2+a3+a4+a5+a6+a7;
}
/* NEON 4-lane 곱셈-덧셈 8개: 반복당 64 flop */
__attribute__((noinline)) static float flop_neon(long n){
#ifdef __ARM_NEON
  float32x4_t a0=vdupq_n_f32(g_fsink+1.5f),d=vdupq_n_f32(0.1f),a1=vaddq_f32(a0,d),a2=vaddq_f32(a1,d),a3=vaddq_f32(a2,d),
    a4=vaddq_f32(a3,d),a5=vaddq_f32(a4,d),a6=vaddq_f32(a5,d),a7=vaddq_f32(a6,d), m=vdupq_n_f32(0.999999f), k=vdupq_n_f32(1e-6f); long i;
  for(i=0;i<n;i++){ a0=vmlaq_f32(k,a0,m); a1=vmlaq_f32(k,a1,m); a2=vmlaq_f32(k,a2,m); a3=vmlaq_f32(k,a3,m);
                    a4=vmlaq_f32(k,a4,m); a5=vmlaq_f32(k,a5,m); a6=vmlaq_f32(k,a6,m); a7=vmlaq_f32(k,a7,m); }
  a0=vaddq_f32(vaddq_f32(vaddq_f32(a0,a1),vaddq_f32(a2,a3)),vaddq_f32(vaddq_f32(a4,a5),vaddq_f32(a6,a7)));
  return vgetq_lane_f32(a0,0)+vgetq_lane_f32(a0,3);
#else
  return flop_scalar(n*4);
#endif
}
/* 정점 변환 out = M * in (열 우선 4x4, 게임에서 CPU로 행렬 곱할 때의 비용) */
__attribute__((noinline)) static void xform_scalar(const float *M,const float *in,float *out,int n){ int i;
  for(i=0;i<n;i++){ float x=in[4*i],y=in[4*i+1],z=in[4*i+2],w=in[4*i+3];
    out[4*i]  =M[0]*x+M[4]*y+M[8]*z +M[12]*w; out[4*i+1]=M[1]*x+M[5]*y+M[9]*z +M[13]*w;
    out[4*i+2]=M[2]*x+M[6]*y+M[10]*z+M[14]*w; out[4*i+3]=M[3]*x+M[7]*y+M[11]*z+M[15]*w; } }
__attribute__((noinline)) static void xform_neon(const float *M,const float *in,float *out,int n){
#ifdef __ARM_NEON
  float32x4_t c0=vld1q_f32(M),c1=vld1q_f32(M+4),c2=vld1q_f32(M+8),c3=vld1q_f32(M+12); int i;
  for(i=0;i<n;i++){ float32x4_t v=vld1q_f32(in+4*i), r=vmulq_lane_f32(c0,vget_low_f32(v),0);
    r=vmlaq_lane_f32(r,c1,vget_low_f32(v),1); r=vmlaq_lane_f32(r,c2,vget_high_f32(v),0); r=vmlaq_lane_f32(r,c3,vget_high_f32(v),1);
    vst1q_f32(out+4*i,r); }
#else
  xform_scalar(M,in,out,n);
#endif
}

static void cpu_where(const char *tag){ int c=sched_getcpu(); printf("%s cpu%d %dMHz %dC\n",tag,c,cpu_freq(c)/1000,soc_temp()); }

/* 단일 스레드 성능. pin>=0 이면 그 코어에 고정 (A7=0~3, A15=4~7, 켜져 있을 때만) */
static void cmd_cpu(int pin){
  double t0,t; long i,n; char on[32];
  rd_str("/sys/devices/system/cpu/online",on,sizeof on); printf("켜진 코어: %s\n",on);
  if(pin>=0){ if(pin_cpu(pin)) printf("cpu%d 고정 실패: %s\n",pin,strerror(errno)); }
  /* 주파수가 올라갈 시간을 줌 */
  t0=now_us(); while(now_us()-t0<300000) f_sink=flop_scalar(10000);
  cpu_where("측정 시작:");
  volatile unsigned long x=1; n=100000000L;
  t0=now_us(); for(i=0;i<n;i++) x=x*1103515245UL+12345UL; t=now_us()-t0;
  printf("  정수 곱셈-덧셈(의존 사슬)   %7.0f M회/s\n",n/t);
  n=20000000L; t0=now_us(); f_sink=flop_scalar(n); t=now_us()-t0;
  printf("  float 스칼라(VFP)           %7.2f GFLOPS\n",16.0*n/t/1e3);
  n=10000000L; t0=now_us(); f_sink=flop_neon(n); t=now_us()-t0;
  printf("  float NEON 4-lane           %7.2f GFLOPS\n",64.0*n/t/1e3);
  int nv=100000,r,q; float *in=malloc(nv*16),*out=malloc(nv*16),M[16];
  for(i=0;i<16;i++) M[i]=(i%5==0)?1.0f:0.01f*i; for(i=0;i<nv*4;i++) in[i]=(float)(i%97)*0.1f;
  for(q=0;q<2;q++){ int cnt=q?nv:8192, reps=q?30:400;   /* 8192개(256KB)는 L2 안, 100k개는 DRAM까지 */
    t0=now_us(); for(r=0;r<reps;r++){ xform_scalar(M,in,out,cnt); __asm__ volatile("" ::: "memory"); } t=now_us()-t0;
    printf("  정점 변환 mat4*vec4 스칼라  %7.1f M정점/s  (%d개씩)\n",(double)reps*cnt/t,cnt);
    t0=now_us(); for(r=0;r<reps;r++){ xform_neon(M,in,out,cnt); __asm__ volatile("" ::: "memory"); } t=now_us()-t0;
    printf("  정점 변환 mat4*vec4 NEON    %7.1f M정점/s  (%d개씩, 검사 %.1f)\n",(double)reps*cnt/t,cnt,out[123]); }
  free(in); free(out);
  cpu_where("측정 끝:  ");
}

/* 메모리 대역폭과 지연 */
static void cmd_mem(void){
  size_t sz=64<<20, n=sz/4, i; int r; double t0,t;
  uint32_t *a=malloc(sz),*b=malloc(sz); if(!a||!b){ puts("malloc 실패"); return; }
  memset(a,1,sz); memset(b,0,sz);
  t0=now_us(); for(r=0;r<5;r++){ uint32_t s0=0,s1=0,s2=0,s3=0;
    for(i=0;i<n;i+=4){ s0+=a[i]; s1+=a[i+1]; s2+=a[i+2]; s3+=a[i+3]; } l_sink+=s0+s1+s2+s3; } t=now_us()-t0;
  printf("읽기   %6.0f MB/s (32bit 로드)\n",5.0*sz/1048576/(t/1e6));
#ifdef __ARM_NEON
  t0=now_us(); for(r=0;r<5;r++){ uint32x4_t s0=vdupq_n_u32(0),s1=s0;
    for(i=0;i<n;i+=8){ __builtin_prefetch(a+i+128); s0=vaddq_u32(s0,vld1q_u32(a+i)); s1=vaddq_u32(s1,vld1q_u32(a+i+4)); }
    s0=vaddq_u32(s0,s1); l_sink+=vgetq_lane_u32(s0,0); } t=now_us()-t0;
  printf("읽기   %6.0f MB/s (NEON 128bit 로드 + 미리 읽기)\n",5.0*sz/1048576/(t/1e6));
#endif
  t0=now_us(); for(r=0;r<5;r++){ memset(a,r,sz); __asm__ volatile("" ::: "memory"); } t=now_us()-t0;
  printf("쓰기   %6.0f MB/s (memset)\n",5.0*sz/1048576/(t/1e6));
  t0=now_us(); for(r=0;r<5;r++){ a[r]=r; memcpy(b,a,sz); __asm__ volatile("" ::: "memory"); } t=now_us()-t0;
  printf("복사   %6.0f MB/s (memcpy, 복사한 양 기준)  검사 %u\n",5.0*sz/1048576/(t/1e6),b[3]);
  /* 지연: 무작위 순환(Sattolo)을 따라가며 한 번에 하나씩만 읽음 */
  static const int kb[]={16,32,64,256,512,1024,2048,8192,65536,0};
  printf("무작위 읽기 지연 (작업 크기 -> 1회 접근 ns):\n");
  uint32_t *p=(uint32_t*)b, seed=12345;
  for(r=0;kb[r];r++){ size_t m=(size_t)kb[r]*1024/4, j; long steps=4000000; uint32_t k=0;
    for(i=0;i<m;i++) p[i]=(uint32_t)i;
    for(i=m-1;i>0;i--){ seed=seed*1103515245u+12345u; j=(seed>>4)%i; uint32_t tmp=p[i]; p[i]=p[j]; p[j]=tmp; }
    for(i=0;i<m;i++) k=p[k];                       /* 한 바퀴 예열 */
    t0=now_us(); for(i=0;i<(size_t)steps;i++) k=p[k]; t=now_us()-t0; l_sink+=k;
    printf("  %6d KB  %6.1f ns\n",kb[r],t*1000/steps);
  }
  free(a); free(b);
}

/* 지속 부하: N 스레드가 NEON 연산을 계속 돌리며 0.5초마다 코어/주파수/온도/처리량 기록.
 * 핫플러그로 A15가 켜지는지, 발열로 주파수가 떨어지는지(스로틀링) 확인 */
static volatile int load_run; static volatile long load_cnt[8]; static volatile int load_cpu[8];
static void *load_th(void *p){ int k=(int)(long)p;
  while(load_run){ f_sink=flop_neon(20000); load_cnt[k]++; load_cpu[k]=sched_getcpu(); } return 0; }
static void cmd_cpuload(int nth,int sec){
  pthread_t th[8]; int k; long prev[8]={0}; char on[32];
  if(nth<1) nth=1; if(nth>8) nth=8;
  printf("%d 스레드 NEON 부하 %d초 (덩어리 1개 = 1.28 MFLOP)\n",nth,sec);
  printf("  t(s)  켜진코어  A7MHz A15MHz 온도C  GFLOPS  스레드별 코어\n");
  load_run=1; for(k=0;k<nth;k++){ load_cnt[k]=0; pthread_create(&th[k],0,load_th,(void*)(long)k); }
  double t0=now_us(), last=t0, g, first=0, lastg=0, gmax=0; int s=0, tmax=0, n4=0;
  while(now_us()-t0<sec*1e6){
    usleep(500000); double tn=now_us(), dt=(tn-last)/1e6; long tot=0;
    for(k=0;k<nth;k++){ long c=load_cnt[k]; tot+=c-prev[k]; prev[k]=c; }
    last=tn; g=tot*1.28e-3/dt; s++; if(s<=4) first+=g/4; if(g>gmax) gmax=g;
    int T=soc_temp(); if(T>tmax) tmax=T; rd_str("/sys/devices/system/cpu/online",on,sizeof on);
    int f4=cpu_freq(4); if(f4>0) n4++;
    printf("  %5.1f  %-8s  %5d %6d  %4d  %6.2f  ",(tn-t0)/1e6,on,cpu_freq(0)/1000,f4>0?f4/1000:0,T,g);
    for(k=0;k<nth;k++) printf("%d",load_cpu[k]); printf("\n"); fflush(stdout); lastg=g;
  }
  load_run=0; for(k=0;k<nth;k++) pthread_join(th[k],0);
  printf("처음 2초 %.2f GFLOPS, 최고 %.2f, 마지막 %.2f (처음 대비 %.0f%%), 최고 온도 %dC, A15 켜진 표본 %d/%d\n",
         first,gmax,lastg,first>0?lastg/first*100:0,tmax,n4,s);
}


/* 장치 노드·ADC 경로 존재 여부와 open 가능 여부 */
static void cmd_devs(void){
  const char *n[]={"led","interrupt","perivib","segment","textlcd","piezo","sht20","eeprom","step","stepmotor",NULL};
  int i,ch; char p[128]; struct stat st;
  printf("장치 노드            상태\n");
  if(!stat("/dev/sm9_eeprom",&st)) printf("  %-26s 있음 (EEPROM 실제 이름, 매뉴얼과 다름)\n","/dev/sm9_eeprom");
  for(i=0;n[i];i++){
    snprintf(p,sizeof p,"/dev/sm9s5422_%s",n[i]);
    if(stat(p,&st)){ printf("  %-26s 없음\n",p); continue; }
    int fd=open(p,O_RDWR), how=2; if(fd<0){ fd=open(p,O_WRONLY); how=1; } if(fd<0){ fd=open(p,O_RDONLY); how=0; }
    if(fd<0) printf("  %-26s 있음, open 실패: %s\n",p,strerror(errno));
    else { printf("  %-26s 있음, open OK (%s)\n",p,how==2?"RDWR":how==1?"WRONLY":"RDONLY"); close(fd); }
  }
  const char *f[]={ADC_FMT,ADC_FMT2};
  for(i=0;i<2;i++){ int found=0; printf("ADC %s:",f[i]);
    for(ch=0;ch<8;ch++){ snprintf(p,sizeof p,f[i],ch); if(!access(p,R_OK)){ printf(" ch%d",ch); found=1; } }
    printf(found?"\n":" 없음\n"); }
}

/* SHT20: 드라이버 ioctl(0)=온도, ioctl(1)=습도 raw (hold master). 입김 테스트용 연속 측정 */
static double sht_T(int r){ return -46.85+175.72*r/65536.0; }
static double sht_RH(int r){ return -6.0+125.0*r/65536.0; }
static void cmd_sht20(int ms,int sec){
  int fd=open(SHT_DEV,O_RDWR); if(fd<0) fd=open(SHT_DEV,O_WRONLY); if(fd<0){ perror(SHT_DEV); return; }
  /* open 시 드라이버가 soft reset을 보냄(완료까지 최대 15ms). 그 직후 첫 값은 쓰레기(예: 107C/103%)라 버림 */
  usleep(20000); ioctl(fd,0,0); ioctl(fd,1,0);
  printf("SHT20 %d ms 주기, %d초. 처음 10초는 그대로 두고(기준선), 그 뒤 센서에 입김을 2~3초 불고 기다리세요.\n",ms,sec);
  printf(" t(s)   온도C   습도%%  기준대비  ioctl_T(ms) ioctl_RH(ms)\n");
  double t0=now_us(), base=0, peak=-1e9, tpeak=0, trec=-1, tw=0, tmax=0, hw=0, hmax=0; int nb=0, n=0;
  while(now_us()-t0 < sec*1e6){
    double a=now_us(); int rt_=ioctl(fd,0,0); double b=now_us(); int rh_=ioctl(fd,1,0); double c=now_us();
    double T=sht_T(rt_), H=sht_RH(rh_), t=(a-t0)/1e6, dT=(b-a)/1e3, dH=(c-b)/1e3;
    tw+=dT; hw+=dH; n++; if(dT>tmax) tmax=dT; if(dH>hmax) hmax=dH;
    if(t<10){ base=(base*nb+H)/(nb+1); nb++; }
    else { if(H>peak){ peak=H; tpeak=t; trec=-1; } if(trec<0 && peak-base>=2 && H<=base+1) trec=t; }
    printf("%5.1f  %6.2f  %6.2f  %+7.2f   %8.1f   %8.1f%s\n",t,T,H,nb?H-base:0,dT,dH,(rt_<0||rh_<0)?"  (ioctl 오류)":"");
    fflush(stdout); usleep(ms*1000);
  }
  close(fd);
  printf("요약: 기준 습도 %.2f%%, 최고 %.2f%% (+%.2f, %.1f초), ",base,peak,peak-base,tpeak);
  if(trec>0) printf("기준+1%% 이내 복귀까지 %.1f초\n",trec-tpeak); else printf("측정 시간 안에 복귀 안 함\n");
  printf("ioctl 시간: 온도 평균 %.1f / 최대 %.1f ms, 습도 평균 %.1f / 최대 %.1f ms\n",tw/n,tmax,hw/n,hmax);
}

/* 버튼: 기존 드라이버는 FALLING 엣지만, 문자열(Up/Down/Left/Right/Center) 반환, 디바운스 없음 */
static void cmd_btn(int count){
  int fd=open(BTN_DEV,O_RDONLY); if(fd<0){ perror(BTN_DEV); return; }
  printf("버튼 이벤트 %d개를 기다립니다 (Ctrl+C로 중단). 5개 버튼을 하나씩 눌러 이름을 확인하고, 마지막엔 한 버튼을 빠르게 연타하세요.\n",count);
  double t0=now_us(), prev=0; int i;
  for(i=0;i<count;i++){
    char buf[101]; memset(buf,0,sizeof buf);
    int r=read(fd,buf,100); double t=now_us(); buf[16]=0;
    printf("%3d  t=%8.3fs  간격 %8.1f ms  ret=%d  \"%s\"%s\n",i+1,(t-t0)/1e6,i?(t-prev)/1e3:0.0,r,buf,
      (i && t-prev<50000)?"  <- 50ms 미만: 채터링 의심":"");
    fflush(stdout); prev=t;
  }
  close(fd);
}

/* ===== dialsim: 게임 다이얼 진동 시뮬레이터 (schema §5.5) =====
   VR(ch4)을 0~99칸으로 바꾸고 숨긴 정답과의 거리로 진동. 칸 넘김 = 틱, 정답 근처 = 연속 PWM.
   가운데 버튼(Center) = 정답 확정. 진동 PWM은 바쁜 대기(5kHz)라 printk 콘솔 레벨을 낮춘 상태에서 쓸 것 */
#define SIM_VR_CH 4
#define SIM_VR_MIN 54
#define SIM_VR_MAX 3739
static volatile int sim_pressed=0;
static void *sim_btn_thread(void *arg){
  /* 버튼 스레드는 진동 바쁜 루프(FIFO 50)보다 높은 우선순위로 (API 19엔 inheritsched가 없어 스레드가 직접 설정) */
  struct sched_param bp={.sched_priority=60};
  if(sched_setscheduler(0,SCHED_FIFO,&bp)) printf("(버튼 스레드 RT 설정 실패)\n");
  int fd=open(BTN_DEV,O_RDONLY); if(fd<0){ perror(BTN_DEV); return NULL; }
  for(;;){ char buf[101]; memset(buf,0,sizeof buf); if(read(fd,buf,100)<0) break; buf[16]=0;
    printf("  (버튼: %s)\n",buf); fflush(stdout);
    if(!strncmp(buf,"Center",6)) sim_pressed=1; }
  return NULL;
}
static int sim_state=-1;
static void sim_set(int on){ if(on!=sim_state){ vib(on); sim_state=on; } }
static void sim_wait(double until){ while(now_us()<until); }

/* tick_only=1: 연속 진동 없이 칸 넘김 틱만. 틱 길이 = 먼 곳 tick_ms, 약/중/강 구간은 lo/mid/hi (ms)
   tick_only=2: 연속 진동 없이 틱만. 틱 길이는 tick_ms로 고정, 세기 = 먼 곳 tick_duty, 약/중/강 구간은 lo/mid/hi (%) */
static void cmd_dialsim(int rounds,int tick_ms,int tick_duty,int lo,int mid,int hi,int mid_r,int lo_r,int tick_only){
  const int hz=5000; const double period=1e6/hz;
  if(vib_open()) return; rt();
  int afd=adc_open(SIM_VR_CH); if(afd<0){ perror("adc"); return; }
  pthread_t th; pthread_create(&th,NULL,sim_btn_thread,NULL);
  srand(time(NULL)^getpid());
  if(tick_only==2) printf("dialsim [틱 전용, 세기]: %d판, 틱 %dms, 세기 먼 곳/약/중/강 = %d/%d/%d/%d%%, 멈추면 진동 없음\n",rounds,tick_ms,tick_duty,lo,mid,hi);
  else if(tick_only) printf("dialsim [틱 전용]: %d판, 틱 길이 먼 곳/약/중/강 = %d/%d/%d/%d ms (세기 %d%%), 멈추면 진동 없음\n",rounds,tick_ms,lo,mid,hi,tick_duty);
  else printf("dialsim: %d판, 틱 %dms(세기 %d%%), 정답 근처 약/중/강 = %d/%d/%d%%, PWM %dHz\n",rounds,tick_ms,tick_duty,lo,mid,hi,hz);
  printf("거리 d>=%d 없음, %d<=d<%d 약, 1<=d<%d 중, d=0 강. 가운데 버튼 = 확정, 판당 최대 90초\n",lo_r,mid_r,lo_r,mid_r);
  int r, total_err=0, hits=0;
  for(r=0;r<rounds;r++){
    int target=10+rand()%80, buf[4], bi=0, n=0, cur=-1, guess=-1, passes=0, maxd_seen=0;
    double tick_until=0, t0, next_adc; int tduty=tick_duty;
    /* 새 판 신호: 짧게 3번 */
    sim_state=-1; int k; for(k=0;k<3;k++){ sim_set(1); usleep(60000); sim_set(0); usleep(120000); }
    usleep(800000);
    sim_pressed=0; t0=now_us(); next_adc=t0;
    printf("\n[%d판] 시작 (정답 숨김)\n",r+1); fflush(stdout);
    int duty=0;
    while(now_us()-t0 < 90e6){
      double t=now_us();
      if(t>=next_adc){
        int v=adc_pread(afd); buf[bi++%4]=v; if(n<4) n++;
        double avg=0; int i; for(i=0;i<n;i++) avg+=buf[i]; avg/=n;
        double cf=(avg-SIM_VR_MIN)*99.0/(SIM_VR_MAX-SIM_VR_MIN); if(cf<0) cf=0; if(cf>99) cf=99;
        if(cur<0 || cf>cur+0.9 || cf<cur-0.9){
          int nc=(int)lround(cf);
          if(cur>=0 && nc!=cur){ passes+=abs(nc-cur);
            int td=abs(nc-target), tl = tick_only!=1 ? tick_ms : td==0?hi : td<mid_r?mid : td<lo_r?lo : tick_ms;
            tduty = tick_only!=2 ? tick_duty : td==0?hi : td<mid_r?mid : td<lo_r?lo : tick_duty;
            if(tl>0) tick_until=now_us()+tl*1000.0; }
          cur=nc;
        }
        int d=abs(cur-target); if(d>maxd_seen) maxd_seen=d;
        duty = tick_only ? 0 : d==0?hi : d<mid_r?mid : d<lo_r?lo : 0;
        next_adc+=20000; if(next_adc<t) next_adc=t+20000;
        if(sim_pressed){ guess=cur; break; }
      }
      double now=now_us();
      if(now<tick_until){
        if(tduty>=100){ sim_set(1); sim_wait(now+period); }
        else { sim_set(1); sim_wait(now+period*tduty/100); sim_set(0); sim_wait(now+period); }
      } else if(duty>0){
        sim_set(1); sim_wait(now+period*duty/100); sim_set(0); sim_wait(now+period);
      } else { sim_set(0); sim_wait(now+period); }
    }
    sim_set(0);
    double secs=(now_us()-t0)/1e6;
    if(guess<0){ printf("[%d판] 시간 초과: 정답 %d, 마지막 위치 %d (%.1f초)\n",r+1,target,cur,secs); total_err+=abs(cur-target); }
    else { int e=abs(guess-target); total_err+=e; if(e==0) hits++;
      printf("[%d판] 정답 %d, 선택 %d, 오차 %d칸, %.1f초, 지나간 칸 %d\n",r+1,target,guess,e,secs,passes); }
    fflush(stdout); usleep(1500000);
  }
  printf("\n요약: %d판 중 정확히 맞힘 %d, 평균 오차 %.1f칸\n",rounds,hits,(double)total_err/rounds);
  close(afd);
}

/* ===== 출력 장치 점검 (기존 한백 드라이버 인터페이스, 실습서 1-3·1-6·1-7·1-8·1-12·1-13) ===== */
static int dev_open(const char *p,int fl){ int fd=open(p,fl); if(fd<0) perror(p); return fd; }

/* LED: write 8바이트, 각 0/1 (GPY7[0..7]) */
static void led_write(int fd,int mask){ char b[8]; int i; for(i=0;i<8;i++) b[i]=(mask>>i)&1; if(write(fd,b,8)<0){} }
static void cmd_led(int mask){
  int fd=dev_open("/dev/sm9s5422_led",O_WRONLY); if(fd<0) return; int i;
  if(mask>=0){ double a=now_us(); led_write(fd,mask); printf("LED mask 0x%02x 씀 (write %.1f ms)\n",mask,(now_us()-a)/1e3); close(fd); return; }
  printf("LED 0번부터 7번까지 하나씩 1초씩 켭니다. 몇 번째가 어느 LED인지, 몇 개가 있는지 보세요.\n");
  double w=0;
  for(i=0;i<8;i++){ printf("  bit %d\n",i); fflush(stdout); double a=now_us(); led_write(fd,1<<i); w+=now_us()-a; sleep(1); }
  printf("  전체 켜기\n"); fflush(stdout); led_write(fd,0xff); sleep(1); led_write(fd,0);
  printf("write 평균 %.1f ms\n",w/8/1e3); close(fd);
}

/* FND: write 6바이트(자리별 0~15), 드라이버가 자리마다 5ms씩 켜고 끝나면 꺼짐 → 계속 써야 유지 */
static void cmd_fnd(const char *digits,int sec){
  int fd=dev_open("/dev/sm9s5422_segment",O_RDWR); if(fd<0) return;
  unsigned char d[6]; int i, n=0; double wmax=0, wsum=0;
  for(i=0;i<6;i++){ char ch=digits&&digits[i]?digits[i]:'0';
    d[i]= ch>='0'&&ch<='9'?ch-'0' : ch>='a'&&ch<='f'?ch-'a'+10 : ch>='A'&&ch<='F'?ch-'A'+10 : 16; }
  printf("FND \"%s\" 표시 %d초 (숫자 외 문자는 코드 16으로 보냄: 빈칸이 되는지 확인)\n",digits?digits:"000000",sec);
  fflush(stdout);
  double end=now_us()+sec*1e6;
  while(now_us()<end){ double a=now_us(); if(write(fd,d,6)<0){} double w=now_us()-a; wsum+=w; if(w>wmax) wmax=w; n++; }
  printf("write %d회, 평균 %.1f ms, 최대 %.1f ms → 초당 %.0f회 갱신, 그동안 호출 스레드가 커널에서 계속 대기\n",n,wsum/n/1e3,wmax/1e3,n/(double)sec);
  close(fd);
}

/* Text LCD: ioctl (M2_TEXTLCD_*) */
#define LCD_BASE 0x56
#define LCD_DISPLAY_ON    _IO(LCD_BASE,0x32)
#define LCD_CURSOR_OFF    _IO(LCD_BASE,0x35)
#define LCD_CLEAR         _IO(LCD_BASE,0x3a)
#define LCD_DD_ADDR_1     _IO(LCD_BASE,0x3b)
#define LCD_DD_ADDR_2     _IO(LCD_BASE,0x3c)
#define LCD_WRITE_BYTE    _IO(LCD_BASE,0x3d)
static void cmd_lcd(const char *l1,const char *l2){
  int fd=dev_open("/dev/sm9s5422_textlcd",O_RDWR); if(fd<0) return; int i;
  double t0=now_us();
  ioctl(fd,LCD_DISPLAY_ON,0); ioctl(fd,LCD_CURSOR_OFF,0); ioctl(fd,LCD_CLEAR,0);
  double t1=now_us();
  ioctl(fd,LCD_DD_ADDR_1,0); for(i=0;l1[i]&&i<16;i++) ioctl(fd,LCD_WRITE_BYTE,(unsigned long)(unsigned char)l1[i]);
  double t2=now_us();
  ioctl(fd,LCD_DD_ADDR_2,0); for(i=0;l2[i]&&i<16;i++) ioctl(fd,LCD_WRITE_BYTE,(unsigned long)(unsigned char)l2[i]);
  double t3=now_us();
  printf("LCD 1줄 \"%s\" / 2줄 \"%s\"\n",l1,l2);
  printf("시간: 초기화+지우기 %.1f ms, 1줄 %.1f ms, 2줄 %.1f ms\n",(t1-t0)/1e3,(t2-t1)/1e3,(t3-t2)/1e3);
  close(fd);
}

/* 피에조: write int(음 번호 0~23), 드라이버가 500ms 울리고 반환. 범위 검사 없음 → 0~23만 */
static void cmd_piezo(int from,int to){
  int i; if(from<0) from=0; if(to>23) to=23;
  printf("피에조 음 %d~%d를 차례로 (드라이버 고정 길이). 열기/닫기를 음마다 반복해 재열기 문제도 확인\n",from,to);
  for(i=from;i<=to;i++){
    int fd=dev_open("/dev/sm9s5422_piezo",O_WRONLY); if(fd<0) return;
    double a=now_us(); int r=write(fd,&i,sizeof i); double w=now_us()-a;
    printf("  음 %2d: write %.0f ms, 반환 %d\n",i,w/1e3,r); fflush(stdout); close(fd);
  }
}

/* 스텝모터: write 4바이트 {A,B,/A,/B}, 0 = 켜짐(실습서 예제), 1상 여자 */
static void cmd_step(int steps,int ms){
  int fd=dev_open("/dev/sm9s5422_step",O_WRONLY); if(fd<0) return;
  int i, dir=steps<0?-1:1, n=abs(steps); char ph[4][4]={{0,1,1,1},{1,0,1,1},{1,1,0,1},{1,1,1,0}};
  printf("스텝 %d (방향 %s), 간격 %d ms\n",n,dir>0?"정":"역",ms); fflush(stdout);
  double wsum=0;
  for(i=0;i<n;i++){ int k=dir>0? i%4 : 3-(i%4); double a=now_us(); if(write(fd,ph[k],4)<0){} wsum+=now_us()-a; usleep(ms*1000); }
  char off[4]={1,1,1,1}; if(write(fd,off,4)<0){}
  printf("완료. write 평균 %.2f ms\n",n?wsum/n/1e3:0); close(fd);
}
static void cmd_stepspeed(void){
  int ms[]={10,5,3,2,1}, i;
  printf("간격별로 200스텝씩 정방향 → 1초 쉼. 어느 간격부터 안 돌거나 떨기만 하는지(탈조) 보세요.\n");
  for(i=0;i<5;i++){ printf("[%d] ",i+1); cmd_step(200,ms[i]); sleep(1); }
}

/* EEPROM: /dev/sm9_eeprom, SPI 명령 직접. read()의 반환값이 읽은 바이트 */
static int ee_fd=-1;
static int ee_read(int addr){ unsigned char p[3]={0x03,(unsigned char)(addr>>8),(unsigned char)addr}; return read(ee_fd,p,3); }
static int ee_status(void){ unsigned char p[1]={0x05}; return read(ee_fd,p,1); }
static double ee_write(int addr,int v){
  unsigned char wren[1]={0x06}, w[4]={0x02,(unsigned char)(addr>>8),(unsigned char)addr,(unsigned char)v}, wrdi[1]={0x04};
  if(write(ee_fd,wren,1)<0){} usleep(1000); if(write(ee_fd,w,4)<0){}
  double a=now_us(); while((ee_status()&1) && now_us()-a<50000){} double busy=now_us()-a;
  if(write(ee_fd,wrdi,1)<0){} return busy;
}
static void cmd_eeprom(void){
  ee_fd=dev_open("/dev/sm9_eeprom",O_RDWR); if(ee_fd<0) return; int i;
  printf("상태 레지스터: 0x%02x\n",ee_status()&0xff);
  printf("0x000~0x03F (랭킹 영역 예정):\n");
  for(i=0;i<64;i++){ printf("%02x%s",ee_read(i)&0xff,(i%16==15)?"\n":" "); }
  int addr=2047, orig=ee_read(addr)&0xff, test=orig^0x5a;
  double busy=ee_write(addr,test); int back=ee_read(addr)&0xff;
  printf("주소 %d: 원래 0x%02x → 0x%02x 쓰기 (쓰기 완료까지 %.2f ms) → 읽기 0x%02x %s\n",addr,orig,test,busy/1e3,back,back==test?"OK":"불일치");
  busy=ee_write(addr,orig); back=ee_read(addr)&0xff;
  printf("원래 값 복원: 0x%02x %s\n",back,back==orig?"OK":"불일치");
  double a=now_us(); for(i=0;i<64;i++) ee_read(i); printf("1바이트 읽기 평균 %.1f us\n",(now_us()-a)/64);
  close(ee_fd);
}

static void help(void){
  puts("sm9check 명령:\n"
  "  adc                      ch0~7 ADC 값 한 번 출력\n"
  "  adcwatch [ms] [초]       모든 ADC 채널을 계속 출력 (기본 200ms, 20초) - 다이얼 돌리고 CDS 가리며 채널 확인\n"
  "  adcrate <ch> [N]         ch를 N회(기본 2000) 읽어 속도/노이즈 측정\n"
  "  jitter [ms] [N]          스레드 주기 정확도 (기본 20ms, 250회)\n"
  "  vibpwm <duty%> [Hz] [초] 소프트웨어 PWM 진동 (기본 200Hz, 3초)\n"
  "  vibsteps [Hz]            duty 20~100%를 단계별로 재생\n"
  "  vibticks                 펄스 길이 5~80ms '틱' 비교\n"
  "  vibwr [N]                진동 write 1회 소요 시간 측정 (기본 200회)\n"
  "  vibfreq [duty%]          같은 세기로 PWM 30~1000Hz 비교 (기본 60%)\n"
  "  vibhf [duty%]            바쁜 대기 PWM 1k~10kHz 소리 비교 (기본 50%)\n"
  "  dialsim [판] [틱ms] [틱세기%] [약%] [중%] [강%] [중범위] [약범위] [틱전용 0/1]\n"
  "                           틱전용=1이면 연속 진동 없음, 약/중/강 값은 틱 길이(ms)\n"
  "                           틱전용=2이면 연속 진동 없음, 틱 길이 고정, 틱세기=먼 곳 세기, 약/중/강 값은 틱 세기(%)\n"
  "                           다이얼 진동 게임 시뮬레이터, 가운데 버튼=확정 (기본 3판, 10ms, 100%, 30/50/70%, d<3 중, d<10 약)\n"
  "  vibab <dutyA> <dutyB> [Hz] 두 세기 블라인드 비교 6쌍\n"
  "  bench                    간단 CPU/메모리 벤치\n"
  "  cpu [코어]               단일 스레드 정수/float/NEON/정점 변환 (코어 지정 시 고정)\n"
  "  mem                      메모리 읽기/쓰기/복사 대역폭, 작업 크기별 무작위 접근 지연\n"
  "  cpuload [스레드] [초]    NEON 지속 부하, 0.5초마다 코어/주파수/온도/처리량 (기본 4, 30초)\n"
  "  devs                     /dev/sm9s5422_* 와 ADC 경로 존재/open 확인\n"
  "  led [mask]               mask 없으면 LED 0~7번을 하나씩 켬\n"
  "  fnd [6자리] [초]         FND 표시 (계속 write 필요), write 시간 측정\n"
  "  lcd [1줄] [2줄]          Text LCD 표시, 시간 측정\n"
  "  piezo [시작음] [끝음]    피에조 음 0~23, write 시간 측정\n"
  "  step [스텝] [간격ms]     스텝모터 (음수 = 역방향)\n"
  "  stepspeed                간격 10/5/3/2/1ms로 200스텝씩, 탈조 확인\n"
  "  eeprom                   랭킹 영역 덤프, 주소 2047에 쓰기/읽기/복원\n"
  "  sht20 [ms] [초]          온습도 연속 측정 + 입김 반응/복귀 시간 (기본 500ms, 60초)\n"
  "  btn [개수]               버튼 이벤트 이름·간격 기록, 채터링 확인 (기본 20개)");
}

int main(int c,char**v){
  if(c<2){ help(); return 0; }
  const char*m=v[1]; int a=c>2?atoi(v[2]):0, b=c>3?atoi(v[3]):0, d=c>4?atoi(v[4]):0;
  if(!strcmp(m,"adc")) cmd_adc();
  else if(!strcmp(m,"adcwatch")) cmd_adcwatch(a?a:200,b?b:20);
  else if(!strcmp(m,"adcrate")) cmd_adcrate(a,b?b:2000);
  else if(!strcmp(m,"jitter")) cmd_jitter(a?a:20,b?b:250);
  else if(!strcmp(m,"vibpwm")) cmd_vibpwm(a,b?b:200,d?d:3);
  else if(!strcmp(m,"vibsteps")) cmd_vibsteps(a?a:200);
  else if(!strcmp(m,"vibticks")) cmd_vibticks();
  else if(!strcmp(m,"vibwr")) cmd_vibwr(a?a:200);
  else if(!strcmp(m,"vibfreq")) cmd_vibfreq(a?a:60);
  else if(!strcmp(m,"vibhf")) cmd_vibhf(a?a:50);
  else if(!strcmp(m,"led")) cmd_led(c>2?(int)strtol(v[2],0,0):-1);
  else if(!strcmp(m,"fnd")) cmd_fnd(c>2?v[2]:"123456",b?b:3);
  else if(!strcmp(m,"lcd")) cmd_lcd(c>2?v[2]:"SILENT DIAL",c>3?v[3]:"SUS ######  62%");
  else if(!strcmp(m,"piezo")) cmd_piezo(c>2?a:0,c>3?b:23);
  else if(!strcmp(m,"step")) cmd_step(c>2?a:100,c>3?b:10);
  else if(!strcmp(m,"stepspeed")) cmd_stepspeed();
  else if(!strcmp(m,"eeprom")) cmd_eeprom();
  else if(!strcmp(m,"dialsim")) cmd_dialsim(a?a:3,c>3?b:10,d?d:100,c>5?atoi(v[5]):30,c>6?atoi(v[6]):50,c>7?atoi(v[7]):70,c>8?atoi(v[8]):3,c>9?atoi(v[9]):10,c>10?atoi(v[10]):0);
  else if(!strcmp(m,"vibab")) cmd_vibab(a,b,d?d:200);
  else if(!strcmp(m,"bench")) cmd_bench();
  else if(!strcmp(m,"cpu")) cmd_cpu(c>2?a:-1);
  else if(!strcmp(m,"mem")) cmd_mem();
  else if(!strcmp(m,"cpuload")) cmd_cpuload(a?a:4,b?b:30);
  else if(!strcmp(m,"devs")) cmd_devs();
  else if(!strcmp(m,"sht20")) cmd_sht20(a?a:500,b?b:60);
  else if(!strcmp(m,"btn")) cmd_btn(a?a:20);
  else help();
  return 0;
}
