package uos.silentdial.sfx;

import uos.silentdial.core.EndingScript;
import uos.silentdial.core.GameConfig;
import uos.silentdial.core.GameEngine;
import uos.silentdial.core.OutputCmd;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Types;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Outcome;
import uos.silentdial.core.Types.Phase;
import uos.silentdial.core.Types.SafeStage;
import uos.silentdial.core.VibTuning;
import uos.silentdial.core.VsState;

/**
 * 게임 상태 → 소리 (안드로이드 없는 순수 Java, PC 테스트 대상).
 *
 * 입력은 둘이다.
 * <ul>
 * <li>{@link #command}: 엔진이 낸 출력 명령(피에조 소리, 무전 삑, 다이얼 진동 틱)을 그 직전·직후 스냅샷과 함께.
 *     같은 Types.Sound라도 어디서 났는지에 따라 다른 소리가 된다 (예: OK = 숫자 확정 / 힌트 획득).</li>
 * <li>{@link #tick}: Mix.TICK_MS마다 지금 스냅샷. 앞 스냅샷과 견줘 바뀐 것(화면, 메뉴, 손전등, 경비원 아이콘, 문 …)과
 *     시간으로 나는 것(발소리, 심장 소리, 반복 소리 크기)을 정한다.</li>
 * </ul>
 * 둘 다 소리 스레드 하나에서만 부른다. tick 안에서는 객체를 만들지 않는다 (상태는 모두 기본형).
 * 변형 고르기·속도 흔들기·실제 크기 계산은 AudioSink(AudioEngine)가 한다.
 */
public final class AudioDirector {
    private static final long NEVER = Long.MIN_VALUE / 4;
    private static final int PENDING = 8;

    /** 무전 삑 음 번호 0..23 → 재생 속도 (0.63 … 1.59배, 가운데가 1). */
    private static final float[] BEEP_RATE = new float[24];
    static {
        for (int i = 0; i < 24; i++) BEEP_RATE[i] = (float) Math.pow(2, (i - 11.5) * 16 / 23 / 12);
    }

    private final AudioSink out;
    private final boolean introHasAudio;

    // ---- 앞 스냅샷에서 기억해 둔 것 ----
    private boolean have, lPlay;
    private Phase lPhase;
    private Mode lMode;
    private int lMenu, lIcon, lNoiseN, lPost, lTab;
    private boolean lCovered, lToolsOwned, lKeypadOpen, lGuardVisible, lRevealed;
    private String lRoom, lFocus;
    private float lPx, lPy, lGx, lNoiseAge;
    // 메인 금고 4단계 · 열림 연출 · 엔딩
    private boolean lMain, lDrillOn, lThrough, lLocked;
    private int lBrush, lEndShot;
    private long lOpenMs;
    // 대전 LOBBY: 관제사 연결 (VsState.link, 대전 상태가 없으면 LINK_NONE)
    private int lLink;

    // ---- 시각 ----
    private long now, lastTick = NEVER;
    private long nextStep = NEVER, nextGStep = NEVER, lastMoveAt = NEVER;
    private long hintAt = NEVER, failAt = NEVER, radioLockAt = NEVER, resultAt = NEVER;
    private boolean stingDone = true;   // 이번 판의 결과 스팅어를 냈음
    private long leaveAt = NEVER, revealAt = NEVER;
    private boolean revealDecoy, revealDust, beating;
    private float tension;
    private final long[] cueAt = new long[Cue.COUNT];
    private final float[] sent = new float[Cue.LOOP_COUNT];

    // ---- 조금 뒤에 날 소리 ----
    private final boolean[] pUsed = new boolean[PENDING];
    private final int[] pCue = new int[PENDING];
    private final long[] pAt = new long[PENDING];
    private final float[] pGain = new float[PENDING], pPan = new float[PENDING], pRate = new float[PENDING];

    /** @param introHasAudio 인트로 영상이 제 소리를 냄 (GL 렌더러). true면 인트로 동안 반복 소리를 모두 끈다. */
    public AudioDirector(AudioSink out, boolean introHasAudio) {
        this.out = out; this.introHasAudio = introHasAudio;
        java.util.Arrays.fill(cueAt, NEVER);
        java.util.Arrays.fill(sent, -1f);
    }

    /** 지금 긴장 0..1 (시험·디버그). */
    public float tension() { return tension; }

    // =====================================================================
    // 출력 명령 (엔진이 낸 순서대로, 그 명령을 낸 handle()의 직전·직후 스냅샷)
    // =====================================================================

