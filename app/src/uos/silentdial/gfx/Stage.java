package uos.silentdial.gfx;

import android.graphics.Bitmap;

import uos.silentdial.core.EndingScript;
import uos.silentdial.core.GameConfig;
import uos.silentdial.core.IntroScript;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Outcome;
import uos.silentdial.core.Types.Phase;

/**
 * 메뉴·컷신(인트로, 엔딩) 배경과 화면 전환 연출 (GL·Canvas 공통, Painter로 그림).
 * <ul>
 * <li>타이틀·메뉴: 키아트를 아주 천천히 줌·흔들기 + 떠다니는 먼지 + 비네트. 하위 메뉴는 어둡게 깔음</li>
 * <li>컷신 (인트로 = IntroScript, 엔딩 = EndingScript → 둘 다 Cut으로 감싸 같은 재생기로): 위아래 검은 띠, 아래 자막 그늘,
 *     위쪽 진행 막대, 장면마다 영상 또는 정지 그림의 줌·패닝. 자막·라벨은 Overlay가 같은 Cut을 읽어 그린다</li>
 * <li>엔딩 (Phase.ENDING): 영상 장면 + 인게임 편지 컷(EndingFx). 영상이 없거나 아직 안 나오면 정지 그림으로 시작하고,
 *     영상이 나오면 그 위로 겹쳐 넘어간다. 편지 컷을 드나들 때는 검정을 거친다. 끝나면 마지막 그림을 어둡게 깔고 결과 화면으로</li>
 * <li>전환: 화면(phase·mode)이 바뀌면 글자 층이 아래에서 살짝 떠오르며 나타남. 인트로·준비로 들어갈 때는 검정에서 밝아짐</li>
 * <li>효과: 판이 끝나는 순간(엔딩 컷의 시작, 엔딩이 없는 금고만 버전은 결과 화면) 잡히면 경비원 손전등에 눈이 부시듯 푸른 흰빛으로 번쩍,
 *     탈출 성공은 따뜻한 빛이 천천히 걷힘, 시간 초과는 검정에서 밝아짐. 금고가 열리면 금빛으로 번쩍</li>
 * </ul>
 * 시간은 렌더 쪽 시계로 잰다 (스냅샷은 엔진 틱마다만 바뀌어서 그대로 쓰면 끊겨 보임). 장면이 바뀐 순간에만 엔진의 장면 시계에 맞춘다.
 * <p>
 * 영상(Movie, GL만)은 재생기 하나를 인트로와 엔딩이 번갈아 쓴다. 인트로 영상은 난이도 화면에서 (DEMO는 타이틀에서 DEMO를 가리킬 때),
 * 엔딩 영상은 탈출하는 동안 (또는 시간이 거의 다 됐을 때) 미리 준비한다. 장면을 넘길 때는 덮개로 가린 뒤 탐색하고 새 프레임이 올라오면 걷는다
 * (stepCut). 덮개는 인트로 = 검정, 엔딩 = 그 장면의 정지 그림이다. 영상이 없거나 실패하면 정지 그림만으로 같은 순서를 보여 준다.
 */
final class Stage {
    /** 컷신 영상 재생 (GL 렌더러가 넣음). 모두 렌더 스레드에서 부른다. */
    interface Movie {
        void prepare(String asset);   // 미리 준비만, 재생은 play에서. 이미 같은 영상을 쥐고 있으면 그대로
        void play(String asset, long startMs);
        void seek(long ms);
        void pause();                 // 마지막 프레임을 남긴 채 멈춤 (draw는 계속 됨)
        void resume();
        void stop();
        long positionMs();            // 재생 전이면 -1
        boolean ready();              // 마지막 시작·탐색 뒤의 새 프레임이 올라와 있음
        void volume(float v);         // 영상 소리 0..1
        boolean failed(String asset); // 이 영상은 못 틂 (없음, 오류) → 정지 그림으로
        void draw(float alpha);       // 화면에 꽉 차게
    }

    /**
     * 글씨 판 하나 (엔딩 편지): 한 번만 올리고 그 일부를 잘라 그린다 → 타이핑하는 동안 텍스처를 다시 올리지 않음.
     * 렌더러가 넣는다 (GL = 텍스처 하나, Canvas = 비트맵 그대로).
     */
    interface Sheet {
        void load(Bitmap b, int version);   // version이 같으면 아무 일도 안 함
        /** 판의 (sx, sy, sw, sh) px 조각을 화면 (x, y, w, h)에. */
        void draw(float sx, float sy, float sw, float sh, float x, float y, float w, float h, float alpha);
    }

    /**
     * 컷신 장면 하나. IntroScript.Shot과 EndingScript.Shot을 같은 꼴로 감싼 것 (core는 그대로 두고 그리기 쪽에서 맞춤).
     * Stage(그림)와 Overlay(라벨·자막)가 같이 읽는다.
     */
    static final class Cut {
        final boolean video;          // 영상 장면. false = 인게임 컷 (편지: lines는 자막이 아니라 본문)
        final int startMs, durMs;     // 영상 안의 시작 시각, 장면 길이
        final int mood;               // EndingFx.MOOD_* (인트로는 MOOD_NONE)
        final String label, image, fallback;
        final String[] lines;
        final float[] from, to;

        Cut(IntroScript.Shot s) {
            video = true; startMs = s.startMs; durMs = s.durMs; mood = EndingFx.MOOD_NONE;
            label = s.label; lines = s.lines; image = s.image; fallback = s.fallback; from = s.from; to = s.to;
        }

        Cut(EndingScript.Shot s, int mood) {
            video = s.kind == EndingScript.Kind.VIDEO; startMs = s.startMs; durMs = s.durMs; this.mood = mood;
            label = s.label; lines = s.lines; image = s.image; fallback = s.fallback; from = s.from; to = s.to;
        }
    }

    private static Cut[] wrap(IntroScript.Shot[] shots) {
        Cut[] c = new Cut[shots.length];
        for (int i = 0; i < shots.length; i++) c[i] = new Cut(shots[i]);
        return c;
    }

