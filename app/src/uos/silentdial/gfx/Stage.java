package uos.silentdial.gfx;

import android.graphics.Bitmap;

import uos.silentdial.core.IntroScript;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Outcome;
import uos.silentdial.core.Types.Phase;

/**
 * 메뉴·인트로 배경과 화면 전환 연출 (GL·Canvas 공통, Painter로 그림).
 * <ul>
 * <li>타이틀·메뉴: 키아트를 아주 천천히 줌·흔들기 + 떠다니는 먼지 + 비네트. 하위 메뉴는 어둡게 깔음</li>
 * <li>인트로 (IntroScript): 샷마다 천천히 줌·패닝, 샷 사이 겹쳐 바꾸기, 위아래 검은 띠, 아래 자막 그늘, 위쪽 진행 막대</li>
 * <li>전환: 화면(phase·mode)이 바뀌면 글자 층이 아래에서 살짝 떠오르며 나타남. 인트로·준비·결과로 들어갈 때는 검정에서 밝아짐</li>
 * <li>효과: 잡히면 경비원 손전등에 눈이 부시듯 푸른 흰빛으로 번쩍, 금고가 열리면 금빛으로 번쩍, 탈출 성공은 따뜻한 빛이 천천히 걷힘</li>
 * </ul>
 * 시간은 렌더 쪽 시계로 잰다 (스냅샷은 엔진 틱마다만 바뀌어서 그대로 쓰면 끊겨 보임).
 * 인트로 영상(Movie, GL만)이 있으면 그 영상을 컷신 틀(띠·그늘·자막) 안에 틀고, 없거나 실패하면 정지 그림으로 한다.
 */
final class Stage {
    /** 인트로 영상 재생 (GL 렌더러가 넣음). 모두 렌더 스레드에서 부른다. */
    interface Movie {
        void play(String asset, long startMs);
        void seek(long ms);
        void stop();
        long positionMs();      // 재생 전이면 -1
        boolean ready();        // 그릴 프레임이 있음
        boolean failed();
        void draw(float alpha); // 화면에 꽉 차게
    }

    private Movie movie;

    void setMovie(Movie m) { movie = m; }

    /** GL 문맥을 새로 만든 뒤: 다음 track에서 지금 화면을 처음 들어온 것처럼 다룸 (인트로면 영상을 다시 틂). */
    void restart() { phase = null; shot = -1; }
    static final int SHOT_FADE_MS = 700, UI_IN_MS = 380, BAR_PX = 72;

    private final Bitmap vignette = Art.vignette(), scrim = Art.scrim(), dot = Art.blob();
    private Bitmap fallbackBg;   // ui_title_bg가 없을 때
    private int preloaded;       // 미리 올린 인트로 샷 수
    private boolean release;     // 인트로가 끝남 → 샷 그림을 내릴 차례
    private Phase phase;
    private Mode mode;
    private int shot = -1, prevShot = -1;
    private boolean map;
    private long phaseAt, uiAt, shotAt, prevShotAt, flashAt = -1, bloomAt = -100000;
    private int flashArgb, flashMs = 700;
    private Phase fromPhase;

