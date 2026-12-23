"""Prepares MUSDB18 (https://zenodo.org/records/1117372, educational use: measure with it, never redistribute it nor anything
made from it) for KetmixCorpusBenchTest: decodes each mix and its vocal stem, notes where the voice really sings, and fixes the
listenings (tuning half and held-out half, one title never in both; a mixed order and an order by genre).
Usage: prepare.py musdb18_folder out_folder tracklist.csv"""
import csv
import json
import random
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import numpy as np
import soundfile as sf

FAMILY = {"Pop": "pop-rock", "Pop/Rock": "pop-rock", "Rock": "pop-rock", "Heavy Metal": "metal", "Electronic": "beats", "Rap": "beats",
          "Reggae": "beats", "Singer/Songwriter": "songs", "Country": "songs", "Jazz": "songs"}


def passages(path):
    """The sung passages (ms) of a vocal stem, by the rules the app applies to a separated voice (VoiceActivity)."""
    x, rate = sf.read(path, dtype="float32")
    x = x.mean(axis=1)
    hop = rate // 50
    n = len(x) // hop
    if n == 0:
        return []
    level = 10 * np.log10((x[:n * hop].reshape(n, hop) ** 2).mean(axis=1) + 1e-12)
    loud = np.percentile(level[level > -60], 90) if (level > -60).any() else 0
    on = level > max(loud - 26, -55)
    runs, start = [], None
    for i, v in enumerate(np.append(on, False)):
        if v and start is None:
            start = i
        elif not v and start is not None:
            runs.append([start, i]); start = None
    joined = []
    for r in runs:  # rests under 0.9 s belong to the passage
        if joined and r[0] - joined[-1][1] <= 45:
            joined[-1][1] = r[1]
        else:
            joined.append(r)
    return [[int(a * 20), int(b * 20)] for a, b in joined if b - a >= 22]


def one(job):
    source, out, sid = job
    mix, vocals = out / "wav" / f"{sid}.wav", out / "wav" / f"{sid}.v.wav"
    if not vocals.exists():
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", str(source), "-map", "0:0", "-c:a", "pcm_s16le", str(mix),
                        "-map", "0:4", "-c:a", "pcm_s16le", str(vocals)], check=True)
    return passages(vocals)


def main():
    source, out, tracks = Path(sys.argv[1]), Path(sys.argv[2]), sys.argv[3]
    (out / "wav").mkdir(parents=True, exist_ok=True)
    genre = {r["Track Name"].strip().lower(): r["Genre"] for r in csv.DictReader(open(tracks, encoding="utf-8"))}
    files = sorted(source.rglob("*.stem.mp4"))
    names = [f.name[:-len(".stem.mp4")] for f in files]
    ids = [f"t{i:03d}" for i in range(len(files))]
    with ThreadPoolExecutor(3) as pool:
        sung = list(pool.map(one, [(f, out, i) for f, i in zip(files, ids)]))
    family = [FAMILY.get(genre.get(n.lower(), ""), "pop-rock") for n in names]
    unknown = [n for n in names if n.lower() not in genre]
    print(len(files), "titles; without a genre:", unknown)
    songs = [dict(id=i, name=n, family=f, mix=f"wav/{i}.wav", vocals=f"wav/{i}.v.wav", sung=s) for i, n, f, s in zip(ids, names, family, sung)]
    # Halves by artist, family by family, so that no artist (often the same producer and tempo) is in both.
    r = random.Random(2026)
    halves = {"tune": [], "held": []}
    for fam in sorted(set(family)):
        artists = sorted({s["name"].split(" - ")[0] for s in songs if s["family"] == fam})
        r.shuffle(artists)
        for a in artists:
            mine = [s for s in songs if s["family"] == fam and s["name"].split(" - ")[0] == a and not any(s in h for h in halves.values())]
            count = {k: sum(s["family"] == fam for s in h) for k, h in halves.items()}
            halves[min(count, key=lambda k: (count[k], len(halves[k])))] += mine
    lists = []
    for half, chosen in halves.items():
        order = list(chosen); r.shuffle(order)
        for k in range(0, len(order), 15):
            lists.append(dict(name=f"{half}-mixed{k // 15}", style="mixed", split=half, songs=[s["id"] for s in order[k:k + 16]]))
        for fam in sorted(set(family)):
            same = [s for s in chosen if s["family"] == fam]; r.shuffle(same)
            for k in range(0, len(same), 15):
                part = same[k:k + 16]
                if len(part) > 1:
                    lists.append(dict(name=f"{half}-{fam}{k // 15}", style="genre", split=half, songs=[s["id"] for s in part]))
    json.dump(dict(songs=songs, lists=lists), open(out / "corpus.json", "w"), ensure_ascii=False, indent=1)
    for half, chosen in halves.items():
        print(half, len(chosen), "titles,", sum(len(l["songs"]) - 1 for l in lists if l["split"] == half), "pairs")


main()
