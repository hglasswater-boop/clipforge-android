"""Host audition only. All positions are sample indices in 48 kHz stereo PCM."""
import numpy as np

HOP = 240
FRAME = 4 * HOP


def proposals(audio):
    """Suggest sharp attacks for review. These have no semantic clap label."""
    count = len(audio) // HOP
    if count < 41:
        return []
    blocks = audio[:count * HOP].reshape(count, HOP, 2)
    energy = np.mean(np.diff(blocks, axis=1) ** 2, axis=(1, 2))
    context = np.lib.stride_tricks.sliding_window_view(energy, 41)
    center = context[:, 20]
    floor = np.maximum(np.median(context, axis=1), 1e-7)
    hits = (center == context.max(axis=1)) & (center > 32 * floor)
    return [int((i + 20) * HOP + HOP // 2) for i in np.flatnonzero(hits)]


def screen(audio, peaks):
    """Exploratory power-ratio screen fitted on a single recording."""
    selected = []
    for peak in peaks:
        frame = audio[peak - FRAME // 2:peak + FRAME // 2]
        if len(frame) != FRAME:
            continue
        power = np.abs(np.fft.rfft(frame, axis=0)) ** 2
        low = power[:10].sum()
        high = power[30:].sum()
        if 0.01 * high < low < 0.63 * high:
            selected.append(peak)
    return selected


def suppress(audio, peaks, strength):
    """Subtract local spectral excess using overlap-add and a shared stereo mask."""
    if (audio.ndim != 2 or audio.shape[1] != 2 or not np.isfinite(audio).all()
            or strength not in (1, 2, 3)):
        raise ValueError('Expected finite stereo PCM and strength 1, 2 or 3')
    weight = (0.35, 0.60, 0.85)[strength - 1]
    window = np.hanning(FRAME + 1)[:-1, None]
    padding = 32 * HOP
    padded = np.pad(audio, ((padding, padding), (0, 0)))
    delta = np.zeros_like(padded, dtype=np.float64)
    used = set()
    for peak in sorted(set(peaks)):
        if not isinstance(peak, (int, np.integer)) or not 0 <= peak < len(audio):
            raise ValueError('Invalid peak position')
        anchor = padding + round(peak / HOP) * HOP
        starts = anchor + np.arange(-26, 27) * HOP - FRAME // 2
        frames = np.stack([padded[i:i + FRAME] for i in starts])
        spectrum = np.fft.rfft(frames * window, axis=1)
        power = np.mean(np.abs(spectrum) ** 2, axis=2)
        background = np.maximum(np.median(power[:14], axis=0),
                                np.median(power[-10:], axis=0))
        for index in range(22, 41):
            start = starts[index]
            if start in used:
                continue
            used.add(start)
            excess = np.clip(1 - 2 * background / (power[index] + 1e-12), 0, 1)
            # Keep bass and taper the transition between 500 Hz and 1.5 kHz.
            excess *= np.clip((np.arange(len(excess)) - 10) / 20, 0, 1)
            removed = np.fft.irfft(spectrum[index] * excess[:, None], axis=0)
            # Periodic Hann with quarter-window hops has squared overlap 1.5.
            delta[start:start + FRAME] += removed * window / 1.5
    return (audio - weight * delta[padding:padding + len(audio)]).astype(np.float32)


if __name__ == '__main__':
    import argparse
    import json
    from pathlib import Path

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('pcm', type=Path, help='48 kHz interleaved stereo f32le')
    parser.add_argument('output', type=Path, help='new local audition directory')
    args = parser.parse_args()
    audio = np.fromfile(args.pcm, dtype='<f4').reshape(-1, 2)
    if not len(audio) or not np.isfinite(audio).all():
        parser.error('Expected nonempty finite stereo PCM')
    raw = proposals(audio)
    selected = screen(audio, raw)
    args.output.mkdir(parents=True)
    (args.output / 'peaks.json').write_text(json.dumps({'raw': raw, 'screened': selected}))
    for level in (1, 2, 3):
        output = suppress(audio, selected, level)
        output.astype('<f4').tofile(args.output / f'level-{level}.f32')
