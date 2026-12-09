# 소리 에셋 (`art/audio/`)

사일런트 다이얼의 효과음 57개, 경비원 대사 10개, 반복 재생용 배경 8개입니다 (모두 75개, 약 4.6 MB).
`app/build.sh`가 이 폴더의 `*.ogg`만 `assets/audio/`로 복사합니다. `cues.json`과 이 문서는 apk에 들어가지 않습니다.

방향: 밤의 낡은 나무 공방에서 가까이 대고 녹음한 폴리(foley)처럼, 절제되고 손끝에 닿는 아날로그 소리입니다.
메뉴 소리도 삑삑거리는 전자음이 아니라 황동·나무·기계 딸깍입니다. 음악은 성기게 깔아 폴리보다 아래에 둡니다.
이 게임은 귀로 하는 게임이라서입니다.

## 규격

| 종류 | 형식 | 조건 |
|---|---|---|
| `sfx_*.ogg` | Ogg Vorbis, 44.1 kHz, 모노 | 4.5초 이하 (안드로이드 4.4 SoundPool은 디코딩한 샘플을 1 MB에서 자름), 앞 무음 10 ms 미만, 꼬리 페이드, 피크 약 −2 dBFS |
| `vo_*.ogg` | 위와 같음 | 위와 같음 |
| `loop_*.ogg` | Ogg Vorbis, 44.1 kHz, 스테레오 | 20~90초, 파일당 1.2 MB 이하, 이음매에서 딸깍 소리 없음. `MediaPlayer.setLooping(true)`로 재생 |

`_1`…`_n`이 붙은 파일은 같은 소리의 변형이고, 앱이 그중 하나를 무작위로 고릅니다.
변형은 원본 한 개에서 잘라 냈기 때문에 같은 신발, 같은 바닥, 같은 다이얼로 들립니다.

## 파일 목록

효과음과 대사는 모두 피크를 −2 dBFS로 맞췄으므로, 서로의 크기 차이는 앱이 재생 볼륨으로 정해야 합니다.
"권장 볼륨"은 그 출발점입니다 (SoundPool/MediaPlayer 볼륨 0~1). 배경(`loop_*`)은 파일 자체를 이미 작게 만들었습니다
(음악 RMS −19 ~ −23 dBFS, 환경음 −27 dBFS, 드릴 −20 dBFS).