    public void command(OutputCmd c, RenderSnapshot before, RenderSnapshot after, long t) {
        now = t;
        switch (c.type) {
            case VIB_TICK:   // 다이얼이 한 칸 넘어감 (금고 화면에서만 옴, 감시 중에는 안 옴). 메인 금고의 쓸기·철사 진동은 제 소리가 따로 있음
                if (after.safeStage == SafeStage.DIAL) dialTick(c.a);
                break;
            case PIEZO_TONE:   // 메인 금고 PICK에서는 철사 찔러 보기 (음 높이 = 가까운 정도), 그 밖에는 무전 삑
                if (after.mainSafe && after.mode == Mode.SAFE && after.safeStage == SafeStage.PICK) pickTing(after);
                else emit(Cue.RADIO_BEEP, 1f, 0f, BEEP_RATE[c.a < 0 ? 0 : c.a > 23 ? 23 : c.a]);
                break;
            case PIEZO: if (c.sound != null) piezo(c.sound, before, after); break;
            default: break;
        }
    }

    private void piezo(Types.Sound snd, RenderSnapshot before, RenderSnapshot after) {
        switch (snd) {
            case KEY:   // 키패드 키
                emit(Cue.KEY_PRESS, 1f, 0f, 1f);
                break;
            case OK:   // 숫자 확정 (마지막 숫자는 OPEN이 옴) / 힌트 획득 (조사, 지문, 무전, 금고만 버전 입김)
                if (before.mode == Mode.SAFE && after.mode == Mode.SAFE && after.digitIndex != before.digitIndex) emit(Cue.DIAL_SET, 1f, 0f, 1f);
                else chime(Cue.HINT, before, after);
                break;
            case TICK:   // 쓸모없는 메모 (DECOY)
                chime(Cue.DECOY, before, after);
                break;
            case FAIL:   // 틀린 숫자 / 틀린 키패드 / 시간 초과 (결과음은 화면 전환에서 냄)
                if ((after.phase == Phase.RESULT || after.phase == Phase.ENDING) && before.phase != after.phase && after.outcome == Outcome.TIMEOUT) break;
                failAt = now;
                emit(before.mode == Mode.KEYPAD ? Cue.KEY_WRONG : Cue.DIAL_WRONG, 1f, 0f, 1f);
                break;
            case OPEN:   // 잠금이 풀림: 키패드면 승인음, 금고면 빗장 → 문
                if (before.mode == Mode.KEYPAD) emit(Cue.KEY_OK, 1f, 0f, 1f);
                else if (after.mainSafe) emit(Cue.BOLT, 1f, 0f, 1f);   // 메인 금고: 휠 → 문 → 장부는 열림 연출 박자(openingMs)에 맞춰 opening()에서
                else { emit(Cue.SAFE_UNLOCK, 1f, 0f, 1f); later(Cue.SAFE_OPEN, Mix.SAFE_OPEN_AFTER_MS, 1f, 0f, 1f); }
                break;
            case WARN:   // 감시 중에 움직이거나 빛을 켬 (적발) / 탈출 시작 (경보는 화면 전환에서 냄)
                if (after.phase == Phase.ESCAPE && before.phase != Phase.ESCAPE) break;
                alert(after);
                break;
            case RADIO:   // 무전 수신 성공
                radioLockAt = now;
                emit(Cue.RADIO_LOCK, 1f, 0f, 1f);
                later(Cue.VO_RADIO, 400, 1f, 0f, 1f);
                break;
            case PING:   // 예전 엔진의 철사 소리 (지금 엔진은 PIEZO_TONE으로 냄)
                pickTing(after);
                break;
            case SET:   // 철사 고정 (마지막 철사는 RELOCK이 옴)
                emit(Cue.PICK_SET, 1f, 0f, 1f);
                break;
            case RELOCK:   // 마지막 철사 고정 → 보조 걸쇠 해제
                emit(Cue.PICK_SET, 1f, 0f, 1f);
                later(Cue.RELOCK_OPEN, Mix.RELOCK_AFTER_SET_MS, 1f, 0f, 1f);
                break;
            case GLASS:   // 보호 유리 파손
                emit(Cue.GLASS_BREAK, 1f, 0f, 1f);
                break;
            case SWEEP:   // 쇳가루가 걷힘: 입김이면 입김 소리, 다 쓸어 낸 것이면 쓸기 소리(stage)가 대신함
                if (after.brushCount == before.brushCount) emit(Cue.BLOW, 1f, 0f, 1f);
                break;
            default:   // STEP(경비원 접근), SIREN·CLEAR(결과), GRIND(드릴 과부하): 스냅샷에서 더 정확히 알 수 있어 거기서 냄
                break;
        }
    }

    /** 힌트·헛것 소리. 입김으로 드러난 것이면 입김 소리(스냅샷에서 냄) 뒤로 미룬다. */
    private void chime(int cue, RenderSnapshot before, RenderSnapshot after) {
        hintAt = now;
        if (after.focusDust && after.focusRevealed && !before.focusRevealed) later(cue, Mix.HINT_AFTER_BLOW_MS, 1f, 0f, 1f);
        else emit(cue, 1f, 0f, 1f);
    }

