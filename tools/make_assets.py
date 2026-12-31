"""APEX RUSH content pack generator: synthesises the in-game radio (3 stations of full-length tracks).
Run once before building the exe:   py make_assets.py            (default ~480 MB of music)
                                    py make_assets.py --mb 700   (bigger)  |  --mb 100 (smaller)
Needs numpy:  py -m pip install numpy   Existing files are kept, so it is safe to re-run."""
import argparse, math, os, sys, time, wave
import numpy as np

SR = 44100
rng_global = np.random.default_rng(0)

def midi(n):
    return 440.0 * 2 ** ((np.asarray(n, dtype=float) - 69) / 12)

def t_arr(sec):
    return np.arange(int(sec * SR)) / SR

def phase(freq_arr):
    return np.cumsum(2 * np.pi * freq_arr / SR)

def saw(f, n):
    ph = (np.cumsum(np.full(n, f) / SR)) % 1.0
    return 2 * ph - 1

def sq(f, n, duty=0.5):
    ph = (np.cumsum(np.full(n, f) / SR)) % 1.0
    return np.where(ph < duty, 1.0, -1.0)

def lowpass(x, k):
    if k <= 1:
        return x
    ker = np.ones(k) / k
    return np.convolve(x, ker, mode='same')

def adsr(n, a=0.01, d=0.1, s=0.7, r=0.1):
    a, d, r = int(a * SR), int(d * SR), int(r * SR)
    e = np.ones(n)
    a = min(a, n); e[:a] = np.linspace(0, 1, a, endpoint=False) if a else 1
    d2 = min(d, max(0, n - a))
    if d2:
        e[a:a + d2] = np.linspace(1, s, d2)
    e[a + d2:] = s
    r = min(r, n)
    if r:
        e[-r:] *= np.linspace(1, 0, r)
    return e

# ------------------------------------------------------------------ instruments
def kick(rng):
    t = t_arr(0.38)
    f = 44 + 120 * np.exp(-t * 30)
    x = np.sin(phase(f)) * np.exp(-t * 8.5)
    x += 0.25 * np.exp(-t * 200) * rng.uniform(-1, 1, len(t))
    return np.tanh(x * 1.6) * 0.95

def snare(rng, soft=False):
    t = t_arr(0.28)
    nz = rng.uniform(-1, 1, len(t))
    x = nz * np.exp(-t * (30 if soft else 20)) * 0.55 + np.sin(2 * np.pi * 185 * t) * np.exp(-t * 22) * 0.4
    return x * (0.6 if soft else 0.85)

def clap(rng):
    t = t_arr(0.3)
    nz = np.diff(rng.uniform(-1, 1, len(t) + 1))
    env = np.exp(-t * 28) + 0.6 * np.exp(-((t - 0.012) ** 2) * 9000) + 0.5 * np.exp(-((t - 0.024) ** 2) * 9000)
    return nz * env * 0.5

def hat(rng, open_=False, vel=1.0):
    t = t_arr(0.35 if open_ else 0.07)
    nz = np.diff(rng.uniform(-1, 1, len(t) + 1))
    return nz * np.exp(-t * (14 if open_ else 70)) * 0.42 * vel

def bass_note(f, dur, kind='saw'):
    n = int(dur * SR)
    if n < 10:
        return np.zeros(1)
    t = np.arange(n) / SR
    if kind == 'saw':
        x = lowpass(saw(f, n), 22) * 1.4 + np.sin(2 * np.pi * f * t) * 0.6
    elif kind == 'sub':
        x = np.sin(2 * np.pi * f * t) + 0.3 * np.sin(2 * np.pi * 2 * f * t)
    else:  # acid
        x = lowpass(saw(f, n), 10) * (0.6 + 0.4 * np.exp(-t * 9)) * 1.6
    return x * adsr(n, 0.004, 0.08, 0.7, 0.05) * 0.55

def pad_chord(freqs, dur, bright=1.0):
    n = int(dur * SR)
    x = np.zeros(n)
    for f in freqs:
        for det in (0.996, 1.004):
            x += lowpass(saw(f * det, n), int(30 / bright))
    return x / (len(freqs) * 1.6) * adsr(n, 0.35, 0.4, 0.8, 0.5)

def lead_note(f, dur, vib=True):
    n = int(dur * SR)
    if n < 10:
        return np.zeros(1)
    t = np.arange(n) / SR
    fv = f * (1 + (0.004 * np.sin(2 * np.pi * 5.5 * t) if vib else 0))
    x = np.sign(np.sin(phase(fv))) * 0.6 + lowpass(saw(f, n), 6) * 0.4
    return x * adsr(n, 0.005, 0.1, 0.6, 0.08) * 0.35

def epiano(f, dur):
    n = int(dur * SR)
    t = np.arange(n) / SR
    mod = 1.4 * np.exp(-t * 4.5) * np.sin(2 * np.pi * f * 2 * t)
    x = np.sin(2 * np.pi * f * t + mod) * np.exp(-t * 1.8) + 0.25 * np.sin(2 * np.pi * f * 3 * t) * np.exp(-t * 6)
    return x * 0.38 * adsr(n, 0.004, 0.05, 1.0, 0.15)