| 파일 | 내용 | 길이 | 권장 볼륨 | 모델 | 프롬프트 (설정) |
|---|---|---|---|---|---|
| `sfx_step_1.ogg`<br>`sfx_step_2.ogg`<br>`sfx_step_3.ogg`<br>`sfx_step_4.ogg` | 플레이어 발소리 — 낡은 나무 바닥을 운동화로 살금살금 (한 걸음씩) | 0.20 / 0.21 / 0.20 / 0.21 s | 0.45 | eleven_text_to_sound_v3 | Isolated studio foley of light footsteps: soft rubber-soled sneakers on old wooden floorboards, each step a gentle tap with a faint dry board creak, slow separate single steps with complete silence between them, crisp mid-range detail, not boomy, close microphone, clean recording, no background noise, no music (6 s, influence 0.7) |
| `sfx_gstep_1.ogg`<br>`sfx_gstep_2.ogg`<br>`sfx_gstep_3.ogg`<br>`sfx_gstep_4.ogg` | 경비원 발소리 — 나무 바닥을 무거운 가죽 부츠로 (한 걸음씩) | 0.34 / 0.34 / 0.34 / 0.37 s | 0.7 | eleven_text_to_sound_v3 | Close-mic foley recording: slow heavy footsteps of a large man in hard leather boots on an old wooden floor, one weighty heel-and-sole step per second with silence between steps, quiet room at night, dry, no reverb, no music (6 s, influence 0.6) |
| `sfx_dial_tick_1.ogg`<br>`sfx_dial_tick_2.ogg`<br>`sfx_dial_tick_3.ogg` | 금고 다이얼 한 칸 — 가늘고 마른 금속 딸깍 | 0.10 / 0.10 / 0.10 s | 0.6 | eleven_text_to_sound_v3 | Close-mic foley recording: a heavy mechanical combination safe dial turned slowly one notch at a time, each notch a single small solid metallic click with a little weight, one second apart with complete silence between them, crisp, very dry, no reverb, clean, no background noise (5 s, influence 0.65) |
| `sfx_dial_near.ogg` | 정답 근처 — 청진기로 듣는 깊고 울리는 텀블러 '톡' | 0.33 s | 0.8 | eleven_text_to_sound_v3 | One deep hollow resonant knock of a heavy steel tumbler dropping inside a safe lock, a low-pitched tock, muffled as if heard through a stethoscope, single hit with a short ring, dry (1 s, influence 0.65) |
| `sfx_dial_set.ogg` | 숫자 하나 확정 — 단단한 기계식 '철컥' | 0.50 s | 0.9 | eleven_text_to_sound_v3 | A single firm mechanical clunk of a steel safe lock wheel dropping into place, solid, heavy, short, close-mic, dry (1 s, influence 0.65) |
| `sfx_dial_wrong.ogg` | 틀린 번호 — 손잡이가 덜컹거리기만 하고 안 열림 | 1.17 s | 0.8 | eleven_text_to_sound_v3 | A locked steel safe handle jiggled twice and refusing to open, dull metallic rattle, short, close-mic, dry (1.5 s, influence 0.6) |
| `sfx_safe_unlock.ogg` | 금고 잠금 풀림 — 빗장이 물러나고 무거운 걸쇠가 풀림 | 1.43 s | 1 | eleven_text_to_sound_v3 | A heavy steel safe unlocking: thick steel bolts slam back with a loud deep clunk, immediately followed by a heavy handle latch releasing, weighty, mechanical, close-mic, dry, starts immediately (2 s, influence 0.6) |
| `sfx_safe_open.ogg` | 금고 문 열림 — 무거운 강철 문이 낮게 삐걱이며 열림 | 2.45 s | 0.9 | eleven_text_to_sound_v3 | A heavy steel safe door slowly swinging open on thick hinges with a low metallic creak, weighty, close-mic, quiet room (3 s, influence 0.6) |
| `sfx_key_press_1.ogg`<br>`sfx_key_press_2.ogg` | 키패드 버튼 — 딸깍 + 희미한 삑 | 0.16 / 0.16 s | 0.6 | eleven_text_to_sound_v3 | Isolated studio recording: one push of an old security keypad button, a short plastic click with a soft short electronic beep, repeated three times with complete silence between presses, clean, no background noise, no hum (4 s, influence 0.7) |
| `sfx_key_ok.ogg` | 키패드 통과 — 두 음 삐빅 + 전자 걸쇠 버즈 | 1.33 s | 0.8 | eleven_text_to_sound_v3 | Electronic keypad access granted: a short rising two-tone chirp followed by an electric door latch buzz, close-mic, dry (1.5 s, influence 0.65) |
| `sfx_key_wrong.ogg` | 키패드 거부 — 낮은 버즈 두 번 | 0.73 s | 0.7 | eleven_text_to_sound_v3 | Electronic keypad access denied: two short low harsh error buzzes, close-mic, dry (1 s, influence 0.65) |
| `sfx_door.ogg` | 실내 나무 문 — 조용히 열고 닫음 | 2.37 s | 0.7 | eleven_text_to_sound_v3 | A wooden interior door opened quietly with a soft hinge creak, then gently closed with a soft latch click, close-mic, quiet house at night, dry (2.5 s, influence 0.6) |
| `sfx_inspect.ogg` | 살펴보기 — 몸을 기울이는 옷자락·종이 스침 | 0.90 s | 0.6 | eleven_text_to_sound_v3 | A quick soft fabric rustle of a jacket sleeve as someone leans in close, with a light paper rustle, crisp, close-mic foley, clean, dry (1 s, influence 0.6) |
| `sfx_blow.ogg` | 먼지 불기 — 숨 + 먼지 | 0.83 s | 0.8 | eleven_text_to_sound_v3 | A person blowing one short puff of breath to blow dust off an old object, soft airy breath, close-mic, dry, no voice, no words (1.5 s, influence 0.6) |
| `sfx_hint.ogg` | 힌트 발견 — 부드럽고 따뜻한 유리 차임 | 1.15 s | 0.7 | eleven_text_to_sound_v3 | A soft warm glassy chime, one gentle bell-like glass tone with a short shimmer, quiet moment of discovery, no melody (2 s, influence 0.6) |
| `sfx_decoy.ogg` | 허탕 — 작고 둔한 '툭' | 0.19 s | 0.6 | eleven_text_to_sound_v3 | A single small dull hollow wooden thud, an empty wooden drawer tapped once, muted, short, dry (0.7 s, influence 0.65) |
| `sfx_item.ogg` | 청진기 줍기 — 금속·고무 만지는 소리 + 밝은 확인음 | 0.80 s | 0.8 | eleven_text_to_sound_v3 | A light bright metallic clink and tiny jingle of a small metal instrument being picked up, a delicate high ting with a short ring, pleasant, close-mic, clean, dry (1.2 s, influence 0.7) |
| `sfx_light_on.ogg`<br>`sfx_light_off.ogg` | 손전등 스위치 딸깍 (켜기 / 끄기) | 0.29 / 0.24 s | 0.6 | eleven_text_to_sound_v3 | Close-mic foley recording: a metal flashlight push-button switch clicked once, silence for one second, then clicked once again, crisp mechanical clicks, very dry, no reverb (3 s, influence 0.65) |
| `sfx_noise.ogg` | 소음 냄 — 작은 물건을 건드림 / 마루 삐걱 | 1.20 s | 0.9 | eleven_text_to_sound_v3 | A small metal tin knocked over onto a wooden workbench, a sharp clatter followed by a short wooden floorboard creak, sudden and close, clean recording, no background noise (1.5 s, influence 0.6) |
| `sfx_guard_q.ogg` | 경비원 의심 '?' — 짧은 현/타악 스팅 | 1.14 s | 0.8 | eleven_text_to_sound_v3 | Short suspicious cinematic sting: a quick two-note rising pizzicato string figure with a light woodblock tick and a soft harp pluck, questioning, mysterious, short decay (1.5 s, influence 0.55) |
| `sfx_guard_alert.ogg` | 경비원 발견 '!' — 날카로운 오케스트라 스탭 | 1.24 s | 1 | eleven_text_to_sound_v3 | A sharp alarming orchestral stab: staccato brass and high strings hit together with a hard percussion accent, sudden danger, short (1.5 s, influence 0.55) |
| `sfx_caught.ogg` | 붙잡힘 — 무겁고 극적인 타격 + 떨어지는 꼬리 | 3.40 s | 1 | eleven_text_to_sound_v3 | A heavy dramatic low orchestral hit with a deep drum impact and a descending falling brass tail, failure, game over, dark, cinematic (3.5 s, influence 0.55) |
| `sfx_clear.ogg` | 성공 — 짧고 따뜻한 해결 화음 | 3.29 s | 0.9 | eleven_text_to_sound_v3 | A short warm triumphant orchestral resolution: soft brass and strings resolving to a major chord with a gentle glockenspiel sparkle, success, cinematic, quiet ending (4 s, influence 0.55) |
| `sfx_timeout.ogg` | 시간 초과 — 종소리 + 가라앉는 저음 | 3.48 s | 0.9 | eleven_text_to_sound_v3 | One deep old clock tower bell toll followed by a deflating low falling tone, time is up, sombre (3.5 s, influence 0.55) |
| `sfx_alarm_start.ogg` | 경보 시작 — 클랙슨 | 1.80 s | 1 | eleven_text_to_sound_v3 | A sudden loud security alarm klaxon burst, two harsh honks of an old electric alarm horn, urgent (2 s, influence 0.6) |
| `sfx_ui_move.ogg` | 메뉴 이동 — 작은 나무 '틱' | 0.13 s | 0.5 | eleven_text_to_sound_v3 | A single tiny soft wooden tick, a small brass latch nudged on a wooden box, subtle, tactile, very short, dry (0.5 s, influence 0.7) |
| `sfx_ui_ok.ogg` | 메뉴 확인 — 황동 장치 딸깍 + 나무 노크 | 0.32 s | 0.6 | eleven_text_to_sound_v3 | A single satisfying small brass mechanism click with a soft wooden knock, confirming, tactile, short, dry (0.5 s, influence 0.7) |
| `sfx_ui_back.ogg` | 메뉴 뒤로 — 낮은 나무 노크 + 걸쇠 닫힘 | 0.22 s | 0.6 | eleven_text_to_sound_v3 | A single soft low wooden knock with a small brass latch closing, muted, tactile, short, dry (0.5 s, influence 0.7) |
| `sfx_radio_beep.ogg` | 무전 주파수 맞추기 — 짧은 블립 | 0.20 s | 0.6 | eleven_text_to_sound_v3 | A short analogue radio tuning blip, a quick shortwave squelch chirp with a little static, vintage walkie-talkie (0.5 s, influence 0.65) |
| `sfx_radio_lock.ogg` | 무전 신호 잡힘 — 잡음이 걷히고 확인음 | 0.94 s | 0.7 | eleven_text_to_sound_v3 | Two short clean electronic beeps in quick succession, beep-beep, the second slightly higher, from an old analogue radio receiver, with silence before and after (1 s, influence 0.75) |
| `sfx_heartbeat.ogg` | 심장 박동 한 번 (lub-dub) | 0.37 s | 0.8 | eleven_text_to_sound_v3 | A slow human heartbeat, deep muffled lub-dub thumps at 45 beats per minute with silence between beats, close, low, dry, no music (5 s, influence 0.65) |
| `sfx_ready.ogg` | 라운드 시작 — 낮은 '후욱' + 다이얼 딸깍 한 번 | 1.28 s | 0.8 | eleven_text_to_sound_v3 | A soft airy whoosh swelling in and rising, like wind drawn through a narrow gap, subtle, dark, cinematic, no impact (1.5 s, influence 0.6) |
| `sfx_drill_start.ogg` | 드릴 방아쇠 누름 — 딸깍 + 모터가 빠르게 올라감 | 0.82 s | 0.7 | eleven_text_to_sound_v3 | An electric hammer drill trigger pulled: a small switch click and the motor quickly spinning up from silence to full speed, short, close-mic, dry, starts immediately (1 s, influence 0.65) |
| `sfx_drill_stop.ogg` | 드릴 방아쇠 놓음 — 모터가 잦아들며 멈춤 | 0.97 s | 0.6 | eleven_text_to_sound_v3 | An electric hammer drill trigger released: the motor quickly winding down from full speed to a complete stop, short, close-mic, dry, starts immediately (1 s, influence 0.65) |
| `sfx_drill_through.ogg` | 관통 — 저항이 사라져 날이 헛돌며 모터가 치솟음 | 1.03 s | 1 | eleven_text_to_sound_v3 | An electric drill bit suddenly breaking through a thick steel plate: the grinding load disappears and the motor instantly races up to a high-pitched free-spinning whine with a loose metallic rattle, sudden, alarming, close-mic, dry, starts immediately (2 s, influence 0.6) |
| `sfx_glass_break.ogg` | 보호 유리 파손 — 날카로운 금 + 파편이 쇠 위로 떨어짐 | 1.29 s | 1 | eleven_text_to_sound_v3 | A small thick pane of glass cracking and shattering inside a steel safe door, one sharp crack followed by a few shards tinkling onto metal, short, close-mic, dry, starts immediately (1.5 s, influence 0.6) |
| `sfx_brush.ogg` | 쇳가루 쓸기 — 장갑 낀 손으로 한 번 쓸어 냄 | 0.60 s | 0.5 | eleven_text_to_sound_v3 | One short single sweep of a gloved hand brushing fine metal filings off a steel surface, a soft gritty swish with tiny metal grains scattering, one stroke only, close-mic foley, clean, dry (1 s, influence 0.65) |
| `sfx_pick_ting_1.ogg`<br>`sfx_pick_ting_3.ogg` | 철사가 걸려 튕김 — 가는 강선의 작은 '팅' (3번은 1번을 9% 높인 것) | 0.40 / 0.36 s | 0.6 | eleven_text_to_sound_v3 | Close-mic foley recording: a thin spring steel wire catching on a metal lock pin and flicking free, each one a single tiny bright metallic ting with a very short ring, one second apart with complete silence between them, delicate, crisp, very dry, no reverb, clean, no background noise (5 s, influence 0.65) |
| `sfx_pick_ting_2.ogg` | 철사가 걸려 튕김 — 같은 '팅'의 다른 한 번 | 0.39 s | 0.6 | eleven_text_to_sound_v3 | Isolated studio recording: a thin spring steel wire flicked once against a small metal lock pin, a single tiny bright metallic ting with a very short ring, repeated four times with one second of complete silence between them, delicate, crisp, very dry, clean, no background noise (5 s, influence 0.7) |
| `sfx_pick_set.ogg` | 철사 고정 — 핀이 자리에 걸리는 또렷한 '찰칵' | 0.11 s | 0.85 | eleven_text_to_sound_v3 | A lock pin snapping firmly into place inside a brass lock cylinder: one quick solid two-part click-clack, mid-pitched with a little metallic body and weight, satisfying, single event, close-mic, very dry (1 s, influence 0.65) |
| `sfx_relock_open.ogg` | 보조 걸쇠 해제 — 실린더가 돌고 묵직한 걸쇠가 풀림 | 0.74 s | 0.9 | eleven_text_to_sound_v3 | A heavy spring-loaded steel latch inside a safe door releasing: a lock cylinder turns with a short ratchet and a weighty steel latch drops back with a deep solid clack, mechanical, close-mic, dry, starts immediately (1.5 s, influence 0.6) |
| `sfx_bolt.ogg` | 메인 금고 빗장 풀림 — 굵은 강철 볼트 여러 개가 물러나는 '철컹' | 1.00 s | 1 | eleven_text_to_sound_v3 | Several thick steel locking bolts of an old cast iron safe door retracting together with one loud deep heavy ka-chunk, massive, weighty, mechanical, close-mic, dry, quiet room, starts immediately (1.5 s, influence 0.6) |
| `sfx_wheel.ogg` | 손잡이 휠 — 묵직한 휠이 돌다 멈춤 | 1.36 s | 0.8 | eleven_text_to_sound_v3 | A heavy spoked steel handle wheel on an old safe door being spun, a smooth weighty metallic rolling whir with soft ratcheting clicks, ending with a solid stop clunk, close-mic, dry, quiet room, starts immediately (2 s, influence 0.6) |
| `sfx_door_heavy.ogg` | 무거운 금고 문 열림 — 굵은 경첩이 길게 신음하며 천천히 열림 | 3.16 s | 0.8 | eleven_text_to_sound_v3 | A massive old cast iron safe door slowly swinging open on thick heavy hinges, one long deep groaning metallic hinge creak with great weight, slow, close-mic, quiet room at night, starts immediately (3.5 s, influence 0.6) |
| `sfx_ledger.ogg` | 장부 집어 듦 — 가죽 장정 책을 선반에서 꺼냄 | 1.36 s | 0.6 | eleven_text_to_sound_v3 | A heavy old leather-bound book picked up off a steel shelf, a soft leather scuff and creak with a faint flutter of thick paper pages, close-mic foley, clean, dry (1.5 s, influence 0.6) |
| `sfx_letter.ogg` | 편지 펼침 — 밀랍 봉인을 뜯고 종이를 펼침 | 2.46 s | 0.7 | eleven_text_to_sound_v3 | A wax seal on an old paper envelope cracked open, then a sheet of thick letter paper pulled out and unfolded, crisp paper crackle and rustle, close-mic foley, quiet room, clean, dry (3 s, influence 0.6) |
| `vo_guard_q_1.ogg` | 경비원 의심 대사 | 1.13 s | 0.9 | eleven_v4 | Callum (premade): "[suspicious, gruff] Hm?" |
| `vo_guard_q_2.ogg` | 경비원 의심 대사 | 1.09 s | 0.9 | eleven_v4 | Callum (premade): "[suspicious, gruff, low] Who's there?" |
| `vo_guard_q_3.ogg` | 경비원 의심 대사 | 1.75 s | 0.9 | eleven_v4 | Callum (premade): "[muttering, suspicious] Did I hear something?" |
| `vo_guard_lost_1.ogg` | 경비원 포기 대사 | 2.05 s | 0.9 | eleven_v4 | Callum (premade): "[muttering, dismissive] Must be the wind." |
| `vo_guard_lost_2.ogg` | 경비원 포기 대사 | 3.29 s | 0.9 | eleven_v4 | Callum (premade): "[sighs, tired] Nothing. Getting old." |
| `vo_guard_alert_1.ogg` | 경비원 발견 대사 | 0.88 s | 1 | eleven_v4 | Callum (premade): "[shouting, angry] Hey!" |
| `vo_guard_alert_2.ogg` | 경비원 발견 대사 | 1.62 s | 1 | eleven_v4 | Callum (premade): "[shouting, commanding] Stop right there!" |
| `vo_guard_alert_3.ogg` | 경비원 발견 대사 | 1.34 s | 1 | eleven_v4 | Callum (premade): "[shouting, urgent] I see you!" |
| `vo_guard_radio_1.ogg` | 무전 대사 (무전기 스피커 가공) | 3.01 s | 0.8 | eleven_v4 | Callum (premade): "[calm, bored, radio report] Unit two, all quiet on the east side." |
| `vo_guard_radio_2.ogg` | 무전 대사 (무전기 스피커 가공) | 2.71 s | 0.8 | eleven_v4 | Callum (premade): "[calm, tired, radio report] Copy that. Heading back to the workshop." |
| `loop_amb_night.ogg` | 밤의 실내 — 룸톤, 창밖 바람, 가끔 먼 삐걱, 느린 시계 초침 | 29.97 s | 0.6 | eleven_text_to_sound_v3 | Quiet interior room tone of an old wooden workshop at night, faint wind outside the windows, a slow old wall clock ticking softly, an occasional distant wood creak, calm, no music, no voices (30 s, loop, influence 0.5) |
| `loop_alarm.ogg` | 건물 경보 — 전기 비상벨이 계속 울림 | 21.97 s | 0.5 | eleven_text_to_sound_v3 | An old building security alarm, a loud electric alarm bell ringing continuously without pause, steady, urgent, interior, no music (22 s, loop, influence 0.6) |
| `loop_radio_static.ogg` | 무전 잡음 — 치직거림 + 희미한 목소리 | 21.97 s | 0.5 | eleven_text_to_sound_v3 | Shortwave radio static hiss with crackle and faint unintelligible distant voices drifting in and out, vintage analogue radio, steady (22 s, loop, influence 0.6) |
| `loop_drill.ogg` | 해머드릴 — 두꺼운 철판을 파는 소리 (일정한 세기, 앱이 크기·속도를 바꿈) | 21.97 s | 0.7 | eleven_text_to_sound_v3 | A corded electric hammer drill drilling steadily into thick steel plate, continuous motor whine with fast hammering chatter and metal grinding, constant speed and constant intensity the whole time, no pauses, no start-up and no stopping, close-mic, dry, interior, no music, no voices (22 s, loop, influence 0.6) |
| `loop_music_title.ogg` | 타이틀/메뉴 — 느리고 신비로운 오르골 + 낮은 현 | 40.00 s | 0.6 | music_v2_5 | Instrumental title theme for a quiet night-time safe-cracking game. D minor, 72 BPM, 4/4. A delicate antique music box plays a slow, mysterious, slightly melancholic lullaby melody over warm sustained low strings (cello and double bass). Nostalgic, a grandfather's old workshop at night, cinematic, intimate, lots of space. No drums, no vocals. Starts immediately with the melody, steady and loopable, no build-up, no big ending. (75 s) |
| `loop_music_stealth.ogg` | 잠입 배경 — 성긴 피치카토와 여린 펄스, 빈 공간이 많음 | 48.00 s | 0.45 | music_v2_5 | Instrumental stealth underscore for a quiet heist game. D minor, 100 BPM, 4/4. Very sparse and light: soft pizzicato violas and cellos in the middle register playing a short tiptoeing motif, a few muted celesta and felt-piano notes, a faint soft shaker pulse, lots of silence and space. Low tension, patient, sneaking at night through an old wooden workshop. Quiet dynamics throughout, clear on small speakers, no heavy bass. No drums, no vocals, no build-up, no intro, no ending: a steady loopable texture. (75 s) |
| `loop_music_tense.ogg` | 긴장 레이어 — 잠입과 같은 템포·조성, 더 팽팽함 | 48.00 s | 0.5 | music_v2_5 | Instrumental suspense underscore for a quiet heist game, a guard is close. D minor, 100 BPM, 4/4. Sparse pizzicato double bass pulse on the beat, quiet tremolo high strings held in dissonance, a low heartbeat-like timpani pulse, uneasy violin harmonics. Tense and restrained, holding its breath, someone is approaching. No big drums, no vocals, no melody hook, no intro, no ending: a steady loopable texture. (75 s) |
| `loop_music_escape.ogg` | 경보/탈출 — 몰아치는 타악 + 금관, 같은 조성 | 48.00 s | 0.6 | music_v2_5 | Instrumental chase music for a heist game, the alarm is ringing and the thief runs for the exit. D minor, 100 BPM, 4/4. Driving urgent percussion: taiko and snare ostinato in sixteenth notes, staccato low brass stabs, fast spiccato strings. Urgent, cinematic, relentless. No vocals, no intro, no breakdown, no ending: full intensity from the first bar, steady and loopable. (75 s) |

