package uos.silentdial.sfx;

import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.SoundPool;
import android.util.Log;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;

/**
 * 소리를 실제로 내는 곳 (API 19): 짧은 소리는 SoundPool, 반복 소리는 MediaPlayer.
 *
 * <ul>
 * <li>assets/audio/ 를 읽어 있는 파일만 올린다. 이름 끝의 _1.._n은 변형 (개수는 폴더에서 셈). 없는 소리는 조용히 건너뜀.</li>
 * <li>SoundPool은 올리는 데 시간이 걸린다 (다른 스레드에서 풂). 다 올라오기 전에 온 요청은 버린다.</li>
 * <li>4.4 SoundPool은 풀어 놓은 크기가 1MB를 넘으면 뒤를 자른다 → Ogg 머리·꼬리에서 길이를 읽어 넘는 파일은 MediaPlayer로 한 번 튼다.</li>
 * <li>반복 소리는 처음 필요할 때 열고, update()가 목표 크기까지 조금씩 옮긴다. 0이 되면 멈춰 두었다가 이어서 튼다.</li>
 * </ul>
 * 모든 메서드는 소리 스레드(GameAudio의 HandlerThread)에서만 부른다. MediaPlayer·SoundPool 알림도 그 스레드로 온다.
 */
final class AudioEngine implements AudioSink, SoundPool.OnLoadCompleteListener,
        MediaPlayer.OnPreparedListener, MediaPlayer.OnErrorListener, MediaPlayer.OnCompletionListener {
    static final String TAG = "SilentDialAudio";
    private static final String DIR = "audio";
    private static final int MAX_VAR = 8, MAX_LONG = 2;
    private static final int NONE = 0, PREPARING = 1, READY = 2, PLAYING = 3, FAILED = -1;

    private final AssetManager assets;
    private final boolean log;
    private SoundPool pool;
    private boolean paused, released;

    // ---- 한 번 나는 소리 ----
    private final int[] varCount = new int[Cue.COUNT];
    private final int[] soundId = new int[Cue.COUNT * MAX_VAR];
    private final String[] longAsset = new String[Cue.COUNT * MAX_VAR];   // SoundPool에 못 올리는 긴 파일
    private final int[] lastVar = new int[Cue.COUNT];
    private boolean[] ready = new boolean[128];                            // SoundPool 소리 번호별
    private final int[] streams = new int[16];                             // 최근에 튼 스트림 (멈출 때 끔)
    private int streamAt;
    private int seed = 0x2545F491;
    private final ArrayList<MediaPlayer> longPlayers = new ArrayList<MediaPlayer>();

    // ---- 반복 소리 ----
    private final String[] loopAsset = new String[Cue.LOOP_COUNT];
    private final MediaPlayer[] player = new MediaPlayer[Cue.LOOP_COUNT];
    private final int[] state = new int[Cue.LOOP_COUNT], fails = new int[Cue.LOOP_COUNT];
    private final float[] cur = new float[Cue.LOOP_COUNT], target = new float[Cue.LOOP_COUNT],
            perMs = new float[Cue.LOOP_COUNT], applied = new float[Cue.LOOP_COUNT];
    private final long[] idleMs = new long[Cue.LOOP_COUNT];
    private final boolean[] synced = new boolean[Cue.LOOP_COUNT];   // Cue.SYNC_LOOPS에 든 것
    private final int[] seekWait = new int[Cue.LOOP_COUNT];
    private long syncIdleMs, syncCheckMs;

    AudioEngine(AssetManager assets, boolean log) {
        this.assets = assets; this.log = log;
        for (int i : Cue.SYNC_LOOPS) synced[i] = true;
    }

    // =====================================================================
    // 올리기
    // =====================================================================

    void init() {
        pool = new SoundPool(Mix.MAX_STREAMS, AudioManager.STREAM_MUSIC, 0);
        pool.setOnLoadCompleteListener(this);
        Arrays.fill(lastVar, -1);
        String[] files = null;
        try { files = assets.list(DIR); } catch (Exception e) { Log.w(TAG, "cannot list assets/" + DIR + ": " + e); }
        if (files == null || files.length == 0) { Log.i(TAG, "no audio files (assets/" + DIR + " is empty): silent"); return; }
        Arrays.sort(files);
        byte[] buf = new byte[65536 + 64];
        long pcm = 0;
        int loaded = 0, loops = 0;
        // 메뉴 소리와 시작음을 먼저 (SoundPool은 넣은 순서대로 푼다)
        for (int pass = 0; pass < 2; pass++) {
            for (String f : files) {
                if (!f.endsWith(".ogg")) continue;
                String base = f.substring(0, f.length() - 4);
                int li = Cue.findLoop(base);
                if (li >= 0) {
                    if (pass == 0) { loopAsset[li] = DIR + "/" + f; loops++; }
                    continue;
                }
                int cue = cueOf(base);
                if (cue < 0) { if (pass == 0 && log) Log.d(TAG, "unused file " + f); continue; }
                boolean first = Cue.BUS[cue] == Cue.BUS_UI || cue == Cue.READY;
                if (first != (pass == 0) || varCount[cue] >= MAX_VAR) continue;
                long bytes = load(cue, DIR + "/" + f, buf);
                if (bytes >= 0) { loaded++; pcm += bytes; }
            }
        }
        Log.i(TAG, "audio: " + loaded + " one-shot files (~" + pcm / 1024 + " KB decoded), " + loops + " loops");
        if (log) {
            StringBuilder have = new StringBuilder("cues:"), miss = new StringBuilder("missing:");
            for (int i = 0; i < Cue.COUNT; i++) {
                if (varCount[i] > 0) have.append(' ').append(Cue.NAME[i]).append('x').append(varCount[i]);
                else miss.append(' ').append(Cue.NAME[i]);
            }
            for (int i = 0; i < Cue.LOOP_COUNT; i++) (loopAsset[i] != null ? have : miss).append(' ').append(Cue.LOOP_NAME[i]);
            Log.d(TAG, have.toString());
            Log.d(TAG, miss.toString());
        }
    }

    /** "sfx_step_3" → STEP, "sfx_door" → DOOR. 모르는 이름은 -1. */
    private static int cueOf(String base) {
        int cue = Cue.find(base);
        if (cue >= 0) return cue;
        int us = base.lastIndexOf('_');
        if (us <= 0 || us == base.length() - 1) return -1;
        for (int i = us + 1; i < base.length(); i++) if (base.charAt(i) < '0' || base.charAt(i) > '9') return -1;
        return Cue.find(base.substring(0, us));
    }

    /** @return 풀었을 때 크기(추정, 모르면 0). 실패하면 -1 */
    private long load(int cue, String path, byte[] buf) {
        int slot = cue * MAX_VAR + varCount[cue];
        long bytes = decodedBytes(path, buf);
        if (bytes > Mix.SOUNDPOOL_MAX_BYTES) {
            Log.w(TAG, path + ": " + bytes / 1024 + " KB decoded > SoundPool limit, will stream it");
            longAsset[slot] = path;
            varCount[cue]++;
            return 0;
        }
        try {
            AssetFileDescriptor fd = assets.openFd(path);
            try {
                int id = pool.load(fd, 1);
                if (id <= 0) { Log.w(TAG, path + ": SoundPool.load failed"); return -1; }
                soundId[slot] = id;
            } finally { fd.close(); }
        } catch (Exception e) {
            Log.w(TAG, path + ": " + e);
            return -1;
        }
        varCount[cue]++;
        return bytes < 0 ? 0 : bytes;
    }

    /**
     * Ogg Vorbis를 16비트 PCM으로 풀었을 때 바이트 수 (첫 쪽의 채널 수 × 마지막 쪽의 샘플 위치 × 2). 못 읽으면 -1.
     */
    private long decodedBytes(String path, byte[] buf) {
        InputStream in = null;
        try {
            in = assets.open(path, AssetManager.ACCESS_RANDOM);
            int len = in.available();
            int head = readFully(in, buf, 0, Math.min(64, len));
            if (head < 48 || buf[0] != 'O' || buf[1] != 'g' || buf[2] != 'g' || buf[3] != 'S') return -1;
            int pkt = 27 + (buf[26] & 0xff);
            if (pkt + 16 > head || buf[pkt] != 1 || buf[pkt + 1] != 'v') return -1;
            int channels = buf[pkt + 11] & 0xff;
            int tail = Math.min(len - head, 65536);
            long skip = len - head - tail;
            while (skip > 0) { long k = in.skip(skip); if (k <= 0) return -1; skip -= k; }
            int n = readFully(in, buf, 64, tail);
            for (int p = 64 + n - 14; p >= 64; p--) {
                if (buf[p] != 'O' || buf[p + 1] != 'g' || buf[p + 2] != 'g' || buf[p + 3] != 'S') continue;
                long granule = 0;
                for (int i = 7; i >= 0; i--) granule = (granule << 8) | (buf[p + 6 + i] & 0xff);
                if (granule <= 0) continue;   // 이 쪽에서 끝나는 묶음이 없음 → 앞쪽을 더 봄
                return granule * channels * 2;
            }
            return -1;
        } catch (Exception e) {
            return -1;
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignored) {}
        }
    }

    private static int readFully(InputStream in, byte[] buf, int off, int len) throws java.io.IOException {
        int n = 0;
        while (n < len) { int k = in.read(buf, off + n, len - n); if (k <= 0) break; n += k; }
        return n;
    }

    @Override public void onLoadComplete(SoundPool sp, int sampleId, int status) {
        if (status != 0) { Log.w(TAG, "SoundPool: sample " + sampleId + " failed to load (" + status + ")"); return; }
        if (sampleId >= ready.length) ready = Arrays.copyOf(ready, Math.max(sampleId + 1, ready.length * 2));
        if (sampleId >= 0) ready[sampleId] = true;
    }

    // =====================================================================
    // 한 번 나는 소리
    // =====================================================================

    @Override public void play(int cue, float gain, float pan, float rate) {
        if (released || paused || pool == null || cue < 0 || cue >= Cue.COUNT) return;
        int n = varCount[cue];
        if (n == 0) { if (log) Log.d(TAG, "cue " + Cue.NAME[cue] + " (no file)"); return; }
        // 변형: 바로 앞에 난 것만 빼고 고름
        int v = 0;
        if (n > 1) {
            int last = lastVar[cue];
            if (last < 0) v = random(n);
            else { v = random(n - 1); if (v >= last) v++; }
        }
        lastVar[cue] = v;
        int slot = cue * MAX_VAR + v;

        float g = gain * Cue.GAIN[cue] * Cue.bus(Cue.BUS[cue]);
        if (g <= 0.001f) return;
        if (g > 1f) g = 1f;
        if (pan < -1f) pan = -1f; else if (pan > 1f) pan = 1f;
        float l = pan > 0 ? g * (1f - pan) : g, r = pan < 0 ? g * (1f + pan) : g;
        if (Cue.JITTER[cue]) rate *= 1f + ((random(2001) - 1000) / 1000f) * Mix.RATE_JITTER;
        if (rate < 0.5f) rate = 0.5f; else if (rate > 2f) rate = 2f;

        if (longAsset[slot] != null) { playLong(longAsset[slot], l, r); return; }
        int id = soundId[slot];
        if (id <= 0 || id >= ready.length || !ready[id]) {
            if (log) Log.d(TAG, "cue " + Cue.NAME[cue] + " dropped (still loading)");
            return;
        }
        int stream = pool.play(id, l, r, Cue.PRIORITY[cue], 0, rate);
        if (stream != 0) { streams[streamAt] = stream; streamAt = (streamAt + 1) % streams.length; }
        if (log) Log.d(TAG, "cue " + Cue.NAME[cue] + (n > 1 ? "#" + (v + 1) : "") + " g=" + Math.round(g * 100) + " pan=" + Math.round(pan * 100)
                + " rate=" + Math.round(rate * 100) + (stream == 0 ? " (no free stream)" : ""));
    }

    private int random(int n) {
        seed ^= seed << 13; seed ^= seed >>> 17; seed ^= seed << 5;
        return (seed >>> 1) % n;
    }

    /** SoundPool에 못 올리는 긴 소리: MediaPlayer로 한 번 (동시에 MAX_LONG개까지). */
    private void playLong(String path, float l, float r) {
        if (longPlayers.size() >= MAX_LONG) return;
        try {
            MediaPlayer m = open(path, false);
            m.setVolume(l, r);
            longPlayers.add(m);
            m.prepareAsync();
            if (log) Log.d(TAG, "cue " + path + " (streamed) g=" + Math.round(Math.max(l, r) * 100));
        } catch (Exception e) {
            Log.w(TAG, path + ": " + e);
        }
    }

    private MediaPlayer open(String path, boolean looping) throws java.io.IOException {
        AssetFileDescriptor fd = assets.openFd(path);
        MediaPlayer m = new MediaPlayer();
        try {
            // 스트림은 기본값(STREAM_MUSIC) 그대로: SoundPool과 같은 음량 키를 따른다
            m.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
            m.setLooping(looping);
            m.setOnPreparedListener(this);
            m.setOnErrorListener(this);
            m.setOnCompletionListener(this);
        } catch (RuntimeException e) {
            m.release();
            throw e;
        } catch (java.io.IOException e) {
            m.release();
            throw e;
        } finally {
            fd.close();
        }
        return m;
    }

    // =====================================================================
    // 반복 소리
    // =====================================================================

    @Override public void loop(int loop, float volume, int fadeMs) {
        if (released || loop < 0 || loop >= Cue.LOOP_COUNT) return;
        if (volume < 0) volume = 0; else if (volume > 1) volume = 1;
        target[loop] = volume;
        float d = volume - cur[loop];
        if (d < 0) d = -d;
        perMs[loop] = fadeMs <= 0 ? 1f : Math.max(d, 0.05f) / fadeMs;
        if (log) Log.d(TAG, "loop " + Cue.LOOP_NAME[loop] + " -> " + Math.round(volume * 100) + " in " + fadeMs + "ms"
                + (loopAsset[loop] == null ? " (no file)" : ""));
    }

    /** 틱마다: 크기를 목표 쪽으로 옮기고, 필요해진 것은 틀고 0이 된 것은 멈춘다. 객체를 만들지 않는다. */
    void update(long dtMs) {
        if (released || paused) return;
        if (dtMs < 0) dtMs = 0; else if (dtMs > 250) dtMs = 250;
        updateSynced(dtMs);
        for (int i = 0; i < Cue.LOOP_COUNT; i++) {
            if (loopAsset[i] == null || state[i] == FAILED) continue;
            float t = target[i];
            if (state[i] != PLAYING) {
                if (t <= 0f || synced[i]) continue;   // 묶음은 updateSynced가 한꺼번에 틂
                if (state[i] == NONE) openLoop(i);
                else if (state[i] == READY) startLoop(i);
                continue;
            }
            float c = cur[i];
            if (c != t) {
                float step = perMs[i] * dtMs;
                if (c < t) { c += step; if (c > t) c = t; } else { c -= step; if (c < t) c = t; }
                cur[i] = c;
            }
            if (c != applied[i]) setLoopVolume(i, c);
            if (synced[i]) continue;                  // 묶음은 소리가 0이어도 같이 돌다가 같이 멈춤
            if (c > 0f || t > 0f) idleMs[i] = 0;
            else if ((idleMs[i] += dtMs) >= Mix.LOOP_IDLE_PAUSE_MS) pauseLoop(i);
        }
    }

    /**
     * 박자가 같은 음악 묶음 (Cue.SYNC_LOOPS: 잠입·긴장·탈출, 모두 100 BPM · 48초 · 첫 박에서 시작).
     * 하나라도 필요하면 모두 준비한 뒤 연달아 시작하고, 안 들리는 것도 크기 0으로 같이 돌려서 겹쳐 바꿀 때 박자가 맞게 한다.
     * 모두 0이 되면 같이 멈춘다 (멈춘 자리도 같아서 다음에 이어 틀어도 맞음).
     */
    private void updateSynced(long dtMs) {
        int[] g = Cue.SYNC_LOOPS;
        boolean wanted = false, playing = false, waiting = false;
        for (int k = 0; k < g.length; k++) {
            int i = g[k];
            if (loopAsset[i] == null || state[i] == FAILED) continue;
            if (target[i] > 0f || cur[i] > 0f) wanted = true;
            if (state[i] == PLAYING) playing = true;
        }
        if (wanted) {
            syncIdleMs = 0;
            for (int k = 0; k < g.length; k++) {
                int i = g[k];
                if (loopAsset[i] == null) continue;
                if (state[i] == NONE) openLoop(i);
                if (state[i] == PREPARING) waiting = true;
            }
            if (!waiting || playing) {
                for (int k = 0; k < g.length; k++) {
                    int i = g[k];
                    if (loopAsset[i] == null || state[i] != READY) continue;
                    if (playing) joinLoop(i); else startLoop(i);
                }
            }
        } else if (playing && (syncIdleMs += dtMs) >= Mix.LOOP_IDLE_PAUSE_MS) {
            for (int k = 0; k < g.length; k++) if (state[g[k]] == PLAYING) pauseLoop(g[k]);
            return;
        }
        if (playing && (syncCheckMs += dtMs) >= Mix.SYNC_CHECK_MS) { syncCheckMs = 0; resync(); }
    }

    /** 묶음에서 지금 가장 크게 들리는 것 (없으면 -1). */
    private int syncLead() {
        int lead = -1;
        float best = -1f;
        int[] g = Cue.SYNC_LOOPS;
        for (int k = 0; k < g.length; k++) if (state[g[k]] == PLAYING && cur[g[k]] > best) { best = cur[g[k]]; lead = g[k]; }
        return lead;
    }

    /** 묶음이 이미 도는 중에 늦게 준비된 것: 도는 것의 자리로 옮겨서 시작. */
    private void joinLoop(int i) {
        int lead = syncLead();
        try { if (lead >= 0) player[i].seekTo(player[lead].getCurrentPosition()); } catch (IllegalStateException ignored) {}
        startLoop(i);
    }

    /**
     * 가끔 재생 위치를 견줘 본다 (4.4의 setLooping은 이을 때 조금 쉬어서 여러 바퀴 돌면 어긋날 수 있음).
     * 안 들리는(크기 0) 것만 들리는 것의 자리로 옮긴다 — 들리는 것을 옮기면 끊겨 들린다.
     */
    private void resync() {
        int lead = syncLead();
        if (lead < 0) return;
        int[] g = Cue.SYNC_LOOPS;
        try {
            int dur = player[lead].getDuration();
            for (int k = 0; k < g.length; k++) {
                int i = g[k];
                if (i == lead || state[i] != PLAYING) continue;
                int d = player[i].getCurrentPosition() - player[lead].getCurrentPosition();
                if (dur > 0) { if (d > dur / 2) d -= dur; else if (d < -dur / 2) d += dur; }
                if (log) Log.d(TAG, "sync " + Cue.LOOP_NAME[i] + " " + d + "ms from " + Cue.LOOP_NAME[lead]);
                if (seekWait[i] > 0) { seekWait[i]--; continue; }
                if (applied[i] > 0f || (d <= Mix.SYNC_TOLERANCE_MS && d >= -Mix.SYNC_TOLERANCE_MS)) continue;
                player[i].seekTo(player[lead].getCurrentPosition());
                seekWait[i] = 3;   // 옮긴 뒤 몇 번은 그냥 둠 (자리 찾기가 정확하지 않아도 계속 옮기지 않게)
                if (log) Log.d(TAG, "sync " + Cue.LOOP_NAME[i] + " moved");
            }
        } catch (IllegalStateException ignored) {
        }
    }

    private void openLoop(int i) {
        try {
            MediaPlayer m = open(loopAsset[i], true);
            m.setVolume(0f, 0f);
            player[i] = m;
            state[i] = PREPARING;
            m.prepareAsync();
        } catch (Exception e) {
            Log.w(TAG, loopAsset[i] + ": " + e);
            state[i] = FAILED;
        }
    }

    private void startLoop(int i) {
        try {
            cur[i] = 0f;
            setLoopVolume(i, 0f);
            player[i].start();
            state[i] = PLAYING;
            idleMs[i] = 0;
            if (log) Log.d(TAG, "loop " + Cue.LOOP_NAME[i] + " start");
        } catch (IllegalStateException e) {
            failLoop(i, "start: " + e);
        }
    }

    private void pauseLoop(int i) {
        try {
            player[i].pause();
            state[i] = READY;
            if (log) Log.d(TAG, "loop " + Cue.LOOP_NAME[i] + " pause");
        } catch (IllegalStateException e) {
            failLoop(i, "pause: " + e);
        }
    }

    private void setLoopVolume(int i, float c) {
        applied[i] = c;
        float v = c * Cue.LOOP_GAIN[i] * Cue.bus(Cue.LOOP_BUS[i]);
        if (v > 1f) v = 1f;
        try { player[i].setVolume(v, v); } catch (IllegalStateException ignored) {}
    }

    /** 오류가 난 반복 소리는 닫는다. 두 번까지는 다음에 필요할 때 다시 연다. */
    private void failLoop(int i, String why) {
        Log.w(TAG, "loop " + Cue.LOOP_NAME[i] + " " + why);
        MediaPlayer m = player[i];
        player[i] = null;
        if (m != null) m.release();
        cur[i] = 0f; applied[i] = 0f;
        state[i] = ++fails[i] > 2 ? FAILED : NONE;
    }

    private int loopOf(MediaPlayer m) {
        for (int i = 0; i < Cue.LOOP_COUNT; i++) if (player[i] == m) return i;
        return -1;
    }

    @Override public void onPrepared(MediaPlayer m) {
        int i = loopOf(m);
        if (i >= 0) { if (state[i] == PREPARING) state[i] = READY; return; }   // 다음 update가 틂
        if (!longPlayers.contains(m)) return;
        try { m.start(); } catch (IllegalStateException e) { longPlayers.remove(m); m.release(); }
    }

    @Override public boolean onError(MediaPlayer m, int what, int extra) {
        int i = loopOf(m);
        if (i >= 0) failLoop(i, "error " + what + "/" + extra);
        else if (longPlayers.remove(m)) { Log.w(TAG, "streamed cue error " + what + "/" + extra); m.release(); }
        return true;
    }

    @Override public void onCompletion(MediaPlayer m) {
        if (longPlayers.remove(m)) m.release();
    }

    // =====================================================================
    // 화면을 떠남 / 돌아옴 / 끝
    // =====================================================================

    /** 모든 소리를 바로 끄고 반복 소리는 멈춰 둔다. */
    void pause() {
        if (released || paused) return;
        paused = true;
        if (pool != null) {
            for (int i = 0; i < streams.length; i++) { if (streams[i] != 0) pool.stop(streams[i]); streams[i] = 0; }
        }
        for (int i = longPlayers.size() - 1; i >= 0; i--) longPlayers.remove(i).release();
        for (int i = 0; i < Cue.LOOP_COUNT; i++) {
            if (state[i] == PLAYING) pauseLoop(i);
            cur[i] = 0f;
        }
        if (log) Log.d(TAG, "paused");
    }

    /** 다시 틀기: 반복 소리는 멈춘 곳부터 0에서 다시 커진다 (목표 크기는 그대로). */
    void resume() {
        if (released || !paused) return;
        paused = false;
        for (int i = 0; i < Cue.LOOP_COUNT; i++) perMs[i] = 1f / 500f;
        if (log) Log.d(TAG, "resumed");
    }

    void release() {
        if (released) return;
        released = true;
        for (int i = longPlayers.size() - 1; i >= 0; i--) longPlayers.remove(i).release();
        for (int i = 0; i < Cue.LOOP_COUNT; i++) {
            MediaPlayer m = player[i];
            player[i] = null; state[i] = NONE;
            if (m != null) m.release();
        }
        if (pool != null) { pool.release(); pool = null; }
        if (log) Log.d(TAG, "released");
    }
}
