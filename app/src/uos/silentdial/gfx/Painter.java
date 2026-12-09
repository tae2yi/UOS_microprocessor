package uos.silentdial.gfx;

import android.graphics.Bitmap;

import uos.silentdial.core.MapCamera;

/**
 * 맵 버전 화면을 GL(SceneRenderer)과 Canvas(CanvasView) 양쪽에 같은 순서로 그리기 위한 최소 그리기 도구.
 * 좌표는 화면 800×1280. 그림 이름은 assets/art/<name>.png. 없는 그림은 그리지 않고 has()가 false.
 * 맵 방은 beginLit → beginRoom → 색 패스 → (노멀 패스) → (깊이 패스) → endLit 순서로 그린다.
 */
interface Painter {
    boolean has(String name);

    /** 곧 쓸 그림을 미리 불러오기 시작 (GL: 배경 스레드에서 디코드해 다음 프레임들에 올림, 렌더 스레드가 멈추지 않음). 그림이 없으면 false. */
    boolean prefetch(String name);

    /** 올려 둔 그림을 내림 (인트로 샷처럼 한 번만 보는 큰 그림). 다시 쓰면 다시 불러온다. */
    void forget(String name);
    int width(String name);
    int height(String name);

    /** 그림 전체를 사각형에. argb는 곱할 색(0xffffffff = 그대로), 알파는 argb의 알파. */
    void image(String name, float x, float y, float w, float h, int argb);

    /** 그림 일부(스프라이트 칸)를 사각형에. */
    void imageSrc(String name, int sx, int sy, int sw, int sh, float x, float y, float w, float h, int argb);

    /** 그림 일부를 실수 좌표로 (천천히 줌·패닝할 때 1px씩 튀지 않게). */
    void imageSrcF(String name, float sx, float sy, float sw, float sh, float x, float y, float w, float h, int argb);

    /** 중심 (cx, cy), 시계 방향 deg 회전. */
    void imageRotated(String name, float cx, float cy, float w, float h, float deg, int argb);

    /** 바뀌는 비트맵 (힌트 글씨, 무전기 표시창). key가 같고 version이 같으면 다시 올리지 않는다. */
    void bitmap(String key, int version, Bitmap b, float cx, float cy, float w, float h, float deg, float alpha);

    void rect(float x, float y, float w, float h, int argb);

    /** 굵기 width의 선 (회전한 사각형). */
    void line(float x1, float y1, float x2, float y2, float width, int argb);

    /** 고리 (소음 원). */
    void ring(float cx, float cy, float r, int argb);

    /** 부드러운 타원 빛·그늘 (가운데가 argb, 가장자리로 투명). additive면 더하기 (빛). */
    void glow(float cx, float cy, float rx, float ry, int argb, boolean additive);

    /** 부드러운 점 n개를 한 번에 (먼지·불티). v = [x, y, 반지름, 알파] × n, 색 rgb. Canvas는 원으로. */
    void blobs(float[] v, int n, int rgb, boolean additive);

    /** sprites()의 조각 하나가 차지하는 칸 수. */
    int SPRITE = 9;

    /**
     * 색·크기·기울기가 제각각인 조각 n개를 한 번에 (불티·쇳가루·파편·빛 번짐·게이지 칸).
     * v = [x, y, 반폭, 반높이, 각도(rad, 시계 방향), r, g, b, a] × n (가운데 기준, 색은 0..1).
     * soft면 가장자리로 갈수록 투명한 점, 아니면 꽉 찬 사각형. additive면 더하기 (빛). GL은 드로우콜 하나.
     */
    void sprites(float[] v, int n, boolean soft, boolean additive);

    /** 3D 캐릭터 모델 (GL만, assets/model/<name>.sdm). 없으면 null → 스프라이트로 그린다. */
    Sdm model(String name);

    /** beginRoom 이후: 모델을 지금 패스(색·노멀·깊이)에 그린다. 위치·방향·키프레임은 Actor에서. */
    void drawModel(Actor a);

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

    /**
     * beginLit 이후: 이 방의 카메라와 화면 왼쪽 위의 방 그림 픽셀(scroll). depth는 방 깊이 그림 이름 (contract §3.8, 없으면 null).
     * 사람 그림(person, blob)은 이 깊이 그림으로 가려진 화소를 버린다 (GL만).
     */
    void beginRoom(MapCamera cam, float scrollX, float scrollY, String depth);

