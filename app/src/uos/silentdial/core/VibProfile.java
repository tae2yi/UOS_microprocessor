package uos.silentdial.core;

/**
 * 정답과의 거리 d → 진동 (game-schema.md §5.5, 12/04 보드 체험으로 정한 값).
 * 모든 프로필에서 칸을 넘을 때마다 틱(세기 100%)이 오고, P1~P3은 정답 근처에서 연속 진동,
 * P4는 연속 진동 없이 틱 길이로만 거리를 알려 준다.
 */
public enum VibProfile {
    //   far   low   mid  | 연속 세기 low mid hit | 틱 길이 far low mid hit
    P1(10, 3, 1, 25, 35, 45, 10, 10, 10, 10),
    P2(10, 3, 1, 25, 35, 35, 10, 10, 10, 10),
    P3(12, 5, 1, 25, 30, 30, 10, 10, 10, 10),
    P4(10, 3, 1, 0, 0, 0, 10, 14, 18, 22);

    private final int farFrom, lowFrom, midFrom;
    private final int lowDuty, midDuty, hitDuty;
    private final int farTick, lowTick, midTick, hitTick;

    VibProfile(int farFrom, int lowFrom, int midFrom, int lowDuty, int midDuty, int hitDuty,
               int farTick, int lowTick, int midTick, int hitTick) {
        this.farFrom = farFrom; this.lowFrom = lowFrom; this.midFrom = midFrom;
        this.lowDuty = lowDuty; this.midDuty = midDuty; this.hitDuty = hitDuty;
        this.farTick = farTick; this.lowTick = lowTick; this.midTick = midTick; this.hitTick = hitTick;
    }

    /** 다이얼을 멈춰 있어도 계속되는 진동 세기 0..100. */
    public int duty(int d) {
        if (d >= farFrom) return 0;
        if (d >= lowFrom) return lowDuty;
        if (d >= midFrom) return midDuty;
        return hitDuty;
    }

    /** 정답 근처에서 연속 진동이 있는지 (P4는 틱 길이로만 알려 줌). */
    public boolean continuous() { return lowDuty > 0 || midDuty > 0 || hitDuty > 0; }

    /** 칸을 넘을 때 틱 길이 ms. */
    public int tickMs(int d) {
        if (d >= farFrom) return farTick;
        if (d >= lowFrom) return lowTick;
        if (d >= midFrom) return midTick;
        return hitTick;
    }

    /** 청진기 사용 중에는 한 단계 쉬운 프로필 (P2→P1, P3→P2, P4→P2). */
    public VibProfile easier() {
        switch (this) {
            case P2: return P1;
            case P3: return P2;
            case P4: return P2;
            default: return P1;
        }
    }
}