    private void dialTick(int ms) {
        if (now - cueAt[Cue.DIAL_TICK] < Mix.DIAL_TICK_GAP_MS) return;
        // 틱이 길수록(P4: 정답에 가까울수록) 조금 낮고 묵직하게 — 진동이 알려 주는 것과 같은 정보
        // 틱 길이는 core/VibTuning(파일로 조정)이 정하므로 가장 짧은 틱 → 가장 긴 틱을 0..1로 옮겨 씀
        float k = (ms - VibTuning.baseTickMs()) / (float) VibTuning.tickSpanMs();
        if (k < 0) k = 0; else if (k > 1) k = 1;
        float vol = VibTuning.tickSound() / 100f;   // 진동이 소리에 묻히는지 볼 때 줄임 (vib.properties의 tick.sound, 12/17)
        if (vol <= 0) return;
        emit(Cue.DIAL_TICK, (0.85f + k * 0.15f) * vol, 0f, 1f - k * 0.144f);
    }

    // =====================================================================
    // 매 틱
    // =====================================================================

    public void tick(RenderSnapshot s, long t) {
        long dt = lastTick == NEVER ? 0 : t - lastTick;
        if (dt < 0) dt = 0; else if (dt > 250) dt = 250;
        lastTick = t; now = t;
        if (s == null || s.phase == null) return;
        boolean play = s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE;
        if (have) observe(s, play);
        steps(s, play);
        tension(s, play, dt);
        heartbeat(play && s.mode != Mode.OPENING);
        loops(s);
        deferred();
        remember(s, play);
    }

    private void remember(RenderSnapshot s, boolean play) {
        have = true; lPlay = play;
        lPhase = s.phase; lMode = s.mode; lMenu = s.menuIndex;
        lCovered = s.lightCovered;
        lPost = s.post; lTab = s.recordsTab;
        lRoom = s.room; lPx = s.px; lPy = s.py; lGx = s.gx;
        lGuardVisible = s.guardVisible; lIcon = s.guardIcon;
        lToolsOwned = s.toolsOwned; lKeypadOpen = s.keypadOpen;
        lFocus = s.focusId; lRevealed = s.focusRevealed;
        lNoiseN = s.noises == null ? 0 : s.noises.length / 4;
        lNoiseAge = youngest(s.noises);
        lMain = s.mainSafe; lDrillOn = s.drillOn; lThrough = s.drillThrough; lLocked = s.drillLocked; lBrush = s.brushCount;
        lOpenMs = s.mainSafe && s.mode == Mode.OPENING ? s.openingMs : -1;
        lEndShot = s.endShot;
        lLink = s.vs == null ? VsState.LINK_NONE : s.vs.link;
    }

    private static float youngest(float[] noises) {
        float y = 2f;
        if (noises != null) for (int i = 3; i < noises.length; i += 4) if (noises[i] < y) y = noises[i];
        return y;
    }

    // ---------------------------------------------------------------------
    // 바뀐 것
    // ---------------------------------------------------------------------

