package uos.silentdial.gfx;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import uos.silentdial.core.GameConfig;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Phase;

/**
 * OpenGL ES 2.0이 없을 때 쓰는 Canvas 렌더러 (Android-x86 VM의 소프트웨어 그래픽, 또는 보드에서 GL이 실패할 때).
 * SceneRenderer와 같은 그림·같은 효과를 Canvas로 그린다. 매 프레임 RenderSnapshot만 읽는다.
 */
public final class CanvasView extends SurfaceView implements SurfaceHolder.Callback, Runnable {
    private final SceneRenderer.Source source;
    private final Overlay overlay = new Overlay();
    private final Bitmap bg, knob, open, menu;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint fx = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix m = new Matrix();
    private Thread thread;
    private volatile boolean running;

    private float scale = 1, offX, offY;
    private float shownAngle, gray, dark, beam, red;
    private long lastFrame;

    public CanvasView(Context ctx, SceneRenderer.Source source) {
        super(ctx);
        this.source = source;
        bg = Art.or(ctx.getAssets(), "safe_small_bg", Art.safeBg());
        knob = Art.or(ctx.getAssets(), "safe_dial_knob", Art.dialKnob());
        open = Art.or(ctx.getAssets(), "safe_small_open", Art.safeOpen());
        menu = Art.or(ctx.getAssets(), "ui_title_bg", Art.menuBg());
        overlay.setLogo(Art.load(ctx.getAssets(), "ui_logo"));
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

    private void frame(Canvas c) {
        RenderSnapshot s = source.snapshot();
        long now = SystemClock.uptimeMillis();
        float dt = Math.min(0.1f, (now - lastFrame) / 1000f);
        lastFrame = now;

        c.drawColor(0xff000000);
        c.save();
        c.translate(offX, offY);
        c.scale(scale, scale);
        c.clipRect(0, 0, 800, 1280);

        boolean safeScene = s.phase == Phase.PLAYING || s.phase == Phase.PAUSED || s.phase == Phase.READY || s.phase == Phase.RESULT;
        float k = 1 - (float) Math.exp(-dt * 8);
        boolean dimmed = safeScene && s.lightCovered && s.phase != Phase.RESULT;
        gray += ((dimmed ? 1 : 0) - gray) * k;
        dark += ((dimmed ? 0.55f : 0) - dark) * k;
        boolean playing = s.phase == Phase.PLAYING && s.mode == Mode.SAFE;
        beam += ((playing ? (s.watching ? 1f : s.guardLevel >= 3 ? 0.55f : s.guardLevel == 2 ? 0.15f : 0f) : 0f) - beam) * k;
        red += ((playing ? (s.watching ? 1f : s.guardLevel >= 3 ? 0.35f : 0f) : 0f) - red) * k;

        if (safeScene) drawSafe(c, s, dt); else c.drawBitmap(menu, 0, 0, paint);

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

        if (s.phase == Phase.PLAYING && s.stethoActive) {
            fx.setColor(0xcc404040); c.drawRect(300, 210, 500, 218, fx);
            fx.setColor(0xffd8c08a); c.drawRect(300, 210, 300 + 200 * s.stethoFrac, 218, fx);
        }

        overlay.update(s);
        c.drawBitmap(overlay.bitmap, 0, 0, null);
        c.restore();
    }

    private void drawSafe(Canvas c, RenderSnapshot s, float dt) {
        float target = -s.dialValue * 360f / (GameConfig.DIAL_MAX + 1);
        shownAngle += (target - shownAngle) * (1 - (float) Math.exp(-dt * 25));
        ColorMatrix cm = new ColorMatrix();
        cm.setSaturation(1 - gray);
        float v = 1 - dark;
        ColorMatrix dim = new ColorMatrix(new float[] { v, 0, 0, 0, 0, 0, v, 0, 0, 0, 0, 0, v, 0, 0, 0, 0, 0, 1, 0 });
        cm.postConcat(dim);
        paint.setColorFilter(gray > 0.01f || dark > 0.01f ? new ColorMatrixColorFilter(cm) : null);

        float sx = 1, extraAngle = 0;
        if (s.phase == Phase.PLAYING && s.mode == Mode.OPENING) {
            float f = s.openingFrac, e = f * f * (3 - 2 * f);
            c.drawBitmap(open, 0, 0, paint);
            sx = 1 - 0.88f * e;
            extraAngle = -540 * e;
        }
        m.reset();
        m.setScale(sx, 1);
        c.drawBitmap(bg, m, paint);
        m.reset();
        float ks = 400f / knob.getWidth();
        m.postTranslate(-knob.getWidth() / 2f, -knob.getHeight() / 2f);
        m.postRotate(shownAngle + extraAngle);
        m.postScale(ks * sx, ks);
        m.postTranslate(400 * sx, 620);
        c.drawBitmap(knob, m, paint);
        paint.setColorFilter(null);
    }

    public void stop() { running = false; }
}