    /** 매 프레임 처음에 부름: 화면·샷이 바뀐 때를 잰다. */
    void track(RenderSnapshot s, long now) {
        if (s.phase != phase) {
            if (phase == Phase.INTRO) { release = true; if (movie != null) movie.stop(); }
            if (s.phase == Phase.INTRO && movie != null && !movie.failed()) movie.play(IntroScript.VIDEO, IntroScript.of(s.map)[Math.max(0, s.introShot)].startMs);
            fromPhase = phase;
            phase = s.phase; phaseAt = now; uiAt = now;
            if (s.phase == Phase.RESULT && s.outcome == Outcome.CAUGHT) flash(now, 0xf0dcecff, 900);
            if (s.phase == Phase.RESULT && s.outcome == Outcome.CLEAR) { flash(now, 0xf0ffe9c4, 1700); bloomAt = now; }
        }
        if (s.mode != mode) {
            Mode before = mode;
            mode = s.mode;
            if (s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE) {
                uiAt = now;
                if (s.mode == Mode.OPENING && before != null) flash(now, 0x90ffd890, 700);
            }
        }
        map = s.map;
        int sh = s.phase == Phase.INTRO ? s.introShot : -1;
        if (sh != shot) {
            if (sh >= 0 && shot >= 0) { prevShot = shot; prevShotAt = shotAt; } else prevShot = -1;
            shot = sh; shotAt = now;
            // CENTER로 넘긴 경우 영상도 그 장면으로 (저절로 넘어간 경우는 이미 거기쯤이라 그대로)
            if (sh >= 0 && movie != null && !movie.failed()) {
                long want = IntroScript.of(s.map)[sh].startMs, pos = movie.positionMs();
                if (pos >= 0 && Math.abs(pos - want) > 700) movie.seek(want);
            }
        }
    }

    private void flash(long now, int argb, int ms) { flashAt = now; flashArgb = argb; flashMs = ms; }

    long phaseMs(long now) { return now - phaseAt; }
    long shotMs(long now) { return now - shotAt; }

    /** 글자 층 나타나기 0..1 (부드럽게 끝남). */
    float uiIn(long now) {
        float t = Math.min(1f, (now - uiAt) / (float) UI_IN_MS);
        return 1 - (1 - t) * (1 - t) * (1 - t);
    }

    /** 글자 층 불투명도와 아래로 밀린 정도(px). */
    float uiAlpha(long now) { return 0.15f + 0.85f * uiIn(now); }
    float uiDy(long now) { return (1 - uiIn(now)) * 26; }

    /** 메뉴·인트로 화면이면 true (배경을 Stage가 그림). */
    static boolean handles(RenderSnapshot s) {
        switch (s.phase) {
            case BOOT: case TITLE: case HOW_TO: case RANKING: case DIFFICULTY: case INTRO: return true;
            default: return false;
        }
    }

    void drawBackground(Painter p, RenderSnapshot s, long now) {
        p.setDim(0, 0);
        p.setFlat(false, 0);
        p.rect(0, 0, 800, 1280, 0xff000000);
        if (s.phase == Phase.INTRO) { drawIntro(p, s, now); return; }
        // 키아트: 40초에 한 번 숨 쉬듯 줌, 아주 조금 옆으로
        double t = now / 1000.0;
        float z = 1.035f + 0.035f * (float) Math.sin(t * 2 * Math.PI / 40);
        float cx = 0.5f + 0.012f * (float) Math.sin(t * 2 * Math.PI / 57), cy = 0.5f + 0.008f * (float) Math.cos(t * 2 * Math.PI / 47);
        if (p.has("ui_title_bg")) cover(p, "ui_title_bg", cx, cy, z, 0xffffffff);
        else {
            if (fallbackBg == null) fallbackBg = Art.menuBg();
            p.bitmap("menu_bg", 1, fallbackBg, 400, 640, 800, 1280, 0, 1f);
        }
        dust(p, now, s.phase == Phase.TITLE || s.phase == Phase.BOOT ? 1f : 0.5f);
        if (s.phase != Phase.TITLE && s.phase != Phase.BOOT) p.rect(0, 0, 800, 1280, 0xcc050608);   // 하위 메뉴: 글자가 잘 읽히게
        p.bitmap("vignette", 1, vignette, 400, 640, 800, 1280, 0, 1f);
    }

