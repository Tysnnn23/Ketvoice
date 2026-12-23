"""Table of one or several scored runs side by side. Usage: report.py name=bench_out [name=bench_out …] [--knows none,lyrics] [--worst 20]"""
import json
import sys
from collections import Counter
from pathlib import Path
import numpy as np

args = sys.argv[1:]
worst = int(args[args.index("--worst") + 1]) if "--worst" in args else 0
wanted = args[args.index("--knows") + 1].split(",") if "--knows" in args else None
runs = [a.split("=", 1) for a in args if "=" in a]


def longest(rows):
    best, run, last = 0, 0, None
    for r in rows:
        k = (r["list"], r["kind"])
        run = run + 1 if k == last else 1
        last, best = k, max(best, run)
    return best


def table(rows):
    m = [r for r in rows if r["mixes"]]
    blend = [r for r in m if r["kind"] == "Beatmatch" and "phaseMedian" in r]
    get = lambda k, rs=m: np.array([r[k] for r in rs if k in r], float)
    share = lambda v: 100 * float(np.mean(v)) if len(v) else float("nan")
    q = lambda v, p: float(np.percentile(v, p)) if len(v) else float("nan")
    mean = lambda v: float(np.mean(v)) if len(v) else float("nan")
    ratio = np.array([r[k] for r in rows for k in ("tempoRatioOut", "tempoRatioIn") if k in r])
    octave = np.array([min(abs(x / f - 1) for f in (.5, 2)) < .04 for x in ratio]); right = np.abs(ratio - 1) < .02
    out = {
        "pairs": len(rows), "in time (blends), %": share([r["kind"] == "Beatmatch" for r in rows]),
        "beat error, median of pairs, ms": q(get("phaseMedian", blend), 50), "beat error, p90 of pairs, ms": q(get("phaseMedian", blend), 90),
        "blends over 40 ms off, %": share(get("phaseMedian", blend) > 40), "blends on the same first beat, %": share(get("downShare", blend) > .5),
        "seconds heard off the beat, mean": mean(get("offbeatSec")), "tempo at an octave, % of readings": share(octave), "tempo wrong otherwise, %": share(~right & ~octave),
        "two voices at once, mean s": mean(get("voiceClashSec")), "two voices over 1 s, % of pairs": share(get("voiceClashSec") > 1), "over 3 s, %": share(get("voiceClashSec") > 3),
        "outgoing line cut, %": share(get("cutOut")), "incoming line cut, %": share(get("cutIn")),
        "outgoing words never heard, mean s": mean(get("lostWords")), "over 1 s, % of pairs": share(get("lostWords") > 1), "incoming words skipped, mean s": mean(get("skippedWords")),
        "outgoing music lost, median s": q(get("lostOut"), 50), "p90 s": q(get("lostOut"), 90), "lost > 10 s, %": share(get("lostOut") > 10), "lost > 20 s, %": share(get("lostOut") > 20), "lost > 30 s, %": share(get("lostOut") > 30),
        "incoming music skipped, median s ": q(get("lostIn"), 50), "skipped > 10 s, %": share(get("lostIn") > 10), "skipped > 20 s, %": share(get("lostIn") > 20),
        "both heard, median s": q(get("bothSec"), 50),
        "dip, median LU": q(get("dipLu"), 50), "dip, p90 LU": q(get("dipLu"), 90), "bulge, p90 LU": q(get("bulgeLu"), 90), "mix's own dip, p90 LU": q(get("mixDipLu"), 90),
        "near silence, mean s": mean(get("holeSec")), "near silence over 1 s, %": share(get("holeSec") > 1),
        "both basses, mean s": mean(get("bassClashSec")), "both basses, p90 s": q(get("bassClashSec"), 90), "pairs with a click, %": share(get("clicks") > 0),
        "highs gone, mean s": mean(get("dullSec")), "lows gone, mean s": mean(get("thinSec")),
        "keys clash over 6 s, %": share(get("keyClashSec") > 6), "longest run of one kind": longest(rows),
        "no mix or only a trim, %": share([not r["mixes"] or (r["kind"] == "Trim" and not r.get("under")) for r in rows]),
        "cost, mean": mean(get("cost")), "cost, p90": q(get("cost"), 90)}
    for k, v in sorted(Counter(r["kind"] + ("/bridge" if r["bridge"] else "/loop" if r["loop"] else "/cut" if r["cut"] else "/under" if r.get("under") else "") for r in rows).items()):
        out["kind " + k + ", %"] = 100 * v / len(rows)
    return out


data = {n: [r for f in p.split(",") for r in map(json.loads, open(Path(f) / "scores.jsonl")) if r.get("shortest", 99) >= 60] for n, p in runs}
for knows in ("none", "lyrics", "stems"):
    if wanted and knows not in wanted:
        continue
    cols = {n: table([r for r in rows if r["knows"] == knows]) for n, rows in data.items() if any(r["knows"] == knows for r in rows)}
    if not cols:
        continue
    print(f"\n== voices known from: {knows}\n{'':44}" + "".join(f"{n:>12}" for n in cols))
    for k in dict.fromkeys(k for c in cols.values() for k in c):
        print(f"{k:44}" + "".join(f"{c.get(k, 0):12.2f}" if k in c or k.startswith('kind') else f"{'':12}" for c in cols.values()))
    if worst:
        n, rows = list(data.items())[-1]
        for r in sorted((r for r in rows if r["knows"] == knows and r["mixes"]), key=lambda r: -r["cost"])[:worst]:
            print(" ".join(f"{k}={r[k]:.1f}" if isinstance(r.get(k), float) else f"{k}={r.get(k)}" for k in
                           ("cost", "list", "index", "out", "into", "kind", "reason", "overlapMs", "bothSec", "phaseMedian", "offbeatSec", "voiceClashSec", "cutOut", "cutIn", "lostWords", "lostOut", "lostIn", "dipLu", "bulgeLu", "holeSec", "bassClashSec", "keyClashSec", "dullSec", "thinSec", "clicks")))
