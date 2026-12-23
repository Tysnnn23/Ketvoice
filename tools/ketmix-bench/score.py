"""Scores the transitions KetmixCorpusBenchTest rendered, without any of Ketmix's own analysis: beats and first beats from
reference_beats.py, voices from the real vocal stems, loudness, bass, clicks, spectrum and keys from the sound itself.
Usage: score.py corpus_folder bench_out [workers]   ->  bench_out/scores.jsonl (one line per pair)"""
import json
import sys
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path
import numpy as np
import soundfile as sf
from scipy.signal import butter, sosfilt, stft

FOLDER, OUT = Path(sys.argv[1]), Path(sys.argv[2])
SONGS = {s["id"]: s for s in json.load(open(FOLDER / "corpus.json"))["songs"]}
HOP = .02


def db(power):
    return 10 * np.log10(power + 1e-12)


def frames(x, rate, hop=HOP):
    n = int(rate * hop)
    k = len(x) // n
    return (x[:k * n].astype(np.float64) ** 2).reshape(k, n, *x.shape[1:]).reshape(k, -1).mean(axis=1)


def smooth(p, seconds, hop=HOP):
    n = max(1, int(round(seconds / hop)))
    c = np.cumsum(np.insert(p, 0, 0.0))
    i = np.arange(len(p))
    a, b = np.maximum(0, i - n // 2), np.minimum(len(p), i + (n + 1) // 2)
    return (c[b] - c[a]) / np.maximum(1, b - a)


def k_weight(x, rate):
    """BS.1770 pre-filter (shelf, then high-pass), bilinear at the rate."""
    from math import pi, tan, sqrt
    k, q = tan(pi * 1681.974450955533 / rate), .7071752369554196
    vh = 10 ** (3.999843853973347 / 20); vb = vh ** .4996667741545416
    a0 = 1 + k / q + k * k
    s1 = [(vh + vb * k / q + k * k) / a0, 2 * (k * k - vh) / a0, (vh - vb * k / q + k * k) / a0, 1, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0]
    k, q = tan(pi * 38.13547087602444 / rate), .5003270373238773
    a0 = 1 + k / q + k * k
    s2 = [1, -2, 1, 1, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0]
    return sosfilt(np.array([s1, s2]), x, axis=0)


def halved(x, n):
    k = len(x) // n
    return x[:k * n].reshape(k, n, x.shape[1]).mean(axis=1)


def loudness(x, rate, window):
    # At half the rate: what is above 11 kHz weighs next to nothing in a loudness.
    x, rate = halved(x, 2), rate // 2
    p = (k_weight(x, rate) ** 2).sum(axis=1)
    n = int(rate * .1)
    p = p[:len(p) // n * n].reshape(-1, n).mean(axis=1)
    return -.691 + db(smooth(p, window, .1))


MAJOR = np.array([6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88])
MINOR = np.array([6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17])


def key(x, rate):
    """Krumhansl's profiles on a chroma of spectral peaks: (key 0..23, how clearly it stands out)."""
    f, _, z = stft(x, rate, nperseg=8192, noverlap=4096)
    m = np.abs(z)
    use = (f > 80) & (f < 2000)
    m, f = m[use], f[use]
    peak = (m[1:-1] > m[:-2]) & (m[1:-1] > m[2:])
    m, f = m[1:-1] * peak, f[1:-1]
    pc = np.round(12 * np.log2(f / 440.0) + 69).astype(int) % 12
    m = m / (m.sum(axis=0, keepdims=True) + 1e-9)
    c = np.array([m[pc == i].sum() for i in range(12)])
    r = [np.corrcoef(np.roll(p, t), c)[0, 1] for p in (MAJOR, MINOR) for t in range(12)]
    best = int(np.argmax(r))
    return best, float(r[best])


def keys_clash(a, b):
    """True unless the same key, its relative, or one step round the circle of fifths (a semitone or a tritone apart is a clash)."""
    def pos(k):
        return ((k * 7) % 12) if k < 12 else (((k - 12 + 3) * 7) % 12)
    d = abs(pos(a) - pos(b)); d = min(d, 12 - d)
    return d > 2


def raw(song, vocals, from_ms, count, rate, speed=1.0):
    """The title as it is at the same moments ([count] output frames), stereo."""
    path = FOLDER / SONGS[song]["vocals" if vocals else "mix"]
    first = int(round(from_ms * rate / 1000)); own = int(count * speed) + 2
    with sf.SoundFile(path) as f:
        a, b = max(0, min(first, f.frames)), max(0, min(first + own, f.frames))
        f.seek(a); d = f.read(b - a, dtype="float32", always_2d=True)
    x = np.zeros((own, 2), np.float32); x[a - first:a - first + len(d)] = d
    if speed == 1.0:
        return x[:count]
    at = np.arange(count) * speed; k = at.astype(int); t = (at - k)[:, None].astype(np.float32)
    return x[k] + (x[k + 1] - x[k]) * t


def audible_after(song, from_ms, floor):
    """Seconds of [song] from a position to its end above a level."""
    with sf.SoundFile(FOLDER / SONGS[song]["mix"]) as f:
        f.seek(int(np.clip(from_ms * f.samplerate / 1000, 0, f.frames)))
        x = f.read(dtype="float32", always_2d=True); rate = f.samplerate
    return float((db(smooth(frames(x, rate), .4)) > floor).sum() * HOP) if len(x) else 0.0


def title_level(song):
    kept = FOLDER / "levels" / song
    if kept.exists():
        return float(kept.read_text())
    level = title_level_read(song)
    kept.parent.mkdir(exist_ok=True); kept.write_text(repr(level))
    return level


def title_level_read(song):
    with sf.SoundFile(FOLDER / SONGS[song]["mix"]) as f:
        x = f.read(dtype="float32", always_2d=True)
        return float(np.percentile(db(smooth(frames(x, f.samplerate), .4)), 75))


def local_period(beats, at, span=12.0):
    near = beats[np.abs(beats - at) < span]
    return float(np.median(np.diff(near))) if len(near) > 6 else 0.0


def score(row):
    p = row["plan"]
    s = dict(knows=row["knows"], list=row["list"], style=row["style"], index=row["index"], out=row["out"], into=row["in"], kind=p["kind"],
             reason=p["reason"], overlapMs=p["overlapMs"], bridge=p["bridge"], loop=p["loopUs"] > 0, cut=p["cut"])
    # Excerpts (Music Delta, 13-42 s) are not songs: report.py leaves their pairs out.
    s["under"] = p["reason"].startswith("quiet start under")
    s["shortest"] = min(row["outDurationMs"], row["inDurationMs"]) / 1000
    if "audio" not in row:
        return s | dict(mixes=False)
    rate, begin = row["rateHz"], row["fromMs"]
    x = np.fromfile(OUT / row["audio"], "<i2").reshape(-1, 6).astype(np.float32) / 32767
    n = len(x)
    a, b, va, vb = x[:, :2], x[:, 2:4], x[:, 4], x[:, 5]
    total = a + b
    ra = raw(row["out"], False, begin, n, rate)
    in_from = p["inMs"] + (begin - p["outMs"]) * p["rate"]
    rb = raw(row["in"], False, in_from, n, rate, p["rate"])
    rva = raw(row["out"], True, begin, n, rate).mean(axis=1); rvb = raw(row["in"], True, in_from, n, rate, p["rate"]).mean(axis=1)
    level_a, level_b = title_level(row["out"]), title_level(row["in"])
    pa, pb = smooth(frames(a, rate), .4), smooth(frames(b, rate), .4)
    pra, prb = smooth(frames(ra, rate), .4), smooth(frames(rb, rate), .4)
    t = begin + np.arange(len(pa)) * HOP * 1000 + HOP * 500  # outgoing clock, ms
    ga, gb = db(pa) - db(pra), db(pb) - db(prb)
    start_ms = p["outMs"] - p["buildMs"]
    # Where the outgoing title is gone for good, and the incoming one there for good: 15 dB under its own sound.
    loud_a = (ga > -15) & (db(pra) > level_a - 45); loud_b = (gb > -15) & (db(prb) > level_b - 45)
    end_a = t[np.flatnonzero(loud_a)[-1]] if loud_a.any() else start_ms
    began_b = t[np.flatnonzero(loud_b)[0]] if loud_b.any() else start_ms
    s |= dict(mixes=True, outEnd=float(end_a), inBegan=float(began_b))
    # Music never heard. An echo's or a loop's own tail is not the title going on.
    left = p["outMs"] if p["kind"] in ("Rise",) else (max(p["cutMs"], p["outMs"]) if p["kind"] == "Echo" else end_a)
    if p["loopUs"] > 0:
        left = p["loopFromUs"] / 1000 + p["loopUs"] / 1000
    s["lostOut"] = audible_after(row["out"], left, level_a - 25)
    s["lostOutAny"] = audible_after(row["out"], left, level_a - 45)
    with sf.SoundFile(FOLDER / SONGS[row["in"]]["mix"]) as f:
        head = f.read(max(1, int(p["inMs"] * rate / 1000)), dtype="float32", always_2d=True)
    s["lostIn"] = float((db(smooth(frames(head, rate), .4)) > level_b - 25).sum() * HOP) if len(head) > rate * .1 else 0.0
    # Both heard: within 18 dB of each other, neither near silence.
    both = (db(pa) > level_a - 30) & (db(pb) > level_b - 30) & (np.abs(db(pa) - db(pb)) < 18)
    s["bothSec"] = float(both.sum() * HOP)

    # ---- beats
    ba = np.load(FOLDER / "beats" / f"{row['out']}.npz"); bb = np.load(FOLDER / "beats" / f"{row['in']}.npz")

    def out_times(v):
        v = v * 1000
        if p["loopUs"] <= 0:
            return v
        lo, ln, until = p["loopFromUs"] / 1000, p["loopUs"] / 1000, p["outMs"] + p["overlapMs"]
        body = v[(v >= lo - 1) & (v < lo + ln - 1)]
        turns = [body + k * ln for k in range(int(np.ceil((until - lo) / ln)))]
        return np.concatenate([v[v < lo - 1]] + [q[q < until] for q in turns] + [v[v >= until]])

    oa, od = out_times(ba["beats"]), out_times(ba["downbeats"])
    ib, idn = ((bb[k] * 1000 - p["inMs"]) / p["rate"] + p["outMs"] for k in ("beats", "downbeats"))
    span = t[both]
    errors, signed = [], []
    if len(span) > 100:
        lo, hi = span[0], span[-1]
        heard = lambda v: v[(v >= lo) & (v <= hi) & both[np.clip(((v - begin) / 1000 / HOP).astype(int), 0, len(both) - 1)]]
        qa, qb = heard(oa), heard(ib)
        s["beatsOut"], s["beatsIn"] = len(qa), len(qb)
        if len(qa) >= 4 and len(qb) >= 4:
            # The sparser of the two grids against the denser: at double or half tempo every second beat still meets one.
            few, many = (qb, oa) if np.median(np.diff(qb)) >= np.median(np.diff(qa)) else (qa, ib)
            d = np.array([v - many[np.abs(many - v).argmin()] for v in few])
            errors = np.abs(d)
            s["phaseMedian"], s["phaseP90"] = float(np.median(errors)), float(np.percentile(errors, 90))
            s["phaseBias"] = float(np.median(d if few is qb else -d))
            step = float(np.median(np.diff(few))) / 1000
            s["offbeatSec"] = float((errors > 40).sum() * step)
            ha, hb = heard(od), heard(idn)
            if len(hb) and len(od):
                near = np.array([np.abs(od - v).min() for v in hb])
                s["downShare"] = float((near < 80).mean())
    # What Ketmix read against the reference.
    for side, k, ref, at in (("a", "Out", ba["beats"], p["outMs"] / 1000), ("b", "In", bb["beats"], p["inMs"] / 1000 + 8)):
        seg = row.get(side) or {}
        period = local_period(ref, at)
        if seg.get("b", 0) > 0 and seg.get("c", 0) >= .45 and period > 0:
            s["tempoRatio" + k] = seg["b"] * period / 60

    # ---- voices
    def sings(v, ref_level):
        return db(smooth(frames(v, rate), .1)) > ref_level

    loud_va = max(np.percentile(db(smooth(frames(rva, rate), .1)), 95), level_a - 12); loud_vb = max(np.percentile(db(smooth(frames(rvb, rate), .1)), 95), level_b - 12)
    sum_level = db(smooth(frames(total, rate), .4))
    # A voice counts while it stands within 20 dB of its own loud words and is not buried (16 dB under everything).
    on_a = sings(va, loud_va - 20) & (db(smooth(frames(va, rate), .1)) > sum_level - 16)
    on_b = sings(vb, loud_vb - 20) & (db(smooth(frames(vb, rate), .1)) > sum_level - 16)
    k = min(len(on_a), len(on_b))
    s["voiceClashSec"] = float((on_a[:k] & on_b[:k]).sum() * HOP)
    raw_a, raw_b = sings(rva, loud_va - 20), sings(rvb, loud_vb - 20)
    va_gain = db(smooth(frames(va, rate), .2)) - db(smooth(frames(rva, rate), .2))
    vb_gain = db(smooth(frames(vb, rate), .2)) - db(smooth(frames(rvb, rate), .2))
    if p["loopUs"] > 0:
        va_gain = np.where(t[:len(va_gain)] >= p["loopFromUs"] / 1000 + p["loopUs"] / 1000, -60, va_gain)

    def cut_line(active, gain, leaving):
        """Is the voice in the middle of a phrase (0.3 s of it on both sides) where its level crosses -12 dB for good?"""
        idx = np.flatnonzero(active & (gain > -12))
        if not len(idx):
            return False
        at = idx[-1] if leaving else idx[0]
        w = 15
        if at - w < 0 or at + w >= len(active):
            return False
        return bool(active[at - w:at + 1].mean() > .8 and active[at:at + w + 1].mean() > .8)

    s["cutOut"], s["cutIn"] = cut_line(raw_a, va_gain, True), cut_line(raw_b, vb_gain, False)
    # Words of the outgoing title nobody hears: from where its voice is gone to its end.
    idx = np.flatnonzero(raw_a & (va_gain > -12))
    gone = t[idx[-1]] if len(idx) else (begin if raw_a.any() else p["outMs"])
    s["lostWords"] = sum(max(0, e - max(b0, gone + 300)) for b0, e in SONGS[row["out"]]["sung"]) / 1000
    s["skippedWords"] = sum(max(0, min(e, p["inMs"]) - b0) for b0, e in SONGS[row["in"]]["sung"]) / 1000

    # ---- level: short-term loudness of what is heard, against the quieter and the louder of before and after
    st = loudness(total, rate, 3.0); tm = begin + (np.arange(len(st)) + .5) * 100
    pre = np.median(st[(tm > begin + 1500) & (tm < start_ms - 6000)]); post_from = p["outMs"] + p["overlapMs"] + 6000
    post = np.median(st[(tm > post_from) & (tm < tm[-1] - 1500)])
    mid = (tm > start_ms - 5000) & (tm < post_from)
    line = np.interp(tm, [start_ms, max(start_ms + 1, p["outMs"] + p["overlapMs"])], [pre, post])
    s["dipLu"] = float(max(0, (min(pre, post) - st[mid]).max())); s["bulgeLu"] = float(max(0, (st[mid] - max(pre, post)).max()))
    s["preLufs"], s["postLufs"] = float(pre), float(post)
    # What the mix itself takes away: under the louder of the two titles as they are at that moment.
    sa, sb = loudness(ra, rate, 3.0), loudness(rb, rate, 3.0)
    inside = (tm > start_ms) & (tm < p["outMs"] + p["overlapMs"])
    if inside.any():
        natural = np.where(tm < p["outMs"], sa, np.maximum(np.minimum(sa, sb), line))
        s["mixDipLu"] = float(max(0, (np.minimum(natural, line) - st)[inside].max()))
    mo = loudness(total, rate, .4)
    s["holeSec"] = float((mo[mid] < min(pre, post) - 10).sum() * .1)

    # ---- bass: both under 150 Hz near their own full level at once
    slow = rate // 24
    sos = butter(4, 150, "low", fs=slow, output="sos")
    low = lambda v: db(smooth(frames(sosfilt(sos, halved(v, 24), axis=0), slow), .1))
    la, lb, lra, lrb = low(a), low(b), low(ra), low(rb)
    full_a, full_b = np.percentile(lra, 85), np.percentile(lrb[len(lrb) // 2:], 85)
    s["bassClashSec"] = float(((la > full_a - 8) & (lb > full_b - 8)).sum() * HOP)
    # ---- clicks: a corner in the sum far sharper than anything the two titles have around it
    d2 = np.abs(np.diff(total.mean(axis=1), 2)); r2 = np.maximum(np.abs(np.diff(ra.mean(axis=1), 2)), np.abs(np.diff(rb.mean(axis=1), 2)))
    w = int(rate * .005); m = len(d2) // w
    d2, r2 = d2[:m * w].reshape(m, w).max(axis=1), r2[:m * w].reshape(m, w).max(axis=1)
    if p["loopUs"] > 0:  # the looped bars bring their own attacks back where the title itself is fading
        i0, i1 = (int((v / 1000 - begin) / 1000 * rate) // w for v in (p["loopFromUs"], p["loopFromUs"] + p["loopUs"]))
        r2 = np.maximum(r2, r2[max(0, i0):max(1, i1)].max(initial=0))
    around = np.maximum.reduce([np.roll(r2, q) for q in range(-8, 9)])
    # A noise that lasts (the build of a "rise") is no click: a click stands alone.
    hard = (d2 > .06) & (d2 > 2.2 * around)
    s["clicks"] = int((hard & (np.convolve(hard, np.ones(41), "same") <= 4)).sum())
    # ---- colour: seconds where the highs (4-12 kHz) or the lows are gone from the sum, relative to both sides of the transition
    f, ts, z = stft(total.mean(axis=1), rate, nperseg=4096, noverlap=0)
    m2 = np.abs(z) ** 2; tt = begin + ts * 1000
    band = lambda lo, hi: db(smooth(m2[(f >= lo) & (f < hi)].sum(axis=0), 1.0, 4096 / rate))
    whole = band(40, 12000)
    before, after = (tt > begin + 1000) & (tt < start_ms - 2000), (tt > post_from) & (tt < tt[-1] - 1000)
    inside = (tt > start_ms) & (tt < p["outMs"] + p["overlapMs"] + 1000)
    for name, lo, hi in (("dullSec", 4000, 12000), ("thinSec", 40, 150)):
        rel = band(lo, hi) - whole
        s[name] = float((rel[inside] < min(np.median(rel[before]), np.median(rel[after])) - 9).sum() * 4096 / rate)
    # ---- keys, where both are heard for 4 s or more
    if s["bothSec"] >= 4:
        w0, w1 = int((span[0] - begin) / 1000 * rate), int((span[-1] - begin) / 1000 * rate)
        ka, sa1 = key(ra[w0:w1].mean(axis=1), rate); kb, sb1 = key(rb[w0:w1].mean(axis=1), rate)
        s["tonal"] = bool(min(sa1, sb1) > .7)
        s["keyClashSec"] = s["bothSec"] if s["tonal"] and keys_clash(ka, kb) else 0.0
    s["cost"] = cost(s)
    return s


def cost(s):
    """One number to rank pairs by (0 = nothing to say against it); only used to find the worst ones, the table gives each measure."""
    c = min(8, s["voiceClashSec"]) * .5 + 1.5 * s["cutOut"] + 1.5 * s["cutIn"] + min(20, s["lostWords"]) * .4 + min(10, s["skippedWords"]) * .5
    c += min(8, s.get("offbeatSec", 0)) * .4 + max(0, s["lostOut"] - 8) * .15 + max(0, s["lostIn"] - 4) * .15
    c += max(0, s["dipLu"] - 3) * .4 + max(0, s["bulgeLu"] - 2) * .5 + s["holeSec"] * .7 + max(0, s["bassClashSec"] - .5) * .3
    c += min(8, s.get("keyClashSec", 0)) * .15 + s["clicks"] * 1.0 + (s["dullSec"] + s["thinSec"]) * .15
    return round(float(c), 3)


def main():
    rows = [json.loads(v) for v in open(OUT / "pairs.jsonl")]
    with ProcessPoolExecutor(int(sys.argv[3]) if len(sys.argv) > 3 else 3) as pool:
        done = list(pool.map(score, rows, chunksize=4))
    with open(OUT / "scores.jsonl", "w") as f:
        for d in done:
            f.write(json.dumps(d) + "\n")
    print(len(done), "pairs scored")


if __name__ == "__main__":
    main()
