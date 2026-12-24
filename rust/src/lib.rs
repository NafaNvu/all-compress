//! Mesin kompresi All Compress.
pub mod special;
pub mod video;
pub mod vips;

use std::fs;
use std::path::{Path, PathBuf};

#[cfg(target_os = "android")]
mod jni_api;

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum ImageFormat {
    Jpeg,
    Webp,
    Avif,
}

impl ImageFormat {
    pub fn from_id(id: i32) -> Self {
        match id {
            0 => Self::Jpeg,
            2 => Self::Avif,
            _ => Self::Webp,
        }
    }
    pub fn extension(self) -> &'static str {
        match self {
            Self::Jpeg => "jpg",
            Self::Webp => "webp",
            Self::Avif => "avif",
        }
    }
    fn save_options(self, q: u8) -> String {
        let q = q.clamp(1, 100);
        match self {
            // background putih untuk gambar transparan
            Self::Jpeg => format!("[Q={q},optimize_coding,interlace,background=255]"),
            Self::Webp => format!("[Q={q},effort=4]"),
            // skala Q AVIF lebih "hemat" daripada JPEG
            Self::Avif => format!("[Q={},compression=av1,effort=2]", (u32::from(q) * 4 / 5).max(1)),
        }
    }
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Mode {
    Image,
    Video,
    /// Gambar kecil JPEG untuk tampilan preview.
    PreviewImage,
    PreviewVideo,
}

pub struct Request<'a> {
    pub ffmpeg: &'a Path,
    pub input: &'a Path,
    /// Nama file asli (dipakai menebak ukuran YUV).
    pub name: &'a str,
    pub output_dir: &'a Path,
    pub mode: Mode,
    pub quality: u8,
    /// Video: sisi pendek; gambar: sisi panjang. 0 = asli.
    pub max_size: u32,
    pub image_format: ImageFormat,
}

pub fn compress(req: &Request, progress: &mut video::Progress) -> Result<PathBuf, String> {
    match req.mode {
        Mode::Video => {
            let pre = video::input_args(req.input, req.name)?;
            video::compress(req.ffmpeg, &pre, req.input, req.output_dir, req.quality, req.max_size, progress)
        }
        Mode::PreviewVideo => {
            let pre = video::input_args(req.input, req.name)?;
            let png = req.output_dir.join("frame.png");
            video::frame(req.ffmpeg, &pre, req.input, &png, 1.0)
                .or_else(|_| video::frame(req.ffmpeg, &pre, req.input, &png, 0.0))?;
            let out = req.output_dir.join("preview.jpg");
            vips::convert(&png, &out, 720, "[Q=80]")?;
            Ok(out)
        }
        Mode::Image | Mode::PreviewImage => {
            let out = image(req, progress)?;
            progress(100);
            Ok(out)
        }
    }
}

fn image(req: &Request, progress: &mut video::Progress) -> Result<PathBuf, String> {
    let preview = req.mode == Mode::PreviewImage;
    let ext = req.input.extension().and_then(|e| e.to_str()).unwrap_or("").to_ascii_lowercase();
    let prepared = special::prepare(req.input, &ext, req.output_dir)?;
    let source = prepared.as_deref().unwrap_or(req.input);

    if !preview && special::ffmpeg_animation(source, &ext) {
        let out = req.output_dir.join("result.webp");
        video::animation_to_webp(req.ffmpeg, source, &out, req.quality, req.max_size, progress)?;
        return Ok(out);
    }
    let (format, quality, max) = if preview {
        (ImageFormat::Jpeg, 80, 720)
    } else if vips::is_animated(source) {
        // animasi selalu disimpan sebagai WebP supaya tetap bergerak
        (ImageFormat::Webp, req.quality, req.max_size)
    } else {
        (req.image_format, req.quality, req.max_size)
    };
    let stem = if preview { "preview" } else { "result" };
    let output = req.output_dir.join(format!("{stem}.{}", format.extension()));
    let opts = format.save_options(quality);

    let Err(vips_error) = vips::convert(source, &output, max, &opts) else {
        return Ok(output);
    };
    // RAW: jangan jatuh ke FFmpeg, hasilnya cuma thumbnail kecil yang tertanam.
    if special::RAW_EXTENSIONS.contains(&ext.as_str()) {
        return Err(format!("RAW ini tidak bisa dibaca: {vips_error}"));
    }
    let png = req.output_dir.join("decoded.png");
    let second = video::frame(req.ffmpeg, &[], source, &png, 0.0)
        .and_then(|_| vips::convert(&png, &output, max, &opts));
    let _ = fs::remove_file(&png);
    second.map(|_| output).map_err(|e| format!("{vips_error}\n{e}"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn crf_range() {
        assert_eq!(video::crf_for(100), 18);
        assert_eq!(video::crf_for(1), 38);
        assert_eq!(video::crf_for(60), 26);
    }

    #[test]
    fn yuv_sizes() {
        assert_eq!(video::yuv_size("clip_640x360.yuv", 1), Some((640, 360)));
        assert_eq!(video::yuv_size("clip.yuv", 176 * 144 * 3 / 2 * 7), Some((176, 144)));
    }
}