- 효과음과 배경은 ElevenLabs Sound Effects(`eleven_text_to_sound_v3`), 음악은 Eleven Music(`music_v2_5`, 가사 없음),
  대사는 ElevenLabs TTS(`eleven_v4`, 기본 제공 목소리 Callum)로 만들었습니다. 2026-12-06, Starter 요금제.
- 메인 금고 4단계(드릴·쇳가루·철사), 금고 개방, 엔딩 편지의 소리 16개(`sfx_drill_start` ~ `sfx_letter`, `loop_drill`)는
  2026-12-08에 같은 방법으로 추가했습니다 (생성 16회).
- 대사 앞의 `[…]`는 말투를 지시하는 오디오 태그이고 소리로 읽히지 않습니다.
- 대사 10개는 완성 파일을 음성 인식(ElevenLabs Scribe)에 다시 넣어 문장이 맞는지 확인했습니다 (무전 가공본 포함).

## 앱에서 쓸 때 참고

- **음악 세 곡의 박자 맞추기.** `loop_music_stealth`, `loop_music_tense`, `loop_music_escape`는 모두 D단조, 100 BPM이고,
  길이가 똑같이 48.00초(20마디)이며 마디 첫 박에서 시작합니다. 세 곡을 같은 순간에 재생하기 시작하고
  볼륨만 바꿔 넘기면(crossfade) 박이 맞습니다. 따로 시작하면 조성과 빠르기는 같아도 박의 위치는 어긋납니다.