# ------------------------------------------------------------------ track builder
STYLES = {
    'ApexFM':    dict(bpm=(98, 118), scale=[0, 2, 3, 5, 7, 8, 10], bass='saw', drums='synthwave'),
    'NovaBeat':  dict(bpm=(124, 134), scale=[0, 3, 5, 6, 7, 10], bass='acid', drums='techno'),
    'ChillLane': dict(bpm=(70, 86), scale=[0, 2, 3, 5, 7, 9, 10], bass='sub', drums='lofi'),
}
PROGS = [[0, 5, 3, 4], [0, 3, 4, 3], [0, 4, 5, 3], [0, 2, 5, 4], [0, 5, 2, 4]]

def build_track(station, seed, secs):
    st = STYLES[station]
    rng = np.random.default_rng(seed)
    bpm = int(rng.integers(st['bpm'][0], st['bpm'][1] + 1))
    beat = 60.0 / bpm
    bar = beat * 4
    bars = int(secs / bar)
    total = int((bars * bar + 4) * SR)
    L = {k: np.zeros((total, 2)) for k in ('drums', 'bass', 'pad', 'lead')}
    root = int(rng.integers(33, 41))                      # A1..E2-ish
    scale = st['scale']
    prog = PROGS[int(rng.integers(len(PROGS)))]
    motif = [int(rng.integers(0, len(scale) * 2)) for _ in range(16)]
    motif_vel = rng.uniform(0.6, 1.0, 16)
    kk, sn, cl = kick(rng), snare(rng, st['drums'] == 'lofi'), clap(rng)
    hats = [hat(rng, False, v) for v in (0.7, 0.9, 1.1)]
    ohat = hat(rng, True)

    def put(layer, start_s, x, gain=1.0, pan=0.0):
        i = int(start_s * SR)
        if i >= total or len(x) == 0:
            return
        j = min(total, i + len(x))
        seg = x[:j - i] * gain
        L[layer][i:j, 0] += seg * (1 - max(0, pan))
        L[layer][i:j, 1] += seg * (1 + min(0, pan))

    def note_freq(deg, octave=0):
        o, d = divmod(deg, len(scale))
        return float(midi(root + scale[d] + 12 * (o + octave)))

    # arrangement: intro, verse, chorus, break, verse, chorus, outro ... repeat to fill
    order = ['intro', 'verse', 'chorus', 'break', 'verse', 'chorus', 'chorus', 'outro']
    sec_len = {'intro': 8, 'verse': 16, 'chorus': 16, 'break': 8, 'outro': 8}
    plan = []
    while len(plan) < bars:
        for s in order:
            plan += [s] * sec_len[s]
            if len(plan) >= bars:
                break
    plan = plan[:bars]
    plan[-4:] = ['outro'] * 4

    for b, section in enumerate(plan):
        t0 = b * bar
        chord_deg = prog[(b // 2) % 4] if st['drums'] != 'lofi' else prog[b % 4]
        triad = [note_freq(chord_deg + k, 2) for k in (0, 2, 4)]
        full = section in ('chorus',)
        mid = section in ('verse', 'chorus')
        # drums
        if section != 'break' or st['drums'] == 'lofi':
            for s16 in range(16):
                ts = t0 + s16 * beat / 4
                if st['drums'] == 'techno':
                    if s16 % 4 == 0 and section != 'intro' or (section == 'intro' and s16 % 8 == 0):
                        put('drums', ts, kk, 1.0)
                    if s16 % 8 == 4 and mid:
                        put('drums', ts, cl, 0.9)
                    if s16 % 4 == 2:
                        put('drums', ts, ohat, 0.6)
                    elif mid and s16 % 2 == 1:
                        put('drums', ts, hats[s16 % 3], 0.7)
                elif st['drums'] == 'lofi':
                    swing = (beat / 4 * 0.25) if s16 % 2 else 0
                    if s16 in (0, 10) or (s16 == 6 and rng.random() < 0.4):
                        put('drums', ts, kk, 0.8)
                    if s16 in (4, 12):
                        put('drums', ts + swing, sn, 0.7)
                    if s16 % 2 == 0:
                        put('drums', ts + swing, hats[s16 % 3], 0.5 * rng.uniform(0.6, 1.1))
                else:   # synthwave
                    if s16 in (0, 8) or (full and s16 in (6, 14)):
                        put('drums', ts, kk, 1.0)
                    if s16 in (4, 12) and section != 'intro':
                        put('drums', ts, sn, 0.9)
                    if s16 % 2 == 0:
                        put('drums', ts, hats[(s16 // 2) % 3], 0.8)
        # bass
        if section != 'intro' or st['drums'] == 'lofi':
            rdeg = chord_deg
            if st['drums'] == 'techno':
                for s16 in range(16):
                    if s16 % 4 != 0 and (rng.random() < 0.8):
                        deg = rdeg + int(rng.choice([0, 0, 0, 2, 4, 7]))
                        put('bass', t0 + s16 * beat / 4, bass_note(note_freq(deg, 0), beat / 4 * 0.9, 'acid'), 0.8)
            elif st['drums'] == 'lofi':
                put('bass', t0, bass_note(note_freq(rdeg, 0), beat * 1.7, 'sub'), 0.9)
                put('bass', t0 + beat * 2.5, bass_note(note_freq(rdeg + 4, 0), beat * 1.2, 'sub'), 0.8)
            else:
                for e in range(8):
                    deg = rdeg if e % 4 != 3 else rdeg + 4
                    put('bass', t0 + e * beat / 2, bass_note(note_freq(deg, 0), beat / 2 * 0.92, 'saw'), 0.85)
        # pad / keys
        if st['drums'] == 'lofi':
            for k, f in enumerate(triad):
                put('pad', t0 + k * 0.03, epiano(f * 2 if False else f, bar * 0.95), 0.7, (-0.3, 0.0, 0.3)[k])
        elif section != 'break' or st['drums'] == 'synthwave':
            put('pad', t0, pad_chord(triad, bar, 1.0 if full else 0.7), 0.55 if section != 'intro' else 0.8)
        # lead / arp
        if st['drums'] == 'lofi':
            if mid and b % 2 == 0:
                for s in range(0, 16, 2):
                    if rng.random() < 0.55:
                        f = note_freq(motif[s] + chord_deg, 1)
                        put('lead', t0 + s * beat / 4, epiano(f, beat * 0.9), 0.5, 0.2)
        elif mid:
            for s16 in range(16):
                if st['drums'] == 'techno' and not full:
                    continue
                deg = motif[s16] + (chord_deg if st['drums'] == 'synthwave' else 0)
                f = note_freq(deg, 2 if st['drums'] == 'synthwave' else 1)
                put('lead', t0 + s16 * beat / 4, lead_note(f, beat / 4 * 0.95), 0.9 * motif_vel[s16], 0.25 * (-1) ** s16)

    # effects: echo on lead, reverb-ish combs on pad, vinyl noise for lofi
    d = int(beat * 0.75 * SR)
    for ch in range(2):
        L['lead'][d:, ch] += 0.38 * L['lead'][:-d, ch]
        L['lead'][2 * d:, ch] += 0.18 * L['lead'][:-2 * d, ch]
        for dly, g in ((int(0.031 * SR), 0.3), (int(0.047 * SR), 0.25), (int(0.071 * SR), 0.2)):
            L['pad'][dly:, ch] += g * L['pad'][:-dly, ch]
    gains = dict(drums=0.9, bass=0.9, pad=0.7, lead=0.55)
    mix = sum(L[k] * gains[k] for k in L)
    if st['drums'] == 'lofi':
        mix += rng.uniform(-1, 1, mix.shape) * 0.006
        pops = rng.integers(0, total, size=int(secs * 1.5))
        mix[pops] += rng.uniform(-0.15, 0.15, (len(pops), 2))
    mix = np.tanh(mix * 1.1)
    # fade in/out
    f = int(1.5 * SR)
    mix[:f] *= np.linspace(0, 1, f)[:, None]
    mix[-f:] *= np.linspace(1, 0, f)[:, None]
    mix *= 0.9 / max(1e-6, np.abs(mix).max())
    return (mix * 32000).astype(np.int16), bpm

def write_wav(path, data):
    with wave.open(path, 'wb') as w:
        w.setnchannels(2); w.setsampwidth(2); w.setframerate(SR)
        w.writeframes(data.tobytes())

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--mb', type=float, default=480, help='approximate total size of the music pack in MB')
    ap.add_argument('--secs', type=float, default=215, help='length of each track in seconds')
    ap.add_argument('--out', default=os.path.join(os.path.dirname(os.path.abspath(__file__)), 'assets', 'radio'))
    a = ap.parse_args()
    os.makedirs(a.out, exist_ok=True)
    per_mb = a.secs * SR * 4 / 1e6
    n = max(3, int(round(a.mb / per_mb)))
    names = list(STYLES)
    print(f'Generating {n} tracks (~{n * per_mb:.0f} MB) into {a.out}')
    for i in range(n):
        st = names[i % 3]
        idx = i // 3 + 1
        path = os.path.join(a.out, f'{st}_{idx:02d}.wav')
        if os.path.exists(path):
            print('  exists', os.path.basename(path)); continue
        t0 = time.time()
        secs = a.secs * (0.9 + 0.2 * ((i * 37) % 10) / 10)
        data, bpm = build_track(st, seed=1000 + i, secs=secs)
        write_wav(path, data)
        print(f'  {os.path.basename(path)}  {len(data) / SR:.0f}s  {bpm} bpm  {os.path.getsize(path) / 1e6:.0f} MB  ({time.time() - t0:.0f}s)')
    print('Done.')

if __name__ == '__main__':
    main()
