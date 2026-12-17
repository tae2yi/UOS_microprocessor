package uos.silentdial.sfx;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Message;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import uos.silentdial.core.OutputCmd;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.hw.Hub;

/**
 * 게임 소리의 입구: 소리 스레드 하나(HandlerThread)와 AudioDirector(무엇을 낼지) · AudioEngine(어떻게 낼지)을 묶는다.
 *
 * <pre>
 *  EngineThread ──(OutputCmd, 직전·직후 스냅샷)──▶ 고리 버퍼 ──▶ AudioThread: director.command → engine.play
 *  AudioThread: Mix.TICK_MS(40ms)마다 director.tick(지금 스냅샷) → engine.play / engine.loop, engine.update(크기 옮기기)
 * </pre>
 * 화면을 떠나면(pause) 틱을 멈추고 모든 소리를 끄며, 돌아오면(resume) 이어서 낸다. release 뒤에는 스레드도 끝난다.
 * Hub의 장치 출력(OutputLoop)과는 따로: 같은 명령을 옆에서 받아 소리로 바꾼다 (보드 피에조는 12/17에 없앰).
 *
 * 디버그 (기본은 꺼져 있음): `adb shell setprop log.tag.SilentDialAudio DEBUG` 뒤 앱을 다시 켜면
 * 소리마다 logcat 한 줄이 나오고, 방송으로 아무 소리나 틀 수 있다.
 * <pre>
 *  adb shell am broadcast -a uos.silentdial.AUDIO_TEST --es cue sfx_door [--ef gain 1 --ef pan -0.5 --ef rate 1]
 *  adb shell am broadcast -a uos.silentdial.AUDIO_TEST --es loop loop_alarm --ef vol 1     (게임이 다음에 그 반복 소리 크기를 바꿀 때까지)
 *  adb shell am broadcast -a uos.silentdial.AUDIO_TEST --ez all true                        (모든 소리를 차례로)
 * </pre>
 */
public final class GameAudio implements Hub.OutputTap, Handler.Callback {
    /** 지금 화면 상태를 주는 곳 (MainActivity → Hub.snapshot()). */
    public interface Source { RenderSnapshot snapshot(); }

    public static final String ACTION_TEST = "uos.silentdial.AUDIO_TEST";
    private static final String TAG = AudioEngine.TAG;
    private static final int MSG_INIT = 1, MSG_TICK = 2, MSG_CMD = 3, MSG_PAUSE = 4, MSG_RESUME = 5, MSG_RELEASE = 6, MSG_TEST = 7;
    private static final int RING = 64;

    private final Context context;
    private final Source source;
    private final boolean debug;
    private final AudioEngine engine;
    private final AudioDirector director;
    private HandlerThread thread;
    private volatile Handler handler;
    private BroadcastReceiver receiver;

    // 소리 스레드만 씀
    private boolean ticking;
    private long nextTick, lastUpdate;

    // 엔진 스레드 → 소리 스레드 (쓰는 쪽 하나, 읽는 쪽 하나. 객체를 새로 만들지 않음)
    private final OutputCmd[] rCmd = new OutputCmd[RING];
    private final RenderSnapshot[] rBefore = new RenderSnapshot[RING], rAfter = new RenderSnapshot[RING];
    private volatile int rHead, rTail;

    /** @param introHasAudio 인트로를 영상으로 틂 (GL 렌더러): 인트로 동안 게임 소리를 끔 */
    public GameAudio(Context context, Source source, boolean introHasAudio) {
        this.context = context.getApplicationContext();
        this.source = source;
        debug = Mix.DEBUG || Log.isLoggable(TAG, Log.DEBUG);
        engine = new AudioEngine(this.context.getAssets(), debug);
        director = new AudioDirector(engine, introHasAudio);
    }

