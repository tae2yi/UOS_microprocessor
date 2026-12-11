package uos.silentdial.core;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;

/**
 * 진동 수치 전부 (12/08 사용자 결정: 실습실 보드에서 실측해 바꿀 값이라 한 곳에 모으고, 재빌드 없이 바꾼다).
 *
 * 다이얼 프로필 P1~P4 (game-schema §5.5), 드릴 해머 패턴, 철사 고정·해제, 쓸기 틱, 유리 파손·금고 개방 단발 패턴이 여기 있고
 * GameEngine·VibProfile·소리(AudioDirector)는 여기서 읽기만 한다. 다른 곳에 진동 수치를 직접 쓰지 않는다.
 *
 * 바꾸는 법: {@link #dump()}와 같은 꼴의 글(key=숫자,숫자,…)을 {@link #apply(Properties)}에 넣으면 그 키만 덮어쓴다.
 * 보드에서는 hw/Hub가 /sdcard/silentdial/vib.properties (없으면 /data/local/tmp/silentdial_vib.properties)를 읽는다
 * (app/README.md "진동 조정", 기본값 예시 app/vib.properties.example = dump()).
 * 값은 엔진 스레드만 읽고 쓴다 (Hub가 엔진 스레드에서 적용).
 */
public final class VibTuning {
    private VibTuning() {}

    /** 값 하나의 종류와 허용 범위. m = 켜는 ms, o = 끄는 ms, d = 세기 %, r = 반복 횟수, z = 다이얼 거리 칸, t = 틱 ms. */
    private static int min(char kind) { return kind == 'm' || kind == 'r' || kind == 't' ? 1 : 0; }
    private static int max(char kind) {
        switch (kind) {
            case 'm': case 'o': return 2000;
            case 'd': return 100;
            case 'r': return 50;
            case 'z': return GameConfig.DIAL_MAX;
            default: return 200;   // t
        }
    }

    private static final class Item {
        final String key, kinds;
        final String[] notes;      // dump()에서 이 줄 위에 붙는 설명 (없으면 빈 배열)
        final int[] def, val;

        Item(String key, String kinds, String[] notes, int[] def) {
            this.key = key; this.kinds = kinds; this.notes = notes; this.def = def; this.val = def.clone();
        }
    }

    private static final List<Item> ITEMS = new ArrayList<Item>();
    private static final String[] NONE = {};

    private static int[] item(String key, String kinds, String[] notes, int... def) {
        Item it = new Item(key, kinds, notes, def);
        ITEMS.add(it);
        return it.val;
    }

    // =====================================================================
    // 기본값 (12/04 보드 체험으로 정한 다이얼 값 + 12/08 잠정값). 순서 = dump() 순서
    // =====================================================================

    // ---- 다이얼: 정답과의 거리 d(칸) → 연속 진동 세기, 칸을 넘을 때 틱 길이 ----
    private static final int[][] ZONE = new int[4][], DUTY = new int[4][], TICK = new int[4][];
    static {
        String[] head = {
                "",
                "# ---- 다이얼 (금고 숫자 찾기, 프로필 p1~p4. EASY = p1·p2, HARD·DEMO 메인 금고 = p4) ----",
                "# zone = 정답과의 거리(칸) 경계 far,low,mid: 거리가 far 이상이면 연속 진동 없음, low 이상 / mid 이상 / 그보다 가까움(정답)",
                "# duty = 다이얼을 멈춰도 계속되는 진동 세기 % low,mid,정답 (0 = 없음. p4는 모두 0 = 틱 길이로만 알려 줌)",
                "# tick = 칸을 넘을 때 틱 길이 ms: far 밖,low,mid,정답",
        };
        int[][] z = { { 10, 3, 1 }, { 10, 3, 1 }, { 12, 5, 1 }, { 10, 3, 1 } };
        int[][] d = { { 25, 35, 45 }, { 25, 35, 35 }, { 25, 30, 30 }, { 0, 0, 0 } };
        // p4 틱: 12/11 보드 시험으로 간격 4 → 6ms (10,14,18,22 → 10,16,22,28). 데모 메인 금고가 p4
        int[][] t = { { 10, 10, 10, 10 }, { 10, 10, 10, 10 }, { 10, 10, 10, 10 }, { 10, 16, 22, 28 } };
        for (int p = 0; p < 4; p++) {
            ZONE[p] = item("p" + (p + 1) + ".zone", "zzz", p == 0 ? head : NONE, z[p]);
            DUTY[p] = item("p" + (p + 1) + ".duty", "ddd", NONE, d[p]);
            TICK[p] = item("p" + (p + 1) + ".tick", "tttt", NONE, t[p]);
        }
    }
    private static final int[] TICK_DUTY = item("tick.duty", "d", new String[] { "# 다이얼 틱의 세기 % (12/11 보드 시험으로 100 → 85)" }, 85);

