"""Host-only experiment; no production Android inference or release."""
import argparse
import json
import itertools
import math
import time
import zipfile
from pathlib import Path

import numpy as np

RATE = 16000
WINDOW = 15600
HOP = WINDOW // 2

def eligible(clap, protected, threshold=0.45, margin=0.15):
    return (math.isfinite(clap) and math.isfinite(protected)
            and clap >= threshold and clap - protected >= margin)

def subtract_estimates(mix, estimated, gates):
    mix = np.asarray(mix, dtype=np.float32)
    estimated = np.asarray(estimated, dtype=np.float32)
    gates = np.asarray(gates, dtype=np.float32)
    if (mix.ndim != 1 or not mix.size or estimated.ndim != 2
            or estimated.shape != gates.shape or estimated.shape[1] != mix.size
            or not all(np.isfinite(x).all() for x in (mix, estimated, gates))
            or (gates < 0).any() or (gates > 1).any()):
        raise ValueError("Invalid audio, estimates, or gates")
    return mix - np.sum(estimated * gates, axis=0, dtype=np.float32)

def error_snr_db(wanted, output):
    wanted = np.asarray(wanted, dtype=np.float64)
    output = np.asarray(output, dtype=np.float64)
    if wanted.shape != output.shape or not wanted.size:
        raise ValueError("Mismatched reference/output")
    power = np.sum(wanted ** 2)
    error = np.sum((wanted - output) ** 2)
    if power <= 0 or not math.isfinite(power) or not math.isfinite(error):
        raise ValueError("Invalid reference/output")
    return math.inf if error == 0 else 10 * math.log10(power / error)

def oracle_subset_snr_db(wanted, mix, estimates):
    """Diagnostic only: chooses an ideal stem subset using unavailable ground truth."""
    wanted = np.asarray(wanted, dtype=np.float64)
    mix = np.asarray(mix, dtype=np.float64)
    estimates = np.asarray(estimates, dtype=np.float64)
    if (wanted.ndim != 1 or wanted.shape != mix.shape or estimates.ndim != 2
            or estimates.shape[1] != wanted.size or not 1 <= len(estimates) <= 8
            or not all(np.isfinite(x).all() for x in (wanted, mix, estimates))):
        raise ValueError("Invalid oracle inputs")
    clap = mix - wanted
    choices = np.asarray(list(itertools.product([0, 1], repeat=len(estimates))))
    gram = estimates @ estimates.T
    errors = (clap @ clap - 2 * choices @ (estimates @ clap)
              + np.einsum("ni,ij,nj->n", choices, gram, choices))
    best = choices[errors.argmin()]
    return error_snr_db(wanted, mix - best @ estimates)

class Yamnet:
    def __init__(self, path, tf):
        with zipfile.ZipFile(path) as z:
            labels = z.read("yamnet_label_list.txt").decode().splitlines()
        self.claps = [labels.index(x) for x in ("Clapping", "Applause")]
        self.protected = [i for i, label in enumerate(labels) if
                          any(word in label.lower() for word in
                              ("speech", "singing", "music", "drum", "percussion", "guitar", "piano"))]
        self.interpreter = tf.lite.Interpreter(model_path=str(path), num_threads=2)
        self.interpreter.allocate_tensors()
        self.inp = self.interpreter.get_input_details()[0]
        self.out = self.interpreter.get_output_details()[0]
        if np.prod(self.inp["shape"]) != WINDOW or np.prod(self.out["shape"]) != len(labels):
            raise ValueError("Unexpected YAMNet model shape")

    def score(self, samples):
        self.interpreter.set_tensor(self.inp["index"], samples.reshape(self.inp["shape"]))
        self.interpreter.invoke()
        scores = self.interpreter.get_tensor(self.out["index"]).reshape(-1)
        return float(scores[self.claps].max()), float(scores[self.protected].max())

