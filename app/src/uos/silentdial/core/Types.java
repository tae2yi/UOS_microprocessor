package uos.silentdial.core;

/** 작은 열거형과 상수 모음 (game-schema.md §3, §5, §8.1). */
public final class Types {
    private Types() {}

    public enum Phase { BOOT, TITLE, DIFFICULTY, HOW_TO, RANKING, INTRO, READY, PLAYING, PAUSED, ESCAPE, RESULT, ERROR }

    public enum Mode { MAP, INSPECT, SAFE, KEYPAD, OPENING }

    public enum Outcome { NONE, CLEAR, CAUGHT, TIMEOUT }

    public enum Sound { TICK, CLICK, OK, WARN, STEP, SIREN, OPEN, CLEAR, FAIL }

    /** 버튼 id = B번호 (§8.1). 수정 드라이버의 id도 같게 맞춘다. */
    public static final int BTN_CENTER = 1, BTN_UP = 2, BTN_RIGHT = 3, BTN_DOWN = 4, BTN_LEFT = 5;

    /** 금고만 버전 난이도 (§5.6). */
    public enum Difficulty {
        EASY(new int[] { 1, 1, 1 }, new VibProfile[] { VibProfile.P1, VibProfile.P1, VibProfile.P2 }, 300),
        NORMAL(new int[] { 1, 2, 2 }, new VibProfile[] { VibProfile.P1, VibProfile.P2, VibProfile.P3 }, 300),
        HARD(new int[] { 2, 2, 2 }, new VibProfile[] { VibProfile.P2, VibProfile.P3, VibProfile.P3 }, 300),
        EXTREME(new int[] { 2, 2, 2 }, new VibProfile[] { VibProfile.P4, VibProfile.P4, VibProfile.P4 }, 420);

        public final int[] digits;
        public final VibProfile[] profiles;
        public final int timeLimitSec;

        Difficulty(int[] digits, VibProfile[] profiles, int timeLimitSec) {
            this.digits = digits; this.profiles = profiles; this.timeLimitSec = timeLimitSec;
        }
    }
}
