package uos.silentdial.core;

/**
 * 엔딩 컷 (story.md §7.4, docs/upgrade.md, 12/08 사용자 결정: 영상과 인게임 컷을 섞음).
 * 판이 끝나면 (맵 버전) Phase.ENDING에서 결과별 장면을 차례로 보여 주고 결과 화면(RESULT)으로 넘어간다.
 * 영상 한 편(assets/video/ending.mp4)을 장면으로 나눠 쓰는 것은 인트로(IntroScript)와 같고,
 * LETTER 장면은 영상 없이 앱이 편지지 위에 글을 한 줄씩 써 내려간다 (힌트 없이 성공하면 한 줄 더).
 * 영상을 틀 수 없으면 장면마다 정지 그림을 천천히 줌·패닝해서 대신한다.
 * CENTER = 다음 장면, DOWN = 결과 화면으로 건너뛰기. 화면 글은 영어.
 */
public final class EndingScript {
    public static final String VIDEO = "video/ending.mp4";

    public enum Kind { VIDEO, LETTER }

    public static final class Shot {
        public final Kind kind;
        /** VIDEO: 영상에서 이 장면이 시작하는 시각. 길이는 두 종류 모두 durMs (지나면 저절로 다음 장면). */
        public final int startMs, durMs;
        public final String label;     // 자막 위 작은 금색 글 (없으면 null)
        public final String[] lines;   // 자막 (LETTER는 편지 본문)
        /** 정지 그림 (영상을 못 틀 때, LETTER의 편지지): 이름, 없을 때 대신할 그림, 줌·패닝 시작 → 끝 (가운데 x, y, 배율). */
        public final String image, fallback;
        public final float[] from, to;

        Shot(Kind kind, int startMs, int durMs, String label, String image, String fallback, float[] from, float[] to, String... lines) {
            this.kind = kind; this.startMs = startMs; this.durMs = durMs; this.label = label;
            this.image = image; this.fallback = fallback; this.from = from; this.to = to; this.lines = lines;
        }
    }

    private static float[] p(float x, float y, float z) { return new float[] { x, y, z }; }

    /** 편지 본문. 힌트를 하나도 쓰지 않았으면 LETTER_NO_HINTS 한 줄이 서명 앞에 더 붙는다 (RenderSnapshot.endNoHints). */
    public static final String[] LETTER = {
            "My dear,",
            "",
            "If you are reading this, you opened it",
            "with your fingertips, the way I taught you.",
            "",
            "Keep the ledger closed and keep it safe.",
            "Every lock in it was built to protect",
            "someone who trusted me.",
    };
    public static final String LETTER_NO_HINTS = "And you found the way without my marks.";
    public static final String LETTER_SIGN = "— Grandpa";
    /** 편지 글이 써지는 속도 (글자/초)와 줄 사이 쉼 (ms). */
    public static final float LETTER_CPS = 34f;
    public static final int LETTER_LINE_GAP_MS = 260;

    // 영상 장면 시각은 app/media/CREDITS.md 의 ending.mp4 표와 같아야 한다 (영상을 다시 자르면 둘 다 고침).
    private static final Shot OUT = new Shot(Kind.VIDEO, 0, 5000, "ESCAPE", "ui_end_1", "bg_room_corridor", p(0.5f, 0.55f, 1.12f), p(0.5f, 0.45f, 1.0f),
            "Out the door, the alarm fading behind me.", "The ledger is under my arm.");
    private static final Shot DAWN = new Shot(Kind.VIDEO, 5000, 6000, "DAWN", "ui_end_2", "ui_title_bg", p(0.5f, 0.5f, 1.0f), p(0.5f, 0.46f, 1.1f),
            "First light. The wreckers will find", "an empty safe.");
    private static final Shot READ = new Shot(Kind.LETTER, 0, 16000, "HIS LETTER", "ui_letter_bg", "ui_letter_bg", p(0.5f, 0.5f, 1.0f), p(0.5f, 0.5f, 1.04f), LETTER);
    private static final Shot LEGACY = new Shot(Kind.VIDEO, 11000, 6000, null, "ui_end_3", "safe_main_open", p(0.5f, 0.5f, 1.1f), p(0.5f, 0.5f, 1.0f),
            "By feel, not by sight.", "I kept it, Grandpa.");
    private static final Shot CAUGHT_SHOT = new Shot(Kind.VIDEO, 17000, 5000, "CAUGHT", "ui_end_4", "bg_room_vault", p(0.5f, 0.45f, 1.0f), p(0.5f, 0.5f, 1.15f),
            "A light in my eyes, a hand on my arm.", "The ledger is gone.");
    private static final Shot TIMEOUT_SHOT = new Shot(Kind.VIDEO, 22000, 5000, "SUNRISE", "ui_end_5", "bg_room_workroom", p(0.45f, 0.5f, 1.08f), p(0.55f, 0.5f, 1.0f),
            "Engines in the yard. The wreckers are here,", "and the safe is still shut.");

    public static final Shot[] CLEAR = { OUT, DAWN, READ, LEGACY };
    public static final Shot[] CAUGHT = { CAUGHT_SHOT };
    public static final Shot[] TIMEOUT = { TIMEOUT_SHOT };

    /**
     * 성공(CLEAR)만: 출구에 닿은 뒤 첫 장면 앞의 리드인 (12/09). 이 동안 화면은 게임 장면이 LEAD_IN_MS에 걸쳐 검게 닫히고 (문을 밀고 나감,
     * 무거운 문 소리), 그다음 첫 장면(OUT)이 검정에서 FADE_IN_MS 동안 밝아진다. 성공 소리는 OUT이 아니라 DAWN이 시작될 때.
     * 엔진의 장면 시계(endShotMs)와 버튼 무시 시간(ENDING_INPUT_GUARD_MS)은 리드인 뒤부터 0. 붙잡힘·시간 초과는 리드인 없음.
     */
    public static final int LEAD_IN_MS = 600, FADE_IN_MS = 500;
    /** 성공 소리(결과 스팅어·피에조 CLEAR)를 내는 장면 번호 (DAWN). */
    public static final int CLEAR_STING_SHOT = 1;

    public static int leadInMs(Types.Outcome o) { return o == Types.Outcome.CLEAR ? LEAD_IN_MS : 0; }

    public static Shot[] of(Types.Outcome o) {
        return o == Types.Outcome.CLEAR ? CLEAR : o == Types.Outcome.CAUGHT ? CAUGHT : TIMEOUT;
    }

    private EndingScript() {}
}
