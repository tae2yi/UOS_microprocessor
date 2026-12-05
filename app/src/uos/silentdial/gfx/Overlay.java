package uos.silentdial.gfx;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.Typeface;

import uos.silentdial.core.Ranking;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Types.Difficulty;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Outcome;
import uos.silentdial.core.Types.Phase;

/**
 * 글자 층 800×1280 (화면 글은 영어, game-schema §1 규칙 7). 그림에 글자를 굽지 않는 계약(contract §2)에 따라
 * 글은 모두 여기서 Canvas로 그린다. 내용 키가 바뀔 때만 다시 그려 텍스처로 올린다.
 * 금고·맵 화면은 HUD 없이 보드가 HUD 역할 (reference/README.md 화면 원칙). 탈출 시간만 예외 (§5.11).
 */
final class Overlay {
    final Bitmap bitmap = Bitmap.createBitmap(800, 1280, Bitmap.Config.ARGB_8888);
    private final Canvas c = new Canvas(bitmap);
    private final Paint title = text(64, Typeface.BOLD), big = text(44, Typeface.BOLD), mid = text(34, Typeface.NORMAL),
            small = text(26, Typeface.NORMAL), mono = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String key = "";
    private Bitmap logo;   // ui_logo.png 640×118 (없으면 글자로)

    /** 렌더러가 그림을 불러온 뒤 넣는다. */
    void setLogo(Bitmap b) { logo = b; key = ""; }

    private static final String[] LEVEL_NAME = { "EASY", "NORMAL", "HARD", "EXTREME" };
    private static final String[] INTRO_SAFE = {
            "2 a.m. Grandfather's sealed workshop.",
            "Three safes. The last one holds his ledger:",
            "how to open every safe he ever built.",
            "At dawn the collector takes it all.",
            "Feel the dial. Kill the light. Don't get seen.",
    };
    private static final String[] INTRO_MAP = {
            "2 a.m. Grandfather's sealed workshop.",
            "His master ledger waits in the inner room:",
            "how to open every safe he ever built.",
            "At dawn the wreckers tear the safes out.",
            "Find his marks. Feel the dial. Stay unseen.",
    };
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

    Overlay() {
        mono.setTypeface(Typeface.MONOSPACE);
        mono.setTextSize(26);
        mono.setColor(0xffff5a3c);
    }

