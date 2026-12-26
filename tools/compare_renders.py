#!/usr/bin/env python3
"""Objective comparison of two binaural (stereo) renders of the SAME programme, e.g. an AMP360 recording vs a reference
renderer's export. usage: compare_renders.py reference.wav candidate.wav [report.png]   (needs numpy, scipy, soundfile; matplotlib for the PNG)
The files are time-aligned and loudness-matched (RMS) first. Numbers describe differences; they do not say which is better."""
import sys, numpy as np, soundfile as sf
from scipy.signal import correlate, butter, sosfiltfilt

def load(p):
    x, sr = sf.read(p, always_2d=True, dtype='float64')
    if x.shape[1] != 2:
        sys.exit(p + ': need a stereo (binaural) file')
    return x, sr

def db(v):
    return 10 * np.log10(v + 1e-20)

def width(y):
    mid, side = (y[:, 0] + y[:, 1]) / 2, (y[:, 0] - y[:, 1]) / 2
    return db((side ** 2).mean()) - db((mid ** 2).mean())

def plot(a, b, sr, ild_t, ild_v, path):
    """a = reference, b = aligned and loudness-matched candidate."""
    import matplotlib
    matplotlib.use('Agg')
    import matplotlib.pyplot as plt
    from scipy.signal import welch, csd
    n = len(a); t = np.arange(n) / sr
    col = ('#2a78d6', '#eb6834'); name = ('reference', 'AMP360')
    fig, ax = plt.subplots(4, 2, figsize=(14, 16))
    step = max(1, n // 4000)
    for e in (0, 1):                                              # waveform: min/max envelope per ear
        m = n // step * step
        for y, c, l in zip((a, b), col, name):
            r = y[:m, e].reshape(-1, step)
            ax[0, e].fill_between(t[:m:step], r.min(1), r.max(1), color=c, alpha=0.55, label=l, linewidth=0)
        ax[0, e].set_title('Waveform, %s ear' % 'LR'[e]); ax[0, e].set_xlabel('s'); ax[0, e].legend()
    nf = min(8192, n)
    for y, c, l in zip((a, b), col, name):
        f, pl = welch(y[:, 0], sr, nperseg=nf); _, pr = welch(y[:, 1], sr, nperseg=nf)
        ax[1, 0].semilogx(f[1:], db((pl[1:] + pr[1:]) / 2), color=c, label=l)
        _, x = csd(y[:, 0], y[:, 1], sr, nperseg=nf)
        ax[2, 0].semilogx(f[1:], np.degrees(np.angle(x[1:])), '.', ms=1.5, color=c, label=l)
    ax[1, 0].set_title('Frequency response (average spectrum, dB)')
    ax[2, 0].set_title('Phase between the ears (degrees)')
    for e, c in ((0, '#2a78d6'), (1, '#1baf7a')):                  # candidate vs reference phase and coherence
        f, x = csd(a[:, e], b[:, e], sr, nperseg=nf)
        _, pa = welch(a[:, e], sr, nperseg=nf); _, pb = welch(b[:, e], sr, nperseg=nf)
        coh = np.abs(x) ** 2 / (pa * pb + 1e-30)
        ph = np.where(coh > 0.5, np.degrees(np.angle(x)), np.nan)
        ax[2, 1].semilogx(f[1:], ph[1:], '.', ms=1.5, color=c, label='%s ear' % 'LR'[e])
        ax[1, 1].semilogx(f[1:], coh[1:], color=c, lw=0.8, label='%s ear' % 'LR'[e])
    ax[1, 1].set_title('Coherence with reference (1 = same signal)')
    ax[2, 1].set_title('Phase error vs reference (only where coherence > 0.5)')
    for i, j in ((1, 0), (1, 1), (2, 0), (2, 1)):
        ax[i, j].set_xlim(30, min(20000, sr / 2)); ax[i, j].set_xlabel('Hz'); ax[i, j].legend()
    w = sr // 5
    for y, c, l in zip((a, b), col, name):
        ws = [width(y[s:s + w]) if (y[s:s + w] ** 2).mean() > 1e-9 else np.nan for s in range(0, n - w, w)]
        ax[3, 0].plot(np.arange(len(ws)) * w / sr, ws, color=c, label=l)
    ax[3, 0].set_title('Stereo width (side / mid, dB)'); ax[3, 0].set_xlabel('s'); ax[3, 0].legend()
    for k, (c, l) in enumerate(zip(col, name)):
        if ild_t:
            ax[3, 1].plot(ild_t, [v[k] for v in ild_v], color=c, label=l + ' ILD (dB)')
    ax[3, 1].set_title('Binaural level difference, left minus right (dB)'); ax[3, 1].set_xlabel('s')
    if ild_t:
        ax[3, 1].legend()
    for x_ in ax.flat:
        x_.grid(alpha=0.25)
    fig.tight_layout(); fig.savefig(path, dpi=110); plt.close(fig)

def main(ref, cand, png=None):
    a, sa = load(ref); b, sb = load(cand)
    if sa != sb:
        sys.exit('sample rates differ: %d / %d (not resampling silently)' % (sa, sb))
    n = min(len(a), len(b), sa * 60)
    m = sa // 2
    x = correlate(a[:n].sum(1), b[:n].sum(1), 'full', 'fft')
    mid = n - 1
    lag = int(np.argmax(x[max(0, mid - m):mid + m])) - min(m, mid)
    if lag >= 0: a = a[lag:]
    else: b = b[-lag:]
    n = min(len(a), len(b)); a, b = a[:n], b[:n]
    gain = np.sqrt((a ** 2).mean() / ((b ** 2).mean() + 1e-20)); b = b * gain
    r = {'offset_samples': lag, 'loudness_gain_db': float(20 * np.log10(gain + 1e-20))}
    r['correlation_L'], r['correlation_R'] = [float(np.dot(a[:, c], b[:, c]) / (np.linalg.norm(a[:, c]) * np.linalg.norm(b[:, c]) + 1e-20)) for c in (0, 1)]
    for lo, hi in ((60, 250), (250, 1000), (1000, 4000), (4000, 10000), (10000, 18000)):
        if hi >= sa / 2: continue
        sos = butter(4, [lo, hi], 'bandpass', fs=sa, output='sos')
        fa, fb = sosfiltfilt(sos, a, axis=0), sosfiltfilt(sos, b, axis=0)
        r['level_diff_db_%d_%d' % (lo, hi)] = float(db((fb ** 2).mean()) - db((fa ** 2).mean()))
    # interaural differences over 50 ms windows that are not silent
    w = sa // 20; k = max(1, sa // 1000); ild, itd = [], []
    floor = (a ** 2).mean() * 1e-3
    ild_t, ild_v = [], []
    for s in range(0, n - w, w):
        if (a[s:s + w] ** 2).mean() < floor: continue
        vals = []
        for y in (a, b):
            l, rr = y[s:s + w, 0], y[s:s + w, 1]
            c = correlate(l, rr, 'full', 'fft')[w - 1 - k:w + k]
            vals.append((db((l ** 2).mean()) - db((rr ** 2).mean()), (int(np.argmax(c)) - k) / sa * 1e6))
        ild_t.append(s / sa); ild_v.append((vals[0][0], vals[1][0]))
        ild.append(abs(vals[0][0] - vals[1][0])); itd.append(abs(vals[0][1] - vals[1][1]))
    if ild:
        r['mean_ILD_error_db'] = float(np.mean(ild)); r['mean_ITD_error_us'] = float(np.mean(itd))
    r['stereo_width_db_reference'] = float(width(a)); r['stereo_width_db_candidate'] = float(width(b))
    for key, v in r.items():
        print('%-28s %s' % (key, round(v, 3) if isinstance(v, float) else v))
    if png:
        plot(a, b, sa, ild_t, ild_v, png); print('plot:', png)

if __name__ == '__main__':
    if len(sys.argv) not in (3, 4):
        sys.exit(__doc__)
    main(*sys.argv[1:])
