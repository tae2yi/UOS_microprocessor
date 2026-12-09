package uos.silentdial.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.zip.CRC32;

/** EEPROM 랭킹 Top 5 (game-schema.md §6). 64바이트, 리틀 엔디언, magic 'SDIL' + CRC32. */
public final class Ranking {
    public static final int SIZE = 64, MAX = 5, VERSION = 1;

    public static final class Entry {
        public final String initials;   // 영문 대문자 3자
        public final int safesOpened;   // 0..3
        public final int clearSec;      // 미클리어 0xFFFF
        public final int maxSuspicion;  // 0..100
        public final int flags;         // bit0 힌트, bit1 (예전 청진기, 늘 0), bit2 2인, bit3~4 난이도, bit5 맵, bit6 탈출
        public final int score;         // 0..65535

        public Entry(String initials, int safesOpened, int clearSec, int maxSuspicion, int flags, int score) {
            this.initials = initials; this.safesOpened = safesOpened; this.clearSec = clearSec;
            this.maxSuspicion = maxSuspicion; this.flags = flags; this.score = score;
        }
    }

    private final List<Entry> entries = new ArrayList<Entry>();

    public List<Entry> entries() { return Collections.unmodifiableList(entries); }

    /** 이 점수가 Top 5에 드는지. */
    public boolean qualifies(int score) { return score > 0 && (entries.size() < MAX || score > entries.get(entries.size() - 1).score); }

    public void add(Entry e) {
        entries.add(e);
        Collections.sort(entries, new Comparator<Entry>() {
            public int compare(Entry x, Entry y) { return y.score - x.score; }
        });
        while (entries.size() > MAX) entries.remove(entries.size() - 1);
    }

    public byte[] encode() {
        byte[] b = new byte[SIZE];
        b[0] = 'S'; b[1] = 'D'; b[2] = 'I'; b[3] = 'L';
        b[4] = VERSION; b[5] = (byte) entries.size();
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i); int o = 8 + i * 10;
            for (int k = 0; k < 3; k++) b[o + k] = (byte) (k < e.initials.length() ? e.initials.charAt(k) : ' ');
            b[o + 3] = (byte) e.safesOpened;
            le16(b, o + 4, e.clearSec);
            b[o + 6] = (byte) e.maxSuspicion;
            b[o + 7] = (byte) e.flags;
            le16(b, o + 8, e.score);
        }
        CRC32 crc = new CRC32(); crc.update(b, 0, 0x3C);
        long v = crc.getValue();
        for (int k = 0; k < 4; k++) b[0x3C + k] = (byte) (v >>> (8 * k));
        return b;
    }

    /** magic이나 CRC가 맞지 않으면 빈 랭킹 (보드에는 이전 실습 값이 남아 있음). */
    public static Ranking decode(byte[] b) {
        Ranking r = new Ranking();
        if (b == null || b.length < SIZE || b[0] != 'S' || b[1] != 'D' || b[2] != 'I' || b[3] != 'L' || b[4] != VERSION) return r;
        CRC32 crc = new CRC32(); crc.update(b, 0, 0x3C);
        long v = 0; for (int k = 0; k < 4; k++) v |= (long) (b[0x3C + k] & 0xff) << (8 * k);
        if (v != crc.getValue()) return r;
        int count = Math.min(b[5] & 0xff, MAX);
        for (int i = 0; i < count; i++) {
            int o = 8 + i * 10;
            String ini = new String(new char[] { (char) (b[o] & 0xff), (char) (b[o + 1] & 0xff), (char) (b[o + 2] & 0xff) });
            r.entries.add(new Entry(ini, b[o + 3] & 0xff, u16(b, o + 4), b[o + 6] & 0xff, b[o + 7] & 0xff, u16(b, o + 8)));
        }
        return r;
    }

    private static void le16(byte[] b, int o, int v) { b[o] = (byte) v; b[o + 1] = (byte) (v >>> 8); }
    private static int u16(byte[] b, int o) { return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8; }
}
