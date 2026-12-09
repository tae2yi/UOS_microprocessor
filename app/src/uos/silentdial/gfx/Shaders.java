package uos.silentdial.gfx;

/**
 * GLSL ES 1.00 셰이더 글 (SceneRenderer가 씀). 확장 없이 돌아야 한다 (깊이 텍스처·실수 텍스처·미분 없음).
 * 좌표: 화면·G버퍼는 800×1280, y 아래가 +. FBO 텍스처는 위아래가 뒤집혀 저장되므로 읽을 때 uvf = (x, 1 − y).
 * 깊이는 16bit를 RG에 (contract §3.8), B ≥ 0.5 = 빈 곳, B = 0.25 = 캐릭터 (얇은 물체: 그림자 두께를 작게 봄).
 */
final class Shaders {
    private Shaders() {}

    static final String HIGHP = "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n#else\nprecision mediump float;\n#endif\n";
    static final String DEC = "float dec(vec4 z){ return (z.r*65280.0+z.g*255.0)/65535.0; }\n";

    static final String VS =
            "uniform vec2 uScreen;\n" +
            "attribute vec2 aPos; attribute vec2 aUV; varying vec2 vUV;\n" +
            "void main(){ vUV=aUV; vec2 p=aPos/uScreen*2.0-1.0; gl_Position=vec4(p.x,-p.y,0.0,1.0); }\n";
    static final String FS_TEX =
            "precision mediump float; varying vec2 vUV; uniform sampler2D uTex;\n" +
            "uniform float uAlpha, uGray, uDark, uFlat; uniform vec3 uTint, uFlatCol;\n" +
            "void main(){ vec4 c=texture2D(uTex,vUV); float g=dot(c.rgb,vec3(0.299,0.587,0.114));\n" +
            " vec3 rgb=mix(mix(c.rgb,vec3(g),uGray)*(1.0-uDark)*uTint,uFlatCol,uFlat); gl_FragColor=vec4(rgb,c.a*uAlpha); }\n";
    /** 금고 화면 효과: 문틈 빛줄기(왼쪽 가장자리, 세기 ∝ 경비원 단계)와 붉은 비네트(감시 중 맥박). */
    static final String FS_FX =
            "precision mediump float; varying vec2 vUV; uniform float uBeam, uRed, uTime;\n" +
            "void main(){ vec2 uv=vUV;\n" +
            " float spread=0.06+0.5*uv.y*0.4; float beam=uBeam*exp(-pow(uv.x/spread,2.0))*(0.75+0.25*sin(uTime*3.0+uv.y*4.0));\n" +
            " beam*=0.85+0.15*sin(uTime*11.0+uv.y*23.0)*sin(uTime*1.7);\n" +
            " vec2 d=(uv-0.5)*vec2(1.0,0.8); float v=smoothstep(0.30,0.62,length(d))*uRed;\n" +
            " vec3 col=vec3(1.0,0.86,0.55)*beam+vec3(0.75,0.04,0.02)*v; float a=clamp(beam*0.85+v*0.8,0.0,0.9);\n" +
            " gl_FragColor=vec4(min(col/max(a,0.001),vec3(1.0)), a); }\n";
    /** 한 번에 여러 사각형 (먼지·불티): 정점마다 색. */
    static final String VS_B =
            "uniform vec2 uScreen;\n" +
            "attribute vec2 aPos; attribute vec2 aUV; attribute vec4 aCol; varying vec2 vUV; varying vec4 vCol;\n" +
            "void main(){ vUV=aUV; vCol=aCol; vec2 p=aPos/uScreen*2.0-1.0; gl_Position=vec4(p.x,-p.y,0.0,1.0); }\n";
    static final String FS_B =
            "precision mediump float; varying vec2 vUV; varying vec4 vCol; uniform sampler2D uTex;\n" +
            "void main(){ vec4 c=texture2D(uTex,vUV); gl_FragColor=vec4(c.rgb*vCol.rgb,c.a*vCol.a); }\n";

