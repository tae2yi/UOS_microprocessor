package uos.silentdial.core;

/** 작은 열거형과 상수 모음 (game-schema.md §3, §5, §8.1). */
public final class Types {
    private Types() {}

    public enum Phase { BOOT, TITLE, DIFFICULTY, HOW_TO, RANKING, INTRO, READY, PLAYING, PAUSED, ESCAPE, RESULT, ERROR }

    public enum Mode { MAP, INSPECT, SAFE, KEYPAD, RADIO, OPENING }

    public enum Outcome { NONE, CLEAR, CAUGHT, TIMEOUT }

    public enum Sound { TICK, CLICK, OK, WARN, STEP, SIREN, OPEN, CLEAR, FAIL, KEY, RADIO }

    /** 맵 버전 힌트 종류 (§5.9). */
    public enum HintKind { RANGE, DIGIT, RELATION, EXCLUDE, SMUDGE, ORDER, PATROL, DECOY, TENS }

    /** 각도 (0 = 오른쪽, 90 = 아래) → 스프라이트 줄: 0 아래, 1 왼쪽, 2 오른쪽, 3 위 (contract §3.3). */
    public static int facingOf(float deg) {
        float a = ((deg % 360) + 360) % 360;
        if (a >= 45 && a < 135) return 0;
        if (a >= 135 && a < 225) return 1;
        if (a >= 225 && a < 315) return 3;
        return 2;
    }

    /** 버튼 id = B번호 (§8.1). 수정 드라이버의 id도 같게 맞춘다. */
    public static final int BTN_CENTER = 1, BTN_UP = 2, BTN_RIGHT = 3, BTN_DOWN = 4, BTN_LEFT = 5;

    /**
     * 난이도 (12/06 사용자 결정: EASY / NORMAL / HARD 셋. 예전 EXTREME이 HARD가 되고, 맵 버전 HARD는 경비원이 2명).
     * 금고만 버전 (§5.6)과 맵 버전 (§5.10, 작은 금고 / 메인 금고) 배분을 함께 둔다.
     */
    public enum Difficulty {
        EASY(new int[] { 1, 1, 1 }, new VibProfile[] { VibProfile.P1, VibProfile.P1, VibProfile.P2 }, 300,
                new int[] { 1, 1 }, new VibProfile[] { VibProfile.P1, VibProfile.P2 }, 300, 1),
        NORMAL(new int[] { 1, 2, 2 }, new VibProfile[] { VibProfile.P1, VibProfile.P2, VibProfile.P3 }, 300,
                new int[] { 1, 2 }, new VibProfile[] { VibProfile.P1, VibProfile.P2 }, 300, 1),
        HARD(new int[] { 2, 2, 2 }, new VibProfile[] { VibProfile.P4, VibProfile.P4, VibProfile.P4 }, 420,
                new int[] { 2, 2 }, new VibProfile[] { VibProfile.P4, VibProfile.P4 }, 420, 2);

        public final int[] digits;
        public final VibProfile[] profiles;
        public final int timeLimitSec;
        public final int[] mapDigits;            // 작은 금고, 메인 금고
        public final VibProfile[] mapProfiles;
        public final int mapTimeSec;
        public final int mapGuards;              // 맵 버전 경비원 수 (1~2)

        Difficulty(int[] digits, VibProfile[] profiles, int timeLimitSec, int[] mapDigits, VibProfile[] mapProfiles, int mapTimeSec,
                   int mapGuards) {
            this.digits = digits; this.profiles = profiles; this.timeLimitSec = timeLimitSec;
            this.mapDigits = mapDigits; this.mapProfiles = mapProfiles; this.mapTimeSec = mapTimeSec;
            this.mapGuards = mapGuards;
        }

        /** 진동이 모두 틱 길이뿐인지 (연속 진동 없음, P4). 난이도 화면 설명용. */
        public boolean ticksOnly(boolean map) {
            for (VibProfile p : (map ? mapProfiles : profiles)) if (p.continuous()) return false;
            return true;
        }
    }
}
