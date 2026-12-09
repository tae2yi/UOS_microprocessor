package uos.silentdial.gfx;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;

import uos.silentdial.core.EndingScript;

/**
 * 엔딩 컷의 그림 쪽 (Stage가 부름, GL·Canvas 공통으로 Painter에 그림).
 * <ul>
 * <li>정지 그림 (영상이 없거나 아직 안 나올 때, 인트로도 같이 씀): 처음 → 끝으로 천천히 줌·패닝. 엔딩은 장면 분위기에 맞는 빛을 얹는다
 *     — 탈출 = 차가운 새벽빛과 멀어지는 경보, 첫 빛 = 아래에서 번져 오르는 따뜻한 빛, 잡힘 = 눈앞의 손전등 흰빛과 붉은 기, 시간 초과 = 바랜 아침빛.
 *     엔딩용 그림(ui_end_N)은 이미 색이 잡혀 있어 빛만 약하게 얹고, 대신 쓰는 기존 그림(방 렌더 등)에는 색조까지 입힌다</li>
 * <li>편지 컷 (영상 없음): 편지지가 아래에서 살짝 떠올라 아주 느리게 떠다니고, EndingScript.LETTER가 한 줄씩 써진다.
 *     글씨는 한 판(640×640)에 한 번만 그려 올리고, 타이핑은 그 판에서 "다 쓴 줄들"과 "쓰는 중인 줄의 드러난 폭"만 잘라 그린다
 *     → 쓰는 동안 텍스처를 다시 올리지 않는다 (보드에서 큰 텍스처 올리기는 프레임 하나 값)</li>
 * </ul>
 * 렌더 스레드에서만 쓴다. 프레임 중에는 객체를 만들지 않는다 (글씨 판은 편지가 바뀔 때만 다시 그림).
 */
final class EndingFx {
    /** 장면 분위기 (Stage.Cut.mood). 인트로는 NONE. */
    static final int MOOD_NONE = 0, MOOD_COLD = 1, MOOD_FIRST_LIGHT = 2, MOOD_LETTER = 3, MOOD_GOLD = 4, MOOD_CAUGHT = 5, MOOD_PALE = 6;

    /** 편지 글꼴 (Overlay가 불러온 Cormorant Garamond Medium Italic). 없으면 기본 세리프 기울임. */
    static Typeface letterFont;

    // ------------------------------------------------------------------
    // 정지 그림
    // ------------------------------------------------------------------

    /** 장면의 정지 그림 한 장: 장면 길이의 1.15배에 걸쳐 처음 → 끝 (시작·끝이 부드럽게). alpha 0..1 (영상 위로 겹칠 때). */
    void still(Painter p, Stage.Cut c, long ms, float alpha, long now) {
        if (alpha <= 0.004f) return;
        float u = Math.min(1f, Math.max(0, ms) / (c.durMs * 1.15f));
        float e = 0.5f - 0.5f * (float) Math.cos(Math.PI * u);
        float cx = lerp(c.from[0], c.to[0], e), cy = lerp(c.from[1], c.to[1], e), z = lerp(c.from[2], c.to[2], e);
        boolean own = p.has(c.image);
        int tint = 0xffffff;
        float gray = 0, dark = 0;
        if (!own) {
            switch (c.mood) {
                case MOOD_COLD: tint = 0xa6b9dc; gray = 0.25f; dark = 0.10f; break;
                case MOOD_FIRST_LIGHT: tint = 0xc9d0e4; gray = 0.15f; break;
                case MOOD_GOLD: tint = 0xfff0d8; break;
                case MOOD_CAUGHT: tint = 0xf2e4e2; gray = 0.40f; dark = 0.16f; break;
                case MOOD_PALE: tint = 0xfff4e4; gray = 0.50f; break;
                default: break;
            }
        }
        p.setDim(gray, dark);
        Stage.cover(p, own ? c.image : c.fallback, cx, cy, z, argb(alpha, tint));
        p.setDim(0, 0);
        light(p, c.mood, e, ms, alpha * (own ? 0.5f : 1f), now);
    }

