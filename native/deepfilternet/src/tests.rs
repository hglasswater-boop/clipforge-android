use super::*;

#[test]
fn invalid_streams_are_rejected_before_model_load() {
    for (channels, limit) in [(0, 12.), (3, 12.), (1, f32::NAN), (2, 0.)] {
        assert!(Stream::new(channels, limit).is_err());
    }
}

#[test]
fn embedded_model_drains_delayed_audio_through_silence() -> Result<()> {
    for channels in [1, 2] {
        // A low attenuation limit makes the delayed pulse dominate the output.
        let mut stream = Stream::new(channels, 1.)?;
        let hop = stream.model.hop_size;
        assert_eq!(hop, 480);
        assert!(stream.delay() >= hop);
        let channel = channels as usize - 1;
        let pulse = hop - 10;
        stream.samples[pulse * channels as usize + channel] = 0.5;
        let mut output = Vec::new();
        for _ in 0..=stream.delay() / hop {
            stream.process()?;
            assert!(stream.samples.iter().all(|v| v.is_finite()));
            output.extend_from_slice(&stream.samples);
            stream.samples.fill(0.);
        }
        let peak = output.iter().enumerate()
            .max_by(|a, b| a.1.abs().total_cmp(&b.1.abs())).unwrap().0;
        assert_eq!(peak, (stream.delay() + pulse) * channels as usize + channel);
        assert!(output[peak].abs() > 0.1);
        if channels == 2 {
            assert!(output.iter().step_by(2).all(|v| v.abs() < 1e-6));
        }
    }
    Ok(())
}