def gates_for_stems(stems, classifier, threshold=0.45, margin=0.15):
    gates = np.zeros_like(stems)
    # Overlap a raised-cosine weight; no blanket attenuation of the mixture.
    weights = np.hanning(WINDOW + 2)[1:-1].astype(np.float32)
    total_weight = np.zeros(stems.shape[1], dtype=np.float32)
    decisions = []
    for start in range(-HOP, stems.shape[1], HOP):
        left, right = max(start, 0), min(start + WINDOW, stems.shape[1])
        off = left - start
        w = weights[off:off + right - left]
        total_weight[left:right] += w
        for idx, stem in enumerate(stems):
            sample = np.zeros(WINDOW, dtype=np.float32)
            sample[off:off + right - left] = stem[left:right]
            clap, protected = classifier.score(sample)
            accepted = eligible(clap, protected, threshold, margin)
            decisions.append({"stem": idx, "start": start / RATE, "clap": clap,
                              "protected": protected, "accepted": accepted})
            if accepted:
                gates[idx, left:right] += w
    return np.clip(gates / total_weight, 0, 1), decisions

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--models", type=Path, required=True)
    inputs = parser.add_mutually_exclusive_group(required=True)
    inputs.add_argument("--fixture", type=Path,
                        help="npz keys wanted, clap; mono 16kHz normalized, equal-length <= 10s")
    inputs.add_argument("--pcm", type=Path,
                        help="unlabeled mono 16 kHz little-endian float32 of up to 10s")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    import tensorflow as tf

    references = {}
    if args.fixture:
        with np.load(args.fixture, allow_pickle=False) as fixture:
            wanted = np.asarray(fixture["wanted"], dtype=np.float32)
            clap = np.asarray(fixture["clap"], dtype=np.float32)
        if wanted.shape != clap.shape or not all(np.isfinite(x).all() for x in (wanted, clap)):
            raise ValueError("Expected matching finite reference stems")
        references = {"wanted": wanted, "clap": clap}
        mix = wanted + clap
    else:
        mix = np.fromfile(args.pcm, dtype="<f4")
    if (mix.ndim != 1 or not 0 < mix.size <= 10 * RATE
            or not np.isfinite(mix).all() or np.abs(mix).max() > 1):
        raise ValueError("Expected normalized finite mono 16 kHz audio of up to 10 seconds")

    graph = tf.Graph()
    with graph.as_default():
        saver = tf.compat.v1.train.import_meta_graph(str(args.models / "inference.meta"), clear_devices=True)
    classifier = Yamnet(args.models / "yamnet.tflite", tf)
    config = tf.compat.v1.ConfigProto(intra_op_parallelism_threads=2, inter_op_parallelism_threads=2)
    with tf.compat.v1.Session(graph=graph, config=config) as session:
        saver.restore(session, str(args.models / "model.ckpt-3547330"))
        start = time.monotonic()
        estimates = session.run(graph.get_tensor_by_name("denoised_waveforms:0"),
                                {graph.get_tensor_by_name("input_audio/receiver_audio:0"):
                                 mix.reshape(1, 1, -1)})[0]
        gates, decisions = gates_for_stems(estimates, classifier)
        output = subtract_estimates(mix, estimates, gates)
        seconds = time.monotonic() - start
    args.output.mkdir(parents=True, exist_ok=True)
    np.savez(args.output / "pcm.npz", mixture=mix, separated=estimates,
             output=output, gates=gates, **references)
    def printable(x):
        return x if math.isfinite(x) else "infinite"
    result = {"source_seconds": mix.size / RATE, "processing_seconds": seconds,
              "accepted_windows": sum(d["accepted"] for d in decisions),
              "decisions": decisions}
    if references:
        result.update(input_error_snr_db=printable(error_snr_db(wanted, mix)),
                      output_error_snr_db=printable(error_snr_db(wanted, output)),
                      oracle_subset_snr_db=printable(oracle_subset_snr_db(wanted, mix, estimates)))
    (args.output / "metrics.json").write_text(json.dumps(result, indent=2) + "\n")
    print(json.dumps({k: v for k, v in result.items() if k != "decisions"}))

if __name__ == "__main__":
    main()
