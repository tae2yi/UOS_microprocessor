package uos.silentdial.net;

import android.content.Context;
import android.content.res.AssetManager;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import uos.silentdial.core.GameEvent;
import uos.silentdial.core.Leaderboard;
import uos.silentdial.core.Record;
import uos.silentdial.core.Sign;

/**
 * 온라인 기록판과 주고받기 (web-server/PLAN.md §5.3·§5.4). 엔진은 네트워크를 모르고 OutputCmd로 부탁하며, 결과는 GameEvent로 돌아간다.
 *
 * - 판 시작 티켓 (POST /api/v1/board/ticket), 기록 보내기 (POST /api/v1/board/records), 상위 목록 (GET /api/v1/board/top).
 * - 평문 HTTP + HMAC-SHA256 서명 (Android 4.4와 2013년으로 돌아가는 보드 시계 때문에 TLS 대신, PLAN.md §3).
 *   요청: "SD1\n" + METHOD + "\n" + PATH?QUERY + "\n" + BODY / 응답(티켓·목록): "SD1R\n" + PATH?QUERY + "\n" + BODY.
 * - 못 보낸 기록은 /sdcard/silentdial/pending.json 큐에 남겨 두고 15초 → 30 → … 5분 간격으로 다시 보낸다 (같은 rid는 서버가 한 번만 저장).
 * - 스레드 하나 (낮은 우선순위). 엔진·렌더·출력 스레드에서는 네트워크를 하지 않는다.
 *
 * 키: 빌드가 leaderboard.properties의 키를 무작위 mask와 XOR해 자바 클래스(KeyPart, build/gen)와 assets/lbm.bin에 나눠 넣는다.
 * 둘 중 하나라도 없으면 (키 없이 빌드) 기록판은 꺼진 채로, 기록은 큐에만 쌓인다.
 */
public final class RecordSync {
    private static final String TAG = "SilentDialNet";
    private static final int CONNECT_MS = 4000, READ_MS = 6000;
    private static final long RETRY_MIN_MS = 15000, RETRY_MAX_MS = 300000;
    private static final int QUEUE_MAX = 50, TOP_N = 10;
    private static final long TICKET_GIVE_UP_MS = 15 * 60 * 1000L;

    public interface Events { void post(GameEvent e); }

    private final String url, kid, app;
    private final byte[] key;          // null = 기록판 꺼짐 (키 없이 빌드)
    private final File dir;
    private final String boardId;
    private final SecureRandom rnd = new SecureRandom();

    private final LinkedBlockingQueue<Runnable> jobs = new LinkedBlockingQueue<Runnable>();
    private final List<JSONObject> queue = new ArrayList<JSONObject>();   // 보낼 기록 (스레드 안에서만)
    private volatile Leaderboard cache;
    private volatile Events events;
    private volatile Thread thread;
    private volatile boolean running;

    // 티켓: 가장 최근에 부탁받은 판만 (그 판이 끝나기 전에 못 받으면 오프라인 판)
    private String ticketCat;
    private int ticketRound = -1;
    private long ticketSince, ticketNextMs;
    private long retryMs = RETRY_MIN_MS, nextSendMs;

    public RecordSync(Context ctx) {
        AssetManager am = ctx.getAssets();
        Properties p = new Properties();
        try { InputStream in = am.open("leaderboard.properties"); p.load(in); in.close(); } catch (Exception e) { /* 없으면 꺼짐 */ }
        url = trimSlash(p.getProperty("url", ""));
        kid = p.getProperty("kid", "");
        byte[] k = null;
        try {
            byte[] a = (byte[]) Class.forName("uos.silentdial.net.KeyPart").getField("A").get(null);
            byte[] m = readAll(am.open("lbm.bin"));
            if (a.length > 0 && a.length == m.length) { k = new byte[a.length]; for (int i = 0; i < a.length; i++) k[i] = (byte) (a[i] ^ m[i]); }
        } catch (Throwable t) { /* 키 없이 빌드 */ }
        key = url.isEmpty() || kid.isEmpty() ? null : k;
        String ver = "?";
        try { ver = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName; } catch (Exception e) { /* 그대로 */ }
        app = ver;

        File d = new File("/sdcard/silentdial");
        if (!(d.isDirectory() || d.mkdirs()) || !d.canWrite()) d = ctx.getFilesDir();   // /sdcard를 못 쓰면 앱 내부 폴더
        dir = d;
        boardId = loadBoardId();
        loadQueue();
        cache = loadTop();
        Log.i(TAG, "leaderboard " + (key != null ? "on: " + url + " (" + kid + ")" : "off (no key in this build)")
                + ", board " + boardId.substring(0, 8) + ", " + queue.size() + " waiting, dir " + dir);
    }

