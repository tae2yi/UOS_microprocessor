package uos.silentdial.gfx;

import android.graphics.Bitmap;

/**
 * 맵 버전 화면을 GL(SceneRenderer)과 Canvas(CanvasView) 양쪽에 같은 순서로 그리기 위한 최소 그리기 도구.
 * 좌표는 논리 800×1280. 그림 이름은 assets/art/<name>.png. 없는 그림은 그리지 않고 has()가 false.
 */
interface Painter {
    boolean has(String name);
    int width(String name);
    int height(String name);

    /** 그림 전체를 사각형에. argb는 곱할 색(0xffffffff = 그대로), 알파는 argb의 알파. */
    void image(String name, float x, float y, float w, float h, int argb);

    /** 그림 일부(스프라이트 칸)를 사각형에. */
    void imageSrc(String name, int sx, int sy, int sw, int sh, float x, float y, float w, float h, int argb);

    /** 중심 (cx, cy), 시계 방향 deg 회전. */
    void imageRotated(String name, float cx, float cy, float w, float h, float deg, int argb);

    /** 바뀌는 비트맵 (힌트 글씨, 무전기 표시창). key가 같고 version이 같으면 다시 올리지 않는다. */
    void bitmap(String key, int version, Bitmap b, float cx, float cy, float w, float h, float deg, float alpha);

    void rect(float x, float y, float w, float h, int argb);

    /** 굵기 width의 선 (회전한 사각형). */
    void line(float x1, float y1, float x2, float y2, float width, int argb);

    /** 고리 (소음 원). */
    void ring(float cx, float cy, float r, int argb);

    /** 장면을 손전등 빛으로 덮을 준비: 이후 그리는 것은 endLit()에서 한꺼번에 빛을 입는다. lightOn=false면 흑백. */
    void beginLit(boolean lightOn);

    /** beginLit 이후 그린 장면에 어둠·손전등·흑백을 입혀 화면에 낸다. */
    void endLit(Light l);

    /** 노멀맵 패스를 받는지 (GL만). true면 MapScene이 같은 순서로 한 번 더 그린다. */
    boolean wantsNormals();

    /** beginLit 이후: 이제부터 그리는 것은 노멀 버퍼로 간다 (평평한 바닥 노멀로 지운 상태에서 시작). */
    void beginNormals();

    /** on이면 이후 그림은 색 대신 rgb 한 색으로, 알파만 그림에서 가져온다 (노멀맵이 없는 물체 = 바닥 노멀). */
    void setFlat(boolean on, int rgb);

    /** 부드러운 타원 (발밑 그림자): 가운데가 argb, 가장자리로 갈수록 투명. */
    void blob(float cx, float cy, float rx, float ry, int argb);

    /** beginLit 이후: on이면 이후 그림을 사람으로 표시한다. 빛 합성에서 사람 그림자는 사람 위에 생기지 않는다. */
    void setPerson(boolean on);

    /** 확대 화면(조사·키패드·무전기)용 단순 효과: 흑백 g, 어둡게 d (0..1). 다음 그리기부터 적용. */
    void setDim(float gray, float dark);

    final class Light {
        float px, py, pdx, pdy;      // 손전등 위치(렌즈)와 방향 (단위 벡터)
        float footX, footY, gFootX, gFootY;   // 노멀맵 조명·사람 그림자용: 빛이 선 바닥 위치 (발)
        float pLensVis, gLensVis;    // 렌즈 반짝임이 보이는지 (등을 보이면 몸에 가려 0)
        float bodyX, bodyY;          // 둘레 빛의 가운데 (몸)
        boolean on;                  // 플레이어 손전등 켜짐
        boolean guard;               // 경비원이 같은 방
        float gx, gy, gdx, gdy;      // 경비원 손전등 위치와 방향
        float red;                   // 탈출 중 붉은 톤 0..1
        float fade;                  // 문 지날 때 검게 0..1
    }
}
