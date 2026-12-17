package uos.silentdial.core;

/** 작은 열거형과 상수 모음 (game-schema.md §3, §5, §8.1). */
public final class Types {
    private Types() {}

    /**
     * ENDING = 판이 끝난 뒤 결과 화면 앞의 엔딩 컷 (맵 버전, core/EndingScript).
     * LOBBY = 관제실 대전(VERSUS) 대기 화면: 접속 주소를 띄우고 관제사(폰)를 기다림 (docs/multiplayer.md §3). 맨 뒤에 둠 (순서값을 쓰는 곳이 있어서).
     */
    public enum Phase { BOOT, TITLE, DIFFICULTY, HOW_TO, RANKING, INTRO, READY, PLAYING, PAUSED, ESCAPE, ENDING, RESULT, ERROR, LOBBY }

    public enum Mode { MAP, INSPECT, SAFE, KEYPAD, RADIO, OPENING }

    /**
     * 메인 금고(맵 버전 safe_main)의 공략 단계 (docs/upgrade.md §3). Mode는 SAFE 그대로이고 그 안의 단계다.
     * 작은 금고와 금고만 버전은 늘 DIAL. 단계 진행은 금고 화면을 나갔다 와도 남는다.
     */
    public enum SafeStage { DRILL, BLOW, PICK, DIAL }

    public enum Outcome { NONE, CLEAR, CAUGHT, TIMEOUT }

    /**
     * 게임 소리 신호 (OutputCmd.sound → 스피커, sfx.AudioDirector). 뒤의 여섯은 메인 금고 4단계 (docs/upgrade.md §4.1): GRIND 드릴 과열 마찰, GLASS 보호 유리 파손,
     * SWEEP 쇳가루가 날림, PING 철사가 걸려 튕김, SET 철사 고정, RELOCK 보조 걸쇠 풀림. 보드 피에조는 12/17에 없앰.
     */
    public enum Sound { TICK, CLICK, OK, WARN, STEP, SIREN, OPEN, CLEAR, FAIL, KEY, RADIO, GRIND, GLASS, SWEEP, PING, SET, RELOCK }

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
     * 난이도 (12/08 사용자 결정: EASY / HARD 둘. 12/06의 NORMAL은 없앰. 맵 버전 HARD는 경비원이 2명).
     * 금고만 버전 (§5.6)과 맵 버전 (§5.10, 작은 금고 / 메인 금고) 배분을 함께 둔다.
     * 메인 금고가 4단계로 길어져서 맵 제한 시간을 늘렸다 (잠정). 단계별 수치는 GameConfig의 { EASY, HARD } 배열 (ordinal 순서).
     * code = EEPROM 랭킹 flags의 난이도 비트 값 (bit3~4). 예전 기록(EASY 0 / NORMAL 1 / HARD 2)과 맞게 ordinal 대신 이 값을 쓴다.
     */
    public enum Difficulty {
        EASY(0, new int[] { 1, 1, 1 }, new VibProfile[] { VibProfile.P1, VibProfile.P1, VibProfile.P2 }, 300,
                new int[] { 1, 1 }, new VibProfile[] { VibProfile.P1, VibProfile.P2 }, 420, 1),
        HARD(2, new int[] { 2, 2, 2 }, new VibProfile[] { VibProfile.P4, VibProfile.P4, VibProfile.P4 }, 420,
                new int[] { 2, 2 }, new VibProfile[] { VibProfile.P4, VibProfile.P4 }, 540, 2);

        public final int code;
        public final int[] digits;
        public final VibProfile[] profiles;
        public final int timeLimitSec;
        public final int[] mapDigits;            // 작은 금고, 메인 금고
        public final VibProfile[] mapProfiles;
        public final int mapTimeSec;
        public final int mapGuards;              // 맵 버전 경비원 수 (1~2)

        Difficulty(int code, int[] digits, VibProfile[] profiles, int timeLimitSec, int[] mapDigits, VibProfile[] mapProfiles, int mapTimeSec,
                   int mapGuards) {
            this.code = code;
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