    public boolean enabled() { return key != null; }

    /** 켤 때 보여 줄 기록판 (지난번에 받아 둔 것). */
    public Leaderboard cached() { return cache; }

    /** 지난번 닉네임 (없으면 null). */
    public String lastName() {
        String t = readText(new File(dir, "names.txt"));
        if (t == null) return null;
        String first = t.split("\n")[0].trim();
        return first.isEmpty() ? null : first;
    }

    public synchronized void start(Events sink) {
        events = sink;
        if (thread != null) return;
        running = true;
        thread = new Thread(new Runnable() { public void run() { loop(); } }, "RecordSync");
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.setDaemon(true);
        thread.start();
        fetchTop();   // 켤 때 한 번 (큐도 같이 비움)
    }

    public synchronized void stop() {
        running = false;
        if (thread != null) thread.interrupt();
        thread = null;
    }

    // ---- 엔진이 부탁하는 것 (OutputThread에서 부름, 바로 돌아감) ----

    public void ticket(final String cat, final int round) {
        jobs.offer(new Runnable() { public void run() {
            ticketCat = cat; ticketRound = round; ticketSince = SystemClock.uptimeMillis(); ticketNextMs = 0;
        } });
    }

    public void submit(final Record r) {
        // 보드 시계로 판이 끝난 시각 (서버는 끝~보낸 시각의 차이만 씀, 시계가 틀려도 됨)
        final long endWall = System.currentTimeMillis() - Math.max(0, SystemClock.uptimeMillis() - r.endMs);
        jobs.offer(new Runnable() { public void run() {
            try {
                queue.add(new JSONObject(r.toJson(boardId, app, endWall, 0)));
                while (queue.size() > QUEUE_MAX) queue.remove(0);
                saveQueue();
                rememberName(r.nickname);
            } catch (Exception e) { Log.w(TAG, "queue: " + e); }
            nextSendMs = 0; retryMs = RETRY_MIN_MS;   // 새 기록은 바로 보내 봄
        } });
    }

    public void fetchTop() {
        jobs.offer(new Runnable() { public void run() { nextSendMs = 0; topNow(); } });
    }

    // ------------------------------------------------------------------

    private void loop() {
        while (running) {
            try {
                long now = SystemClock.uptimeMillis();
                long wait = Math.max(50, Math.min(nextWake(now) - now, 5000));
                Runnable j = jobs.poll(wait, TimeUnit.MILLISECONDS);
                if (j != null) j.run();
                if (key == null) continue;
                now = SystemClock.uptimeMillis();
                if (ticketRound >= 0 && now >= ticketNextMs) ticketNow(now);
                if (!queue.isEmpty() && now >= nextSendMs) flush();
            } catch (InterruptedException e) {
                return;
            } catch (Throwable t) {
                Log.w(TAG, "loop: " + t);
            }
        }
    }

    private long nextWake(long now) {
        long w = now + 5000;
        if (key == null) return w;
        if (ticketRound >= 0) w = Math.min(w, ticketNextMs);
        if (!queue.isEmpty()) w = Math.min(w, nextSendMs);
        return w;
    }

    private void ticketNow(long now) {
        if (now - ticketSince > TICKET_GIVE_UP_MS) { ticketRound = -1; return; }
        try {
            String nonce = hex(16);
            byte[] body = ("{\"v\":1,\"board\":\"" + boardId + "\",\"cat\":\"" + ticketCat + "\",\"nonce\":\"" + nonce + "\"}").getBytes("UTF-8");
            Reply r = call("POST", "/api/v1/board/ticket", body, true);
            if (r.code == 201 && r.signed) {
                JSONObject o = new JSONObject(r.text);
                if (nonce.equals(o.optString("nonce")) && o.optBoolean("ok")) {
                    post(GameEvent.netTicket(SystemClock.uptimeMillis(), ticketRound, o.getString("ticket")));
                    Log.i(TAG, "ticket for round " + ticketRound + " (" + ticketCat + ")");
                    ticketRound = -1;
                    return;
                }
            }
            Log.w(TAG, "ticket: HTTP " + r.code + (r.signed ? "" : " (unsigned)"));
        } catch (Exception e) {
            Log.w(TAG, "ticket: " + e);
        }
        ticketNextMs = SystemClock.uptimeMillis() + 10000;   // 판 도중에 연결되면 받을 수 있게 다시 해 봄
    }