    /**
     * 3D 금고 장면 정점 (Safe3D): 부품 행렬 uM으로 월드에 놓고 uVP로 화면에. 빛·눈까지의 벡터는 여기서 구해 넘긴다
     * (화소 셰이더가 mediump로 돌 수 있게: 월드 좌표 그대로가 아니라 차이 벡터만 보간).
     */
    static final String VS_S3 =
            "uniform mat4 uVP, uM; uniform vec3 uEye, uLPos, uL2Pos;\n" +
            "attribute vec3 aPos, aNrm; attribute vec2 aUV;\n" +
            "varying vec2 vUV; varying vec3 vN, vL, vV, vL2;\n" +
            "void main(){ vec4 w=uM*vec4(aPos,1.0); vN=(uM*vec4(aNrm,0.0)).xyz; vUV=aUV;\n" +
            " vL=uLPos-w.xyz; vV=uEye-w.xyz; vL2=uL2Pos-w.xyz; gl_Position=uVP*w; }\n";

    /**
     * 3D 금고 장면 화소 (한 패스, mediump):
     * <pre>
     * 색 = 구운 색 × (주변광 + 손전등 스폿 × 람베르트 + 금고 안 따뜻한 빛) + 스페큘러 × 손전등 + 달아오른 빛
     *      → 밝은 쪽 눌러 담기(1 − e^(−1.4c): 흰 금속이 하얗게 날아가지 않게) → 흑백(uPost.x) → 밝기(uPost.y)
     * </pre>
     * 손전등: 위치 uLPos(정점에서), 방향 uSpot, uLK = (원뿔 바깥 cos, 안쪽 cos, 세기, 거리 감쇠). 가운데가 더 밝다.
     * uMat = (스페큘러 세기, 달아오름 0..1, 알파, 주변광 배율), uEmit = 달아오른 색. metal이면 광택 그림(R)을 스페큘러에 곱한다.
     * 분기 없음, 텍스처 1~2번.
     */
    static String safe3d(boolean metal) {
        return "precision mediump float;\n" +
            "uniform sampler2D uTex;" + (metal ? " uniform sampler2D uTexM;" : "") + "\n" +
            "uniform vec3 uSpot, uAmb, uL2Col, uEmit, uPost; uniform vec4 uLK, uMat;\n" +
            "varying vec2 vUV; varying vec3 vN, vL, vV, vL2;\n" +
            "void main(){ vec3 base=texture2D(uTex,vUV).rgb; vec3 N=normalize(vN);\n" +
            " float dl=dot(vL,vL); vec3 L=vL*inversesqrt(max(dl,0.0001)); float ca=dot(-L,uSpot);\n" +
            " float li=uLK.z*(smoothstep(uLK.x,uLK.y,ca)+0.55*smoothstep(uLK.y,1.0,ca))/(1.0+uLK.w*dl);\n" +
            " float nl=max(dot(N,L),0.0);\n" +
            " vec3 H=normalize(L+normalize(vV)); float sp=pow(max(dot(N,H),0.0),40.0)*uMat.x" + (metal ? "*texture2D(uTexM,vUV).r" : "") + ";\n" +
            " float d2=dot(vL2,vL2); float l2=max(dot(N,vL2)*inversesqrt(max(d2,0.0001)),0.0)/(1.0+2.5*d2);\n" +
            " vec3 col=base*(uAmb*uMat.w+vec3(1.0,0.90,0.74)*(li*nl)+uL2Col*l2)+vec3(1.0,0.94,0.82)*(sp*li)+uEmit*uMat.y; col=1.0-exp(-1.4*col);\n" +
            " float g=dot(col,vec3(0.299,0.587,0.114));\n" +
            " gl_FragColor=vec4(mix(col,vec3(g),uPost.x)*uPost.y,uMat.z); }\n";
    }

