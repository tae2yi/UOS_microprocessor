package uos.silentdial.hw;

import android.os.SystemClock;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import uos.silentdial.core.GameConfig;
import uos.silentdial.core.GameEngine;
import uos.silentdial.core.GameEvent;
import uos.silentdial.core.MapData;
import uos.silentdial.core.OutputCmd;
import uos.silentdial.core.Ranking;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Sensors;
import uos.silentdial.core.Types;

/**
 * 스레드 묶음 (project-overview.md 스레드 표, game-schema.md §4).
 *
 *  DialThread · CdsThread · ClimateThread · ButtonThread ──GameEvent──▶ EngineThread(GameEngine)
 *  EngineThread ──OutputCmd──▶ OutputThread ─┬─ 진동·LED·FND (빠름, 바로)
 *                                            ├─ LcdWorker   (글자당 4ms, 최신 것만)
 *                                            ├─ PiezoWorker (기존 드라이버는 소리마다 500ms 블록)
 *                                            ├─ StepWorker  (스텝마다 5ms)
 *                                            └─ EepromWorker(64바이트 약 0.2초)
 *  EngineThread ──RenderSnapshot(volatile)──▶ 렌더 스레드
 *  EngineThread ──OutputTap(소리 나는 명령 + 직전·직후 스냅샷)──▶ 게임 소리 (sfx.GameAudio, 스피커)
 *
 * 센서 스레드는 "무슨 일이 일어났는지"만 보고하고 판단은 GameEngine이 한다.
 * 장치가 없으면 그 스레드는 만들지 않는다 (에뮬레이터에서는 화면 입력으로 대신).
 */
public final class Hub implements GameEngine.Host {
    private static final String TAG = "SilentDial";

    private final BlockingQueue<GameEvent> events = new LinkedBlockingQueue<GameEvent>();
    private final BlockingQueue<OutputCmd> outputs = new LinkedBlockingQueue<OutputCmd>();
    private final List<Thread> threads = new ArrayList<Thread>();
    private volatile boolean running;

    public final int devices;
    public final GameEngine engine;
    private volatile boolean calibrateBegin, calibrateEnd;

    // ---- [소리] 엔진 출력 엿듣기 (sfx.GameAudio). 보드 장치 경로(OutputLoop)는 그대로다 ----
    /**
     * 소리와 관계있는 출력 명령(PIEZO, PIEZO_TONE, VIB_TICK)을 그 명령을 낸 handle()의 직전·직후 스냅샷과 함께 받는다.
     * 같은 Types.Sound라도 어느 화면에서 났는지에 따라 뜻이 달라서 스냅샷을 같이 준다. 엔진 스레드에서 불리므로 바로 돌아와야 한다.
     */
    public interface OutputTap { void onOutput(OutputCmd c, RenderSnapshot before, RenderSnapshot after); }

    private volatile OutputTap tap;
    private final ArrayList<OutputCmd> tapped = new ArrayList<OutputCmd>();   // 엔진 스레드만 씀

    public void setOutputTap(OutputTap t) { tap = t; }

    /** 엔진에 이벤트 하나를 넣고, 그동안 나온 소리 명령을 tap에 넘긴다. */
    private void handle(GameEvent e) {
        OutputTap t = tap;
        if (t == null) { tapped.clear(); engine.handle(e); return; }
        RenderSnapshot before = engine.snapshot();
        engine.handle(e);
        int n = tapped.size();
        if (n == 0) return;
        RenderSnapshot after = engine.snapshot();
        for (int i = 0; i < n; i++) t.onOutput(tapped.get(i), before, after);
        tapped.clear();
    }

