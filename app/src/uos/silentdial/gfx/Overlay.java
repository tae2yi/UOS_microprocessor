package uos.silentdial.gfx;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

import uos.silentdial.core.IntroScript;
import uos.silentdial.core.Ranking;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Types.Difficulty;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Outcome;
import uos.silentdial.core.Types.Phase;

/**
 * 글자 층 800×1280 (화면 글은 영어, game-schema §1 규칙 7). 그림에 글자를 굽지 않는 계약(contract §2)에 따라
 * 글은 모두 여기서 Canvas로 그린다. 내용 키가 바뀔 때만 다시 그려 텍스처로 올린다.
 * 움직이는 동안(메뉴 강조 이동, 자막 타이핑, 카운트다운, 점수 올라가기, 알림)만 약 30fps로 다시 그린다.
 * 금고·맵 화면은 HUD 없이 보드가 HUD 역할 (reference/README.md 화면 원칙). 탈출 시간만 예외 (§5.11).
 * <p>
 * 글꼴 (app/fonts, OFL): 제목·자막·편지는 Cormorant Garamond, 메뉴·안내는 Barlow Condensed, 숫자는 IBM Plex Mono.
 */
final class Overlay {
    static final int INK = 0xffeae4d6, DIM = 0xff8e8a82, FAINT = 0x66eae4d6, BRASS = 0xffd4a85a, RED = 0xffe0533c;

    final Bitmap bitmap = Bitmap.createBitmap(800, 1280, Bitmap.Config.ARGB_8888);
    private final Canvas c = new Canvas(bitmap);
    private final Typeface serif, serifMed, serifIt, cond, condMed, condSemi, mono;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Path path = new Path();
    private long key = Long.MIN_VALUE, h;   // 내용 키 (문자열을 만들지 않고 섞은 값으로: 프레임마다 가비지가 생기지 않게)
    private Bitmap logo;   // ui_logo.png 640×118 (없으면 글자로)

    // 움직임 상태 (렌더 스레드만)
    private float hiY = -1, hiTarget;
    private Phase hiPhase;
    private String toast; private long toastAt;
    private long now;
    private Stage stage;