    /** 장면 분위기의 빛 (더하기). k = 세기 0..1. */
    private void light(Painter p, int mood, float e, long ms, float k, long now) {
        if (mood == MOOD_NONE || k <= 0.004f) return;
        double t = now / 1000.0;
        switch (mood) {
            case MOOD_COLD: {   // 문밖의 차가운 새벽 하늘빛 + 등 뒤에서 멀어지는 붉은 경보
                p.glow(400, 150, 640, 430, argb(0.20f * k, 0x8fb0ff), true);
                float alarm = Math.max(0f, 1 - ms / 4200f) * (0.55f + 0.45f * (float) Math.sin(t * 5.2));
                if (alarm > 0.01f) p.glow(400, 1170, 560, 330, argb(0.16f * alarm * k, 0xff3020), true);
                break;
            }
            case MOOD_FIRST_LIGHT:   // 첫 빛: 따뜻한 빛이 아래에서 번져 오르고 위쪽은 아직 푸름
                p.glow(400, 130, 620, 380, argb(0.10f * k, 0x8fb0ff), true);
                p.glow(400, 800 - 140 * e, 720, 400, argb((0.10f + 0.16f * e) * k, 0xffb070), true);
                break;
            case MOOD_GOLD:          // 금고 앞에 남은 따뜻한 빛
                p.glow(400, 560, 540, 540, argb((0.14f + 0.03f * (float) Math.sin(t * 0.9)) * k, 0xffd9a0), true);
                break;
            case MOOD_CAUGHT: {      // 눈앞의 손전등: 푸른 흰빛이 살짝 흔들리고, 가장자리에 붉은 기
                float gx = 400 + 26 * (float) Math.sin(t * 1.3), gy = 470 + 14 * (float) Math.sin(t * 0.9 + 0.7);
                float fl = 0.92f + 0.08f * (float) Math.sin(t * 23);
                p.glow(gx, gy, 380, 380, argb(0.30f * fl * k, 0xdcecff), true);
                p.glow(gx, gy, 150, 150, argb(0.34f * fl * k, 0xffffff), true);
                p.glow(400, 1290, 720, 430, argb(0.14f * k, 0xff2010), true);
                p.rect(0, 0, 800, 1280, argb(0.06f * k, 0xc01008));
                break;
            }
            case MOOD_PALE:          // 바랜 아침빛: 뿌옇게 뜬 색 + 창 쪽에서 드는 엷은 빛
                p.rect(0, 0, 800, 1280, argb(0.10f * k, 0xf4ead8));
                p.glow(170 + 24 * (float) Math.sin(t * 0.17), 330, 580, 660, argb(0.22f * k, 0xfff0cc), true);
                break;
            default: break;
        }
    }

    // ------------------------------------------------------------------
    // 편지 컷
    // ------------------------------------------------------------------

    /** 편지지가 떠오르고 글이 써지기 시작하는 때 (장면 시작 기준 ms). 앞의 0.9초는 검정에서 밝아지는 동안 (Stage.DIP_*). */
    static final int LETTER_START_MS = 1300;
    private static final int SIGN_PAUSE_MS = 700;         // 서명 앞에서 잠깐 쉼
    private static final float SIGN_CPS = EndingScript.LETTER_CPS * 0.5f;
    private static final int BLANK_GAP_MS = EndingScript.LETTER_LINE_GAP_MS * 3 / 2;   // 빈 줄(문단 사이)에서 더 쉬는 시간

    // 글씨 판: 편지지 그림(800×1280) 위의 (SHEET_X, SHEET_Y)에 놓인다. 줄 간격 PITCH, 첫 줄 밑선 FIRST_BASE (판 좌표)
    private static final int SHEET_W = 640, SHEET_H = 640, MAX_ROWS = 12;
    private static final float SHEET_X = 80, SHEET_Y = 306, TEXT_X = 25, FIRST_BASE = 44, PITCH = 56, SIZE = 38, SIGN_SIZE = 42;
    private static final float PAPER_SCALE = 0.90f;       // 편지지를 화면보다 조금 작게: 종이 가장자리가 보여야 떠 있는 것처럼 보임
    private static final float SOFT_PX = 16;              // 쓰는 중인 줄의 번지는 앞머리 폭 (판 px)
    private static final int INK = 0xff2b2219, PAPER_BACK = 0xff42352c, PAPER_FLAT = 0xffb3a58c;