    private void observe(RenderSnapshot s, boolean play) {
        Phase ph = s.phase;
        if (ph != lPhase) { phaseChanged(lPhase, ph, s); return; }
        if (ph == Phase.TITLE || ph == Phase.DIFFICULTY) {
            if (s.menuIndex != lMenu) emit(Cue.UI_MOVE, 1f, 0f, 1f);
            return;
        }
        if (ph == Phase.LOBBY) { lobbyLink(s); return; }
        if (ph == Phase.RANKING) { if (s.recordsTab != lTab) emit(Cue.UI_MOVE, 1f, 0f, 1f); return; }
        if (ph == Phase.RESULT) { resultChanged(s); return; }
        if (ph == Phase.ENDING) {   // 편지 장면이 시작되면 편지를 펼치는 소리. 성공은 안도하는 장면(DAWN)이 시작될 때 결과음
            if (s.endShot != lEndShot) letter(s);
            if (!stingDone && s.outcome == Outcome.CLEAR && s.endShot >= EndingScript.CLEAR_STING_SHOT) sting(s);
            return;
        }
        if (!play || !lPlay) return;

        Mode md = s.mode;
        if (s.lightCovered != lCovered) emit(s.lightCovered ? Cue.LIGHT_OFF : Cue.LIGHT_ON, 1f, 0f, 1f);
        if (md != lMode) modeChanged(lMode, md);
        if (s.mainSafe && md == Mode.OPENING) opening(s);
        else if (s.mainSafe || lMain) stage(s);   // 금고 화면을 떠나며 드릴이 멈춘 것도 여기서
        if (!s.map || s.room == null || lRoom == null) return;

        boolean sameRoom = s.room.equals(lRoom);
        if (!sameRoom) {
            emit(Cue.DOOR, 1f, 0f, 1f);   // 플레이어가 문을 지남
        } else if (s.guardVisible != lGuardVisible) {
            // 경비원이 이 방으로 들어오거나 나감: 그쪽에서 문 소리
            emit(Cue.DOOR, 0.55f, s.guardVisible ? guardPan(s) : pan(lGx - s.px), 1f);
            if (s.guardVisible && ph == Phase.ESCAPE) voice(Cue.VO_ALERT, s, 150);
        }

        int ic = s.guardIcon;
        if (ic != lIcon) {
            if (ic == 2) {   // '!' 들킴. 탈출 중에는 경보가 울리고 있으니 목소리만
                if (ph == Phase.ESCAPE) voice(Cue.VO_ALERT, s, 0); else alert(s);
            } else if (ic == 1 && lIcon == 0) {   // '?' 수상하게 여김
                if (now - cueAt[Cue.GUARD_Q] >= Mix.Q_STING_GAP_MS) emit(Cue.GUARD_Q, 1f, 0f, 1f);
                voice(Cue.VO_Q, s, Mix.VOICE_AFTER_STING_MS);
            } else if (ic == 0 && lIcon == 1) {   // '?' 풀림
                voice(Cue.VO_LOST, s, 0);
            }
        }

        if (s.toolsOwned && !lToolsOwned) emit(Cue.ITEM, 1f, 0f, 1f);   // 작은 금고의 연장 주머니
        if (s.keypadOpen && !lKeypadOpen) emit(Cue.DOOR, 0.9f, 0f, 0.92f);   // 안쪽 문이 열림

        // 조사 중인 물건이 드러남 (입김 / 손전등을 켬)
        if (s.focusRevealed && !lRevealed && s.focusId != null && s.focusId.equals(lFocus)) {
            if (s.focusDust) emit(Cue.BLOW, 1f, 0f, 1f);
            // 힌트 소리는 엔진 명령(OK·TICK)으로 난다. 명령이 없는 물건(힌트 칸이 빔)만 조금 기다렸다가 대신 냄
            revealAt = now; revealDust = s.focusDust; revealDecoy = s.focusDecoy || s.focusText == null;
        }

        // 플레이어가 낸 소음 (부딪힘, 다이얼을 빨리 돌림). 틀린 키패드는 그 소리가 대신함
        int n = s.noises == null ? 0 : s.noises.length / 4;
        // 메인 금고 단계(드릴 과부하·유리 파손·쓸기)의 소음도 제 소리가 대신함
        if (n > 0 && sameRoom && (n > lNoiseN || youngest(s.noises) < lNoiseAge - 0.02f) && !(lMode == Mode.KEYPAD && md != Mode.KEYPAD)
                && !(s.mainSafe && s.safeStage != SafeStage.DIAL))
            emit(Cue.NOISE, md == Mode.MAP ? 1f : 0.6f, 0f, 1f);
    }

    /** 메인 금고 DRILL·BLOW 단계에서 바뀐 것 (철사·유리·입김은 엔진 명령으로 난다). */
    private void stage(RenderSnapshot s) {
        if (s.drillOn != lDrillOn) {
            if (s.drillOn) emit(Cue.DRILL_START, 1f, 0f, 1f);
            else if (now - cueAt[Cue.GLASS_BREAK] > 300) emit(Cue.DRILL_STOP, 1f, 0f, 1f);   // 유리가 깨져 멈춘 것이면 그 소리가 대신함
        }
        if (s.drillThrough && !lThrough) emit(Cue.DRILL_THROUGH, 1f, 0f, 1f);
        // 과열 잠금: 멈춤 소리(위) + 달아오른 날이 식는 '치익' (전용 파일이 없어 입김 소리를 높고 작게)
        if (s.drillLocked && !lLocked) emit(Cue.BLOW, Mix.OVERHEAT_HISS_GAIN, 0f, Mix.OVERHEAT_HISS_RATE);
        if (lMain && s.brushCount > lBrush) emit(Cue.BRUSH, 1f, (s.brushCount & 1) == 0 ? 0.3f : -0.3f, 1f);   // 좌우로 번갈아
    }

    /** 메인 금고 열림 연출: 빗장(엔진 명령 OPEN) → 휠 → 문 → 장부 → 경보. 박자는 GameConfig.MAIN_OPEN_*. */
    private void opening(RenderSnapshot s) {
        long a = lOpenMs, b = s.openingMs;
        if (a < GameConfig.MAIN_OPEN_WHEEL_MS && b >= GameConfig.MAIN_OPEN_WHEEL_MS) emit(Cue.WHEEL, 1f, 0f, 1f);
        if (a < GameConfig.MAIN_OPEN_DOOR_MS && b >= GameConfig.MAIN_OPEN_DOOR_MS) emit(Cue.DOOR_HEAVY, 1f, 0f, 1f);
        if (a < GameConfig.MAIN_OPEN_LEDGER_MS && b >= GameConfig.MAIN_OPEN_LEDGER_MS) emit(Cue.LEDGER, 1f, 0f, 1f);
        if (a < GameConfig.MAIN_OPEN_ALARM_MS && b >= GameConfig.MAIN_OPEN_ALARM_MS) emit(Cue.ALARM_START, 1f, 0f, 1f);
    }

