package uos.silentdial.gfx;

import android.graphics.Typeface;

/** Overlay가 불러온 글꼴을 HUD·안내 칩도 같이 쓰려고 둔 자리 (렌더 쪽에서만 읽음). 못 불러왔으면 null. */
final class Fonts {
    static Typeface condSemi, condMed, mono, serif;

    private Fonts() {}

    static Typeface or(Typeface t, Typeface fallback) { return t != null ? t : fallback; }
}
