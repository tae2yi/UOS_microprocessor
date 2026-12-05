package uos.silentdial.core;

import java.util.List;

/**
 * GameEngine → 렌더 스레드 화면 상태 (game-schema.md §3.2, §4.3).
 * 엔진이 매번 새로 만들어 채운 뒤 volatile 참조로 넘긴다. 넘긴 뒤에는 아무도 고치지 않는다.
 */
public final class RenderSnapshot {
    public long tMs;
    public Types.Phase phase;
    public Types.Mode mode;
    public Types.Difficulty difficulty;
    public int menuIndex;              // TITLE: 0 시작 1 방법 2 랭킹 / DIFFICULTY: 난이도 순서
    public boolean presentation;       // 발표 모드 (§8.4)
    public boolean kernelButtons;      // 뗌 이벤트가 오는 수정 드라이버인지 (아니면 화면 구석 터치로 일시정지)

    // 금고
    public int lockIndex, lockCount;
    public int digitIndex, digitCount;
    public int[] entered;              // 지금 금고의 확정값, 미입력 -1
    public int dialValue;              // 0..DIAL_MAX
    public boolean lightCovered;       // 손전등 꺼짐 → 흑백 + 어둡게
    public float suspicion;            // 0..100
    public long timeLeftMs, timeLimitMs;
    public int guardLevel;             // 0..4 → 문틈 빛줄기 세기
    public boolean watching;           // 붉은 비네트
    public boolean stethoActive;
    public int stethoLeft;
    public float stethoFrac;           // 남은 시간 비율 1→0
    public String hintText;            // 보이는 동안만 (예: "3x"), 아니면 null
    public long readyLeftMs;           // READY 남은 시간
    public float openingFrac;          // OPENING 진행 0→1

    // 결과·랭킹
    public Types.Outcome outcome;
    public int score;
    public boolean rankEntry;          // 이니셜 입력 중
    public String initials;            // 확정한 글자들
    public char currentLetter;         // 다이얼이 가리키는 글자
    public List<Ranking.Entry> ranking;

    // 보드 출력 미러 (발표 모드에서 화면 위쪽 띠)
    public int led;
    public String fnd, lcd1, lcd2;
}