- `loop_music_title`은 72 BPM, 12마디 40.00초입니다. 원본의 앞 28초(오르골 독주)는 음량이 달라 뺐고,
  현이 들어온 뒤의 고른 구간만 씁니다.
- `sfx_heartbeat`는 한 박(lub-dub, 0.37초)입니다. 경비원이 가까울수록 앱이 더 자주 재생합니다.
- `sfx_ready`의 끝 딸깍은 `sfx_dial_tick_1`을 겹친 것이라 실제 다이얼 소리와 같습니다.
- `sfx_key_wrong`은 버즈 하나를 0.09초 간격으로 두 번 붙인 것입니다.
- `vo_guard_radio_*`는 후처리로 무전기 스피커 소리를 냈습니다 (400 Hz~3 kHz만 남김, 살짝 찌그러뜨림, 잡음, 송신 버튼의 '칙').
  나머지 대사에는 짧은 방 울림을 조금 섞었습니다.
- **저음뿐인 소리.** `sfx_heartbeat`는 에너지가 거의 전부 250 Hz 아래에 있어 작은 스피커에서는 약하게 들립니다.
  `sfx_caught`, `sfx_key_wrong`, `sfx_door`, `loop_music_tense`, `loop_amb_night`도 저음 비중이 큽니다.
  보드 스피커로 들어 보고 볼륨을 올리거나, 심장 박동은 진동과 함께 쓰는 것을 권합니다.
