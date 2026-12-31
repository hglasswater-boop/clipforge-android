"""Prepare short host fixtures from local authorized recordings, no downloads."""
import argparse
from pathlib import Path
import numpy as np

RATE = 16000

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--speech", type=Path, required=True)
    p.add_argument("--single", type=Path, required=True)
    p.add_argument("--room", type=Path, required=True)
    p.add_argument("--output", type=Path, required=True)
    a = p.parse_args()
    def load(path, peak):
        x = np.fromfile(path, dtype="<f4")
        if not x.size or not np.isfinite(x).all() or not np.abs(x).max():
            raise ValueError(f"Invalid audio at {path}")
        return x / np.abs(x).max() * peak
    speech = load(a.speech, 0.35)
    n = speech.size
    if not 7.5 * RATE <= n <= 10 * RATE:
        raise ValueError("Expected 7.5–10 second speech fixture")
    event = load(a.single, 0.6)
    single = np.zeros(n, dtype=np.float32)
    for t in [1.1, 2.9, 4.3, 6.6]:
        start = int(t * RATE)
        length = min(event.size, n - start)
        single[start:start + length] += event[:length]
    room = np.zeros(n, dtype=np.float32)
    recording = np.fromfile(a.room, dtype="<f4")[:n]
    if not recording.size or not np.isfinite(recording).all() or not np.abs(recording).max():
        raise ValueError("Invalid room recording")
    room[:recording.size] = recording / np.abs(recording).max() * 0.6
    t = np.arange(n) / RATE
    rng = np.random.default_rng(64)
    tone = (0.10 * np.sin(2 * np.pi * 220 * t) + 0.06 * np.sin(2 * np.pi * 363 * t)).astype(np.float32)
    for start in np.arange(0.35, min(8, n / RATE), 0.45):
        pos = int(start * RATE)
        length = min(1400, n - pos)
        tone[pos:pos + length] += 0.18 * rng.normal(size=length).astype(np.float32) * np.exp(-np.arange(length) / 180)
    a.output.mkdir(parents=True, exist_ok=True)
    for name, wanted, clap in [
        ("speech_single", speech, single), ("speech_room", speech, room),
        ("clean_speech", speech, np.zeros(n, np.float32)),
        ("clean_tonal_transients", tone, np.zeros(n, np.float32)),
        ("tonal_single", tone, single),
    ]:
        peak = np.abs(wanted + clap).max()
        gain = min(1.0, 0.95 / peak)
        np.savez(a.output / (name + ".npz"), wanted=wanted * gain, clap=clap * gain)

if __name__ == "__main__":
    main()
