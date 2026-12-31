# DeepFilterNet3 JNI experiment (#59)

This crate is isolated from Gradle. The upstream current README explicitly licenses code and model weights under MIT or Apache-2.0; the model blob is identical to the pinned v0.5.6 blob (1c4f4ffe1015fbb4541433cf291234ca32338871). The preparation step retains both notices. Transitive licenses, device performance and audio quality still require review before distribution.

From this directory run `bash prepare.sh`, then `cargo test --release`. Cargo resolves transitive versions on the first run. Retain and review Cargo.lock before promotion. For an Android build, install cargo-ndk, configure ANDROID_NDK_HOME, add the aarch64-linux-android Rust target and run `cargo ndk -t arm64-v8a -p 26 build --locked --release`. The result is target/aarch64-linux-android/release/libclipforge_df.so. No APK is modified.

Use System.loadLibrary("clipforge_df") and app.clipforge.media.DeepFilterNetNative. Use the same JVM thread from create through destroy, with one handle per stream. Pass 1 or 2 channels at 48000 Hz and a positive attenuation limit in dB (0.01 through 100). Each process call reads and writes exactly hopSize(handle) interleaved sample frames as normalized FloatArrays. Both hopSize and delaySamples count samples per channel. Pad the last hop with zeros, feed zero hops while draining, discard the first delaySamples frames and retain exactly the original length. On IllegalStateException, abort the stream. Always destroy the handle in finally.

The pinned v0.5.6 process function skips state updates for low-energy hops. prepare.sh removes just that shortcut in a local checkout so silence advances model lookahead and STFT overlap, including during the final drain. Tests exercise the embedded model with a pulse followed by silence.