- `loop_alarm`은 2 kHz 위에 몰린 날카로운 벨입니다. 탈출 음악 아래에 작게 까는 것을 권합니다.
- **드릴 (12/08).** `loop_drill`은 처음부터 끝까지 세기와 음높이가 일정합니다 (0.25초 단위 음량이 ±1 dB 안팎,
  모터 음 약 278 Hz). 적정 구간 미만·안·초과·헛돎은 앱이 재생 볼륨으로 나타냅니다
  (권장 0.45 / 0.7 / 0.9 / 1.0). `sfx_drill_start`(0.8초)는 스스로 잦아드는 짧은 모터 소리라 반복 소리와 동시에 시작하고,
  `sfx_drill_stop`(1.0초)은 반복 소리를 끊는 순간에 틉니다.
- `sfx_drill_through`는 원본의 0.76~1.79초만 쓴 것입니다. 모터 음이 1초 동안 약 800 → 1000 Hz로 올라가며 7 dB 커집니다
  (원본 앞쪽은 갈리는 소리, 끝은 '탁' 하는 충격이라 뺐습니다). 길이가 관통 뒤 반응 시간(0.6~1.5초)과 비슷합니다.
- `sfx_pick_ting_1`과 `_2`는 따로 받은 원본 두 개이고 (울림 약 4.1 kHz / 3.9 kHz), `_3`은 `_1`을 9% 높인 것입니다.
  생성 모델이 '팅'을 한 번에 한 번씩만 울려서 한 원본에서 셋을 잘라 내지 못했습니다.