    /** 스프라이트 사람 (모델이 없을 때): 화면 위치를 같이 넘겨 방 깊이 그림과 견준다. */
    static final String VS_P =
            "uniform vec2 uScreen;\n" +
            "attribute vec2 aPos; attribute vec2 aUV; varying vec2 vUV, vScr;\n" +
            "void main(){ vUV=aUV; vScr=aPos; vec2 p=aPos/uScreen*2.0-1.0; gl_Position=vec4(p.x,-p.y,0.0,1.0); }\n";
    /**
     * 스프라이트 사람 (contract §3.8): 발(화면 y = uFootV, 깊이 uFootD)에 선 세로 판. 화면에서 1px 위로 갈수록 깊이가 uKz씩 줄어든다.
     * 방 깊이 그림(uZ)의 그 화소가 사람보다 0.2m 넘게 가깝고 바닥보다 3cm 넘게 높으면 버린다. uMode 0 색, 1 노멀, 2 깊이.
     */
    static final String FS_PERSON = HIGHP +
            "varying vec2 vUV, vScr; uniform sampler2D uTex, uZ;\n" +
            "uniform float uAlpha, uFlat, uMode, uHasZ, uFootV, uFootD, uKz, uZMin, uZMax, uV0, uPpm, uUz, uFz; uniform vec3 uTint, uFlatCol; uniform vec2 uScroll, uImg;\n" +
            DEC +
            "void main(){ vec4 c=texture2D(uTex,vUV); float d=uFootD-max(uFootV-vScr.y,0.0)*uKz;\n" +
            " if(uHasZ>0.5){ vec2 im=vScr+uScroll; vec4 z=texture2D(uZ,im/uImg); float sd=uZMin+dec(z)*(uZMax-uZMin);\n" +
            "  float h=uUz*(uV0-im.y)/uPpm+uFz*sd; if(z.b<0.5 && h>0.03 && sd<d-0.2) discard; }\n" +
            " if(uMode<0.5){ gl_FragColor=vec4(c.rgb*uTint,c.a*uAlpha); }\n" +
            " else if(uMode<1.5){ gl_FragColor=vec4(mix(c.rgb,uFlatCol,uFlat),c.a); }\n" +
            " else { if(c.a<0.5) discard; float q=floor(clamp((d-uZMin)/(uZMax-uZMin),0.0,1.0)*65535.0+0.5); float hi=floor(q/256.0);\n" +
            "  gl_FragColor=vec4(hi/255.0,(q-hi*256.0)/255.0,0.25,1.0); } }\n";

    /**
     * 3D 캐릭터 정점: 키프레임 4개를 섞는다. 지금 클립 aP0→aP1 (uT.x), 이전 클립 aP2→aP3 (uT.y), 지금 클립 비중 uT.z.
     * 노멀은 2줄기만 (aN0→aN1, uT.w): 겹치지 않을 때는 지금 클립의 두 키프레임, 겹칠 때는 이전·지금 클립의 가까운 키프레임.
     * uW: 모델 정수 좌표 → (방 그림 x, 방 그림 y, 깊이 d(m), 높이 Z(m)). uV = (scroll.x, scroll.y, zmin, 2 / (zmax − zmin)).
     */
    static final String VS_M =
            "uniform mat4 uW; uniform mat3 uNM; uniform vec4 uT, uV;\n" +
            "attribute vec3 aP0, aP1, aP2, aP3, aN0, aN1; attribute vec2 aUV;\n" +
            "varying vec2 vUV; varying vec3 vN; varying vec4 vW;\n" +
            "void main(){ vec3 p=mix(mix(aP2,aP3,uT.y),mix(aP0,aP1,uT.x),uT.z);\n" +
            " vW=uW*vec4(p,1.0); vN=uNM*mix(aN0,aN1,uT.w); vUV=aUV;\n" +
            " gl_Position=vec4((vW.x-uV.x)/400.0-1.0, 1.0-(vW.y-uV.y)/640.0, (vW.z-uV.z)*uV.w-1.0, 1.0); }\n";
    /**
     * 3D 캐릭터 화소: 방 깊이 그림보다 8cm 넘게 뒤면 버림 (가구 뒤로 가려짐. 바닥에서 3cm 안 되는 화소는 가리지 않음 = 발이 바닥·깔개에 묻히지 않음).
     * uMode 0 색 (알파 0 = 캐릭터 표시), 1 카메라 공간 노멀, 2 깊이 (B = 0.25).
     */
    static final String FS_M = HIGHP +
            "varying vec2 vUV; varying vec3 vN; varying vec4 vW; uniform sampler2D uTex, uZ;\n" +
            "uniform float uMode, uHasZ, uId; uniform vec4 uZK; uniform vec2 uImg, uUF; uniform vec3 uTint;\n" +
            DEC +
            "void main(){\n" +
            " if(uHasZ>0.5){ vec4 z=texture2D(uZ,vW.xy/uImg); float sd=uZK.x+dec(z)*(uZK.y-uZK.x);\n" +
            "  float h=uUF.x*(uZK.z-vW.y)/uZK.w+uUF.y*sd; if(z.b<0.5 && h>0.03 && sd<vW.z-0.08) discard; }\n" +
            " if(uMode<0.5){ gl_FragColor=vec4(texture2D(uTex,vUV).rgb*uTint,0.0); }\n" +
            " else if(uMode<1.5){ gl_FragColor=vec4(normalize(vN)*0.5+0.5,1.0); }\n" +
            " else { float q=floor(clamp((vW.z-uZK.x)/(uZK.y-uZK.x),0.0,1.0)*65535.0+0.5); float hi=floor(q/256.0);\n" +
            "  gl_FragColor=vec4(hi/255.0,(q-hi*256.0)/255.0,uId,1.0); } }\n";

