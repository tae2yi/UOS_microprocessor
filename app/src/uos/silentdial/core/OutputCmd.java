package uos.silentdial.core;

/** GameEngine → OutputThread 출력 명령 (game-schema.md §4.2). 불변. */
public final class OutputCmd {
    public enum Type { VIB_LEVEL, VIB_TICK, VIB_STOP, LED_SET, FND_SHOW, LCD_SHOW, PIEZO, PIEZO_TONE, STEP_MOVE, EEPROM_SAVE,
        VIB_PATTERN, STEP_RUN, STEP_STOP }

    /** 엔진은 출력을 이 인터페이스로만 낸다 (테스트에서는 목록에 모음). */
    public interface Sink { void send(OutputCmd c); }

    public final Type type;
    public final int a, b;          // VIB_LEVEL: a=duty / VIB_TICK: a=ms, b=duty / LED: a=mask / STEP: a=steps, b=intervalMs / TONE: a=note, b=ms
    public final int c, d;          // VIB_PATTERN: a=onMs, b=offMs, c=repeat(0 = 무한), d=duty / STEP_RUN: a=intervalMs, b=dir(+1/-1)
    public final String s1, s2;     // FND: s1=6자리 / LCD: s1, s2 (각 16자)
    public final Types.Sound sound; // PIEZO
    public final byte[] data;       // EEPROM_SAVE: 64바이트 랭킹 블록

    private OutputCmd(Type type, int a, int b, String s1, String s2, Types.Sound sound, byte[] data) {
        this(type, a, b, 0, 0, s1, s2, sound, data);
    }

    private OutputCmd(Type type, int a, int b, int c, int d, String s1, String s2, Types.Sound sound, byte[] data) {
        this.type = type; this.a = a; this.b = b; this.c = c; this.d = d; this.s1 = s1; this.s2 = s2; this.sound = sound; this.data = data;
    }

    public static OutputCmd vibLevel(int duty) { return new OutputCmd(Type.VIB_LEVEL, duty, 0, null, null, null, null); }
    public static OutputCmd vibTick(int ms, int duty) { return new OutputCmd(Type.VIB_TICK, ms, duty, null, null, null, null); }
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
    public static OutputCmd piezo(Types.Sound s) { return new OutputCmd(Type.PIEZO, 0, 0, null, null, s, null); }
    /** 음 하나 (무전 삑, §5.12). 음 번호 0 = C4 … 23 = B5. */
    public static OutputCmd tone(int note, int ms) { return new OutputCmd(Type.PIEZO_TONE, note, ms, null, null, null, null); }
    public static OutputCmd step(int steps, int intervalMs) { return new OutputCmd(Type.STEP_MOVE, steps, intervalMs, null, null, null, null); }
    /**
     * 스텝모터 연속 회전 (드릴). 도는 중에 간격을 바꿔 다시 보내면 속도만 바뀐다. STEP_STOP까지 계속. 큐에 쌓이지 않고 바로 처리된다.
     * intervalMs는 5 이상 (그 아래는 탈조).
     */
    public static OutputCmd stepRun(int intervalMs, int dir) { return new OutputCmd(Type.STEP_RUN, intervalMs, dir, null, null, null, null); }
    /** 연속 회전을 바로 멈추고 코일을 끈다. */
    public static OutputCmd stepStop() { return new OutputCmd(Type.STEP_STOP, 0, 0, null, null, null, null); }
    public static OutputCmd eepromSave(byte[] block) { return new OutputCmd(Type.EEPROM_SAVE, 0, 0, null, null, null, block); }

    @Override public String toString() {
        switch (type) {
            case LCD_SHOW: return "LCD[" + s1 + "|" + s2 + "]";
            case FND_SHOW: return "FND[" + s1 + "]";
            case PIEZO: return "PIEZO[" + sound + "]";
            case VIB_PATTERN: return type + "(" + a + "," + b + "," + c + "," + d + ")";
            default: return type + "(" + a + "," + b + ")";
        }
    }
}