    private void letter(RenderSnapshot s) {
        EndingScript.Shot[] shots = EndingScript.of(s.outcome);
        if (s.endShot >= 0 && s.endShot < shots.length && shots[s.endShot].kind == EndingScript.Kind.LETTER) emit(Cue.LETTER, 1f, 0f, 1f);
    }

    private void phaseChanged(Phase from, Phase to, RenderSnapshot s) {
        nextStep = nextGStep = NEVER;
        leaveAt = revealAt = NEVER;
        switch (to) {
            case TITLE:
                if (from == Phase.BOOT) break;
                emit(from == Phase.RESULT ? Cue.UI_OK : Cue.UI_BACK, 1f, 0f, 1f);
                break;
            case DIFFICULTY:
                emit(from == Phase.INTRO ? Cue.UI_BACK : Cue.UI_OK, 1f, 0f, 1f);
                break;
            case HOW_TO: case RANKING: case INTRO: case LOBBY:
                emit(Cue.UI_OK, 1f, 0f, 1f);
                break;
            case READY:
                emit(Cue.READY, 1f, 0f, 1f);
                break;
            case PAUSED:
                emit(Cue.UI_OK, 0.8f, 0f, 0.94f);
                break;
            case PLAYING:
                if (from == Phase.PAUSED) emit(Cue.UI_OK, 0.8f, 0f, 1f);
                break;
            case ESCAPE:
                if (from == Phase.PAUSED) emit(Cue.UI_OK, 0.8f, 0f, 1f);
                // 메인 금고 열림 연출을 끝까지 봤으면 경보는 그 안(MAIN_OPEN_ALARM_MS)에서 이미 울림
                else if (now - cueAt[Cue.ALARM_START] > Mix.ALARM_START_GAP_MS) emit(Cue.ALARM_START, 1f, 0f, 1f);
                break;
            case ENDING:   // 판이 끝남 (맵 버전). 성공은 문을 밀고 나가는 소리만 (결과음은 DAWN에서), 붙잡힘·시간 초과는 여기서 결과음
                stingDone = false;
                if (s.outcome == Outcome.CLEAR && s.endLeadMs > 0) { resultAt = NEVER; emit(Cue.DOOR_HEAVY, 1f, 0f, 1f); }
                else sting(s);
                letter(s);
                break;
            case RESULT:
                if (from == Phase.ENDING && stingDone) break;   // 엔딩에서 이미 냄 (DAWN 전에 건너뛰었으면 여기서)
                sting(s);
                break;
            default: break;
        }
    }

    /**
     * 대전 LOBBY: 관제사 폰이 붙으면 확인음, 붙어 있던 폰이 떨어지면(LOST 또는 LEAVE) 뒤로음.
     * LOBBY에 들어온 첫 스냅샷은 phaseChanged가 받으므로 여기 안 옴 (그때 이미 붙어 있던 폰은 소리 없음).
     */
    private void lobbyLink(RenderSnapshot s) {
        int link = s.vs == null ? VsState.LINK_NONE : s.vs.link;
        if (link == lLink) return;
        if (link == VsState.LINK_CONNECTED) emit(Cue.UI_OK, 1f, 0f, 1f);
        else if (lLink == VsState.LINK_CONNECTED) emit(Cue.UI_BACK, 1f, 0f, 1f);
    }

    /** 결과 스팅어 한 번 (판마다). */
    private void sting(RenderSnapshot s) {
        stingDone = true;
        resultAt = now;
        emit(s.outcome == Outcome.CLEAR ? Cue.CLEAR : s.outcome == Outcome.CAUGHT ? Cue.CAUGHT : Cue.TIMEOUT, 1f, 0f, 1f);
    }

    /** 결과 화면의 온라인 기록 (12/11): 올리기 = 확인음, 안 올림·창 닫음 = 뒤로, 서버에 올라감 = 확인음. */
    private void resultChanged(RenderSnapshot s) {
        if (s.post == lPost) return;
        if (lPost == GameEngine.POST_ASK && s.post == GameEngine.POST_NAMING) emit(Cue.UI_OK, 1f, 0f, 1f);
        else if (s.post == GameEngine.POST_DECLINED || (lPost == GameEngine.POST_NAMING && s.post == GameEngine.POST_ASK)) emit(Cue.UI_BACK, 1f, 0f, 1f);
        else if (s.post == GameEngine.POST_SAVED) emit(Cue.UI_OK, 1f, 0f, 1f);
    }

    private void modeChanged(Mode from, Mode to) {
        if (to == Mode.MAP) {
            // 나가기 소리는 조금 미룸: 틀린 키패드·무전 수신으로 나온 것이면 그 소리가 대신함
            if (from != Mode.OPENING) leaveAt = now;
        } else if (from == Mode.MAP) {
            if (to == Mode.INSPECT) emit(Cue.INSPECT, 1f, 0f, 1f);
            else if (to == Mode.RADIO) emit(Cue.UI_OK, 0.8f, 0f, 1f);
            else if (to == Mode.SAFE || to == Mode.KEYPAD) emit(Cue.INSPECT, 0.7f, 0f, 0.9f);
        }
    }

