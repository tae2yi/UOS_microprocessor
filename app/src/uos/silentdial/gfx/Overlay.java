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

/**
 * 글자 층 800×1280 (화면 글은 한국어, game-schema §1). 그림에 글자를 굽지 않는 계약(contract §2)에 따라
 * 글은 모두 여기서 Canvas로 그린다. 내용 키가 바뀔 때만 다시 그려 텍스처로 올린다.
 * 금고 화면은 HUD 없이 보드가 HUD 역할 (reference/README.md 화면 원칙).
 */
final class Overlay {
    final Bitmap bitmap = Bitmap.createBitmap(800, 1280, Bitmap.Config.ARGB_8888);
    private final Canvas c = new Canvas(bitmap);
    private final Paint title = text(64, Typeface.BOLD), big = text(44, Typeface.BOLD), mid = text(34, Typeface.NORMAL),
            small = text(26, Typeface.NORMAL), mono = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String key = "";

    private static final String[] TITLE_MENU = { "시작", "하는 방법", "기록" };
    private static final String[] LEVEL_NAME = { "쉬움", "보통", "어려움", "극한" };
    private static final String[] INTRO = {
            "새벽 두 시, 문 닫힌 사무실.",
            "금고 세 개, 다이얼은 손끝으로만 읽힌다.",
            "경비원이 다가오면 불을 끄고 숨을 죽여라.",
            "들키지 말 것. 그리고 빨리.",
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
        b.append(s.phase).append('|').append(s.menuIndex).append('|').append(s.presentation).append('|').append(s.kernelButtons);
        switch (s.phase) {
            case READY: b.append((s.readyLeftMs + 999) / 1000); break;
            case PLAYING: b.append(s.mode).append(s.hintText).append(s.stethoActive).append(s.stethoLeft).append(s.lockIndex); break;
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
            case HOW_TO: drawHowTo(); break;
            case RANKING: drawRanking(s, 360); hint("가운데: 돌아가기"); break;
            case DIFFICULTY: drawDifficulty(s); break;
            case INTRO: drawIntro(); break;
            case READY:
                c.drawText("준비", 400, 560, title);
                c.drawText(String.valueOf(Math.max(1, (s.readyLeftMs + 999) / 1000)), 400, 680, title);
                c.drawText("손전등 센서(CDS)를 가리지 마세요", 400, 800, mid);
                break;
            case PLAYING: drawPlaying(s); break;
            case PAUSED:
                dim(0xb0000000);
                c.drawText("일시정지", 400, 520, title);
                c.drawText("가운데  계속", 400, 640, mid);
                c.drawText("아래  처음부터 다시", 400, 700, mid);
                c.drawText("왼쪽  타이틀로", 400, 760, mid);
                break;
            case RESULT: drawResult(s); break;
            default: break;
        }
        if (s.presentation) drawMirror(s);
    }

    private void drawTitle(RenderSnapshot s) {
        c.drawText("사일런트 다이얼", 400, 420, title);
        small.setColor(0xff9aa3ad);
        c.drawText("SILENT DIAL", 400, 470, small);
        small.setColor(0xffe8e6e1);
        for (int i = 0; i < TITLE_MENU.length; i++) menuItem(TITLE_MENU[i], 720 + i * 90, i == s.menuIndex);
        hint("위·아래: 고르기   가운데: 확정");
        if (s.presentation) { small.setColor(0xffd8c08a); c.drawText("발표 모드", 400, 1080, small); small.setColor(0xffe8e6e1); }
    }

    private void drawHowTo() {
        c.drawText("하는 방법", 400, 260, big);
        String[] lines = {
                "다이얼을 돌리면 정답에 가까울수록 진동이 달라집니다.",
                "맞다고 느끼면 가운데 버튼으로 확정.",
                "빨리 돌리면 소리가 나고 경비원이 빨리 옵니다.",
                "LED가 다 차면 경비원이 보는 중:",
                "  CDS를 손으로 가리고 다이얼을 멈추세요.",
                "금고에 입김을 불면 숫자의 십의 자리가 보입니다.",
                "위 버튼: 청진기 (잠깐 쉬운 진동 + 정답에서 딸깍)",
                "왼쪽 버튼: 방금 확정 취소",
                "가운데 길게: 일시정지",
        };
        Paint p = new Paint(small); p.setTextAlign(Paint.Align.LEFT); p.setTextSize(28);
        for (int i = 0; i < lines.length; i++) c.drawText(lines[i], 70, 380 + i * 62, p);
        hint("가운데: 돌아가기");
    }

