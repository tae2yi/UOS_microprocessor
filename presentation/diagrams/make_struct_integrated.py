"""통합 구조 다이어그램 (기능 + 스레드). usage: python make_struct_v3.py <out.svg>"""
import sys, pathlib

INK, INK2 = "#1F2430", "#5B6270"
BLUE, ORANGE, PURPLE, GREEN, DARK = "#2C6CB0", "#B4581C", "#6D4BB0", "#2A8C6A", "#1F2A3C"
s = []
a = s.append


def card(x, y, w, h, t1, t2=None, fill="#FFFFFF", stroke="#C8CCD3", sw=2, mono2=True, right=None, t1size=18):
    a(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="12" fill="{fill}" stroke="{stroke}" stroke-width="{sw}"/>')
    if t2 is None:
        a(f'<text x="{x+w/2}" y="{y+h/2+6}" text-anchor="middle" style="font-size:{t1size}px; font-weight:700">{t1}</text>')
        return
    a(f'<text x="{x+16}" y="{y+25}" style="font-size:{t1size}px; font-weight:700">{t1}</text>')
    fam = "Consolas, 'Noto Sans KR', monospace" if mono2 else "'Noto Sans KR', sans-serif"
    a(f'<text x="{x+16}" y="{y+46}" style="font-size:13.5px; fill:{INK2}; font-family:{fam}">{t2}</text>')
    if right:
        a(f'<text x="{x+w-14}" y="{y+25}" text-anchor="end" style="font-size:13.5px; fill:{INK2}">{right}</text>')


def line(d, col, w=2.5, marker=None, dash=None):
    m = f' marker-end="url(#{marker})"' if marker else ""
    da = f' stroke-dasharray="{dash}"' if dash else ""
    a(f'<path d="{d}" fill="none" stroke="{col}" stroke-width="{w}"{da}{m}/>')


def label(x, y, t, col=INK2, anchor="start", size=13.5, bold=True):
    a(f'<text x="{x}" y="{y}" text-anchor="{anchor}" style="font-size:{size}px; font-weight:{700 if bold else 400}; fill:{col}">{t}</text>')


def queue_icon(x, y, cells, fill, stroke):
    a(f'<rect x="{x}" y="{y}" width="{14 + cells*17}" height="36" rx="7" fill="#FFFFFF" stroke="{DARK}" stroke-width="2"/>')
    for i in range(cells):
        a(f'<rect x="{x+7+i*17}" y="{y+6}" width="13" height="24" rx="3" fill="{fill}" stroke="{stroke}" stroke-width="1.2"/>')


W, H = 1600, 900
# ---------------- board ----------------
a(f'<rect x="20" y="20" width="1560" height="640" rx="22" fill="#F6F3EC" stroke="#D9D0BE" stroke-width="2"/>')
a(f'<text x="44" y="62" style="font-size:26px; font-weight:800">보드 (도둑) · Android 앱</text>')
label(44, 96, "입력 스레드", BLUE, size=16)
label(700, 90, "출력 쪽 스레드", ORANGE, size=16)
label(1230, 98, "장치", INK2, size=16)

# inputs (col A)
ins = [("다이얼", "DialThread", "20ms"), ("조도 센서", "CdsThread", "50ms"), ("온습도 센서", "ClimateThread", "500ms"),
       ("버튼 5개", "ButtonThread", "인터럽트"), ("터치 · 닉네임", "UI 스레드", "")]
ys = [108, 180, 252, 324, 396]
for (n, t, p), y in zip(ins, ys):
    card(44, y, 240, 62, n, t, fill="#F2F7FC", stroke="#9DBBDD", mono2=(t != "UI 스레드"), right=p or None)
# converge into event queue
for i, y in enumerate(ys):
    cy = y + 31
    ty = 271 + i * 6
    line(f"M284,{cy} C302,{cy} 296,{ty} 310,{ty}", BLUE)
queue_icon(312, 265, 4, "#DCE8F5", BLUE)   # x 312..394
label(353, 254, "이벤트 큐", INK, "middle", 15)
line("M394,283 L404,283", BLUE, 3, "mb")

# engine
a(f'<rect x="410" y="178" width="200" height="210" rx="20" fill="{DARK}"/>')
a(f'<text x="510" y="262" text-anchor="middle" style="font-size:24px; font-weight:800; fill:#E9C46A; font-family:Consolas, monospace">EngineThread</text>')
a(f'<text x="510" y="292" text-anchor="middle" style="font-size:15.5px; fill:#C9CED8">게임 규칙 · 25ms TICK</text>')
a(f'<rect x="430" y="316" width="160" height="40" rx="11" fill="#E9C46A"/>')
a(f'<text x="510" y="342" text-anchor="middle" style="font-size:17px; font-weight:800; fill:{DARK}">판단은 여기서만</text>')

# col D: render / sound / output
card(700, 100, 190, 56, "렌더 스레드", "OpenGL · 30fps", fill="#F7F7F8", stroke=DARK, mono2=False)
card(700, 170, 190, 56, "소리 스레드", "AudioThread", fill="#F7F7F8", stroke="#8A8F98")
card(700, 255, 190, 56, "출력 스레드", "OutputThread", fill="#FFF6EC", stroke=ORANGE, sw=2.5)
# engine -> render (snapshot, dashed)
line("M580,178 C580,128 640,128 694,128", DARK, 2.5, "md", "7 5")
label(632, 120, "스냅샷", DARK, "middle")
# engine -> sound
line("M610,206 C650,206 656,198 694,198", "#8A8F98", 2.5, "mg")
label(652, 226, "소리 명령", INK2, "middle")
# engine -> output queue -> OutputThread
line("M610,283 L620,283", ORANGE, 3)
queue_icon(620, 265, 3, "#FBE3CF", ORANGE)   # x 620..685
label(652, 256, "출력 큐", INK, "middle", 14)
line("M685,283 L694,283", ORANGE, 3, "mo")

# OutputThread tree bus
line("M890,283 L922,283 L922,493", ORANGE, 2.5)
line("M922,283 L1224,283", ORANGE, 2.5, "mo")       # direct devices
line("M922,353 L954,353", ORANGE, 2.5, "mo")
line("M922,423 L954,423", ORANGE, 2.5, "mo")
line("M922,493 L954,493", ORANGE, 2.5, "mo")
card(960, 325, 190, 56, "LCD 쓰기", "LcdWorker", fill="#FFF6EC", stroke="#E2B48E")
card(960, 395, 190, 56, "스텝 쓰기", "StepWorker", fill="#FFF6EC", stroke="#E2B48E")
card(960, 465, 190, 56, "기록 보내기", "RecordSync", fill="#EAF6F0", stroke=GREEN, sw=2.5)
line("M1150,353 L1224,353", ORANGE, 2.5, "mo")
line("M1150,423 L1224,423", ORANGE, 2.5, "mo")
# render / sound -> devices
line("M890,128 L1224,128", DARK, 2.5, "md")
line("M890,198 L1224,198", "#8A8F98", 2.5, "mg")

# devices (col F)
dev = [(108, "화면 (LCD)"), (178, "스피커"), (263, "진동 · LED · FND"), (333, "Text LCD"), (403, "스텝 모터")]
for y, n in dev:
    hl = n.startswith("진동")
    card(1230, y, 210, 40, n, fill="#FFF6EC" if hl else "#FFFFFF", stroke=ORANGE if hl else "#C8CCD3", sw=2.5 if hl else 2, t1size=17)

# network threads (bottom band)
label(396, 606, "네트워크", PURPLE, "end", size=16)
label(396, 628, "스레드", PURPLE, "end", size=16)
card(410, 584, 200, 56, "상태 보내기", "NetPushThread · 200ms", fill="#F5F1FB", stroke=PURPLE)
card(650, 584, 200, 56, "웹서버 :8080", "NetThread", fill="#F5F1FB", stroke=PURPLE)

# return bus into the event queue (server response + phone command)
line("M960,510 L330,510 L330,305", BLUE, 2.5, "mb")
line("M750,584 L750,513", BLUE, 2.5)
a(f'<circle cx="750" cy="510" r="4.5" fill="{BLUE}"/>')
label(762, 556, "폰 명령", BLUE)
label(940, 532, "서버 응답", BLUE, "end")
# snapshot -> NetPush (dashed, bridged over the bus)
a('<path d="M510,388 L510,578" fill="none" stroke="#F6F3EC" stroke-width="10"/>')
line("M510,388 L510,578", DARK, 2.5, "md", "7 5")
label(518, 470, "스냅샷", DARK)

# ---------------- outside ----------------
card(410, 716, 440, 76, "폰 브라우저 (관제사)", fill="#F3EFFA", stroke=PURPLE, sw=2.5, t1size=20)
label(630, 812, "같은 와이파이 (LAN)", PURPLE, "middle", 14)
line("M510,640 L510,710", PURPLE, 3, "mp")
label(518, 684, "상태 (SSE)", PURPLE)
line("M750,712 L750,646", PURPLE, 3, "mp")
line("M760,646 L760,710", PURPLE, 3, "mp")
label(772, 684, "명령 · 화면 파일", PURPLE)

card(940, 716, 230, 76, "기록 서버", fill="#EAF6F0", stroke=GREEN, sw=2.5, t1size=20)
label(1055, 812, "Oracle Cloud · 리더보드", GREEN, "middle", 14)
line("M1050,521 L1050,710", GREEN, 3, "mgr")
line("M1062,712 L1062,527", GREEN, 3, "mgr")
label(1074, 600, "인터넷", GREEN)
label(1074, 620, "HTTP + 서명", GREEN, bold=False)

card(1250, 716, 230, 76, "관람객 브라우저", fill="#FFFFFF", stroke=GREEN, sw=2, t1size=20)
a(f'<rect x="1250" y="716" width="230" height="76" rx="12" fill="none" stroke="#FFFFFF" stroke-width="2.5" stroke-dasharray="0"/>')
a(f'<rect x="1250" y="716" width="230" height="76" rx="12" fill="none" stroke="{GREEN}" stroke-width="2" stroke-dasharray="8 6"/>')
line("M1248,754 L1176,754", GREEN, 3, "mgr")
label(1212, 744, "HTTPS", GREEN, "middle")

# rule + footnote (bottom-left)
a(f'<text x="44" y="736" style="font-size:18px; font-weight:800">스레드끼리는 큐로만 대화</text>')
a(f'<text x="44" y="762" style="font-size:15px; fill:{INK2}">수업의 Handler 방식</text>')
a(f'<text x="44" y="788" style="font-size:15px; fill:{INK2}">상태를 바꾸는 건 엔진 하나</text>')
line("M44,862 L84,862", BLUE, 2.5)
label(92, 867, "큐로 메시지 보내기", INK2, bold=False)
line("M250,862 L290,862", DARK, 2.5, None, "7 5")
label(298, 867, "스냅샷 읽기 (복사본)", INK2, bold=False)
label(480, 867, "그 밖: VibTuneThread (진동 설정 파일 다시 읽기), 이미지 디코드 스레드", INK2, bold=False)

defs = f'''<defs>
<style>text {{ font-family: 'Noto Sans KR', 'Malgun Gothic', sans-serif; fill: {INK}; }}</style>
''' + "".join(
    f'<marker id="{i}" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto"><path d="M0,0 L10,5 L0,10 z" fill="{c}"/></marker>\n'
    for i, c in [("mb", BLUE), ("mo", ORANGE), ("md", DARK), ("mg", "#8A8F98"), ("mp", PURPLE), ("mgr", GREEN)]) + "</defs>"
svg = f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" viewBox="0 0 {W} {H}">\n{defs}\n<rect width="{W}" height="{H}" fill="#FFFFFF"/>\n' + "\n".join(s) + "\n</svg>\n"
pathlib.Path(sys.argv[1]).write_text(svg, encoding="utf-8")
print("ok")
