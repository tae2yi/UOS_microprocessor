"""Silent Dial — 소리 후처리. ElevenLabs 원본(raw)을 게임용 .ogg 로 만듭니다.

Blender 내장 파이썬으로 실행합니다 (ffmpeg 가 따로 없어 Blender 의 aud + numpy 를 씁니다).

    blender -b -P tools/make_audio.py -- --raw <원본 폴더> [옵션]

옵션
    --raw <dir>     tools/gen_audio.mjs 가 받은 원본 폴더 (기본: ../UOS_assets/audio_raw)
    --only a,b      cues.json 의 해당 id 만 처리
    --plot          가공하지 않고 원본의 음량 곡선과 찾은 이벤트만 출력 (귀 대신 눈으로 확인)
    --check         가공하지 않고 art/audio/*.ogg 를 다시 읽어 규격만 검사
    --table         README 에 붙일 마크다운 표 출력

무엇을 어떻게 가공할지는 art/audio/cues.json 의 각 항목 "post" 에 적혀 있습니다.
    slice    여러 번 울린 원본에서 한 번씩 잘라 _1.._n 변형으로 (발소리, 다이얼 틱 …)
             detect: "onset" 이면 음량이 솟는 지점으로 나눔(min_gap 초), 없으면 조용한 틈으로 나눔(merge_gap 초)
    oneshot  효과음 하나: 앞 무음 제거, 길이 제한(max), 꼬리 페이드, 피크 -2 dBFS, 모노
             event: "first"/"loudest" 한 이벤트만 | start_db: 시작으로 볼 크기 | repeat: 되풀이
             overlay: 이미 만든 다른 .ogg 를 겹침 | hp: 저음 차단(Hz) | drive: 포화로 배음 추가
             from / to: 원본에서 쓸 구간(초). 앞뒤에 다른 소리가 붙어 나온 원본에서 필요한 부분만
             also: [{file, pitch}] 같은 소리를 높이만 바꿔 변형 파일로 (원본이 한 번만 울렸을 때)
    voice    대사: 앞뒤 무음 제거 뒤 oneshot 과 같음. room: 짧은 방 울림 섞는 양
    radio    대사를 무전기 스피커처럼 (400 Hz~3 kHz 대역 제한 + 살짝 찌그러짐 + 잡음)
    loop     반복 재생용: 끝을 처음에 겹쳐(xfade 초) 이음매를 없앰, rms: 목표 음량(dBFS)
    music    음악 반복: 템포(bpm)를 재서 마디 시작에서 bars 마디만큼 자르고 이음매를 겹침
    공통     vol 은 가공에 쓰지 않습니다. 앱이 재생할 때 쓸 권장 볼륨(README 표)입니다.

규격: Ogg Vorbis 44.1 kHz.
    sfx_/vo_  모노, 4.5 초 이하(안드로이드 4.4 SoundPool 한도), 앞 무음 10 ms 미만, 피크 약 -2 dBFS
    loop_     20~90 초, 1.2 MB 이하, 이음매에서 딸깍 소리 없음

마지막에 모든 결과 파일을 다시 읽어 길이·채널·피크·RMS·앞 무음·이음매를 표로 찍고,
규격을 벗어난 파일이 있으면 notes 칸에 표시하고 종료 코드 1 로 끝납니다.
"""

import json
import math
import os
import sys
import zlib

import numpy as np

try:
    import aud
except ImportError:
    sys.exit("Blender 로 실행하세요: blender -b -P tools/make_audio.py -- --raw <dir>")

SR = 44100
HOP = 88  # 음량 곡선 간격: 2 ms
BLOCK = 64  # Vorbis 인코더 프레임 (save 주석 참고)
PEAK_DB = -2.0
SFX_MAX = 4.5
HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)
OUT = os.path.join(REPO, "art", "audio")
MANIFEST = os.path.join(OUT, "cues.json")


# ----------------------------------------------------------------- 기본 도구

def db(v):
    return 20.0 * math.log10(max(float(v), 1e-9))


def amp(d):
    return 10.0 ** (d / 20.0)


def load(path, mono):
    """파일을 44.1 kHz float64 배열 (n, ch) 로 읽습니다."""
    snd = aud.Sound.file(path)
    rate, _ = snd.specs
    if int(round(rate)) != SR:
        snd = snd.resample(SR, 3)
    data = snd.data().astype(np.float64)
    if mono and data.shape[1] > 1:
        data = data.mean(axis=1, keepdims=True)
    return data


