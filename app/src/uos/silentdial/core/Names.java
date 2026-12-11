package uos.silentdial.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 닉네임 규칙 (web-server/PLAN.md §4.4, 서버 api/names.py와 같게): 대문자 A-Z·0-9, 2~10자, 예약어 아님, 금칙어 없음.
 * 금칙어는 서버와 같은 파일(web-server/api/blocklist.txt, 빌드가 assets/blocklist.txt로 복사)을 load로 넣는다.
 * 보통 줄 = 부분 문자열, '='로 시작 = 이름 전체가 같을 때만. 숫자를 글자로 바꾼 꼴(0→O 1→I 3→E 4→A 5→S 7→T 8→B)도 본다.
 */
public final class Names {
    private Names() {}

    public static final int MIN = 2, MAX = 10;
    private static final Set<String> RESERVED = new HashSet<String>(Arrays.asList("ADMIN", "SYSTEM", "NULL", "NONE", "ANON", "HQ",
            "GUARD", "ROOT", "SERVER", "MOD", "MODERATOR", "OWNER", "STAFF", "OFFICIAL", "SILENTDIAL"));
    private static volatile List<String> sub = new ArrayList<String>();
    private static volatile Set<String> exact = new HashSet<String>();

    /** 금칙어 파일 내용. 없으면 금칙어 검사 없이 형식·예약어만. */
    public static void load(String text) {
        List<String> s = new ArrayList<String>();
        Set<String> e = new HashSet<String>();
        if (text != null) for (String line : text.split("\n")) {
            String w = line.trim().toUpperCase(java.util.Locale.US);
            if (w.isEmpty() || w.startsWith("#")) continue;
            if (w.startsWith("=")) e.add(w.substring(1).trim()); else s.add(w);
        }
        sub = s; exact = e;
    }

    public static String normalize(String raw) { return raw == null ? "" : raw.trim().toUpperCase(java.util.Locale.US); }

    /** 문제가 없으면 null, 있으면 "FORMAT" / "RESERVED" / "BLOCKED". */
    public static String problem(String name) {
        if (name == null || name.length() < MIN || name.length() > MAX) return "FORMAT";
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (!(c >= 'A' && c <= 'Z') && !(c >= '0' && c <= '9')) return "FORMAT";
        }
        if (RESERVED.contains(name)) return "RESERVED";
        String plain = name.replace('0', 'O').replace('1', 'I').replace('3', 'E').replace('4', 'A').replace('5', 'S')
                .replace('7', 'T').replace('8', 'B');
        List<String> s = sub; Set<String> e = exact;
        for (String form : new String[] { name, plain }) {
            if (e.contains(form)) return "BLOCKED";
            for (String w : s) if (form.contains(w)) return "BLOCKED";
        }
        return null;
    }
}