    private static Paint text(float size, int style) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(size);
        p.setColor(0xffe8e6e1);
        p.setTypeface(Typeface.create(Typeface.SANS_SERIF, style));
        p.setTextAlign(Paint.Align.CENTER);
        return p;
    }

    /** 다시 그렸으면 true. */
    boolean update(RenderSnapshot s) {
        String k = key(s);
        if (k.equals(key)) return false;
        key = k;
        c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
        draw(s);
        return true;
    }

    private String key(RenderSnapshot s) {
        StringBuilder b = new StringBuilder();
        b.append(s.phase).append('|').append(s.menuIndex).append('|').append(s.presentation).append('|').append(s.kernelButtons)
                .append('|').append(s.map);
        switch (s.phase) {
            case READY: b.append((s.readyLeftMs + 999) / 1000); break;
            case PLAYING:
            case ESCAPE:
                b.append(s.mode).append(s.hintText).append(s.stethoActive).append(s.stethoLeft).append(s.lockIndex);
                if (s.map) {
                    b.append(s.focusId).append(s.focusRevealed).append(s.lightCovered).append(s.toast).append(s.stethoOwned)
                            .append(s.mode == Mode.INSPECT ? (s.breathWaitMs + 999) / 1000 : 0)
                            .append(s.keypadEntered == null ? -1 : s.keypadEntered.length);
                    if (s.escape) b.append((s.escapeLeftMs + 999) / 1000);
                }
                break;
            case RESULT: b.append(s.outcome).append(s.score).append(s.rankEntry).append(s.initials).append(s.currentLetter).append(s.ranking.size()); break;
            case RANKING: b.append(s.ranking.size()); break;
            default: break;
        }
        if (s.presentation) b.append(s.led).append(s.fnd).append(s.lcd1).append(s.lcd2).append(s.lightCovered);
        return b.toString();
    }

    private void draw(RenderSnapshot s) {
        switch (s.phase) {
            case BOOT:
            case TITLE: drawTitle(s); break;
            case HOW_TO: panel(); drawHowTo(s); break;
            case RANKING: panel(); drawRanking(s, 360); hint("CENTER: BACK"); break;
            case DIFFICULTY: panel(); drawDifficulty(s); break;
            case INTRO: panel(); drawIntro(s); break;
            case READY:
                if (s.map) dim(0x80000000);
                c.drawText("GET READY", 400, 560, title);
                c.drawText(String.valueOf(Math.max(1, (s.readyLeftMs + 999) / 1000)), 400, 680, title);
                c.drawText("Keep the light sensor (CDS) uncovered", 400, 800, mid);
                break;
            case PLAYING:
            case ESCAPE:
                if (s.map) drawMap(s); else drawPlaying(s);
                break;
            case PAUSED:
                dim(0xb0000000);
                c.drawText("PAUSED", 400, 520, title);
                c.drawText("CENTER   Resume", 400, 640, mid);
                c.drawText("DOWN   Restart", 400, 700, mid);
                c.drawText("LEFT   Title", 400, 760, mid);
                break;
            case RESULT: drawResult(s); break;
            default: break;
        }
        if (s.presentation) drawMirror(s);
    }

    private void drawTitle(RenderSnapshot s) {
        // ui_title_bg는 위쪽(0~280)을 로고, 아래쪽(1050~)을 글자 자리로 비워 둠 (PR #29)
        if (logo != null) c.drawBitmap(logo, (800 - logo.getWidth()) / 2f, 120, null);
        else c.drawText("SILENT DIAL", 400, 200, title);
        String[] menu = s.titleMenu;
        float step = menu.length > 3 ? 46 : 62;
        fill.setColor(0x99000000);
        c.drawRect(0, 1030, 800, 1280, fill);
        for (int i = 0; i < menu.length; i++) menuItem(menu[i], (menu.length > 3 ? 1082 : 1095) + i * step, i == s.menuIndex, menu.length > 3 ? 0.8f : 1f);
        small.setColor(0xff8a929c);
        c.drawText("UP/DOWN: SELECT   CENTER: OK", 400, 1266, small);
        small.setColor(0xffe8e6e1);
        if (s.presentation) { small.setColor(0xffd8c08a); c.drawText("PRESENTATION MODE", 400, 290, small); small.setColor(0xffe8e6e1); }
    }

    /** 메뉴 화면은 밝은 타이틀 그림 위라서 글자 뒤에 어두운 판을 깐다. */
    private void panel() {
        fill.setColor(0xcc0c0d10);
        c.drawRoundRect(new RectF(40, 170, 760, 1190), 24, 24, fill);
    }

    private void drawHowTo(RenderSnapshot s) {
        c.drawText("HOW TO PLAY", 400, 250, big);
        String[] lines = s.titleMenu != null && s.titleMenu.length > 3 ? new String[] {
                "Arrows: walk. CENTER near a thing: look / open.",
                "Cover the light sensor = flashlight off.",
                "  Dark is safer, but you see less.",
                "Breathe on dusty things to read his marks.",
                "Clues stay on the LCD. LEDs = guard nearby.",
                "Safe: turn the dial, feel the vibration,",
                "  CENTER to confirm. DOWN to step away.",
                "Keypad: press 3 keys. Fingerprints show the keys.",
                "Guard's radio: tune the dial and hold.",
                "Main safe opens = alarm. Run to the exit.",
                "Hold CENTER: pause",
        } : new String[] {
                "Turn the dial. The vibration changes near the code.",
                "Press CENTER when you think it is right.",
                "Turning fast makes noise. The guard comes sooner.",
                "All LEDs lit = the guard is watching:",
                "  cover the light sensor and stop the dial.",
                "Breathe on the safe to see the tens digit.",
                "UP: stethoscope (easier vibration + click)",
                "LEFT: undo the last number",
                "Hold CENTER: pause",
        };
        Paint p = new Paint(small); p.setTextAlign(Paint.Align.LEFT); p.setTextSize(lines.length > 9 ? 25 : 26);
        float gap = lines.length > 9 ? 70 : 62;
        for (int i = 0; i < lines.length; i++) c.drawText(lines[i], 64, 340 + i * gap, p);
        hint("CENTER: BACK");
    }

    private void drawRanking(RenderSnapshot s, float top) {
        c.drawText("TOP 5", 400, top - 90, big);
        if (s.ranking == null || s.ranking.isEmpty()) { c.drawText("No records yet", 400, top + 40, mid); return; }
        Paint p = new Paint(mid); p.setTypeface(Typeface.MONOSPACE);
        for (int i = 0; i < s.ranking.size(); i++) {
            Ranking.Entry e = s.ranking.get(i);
            String lv = LEVEL_NAME[(e.flags >> 3) & 3];
            String mode = (e.flags & (1 << 5)) != 0 ? "" : "*";
            c.drawText((i + 1) + ". " + e.initials + "  " + pad(e.score, 5) + "  " + lv + mode, 400, top + i * 64, p);
        }
    }

    private void drawDifficulty(RenderSnapshot s) {
        c.drawText(s.map ? "DIFFICULTY" : "DIFFICULTY  (SAFES ONLY)", 400, 300, big);
        Difficulty[] ds = Difficulty.values();
        for (int i = 0; i < ds.length; i++) {
            int n = 0;
            for (int d : (s.map ? ds[i].mapDigits : ds[i].digits)) n += d;
            int sec = s.map ? ds[i].mapTimeSec : ds[i].timeLimitSec;
            menuItem(LEVEL_NAME[i], 480 + i * 130, i == s.menuIndex, 1f);
            small.setColor(0xff9aa3ad);
            c.drawText(n + (n == 1 ? " number" : " numbers") + (s.map ? " + keypad" : "") + " · " + sec / 60 + " min"
                    + (sec % 60 > 0 ? " " + sec % 60 + " s" : ""), 400, 528 + i * 130, small);
            small.setColor(0xffe8e6e1);
        }
        hint("UP/DOWN: SELECT   CENTER: OK   LEFT: BACK");
    }

    private void drawIntro(RenderSnapshot s) {
        String[] lines = s.map ? INTRO_MAP : INTRO_SAFE;
        Paint p = new Paint(mid); p.setTextSize(30);   // 영어 문장이 길어서 한 단계 작게
        for (int i = 0; i < lines.length; i++) c.drawText(lines[i], 400, 470 + i * 64, p);
        hint("CENTER: START");
    }

    private void drawPlaying(RenderSnapshot s) {
        if (s.mode == Mode.OPENING) {
            c.drawText(s.lockIndex + 1 < s.lockCount ? "SAFE " + (s.lockIndex + 1) + " OPEN" : "THE LEDGER", 400, 240, big);
            return;
        }
        // 지금 몇 번째 금고인지만 작은 점으로 (나머지 정보는 보드 LCD·FND)
        for (int i = 0; i < s.lockCount; i++) {
            fill.setColor(i < s.lockIndex ? 0xffd8c08a : i == s.lockIndex ? 0xffe8e6e1 : 0xff3a3f46);
            c.drawCircle(400 + (i - 1) * 40, 120, 9, fill);
        }
        if (s.hintText != null) {
            fill.setColor(0x55dfe6ea);
            c.drawOval(new RectF(240, 300, 560, 420), fill);
            Paint p = new Paint(big); p.setColor(0xff1d2024);
            c.drawText(s.hintText, 400, 378, p);
        }
        if (s.stethoActive) {
            Paint p = new Paint(small); p.setColor(0xffd8c08a);
            c.drawText("STETHOSCOPE", 400, 190, p);
        }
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
                bottomPanel(s, s.focusName, status, "CENTER: BACK");
                break;
            }
            case KEYPAD: {
                StringBuilder b = new StringBuilder();
                int n = s.keypadEntered == null ? 0 : s.keypadEntered.length;
                for (int i = 0; i < 3; i++) { if (i > 0) b.append("  "); b.append(i < n ? "*" : "_"); }
                Paint p = new Paint(title); p.setTypeface(Typeface.MONOSPACE);
                c.drawText(b.toString(), 400, 230, p);
                bottomPanel(s, "KEYPAD", s.lightCovered ? "Light up the keys to see fingerprints." : "Press three keys in order.",
                        "Wait 5 s to step back");
                break;
            }
            case RADIO:
                bottomPanel(s, "GUARD RADIO", "Tune the dial. Hold on the signal.", "CENTER: BACK");
                break;
            case SAFE: {
                Paint p = new Paint(small); p.setColor(0xffb9c0c8);
                if (!s.presentation) c.drawText(s.lockIndex == 2 ? "MAIN SAFE" : "SMALL SAFE", 400, 50, p);
                String help = "DOWN: STEP AWAY" + (s.stethoOwned ? "    UP: STETHOSCOPE x" + s.stethoLeft : "");
                c.drawText(help, 400, s.presentation ? 1150 : 1240, p);
                if (s.stethoActive) { p.setColor(0xffd8c08a); c.drawText("STETHOSCOPE", 400, 190, p); }
                break;
            }
            case OPENING:
                c.drawText(s.lockIndex == 0 ? "A STETHOSCOPE INSIDE" : s.lockIndex == 1 ? "DOOR UNLOCKED" : "THE LEDGER", 400, 240, big);
                break;
            default:
                break;
        }
        if (s.escape) {
            long sec = (s.escapeLeftMs + 999) / 1000;
            Paint p = new Paint(title); p.setColor(0xffff5a3c); p.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            float y = s.presentation ? 230 : 110;   // 발표 모드는 위쪽 150px이 보드 미러 띠
            c.drawText("0:" + (sec < 10 ? "0" : "") + sec, 400, y, p);
            small.setColor(0xffffb0a0);
            c.drawText("RUN TO THE EXIT", 400, y + 40, small);
            small.setColor(0xffe8e6e1);
        }
        if (s.toast != null && s.mode == Mode.MAP) {
            Paint p = new Paint(small); p.setColor(0xfff0e6d0);
            float w = p.measureText(s.toast) + 48;
            fill.setColor(0xb0101215);
            float y = (s.escape ? 200 : 140) + (s.presentation ? 120 : 0);
            c.drawRoundRect(new RectF(400 - w / 2, y - 34, 400 + w / 2, y + 14), 22, 22, fill);
            c.drawText(s.toast, 400, y, p);
        }
        pauseMark(s);
    }

    /** 확대 화면 아래 안내. 발표 모드면 터치 버튼(1170~) 위로 올린다. */
    private void bottomPanel(RenderSnapshot s, String head, String line, String help) {
        float o = s.presentation ? -190 : 0;
        fill.setColor(0xc00c0d10);
        c.drawRect(0, 1090 + o, 800, 1280 + o, fill);
        if (head != null) c.drawText(head, 400, 1146 + o, big);
        if (line != null && !line.isEmpty()) c.drawText(line, 400, 1200 + o, small);
        small.setColor(0xff8a929c);
        c.drawText(help, 400, 1250 + o, small);
        small.setColor(0xffe8e6e1);
    }

    /** 버튼 드라이버 수정 전: 오른쪽 위 구석 터치로 일시정지. */
    private void pauseMark(RenderSnapshot s) {
        if (s.kernelButtons) return;
        fill.setColor(0x66e8e6e1);
        c.drawRect(730, 40, 742, 80, fill); c.drawRect(754, 40, 766, 80, fill);
    }

    private void drawResult(RenderSnapshot s) {
        boolean letter = s.map && s.outcome == Outcome.CLEAR;
        if (letter) {
            Paint p = new Paint(mid); p.setColor(0xff2b2219); p.setTextSize(32);
            p.setTypeface(Typeface.create(Typeface.SERIF, Typeface.ITALIC)); p.setTextAlign(Paint.Align.LEFT);
            for (int i = 0; i < LETTER.length; i++) c.drawText(LETTER[i], 110, 170 + i * 44, p);
            int y = 170 + LETTER.length * 44;
            if (s.hintsUsed == 0) { c.drawText("And you found the way without my marks.", 110, y, p); y += 44; }
            c.drawText("- Grandpa", 470, y + 30, p);
            fill.setColor(0xd0101215);
            c.drawRect(0, 660, 800, 1280, fill);
        } else {
            dim(0xc0000000);
        }
        String head = s.outcome == Outcome.CLEAR ? (s.map ? "You got out with the ledger" : "You kept the ledger safe")
                : s.outcome == Outcome.CAUGHT ? "Caught. The ledger is lost" : "Dawn. The wreckers are here";
        float top = letter ? 740 : 300;
        c.drawText(head, 400, top, big);
        c.drawText(s.score + " pts", 400, top + (letter ? 90 : 120), title);
        if (s.rankEntry) {
            float y = letter ? 920 : 580;
            c.drawText("New record! Enter your initials", 400, y, mid);
            StringBuilder b = new StringBuilder(s.initials);
            b.append(s.currentLetter);
            while (b.length() < 3) b.append('_');
            Paint p = new Paint(title); p.setTypeface(Typeface.MONOSPACE);   // setLetterSpacing은 API 21
            c.drawText(b.charAt(0) + " " + b.charAt(1) + " " + b.charAt(2), 400, y + 120, p);
            hint("DIAL: LETTER  CENTER: OK  LEFT: DEL  DOWN: SKIP");
        } else {
            if (!letter) drawRanking(s, 640);
            hint("CENTER: TITLE");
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
        Paint f = new Paint(mono); f.setTextSize(44); f.setColor(0xffff5a3c);
        String fnd = s.fnd == null ? "------" : s.fnd;
        c.drawText(fnd.substring(0, 2) + " " + fnd.substring(2, 4) + ":" + fnd.substring(4, 6), 420, 56, f);
        Paint l = new Paint(mono); l.setColor(0xff9fe870); l.setTextSize(28);
        c.drawText(s.lcd1 == null ? "" : s.lcd1, 60, 100, l);
        c.drawText(s.lcd2 == null ? "" : s.lcd2, 60, 136, l);
        // 아래 터치 버튼
        fill.setColor(s.lightCovered ? 0xc0d8c08a : 0x80303540);
        c.drawRoundRect(new RectF(30, 1170, 390, 1260), 18, 18, fill);
        fill.setColor(0x80303540);
        c.drawRoundRect(new RectF(410, 1170, 770, 1260), 18, 18, fill);
        c.drawText(s.lightCovered ? "LIGHT ON" : "COVER LIGHT", 210, 1228, mid);
        c.drawText("BREATHE", 590, 1228, mid);
    }

    private void menuItem(String label, float y, boolean selected, float scale) {
        if (selected) {
            fill.setColor(0x33e8e6e1);
            c.drawRoundRect(new RectF(220, y - 46 * scale, 580, y + 16 * scale), 14, 14, fill);
        }
        Paint p = new Paint(selected ? big : mid);
        p.setTextSize(p.getTextSize() * scale);
        c.drawText(label, 400, y, p);
    }

    private void hint(String s) {
        small.setColor(0xff8a929c);
        c.drawText(s, 400, 1140, small);
        small.setColor(0xffe8e6e1);
    }

    private void dim(int argb) { c.drawColor(argb); }

    private static String pad(int v, int w) {
        String s = String.valueOf(v);
        while (s.length() < w) s = " " + s;
        return s;
    }
}
