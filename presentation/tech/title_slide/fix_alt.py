"""그림 대체 텍스트가 내 PC 파일 경로로 들어간 것을 그림 이름으로 바꿈 (사용자 이름이 저장소에 안 들어가게).
usage: python fix_alt.py <in.pptx> <out.pptx>"""
import re
import sys

from pptx import Presentation

prs = Presentation(sys.argv[1])
n = 0
for s in prs.slides:
    for sh in s.shapes:
        nv = sh._element.find(".//{http://schemas.openxmlformats.org/presentationml/2006/main}cNvPr")
        if nv is None:
            continue
        d = nv.get("descr", "")
        if re.search(r"[A-Za-z]:[\\/]|AppData|Users", d):
            nv.set("descr", sh.name)
            n += 1
prs.save(sys.argv[2])
print("fixed", n)
