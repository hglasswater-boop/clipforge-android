"""Compare host-only candidate gates against an unchanged MixIT stem cache."""
import argparse
import json
from pathlib import Path

import numpy as np

from clap_probe import RATE, WINDOW, error_snr_db, gates_for_stems, subtract_estimates

FRAME = 256
HOP = 128
BANDS = np.searchsorted(np.fft.rfftfreq(FRAME, 1 / RATE),
                        [0, 250, 500, 1000, 2000, 4000, 6000, 8001])


def features(samples):
    samples = np.asarray(samples, dtype=np.float64)
    if samples.shape != (WINDOW,) or not np.isfinite(samples).all():
        raise ValueError(f'Expected {WINDOW} finite mono PCM samples')
    if not np.any(samples):
        return None
    frames = np.lib.stride_tricks.sliding_window_view(samples, FRAME)[::HOP]
    power = np.abs(np.fft.rfft(frames * np.hanning(FRAME))) ** 2
    energy = power.sum(axis=1)
    band_power = np.add.reduceat(power, BANDS[:-1], axis=1)
    total = energy.sum()
    cumulative = np.cumsum(energy) / total
    duration = np.searchsorted(cumulative, 0.95) - np.searchsorted(cumulative, 0.05)
    return np.r_[np.sqrt(band_power.sum(axis=0) / total),
                 energy.max() / total, duration / len(energy)]


class CandidateGate:
    def __init__(self, claps, protected, method):
        if method not in ('linear', 'reference') or not len(claps) or not len(protected):
            raise ValueError('Expected a supported method and both reference classes')
        positive = [features(row) for row in claps]
        negative = [features(row) for row in protected]
        if any(row is None for row in positive + negative):
            raise ValueError('Reference examples must contain audio')
        self.positive = np.stack(positive)
        self.negative = np.stack(negative)
        self.method = method
        if method == 'linear':
            self.center = (self.positive.mean(axis=0) + self.negative.mean(axis=0)) / 2
            positive = (self.positive - self.center) / np.sqrt(len(claps))
            negative = (self.negative - self.center) / np.sqrt(len(protected))
            gram = positive.T @ positive + negative.T @ negative
            self.weights = np.linalg.solve(gram + 0.05 * np.eye(len(gram)),
                                           positive.mean(axis=0) * np.sqrt(len(claps))
                                           - negative.mean(axis=0) * np.sqrt(len(protected)))

    def score(self, samples):
        vector = features(samples)
        if vector is None:
            return 0.0, 1.0
        if self.method == 'linear':
            difference = (vector - self.center) @ self.weights
        else:
            positive = np.linalg.norm(self.positive - vector, axis=1).min()
            negative = np.linalg.norm(self.negative - vector, axis=1).min()
            difference = negative - positive
        score = float(np.clip(0.5 + difference / 2, 0, 1))
        return score, 1 - score


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--cache', type=Path, required=True, help='PCM NPZ from clap_probe.py')
    parser.add_argument('--clap', type=Path, nargs='+', required=True)
    parser.add_argument('--protected', type=Path, nargs='+', required=True)
    parser.add_argument('--threshold', type=float, required=True)
    parser.add_argument('--margin', type=float, required=True)
    parser.add_argument('--output', type=Path, help='local directory for candidate mono float32 and decisions')
    args = parser.parse_args()
    if not 0.5 < args.threshold <= 1 or not 0 < args.margin <= 1:
        parser.error('Expected threshold in (0.5, 1] and margin in (0, 1]')
    claps = [np.fromfile(path, dtype='<f4') for path in args.clap]
    protected = [np.fromfile(path, dtype='<f4') for path in args.protected]
    with np.load(args.cache, allow_pickle=False) as cache:
        wanted = cache.get('wanted')
        mixture, stems, yamnet = (cache[key] for key in ('mixture', 'separated', 'output'))

    def metrics(output):
        result = {'changed_samples': int(np.count_nonzero(output != mixture))}
        if wanted is not None:
            snr = error_snr_db(wanted, output)
            result['error_snr_db'] = snr if np.isfinite(snr) else 'infinite'
        return result

    report = {'mixture': metrics(mixture), 'yamnet': metrics(yamnet),
              'threshold': args.threshold, 'margin': args.margin}
    for method in ('linear', 'reference'):
        classifier = CandidateGate(claps, protected, method)
        gates, decisions = gates_for_stems(stems, classifier, args.threshold, args.margin)
        output = subtract_estimates(mixture, stems, gates)
        report[method] = metrics(output)
        report[method]['accepted_windows'] = sum(row['accepted'] for row in decisions)
        if args.output:
            args.output.mkdir(parents=True, exist_ok=True)
            output.astype('<f4').tofile(args.output / f'{method}.f32')
            (args.output / f'{method}.json').write_text(json.dumps(decisions, indent=2) + '\n')
    print(json.dumps(report, indent=2, allow_nan=False))


if __name__ == '__main__':
    main()
