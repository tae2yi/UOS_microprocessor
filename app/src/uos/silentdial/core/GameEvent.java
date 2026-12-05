package uos.silentdial.core;

/** 센서·버튼 스레드 → GameEngine 입력 (game-schema.md §4.1). 불변. */
public final class GameEvent {
    public enum Type { DIAL_CHANGED, DIAL_IDLE, LIGHT_COVERED, LIGHT_EXPOSED, BREATH_DETECTED, CLIMATE_SAMPLE, BUTTON, TICK, TOUCH }

    /** TOUCH 종류 (UI 스레드의 화면 터치, §8.1·§8.4). */
    public static final int TOUCH_PAUSE = 1, TOUCH_PRESENTATION = 2;

    public final Type type;
    public final long tMs;     // SystemClock.uptimeMillis() 기준
    public final int a, b, c;  // DIAL: a=value / LIGHT: a=raw / BUTTON: a=id, b=pressed(1/0), c=kernelDriver(1/0)
    public final float f;      // DIAL: speed 칸/초 / BREATH, CLIMATE: rh

    private GameEvent(Type type, long tMs, int a, int b, int c, float f) {
        this.type = type; this.tMs = tMs; this.a = a; this.b = b; this.c = c; this.f = f;
    }

    public static GameEvent dial(long t, int value, float speed) { return new GameEvent(Type.DIAL_CHANGED, t, value, 0, 0, speed); }
    public static GameEvent dialIdle(long t) { return new GameEvent(Type.DIAL_IDLE, t, 0, 0, 0, 0); }
    public static GameEvent light(long t, boolean covered, int raw) {
        return new GameEvent(covered ? Type.LIGHT_COVERED : Type.LIGHT_EXPOSED, t, raw, 0, 0, 0);
    }
    public static GameEvent breath(long t, float rh, float baseline) { return new GameEvent(Type.BREATH_DETECTED, t, 0, 0, 0, rh - baseline); }
    public static GameEvent climate(long t, float rh, float tempC) { return new GameEvent(Type.CLIMATE_SAMPLE, t, Math.round(tempC * 10), 0, 0, rh); }
    /** kernelDriver=false면 기존 드라이버(눌림만 옴, 길게 누르기 판정 불가). */
    public static GameEvent button(long t, int id, boolean pressed, boolean kernelDriver) {
        return new GameEvent(Type.BUTTON, t, id, pressed ? 1 : 0, kernelDriver ? 1 : 0, 0);
    }
    public static GameEvent tick(long t) { return new GameEvent(Type.TICK, t, 0, 0, 0, 0); }
    /** 버튼 드라이버 수정 전 일시정지(화면 구석), 타이틀 왼쪽 위 세 번 터치(발표 모드). */
    public static GameEvent touch(long t, int kind) { return new GameEvent(Type.TOUCH, t, kind, 0, 0, 0); }

    @Override public String toString() { return type + "@" + tMs + "(" + a + "," + b + "," + c + "," + f + ")"; }
}