    /** 장면 분위기: 잡힘·시간 초과는 결과대로, 성공은 차가운 새벽(탈출) → 첫 빛 → 편지 → 따뜻한 빛. */
    private static Cut[] wrap(EndingScript.Shot[] shots, Outcome o) {
        Cut[] c = new Cut[shots.length];
        boolean afterLetter = false;
        for (int i = 0; i < shots.length; i++) {
            boolean letter = shots[i].kind == EndingScript.Kind.LETTER;
            int mood = letter ? EndingFx.MOOD_LETTER : o == Outcome.CAUGHT ? EndingFx.MOOD_CAUGHT : o == Outcome.TIMEOUT ? EndingFx.MOOD_PALE
                    : afterLetter ? EndingFx.MOOD_GOLD : i == 0 ? EndingFx.MOOD_COLD : EndingFx.MOOD_FIRST_LIGHT;
            c[i] = new Cut(shots[i], mood);
            afterLetter |= letter;
        }
        return c;
    }

    private static final Cut[] INTRO_MAP = wrap(IntroScript.MAP), INTRO_SAFE = wrap(IntroScript.SAFE);
    private static final Cut[] END_CLEAR = wrap(EndingScript.CLEAR, Outcome.CLEAR), END_CAUGHT = wrap(EndingScript.CAUGHT, Outcome.CAUGHT),
            END_TIMEOUT = wrap(EndingScript.TIMEOUT, Outcome.TIMEOUT);

    private static Cut[] introCuts(boolean map) { return map ? INTRO_MAP : INTRO_SAFE; }

    /** EndingScript.of와 같은 순서. */
    private static Cut[] endCuts(Outcome o) { return o == Outcome.CLEAR ? END_CLEAR : o == Outcome.CAUGHT ? END_CAUGHT : END_TIMEOUT; }

    /** 이 스냅샷의 컷신 장면들 (인트로·엔딩이 아니면 null). */
    static Cut[] cutsOf(RenderSnapshot s) {
        return s.phase == Phase.INTRO ? introCuts(s.map) : s.phase == Phase.ENDING ? endCuts(s.outcome) : null;
    }

    /** 지금 장면 번호 (표 안으로 맞춤). */
    static int cutIndex(RenderSnapshot s) {
        Cut[] c = cutsOf(s);
        if (c == null) return -1;
        return Math.max(0, Math.min(c.length - 1, s.phase == Phase.ENDING ? s.endShot : s.introShot));
    }

    /** 엔진이 잰 "지금 장면이 시작된 뒤 지난 시간". 장면이 바뀐 순간 렌더 쪽 시계를 여기에 맞춘다. */
    private static long engineMs(RenderSnapshot s) {
        return s.phase == Phase.ENDING ? s.endShotMs : s.phase == Phase.INTRO ? s.introShotMs : 0;
    }

    private Movie movie;
    private Sheet sheet;
    private final EndingFx fx = new EndingFx();

    void setMovie(Movie m) { movie = m; }
    void setSheet(Sheet s) { sheet = s; }

    /** GL 문맥을 새로 만든 뒤: 다음 track에서 지금 화면을 처음 들어온 것처럼 다룸 (컷신이면 영상을 그 장면부터 다시 틂). */
    void restart() {
        phase = null; shot = -1; prevShot = -1; cuts = null; cut = CUT_NONE; stills = false; demoHover = false;
        held = null; played = false; resVideo = false; resFrom = null; endLoaded = 0; tailHeld = false; leadPending = false;
    }

    private boolean demoHover;   // 타이틀에서 SINGLE PLAY를 가리키는 중 (인트로 영상을 여기서 미리 준비)
    private boolean howLoaded;   // HOW TO PLAY 그림을 올려 둠 (화면을 나가면 내림)
    static final int SHOT_FADE_MS = 700, UI_IN_MS = 380, BAR_PX = 72;
    /** 엔딩: 편지 컷을 드나들 때 검정으로 잠겼다(OUT) 밝아지는(IN) 시간. */
    static final int DIP_OUT_MS = 300, DIP_IN_MS = 600;
    private static final int RESULT_FADE_MS = 700;        // 엔딩 → 결과 화면: 마지막 모습에서 어두운 배경으로 겹쳐 넘어감
    private static final float RESULT_DIM = 0.68f;        // 결과 화면 배경을 덮는 검정 (점수·랭킹 카드가 읽히게)
    private static final int END_PREPARE_MS = 8000;       // 남은 시간이 이보다 적으면 엔딩 영상을 미리 준비 (시간 초과 대비)
    private static final int TAIL_MS = 400;               // 영상이 이어지지 않는 장면의 끝에서 소리를 줄이는 시간
    private static final int TAIL_HOLD_MS = 150;          // 그런 장면의 끝에서 이만큼 앞에 영상을 멈춤 (한두 프레임 늦게 멈춰도 다음 장면이 안 나오게)
    private boolean tailHeld;                             // 엔딩: 그렇게 끝 프레임에서 멈춰 둠 (다음 영상 장면으로 갈 때 이어 틂)
    private boolean leadPending;                          // 성공 엔딩의 리드인 중: 영상은 준비만, 첫 장면은 리드인이 끝나면 시작
    private long leadEndAt = -100000;                     // 리드인이 끝난 시각 (첫 장면이 검정에서 밝아짐)

    private final Bitmap vignette = Art.vignette(), scrim = Art.scrim(), dot = Art.blob();
    private Bitmap fallbackBg;   // ui_title_bg가 없을 때
    private int preloaded;       // 미리 올린 인트로 샷 수
    private boolean release;     // 인트로가 끝남 → 샷 그림을 내릴 차례
    private boolean endRelease;  // 엔딩·결과가 끝남 → 엔딩 그림을 내릴 차례
    private int endLoaded;       // 엔딩: 미리 올린 장면 그림 (bit = 장면 번호)
    private Phase phase;
    private Mode mode;
    private Cut[] cuts;          // 지금 컷신의 장면들 (인트로·엔딩이 아니면 null)
    private int shot = -1, prevShot = -1;
    private long phaseAt, uiAt, shotAt, prevShotAt, flashAt = -1, bloomAt = -100000;
    private int flashArgb, flashMs = 700;
    private Phase fromPhase;

    // 영상
    private String held;         // 재생기에 쥐여 둔 영상 (없으면 null)
    private boolean played;      // 엔딩: 쥔 영상에 play를 이미 부름 (그 뒤로는 seek·resume으로)
    private float lastCover = 1, prevCover = 1;   // 엔딩: 지난 프레임의 덮개 / 장면이 바뀌던 때의 덮개 (앞 장면이 영상으로 보이던 중이었는지)