    /** 빛 패스 정점: 화면 → G버퍼 좌표 (확대·화소 아래 밀기·흔들림). uView = (가운데 x, y, 1/확대), uVOff = 민 양(px). */
    static final String VS_L =
            "uniform vec2 uScreen, uVOff; uniform vec3 uView;\n" +
            "attribute vec2 aPos; attribute vec2 aUV; varying vec2 vUV, vG;\n" +
            "void main(){ vUV=aUV; vG=uView.xy+(aPos-uView.xy-uVOff)*uView.z; vec2 p=aPos/uScreen*2.0-1.0; gl_Position=vec4(p.x,-p.y,0.0,1.0); }\n";

    /** 카메라·화소 → 월드 위치 P, 깊이 d 되살리기 (contract §3.2, §3.8). */
    private static final String CAM_UNIFORMS =
            "uniform vec2 uScroll, uO; uniform float uPpm, uZMin, uZMax, uHasZ; uniform vec3 uR, uU, uF;\n";

    /**
     * 그림자 패스 (화면의 1/GFX_SHADOW_DIV 해상도): 화소의 월드 점 P에서 빛(렌즈) 쪽으로 깊이 버퍼를 따라 STEPS번 걸어간다.
     * 정사영이라 걸음마다 화면 uv·깊이가 일차로 늘어난다 (걸음당 덧셈 + 텍스처 1번). 걸음 간격은 P 가까이는 촘촘, 멀수록 넓게
     * (0.05 → ×1.3 + 0.045: 12걸음에 약 3.4m). 걸음 위치가 보이는 표면보다 뒤(카메라에서 더 멂)이고 그 차이가 두께 안이면 가려진 것.
     * 시작 위치를 2×2 화소 무늬(0, ½, ¼, ¾ 걸음)로 어긋나게 하고, 같은 해상도의 번짐 패스(FS_BLUR: 화소 네 모서리를 선형 보간으로
     * 읽음 = 3×3 [1 2 1] 평균)가 네 무늬를 정확히 ¼씩 섞는다 → 걸음 수의 4배로 걸은 것처럼 고르고 부드러운 가장자리 (잡음 텍스처 없이).
     * R = 플레이어 빛이 닿는 정도, G = 경비원 빛(= 시야)이 닿는 정도.
     */
    static String shadow(int stepsP, int stepsG) {
        return HIGHP +
            "varying vec2 vUV; uniform sampler2D uZ;\n" + CAM_UNIFORMS +
            "uniform vec3 uPL, uPD, uGL, uGD; uniform float uOn, uGuard;\n" + DEC +
            "float hit(vec2 uv, float ds, float s, float smax, float own){ vec4 z=texture2D(uZ,uv); float df=ds-(uZMin+dec(z)*(uZMax-uZMin));\n" +
            " vec2 q=abs(uv-0.5); float th=mix(1.4,0.40,step(0.1,z.b));\n" +
            " return step(0.035+0.03*s,df)*step(df,th)*step(z.b,0.5)*step(0.05,abs(z.b-own))*step(s,smax)*step(max(q.x,q.y),0.5); }\n" +
            "void main(){ vec2 uvf=vec2(vUV.x,1.0-vUV.y); vec2 im=vUV*vec2(800.0,1280.0)+uScroll;\n" +
            " float a=(im.x-uO.x)/uPpm, b=(uO.y-im.y)/uPpm; vec4 z=texture2D(uZ,uvf);\n" +
            " float d=mix(-b*uU.z/uF.z, uZMin+dec(z)*(uZMax-uZMin), uHasZ*(1.0-step(0.5,z.b)));\n" +
            " vec3 P=a*uR+b*uU+d*uF; vec2 fc=floor(gl_FragCoord.xy); float jit=fract(fc.x*0.5+fc.y*0.25);\n" +
            " float sp=1.0, sg=1.0;\n" +
            " vec3 lv=uPL-P; float dl=length(lv);\n" +
            " if(uOn>0.02 && dl<6.3 && dot(-lv,uPD)>0.76*dl){ vec3 dir=lv/dl;\n" +
            "  vec2 duv=vec2(dot(dir,uR)*uPpm/800.0,dot(dir,uU)*uPpm/1280.0); float dd=dot(dir,uF), s=0.05+0.09*jit, o=0.0, sm=dl-0.45;\n" +
            "  for(int i=0;i<" + stepsP + ";i++){ o=max(o,hit(uvf+duv*s,d+dd*s,s,sm,0.25)); s=s*1.3+0.045; }\n" +
            "  sp=1.0-o; }\n" +
            " vec3 gv=uGL-P; float dg=length(gv);\n" +
            " if(uGuard>0.5 && dg<5.8 && dot(-gv,uGD)>0.40*dg){ vec3 dir=gv/dg;\n" +
            "  vec2 duv=vec2(dot(dir,uR)*uPpm/800.0,dot(dir,uU)*uPpm/1280.0); float dd=dot(dir,uF), s=0.05+0.10*jit, o=0.0, sm=dg-0.5;\n" +
            "  for(int i=0;i<" + stepsG + ";i++){ o=max(o,hit(uvf+duv*s,d+dd*s,s,sm,0.35)); s=s*1.35+0.05; }\n" +
            "  sg=1.0-o; }\n" +
            " gl_FragColor=vec4(sp,sg,0.0,1.0); }\n";
    }

