package uos.silentdial.net;

import android.content.res.AssetManager;
import android.os.Process;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedSelectorException;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;

import uos.silentdial.core.GameConfig;
import uos.silentdial.core.GameEvent;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.VsRoute;
import uos.silentdial.core.VsState;
import uos.silentdial.hw.Hub;

/**
 * 관제실 대전 웹서버 (docs/multiplayer.md §5.1, §5.2). 보드가 직접 웹서버가 되어 관제사 폰 브라우저가 붙는다.
 *
 *  NetThread     포트를 열고(VS_PORT, 쓰는 중이면 +1 … +9) IP를 찾아 GameEvent.netLink 한 번. 그 뒤 accept와
 *                짧은 요청(파일·상태·명령)을 바로 처리하고, /api/stream 연결은 NetPushThread로 넘긴다
 *  NetPushThread 200ms마다 최신 스냅샷의 vs를 JSON으로 모든 스트림에 씀 (SSE). 관제사의 스트림이 살아 있으면 1초마다 NET_ALIVE,
 *                5초마다 IP를 다시 찾아 바뀌었으면 netLink (앱을 켠 뒤에 핫스팟에 붙는 경우)
 *
 * 판단은 하지 않는다: 받은 명령은 GameEvent.netCmd로 엔진 큐에, 보내는 JSON은 엔진이 만든 VsState 그대로 (센서 스레드와 같은 원칙).
 * 소켓은 모두 논블로킹(java.nio)이다. 아무것도 안 보내는 미리 연결(브라우저 preconnect)이나 사라진 폰 하나가 스레드를 붙잡지 않게.
 * 무엇이 실패해도 게임에는 영향이 없어야 한다 (모두 잡아서 로그만, 태그 SilentDial).
 */
public final class NetServer {
    private static final String TAG = "SilentDial";

    private static final int PORT_TRIES = 10;                 // VS_PORT, VS_PORT+1 … +9
    private static final int PUSH_MS = 200, ALIVE_MS = 1000, IP_CHECK_MS = 5000;
    private static final int REQUEST_MS = 3000;               // 요청을 다 받을 때까지 (아무것도 안 보내는 연결은 이만큼 뒤에 닫음)
    private static final int RESPONSE_MS = 10000;             // 응답을 다 보낼 때까지
    private static final int STALL_MS = 2000;                 // 스트림에 더 쓸 수 없는 상태가 이만큼 이어지면 닫음 (폰이 사라짐)
    private static final int HEAD_MAX = 8192, BODY_MAX = 4096;
    private static final int MAX_CONNS = 24, MAX_STREAMS = 8;
    private static final int STREAM_SNDBUF = 8192;            // 작게: 폰이 사라지면(ACK 없음) 금방 차서 STALL로 알 수 있게
    private static final int MSG_MAX = 16384;                 // SSE 한 건 (상태 JSON은 보통 1KB 안팎)
    private static final int FILE_MAX = 2 * 1024 * 1024;

    private static final String JSON = "application/json; charset=utf-8", TEXT = "text/plain; charset=utf-8";
    private static final String PREFLIGHT = "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n"
            + "Access-Control-Allow-Headers: Content-Type\r\nAccess-Control-Max-Age: 600\r\n";
    private static final String ALLOW = "Allow: GET, HEAD, POST, OPTIONS\r\n";
    private static final String CACHE_LONG = "Cache-Control: max-age=2592000\r\n", CACHE_DAY = "Cache-Control: max-age=86400\r\n";
    /** assets/web/ 에서 내보내는 파일 종류 (§5.2). */
    private static final String[] WEB_EXT = { "html", "js", "css", "png", "svg", "json" };

    private final Hub hub;
    private final AssetManager assets;
    private volatile boolean running;
    private volatile Selector selector;
    private volatile ServerSocketChannel server;
    private volatile int port, ip;
    private volatile Thread netThread, pushThread;

    /** 프로세스에 서버는 하나만. 새 서버가 시작하면 앞의 것을 멈추고 포트를 넘겨받는다 (액티비티가 둘 생겨 8081에 둘째 서버가 뜨던 문제, 12/11). */
    private static NetServer current;
    private NetServer previous;                               // start()가 정하고 NetThread가 포트를 열기 전에 끝나길 기다림
    private static final int REPLACE_WAIT_MS = 2000;

    public NetServer(Hub hub, AssetManager assets) {
        this.hub = hub;
        this.assets = assets;
    }