    // ---- 드릴: 방아쇠를 누르는 동안 반복되는 해머 타격 (켜는 ms, 끄는 ms, 세기 %) ----
    /** 드릴 패턴 번호 ({@link #drill}). */
    public static final int DRILL_UNDER = 0, DRILL_IN = 1, DRILL_OVER = 2, DRILL_FREE = 3;
    private static final int[][] DRILL = {
            item("drill.under", "mod", new String[] {
                    "",
                    "# ---- 드릴 (메인 금고 1단계): 방아쇠를 누르는 동안 반복되는 해머 타격. on_ms,off_ms,세기% ----",
                    "# under = 강도가 녹색 구간보다 약함 (헛돎) / in = 구간 안 (파고듦) / over = 너무 셈 (과열) / free = 관통 뒤 헛돎 (바로 놓아야 함)",
            }, 12, 90, 60),
            item("drill.in", "mod", NONE, 28, 42, 100),
            item("drill.over", "mod", NONE, 40, 20, 100),
            item("drill.free", "mod", NONE, 10, 10, 100),
    };
    private static final int[] DRILL_OVERHEAT = item("drill.overheat", "td",
            new String[] { "# drill.overheat = 과열로 드릴이 꺼지고 잠길 때 한 번: ms,세기%" }, 150, 100);

    // ---- 철사 (PICK). 찔러 볼 때의 진동은 없앰 (12/09: DIAL 틱과 겹침 → 소리 높이·스텝모터·화면 막대로). 고정·해제 때만 ----
    private static final int[] PICK_SET = item("pick.set", "td", new String[] {
            "",
            "# ---- 철사 (메인 금고 3단계). 찔러 볼 때는 진동 없음 (소리 높이·스텝모터·화면 막대로 알림) ----",
            "# pick.set = 철사가 고정될 때 한 번: ms,세기%",
    }, 60, 100);
    private static final int[] PICK_RELEASE = item("pick.release", "mord",
            new String[] { "# pick.release = 마지막 철사로 보조 걸쇠가 풀릴 때: on_ms,off_ms,반복,세기%" }, 50, 60, 3, 100);

    // ---- 쓸기, 유리, 개방 ----
    private static final int[] BRUSH_TICK = item("brush.tick", "td", new String[] {
            "",
            "# ---- 그 밖의 단발 ----",
            "# brush.tick = 쇳가루를 좌·우 버튼으로 쓸 때마다: ms,세기%",
    }, 12, 70);
    private static final int[] GLASS = item("glass", "mord", new String[] { "# glass = 보호 유리 파손: on_ms,off_ms,반복,세기%" }, 120, 60, 3, 100);
    private static final int[] OPEN_BOLT = item("open.bolt", "mord",
            new String[] { "# open.bolt = 메인 금고 빗장이 풀릴 때 / open.door = 문이 열리기 시작할 때: on_ms,off_ms,반복,세기%" }, 80, 0, 1, 100);
    private static final int[] OPEN_DOOR = item("open.door", "mord", NONE, 30, 50, 4, 60);

    private static final String[] HEADER = {
            "# 사일런트 다이얼 진동 조정값 (app/vib.properties.example = core/VibTuning.dump() 의 기본값)",
            "# 쓰는 법은 app/README.md \"진동 조정\". 숫자만 고쳐 보드에 넣으면 1초 안에 적용된다 (재빌드·재시작 없음).",
            "# 줄을 지우거나 #으로 막으면 그 값은 기본값. 모르는 키와 범위 밖 값은 무시하고 logcat(SilentDial)에 경고를 남긴다.",
            "# 범위: 세기 0..100, on_ms 1..2000, off_ms 0..2000, 반복 1..50, 틱 ms 1..200, zone 0..99 (far >= low >= mid >= 1)",
    };

    // =====================================================================
    // 읽기 (엔진)
    // =====================================================================

    /** 다이얼: 멈춰 있어도 계속되는 진동 세기 0..100. profile = VibProfile.ordinal(). */
    public static int dialDuty(int profile, int d) {
        int[] z = ZONE[profile], v = DUTY[profile];
        return d >= z[0] ? 0 : d >= z[1] ? v[0] : d >= z[2] ? v[1] : v[2];
    }

    /** 다이얼: 칸을 넘을 때 틱 길이 ms. */
    public static int dialTickMs(int profile, int d) {
        int[] z = ZONE[profile], v = TICK[profile];
        return d >= z[0] ? v[0] : d >= z[1] ? v[1] : d >= z[2] ? v[2] : v[3];
    }

    public static boolean dialContinuous(int profile) {
        int[] v = DUTY[profile];
        return v[0] > 0 || v[1] > 0 || v[2] > 0;
    }

    /** 다이얼 틱의 세기. */
    public static int tickDuty() { return TICK_DUTY[0]; }

    /** 프로필 가운데 가장 짧은 틱 (소리가 "보통 틱"으로 삼는 길이). */
    public static int baseTickMs() {
        int m = Integer.MAX_VALUE;
        for (int[] v : TICK) for (int x : v) if (x < m) m = x;
        return m;
    }

