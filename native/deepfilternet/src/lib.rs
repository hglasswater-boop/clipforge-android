use anyhow::{ensure, Context, Result};
use df::tract::{DfParams, DfTract, RuntimeParams};
use jni::objects::{JFloatArray, JObject};
use jni::sys::{jfloat, jint, jlong};
use jni::JNIEnv;
use ndarray::Array2;
use std::cell::RefCell;
use std::collections::HashMap;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::{AtomicI64, Ordering};

#[cfg(test)]
mod tests;

struct Stream {
    model: DfTract,
    samples: Vec<f32>,
    input: Array2<f32>,
    output: Array2<f32>,
}

impl Stream {
    fn new(channels: jint, limit: f32) -> Result<Self> {
        ensure!(matches!(channels, 1 | 2), "expected mono or stereo");
        ensure!((0.01..=100.).contains(&limit), "invalid attenuation limit");
        let params = RuntimeParams::default_with_ch(channels as usize).with_atten_lim(limit);
        let model = DfTract::new(DfParams::default(), &params)?;
        ensure!(model.sr == 48000, "unexpected model sample rate");
        let shape = (model.ch, model.hop_size);
        Ok(Self {
            model,
            samples: vec![0.; shape.0 * shape.1],
            input: Array2::zeros(shape),
            output: Array2::zeros(shape),
        })
    }

    fn delay(&self) -> usize {
        self.model.fft_size - self.model.hop_size + self.model.lookahead * self.model.hop_size
    }

    fn process(&mut self) -> Result<()> {
        for (dst, &x) in self.input.view_mut().reversed_axes().iter_mut().zip(&self.samples) {
            ensure!(x.is_finite(), "non-finite PCM input");
            *dst = x;
        }
        self.model.process(self.input.view(), self.output.view_mut())?;
        for (dst, &x) in self.samples.iter_mut().zip(self.output.t().iter()) {
            ensure!(x.is_finite(), "non-finite model output");
            *dst = x;
        }
        Ok(())
    }
}

// Keep Tract state on its originating thread. Java receives an ID, never a pointer.
thread_local! {
    static STREAMS: RefCell<HashMap<jlong, Stream>> = RefCell::new(HashMap::new());
}
static NEXT_ID: AtomicI64 = AtomicI64::new(1);

fn with_stream<T>(id: jlong, f: impl FnOnce(&mut Stream) -> Result<T>) -> Result<T> {
    STREAMS.with(|streams| {
        let mut streams = streams.borrow_mut();
        f(streams.get_mut(&id).context("invalid stream or wrong thread")?)
    })
}

fn call<T: Default>(mut env: JNIEnv, f: impl FnOnce(&mut JNIEnv) -> Result<T>) -> T {
    let result = catch_unwind(AssertUnwindSafe(|| f(&mut env)))
        .unwrap_or_else(|_| Err(anyhow::anyhow!("DeepFilterNet panic")));
    match result {
        Ok(value) => value,
        Err(error) => {
            if matches!(env.exception_check(), Ok(false)) {
                let _ = env.throw_new("java/lang/IllegalStateException", error.to_string());
            }
            T::default()
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_app_clipforge_media_DeepFilterNetNative_create(
    env: JNIEnv, _: JObject, channels: jint, attenuation: jfloat,
) -> jlong {
    call(env, |_| {
        let stream = Stream::new(channels, attenuation)?;
        let id = NEXT_ID.fetch_add(1, Ordering::Relaxed);
        STREAMS.with(|streams| streams.borrow_mut().insert(id, stream));
        Ok(id)
    })
}

#[no_mangle]
pub extern "system" fn Java_app_clipforge_media_DeepFilterNetNative_hopSize(
    env: JNIEnv, _: JObject, id: jlong,
) -> jint {
    call(env, |_| with_stream(id, |s| Ok(s.model.hop_size as jint)))
}

#[no_mangle]
pub extern "system" fn Java_app_clipforge_media_DeepFilterNetNative_delaySamples(
    env: JNIEnv, _: JObject, id: jlong,
) -> jint {
    call(env, |_| with_stream(id, |s| Ok(s.delay() as jint)))
}

#[no_mangle]
pub extern "system" fn Java_app_clipforge_media_DeepFilterNetNative_process(
    env: JNIEnv, _: JObject, id: jlong, input: JFloatArray, output: JFloatArray,
) {
    call(env, |env| {
        with_stream(id, |stream| {
            let len = stream.samples.len() as jint;
            ensure!(
                env.get_array_length(&input)? == len && env.get_array_length(&output)? == len,
                "expected one interleaved hop"
            );
            env.get_float_array_region(&input, 0, &mut stream.samples)?;
            stream.process()?;
            env.set_float_array_region(&output, 0, &stream.samples)?;
            Ok(())
        })
    })
}

#[no_mangle]
pub extern "system" fn Java_app_clipforge_media_DeepFilterNetNative_destroy(
    env: JNIEnv, _: JObject, id: jlong,
) {
    call(env, |_| {
        STREAMS.with(|streams| streams.borrow_mut().remove(&id))
            .context("invalid stream or wrong thread")?;
        Ok(())
    })
}
