package uos.silentdial.gfx;

import android.content.res.AssetManager;
import android.graphics.Bitmap;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.Map;
import java.util.Set;

/**
 * 그림(PNG) 디코드를 렌더 스레드 밖에서 하는 스레드 하나.
 * 보드(Cortex-A7)에서 800×1280 PNG 디코드는 약 0.3초, 1080×1728은 약 0.6초라 렌더 스레드에서 하면 그동안 화면이 멈춘다.
 * 디코드한 그림은 GL이 바로 읽는 RGBA 바이트(직접 버퍼)로 바꿔 두고, 렌더 스레드가 프레임마다 띠 몇 줄씩 올린다
 * (보드에서 7.5MB 그림을 GLUtils로 한 번에 올리면 60~100ms 멈춤).
 *
 * 메모리를 새로 잡지 않는다: 디코드는 늘 같은 비트맵에(inBitmap), 바이트는 늘 같은 버퍼 하나에 (KitKat은 직접 버퍼도 자바 힙).
 * 그림마다 7.5MB씩 새로 잡으면 Dalvik이 GC_FOR_ALLOC으로 모든 스레드를 13~19ms씩 몇 번 멈춰 화면이 튄다.
 * 버퍼가 하나라 렌더 스레드가 다 올리고 {@link #release}할 때까지 다음 그림은 디코드만 해 두고 기다린다.
 *
 * 렌더 스레드는 {@link #request}로 미리 부탁해 두고, 프레임마다 {@link #anyDone}으로 다 된 것을 받아 올린다.
 * 줄은 우선순위(SOON = 곧 보일 그림: 인트로 샷·가까이 간 물건, LATER = 시작할 때 미리 올리는 방 그림) 순, 같은 순위는 부탁한 순서.
 * 지금 당장 필요한데 아직이면 {@link #take}: 디코드 중이면 끝나기를 기다리고, 줄에만 있으면 빼고 null (부르는 쪽이 바로 디코드).
 * request·take·anyDone·release·drop은 렌더 스레드에서만 부른다 (안쪽 상태는 이 객체로 잠금).
 */
final class Decoder implements Runnable {

    /** 이름 → 불러올 때 줄일 배수 (밤 빛 그림은 2). */
    interface Sampler { int sample(String name); }

    /** 디코드한 그림: RGBA 8bit (알파 곱해진 값, GLUtils.texImage2D가 올리는 것과 같음), 줄 사이 틈 없음. 다 쓰면 release. */
    static final class Pixels {
        final ByteBuffer rgba;
        final int w, h;
        Pixels(ByteBuffer rgba, int w, int h) { this.rgba = rgba; this.w = w; this.h = h; }
    }

    static final int SOON = 0, LATER = 1;
    /** take의 답: 그 그림을 디코드했는데 버퍼가 렌더 스레드에 있음 → 앞 그림을 마저 올리고(release) 다시 take. */
    static final Pixels BUSY = new Pixels(null, 0, 0);

    private final AssetManager assets;
    private final Sampler sampler;
    private final LinkedList<String> queue = new LinkedList<String>();
    private final Map<String, Integer> prio = new HashMap<String, Integer>();   // 줄에 있는 것의 우선순위
    private final Map<String, Pixels> done = new HashMap<String, Pixels>();     // 버퍼가 하나라 많아야 하나
    private final Set<String> missing = new HashSet<String>();   // 디코드했는데 없던 그림
    private final Set<String> dropped = new HashSet<String>();   // 디코드 중에 필요 없어짐
    private String working;
    private Thread thread;
    private ByteBuffer buf;          // 하나뿐인 바이트 버퍼 (필요한 만큼 커짐)
    private boolean bufBusy;         // 렌더 스레드에 넘어가 있음 (done에 있거나 올리는 중)
    private Bitmap reuse;            // 디코드 스레드만: 늘 여기에 디코드

    Decoder(AssetManager assets, Sampler sampler) { this.assets = assets; this.sampler = sampler; }

