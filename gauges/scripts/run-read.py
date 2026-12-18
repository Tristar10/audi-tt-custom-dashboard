#!/usr/bin/env python3
"""Summarise a saved run folder (sh tt.sh save) from the tele53 tests.

usage: run-read.py RUNDIR

Reads what is there and skips the rest:
  tt-tele-rxlog.txt  receive trace: per 5 s window, frames, gaps and delivery delay per board; drawn
                     frames with HMI queue wait, job time and rpm age; the stock HMI queue samples
                     (most frequent event names)
  tt-diag.txt        audio-channel test (nvaudio_play per channel) and layer test (dmdt gd, dmminimal)
  tt-dash.log(.1)     shift sound, quiet-start sound, HMI rest pause and rxlog lines
"""
import os
import re
import sys
from collections import Counter


def pct(v, p):
    if not v:
        return "-"
    v = sorted(v)
    return str(v[min(len(v) - 1, int(len(v) * p / 100.0))])


def rxlog(path):
    text = open(path, encoding="utf-8", errors="replace").read()
    rx, _, rest = text.partition("== drawn frames")
    drawn, _, hmi = rest.partition("== stock HMI queue samples")
    lines = rx.splitlines()
    print("== receive trace:", lines[0] if lines else "(empty)")
    frames = []
    for ln in lines[2:]:
        f = ln.split()
        if len(f) == 7 and f[1] in ("OH", "PT"):
            frames.append((int(f[0]), f[1], int(f[3]), None if f[5] == "-" else int(f[5]), f[6]))
    jobs = []
    for ln in drawn.splitlines()[1:]:
        f = ln.split()
        if len(f) == 4 and f[0].lstrip("-").isdigit():
            jobs.append(tuple(int(x) for x in f))
    end = max([x[0] for x in frames] + [x[0] for x in jobs] + [0])
    print("window   board frames gap p50/p95/max  delay p95/max | drawn fps queue p50/p95/max  job p50  rpm age p50/p95  rpm")
    for w in range(0, end + 1, 5000):
        cells = []
        rpms = []
        for b in ("PT", "OH"):
            fr = [x for x in frames if x[1] == b and w <= x[0] < w + 5000]
            gaps = [x[2] for x in fr if x[2] >= 0]
            dels = [x[3] for x in fr if x[3] is not None]  # tele54: "-" = the board sent no ch 60
            rpms += [int(x[4]) for x in fr if x[4] != "-"]
            if fr:
                cells.append("%s %3d %s/%s/%s %s/%s" % (b, len(fr), pct(gaps, 50), pct(gaps, 95), max(gaps or [0]),
                                                       pct(dels, 95), max(dels or ["-"])))
        jb = [x for x in jobs if w <= x[0] < w + 5000]
        q = [x[1] for x in jb]
        rpm_txt = "%d-%d" % (min(rpms), max(rpms)) if rpms else "-"
        print("%3d-%-3d s  %-42s | %4.1f  %s/%s/%s  %s  %s/%s  %s" % (
            w // 1000, w // 1000 + 5, "  ".join(cells) or "-", len(jb) / 5.0, pct(q, 50), pct(q, 95), max(q or [0]),
            pct([x[2] for x in jb], 50), pct([x[3] for x in jb if x[3] >= 0], 50),
            pct([x[3] for x in jb if x[3] >= 0], 95), rpm_txt))
    samples = re.split(r"(?m)^-- ", hmi)
    names = Counter()
    nq = 0
    for s in samples:
        if s.startswith("queue at"):
            nq += 1
            for ln in s.splitlines()[1:]:
                for m in re.findall(r"[A-Za-z_][\w$]*(?:\.[\w$]+){2,}", ln):
                    names[m.split(".")[-1]] += 1
        elif s.startswith("dispatcher statistics"):
            print("-- dispatcher statistics (first 15 lines)")
            print("\n".join(s.splitlines()[1:16]))
    print("-- %d HMI queue samples; most frequent names waiting:" % nq)
    for k, v in names.most_common(15):
        print("   %5d  %s" % (v, k))


def diag(path):
    text = open(path, encoding="utf-8", errors="replace").read()
    blocks = re.split(r"(?m)^== (held|free) (\S+)\n", text)
    if len(blocks) > 1:
        print("== audio-channel test (what nvaudio_play said per channel)")
        for i in range(1, len(blocks) - 2, 3):
            body = blocks[i + 2]
            key = []
            for pat in ("open failed", "Device open succeeded", "set_pcm_info failed", "write failed",
                        "Played out \\d+ bytes", "sample rate = \\d+", "path = \\S+", "Wav header check error",
                        "File read open failed"):
                m = re.search(pat, body)
                if m:
                    key.append(m.group(0))
            print("   %-5s %-6s %s" % (blocks[i], blocks[i + 1], "; ".join(key) or body.strip()[:80]))
    if "displaymanager knows" in text:
        print("== layer test (dmdt gd, then dmminimal's own output)")
        i = text.rfind("displaymanager knows")
        print(text[i:i + 1500])


def rgd(paths):
    keys = ("tele shift sound", "tele sound", "tele hmi sleep", "tele rxlog", "tele hmi job", "tele hmi: post")
    print("== head-unit log lines")
    for p in paths:
        for ln in open(p, encoding="utf-8", errors="replace"):
            if any(k in ln for k in keys):
                print("  ", ln.rstrip()[:220])


def main(d):
    p = lambda n: os.path.join(d, n)
    if os.path.exists(p("tt-tele-rxlog.txt")):
        rxlog(p("tt-tele-rxlog.txt"))
    if os.path.exists(p("tt-diag.txt")):
        diag(p("tt-diag.txt"))
    logs = [p(n) for n in ("tt-dash.log.1", "tt-dash.log") if os.path.exists(p(n))]
    if logs:
        rgd(logs)


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    main(sys.argv[1])
