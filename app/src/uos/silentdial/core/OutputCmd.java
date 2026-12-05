package uos.silentdial.core;

/** GameEngine → OutputThread 출력 명령 (game-schema.md §4.2). 불변. */
public final class OutputCmd {
    public enum Type { VIB_LEVEL, VIB_TICK, VIB_STOP, LED_SET, FND_SHOW, LCD_SHOW, PIEZO, PIEZO_TONE, STEP_MOVE, EEPROM_SAVE }

    /** 엔진은 출력을 이 인터페이스로만 낸다 (테스트에서는 목록에 모음). */
    public interface Sink { void send(OutputCmd c); }

    public final Type type;
    public final int a, b;          // VIB_LEVEL: a=duty / VIB_TICK: a=ms, b=duty / LED: a=mask / STEP: a=steps, b=intervalMs / TONE: a=note, b=ms
    public final String s1, s2;     // FND: s1=6자리 / LCD: s1, s2 (각 16자)
    public final Types.Sound sound; // PIEZO
    public final byte[] data;       // EEPROM_SAVE: 64바이트 랭킹 블록

    private OutputCmd(Type type, int a, int b, String s1, String s2, Types.Sound sound, byte[] data) {
        this.type = type; this.a = a; this.b = b; this.s1 = s1; this.s2 = s2; this.sound = sound; this.data = data;
    }

    public static OutputCmd vibLevel(int duty) { return new OutputCmd(Type.VIB_LEVEL, duty, 0, null, null, null, null); }
    public static OutputCmd vibTick(int ms, int duty) { return new OutputCmd(Type.VIB_TICK, ms, duty, null, null, null, null); }
    public static OutputCmd vibStop() { return new OutputCmd(Type.VIB_STOP, 0, 0, null, null, null, null); }
    public static OutputCmd led(int mask) { return new OutputCmd(Type.LED_SET, mask, 0, null, null, null, null); }
    public static OutputCmd fnd(String digits) { return new OutputCmd(Type.FND_SHOW, 0, 0, digits, null, null, null); }
    public static OutputCmd lcd(String l1, String l2) { return new OutputCmd(Type.LCD_SHOW, 0, 0, l1, l2, null, null); }
    public static OutputCmd piezo(Types.Sound s) { return new OutputCmd(Type.PIEZO, 0, 0, null, null, s, null); }
    /** 음 하나 (무전 삑, §5.12). 음 번호 0 = C4 … 23 = B5. */
    public static OutputCmd tone(int note, int ms) { return new OutputCmd(Type.PIEZO_TONE, note, ms, null, null, null, null); }
    public static OutputCmd step(int steps, int intervalMs) { return new OutputCmd(Type.STEP_MOVE, steps, intervalMs, null, null, null, null); }
    public static OutputCmd eepromSave(byte[] block) { return new OutputCmd(Type.EEPROM_SAVE, 0, 0, null, null, null, block); }

    @Override public String toString() {
        switch (type) {
            case LCD_SHOW: return "LCD[" + s1 + "|" + s2 + "]";
            case FND_SHOW: return "FND[" + s1 + "]";
            case PIEZO: return "PIEZO[" + sound + "]";
            default: return type + "(" + a + "," + b + ")";
        }
    }
}
