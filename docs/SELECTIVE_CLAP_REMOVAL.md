# Selective hand-clap removal (#64) — research gate

Status: research only; no production UI or claim of selective removal until quality and Android gates pass. Existing DeepFilterNet3 remains untouched.

## User requirements
Remove only incidental hand claps. Preserve music, singing, speech, stereo, timeline and video/metadata. A clap that is deliberately part of the music may be acoustically indistinguishable from an incidental clap. Prefer leaving ambiguous events unchanged to damaging wanted sound. No blanket gain or speech-only denoiser.

## Candidates (upstream evidence)
- [AudioSep](https://github.com/Audio-AGI/AudioSep): text-conditioned separation, but [official hosted checkpoint](https://huggingface.co/spaces/Audio-AGI/AudioSep/tree/main/checkpoint) is 1.26 GB before additional query encoder. Unsuitable as-is.
- [SAM Audio](https://github.com/facebookresearch/sam-audio): target and residual separation; gated weights, SAM License, [small converted fp16 weights](https://huggingface.co/audioghostai/sam-audio-small) still ~992 MB. Not selected.
- [FUSS](https://github.com/google-research/sound-separation/tree/master/models/dcase2020_fuss_baseline): multi-source separator, [102.3 MB archive](https://zenodo.org/records/3743844). Download returned HTTP 403 in this environment.
- [MixIT](https://github.com/google-research/sound-separation/tree/master/models/neurips2020_mixit): general source separation, YFCC100M checkpoint explicitly Apache-2.0; public Google Cloud listing gives inference.meta 2,664,807 bytes, checkpoint data 108,779,548 bytes, index 16,823 bytes. Training checkpoint size is not final inference weight size. Candidate for a host experiment.
- [YAMNet](https://developers.google.com/edge/mediapipe/solutions/audio/audio_classifier): 16 kHz, 0.975 s classification windows, 521 classes, MediaPipe TFLite asset 4,126,810 bytes. Model is a classifier, not a separator. Test whether scores identify clap-dominant separated stems without selecting speech, music or drums. Model variant license/ontology notices must be confirmed before packaging.
- A similarly named [remove-claps repository](https://github.com/reynardo-tjhin/remove-claps) cuts time ranges, not overlapping sources; no reuse.

## Prototype
1. On development host only: compare an unchanged reference with a separator + conservative clap classifier gate. Do not remove an entire time interval; subtract only the approved estimated clap contribution. A mono 16 kHz experiment is not a stereo/full-band implementation.
2. Use no-clap, speech+clap, music+clap, percussion confounders; preserve source length. Evaluate with isolated, authorized reference stems: mixture = wanted + clap. Measure residual error vs wanted, distortion on no-clap inputs and audibly inspect. A synthetic-only test is a smoke test, not a quality acceptance.
3. If quality passes, export fixed inference graph, verify redistributable weights and notices, evaluate Rust runtime support, model/APK size, peak RSS/PSS, realtime factor and stereo full-band reconstruction; fail closed on ambiguity. No Android model download at runtime.
4. Requirements for production: independent strength setting, same-interval A/B, progress/cancel, bounded memory, original video stream copy and metadata preservation. Do not use RNNoise. Existing audio enhancement stays independent.

## Release gate
No app/version changes for an unvalidated prototype. Record actual model results, failures, and measurements in #64 before deciding on production implementation. Real-device checks are required; no claims of complete separation when two sources overlap.

## Second experiment protocol

Reuse the same cached MixIT stems for each gate. Compare YAMNet with a small linear classifier and a reference-based classifier that scores similarity to labeled clap and protected examples. Both candidates use relative spectral and temporal energy features. The reference-based candidate selects existing stems; it does not condition the separator itself. Keep recording sessions disjoint across reference/training, threshold tuning, and evaluation. Include isolated incidental claps, speech, singing, drums (particularly snare), and musical claps in reference and evaluation sets. Label musical claps as protected and leave ambiguous cases for listening review.

Use isolated wanted and clap stems for controlled mixtures. Report changes in error SNR, accepted windows, rejected true claps, and changed samples on clean fixtures. Use the private clip for annotated listening and timestamp-level false edits; without isolated stems it cannot provide error SNR or an oracle score. Compare the same intervals at matched playback level. A candidate must reduce audible incidental claps across held-out sessions, leave clean fixtures unchanged, and pass listening checks for retained music, drums, singing, and speech before Android integration. Record thresholds and any failing clips as well as aggregate measurements.

Keep reference WAV/PCM, private audio, cached results and A/B files outside the checkout. For local excerpt extraction use `ffmpeg -ss START -i LOCAL_VIDEO -t SECONDS -map 0:a:0 -vn -ac 1 -ar 16000 -f f32le LOCAL_EXCERPT.f32`, where SECONDS is at most 10 for the current probe. This mono test does not verify production stereo, video copy, or metadata handling.

For the controlled mixtures, first create `pcm.npz` with `clap_probe.py` below. For unlabeled excerpts, pass `--pcm LOCAL_EXCERPT.f32` in place of `--fixture`; use normalized input with peaks at or below 1. Run `python research/clap_removal/candidate_gates.py --cache LOCAL_CACHE/pcm.npz --clap LOCAL_REFS/clap.f32 --protected LOCAL_REFS/snare.f32 LOCAL_REFS/speech.f32 --threshold 0.75 --margin 0.50`. Each reference must contain exactly 15,600 mono 16 kHz float32 samples. Pass multiple recordings for each class. Choose thresholds using the tuning split before evaluating held-out material. Scores are uncalibrated and complementary, so the margin acts as a second lower bound on the clap score. The command prints metrics and candidate acceptance counts. `--output LOCAL_LISTEN_DIR` also writes candidate PCM and timestamp-level decision JSON. Unlabeled caches omit reference-dependent scores.

## Host results — exploratory test with user recordings

The edited recording was initially treated as a protected control. The user confirmed that the excerpt contains claps. The previous negative-control interpretation is withdrawn. The event times are unlabeled. The earlier run incorrectly used overlapping 0.975 s windows from its first 8 s as negative references. Unlabeled test inputs were ten nonoverlapping excerpts from the remainder (73.61 s total). The positive template was the CC0 Simple Clap below; for nine separate controlled music mixtures, the other CC0 recording was centered with its largest absolute sample one-quarter into a 0.975 s window and added at 1.25, 3.50, and 6.10 s in each 8 s excerpt. The added clap peaked at 0.45; wanted PCM used a gain of 0.70 and both signals were jointly scaled where needed to keep the mix peak at or below 0.99. Candidates used 0.75 score and 0.50 margin; YAMNet used the original gate. The excerpt and references come from the same music session, and the same added clap recording was used in all nine mixtures, so this is an exploratory test.

| Gate | Unlabeled excerpts with changed PCM | Changed samples, equivalent duration | Added-clap mixtures with higher error SNR | Error SNR change, mean / worst |
|---|---:|---:|---:|---:|
| MixIT + YAMNet | 0 / 10 | 0.00 s | 0 / 9 | 0.00 / 0.00 dB |
| MixIT + linear gate | 6 / 10 | 14.03 s | 0 / 9 | −0.18 / −1.57 dB |
| MixIT + reference gate | 6 / 10 | 8.19 s | 0 / 9 | −0.01 / −0.06 dB |

The whole-stem oracle gained +3.74 to +9.27 dB on the nine controlled music mixtures. On seven 8 s excerpts chosen from the original recordings using raw YAMNet scores, the three gates changed 2, 5, and 4 excerpts respectively. These are model-selected excerpts without human event annotations or isolated originals, so the counts do not measure real-event precision, recall, attenuation, or listening quality. Same-gain WAV comparisons were retained locally for review. Media, model checkpoints, and per-recording decision logs stayed outside the checkout.

On a Windows CPU host with TensorFlow CPU 2.20.0 and Python 3.11, MixIT plus all three gates took 56.13 s for 145.61 s of input (0.39× input duration, excluding model load). A sampled peak process working set was about 576 MiB. RTX GPUs were unavailable on the executing host. The checked MixIT graph and training checkpoint are about 106.3 MiB together; the YAMNet file is about 3.94 MiB. The MixIT checkpoint's Apache-2.0 license was checked. YAMNet packaging notices and redistribution terms still require review before shipping. These measurements cover host assets and execution. Android/Rust compatibility, PSS, processing time, APK growth, stereo listening, video stream copy and metadata are unverified.

**Release gate failed.** The two new gates modify unlabeled audio and provide no improvement on the controlled music mixtures. YAMNet leaves those mixtures unchanged. Retain the draft and collect event annotations and independent clap/percussion examples before choosing a production classifier or a query-conditioned separator.

## Stereo local mask experiment

Separate event identification from suppression. Estimate background power from both sides of a proposed peak and attenuate excess power with shared stereo gains. Compare three strengths on known mixtures. Count responses on speech and percussion controls. Compare raw transient proposals with a low/high frequency power ratio filter to reject bass-heavy drum hits and high-frequency speech bursts. Automatic proposals are for audition only. Keep private timestamps local.

### Stereo results and reproduction

Extract a short excerpt via `ffmpeg -i LOCAL_VIDEO -map 0:a:0 -vn -ar 48000 -ac 2 -f f32le stereo.f32`. Run `python research/clap_removal/local_mask.py stereo.f32 NEW_LOCAL_DIRECTORY`. Peak indices are stereo frame numbers. The three outputs use 35%, 60% and 85% subtraction of estimated excess with a shared gain over both channels. This offline Python probe holds the entire excerpt in memory.

The detector compares 5 ms first-difference energy against its local median (32×), then screens 20 ms attacks by the ratio of power below 500 Hz to power at and above 1.5 kHz (0.01–0.63). These limits were selected after inspecting the private excerpt and a synthetic speech example. All ten raw proposals on the clap-containing excerpt survived. Approximately 1.35% of stereo frames changed. Event precision and recall remain unknown.

Measured change in error SNR (dB) relative to the base track, using automatically screened peaks:

| Base | Injected recording | Weak | Medium | Strong |
|---|---|---:|---:|---:|
| Synthetic speech | Simple Clap | +0.68 | +1.04 | +1.24 |
| Synthetic speech | Room claps | 0.00 | 0.00 | 0.00 |
| Private stereo excerpt | Simple Clap | +2.29 | +3.54 | +3.81 |
| Private stereo excerpt | Room claps | +0.40 | +0.48 | +0.37 |

For these diagnostic mixtures use 8 seconds of 48 kHz SLT speech (same text below, duplicated channels) or 8 seconds of private stereo at gain 0.70. Linearly interpolate the two 16 kHz CC0 recordings to 48 kHz, normalize each to peak 0.45 and inject equally into both channels. Place Simple Clap at 1, 3 and 6 seconds, or use the first 8 seconds of room claps. The private base already contains claps. This metric rewards preserving everything in that base, including native claps, and measures only the added signal test. It cannot quantify native clap suppression.

**Rejected for automatic use.** On three further synthetic speech clips (kal, awb, rms) 7 of 27 raw proposals survived. In a seeded synthetic percussion check, 16 decaying noise bursts with a 180 Hz body at amplitude 0.22 were all rejected, but reducing the body to 0.10 passed all 16. No real snare or isolated singing control has passed verification. The model-free mask can support local audition of manually reviewed events. A production detector remains unresolved.

## Host results — first experiment (2027-01-01 JST)
Both real models loaded and executed locally (network not used for inference). MixIT emits 8 mono sources at 16 kHz; YAMNet input [15600], output [1,521]. The 8.3-second source clips took 4.28–6.29 seconds including separation/classification, excluding load, on the host. Full Python process peak RSS was 984,148–987,728 KiB (about 961–965 MiB); **not** Android/Rust PSS. No Android APK built or size increase measured.

| Fixture | Mixture error SNR | Automatic result | Oracle subset result |
|---|---:|---:|---:|
| Synthetic speech + real isolated claps | 9.87 dB | 9.87 dB | 25.90 dB |
| Synthetic speech + real room claps | 9.27 dB | 9.27 dB | 24.47 dB |
| Nonmusical tonal/transient test signal + real isolated claps | 9.70 dB | 9.70 dB | 13.14 dB |
| Clean synthetic speech | exact reference | PCM identical | exact reference |
| Clean tonal/transient test signal | exact reference | PCM identical | exact reference |

Error SNR = 10 log10(energy(wanted) / energy(output − wanted)); higher is better. Oracle subset chooses among 256 stem subsets using the actual isolated target reference, unavailable in production. It is a diagnostic ceiling for binary whole-stem selection, **not achieved automatic performance**.

The conservative YAMNet gate (clap score ≥0.45 and protected-class margin ≥0.15) selected zero windows in all five fixtures. Even isolated clap1 often scores Hands or Slap, smack higher than Clapping; room clap2 scores Chop/wood or other non-clap classes. Lowering thresholds to 0.05/0.02 on these same examples changed speech_single from 9.87 to 11.28 dB but left the room and tonal examples unchanged. An exploratory 0.01/0 margin gives 13.21 and 9.59 dB for speech_single and speech_room, respectively; this is in-sample threshold tuning, not an accepted setting. No actual music test or realistic snare/other transient negative set yet. FSD-SINet official models are [CC BY-NC-SA 4.0](https://essentia.upf.edu/models.html), unsuitable for permissive distribution without separate license; the binary clap-detection repository's fully connected layer alone has ~33.6M weights and linked weights licensing was not verified.

**Decision: not ready to release.** MixIT shows a useful separation ceiling, but the sound-event identity is a bottleneck. Evaluate a dedicated compact clap classifier or exemplar-conditioned source selection with held-out clap recordings plus speech, actual original/authorized music and real percussion confounders. The next model must demonstrate actual automatic attenuation and preserve the wanted sources; do not expose a no-op or generic transient suppressor as hand-clap removal.

### Reproduce
- Host Python 3.12, numpy 2.2.6, tensorflow-cpu 2.20.0, FFmpeg with flite. Use an isolated environment. Run `python -m unittest discover -s research/clap_removal -v` (no models required; six passed locally). Model probe runs offline after acquisition.
- Public MixIT files from `https://storage.googleapis.com/gresearch/sound_separation/yfcc100m_mixit_model_checkpoint/`: `inference.meta` SHA256 02a84d54275b9d8d9533a7ebe51dfcd4dfb0707e0404835187002c3bb31e704d; `model.ckpt-3547330.index` 6e03079c149e68f80ac247551f4f10414a0b2443579d2ca3dd4557147a53bf15; `model.ckpt-3547330.data-00000-of-00001` a22a5b50ebe17839dcdb769159b349a83638edec9818f406ad143a6e98d5898d. Preserve accompanying LICENSE/README. Download verified with GCS size and MD5; hashes recorded here.
- YAMNet: `https://storage.googleapis.com/mediapipe-models/audio_classifier/yamnet/float32/1/yamnet.tflite`, SHA256 4d8b4a53282dc83ef04e3e7dbc4fbc98082e34e44ed798e16c3a0cdd4c584faf.
- CC0 recordings: [Simple Clap by LordMelchior](https://freesound.org/people/LordMelchior/sounds/213919/) public HQ preview SHA256 c9f7928be3ac16fe109a995b4815e3813b2a188d1434cf718f45e70a14cf391d; [handclap by hanszh](https://freesound.org/people/hanszh/sounds/753483/) public HQ preview SHA256 9f4fc0b88ef2b421486299b06b2ed0ff90e9c5663f2bf9f2f2fe3b6b268e4fa9. No recording or weights committed. Convert the two authorized local audio files with FFmpeg: `ffmpeg -i clap.mp3 -ar 16000 -ac 1 -f f32le clap.f32`.
- Original test speech: `ffmpeg -f lavfi -i "flite=text='This is a test of the audio editing feature. The voice should remain clear when a person claps in the room. Listen carefully to the original speech.':voice=slt" -ar 16000 -ac 1 -f f32le speech.f32`.
- Run `python research/clap_removal/prepare_fixtures.py --speech speech.f32 --single clap1.f32 --room clap2.f32 --output fixtures`; verified reproduced arrays exactly. For each fixture run `python research/clap_removal/clap_probe.py --models models --fixture fixtures/speech_single.npz --output results/speech_single`. Results include diagnostic estimates and gate decisions for inspection. Do not upload user material or generated PCM to the repository.
