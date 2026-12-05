package uos.silentdial.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import uos.silentdial.core.Types.Difficulty;
import uos.silentdial.core.Types.HintKind;

import static uos.silentdial.core.Types.*;

/**
 * 판이 시작될 때 정답과 시드로 힌트를 만들어 objects.csv의 hint 자리에 넣는다 (game-schema.md §5.9).
 * 글씨는 그림에 없고, 앱이 inspect.csv 사각형에 text를 그린다. LCD에는 memo가 남는다.
 */
public final class MapHints {
    private MapHints() {}

    public static final class Hint {
        public final String objId, lock;   // lock: S1, M, K, PATROL, DECOY
        public final HintKind kind;
        public final String memo;          // LCD 1줄 (16자 이내), DECOY는 null
        public final String text;          // 화면 글씨 (영어)
        public final boolean real;         // DECOY는 false (hintCount에 안 셈)
        public final int digit;            // 이 힌트가 가리키는 숫자 순서 (RELATION·키패드는 -1)

        Hint(String objId, String lock, HintKind kind, String memo, String text, boolean real, int digit) {
            this.objId = objId; this.lock = lock; this.kind = kind; this.memo = memo; this.text = text; this.real = real; this.digit = digit;
        }

        /** 금고 화면 LCD에 붙이는 짧은 꼴 (자물쇠 id 뺀 memo). */
        public String body() { return memo == null ? "" : memo.substring(memo.indexOf(' ') + 1); }
    }

    /** 난이도별 자리 채우는 순서 (§5.9 표). [난이도][0=S1, 1=M] */
    private static final HintKind[][][] KINDS = {
            { { HintKind.RANGE, HintKind.DIGIT }, { HintKind.RANGE, HintKind.DIGIT } },
            { { HintKind.RANGE, HintKind.DIGIT }, { HintKind.RANGE, HintKind.RELATION } },
            { { HintKind.DIGIT, HintKind.EXCLUDE }, { HintKind.RELATION, HintKind.EXCLUDE } },
            { { HintKind.EXCLUDE, HintKind.RANGE }, { HintKind.RELATION, HintKind.EXCLUDE } },
    };

    private static final String[] DECOY_LINES = {
            "Glad you made it, kid.",
            "Some doors should stay shut.",
            "Mind the dust. It remembers.",
            "Not everything here is a clue.",
            "Coffee first. Safes later.",
    };

    /** 키 이름 (화면은 화살표, LCD는 글자). 버튼 id 순서: 1 C, 2 U, 3 R, 4 D, 5 L. */
    public static String keyLetter(int id) { return "?CURDL".substring(id, id + 1); }
    public static String keyGlyph(int id) { return id == BTN_CENTER ? "●" : id == BTN_UP ? "↑" : id == BTN_RIGHT ? "→" : id == BTN_DOWN ? "↓" : "←"; }
    /** 키패드 배치 순서 (위, 왼쪽, 가운데, 오른쪽, 아래) — 지문 메모를 순서 정보 없이 쓰기 위함. */
    public static final int[] LAYOUT = { BTN_UP, BTN_LEFT, BTN_CENTER, BTN_RIGHT, BTN_DOWN };

