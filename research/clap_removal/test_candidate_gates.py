import contextlib
import io
import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import numpy as np

from candidate_gates import CandidateGate, features, main
from clap_probe import WINDOW, gates_for_stems, subtract_estimates


class CandidateGateTests(unittest.TestCase):
    def setUp(self):
        rng = np.random.default_rng(64)
        self.transient = np.zeros(WINDOW, dtype=np.float32)
        self.transient[2000:2400] = rng.normal(0, 0.15, 400)
        self.tone = (0.2 * np.sin(np.arange(WINDOW) * 0.2)).astype(np.float32)

    def test_features_ignore_absolute_gain(self):
        np.testing.assert_allclose(features(self.transient), features(self.transient / 2))

    def test_candidates_reject_silence_and_preserve_protected_stem(self):
        for method in ('linear', 'reference'):
            with self.subTest(method=method):
                gate = CandidateGate([self.transient], [self.tone], method)
                self.assertGreater(gate.score(self.transient)[0], 0.5)
                self.assertLess(gate.score(self.tone)[0], 0.5)
                self.assertEqual(gate.score(np.zeros(WINDOW)), (0.0, 1.0))
                stems = self.tone[None, :]
                mask, _ = gates_for_stems(stems, gate, threshold=0.75, margin=0.5)
                np.testing.assert_array_equal(subtract_estimates(self.tone, stems, mask), self.tone)

    def test_reference_tie_is_ambiguous(self):
        gate = CandidateGate([self.tone], [self.tone], 'reference')
        self.assertEqual(gate.score(self.tone), (0.5, 0.5))

    def test_silent_reference_is_rejected(self):
        with self.assertRaises(ValueError):
            CandidateGate([np.zeros(WINDOW)], [self.tone], 'linear')

    def test_unlabeled_cache_exports_audio_without_reference_metrics(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            cache = root / 'pcm.npz'
            clap = root / 'clap.f32'
            protected = root / 'protected.f32'
            output = root / 'output'
            np.savez(cache, mixture=self.tone, separated=self.tone[None, :], output=self.tone)
            self.transient.astype('<f4').tofile(clap)
            self.tone.astype('<f4').tofile(protected)
            argv = ['candidate_gates.py', '--cache', str(cache), '--clap', str(clap),
                    '--protected', str(protected), '--threshold', '0.75', '--margin', '0.5',
                    '--output', str(output)]
            with patch('sys.argv', argv), contextlib.redirect_stdout(io.StringIO()) as stdout:
                main()
            report = json.loads(stdout.getvalue())
            self.assertNotIn('error_snr_db', report['yamnet'])
            for method in ('linear', 'reference'):
                self.assertEqual(report[method], {'accepted_windows': 0, 'changed_samples': 0})
                np.testing.assert_array_equal(np.fromfile(output / f'{method}.f32', dtype='<f4'),
                                              self.tone)