    /** 깊이 패스를 받는지 (GL만). true면 MapScene이 방 깊이 그림과 사람을 한 번 더 그린다. */
    boolean wantsDepth();

    /** 노멀 패스 다음: 이제부터 그리는 것은 깊이 버퍼로 간다 (빈 곳으로 지운 상태에서 시작). person은 깊이를 쓴다. */
    void beginDepth();

    /**
     * 사람 (스프라이트 한 칸): 발이 화면 (fx, fy), 발의 깊이 footDepth(m). 몸은 발에 선 세로 판으로 보고
     * 화소마다 깊이를 셈해 방 깊이 그림에 가려지면 버린다. Canvas는 imageSrc와 같다.
     */
    void person(String name, int sx, int sy, int sw, int sh, float x, float y, float w, float h, float fx, float fy, float footDepth, int argb);

    /** 부드러운 타원 (발밑 그림자): 가운데가 argb, 가장자리로 갈수록 투명. 바닥에 깔린 것으로 보고 footDepth로 가린다. */
    void blob(float cx, float cy, float rx, float ry, int argb, float footDepth);

    /** 확대 화면(조사·키패드·무전기)용 단순 효과: 흑백 g, 어둡게 d (0..1). 다음 그리기부터 적용. */
    void setDim(float gray, float dark);

    final class Light {
        // 화면 좌표 (Canvas 근사, 빛줄기·렌즈 반짝임)
        float px, py, pdx, pdy;      // 플레이어 렌즈 위치와 화면 방향 (단위 벡터)
        float bodyX, bodyY;          // 둘레 빛의 가운데 (몸)
        float gx, gy, gdx, gdy;      // 경비원 렌즈 위치와 화면 방향
        float pLensVis, gLensVis;    // 렌즈 반짝임이 보이는지 (등을 보이면 몸에 가려 0)
        boolean on;                  // 플레이어 손전등 켜짐
        float dark;                  // 꺼진 정도 0..1 (GFX_DARK_FADE_MS 동안 부드럽게): 발 둘레 GFX_DARK_RADIUS_M 밖의 밤 빛을 줄임
        boolean guard;               // 경비원이 같은 방
        float red;                   // 탈출 중 붉은 톤 0..1
        float fade;                  // 문 지날 때 검게 0..1
        // 월드 좌표 (m): GL 손전등. 렌즈 위치, 비추는 방향(단위), 발 (바닥)
        final float[] pLens = new float[3], pDir = new float[3], gLens = new float[3], gDir = new float[3];
        float pFootX, pFootY, gFootX, gFootY;
        MapCamera cam;
        float scrollX, scrollY;
        boolean roomDepth;           // 방 깊이 그림이 있음 (빈 곳 = 방 밖)
        // 아래는 GL만 (Canvas는 무시)
        String ambient;              // 밤 빛 그림 이름 (bg_room_<room>_a), 없으면 null → 방 그림 × 푸른 20%
        float ambientGain = 1;
        float zoom = 1, viewCx = 400, viewCy = 640, viewOffX, viewOffY;   // 화면 = 가운데 + (G버퍼 − 가운데) × zoom + off
        float time;                  // 초 (빛줄기 일렁임, 필름 잡음)
        final float[] pHit = new float[3];   // 플레이어 빛줄기 가운데가 닿는 곳 (월드 m): 따뜻한 되비침
        boolean pModel, gModel;      // 3D 캐릭터로 그림 (발밑 그림자를 빛 셰이더가 만듦)
        float pLensD, gLensD;        // 렌즈의 깊이 (m): 가구·몸에 가려지면 렌즈 번짐을 끔
        float seen;                  // 들키는 중: 붉은 비네트 0..1
        float flash;                 // 잡히는 순간: 경비원 빛으로 하얗게 0..1
        int coneRgb = 0xffffff;      // 경비원 시야 색과 세기 (0이면 안 그림)
        float cone, coneCos = 0.82f, coneRange = 380;
        float gGameX, gGameY, gFwdX = 1, gFwdY;   // 경비원 위치·보는 방향 (게임 좌표: 시야 판정과 같은 좌표로 그리려고)
        float hiX, hiY, hiW, hiH, hiK;            // 가까운 물건의 발자국 (게임 좌표: 가운데, 반폭·반높이)과 강조 세기 0..1
    }
}