    /** 스레드를 띄운다 (포트 열기는 NetThread에서: UI 스레드에서 소켓을 만지지 않음). 다른 서버가 돌고 있으면 그것을 멈춘다. */
    public void start() {
        if (running) return;
        NetServer prev;
        synchronized (NetServer.class) {
            prev = current != this ? current : null;
            current = this;
        }
        if (prev != null) prev.stop();
        previous = prev;
        running = true;
        netThread = spawn("NetThread", new Runnable() { public void run() { netMain(); } });
    }

    /** 멈춤 (UI 스레드, onDestroy). 연결은 각 스레드가 끝나면서 닫고, 듣는 포트는 바로 놓아 준다. */
    public void stop() {
        synchronized (NetServer.class) { if (current == this) current = null; }
        running = false;
        closeQuietly(server);
        Selector sel = selector;
        if (sel != null) sel.wakeup();
        Thread t = pushThread;
        if (t != null) t.interrupt();
        t = netThread;
        if (t != null) t.interrupt();
    }

    private Thread spawn(String name, Runnable r) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        t.start();
        return t;
    }

    /** 낮은 우선순위 (엔진·렌더 스레드보다 뒤). 하는 일이 아주 적어 백그라운드 몫으로 충분하다. */
    private static void lowPriority() {
        try { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); } catch (Throwable ignored) {}
    }

    private static boolean pause(long ms) {
        try { Thread.sleep(ms); return true; } catch (InterruptedException e) { return false; }
    }

    private static void closeQuietly(Closeable c) {
        if (c == null) return;
        try { c.close(); } catch (Throwable ignored) {}
    }

    private VsState vs() {
        RenderSnapshot s = hub.snapshot();
        return s == null ? null : s.vs;
    }

    // =====================================================================
    // NetThread: 포트 열기, accept, 짧은 요청
    // =====================================================================

    /** 짧은 요청 하나 (NetThread만 씀). out이 null이면 아직 요청을 받는 중. */
    private static final class Conn {
        final SocketChannel ch;
        final long startMs;
        ByteBuffer in;
        ByteBuffer[] out;
        long outMs;

        Conn(SocketChannel ch, long startMs) { this.ch = ch; this.startMs = startMs; }
    }

    private final StringBuilder hdr = new StringBuilder(512), jsonSb = new StringBuilder(2048);
    private final ArrayList<ByteBuffer> pool = new ArrayList<ByteBuffer>();          // 요청 버퍼 재사용 (HEAD_MAX + BODY_MAX)
    private final ArrayList<SelectionKey> expired = new ArrayList<SelectionKey>();
    private final ByteBuffer scratch = ByteBuffer.allocate(1024);
    private final HashMap<String, byte[]> files = new HashMap<String, byte[]>();     // assets 캐시 (앱이 도는 동안 바뀌지 않음)
    private long lastSweep;

    private void netMain() {
        lowPriority();
        boolean linked = false;
        try {
            NetServer prev = previous;
            previous = null;
            if (prev != null) {   // 앞 서버의 NetThread가 끝나 포트를 놓을 때까지 (같은 VS_PORT를 쓰려고)
                Log.i(TAG, "versus: replacing the previous server on port " + prev.port);
                Thread t = prev.netThread;
                if (t != null) try { t.join(REPLACE_WAIT_MS); } catch (InterruptedException e) { return; }
            }
            int p = open();
            int a = p != 0 ? detectIp() : 0;
            port = p; ip = a;
            hub.post(GameEvent.netLink(Hub.now(), a, p));
            linked = true;
            if (p == 0) { Log.w(TAG, "versus: no port " + GameConfig.VS_PORT + ".." + (GameConfig.VS_PORT + PORT_TRIES - 1) + ", VERSUS shows NO NETWORK"); return; }
            Log.i(TAG, "versus: server on " + VsState.ipString(a) + ":" + p + (a == 0 ? " (no Wi-Fi address yet)" : ""));
            if (running) pushThread = spawn("NetPushThread", new Runnable() { public void run() { pushMain(); } });
            while (running) {
                try { step(); }
                catch (ClosedSelectorException e) { break; }
                catch (Throwable t) {
                    if (!running) break;
                    Log.w(TAG, "versus: server error: " + t);
                    if (!pause(200)) break;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "versus: server stopped: " + t);
            if (!linked) hub.post(GameEvent.netLink(Hub.now(), 0, 0));
        } finally {
            closeAll();
        }
    }

    /** VS_PORT부터 PORT_TRIES개를 차례로. 연 포트 (못 열면 0). */
    private int open() {
        Throwable last = null;
        for (int p = GameConfig.VS_PORT; p < GameConfig.VS_PORT + PORT_TRIES && running; p++) {
            ServerSocketChannel sc = null;
            Selector sel = null;
            try {
                sc = ServerSocketChannel.open();
                sc.socket().setReuseAddress(true);
                sc.socket().bind(new InetSocketAddress(p), 16);
                sc.configureBlocking(false);
                sel = Selector.open();
                sc.register(sel, SelectionKey.OP_ACCEPT);
                server = sc; selector = sel;
                return p;
            } catch (Throwable t) {
                last = t;
                closeQuietly(sc);
                if (sel != null) try { sel.close(); } catch (Throwable ignored) {}
            }
        }
        if (last != null) Log.w(TAG, "versus: cannot open a port: " + last);
        return 0;
    }

    private void closeAll() {
        Selector sel = selector;
        if (sel != null) {
            try { for (SelectionKey k : sel.keys()) closeQuietly(k.channel()); } catch (Throwable ignored) {}
            try { sel.close(); } catch (Throwable ignored) {}
        }
        closeQuietly(server);
    }

    private void step() throws IOException {
        Selector sel = selector;
        sel.select(500);
        long now = Hub.now();
        Iterator<SelectionKey> it = sel.selectedKeys().iterator();
        while (it.hasNext()) {
            SelectionKey k = it.next();
            it.remove();
            try {
                if (!k.isValid()) continue;
                if (k.isAcceptable()) { accept(sel); continue; }
                Conn c = (Conn) k.attachment();
                if (k.isReadable()) onRead(k, c, now);
                if (k.isValid() && k.isWritable()) onWrite(k, c);
            } catch (IOException e) {
                drop(k);
            } catch (RuntimeException e) {
                Log.w(TAG, "versus: request failed: " + e);
                drop(k);
            }
        }
        if (now - lastSweep >= 500) { lastSweep = now; sweep(sel, now); }
    }

    private void accept(Selector sel) {
        while (true) {
            SocketChannel ch;
            try { ch = server.accept(); } catch (IOException e) { Log.w(TAG, "versus: accept: " + e); return; }
            if (ch == null) return;
            if (sel.keys().size() > MAX_CONNS) { closeQuietly(ch); continue; }
            try {
                ch.configureBlocking(false);
                ch.socket().setTcpNoDelay(true);
                ch.register(sel, SelectionKey.OP_READ, new Conn(ch, Hub.now()));
            } catch (Throwable t) {
                closeQuietly(ch);
            }
        }
    }

    /** 요청을 제때 다 못 받았거나(빈 미리 연결 포함) 응답을 제때 다 못 보낸 연결을 닫는다. */
    private void sweep(Selector sel, long now) {
        for (SelectionKey k : sel.keys()) {
            Object a = k.attachment();
            if (!(a instanceof Conn) || !k.isValid()) continue;
            Conn c = (Conn) a;
            if (c.out == null ? now - c.startMs > REQUEST_MS : now - c.outMs > RESPONSE_MS) expired.add(k);
        }
        for (int i = 0; i < expired.size(); i++) drop(expired.get(i));
        expired.clear();
    }

    private void drop(SelectionKey k) {
        k.cancel();
        Object a = k.attachment();
        if (a instanceof Conn) giveBuf((Conn) a);
        closeQuietly(k.channel());
    }

    private ByteBuffer takeBuf() {
        int n = pool.size();
        if (n > 0) { ByteBuffer b = pool.remove(n - 1); b.clear(); return b; }
        return ByteBuffer.allocate(HEAD_MAX + BODY_MAX);
    }

    private void giveBuf(Conn c) {
        if (c.in != null && pool.size() < 4) pool.add(c.in);
        c.in = null;
    }

    private void onRead(SelectionKey k, Conn c, long now) throws IOException {
        if (c.out != null) return;
        if (c.in == null) c.in = takeBuf();
        ByteBuffer in = c.in;
        int n = in.hasRemaining() ? c.ch.read(in) : 0;
        if (n < 0) { drop(k); return; }
        byte[] b = in.array();
        int len = in.position();
        int end = headerEnd(b, len);
        if (end < 0) {
            if (len >= HEAD_MAX) error(k, c, 431, now);
            return;
        }
        if (end > HEAD_MAX) { error(k, c, 431, now); return; }

        // 요청 줄과 헤더 (Content-Length만 씀)
        String head = new String(b, 0, end, StandardCharsets.ISO_8859_1);
        String[] lines = head.split("\n");
        String[] req = lines[0].trim().split(" ");
        if (req.length < 2) { error(k, c, 400, now); return; }
        int clen = 0;
        for (int i = 1; i < lines.length; i++) {
            String l = lines[i];
            int colon = l.indexOf(':');
            if (colon <= 0) continue;
            String name = l.substring(0, colon).trim();
            if (name.equalsIgnoreCase("content-length")) {
                try { clen = Integer.parseInt(l.substring(colon + 1).trim()); } catch (NumberFormatException e) { clen = -1; }
                if (clen < 0) { error(k, c, 400, now); return; }
            } else if (name.equalsIgnoreCase("transfer-encoding") && l.toLowerCase(Locale.US).contains("chunked")) {
                error(k, c, 411, now);   // 폰 페이지는 늘 Content-Length를 보냄
                return;
            }
        }
        if (clen > BODY_MAX) { error(k, c, 413, now); return; }
        if (len < end + clen) return;   // 본문이 더 와야 함
        String body = clen > 0 ? new String(b, end, clen, StandardCharsets.UTF_8) : "";
        giveBuf(c);
        route(k, c, req[0], req[1], body, now);
    }

    /** 헤더 끝 (빈 줄 다음 바이트 위치). CRLF와 LF만 쓴 요청 모두. 아직 없으면 -1. */
    private static int headerEnd(byte[] b, int len) {
        for (int i = 0; i + 1 < len; i++) {
            if (b[i] != '\n') continue;
            if (b[i + 1] == '\n') return i + 2;
            if (b[i + 1] == '\r' && i + 2 < len && b[i + 2] == '\n') return i + 3;
        }
        return -1;
    }

    private void route(SelectionKey k, Conn c, String method, String target, String body, long now) throws IOException {
        if (target.startsWith("http://")) {   // 절대 형식 (프록시 식)
            int s = target.indexOf('/', 7);
            target = s < 0 ? "/" : target.substring(s);
        }
        int q = target.indexOf('?');
        String path = q < 0 ? target : target.substring(0, q), query = q < 0 ? "" : target.substring(q + 1);
        boolean get = method.equals("GET"), head = method.equals("HEAD");
        if (method.equals("OPTIONS")) { respond(k, c, 204, null, null, true, false, PREFLIGHT, now); return; }

        if (path.startsWith("/api/")) {
            if (path.equals("/api/cmd")) {
                if (!method.equals("POST")) { error(k, c, 405, now); return; }
                int code = command(body);
                if (code == 204) respond(k, c, 204, null, null, true, false, null, now);
                else error(k, c, code, now);
                return;
            }
            if (!get && !head) { error(k, c, 405, now); return; }
            if (path.equals("/api/state")) {
                VsState v = vs();
                if (v == null) {   // 엔진이 아직 netLink를 받기 전 (시작 직후 한순간)
                    respond(k, c, 503, JSON, ascii("{\"v\":1,\"error\":\"starting\"}"), true, head, null, now);
                    return;
                }
                jsonSb.setLength(0);
                v.toJson(jsonSb, queryId(query));
                respond(k, c, 200, JSON, ascii(jsonSb), true, head, null, now);
                return;
            }
            if (path.equals("/api/stream") && get) { openStream(k, c, queryId(query), now); return; }
            error(k, c, 404, now);
            return;
        }

        if (!get && !head) { error(k, c, 405, now); return; }
        String asset = assetFor(path);
        byte[] data = asset == null ? null : load(asset);
        if (data == null) { error(k, c, 404, now); return; }
        // 글꼴(약 2MB)과 그림은 폰이 보관하게: 핫스팟에서 페이지를 열 때마다 다시 받지 않음 (12/11). html·js·css는 그대로 매번 확인
        String ext = ext(asset);
        String cache = ext.equals("ttf") ? CACHE_LONG : ext.equals("png") ? CACHE_DAY : null;
        respond(k, c, 200, mime(asset), data, false, head, cache, now);
    }

    /**
     * POST /api/cmd 본문 {"id":N,"op":"join|order|jam|ignore|leave|route|route_reset","room":"...","pts":"..."} → 엔진 큐. 204 또는 오류 코드.
     * route: pts = "corridor:400:620,workroom:450:640,…" → 점마다 NET_ROUTE 한 건 (VsRoute.pack, 차례로). 읽을 수 없으면 arg -1 한 건
     * (엔진이 BAD ROUTE). 규칙 검사는 엔진이 한다 (multiplayer.md §4.7).
     */
    private int command(String body) {
        long id = jsonLong(body, "id");
        String op = jsonStr(body, "op");
        if (id <= 0 || id > Integer.MAX_VALUE || op == null) return 400;
        op = op.toLowerCase(Locale.US);
        int code, arg = 0;
        if (op.equals("join")) code = GameEvent.NET_JOIN;
        else if (op.equals("leave")) code = GameEvent.NET_LEAVE;
        else if (op.equals("order")) {
            code = GameEvent.NET_ORDER;
            String room = jsonStr(body, "room");
            arg = VsState.roomIndex(room == null ? null : room.toLowerCase(Locale.US));   // 모르는 방 = -1 → 엔진이 NOT NOW
        } else if (op.equals("jam")) code = GameEvent.NET_JAM;
        else if (op.equals("ignore")) code = GameEvent.NET_IGNORE;
        else if (op.equals("alive")) code = GameEvent.NET_ALIVE;   // 규격 밖이지만 무해 (폰이 스트림 없이 폴링만 할 때 신호)
        else if (op.equals("route_reset")) code = GameEvent.NET_ROUTE_RESET;
        else if (op.equals("route")) {
            int[] pts = VsRoute.parse(jsonStr(body, "pts", ROUTE_STR_MAX));
            long t = Hub.now();
            if (pts == null) hub.post(GameEvent.netCmd(t, GameEvent.NET_ROUTE, -1, (int) id));
            else if (pts.length == 0) hub.post(GameEvent.netCmd(t, GameEvent.NET_ROUTE, 0, (int) id));   // 점 0개 = TOO SHORT
            else for (int p : pts) hub.post(GameEvent.netCmd(t, GameEvent.NET_ROUTE, p, (int) id));
            return 204;
        }
        else return 400;
        hub.post(GameEvent.netCmd(Hub.now(), code, arg, (int) id));
        return 204;
    }

    /** /api/stream: SSE 헤더와 지금 상태 하나를 바로 쓰고, 연결을 NetPushThread로 넘긴다 (selector에서 뺌, 논블로킹 그대로). */
    private void openStream(SelectionKey k, Conn c, int id, long now) throws IOException {
        Stream st = new Stream(c.ch, id);
        StringBuilder h = hdr;
        h.setLength(0);
        h.append("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-store\r\n")
                .append("Access-Control-Allow-Origin: *\r\nConnection: keep-alive\r\nX-Accel-Buffering: no\r\n\r\n")
                .append("retry: 1000\n\n");   // 끊기면 1초 뒤 다시 (브라우저 기본 3초)
        VsState v = vs();
        if (v != null) { h.append("data: "); v.toJson(h, id); h.append("\n\n"); }
        int n = Math.min(h.length(), MSG_MAX);
        byte[] pb = st.pending.array();
        for (int i = 0; i < n; i++) pb[i] = (byte) h.charAt(i);
        st.pending.limit(n);
        k.cancel();
        giveBuf(c);
        try { c.ch.socket().setSendBufferSize(STREAM_SNDBUF); } catch (Throwable ignored) {}
        c.ch.write(st.pending);
        if (st.pending.hasRemaining()) st.stallSince = now; else st.okMs = now;
        synchronized (incoming) { incoming.add(st); }
        Log.i(TAG, "versus: stream open (client " + id + ")");
    }

    private void error(SelectionKey k, Conn c, int code, long now) throws IOException {
        respond(k, c, code, TEXT, ascii(code + " " + reason(code) + "\n"), code < 500, false, code == 405 ? ALLOW : null, now);
    }

    /** 응답 하나 (Connection: close). 한 번에 다 못 쓰면 나머지는 쓸 수 있을 때 (OP_WRITE). */
    private void respond(SelectionKey k, Conn c, int status, String type, byte[] body, boolean api, boolean headOnly, String extra, long now)
            throws IOException {
        StringBuilder h = hdr;
        h.setLength(0);
        h.append("HTTP/1.1 ").append(status).append(' ').append(reason(status)).append("\r\n");
        if (type != null) h.append("Content-Type: ").append(type).append("\r\n");
        if (status != 204) h.append("Content-Length: ").append(body == null ? 0 : body.length).append("\r\n");
        h.append("Access-Control-Allow-Origin: *\r\n");
        if (extra == null || !extra.startsWith("Cache-Control"))
            h.append(api ? "Cache-Control: no-store\r\n" : "Cache-Control: no-cache\r\n");   // 파일도 매번 확인 (새 apk의 페이지가 바로 보이게)
        if (extra != null) h.append(extra);
        h.append("Connection: close\r\n\r\n");
        ByteBuffer hb = ByteBuffer.wrap(ascii(h));
        ByteBuffer bb = ByteBuffer.wrap(body == null || headOnly || status == 204 ? NO_BYTES : body);
        giveBuf(c);
        c.out = new ByteBuffer[] { hb, bb };
        c.outMs = now;
        k.interestOps(SelectionKey.OP_WRITE);
        onWrite(k, c);
    }

    private static final byte[] NO_BYTES = new byte[0];

    private void onWrite(SelectionKey k, Conn c) throws IOException {
        if (c.out == null) return;
        c.ch.write(c.out);
        if (c.out[0].hasRemaining() || c.out[1].hasRemaining()) return;
        // 받은 나머지를 비우고 닫음 (안 읽은 바이트가 남은 채 닫으면 RST가 가서 응답이 잘릴 수 있음)
        try { for (int i = 0; i < 4; i++) { scratch.clear(); if (c.ch.read(scratch) <= 0) break; } } catch (IOException ignored) {}
        drop(k);
    }

    private static String reason(int code) {
        switch (code) {
            case 200: return "OK";
            case 204: return "No Content";
            case 400: return "Bad Request";
            case 404: return "Not Found";
            case 405: return "Method Not Allowed";
            case 411: return "Length Required";
            case 413: return "Payload Too Large";
            case 431: return "Request Header Fields Too Large";
            case 503: return "Service Unavailable";
            default: return "Error";
        }
    }

    // ---- 파일 (assets/web/, assets/map/) ----

    /** 요청 경로 → assets 안 이름. 내보내지 않는 것이면 null. */
    private static String assetFor(String path) {
        if (path.equals("/") || path.isEmpty()) return "web/index.html";
        if (path.equals("/map/objects.csv") || path.equals("/map/rooms.csv")) return path.substring(1);
        String p = path.substring(1);
        if (!safeName(p)) return null;
        String ext = ext(p);
        // 게임 글꼴 (assets/font/*.ttf, build.sh가 app/fonts에서 복사): 폰 화면도 보드와 같은 글꼴로 (12/11)
        if (p.startsWith("font/") && p.indexOf('/', 5) < 0 && ext.equals("ttf")) return p;
        for (String e : WEB_EXT) if (e.equals(ext)) return "web/" + p;
        return null;
    }

    /** 글자·숫자·. _ - / 만, ".." · "//" · 맨 앞 점 · 끝 / 은 안 됨. */
    private static boolean safeName(String p) {
        if (p.isEmpty() || p.length() > 120 || p.charAt(0) == '.' || p.charAt(0) == '/' || p.endsWith("/")) return false;
        if (p.contains("..") || p.contains("//") || p.contains("/.")) return false;
        for (int i = 0; i < p.length(); i++) {
            char ch = p.charAt(i);
            boolean ok = (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9') || ch == '.' || ch == '_' || ch == '-' || ch == '/';
            if (!ok) return false;
        }
        return true;
    }

    private static String ext(String p) {
        int dot = p.lastIndexOf('.');
        return dot < 0 ? "" : p.substring(dot + 1).toLowerCase(Locale.US);
    }

    private static String mime(String name) {
        String e = ext(name);
        if (e.equals("html")) return "text/html; charset=utf-8";
        if (e.equals("js")) return "application/javascript; charset=utf-8";
        if (e.equals("css")) return "text/css; charset=utf-8";
        if (e.equals("png")) return "image/png";
        if (e.equals("svg")) return "image/svg+xml; charset=utf-8";
        if (e.equals("json")) return JSON;
        if (e.equals("csv")) return "text/csv; charset=utf-8";
        if (e.equals("ttf")) return "font/ttf";
        return "application/octet-stream";
    }

    /** assets 파일 (처음 한 번 읽어 둠). 없으면 null. */
    private byte[] load(String name) {
        byte[] d = files.get(name);
        if (d != null) return d;
        InputStream in = null;
        try {
            in = assets.open(name);
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                b.write(buf, 0, n);
                if (b.size() > FILE_MAX) return null;
            }
            d = b.toByteArray();
            files.put(name, d);
            return d;
        } catch (IOException e) {
            return null;
        } finally {
            closeQuietly(in);
        }
    }

    // ---- 작은 파서 (org.json 없이: PC 테스트와 같은 코드 습관) ----

    /** "id=48213&x=1" → 48213 (없거나 틀리면 0 = 이름 없는 관전자). */
    private static int queryId(String q) {
        int i = 0;
        while (i < q.length()) {
            int amp = q.indexOf('&', i);
            if (amp < 0) amp = q.length();
            if (q.startsWith("id=", i)) {
                try {
                    long v = Long.parseLong(q.substring(i + 3, amp));
                    return v > 0 && v <= Integer.MAX_VALUE ? (int) v : 0;
                } catch (NumberFormatException e) { return 0; }
            }
            i = amp + 1;
        }
        return 0;
    }

    /** "key": 다음 값이 시작하는 자리 (공백 건너뜀). 없으면 -1. */
    private static int jsonValue(String s, String key) {
        String k = "\"" + key + "\"";
        int i = s.indexOf(k);
        while (i >= 0) {
            int j = i + k.length();
            while (j < s.length() && s.charAt(j) <= ' ') j++;
            if (j < s.length() && s.charAt(j) == ':') {
                j++;
                while (j < s.length() && s.charAt(j) <= ' ') j++;
                return j;
            }
            i = s.indexOf(k, i + 1);   // 값 안의 같은 글자였음
        }
        return -1;
    }

    /** 정수 값 (따옴표 안 숫자도 받음). 없으면 -1. */
    private static long jsonLong(String s, String key) {
        int j = jsonValue(s, key);
        if (j < 0) return -1;
        if (j < s.length() && s.charAt(j) == '"') j++;
        boolean neg = j < s.length() && s.charAt(j) == '-';
        if (neg) j++;
        long v = 0;
        int digits = 0;
        while (j < s.length() && digits < 12) {
            char ch = s.charAt(j);
            if (ch < '0' || ch > '9') break;
            v = v * 10 + (ch - '0');
            j++; digits++;
        }
        if (digits == 0 || digits >= 12) return -1;
        return neg ? -v : v;
    }

    /** 문자열 값 (\" 같은 이스케이프는 다음 글자 그대로). 없거나 문자열이 아니면 null. */
    private static String jsonStr(String s, String key) { return jsonStr(s, key, 64); }

    private static final int ROUTE_STR_MAX = 400;   // route의 pts 문자열 (점 7개면 120자 안팎)

    private static String jsonStr(String s, String key, int max) {
        int j = jsonValue(s, key);
        if (j < 0 || j >= s.length() || s.charAt(j) != '"') return null;
        StringBuilder b = new StringBuilder(16);
        for (j++; j < s.length() && b.length() < max; j++) {
            char ch = s.charAt(j);
            if (ch == '"') return b.toString();
            if (ch == '\\' && j + 1 < s.length()) ch = s.charAt(++j);
            b.append(ch);
        }
        return null;
    }

    private static byte[] ascii(CharSequence s) {
        byte[] b = new byte[s.length()];
        for (int i = 0; i < b.length; i++) b[i] = (byte) s.charAt(i);
        return b;
    }

    // =====================================================================
    // NetPushThread: SSE 상태 보내기, ALIVE, IP 다시 찾기
    // =====================================================================

    /** 열린 SSE 스트림 하나. NetThread가 만들어 incoming으로 넘긴 뒤에는 NetPushThread만 씀. */
    private static final class Stream {
        final SocketChannel ch;
        final int id;
        final ByteBuffer pending = ByteBuffer.allocate(MSG_MAX);   // 다 못 보낸 나머지 (읽기 상태: position..limit)
        long stallSince = -1, okMs;

        Stream(SocketChannel ch, int id) { this.ch = ch; this.id = id; pending.limit(0); }
    }

    private final ArrayList<Stream> incoming = new ArrayList<Stream>();   // NetThread → NetPushThread (synchronized)
    private final ArrayList<Stream> streams = new ArrayList<Stream>();    // NetPushThread만
    private final StringBuilder pushSb = new StringBuilder(4096);
    private final ByteBuffer msg = ByteBuffer.allocate(MSG_MAX), discard = ByteBuffer.allocate(512);
    private boolean tooBigLogged;

    private void pushMain() {
        lowPriority();
        long t = Hub.now(), next = t, nextAlive = t + ALIVE_MS, nextIp = t + IP_CHECK_MS;
        try {
            while (running) {
                t = Hub.now();
                if (t < next) { if (!pause(next - t)) break; continue; }
                next += PUSH_MS;
                if (next <= t) next = t + PUSH_MS;   // 밀렸으면 따라잡지 않음
                try {
                    VsState v = vs();
                    push(v, t);
                    if (t >= nextAlive) { nextAlive = t + ALIVE_MS; alive(v, t); }
                    if (t >= nextIp) { nextIp = t + IP_CHECK_MS; recheckIp(t); }
                } catch (Throwable e) {
                    Log.w(TAG, "versus: push error: " + e);
                }
            }
        } finally {
            synchronized (incoming) { streams.addAll(incoming); incoming.clear(); }
            for (int i = 0; i < streams.size(); i++) closeQuietly(streams.get(i).ch);
            streams.clear();
        }
    }

    private void push(VsState v, long t) {
        synchronized (incoming) {
            if (!incoming.isEmpty()) { streams.addAll(incoming); incoming.clear(); }
        }
        while (streams.size() > MAX_STREAMS) {   // 너무 많으면 가장 오래된 것부터 (새로 고친 폰의 옛 연결일 가능성이 큼)
            Stream old = streams.remove(0);
            closeQuietly(old.ch);
        }
        for (int i = streams.size() - 1; i >= 0; i--) {
            Stream st = streams.get(i);
            boolean keep;
            try { keep = service(st, v, t); } catch (Throwable e) { keep = false; }
            if (!keep) {
                streams.remove(i);
                closeQuietly(st.ch);
                Log.i(TAG, "versus: stream closed (client " + st.id + ")");
            }
        }
    }

    /** 스트림 하나: 닫혔는지 보고, 밀린 것을 마저 쓰고, 새 상태를 씀. 닫아야 하면 false. */
    private boolean service(Stream st, VsState v, long t) throws IOException {
        // 폰이 연결을 닫았으면 read가 -1 (스트림에서 폰이 보내는 것은 없으니 읽은 것은 버림)
        for (int i = 0; i < 4; i++) {
            discard.clear();
            int r = st.ch.read(discard);
            if (r < 0) return false;
            if (r == 0) break;
        }
        if (st.pending.hasRemaining()) {
            st.ch.write(st.pending);
            if (st.pending.hasRemaining()) return t - st.stallSince < STALL_MS;   // 아직 못 받음: 새 상태는 건너뜀
            st.stallSince = -1;
            st.okMs = t;
        }
        if (v == null) return true;
        StringBuilder sb = pushSb;
        sb.setLength(0);
        sb.append("data: ");
        v.toJson(sb, st.id);
        sb.append("\n\n");
        int n = sb.length();
        if (n > MSG_MAX) {
            if (!tooBigLogged) { tooBigLogged = true; Log.w(TAG, "versus: state JSON too big (" + n + " bytes)"); }
            return true;
        }
        byte[] a = msg.array();
        for (int i = 0; i < n; i++) a[i] = (byte) sb.charAt(i);   // VsState.toJson은 ASCII만 씀
        msg.clear();
        msg.limit(n);
        st.ch.write(msg);
        if (msg.hasRemaining()) {   // 나머지는 다음에 (보낼 칸이 빌 때)
            st.pending.clear();
            st.pending.put(msg);
            st.pending.flip();
            st.stallSince = t;
        } else st.okMs = t;
        return true;
    }

    /** 관제사의 스트림이 살아 있으면(최근에 다 써짐) 엔진에 NET_ALIVE (§4.6). */
    private void alive(VsState v, long t) {
        int op = v == null ? 0 : v.operator;
        if (op <= 0) return;
        for (int i = 0; i < streams.size(); i++) {
            Stream st = streams.get(i);
            if (st.id == op && t - st.okMs <= ALIVE_MS + PUSH_MS * 2) {
                hub.post(GameEvent.netCmd(t, GameEvent.NET_ALIVE, 0, op));
                return;
            }
        }
    }

    private void recheckIp(long t) {
        int a = detectIp();
        if (a == ip) return;
        ip = a;
        hub.post(GameEvent.netLink(t, a, port));
        Log.i(TAG, "versus: address now " + VsState.ipString(a) + ":" + port);
    }

    /**
     * 보드의 IPv4 (큰 자리부터 묶은 값, 없으면 0). wlan*의 사설 주소 → 다른 켜진 장치의 사설 주소 →
     * (사설이 아닌 망을 주는 와이파이) 그 밖의 주소 순서. 루프백·169.254는 뺌.
     */
    static int detectIp() {
        int best = 0, bestRank = 0;
        try {
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            while (en != null && en.hasMoreElements()) {
                NetworkInterface ni = en.nextElement();
                try { if (!ni.isUp() || ni.isLoopback()) continue; } catch (Throwable e) { continue; }
                String name = ni.getName();
                boolean wlan = name != null && name.startsWith("wlan");
                Enumeration<InetAddress> as = ni.getInetAddresses();
                while (as.hasMoreElements()) {
                    InetAddress a = as.nextElement();
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isAnyLocalAddress()
                            || a.isMulticastAddress()) continue;
                    int rank = a.isSiteLocalAddress() ? (wlan ? 3 : 2) : 1;
                    if (rank > bestRank) {
                        byte[] b = a.getAddress();
                        bestRank = rank;
                        best = (b[0] & 255) << 24 | (b[1] & 255) << 16 | (b[2] & 255) << 8 | (b[3] & 255);
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "versus: cannot list network interfaces: " + t);
        }
        return best;
    }
}
