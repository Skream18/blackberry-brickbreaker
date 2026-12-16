"""Early-2000s phone beeps: dry mono square waves and lo-fi noise, no reverb, no music.

usage: python make_sounds.py <project dir>     writes app/src/main/res/raw/*.wav (44.1 kHz, 16 bit, mono)
"""
import sys, wave
import numpy as np

RATE, OVER = 44100, 8                                    # drawn at 8x, then averaged down so high notes stay clean
out = sys.argv[1] + "/app/src/main/res/raw/"

def tone(f0, ms, f1=None, duty=.5, decay=0.):
    """Square wave, optionally sweeping f0 -> f1. decay = how many times it fades by e over its length."""
    n = int(RATE * OVER * ms / 1000)
    t = np.linspace(0, 1, n, endpoint=False)
    f = f0 * (f1 / f0) ** t if f1 else np.full(n, float(f0))
    phase = np.cumsum(f) / (RATE * OVER) % 1
    return edges(down(np.where(phase < duty, 1., -1.) - (2 * duty - 1)) * np.exp(-decay * np.linspace(0, 1, n // OVER)))

def down(x): return x[:len(x) // OVER * OVER].reshape(-1, OVER).mean(1)

def edges(x, ms=1.5):                                    # tiny fades so notes do not click
    k = int(RATE * ms / 1000); r = np.linspace(0, 1, k)
    x = x.copy(); x[:k] *= r; x[-k:] *= r[::-1]
    return x

def thud():
    n = int(RATE * .17); t = np.arange(n) / RATE
    hold = 14                                            # sample-and-hold noise, about 3 kHz: crunchy
    noise = np.repeat(np.random.default_rng(7).uniform(-1, 1, n // hold + 1), hold)[:n]
    body = np.sign(np.sin(2 * np.pi * np.cumsum(150 * np.exp(-t * 9) + 45) / RATE))
    return edges(np.round((noise * .8 + body * .45) * np.exp(-t * 20) * 8) / 8)   # 4-bit steps

S = {
    "bounce": (tone(1175, 28), .42),
    "brick": (np.concatenate([tone(2093, 18), tone(2794, 60, decay=3.5)]), .50),
    "laser": (tone(2600, 130, 380, duty=.2, decay=1.6), .42),
    "boom": (thud(), .95),
    "capsule": (np.concatenate([tone(988, 70), tone(1319, 170, decay=2.5)]), .55),
    "life": (np.concatenate([tone(1047, 65), tone(1319, 65), tone(1568, 65), tone(2093, 190, decay=2.5)]), .55),
    "lose": (np.concatenate([tone(330, 110), tone(247, 110), tone(165, 260, decay=2)]), .70),
}
for name, (x, level) in S.items():
    x = x / np.abs(x).max() * level
    with wave.open(out + name + ".wav", "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(RATE)
        w.writeframes((x * 32767).astype("<i2").tobytes())
    h = x[len(x) // 12: len(x) // 3]                      # strongest pitch early and late in the sound
    e = x[-len(x) // 3:]
    pk = [int(round(np.argmax(np.abs(np.fft.rfft(q * np.hanning(len(q)), 1 << 17))) * RATE / (1 << 17))) for q in (h, e)]
    print(f"{name:8s} {len(x) / RATE * 1000:4.0f} ms  starts {pk[0]} Hz, ends {pk[1]} Hz")