    public Hub(MapData map) {
        devices = Native.LOADED ? Native.open(GameConfig.VR_CHANNEL, GameConfig.CDS_CHANNEL, true) : 0;
        Log.i(TAG, "devices: " + Native.describe(devices));
        Ranking ranking = new Ranking();
        if (has(Native.D_EEPROM)) ranking = Ranking.decode(Native.eepromRead(0, Ranking.SIZE));
        engine = new GameEngine(new OutputCmd.Sink() {
            public void send(OutputCmd c) {
                outputs.offer(c);
                // [소리] handle()이 끝난 뒤 tap으로 (엔진 스레드 안에서만 불림)
                if (tap != null && (c.type == OutputCmd.Type.PIEZO || c.type == OutputCmd.Type.PIEZO_TONE || c.type == OutputCmd.Type.VIB_TICK)) tapped.add(c);
            }
        }, this, System.nanoTime(), ranking, map);
        // 기존 피에조 드라이버(500ms 고정)면 무전 삑을 낼 수 없어 순찰 일지로 (§5.12). 장치가 없으면(에뮬레이터) 화면으로 진행.
        if (has(Native.D_PIEZO) && Native.piezoKernel() != 1) engine.setRadioEnabled(false);
    }

    public boolean has(int dev) { return (devices & dev) != 0; }

    /** UI 스레드의 대체 입력(터치·키)도 같은 큐로 들어온다 (§4.1). */
    public void post(GameEvent e) { events.offer(e); }

    public RenderSnapshot snapshot() { return engine.snapshot(); }

    public static long now() { return SystemClock.uptimeMillis(); }

    // GameEngine.Host — 엔진 스레드에서 불림. CdsThread가 다음 샘플에서 처리한다.
    public void calibrateLight(boolean begin) { if (begin) calibrateBegin = true; else calibrateEnd = true; }

    public void start() {
        running = true;
        spawn("EngineThread", new Runnable() { public void run() { engineLoop(); } });
        spawn("OutputThread", new OutputLoop());
        if (has(Native.D_VR)) spawn("DialThread", new Runnable() { public void run() { dialLoop(); } });
        if (has(Native.D_CDS)) spawn("CdsThread", new Runnable() { public void run() { cdsLoop(); } });
        if (has(Native.D_SHT)) spawn("ClimateThread", new Runnable() { public void run() { climateLoop(); } });
        if (has(Native.D_BTN)) spawn("ButtonThread", new Runnable() { public void run() { buttonLoop(); } });
    }

    public void stop() {
        running = false;
        for (Thread t : threads) t.interrupt();
        // ButtonThread는 read()에서 블록 중이라 close()가 fd를 닫아야 풀린다.
        if (Native.LOADED && devices != 0) {
            Native.vibStop();
            Native.close();
        }
        threads.clear();
    }