def save(path, data, bitrate_k):
    """float 배열 (n, ch) 를 Ogg Vorbis 로 씁니다."""
    # Blender 의 Vorbis 쓰기는 길이가 64 샘플의 배수가 아니면 마지막 조각의 둘째 채널이
    # 깨집니다(이음매에서 딸깍). 반복용은 호출 쪽에서 배수로 맞추고, 여기서는 무음으로 채웁니다.
    if len(data) % BLOCK:
        data = np.vstack([data, np.zeros((BLOCK - len(data) % BLOCK, data.shape[1]))])
    data = np.ascontiguousarray(np.clip(data, -1.0, 1.0), dtype=np.float32)
    snd = aud.Sound.buffer(data, SR)
    if os.path.exists(path):
        os.remove(path)
    snd.write(path, SR, data.shape[1], aud.FORMAT_FLOAT32, aud.CONTAINER_OGG,
              aud.CODEC_VORBIS, int(bitrate_k * 1000))


def envelope(x):
    """모노 합의 2 ms 단위 RMS 곡선 (3칸 평활)."""
    m = x.mean(axis=1)
    n = len(m) // HOP
    if n == 0:
        return np.zeros(1)
    e = np.sqrt((m[:n * HOP].reshape(n, HOP) ** 2).mean(axis=1))
    return np.convolve(e, np.ones(3) / 3.0, mode="same")


def find_events(x, merge_gap=0.08, keep_db=-22.0):
    """소리가 난 구간들을 (시작 샘플, 끝 샘플, 피크) 로 돌려줍니다.

    바닥 잡음보다 충분히 큰 구간만 잡고, merge_gap 초보다 가까운 구간은 하나로 합칩니다.
    가장 큰 이벤트보다 keep_db 넘게 작은 것은 잡음으로 보고 버립니다.
    """
    e = envelope(x)
    top = e.max()
    if top <= 0:
        return []
    floor = np.percentile(e, 20)
    thr = max(top * amp(-34), floor * 3.0)
    thr = min(thr, top * amp(-12))
    active = e > thr
    regions = []
    start = None
    for i, on in enumerate(active):
        if on and start is None:
            start = i
        elif not on and start is not None:
            regions.append([start, i])
            start = None
    if start is not None:
        regions.append([start, len(active)])
    gap = int(merge_gap * SR / HOP)
    merged = []
    for r in regions:
        if merged and r[0] - merged[-1][1] < gap:
            merged[-1][1] = r[1]
        else:
            merged.append(r)
    out = []
    mono = np.abs(x.mean(axis=1))
    for a, b in merged:
        if (b - a) * HOP < 0.004 * SR:
            continue
        pk = mono[a * HOP:b * HOP].max()
        out.append((a * HOP, b * HOP, pk))
    if not out:
        return []
    best = max(p for _, _, p in out)
    return [ev for ev in out if ev[2] >= best * amp(keep_db)]


def find_onsets(x, min_gap=0.25, rise_db=8.0, keep_db=-22.0):
    """음량이 갑자기 솟는 지점으로 이벤트를 나눕니다 (꼬리가 다음 소리까지 이어질 때 사용).

    12 ms 사이에 rise_db 이상 커지는 곳이 시작점이고, min_gap 초 안에 다시 솟는 것은
    같은 이벤트(뒤꿈치-앞꿈치, lub-dub)로 봅니다. 돌려주는 형식은 find_events 와 같습니다.
    """
    e = envelope(x)
    top = e.max()
    if top <= 0:
        return []
    look = 6
    level = 20.0 * np.log10(np.maximum(e, top * 1e-4))
    cand = (level[look:] - level[:-look] > rise_db) & (e[look:] > top * amp(keep_db))
    starts = []
    i = 0
    while i < len(cand):
        if cand[i]:
            if not starts or (i - starts[-1]) * HOP >= min_gap * SR:
                starts.append(i)
            while i < len(cand) and cand[i]:
                i += 1
        else:
            i += 1
    floor = np.percentile(e, 20)
    mono = np.abs(x.mean(axis=1))
    out = []
    for k, a in enumerate(starts):
        b = starts[k + 1] - 5 if k + 1 < len(starts) else len(e)
        pk_i = a + int(e[a:b].argmax())
        quiet = e[pk_i:b] < max(e[pk_i] * amp(-30), floor * 1.5)
        run = np.convolve(quiet, np.ones(15), mode="valid") >= 15  # 30 ms 내내 조용
        if run.any():
            b = pk_i + int(run.argmax()) + 15
        out.append((a * HOP, b * HOP, mono[a * HOP:b * HOP].max()))
    return out