    // 결과 화면 배경 (엔딩에서 넘어옴)
    private boolean fromEnding;  // 결과 화면에 엔딩을 거쳐 들어옴
    private Cut resFrom;         // 엔딩이 마지막에 보이던 장면 (겹쳐 넘어가는 동안만)
    private long resFromAt, resShotAt;
    private float resCover;
    private boolean noHints;     // 엔딩 동안의 RenderSnapshot.endNoHints (결과 화면으로 겹쳐 넘어가는 동안에도 같은 편지를 그리려고)
    private long nowMs;          // 이번 프레임의 시각 (track에서 받음)
    private boolean resVideo;    // 그 장면이 영상으로 보이던 중 → 멈춘 화면 위로 겹쳐 넘어감

    /** 매 프레임 처음에 부름: 화면·샷이 바뀐 때를 잰다. */
    void track(RenderSnapshot s, long now) {
        nowMs = now;
        if (s.phase == Phase.ENDING) noHints = s.endNoHints;
        if (s.phase != phase) {
            Phase was = phase;
            if (was == Phase.INTRO) release = true;
            if (was == Phase.ENDING || was == Phase.RESULT) endRelease = true;
            if (s.phase == Phase.RESULT) enterResult(s, was, now);
            if (s.phase == Phase.INTRO || s.phase == Phase.ENDING) { cut = s.phase == Phase.ENDING ? CUT_PARK : CUT_NONE; stills = false; lastCover = 1; tailHeld = false; }
            leadPending = s.phase == Phase.ENDING && s.endLeadMs > 0;   // 영상이 없어도 첫 장면 시계·밝아짐은 리드인 뒤부터
            if (movie != null) movieFor(s, was, now);
            fromPhase = was;
            phase = s.phase; phaseAt = now; uiAt = now;
            // 판이 끝난 순간의 빛: 엔딩 컷이 있으면 그 시작에, 없으면(금고만 버전) 결과 화면에. 화면을 다시 만든 직후(was == null)에는 안 함
            boolean over = was != null && (s.phase == Phase.ENDING || s.phase == Phase.RESULT && was != Phase.ENDING);
            if (over && s.outcome == Outcome.CAUGHT) flash(now, 0xf0dcecff, 900);
            if (over && s.outcome == Outcome.CLEAR && !(s.phase == Phase.ENDING && s.endLeadMs > 0)) { flash(now, 0xf0ffe9c4, 1700); bloomAt = now; }
        }
        // 성공 엔딩의 리드인이 끝남: 첫 장면(OUT)의 시계를 0으로, 영상은 처음부터 틀고, 검정에서 밝아짐
        if (leadPending && (s.phase != Phase.ENDING || s.endLeadMs <= 0)) {
            leadPending = false;
            if (s.phase == Phase.ENDING) {
                leadEndAt = now; shotAt = now;
                if (movie != null) startEndingMovie(s, now);
            }
        }
        // 타이틀에서 SINGLE PLAY를 가리키면 인트로 영상을 미리 준비하고 (그 안의 DEMO·NORMAL·HIGH 모두 인트로로 감), 다른 항목으로 옮기면 내려놓는다
        boolean hover = s.phase == Phase.TITLE && s.titleMenu != null && s.menuIndex >= 0 && s.menuIndex < s.titleMenu.length
                && "SINGLE PLAY".equals(s.titleMenu[s.menuIndex]);
        if (hover != demoHover) {
            demoHover = hover;
            if (movie != null && !movie.failed(IntroScript.VIDEO)) {
                if (hover) hold(IntroScript.VIDEO);
                else if (s.phase == Phase.TITLE) drop();
            }
        }
        // 엔딩 영상: 탈출하는 동안, 또는 시간이 거의 다 됐을 때 미리 준비해 둔다 (엔딩에 들어가자마자 틀 수 있게). 준비만 하고 틀지는 않음
        if (movie != null && held == null && s.map && GameConfig.ENDING_ENABLED
                && (s.phase == Phase.ESCAPE || s.phase == Phase.PLAYING && s.timeLeftMs > 0 && s.timeLeftMs < END_PREPARE_MS)
                && !movie.failed(EndingScript.VIDEO)) hold(EndingScript.VIDEO);
        // 결과 화면으로 다 넘어갔으면 멈춰 둔 엔딩 영상을 내려놓는다
        if (resVideo && (s.phase != Phase.RESULT || now - phaseAt >= RESULT_FADE_MS)) { resVideo = false; resFrom = null; drop(); }
        if (s.mode != mode) {
            Mode before = mode;
            mode = s.mode;
            if (s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE) {
                uiAt = now;
                if (s.mode == Mode.OPENING && before != null) flash(now, 0x90ffd890, 700);
            }
        }
        Cut[] cs = cutsOf(s);
        int sh = cutIndex(s);
        if (cs != cuts || sh != shot) {
            boolean next = cs != null && cs == cuts && shot >= 0;   // 같은 컷신 안에서 장면이 바뀜
            if (next) { prevShot = shot; prevShotAt = shotAt; prevCover = lastCover; } else prevShot = -1;
            cuts = cs; shot = sh;
            // 엔진의 장면 시계에 맞춤: 보통은 0에 가깝고, 화면을 다시 만든 뒤(restart)에는 장면 중간에서 이어짐
            shotAt = now - (cs == null ? 0 : Math.max(0, Math.min(engineMs(s), cs[sh].durMs)));
            if (next && s.phase == Phase.ENDING && s.outcome == Outcome.CLEAR && sh == EndingScript.CLEAR_STING_SHOT) bloomAt = now;   // DAWN: 안도의 따뜻한 빛
            if (next && movie != null) {
                if (s.phase == Phase.ENDING) endShotChanged(cs[sh], now);
                else if (!movie.failed(IntroScript.VIDEO)) {
                    // CENTER로 넘긴 경우 영상도 그 장면으로 (저절로 넘어간 경우는 이미 거기쯤이라 그대로).
                    // 바로 탐색하지 않고 검게 가린 뒤에 한다 (startCut) → 앞 장면 끝이 다시 비치지 않음
                    long want = cs[sh].startMs, pos = movie.positionMs();
                    if (pos < 0 || Math.abs(pos - want) > 700) startCut(now);
                }
            }
        }
    }

