import unittest

import numpy as np

from candidate_gates import CandidateGate, features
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
