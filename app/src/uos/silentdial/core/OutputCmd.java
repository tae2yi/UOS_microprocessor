package uos.silentdial.core;

/** GameEngine → OutputThread 출력 명령 (game-schema.md §4.2). 불변. */
public final class OutputCmd {
    public enum Type { VIB_LEVEL, VIB_TICK, VIB_STOP, LED_SET, FND_SHOW, LCD_SHOW, SOUND, TONE, STEP_MOVE,
        VIB_PATTERN, STEP_RUN, STEP_STOP,
        /** 온라인 기록 (12/11, web-server/PLAN.md §5): 장치가 아니라 net/RecordSync·화면이 처리. 엔진은 네트워크를 모른다. */
        TICKET_FETCH, RECORD_SUBMIT, RECORDS_FETCH, NAME_PROMPT,
        VIB_SAVE }   // s1 = 진동 조정 파일에 쓸 글 (다이얼 시험 모드, Hub가 /sdcard/silentdial/vib.properties에)

    /** 엔진은 출력을 이 인터페이스로만 낸다 (테스트에서는 목록에 모음). */
    public interface Sink { void send(OutputCmd c); }

    public final Type type;
    public final int a, b;          // VIB_LEVEL: a=duty / VIB_TICK: a=ms, b=duty / LED: a=mask / STEP: a=steps, b=intervalMs / TONE: a=note, b=ms
    public final int c, d;          // VIB_PATTERN: a=onMs, b=offMs, c=repeat(0 = 무한), d=duty / STEP_RUN: a=intervalMs, b=dir(+1/-1)
    public final String s1, s2;     // FND: s1=6자리 / LCD: s1, s2 (각 16자)
    public final Types.Sound sound; // SOUND
    public final Record record;     // RECORD_SUBMIT: 보낼 기록 (TICKET_FETCH: s1=기록 종류, a=판 번호 / NAME_PROMPT: s1=미리 채울 이름)

    private OutputCmd(Type type, int a, int b, String s1, String s2, Types.Sound sound, Record record) {
        this(type, a, b, 0, 0, s1, s2, sound, record);
    }

    private OutputCmd(Type type, int a, int b, int c, int d, String s1, String s2, Types.Sound sound, Record record) {
        this.type = type; this.a = a; this.b = b; this.c = c; this.d = d; this.s1 = s1; this.s2 = s2; this.sound = sound; this.record = record;
    }

    public static OutputCmd vibLevel(int duty) { return new OutputCmd(Type.VIB_LEVEL, duty, 0, null, null, null, null); }
    public static OutputCmd vibTick(int ms, int duty) { return vibTick(ms, duty, 1, 0); }
    /** 칸 틱: ms만큼 duty로 pulses번 (사이 gapMs 쉼). VIB_TICK 하나라 다이얼 틱 소리도 한 번 (c = pulses, d = gapMs). */
    public static OutputCmd vibTick(int ms, int duty, int pulses, int gapMs) {
        return new OutputCmd(Type.VIB_TICK, ms, duty, Math.max(1, pulses), gapMs, null, null, null, null);
    }
    /**
     * onMs 켜고 offMs 끄기를 repeat번 (0 = 다른 진동 명령이 올 때까지 계속). 드릴 해머 타격, 유리 파손 같은 단발 패턴.
     * VIB_LEVEL·VIB_STOP·다른 패턴(VIB_TICK 포함)이 오면 끊긴다. 수치는 core/VibTuning.
     */
    public static OutputCmd vibPattern(int onMs, int offMs, int repeat, int duty) {
        return new OutputCmd(Type.VIB_PATTERN, onMs, offMs, repeat, duty, null, null, null, null);
    }
    public static OutputCmd vibStop() { return new OutputCmd(Type.VIB_STOP, 0, 0, null, null, null, null); }
    public static OutputCmd led(int mask) { return new OutputCmd(Type.LED_SET, mask, 0, null, null, null, null); }
    public static OutputCmd fnd(String digits) { return new OutputCmd(Type.FND_SHOW, 0, 0, digits, null, null, null); }
    public static OutputCmd lcd(String l1, String l2) { return new OutputCmd(Type.LCD_SHOW, 0, 0, l1, l2, null, null); }
    /** 게임 소리 신호 하나 (스피커, sfx.AudioDirector가 화면에 맞는 소리로 바꿈). 보드 피에조는 12/17에 없앰. */
    public static OutputCmd sound(Types.Sound s) { return new OutputCmd(Type.SOUND, 0, 0, null, null, s, null); }
    /** 음 하나 (무전 삑, §5.12). 음 번호 0 = C4 … 23 = B5. */
    public static OutputCmd tone(int note, int ms) { return new OutputCmd(Type.TONE, note, ms, null, null, null, null); }
    public static OutputCmd step(int steps, int intervalMs) { return new OutputCmd(Type.STEP_MOVE, steps, intervalMs, null, null, null, null); }
    /**
     * 스텝모터 연속 회전 (드릴). 도는 중에 간격을 바꿔 다시 보내면 속도만 바뀐다. STEP_STOP까지 계속. 큐에 쌓이지 않고 바로 처리된다.
     * intervalMs는 5 이상 (그 아래는 탈조).
     */
    public static OutputCmd stepRun(int intervalMs, int dir) { return new OutputCmd(Type.STEP_RUN, intervalMs, dir, null, null, null, null); }
    /** 연속 회전을 바로 멈추고 코일을 끈다. */
    public static OutputCmd stepStop() { return new OutputCmd(Type.STEP_STOP, 0, 0, null, null, null, null); }
    /** 판 시작 티켓 받기 (READY). round = 엔진의 판 번호 (늦게 온 티켓이 다음 판에 붙지 않게). */
    public static OutputCmd ticketFetch(String cat, int round) { return new OutputCmd(Type.TICKET_FETCH, round, 0, cat, null, null, null); }
    /** 기록 한 건 보내기 (큐에 넣고 뒤에서 보냄). */
    public static OutputCmd recordSubmit(Record r) { return new OutputCmd(Type.RECORD_SUBMIT, 0, 0, null, null, null, r); }
    /** RECORDS 화면: 서버의 상위 목록 다시 받기. */
    public static OutputCmd recordsFetch() { return new OutputCmd(Type.RECORDS_FETCH, 0, 0, null, null, null, null); }
    /** 닉네임 입력 창 띄우기 (화면 키보드). 결과는 GameEvent.nickname. */
    public static OutputCmd namePrompt(String prefill) { return new OutputCmd(Type.NAME_PROMPT, 0, 0, prefill, null, null, null); }
    /** 진동 조정 파일에 저장 (다이얼 시험 모드에서 버튼으로 바꾼 값). */
    public static OutputCmd vibSave(String text) { return new OutputCmd(Type.VIB_SAVE, 0, 0, text, null, null, null); }

    @Override public String toString() {
        switch (type) {
            case LCD_SHOW: return "LCD[" + s1 + "|" + s2 + "]";
            case FND_SHOW: return "FND[" + s1 + "]";
            case SOUND: return "SOUND[" + sound + "]";
            case VIB_PATTERN: return type + "(" + a + "," + b + "," + c + "," + d + ")";
            case VIB_TICK: return c > 1 ? type + "(" + a + "," + b + "," + c + "," + d + ")" : type + "(" + a + "," + b + ")";
            default: return type + "(" + a + "," + b + ")";
        }
    }
}