    /** 조금 미뤄 둔 판단과 예약한 소리. */
    private void deferred() {
        if (leaveAt != NEVER && now - leaveAt >= 70) {
            if (now - failAt > 400 && now - radioLockAt > 400) emit(Cue.UI_BACK, 0.6f, 0f, 1f);
            leaveAt = NEVER;
        }
        if (revealAt != NEVER && now - revealAt >= 90) {
            long d = hintAt - revealAt;
            if (d < 0) d = -d;
            if (hintAt == NEVER || d > 300) {
                int cue = revealDecoy ? Cue.DECOY : Cue.HINT;
                if (revealDust) later(cue, Mix.HINT_AFTER_BLOW_MS - 90, 1f, 0f, 1f); else emit(cue, 1f, 0f, 1f);
            }
            revealAt = NEVER;
        }
        for (int i = 0; i < PENDING; i++) {
            if (pUsed[i] && now >= pAt[i]) { pUsed[i] = false; emit(pCue[i], pGain[i], pPan[i], pRate[i]); }
        }
    }

    // ---------------------------------------------------------------------
    // 발소리
    // ---------------------------------------------------------------------

    private void steps(RenderSnapshot s, boolean play) {
        // 플레이어: 걷는 중이고 실제로 자리가 바뀌는 동안만 (벽에 막혀 제자리면 안 남), 멈추면 바로 끊김
        boolean walking = false;
        if (play && s.map && s.mode == Mode.MAP && s.room != null) {
            if (lPlay && lRoom != null && s.room.equals(lRoom) && (s.px != lPx || s.py != lPy)) lastMoveAt = now;
            walking = s.moving && now - lastMoveAt <= 130;
        }
        if (!walking) nextStep = NEVER;
        else {
            if (nextStep == NEVER) {
                nextStep = now + 30;
                long min = cueAt[Cue.STEP] + Mix.STEP_MS;   // 잠깐 끊겼다 이어지면 박자를 지킴
                if (nextStep < min) nextStep = min;
            }
            if (now >= nextStep) {
                emit(Cue.STEP, 1f, 0f, 1f);
                nextStep += Mix.STEP_MS;
                if (nextStep <= now) nextStep = now + Mix.STEP_MS;
            }
        }

        // 경비원: 같은 방이면 위치에 따라 방향·크기, 다른 방이면 단계에 따라 작고 먹먹하게. 금고만 버전은 단계 1~3
        boolean g = false;
        float gain = 0, p = 0, rate = 1;
        int interval = Mix.GSTEP_WALK_MS;
        if (play && s.mode != Mode.OPENING) {
            if (!s.map) {
                gain = Mix.GSTEP_CYCLE_GAIN[level(s)];
                interval = Mix.GSTEP_CYCLE_MS;
                g = s.mode == Mode.SAFE && gain > 0;
            } else if (s.gMoving && s.room != null) {
                if (s.guardVisible) { gain = guardGain(s); p = guardPan(s); }
                else { gain = Mix.GSTEP_FAR_GAIN[level(s)]; rate = Mix.MUFFLE_RATE; }
                if (s.phase == Phase.ESCAPE && s.guardIcon == 2) interval = Mix.GSTEP_RUN_MS;   // 추격
                g = gain > 0;
            }
        }
        if (!g) nextGStep = NEVER;
        else {
            if (nextGStep == NEVER) {
                nextGStep = now;
                long min = cueAt[Cue.GSTEP] + interval;
                if (nextGStep < min) nextGStep = min;
            }
            if (now >= nextGStep) { emit(Cue.GSTEP, gain, p, rate); nextGStep = now + interval; }
        }
    }

    private static int level(RenderSnapshot s) { return s.guardLevel < 0 ? 0 : s.guardLevel > 4 ? 4 : s.guardLevel; }

    // ---------------------------------------------------------------------
    // 긴장 → 심장 소리, 음악
    // ---------------------------------------------------------------------

    private void tension(RenderSnapshot s, boolean play, long dt) {
        if (s.phase == Phase.PAUSED) return;   // 멈춘 동안 그대로
        float target = 0;
        if (play && s.mode != Mode.OPENING) {
            target = s.map ? Mix.LEVEL_TENSION[level(s)] : Mix.LEVEL_TENSION_CYCLE[level(s)];
            if (s.map && s.guardIcon == 1 && target < Mix.TENSION_Q) target = Mix.TENSION_Q;
            if (s.watching || s.seen || (s.map && s.guardIcon == 2)) target = 1f;
            target += s.suspicion * 0.003f;
            if (target > 1f) target = 1f;
        } else if (!play) {
            tension = 0;
            return;
        }
        float step = dt / 1000f;
        if (target > tension) { tension += Mix.TENSION_UP * step; if (tension > target) tension = target; }
        else { tension -= Mix.TENSION_DOWN * step; if (tension < target) tension = target; }
    }