- `sfx_pick_set`은 0.11초짜리 가늘고 높은 딸깍(9 kHz 안팎)이라 `sfx_dial_tick`과 결이 비슷합니다. 두 번 받았는데 둘 다 그랬습니다.
  무게가 모자라게 들리면 앱에서 `sfx_dial_set`을 작게 겹치는 것을 권합니다.
- **메인 금고 개방 (12/08).** 박자(0 ms 빗장 → 1200 ms 휠 → 3000 ms 문 → 6000 ms 장부)에 맞춘 길이입니다:
  `sfx_bolt` 1.00초 (큰 '철컹'은 시작 약 0.1초 뒤, 작은 둘째는 0.35초 뒤. 원본 앞의 예비 딸깍은 뺌),
  `sfx_wheel` 1.36초 (딸깍 0초 · 0.3초, 멈추는 '쿵' 0.7~0.9초, 사이에 구르는 소리가 작게 깔림),
  `sfx_door_heavy` 3.16초 (신음 두 번: 0.4~1.3초, 1.8~2.3초), `sfx_ledger` 1.36초.
- `sfx_door_heavy`는 원본 에너지의 74%가 120~180 Hz의 낮은 신음이었습니다. 220 Hz 아래를 덜고 살짝 포화시켜
  250 Hz 아래 비중을 89% → 66%로 낮췄지만 여전히 저음이 큽니다 (작은 스피커에서는 `sfx_safe_open`과 비슷한 정도).
- `sfx_ledger`는 원본이 아주 작게(피크 −30 dBFS) 나와 28 dB 올린 것이고, 1초 동안 고르게 이어지는 가죽 스침입니다.
  `sfx_letter`는 종이 바스락이 여러 번 이어지고 끝(1.9~2.2초)에서 가장 큽니다.
- 안드로이드 4.4의 `MediaPlayer` 반복은 파일이 이어져 있어도 되감는 순간 아주 짧게 끊길 수 있습니다.
  파일 쪽 이음매는 샘플 단위로 이어져 있습니다 (아래 검사표의 seam jump).

## 다시 만드는 법

두 단계입니다. 무엇을 만들지는 모두 `cues.json`에 적혀 있습니다.

1. **원본 받기** — `tools/gen_audio.mjs` (Node 18 이상, 추가 패키지 없음)

   ```bash
   set -a; . ./.env; set +a          # ELEVENLABS_API_KEY. 키를 화면이나 파일에 찍지 않습니다
   node tools/gen_audio.mjs --raw ../UOS_assets/audio_raw            # 없는 원본만 받음
   node tools/gen_audio.mjs --raw ../UOS_assets/audio_raw --only sfx_door,steps_guard
   node tools/gen_audio.mjs --credits                                 # 남은 크레딧
   ```

   원본은 저장소에 넣지 않습니다. 파일 이름은 `<id>.t<take>.<확장자>`입니다.
   생성은 매번 결과가 달라지므로, 지금 쓰는 원본(고른 take)을 `../UOS_assets/audio_raw/`에 보관했습니다.
   소리를 바꾸려면 `cues.json`에서 프롬프트를 고치고 `take`를 1 올린 뒤 다시 실행합니다.
   효과음은 WAV 44.1 kHz, 음악은 MP3 192 kbps, 대사는 MP3 128 kbps로 받습니다 (요금제가 허용하는 가장 좋은 형식을 차례로 시도).

2. **가공** — `tools/make_audio.py` (Blender 내장 파이썬. ffmpeg가 없어 Blender의 `aud`와 numpy를 씁니다)

   ```bash
   BL="C:/Program Files/Blender Foundation/Blender 5.3/blender.exe"
   "$BL" -b -P tools/make_audio.py -- --raw ../UOS_assets/audio_raw             # 전부 가공 + 검사표
   "$BL" -b -P tools/make_audio.py -- --raw ../UOS_assets/audio_raw --only dial_ticks
   "$BL" -b -P tools/make_audio.py -- --raw ../UOS_assets/audio_raw --plot      # 원본 음량 곡선과 찾은 이벤트
   "$BL" -b -P tools/make_audio.py -- --check                                    # 완성 파일만 다시 검사
   "$BL" -b -P tools/make_audio.py -- --table                                    # 위 표를 다시 출력
   ```

   가공 내용은 각 항목의 `post`에 있습니다.

   | `op` | 하는 일 |
   |---|---|
   | `slice` | 여러 번 울린 원본에서 한 번씩 잘라 `_1.._n` 변형으로. 세기와 길이가 중간값에 가까운 것을 고름 |
   | `oneshot` | 효과음 하나: 앞 무음 제거, 길이 제한, 꼬리 페이드, 피크 −2 dBFS, 모노. `from`/`to`로 원본의 한 구간만 쓰고, `also`로 높이를 바꾼 변형 파일을 같이 냄 |
   | `voice` | 대사: 앞뒤 무음 제거, 짧은 방 울림(`room`), 나머지는 `oneshot`과 같음 |
   | `radio` | 대사를 무전기 스피커처럼 |
   | `loop` | 끝을 처음에 겹쳐 이음매를 없앰 (ElevenLabs의 `loop` 옵션으로 받은 원본이라 0.03초만 겹침) |
   | `music` | 템포를 재고, 마디 첫 박에서 시작해 정해진 마디 수만큼 자른 뒤 2박을 겹침 |

   가공이 끝나면 완성 파일을 모두 다시 읽어 길이, 채널, 피크, RMS, 앞 무음, 이벤트 수, 대역별 에너지,
   반복 이음매를 표로 찍습니다. 규격을 벗어나면 notes 칸에 표시하고 종료 코드 1로 끝납니다.

