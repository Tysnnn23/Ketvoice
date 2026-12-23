"""The reference for beats and first beats, independent of Ketmix: Beat This! final0 (CPJKU, MIT) over each whole title, its peaks
placed between frames by a parabola. Usage: reference_beats.py corpus_folder final0.ckpt [threads]"""
import json
import sys
import time
from pathlib import Path
import numpy as np
import soundfile as sf
import torch
from beat_this.inference import Audio2Frames


def peaks(x):
    keep = [i for i in range(1, len(x) - 1) if x[i] > 0 and x[i] >= x[max(0, i - 3):i + 4].max()]
    out = []
    for i in keep:
        l, t, r = (-np.log1p(np.exp(-np.float64(v))) for v in (x[i - 1], x[i], x[i + 1]))
        c = l - 2 * t + r
        at = i + (float(np.clip(.5 * (l - r) / c, -.5, .5)) if c < 0 else 0.0)
        if out and at - out[-1] <= 1.01:
            out[-1] = (out[-1] + at) / 2
        else:
            out.append(at)
    return np.array(out) / 50.0


def main():
    folder = Path(sys.argv[1])
    torch.set_num_threads(int(sys.argv[3]) if len(sys.argv) > 3 else 2)
    model = Audio2Frames(sys.argv[2], "cpu")
    (folder / "beats").mkdir(exist_ok=True)
    spec = json.load(open(folder / "corpus.json"))
    tuning = {i for l in spec["lists"] if l["split"] == "tune" for i in l["songs"]}
    songs = sorted(spec["songs"], key=lambda s: s["id"] not in tuning)  # the tuning half first
    started = time.time()
    for k, s in enumerate(songs):
        target = folder / "beats" / f"{s['id']}.npz"
        if target.exists():
            continue
        x, rate = sf.read(folder / s["mix"], dtype="float32")
        with torch.inference_mode():
            beat, down = model(x.mean(axis=1), rate)
        beat, down = beat.float().numpy(), down.float().numpy()
        b, d = peaks(beat), peaks(down)
        d = np.array(sorted({float(b[np.abs(b - v).argmin()]) for v in d})) if len(b) else d
        np.savez(target, beats=b, downbeats=d)
        print(k, s["name"], len(b), len(d), "%.0f s" % (time.time() - started), flush=True)


main()