    /** 미리 디코드를 부탁 (이미 작업·완료에 있으면 그대로, 줄에 있으면 더 급한 쪽으로만 옮김). */
    synchronized void request(String name, int priority) {
        dropped.remove(name);
        if (name.equals(working) || done.containsKey(name) || missing.contains(name)) return;
        Integer old = prio.get(name);
        if (old != null) {
            if (old <= priority) return;
            queue.remove(name);
        }
        int i = 0;
        for (String q : queue) { if (prio.get(q) > priority) break; i++; }
        queue.add(i, name);
        prio.put(name, priority);
        if (thread == null) {
            thread = new Thread(this, "SilentDialDecode");
            thread.setDaemon(true);
            thread.setPriority(Thread.NORM_PRIORITY - 1);
            thread.start();
        }
        notifyAll();
    }

    /**
     * 지금 필요: 다 됐으면 그 그림, 디코드 중이면 끝날 때까지 기다림, 줄에만 있으면 줄에서 빼고 null, 디코드했는데 없던 그림이면 null.
     * 부탁한 적이 없어도 null. null이면 부르는 쪽이 직접 디코드한다 (없는 그림인지는 부르는 쪽이 안다). 받은 그림은 다 쓰고 release.
     * 디코드 중인데 버퍼가 렌더 스레드에 있으면(앞 그림을 올리는 중이거나 다 된 그림이 남음) {@link #BUSY}: 기다리면 서로 기다리게 되므로
     * 부르는 쪽이 그 그림을 마저 올리고 release한 뒤 다시 부른다.
     */
    synchronized Pixels take(String name) {
        if (queue.remove(name)) prio.remove(name);
        while (name.equals(working)) {
            if (bufBusy) return BUSY;
            try { wait(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return null; }
        }
        missing.remove(name);
        return done.remove(name);
    }

    /** 다 된 그림 이름 하나 (없으면 null). */
    synchronized String anyDone() {
        for (String n : done.keySet()) return n;
        return null;
    }

    /** 받은 그림을 다 올렸음: 버퍼를 돌려준다 (기다리던 다음 그림이 들어갈 수 있게). */
    synchronized void release(Pixels p) {
        if (p != null && p.rgba == buf) { bufBusy = false; notifyAll(); }
    }

    /** 필요 없어짐: 줄에서 빼고, 다 된 것은 버리고(버퍼 돌려받음), 디코드 중이면 끝난 뒤 버림. */
    synchronized void drop(String name) {
        if (queue.remove(name)) prio.remove(name);
        if (done.remove(name) != null) { bufBusy = false; notifyAll(); }
        if (name.equals(working)) dropped.add(name);
    }

    @Override public void run() {
        while (true) {
            String name;
            synchronized (this) {
                while (queue.isEmpty()) {
                    try { wait(); } catch (InterruptedException e) { return; }
                }
                name = queue.removeFirst();
                prio.remove(name);
                working = name;
            }
            Bitmap b = null;
            try {
                b = Art.loadInto(assets, name, sampler.sample(name), reuse);
                if (b != null && b != reuse && b.isMutable()) { if (reuse != null) reuse.recycle(); reuse = b; }   // 더 큰 그림이면 다음부터 그것에
            } catch (OutOfMemoryError e) { b = null; }   // 메모리가 모자라면 렌더 스레드가 필요할 때 다시 시도
            Pixels px = null;
            synchronized (this) {
                if (b != null && !dropped.contains(name)) {
                    while (bufBusy) {   // 렌더 스레드가 앞 그림을 다 올릴 때까지 (working은 그대로: take가 기다림)
                        try { wait(); } catch (InterruptedException e) { return; }
                    }
                    int need = b.getByteCount();
                    if (buf == null || buf.capacity() < need) { buf = null; buf = ByteBuffer.allocateDirect(need).order(ByteOrder.nativeOrder()); }
                    buf.clear();
                    b.copyPixelsToBuffer(buf);   // ARGB_8888은 메모리에 R, G, B, A 순서 → GL_RGBA 그대로
                    buf.position(0);
                    px = new Pixels(buf, b.getWidth(), b.getHeight());
                }
                if (b != null && b != reuse) b.recycle();
                working = null;
                if (dropped.remove(name)) { /* 버림 */ }
                else if (px != null) { done.put(name, px); bufBusy = true; }
                else missing.add(name);
                notifyAll();
            }
        }
    }
}
