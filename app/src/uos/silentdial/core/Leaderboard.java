package uos.silentdial.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 서버에서 받은 기록판 (RECORDS 화면, 결과 화면). 기록 종류마다 상위 몇 줄 (닉네임별 최고). 바뀌지 않는 값이라 스레드끼리 그대로 넘긴다.
 * 받는 것은 net/RecordSync (서명 확인 뒤), 캐시 파일은 /sdcard/silentdial/top.json.
 */
public final class Leaderboard {
    /** 기록 종류 (서버 cat)와 화면 이름. NORMAL = EASY, HIGH = HARD (GameEngine.levelName). RECORDS 화면의 탭 순서. */
    public static final String[] CATS = { "EASY", "HARD", "VERSUS", "DEMO" };
    public static final String[] LABELS = { "NORMAL", "HIGH", "VERSUS", "DEMO" };

    public static final class Row {
        public final int rank, score;
        public final String nickname;
        public Row(int rank, String nickname, int score) { this.rank = rank; this.nickname = nickname; this.score = score; }
    }

    public static final class Table {
        public final String cat, updatedKst;   // updatedKst: 서버가 만든 "12/11 14:05" (보드 시계는 믿지 않음)
        public final int total;                // 그 종류의 닉네임 수
        public final List<Row> rows;
        public Table(String cat, int total, String updatedKst, List<Row> rows) {
            this.cat = cat; this.total = total; this.updatedKst = updatedKst;
            this.rows = Collections.unmodifiableList(new ArrayList<Row>(rows));
        }
    }

    public static final Leaderboard EMPTY = new Leaderboard(new HashMap<String, Table>());

    private final Map<String, Table> tables;

    public Leaderboard(Map<String, Table> tables) { this.tables = Collections.unmodifiableMap(new HashMap<String, Table>(tables)); }

    /** 없으면 null. */
    public Table table(String cat) { return tables.get(cat); }

    public Leaderboard with(Table t) {
        Map<String, Table> m = new HashMap<String, Table>(tables);
        m.put(t.cat, t);
        return new Leaderboard(m);
    }

    public static String label(String cat) {
        for (int i = 0; i < CATS.length; i++) if (CATS[i].equals(cat)) return LABELS[i];
        return cat;
    }
}
