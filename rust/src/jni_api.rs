//! Jembatan JNI ke nafa.nekolabs.compressbkp.NativeEngine.
use crate::{compress, Mode, Options, Request};
use jni::objects::{JClass, JObject, JString, JValue};
use jni::sys::{jint, jstring};
use jni::JNIEnv;
use std::path::PathBuf;

fn text(env: &mut JNIEnv, s: &JString) -> Result<PathBuf, String> {
    env.get_string(s).map(|v| PathBuf::from(String::from(v))).map_err(|e| e.to_string())
}

/// Hasil: "OK:<path atau info>" atau "ERR:<pesan>".
#[no_mangle]
pub extern "system" fn Java_nafa_nekolabs_compressbkp_NativeEngine_compress<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    ffmpeg: JString<'l>,
    input: JString<'l>,
    name: JString<'l>,
    output_dir: JString<'l>,
    mode: jint,
    options: JString<'l>,
    listener: JObject<'l>,
) -> jstring {
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let ffmpeg = text(&mut env, &ffmpeg)?;
        let input = text(&mut env, &input)?;
        let output_dir = text(&mut env, &output_dir)?;
        let name = text(&mut env, &name)?.to_string_lossy().into_owned();
        let options = text(&mut env, &options)?.to_string_lossy().into_owned();
        let request = Request {
            ffmpeg: &ffmpeg,
            input: &input,
            name: &name,
            output_dir: &output_dir,
            mode: match mode {
                1 => Mode::Video,
                2 => Mode::PreviewImage,
                3 => Mode::PreviewVideo,
                4 => Mode::Info,
                5 => Mode::SampleVideo,
                6 => Mode::Merge,
                7 => Mode::Metrics,
                8 => Mode::Metadata,
                _ => Mode::Image,
            },
            options: Options::parse(&options),
        };
        compress(&request, &mut |percent| {
            env.call_method(&listener, "onProgress", "(I)Z", &[JValue::Int(percent.into())])
                .and_then(|v| v.z())
                .unwrap_or(false)
        })
    }));
    let message = match result {
        Ok(Ok(value)) => format!("OK:{value}"),
        Ok(Err(e)) => format!("ERR:{e}"),
        Err(_) => "ERR:mesin kompresi crash".to_string(),
    };
    env.new_string(message).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_nafa_nekolabs_compressbkp_NativeEngine_setPaused<'l>(
    _env: JNIEnv<'l>,
    _class: JClass<'l>,
    paused: jni::sys::jboolean,
) {
    crate::video::PAUSED.store(paused != 0, std::sync::atomic::Ordering::Relaxed);
}