    /** 화면이 바뀔 때의 영상 처리 (movie가 있을 때만). */
    private void movieFor(RenderSnapshot s, Phase was, long now) {
        // 쥐고 있을 까닭이 없어진 엔딩 영상은 내려놓는다 (게임으로 돌아감, 타이틀로 나감). 결과 화면으로 겹쳐 넘어가는 동안은 멈춘 화면을 쓰므로 둠
        if (EndingScript.VIDEO.equals(held) && s.phase != Phase.ENDING && s.phase != Phase.ESCAPE && s.phase != Phase.PLAYING
                && s.phase != Phase.PAUSED && !(s.phase == Phase.RESULT && resVideo)) drop();
        // 난이도 화면에서 인트로 영상을 미리 준비해 두고, 인트로에 들어오면 바로 틀되 첫 프레임이 올 때까지 검게 가려 둔다
        if ((was == Phase.INTRO || was == Phase.DIFFICULTY) && s.phase != Phase.INTRO) drop();
        if (s.phase == Phase.DIFFICULTY && !movie.failed(IntroScript.VIDEO)) hold(IntroScript.VIDEO);
        if (s.phase == Phase.INTRO && !movie.failed(IntroScript.VIDEO)) {
            held = IntroScript.VIDEO;
            movie.play(IntroScript.VIDEO, introCuts(s.map)[cutIndex(s)].startMs + lateMs(s));
            cut = CUT_WAIT; cutAt = now; cutWaitMs = FIRST_WAIT_MS; lastSeekAt = now;
        }
        // 엔딩: 첫 장면이 영상이면 바로 틀고 (미리 준비해 뒀으면 곧, 아니면 준비되는 대로), 프레임이 올라올 때까지는 정지 그림이 덮개.
        // 성공 엔딩은 리드인 동안 준비만 하고 (시작 위치 0 그대로) 리드인이 끝나면 튼다 (track)
        if (s.phase == Phase.ENDING && s.endLeadMs > 0) {
            leadPending = true;
            if (!movie.failed(EndingScript.VIDEO)) hold(EndingScript.VIDEO);
        } else startEndingMovie(s, now);
    }

    /** 엔딩 영상을 지금 장면에서 튼다 (movie가 있을 때만). */
    private void startEndingMovie(RenderSnapshot s, long now) {
        if (s.phase == Phase.ENDING && !movie.failed(EndingScript.VIDEO)) {
            Cut c = endCuts(s.outcome)[cutIndex(s)];
            held = EndingScript.VIDEO;
            played = c.video;
            if (c.video) {
                movie.volume(0);   // 덮개가 걷히며 커짐 (정지 그림 뒤에서 소리만 먼저 나지 않게)
                movie.play(EndingScript.VIDEO, c.startMs + lateMs(s));
                cut = CUT_WAIT; cutAt = now; cutWaitMs = FIRST_WAIT_MS; lastSeekAt = now; resought = false;
            } else movie.prepare(EndingScript.VIDEO);
        }
    }

    /** 장면 중간에서 들어온 경우(화면을 다시 만든 뒤)에만 그만큼 뒤에서 튼다. 막 시작한 장면은 0 (괜한 탐색을 하지 않게). */
    private static long lateMs(RenderSnapshot s) { long ms = engineMs(s); return ms > 300 ? ms : 0; }

    private void hold(String asset) { movie.prepare(asset); held = asset; }
    private void drop() { movie.stop(); held = null; played = false; }
    private boolean movieOk(String asset) { return movie != null && !movie.failed(asset); }

    /** 엔딩 안에서 장면이 바뀜 (movie가 있을 때만): 편지 컷이면 영상을 멈춰 두고, 영상 장면이면 그 자리로 옮긴다. */
    private void endShotChanged(Cut c, long now) {
        boolean heldAtTail = tailHeld;
        tailHeld = false;
        if (movie.failed(EndingScript.VIDEO)) return;
        if (!c.video) { movie.pause(); cut = CUT_PARK; return; }
        long want = c.startMs + (now - shotAt);
        if (cut == CUT_PARK) {   // 편지 컷에서 돌아옴: 멈춰 둔 영상을 이 장면으로 옮겨 이어 틂. 새 프레임이 올 때까지는 정지 그림
            resought = played;
            if (played) { movie.seek(want + (long) cutLagMs); movie.resume(); }
            else { movie.volume(0); movie.play(EndingScript.VIDEO, want); played = true; }
            cut = CUT_WAIT; cutAt = now; cutWaitMs = resought ? CUT_WAIT_MS : FIRST_WAIT_MS; lastSeekAt = now;
        } else {                 // 영상 → 영상: 저절로 넘어갔으면 이미 거기쯤이라 그대로, CENTER로 넘겼으면 덮고 탐색
            long pos = movie.positionMs();
            if (heldAtTail) movie.resume();
            if (heldAtTail || pos < 0 || Math.abs(pos - want) > 700) startCut(now);
        }
    }