    /** 그림자 버퍼 번짐 (그림자 버퍼 해상도에서 4번 읽기 = 화면 화소당 1번꼴). uPx = 그림자 화소 반 칸. */
    static final String FS_BLUR =
            HIGHP + "varying vec2 vUV; uniform sampler2D uTex; uniform vec2 uPx;\n" +
            "void main(){ vec2 u=vec2(vUV.x,1.0-vUV.y); vec2 q=vec2(uPx.x,-uPx.y);\n" +
            " gl_FragColor=0.25*(texture2D(uTex,u+uPx)+texture2D(uTex,u-uPx)+texture2D(uTex,u+q)+texture2D(uTex,u-q)); }\n";

    /**
     * 빛·합성 패스 (§5.7, contract §3.2·§3.7·§3.8). 화소마다 월드 위치 P를 되살려:
     * <pre>
     * 색 = 밤 빛(_a × 세기, 없으면 방 그림 × 푸른 20%) × 가까움(손전등을 끄면 발 둘레만, uDk) + 방 그림 × (플레이어 손전등 + 경비원 손전등) × 그림자
     *      + 닿은 곳 둘레의 따뜻한 되비침 + 캐릭터 테두리 빛 + 방 밖 바탕 + 경비원 시야 + 공기 중 빛줄기·렌즈 번짐
     *      → 탈출 붉은 톤 → 청록/주황 색 보정 → 비네트(들키면 붉게) → 필름 잡음 → 번쩍임
     * </pre>
     * 플레이어: 렌즈에서 원뿔(±25°, 3.3~6.2m, 가운데가 더 밝음) + 몸 둘레 번진 빛(발에서 0.5~2.9m). 경비원: 원뿔(±35°, 3.2~4.4m).
     * 캐릭터 화소(색 버퍼 알파 0)의 밤 빛은 발밑 바닥의 _a 색으로 (달빛 든 자리에 서면 밝아짐).
     * march=false면 그림자 버퍼 대신 예전 식 (다른 사람 = 세로 원기둥)만.
     */
    static String light(boolean march, boolean grain) {
        return HIGHP +
            "varying vec2 vUV, vG; uniform sampler2D uTex, uNrm, uZ, uAmb, uShd, uNoise;\n" + CAM_UNIFORMS +
            "uniform vec2 uImg; uniform float uBgZ, uHasN, uHasA;\n" +
            "uniform vec3 uPL, uPD, uGL, uGD, uPHit; uniform vec2 uPFoot, uGFoot, uFootSh;\n" +
            "uniform float uOn, uGuard, uRed, uPVis, uGVis, uTime, uSeen, uFlash, uAmbK; uniform vec3 uDk;\n" +
            "uniform vec3 uLensS, uGLensS; uniform vec2 uDirS, uGDirS, uNoiseOff;\n" +
            "uniform vec4 uCone, uGView, uHi; uniform vec2 uGViewK; uniform float uHiK;\n" + DEC +
            "float lam(vec3 N, vec3 L){ vec3 c=vec3(dot(L,uR),dot(L,uU),-dot(L,uF)); return clamp(dot(N,c)*2.2,0.0,1.2); }\n" +
            (march ? "" :
            "float occ(vec3 L, vec3 P, vec2 F){ vec2 lp=P.xy-L.xy; float t=dot(F-L.xy,lp)/max(dot(lp,lp),0.0001); float tc=clamp(t,0.0,1.0);\n" +
            " float dd=length(L.xy+lp*tc-F); float z=mix(L.z,P.z,tc);\n" +
            " return (1.0-smoothstep(0.16,0.30,dd))*step(z,1.8)*step(0.6,length(P.xy-F))*step(0.0,t)*step(t,1.0); }\n") +
            "void main(){ vec2 uvf=vec2(vG.x/800.0,1.0-vG.y/1280.0); vec4 c=texture2D(uTex,uvf);\n" +
            " vec2 im=vG+uScroll; float a=(im.x-uO.x)/uPpm, b=(uO.y-im.y)/uPpm;\n" +
            " vec4 z=texture2D(uZ,uvf); float hasd=uHasZ*(1.0-step(0.5,z.b));\n" +
            " float d=mix(-b*uU.z/uF.z, uZMin+dec(z)*(uZMax-uZMin), hasd); float vd=uHasZ*uBgZ*step(0.5,z.b);\n" +
            " vec3 P=a*uR+b*uU+d*uF;\n" +
            " vec3 N=mix(vec3(0.0,uU.z,-uF.z), normalize(texture2D(uNrm,uvf).rgb*2.0-1.0), uHasN);\n" +
            " float ch=1.0-c.a;\n" +
            (march ? " vec4 sh=texture2D(uShd,uvf);\n"
                   : " vec4 sh=vec4(1.0-0.85*uGuard*occ(uPL,P,uGFoot), 1.0-0.85*occ(uGL,P,uPFoot), 0.0, 1.0);\n") +
            // 플레이어 손전등
            " vec3 lv=uPL-P; float dl=length(lv); vec3 ld=lv/max(dl,0.001); float ca=dot(-ld,uPD);\n" +
            " float cone=smoothstep(0.80,0.93,ca)*(1.0-smoothstep(3.3,6.2,dl));\n" +
            " float hot=0.80+0.55*smoothstep(0.93,0.995,ca)/(1.0+0.10*dl*dl);\n" +
            " vec2 fp=P.xy-uPFoot, fg=P.xy-uGFoot; float lp2=lam(N,ld);\n" +
            " float spill=(1.0-smoothstep(0.4,2.9,length(fp)))*(0.22+0.42*lp2);\n" +
            " float pl=uOn*max(spill,cone*hot*lp2*sh.r);\n" +
            // 경비원 손전등
            " vec3 gv=uGL-P; float dg=length(gv); vec3 gd=gv/max(dg,0.001); float cg=dot(-gd,uGD);\n" +
            " float gc=uGuard*smoothstep(0.80,0.86,cg)*(1.0-smoothstep(3.2,4.4,dg));\n" +
            " float gcl=gc*lam(N,gd)*sh.g;\n" +
            // 밤 빛: 방은 _a 그대로, 캐릭터는 발밑 바닥의 _a 색을 받은 것으로
            " vec3 Pf=vec3(P.xy,0.0); vec2 imF=vec2(uO.x+uPpm*dot(Pf,uR),uO.y-uPpm*dot(Pf,uU));\n" +
            " vec3 av=texture2D(uAmb,mix(im,imF,ch)/uImg).rgb;\n" +
            " vec3 ambS=mix(c.rgb*vec3(0.46,0.66,1.0)*0.40,av,uHasA);\n" +
            " vec3 ambC=c.rgb*mix(vec3(0.34,0.47,0.70),av*3.2+vec3(0.05,0.07,0.10),uHasA)*(0.75+0.5*N.y);\n" +
            " vec3 amb=mix(ambS,ambC,ch)*uAmbK; float al=dot(amb,vec3(0.299,0.587,0.114));\n" +
            " amb=mix(amb,vec3(al)*vec3(0.90,1.0,1.12),0.40*(1.0-uOn))*mix(1.0,0.72,uOn);\n" +
            // 손전등을 끄면 (uDk.x → 1) 발 둘레 uDk.y m 안에서만 밤 빛이 보이고, 그 밖은 uDk.z배만 남김. 손전등·경비원 시야는 그대로
            " float nr=1.0-smoothstep(uDk.y*0.25,uDk.y,length(fp)); float vis=mix(1.0,uDk.z+(1.0-uDk.z)*nr,uDk.x);\n" +
            " amb*=vis;\n" +
            // 발밑 닿는 그림자 (3D 캐릭터일 때), 꺼졌을 때 발 둘레는 방 그림 색을 조금 더 (dim)
            " float low=1.0-smoothstep(0.0,0.35,P.z);\n" +
            " float ao=1.0-low*(uFootSh.x*0.60*exp(-dot(fp,fp)*10.0)+uFootSh.y*0.60*exp(-dot(fg,fg)*9.0));\n" +
            " float dim=uDk.x*nr*0.11;\n" +
            " vec3 col=amb*ao+c.rgb*dim*vec3(0.75,0.88,1.0)+c.rgb*(ao*(1.0+0.9*ch))*(pl*vec3(1.0,0.88,0.70)*0.95+gcl*vec3(0.80,0.90,1.05)*0.85);\n" +
            // 빛이 닿은 곳 둘레의 따뜻한 되비침 (그림자 속도 조금 밝힘)
            " vec3 hv=P-uPHit; col+=c.rgb*vec3(1.0,0.78,0.52)*(uOn*0.13*exp(-dot(hv,hv)*0.8));\n" +
            " col+=c.rgb*vec3(1.0,0.74,0.48)*(ch*uOn*0.85*lam(N,normalize(-hv+vec3(0.0,0.0,0.5)))*exp(-dot(hv,hv)*0.10));\n" +
            // 캐릭터 테두리 빛: 어둠 속에서도 윤곽이 읽히게 (차가운 색, 약하게)
            " float rim=ch*pow(1.0-clamp(N.z,0.0,1.0),3.0)*(0.45+0.55*N.y);\n" +
            " col+=vec3(0.20,0.30,0.47)*rim*(0.55+0.45*uOn)*mix(1.0,0.30+0.70*nr,uDk.x);\n" +
            // 방 밖: 아주 어두운 청회색 바닥 + 방 둘레로 옅은 안개, 2m 격자가 희미하게
            " vec2 rq=abs(P.xy-vec2(4.44,7.05))-vec2(4.55,7.15); float od=length(max(rq,0.0));\n" +
            " vec2 gr=abs(fract(P.xy*0.5+0.5)-0.5); float grid=1.0-smoothstep(0.0,0.018,min(gr.x,gr.y));\n" +
            " vec3 vc=vec3(0.020,0.027,0.040)*(0.55+1.5*exp(-od*0.55)*smoothstep(0.0,0.9,od))+vec3(0.030,0.040,0.055)*grid*exp(-od*0.45);\n" +
            " col=mix(col,vc*(0.35+0.65*vis),vd);\n" +
            // 경비원 시야 (바닥과 낮은 가구에, 가구·벽 뒤는 그림자 버퍼로 끊김): 평소 옅게, '?' 노랑, '!' 빨강
            " vec2 gp=vec2(P.x*90.0,1280.0-P.y*73.72)-uGView.xy; float gl2=length(gp); float cs=dot(gp/max(gl2,1.0),uGView.zw); float rr=gl2/uGViewK.y;\n" +
            " float inc=smoothstep(uGViewK.x-0.02,uGViewK.x+0.02,cs)*(1.0-smoothstep(0.97,1.0,rr));\n" +
            " float edge=max(smoothstep(0.90,0.97,rr),1.0-smoothstep(0.0,0.05,cs-uGViewK.x));\n" +
            " float wave=0.5+0.5*sin(rr*34.0-uTime*3.2);\n" +
            " col+=uCone.rgb*(uCone.a*inc*(1.0-smoothstep(0.3,1.0,P.z))*(1.0-vd)*(0.12+0.88*sh.g)*(1.0-0.55*rr)*(0.045+0.20*edge+0.035*wave));\n" +
            // 가까운 물건: 발자국 둘레 바닥에 고리 두 줄, 물건 자체는 따뜻하게 살짝 밝힘 (가구에 가려지는 것은 화소 높이로 저절로)
            " vec2 hq=abs(gp+uGView.xy-uHi.xy)-uHi.zw; float hd=length(max(hq,0.0))+min(max(hq.x,hq.y),0.0);\n" +
            " float flo=(1.0-smoothstep(0.10,0.30,P.z))*(1.0-vd)*(1.0-ch);\n" +
            " float hr=(1.0-smoothstep(0.0,3.0,abs(hd-13.0)))*0.85+(1.0-smoothstep(0.0,2.5,abs(hd-27.0)))*0.40+(1.0-smoothstep(0.0,40.0,hd))*step(0.0,hd)*0.10;\n" +
            " col+=vec3(1.0,0.80,0.50)*(uHiK*hr*flo)+c.rgb*vec3(1.0,0.82,0.58)*(uHiK*0.30*(1.0-smoothstep(-6.0,8.0,hd))*smoothstep(0.08,0.30,P.z)*(1.0-vd)*(1.0-ch));\n" +
            // 공기 중 빛줄기와 렌즈 번짐: G버퍼 좌표(100px 단위)로, 표면 색과 상관없이 더함. 렌즈가 가구·몸에 가려지면 번짐 없음
            " vec2 p=vG*0.01;\n" +
            " vec2 e=p-uLensS.xy; float el=length(e); float ea=dot(e/max(el,0.001),uDirS);\n" +
            " vec2 h=p-uGLensS.xy; float hl=length(h); float ha=dot(h/max(hl,0.001),uGDirS);\n" +
            " float shim=0.84+0.16*sin(el*7.0-uTime*1.7+ea*31.0)*sin(el*3.1+uTime*0.9+e.x*5.0);\n" +
            " float bp=uOn*smoothstep(0.86,0.985,ea)*(1.0-smoothstep(0.3,4.4,el))*smoothstep(0.0,0.3,el)/(1.0+0.30*el)*shim*(0.45+0.55*sh.r);\n" +
            " float bg=uGuard*smoothstep(0.85,0.985,ha)*(1.0-smoothstep(0.3,3.8,hl))*smoothstep(0.0,0.3,hl)/(1.0+0.30*hl)*(0.5+0.5*sh.g);\n" +
            " col+=vec3(1.0,0.78,0.50)*bp*0.24+vec3(0.60,0.72,0.95)*bg*0.36;\n" +
            " if(el<0.9){ vec4 zl=texture2D(uZ,vec2(uLensS.x/8.0,1.0-uLensS.y/12.8)); float v=step(uLensS.z,uZMin+dec(zl)*(uZMax-uZMin)+0.12+zl.b);\n" +
            "  col+=vec3(1.0,0.86,0.62)*(uOn*uPVis*v)*(exp(-el*el*160.0)*0.95+exp(-el*el*12.0)*0.16+exp(-e.y*e.y*700.0-e.x*e.x*5.0)*0.22); }\n" +
            " if(hl<0.9){ vec4 zl=texture2D(uZ,vec2(uGLensS.x/8.0,1.0-uGLensS.y/12.8)); float v=step(uGLensS.z,uZMin+dec(zl)*(uZMax-uZMin)+0.12+zl.b);\n" +
            "  col+=vec3(0.82,0.90,1.0)*(uGuard*uGVis*v)*(exp(-hl*hl*160.0)*0.95+exp(-hl*hl*12.0)*0.16+exp(-h.y*h.y*700.0-h.x*h.x*5.0)*0.22); }\n" +
            // 마무리: 탈출 붉은 톤, 어두운 곳 청록·밝은 곳 주황, 비네트 (들키면 붉은 맥박), 필름 잡음, 번쩍임
            " col=mix(col,col*vec3(1.15,0.45,0.40)+vec3(0.10,0.0,0.0),uRed*0.85);\n" +
            " float lum=dot(col,vec3(0.299,0.587,0.114));\n" +
            " col*=mix(vec3(0.90,1.0,1.10),vec3(1.06,1.0,0.93),smoothstep(0.0,0.45,lum));\n" +
            " vec2 vv=vUV-0.5; float vg=dot(vv,vv);\n" +
            " col*=1.0-0.50*smoothstep(0.10,0.52,vg);\n" +
            " col+=vec3(0.55,0.04,0.02)*(uSeen*smoothstep(0.16,0.50,vg));\n" +
            (grain ? " col+=(texture2D(uNoise,gl_FragCoord.xy/64.0+uNoiseOff).r-0.5)*0.030;\n" : "") +
            " col=mix(col,vec3(0.78,0.88,1.0),uFlash);\n" +
            " gl_FragColor=vec4(clamp(col,0.0,1.0),1.0); }\n";
    }
}
