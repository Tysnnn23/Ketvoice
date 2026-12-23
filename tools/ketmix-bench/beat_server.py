"""Runs the phone's rhythm model (ketmix-beat-small0.tflite) for KetmixCorpusBenchTest: reads 500 x 128 little-endian floats,
answers 500 beat then 500 downbeat logits, until its input closes. Needs ai-edge-litert 1.4.0, the runtime the app ships
(2.5.0 refuses this file at a SLICE node).
Usage: beat_server.py ketmix-beat-small0.tflite [threads]"""
import sys
import numpy as np
from ai_edge_litert.interpreter import Interpreter

real = sys.stdout.buffer
sys.stdout = sys.stderr
it = Interpreter(sys.argv[1], num_threads=int(sys.argv[2]) if len(sys.argv) > 2 else 1)
it.allocate_tensors()
inp = it.get_input_details()[0]
outs = it.get_output_details()
names = [o["name"].lower() for o in outs]
down = next((i for i, n in enumerate(names) if "downbeat" in n), 1)
beat = next((i for i, n in enumerate(names) if "beat" in n and "downbeat" not in n), 0)
_, frames, mels = (int(v) for v in inp["shape"])
size = frames * mels * 4
while True:
    data = sys.stdin.buffer.read(size)
    if len(data) < size:
        break
    it.set_tensor(inp["index"], np.frombuffer(data, "<f4").reshape(1, frames, mels))
    it.invoke()
    for k in (beat, down):
        real.write(it.get_tensor(outs[k]["index"]).astype("<f4").ravel().tobytes())
    real.flush()