    /** 큐의 기록을 오래된 것부터 보냄. 한 건이라도 연결이 안 되면 그만두고 나중에. */
    private void flush() {
        boolean changed = false;
        while (!queue.isEmpty()) {
            JSONObject rec = queue.get(0);
            String rid = rec.optString("rid");
            Reply r;
            try {
                rec.put("clientSendMs", System.currentTimeMillis());
                r = call("POST", "/api/v1/board/records", rec.toString().getBytes("UTF-8"), false);
            } catch (Exception e) {
                Log.w(TAG, "send " + rid.substring(0, 8) + ": " + e);
                backoff(0);
                post(GameEvent.netRecord(SystemClock.uptimeMillis(), rid, GameEvent.REC_QUEUED, 0, 0));
                break;
            }
            if (r.code == 200 || r.code == 201) {
                queue.remove(0); changed = true;
                int rank = 0, total = 0;
                try { JSONObject o = new JSONObject(r.text); rank = o.optInt("rank"); total = o.optInt("total"); } catch (Exception e) { /* 순위 없이 */ }
                Log.i(TAG, "sent " + rid.substring(0, 8) + ": rank " + rank + "/" + total + (r.code == 200 ? " (already there)" : ""));
                post(GameEvent.netRecord(SystemClock.uptimeMillis(), rid, GameEvent.REC_SAVED, rank, total));
                retryMs = RETRY_MIN_MS;
            } else if (r.code == 422 || r.code == 400 || r.code == 413) {   // 다시 보내도 같음
                queue.remove(0); changed = true;
                Log.w(TAG, "rejected " + rid.substring(0, 8) + ": " + r.text);
                post(GameEvent.netRecord(SystemClock.uptimeMillis(), rid, GameEvent.REC_REJECTED, 0, 0));
            } else {   // 401(키), 429(잦음), 5xx, 그 밖: 남겨 두고 나중에
                Log.w(TAG, "send " + rid.substring(0, 8) + ": HTTP " + r.code + " " + r.text);
                backoff(r.code == 429 ? r.retryAfterMs : 0);
                post(GameEvent.netRecord(SystemClock.uptimeMillis(), rid, GameEvent.REC_QUEUED, 0, 0));
                break;
            }
        }
        if (changed) { saveQueue(); topNow(); }
    }

    private void backoff(long atLeastMs) {
        nextSendMs = SystemClock.uptimeMillis() + Math.max(retryMs, atLeastMs);
        retryMs = Math.min(RETRY_MAX_MS, retryMs * 2);
    }

    /** 네 종류의 상위 목록. 서명이 맞는 것만 쓰고, 하나도 못 받으면 캐시 그대로 (오프라인). */
    private void topNow() {
        boolean fresh = false;
        Leaderboard b = cache;
        if (key != null) {
            JSONObject raw = new JSONObject();
            for (String cat : Leaderboard.CATS) {
                try {
                    Reply r = call("GET", "/api/v1/board/top?cat=" + cat + "&n=" + TOP_N + "&nonce=" + hex(8), null, true);
                    if (r.code != 200 || !r.signed) { Log.w(TAG, "top " + cat + ": HTTP " + r.code + (r.signed ? "" : " (unsigned)")); break; }
                    Leaderboard.Table t = parseTable(new JSONObject(r.text));
                    if (t == null) break;
                    b = b.with(t);
                    raw.put(cat, new JSONObject(r.text));
                    fresh = true;
                } catch (Exception e) {
                    Log.w(TAG, "top " + cat + ": " + e);
                    break;
                }
            }
            if (fresh) { cache = b; mergeTopFile(raw); }
        }
        post(GameEvent.netTop(SystemClock.uptimeMillis(), b, queue.size(), fresh));
    }

