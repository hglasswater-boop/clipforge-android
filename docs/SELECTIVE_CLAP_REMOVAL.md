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
