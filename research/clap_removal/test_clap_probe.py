import unittest
import numpy as np
from clap_probe import eligible, subtract_estimates, error_snr_db, oracle_subset_snr_db

class ClapProbeTest(unittest.TestCase):
    def test_ambiguous_or_nonclap_is_rejected(self):
        self.assertFalse(eligible(0.25, 0.01))
        self.assertFalse(eligible(0.8, 0.72))
        self.assertFalse(eligible(float('nan'), 0.0))
        self.assertFalse(eligible(0.8, float('nan')))
        self.assertTrue(eligible(0.85, 0.2))

    def test_no_selected_stem_preserves_pcm_exactly(self):
        mix = np.array([0.1, -0.2, 0.3], dtype=np.float32)
        est = np.ones((2, 3), dtype=np.float32)
        np.testing.assert_array_equal(subtract_estimates(mix, est, np.zeros_like(est)), mix)

    def test_subtract_only_selected_component(self):
        wanted = np.array([0.1, -0.2, 0.3], dtype=np.float32)
        clap = np.array([0.0, 0.5, 0.0], dtype=np.float32)
        estimates = np.stack([wanted, clap])
        gates = np.stack([np.zeros(3), np.ones(3)])
        np.testing.assert_allclose(subtract_estimates(wanted + clap, estimates, gates), wanted, atol=1e-7)

    def test_invalid_inputs_fail(self):
        mix = np.zeros(3, dtype=np.float32)
        with self.assertRaises(ValueError):
            subtract_estimates(mix, np.zeros((2, 4)), np.zeros((2, 4)))
        with self.assertRaises(ValueError):
            subtract_estimates(mix, np.zeros((2, 3)), np.full((2, 3), 1.1))
        with self.assertRaises(ValueError):
            subtract_estimates(mix, np.full((2, 3), np.nan), np.zeros((2, 3)))

    def test_oracle_subset_uses_reference_only_for_evaluation(self):
        wanted = np.array([1.0, -1.0, 0.5])
        clap = np.array([0.0, 0.4, 0.0])
        mix = wanted + clap
        estimates = np.stack([wanted, clap])
        self.assertGreater(oracle_subset_snr_db(wanted, mix, estimates), 100)

    def test_error_metric_detects_damage_and_improvement(self):
        wanted = np.array([1.0, -1.0])
        self.assertAlmostEqual(error_snr_db(wanted, wanted + 0.1), 20)
        self.assertGreater(error_snr_db(wanted, wanted + 0.01),
                           error_snr_db(wanted, wanted + 0.1))
        self.assertEqual(error_snr_db(wanted, wanted), float('inf'))

if __name__ == '__main__':
    unittest.main()
