package uos.silentdial.gfx;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import java.util.LinkedHashMap;
import java.util.Map;

import uos.silentdial.core.GameConfig;
import uos.silentdial.core.MapData;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Phase;

/**
 * OpenGL ES 2.0이 없을 때 쓰는 Canvas 렌더러 (Android-x86 VM의 소프트웨어 그래픽, 또는 보드에서 GL이 실패할 때).
 * SceneRenderer와 같은 그림·같은 효과를 Canvas로 그린다. 매 프레임 RenderSnapshot만 읽는다.
 * 맵 장면은 MapScene을 CanvasPainter로 그린다 (손전등은 saveLayer + DST_OUT으로 근사).
 */
public final class CanvasView extends SurfaceView implements SurfaceHolder.Callback, Runnable {
    private final SceneRenderer.Source source;
    private final AssetManager assets;
    private final Overlay overlay;
    private final Stage stage = new Stage();
    private final Paint uiPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final MapScene mapScene;
    private final CanvasPainter painter = new CanvasPainter();
    private final Bitmap knob, fallbackBg, fallbackOpen;
    private final SafeFx safeFx = new SafeFx();
    private final Safe3DHud safeHud = new Safe3DHud();
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint fx = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix m = new Matrix();
    private Thread thread;
    private volatile boolean running;

    private float scale = 1, offX, offY;
    private float shownAngle, gray, dark, beam, red;
    private long lastFrame;