    private void heartbeat(boolean active) {
        if (!active) { beating = false; return; }
        if (!beating && tension >= Mix.HEART_ON) beating = true;
        else if (beating && tension < Mix.HEART_OFF) beating = false;
        if (!beating) return;
        float k = (tension - Mix.HEART_ON) / (1f - Mix.HEART_ON);
        if (k < 0) k = 0; else if (k > 1) k = 1;
        // 간격은 지금 긴장으로 매번 다시 잼: 갑자기 들키면 다음 박을 기다리지 않고 바로 빨라짐
        long interval = Mix.HEART_SLOW_MS - (long) ((Mix.HEART_SLOW_MS - Mix.HEART_FAST_MS) * k);
        if (now - cueAt[Cue.HEARTBEAT] >= interval) emit(Cue.HEARTBEAT, Mix.HEART_GAIN_MIN + (1f - Mix.HEART_GAIN_MIN) * k, 0f, 1f);
    }

    // ---------------------------------------------------------------------
    // 반복 소리
    // ---------------------------------------------------------------------

    private void loops(RenderSnapshot s) {
        float amb = 0, title = 0, stealth = 0, tense = 0, esc = 0, alarm = 0, radio = 0, drill = 0;
        int fade = 600;
        switch (s.phase) {
            case BOOT: case TITLE: case DIFFICULTY: case HOW_TO: case RANKING: case LOBBY:
                title = 1f; fade = 900;
                break;
            case INTRO:   // 영상이 제 소리를 냄
                title = introHasAudio ? 0f : Mix.INTRO_MUSIC_NO_VIDEO; fade = 500;
                break;
            case READY:
                amb = 1f; stealth = 0.7f; fade = 1500;
                break;
            case PLAYING: case ESCAPE: case PAUSED: {
                float k = s.phase == Phase.PAUSED ? Mix.PAUSE_DUCK : 1f;
                if (s.phase == Phase.ESCAPE || (s.phase == Phase.PAUSED && s.escape)) {
                    amb = Mix.ESCAPE_AMB * k; alarm = Mix.ESCAPE_ALARM * k; esc = Mix.ESCAPE_MUSIC * k;
                    fade = 500;
                } else {
                    float duck = 1f, ambK = 1f;
                    switch (s.mode) {
                        case SAFE:
                            duck = Mix.DUCK_SAFE; ambK = Mix.AMB_SAFE;
                            // 드릴: 반복 소리의 속도는 바꿀 수 없어서(AudioSink.loop) 크기로만 — 약하면 작게, 과하면·헛돌면 크게
                            if (s.drillOn) drill = s.drillThrough ? Mix.DRILL_FREE : s.drillBand < 0 ? Mix.DRILL_UNDER : s.drillBand > 0 ? Mix.DRILL_OVER : Mix.DRILL_IN;
                            break;
                        case KEYPAD: duck = Mix.DUCK_KEYPAD; break;
                        case INSPECT: duck = Mix.DUCK_INSPECT; break;
                        case OPENING: duck = Mix.DUCK_OPENING; break;
                        case RADIO:
                            duck = Mix.DUCK_RADIO; ambK = 0.5f;
                            radio = (1f - (1f - Mix.RADIO_STATIC_LOCKED) * s.radioSignal) * k;
                            break;
                        default: break;
                    }
                    float x = (tension - Mix.TENSE_FROM) / (Mix.TENSE_TO - Mix.TENSE_FROM);
                    if (x < 0) x = 0; else if (x > 1) x = 1;
                    x = x * x * (3 - 2 * x);
                    amb = ambK * k; stealth = (1f - 0.8f * x) * duck * k; tense = x * duck * k;
                    fade = 350;
                }
                break;
            }
            case RESULT:   // 결과음이 울리는 동안은 조용히, 그 뒤 타이틀 음악을 작게
                if (resultAt != NEVER && now - resultAt >= Mix.RESULT_MUSIC_AFTER_MS) { title = Mix.RESULT_MUSIC; fade = 2500; }
                else fade = 400;
                break;
            case ENDING: {   // 엔딩 컷: 영상 장면은 영상이 제 소리를 내므로 음악을 끄고, 편지 장면(영상 소리 없음)에는 잔잔한 음악
                EndingScript.Shot[] shots = EndingScript.of(s.outcome);
                if (s.outcome == Outcome.CLEAR && s.endShot < EndingScript.CLEAR_STING_SHOT) {   // 리드인·OUT: 긴장 유지 (경보가 멀어지며 계속)
                    alarm = Mix.ESCAPE_ALARM * (s.endLeadMs > 0 ? 1f : Mix.ENDING_OUT_ALARM); fade = 600;
                    break;
                }
                boolean letter = s.endShot >= 0 && s.endShot < shots.length && shots[s.endShot].kind == EndingScript.Kind.LETTER;
                if (letter) { title = Mix.ENDING_MUSIC; fade = 1500; }
                else if (introHasAudio) fade = 600;
                else if (resultAt != NEVER && now - resultAt >= Mix.RESULT_MUSIC_AFTER_MS) { title = Mix.ENDING_MUSIC; fade = 2500; }   // 영상이 없으면(Canvas) 결과음 뒤로 음악
                else fade = 400;
                break;
            }
            default: break;
        }
        set(Cue.L_AMB, amb, fade); set(Cue.L_TITLE, title, fade);
        set(Cue.L_STEALTH, stealth, fade); set(Cue.L_TENSE, tense, fade);
        set(Cue.L_ESCAPE, esc, fade); set(Cue.L_ALARM, alarm, fade); set(Cue.L_RADIO, radio, fade);
        set(Cue.L_DRILL, drill, drill > 0 ? Mix.DRILL_FADE_MS : Mix.DRILL_STOP_FADE_MS);
    }