    /** 결과 화면에 들어옴: 엔딩이 마지막에 보이던 모습을 기억해 두고 그 위로 겹쳐 넘어간다. */
    private void enterResult(RenderSnapshot s, Phase was, long now) {
        Cut[] cs = endCuts(s.outcome);
        Cut last = cs[cs.length - 1];
        fromEnding = was == Phase.ENDING;
        resFrom = null; resVideo = false;
        if (fromEnding && cuts != null && shot >= 0) {
            resFrom = cuts[shot]; resFromAt = shotAt; resCover = lastCover;
            resVideo = resFrom.video && lastCover < 1 && movieOk(EndingScript.VIDEO);
            if (resVideo) movie.pause();
        }
        // 마지막 장면까지 보고 왔으면 그 그림의 줌·패닝이 그대로 이어지고, 건너뛰었거나 엔딩이 없었으면 끝 자세에서 시작
        resShotAt = resFrom == last ? shotAt : now - last.durMs * 2L;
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

    /**
     * 배경을 Stage가 그리는 화면이면 true: 메뉴, 인트로, 엔딩, 그리고 맵 버전의 결과 화면 (엔딩의 마지막 그림을 어둡게 깐다).
     * 금고만 버전의 결과 화면은 금고 장면 위에 (예전 그대로). 엔딩을 끈 경우(ENDING_ENABLED = false)에는 맵 버전도
     * 잡힘·시간 초과는 방 장면 위에 뜨고, 성공만 Stage가 그린다 (편지 본문이 엔딩으로 옮겨 가서 빈 편지지를 깔지 않으려고).
     */
    static boolean handles(RenderSnapshot s) {
        switch (s.phase) {
            case BOOT: case TITLE: case HOW_TO: case RANKING: case DIFFICULTY: case INTRO: case LOBBY: return true;
            case ENDING: return s.endLeadMs <= 0;   // 성공 엔딩의 리드인 동안은 게임 장면 (출구, drawFront가 검게 닫음)
            case RESULT: return s.map && (GameConfig.ENDING_ENABLED || s.outcome == Outcome.CLEAR);
            default: return false;
        }
    }

    void drawBackground(Painter p, RenderSnapshot s, long now) {
        p.setDim(0, 0);
        p.setFlat(false, 0);
        p.rect(0, 0, 800, 1280, 0xff000000);
        if (s.phase == Phase.INTRO) { drawIntro(p, now); return; }
        if (s.phase == Phase.ENDING) { drawEnding(p, now); return; }
        if (s.phase == Phase.RESULT) { drawResult(p, s, now); return; }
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
        boolean howHover = s.phase == Phase.TITLE && s.titleMenu != null && s.menuIndex >= 0 && s.menuIndex < s.titleMenu.length
                && "HOW TO PLAY".equals(s.titleMenu[s.menuIndex]);
        if (s.phase == Phase.HOW_TO) drawHowTo(p, s);
        else if (howHover) prefetchHowTo(p, HowTo.pages(s), 0);   // 들어가기 전에 첫 쪽을 미리
        else if (howLoaded) forgetHowTo(p);                         // 판 중에는 그림을 내려 둠
    }

    /** HOW TO PLAY 그림 칸 (HowTo): 한 장, 또는 전·후 두 장을 반씩. 앞뒤 쪽을 미리 불러 넘길 때 멈칫하지 않게. */
    private void drawHowTo(Painter p, RenderSnapshot s) {
        HowTo.Page[] pages = HowTo.pages(s);
        int i = HowTo.index(s, pages);
        prefetchHowTo(p, pages, i);
        HowTo.Page pg = pages[i];
        p.rect(HowTo.X - 10, HowTo.Y - 10, HowTo.W + 20, HowTo.H + 20, 0x99000000);
        if (pg.after == null) p.image(pg.image, HowTo.X, HowTo.Y, HowTo.W, HowTo.H, 0xffffffff);
        else {
            int half = HowTo.IMG_W / 2;
            p.imageSrc(pg.image, 0, 0, half, HowTo.IMG_H, HowTo.X, HowTo.Y, HowTo.W / 2, HowTo.H, 0xffffffff);
            p.imageSrc(pg.after, half, 0, half, HowTo.IMG_H, HowTo.X + HowTo.W / 2, HowTo.Y, HowTo.W / 2, HowTo.H, 0xffffffff);
        }
    }

    private void prefetchHowTo(Painter p, HowTo.Page[] pages, int i) {
        howLoaded = true;
        for (int k = Math.max(0, i - 1); k <= Math.min(pages.length - 1, i + 1); k++) {
            p.prefetch(pages[k].image);
            if (pages[k].after != null) p.prefetch(pages[k].after);
        }
    }

    private void forgetHowTo(Painter p) {
        howLoaded = false;
        for (HowTo.Page[] set : new HowTo.Page[][] { HowTo.MAP, HowTo.SAFE })
            for (HowTo.Page pg : set) { p.forget(pg.image); if (pg.after != null) p.forget(pg.after); }
    }

    /**
     * 컷신 그림을 미리 불러 둠 (처음 볼 때 멈칫하지 않게), 프레임마다 하나씩.
     * 인트로: 난이도·인트로 화면에서 모든 샷. 엔딩: 다음 장면의 정지 그림 하나 — 영상이 잘 나오는 중이면 쓸 일이 거의 없어 올리지 않고,
     * 편지 컷에서는 화면이 검게 잠긴 사이에 올린다 (편지 뒤 장면의 그림은 결과 화면 배경으로도 쓰임).
     */
    void preload(Painter p, RenderSnapshot s) {
        if (release && s.phase != Phase.INTRO) {   // 게임 중에는 메모리에 두지 않음 (contract §5)
            release = false; preloaded = 0;
            for (Cut[] cs : new Cut[][] { INTRO_MAP, INTRO_SAFE }) for (Cut c : cs) if (c.image.startsWith("ui_intro")) p.forget(c.image);
        }
        if (endRelease && s.phase != Phase.ENDING && s.phase != Phase.RESULT) {
            endRelease = false; endLoaded = 0;
            for (Cut[] cs : new Cut[][] { END_CLEAR, END_CAUGHT, END_TIMEOUT })
                for (Cut c : cs) if (c.image.startsWith("ui_end") || c.image.startsWith("ui_letter")) p.forget(c.image);
        }
        if (s.phase == Phase.ENDING && cuts != null && shot >= 0 && shot + 1 < cuts.length && (endLoaded & 1 << shot + 1) == 0) {
            Cut c = cuts[shot], n = cuts[shot + 1];
            long sm = shotMs(nowMs);
            boolean quiet = !c.video ? sm > DIP_OUT_MS + 80 && sm < DIP_OUT_MS + DIP_IN_MS * 2 / 5 || sm > fx.letterDoneMs() + 400
                    : lastCover >= 1 && sm > 1200;
            if (quiet) {
                endLoaded |= 1 << shot + 1;
                if (!p.prefetch(n.image)) p.prefetch(n.fallback);
            }
            return;
        }
        if (s.phase != Phase.DIFFICULTY && s.phase != Phase.INTRO && !demoHover) return;
        Cut[] shots = introCuts(s.map || demoHover);
        if (preloaded >= shots.length) return;
        Cut sh = shots[preloaded++];
        if (!p.prefetch(sh.image)) p.prefetch(sh.fallback);   // 배경 스레드에서 디코드 (예전엔 렌더 스레드에서 한 장에 0.6초씩 멈춤)
    }

    /** 글자 층 위에 그림: 검정에서 밝아지기, 번쩍임, 컷신 진행 막대. */
    void drawFront(Painter p, RenderSnapshot s, long now) {
        p.setDim(0, 0);
        jamStatic(p, s, now);
        if (s.phase == Phase.ENDING && s.endLeadMs > 0) {   // 성공 엔딩의 리드인: 출구 장면이 문을 밀고 나가듯 검게 닫힘
            float u = 1 - Math.min(1f, s.endLeadMs / (float) EndingScript.LEAD_IN_MS);
            p.rect(0, 0, 800, 1280, ((int) (u * u * (3 - 2 * u) * 255) << 24));
            return;
        }
        if (s.phase == Phase.INTRO || s.phase == Phase.ENDING) cutBars(p, now);
        long lm = now - leadEndAt;
        if (s.phase == Phase.ENDING && lm >= 0 && lm < EndingScript.FADE_IN_MS) {   // 첫 장면(OUT)이 검정에서 밝아짐
            float a = 1 - lm / (float) EndingScript.FADE_IN_MS;
            p.rect(0, 0, 800, 1280, ((int) (a * a * 255) << 24));
        }
        long pm = now - phaseAt;
        boolean over = s.phase == Phase.ENDING || s.phase == Phase.RESULT && fromPhase != Phase.ENDING;   // 판이 끝난 순간의 화면
        int fadeMs = s.phase == Phase.INTRO && fromPhase != Phase.INTRO ? 900
                : s.phase == Phase.READY ? 700
                : over ? (s.outcome == Outcome.TIMEOUT ? 900 : 0)   // 잡힘·탈출은 검정 대신 빛으로 (아래 번쩍임)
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
        if (bm < 2600 && (s.phase == Phase.ENDING || s.phase == Phase.RESULT)) {   // 탈출 성공: 따뜻한 빛이 가운데에서 퍼지며 천천히 가라앉음
            float u = bm / 2600f, a = (1 - u) * (1 - u);
            p.glow(400, 520, 420 + 500 * u, 520 + 600 * u, ((int) (a * 150) << 24) | 0xffd9a0, true);
        }
    }

    /**
     * 관제실 대전: 관제사의 진동 교란 중(vsJamLeftMs) 금고 화면에 옅은 잡음 (docs/multiplayer.md §4.2).
     * 가는 가로줄이 약 22번/초 자리를 바꾸고 화면이 살짝 깜박이며, 흐린 띠 하나가 위에서 아래로 지나간다. 사각형만 (프레임마다 새 객체 없음).
     * 끝나기 전 0.4초 동안 옅어진다. 글자(JAMMED)는 Overlay가.
     */
    private static void jamStatic(Painter p, RenderSnapshot s, long now) {
        if (!s.versus || s.vsJamLeftMs <= 0 || s.mode != Mode.SAFE || (s.phase != Phase.PLAYING && s.phase != Phase.ESCAPE)) return;
        float in = Math.min(1f, s.vsJamLeftMs / 400f);
        int seed = (int) (now / 45) * 0x9e3779b1;
        int f = seed ^ seed >>> 15;
        p.rect(0, 0, 800, 1280, ((int) (in * (f & 0x1f)) << 24));   // 화면 전체가 아주 살짝 깜박임
        for (int i = 0; i < 20; i++) {
            int r = seed + i * 0x6d2b79f5;
            r ^= r << 13; r ^= r >>> 17; r ^= r << 5;   // xorshift
            float y = (r & 0x7ff) / 2047f * 1280;
            float h = 1 + (r >>> 11 & 3);
            float x = (r >>> 13 & 0xff) / 255f * 240 - 120;
            float w = 360 + (r >>> 21 & 0x1ff);
            int a = (int) (in * (30 + (r >>> 3 & 0x3f)));
            p.rect(x, y, w, h, (a << 24) | ((r & 0x40000000) != 0 ? 0xdfe6ea : 0x000000));
        }
        float band = (now % 1700) / 1700f * 1400 - 70;
        p.rect(0, band, 800, 52, ((int) (in * 34) << 24) | 0xb8c4cc);
        p.rect(0, band + 52, 800, 2, ((int) (in * 70) << 24) | 0xdfe6ea);
    }

    // ------------------------------------------------------------------
    // 컷신
    // ------------------------------------------------------------------

    private void drawIntro(Painter p, long now) {
        if (cuts == null || shot < 0) return;
        long sm = now - shotAt;
        boolean video = movieOk(IntroScript.VIDEO);
        float cover = video ? stepCut(cuts[shot], now, false) : 0;
        if (video && cut == CUT_NONE) syncMovie(cuts[shot], sm, now);
        if (video && !stills) {
            movie.volume(1 - cover);
            if (cover < 1) movie.draw(1f);
            if (cover > 0) p.rect(0, 0, 800, 1280, ((int) (Math.min(1f, cover) * 255) << 24));
        } else if (prevShot >= 0 && sm < SHOT_FADE_MS) {
            fx.still(p, cuts[prevShot], now - prevShotAt, 1f, now);
            fx.still(p, cuts[shot], sm, sm / (float) SHOT_FADE_MS, now);
        } else fx.still(p, cuts[shot], sm, 1f, now);
        if (video && stills && cover > 0) p.rect(0, 0, 800, 1280, ((int) (Math.min(1f, cover) * 255) << 24));
        frame(p, true, 1f, 0.85f);
    }

    /**
     * 엔딩 한 프레임. 영상 장면은 영상 위에 "덮개 = 그 장면의 정지 그림"을 얹는다: 영상이 없으면 덮개가 늘 1 (정지 그림만),
     * 영상이 준비되거나 탐색이 끝나면 덮개가 걷히며 영상으로 넘어간다. 편지 컷이 끼는 장면 바꿈은 검정으로 잠겼다 밝아진다.
     */
    private void drawEnding(Painter p, long now) {
        if (cuts == null || shot < 0) return;
        Cut c = cuts[shot];
        long sm = now - shotAt;
        boolean vid = movieOk(EndingScript.VIDEO);
        float cover = 1;
        if (vid && c.video) {
            cover = Math.min(1f, stepCut(c, now, true));
            if (cut == CUT_NONE && !tailHeld) syncMovie(c, sm, now);
            // 이 장면 뒤로 영상이 이어지지 않으면 (편지 컷, 엔딩의 끝) 끝에서 소리를 미리 줄이고, 영상이 장면의 끝에 닿으면 그 프레임에서 멈춰 둔다
            // → 엔진이 장면을 넘기기 전에 영상 파일의 다음 장면이 잠깐 비치지 않게 (영상은 장면 시계보다 조금 앞설 수 있음)
            Cut n = shot + 1 < cuts.length ? cuts[shot + 1] : null;
            boolean goesOn = n != null && n.video && n.startMs == c.startMs + c.durMs;
            float tail = goesOn ? 1f : Math.max(0f, Math.min(1f, (c.durMs - sm) / (float) TAIL_MS));
            movie.volume((1 - cover) * tail);
            if (!goesOn && !tailHeld && sm > c.durMs - 1500 && movie.positionMs() >= c.startMs + c.durMs - TAIL_HOLD_MS) {
                movie.pause(); tailHeld = true;
            }
        }
        lastCover = cover;
        boolean dip = prevShot >= 0 && (!c.video || !cuts[prevShot].video);
        float black = 0;
        if (dip && sm < DIP_OUT_MS) {   // 앞 장면이 멈춘 채 검게 잠김
            Cut pc = cuts[prevShot];
            if (vid && c.video) movie.ready();   // 가려져 있어도 새 프레임은 받아 둠
            drawCut(p, pc, now - prevShotAt, prevCover, vid, false, now);
            frame(p, pc.video, 1f, 0.85f);
            black = sm / (float) DIP_OUT_MS;
        } else {
            drawCut(p, c, sm, cover, vid, !dip && prevShot >= 0 && prevCover >= 1 && sm < SHOT_FADE_MS, now);
            frame(p, c.video, 1f, 0.85f);
            if (dip && sm < DIP_OUT_MS + DIP_IN_MS) black = 1 - (sm - DIP_OUT_MS) / (float) DIP_IN_MS;
        }
        if (black > 0) p.rect(0, 0, 800, 1280, (int) (Math.min(1f, black) * 255) << 24);
    }

    /**
     * 엔딩 장면 하나의 그림: 편지 컷이면 편지, 영상 장면이면 영상(덮개 < 1) 위에 정지 그림(덮개 > 0).
     * fadeFromPrev = 앞 장면도 정지 그림이었음 → 앞 그림에서 SHOT_FADE_MS 동안 겹쳐 넘어감.
     */
    private void drawCut(Painter p, Cut c, long ms, float cover, boolean vid, boolean fadeFromPrev, long now) {
        if (!c.video) {
            fx.letter(p, sheet, c, ms, noHints, now);
            dust(p, now, 0.6f);
            return;
        }
        if (vid && cover < 1) movie.draw(1f);
        if (cover <= 0) return;
        if (fadeFromPrev) {
            fx.still(p, cuts[prevShot], now - prevShotAt, cover, now);
            fx.still(p, c, ms, cover * ms / SHOT_FADE_MS, now);
        } else fx.still(p, c, ms, cover, now);
        dust(p, now, 0.55f * cover);
    }

    /** 맵 버전 결과 화면의 배경: 엔딩 마지막 장면의 그림을 어둡게. 엔딩에서 막 넘어왔으면 그 마지막 모습(멈춘 영상·편지 포함) 위로 겹쳐 넘어간다. */
    private void drawResult(Painter p, RenderSnapshot s, long now) {
        Cut[] cs = endCuts(s.outcome);
        Cut c = cs[cs.length - 1];
        float k = fromEnding ? Math.min(1f, (now - phaseAt) / (float) RESULT_FADE_MS) : 1;
        float e = k * k * (3 - 2 * k);
        boolean cross = k < 1 && resFrom != null && (resFrom != c || resCover < 1);
        if (cross) drawCut(p, resFrom, now - resFromAt, resCover, resVideo, false, now);
        fx.still(p, c, now - resShotAt, cross ? e : 1f, now);
        dust(p, now, cross && resVideo ? 0.45f * e : 0.45f);
        p.rect(0, 0, 800, 1280, (int) (RESULT_DIM * e * 255) << 24);
        // 컷신 틀(자막 그늘, 검은 띠)이 걷히고 비네트만 남음
        if (k < 1 && fromEnding) frame(p, resFrom == null || resFrom.video, 1 - e, 0.85f + 0.15f * e);
        else p.bitmap("vignette", 1, vignette, 400, 640, 800, 1280, 0, 1f);
    }

    /** 컷신 틀: 자막 그늘 + 비네트 + 위아래 검은 띠. captions = 자막이 있는 장면 (편지 컷은 라벨 자리만 살짝). k = 그늘·띠의 진하기, vig = 비네트. */
    private void frame(Painter p, boolean captions, float k, float vig) {
        if (captions) p.bitmap("scrim", 1, scrim, 400, 1280 - BAR_PX - 230, 800, 460, 0, k);
        else p.bitmap("scrim", 1, scrim, 400, 1280 - BAR_PX - 150, 800, 300, 0, 0.7f * k);
        p.bitmap("vignette", 1, vignette, 400, 640, 800, 1280, 0, vig);
        int a = (int) (k * 255) << 24;
        p.rect(0, 0, 800, BAR_PX, a);
        p.rect(0, 1280 - BAR_PX, 800, BAR_PX, a);
    }

    private long lastSeekAt = -1;

    // 영상 장면 바꾸기: 덮고(CUT_OUT) → 탐색 → 새 장면의 프레임이 올라올 때까지 덮어 둠(CUT_WAIT) → 걷기(CUT_IN).
    // 덮개는 인트로 = 검정, 엔딩 = 새 장면의 정지 그림. 소리도 덮개만큼 줄였다 키운다.
    // 도중에 또 넘기면 지금 덮개 값에서 이어서 다시 한다 (빠르게 두 번 눌러도 안전). CUT_PARK = 엔딩의 편지 컷: 영상을 멈춰 두고 덮개 1.
    private static final int CUT_NONE = 0, CUT_OUT = 1, CUT_WAIT = 2, CUT_IN = 3, CUT_PARK = 4;
    private static final int CUT_OUT_MS = 110, CUT_IN_MS = 180, CUT_WAIT_MS = 1200, FIRST_WAIT_MS = 2500;
    private static final int END_CUT_OUT_MS = 220, END_CUT_IN_MS = 450;   // 엔딩은 정지 그림과 겹쳐 넘어가므로 조금 길게
    private int cut = CUT_NONE, cutWaitMs = CUT_WAIT_MS;
    private long cutAt;
    private float cutFrom;          // CUT_OUT을 시작할 때의 덮개
    private float cutLagMs = 150;   // 탐색에 걸린 시간 (다음 탐색 때 그만큼 앞을 겨냥)
    private boolean stills;         // 인트로: 영상이 제때 안 나옴 → 나올 때까지 정지 그림
    private boolean cutEnding;      // 지금 덮개 시간이 엔딩 것 (startCut은 track에서도 불려서 기억해 둠)
    private boolean resought;       // 엔딩: 이번 기다림(CUT_WAIT)에서 이미 제자리로 탐색함 (처음 틀 때 한 번만 더 맞춤)

    private void startCut(long now) {
        boolean e = phase == Phase.ENDING;
        cutFrom = cut == CUT_NONE ? 0 : cut == CUT_OUT ? Math.min(1f, cutFrom + (now - cutAt) / (float) (cutEnding ? END_CUT_OUT_MS : CUT_OUT_MS))
                : cut == CUT_IN ? Math.max(0f, 1 - (now - cutAt) / (float) (cutEnding ? END_CUT_IN_MS : CUT_IN_MS)) : 1;
        cutEnding = e;
        cut = CUT_OUT; cutAt = now;
    }

    /**
     * 장면 바꾸기를 한 걸음 진행하고 덮개 0..1을 돌려줌 (1 = 완전히 가림).
     * ending이면 덮개가 정지 그림이라 새 프레임을 얼마든지 기다린다 (인트로는 검정이라 cutWaitMs까지만 기다리고 연다).
     */
    private float stepCut(Cut sh, long now, boolean ending) {
        cutEnding = ending;
        int outMs = ending ? END_CUT_OUT_MS : CUT_OUT_MS, inMs = ending ? END_CUT_IN_MS : CUT_IN_MS;
        if (stills && cut == CUT_NONE && movie.ready()) startCut(now);   // 늦게라도 영상이 나오면 정지 그림에서 넘어감
        long t = now - cutAt;
        switch (cut) {
            case CUT_OUT: {
                float a = cutFrom + t / (float) outMs;
                if (a < 1) return a;
                movie.seek(sh.startMs + (now - shotAt) + (long) cutLagMs);
                lastSeekAt = now; cut = CUT_WAIT; cutAt = now; cutWaitMs = CUT_WAIT_MS; resought = true;
                return 1;
            }
            case CUT_WAIT: {
                // 새 프레임이 있고, 그 프레임이 앞 장면의 끝이 아닐 때 (API 26 미만은 탐색이 키프레임으로 감)
                boolean ok = movie.ready() && movie.positionMs() >= sh.startMs - 80;
                if (!ok && (ending || t < cutWaitMs)) return 1;
                if (ending && ok && !resought) {
                    // 준비가 늦어 장면 시계보다 뒤처진 채 첫 프레임이 왔으면 (미리 준비하지 못한 잡힘 엔딩), 걷기 전에 한 번만 제자리로 옮긴다
                    // → 걷은 뒤에 syncMovie가 다시 덮는 일이 없게. 덮개가 정지 그림이라 그동안 보이는 것은 그대로
                    resought = true;
                    long want = sh.startMs + (now - shotAt);
                    if (Math.abs(movie.positionMs() - want) > 400) {
                        movie.seek(want + (long) cutLagMs);
                        lastSeekAt = now; cutAt = now; cutWaitMs = CUT_WAIT_MS;
                        return 1;
                    }
                }
                if (movie.ready()) stills = false;
                else if (cutWaitMs == FIRST_WAIT_MS) stills = true;   // 처음부터 안 나옴: 정지 그림으로 시작
                if (ok && cutWaitMs == CUT_WAIT_MS) cutLagMs = Math.min(500f, 0.5f * cutLagMs + 0.5f * t);
                cut = CUT_IN; cutAt = now;
                return 1;
            }
            case CUT_IN: {
                float a = 1 - t / (float) inMs;
                if (a > 0) return a;
                cut = CUT_NONE;
                return 0;
            }
            case CUT_PARK: return 1;
            default: return 0;
        }
    }

    /** 영상이 장면 시계(자막)와 0.6초 넘게 어긋나면 맞춤 (재생 준비가 늦거나 기기가 느릴 때). 1.5초에 한 번까지만. 맞출 때도 덮고 한다. */
    private void syncMovie(Cut sh, long shotMs, long now) {
        long pos = movie.positionMs();
        if (pos < 0 || lastSeekAt >= 0 && now - lastSeekAt < 1500) return;
        long want = sh.startMs + shotMs;
        if (Math.abs(pos - want) > 600) { startCut(now); lastSeekAt = now; }
    }

    private void cutBars(Painter p, long now) {
        if (cuts == null) return;
        int n = cuts.length;
        float gap = 10, w = (560 - gap * (n - 1)) / n, x0 = 120, y = BAR_PX / 2f - 2;
        float f = shot >= 0 && shot < n ? Math.min(1f, (now - shotAt) / (float) cuts[shot].durMs) : 0;
        for (int i = 0; i < n; i++) {
            float x = x0 + i * (w + gap);
            p.rect(x, y, w, 4, 0x40ffffff);
            float fill = i < shot ? 1 : i == shot ? f : 0;
            if (fill > 0) p.rect(x, y, w * fill, 4, 0xe0d4a85a);
        }
    }

    /** 그림을 화면에 꽉 차게 (넘치는 쪽은 잘라냄), 가운데 (cx, cy)는 그림 기준 비율, z배 확대. */
    static void cover(Painter p, String name, float cx, float cy, float z, int argb) {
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
    private static float clamp(float v, float lo, float hi) { return hi < lo ? (lo + hi) / 2 : Math.max(lo, Math.min(hi, v)); }
}