    private Bitmap sheetBmp;
    private Canvas sheetCanvas;
    private Paint ink;
    private int sheetVer;   // 0 = 아직 없음, 1 = 보통, 2 = 힌트 없이 (한 줄 더)
    private int rows;
    private final float[] rowX = new float[MAX_ROWS], rowTop = new float[MAX_ROWS], rowBot = new float[MAX_ROWS], rowCps = new float[MAX_ROWS];
    private final long[] rowStart = new long[MAX_ROWS], rowEnd = new long[MAX_ROWS];
    private final float[][] rowAdv = new float[MAX_ROWS][];   // 줄마다 글자 경계의 x (0 … 줄 폭), 길이 = 글자 수 + 1

    /** 글이 다 써지는 때 (장면 시작 기준 ms). 판을 아직 안 만들었으면 0. */
    long letterDoneMs() { return rows > 0 ? rowEnd[rows - 1] : 0; }

    /**
     * 편지 컷 한 프레임. ms = 장면이 시작된 뒤 지난 시간.
     * 편지지 그림이 없으면 평평한 종이색 사각형으로 대신한다. sheet가 없으면 (있을 수 없지만) 글 없이 종이만.
     */
    void letter(Painter p, Stage.Sheet sheet, Stage.Cut c, long ms, boolean noHints, long now) {
        int ver = noHints ? 2 : 1;
        if (ver != sheetVer) { build(noHints); sheetVer = ver; }
        if (sheet != null) sheet.load(sheetBmp, ver);

        double t = now / 1000.0;
        float in = clamp01((ms - Stage.DIP_OUT_MS) / 1100f);
        in = 1 - (1 - in) * (1 - in) * (1 - in);                 // 아래에서 떠올라 제자리에 (부드럽게 멈춤)
        float u = Math.min(1f, Math.max(0, ms) / (c.durMs * 1.15f));
        float e = 0.5f - 0.5f * (float) Math.cos(Math.PI * u);
        float s = PAPER_SCALE * lerp(c.from[2], c.to[2], e) * (0.985f + 0.015f * in);
        float w = 800 * s, h = 1280 * s;
        float cx = 400 + (0.5f - lerp(c.from[0], c.to[0], e)) * w + 3.5f * (float) Math.sin(t * 0.55);
        float cy = 640 + (0.5f - lerp(c.from[1], c.to[1], e)) * h + 5f * (float) Math.sin(t * 0.41 + 1.3) + (1 - in) * 38;
        float x0 = cx - w / 2, y0 = cy - h / 2;

        p.setDim(0, 0);
        p.rect(0, 0, 800, 1280, PAPER_BACK);                     // 편지지 그림의 어두운 테두리와 이어지는 바탕
        String img = p.has(c.image) ? c.image : p.has(c.fallback) ? c.fallback : null;
        if (img != null) p.image(img, x0, y0, w, h, 0xffffffff);
        else {
            p.glow(cx + 12, cy + 26, w * 0.52f, h * 0.51f, 0x70000000, false);
            p.rect(x0 + 36 * s, y0 + 44 * s, 728 * s, 1192 * s, PAPER_FLAT);
        }
        // 따뜻한 새벽빛이 종이 위로 천천히 번짐
        float lk = 0.6f + 0.4f * Math.min(1f, ms / 9000f);
        p.glow(cx - 150 + 40 * (float) Math.sin(t * 0.21), cy - 300, 560, 480, argb(0.13f * lk, 0xffc47c), true);
        p.glow(cx + 230, cy + 420 + 20 * (float) Math.sin(t * 0.17 + 2), 420, 380, argb(0.07f * lk, 0xffa860), true);

        if (sheet == null || rows == 0) return;
        // 글씨: 판 1px = 화면 s px. 종이와 같은 변환이라 종이에 붙어 움직인다
        float sx0 = x0 + SHEET_X * s, sy0 = y0 + SHEET_Y * s;
        int done = 0;
        while (done < rows && ms >= rowEnd[done]) done++;
        if (done > 0) sheet.draw(0, 0, SHEET_W, rowBot[done - 1], sx0, sy0, SHEET_W * s, rowBot[done - 1] * s, 1f);
        if (done < rows && ms > rowStart[done]) {
            float[] adv = rowAdv[done];
            float chars = (ms - rowStart[done]) * rowCps[done] / 1000f;
            int k = Math.min((int) chars, adv.length - 2);
            float edge = rowX[done] + adv[k] + Math.min(1f, chars - k) * (adv[k + 1] - adv[k]);   // 글자 사이도 이어서 드러남 (펜이 지나가듯)
            float left = Math.max(0, rowX[done] - 14), top = rowTop[done], bh = rowBot[done] - top;   // 왼쪽 14px: 기울임 글자의 삐침
            float soft = Math.min(SOFT_PX, SHEET_W - edge);
            sheet.draw(left, top, edge - left, bh, sx0 + left * s, sy0 + top * s, (edge - left) * s, bh * s, 1f);
            if (soft > 0) sheet.draw(edge, top, soft, bh, sx0 + edge * s, sy0 + top * s, soft * s, bh * s, 0.4f);
        }
    }