    private static Leaderboard.Table parseTable(JSONObject o) throws Exception {
        if (!o.optBoolean("ok")) return null;
        JSONArray rows = o.getJSONArray("rows");
        List<Leaderboard.Row> list = new ArrayList<Leaderboard.Row>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject r = rows.getJSONObject(i);
            list.add(new Leaderboard.Row(r.getInt("rank"), r.getString("nickname"), r.getInt("score")));
        }
        return new Leaderboard.Table(o.getString("cat"), o.optInt("total"), o.optString("updatedKst", ""), list);
    }

    // ---- HTTP + 서명 ----

    private static final class Reply { int code; String text = ""; boolean signed; long retryAfterMs; }

    private Reply call(String method, String pathQuery, byte[] body, boolean wantSigned) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url + pathQuery).openConnection();
        try {
            c.setConnectTimeout(CONNECT_MS); c.setReadTimeout(READ_MS);
            c.setUseCaches(false);
            c.setRequestMethod(method);
            c.setRequestProperty("Connection", "close");
            c.setRequestProperty("X-SD-Key", kid);
            byte[] b = body != null ? body : new byte[0];
            if ("POST".equals(method)) {
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(b.length);
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                c.setRequestProperty("X-SD-Sig", Sign.request(key, method, pathQuery, b));
                OutputStream o = c.getOutputStream(); o.write(b); o.close();
            }
            Reply r = new Reply();
            r.code = c.getResponseCode();
            InputStream in = r.code >= 400 ? c.getErrorStream() : c.getInputStream();
            byte[] got = in != null ? readAll(in) : new byte[0];
            r.text = new String(got, "UTF-8");
            String ra = c.getHeaderField("Retry-After");
            if (ra != null) try { r.retryAfterMs = Long.parseLong(ra.trim()) * 1000; } catch (NumberFormatException e) { /* 무시 */ }
            if (wantSigned) {
                String sig = c.getHeaderField("X-SD-Sig");
                r.signed = sig != null && Sign.same(sig.trim().toLowerCase(java.util.Locale.US), Sign.response(key, pathQuery, got));
            }
            return r;
        } finally {
            c.disconnect();
        }
    }

    private void post(GameEvent e) { Events s = events; if (s != null) s.post(e); }

    // ---- 파일 (/sdcard/silentdial: 앱을 다시 깔아도 남음) ----

    private String loadBoardId() {
        File f = new File(dir, "board.id");
        String t = readText(f);
        if (t != null && t.trim().matches("[0-9a-f]{32}")) return t.trim();
        String id = hex(16);
        writeAtomic(f, id + "\n");
        return id;
    }

    private void loadQueue() {
        String t = readText(new File(dir, "pending.json"));
        if (t == null) return;
        try {
            JSONArray a = new JSONArray(t);
            for (int i = 0; i < a.length(); i++) queue.add(a.getJSONObject(i));
        } catch (Exception e) { Log.w(TAG, "pending.json: " + e); }
    }

    private void saveQueue() {
        JSONArray a = new JSONArray();
        for (JSONObject o : queue) a.put(o);
        writeAtomic(new File(dir, "pending.json"), a.toString());
    }

    private Leaderboard loadTop() {
        String t = readText(new File(dir, "top.json"));
        Leaderboard b = Leaderboard.EMPTY;
        if (t == null) return b;
        try {
            JSONObject all = new JSONObject(t);
            for (String cat : Leaderboard.CATS) if (all.has(cat)) { Leaderboard.Table tb = parseTable(all.getJSONObject(cat)); if (tb != null) b = b.with(tb); }
        } catch (Exception e) { Log.w(TAG, "top.json: " + e); }
        return b;
    }

    private void mergeTopFile(JSONObject fresh) {
        try {
            String t = readText(new File(dir, "top.json"));
            JSONObject all = t != null ? new JSONObject(t) : new JSONObject();
            for (String cat : Leaderboard.CATS) if (fresh.has(cat)) all.put(cat, fresh.getJSONObject(cat));
            writeAtomic(new File(dir, "top.json"), all.toString());
        } catch (Exception e) { Log.w(TAG, "top.json save: " + e); }
    }

    /** 최근 이름 3개 (맨 앞이 지난번). */
    private void rememberName(String name) {
        if (name == null) return;
        List<String> names = new ArrayList<String>();
        names.add(name);
        String t = readText(new File(dir, "names.txt"));
        if (t != null) for (String n : t.split("\n")) { n = n.trim(); if (!n.isEmpty() && !names.contains(n) && names.size() < 3) names.add(n); }
        StringBuilder b = new StringBuilder();
        for (String n : names) b.append(n).append('\n');
        writeAtomic(new File(dir, "names.txt"), b.toString());
    }

    private String hex(int bytes) {
        byte[] b = new byte[bytes];
        rnd.nextBytes(b);
        StringBuilder s = new StringBuilder(bytes * 2);
        for (byte x : b) s.append(String.format("%02x", x & 0xff));
        return s.toString();
    }

    private static String trimSlash(String u) { u = u.trim(); while (u.endsWith("/")) u = u.substring(0, u.length() - 1); return u; }

    private static String readText(File f) {
        if (!f.isFile()) return null;
        try { return new String(readAll(new FileInputStream(f)), "UTF-8"); } catch (Exception e) { return null; }
    }

    /** 임시 파일에 쓰고 이름 바꾸기 (쓰다가 꺼져도 앞의 파일이 남음). */
    private static void writeAtomic(File f, String text) {
        File tmp = new File(f.getPath() + ".tmp");
        try {
            FileOutputStream o = new FileOutputStream(tmp);
            o.write(text.getBytes("UTF-8"));
            o.getFD().sync();
            o.close();
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f); }
        } catch (Exception e) { Log.w(TAG, "write " + f + ": " + e); }
    }

    private static byte[] readAll(InputStream in) throws java.io.IOException {
        try {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
            return b.toByteArray();
        } finally { in.close(); }
    }

}
