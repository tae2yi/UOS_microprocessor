# Blender python: 클립 여러 개를 이어 붙여 720x1280 30fps H.264 + AAC mp4 로 낸다.
#   blender -b --factory-startup --python assemble.py -- out.mp4 "clip1.mp4|5.0" "clip2.mp4|6.0" ...
# 각 클립은 "경로|초" 또는 "경로|초|시작초" 또는 "경로|초|시작초|겹침초" (그 길이만큼만 씀).
# 겹침초가 있으면 앞 클립의 끝과 그만큼 겹쳐 놓고 그림·소리를 서서히 바꾼다 (디졸브). 시작초는 비워도 됨: "경로|6||0.5". 끝에 timings.txt (시작 ms, 길이 ms) 를 out 옆에 적는다.
import bpy, sys, os

args = sys.argv[sys.argv.index("--") + 1:]
out, clips = args[0], args[1:]
FPS = 30
sc = bpy.context.scene
sc.render.fps = FPS
sc.render.fps_base = 1.0
sc.render.resolution_x, sc.render.resolution_y = 720, 1280
sc.render.resolution_percentage = 100
sc.view_settings.view_transform = "Standard"
sc.view_settings.look = "None"
sc.sequence_editor_create()
se = sc.sequence_editor
strips = se.strips if hasattr(se, "strips") else se.sequences

frame = 1
lines = []
prev_au = None
for i, spec in enumerate(clips):
    f4 = (spec.split("|") + ["", "", ""])[:4]
    path, sec, start, fade = f4                            # 시작초: 원본의 그 지점부터 씀 (30fps 원본만)
    off = int(round(float(start) * FPS)) if start else 0
    xf = int(round(float(fade) * FPS)) if fade and i > 0 else 0
    frame -= xf                                            # 앞 클립의 마지막 xf 프레임과 겹침
    vch, ach = 2 * i + 1, 2 * i + 2                        # 뒤 클립이 위 채널 (겹친 동안 위에서 서서히 나타남)
    au = None
    n = int(round(float(sec) * FPS)) if sec else None
    ext = os.path.splitext(path)[1].lower()
    if ext in (".png", ".jpg"):
        st = strips.new_image(name="c%d" % i, filepath=path, channel=vch, frame_start=frame, fit_method="FILL")
        n = n or FPS * 2
        st.frame_final_duration = n
    else:
        st = strips.new_movie(name="c%d" % i, filepath=path, channel=vch, frame_start=frame, fit_method="FILL")
        src_fps = getattr(st, "fps", FPS) or FPS
        if abs(src_fps - FPS) > 0.01:                      # 60fps 원본 → 30fps: 재생 속도 키로 길이를 맞춤
            want = int(round(st.frame_final_duration * FPS / src_fps))
            st.retiming_keys.add(timeline_frame=frame)
            st.retiming_keys.add(timeline_frame=st.frame_final_end)
            max(st.retiming_keys, key=lambda k: k.timeline_frame).timeline_frame = frame + want
        if off:
            st.frame_offset_start = off
            st.frame_start = frame - off
        n = min(n or st.frame_final_duration, st.frame_final_duration)
        st.frame_final_duration = n
        try:
            au = strips.new_sound(name="a%d" % i, filepath=path, channel=ach, frame_start=frame)
            if off:
                au.frame_offset_start = off
                au.frame_start = frame - off
            au.frame_final_duration = min(n, au.frame_final_duration)
        except Exception as e:
            print("no audio in", path, e)
    if xf:
        st.blend_type = "ALPHA_OVER"
        st.blend_alpha = 0.0; st.keyframe_insert("blend_alpha", frame=frame)
        st.blend_alpha = 1.0; st.keyframe_insert("blend_alpha", frame=frame + xf)
        if au is not None:
            au.volume = 0.0; au.keyframe_insert("volume", frame=frame)
            au.volume = 1.0; au.keyframe_insert("volume", frame=frame + xf)
        if prev_au is not None:
            prev_au.volume = 1.0; prev_au.keyframe_insert("volume", frame=frame)
            prev_au.volume = 0.0; prev_au.keyframe_insert("volume", frame=frame + xf)
    prev_au = au
    lines.append("%d %d %s" % (round((frame - 1) * 1000.0 / FPS), round(n * 1000.0 / FPS), os.path.basename(path)))
    frame += n

sc.frame_start, sc.frame_end = 1, frame - 1
r = sc.render
if hasattr(r.image_settings, "media_type"):
    r.image_settings.media_type = "VIDEO"
r.image_settings.file_format = "FFMPEG"
r.ffmpeg.format = "MPEG4"
r.ffmpeg.codec = "H264"
r.ffmpeg.constant_rate_factor = "MEDIUM"
r.ffmpeg.ffmpeg_preset = "GOOD"
r.ffmpeg.gopsize = 15                     # API 19 는 탐색이 앞 키프레임으로 감: 컷 시작(15의 배수 프레임)마다 키프레임
r.ffmpeg.use_max_b_frames = True
r.ffmpeg.max_b_frames = 0
r.ffmpeg.audio_codec = "AAC"
r.ffmpeg.audio_bitrate = 128
r.ffmpeg.audio_channels = "STEREO"
try:
    r.ffmpeg.audio_mixrate = 44100
except Exception as e:
    print("mixrate", e)
r.filepath = out
r.use_file_extension = False
bpy.ops.render.render(animation=True)
with open(os.path.splitext(out)[0] + "_timings.txt", "w") as f:
    f.write("\n".join(lines) + "\n")
print("DONE", out, frame - 1, "frames")
