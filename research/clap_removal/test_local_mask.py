import unittest

import numpy as np

from local_mask import proposals, screen, suppress


class LocalMaskTests(unittest.TestCase):
    def setUp(self):
        self.audio = np.zeros((48000, 2), np.float32)
        self.audio[24000] = [0.8, 0.4]

    def test_no_events_and_silence(self):
        np.testing.assert_array_equal(suppress(self.audio, [], 3), self.audio)
        self.assertEqual(proposals(np.zeros_like(self.audio)), [])

    def test_local_stereo_and_strength(self):
        peaks = proposals(self.audio)
        self.assertEqual(len(peaks), 1)
        previous = 0.8
        for strength in (1, 2, 3):
            out = suppress(self.audio, peaks, strength)
            self.assertLess(out[24000, 0], previous)
            previous = out[24000, 0]
            np.testing.assert_array_equal(out[:, 0], 2 * out[:, 1])
            np.testing.assert_array_equal(out[:21000], self.audio[:21000])
            np.testing.assert_array_equal(out[30000:], self.audio[30000:])

    def test_boundaries_and_duplicates(self):
        self.audio[0] = self.audio[-1] = 0.3
        out = suppress(self.audio, [0, 0, 47999], 2)
        np.testing.assert_array_equal(out, suppress(self.audio, [47999, 0], 2))
        self.assertTrue(np.isfinite(out).all())

    def test_screen_rejects_bass_and_treble_extremes(self):
        for frequency in (200, 6000):
            wave = np.sin(np.arange(48000) * 2 * np.pi * frequency / 48000)
            stereo = np.repeat(wave[:, None], 2, axis=1)
            self.assertEqual(screen(stereo, [24000]), [])

    def test_invalid_peak(self):
        with self.assertRaises(ValueError):
            suppress(self.audio, [-1], 2)
