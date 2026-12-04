use jni::JNIEnv;
use jni::objects::{JClass, JFloatArray};
use jni::sys::{jfloat, jint};
use std::f32::consts::PI;
use std::sync::{Mutex, OnceLock};

struct Voice {
    active: bool,
    string_idx: usize,
    current_freq: f32,
    target_freq: f32,
    phase: f32,
    env: f32,
    pluck_bright: f32,
    slide_rate: f32,
}

impl Default for Voice {
    fn default() -> Self {
        Self {
            active: false,
            string_idx: 0,
            current_freq: 110.0,
            target_freq: 110.0,
            phase: 0.0,
            env: 0.0,
            pluck_bright: 0.0,
            slide_rate: 14.0,
        }
    }
}

struct GuitarSynth {
    sample_rate: f32,
    voices: [Voice; 6],
    master_gain: f32,
}

impl GuitarSynth {
    fn new(sample_rate: f32) -> Self {
        Self {
            sample_rate,
            voices: std::array::from_fn(|_| Voice::default()),
            master_gain: 0.28,
        }
    }

    fn pluck(&mut self, string_idx: usize, freq: f32, velocity: f32) {
        let idx = string_idx.min(5);
        let v = &mut self.voices[idx];
        v.active = true;
        v.string_idx = idx;
        v.current_freq = freq.max(40.0);
        v.target_freq = freq.max(40.0);
        v.phase = 0.0;
        v.env = velocity.clamp(0.05, 1.0);
        v.pluck_bright = (0.45 + 0.55 * velocity.clamp(0.0, 1.0)).min(1.0);
        v.slide_rate = 16.0;
    }

    fn slide_to(&mut self, string_idx: usize, freq: f32, glide_speed: f32) {
        let idx = string_idx.min(5);
        let v = &mut self.voices[idx];
        v.target_freq = freq.max(40.0);
        v.slide_rate = glide_speed.clamp(4.0, 45.0);
        if !v.active && v.env > 0.01 {
            v.active = true;
        }
    }

    fn release_string(&mut self, string_idx: usize) {
        let idx = string_idx.min(5);
        self.voices[idx].active = false;
    }

    fn render(&mut self, out: &mut [f32]) {
        let sr = self.sample_rate.max(8000.0);
        let two_pi = 2.0 * PI;

        for sample in out.iter_mut() {
            let mut mix = 0.0_f32;

            for v in self.voices.iter_mut() {
                if v.env <= 0.0001 && !v.active {
                    continue;
                }

                let diff = v.target_freq - v.current_freq;
                if diff.abs() > 0.05 {
                    let alpha = 1.0 - (-v.slide_rate / sr).exp();
                    v.current_freq += diff * alpha;
                } else {
                    v.current_freq = v.target_freq;
                }

                let inc = v.current_freq / sr;
                v.phase = (v.phase + inc) % 1.0;

                let p1 = v.phase;
                let p2 = (v.phase * 2.0) % 1.0;
                let p3 = (v.phase * 3.0) % 1.0;

                let fundamental = (two_pi * p1).sin();
                let saw_like = 2.0 * p1 - 1.0;
                let tri_like = 1.0 - 4.0 * (p1 - 0.5).abs();
                let h2 = (two_pi * p2).sin() * 0.42 * v.pluck_bright;
                let h3 = (two_pi * p3).sin() * 0.18 * (v.pluck_bright * v.pluck_bright);

                let body = fundamental * 0.65
                    + tri_like * (0.25 * (1.0 - v.pluck_bright))
                    + saw_like * (0.14 * v.pluck_bright)
                    + h2
                    + h3;

                let decay_rate = if v.active {
                    1.65 + (v.current_freq / 440.0) * 1.15
                } else {
                    8.5
                };
                v.env *= (-decay_rate / sr).exp();
                v.pluck_bright *= (-3.2 / sr).exp();

                mix += body * v.env;
            }

            let soft = (mix * self.master_gain).tanh();
            *sample = soft;
        }
    }
}

fn engine() -> &'static Mutex<GuitarSynth> {
    static ENGINE: OnceLock<Mutex<GuitarSynth>> = OnceLock::new();
    ENGINE.get_or_init(|| Mutex::new(GuitarSynth::new(44100.0)))
}

#[no_mangle]
pub extern "system" fn Java_com_example_landscapeguitar_RustAudioEngine_nativeInit(
    _env: JNIEnv,
    _class: JClass,
    sample_rate: jint,
) {
    if let Ok(mut synth) = engine().lock() {
        *synth = GuitarSynth::new(sample_rate.max(8000) as f32);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_landscapeguitar_RustAudioEngine_nativePluck(
    _env: JNIEnv,
    _class: JClass,
    string_idx: jint,
    freq: jfloat,
    velocity: jfloat,
) {
    if string_idx >= 0 {
        if let Ok(mut synth) = engine().lock() {
            synth.pluck(string_idx as usize, freq, velocity);
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_landscapeguitar_RustAudioEngine_nativeSlideTo(
    _env: JNIEnv,
    _class: JClass,
    string_idx: jint,
    freq: jfloat,
    glide_speed: jfloat,
) {
    if string_idx >= 0 {
        if let Ok(mut synth) = engine().lock() {
            synth.slide_to(string_idx as usize, freq, glide_speed);
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_landscapeguitar_RustAudioEngine_nativeReleaseString(
    _env: JNIEnv,
    _class: JClass,
    string_idx: jint,
) {
    if string_idx >= 0 {
        if let Ok(mut synth) = engine().lock() {
            synth.release_string(string_idx as usize);
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_landscapeguitar_RustAudioEngine_nativeRender<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    buffer: JFloatArray<'local>,
) {
    let len = match env.get_array_length(&buffer) {
        Ok(n) if n > 0 => n as usize,
        _ => return,
    };
    let mut scratch = vec![0.0_f32; len];
    if let Ok(mut synth) = engine().lock() {
        synth.render(&mut scratch);
    }
    let _ = env.set_float_array_region(&buffer, 0, &scratch);
}
