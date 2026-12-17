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

import uos.silentdial.core.GameEngine;
import uos.silentdial.core.Leaderboard;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Types.Difficulty;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Outcome;
import uos.silentdial.core.Types.Phase;
import uos.silentdial.core.VsState;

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
    private final BandCanvas c = new BandCanvas(bitmap);
    /** 지난 update에서 바뀐 줄 [dirtyTop, dirtyBottom): 렌더 스레드는 이 띠만 텍스처에 올린다 (보드에서 4MB 전체는 약 8ms). */
    int dirtyTop, dirtyBottom = 1280;
    private int bandTop, bandBottom = 1280;   // 지금 글자 층에 그려진 줄 범위 (다음 update에서 이만큼만 지움)
    /** 글자 층 아래에 GL이 깔 검은 덮개 알파 0..1 (READY·일시정지·결과): 비트맵에 화면 전체를 칠하면 매번 4MB를 다시 올려야 해서. */
    float screenDim;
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
        EndingFx.letterFont = serifIt;   // 엔딩의 편지 글씨 (글씨 판은 EndingFx가 따로 그림)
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
    /** 메뉴 이름을 제목 꼴로 (NORMAL → Normal). */
    private static String titleCase(String n) { return n.charAt(0) + n.substring(1).toLowerCase(java.util.Locale.US); }
    /** 다시 그렸으면 true. now는 렌더 쪽 시계, st는 화면 전환 시각. */
    boolean update(RenderSnapshot s, long now, Stage st) {
        this.now = now; this.stage = st;
        boolean moving = animate(s);
        long k = key(s) * 1000003L + (moving ? now / 33 + 1 : 0);
        if (k == key) return false;
        key = k;
        int pt = bandTop, pb = bandBottom;
        if (pb > pt) {   // 지난번에 그린 줄만 지움 (나머지는 이미 비어 있음)
            c.save();
            c.clipRect(0, pt, 800, pb);
            c.untracked = true;
            c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
            c.untracked = false;
            c.restore();
        }
        c.resetBand();
        screenDim = 0;
        draw(s);
        bandTop = Math.max(0, (int) Math.floor(c.top)); bandBottom = Math.min(1280, (int) Math.ceil(c.bottom));
        if (bandBottom <= bandTop) { bandTop = 0; bandBottom = 0; }
        dirtyTop = Math.min(pt < pb ? pt : 1280, bandTop < bandBottom ? bandTop : 1280);
        dirtyBottom = Math.max(pt < pb ? pb : 0, bandBottom);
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
        if (s.phase == Phase.INTRO || s.phase == Phase.ENDING) moving |= stage.shotMs(now) < typeEndMs(s) + 120;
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
            case ENDING: k(s.endShot); k(s.outcome); k(s.endLeadMs > 0); break;
            case PLAYING:
            case ESCAPE:
                k(s.mode); k(s.hintText); k(s.lockIndex);
                if (s.lab) { k(s.labItem); k(s.labZone); k(s.labDist); k(s.labHidden); k(s.labSpeed / 3); for (int v : s.labVals) k(v); }   // 다이얼 시험 모드 표
                k(s.tutorial); k(s.tutStep);
                if (s.map) {
                    k(s.focusId); k(s.focusRevealed); k(s.focusDust); k(s.lightCovered); k(s.toast); k(s.toolsOwned);
                    k(s.mode == Mode.INSPECT ? (s.breathWaitMs + 999) / 1000 : 0);
                    k(s.keypadEntered == null ? -1 : s.keypadEntered.length);
                    k(s.escape ? (s.escapeLeftMs + 999) / 1000 : -1);
                    if (s.versus) { k(s.vs == null ? -1 : s.vs.link); k(s.vsHq); k((s.vsJamLeftMs + 999) / 1000); }   // 관제실 대전
                    if (s.mainSafe) {   // 메인 금고 4단계: 단계·철사·드릴 상태가 바뀔 때만 (게이지는 Safe3DHud가 사각형으로)
                        k(s.safeStage); k(s.wireIndex); k(s.relockOpen); k(s.safeStage == uos.silentdial.core.Types.SafeStage.PICK && Safe3DHud.pickPrompt(s)); k(s.wireCount); k(s.drillOn ? s.drillBand : 9); k(s.drillLocked); k(s.glassBreaks); k(s.brushCount > 0);
                        k(s.safeStage == uos.silentdial.core.Types.SafeStage.BLOW ? (s.breathWaitMs + 999) / 1000 : 0);
                        k(s.mode == Mode.OPENING ? openBeat(s) : -1);
                    }
                }
                break;
            case RESULT:
                k(s.outcome); k(s.score); k(s.post); k(s.postRank); k(s.postTotal); k(s.nickname); k(System.identityHashCode(s.board));
                k(s.hintsUsed); k(s.hintsTotal); k(s.difficulty); k(s.demo); k(s.versus);
                break;
            case RANKING: k(s.recordsTab); k(System.identityHashCode(s.board)); k(s.boardFresh); k(s.pendingCount); break;
            case LOBBY:   // 주소·관제사 상태가 바뀔 때만
                if (s.vs == null) k(-5); else { k(s.vs.link); k(s.vs.ip); k(s.vs.port); }
                break;
            default: break;
        }
        if (s.presentation) { k(s.led); k(s.fnd); k(s.lcd1); k(s.lcd2); k(s.lightCovered); }
        return h;
    }

    private void k(long v) { h = h * 1000003L + v; }
    private void k(boolean v) { k(v ? 1 : 2); }
    private void k(String v) { k(v == null ? 7 : v.hashCode()); }
    private void k(Enum<?> v) { k(v == null ? -1 : v.ordinal()); }

    /** 데모 플레이 중: 아래 버튼 안내 줄을 그리지 않는다 (조작은 DEMO 안내 상자 글에 있음, 12/09). */
    private boolean noFooter;

    private void draw(RenderSnapshot s) {
        noFooter = s.demo && (s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE);
        switch (s.phase) {
            case BOOT:
            case TITLE: drawTitle(s); break;
            case HOW_TO: drawHowTo(s); break;
            case RANKING: drawRecords(s); break;
            case DIFFICULTY: drawDifficulty(s); break;
            case INTRO:
            case ENDING: drawCutscene(s); break;
            case READY: drawReady(s); break;
            case PLAYING:
            case ESCAPE:
                if (s.map) drawMap(s); else drawPlaying(s);
                if (s.tutorial != null && uos.silentdial.core.GameConfig.DEMO_GUIDE_BOX) drawTutorial(s);
                break;
            case PAUSED: drawPaused(); break;
            case RESULT: drawResult(s); break;
            case LOBBY: drawLobby(s); break;
            default: break;
        }
        if (s.presentation) drawMirror(s);
    }

    // ------------------------------------------------------------------
    // 관제실 대전 (VERSUS, docs/multiplayer.md §3·§4.5·§4.6)
    // ------------------------------------------------------------------

    private static final int GREEN = 0xff7fe09a, RADIO_INK = 0xff9fe870;

    /**
     * LOBBY: 관제사 폰이 열 주소를 크게, 관제사 상태 (기다림 / 접속 / LOST). 서버가 없거나(link 0) 와이파이 주소가 없으면 NO NETWORK.
     * 가운데 = 시작 (관제사가 접속해 있을 때만 엔진이 받음), 왼쪽 = 타이틀.
     */
    private void drawLobby(RenderSnapshot s) {
        header("Control Room", "VERSUS", 250);
        int min = uos.silentdial.core.GameConfig.VS_TIME_SEC / 60;
        text("THIEF ON THE BOARD   ·   HQ ON A PHONE   ·   " + min + " MIN", 400, 340, condSemi, 21, DIM, Paint.Align.CENTER, 4, false);

        VsState v = s.vs;
        int link = v == null ? VsState.LINK_NONE : v.link;
        boolean server = link != VsState.LINK_NONE && v.port != 0, addr = server && v.ip != 0;

        lobbyStep(1, "JOIN THE SAME WI-FI OR PHONE HOTSPOT", 448);
        lobbyStep(2, "OPEN THIS ADDRESS IN THE PHONE BROWSER", 528);
        card(60, 558, 740, 758);
        if (addr) {
            text("http://", 400, 614, mono, 26, DIM, Paint.Align.CENTER, 2, false);
            drawAddress(VsState.ipString(v.ip), ":" + v.port, 712);
        } else {
            text("NO NETWORK", 400, 652, condSemi, 54, RED, Paint.Align.CENTER, 12, true);
            text("Connect the board to Wi-Fi or a phone hotspot.", 400, 704, serifIt, 30, INK, Paint.Align.CENTER, 0, false);
            if (server) text("USB TEST:  ADB FORWARD TCP:18080 TCP:" + v.port, 400, 740, condSemi, 18, DIM, Paint.Align.CENTER, 3, false);
        }

        lobbyStep(3, "WAIT FOR HQ, THEN START", 838);
        String st, hint;
        int col;
        switch (link) {
            case VsState.LINK_CONNECTED: st = "HQ CONNECTED"; col = GREEN; hint = "Press CENTER to start the night."; break;
            case VsState.LINK_LOST: st = "HQ LOST"; col = RED; hint = "The phone stopped answering. Waiting for it."; break;
            case VsState.LINK_WAITING: st = "WAITING FOR HQ"; col = BRASS; hint = "On the phone, tap JOIN AS HQ."; break;
            default: st = "NO HQ"; col = DIM; hint = null; break;
        }
        tp.setTypeface(condSemi); tp.setTextSize(40);
        float w = tracked(tp, st, 8);
        float x0 = 400 - (w + 42) / 2;
        statusDot(x0 + 11, 916, 11, col, link == VsState.LINK_CONNECTED);
        text(st, x0 + 42, 930, condSemi, 40, col, Paint.Align.LEFT, 8, true);
        if (hint != null) text(hint, 400, 990, serifIt, 32, 0xddeae4d6, Paint.Align.CENTER, 0, true);

        if (link == VsState.LINK_CONNECTED) footer(1200, "center", "START", "left", "BACK");
        else footer(1200, "left", "BACK");
    }

    /** LOBBY 단계 줄: 금색 번호 마름모 + 글. */
    private void lobbyStep(int n, String t, float y) {
        tp.setTypeface(condSemi); tp.setTextSize(22);
        float w = tracked(tp, t, 5) + 40;
        float x = 400 - w / 2;
        diamond(x + 12, y - 8, 13, BRASS);
        text(String.valueOf(n), x + 12, y, condSemi, 20, 0xff14110c, Paint.Align.CENTER, 0, false);
        text(t, x + 40, y, condSemi, 22, INK, Paint.Align.LEFT, 5, false);
    }

    /** 주소 한 줄 (IP는 흰 글, 포트는 금색). 판 안(640px)에 들어가게 크기를 맞춘다. */
    private void drawAddress(String host, String port, float y) {
        float size = 66;
        tp.setTypeface(mono); tp.setTextSize(size);
        float w = tp.measureText(host) + tp.measureText(port);
        if (w > 640) { size *= 640 / w; tp.setTextSize(size); w = tp.measureText(host) + tp.measureText(port); }
        float x = 400 - w / 2;
        float hw = text(host, x, y, mono, size, INK, Paint.Align.LEFT, 0, true);
        text(port, x + hw, y, mono, size, BRASS, Paint.Align.LEFT, 0, true);
    }

    /** 상태 점: 접속이면 꽉 찬 점 + 은은한 빛, 아니면 테두리만. */
    private void statusDot(float cx, float cy, float r, int argb, boolean solid) {
        if (solid) {
            fill.setColor((0x40 << 24) | (argb & 0xffffff));
            c.drawCircle(cx, cy, r * 1.9f, fill);
            fill.setColor(argb);
            c.drawCircle(cx, cy, r, fill);
        } else {
            stroke.setStrokeWidth(2.5f); stroke.setColor(argb);
            c.drawCircle(cx, cy, r - 1, stroke);
        }
    }

    /**
     * 대전 판 위쪽 띠 아래: 왼쪽 관제사 연결 (HQ ONLINE / HQ OFFLINE), 오른쪽 진동 교란 남은 초.
     * 무전 도청에 성공하면(vsHq) 맵 화면 아래에 무전 기록처럼 최근 지시.
     */
    private void drawVersusHud(RenderSnapshot s) {
        if (s.mode == Mode.OPENING) return;   // 열림 연출 동안은 HUD 띠도 없음
        float oy = s.presentation ? 150 : 0;
        int link = s.vs == null ? VsState.LINK_NONE : s.vs.link;
        String t = link == VsState.LINK_CONNECTED ? "HQ ONLINE" : link == VsState.LINK_LOST ? "HQ OFFLINE" : "NO HQ";
        int col = link == VsState.LINK_CONNECTED ? GREEN : link == VsState.LINK_LOST ? RED : DIM;
        statusDot(43, oy + 140, 6, col, link == VsState.LINK_CONNECTED);
        text(t, 58, oy + 147, condSemi, 19, col, Paint.Align.LEFT, 4, true);
        if (s.vsJamLeftMs > 0) {
            long sec = (s.vsJamLeftMs + 999) / 1000;
            text("JAMMED  " + sec + "s", 712, oy + 147, condSemi, 22, RED, Paint.Align.RIGHT, 6, true);
        }
        if (s.vsHq != null && s.mode == Mode.MAP) {
            float o = s.presentation ? -190 : 0;   // 발표 모드: 아래 터치 버튼 위로
            RectF r = new RectF(60, 1108 + o, 740, 1222 + o);
            fill.setColor(0xe60b0d0f);
            c.drawRoundRect(r, 18, 18, fill);
            stroke.setStrokeWidth(1.5f); stroke.setColor(0x80d4a85a);
            c.drawRoundRect(r, 18, 18, stroke);
            fill.setColor(RED);
            c.drawCircle(96, 1140 + o, 5, fill);
            text("RADIO INTERCEPT", 112, 1147 + o, condSemi, 19, BRASS, Paint.Align.LEFT, 6, false);
            tp.setTypeface(mono); tp.setTextSize(36);
            float size = Math.min(36, 36 * 620 / Math.max(1f, tp.measureText(s.vsHq)));
            text(s.vsHq, 92, 1198 + o, mono, size, RADIO_INK, Paint.Align.LEFT, 0, true);
        }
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
        scrim(s.titleMenu != null && s.titleMenu.length > 4 ? 800 : 860, 1280);   // 5줄(VERSUS 포함)이면 그늘을 조금 위부터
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

    /** SINGLE PLAY 메뉴 (12/11): 맵 버전 DEMO · NORMAL · HIGH, 금고만 버전 NORMAL · HIGH. NORMAL·HIGH의 두 줄은 Types.Difficulty 값에서. */
    private void drawDifficulty(RenderSnapshot s) {
        header("Choose the Night", s.map ? "SINGLE PLAY" : "SINGLE PLAY  ·  SAFES ONLY", 250);
        String[] items = GameEngine.singleMenu(s.map);
        glow(hiY + 22, 150);
        for (int i = 0; i < items.length; i++) {
            float y = difficultyY(i);
            boolean sel = i == s.menuIndex;
            float w = text(titleCase(items[i]), 400, y, serif, 60, sel ? INK : 0x80eae4d6, Paint.Align.CENTER, 1, sel);
            if (sel && Math.abs(hiY - y) < 1) { diamond(400 - w / 2 - 30, y - 18, 7, BRASS); diamond(400 + w / 2 + 30, y - 18, 7, BRASS); }
            String[] lines = items[i].equals("DEMO") ? new String[] { "A guided night with hints", "fixed safes  ·  not on the records" }
                    : difficultyLines(items[i].equals("HIGH") ? Difficulty.HARD : Difficulty.EASY, s.map);
            text(lines[0].toUpperCase(), 400, y + 44, cond, 24, sel ? BRASS : 0x998e8a82, Paint.Align.CENTER, 3, false);
            text(lines[1].toUpperCase(), 400, y + 78, cond, 22, sel ? 0xddeae4d6 : 0x808e8a82, Paint.Align.CENTER, 2, false);
        }
        footer(1200, "updown", "SELECT", "center", "OK", "left", "BACK");
    }

    /**
     * HOW TO PLAY 한 쪽 (12/11): 그림은 Stage가 HowTo 칸에 그리고, 여기서는 테두리·전후 표시·제목·설명·버튼 줄·쪽 점.
     * 쪽 넘기기는 GameEngine (오른쪽·아래·가운데 = 다음, 왼쪽·위 = 앞, 끝에서는 타이틀).
     */
    private void drawHowTo(RenderSnapshot s) {
        HowTo.Page[] pages = HowTo.pages(s);
        int i = HowTo.index(s, pages);
        HowTo.Page pg = pages[i];
        header(pg.title, "HOW TO PLAY  ·  " + (i + 1) + " / " + pages.length, 150);
        float x0 = HowTo.X, y0 = HowTo.Y, x1 = HowTo.X + HowTo.W, y1 = HowTo.Y + HowTo.H;
        stroke.setStrokeWidth(2f); stroke.setColor(0x80d4a85a);
        c.drawRoundRect(new RectF(x0 - 1, y0 - 1, x1 + 1, y1 + 1), 6, 6, stroke);
        if (pg.after != null) {   // 전·후 비교: 가운데 금색 줄, 위에 이름표
            fill.setColor(0xccd4a85a);
            c.drawRect(400 - 1.5f, y0, 400 + 1.5f, y1, fill);
            tag(pg.beforeLabel, x0 + 16, y0 + 16, false);
            tag(pg.afterLabel, x1 - 16, y0 + 16, true);
        }
        float y = y1 + 62;
        for (String line : pg.lines) { text(line, 400, y, cond, 29, INK, Paint.Align.CENTER, 0.5f, false); y += 40; }
        keys(1150, BRASS, pg.keys);
        for (int k = 0; k < pages.length; k++) {   // 쪽 점
            float cx = 400 + (k - (pages.length - 1) / 2f) * 26;
            diamond(cx, 1196, k == i ? 6 : 3.5f, k == i ? BRASS : 0x80b7b1a5);
        }
        if (i == 0) footer(1250, "left", "TITLE", "right", "NEXT");
        else if (i == pages.length - 1) footer(1250, "left", "BACK", "center", "DONE");
        else footer(1250, "left", "BACK", "right", "NEXT");
    }

    /** 그림 위 작은 이름표 (전·후 비교). right면 x가 오른쪽 끝. */
    private void tag(String t, float x, float y, boolean right) {
        float w = label(t) + 24;
        float l = right ? x - w : x;
        fill.setColor(0xcc0b0c0f);
        c.drawRoundRect(new RectF(l, y, l + w, y + 36), 6, 6, fill);
        text(t, l + w / 2, y + 26, condMed, 22, BRASS, Paint.Align.CENTER, 3, false);
    }

    /**
     * 기록판 줄 (첫 줄 밑선 top, 줄 간격 gap, 많아야 max줄). mark = 이 닉네임의 줄을 금색으로 (방금 올린 기록), 없으면 null.
     * 목록이 비었으면 empty 글.
     */
    private void drawBoardRows(Leaderboard.Table t, float top, float gap, int max, String mark, String empty) {
        if (t == null || t.rows.isEmpty()) { text(empty, 400, top + 30, serifIt, 36, DIM, Paint.Align.CENTER, 0, false); return; }
        for (int i = 0; i < t.rows.size() && i < max; i++) {
            Leaderboard.Row e = t.rows.get(i);
            float y = top + i * gap;
            boolean me = mark != null && mark.equals(e.nickname);
            if (me) {
                fill.setShader(new LinearGradient(120, 0, 680, 0, new int[] { 0x00d4a85a, 0x38d4a85a, 0x00d4a85a }, null, Shader.TileMode.CLAMP));
                c.drawRect(120, y - gap * 0.6f, 680, y + gap * 0.3f, fill);
                fill.setShader(null);
            }
            text(String.valueOf(e.rank), 160, y, serif, gap > 70 ? 46 : 40, BRASS, Paint.Align.CENTER, 0, true);
            text(e.nickname, 210, y, mono, gap > 70 ? 38 : 34, me ? BRASS : INK, Paint.Align.LEFT, 4, false);
            text(String.valueOf(e.score), 660, y, mono, gap > 70 ? 38 : 34, INK, Paint.Align.RIGHT, 0, false);
            fill.setColor(0x22eae4d6);
            c.drawRect(120, y + gap * 0.32f, 680, y + gap * 0.32f + 1, fill);
        }
    }

    /** RECORDS (12/11 온라인 기록판): 종류 탭 NORMAL · HIGH · VERSUS · DEMO, 상위 10명 (닉네임별 최고), 주소·갱신 시각·못 보낸 기록. */
    private void drawRecords(RenderSnapshot s) {
        header("The Ledger", "RECORDS", 200);
        int tab = Math.max(0, Math.min(s.recordsTab, Leaderboard.CATS.length - 1));
        for (int i = 0; i < Leaderboard.LABELS.length; i++) {
            float x = 130 + i * 180;
            boolean sel = i == tab;
            float w = text(Leaderboard.LABELS[i], x, 310, condSemi, 26, sel ? INK : DIM, Paint.Align.CENTER, 5, sel);
            if (sel) { fill.setColor(BRASS); c.drawRect(x - w / 2, 326, x + w / 2, 329, fill); }
        }
        Leaderboard.Table t = s.board != null ? s.board.table(Leaderboard.CATS[tab]) : null;
        drawBoardRows(t, 420, 66, 10, null, s.boardFresh || t != null ? "No records yet." : "Not loaded yet.");
        String where = "LEADERBOARD.EXAMPLE.COM";
        String when = !s.boardFresh ? "OFFLINE  ·  CACHED" : t != null && !t.updatedKst.isEmpty() ? "UPDATED " + t.updatedKst + " KST" : "";
        text(when.isEmpty() ? where : where + "  ·  " + when, 400, 1110, condSemi, 21, 0xffb7b1a5, Paint.Align.CENTER, 4, false);
        if (s.pendingCount > 0) text(s.pendingCount + (s.pendingCount == 1 ? " RUN WAITING TO SEND" : " RUNS WAITING TO SEND"), 400, 1146,
                condSemi, 21, BRASS, Paint.Align.CENTER, 4, false);
        footer(1220, "left", "PREV", "right", "NEXT", "center", "BACK");
    }

    // ------------------------------------------------------------------
    // 인트로·준비·멈춤
    // ------------------------------------------------------------------

    private static final float TYPE_CPS = 38, TYPE_DELAY = 450;

    /** 지금 컷신 장면에서 글자 층이 움직이는 일(라벨 나타나기, 자막 타이핑)이 끝나는 때 (장면 시작 기준 ms). */
    private long typeEndMs(RenderSnapshot s) {
        Stage.Cut[] cuts = Stage.cutsOf(s);
        if (cuts == null) return 0;
        Stage.Cut sh = cuts[Stage.cutIndex(s)];
        int n = 0;
        if (sh.video) for (String l : sh.lines) n += l.length();
        return Math.max(sh.label != null ? 650 : 0, (long) (TYPE_DELAY + n * 1000 / TYPE_CPS));
    }

    /**
     * 컷신(인트로·엔딩)의 글: 장면 라벨, 자막 타이핑, 아래 띠의 버튼 안내. 장면은 Stage.Cut (그림을 그리는 Stage와 같은 표).
     * 엔딩의 편지 컷은 본문을 EndingFx가 편지지 위에 쓰므로 (타이핑하는 동안 글자 층을 다시 올리지 않으려고) 여기서는 라벨만 그린다.
     */
    private void drawCutscene(RenderSnapshot s) {
        if (s.phase == Phase.ENDING && s.endLeadMs > 0) return;   // 리드인: 출구 장면이 검게 닫히는 중 (자막은 첫 장면부터)
        Stage.Cut[] cuts = Stage.cutsOf(s);
        if (cuts == null) return;
        int idx = Stage.cutIndex(s);
        Stage.Cut sh = cuts[idx];
        boolean last = idx == cuts.length - 1;
        long ms = stage.shotMs(now);
        float y = 1280 - Stage.BAR_PX - 120;
        float ly = sh.video ? y - 58 : y + 52;   // 자막이 없는 편지 컷은 라벨을 아래쪽 그늘에
        if (sh.label != null && ms > 250) {   // 장면 라벨: 자막보다 먼저 살짝 나타남
            int a = (int) Math.min(255, (ms - 250) * 255 / 400);
            text(sh.label, 400, ly, condSemi, 22, (a << 24) | (BRASS & 0xffffff), Paint.Align.CENTER, 8, true);
            fill.setColor(((a * 0x90 / 255) << 24) | (BRASS & 0xffffff));
            c.drawRect(360, ly + 14, 440, ly + 15, fill);
        }
        if (sh.video) {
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
        }
        float fy = 1280 - Stage.BAR_PX / 2f + 9;
        if (s.phase == Phase.ENDING) {   // 가운데 = 다음 장면 (마지막이면 결과 화면), 아래 = 결과 화면으로 건너뛰기
            if (last) footer(fy, "center", "CONTINUE");
            else footer(fy, "center", "NEXT", "down", "SKIP");
        } else if (last) footer(fy, "center", "BEGIN");
        else footer(fy, "center", "NEXT", "down", "SKIP STORY");
    }

    private void drawReady(RenderSnapshot s) {
        if (s.map) screenDim = 0x80 / 255f;   // 예전: c.drawColor(0x80000000) (GL이 깜)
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
        screenDim = 0xc0 / 255f;   // 예전: c.drawColor(0xc0000000) (GL이 깜)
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
        if (s.lab) { drawLab(s); pauseMark(s); return; }
        if (s.hintText != null) {
            fill.setColor(0x60dfe6ea);
            c.drawOval(new RectF(230, 296, 570, 424), fill);
            text(s.hintText, 400, 384, serif, 62, 0xff1d2024, Paint.Align.CENTER, 1, false);
        }
        pauseMark(s);
    }

    /**
     * 다이얼 시험 모드 (12/17): 금고 화면 아래 진동 조절 표. 단계 S0~S3마다 길이·세기·떠는 횟수, 그 아래 떠는 사이 간격과 스피커 틱 소리.
     * 고른 칸은 황동 상자, 지금 다이얼이 있는 단계 줄은 밝게. 위·아래 = 고르기, 왼쪽·오른쪽 = −/+, 가운데 = 숫자 확정.
     */
    private void drawLab(RenderSnapshot s) {
        card(36, 752, 764, 1266);
        text("DIAL LAB  ·  P" + s.labProfile + (s.labProfile == 5 ? " DEMO" : s.labProfile == 4 ? " HIGH" : ""), 70, 796, condSemi, 28, BRASS, Paint.Align.LEFT, 4, true);
        if (s.labHidden) text("CODE IN " + s.labDist + "  ·  TOO FAST", 730, 796, condSemi, 28, RED, Paint.Align.RIGHT, 3, true);
        else text("CODE IN " + s.labDist + "  ·  S" + s.labZone, 730, 796, condSemi, 28, INK, Paint.Align.RIGHT, 3, true);
        text("SPEED " + s.labSpeed + "/s", 70, 842, condMed, 22, s.labHidden ? RED : DIM, Paint.Align.LEFT, 3, false);
        float[] colX = { 330, 490, 640 };
        String[] head = { "LENGTH", "POWER", "TAPS" };
        for (int i = 0; i < 3; i++) text(head[i], colX[i], 842, condMed, 22, DIM, Paint.Align.CENTER, 3, false);
        int[] b = s.labBounds;
        String[] range = { b[0] + "+ AWAY", b[1] + "-" + (b[0] - 1) + " AWAY", b[2] == b[1] - 1 ? b[2] + " AWAY" : b[2] + "-" + (b[1] - 1) + " AWAY", "ON THE CODE" };
        for (int z = 0; z < 4; z++) {
            float y = 892 + z * 52;
            boolean here = z == s.labZone && !s.labHidden;
            int ink = here ? INK : 0xffb7b1a5;
            if (here) diamond(62, y - 9, 7, BRASS);
            text("S" + z, 84, y, condSemi, 30, here ? BRASS : ink, Paint.Align.LEFT, 2, true);
            text(range[z], 124, y, condMed, 20, here ? INK : DIM, Paint.Align.LEFT, 2, false);
            for (int c3 = 0; c3 < 3; c3++) {
                int item = z * 3 + c3, v = s.labVals[item];
                String t = c3 == 0 ? v + "ms" : c3 == 1 ? v + "%" : "x" + v;
                labCell(colX[c3], y, t, item == s.labItem, ink);
            }
        }
        float y2 = 1110, y3 = 1166;
        text("GAP", 84, y2, condMed, 22, DIM, Paint.Align.LEFT, 3, false);
        labCell(260, y2, s.labVals[uos.silentdial.core.VibTuning.LAB_GAP] + "ms", s.labItem == uos.silentdial.core.VibTuning.LAB_GAP, INK);
        text("TICK SOUND", 400, y2, condMed, 22, DIM, Paint.Align.LEFT, 3, false);
        labCell(640, y2, s.labVals[uos.silentdial.core.VibTuning.LAB_SOUND] + "%", s.labItem == uos.silentdial.core.VibTuning.LAB_SOUND, INK);
        // 빨리 돌리면 거리를 숨김: 이 속도(칸/초)보다 빠르면 S0 틱만, 느려진 뒤 SETTLE ms가 지나야 돌아옴
        text("FAST >", 84, y3, condMed, 22, DIM, Paint.Align.LEFT, 3, false);
        labCell(260, y3, s.labVals[uos.silentdial.core.VibTuning.LAB_FAST] + "/s", s.labItem == uos.silentdial.core.VibTuning.LAB_FAST, INK);
        text("SETTLE", 400, y3, condMed, 22, DIM, Paint.Align.LEFT, 3, false);
        labCell(640, y3, s.labVals[uos.silentdial.core.VibTuning.LAB_SETTLE] + "ms", s.labItem == uos.silentdial.core.VibTuning.LAB_SETTLE, INK);
        footer(1236, "updown", "SELECT", "left", "LESS", "right", "MORE", "center", "SET DIGIT");
    }

    private void labCell(float cx, float y, String t, boolean selected, int ink) {
        if (selected) {
            cardBox.set(cx - 62, y - 34, cx + 62, y + 12);
            fill.setColor(0xffd4a85a);
            c.drawRoundRect(cardBox, 10, 10, fill);
            text(t, cx, y, condSemi, 30, 0xff15130f, Paint.Align.CENTER, 1, false);
        } else text(t, cx, y, condSemi, 30, ink, Paint.Align.CENTER, 1, true);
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
                if (s.mainSafe && s.safeStage != null && s.safeStage != uos.silentdial.core.Types.SafeStage.DIAL) { drawMainSafe(s, y); break; }
                if (s.mainSafe) stageStrip(s);
                footer(y, "down", "STEP AWAY");
                break;
            }
            case OPENING:
                if (s.mainSafe) {   // 메인 금고의 긴 열림 연출: 장부가 보일 때 제목, 경보가 울리면 붉은 글
                    int beat = openBeat(s);
                    if ((beat & 3) == 1) text("The Ledger", 400, 250, serif, 60, INK, Paint.Align.CENTER, 1, true);
                    else if ((beat & 3) == 2) text("ALARM", 400, 250, condSemi, 44, RED, Paint.Align.CENTER, 18, true);
                    if ((beat & 4) != 0 && (beat & 3) != 2) footer(s.presentation ? 1150 : 1240, "center", "SKIP");
                    break;
                }
                text(s.lockIndex == 0 ? "A tool roll inside" : s.lockIndex == 1 ? "The door unlocks" : "The Ledger",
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
        if (s.versus) drawVersusHud(s);
        pauseMark(s);
    }

    // ---- 메인 금고 4단계 (docs/upgrade.md): 단계 이름과 조작 안내. 매 프레임 바뀌는 게이지는 Safe3DHud가 같은 자리에 사각형으로 ----

    private static final String[] STAGE_NAME = { "DRILL", "BLOW", "PICK", "DIAL" };

    /** 메인 금고 열림의 박자: 아래 2비트 = 0 빗장·휠·문, 1 장부, 2 경보. bit2 = 건너뛸 수 있음 (1.5초 뒤). */
    private static int openBeat(RenderSnapshot s) {
        int b = s.openingMs >= uos.silentdial.core.GameConfig.MAIN_OPEN_ALARM_MS ? 2 : s.openingMs >= uos.silentdial.core.GameConfig.MAIN_OPEN_LEDGER_MS ? 1 : 0;
        return b | (s.openingMs >= 1500 ? 4 : 0);
    }

    /** 위쪽 가운데: 네 단계 가운데 지금 단계. */
    private void stageStrip(RenderSnapshot s) {
        float y = (s.presentation ? 150 : 0) + 162;
        int cur = s.safeStage.ordinal();
        for (int i = 0; i < STAGE_NAME.length; i++) {
            float x = 400 + (i - 1.5f) * 112;
            text(STAGE_NAME[i], x, y, condSemi, 20, i == cur ? BRASS : i < cur ? 0xaad4a85a : 0xaa9a968e, Paint.Align.CENTER, 5, true);
            if (i > 0) diamond(x - 56, y - 7, 3, i <= cur ? 0x99d4a85a : 0x558e8a82);
        }
    }

    /** DRILL · BLOW · PICK 단계의 글 (DIAL은 기존 금고 화면 그대로). footY = 아래 버튼 안내 줄. */
    private void drawMainSafe(RenderSnapshot s, float footY) {
        stageStrip(s);
        float oy = s.presentation ? 150 : 0;
        switch (s.safeStage) {
            case DRILL: {
                float gy = Safe3DHud.DEPTH_Y + oy + 15;
                text("DEPTH", Safe3DHud.DEPTH_X - 18, gy, condSemi, 20, 0xffb7b1a5, Paint.Align.RIGHT, 4, true);
                text("THROUGH", Safe3DHud.DEPTH_X + Safe3DHud.DEPTH_W + 18, gy, condSemi, 20, 0xffe08a70, Paint.Align.LEFT, 4, true);
                float px = Safe3DHud.PRESS_X + Safe3DHud.PRESS_W / 2;
                text("PRESSURE", px + 6, Safe3DHud.PRESS_Y - 20, condSemi, 20, 0xffb7b1a5, Paint.Align.CENTER, 4, true);
                text("HEAT", Safe3DHud.HEAT_X + Safe3DHud.HEAT_W / 2, Safe3DHud.HEAT_Y - 20, condSemi, 20, 0xffb7b1a5, Paint.Align.CENTER, 4, true);
                if (s.drillOn) {   // 지금 날이 어떤지 한 마디 (강도 구간과 같은 정보)
                    String band = s.drillBand < 0 ? "TOO SOFT" : s.drillBand > 0 ? "TOO HARD" : "BITING";
                    text(band, px + 6, Safe3DHud.PRESS_Y + Safe3DHud.PRESS_H + 36, condSemi, 22,
                            s.drillBand < 0 ? 0xffb7b1a5 : s.drillBand > 0 ? RED : 0xff7fe09a, Paint.Align.CENTER, 3, true);
                }
                if (s.drillLocked) text("OVERHEATED · WAIT", Safe3DHud.HEAT_X + Safe3DHud.HEAT_W / 2 - 40, Safe3DHud.HEAT_Y + Safe3DHud.HEAT_H + 40,
                        condSemi, 22, RED, Paint.Align.CENTER, 4, true);
                if (s.glassBreaks > 0) text("GLASS BROKEN", 400, Safe3DHud.DEPTH_Y + oy + 62, condSemi, 22, RED, Paint.Align.CENTER, 8, true);
                footer(footY, "center", s.kernelButtons ? "HOLD: DRILL" : "DRILL ON / OFF", "dial", "PRESSURE", "down", "STEP AWAY");
                break;
            }
            case BLOW:
                text(s.breathWaitMs > 0 ? "BREATH " + (s.breathWaitMs + 999) / 1000 + "s" : "BREATHE ON THE HOLE", 400, Safe3DHud.WAIT_Y - 16,
                        condSemi, 24, BRASS, Paint.Align.CENTER, 6, true);
                footer(footY, "left", "+", "right", "SWEEP DUST", "down", "STEP AWAY");
                break;
            case PICK:
                text("WIRE " + Math.min(s.wireIndex + 1, Math.max(1, s.wireCount)) + " / " + s.wireCount, 400, Safe3DHud.DEPTH_Y + oy - 6,
                        condSemi, 24, BRASS, Paint.Align.CENTER, 6, true);
                // 단서 안내: 이 단계는 진동이 아니라 소리 높이·스텝모터·막대 (12/09)
                text("HIGHER TING  ·  MORE MOTOR TURN  =  CLOSER", 400, Safe3DHud.DEPTH_Y + oy + 70, condSemi, 20, 0xffb7b1a5, Paint.Align.CENTER, 4, true);
                float by = Safe3DHud.BAR_Y + Safe3DHud.BAR_H / 2 + 7;
                text("CLOSENESS", Safe3DHud.BAR_X + Safe3DHud.BAR_W / 2, Safe3DHud.BAR_Y - 16, condSemi, 20, 0xffb7b1a5, Paint.Align.CENTER, 5, true);
                if (Safe3DHud.pickPrompt(s)) text("PRESS CENTER TO PROBE", Safe3DHud.BAR_X + Safe3DHud.BAR_W / 2, by - 1, condSemi, 17, 0x99eae4d6, Paint.Align.CENTER, 4, false);
                if (s.wireIndex < s.wireCount && !s.relockOpen)
                    text("ANGLE", Safe3DHud.ANGLE_X - Safe3DHud.ANGLE_H * 0.62f - 22, Safe3DHud.ANGLE_Y + 9, condSemi, 26, BRASS, Paint.Align.RIGHT, 5, true);
                text("SET", Safe3DHud.BAR_X + Safe3DHud.BAR_W * Math.max(0f, Math.min(1f, s.pickSetTurn)), Safe3DHud.BAR_Y - 16, condSemi, 18, BRASS, Paint.Align.CENTER, 4, true);
                footer(footY, "dial", "WIRE ANGLE", "center", "PROBE", "down", "STEP AWAY");
                break;
            default:
                break;
        }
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
        else if (!noFooter) text(help.toUpperCase(), 400, 1250 + o, cond, 22, DIM, Paint.Align.CENTER, 3, false);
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

    /**
     * 결과 화면: 머리(결과 한 줄) + 점수 판 + 랭킹 판 (새 기록이면 이니셜 입력, 아니면 순위표). 성공·잡힘·시간 초과가 같은 배치이고 색만 다르다.
     * 편지 본문은 엔딩 컷(Phase.ENDING)으로 옮겨 갔다. 배경: 맵 버전은 Stage가 엔딩의 마지막 그림을 어둡게 깔고,
     * 금고만 버전은 금고 장면 위에 뜨므로 여기서 어둡게 덮는다.
     */
    private void drawResult(RenderSnapshot s) {
        long pm = stage.phaseMs(now);
        boolean clear = s.outcome == Outcome.CLEAR;
        if (!Stage.handles(s)) screenDim = 0xc8 / 255f;   // 예전: c.drawColor(0xc8000000) (GL이 깜)
        String head = clear ? (s.map ? "You got out with the ledger" : "You kept the ledger safe")
                : s.outcome == Outcome.CAUGHT ? "Caught. The ledger is lost" : "Dawn. The wreckers are here";
        String tag = clear ? "CLEAR" : s.outcome == Outcome.CAUGHT ? "CAUGHT" : "OUT OF TIME";
        if (s.versus) {   // 관제실 대전: 누가 이겼는지 한 줄 (탈출 = 도둑, 잡힘·시간 초과 = 관제사)
            text(clear ? "THIEF WINS" : "HQ WINS", 400, 150, condSemi, 46, clear ? BRASS : RED, Paint.Align.CENTER, 14, true);
            text(tag, 400, 204, condSemi, 22, 0xffb7b1a5, Paint.Align.CENTER, 10, true);
        } else text(tag, 400, 202, condSemi, 24, clear ? BRASS : RED, Paint.Align.CENTER, 10, true);
        text(head, 400, 268, serif, 52, INK, Paint.Align.CENTER, 0, true);
        ornament(400, 306, 160);

        // 점수 판: 점수가 1.2초 동안 올라감, 아래에 난이도와 찾은 단서
        card(90, 344, 710, 606);
        float k = Math.min(1f, pm / 1200f);
        int shownScore = Math.round(s.score * (1 - (1 - k) * (1 - k) * (1 - k)));
        text(String.valueOf(shownScore), 400, 482, mono, 110, INK, Paint.Align.CENTER, 2, true);
        text("POINTS", 400, 524, condSemi, 22, BRASS, Paint.Align.CENTER, 10, false);
        text(resultDetail(s), 400, 574, condSemi, 21, 0xffb7b1a5, Paint.Align.CENTER, 5, false);

        // 랭킹 판. 발표 모드는 아래 터치 버튼(1170~) 위로 안내를 올린다
        card(90, 630, 710, 1112);
        float fy = s.presentation ? 1150 : 1200;
        drawLedgerCard(s, fy);
    }

    /**
     * 결과 화면 아래 판 (12/11 온라인 기록, web-server/PLAN.md §5.1): 탈출한 판이면 올릴지 묻고 → 화면 키보드로 이름 →
     * 보내는 중 → 순위 (또는 나중에 보냄·거절). 티켓을 못 받은 판은 오프라인 판. 그 밖에는 그 종류의 상위 5명.
     */
    private void drawLedgerCard(RenderSnapshot s, float fy) {
        String cat = s.recordCat != null ? s.recordCat : s.versus ? "VERSUS" : s.demo ? "DEMO" : s.difficulty == uos.silentdial.core.Types.Difficulty.HARD ? "HARD" : "EASY";
        Leaderboard.Table t = s.board != null ? s.board.table(cat) : null;
        String label = "THE LEDGER  ·  " + Leaderboard.label(cat);
        switch (s.post) {
            case GameEngine.POST_ASK:
                text(label, 400, 690, condSemi, 22, BRASS, Paint.Align.CENTER, 8, false);
                text("Post this run to the ledger?", 400, 790, serifIt, 42, INK, Paint.Align.CENTER, 0, true);
                text("Your name and score go up on", 400, 870, cond, 28, DIM, Paint.Align.CENTER, 0.5f, false);
                text("leaderboard.example.com", 400, 910, mono, 30, BRASS, Paint.Align.CENTER, 0, false);
                ornament(400, 1000, 120);
                footer(fy, "center", "YES", "left", "NO");
                return;
            case GameEngine.POST_NAMING:
                text(label, 400, 690, condSemi, 22, BRASS, Paint.Align.CENTER, 8, false);
                text("Type your name on the screen.", 400, 800, serifIt, 40, INK, Paint.Align.CENTER, 0, true);
                text("A-Z AND 0-9  ·  2 TO 10 LETTERS", 400, 870, condSemi, 22, DIM, Paint.Align.CENTER, 4, false);
                footer(fy, "left", "BACK");
                return;
            case GameEngine.POST_SENDING:
            case GameEngine.POST_QUEUED:
            case GameEngine.POST_REJECTED: {
                text(label, 400, 690, condSemi, 22, BRASS, Paint.Align.CENTER, 8, false);
                if (s.nickname != null) text(s.nickname, 400, 800, mono, 64, INK, Paint.Align.CENTER, 4, true);
                String l1 = s.post == GameEngine.POST_SENDING ? "Sending to the ledger…" : s.post == GameEngine.POST_QUEUED
                        ? "Saved on the board." : "The ledger did not take this run.";
                String l2 = s.post == GameEngine.POST_QUEUED ? "It goes up when the network is back." : s.post == GameEngine.POST_REJECTED ? "See the board log for why." : "";
                text(l1, 400, 890, serifIt, 38, INK, Paint.Align.CENTER, 0, true);
                if (!l2.isEmpty()) text(l2, 400, 940, cond, 28, DIM, Paint.Align.CENTER, 0.5f, false);
                footer(fy, "center", "TITLE");
                return;
            }
            case GameEngine.POST_SAVED: {
                text(s.postTotal > 0 ? "RANK " + s.postRank + " OF " + s.postTotal + "  ·  " + Leaderboard.label(cat) : label,
                        400, 690, condSemi, 24, BRASS, Paint.Align.CENTER, 8, false);
                drawBoardRows(t, 772, 76, 5, s.nickname, "On the ledger.");
                footer(fy, "center", "TITLE");
                return;
            }
            case GameEngine.POST_OFFLINE:
                text(label, 400, 690, condSemi, 22, BRASS, Paint.Align.CENTER, 8, false);
                text("OFFLINE RUN  ·  NOT RECORDED", 400, 800, condSemi, 30, RED, Paint.Align.CENTER, 5, false);
                text("No connection when the night began.", 400, 870, serifIt, 34, DIM, Paint.Align.CENTER, 0, true);
                footer(fy, "center", "TITLE");
                return;
            default:
                text("TOP FIVE  ·  " + Leaderboard.label(cat), 400, 690, condSemi, 22, BRASS, Paint.Align.CENTER, 8, false);
                drawBoardRows(t, 772, 76, 5, null, s.boardFresh || t != null ? "No records yet." : "Offline: no ledger yet.");
                footer(fy, "center", "TITLE");
        }
    }

    /** 점수 아래 한 줄: 난이도 · 찾은 단서 (맵 버전) 또는 SAFES ONLY. */
    private static String resultDetail(RenderSnapshot s) {
        String lv = s.demo ? "DEMO" : s.versus ? "VERSUS" : s.difficulty != null ? GameEngine.levelName(s.difficulty) : "";
        String more = !s.map ? "SAFES ONLY" : s.hintsTotal > 0 ? "CLUES " + s.hintsUsed + " / " + s.hintsTotal : "";
        return lv.isEmpty() || more.isEmpty() ? lv + more : lv + "  ·  " + more;
    }

    private final RectF cardBox = new RectF();

    /** 결과 화면의 판: 어두운 반투명 바탕 + 가는 금색 테두리. */
    private void card(float l, float t, float r, float b) {
        cardBox.set(l, t, r, b);
        fill.setColor(0xb00c0d10);
        c.drawRoundRect(cardBox, 20, 20, fill);
        stroke.setStrokeWidth(1.5f); stroke.setColor(0x50d4a85a);
        c.drawRoundRect(cardBox, 20, 20, stroke);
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
        if (noFooter) return;
        keys(y, 0xffb7b1a5, pairs);
    }

    /** 버튼 모양 + 설명 쌍들을 가운데 맞춰 한 줄로 (아래쪽 안내 줄, HOW TO PLAY의 버튼 줄). */
    private void keys(float y, int color, String... pairs) {
        tp.setTypeface(condMed); tp.setTextSize(24);
        float total = 0;
        for (int i = 0; i < pairs.length; i += 2) total += capW(pairs[i]) + 10 + label(pairs[i + 1]) + (i + 2 < pairs.length ? 34 : 0);
        float x = 400 - total / 2;
        for (int i = 0; i < pairs.length; i += 2) {
            float w = capW(pairs[i]);
            keycap(x + w / 2, y - 8, pairs[i]);
            x += w + 10;
            text(pairs[i + 1], x, y, condMed, 24, color, Paint.Align.LEFT, 3, false);
            x += label(pairs[i + 1]) + 34;
        }
    }

    private float label(String t) {
        tp.setTypeface(condMed); tp.setTextSize(24);
        float w = 0;
        for (int i = 0; i < t.length(); i++) w += tp.measureText(t, i, i + 1);
        return w + 3 * (t.length() - 1);
    }

    private static float capW(String k) { return k.equals("updown") || k.equals("arrows") ? 50 : k.equals("light") || k.equals("breath") ? 36 : 30; }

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
            case "arrows": {   // 네 방향 (작은 삼각형 넷)
                c.save(); c.translate(cx, cy); c.scale(0.7f, 0.7f);
                tri(0, -10, 0); tri(0, 10, 180); tri(-17, 0, 270); tri(17, 0, 90);
                c.restore();
                break;
            }
            case "light":   // 빛 센서: 동그라미 + 빛살
                c.drawCircle(cx, cy, 4, fill);
                stroke.setColor(0xffd9d3c6);
                for (int a = 0; a < 8; a++) {
                    double r = a * Math.PI / 4;
                    c.drawLine(cx + 7 * (float) Math.cos(r), cy + 7 * (float) Math.sin(r), cx + 11 * (float) Math.cos(r), cy + 11 * (float) Math.sin(r), stroke);
                }
                break;
            case "breath":   // 입김: 물결 세 줄
                stroke.setColor(0xffd9d3c6);
                for (int a = -1; a <= 1; a++) {
                    path.reset();
                    float yy = cy + a * 7;
                    path.moveTo(cx - 11, yy); path.quadTo(cx - 5.5f, yy - 4, cx, yy); path.quadTo(cx + 5.5f, yy + 4, cx + 11, yy);
                    c.drawPath(path, stroke);
                }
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

    /**
     * 그린 것의 세로 범위를 모으는 Canvas (글자 층이 바뀐 줄만 올리려고). Overlay가 쓰는 그리기만 받아 지금 행렬로 옮긴 사각형을 합친다.
     * 그림자·안티에일리어싱이 번지는 만큼 넉넉히 (글자는 크기의 1/4 + 8px). 새 그리기를 쓰게 되면 여기에도 넣을 것 (안 넣으면 그 줄이 안 올라감).
     */
    static final class BandCanvas extends Canvas {
        float top, bottom;
        boolean untracked;
        private final android.graphics.Matrix m = new android.graphics.Matrix();
        private final RectF r = new RectF();
        private final Paint.FontMetrics fm = new Paint.FontMetrics();

        BandCanvas(Bitmap b) { super(b); }

        void resetBand() { top = Float.MAX_VALUE; bottom = -Float.MAX_VALUE; }

        private void add(float l, float t, float rr, float b, float pad) {
            if (untracked) return;
            r.set(l - pad, t - pad, rr + pad, b + pad);
            getMatrix(m);
            m.mapRect(r);
            if (r.top < top) top = r.top;
            if (r.bottom > bottom) bottom = r.bottom;
        }

        private float pad(Paint p) { return p == null ? 2 : p.getStrokeWidth() + 4; }

        private void text(float x, float y, Paint p) {
            p.getFontMetrics(fm);
            float ts = p.getTextSize();
            add(x, y + fm.top, x, y + fm.bottom, ts * 0.25f + 8);
        }

        @Override public void drawColor(int color) { add(-1e5f, -1e5f, 1e5f, 1e5f, 0); super.drawColor(color); }
        @Override public void drawColor(int color, PorterDuff.Mode mode) { add(-1e5f, -1e5f, 1e5f, 1e5f, 0); super.drawColor(color, mode); }
        @Override public void drawBitmap(Bitmap b, float left, float t, Paint p) { add(left, t, left + b.getWidth(), t + b.getHeight(), 2); super.drawBitmap(b, left, t, p); }
        @Override public void drawRect(float l, float t, float rr, float b, Paint p) { add(l, t, rr, b, pad(p)); super.drawRect(l, t, rr, b, p); }
        @Override public void drawRect(RectF rect, Paint p) { add(rect.left, rect.top, rect.right, rect.bottom, pad(p)); super.drawRect(rect, p); }
        @Override public void drawRect(android.graphics.Rect rect, Paint p) { add(rect.left, rect.top, rect.right, rect.bottom, pad(p)); super.drawRect(rect, p); }
        @Override public void drawRoundRect(RectF rect, float rx, float ry, Paint p) { add(rect.left, rect.top, rect.right, rect.bottom, pad(p)); super.drawRoundRect(rect, rx, ry, p); }
        @Override public void drawOval(RectF oval, Paint p) { add(oval.left, oval.top, oval.right, oval.bottom, pad(p)); super.drawOval(oval, p); }
        @Override public void drawCircle(float cx, float cy, float rad, Paint p) { add(cx - rad, cy - rad, cx + rad, cy + rad, pad(p)); super.drawCircle(cx, cy, rad, p); }
        @Override public void drawLine(float x0, float y0, float x1, float y1, Paint p) { add(Math.min(x0, x1), Math.min(y0, y1), Math.max(x0, x1), Math.max(y0, y1), pad(p)); super.drawLine(x0, y0, x1, y1, p); }
        @Override public void drawPath(Path path, Paint p) { path.computeBounds(r, true); add(r.left, r.top, r.right, r.bottom, pad(p)); super.drawPath(path, p); }
        @Override public void drawText(String t, float x, float y, Paint p) { text(x, y, p); super.drawText(t, x, y, p); }
        @Override public void drawText(String t, int start, int end, float x, float y, Paint p) { text(x, y, p); super.drawText(t, start, end, x, y, p); }
        @Override public void drawText(CharSequence t, int start, int end, float x, float y, Paint p) { text(x, y, p); super.drawText(t, start, end, x, y, p); }
        @Override public void drawText(char[] t, int index, int count, float x, float y, Paint p) { text(x, y, p); super.drawText(t, index, count, x, y, p); }
    }
}