    /** 소리 스레드를 띄우고 파일을 올린다 (바로 반환). */
    public void start() {
        if (thread != null) return;
        thread = new HandlerThread("AudioThread", Process.THREAD_PRIORITY_AUDIO);
        thread.start();
        Handler h = new Handler(thread.getLooper(), this);
        handler = h;
        h.sendEmptyMessage(MSG_INIT);
        if (debug) {
            receiver = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    Handler hh = handler;
                    if (hh != null) hh.obtainMessage(MSG_TEST, i).sendToTarget();
                }
            };
            context.registerReceiver(receiver, new IntentFilter(ACTION_TEST));
            Log.d(TAG, "debug on: am broadcast -a " + ACTION_TEST + " --es cue <name> | --es loop <name> --ef vol <0..1> | --ez all true");
        }
    }

    /** Activity.onResume */
    public void resume() { send(MSG_RESUME); }

    /** Activity.onPause: 모든 소리를 끄고 틱을 멈춘다. */
    public void pause() { send(MSG_PAUSE); }

    /** Activity.onDestroy: SoundPool·MediaPlayer를 놓고 스레드를 끝낸다. */
    public void release() {
        Handler h = handler;
        handler = null;
        if (receiver != null) { try { context.unregisterReceiver(receiver); } catch (RuntimeException ignored) {} receiver = null; }
        if (h == null) return;
        h.removeMessages(MSG_TICK);
        h.sendEmptyMessage(MSG_RELEASE);
        thread.quitSafely();   // RELEASE까지 처리한 뒤 끝남
    }

    private void send(int what) {
        Handler h = handler;
        if (h != null) h.sendEmptyMessage(what);
    }

    /** Hub.OutputTap — 엔진 스레드에서 불림. 적어 두고 바로 돌아간다. */
    @Override public void onOutput(OutputCmd c, RenderSnapshot before, RenderSnapshot after) {
        Handler h = handler;
        if (h == null) return;
        int head = rHead, next = (head + 1) % RING;
        if (next == rTail) return;   // 밀렸으면 버림
        rCmd[head] = c; rBefore[head] = before; rAfter[head] = after;
        rHead = next;
        if (!h.hasMessages(MSG_CMD)) h.sendEmptyMessage(MSG_CMD);
    }

    // ------------------------------------------------------------------
    // 소리 스레드
    // ------------------------------------------------------------------

    @Override public boolean handleMessage(Message m) {
        long now = SystemClock.uptimeMillis();
        switch (m.what) {
            case MSG_INIT:
                engine.init();
                uos.silentdial.core.BootProgress.done(uos.silentdial.core.BootProgress.Step.SOUND, android.os.SystemClock.uptimeMillis());   // 로딩 바
                startTicking(now);
                break;
            case MSG_CMD:
                drain(now);
                break;
            case MSG_TICK: {
                if (!ticking) break;
                drain(now);
                director.tick(source.snapshot(), now);
                engine.update(now - lastUpdate);
                lastUpdate = now;
                nextTick += Mix.TICK_MS;
                if (nextTick <= now) nextTick = now + Mix.TICK_MS;   // 밀렸으면 따라잡지 않음
                Handler h = handler;
                if (h != null) h.sendEmptyMessageAtTime(MSG_TICK, nextTick);
                break;
            }
            case MSG_PAUSE:
                ticking = false;
                Handler h = handler;
                if (h != null) h.removeMessages(MSG_TICK);
                engine.pause();
                break;
            case MSG_RESUME:
                engine.resume();
                if (!ticking) startTicking(now);
                break;
            case MSG_RELEASE:
                ticking = false;
                engine.release();
                break;
            case MSG_TEST:
                test((Intent) m.obj);
                break;
            default: return false;
        }
        return true;
    }

    private void startTicking(long now) {
        Handler h = handler;
        if (h == null) return;
        ticking = true;
        lastUpdate = now;
        nextTick = now + Mix.TICK_MS;
        h.removeMessages(MSG_TICK);
        h.sendEmptyMessageAtTime(MSG_TICK, nextTick);
    }

    /** 엔진이 낸 명령을 순서대로. 화면을 떠나 있는 동안 온 것은 버린다. */
    private void drain(long now) {
        int tail = rTail;
        while (tail != rHead) {
            OutputCmd c = rCmd[tail];
            RenderSnapshot before = rBefore[tail], after = rAfter[tail];
            rCmd[tail] = null; rBefore[tail] = null; rAfter[tail] = null;
            tail = (tail + 1) % RING;
            rTail = tail;
            if (ticking && c != null && before != null && after != null) director.command(c, before, after, now);
        }
    }

    /** 디버그 방송 (debug일 때만 등록됨). */
    private void test(Intent i) {
        if (i == null) return;
        String cue = i.getStringExtra("cue"), loop = i.getStringExtra("loop");
        if (cue != null) {
            int id = Cue.find(cue);
            if (id < 0) Log.d(TAG, "test: unknown cue " + cue);
            else engine.play(id, i.getFloatExtra("gain", 1f), i.getFloatExtra("pan", 0f), i.getFloatExtra("rate", 1f));
        }
        if (loop != null) {
            int id = Cue.findLoop(loop);
            if (id < 0) Log.d(TAG, "test: unknown loop " + loop);
            else engine.loop(id, i.getFloatExtra("vol", 1f), 300);
        }
        if (i.getBooleanExtra("all", false)) {
            Handler h = handler;
            if (h == null) return;
            for (int k = 0; k < Cue.COUNT; k++) {
                Intent one = new Intent(ACTION_TEST).putExtra("cue", Cue.NAME[k]);
                h.sendMessageDelayed(h.obtainMessage(MSG_TEST, one), 400L * k);
            }
        }
    }
}
