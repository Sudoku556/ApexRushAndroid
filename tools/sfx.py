"""Generates the game's sound effects as .wav files (no downloads needed)."""
import math, os, random, struct, wave

SR = 22050

def _write(path, samples):
    with wave.open(path, 'wb') as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR)
        w.writeframes(b''.join(struct.pack('<h', int(max(-1, min(1, s)) * 32000)) for s in samples))

def _engine():
    n, f0 = SR, 58          # exactly 58 cycles in 1 s -> seamless loop
    out = []
    for i in range(n):
        t = i / SR
        s = 0.0
        for h, a in ((1, 1.0), (2, 0.7), (3, 0.55), (4, 0.4), (5, 0.28), (6, 0.2), (8, 0.12)):
            s += a * math.sin(2 * math.pi * f0 * h * t + h * 0.3)
        s *= 0.55 + 0.25 * math.sin(2 * math.pi * 4 * t)
        out.append(s * 0.16)
    return out

def _crash():
    rnd = random.Random(1)
    n = int(SR * 0.5)
    return [(rnd.uniform(-1, 1) * 0.7 + math.sin(2 * math.pi * 70 * i / SR) * 0.6) * math.exp(-i / (SR * 0.12)) for i in range(n)]

def _tones(freqs, step, dur, vol=0.35):
    out = []
    for f in freqs:
        for i in range(int(SR * dur)):
            t = i / SR
            out.append(math.sin(2 * math.pi * f * t) * vol * math.exp(-t * 7) * min(1, i / 200))
        out.extend([0.0] * int(SR * max(0, step - dur)))
    return out

def ensure(base):
    d = os.path.join(base, 'assets', 'sfx')
    os.makedirs(d, exist_ok=True)
    jobs = {'engine.wav': _engine, 'crash.wav': _crash,
            'pickup.wav': lambda: _tones([880, 1320], 0.08, 0.2),
            'win.wav': lambda: _tones([523, 659, 784, 1047], 0.12, 0.3),
            'fail.wav': lambda: _tones([392, 330, 262], 0.16, 0.3),
            'click.wav': lambda: _tones([1200], 0.05, 0.05, 0.25)}
    for name, fn in jobs.items():
        p = os.path.join(d, name)
        if not os.path.exists(p):
            _write(p, fn())
    return d
