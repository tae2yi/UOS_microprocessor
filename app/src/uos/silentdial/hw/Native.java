package uos.silentdial.hw;

/** JNIDriver.c (libsilentdial.so) 입구. 함수 설명은 docs/game-schema.md §7.4. */
public final class Native {
    private Native() {}

    /** open() 결과 비트. */
    public static final int D_VR = 1, D_CDS = 2, D_SHT = 4, D_BTN = 8, D_VIB = 16, D_LED = 32, D_FND = 64,
            D_LCD = 128, D_PIEZO = 256, D_STEP = 512, D_EEPROM = 1024;

    /** 에뮬레이터·일반 폰에서는 라이브러리가 없을 수 있다. 그때는 장치 없이 화면만 돈다. */
    public static final boolean LOADED;
    static {
        boolean ok;
        try { System.loadLibrary("silentdial"); ok = true; }
        catch (Throwable t) { ok = false; }
        LOADED = ok;
    }

    public static native int open(int vrCh, int cdsCh, boolean fndLoop);
    public static native void close();

    public static native int adcRead(int ch);
    /** {rh×10, temp×10}, 실패하면 null. */
    public static native int[] sht20Read();
    /** blocking. out = {id, pressed, tSec, tUsec, kernelDriver}. 1 = 이벤트, -1 = 오류. */
    public static native int buttonWait(int[] out);

    public static native boolean vibKernelPwm();
    public static native void vibDuty(int duty);
    public static native void vibTick(int ms, int duty);
    public static native void vibStop();

    public static native void ledSet(int mask);
    public static native void fndShow(String digits);
    public static native void lcdShow(String line1, String line2);

    /** 1 수정 드라이버(길이 지정), 0 기존(500ms 고정, 블록), -1 모름. */
    public static native int piezoKernel();
    public static native void piezoTone(int note, int ms);
    public static native void stepMove(int steps, int intervalMs);

    public static native byte[] eepromRead(int addr, int len);
    public static native boolean eepromWrite(int addr, byte[] data);

    public static String describe(int mask) {
        String[] n = { "VR", "CDS", "SHT20", "BTN", "VIB", "LED", "FND", "LCD", "PIEZO", "STEP", "EEPROM" };
        StringBuilder ok = new StringBuilder(), miss = new StringBuilder();
        for (int i = 0; i < n.length; i++) ((mask & (1 << i)) != 0 ? ok : miss).append(n[i]).append(' ');
        return "ok: " + ok.toString().trim() + (miss.length() > 0 ? " / missing: " + miss.toString().trim() : "");
    }
}