    /** 목표가 눈에 띄게 바뀔 때만 보냄 (틱마다 부르지 않게). */
    private void set(int loop, float v, int fade) {
        float d = v - sent[loop];
        if (d < 0) d = -d;
        if (d < 0.03f && !(v == 0f && sent[loop] != 0f)) return;
        sent[loop] = v;
        out.loop(loop, v, fade);
    }

    // ---------------------------------------------------------------------
    // 경비원 소리의 방향·거리, 내보내기
    // ---------------------------------------------------------------------

    /** 좌우 차이(px) → -PAN_MAX..PAN_MAX. */
    public static float pan(float dx) {
        float p = dx / Mix.PAN_PX;
        if (p < -1) p = -1; else if (p > 1) p = 1;
        return p * Mix.PAN_MAX;
    }

    /** 거리(px) → 크기 1..0 (GUARD_HALF_PX에서 절반). */
    public static float attenuation(float dist) {
        float q = dist / Mix.GUARD_HALF_PX;
        return 1f / (1f + q * q);
    }

    private static float guardPan(RenderSnapshot s) { return s.map && s.guardVisible ? pan(s.gx - s.px) : 0f; }

    private static float guardGain(RenderSnapshot s) {
        if (!s.map) return 1f;
        if (!s.guardVisible) return 0.4f;
        float dx = s.gx - s.px, dy = (s.gy - s.py) / GameConfig.VERTICAL_SCALE;
        float g = attenuation((float) Math.sqrt(dx * dx + dy * dy));
        return g < Mix.GUARD_MIN_GAIN ? Mix.GUARD_MIN_GAIN : g;
    }

    /** '!' 알림음 + 목소리. 금방 다시 나지 않게 간격을 둠. */
    private void alert(RenderSnapshot s) {
        if (now - cueAt[Cue.GUARD_ALERT] >= Mix.ALERT_STING_GAP_MS) emit(Cue.GUARD_ALERT, 1f, 0f, 1f);
        voice(Cue.VO_ALERT, s, Mix.VOICE_AFTER_STING_MS);
    }

    /** 경비원 목소리: 방향은 위치대로, 크기는 멀어도 알아들을 만큼. 같은 종류는 GUARD_VOICE_GAP_MS 안에 다시 안 남. */
    private void voice(int cue, RenderSnapshot s, int delayMs) {
        if (now - cueAt[cue] < Mix.GUARD_VOICE_GAP_MS) return;
        cueAt[cue] = now;
        float g = 0.45f + 0.55f * guardGain(s);
        if (delayMs <= 0) emit(cue, g, guardPan(s), 1f); else later(cue, delayMs, g, guardPan(s), 1f);
    }

    /** 철사 찔러 보기: 실린더가 많이 돌수록(정답에 가까울수록) 높고 또렷하게. 이 단계의 단서는 이 소리·스텝모터·화면 막대뿐 (진동 없음). */
    private void pickTing(RenderSnapshot after) {
        float k = after.pickTurn < 0 ? 0 : after.pickTurn > 1 ? 1 : after.pickTurn;
        emit(Cue.PICK_TING, Mix.PICK_TING_GAIN_MIN + (1f - Mix.PICK_TING_GAIN_MIN) * k, 0f,
                Mix.PICK_TING_RATE_MIN + (Mix.PICK_TING_RATE_MAX - Mix.PICK_TING_RATE_MIN) * k);
    }

    private void emit(int cue, float gain, float pan, float rate) {
        cueAt[cue] = now;
        out.play(cue, gain, pan, rate);
    }

    private void later(int cue, int delayMs, float gain, float pan, float rate) {
        for (int i = 0; i < PENDING; i++) {
            if (pUsed[i]) continue;
            pUsed[i] = true; pCue[i] = cue; pAt[i] = now + delayMs; pGain[i] = gain; pPan[i] = pan; pRate[i] = rate;
            return;
        }
    }
}