    /** 큰 그림은 몇 장만 메모리에 (VM 힙이 작음). */
    private final Map<String, Bitmap> cache = new LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Bitmap> e) {
            int big = 0;
            for (Bitmap b : values()) if (b != null && b.getWidth() >= 800) big++;
            return big > 8 && e.getValue() != null && e.getValue().getWidth() >= 800;
        }
    };

    public CanvasView(Context ctx, SceneRenderer.Source source, MapData map) {
        super(ctx);
        this.source = source;
        this.assets = ctx.getAssets();
        this.overlay = new Overlay(assets);
        this.mapScene = map != null ? new MapScene(map) : null;
        knob = Art.or(assets, "safe_dial_knob", Art.dialKnob());
        fallbackBg = Art.safeBg();
        fallbackOpen = Art.safeOpen();
        overlay.setLogo(Art.load(assets, "ui_logo"));
        // 엔딩 편지의 글씨 판 (영상은 없음: Stage가 정지 그림으로 같은 순서를 그림). 비트맵에서 조각만 잘라 그린다
        stage.setSheet(new Stage.Sheet() {
            private Bitmap sheet;
            private final Rect src = new Rect();
            private final RectF dst = new RectF();
            private final Paint sp = new Paint(Paint.FILTER_BITMAP_FLAG);
            public void load(Bitmap b, int version) { sheet = b; }
            public void draw(float sx, float sy, float sw, float sh, float x, float y, float w, float h, float alpha) {
                if (sheet == null || painter.c == null || sw < 1 || sh < 1) return;
                src.set((int) sx, (int) sy, Math.round(sx + sw), Math.round(sy + sh));
                // 조각이 정수 px로 맞춰진 만큼 화면 자리도 같이 맞춤 (글씨가 늘어나지 않게)
                float kx = w / sw, ky = h / sh;
                dst.set(x + (src.left - sx) * kx, y + (src.top - sy) * ky, x + (src.right - sx) * kx, y + (src.bottom - sy) * ky);
                sp.setAlpha((int) (alpha * 255));
                painter.c.drawBitmap(sheet, src, dst, sp);
            }
        });
        getHolder().addCallback(this);
    }

    /** 화면 터치 좌표 → 논리 좌표. */
    public float[] toLogical(float x, float y) { return new float[] { (x - offX) / scale, (y - offY) / scale }; }

    @Override public void surfaceCreated(SurfaceHolder h) {
        running = true;
        thread = new Thread(this, "RenderThread(Canvas)");
        thread.start();
    }

    @Override public void surfaceChanged(SurfaceHolder h, int format, int w, int hh) {
        scale = Math.min(w / 800f, hh / 1280f);
        offX = (w - 800 * scale) / 2; offY = (hh - 1280 * scale) / 2;
    }

    @Override public void surfaceDestroyed(SurfaceHolder h) {
        running = false;
        try { thread.join(); } catch (InterruptedException ignored) {}
    }

    @Override public void run() {
        lastFrame = SystemClock.uptimeMillis();
        while (running) {
            long t0 = SystemClock.uptimeMillis();
            Canvas c = getHolder().lockCanvas();
            if (c == null) { SystemClock.sleep(16); continue; }   // 표면이 아직 없음
            try { frame(c); } finally { getHolder().unlockCanvasAndPost(c); }
            long spent = SystemClock.uptimeMillis() - t0;
            if (spent < 33) SystemClock.sleep(33 - spent);   // 약 30fps
        }
    }

    private Bitmap img(String name) {
        if (cache.containsKey(name)) return cache.get(name);
        Bitmap b = Art.load(assets, name, true);
        cache.put(name, b);
        return b;
    }

    private void frame(Canvas c) {
        RenderSnapshot s = source.snapshot();
        long now = SystemClock.uptimeMillis();
        float dt = Math.min(0.1f, (now - lastFrame) / 1000f);
        lastFrame = now;
        stage.track(s, now);

        c.drawColor(0xff000000);
        c.save();
        c.translate(offX, offY);
        c.scale(scale, scale);
        c.clipRect(0, 0, 800, 1280);
        painter.c = c;

        boolean staged = Stage.handles(s);   // 메뉴·컷신·맵 버전 결과 화면: 배경을 Stage가 그림 (맵·금고 장면 아님)
        boolean mapView = !staged && mapScene != null && mapScene.handles(s, now);
        boolean safeScene = !staged && !mapView && (s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE || s.phase == Phase.PAUSED
                || s.phase == Phase.READY || s.phase == Phase.RESULT);
        float k = 1 - (float) Math.exp(-dt * 8);
        boolean dimmed = safeScene && s.lightCovered && s.phase != Phase.RESULT;
        gray += ((dimmed ? 1 : 0) - gray) * k;
        dark += ((dimmed ? 0.55f : 0) - dark) * k;
        boolean playing = (s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE) && s.mode == Mode.SAFE;
        beam += ((playing ? (s.watching ? 1f : s.guardLevel >= 3 ? 0.55f : s.guardLevel == 2 ? 0.15f : 0f) : 0f) - beam) * k;
        red += ((playing ? (s.watching ? 1f : s.guardLevel >= 3 ? 0.35f : 0f) : 0f) - red) * k;

        if (mapView) mapScene.draw(painter, s, now, dt);
        else if (safeScene) drawSafe(c, s, now, dt);
        else stage.drawBackground(painter, s, now);
        stage.preload(painter, s);

        if (beam > 0.01f) {
            int a = (int) (beam * 200);
            fx.setShader(new LinearGradient(0, 0, 140, 0, (a << 24) | 0xffdb8c, 0x00ffdb8c, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, 140, 1280, fx);
        }
        if (red > 0.01f) {
            float pulse = s.watching ? 0.75f + 0.25f * (float) Math.sin(now / 160.0) : 1f;
            int a = (int) (red * pulse * 200);
            fx.setShader(new RadialGradient(400, 640, 760, new int[] { 0x00000000, 0x00000000, (a << 24) | 0xbf0a05 },
                    new float[] { 0f, 0.55f, 1f }, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, 800, 1280, fx);
        }
        fx.setShader(null);
        if (mapScene != null) mapScene.drawOver(painter, s, now, dt, mapView);

        overlay.update(s, now, stage);
        if (overlay.screenDim > 0) c.drawColor(((int) (overlay.screenDim * stage.uiAlpha(now) * 255) << 24));   // READY·일시정지·결과의 검은 덮개
        uiPaint.setAlpha((int) (stage.uiAlpha(now) * 255));
        c.drawBitmap(overlay.bitmap, 0, stage.uiDy(now), uiPaint);
        stage.drawFront(painter, s, now);
        c.restore();
    }

    private void drawSafe(Canvas c, RenderSnapshot s, long now, float dt) {
        boolean main = s.map && "safe_main".equals(s.safeName);
        Bitmap bg = img(main ? "safe_main_bg" : "safe_small_bg");
        if (bg == null) bg = fallbackBg;
        float target = -s.dialValue * 360f / (GameConfig.DIAL_MAX + 1);
        safeFx.update(s, now, dt, target);   // 다이얼 스프링과 카메라 (GL 쪽과 같은 값)
        shownAngle = safeFx.angle;
        float z = safeFx.zoom, cx = safeFx.camX, cy = safeFx.camY;
        float bx = cx - SafeFx.ART_CX * z, by = cy - SafeFx.ART_CY * z, bw = SafeFx.ART_W * z, bh = SafeFx.ART_H * z;
        cache.remove(main ? "safe_small_bg" : "safe_main_bg");   // 큰 그림(1200×1920)은 한 번에 하나만
        paint.setColorFilter(gray > 0.01f || dark > 0.01f ? dimFilter(gray, dark, 0xffffffff) : null);

        float sx = 1, extraAngle = 0;
        if ((s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE) && s.mode == Mode.OPENING) {
            Bitmap open = img(main ? "safe_main_open" : "safe_small_open");
            float f = s.openingFrac, e = f * f * (3 - 2 * f);
            c.drawBitmap(open != null ? open : fallbackOpen, null, new Rect(0, 0, 800, 1280), paint);
            sx = 1 - 0.88f * e;
            extraAngle = -540 * e;
        }
        m.reset();
        m.setScale(bw / bg.getWidth(), bh / bg.getHeight());
        m.postTranslate(bx, by);
        m.postScale(sx, 1);
        c.drawBitmap(bg, m, paint);
        m.reset();
        float ks = SafeFx.KNOB_D * z / knob.getWidth();
        m.postTranslate(-knob.getWidth() / 2f, -knob.getHeight() / 2f);
        m.postRotate(shownAngle + extraAngle);
        m.postScale(ks * sx, ks);
        m.postTranslate((cx + safeFx.knobDx) * sx, cy + safeFx.knobDy);
        c.drawBitmap(knob, m, paint);
        paint.setColorFilter(null);
        // 메인 금고 4단계: 3D 장면 없이 이 그림 위에 단계 게이지와 단순한 구멍·철사만 (진행은 되게)
        if (s.mainSafe) safeHud.draw(painter, s, now, dt, safeFx, true);
    }

    /** 흑백 g + 어둡게 d + 곱할 색. */
    static ColorMatrixColorFilter dimFilter(float g, float d, int argb) {
        ColorMatrix cm = new ColorMatrix();
        cm.setSaturation(1 - g);
        float v = 1 - d;
        float r = (argb >> 16 & 0xff) / 255f * v, gg = (argb >> 8 & 0xff) / 255f * v, b = (argb & 0xff) / 255f * v;
        cm.postConcat(new ColorMatrix(new float[] { r, 0, 0, 0, 0, 0, gg, 0, 0, 0, 0, 0, b, 0, 0, 0, 0, 0, 1, 0 }));
        return new ColorMatrixColorFilter(cm);
    }

    public void stop() { running = false; }

    // ------------------------------------------------------------------

    private final class CanvasPainter implements Painter {
        Canvas c;
        private float g, d;
        private boolean litGray;
        private final Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Paint solid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cut = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix mm = new Matrix();
        private final Rect src = new Rect();
        private final RectF dst = new RectF();

        CanvasPainter() { cut.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT)); }

        public boolean has(String name) { return img(name) != null; }

        public boolean prefetch(String name) { return has(name); }   // Canvas(VM)는 그 자리에서 불러옴

        public void forget(String name) { cache.remove(name); }
        public int width(String name) { Bitmap b = img(name); return b == null ? 0 : b.getWidth(); }
        public int height(String name) { Bitmap b = img(name); return b == null ? 0 : b.getHeight(); }

        private Paint paintFor(int argb) {
            float gg = litGray ? 1 : g;
            boolean tint = (argb & 0xffffff) != 0xffffff;
            p.setColorFilter(gg > 0.01f || d > 0.01f || tint ? dimFilter(gg, d, argb) : null);
            p.setAlpha(argb >>> 24);
            return p;
        }

        public void image(String name, float x, float y, float w, float h, int argb) {
            Bitmap b = img(name);
            if (b == null) return;
            dst.set(x, y, x + w, y + h);
            c.drawBitmap(b, null, dst, paintFor(argb));
        }

        public void imageSrc(String name, int sx, int sy, int sw, int sh, float x, float y, float w, float h, int argb) {
            Bitmap b = img(name);
            if (b == null) return;
            src.set(sx, sy, sx + sw, sy + sh);
            dst.set(x, y, x + w, y + h);
            c.drawBitmap(b, src, dst, paintFor(argb));
        }

        public void imageSrcF(String name, float sx, float sy, float sw, float sh, float x, float y, float w, float h, int argb) {
            Bitmap b = img(name);
            if (b == null || sw <= 0 || sh <= 0) return;
            mm.reset();
            mm.setTranslate(-sx, -sy);
            mm.postScale(w / sw, h / sh);
            mm.postTranslate(x, y);
            c.save();
            c.clipRect(x, y, x + w, y + h);
            c.drawBitmap(b, mm, paintFor(argb));
            c.restore();
        }

        public void imageRotated(String name, float cx, float cy, float w, float h, float deg, int argb) {
            Bitmap b = img(name);
            if (b == null) return;
            c.save();
            c.rotate(deg, cx, cy);
            dst.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2);
            c.drawBitmap(b, null, dst, paintFor(argb));
            c.restore();
        }

        public void bitmap(String key, int version, Bitmap b, float cx, float cy, float w, float h, float deg, float alpha) {
            c.save();
            c.rotate(deg, cx, cy);
            dst.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2);
            c.drawBitmap(b, null, dst, paintFor(((int) (alpha * 255) << 24) | 0xffffff));
            c.restore();
        }

        public void rect(float x, float y, float w, float h, int argb) {
            solid.setStyle(Paint.Style.FILL);
            solid.setColor(argb);
            c.drawRect(x, y, x + w, y + h, solid);
        }

        public void line(float x1, float y1, float x2, float y2, float width, int argb) {
            solid.setColor(argb);
            solid.setStrokeWidth(width);
            solid.setStrokeCap(Paint.Cap.BUTT);
            c.drawLine(x1, y1, x2, y2, solid);
        }

        public void ring(float cx, float cy, float r, int argb) {
            solid.setStyle(Paint.Style.STROKE);
            solid.setStrokeWidth(Math.max(2, r * 7 / 128f));
            solid.setColor(argb);
            c.drawCircle(cx, cy, r, solid);
            solid.setStyle(Paint.Style.FILL);
        }

        public void beginLit(boolean on) { litGray = !on; }

        public void endLit(Light l) {
            litGray = false;
            int sc = c.saveLayer(0, 0, 800, 1280, null, Canvas.ALL_SAVE_FLAG);
            // 켜짐 0xd6 → 꺼짐 (1 − GFX_DARK_FAR)까지 어둡게 (l.dark로 부드럽게)
            c.drawColor((int) (0xd6 + (255 * (1 - GameConfig.GFX_DARK_FAR) - 0xd6) * l.dark) << 24);
            if (l.on) {
                cut.setShader(new RadialGradient(l.bodyX, l.bodyY, GameConfig.LIGHT_RADIUS_PX, 0xff000000, 0x00000000, Shader.TileMode.CLAMP));
                c.drawCircle(l.bodyX, l.bodyY, GameConfig.LIGHT_RADIUS_PX, cut);
                cone(l.px, l.py, l.pdx, l.pdy, 560, 25);
            }
            if (l.dark > 0.02f) {   // 꺼지면 발 둘레 GFX_DARK_RADIUS_M만 희미하게 (걸을 수는 있게), 그 밖은 거의 검정
                float rad = GameConfig.GFX_DARK_RADIUS_M * (l.cam != null ? l.cam.ppm : 90f);
                int a0 = (int) (0x70 * l.dark), a1 = (int) (0x40 * l.dark);
                cut.setShader(new RadialGradient(l.bodyX, l.bodyY + 40, rad, new int[] { a0 << 24, a1 << 24, 0x00000000 },
                        new float[] { 0f, 0.5f, 1f }, Shader.TileMode.CLAMP));
                c.drawCircle(l.bodyX, l.bodyY + 40, rad, cut);
            }
            if (l.guard) cone(l.gx, l.gy, l.gdx, l.gdy, GameConfig.GUARD_VIEW_DIST, GameConfig.GUARD_VIEW_ANGLE / 2f);
            cut.setShader(null);
            c.restoreToCount(sc);
            if (l.on && l.pLensVis > 0) glow(l.px, l.py, 0xffffdca0);
            if (l.guard && l.gLensVis > 0) glow(l.gx, l.gy, 0xffd8e8ff);
            if (l.red > 0.01f) rect(0, 0, 800, 1280, ((int) (l.red * 90) << 24) | 0xc01008);
        }

        private void cone(float x, float y, float dx, float dy, float len, float halfDeg) {
            Path path = new Path();
            double a = Math.atan2(dy, dx), h = Math.toRadians(halfDeg);
            path.moveTo(x, y);
            for (int i = 0; i <= 8; i++) {
                double t = a - h + 2 * h * i / 8;
                path.lineTo(x + (float) Math.cos(t) * len, y + (float) Math.sin(t) * len);
            }
            path.close();
            cut.setShader(new RadialGradient(x, y, len, new int[] { 0xff000000, 0xee000000, 0x00000000 }, new float[] { 0f, 0.6f, 1f },
                    Shader.TileMode.CLAMP));
            c.drawPath(path, cut);
        }

        public void setDim(float gray, float dark) { g = gray; d = dark; }

        /** 렌즈 반짝임 (빛줄기·사람 그림자는 GL만). */
        private void glow(float x, float y, int argb) {
            solid.setColor(0xff000000);
            solid.setShader(new RadialGradient(x, y, 22, new int[] { argb, argb & 0x40ffffff, argb & 0x00ffffff }, new float[] { 0f, 0.3f, 1f },
                    Shader.TileMode.CLAMP));
            c.drawCircle(x, y, 22, solid);
            solid.setShader(null);
        }

        public void blob(float cx, float cy, float rx, float ry, int argb, float footDepth) {
            c.save();
            c.translate(cx, cy);
            c.scale(1, ry / rx);
            solid.setColor(0xff000000);
            solid.setShader(new RadialGradient(0, 0, rx, new int[] { argb, argb & 0x00ffffff }, null, Shader.TileMode.CLAMP));
            c.drawCircle(0, 0, rx, solid);
            solid.setShader(null);
            c.restore();
        }

        public void glow(float cx, float cy, float rx, float ry, int argb, boolean additive) { blob(cx, cy, rx, ry, argb, 0); }

        public void blobs(float[] v, int n, int rgb, boolean additive) {
            solid.setStyle(Paint.Style.FILL);
            for (int i = 0; i < n; i++) {
                solid.setColor(((int) (Math.min(1f, v[i * 4 + 3]) * 160) << 24) | (rgb & 0xffffff));
                c.drawCircle(v[i * 4], v[i * 4 + 1], v[i * 4 + 2] * 0.6f, solid);
            }
        }

        public void sprites(float[] v, int n, boolean soft, boolean additive) {
            solid.setStyle(Paint.Style.FILL);
            for (int i = 0; i < n; i++) {
                int o = i * SPRITE;
                float a = Math.min(1f, v[o + 8]) * (soft ? 0.6f : 1f);
                solid.setARGB((int) (a * 255), (int) (v[o + 5] * 255), (int) (v[o + 6] * 255), (int) (v[o + 7] * 255));
                c.save();
                c.translate(v[o], v[o + 1]);
                if (v[o + 4] != 0) c.rotate((float) Math.toDegrees(v[o + 4]));
                dst.set(-v[o + 2], -v[o + 3], v[o + 2], v[o + 3]);
                if (soft) c.drawOval(dst, solid); else c.drawRect(dst, solid);
                c.restore();
            }
        }

        // Canvas는 3D 캐릭터 없이 스프라이트만
        public Sdm model(String name) { return null; }
        public void drawModel(Actor a) {}

        // Canvas는 깊이 그림을 쓰지 않음: 사람은 늘 방 그림 위에 (대체 렌더러)
        public void beginRoom(uos.silentdial.core.MapCamera cam, float scrollX, float scrollY, String depth) {}
        public boolean wantsDepth() { return false; }
        public void beginDepth() {}

        public void person(String name, int sx, int sy, int sw, int sh, float x, float y, float w, float h,
                float fx, float fy, float footDepth, int argb) {
            imageSrc(name, sx, sy, sw, sh, x, y, w, h, argb);
        }

        public boolean wantsNormals() { return false; }   // Canvas는 노멀맵 조명 없음 (대체 렌더러)
        public void beginNormals() {}
        public void setFlat(boolean on, int rgb) {}
    }
}