    private void spawn(String name, Runnable r) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        threads.add(t);
        t.start();
    }

    private static boolean sleep(long ms) {
        try { Thread.sleep(ms); return true; } catch (InterruptedException e) { return false; }
    }

    // ------------------------------------------------------------------
    // EngineThread: 이벤트를 기다리다가 ENGINE_TICK_MS마다 TICK
    // ------------------------------------------------------------------

    private void engineLoop() {
        long nextTick = now();
        while (running) {
            long wait = nextTick - now();
            if (wait <= 0) {
                handle(GameEvent.tick(now()));
                nextTick += GameConfig.ENGINE_TICK_MS;
                if (nextTick < now()) nextTick = now() + GameConfig.ENGINE_TICK_MS;   // 밀렸으면 따라잡지 않음
                continue;
            }
            GameEvent e;
            try { e = events.poll(wait, TimeUnit.MILLISECONDS); } catch (InterruptedException ie) { return; }
            if (e != null) handle(e);
        }
    }

    // ------------------------------------------------------------------
    // 센서 스레드
    // ------------------------------------------------------------------

    private void dialLoop() {
        Sensors.DialFilter f = new Sensors.DialFilter();
        boolean idleSent = true;
        while (running && sleep(GameConfig.DIAL_POLL_MS)) {
            long t = now();
            if (f.feed(Native.adcRead(GameConfig.VR_CHANNEL), t)) {
                post(GameEvent.dial(t, f.value(), f.speed()));
                idleSent = false;
            } else if (!idleSent && t - f.lastChangeMs() >= GameConfig.DIAL_IDLE_MS) {
                post(GameEvent.dialIdle(t));
                idleSent = true;
            }
        }
    }

    private void cdsLoop() {
        Sensors.LightDetector d = new Sensors.LightDetector();
        while (running && sleep(GameConfig.CDS_POLL_MS)) {
            if (calibrateBegin) { calibrateBegin = false; d.startCalibration(); }
            if (calibrateEnd) { calibrateEnd = false; d.endCalibration(); Log.i(TAG, "CDS bright = " + d.bright()); }
            int raw = Native.adcRead(GameConfig.CDS_CHANNEL);
            if (d.feed(raw)) post(GameEvent.light(now(), d.covered(), raw));
        }
    }

    private void climateLoop() {
        Sensors.BreathDetector b = new Sensors.BreathDetector(GameConfig.CLIMATE_POLL_MS);
        while (running && sleep(GameConfig.CLIMATE_POLL_MS)) {
            int[] v = Native.sht20Read();   // 습도 22ms + 온도 65ms 블록
            if (v == null) continue;
            float rh = v[0] / 10f, temp = v[1] / 10f;
            long t = now();
            if (b.feed(rh)) post(GameEvent.breath(t, rh, b.baseline()));
            post(GameEvent.climate(t, rh, temp));
        }
    }

    private void buttonLoop() {
        int[] out = new int[5];
        while (running) {
            if (Native.buttonWait(out) < 0) { if (!sleep(100)) return; continue; }
            // 수정 드라이버의 시각은 CLOCK_MONOTONIC = uptimeMillis와 같은 시계
            long t = out[4] == 1 ? out[2] * 1000L + out[3] / 1000 : now();
            post(GameEvent.button(t, out[0], out[1] == 1, out[4] == 1));
        }
    }

    // ------------------------------------------------------------------
    // OutputThread와 느린 장치 작업자
    // ------------------------------------------------------------------

    private final class OutputLoop implements Runnable {
        private final Worker lcd = new Worker("LcdWorker", true) {
            void exec(OutputCmd c) { Native.lcdShow(c.s1, c.s2); }
        };
        private final Worker piezo = new Worker("PiezoWorker", false) {
            void exec(OutputCmd c) {
                if (c.type == OutputCmd.Type.PIEZO_TONE) Sounds.tone(c.a, c.b); else Sounds.play(c.sound);
            }
        };
        private final Worker step = new Worker("StepWorker", false) {
            void exec(OutputCmd c) { Native.stepMove(c.a, c.b); }
        };
        private final Worker eeprom = new Worker("EepromWorker", false) {
            void exec(OutputCmd c) { Log.i(TAG, "EEPROM save: " + Native.eepromWrite(0, c.data)); }
        };

        public void run() {
            boolean hw = devices != 0;
            if (hw) {
                if (has(Native.D_LCD)) lcd.start();
                if (has(Native.D_PIEZO)) { Sounds.init(); piezo.start(); }
                if (has(Native.D_STEP)) step.start();
                if (has(Native.D_EEPROM)) eeprom.start();
            }
            while (running) {
                OutputCmd c;
                try { c = outputs.take(); } catch (InterruptedException e) { break; }
                if (!hw) continue;
                switch (c.type) {
                    case VIB_LEVEL: if (has(Native.D_VIB)) Native.vibDuty(c.a); break;
                    case VIB_TICK: if (has(Native.D_VIB)) Native.vibTick(c.a, c.b); break;
                    case VIB_STOP: if (has(Native.D_VIB)) Native.vibStop(); break;
                    case LED_SET: if (has(Native.D_LED)) Native.ledSet(c.a); break;
                    case FND_SHOW: if (has(Native.D_FND)) Native.fndShow(c.s1); break;
                    case LCD_SHOW: if (has(Native.D_LCD)) lcd.offer(c); break;
                    case PIEZO: case PIEZO_TONE: if (has(Native.D_PIEZO)) piezo.offer(c); break;
                    case STEP_MOVE: if (has(Native.D_STEP)) step.offer(c); break;
                    case EEPROM_SAVE: if (has(Native.D_EEPROM)) eeprom.offer(c); break;
                }
            }
            lcd.interrupt(); piezo.interrupt(); step.interrupt(); eeprom.interrupt();
        }
    }

    /** 느린 장치 하나를 맡는 스레드. latestOnly면 밀린 명령 중 마지막 것만 실행 (상태성 장치). */
    private abstract static class Worker extends Thread {
        private final BlockingQueue<OutputCmd> q = new LinkedBlockingQueue<OutputCmd>();
        private final boolean latestOnly;

        Worker(String name, boolean latestOnly) { super(name); this.latestOnly = latestOnly; setDaemon(true); }

        void offer(OutputCmd c) { q.offer(c); }

        abstract void exec(OutputCmd c);

        @Override public void run() {
            while (true) {
                OutputCmd c;
                try { c = q.take(); } catch (InterruptedException e) { return; }
                if (latestOnly) { OutputCmd n; while ((n = q.poll()) != null) c = n; }
                else if (q.size() > 3) { OutputCmd n; while (q.size() > 1 && (n = q.poll()) != null) c = n; }  // 밀린 소리는 버림
                exec(c);
            }
        }
    }

    /** 피에조 소리 (§8.2). 음 번호 0 = C4 … 23 = B5 (평균율). 음 -1은 쉼. */
    static final class Sounds {
        private static boolean kernel;

        static void init() { kernel = Native.piezoKernel() == 1; }

        private static final int[][] TICK = { { 19, 20 } }, CLICK = { { 23, 15 } }, STEP = { { 0, 40 } };
        private static final int[][] OK = { { 12, 60 }, { 16, 90 } };
        private static final int[][] WARN = { { 2, 120 }, { -1, 80 }, { 2, 120 } };
        private static final int[][] SIREN = { { 12, 300 }, { 7, 300 }, { 12, 300 }, { 7, 300 }, { 12, 300 }, { 7, 300 } };
        private static final int[][] OPEN = { { 12, 100 }, { 16, 100 }, { 19, 220 } };
        private static final int[][] CLEAR = { { 12, 120 }, { 16, 120 }, { 19, 120 }, { 23, 360 } };
        private static final int[][] FAIL = { { 7, 150 }, { 0, 300 } };
        private static final int[][] KEY = { { 14, 30 } };
        private static final int[][] RADIO = { { 19, 60 }, { -1, 40 }, { 21, 60 }, { -1, 40 }, { 23, 120 } };

        /** 무전 삑 하나 (수정 드라이버만, 바로 반환). */
        static void tone(int note, int ms) { if (kernel) Native.piezoTone(note, ms); }

        static void play(Types.Sound s) {
            int[][] seq;
            switch (s) {
                case TICK: seq = TICK; break;
                case CLICK: seq = CLICK; break;
                case STEP: seq = STEP; break;
                case OK: seq = OK; break;
                case WARN: seq = WARN; break;
                case SIREN: seq = SIREN; break;
                case OPEN: seq = OPEN; break;
                case CLEAR: seq = CLEAR; break;
                case KEY: seq = KEY; break;
                case RADIO: seq = RADIO; break;
                default: seq = FAIL; break;
            }
            if (!kernel) {
                // 기존 드라이버: 소리마다 500ms 블록이라 짧은 소리는 생략하고 첫 음만 낸다.
                if (seq == TICK || seq == CLICK || seq == STEP || seq == KEY) return;
                Native.piezoTone(seq[0][0], 500);
                return;
            }
            for (int[] n : seq) {
                if (n[0] >= 0) Native.piezoTone(n[0], n[1]);
                if (!sleep(n[1] + 10)) return;   // 수정 드라이버는 바로 반환하므로 길이만큼 기다림
            }
        }
    }
}
