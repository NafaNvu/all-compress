//! Mesin kompresi All Compress.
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

pub struct Request<'a> {
    pub ffmpeg: &'a Path,
    pub input: &'a Path,
    pub output_dir: &'a Path,
    pub is_video: bool,
    pub quality: u8,
    /// Video: sisi pendek; gambar: sisi panjang. 0 = asli.
    pub max_size: u32,
    pub image_format: ImageFormat,
}

pub fn compress(req: &Request, progress: &mut dyn FnMut(u8) -> bool) -> Result<PathBuf, String> {
    let ext = if req.is_video { "mp4" } else { req.image_format.extension() };
    let output = req.output_dir.join(format!("result.{ext}"));
    let _ = fs::remove_file(&output);
    let result = if req.is_video {
        let opts = video::VideoOptions { quality: req.quality, max_short_side: req.max_size };
        video::compress(req.ffmpeg, req.input, &output, &opts, progress)
    } else {
        image(req, &output).map(|_| {
            progress(100);
        })
    };
    match result {
        Ok(()) => Ok(output),
        Err(e) => {
            let _ = fs::remove_file(&output);
            Err(e)
        }
    }
}

fn image(req: &Request, output: &Path) -> Result<(), String> {
    let opts = req.image_format.save_options(req.quality);
    let first = vips::convert(req.input, output, req.max_size, &opts);
    let Err(vips_error) = first else { return Ok(()) };
    // Cadangan: decode dengan FFmpeg lalu encode dengan libvips.
    let png = req.output_dir.join("decoded.png");
    let second = video::decode_to_png(req.ffmpeg, req.input, &png)
        .and_then(|_| vips::convert(&png, output, req.max_size, &opts));
    let _ = fs::remove_file(&png);
    second.map_err(|e| format!("{vips_error}\n{e}"))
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
}
