# Makes tools/desktop-tests/fixtures/tN.flac + tN.pcm (decoded int32) for IntegTest. Needs: pip install soundfile numpy
import numpy as np, soundfile as sf, os
d = os.path.join(os.path.dirname(__file__), "fixtures"); os.makedirs(d, exist_ok=True)
rng = np.random.default_rng(3)
for bits, sub in ((16, "PCM_16"), (24, "PCM_24")):
    n = 44100 * 3; t = np.arange(n) / 44100
    x = np.stack([0.4*np.sin(2*np.pi*440*t), 0.3*np.sin(2*np.pi*660*t) + 0.01*rng.standard_normal(n)], 1)
    p = os.path.join(d, f"t{bits}.flac"); sf.write(p, x, 44100, subtype=sub)
    v, _ = sf.read(p, dtype="int32"); (v >> (32 - bits)).astype("<i4").tofile(os.path.join(d, f"t{bits}.pcm"))
