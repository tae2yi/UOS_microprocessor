package uos.silentdial.gfx;

import uos.silentdial.core.RenderSnapshot;

/**
 * HOW TO PLAY 쪽 (12/11 사용자 결정: 글 대신 게임 화면 그림으로).
 * 그림은 에뮬레이터에서 실제 판을 찍어 자른 것 (app/howto/ui_howto_*.png, 640×700, 빌드가 assets/art/로 복사).
 * Stage가 그림 칸을, Overlay가 제목·설명·버튼 줄을 그린다. 쪽 수는 GameEngine.HOW_PAGES_MAP / HOW_PAGES_SAFE와 같아야 한다.
 */
final class HowTo {
    private HowTo() {}

    /** 그림 칸 (화면 좌표) 과 그림 크기. */
    static final float X = 80, Y = 228, W = 640, H = 700;
    static final int IMG_W = 640, IMG_H = 700;

    static final class Page {
        /** 그림. after가 있으면 왼쪽 반은 image, 오른쪽 반은 after (전·후 비교), 위에 beforeLabel·afterLabel. */
        final String image, after, beforeLabel, afterLabel;
        final String title;
        final String[] lines;
        /** 쓰는 버튼: {keycap 이름, 설명} 쌍 (Overlay.keycap). */
        final String[] keys;

        Page(String image, String title, String[] lines, String... keys) { this(image, null, null, null, title, lines, keys); }

        Page(String image, String after, String beforeLabel, String afterLabel, String title, String[] lines, String... keys) {
            this.image = image; this.after = after; this.beforeLabel = beforeLabel; this.afterLabel = afterLabel;
            this.title = title; this.lines = lines; this.keys = keys;
        }
    }

    private static String[] l(String... s) { return s; }

    static final Page[] MAP = {
            new Page("ui_howto_move", "Sneak In",
                    l("Hold an arrow to walk. Let go to stop.", "Next to something, CENTER looks or opens it.", "Hold CENTER to go back. On the map it pauses."),
                    "arrows", "WALK", "center", "LOOK  ·  OPEN"),
            new Page("ui_howto_light", "Stay Out of the Light",
                    l("If his flashlight finds you, he comes for you.", "Cover the light sensor to switch your own light off.", "The board LEDs light up as he gets close."),
                    "light", "LIGHT OFF"),
            new Page("ui_howto_dust", "ui_howto_clean", "DUSTY", "AFTER A BREATH", "Breathe on the Dust",
                    l("Dusty things hide his marks.", "Breathe on the sensor to clear the dust.", "Every clue you find stays on the LCD."),
                    "center", "LOOK", "breath", "BREATHE"),
            new Page("ui_howto_safe", "Crack the Safe",
                    l("Turn the dial slowly and feel the vibration.", "CENTER locks in a number. LEFT undoes it.", "DOWN steps away from the safe."),
                    "dial", "TURN", "center", "LOCK IN", "left", "UNDO"),
            new Page("ui_howto_keypad", "The Keypad Door",
                    l("Press three keys in the right order.", "With your light on, fingerprints show his keys.", "A clue in the rooms tells you the order."),
                    "arrows", "KEYS", "center", "KEY"),
            new Page("ui_howto_radio", "Listen In",
                    l("At the guard's desk, tune his radio.", "Turn until the signal is strong and hold it there", "to hear where he patrols."),
                    "dial", "TUNE"),
            new Page("ui_howto_escape", "Run!",
                    l("The main safe sets off the alarm.", "Get back to the exit before the clock runs out."),
                    "arrows", "RUN"),
    };

    /** 금고만 버전 (맵 좌표표가 없을 때). 그림은 맵 판의 것을 함께 쓴다. */
    static final Page[] SAFE = {
            new Page("ui_howto_safe", "The Dial",
                    l("Turn the dial. The vibration changes near the code.", "Press CENTER when you think it is right.", "LEFT undoes the last number."),
                    "dial", "TURN", "center", "LOCK IN", "left", "UNDO"),
            new Page("ui_howto_light", "The Guard",
                    l("Turning fast makes noise. The guard comes sooner.", "All LEDs lit = he is watching:", "cover the light sensor and stop the dial."),
                    "light", "HIDE"),
            new Page("ui_howto_dust", "ui_howto_clean", "DUSTY", "AFTER A BREATH", "Breathe",
                    l("Breathe on the safe to see the tens digit."),
                    "breath", "BREATHE"),
    };

    /** 타이틀 메뉴가 4줄 이상이면 맵 버전 (TITLE_MAP). */
    static Page[] pages(RenderSnapshot s) { return s.titleMenu != null && s.titleMenu.length > 3 ? MAP : SAFE; }

    static int index(RenderSnapshot s, Page[] pages) { return Math.max(0, Math.min(s.menuIndex, pages.length - 1)); }
}
