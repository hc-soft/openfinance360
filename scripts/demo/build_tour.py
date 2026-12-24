#!/usr/bin/env python3
"""Assemble the chapters of record_tour.js: caption strip under the page, chapter marks, one MP4.

    python3 scripts/demo/build_tour.py TOUR_DIR OUTPUT.mp4 [en]
"""
import json
import subprocess
import sys
from pathlib import Path

src, out = Path(sys.argv[1]), sys.argv[2]
TITLES = {"1": "Tableau de bord", "2": "Tableaux personnalisés", "3": "PEA, cours et DCA", "4": "Compte courant et budget",
          "5": "Immobilier et prêts", "6": "Projections", "7": "Vue détaillée et réglages"}
if sys.argv[3:] == ["en"]:
    TITLES = dict(zip(TITLES, ("Dashboard", "Custom dashboards", "PEA, prices and DCA", "Current account and budget", "Real estate and loans", "Projections", "Detailed view and settings")))
W, PAGE, H = 1600, 806, 900
chapters = [c for c in TITLES if (src / f"{c}.mp4").exists()]


def ts(s):
    return f"{int(s // 3600)}:{int(s % 3600 // 60):02}:{s % 60:05.2f}"


def text(s):
    return s.replace("{", "(").replace("}", ")")


def length(f):
    return float(subprocess.check_output(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", str(f)]))


lines, meta, start = [], [";FFMETADATA1", "title=OpenFinance360"], 0.0
for c in chapters:
    caps, dur = json.loads((src / f"{c}.json").read_text())["captions"], length(src / f"{c}.mp4")
    for i, k in enumerate(caps):
        a = 0 if i == 0 else k["t"]
        b = caps[i + 1]["t"] if i + 1 < len(caps) else dur
        for style, value in (("Title", k["title"]), ("Sub", k.get("sub") or "")):
            lines.append(f"Dialogue: 0,{ts(start + a)},{ts(start + b)},{style},,0,0,0,,{text(value)}")
        lines.append(f"Dialogue: 0,{ts(start + a)},{ts(start + b)},Part,,0,0,0,,{TITLES[c]}  {c}/{len(TITLES)}")
    meta += ["[CHAPTER]", "TIMEBASE=1/1000", f"START={int(start * 1000)}", f"END={int((start + dur) * 1000)}", f"title={TITLES[c]}"]
    print(f"{int(start // 60)}:{int(start % 60):02} {TITLES[c]}")
    start += dur
print(f"total {start:.0f} s")
style = "Style: {},Inter,{},{},&H0,&H0,&H0,{},0,0,0,100,100,0,0,1,0,0,{},40,40,{},1"
(src / "captions.ass").write_text("\n".join([
    "[Script Info]", "ScriptType: v4.00+", f"PlayResX: {W}", f"PlayResY: {H}", "WrapStyle: 2", "", "[V4+ Styles]",
    "Format: Name,Fontname,Fontsize,PrimaryColour,SecondaryColour,OutlineColour,BackColour,Bold,Italic,Underline,StrikeOut,ScaleX,ScaleY,Spacing,Angle,BorderStyle,Outline,Shadow,Alignment,MarginL,MarginR,MarginV,Encoding",
    style.format("Title", 32, "&H00FFFFFF", -1, 1, 48), style.format("Sub", 25, "&H00E8D8C8", 0, 1, 14), style.format("Part", 19, "&H00C8A890", 0, 3, 56),
    "", "[Events]", "Format: Layer,Start,End,Style,Name,MarginL,MarginR,MarginV,Effect,Text", *lines]), encoding="utf-8")
(src / "chapters.txt").write_text("\n".join(meta), encoding="utf-8")
(src / "list.txt").write_text("".join(f"file '{c}.mp4'\n" for c in chapters))
subprocess.run(["ffmpeg", "-v", "error", "-stats", "-y", "-f", "concat", "-i", "list.txt", "-i", "chapters.txt", "-map", "0:v", "-map_metadata", "1",
                "-vf", f"pad={W}:{H}:0:0:color=0x0B2545,ass=captions.ass", "-c:v", "libx264", "-preset", "medium", "-crf", "21", "-pix_fmt", "yuv420p",
                "-movflags", "+faststart", str(Path(out).resolve())], cwd=src, check=True)