    /** 난이도·인트로 화면에서 프레임마다 인트로 샷 하나씩 미리 불러 둠 (처음 볼 때 멈칫하지 않게). */
    void preload(Painter p, RenderSnapshot s) {
        if (release && s.phase != Phase.INTRO) {   // 게임 중에는 메모리에 두지 않음 (contract §5)
            release = false; preloaded = 0;
            for (boolean m : new boolean[] { true, false }) for (IntroScript.Shot sh : IntroScript.of(m)) if (sh.image.startsWith("ui_intro")) p.forget(sh.image);
        }
        if (s.phase != Phase.DIFFICULTY && s.phase != Phase.INTRO) return;
        IntroScript.Shot[] shots = IntroScript.of(s.map);
        if (preloaded >= shots.length) return;
        IntroScript.Shot sh = shots[preloaded++];
        if (!p.has(sh.image)) p.has(sh.fallback);
    }

    /** 글자 층 위에 그림: 검정에서 밝아지기, 번쩍임, 인트로 진행 막대. */
    void drawFront(Painter p, RenderSnapshot s, long now) {
        p.setDim(0, 0);
        if (s.phase == Phase.INTRO) introBars(p, s, now);
        long pm = now - phaseAt;
        int fadeMs = s.phase == Phase.INTRO && fromPhase != Phase.INTRO ? 900
                : s.phase == Phase.READY ? 700
                : s.phase == Phase.RESULT ? (s.outcome == Outcome.TIMEOUT ? 900 : 0)   // 잡힘·탈출은 검정 대신 빛으로 (아래 번쩍임)
                : s.phase == Phase.TITLE && (fromPhase == null || fromPhase == Phase.BOOT || fromPhase == Phase.RESULT) ? 900 : 0;
        if (fadeMs > 0 && pm < fadeMs) {
            float a = 1 - pm / (float) fadeMs;
            p.rect(0, 0, 800, 1280, ((int) (a * a * 255) << 24));
        }
        if (flashAt >= 0) {
            long fm = now - flashAt;
            if (fm < flashMs) {
                float a = (1 - fm / (float) flashMs);
                p.rect(0, 0, 800, 1280, ((int) ((flashArgb >>> 24) * a * a) << 24) | (flashArgb & 0xffffff));
            } else flashAt = -1;
        }
        long bm = now - bloomAt;
        if (bm < 2600 && s.phase == Phase.RESULT) {   // 탈출 성공: 따뜻한 빛이 가운데에서 퍼지며 천천히 가라앉음
            float u = bm / 2600f, a = (1 - u) * (1 - u);
            p.glow(400, 520, 420 + 500 * u, 520 + 600 * u, ((int) (a * 150) << 24) | 0xffd9a0, true);
        }
    }

    // ------------------------------------------------------------------

    private void drawIntro(Painter p, RenderSnapshot s, long now) {
        IntroScript.Shot[] shots = IntroScript.of(s.map);
        if (shot < 0 || shot >= shots.length) return;
        long sm = now - shotAt;
        if (movie != null && !movie.failed()) syncMovie(shots[shot], sm, now);
        if (movie != null && !movie.failed() && movie.ready()) movie.draw(1f);
        else if (prevShot >= 0 && prevShot < shots.length && sm < SHOT_FADE_MS) {
            drawShot(p, shots[prevShot], now - prevShotAt, 0xffffffff);
            float a = sm / (float) SHOT_FADE_MS;
            drawShot(p, shots[shot], sm, ((int) (a * 255) << 24) | 0xffffff);
        } else drawShot(p, shots[shot], sm, 0xffffffff);
        // 자막 그늘 + 비네트 + 위아래 검은 띠
        p.bitmap("scrim", 1, scrim, 400, 1280 - BAR_PX - 230, 800, 460, 0, 1f);
        p.bitmap("vignette", 1, vignette, 400, 640, 800, 1280, 0, 0.85f);
        p.rect(0, 0, 800, BAR_PX, 0xff000000);
        p.rect(0, 1280 - BAR_PX, 800, BAR_PX, 0xff000000);
    }

    private long lastSeekAt = -1;

