package uos.silentdial.gfx;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.io.InputStream;

/**
 * 그림 불러오기. assets/art/<이름>.png (art/render/에서 build.sh가 복사)가 있으면 그것을,
 * 없으면 같은 크기·같은 기준점으로 Canvas에 대신 그린다 (interface-contract.md §3).
 */
final class Art {
    private Art() {}

    static Bitmap load(AssetManager am, String name) { return load(am, name, false); }

    /** small=true: 불투명 그림은 RGB_565로 (Canvas 렌더러의 메모리 절약용). */
    static Bitmap load(AssetManager am, String name, boolean small) { return load(am, name, small, 1); }

    /** sample > 1이면 가로세로를 그만큼 줄여서 불러옴 (밤 빛 그림: 메모리 1/4). */
    static Bitmap load(AssetManager am, String name, boolean small, int sample) {
        try {
            InputStream in = am.open("art/" + name + ".png");
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inScaled = false;
                o.inSampleSize = sample;
                if (small && (name.startsWith("bg_") || name.startsWith("safe_") && !name.contains("knob")
                        || name.startsWith("obj_") && !name.endsWith("_dust") || name.startsWith("ui_letter")
                        || name.startsWith("ui_intro") || name.startsWith("ui_end") || name.equals("ui_title_bg")))
                    o.inPreferredConfig = Bitmap.Config.RGB_565;
                return BitmapFactory.decodeStream(in, null, o);
            } finally { in.close(); }
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * reuse 비트맵의 메모리에 디코드 (Decoder: 그림마다 7.5MB를 새로 잡아 GC가 모든 스레드를 멈추지 않게). 늘 ARGB_8888, 바꿀 수 있는 비트맵.
     * reuse가 없거나 작으면 새로 잡는다 (부르는 쪽이 그것을 다음 reuse로). 없는 그림이면 null.
     */
    static Bitmap loadInto(AssetManager am, String name, int sample, Bitmap reuse) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inScaled = false;
        o.inSampleSize = sample;
        o.inMutable = true;
        o.inBitmap = reuse != null && !reuse.isRecycled() ? reuse : null;
        for (int tries = 0; tries < 2; tries++) {
            try {
                InputStream in = am.open("art/" + name + ".png");
                try { return BitmapFactory.decodeStream(in, null, o); }
                finally { in.close(); }
            } catch (IllegalArgumentException e) {   // reuse보다 큰 그림: 새로 잡아 다시
                if (o.inBitmap == null) return null;
                o.inBitmap = null;
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    static Bitmap or(AssetManager am, String name, Bitmap fallback) {
        Bitmap b = load(am, name);
        return b != null ? b : fallback;
    }

    /** 금고 화면 배경 800×1280: 어두운 금속 문, 다이얼 자리 (400,620), 왼쪽 문틈. */
    static Bitmap safeBg() {
        Bitmap b = Bitmap.createBitmap(800, 1280, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, 1280, 0xff1a1d22, 0xff0b0c0f, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 800, 1280, p);
        // 금고 문
        p.setShader(new LinearGradient(80, 200, 720, 1080, 0xff3a4049, 0xff1f2329, Shader.TileMode.CLAMP));
        c.drawRoundRect(new android.graphics.RectF(80, 200, 720, 1080), 24, 24, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(6); p.setColor(0xff4d5560);
        c.drawRoundRect(new android.graphics.RectF(110, 230, 690, 1050), 16, 16, p);
        p.setStyle(Paint.Style.FILL);
        // 리벳
        p.setColor(0xff59626e);
        for (int i = 0; i < 6; i++) {
            float y = 280 + i * 140;
            c.drawCircle(140, y, 7, p); c.drawCircle(660, y, 7, p);
        }
        // 손잡이
        p.setColor(0xff2a2f36);
        c.drawRoundRect(new android.graphics.RectF(560, 880, 650, 920), 12, 12, p);
        // 다이얼 받침
        p.setShader(new RadialGradient(400, 620, 240, 0xff2b3037, 0xff15181c, Shader.TileMode.CLAMP));
        c.drawCircle(400, 620, 240, p);
        p.setShader(null);
        // 위쪽 눈금 표시 (12시)
        p.setColor(0xffd8c08a);
        Path tri = new Path();
        tri.moveTo(400, 402); tri.lineTo(386, 378); tri.lineTo(414, 378); tri.close();
        c.drawPath(tri, p);
        // 왼쪽 문틈
        p.setColor(0xff050506);
        c.drawRect(0, 0, 14, 1280, p);
        return b;
    }

    /** 다이얼 512×512, 회전 중심 = 그림 중심, 0이 12시 (contract §3.1). 그리는 지름 400. */
    static Bitmap dialKnob() {
        Bitmap b = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float cx = 256, cy = 256, r = 250;
        p.setShader(new RadialGradient(cx - 60, cy - 80, r * 1.4f, 0xff8d939c, 0xff31363d, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, p);
        p.setShader(null);
        p.setColor(0xff1c1f24);
        c.drawCircle(cx, cy, r - 70, p);
        p.setColor(0xffcfd3d8);
        p.setStrokeCap(Paint.Cap.ROUND);
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setColor(0xffe6e8eb);
        t.setTextSize(30);
        t.setTextAlign(Paint.Align.CENTER);
        t.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        for (int i = 0; i < 100; i++) {
            double a = Math.toRadians(i * 3.6 - 90);
            float len = i % 10 == 0 ? 26 : i % 5 == 0 ? 18 : 10;
            p.setStrokeWidth(i % 10 == 0 ? 4 : 2);
            float x0 = (float) (cx + Math.cos(a) * (r - 6)), y0 = (float) (cy + Math.sin(a) * (r - 6));
            float x1 = (float) (cx + Math.cos(a) * (r - 6 - len)), y1 = (float) (cy + Math.sin(a) * (r - 6 - len));
            c.drawLine(x0, y0, x1, y1, p);
            if (i % 10 == 0) {
                c.save();
                c.rotate(i * 3.6f, cx, cy);
                c.drawText(String.valueOf(i), cx, cy - r + 64, t);
                c.restore();
            }
        }
        // 가운데 손잡이
        p.setShader(new RadialGradient(cx - 20, cy - 30, 120, 0xff7b818a, 0xff262a30, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, 95, p);
        p.setShader(null);
        p.setColor(0xff15171a);
        c.drawRect(cx - 12, cy - 80, cx + 12, cy + 80, p);
        return b;
    }

    /** 열린 금고 안 800×1280. */
    static Bitmap safeOpen() {
        Bitmap b = Bitmap.createBitmap(800, 1280, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, 1280, 0xff121417, 0xff050506, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 800, 1280, p);
        p.setShader(new RadialGradient(400, 640, 380, 0xff3b3322, 0xff0d0c0a, Shader.TileMode.CLAMP));
        c.drawRect(120, 260, 680, 1020, p);
        p.setShader(null);
        p.setColor(0xffb8963c);
        for (int i = 0; i < 3; i++) c.drawRoundRect(new android.graphics.RectF(250, 760 - i * 70, 550, 820 - i * 70), 10, 10, p);
        return b;
    }

    /** 타이틀·메뉴 배경. */
    static Bitmap menuBg() {
        Bitmap b = Bitmap.createBitmap(800, 1280, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, 1280, 0xff15171c, 0xff07080a, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 800, 1280, p);
        p.setShader(new RadialGradient(400, 520, 420, 0x332f4a6b, 0x00000000, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 800, 1280, p);
        return b;
    }

    /** 소음 원용 흰 고리 256×256 (지름 = 그리는 크기). */
    static Bitmap ring() {
        Bitmap b = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(7);
        p.setColor(Color.WHITE);
        c.drawCircle(128, 128, 122, p);
        return b;
    }

    /** 발밑 그림자: 가운데 불투명 흰색 → 가장자리 투명 (64×64). */
    static Bitmap blob() {
        Bitmap b = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new RadialGradient(32, 32, 32, new int[] { 0xffffffff, 0xa0ffffff, 0x00ffffff }, new float[] { 0f, 0.55f, 1f },
                Shader.TileMode.CLAMP));
        c.drawCircle(32, 32, 32, p);
        return b;
    }

    /** 비네트: 가운데 투명 → 가장자리 검정 (256×410, 화면 전체로 늘려 씀). */
    static Bitmap vignette() {
        Bitmap b = Bitmap.createBitmap(256, 410, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        android.graphics.Matrix m = new android.graphics.Matrix();
        RadialGradient g = new RadialGradient(0, 0, 1, new int[] { 0x00000000, 0x00000000, 0x8c000000, 0xe6000000 },
                new float[] { 0f, 0.45f, 0.8f, 1f }, Shader.TileMode.CLAMP);
        m.setScale(128 * 1.25f, 205 * 1.25f);
        m.postTranslate(128, 205);
        g.setLocalMatrix(m);
        p.setShader(g);
        c.drawRect(0, 0, 256, 410, p);
        return b;
    }

    /** 아래로 갈수록 검게 (4×256): 위 투명 → 아래 불투명 검정. 자막·메뉴 뒤에 깐다. */
    static Bitmap scrim() {
        Bitmap b = Bitmap.createBitmap(4, 256, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint();
        p.setShader(new LinearGradient(0, 0, 0, 256, new int[] { 0x00000000, 0x99000000, 0xf0000000 }, new float[] { 0f, 0.5f, 1f },
                Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 4, 256, p);
        return b;
    }

    static Bitmap white() {
        Bitmap b = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.WHITE);
        return b;
    }
}