    /** 가장 긴 틱 − 가장 짧은 틱 (소리가 틱 길이를 높낮이로 옮길 때의 폭). 0이면 1. */
    public static int tickSpanMs() {
        int m = 0;
        for (int[] v : TICK) for (int x : v) if (x > m) m = x;
        return Math.max(1, m - baseTickMs());
    }

    /** 드릴 해머 패턴: 다른 명령이 올 때까지 반복. state = DRILL_UNDER … DRILL_FREE. */
    public static OutputCmd drill(int state) {
        int[] v = DRILL[state];
        return OutputCmd.vibPattern(v[0], v[1], 0, v[2]);
    }

    /** 드릴 과열 잠금 순간 한 번. */
    public static OutputCmd drillOverheat() { return OutputCmd.vibTick(DRILL_OVERHEAT[0], DRILL_OVERHEAT[1]); }
        public static OutputCmd pickSet() { return OutputCmd.vibTick(PICK_SET[0], PICK_SET[1]); }
    public static OutputCmd pickRelease() { return shot(PICK_RELEASE); }
    public static OutputCmd brushTick() { return OutputCmd.vibTick(BRUSH_TICK[0], BRUSH_TICK[1]); }
    public static OutputCmd glass() { return shot(GLASS); }
    public static OutputCmd openBolt() { return shot(OPEN_BOLT); }
    public static OutputCmd openDoor() { return shot(OPEN_DOOR); }

    private static OutputCmd shot(int[] v) { return OutputCmd.vibPattern(v[0], v[1], v[2], v[3]); }

    // =====================================================================
    // 바꾸기
    // =====================================================================

    /** 모두 기본값으로. */
    public static void reset() {
        for (Item it : ITEMS) System.arraycopy(it.def, 0, it.val, 0, it.def.length);
    }

    /**
     * key=숫자,숫자,… 로 값을 덮어쓴다. 없는 키는 그대로 둔다.
     * 모르는 키, 숫자 개수가 다른 줄, 범위 밖 값은 무시하고 (그 키 전체를 그대로 둠) 경고 글을 돌려준다.
     * @return 경고 목록 (없으면 빈 목록)
     */
    public static List<String> apply(Properties p) {
        List<String> warn = new ArrayList<String>();
        List<String> keys = new ArrayList<String>(p.stringPropertyNames());
        Collections.sort(keys);
        for (String key : keys) {
            Item it = find(key);
            if (it == null) { warn.add(key + ": unknown key"); continue; }
            String why = set(it, p.getProperty(key));
            if (why != null) warn.add(key + ": " + why);
        }
        return warn;
    }

    /** 파일 내용(글)을 그대로. 맨 앞 BOM은 버린다 (메모장으로 저장한 파일). 읽을 수 없으면 경고 한 줄. */
    public static List<String> applyText(String text) {
        Properties p = new Properties();
        if (text.length() > 0 && text.charAt(0) == '﻿') text = text.substring(1);
        try { p.load(new StringReader(text)); }
        catch (IOException e) { return single("cannot parse: " + e); }
        catch (IllegalArgumentException e) { return single("cannot parse: " + e); }   // 잘못된 \\u 이스케이프
        return apply(p);
    }

    private static List<String> single(String s) {
        List<String> l = new ArrayList<String>();
        l.add(s);
        return l;
    }

    private static Item find(String key) {
        for (Item it : ITEMS) if (it.key.equals(key)) return it;
        return null;
    }

    /** @return 안 받은 까닭 (받았으면 null) */
    private static String set(Item it, String value) {
        String[] parts = value.trim().split("\\s*,\\s*");
        int n = it.def.length;
        if (parts.length != n) return "needs " + n + " numbers, got \"" + value.trim() + "\"";
        int[] v = new int[n];
        for (int i = 0; i < n; i++) {
            try { v[i] = Integer.parseInt(parts[i]); }
            catch (NumberFormatException e) { return "not a number: \"" + parts[i] + "\""; }
            char k = it.kinds.charAt(i);
            if (v[i] < min(k) || v[i] > max(k)) return "value " + v[i] + " out of range " + min(k) + ".." + max(k);
        }
        if (it.kinds.charAt(0) == 'z' && !(v[0] >= v[1] && v[1] >= v[2] && v[2] >= 1)) return "zone must be far >= low >= mid >= 1";
        System.arraycopy(v, 0, it.val, 0, n);
        return null;
    }

    /** 지금 값 전부를 apply()가 읽는 꼴로 (설명 줄 포함, 줄 끝 \n). 기본값일 때 app/vib.properties.example 과 같다. */
    public static String dump() { return dump(true); }

    /** notes=false면 설명 없이 key=값 줄만 (logcat용). */
    public static String dump(boolean notes) {
        StringBuilder b = new StringBuilder(1400);
        if (notes) for (String h : HEADER) b.append(h).append('\n');
        for (Item it : ITEMS) {
            if (notes) for (String c : it.notes) b.append(c).append('\n');
            b.append(it.key).append('=');
            for (int i = 0; i < it.val.length; i++) { if (i > 0) b.append(','); b.append(it.val[i]); }
            b.append('\n');
        }
        return b.toString();
    }
}