    /**
     * @return 물건 id → 힌트 (표 순서). 키패드 지문(SMUDGE)은 물건이 아니라 "s_keypad" 열쇠로 넣는다.
     */
    public static Map<String, Hint> generate(MapData map, int[] small, int[] main, int[] keypad, Difficulty d, Random r) {
        Map<String, Hint> out = new LinkedHashMap<String, Hint>();
        int di = d.ordinal();
        fill(out, map.withHint("S1"), "S1", small, KINDS[di][0], HINT_WIDTH(di), r);
        fill(out, map.withHint("M"), "M", main, KINDS[di][1], HINT_WIDTH(di), r);
        if (keypad != null) {
            StringBuilder letters = new StringBuilder(), glyphs = new StringBuilder();
            for (int i = 0; i < keypad.length; i++) {
                if (i > 0) { letters.append('>'); glyphs.append("   "); }
                letters.append(keyLetter(keypad[i]));
                glyphs.append(i + 1).append(' ').append(keyGlyph(keypad[i]));
            }
            for (MapData.Obj o : map.withHint("K"))
                out.put(o.id, new Hint(o.id, "K", HintKind.ORDER, "K " + letters, glyphs.toString(), true, -1));
            StringBuilder sm = new StringBuilder();
            for (int k : LAYOUT) for (int c : keypad) if (c == k) sm.append(keyLetter(k));
            out.put("s_keypad", new Hint("s_keypad", "K", HintKind.SMUDGE, "K " + sm, null, true, -1));
        }
        for (MapData.Obj o : map.withHint("PATROL"))
            out.put(o.id, new Hint(o.id, "PATROL", HintKind.PATROL, "PATROL ROUTE", "Patrol: corridor > workroom > corridor > storage", true, -1));
        List<String> lines = new ArrayList<String>();
        for (String s : DECOY_LINES) lines.add(s);
        for (MapData.Obj o : map.withHint("DECOY")) {
            String line = lines.remove(r.nextInt(lines.size()));
            out.put(o.id, new Hint(o.id, "DECOY", HintKind.DECOY, null, line, false, -1));
        }
        return out;
    }

    private static int HINT_WIDTH(int di) { return GameConfig.HINT_RANGE_WIDTH[di]; }

    private static void fill(Map<String, Hint> out, List<MapData.Obj> slots, String lock, int[] code, HintKind[] kinds, int width, Random r) {
        for (int i = 0; i < slots.size(); i++) {
            HintKind k = kinds[Math.min(i, kinds.length - 1)];
            int digit = Math.min(i, code.length - 1);
            if (k == HintKind.RELATION && code.length < 2) k = HintKind.DIGIT;
            out.put(slots.get(i).id, make(slots.get(i).id, lock, k, code, digit, width, r));
        }
    }

    static Hint make(String objId, String lock, HintKind k, int[] code, int digit, int width, Random r) {
        boolean two = code.length > 1;
        String tag = two ? (digit + 1) + ":" : "";
        String nth = two ? (digit == 0 ? "1st " : "2nd ") : "";
        int v = code[digit];
        switch (k) {
            case RANGE: {
                int lo = v - r.nextInt(width);
                lo = Math.max(0, Math.min(GameConfig.DIAL_MAX + 1 - width, lo));
                int hi = lo + width - 1;
                return new Hint(objId, lock, k, lock + " " + tag + two(lo) + "-" + two(hi), nth + lo + " ~ " + hi, true, digit);
            }
            case DIGIT:
                return new Hint(objId, lock, k, lock + " " + tag + "_" + (v % 10), nth + "ends in " + (v % 10), true, digit);
            case RELATION: {
                if (r.nextBoolean()) {
                    int sum = code[0] + code[1];
                    return new Hint(objId, lock, k, lock + " +" + sum, "1st + 2nd = " + sum, true, -1);
                }
                boolean gt = code[1] > code[0];
                return new Hint(objId, lock, k, lock + " 1" + (gt ? "<" : ">") + "2", gt ? "2nd is bigger" : "1st is bigger", true, -1);
            }
            case EXCLUDE: {
                // 답이 없는 쪽 구간 (열쇠공 메모). 아래쪽 여유가 크면 "X 아래는 다 해 봄"
                if (v >= 30) {
                    int x = Math.max(10, (v - 2 - r.nextInt(10)) / 10 * 10);
                    return new Hint(objId, lock, k, lock + " " + tag + "!<" + x, nth + "tried all below " + x, true, digit);
                }
                int x = Math.min(90, ((v + 2 + r.nextInt(10)) + 9) / 10 * 10);
                return new Hint(objId, lock, k, lock + " " + tag + "!>" + x, nth + "tried all above " + x, true, digit);
            }
            default:
                return new Hint(objId, lock, HintKind.DIGIT, lock + " " + tag + "_" + (v % 10), nth + "ends in " + (v % 10), true, digit);
        }
    }

    private static String two(int v) { return v < 10 ? "0" + v : String.valueOf(v); }
}