    /** 영상이 장면 시계(자막)와 0.6초 넘게 어긋나면 맞춤 (재생 준비가 늦거나 기기가 느릴 때). 1.5초에 한 번까지만. */
    private void syncMovie(IntroScript.Shot sh, long shotMs, long now) {
        long pos = movie.positionMs();
        if (pos < 0 || lastSeekAt >= 0 && now - lastSeekAt < 1500) return;
        long want = sh.startMs + shotMs;
        if (Math.abs(pos - want) > 600) { movie.seek(want); lastSeekAt = now; }
    }

    /** 샷 하나: 처음 → 끝으로 천천히 (샷 길이의 1.15배에 걸쳐, 시작·끝이 부드럽게). */
    private void drawShot(Painter p, IntroScript.Shot sh, long ms, int argb) {
        float u = Math.min(1f, ms / (sh.durMs * 1.15f));
        float e = 0.5f - 0.5f * (float) Math.cos(Math.PI * u);
        float cx = lerp(sh.from[0], sh.to[0], e), cy = lerp(sh.from[1], sh.to[1], e), z = lerp(sh.from[2], sh.to[2], e);
        String img = p.has(sh.image) ? sh.image : sh.fallback;
        cover(p, img, cx, cy, z, argb);
    }

    private void introBars(Painter p, RenderSnapshot s, long now) {
        int n = IntroScript.of(s.map).length;
        float gap = 10, w = (560 - gap * (n - 1)) / n, x0 = 120, y = BAR_PX / 2f - 2;
        IntroScript.Shot[] shots = IntroScript.of(s.map);
        float f = shot >= 0 && shot < n ? Math.min(1f, (now - shotAt) / (float) shots[shot].durMs) : 0;
        for (int i = 0; i < n; i++) {
            float x = x0 + i * (w + gap);
            p.rect(x, y, w, 4, 0x40ffffff);
            float fill = i < shot ? 1 : i == shot ? f : 0;
            if (fill > 0) p.rect(x, y, w * fill, 4, 0xe0d4a85a);
        }
    }

    /** 그림을 화면에 꽉 차게 (넘치는 쪽은 잘라냄), 가운데 (cx, cy)는 그림 기준 비율, z배 확대. */
    private static void cover(Painter p, String name, float cx, float cy, float z, int argb) {
        int iw = p.width(name), ih = p.height(name);
        if (iw <= 0 || ih <= 0) return;
        float base = Math.max(800f / iw, 1280f / ih) * Math.max(1f, z);
        float sw = 800 / base, sh = 1280 / base;
        float sx = clamp(cx * iw - sw / 2, 0, iw - sw), sy = clamp(cy * ih - sh / 2, 0, ih - sh);
        p.imageSrcF(name, sx, sy, sw, sh, 0, 0, 800, 1280, argb);
    }

    /** 손전등 빛에 떠다니는 먼지 28개 (위치는 시간으로 정해서 상태 없음). */
    private void dust(Painter p, long now, float strength) {
        double t = now / 1000.0;
        for (int i = 0; i < 28; i++) {
            double h1 = hash(i * 3 + 1), h2 = hash(i * 3 + 2), h3 = hash(i * 3 + 3);
            double speed = 6 + 14 * h2;                                   // px/초, 위로
            double y = 1280 - ((h1 * 1280 + t * speed) % 1400) + 60;
            double x = 120 + h3 * 560 + 18 * Math.sin(t * (0.3 + h1 * 0.4) + i);
            float tw = 0.5f + 0.5f * (float) Math.sin(t * (0.8 + h2) + i * 1.7);
            float a = strength * (0.05f + 0.22f * tw) * (float) Math.min(1, Math.min(y / 300, (1280 - y) / 300));
            float size = 3 + (float) (h2 * 7);
            if (a > 0.01f) p.bitmap("dot", 1, dot, (float) x, (float) y, size, size, 0, a);
        }
    }

    private static double hash(int n) { double v = Math.sin(n * 12.9898) * 43758.5453; return v - Math.floor(v); }
    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }
    private static float clamp(float v, float lo, float hi) { return hi < lo ? (lo + hi) / 2 : Math.max(lo, Math.min(hi, v)); }
}
