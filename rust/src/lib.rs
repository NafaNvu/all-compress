//! Mesin kompresi All Compress.
pub mod resize;
pub mod special;
pub mod video;
pub mod vips;

use resize::{Fit, Kind, Resize};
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
    /// Gambar kecil JPEG untuk daftar.
    PreviewImage,
    PreviewVideo,
    /// Resolusi, fps, codec, bitrate, durasi sumber.
    Info,
    /// 3 detik pertama dengan pengaturan terpilih.
    SampleVideo,
}

#[derive(Clone, Debug)]
pub struct Options {
    pub quality: u8,
    pub format: ImageFormat,
    pub resize: Resize,
    pub kbps: u32,
    pub target_mb: f64,
}

impl Default for Options {
    fn default() -> Self {
        Self { quality: 70, format: ImageFormat::Webp, resize: Resize::default(), kbps: 0, target_mb: 0.0 }
    }
}

impl Options {
    /// Format "kunci=nilai;..." yang dikirim dari Kotlin.
    pub fn parse(text: &str) -> Self {
        let mut o = Self::default();
        for pair in text.split(';') {
            let Some((key, value)) = pair.split_once('=') else { continue };
            let n: u32 = value.parse().unwrap_or(0);
            match key {
                "q" => o.quality = n.clamp(1, 100) as u8,
                "fmt" => o.format = ImageFormat::from_id(n as i32),
                "kind" => o.resize.kind = [Kind::Original, Kind::Box, Kind::Percent][(n as usize).min(2)],
                "w" => o.resize.width = n,
                "h" => o.resize.height = n,
                "pct" => o.resize.percent = n,
                "fit" => o.resize.fit = [Fit::Inside, Fit::Crop, Fit::Stretch][(n as usize).min(2)],
                "up" => o.resize.upscale = n == 1,
                "orient" => o.resize.follow_orientation = n == 1,
                "min" => o.resize.min_side = n,
                "kbps" => o.kbps = n,
                "mb" => o.target_mb = value.parse().unwrap_or(0.0),
                _ => {}
            }
        }
        o
    }
}

pub struct Request<'a> {
    pub ffmpeg: &'a Path,
    pub input: &'a Path,
    /// Nama file asli (dipakai menebak ukuran YUV).
    pub name: &'a str,
    pub output_dir: &'a Path,
    pub mode: Mode,
    pub options: Options,
}

/// Hasil: path file, atau teks info untuk `Mode::Info`.
pub fn compress(req: &Request, progress: &mut video::Progress) -> Result<String, String> {
    let path = |p: PathBuf| p.to_string_lossy().into_owned();
    match req.mode {
        Mode::Video | Mode::SampleVideo => {
            let pre = video::input_args(req.input, req.name)?;
            let o = &req.options;
            let opts = video::VideoOptions {
                quality: o.quality,
                resize: o.resize,
                kbps: o.kbps,
                target_mb: o.target_mb,
                seconds: (req.mode == Mode::SampleVideo).then_some(3),
            };
            video::compress(req.ffmpeg, &pre, req.input, req.output_dir, &opts, progress).map(path)
        }
        Mode::PreviewVideo => {
            let pre = video::input_args(req.input, req.name)?;
            let png = req.output_dir.join("frame.png");
            video::frame(req.ffmpeg, &pre, req.input, &png, 1.0)
                .or_else(|_| video::frame(req.ffmpeg, &pre, req.input, &png, 0.0))?;
            let out = req.output_dir.join("preview.jpg");
            vips::convert(&png, &out, &thumbnail(), "[Q=80]")?;
            Ok(path(out))
        }
        Mode::Info => {
            let is_video = video::input_args(req.input, req.name)
                .and_then(|pre| video::info(req.ffmpeg, &pre, req.input))?;
            let i = is_video;
            Ok(format!("{},{},{:.3},{},{},{:.3}", i.width, i.height, i.fps, i.codec, i.kbps, i.duration))
        }
        Mode::Image | Mode::PreviewImage => {
            let out = image(req, progress)?;
            progress(100);
            Ok(path(out))
        }
    }
}

fn thumbnail() -> Resize {
    Resize { kind: Kind::Box, width: 720, height: 720, ..Default::default() }
}

fn image(req: &Request, progress: &mut video::Progress) -> Result<PathBuf, String> {
    let preview = req.mode == Mode::PreviewImage;
    let ext = req.input.extension().and_then(|e| e.to_str()).unwrap_or("").to_ascii_lowercase();
    let prepared = special::prepare(req.input, &ext, req.output_dir)?;
    let source = prepared.as_deref().unwrap_or(req.input);
    let o = &req.options;

    if !preview && special::ffmpeg_animation(source, &ext) {
        let out = req.output_dir.join("result.webp");
        video::animation_to_webp(req.ffmpeg, source, &out, o.quality, &o.resize, progress)?;
        return Ok(out);
    }
    let (format, quality, resize) = if preview {
        (ImageFormat::Jpeg, 80, thumbnail())
    } else if vips::is_animated(source) {
        // animasi selalu disimpan sebagai WebP supaya tetap bergerak
        (ImageFormat::Webp, o.quality, o.resize)
    } else {
        (o.format, o.quality, o.resize)
    };
    let stem = if preview { "preview" } else { "result" };
    let output = req.output_dir.join(format!("{stem}.{}", format.extension()));
    let save = format.save_options(quality);

    let Err(vips_error) = vips::convert(source, &output, &resize, &save) else {
        return Ok(output);
    };
    // RAW: jangan jatuh ke FFmpeg, hasilnya cuma thumbnail kecil yang tertanam.
    if special::RAW_EXTENSIONS.contains(&ext.as_str()) {
        return Err(format!("RAW ini tidak bisa dibaca: {vips_error}"));
    }
    let png = req.output_dir.join("decoded.png");
    let second = video::frame(req.ffmpeg, &[], source, &png, 0.0)
        .and_then(|_| vips::convert(&png, &output, &resize, &save));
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
    fn info_lines() {
        let text = "  Duration: 00:00:04.00, start: 0.0, bitrate: 3500 kb/s\n  Stream #0:0[0x1](und): Video: h264 (High) (avc1 / 0x31637661), yuv420p(progressive), 1920x1080 [SAR 1:1 DAR 16:9], 3400 kb/s, 29.97 fps, 29.97 tbr\n      Side data:\n        displaymatrix: rotation of -90.00 degrees\n  Stream #0:1: Audio: aac";
        let i = video::parse_info(text);
        assert_eq!((i.width, i.height, i.kbps, i.audio), (1080, 1920, 3500, true));
        assert_eq!((i.codec.as_str(), i.fps), ("h264", 29.97));
    }

    #[test]
    fn yuv_sizes() {
        assert_eq!(video::yuv_size("clip_640x360.yuv", 1), Some((640, 360)));
        assert_eq!(video::yuv_size("clip.yuv", 176 * 144 * 3 / 2 * 7), Some((176, 144)));
    }
}