    private void drawRanking(RenderSnapshot s, float top) {
        c.drawText("기록 TOP 5", 400, top - 90, big);
        if (s.ranking == null || s.ranking.isEmpty()) { c.drawText("아직 기록이 없습니다", 400, top + 40, mid); return; }
        Paint p = new Paint(mid); p.setTypeface(Typeface.MONOSPACE);
        for (int i = 0; i < s.ranking.size(); i++) {
            Ranking.Entry e = s.ranking.get(i);
            String lv = LEVEL_NAME[(e.flags >> 3) & 3];
            c.drawText((i + 1) + ". " + e.initials + "  " + pad(e.score, 5) + "  " + lv, 400, top + i * 64, p);
        }
    }

    private void drawDifficulty(RenderSnapshot s) {
        c.drawText("난이도", 400, 300, big);
        Difficulty[] ds = Difficulty.values();
        for (int i = 0; i < ds.length; i++) {
            int n = 0; for (int d : ds[i].digits) n += d;
            menuItem(LEVEL_NAME[i], 480 + i * 130, i == s.menuIndex);
            small.setColor(0xff9aa3ad);
            c.drawText("숫자 " + n + "개 · " + ds[i].timeLimitSec / 60 + "분" + (ds[i].timeLimitSec % 60 > 0 ? " " + ds[i].timeLimitSec % 60 + "초" : ""), 400, 528 + i * 130, small);
            small.setColor(0xffe8e6e1);
        }
        hint("위·아래: 고르기   가운데: 확정   왼쪽: 뒤로");
    }

    private void drawIntro() {
        for (int i = 0; i < INTRO.length; i++) c.drawText(INTRO[i], 400, 500 + i * 70, mid);
        hint("가운데: 시작");
    }

    private void drawPlaying(RenderSnapshot s) {
        if (s.mode == Mode.OPENING) {
            c.drawText(s.lockIndex + 1 < s.lockCount ? "금고 " + (s.lockIndex + 1) + " 열림" : "마지막 금고 열림", 400, 240, big);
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
            c.drawText("청진기", 400, 190, p);
        }
        if (!s.kernelButtons) {   // 버튼 드라이버 수정 전: 오른쪽 위 구석 터치로 일시정지
            fill.setColor(0x66e8e6e1);
            c.drawRect(730, 40, 742, 80, fill); c.drawRect(754, 40, 766, 80, fill);
        }
    }

    private void drawResult(RenderSnapshot s) {
        dim(0xc0000000);
        String head = s.outcome == Outcome.CLEAR ? "금고를 모두 열었다" : s.outcome == Outcome.CAUGHT ? "들켰다" : "시간이 다 됐다";
        c.drawText(head, 400, 300, big);
        c.drawText(s.score + "점", 400, 420, title);
        if (s.rankEntry) {
            c.drawText("기록에 이름을 남기세요", 400, 580, mid);
            StringBuilder b = new StringBuilder(s.initials);
            b.append(s.currentLetter);
            while (b.length() < 3) b.append('_');
            Paint p = new Paint(title); p.setTypeface(Typeface.MONOSPACE);   // setLetterSpacing은 API 21
            c.drawText(b.charAt(0) + " " + b.charAt(1) + " " + b.charAt(2), 400, 700, p);
            hint("다이얼: 글자   가운데: 확정   왼쪽: 지우기   아래: 건너뛰기");
        } else {
            drawRanking(s, 640);
            hint("가운데: 타이틀로");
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
        c.drawText(s.lightCovered ? "손전등 켜기" : "손전등 가리기", 210, 1228, mid);
        c.drawText("입김", 590, 1228, mid);
    }

    private void menuItem(String label, float y, boolean selected) {
        if (selected) {
            fill.setColor(0x33e8e6e1);
            c.drawRoundRect(new RectF(220, y - 52, 580, y + 20), 14, 14, fill);
        }
        Paint p = selected ? big : mid;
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
