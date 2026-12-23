# Ketmix on whole songs

Measures the automatic mixing on real, whole songs with their separated voices. The songs are never part of the project,
nor is anything made from them.

1. MUSDB18 (https://zenodo.org/records/1117372, educational use) unpacked in a folder, and its `tracklist.csv`.
2. `prepare.py musdb18 corpus tracklist.csv`: the mixes and vocal stems as WAV, where each title sings, and the listenings:
   a half to tune on (`tune`) and a half to report on (`held`), no artist in both.
3. `reference_beats.py corpus final0.ckpt`: beats and first beats by Beat This! final0 over whole titles, the reference.
4. `KetmixCorpusBenchTest` with `KETVOICE_MIX_CORPUS=corpus KETVOICE_MIX_OUT=run` (see its header): the phone's own reading,
   planner and decks; writes `analysis.json`, `pairs.jsonl` and the sound of each transition (about 30 MB a pair).
   `KETVOICE_MIX_BEAT="python beat_server.py ketmix-beat-small0.tflite 2"` runs the shipped rhythm model (the packaged one,
   whose position table is whole).
5. `score.py corpus run`, then `report.py before=run1 after=run2 --knows none,lyrics --worst 20`.

What it does not say: the corpus is mostly pop and rock from one data set; speeds are rendered by resampling, where the phone
keeps the pitch; nobody listened.