들을 수 없는 환경에서 만들었기 때문에 확인은 이 숫자와 음량 곡선(`--plot`)으로 했습니다.
사람이 한 번 들어 보고 어색한 소리는 take를 올려 다시 받는 것을 권합니다.

### 알아 둘 점

- Blender 5.3의 Vorbis 쓰기는 길이가 64 샘플의 배수가 아니면 마지막 조각의 둘째 채널이 깨집니다.
  반복 배경의 이음매에서 딸깍 소리가 나므로, 스크립트가 길이를 64의 배수로 맞춥니다.
- `sfx_ready`는 `sfx_dial_tick_1.ogg`를 읽어 겹치므로 `dial_ticks`를 먼저 가공해야 합니다 (전체 실행에서는 순서가 맞습니다).

## 검사표 (2026-12-08)

`lo/mid/hi %`는 250 Hz 아래 / 250 Hz~2 kHz / 2 kHz 위의 에너지 비율, `ev`는 찾은 이벤트 수, `cent`는 스펙트럼 중심(Hz)입니다.
반복 배경의 `seam`은 처음 0.1초와 끝 0.1초의 음량 차이(음악은 첫 박에 음이 있어 크게 나오는 것이 정상)이고,
`jump`는 끝 샘플에서 첫 샘플로 넘어갈 때의 변화가 파일 안의 보통 샘플 간 변화의 몇 배인지입니다 (1 안팎이면 이어짐).

