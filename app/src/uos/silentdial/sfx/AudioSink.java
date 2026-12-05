package uos.silentdial.sfx;

/**
 * AudioDirector가 소리를 내는 곳. 앱에서는 AudioEngine(SoundPool + MediaPlayer), 테스트에서는 목록에 모은다.
 * 모두 소리 스레드 하나에서만 불린다.
 */
public interface AudioSink {
    /**
     * 한 번 나는 소리.
     * @param cue  Cue.STEP …
     * @param gain 0..1 (Cue.GAIN과 묶음 크기는 받는 쪽이 곱함)
     * @param pan  -1 왼쪽 … 0 가운데 … 1 오른쪽
     * @param rate 재생 속도 배율 (1 = 그대로, 0.5..2)
     */
    void play(int cue, float gain, float pan, float rate);

    /** 반복 소리의 목표 크기 0..1 (0이면 잦아든 뒤 멈춤). fadeMs 동안 지금 크기에서 부드럽게 간다. */
    void loop(int loop, float volume, int fadeMs);
}
