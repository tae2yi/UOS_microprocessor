package uos.silentdial.core;

/**
 * 정답과의 거리 d → 진동 (game-schema.md §5.5).
 * 모든 프로필에서 칸을 넘을 때마다 틱이 오고, P1~P3은 정답 근처에서 연속 진동,
 * P4는 연속 진동 없이 틱 길이로만 거리를 알려 준다.
 * 수치는 여기 없다: core/VibTuning의 p1~p4 표 (구간 경계, 연속 세기, 틱 길이)를 읽는다 — 재빌드 없이 바꾸는 값.
 */
public enum VibProfile {
    P1, P2, P3, P4,
    /** 데모 메인 금고 전용 (12/17 사용자 결정: P4는 발표에서 너무 어려워 따로 쉽게). P4처럼 틱으로만. */
    P5;

    /** 다이얼을 멈춰 있어도 계속되는 진동 세기 0..100. */
    public int duty(int d) { return VibTuning.dialDuty(ordinal(), d); }

    /** 정답 근처에서 연속 진동이 있는지 (P4는 틱 길이로만 알려 줌). */
    public boolean continuous() { return VibTuning.dialContinuous(ordinal()); }

    /** 칸을 넘을 때 틱 길이 ms. */
    public int tickMs(int d) { return VibTuning.dialTickMs(ordinal(), d); }
}
