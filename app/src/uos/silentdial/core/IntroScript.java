package uos.silentdial.core;

/**
 * 시작 인트로 (story.md §3.3, 12/06 사용자 결정): 영상 한 편(assets/video/intro.mp4, 약 44초)을 장면 7개로 나눠
 * 컷신처럼 보여 준다 — 위아래 검은 띠, 장면마다 라벨과 자막 타이핑, 진행 막대. 장면은 길이만큼 지나면 저절로 넘어가고
 * 마지막 장면(금고가 열리며 빛 → 어둠)이 끝나면 게임이 시작된다. CENTER = 다음 장면, DOWN = 건너뛰기.
 * 영상을 틀 수 없으면(Canvas 렌더러, 재생 오류) 장면마다 정지 그림 ui_intro_N을 천천히 줌·패닝해서 대신한다.
 * 화면 글은 영어 (game-schema §1 규칙 7).
 */
public final class IntroScript {
    public static final String VIDEO = "video/intro.mp4";

    public static final class Shot {
        /** 영상에서 이 장면이 시작하는 시각과 길이 (ms). */
        public final int startMs, durMs;
        public final String label;     // 자막 위 작은 금색 글 (없으면 null)
        public final String[] lines;   // 자막 (없으면 빈 배열)
        /** 정지 그림 (영상을 못 틀 때): 이름, 없을 때 대신할 그림, 줌·패닝 시작 → 끝 (가운데 x, y, 배율). */
        public final String image, fallback;
        public final float[] from, to;

        Shot(int startMs, int durMs, String label, String image, String fallback, float[] from, float[] to, String... lines) {
            this.startMs = startMs; this.durMs = durMs; this.label = label;
            this.image = image; this.fallback = fallback; this.from = from; this.to = to; this.lines = lines;
        }

        Shot withText(String label, String... lines) { return new Shot(startMs, durMs, label, image, fallback, from, to, lines); }
    }

    private static float[] p(float x, float y, float z) { return new float[] { x, y, z }; }

    private static final Shot PROLOGUE = new Shot(0, 5800, "PROLOGUE", "ui_intro_1", "obj_v_portrait", p(0.5f, 0.45f, 1.0f), p(0.5f, 0.5f, 1.12f),
            "2 a.m. Grandfather's workshop,", "sealed for three years.");
    private static final Shot PAST = new Shot(5800, 7200, "THE PAST", "ui_intro_2", "obj_workbench", p(0.5f, 0.5f, 1.15f), p(0.5f, 0.48f, 1.02f),
            "He taught me to open a safe", "by feel, not by sight.");
    private static final Shot LEDGER = new Shot(13000, 4600, "TONIGHT", "ui_intro_3", "safe_main_open", p(0.5f, 0.55f, 1.0f), p(0.5f, 0.45f, 1.15f),
            "His master ledger is still inside:", "the way into every safe he built.");
    private static final Shot DAWN = new Shot(17600, 4800, "TONIGHT", "ui_intro_4", "obj_w_toolchest", p(0.42f, 0.5f, 1.08f), p(0.58f, 0.5f, 1.08f),
            "At dawn the wreckers tear it all out.", "I have until sunrise.");
    private static final Shot BEWARE = new Shot(22400, 6800, "BEWARE", "ui_intro_5", "bg_room_corridor", p(0.5f, 0.42f, 1.1f), p(0.5f, 0.55f, 1.0f),
            "A guard walks the halls. A lit flashlight", "is seen from far away. Cover it to hide.");
    private static final Shot GOAL = new Shot(29200, 8100, "THE GOAL", "ui_intro_6", "ui_title_bg", p(0.5f, 0.5f, 1.0f), p(0.5f, 0.5f, 1.1f),
            "Find his marks. Feel the dial.", "Take the ledger and get out.");
    private static final Shot OPEN = new Shot(37300, 6600, null, "ui_intro_7", "safe_main_open", p(0.5f, 0.5f, 1.0f), p(0.5f, 0.5f, 1.12f));

    /** 맵 버전. */
    public static final Shot[] MAP = { PROLOGUE, PAST, LEDGER, DAWN, BEWARE, GOAL, OPEN };
    /** 금고만 버전: 같은 영상, 경비원·목표 자막만 다름 (맵을 걷지 않음). */
    public static final Shot[] SAFE = { PROLOGUE, PAST, LEDGER, DAWN,
            BEWARE.withText("BEWARE", "A guard checks on the safes.", "Cover your light and stop the dial."),
            GOAL.withText("THE GOAL", "Three safes. Feel the dial.", "Take the ledger before dawn."), OPEN };

    public static Shot[] of(boolean map) { return map ? MAP : SAFE; }

    private IntroScript() {}
}
