//! Jembatan JNI ke nafa.nekolabs.compressbkp.NativeEngine.
use crate::{compress, ImageFormat, Request};
use jni::objects::{JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jint, jstring};
use jni::JNIEnv;
use std::path::PathBuf;

fn text(env: &mut JNIEnv, s: &JString) -> Result<PathBuf, String> {
    env.get_string(s).map(|v| PathBuf::from(String::from(v))).map_err(|e| e.to_string())
}

/// Hasil: "OK:<path>" atau "ERR:<pesan>".
#[no_mangle]
pub extern "system" fn Java_nafa_nekolabs_compressbkp_NativeEngine_compress<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    ffmpeg: JString<'l>,
    input: JString<'l>,
    output_dir: JString<'l>,
    is_video: jboolean,
    quality: jint,
    max_size: jint,
    image_format: jint,
    listener: JObject<'l>,
) -> jstring {
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let ffmpeg = text(&mut env, &ffmpeg)?;
        let input = text(&mut env, &input)?;
        let output_dir = text(&mut env, &output_dir)?;
        let request = Request {
            ffmpeg: &ffmpeg,
            input: &input,
            output_dir: &output_dir,
            is_video: is_video != 0,
            quality: quality.clamp(1, 100) as u8,
            max_size: max_size.max(0) as u32,
            image_format: ImageFormat::from_id(image_format),
        };
        compress(&request, &mut |percent| {
            env.call_method(&listener, "onProgress", "(I)Z", &[JValue::Int(percent.into())])
                .and_then(|v| v.z())
                .unwrap_or(false)
        })
    }));
    let message = match result {
        Ok(Ok(path)) => format!("OK:{}", path.display()),
        Ok(Err(e)) => format!("ERR:{e}"),
        Err(_) => "ERR:mesin kompresi crash".to_string(),
    };
    env.new_string(message).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}
