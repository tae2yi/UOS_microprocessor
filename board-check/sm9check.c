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

#define ADC_FMT "/sys/devices/12d10000.adc/iio:device0/in_voltage%d_raw"
#define VIB_DEV "/dev/sm9s5422_perivib"

static double now_us(void){ struct timespec t; clock_gettime(CLOCK_MONOTONIC,&t); return t.tv_sec*1e6+t.tv_nsec/1e3; }
static void add_ns(struct timespec *t,long ns){ t->tv_nsec+=ns; while(t->tv_nsec>=1000000000L){t->tv_nsec-=1000000000L;t->tv_sec++;} }
static void sleep_until(struct timespec *t){ while(clock_nanosleep(CLOCK_MONOTONIC,TIMER_ABSTIME,t,NULL)==EINTR); }

static int adc_open(int ch){ char p[128]; snprintf(p,sizeof p,ADC_FMT,ch); return open(p,O_RDONLY); }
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

static void cmd_vibsteps(int hz){ int d; if(vib_open()) return; rt();
  int ds[]={20,30,40,50,60,70,80,100};
  for(d=0;d<8;d++){ printf("단계 %d: duty %d%% (1.5초)\n",d+1,ds[d]); fflush(stdout); vib_pwm(ds[d],hz,1500); usleep(800000); }
}

/* 다이얼 '틱' 후보: 짧은 펄스 길이 차이. ERM 모터는 기동이 느려 펄스 길이 자체가 세기 차이가 됨 */
static void cmd_vibticks(void){ int i,k; if(vib_open()) return; rt();
  int ms[]={5,10,15,20,30,40,60,80};
  for(i=0;i<8;i++){ printf("펄스 %d ms x 5회\n",ms[i]); fflush(stdout);
    for(k=0;k<5;k++){ vib(1); usleep(ms[i]*1000); vib(0); usleep(300000); } usleep(700000); }
}

static void cmd_vibab(int a,int b,int hz){ int k; if(vib_open()) return; rt();
  printf("블라인드 비교: duty %d%% vs %d%% 를 무작위 순서로 6쌍. 각 쌍마다 어느 쪽이 셌는지 적어두세요.\n",a,b);
  srand(time(NULL));
  char ans[7]={0};
  for(k=0;k<6;k++){ int sw=rand()&1; /* sw=1: 첫번째=A */
    ans[k]=(sw ? (a>b) : (b>a)) ? '1' : '2';
    printf("쌍 %d: 첫번째...",k+1); fflush(stdout); vib_pwm(sw?a:b,hz,500); usleep(600000);
    printf(" 두번째\n"); fflush(stdout); vib_pwm(sw?b:a,hz,500); usleep(1500000); }
  printf("정답(각 쌍에서 더 센 쪽): ");
  for(k=0;k<6;k++) printf("%c ",ans[k]);
  printf("\n");
}

static void cmd_bench(void){
  double t0=now_us(); volatile unsigned long x=1; long i;
  for(i=0;i<200000000L;i++) x=x*1103515245UL+12345UL;
  double t=now_us()-t0; printf("정수 연산 2억회: %.0f ms\n",t/1000);
  size_t sz=64<<20; char *a=malloc(sz),*b=malloc(sz); memset(a,1,sz); memset(b,0,sz);
  t0=now_us(); for(i=0;i<10;i++) memcpy(b,a,sz); t=now_us()-t0;
  printf("memcpy 대역폭: %.0f MB/s\n",(10.0*sz/1048576)/(t/1e6)); free(a); free(b);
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
  "  vibab <dutyA> <dutyB> [Hz] 두 세기 블라인드 비교 6쌍\n"
  "  bench                    간단 CPU/메모리 벤치");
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
  else if(!strcmp(m,"vibab")) cmd_vibab(a,b,d?d:200);
  else if(!strcmp(m,"bench")) cmd_bench();
  else help();
  return 0;
}
