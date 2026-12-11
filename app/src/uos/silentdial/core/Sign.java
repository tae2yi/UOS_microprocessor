package uos.silentdial.core;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 온라인 기록판 서명 (web-server/PLAN.md §4.2, 서버 api/sign.py와 같음). HMAC-SHA256, 소문자 hex.
 * 요청: "SD1\n" + METHOD + "\n" + PATH?QUERY + "\n" + BODY / 응답: "SD1R\n" + PATH?QUERY + "\n" + BODY.
 * 두 쪽이 같은지는 web-server/tests/vectors.json을 Java(CoreTest.recordRules)·Python 테스트가 같이 읽어 확인한다.
 */
public final class Sign {
    private Sign() {}

    public static String request(byte[] key, String method, String pathQuery, byte[] body) {
        return hmac(key, ("SD1\n" + method.toUpperCase(java.util.Locale.US) + "\n" + pathQuery + "\n").getBytes(UTF8), body);
    }

    public static String response(byte[] key, String pathQuery, byte[] body) {
        return hmac(key, ("SD1R\n" + pathQuery + "\n").getBytes(UTF8), body);
    }

    /** 같은 길이 문자열을 시간 차 없이 비교 (서명 확인). */
    public static boolean same(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) return false;
        int d = 0;
        for (int i = 0; i < a.length(); i++) d |= a.charAt(i) ^ b.charAt(i);
        return d == 0;
    }

    private static final java.nio.charset.Charset UTF8 = java.nio.charset.Charset.forName("UTF-8");

    private static String hmac(byte[] key, byte[] head, byte[] body) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key, "HmacSHA256"));
            m.update(head);
            if (body != null) m.update(body);
            byte[] d = m.doFinal();
            StringBuilder s = new StringBuilder(64);
            for (byte x : d) s.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
            return s.toString();
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