```
file                      sec ch   rate   peak    rms  lead  ev   cent lo/mid/hi %    kB  notes
sfx_step_1               0.20  1  44100   -1.8  -19.9   2.0   1   1201  24/ 76/  0     6  
sfx_step_2               0.21  1  44100   -2.1  -19.5   2.0   1   1437  26/ 72/  2     6  
sfx_step_3               0.20  1  44100   -2.1  -22.1   1.3   1   1328  41/ 58/  1     6  
sfx_step_4               0.21  1  44100   -2.1  -21.4   1.5   1   1338  21/ 78/  1     6  
sfx_gstep_1              0.34  1  44100   -2.0  -23.1   2.0   1    887  36/ 64/  0     7  
sfx_gstep_2              0.34  1  44100   -1.8  -23.5   2.0   1    853  46/ 54/  0     7  
sfx_gstep_3              0.34  1  44100   -2.1  -22.9   2.0   1   1230  24/ 76/  0     7  
sfx_gstep_4              0.37  1  44100   -2.1  -23.0   1.7   1    916  27/ 73/  0     8  
sfx_dial_tick_1          0.10  1  44100   -2.6  -27.0   2.4   1   9552   0/  0/ 99     5  
sfx_dial_tick_2          0.10  1  44100   -2.4  -26.0   1.1   1   9433   0/  1/ 99     5  
sfx_dial_tick_3          0.10  1  44100   -1.8  -24.3   1.2   1   9819   0/  1/ 99     5  
sfx_dial_near            0.33  1  44100   -2.2  -22.3   1.9   1   1411  22/ 76/  2     7  
sfx_dial_set             0.50  1  44100   -2.0  -24.0   2.0   1   5751  15/ 33/ 51     9  
sfx_dial_wrong           1.17  1  44100   -2.0  -28.4   5.9   2   5044  52/ 23/ 25    14  
sfx_safe_unlock          1.43  1  44100   -2.1  -28.5   2.0   2   4643  43/ 27/ 30    17  
sfx_safe_open            2.45  1  44100   -2.6  -27.7   0.8   1   3806  59/ 33/  8    25  
sfx_key_press_1          0.16  1  44100   -2.4  -12.0   1.1   1   2306   0/ 97/  3     6  
sfx_key_press_2          0.16  1  44100   -2.1  -14.1   2.0   1   2283   0/ 97/  3     6  
sfx_key_ok               1.33  1  44100   -1.7  -25.6   2.0   2   3122   6/ 79/ 14    15  
sfx_key_wrong            0.73  1  44100   -2.0  -15.5   0.2   2   2649  86/ 13/  1    10  
sfx_door                 2.37  1  44100   -2.0  -23.6   2.0   4   1899  78/ 20/  2    25  
sfx_inspect              0.90  1  44100   -1.7  -21.3   2.0   1   6005  16/ 52/ 32    13  
sfx_blow                 0.83  1  44100   -2.4  -17.5   4.9   1   3873   3/ 83/ 13    12  
sfx_hint                 1.15  1  44100   -1.7  -25.0   0.8   1   3867   0/ 42/ 58    15  
sfx_decoy                0.19  1  44100   -2.1  -20.5   0.5   1    505  73/ 27/  0     6  
sfx_item                 0.80  1  44100   -3.0  -26.3   1.6   1   8177   0/  0/100    11  
sfx_light_on             0.29  1  44100   -1.6  -26.5   1.5   2   7191   1/  3/ 96     7  
sfx_light_off            0.24  1  44100   -2.4  -28.0   2.0   2   7323   2/  2/ 97     7  
sfx_noise                1.20  1  44100   -1.9  -25.0   2.0   2   1810  17/ 75/  8    15  
sfx_guard_q              1.14  1  44100   -2.2  -19.8   2.0   1    948   0/ 99/  0    12  
sfx_guard_alert          1.24  1  44100   -1.7  -19.9   0.0   1   1681  34/ 63/  2    13  
sfx_caught               3.40  1  44100   -1.9  -20.2   2.0   1   1582  83/ 16/  1    29  
sfx_clear                3.29  1  44100   -2.0  -18.8   1.3   1   2431   0/ 93/  7    34  
sfx_timeout              3.48  1  44100   -2.1  -19.2   0.2   1   1162   5/ 94/  0    32  
sfx_alarm_start          1.80  1  44100   -2.0  -18.0   4.4   1   5093   0/ 21/ 79    21  
sfx_ui_move              0.13  1  44100   -2.7  -25.3   2.0   1   3812  12/ 47/ 40     5  
sfx_ui_ok                0.32  1  44100   -2.0  -23.5   2.0   1   1373   1/ 96/  4     7  
sfx_ui_back              0.22  1  44100   -2.4  -25.1   2.0   1   1188  46/ 53/  1     6  
sfx_radio_beep           0.20  1  44100   -1.9  -14.7   0.9   1   2055   1/ 33/ 66     6  
sfx_radio_lock           0.94  1  44100   -1.9  -16.3   2.0   2   2604   0/  3/ 96    13  
sfx_heartbeat            0.37  1  44100   -2.1  -11.9   0.4   1    185 100/  0/  0     7  
sfx_ready                1.28  1  44100   -2.0  -20.0   1.5   1   2835  42/ 58/  1    15  
sfx_drill_start          0.82  1  44100   -2.7  -23.7   2.0   1   4638   1/ 39/ 61    13  
sfx_drill_stop           0.97  1  44100   -1.6  -20.8   2.8   1   5015   1/ 32/ 68    14  
sfx_drill_through        1.03  1  44100   -1.9  -18.1   1.9   1   5458   0/ 34/ 66    15  
sfx_glass_break          1.29  1  44100   -2.2  -29.2   0.4   1   5481   6/ 22/ 72    16  
sfx_brush                0.60  1  44100   -2.3  -23.2   3.6   1   7861   0/ 13/ 87    10  
sfx_pick_ting_1          0.40  1  44100   -3.1  -26.1   2.0   1   9704   1/  0/ 99     8  
sfx_pick_ting_3          0.36  1  44100   -2.9  -25.1   1.8   1  10453   1/  0/ 99     8  
sfx_pick_ting_2          0.39  1  44100   -2.9  -27.5   2.0   1  10002  16/  0/ 84     8  
sfx_pick_set             0.11  1  44100   -1.7  -24.9   2.8   1   9147   0/  1/ 99     5  
sfx_relock_open          0.74  1  44100   -2.5  -25.5   2.0   1   5307  25/ 22/ 53    11  
sfx_bolt                 1.00  1  44100   -2.4  -27.3   2.0   1   5245   5/ 23/ 72    13  
sfx_wheel                1.36  1  44100   -2.7  -31.2   2.0   2   3978  30/ 35/ 34    17  
sfx_door_heavy           3.16  1  44100   -1.7  -14.8   1.5   2   1858  66/ 30/  4    32  
sfx_ledger               1.36  1  44100   -2.1  -18.2   2.0   1   4093  14/ 66/ 20    17  
sfx_letter               2.46  1  44100   -2.2  -28.2   2.0   7   7310   4/ 12/ 84    31  
vo_guard_q_1             1.13  1  44100   -1.9  -18.6   3.5   1   1466  64/ 33/  4    13  
vo_guard_q_2             1.09  1  44100   -2.4  -19.7   1.6   1   3695  23/ 63/ 14    13  
vo_guard_q_3             1.75  1  44100   -1.8  -19.3   1.3   1   3884  45/ 30/ 25    20  
vo_guard_lost_1          2.05  1  44100   -1.9  -19.4   2.0   2   4139  50/ 31/ 19    21  
vo_guard_lost_2          3.29  1  44100   -2.2  -22.3   1.6   3   2390  44/ 51/  5    32  
vo_guard_alert_1         0.88  1  44100   -1.8  -18.8   1.8   1   2284   0/ 67/ 32    10  
vo_guard_alert_2         1.62  1  44100   -3.1  -19.9   0.7   1   2439   2/ 84/ 14    18  
vo_guard_alert_3         1.34  1  44100   -2.0  -20.0   2.2   1   2955   2/ 76/ 22    15  
vo_guard_radio_1         3.01  1  44100   -1.7  -15.3   0.6   4   1613   0/ 91/  9    32  
vo_guard_radio_2         2.71  1  44100   -1.4  -15.1   0.5   2   1543   1/ 90/  8    30  
loop_amb_night          29.97  2  44100   -9.7  -27.1   0.0   2   2541  77/ 22/  1   355   seam +0.9 dB, jump x0.64
loop_alarm              21.97  2  44100   -5.3  -20.1   0.0   1   7085   0/  1/ 99   286   seam -1.3 dB, jump x0.32
loop_radio_static       21.97  2  44100   -8.7  -24.2   0.0  16   1638   0/ 95/  5   223   seam -1.5 dB, jump x0.48
loop_drill              21.97  2  44100   -3.9  -20.3   0.0   1   4513   1/ 61/ 38   275   seam -0.1 dB, jump x0.88
loop_music_title        40.00  2  44100   -6.8  -21.0   0.0   2   1349  35/ 64/  1   568   seam +0.6 dB, jump x0.73
loop_music_stealth      48.00  2  44100   -1.8  -23.1   0.0  35   2220   8/ 92/  0   718   seam +25.9 dB, jump x0.13
loop_music_tense        48.00  2  44100   -3.0  -22.0   0.0 106    696  72/ 27/  0   658   seam +11.2 dB, jump x0.01
loop_music_escape       48.00  2  44100   -3.5  -19.1   0.0  65   2807  55/ 39/  6   738   seam +5.7 dB, jump x0.07
total 4.62 MB, 75 files, 0 with problems
```