    Overlay(AssetManager am) {
        serif = font(am, "CormorantGaramond-SemiBold", Typeface.create(Typeface.SERIF, Typeface.BOLD));
        serifMed = font(am, "CormorantGaramond-Medium", Typeface.SERIF);
        serifIt = font(am, "CormorantGaramond-MediumItalic", Typeface.create(Typeface.SERIF, Typeface.ITALIC));
        cond = font(am, "BarlowCondensed-Regular", Typeface.SANS_SERIF);
        condMed = font(am, "BarlowCondensed-Medium", Typeface.SANS_SERIF);
        condSemi = font(am, "BarlowCondensed-SemiBold", Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        mono = font(am, "IBMPlexMono-Medium", Typeface.MONOSPACE);
        Fonts.condSemi = condSemi; Fonts.condMed = condMed; Fonts.mono = mono; Fonts.serif = serif;
        stroke.setStyle(Paint.Style.STROKE);
    }

    private static Typeface font(AssetManager am, String name, Typeface fallback) {
        if (am == null) return fallback;
        try { return Typeface.createFromAsset(am, "font/" + name + ".ttf"); }
        catch (RuntimeException e) { return fallback; }
    }

    /** 렌더러가 그림을 불러온 뒤 넣는다. */
    void setLogo(Bitmap b) { logo = b; key = Long.MIN_VALUE; }

    /** 랭킹 flags bit3~4 → 이름. 3은 예전 EXTREME 기록 (12/06에 HARD로 합침). */
    private static final String[] LEVEL_NAME = { "EASY", "NORMAL", "HARD", "HARD" };
    private static final String[] LEVEL_TITLE = { "Easy", "Normal", "Hard" };
    private static final String[] LETTER = {
            "My dear,",
            "",
            "If you are reading this, you opened it",
            "with your fingertips, the way I taught you.",
            "",
            "Keep the ledger closed and keep it safe.",
            "Every lock in it was built to protect",
            "someone who trusted me.",
    };
    /** 방법 화면: {제목, 줄...} 묶음. */
    private static final String[][] HOW_MAP = {
            { "MOVE", "Arrows walk. CENTER near something: look or open." },
            { "FLASHLIGHT", "Cover the light sensor to switch it off.", "A lit flashlight is seen from far away." },
            { "CLUES", "Breathe on dusty things to read his marks.", "Clues stay on the LCD. LEDs = the guard is near." },
            { "SAFES", "Turn the dial, feel the vibration, CENTER to confirm.", "DOWN steps away from the safe." },
            { "KEYPAD & RADIO", "Fingerprints show the keys.", "Tune the guard's radio and hold on the signal." },
            { "ESCAPE", "The main safe sets off an alarm. Run to the exit." },
    };
    private static final String[][] HOW_SAFE = {
            { "THE DIAL", "Turn the dial. The vibration changes near the code.", "Press CENTER when you think it is right." },
            { "THE GUARD", "Turning fast makes noise. The guard comes sooner.", "All LEDs lit = he is watching:", "cover the light sensor and stop the dial." },
            { "TOOLS", "Breathe on the safe to see the tens digit.", "UP: stethoscope. LEFT: undo the last number." },
    };

    /** 다시 그렸으면 true. now는 렌더 쪽 시계, st는 화면 전환 시각. */
    boolean update(RenderSnapshot s, long now, Stage st) {
        this.now = now; this.stage = st;
        boolean moving = animate(s);
        long k = key(s) * 1000003L + (moving ? now / 33 + 1 : 0);
        if (k == key) return false;
        key = k;
        c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
        draw(s);
        return true;
    }

    /** 움직이는 값 갱신. 아직 움직이는 중이면 true. */
    private boolean animate(RenderSnapshot s) {
        boolean moving = false;
        if (s.phase == Phase.TITLE || s.phase == Phase.DIFFICULTY) {
            hiTarget = s.phase == Phase.TITLE ? titleItemY(s, s.menuIndex) : difficultyY(s.menuIndex);
            if (hiPhase != s.phase || hiY < 0) { hiY = hiTarget; hiPhase = s.phase; }
            hiY += (hiTarget - hiY) * 0.35f;
            if (Math.abs(hiTarget - hiY) < 0.6f) hiY = hiTarget; else moving = true;
        } else hiPhase = null;
        if (s.phase == Phase.INTRO) moving |= stage.shotMs(now) < typeEndMs(s) + 120;
        if (s.phase == Phase.READY) moving = true;
        if (s.phase == Phase.RESULT) moving |= stage.phaseMs(now) < 1500;
        String t = (s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE) && s.mode == Mode.MAP ? s.toast : null;
        if (t != null && !t.equals(toast)) toastAt = now;
        toast = t;
        if (toast != null && now - toastAt < 320) moving = true;
        return moving;
    }

    private long key(RenderSnapshot s) {
        h = 17;
        k(s.phase); k(s.menuIndex); k(s.presentation); k(s.kernelButtons); k(s.map); k(Float.floatToIntBits(hiY));
        switch (s.phase) {
            case INTRO: k(s.introShot); break;
            case PLAYING:
            case ESCAPE:
                k(s.mode); k(s.hintText); k(s.stethoActive); k(s.stethoLeft); k(s.lockIndex);
                k(s.tutorial); k(s.tutStep);
                if (s.map) {
                    k(s.focusId); k(s.focusRevealed); k(s.focusDust); k(s.lightCovered); k(s.toast); k(s.stethoOwned);
                    k(s.mode == Mode.INSPECT ? (s.breathWaitMs + 999) / 1000 : 0);
                    k(s.keypadEntered == null ? -1 : s.keypadEntered.length);
                    k(s.escape ? (s.escapeLeftMs + 999) / 1000 : -1);
                }
                break;
            case RESULT: k(s.outcome); k(s.score); k(s.rankEntry); k(s.initials); k(s.currentLetter); k(s.ranking.size()); k(s.hintsUsed); break;
            case RANKING: k(s.ranking.size()); break;
            default: break;
        }
        if (s.presentation) { k(s.led); k(s.fnd); k(s.lcd1); k(s.lcd2); k(s.lightCovered); }
        return h;
    }

    private void k(long v) { h = h * 1000003L + v; }
    private void k(boolean v) { k(v ? 1 : 2); }
    private void k(String v) { k(v == null ? 7 : v.hashCode()); }
    private void k(Enum<?> v) { k(v == null ? -1 : v.ordinal()); }

    private void draw(RenderSnapshot s) {
        switch (s.phase) {
            case BOOT:
            case TITLE: drawTitle(s); break;
            case HOW_TO: drawHowTo(s); break;
            case RANKING: header("Top Five", "RECORDS", 250); drawRanking(s, 420); footer(1200, "center", "BACK"); break;
            case DIFFICULTY: drawDifficulty(s); break;
            case INTRO: drawIntro(s); break;
            case READY: drawReady(s); break;
            case PLAYING:
            case ESCAPE:
                if (s.map) drawMap(s); else drawPlaying(s);
                if (s.tutorial != null) drawTutorial(s);
                break;
            case PAUSED: drawPaused(); break;
            case RESULT: drawResult(s); break;
            default: break;
        }
        if (s.presentation) drawMirror(s);
    }

    // ------------------------------------------------------------------
    // 타이틀·메뉴
    // ------------------------------------------------------------------

    private float titleItemY(RenderSnapshot s, int i) {
        int n = s.titleMenu == null ? 3 : s.titleMenu.length;
        float step = n > 3 ? 54 : 64;
        return 1196 - (n - 1 - i) * step;
    }

    private void drawTitle(RenderSnapshot s) {
        // ui_title_bg는 위쪽을 로고, 아래쪽을 메뉴 자리로 비워 둠 (이슈 #62)
        if (logo != null) c.drawBitmap(logo, (800 - logo.getWidth()) / 2f, 120, null);
        else text("Silent Dial", 400, 220, serif, 96, INK, Paint.Align.CENTER, 2, true);
        text("Open it by feel.", 400, 300, serifIt, 36, 0xeed4a85a, Paint.Align.CENTER, 1, true);
        if (s.presentation) text("PRESENTATION MODE", 400, 340, condSemi, 22, BRASS, Paint.Align.CENTER, 6, false);
        scrim(860, 1280);
        String[] menu = s.titleMenu;
        if (menu == null) return;
        glow(hiY - 12, 46);
        for (int i = 0; i < menu.length; i++) {
            float y = titleItemY(s, i);
            boolean sel = i == s.menuIndex;
            float w = text(menu[i], 400, y, condMed, menu.length > 3 ? 34 : 38, sel ? INK : DIM, Paint.Align.CENTER, 5, sel);
            if (sel && Math.abs(hiY - y) < 1) { diamond(400 - w / 2 - 28, y - 12, 6, BRASS); diamond(400 + w / 2 + 28, y - 12, 6, BRASS); }
        }
        footer(1258, "updown", "SELECT", "center", "OK");
    }

    private float difficultyY(int i) { return 430 + i * 190; }

    /** 난이도 설명 두 줄 (값은 Types.Difficulty에서): 경비원 수·제한 시간 / 금고 숫자 수·진동 방식. */
    private static String[] difficultyLines(Difficulty d, boolean map) {
        int sec = map ? d.mapTimeSec : d.timeLimitSec;
        String time = sec / 60 + " min" + (sec % 60 > 0 ? " " + sec % 60 + " s" : "");
        StringBuilder nums = new StringBuilder();
        for (int n : (map ? d.mapDigits : d.digits)) { if (nums.length() > 0) nums.append(" + "); nums.append(n); }
        String feel = d.ticksOnly(map) ? "ticks only, no steady vibration" : "steady vibration near the code";
        String first = map ? d.mapGuards + (d.mapGuards == 1 ? " guard" : " guards") + "   ·   " + time
                : (map ? d.mapDigits : d.digits).length + " safes   ·   " + time;
        return new String[] { first, "dial numbers " + nums + "   ·   " + feel };
    }

    private void drawDifficulty(RenderSnapshot s) {
        header("Choose the Night", s.map ? "DIFFICULTY" : "DIFFICULTY  ·  SAFES ONLY", 250);
        Difficulty[] ds = Difficulty.values();
        glow(hiY + 22, 150);
        for (int i = 0; i < ds.length; i++) {
            float y = difficultyY(i);
            boolean sel = i == s.menuIndex;
            float w = text(LEVEL_TITLE[i], 400, y, serif, 60, sel ? INK : 0x80eae4d6, Paint.Align.CENTER, 1, sel);
            if (sel && Math.abs(hiY - y) < 1) { diamond(400 - w / 2 - 30, y - 18, 7, BRASS); diamond(400 + w / 2 + 30, y - 18, 7, BRASS); }
            String[] lines = difficultyLines(ds[i], s.map);
            text(lines[0].toUpperCase(), 400, y + 44, cond, 24, sel ? BRASS : 0x998e8a82, Paint.Align.CENTER, 3, false);
            text(lines[1].toUpperCase(), 400, y + 78, cond, 22, sel ? 0xddeae4d6 : 0x808e8a82, Paint.Align.CENTER, 2, false);
        }
        footer(1200, "updown", "SELECT", "center", "OK", "left", "BACK");
    }

    private void drawHowTo(RenderSnapshot s) {
        header("How to Play", "THE BASICS", 230);
        boolean map = s.titleMenu != null && s.titleMenu.length > 3;
        String[][] sec = map ? HOW_MAP : HOW_SAFE;
        float y = map ? 360 : 400;
        for (String[] g : sec) {
            text(g[0], 80, y, condSemi, 22, BRASS, Paint.Align.LEFT, 5, false);
            y += 40;
            for (int i = 1; i < g.length; i++) { text(g[i], 80, y, cond, 29, INK, Paint.Align.LEFT, 0.5f, false); y += 37; }
            y += map ? 22 : 34;
        }
        text("Hold CENTER to pause.", 400, Math.max(y + 10, 1110), serifIt, 28, DIM, Paint.Align.CENTER, 0, false);
        footer(1200, "center", "BACK");
    }

    private void drawRanking(RenderSnapshot s, float top) {
        if (s.ranking == null || s.ranking.isEmpty()) { text("No records yet.", 400, top + 30, serifIt, 36, DIM, Paint.Align.CENTER, 0, false); return; }
        for (int i = 0; i < s.ranking.size(); i++) {
            Ranking.Entry e = s.ranking.get(i);
            float y = top + i * 76;
            String lv = LEVEL_NAME[(e.flags >> 3) & 3] + ((e.flags & (1 << 5)) != 0 ? "" : " · SAFES");
            text(String.valueOf(i + 1), 150, y, serif, 46, BRASS, Paint.Align.CENTER, 0, true);
            text(e.initials, 200, y, mono, 38, INK, Paint.Align.LEFT, 6, false);
            text(String.valueOf(e.score), 520, y, mono, 38, INK, Paint.Align.RIGHT, 0, false);
            text(lv, 545, y - 2, cond, 22, DIM, Paint.Align.LEFT, 3, false);
            fill.setColor(0x22eae4d6);
            c.drawRect(120, y + 24, 680, y + 25, fill);
        }
    }

    // ------------------------------------------------------------------
    // 인트로·준비·멈춤
    // ------------------------------------------------------------------

    private static final float TYPE_CPS = 38, TYPE_DELAY = 450;

    private long typeEndMs(RenderSnapshot s) {
        IntroScript.Shot[] shots = IntroScript.of(s.map);
        if (s.introShot < 0 || s.introShot >= shots.length) return 0;
        int n = 0;
        for (String l : shots[s.introShot].lines) n += l.length();
        return (long) (TYPE_DELAY + n * 1000 / TYPE_CPS);
    }

    private void drawIntro(RenderSnapshot s) {
        IntroScript.Shot[] shots = IntroScript.of(s.map);
        if (s.introShot < 0 || s.introShot >= shots.length) return;
        IntroScript.Shot sh = shots[s.introShot];
        boolean last = s.introShot == shots.length - 1;
        long ms = stage.shotMs(now);
        float y = 1280 - Stage.BAR_PX - 120;
        if (sh.label != null && ms > 250) {   // 장면 라벨: 자막보다 먼저 살짝 나타남
            int a = (int) Math.min(255, (ms - 250) * 255 / 400);
            text(sh.label, 400, y - 58, condSemi, 22, (a << 24) | (BRASS & 0xffffff), Paint.Align.CENTER, 8, true);
            fill.setColor(((a * 0x90 / 255) << 24) | (BRASS & 0xffffff));
            c.drawRect(360, y - 44, 440, y - 43, fill);
        }
        int shown = (int) Math.max(0, (ms - TYPE_DELAY) * TYPE_CPS / 1000);
        for (String l : sh.lines) {
            String part = l.substring(0, Math.min(l.length(), Math.max(0, shown)));
            shown -= l.length();
            if (!part.isEmpty()) {
                tp.setTypeface(serifMed); tp.setTextSize(40);
                float x0 = 400 - tp.measureText(l) / 2;   // 다 쓴 줄 기준으로 가운데 → 타이핑 중에 흔들리지 않음
                text(part, x0, y, serifMed, 40, INK, Paint.Align.LEFT, 0, true);
            }
            y += 52;
        }
        if (last) footer(1280 - Stage.BAR_PX / 2f + 9, "center", "BEGIN");
        else footer(1280 - Stage.BAR_PX / 2f + 9, "center", "NEXT", "down", "SKIP STORY");
    }

    private void drawReady(RenderSnapshot s) {
        if (s.map) c.drawColor(0x80000000);
        long left = s.readyLeftMs;
        int n = (int) Math.max(1, (left + 999) / 1000);
        float f = 1 - ((left % 1000 + 1000) % 1000) / 1000f;   // 이번 1초 안에서 0→1
        if (left <= 0) f = 1;
        text("GET READY", 400, 470, condSemi, 30, BRASS, Paint.Align.CENTER, 12, true);
        float sc = 1 + 0.35f * (float) Math.pow(1 - f, 3);
        int a = (int) (255 * Math.min(1f, f / 0.12f) * (f > 0.85f ? 1 - (f - 0.85f) / 0.15f * 0.7f : 1));
        c.save();
        c.scale(sc, sc, 400, 650);
        text(String.valueOf(n), 400, 735, condSemi, 260, (a << 24) | (INK & 0xffffff), Paint.Align.CENTER, 0, true);
        c.restore();
        ornament(400, 800, 120);
        text("Keep the light sensor uncovered.", 400, 870, serifIt, 34, 0xddeae4d6, Paint.Align.CENTER, 0, true);
    }

    private void drawPaused() {
        c.drawColor(0xc0000000);
        text("Paused", 400, 520, serif, 92, INK, Paint.Align.CENTER, 1, true);
        ornament(400, 562, 140);
        String[][] rows = { { "center", "RESUME" }, { "down", "RESTART" }, { "left", "TITLE" } };
        for (int i = 0; i < rows.length; i++) {
            float y = 660 + i * 66;
            keycap(300, y - 12, rows[i][0]);
            text(rows[i][1], 340, y, condMed, 34, INK, Paint.Align.LEFT, 5, false);
        }
    }

    // ------------------------------------------------------------------
    // 금고만 버전·맵 화면
    // ------------------------------------------------------------------

    private void drawPlaying(RenderSnapshot s) {
        if (s.mode == Mode.OPENING) {
            text(s.lockIndex + 1 < s.lockCount ? "Safe " + (s.lockIndex + 1) + " is open" : "The Ledger", 400, 250, serif, 60, INK, Paint.Align.CENTER, 1, true);
            return;
        }
        // 지금 몇 번째 금고인지만 작은 마름모로 (나머지 정보는 보드 LCD·FND)
        for (int i = 0; i < s.lockCount; i++) {
            float x = 400 + (i - (s.lockCount - 1) / 2f) * 44;
            if (i < s.lockIndex) diamond(x, 120, 9, BRASS);
            else if (i == s.lockIndex) diamond(x, 120, 9, INK);
            else diamondOutline(x, 120, 9, 0x88eae4d6);
        }
        if (s.hintText != null) {
            fill.setColor(0x60dfe6ea);
            c.drawOval(new RectF(230, 296, 570, 424), fill);
            text(s.hintText, 400, 384, serif, 62, 0xff1d2024, Paint.Align.CENTER, 1, false);
        }
        if (s.stethoActive) text("STETHOSCOPE", 400, 190, condSemi, 24, BRASS, Paint.Align.CENTER, 6, true);
        pauseMark(s);
    }

    /** 맵 버전 글자: 화면마다 최소 안내만 (정보는 보드 LCD·FND). */
    private void drawMap(RenderSnapshot s) {
        switch (s.mode) {
            case INSPECT: {
                String status = s.focusRevealed ? (s.focusDecoy ? "Just an old note." : "Noted on the LCD.")
                        : s.focusDust ? (s.breathWaitMs > 0 ? "Catching your breath... " + (s.breathWaitMs + 999) / 1000 + " s"
                                : "Covered in dust. Breathe on it.")
                        : s.lightCovered ? "Too dark to read. Turn on your light." : "";
                bottomPanel(s, s.focusName, status, "center", "BACK");
                break;
            }
            case KEYPAD: {
                StringBuilder b = new StringBuilder();
                int n = s.keypadEntered == null ? 0 : s.keypadEntered.length;
                for (int i = 0; i < 3; i++) { if (i > 0) b.append(' '); b.append(i < n ? '*' : '_'); }
                text(b.toString(), 400, 236, mono, 80, BRASS, Paint.Align.CENTER, 18, true);
                bottomPanel(s, "KEYPAD", s.lightCovered ? "Light up the keys to see fingerprints." : "Press three keys in order.",
                        null, "Wait " + (s.demo ? uos.silentdial.core.GameConfig.DEMO_KEYPAD_IDLE_MS : uos.silentdial.core.GameConfig.KEYPAD_IDLE_MS) / 1000
                                + " s to step back");
                break;
            }
            case RADIO:
                bottomPanel(s, "GUARD RADIO", "Tune the dial. Hold on the signal.", "center", "BACK");
                break;
            case SAFE: {
                if (!s.presentation) text(s.lockIndex == 2 ? "MAIN SAFE" : "SMALL SAFE", 400, 56, condSemi, 24, 0xccb9c0c8, Paint.Align.CENTER, 8, true);
                float y = s.presentation ? 1150 : 1240;
                if (s.stethoOwned) footer(y, "down", "STEP AWAY", "up", "STETHOSCOPE ×" + s.stethoLeft);
                else footer(y, "down", "STEP AWAY");
                if (s.stethoActive) text("STETHOSCOPE", 400, 190, condSemi, 24, BRASS, Paint.Align.CENTER, 6, true);
                break;
            }
            case OPENING:
                text(s.lockIndex == 0 ? "A stethoscope inside" : s.lockIndex == 1 ? "The door unlocks" : "The Ledger",
                        400, 250, serif, 60, INK, Paint.Align.CENTER, 1, true);
                break;
            default:
                break;
        }
        if (s.escape) {
            long sec = (s.escapeLeftMs + 999) / 1000;
            float y = s.presentation ? 240 : 196;   // 발표 모드는 위쪽 150px이 보드 미러 띠. 평소에는 HUD 단서 마름모 줄(y≈104) 아래
            text(sec / 60 + ":" + (sec % 60 < 10 ? "0" : "") + sec % 60, 400, y, mono, 84, RED, Paint.Align.CENTER, 2, true);   // 데모는 90초 → 1:30
            text("RUN TO THE EXIT", 400, y + 42, condSemi, 24, 0xffffb0a0, Paint.Align.CENTER, 8, true);
        }
        if (toast != null && s.mode == Mode.MAP) {
            float in = Math.min(1f, (now - toastAt) / 320f);
            in = 1 - (1 - in) * (1 - in);
            tp.setTypeface(condMed); tp.setTextSize(30);
            float w = tp.measureText(toast) + 64;
            float y = (s.escape ? (s.presentation ? 236 : 312) : 186) + (s.presentation ? 120 : 0) - (1 - in) * 24;   // 위쪽 HUD 띠(탈출 중에는 남은 시간) 아래
            int a = (int) (255 * in);
            fill.setColor(((int) (0xd8 * in) << 24) | 0x0f1013);
            RectF r = new RectF(400 - w / 2, y - 36, 400 + w / 2, y + 16);
            c.drawRoundRect(r, 26, 26, fill);
            stroke.setStrokeWidth(1.5f); stroke.setColor(((int) (0x90 * in) << 24) | (BRASS & 0xffffff));
            c.drawRoundRect(r, 26, 26, stroke);
            text(toast, 400, y, condMed, 30, (a << 24) | (INK & 0xffffff), Paint.Align.CENTER, 1, false);
        }
        pauseMark(s);
    }

    /**
     * 데모 안내 (타이틀 DEMO, game-schema §5.14): "DEMO · STEP n / N" + 지금 할 일 (최대 2줄, 엔진이 정함).
     * 화면마다 다른 안내와 겹치지 않는 자리: 맵은 맨 아래, 확대 화면은 아래 안내 판(1000~) 위, 금고는 아래 버튼 안내(1240) 위.
     * GL·Canvas 렌더러가 같은 글자 층을 쓰므로 둘 다 나온다.
     */
    private void drawTutorial(RenderSnapshot s) {
        String[] lines = s.tutorial.split("\n");
        float o = s.presentation ? -190 : 0;   // 발표 모드: 아래 터치 버튼 위로
        float cy = s.mode == Mode.MAP ? 1150 : s.mode == Mode.INSPECT || s.mode == Mode.KEYPAD || s.mode == Mode.RADIO ? 1010 : 1090;   // 확대 화면: 그림(무전기 다이얼, 키패드 아래 키) 아래, 안내 판 제목(1138) 위
        float h = 64 + lines.length * 44, top = cy + o - h / 2;
        RectF r = new RectF(40, top, 760, top + h);
        fill.setColor(0xe80d0e11);
        c.drawRoundRect(r, 22, 22, fill);
        stroke.setStrokeWidth(2f); stroke.setColor(0xd0d4a85a);
        c.drawRoundRect(r, 22, 22, stroke);
        text("DEMO  ·  STEP " + s.tutStep + " / " + s.tutSteps, 400, top + 36, condSemi, 21, BRASS, Paint.Align.CENTER, 6, false);
        for (int i = 0; i < lines.length; i++)
            text(lines[i], 400, top + 82 + i * 44, condMed, 36, s.escape ? 0xffffd0c0 : INK, Paint.Align.CENTER, 0.5f, false);
    }

    /** 확대 화면 아래 안내. 발표 모드면 터치 버튼(1170~) 위로 올린다. cap이 null이면 help는 그냥 글. */
    private void bottomPanel(RenderSnapshot s, String head, String line, String cap, String help) {
        float o = s.presentation ? -190 : 0;
        scrim(1000 + o, 1280 + o);
        if (head != null) text(head.toUpperCase(), 400, 1138 + o, condSemi, 30, BRASS, Paint.Align.CENTER, 7, true);
        if (line != null && !line.isEmpty()) text(line, 400, 1190 + o, serifMed, 34, INK, Paint.Align.CENTER, 0, true);
        if (cap != null) footer(1250 + o, cap, help);
        else text(help.toUpperCase(), 400, 1250 + o, cond, 22, DIM, Paint.Align.CENTER, 3, false);
    }

    /** 버튼 드라이버 수정 전: 오른쪽 위 구석 터치로 일시정지. */
    private void pauseMark(RenderSnapshot s) {
        if (s.kernelButtons) return;
        fill.setColor(0x66eae4d6);
        c.drawRoundRect(new RectF(730, 40, 742, 80), 3, 3, fill); c.drawRoundRect(new RectF(754, 40, 766, 80), 3, 3, fill);
    }

    // ------------------------------------------------------------------
    // 결과
    // ------------------------------------------------------------------

    private void drawResult(RenderSnapshot s) {
        boolean letter = s.map && s.outcome == Outcome.CLEAR;
        long pm = stage.phaseMs(now);
        if (letter) {
            for (int i = 0; i < LETTER.length; i++) text(LETTER[i], 110, 170 + i * 46, serifIt, 36, 0xff2b2219, Paint.Align.LEFT, 0, false);
            float y = 170 + LETTER.length * 46;
            if (s.hintsUsed == 0) { text("And you found the way without my marks.", 110, y, serifIt, 36, 0xff2b2219, Paint.Align.LEFT, 0, false); y += 46; }
            text("— Grandpa", 690, y + 34, serifIt, 38, 0xff2b2219, Paint.Align.RIGHT, 0, false);
            fill.setShader(new LinearGradient(0, 620, 0, 720, 0x00101215, 0xe8101215, Shader.TileMode.CLAMP));
            c.drawRect(0, 620, 800, 1280, fill);
            fill.setShader(null);
        } else {
            c.drawColor(0xc8000000);
        }
        String head = s.outcome == Outcome.CLEAR ? (s.map ? "You got out with the ledger" : "You kept the ledger safe")
                : s.outcome == Outcome.CAUGHT ? "Caught. The ledger is lost" : "Dawn. The wreckers are here";
        String tag = s.outcome == Outcome.CLEAR ? "CLEAR" : s.outcome == Outcome.CAUGHT ? "CAUGHT" : "OUT OF TIME";
        float top = letter ? 760 : 290;
        text(tag, 400, top - 62, condSemi, 24, s.outcome == Outcome.CLEAR ? BRASS : RED, Paint.Align.CENTER, 10, true);
        text(head, 400, top, serif, 52, INK, Paint.Align.CENTER, 0, true);
        float k = Math.min(1f, pm / 1200f);
        int shownScore = Math.round(s.score * (1 - (1 - k) * (1 - k) * (1 - k)));
        float sy = top + (letter ? 120 : 150);
        text(String.valueOf(shownScore), 400, sy, mono, letter ? 86 : 110, INK, Paint.Align.CENTER, 2, true);
        text("POINTS", 400, sy + 42, condSemi, 22, BRASS, Paint.Align.CENTER, 10, false);
        if (s.rankEntry) {
            float y = letter ? 1010 : 650;
            text("New record. Sign your initials.", 400, y, serifIt, 36, INK, Paint.Align.CENTER, 0, true);
            StringBuilder b = new StringBuilder(s.initials);
            int cur = b.length();
            b.append(s.currentLetter);
            while (b.length() < 3) b.append('_');
            for (int i = 0; i < 3; i++)
                text(String.valueOf(b.charAt(i)), 320 + i * 80, y + 120, mono, 84, i == cur ? BRASS : INK, Paint.Align.CENTER, 0, true);
            footer(letter ? 1250 : 1200, "dial", "LETTER", "center", "OK", "left", "DEL", "down", "SKIP");
        } else {
            if (!letter) { ornament(400, 610, 160); drawRanking(s, 700); }
            footer(letter ? 1250 : 1200, "center", "TITLE");
        }
    }

    /** 발표 모드: 위쪽 보드 미러 띠 + 아래쪽 터치 대체 입력 (§8.4). */
    private void drawMirror(RenderSnapshot s) {
        fill.setColor(0xd0101215);
        c.drawRect(0, 0, 800, 150, fill);
        for (int i = 0; i < 8; i++) {   // bit0 = 오른쪽 끝
            boolean on = (s.led >> (7 - i) & 1) != 0;
            fill.setColor(on ? 0xffff4a3a : 0xff3a2422);
            c.drawCircle(60 + i * 40, 40, 12, fill);
        }
        String fnd = s.fnd == null ? "------" : s.fnd;
        text(fnd.substring(0, 2) + " " + fnd.substring(2, 4) + ":" + fnd.substring(4, 6), 420, 58, mono, 44, 0xffff5a3c, Paint.Align.LEFT, 0, false);
        text(s.lcd1 == null ? "" : s.lcd1, 60, 100, mono, 28, 0xff9fe870, Paint.Align.LEFT, 0, false);
        text(s.lcd2 == null ? "" : s.lcd2, 60, 136, mono, 28, 0xff9fe870, Paint.Align.LEFT, 0, false);
        // 아래 터치 버튼
        fill.setColor(s.lightCovered ? 0xc0d4a85a : 0x80303540);
        c.drawRoundRect(new RectF(30, 1170, 390, 1260), 18, 18, fill);
        fill.setColor(0x80303540);
        c.drawRoundRect(new RectF(410, 1170, 770, 1260), 18, 18, fill);
        text(s.lightCovered ? "LIGHT ON" : "COVER LIGHT", 210, 1228, condMed, 34, INK, Paint.Align.CENTER, 4, false);
        text("BREATHE", 590, 1228, condMed, 34, INK, Paint.Align.CENTER, 4, false);
    }

    // ------------------------------------------------------------------
    // 그리기 도우미
    // ------------------------------------------------------------------

    /**
     * 글자 한 줄. tracking은 글자 사이 추가 간격(px, API 19에는 setLetterSpacing이 없어 직접 띄움).
     * shadow면 아래에 부드러운 그림자. 그린 폭을 돌려준다.
     */
    private float text(String t, float x, float y, Typeface tf, float size, int argb, Paint.Align align, float tracking, boolean shadow) {
        if (t == null || t.isEmpty()) return 0;
        tp.setTypeface(tf); tp.setTextSize(size); tp.setColor(argb); tp.setTextAlign(Paint.Align.LEFT);
        if (shadow) tp.setShadowLayer(size * 0.16f + 2, 0, size * 0.04f + 1, ((argb >>> 24) * 0xd0 / 255) << 24);
        else tp.clearShadowLayer();
        float w;
        if (tracking == 0) w = tp.measureText(t);
        else { w = 0; for (int i = 0; i < t.length(); i++) w += tp.measureText(t, i, i + 1); w += tracking * (t.length() - 1); }
        float x0 = align == Paint.Align.CENTER ? x - w / 2 : align == Paint.Align.RIGHT ? x - w : x;
        if (tracking == 0) c.drawText(t, x0, y, tp);
        else for (int i = 0; i < t.length(); i++) { c.drawText(t, i, i + 1, x0, y, tp); x0 += tp.measureText(t, i, i + 1) + tracking; }
        tp.clearShadowLayer();
        return w;
    }

    /** 글자 사이를 띄운 한 줄의 폭 (Paint의 글꼴·크기 그대로). */
    static float tracked(Paint p, String t, float tracking) {
        float w = 0;
        for (int i = 0; i < t.length(); i++) w += p.measureText(t, i, i + 1);
        return w + tracking * Math.max(0, t.length() - 1);
    }

    /** 글자 사이를 띄워 그린다 (왼쪽 기준). HUD·안내 칩처럼 글자 층 밖에서 만드는 비트맵용. */
    static void drawTracked(Canvas c, Paint p, String t, float x, float y, float tracking) {
        for (int i = 0; i < t.length(); i++) { c.drawText(t, i, i + 1, x, y, p); x += p.measureText(t, i, i + 1) + tracking; }
    }

    /** 화면 제목: 위에 작은 금색 라벨, 아래 세리프 제목, 장식 줄. */
    private void header(String title, String label, float y) {
        text(label, 400, y - 74, condSemi, 22, BRASS, Paint.Align.CENTER, 8, false);
        text(title, 400, y, serif, 68, INK, Paint.Align.CENTER, 1, true);
        ornament(400, y + 36, 150);
    }

    /** 가는 금색 줄 + 가운데 마름모. */
    private void ornament(float cx, float y, float half) {
        fill.setShader(new LinearGradient(cx - half, y, cx + half, y, new int[] { 0x00d4a85a, 0xb0d4a85a, 0x00d4a85a }, null, Shader.TileMode.CLAMP));
        c.drawRect(cx - half, y - 0.75f, cx + half, y + 0.75f, fill);
        fill.setShader(null);
        diamond(cx, y, 5, BRASS);
    }

    /** 선택한 줄 뒤의 은은한 빛 (가로로 가운데가 밝음). */
    private void glow(float cy, float h) {
        fill.setShader(new LinearGradient(120, 0, 680, 0, new int[] { 0x00d4a85a, 0x30d4a85a, 0x00d4a85a }, null, Shader.TileMode.CLAMP));
        c.drawRect(120, cy - h / 2, 680, cy + h / 2, fill);
        fill.setShader(new LinearGradient(220, 0, 580, 0, new int[] { 0x00d4a85a, 0xa0d4a85a, 0x00d4a85a }, null, Shader.TileMode.CLAMP));
        c.drawRect(220, cy + h / 2 - 1, 580, cy + h / 2, fill);
        fill.setShader(null);
    }

    /** 아래쪽 그늘 (y0 투명 → y1 검정). */
    private void scrim(float y0, float y1) {
        fill.setShader(new LinearGradient(0, y0, 0, y1, new int[] { 0x00000000, 0xb0000000, 0xf0000000 }, new float[] { 0f, 0.45f, 1f },
                Shader.TileMode.CLAMP));
        c.drawRect(0, y0, 800, y1, fill);
        fill.setShader(null);
    }

    private void diamond(float cx, float cy, float r, int argb) {
        path.reset();
        path.moveTo(cx, cy - r); path.lineTo(cx + r, cy); path.lineTo(cx, cy + r); path.lineTo(cx - r, cy); path.close();
        fill.setColor(argb);
        c.drawPath(path, fill);
    }

    private void diamondOutline(float cx, float cy, float r, int argb) {
        path.reset();
        path.moveTo(cx, cy - r); path.lineTo(cx + r, cy); path.lineTo(cx, cy + r); path.lineTo(cx - r, cy); path.close();
        stroke.setStrokeWidth(1.5f); stroke.setColor(argb);
        c.drawPath(path, stroke);
    }

    /** 아래 안내: (버튼, 글) 쌍을 가운데 정렬해 한 줄로. 버튼: center, up, down, left, right, updown, dial. */
    private void footer(float y, String... pairs) {
        tp.setTypeface(condMed); tp.setTextSize(24);
        float total = 0;
        for (int i = 0; i < pairs.length; i += 2) total += capW(pairs[i]) + 10 + label(pairs[i + 1]) + (i + 2 < pairs.length ? 34 : 0);
        float x = 400 - total / 2;
        for (int i = 0; i < pairs.length; i += 2) {
            float w = capW(pairs[i]);
            keycap(x + w / 2, y - 8, pairs[i]);
            x += w + 10;
            text(pairs[i + 1], x, y, condMed, 24, 0xffb7b1a5, Paint.Align.LEFT, 3, false);
            x += label(pairs[i + 1]) + 34;
        }
    }

    private float label(String t) {
        tp.setTypeface(condMed); tp.setTextSize(24);
        float w = 0;
        for (int i = 0; i < t.length(); i++) w += tp.measureText(t, i, i + 1);
        return w + 3 * (t.length() - 1);
    }

    private static float capW(String k) { return k.equals("updown") ? 50 : 30; }

    /** 버튼 모양: 둥근 테두리 안에 화살표·점 (글꼴에 기호가 없어도 되게 직접 그림). 가운데 (cx, cy). */
    private void keycap(float cx, float cy, String k) {
        float w = capW(k), h = 30;
        stroke.setStrokeWidth(1.5f); stroke.setColor(0x99b7b1a5);
        c.drawRoundRect(new RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2), 7, 7, stroke);
        fill.setColor(0xffd9d3c6);
        switch (k) {
            case "center": c.drawCircle(cx, cy, 5, fill); break;
            case "up": tri(cx, cy, 0); break;
            case "down": tri(cx, cy, 180); break;
            case "left": tri(cx, cy, 270); break;
            case "right": tri(cx, cy, 90); break;
            case "updown": tri(cx - 10, cy, 0); tri(cx + 10, cy, 180); break;
            case "dial":
                stroke.setColor(0xffd9d3c6); c.drawCircle(cx, cy, 8, stroke);
                c.drawLine(cx, cy, cx, cy - 8, stroke);
                break;
            default: break;
        }
    }

    /** 작은 삼각형 (deg 0 = 위). */
    private void tri(float cx, float cy, float deg) {
        path.reset();
        path.moveTo(0, -6); path.lineTo(6, 4); path.lineTo(-6, 4); path.close();
        c.save(); c.translate(cx, cy); c.rotate(deg);
        c.drawPath(path, fill);
        c.restore();
    }
}