    /** 글씨 판을 다시 그리고 줄마다 자리·써지는 시각을 정한다 (편지가 바뀔 때만: 판마다 한 번). */
    private void build(boolean noHints) {
        if (sheetBmp == null) {
            sheetBmp = Bitmap.createBitmap(SHEET_W, SHEET_H, Bitmap.Config.ARGB_8888);
            sheetCanvas = new Canvas(sheetBmp);
            ink = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        }
        sheetBmp.eraseColor(0);
        ink.setTypeface(letterFont != null ? letterFont : Typeface.create(Typeface.SERIF, Typeface.ITALIC));
        ink.setColor(INK);
        // 가장 긴 줄이 판 폭에 들어오게 (글꼴을 못 불러와 기본 글꼴이면 더 넓을 수 있음)
        float size = SIZE, room = SHEET_W - 2 * TEXT_X, widest = 0;
        ink.setTextSize(size);
        for (String l : EndingScript.LETTER) widest = Math.max(widest, ink.measureText(l));
        if (noHints) widest = Math.max(widest, ink.measureText(EndingScript.LETTER_NO_HINTS));
        if (widest > room) size *= room / widest;

        rows = 0;
        float y = FIRST_BASE;
        long t = LETTER_START_MS;
        for (String l : EndingScript.LETTER) {
            if (l.isEmpty()) t += BLANK_GAP_MS;
            else t = row(l, TEXT_X, y, size, t, EndingScript.LETTER_CPS);
            y += PITCH;
        }
        if (noHints) {
            y += PITCH * 0.35f;
            t = row(EndingScript.LETTER_NO_HINTS, TEXT_X, y, size, t + BLANK_GAP_MS, EndingScript.LETTER_CPS);
            y += PITCH;
        }
        // 서명: 오른쪽 맞춤, 조금 크게, 잠깐 쉬었다가 천천히
        float ss = size * SIGN_SIZE / SIZE;
        ink.setTextSize(ss);
        y += PITCH * 0.55f;
        row(EndingScript.LETTER_SIGN, SHEET_W - TEXT_X - ink.measureText(EndingScript.LETTER_SIGN), y, ss, t + SIGN_PAUSE_MS, SIGN_CPS);
    }

    /** 한 줄을 판에 그리고 표에 적는다. 다음 줄이 시작할 수 있는 시각을 돌려준다. */
    private long row(String l, float x, float base, float size, long start, float cps) {
        if (rows >= MAX_ROWS) return start;
        ink.setTextSize(size);
        sheetCanvas.drawText(l, x, base, ink);
        float[] adv = rowAdv[rows];
        if (adv == null || adv.length != l.length() + 1) adv = rowAdv[rows] = new float[l.length() + 1];
        ink.getTextWidths(l, adv);                      // 글자마다 폭 → 글자 경계의 x로 바꿈 (끝에 줄 폭)
        float sum = 0;
        for (int i = 0; i < l.length(); i++) { float wch = adv[i]; adv[i] = sum; sum += wch; }
        adv[l.length()] = sum;
        rowX[rows] = x; rowCps[rows] = cps;
        rowTop[rows] = Math.max(0, base - size * 0.98f);                 // 글꼴의 올림 0.92em·내림 0.29em에 여유를 둠
        rowBot[rows] = Math.min(SHEET_H, base + size * 0.36f);
        rowStart[rows] = start;
        rowEnd[rows] = start + (long) (l.length() * 1000 / cps);
        return rowEnd[rows++] + EndingScript.LETTER_LINE_GAP_MS;
    }

    // ------------------------------------------------------------------

    static int argb(float a, int rgb) { return ((int) (clamp01(a) * 255) << 24) | (rgb & 0xffffff); }
    private static float clamp01(float v) { return v < 0 ? 0 : v > 1 ? 1 : v; }
    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }
}