def detect(x, post):
    if post.get("detect") == "onset":
        return find_onsets(x, post.get("min_gap", 0.25))
    return find_events(x, post.get("merge_gap", 0.08))


def fade_edges(seg, fade_out, fade_in=0.0015):
    seg = seg.copy()
    n = len(seg)
    a = min(int(fade_in * SR), n // 2)
    if a > 1:
        seg[:a] *= (0.5 - 0.5 * np.cos(np.linspace(0, math.pi, a)))[:, None]
    b = min(int(fade_out * SR), n - a)
    if b > 1:
        seg[-b:] *= (0.5 + 0.5 * np.cos(np.linspace(0, math.pi, b)))[:, None]
    return seg


def normalise(seg, peak_db=PEAK_DB):
    pk = np.abs(seg).max()
    return seg if pk <= 0 else seg * (amp(peak_db) / pk)


def finish_shot(seg, cut_short, min_len=0.10, fade_in=0.0015):
    """효과음 마무리: DC 제거, 페이드, 피크 맞춤, 너무 짧으면 무음으로 채움."""
    seg = seg - seg.mean(axis=0, keepdims=True) * (len(seg) > SR // 10)
    # 앞 무음 규격(10 ms 미만)을 지키도록, 피크보다 40 dB 작은 지점 2 ms 앞에서 시작합니다.
    seg = seg[max(first_loud(seg, -40.0)[0] - int(0.002 * SR), 0):]
    n = len(seg)
    # 길이 제한으로 잘린 소리는 꼬리를 길게, 스스로 잦아든 소리는 짧게 페이드합니다.
    fade = (0.25 if cut_short else 0.12) * n / SR
    seg = fade_edges(seg, min(max(fade, 0.004), 0.6), fade_in)
    seg = normalise(seg)
    if n < int(min_len * SR):
        seg = np.vstack([seg, np.zeros((int(min_len * SR) - n, seg.shape[1]))])
    return seg


def first_loud(x, rel_db):
    m = np.abs(x).max(axis=1)
    idx = np.nonzero(m > m.max() * amp(rel_db))[0]
    return (int(idx[0]), int(idx[-1])) if len(idx) else (0, len(x) - 1)


# ------------------------------------------------------------------- 가공 op

def pre_filter(x, post):
    if post.get("hp"):  # 작은 스피커가 못 내는 초저음을 덜어 내 나머지를 더 크게
        x = aud_filter(x, [("hp", post["hp"])])
    if post.get("drive"):  # 살짝 포화시켜 배음을 더함 (저음뿐인 소리가 작은 스피커에서도 들리게)
        x = np.tanh(normalise(x, 0.0) * post["drive"]) / math.tanh(post["drive"])
    return x


def op_slice(cue, x, post):
    x = pre_filter(x, post)
    files = post["files"]
    events = detect(x, post)
    edge = int(0.004 * SR)
    # 원본 시작/끝에 걸쳐 잘린 이벤트는 쓰지 않습니다.
    whole = [ev for ev in events if ev[0] > edge and ev[1] < len(x) - edge] or events
    if len(whole) < len(files):
        raise RuntimeError("이벤트 %d개 (필요 %d개) — 다시 생성하세요" % (len(whole), len(files)))
    if post.get("order") == "time":
        chosen = whole[:len(files)]
    else:
        # 세기와 길이가 중간값에 가까운 것부터 골라 같은 신발/같은 다이얼처럼 들리게 합니다.
        med_p = np.median([db(p) for _, _, p in whole])
        med_l = np.median([b - a for a, b, _ in whole])
        score = lambda ev: abs(db(ev[2]) - med_p) + 6.0 * abs(math.log2((ev[1] - ev[0]) / med_l))
        chosen = sorted(sorted(whole, key=score)[:len(files)])
    result = []
    for name, (a, b, _) in zip(files, chosen):
        nxt = min([s for s, _, _ in events if s > a] + [len(x)])
        start = max(a - int(0.003 * SR), 0)
        end = min(b + int(post.get("tail", 0.04) * SR), nxt - int(0.01 * SR), len(x))
        limit = start + int(post["max"] * SR)
        seg = x[start:min(end, limit)]
        result.append((name, finish_shot(seg, end > limit)))
    return result


def op_oneshot(cue, x, post):
    x = pre_filter(x, post)
    if post.get("from") or post.get("to"):
        x = x[int(post.get("from", 0) * SR):int(post["to"] * SR) if post.get("to") else len(x)]
    lo, _ = first_loud(x, post.get("start_db", -40.0))
    start = max(lo - int(0.002 * SR), 0)
    end = min(first_loud(x, -52.0)[1] + int(0.03 * SR), len(x))
    pick = post.get("event")
    if pick in ("first", "loudest"):
        events = find_events(x, post.get("merge_gap", 0.08))
        if events:
            one = min(events) if pick == "first" else max(events, key=lambda ev: ev[2])
            later = [s for s, _, _ in events if s > one[0]]
            end = min(one[1] + int(post.get("tail", 0.05) * SR),
                      (later[0] - int(0.01 * SR)) if later else len(x))
            start = max(one[0] - int(0.003 * SR), 0)
    limit = start + int(min(post["max"], SFX_MAX) * SR)
    seg = x[start:min(end, limit)]
    over = post.get("overlay")
    if over:  # 이미 만든 다른 효과음을 겹칩니다 (예: '후욱' 끝에 실제 다이얼 틱)
        add = load(os.path.join(OUT, over["src"] + ".ogg"), mono=True)
        env = envelope(seg)
        at = int(env.argmax()) * HOP if over["at"] == "peak" else int(over["at"] * SR)
        seg = normalise(seg)
        room = np.zeros((max(at + len(add) - len(seg), 0), 1))
        seg = np.vstack([seg, room])
        seg[at:at + len(add)] += add * amp(over.get("gain_db", 0.0))
    seg = finish_shot(seg, end > limit, fade_in=post.get("fade_in", 0.0015))
    rep = post.get("repeat")
    if rep:  # 같은 소리를 간격을 두고 되풀이 (예: 버즈 두 번)
        gap = np.zeros((int(rep["gap"] * SR), seg.shape[1]))
        seg = np.vstack([seg] + [gap, seg] * (rep["count"] - 1))
    out = [(post.get("file", cue["id"]), seg)]
    for extra in post.get("also", []):  # 높이만 바꾼 변형 (pitch 1.09 = 9% 높고 그만큼 짧게)
        snd = aud.Sound.buffer(np.ascontiguousarray(seg, dtype=np.float32), SR * extra["pitch"])
        out.append((extra["file"], finish_shot(snd.resample(SR, 3).data().astype(np.float64), False)))
    return out


def trim_voice(x, post):
    lo, _ = first_loud(x, post.get("start_db", -34.0))
    _, hi = first_loud(x, -42.0)
    start = max(lo - int(0.004 * SR), 0)
    end = min(hi + int(0.08 * SR), len(x))
    limit = start + int(min(post["max"], SFX_MAX) * SR)
    return x[start:min(end, limit)], end > limit


def small_room(seg, wet, seed):
    """짧은 방 울림을 살짝 섞습니다 (가까이서 말하지만 방 안에 있는 느낌).

    감쇠하는 잡음을 임펄스 응답으로 써서 FFT 로 컨볼루션합니다. wet 은 울림의 상대 크기(0~1).
    """
    rng = np.random.default_rng(seed)
    n = int(0.22 * SR)
    t = np.arange(n) / SR
    ir = rng.standard_normal(n) * np.exp(-t / 0.045)
    ir[:int(0.007 * SR)] = 0.0  # 직접음과 첫 반사 사이의 간격
    ir = np.convolve(ir, np.ones(6) / 6.0, mode="same")  # 높은 대역을 덜어 부드럽게
    ir /= math.sqrt(float((ir ** 2).sum()))
    dry = np.vstack([seg, np.zeros((n, 1))])[:, 0]
    size = 1 << int(math.ceil(math.log2(len(dry) + n)))
    tail = np.fft.irfft(np.fft.rfft(dry, size) * np.fft.rfft(ir, size), size)[:len(dry)]
    return (dry + wet * tail)[:, None]


def op_voice(cue, x, post):
    seg, cut = trim_voice(x, post)
    if post.get("room"):
        seg = small_room(seg, post["room"], zlib.crc32(cue["id"].encode()))
    return [(cue["id"], finish_shot(seg, cut))]


def aud_filter(x, steps):
    snd = aud.Sound.buffer(np.ascontiguousarray(x, dtype=np.float32), SR)
    for kind, freq in steps:
        snd = snd.highpass(freq, 0.7) if kind == "hp" else snd.lowpass(freq, 0.7)
    return snd.data().astype(np.float64)[:len(x)]


def op_radio(cue, x, post):
    """작은 무전기 스피커: 400 Hz~3 kHz 만 남기고, 살짝 찌그러뜨리고, 잡음을 깝니다."""
    post = dict(post, max=post["max"] - 0.3)
    seg, _ = trim_voice(x, post)
    band = [("hp", 400), ("hp", 400), ("lp", 3000), ("lp", 3000)]
    lead, tail = int(0.06 * SR), int(0.16 * SR)
    voice = np.vstack([np.zeros((lead, 1)), seg, np.zeros((tail, 1))])
    voice = aud_filter(voice, band)
    voice = np.tanh(normalise(voice, 0.0) * 2.8) / math.tanh(2.8)
    rng = np.random.default_rng(zlib.crc32(cue["id"].encode()))
    noise = aud_filter(rng.standard_normal((len(voice), 1)) * 0.25, band)
    noise /= np.abs(noise).max()
    level = np.full(len(voice), amp(-27.0))
    # 송신 버튼을 누르고 뗄 때의 '칙' 소리
    level[:lead] = amp(-14.0)
    burst = len(voice) - tail
    level[burst:burst + int(0.07 * SR)] = amp(-9.0)
    level[burst + int(0.07 * SR):] = amp(-60.0)
    out = voice + noise * level[:, None]
    out = out[:burst + int(0.09 * SR)]
    return [(cue["id"], finish_shot(out, False))]


def trim_silence(x, floor_db=-60.0):
    m = np.abs(x).max(axis=1)
    idx = np.nonzero(m > amp(floor_db))[0]
    return x[idx[0]:idx[-1] + 1] if len(idx) else x


def seam_fade(x, length, n_fade, correlated=False):
    """x[:length] 을 돌려주되, 그 뒤에 이어지던 소리를 처음 n_fade 샘플에 겹칩니다.

    끝 샘플 다음에 원래 이어지던 소리가 곧 처음 샘플이 되므로 이음매가 이어집니다.
    """
    out = x[:length].copy()
    t = np.linspace(0.0, 1.0, n_fade)[:, None]
    if correlated:
        fin, fout = t, 1.0 - t
    else:
        fin, fout = np.sin(t * math.pi / 2), np.cos(t * math.pi / 2)
    out[:n_fade] = x[:n_fade] * fin + x[length:length + n_fade] * fout
    return out


def loop_level(x, rms_db, ceil_db=-2.0):
    x = x - x.mean(axis=0, keepdims=True)
    rms = math.sqrt(float((x ** 2).mean()))
    gain = amp(rms_db) / max(rms, 1e-9)
    # 드문 큰 피크는 부드럽게 눌러 목표 음량을 지킵니다.
    y = x * gain
    ceil = amp(ceil_db)
    knee = ceil * 0.7
    over = np.abs(y) > knee
    y[over] = np.sign(y[over]) * (knee + (ceil - knee) * np.tanh((np.abs(y[over]) - knee) / (ceil - knee)))
    return y


def op_loop(cue, x, post):
    x = trim_silence(x)
    if post.get("from") or post.get("to"):
        x = x[int(post.get("from", 0) * SR):int(post["to"] * SR) if post.get("to") else len(x)]
    n_fade = int(post.get("xfade", 0.5) * SR)
    out = seam_fade(x, (len(x) - n_fade) // BLOCK * BLOCK, n_fade)
    if post.get("mono"):
        out = out.mean(axis=1, keepdims=True)
    return [(cue["id"], loop_level(out, post.get("rms", -24.0)))]


def band_spectrogram(x, hop=441, frame=1024, bands=24):
    m = x.mean(axis=1)
    n = (len(m) - frame) // hop
    idx = np.arange(frame)[None, :] + hop * np.arange(n)[:, None]
    spec = np.abs(np.fft.rfft(m[idx] * np.hanning(frame)[None, :], axis=1))
    edges = np.unique(np.geomspace(2, spec.shape[1] - 1, bands + 1).astype(int))
    out = np.stack([spec[:, a:b].mean(axis=1) for a, b in zip(edges[:-1], edges[1:])], axis=1)
    return np.log1p(200.0 * out)


def measure_bar(onset, hop_s, bar_s, spread=0.03):
    """온셋 곡선의 자기상관으로 실제 한 마디 길이(초)를 잽니다. (값, 상관도)"""
    o = onset - onset.mean()
    best = (bar_s, -1.0)
    for mult in (4, 2):  # 4마디 간격이 더 정밀하고, 안 되면 2마디
        lo = int(mult * bar_s * (1 - spread) / hop_s)
        hi = int(mult * bar_s * (1 + spread) / hop_s)
        if hi >= len(o) // 2:
            continue
        cors = np.array([float(np.dot(o[:-lag], o[lag:])) / (len(o) - lag) for lag in range(lo, hi + 1)])
        cors /= float(np.dot(o, o)) / len(o)
        k = int(cors.argmax())
        frac = 0.0
        if 0 < k < len(cors) - 1:
            a, b, c = cors[k - 1], cors[k], cors[k + 1]
            frac = 0.5 * (a - c) / (a - 2 * b + c) if (a - 2 * b + c) != 0 else 0.0
        if cors[k] > best[1]:
            best = ((lo + k + frac) * hop_s / mult, float(cors[k]))
        if best[1] > 0.2:
            break
    return best


def find_downbeat(spec, onset, hop_s, bar):
    """첫 박(마디 시작) 위치를 초로 추정합니다: 박 위상은 온셋 합으로, 마디 위상은 저음 온셋으로."""
    beat = bar / 4
    n = len(onset)

    def comb(curve, phase, period):
        idx = ((phase + period * np.arange(int((n * hop_s - phase) / period))) / hop_s).astype(int)
        idx = idx[idx < n - 1]
        return float(np.maximum(curve[idx], curve[idx + 1]).mean()) if len(idx) else 0.0

    phases = np.arange(0.0, beat, hop_s)
    phase = phases[int(np.argmax([comb(onset, ph, beat) for ph in phases]))]
    low = np.maximum(np.diff(spec[:, :6], axis=0), 0.0).sum(axis=1)
    scores = [comb(low, phase + j * beat, bar) for j in range(4)]
    return phase + int(np.argmax(scores)) * beat


def op_music(cue, x, post):
    x = trim_silence(x)
    hop = 441
    hop_s = hop / SR
    spec = band_spectrogram(x, hop)
    onset = np.maximum(np.diff(spec, axis=0), 0.0).sum(axis=1)
    nominal = 4 * 60.0 / post["bpm"]
    bar, corr = measure_bar(onset, hop_s, nominal)
    if corr < 0.08 or abs(bar / nominal - 1) > 0.03:
        bar = nominal
    fade_s = post.get("xfade_beats", 2) * bar / 4
    n_fade = int(fade_s * SR)
    # 들어갈 수 있는 가장 긴 마디 수부터 시도합니다.
    bars = post["bars"]
    first = post.get("from", 8.0)
    while bars > 4 and int((first + bars * bar + fade_s + 0.5) * SR) > len(x):
        bars -= 4
    length_s = bars * bar
    # 이음매 위치 찾기: 마디 시작점들 가운데, 처음 구간과 '한 바퀴 뒤' 구간의 음색이 가장 비슷한 곳.
    # 마디 시작에서 자르므로 템포가 같은 곡끼리는 동시에 틀면 박이 맞습니다.
    down = find_downbeat(spec, onset, hop_s, bar)
    lead = 0.012  # 첫 음의 어택이 이음매에 걸리지 않게 조금 앞에서 시작
    win = int(fade_s / hop_s)
    lag = int(round(length_s / hop_s))
    last = len(x) / SR - length_s - fade_s - 0.3
    best_t, best_sim = None, -1.0
    t = down + bar * math.ceil((first - down) / bar)
    while t <= last or best_t is None:
        k = int((t - lead) / hop_s)
        a, b = spec[k:k + win].ravel(), spec[k + lag:k + lag + win].ravel()
        if len(b) < len(a) or len(a) == 0:
            break
        sim = float(np.dot(a, b) / (np.linalg.norm(a) * np.linalg.norm(b) + 1e-9))
        if sim > best_sim:
            best_t, best_sim = t - lead, sim
        t += bar
    start = int(best_t * SR)
    length = int(round(length_s * SR / BLOCK)) * BLOCK
    out = seam_fade(x[start:], length, n_fade, correlated=best_sim > 0.9)
    print("    tempo: bar %.3fs (nominal %.3fs, corr %.2f) -> %.1f BPM | downbeat phase %.2fs | %d bars = %.2fs from %.2fs | seam similarity %.3f"
          % (bar, nominal, corr, 240.0 / bar, down % bar, bars, length_s, best_t, best_sim))
    return [(cue["id"], loop_level(out, post.get("rms", -22.0)))]


OPS = {"slice": op_slice, "oneshot": op_oneshot, "voice": op_voice, "radio": op_radio,
       "loop": op_loop, "music": op_music}


# -------------------------------------------------------------------- 검사

def stats(path):
    snd = aud.Sound.file(path)
    rate, ch = snd.specs
    x = snd.data().astype(np.float64)
    name = os.path.splitext(os.path.basename(path))[0]
    mono = np.abs(x).max(axis=1)
    peak = mono.max()
    s = {
        "name": name, "dur": len(x) / rate, "ch": ch, "rate": int(rate),
        "peak": db(peak), "rms": db(math.sqrt(float((x ** 2).mean()))),
        "size": os.path.getsize(path), "flags": [],
    }
    loud = np.nonzero(mono > peak * amp(-40))[0]
    s["lead_ms"] = 1000.0 * (loud[0] if len(loud) else len(x)) / rate
    s["events"] = len(find_events(x, 0.08))
    m = x.mean(axis=1)
    spec = np.abs(np.fft.rfft(m[:min(len(m), SR * 20)]))
    s["centroid"] = float((spec * np.fft.rfftfreq(min(len(m), SR * 20), 1 / rate)).sum() / max(spec.sum(), 1e-9))
    freq = np.fft.rfftfreq(min(len(m), SR * 20), 1 / rate)
    power = spec ** 2
    s["bands"] = [100.0 * float(power[(freq >= a) & (freq < b)].sum()) / max(float(power.sum()), 1e-12)
                  for a, b in ((0, 250), (250, 2000), (2000, 1e9))]
    is_loop = name.startswith("loop_")
    if int(rate) != SR:
        s["flags"].append("RATE")
    if peak >= 0.999:
        s["flags"].append("CLIP")
    if is_loop:
        w = int(0.1 * rate)
        head, tail = x[:w], x[-w:]
        s["seam_rms"] = db(math.sqrt(float((head ** 2).mean()))) - db(math.sqrt(float((tail ** 2).mean())))
        # 이음매의 샘플 점프를 파일 안의 보통 샘플 간 변화량과 비교
        jump = float(np.abs(x[0] - x[-1]).max())
        typical = float(np.percentile(np.abs(np.diff(x, axis=0)), 99.5))
        s["seam_jump"] = jump / max(typical, 1e-9)
        if not 20.0 <= s["dur"] <= 90.0:
            s["flags"].append("LENGTH")
        if s["size"] > 1.2 * 1024 * 1024:
            s["flags"].append("SIZE")
        if s["seam_jump"] > 3.0 or len(x) % BLOCK:
            s["flags"].append("SEAM")
        if s["rms"] < -40:
            s["flags"].append("QUIET")
    else:
        if ch != 1:
            s["flags"].append("STEREO")
        if s["dur"] > SFX_MAX:
            s["flags"].append("LONG")
        if s["lead_ms"] >= 10.0:
            s["flags"].append("LEAD")
        if s["rms"] < -35:
            s["flags"].append("QUIET")
        if not -3.5 <= s["peak"] <= -0.3:
            s["flags"].append("PEAK")
    return s


def print_stats(names):
    print("%-22s %6s %2s %6s %6s %6s %5s %3s %6s %-11s %5s  %s"
          % ("file", "sec", "ch", "rate", "peak", "rms", "lead", "ev", "cent", "lo/mid/hi %", "kB", "notes"))
    total = 0
    bad = 0
    for name in names:
        path = os.path.join(OUT, name + ".ogg")
        if not os.path.exists(path):
            print("%-22s MISSING" % name)
            bad += 1
            continue
        s = stats(path)
        total += s["size"]
        notes = " ".join(s["flags"])
        if "seam_rms" in s:
            notes += " seam %+.1f dB, jump x%.2f" % (s["seam_rms"], s["seam_jump"])
        bad += bool(s["flags"])
        print("%-22s %6.2f %2d %6d %6.1f %6.1f %5.1f %3d %6.0f %3.0f/%3.0f/%3.0f %5.0f  %s"
              % (s["name"], s["dur"], s["ch"], s["rate"], s["peak"], s["rms"], s["lead_ms"],
                 s["events"], s["centroid"], s["bands"][0], s["bands"][1], s["bands"][2],
                 s["size"] / 1024.0, notes))
    print("total %.2f MB, %d files, %d with problems" % (total / 1048576.0, len(names), bad))
    return bad


def plot(cue, x):
    e = envelope(x)
    cols = 110
    chars = " .:-=+*#%@"
    top = e.max()
    line = ""
    for c in range(cols):
        chunk = e[c * len(e) // cols:(c + 1) * len(e) // cols + 1]
        level = (db(chunk.max() / max(top, 1e-9)) + 54.0) / 6.0
        line += chars[int(min(max(level, 0), 9))]
    print("  |%s| %.2fs peak %.1f dBFS, floor %.0f dB below loudest 2 ms"
          % (line, len(x) / SR, db(np.abs(x).max()), db(top / max(np.percentile(e, 20), 1e-9))))
    for a, b, p in detect(x, cue.get("post", {})):
        print("    event %.3f-%.3fs (%.0f ms) peak %.1f dB" % (a / SR, b / SR, 1000.0 * (b - a) / SR, db(p)))


# -------------------------------------------------------------------- main

def outputs_of(cue):
    post = cue["post"]
    if post["op"] == "slice":
        return post["files"]
    return [post.get("file", cue["id"])] + [extra["file"] for extra in post.get("also", [])]


def find_raw(raw_dir, cue):
    prefix = "%s.t%d." % (cue["id"], cue.get("take", 1))
    for f in sorted(os.listdir(raw_dir)):
        if f.startswith(prefix):
            return os.path.join(raw_dir, f)
    return None


def table(manifest):
    """README 용 표: 원본 하나(cue)마다 한 줄, 거기서 나온 파일과 길이를 함께 적습니다."""
    d = manifest["defaults"]
    print("| 파일 | 내용 | 길이 | 권장 볼륨 | 모델 | 프롬프트 (설정) |")
    print("|---|---|---|---|---|---|")
    for cue in manifest["cues"]:
        model = cue.get("model") or d[cue["kind"] + "_model"]
        prompt = cue.get("prompt") or ("%s: \"%s\"" % (d["voice_name"], cue["text"]))
        extra = []
        if cue.get("seconds"):
            extra.append("%g s" % cue["seconds"])
        if cue.get("loop"):
            extra.append("loop")
        if cue["kind"] == "sfx":
            extra.append("influence %g" % cue.get("influence", 0.5))
        durs = []
        for name in outputs_of(cue):
            path = os.path.join(OUT, name + ".ogg")
            durs.append("%.2f" % stats(path)["dur"] if os.path.exists(path) else "없음")
        files = "<br>".join("`%s.ogg`" % n for n in outputs_of(cue))
        print("| %s | %s | %s s | %g | %s | %s%s |"
              % (files, cue["what"], " / ".join(durs), cue["post"].get("vol", 1.0), model,
                 prompt.replace("|", "/"), " (%s)" % ", ".join(extra) if extra else ""))


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []

    def opt(name, default=None):
        return argv[argv.index(name) + 1] if name in argv else default

    raw_dir = os.path.abspath(opt("--raw", os.path.join(REPO, "..", "UOS_assets", "audio_raw")))
    only = set(opt("--only").split(",")) if opt("--only") else None
    with open(MANIFEST, encoding="utf-8") as f:
        manifest = json.load(f)
    cues = [c for c in manifest["cues"] if not only or c["id"] in only]
    names = [n for c in cues for n in outputs_of(c)]

    if "--table" in argv:
        table(manifest)
        return 0
    if "--check" in argv:
        return 1 if print_stats(names) else 0

    failed = []
    for cue in cues:
        path = find_raw(raw_dir, cue)
        post = cue["post"]
        if not path:
            print("%-20s raw 없음 (take %d)" % (cue["id"], cue.get("take", 1)))
            failed.append(cue["id"])
            continue
        is_loop = post["op"] in ("loop", "music")
        x = load(path, mono=not is_loop)
        print("%-20s %s" % (cue["id"], os.path.basename(path)))
        if "--plot" in argv:
            plot(cue, x)
            continue
        try:
            results = OPS[post["op"]](cue, x, post)
        except RuntimeError as err:
            print("    실패: %s" % err)
            failed.append(cue["id"])
            continue
        for name, data in results:
            default_rate = 112 if is_loop else 96
            save(os.path.join(OUT, name + ".ogg"), data, post.get("bitrate", default_rate))
    if "--plot" in argv:
        return 0
    print()
    bad = print_stats(names)
    if failed:
        print("처리 못 한 cue: " + ", ".join(failed))
    return 1 if (bad or failed) else 0


if __name__ == "__main__":
    code = main()
    sys.stdout.flush()
    if code:
        sys.exit(code)
