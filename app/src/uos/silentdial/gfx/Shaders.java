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
    /**
     * 빛 패스 정점: 화면 → G버퍼 좌표 (확대·화소 아래 밀기·흔들림). 화소마다 일차인 값은 여기서 구해 보간한다:
     * vT = G버퍼 텍스처 좌표, vA = 밤 빛(_a) 좌표, vS = 빛줄기·렌즈 좌표(100px 단위), vN = 잡음 좌표,
     * vP.xyz = a·R + b·U (깊이 0인 월드 점), vP.w = b. 화소 셰이더는 P = vP.xyz + d·F 만 하면 된다.
     * uAB = (1/ppm, (scroll.x − u0)/ppm, −1/ppm, (v0 − scroll.y)/ppm), uAmbT = (scroll / 방 그림 크기, 1 / 방 그림 크기).
     */
    static final String VS_L =
            "uniform vec2 uScreen, uVOff, uNoiseOff; uniform vec3 uView, uVR, uVU; uniform vec4 uAB, uAmbT;\n" +
            "attribute vec2 aPos; attribute vec2 aUV; varying vec2 vUV, vT, vA, vS, vN; varying vec4 vP;\n" +
            "void main(){ vUV=aUV; vec2 g=uView.xy+(aPos-uView.xy-uVOff)*uView.z;\n" +
            " vT=vec2(g.x/800.0,1.0-g.y/1280.0); vA=g*uAmbT.zw+uAmbT.xy; vS=g*0.01; vN=aPos/64.0+uNoiseOff;\n" +
            " float a=g.x*uAB.x+uAB.y, b=g.y*uAB.z+uAB.w; vP=vec4(a*uVR+b*uVU,b);\n" +
            " vec2 p=aPos/uScreen*2.0-1.0; gl_Position=vec4(p.x,-p.y,0.0,1.0); }\n";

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
     *
     * 성능 (Mali-T628, 800×1280 = 화소 100만 개): mediump로 계산하고(highp의 두 배 빠름) 위치만 highp로 보간한다.
     * 효과마다 닿는 곳에서만 계산하도록 분기한다 (원뿔 밖·시야 밖·캐릭터가 아닌 화소는 건너뜀. Midgard는 화소마다 따로 분기해 손해가 적다).
     * 프레임 상수(시간 위상, 밤 빛 세기, 깊이 풀기 계수)는 CPU가, 비네트 모양은 텍스처(uVig)가 맡는다.
     */
    static String light(boolean march, boolean grain) {
        return "precision mediump float;\n#ifdef GL_FRAGMENT_PRECISION_HIGH\n#define HP highp\n#else\n#define HP mediump\n#endif\n" +
            "varying vec2 vUV; varying HP vec2 vT, vA, vS, vN; varying HP vec4 vP;\n" +
            "uniform sampler2D uTex, uNrm, uZ, uAmb, uShd, uNoise, uVig;\n" +
            "uniform vec3 uR, uU, uF; uniform HP vec3 uFh, uZK; uniform HP float uK1; uniform float uHasZ, uBgZ, uHasN, uHasA;\n" +
            "uniform vec3 uPL, uPD, uGL, uGD, uPHit; uniform vec2 uPFoot, uGFoot, uFootSh;\n" +
            "uniform float uOn, uGuard, uRed, uPVis, uGVis, uSeen, uFlash; uniform vec2 uAmbM; uniform vec3 uDk, uPh;\n" +
            "uniform vec3 uLensS, uGLensS; uniform vec2 uDirS, uGDirS; uniform vec4 uFt0; uniform vec2 uFt1;\n" +
            "uniform vec4 uCone, uGView, uHi; uniform vec2 uGViewK; uniform float uHiK;\n" +
            "float lam(vec3 Nw, vec3 L){ return clamp(dot(Nw,L)*2.2,0.0,1.2); }\n" +
            "HP float zdec(vec4 z){ HP vec3 k=uZK; return z.r*k.x+z.g*k.y+k.z; }\n" +
            (march ? "" :
            "float occ(vec3 L, vec3 P, vec2 F){ vec2 lp=P.xy-L.xy; float t=dot(F-L.xy,lp)/max(dot(lp,lp),0.0001); float tc=clamp(t,0.0,1.0);\n" +
            " float dd=length(L.xy+lp*tc-F); float z=mix(L.z,P.z,tc);\n" +
            " return (1.0-smoothstep(0.16,0.30,dd))*step(z,1.8)*step(0.6,length(P.xy-F))*step(0.0,t)*step(t,1.0); }\n") +
            "void main(){ vec4 c=texture2D(uTex,vT); vec4 z=texture2D(uZ,vT);\n" +
            (march ? " vec4 sh=texture2D(uShd,vT);\n" : "") +
            " float out0=step(0.5,z.b); float hasd=uHasZ*(1.0-out0); float vd=uHasZ*uBgZ*out0;\n" +
            " HP float d=mix(vP.w*uK1, zdec(z), hasd); HP vec3 Ph=vP.xyz+d*uFh; vec3 P=Ph;\n" +
            (march ? "" : " vec4 sh=vec4(1.0-0.85*uGuard*occ(uPL,P,uGFoot), 1.0-0.85*occ(uGL,P,uPFoot), 0.0, 1.0);\n") +
            " vec2 fp=P.xy-uPFoot; float fpl=length(fp);\n" +
            // 손전등을 끄면 (uDk.x → 1) 발 둘레 uDk.y m 안에서만 밤 빛이 보이고, 그 밖은 uDk.z배만 남김
            " float nr=1.0, vis=1.0; if(uDk.x>0.001){ nr=1.0-smoothstep(uDk.y*0.25,uDk.y,fpl); vis=mix(1.0,uDk.z+(1.0-uDk.z)*nr,uDk.x); }\n" +
            " vec3 col;\n" +
            " if(vd>0.5){\n" +
            // 방 밖: 아주 어두운 청회색 바닥 + 방 둘레로 옅은 안개, 2m 격자가 희미하게 (격자가 매끄럽게 highp)
            "  HP vec2 rq=abs(Ph.xy-vec2(4.44,7.05))-vec2(4.55,7.15); HP float od=length(max(rq,0.0));\n" +
            "  HP vec2 gr=abs(fract(Ph.xy*0.5+0.5)-0.5); float grid=1.0-smoothstep(0.0,0.018,min(gr.x,gr.y));\n" +
            "  vec3 vc=vec3(0.020,0.027,0.040)*(0.55+1.5*exp(-od*0.55)*smoothstep(0.0,0.9,od))+vec3(0.030,0.040,0.055)*grid*exp(-od*0.45);\n" +
            "  col=vc*(0.35+0.65*vis);\n" +
            " } else {\n" +
            "  vec3 N=vec3(0.0,uU.z,-uF.z); if(uHasN>0.5) N=normalize(texture2D(uNrm,vT).rgb*2.0-1.0);\n" +
            "  vec3 Nw=N.x*uR+N.y*uU-N.z*uF;\n" +   // 월드 노멀: lam(N, L) = N · (L를 카메라로) = Nw · L
            "  float ch=1.0-c.a;\n" +
            // 플레이어 손전등: 몸 둘레 번진 빛 + (원뿔 안에서만) 렌즈 원뿔
            "  float pl=0.0;\n" +
            "  if(uOn>0.001){ vec3 lv=uPL-P; float dl2=dot(lv,lv); float il=inversesqrt(max(dl2,0.000001)); float dl=dl2*il; vec3 ld=lv*il; float ca=-dot(ld,uPD);\n" +
            "   if(fpl<2.9 || (ca>0.80 && dl<6.2)){ float lp2=lam(Nw,ld);\n" +
            "   float spill=(1.0-smoothstep(0.4,2.9,fpl))*(0.22+0.42*lp2); float cone=0.0;\n" +
            "   if(ca>0.80 && dl<6.2) cone=smoothstep(0.80,0.93,ca)*(1.0-smoothstep(3.3,6.2,dl))*(0.80+0.55*smoothstep(0.93,0.995,ca)/(1.0+0.10*dl2))*lp2*sh.r;\n" +
            "   pl=uOn*max(spill,cone); } }\n" +
            // 경비원 손전등 (원뿔 안에서만)
            "  float gcl=0.0;\n" +
            "  if(uGuard>0.5){ vec3 gv=uGL-P; float dg2=dot(gv,gv);\n" +
            "   if(dg2<19.36){ float ig=inversesqrt(max(dg2,0.000001)); vec3 gd=gv*ig; float cg=-dot(gd,uGD);\n" +
            "    if(cg>0.80) gcl=smoothstep(0.80,0.86,cg)*(1.0-smoothstep(3.2,4.4,dg2*ig))*lam(Nw,gd)*sh.g; } }\n" +
            // 밤 빛: 방은 _a 그대로, 캐릭터는 발밑 바닥의 _a 색을 받은 것으로 (캐릭터 화소만 한 번 더 읽음)
            "  vec3 av=texture2D(uAmb,vA).rgb; vec3 amb=mix(c.rgb*vec3(0.184,0.264,0.40),av,uHasA);\n" +
            "  vec3 hv=P-uPHit; float h2=dot(hv,hv); vec3 chAdd=vec3(0.0);\n" +
            "  if(ch>0.002){ vec3 avF=texture2D(uAmb,uFt0.xy+uFt0.zw*P.x+uFt1*P.y).rgb;\n" +
            "   vec3 ambC=c.rgb*mix(vec3(0.34,0.47,0.70),avF*3.2+vec3(0.05,0.07,0.10),uHasA)*(0.75+0.5*N.y); amb=mix(amb,ambC,ch);\n" +
            // 빛이 닿은 곳 둘레의 되비침을 캐릭터는 몸 쪽으로 받음, 테두리 빛 (어둠 속에서도 윤곽이 읽히게)
            "   if(uOn>0.001) chAdd=c.rgb*vec3(1.0,0.74,0.48)*(ch*uOn*0.85*lam(Nw,normalize(vec3(0.0,0.0,0.5)-hv))*exp(-h2*0.10));\n" +
            "   float nz=1.0-clamp(N.z,0.0,1.0); float rim=ch*nz*nz*nz*(0.45+0.55*N.y);\n" +
            "   chAdd+=vec3(0.20,0.30,0.47)*rim*(0.55+0.45*uOn)*mix(1.0,0.30+0.70*nr,uDk.x); }\n" +
            "  float al=dot(amb,vec3(0.299,0.587,0.114)); amb=mix(amb,vec3(al)*vec3(0.90,1.0,1.12),uAmbM.x)*(uAmbM.y*vis);\n" +
            // 발밑 닿는 그림자 (3D 캐릭터일 때, 바닥 가까이 발 둘레만)
            "  float ao=1.0; vec2 fg=P.xy-uGFoot; float dfp=dot(fp,fp), dfg=dot(fg,fg);\n" +
            "  if(P.z<0.35 && min(dfp,dfg)<0.8) ao=1.0-(1.0-smoothstep(0.0,0.35,P.z))*(uFootSh.x*0.60*exp(-dfp*10.0)+uFootSh.y*0.60*exp(-dfg*9.0));\n" +
            "  col=amb*ao+c.rgb*(uDk.x*nr*0.11*vec3(0.75,0.88,1.0)+(ao*(1.0+0.9*ch))*(pl*vec3(0.95,0.836,0.665)+gcl*vec3(0.68,0.765,0.8925)))+chAdd;\n" +
            // 빛이 닿은 곳 둘레의 따뜻한 되비침 (그림자 속도 조금 밝힘)
            "  if(uOn>0.001 && h2<6.0) col+=c.rgb*vec3(1.0,0.78,0.52)*(uOn*0.13*exp(-h2*0.8));\n" +
            // 경비원 시야 (바닥과 낮은 가구에, 가구·벽 뒤는 그림자 버퍼로 끊김): 평소 옅게, '?' 노랑, '!' 빨강
            "  vec2 gq=vec2(P.x*90.0,1280.0-P.y*73.72);\n" +
            "  if(uCone.a>0.001 && P.z<1.0){ vec2 gp=gq-uGView.xy; float gl2=length(gp); float rr=gl2*uGViewK.y;\n" +
            "   if(rr<1.0){ float cs=dot(gp,uGView.zw)/max(gl2,1.0);\n" +
            "    if(cs>uGViewK.x-0.02){ float inc=smoothstep(uGViewK.x-0.02,uGViewK.x+0.02,cs)*(1.0-smoothstep(0.97,1.0,rr));\n" +
            "     float edge=max(smoothstep(0.90,0.97,rr),1.0-smoothstep(0.0,0.05,cs-uGViewK.x)); float wave=0.5+0.5*sin(rr*34.0-uPh.x);\n" +
            "     col+=uCone.rgb*(uCone.a*inc*(1.0-smoothstep(0.3,1.0,P.z))*(0.12+0.88*sh.g)*(1.0-0.55*rr)*(0.045+0.20*edge+0.035*wave)); } } }\n" +
            // 가까운 물건: 발자국 둘레 바닥에 고리 두 줄, 물건 자체는 따뜻하게 살짝 밝힘 (40px 안에서만)
            "  if(uHiK>0.001){ vec2 hq=abs(gq-uHi.xy)-uHi.zw; float hd=length(max(hq,0.0))+min(max(hq.x,hq.y),0.0);\n" +
            "   if(hd<40.0){ float flo=(1.0-smoothstep(0.10,0.30,P.z))*(1.0-ch);\n" +
            "    float hr=(1.0-smoothstep(0.0,3.0,abs(hd-13.0)))*0.85+(1.0-smoothstep(0.0,2.5,abs(hd-27.0)))*0.40+(1.0-smoothstep(0.0,40.0,hd))*step(0.0,hd)*0.10;\n" +
            "    col+=vec3(1.0,0.80,0.50)*(uHiK*hr*flo)+c.rgb*vec3(1.0,0.82,0.58)*(uHiK*0.30*(1.0-smoothstep(-6.0,8.0,hd))*smoothstep(0.08,0.30,P.z)*(1.0-ch)); } }\n" +
            " }\n" +
            // 공기 중 빛줄기와 렌즈 번짐: G버퍼 좌표(100px 단위)로, 표면 색과 상관없이 더함 (원뿔 안·렌즈 가까이에서만). 렌즈가 가구·몸에 가려지면 번짐 없음
            " if(uOn>0.001){ vec2 e=vS-uLensS.xy; float el2=dot(e,e);\n" +
            "  if(el2<19.36){ float el=sqrt(el2); float ea=dot(e,uDirS)/max(el,0.001);\n" +
            "   if(ea>0.86){ float shim=0.84+0.16*sin(el*7.0-uPh.y+ea*31.0)*sin(el*3.1+uPh.z+e.x*5.0);\n" +
            "    col+=vec3(0.24,0.1872,0.12)*(uOn*smoothstep(0.86,0.985,ea)*(1.0-smoothstep(0.3,4.4,el))*smoothstep(0.0,0.3,el)/(1.0+0.30*el)*shim*(0.45+0.55*sh.r)); }\n" +
            "   if(el2<0.81){ vec4 zl=texture2D(uZ,vec2(uLensS.x/8.0,1.0-uLensS.y/12.8)); float v=step(uLensS.z,zdec(zl)+0.12+zl.b);\n" +
            "    col+=vec3(1.0,0.86,0.62)*(uOn*uPVis*v)*(exp(-el2*160.0)*0.95+exp(-el2*12.0)*0.16+exp(-e.y*e.y*700.0-e.x*e.x*5.0)*0.22); } } }\n" +
            " if(uGuard>0.5){ vec2 h=vS-uGLensS.xy; float hl2=dot(h,h);\n" +
            "  if(hl2<14.44){ float hl=sqrt(hl2); float ha=dot(h,uGDirS)/max(hl,0.001);\n" +
            "   if(ha>0.85) col+=vec3(0.216,0.2592,0.342)*(smoothstep(0.85,0.985,ha)*(1.0-smoothstep(0.3,3.8,hl))*smoothstep(0.0,0.3,hl)/(1.0+0.30*hl)*(0.5+0.5*sh.g));\n" +
            "   if(hl2<0.81){ vec4 zl=texture2D(uZ,vec2(uGLensS.x/8.0,1.0-uGLensS.y/12.8)); float v=step(uGLensS.z,zdec(zl)+0.12+zl.b);\n" +
            "    col+=vec3(0.82,0.90,1.0)*(uGVis*v)*(exp(-hl2*160.0)*0.95+exp(-hl2*12.0)*0.16+exp(-h.y*h.y*700.0-h.x*h.x*5.0)*0.22); } } }\n" +
            // 마무리: 탈출 붉은 톤, 어두운 곳 청록·밝은 곳 주황, 비네트 (들키면 붉은 맥박), 필름 잡음, 번쩍임
            " if(uRed>0.001) col=mix(col,col*vec3(1.15,0.45,0.40)+vec3(0.10,0.0,0.0),uRed*0.85);\n" +
            " float lum=dot(col,vec3(0.299,0.587,0.114));\n" +
            " col*=mix(vec3(0.90,1.0,1.10),vec3(1.06,1.0,0.93),smoothstep(0.0,0.45,lum));\n" +
            " vec4 vg=texture2D(uVig,vUV); col=col*vg.r+vec3(0.55,0.04,0.02)*(uSeen*vg.g);\n" +
            (grain ? " col+=(texture2D(uNoise,vN).r-0.5)*0.030;\n" : "") +
            " if(uFlash>0.001) col=mix(col,vec3(0.78,0.88,1.0),uFlash);\n" +
            " gl_FragColor=vec4(clamp(col,0.0,1.0),1.0); }\n";
    }

    /** 비네트 모양 (빛 패스가 화면 좌표 vUV로 읽음, 64×64 선형): R = 어둡게 곱할 값, G = 들킬 때 붉은 테 세기. */
    static int[] vignettePixels() {
        int n = 64; int[] px = new int[n * n];
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            float u = (x + 0.5f) / n - 0.5f, v = (y + 0.5f) / n - 0.5f, vg = u * u + v * v;
            float r = 1 - 0.5f * smooth(0.10f, 0.52f, vg), g = smooth(0.16f, 0.50f, vg);
            px[y * n + x] = 0xff000000 | Math.round(r * 255) << 16 | Math.round(g * 255) << 8;
        }
        return px;
    }

    private static float smooth(float e0, float e1, float x) {
        float t = Math.max(0, Math.min(1, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

}
