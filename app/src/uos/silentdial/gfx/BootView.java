package uos.silentdial.gfx;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

import uos.silentdial.core.BootProgress;

/**
 * 앱을 켤 때의 로딩 화면 (12/11): 로고와 황동색 진행 바, 지금 불러오는 단계 이름과 %. 게임 화면(GLSurfaceView) 위에 덮여 있다가
 * 다 불러오면(BootProgress.finished) 걷히며 사라진다. 진행 값은 BootProgress.shown이 정하고, 여기서는 그 값을 부드럽게 따라간다.
 * 그림은 800×1280 논리 좌표 (게임 화면과 같음).
 */
public final class BootView extends View {
    /** 걷히고 나서 (UI 스레드): 부모에서 빼면 됨. */
    public interface Done { void bootShown(); }

    private static final int BRASS = 0xffd4a85a, INK = 0xffeae4d6, DIM = 0xff8f897d;
    private static final int FADE_MS = 450;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint image = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);   // 로고 (fill의 색·투명도를 물려받지 않게)
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Bitmap logo;
    private final Typeface label, mono, serifIt;
    private final Done done;
    private float shown;           // 화면의 바 (BootProgress.shown을 따라감)
    private long fadeAt = -1, lastMs = -1;
    private boolean gone;

    public BootView(Context ctx, Done done) {
        super(ctx);
        this.done = done;
        logo = Art.load(ctx.getAssets(), "ui_logo");
        label = font(ctx, "BarlowCondensed-SemiBold", Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        mono = font(ctx, "IBMPlexMono-Medium", Typeface.MONOSPACE);
        serifIt = font(ctx, "CormorantGaramond-MediumItalic", Typeface.create(Typeface.SERIF, Typeface.ITALIC));
        setBackgroundColor(0xff000000);
    }

    private static Typeface font(Context ctx, String name, Typeface fallback) {
        try { return Typeface.createFromAsset(ctx.getAssets(), "font/" + name + ".ttf"); }
        catch (RuntimeException e) { return fallback; }
    }

    @Override protected void onDraw(Canvas c) {
        if (gone) return;
        long now = SystemClock.uptimeMillis();
        float dt = lastMs < 0 ? 0 : Math.min(0.1f, (now - lastMs) / 1000f);
        lastMs = now;
        float target = BootProgress.shown(now);
        shown += (target - shown) * (1 - (float) Math.exp(-dt * 7));   // 부드럽게 따라감 (뒤로는 가지 않음)
        if (BootProgress.finished() && target >= 1f && shown > 0.985f) {
            shown = 1f;
            if (fadeAt < 0) fadeAt = now;
        }
        float alpha = fadeAt < 0 ? 1f : Math.max(0f, 1f - (now - fadeAt) / (float) FADE_MS);
        if (alpha <= 0f) {
            gone = true;
            setVisibility(GONE);
            if (done != null) done.bootShown();
            return;
        }
        setAlpha(alpha);

        float w = getWidth(), h = getHeight();
        float s = Math.min(w / 800f, h / 1280f);
        c.save();
        c.translate((w - 800 * s) / 2, (h - 1280 * s) / 2);
        c.scale(s, s);

        // 위쪽에서 비추는 따뜻한 빛
        fill.setShader(new RadialGradient(400, 420, 620, new int[] { 0x2ad4a85a, 0x00000000 }, null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 800, 1280, fill);
        fill.setShader(null);

        if (logo != null) {
            float lw = 600, lh = lw * logo.getHeight() / logo.getWidth();
            c.drawBitmap(logo, new Rect(0, 0, logo.getWidth(), logo.getHeight()), new RectF(400 - lw / 2, 470 - lh / 2, 400 + lw / 2, 470 + lh / 2), image);
        } else {
            text(c, "SILENT DIAL", 400, 480, label, 72, INK, Paint.Align.CENTER, 0.12f);
        }
        text(c, "Open it by feel.", 400, 600, serifIt, 40, BRASS, Paint.Align.CENTER, 0);

        // 진행 바
        float x0 = 160, x1 = 640, y = 880;
        fill.setColor(0x2eeae4d6);
        c.drawRoundRect(new RectF(x0, y - 2, x1, y + 2), 2, 2, fill);
        float xe = x0 + (x1 - x0) * shown;
        if (xe > x0 + 1) {
            fill.setShader(new LinearGradient(x0, 0, xe, 0, 0xff8a6a32, BRASS, Shader.TileMode.CLAMP));
            c.drawRoundRect(new RectF(x0, y - 2, xe, y + 2), 2, 2, fill);
            fill.setShader(new RadialGradient(xe, y, 26, new int[] { 0x80f0c878, 0x00f0c878 }, null, Shader.TileMode.CLAMP));
            c.drawCircle(xe, y, 26, fill);
            fill.setShader(null);
        }
        BootProgress.Step st = BootProgress.current();
        String what = st != null ? st.label.toUpperCase(java.util.Locale.US) : "READY";
        text(c, what, x0, y + 52, label, 24, DIM, Paint.Align.LEFT, 0.18f);
        text(c, Math.round(shown * 100) + "%", x1, y + 52, mono, 24, INK, Paint.Align.RIGHT, 0);
        c.restore();
        postInvalidateOnAnimation();
    }

    private void text(Canvas c, String s, float x, float y, Typeface tf, float size, int color, Paint.Align a, float spacing) {
        text.setTypeface(tf);
        text.setTextSize(size);
        text.setColor(color);
        text.setTextAlign(a);
        if (spacing > 0) s = spaced(s);   // Paint.setLetterSpacing은 API 21부터 (보드 4.4에 없음)
        c.drawText(s, x, y, text);
    }

    /** 글자 사이를 얇은 공백으로 벌림 (자간). */
    private static String spaced(String s) {
        StringBuilder b = new StringBuilder(s.length() * 2);
        for (int i = 0; i < s.length(); i++) { if (i > 0) b.append(' '); b.append(s.charAt(i)); }
        return b.toString();
    }
}
