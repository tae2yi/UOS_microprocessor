package uos.silentdial.core;

/**
 * 시작 인트로 (story.md §3.3, 12/05 사용자 결정): 정지 샷 몇 장 + 앱 안 연출(천천히 줌·패닝, 페이드, 자막).
 * 샷은 저절로 넘어가고 (마지막 샷은 CENTER를 기다림), CENTER = 다음, DOWN = 건너뛰기.
 * 그림은 art/render/ui_intro_N.png (1080×1728, 이슈 #62). 아직 없으면 fallback 그림을 쓴다.
 * 화면 글은 영어 (game-schema §1 규칙 7).
 */
public final class IntroScript {
    public static final class Shot {
        public final String image, fallback;
        public final String[] lines;
        /** 줌·패닝 방향: 시작 (가운데 x, y, 배율) → 끝. 화면 기준 비율 0..1, 배율 1 = 그림을 화면 크기에 맞춤. */
        public final float[] from, to;

        Shot(String image, String fallback, float[] from, float[] to, String... lines) {
            this.image = image; this.fallback = fallback; this.from = from; this.to = to; this.lines = lines;
        }
    }

    private static final Shot OUTSIDE = new Shot("ui_intro_1", "obj_v_portrait", new float[] { 0.5f, 0.45f, 1.0f }, new float[] { 0.5f, 0.5f, 1.12f },
            "2 a.m. Grandfather's workshop,", "sealed for three years.");
    private static final Shot LESSON = new Shot("ui_intro_2", "obj_workbench", new float[] { 0.5f, 0.5f, 1.15f }, new float[] { 0.5f, 0.48f, 1.02f },
            "He taught me to open a safe", "with my fingertips, not my eyes.");
    private static final Shot LEDGER = new Shot("ui_intro_3", "safe_main_open", new float[] { 0.5f, 0.55f, 1.0f }, new float[] { 0.5f, 0.45f, 1.15f },
            "His master ledger is still inside:", "the way into every safe he built.");
    private static final Shot WRECKERS = new Shot("ui_intro_4", "obj_w_toolchest", new float[] { 0.42f, 0.5f, 1.08f }, new float[] { 0.58f, 0.5f, 1.08f },
            "At dawn the collector's wreckers", "tear the safes out of the walls.");
    private static final Shot GUARD = new Shot("ui_intro_5", "bg_room_corridor", new float[] { 0.5f, 0.42f, 1.1f }, new float[] { 0.5f, 0.55f, 1.0f },
            "A guard walks the halls.", "Keep your light low.");
    private static final Shot BEGIN_MAP = new Shot("ui_intro_6", "ui_title_bg", new float[] { 0.5f, 0.5f, 1.0f }, new float[] { 0.5f, 0.5f, 1.1f },
            "Find his marks. Feel the dial.", "Stay unseen.");
    private static final Shot BEGIN_SAFE = new Shot("ui_intro_6", "ui_title_bg", new float[] { 0.5f, 0.5f, 1.0f }, new float[] { 0.5f, 0.5f, 1.1f },
            "Three safes. Feel the dial.", "Kill the light when he looks.");

    /** 맵 버전. */
    public static final Shot[] MAP = { OUTSIDE, LESSON, LEDGER, WRECKERS, GUARD, BEGIN_MAP };
    /** 금고만 버전 (경비원이 맵을 걷지 않음). */
    public static final Shot[] SAFE = { OUTSIDE, LESSON, LEDGER, WRECKERS, BEGIN_SAFE };

    public static Shot[] of(boolean map) { return map ? MAP : SAFE; }

    private IntroScript() {}
}
