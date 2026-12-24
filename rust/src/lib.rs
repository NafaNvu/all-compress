//! Mesin kompresi All Compress.
pub mod edit;
pub mod encode;
pub mod options;
pub mod resize;
pub mod special;
pub mod video;
pub mod vips;

pub use options::Options;
use resize::{Kind, Resize};
use std::fs;
use std::path::{Path, PathBuf};

#[cfg(target_os = "android")]
mod jni_api;

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum ImageFormat {
    Jpeg,
    Webp,
    Avif,
    Png,
    Jxl,
    Heic,
    Tiff,
    Gif,
    Bmp,
    Heif,
    /// PNG kalau transparan, JPEG kalau tidak.
    Auto,
}

impl ImageFormat {
    pub fn from_id(id: i32) -> Self {
        use ImageFormat::*;
        [Jpeg, Webp, Avif, Png, Jxl, Heic, Tiff, Gif, Bmp, Heif, Auto]
            .get(id.max(0) as usize)
            .copied()
            .unwrap_or(Webp)
    }
    pub fn extension(self) -> &'static str {
        match self {
            Self::Jpeg => "jpg",
            Self::Webp | Self::Auto => "webp",
            Self::Avif => "avif",
            Self::Png => "png",
            Self::Jxl => "jxl",
            Self::Heic => "heic",
            Self::Tiff => "tiff",
            Self::Gif => "gif",
            Self::Bmp => "bmp",
            Self::Heif => "heif",
        }
    }
    /// `None` berarti libvips tidak punya penyimpan untuk format ini (dipakai FFmpeg).
    fn save_options(self, q: u8, lossless: bool, strip: bool) -> Option<String> {
        let q = q.clamp(1, 100);
        let mut o: Vec<String> = match self {
            // background putih untuk gambar transparan
            Self::Jpeg => vec![format!("Q={}", if lossless { 100 } else { q }), "optimize_coding".into(), "interlace".into(), "background=255".into()],
            Self::Webp | Self::Auto if lossless => vec!["lossless".into(), "effort=4".into()],
            Self::Webp | Self::Auto => vec![format!("Q={q}"), "effort=4".into()],
            // skala Q AVIF lebih "hemat" daripada JPEG
            Self::Avif => vec![format!("Q={}", (u32::from(q) * 4 / 5).max(1)), "compression=av1".into(), "effort=2".into()],
            Self::Heic | Self::Heif => vec![format!("Q={q}"), "compression=hevc".into()],
            Self::Png if lossless => vec!["compression=9".into()],
            // PNG lossy = palet warna
            Self::Png => vec!["compression=9".into(), "palette".into(), format!("Q={q}")],
            Self::Jxl => vec![format!("Q={q}")],
            Self::Tiff if lossless => vec!["compression=deflate".into()],
            Self::Tiff => vec!["compression=jpeg".into(), format!("Q={q}")],
            Self::Gif | Self::Bmp => return None,
        };
        if lossless && matches!(self, Self::Avif | Self::Heic | Self::Heif | Self::Jxl) {
            o.push("lossless".into());
        }
        if strip {
            o.push("keep=none".into());
        }
        Some(format!("[{}]", o.join(",")))
    }
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Mode {
    Image,
    Video,
    /// Gambar kecil JPEG untuk daftar.
    PreviewImage,
    PreviewVideo,
    /// Resolusi, fps, codec, bitrate, durasi.
    Info,
    /// 3 detik pertama dengan pengaturan terpilih.
    SampleVideo,
    Merge,
    /// PSNR dan SSIM; `input` = asli, opsi `result` = hasil.
    Metrics,
    /// Teks metadata lengkap.
    Metadata,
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

/// Hasil: path file, atau teks untuk `Info`, `Metrics`, `Metadata`.
pub fn compress(req: &Request, progress: &mut video::Progress) -> Result<String, String> {
    let path = |p: PathBuf| p.to_string_lossy().into_owned();
    let o = &req.options;
    vips::set_threads(o.int("threads"));
    match req.mode {
        Mode::Video | Mode::SampleVideo => {
            let pre = video::input_args(req.input, req.name)?;
            let sample = (req.mode == Mode::SampleVideo).then_some(3);
            encode::compress(req.ffmpeg, &pre, req.input, req.output_dir, o, sample, progress).map(path)
        }
        Mode::Merge => {
            let mut inputs = vec![req.input.to_path_buf()];
            inputs.extend(o.text("more").split('|').filter(|p| !p.is_empty()).map(PathBuf::from));
            encode::merge(req.ffmpeg, &inputs, req.output_dir, o, progress).map(path)
        }
        Mode::Metrics => {
            let (psnr, ssim) = encode::metrics(req.ffmpeg, req.input, Path::new(o.text("result")), 3)?;
            Ok(format!("{psnr:.2},{ssim:.4}"))
        }
        Mode::Metadata => {
            let pre = video::input_args(req.input, req.name)?;
            video::metadata(req.ffmpeg, &pre, req.input)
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
            let pre = video::input_args(req.input, req.name)?;
            let i = video::info(req.ffmpeg, &pre, req.input)?;
            Ok(format!(
                "{},{},{:.3},{},{},{:.3},{}",
                i.width, i.height, i.fps, i.codec, i.kbps, i.duration, i.acodec
            ))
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

/// vips dulu; kalau gagal, decode lewat FFmpeg.
fn load_convert(req: &Request, source: &Path, out: &Path, resize: &Resize, save: &str, raw: bool) -> Result<(), String> {
    let Err(vips_error) = vips::convert(source, out, resize, save) else { return Ok(()) };
    // RAW: jangan jatuh ke FFmpeg, hasilnya cuma thumbnail kecil yang tertanam.
    if raw {
        return Err(format!("RAW ini tidak bisa dibaca: {vips_error}"));
    }
    let png = req.output_dir.join("decoded.png");
    let second = video::frame(req.ffmpeg, &[], source, &png, 0.0).and_then(|_| vips::convert(&png, out, resize, save));
    let _ = fs::remove_file(&png);
    second.map_err(|e| format!("{vips_error}\n{e}"))
}

fn image(req: &Request, progress: &mut video::Progress) -> Result<PathBuf, String> {
    let preview = req.mode == Mode::PreviewImage;
    let ext = req.input.extension().and_then(|e| e.to_str()).unwrap_or("").to_ascii_lowercase();
    let prepared = special::prepare(req.input, &ext, req.output_dir)?;
    let source = prepared.as_deref().unwrap_or(req.input);
    let raw = special::RAW_EXTENSIONS.contains(&ext.as_str());
    let o = &req.options;

    if preview {
        let out = req.output_dir.join("preview.jpg");
        load_convert(req, source, &out, &thumbnail(), "[Q=80]", raw)?;
        return Ok(out);
    }
    if special::ffmpeg_animation(source, &ext) {
        let out = req.output_dir.join("result.webp");
        video::animation_to_webp(req.ffmpeg, source, &out, o.quality(), &o.resize(), progress)?;
        return Ok(out);
    }
    let resize = o.resize();
    let lossless = o.flag("lossless");
    let strip = o.flag("strip");
    let mut format = ImageFormat::from_id(o.int("fmt") as i32);
    if vips::is_animated(source) {
        // animasi disimpan sebagai WebP (atau GIF) supaya tetap bergerak; suntingan diabaikan
        let format = if format == ImageFormat::Gif { format } else { ImageFormat::Webp };
        let out = req.output_dir.join(format!("result.{}", format.extension()));
        let save = format.save_options(o.quality(), lossless, strip);
        match save {
            Some(save) => vips::convert(source, &out, &resize, &save)?,
            None => return Err("animasi ke GIF belum didukung untuk file ini, pilih WebP".into()),
        }
        return Ok(out);
    }

    // suntingan dikerjakan pada ukuran penuh sebelum diperkecil
    let edited = apply_edits(req, source, raw)?;
    let source = edited.as_deref().unwrap_or(source);
    let transparent_source = edited.is_some() && o.flag("nobg");
    if format == ImageFormat::Auto {
        let alpha = transparent_source || vips::has_alpha(source);
        format = if alpha { ImageFormat::Webp } else { ImageFormat::Jpeg };
    }
    let out = req.output_dir.join(format!("result.{}", format.extension()));
    match format.save_options(o.quality(), lossless, strip) {
        Some(save) => load_convert(req, source, &out, &resize, &save, raw)?,
        None => {
            // GIF dan BMP ditulis FFmpeg
            let png = req.output_dir.join("resized.png");
            load_convert(req, source, &png, &resize, "", raw)?;
            video::frame(req.ffmpeg, &[], &png, &out, 0.0)?;
            let _ = fs::remove_file(&png);
        }
    }
    Ok(out)
}

/// Potong/putar/warna/watermark/hapus latar. `None` kalau tidak ada yang diubah.
fn apply_edits(req: &Request, source: &Path, raw: bool) -> Result<Option<PathBuf>, String> {
    let o = &req.options;
    let mark = o.text("wm");
    let nobg = o.flag("nobg");
    let wants = !o.text("crop").is_empty() || o.int("rot") > 0 || o.flag("hflip") || o.flag("vflip")
        || !edit::look(o).is_empty() || !mark.is_empty() || nobg;
    if !wants {
        return Ok(None);
    }
    let full = req.output_dir.join("full.png");
    load_convert(req, source, &full, &Resize::default(), "", raw)?;
    let (width, height) = vips::dimensions(&full)?;
    let (w, h, mut filters) = edit::geometry(o, width, height);
    filters.extend(edit::look(o));
    let mut current = full;
    if !filters.is_empty() || !mark.is_empty() {
        let out = req.output_dir.join("edited.png");
        let chain = if filters.is_empty() { "null".to_string() } else { filters.join(",") };
        video::image_filter(req.ffmpeg, &current, mark, &chain, o, w, &out)?;
        current = out;
    }
    if nobg {
        let (width, height) = vips::dimensions(&current)?;
        let out = req.output_dir.join("nobg.png");
        let mut pixels = video::read_rgba(req.ffmpeg, &current)?;
        edit::remove_background(&mut pixels, width as usize, height as usize, o.int("tol").clamp(5, 120));
        video::write_rgba(req.ffmpeg, &pixels, width, height, &out)?;
        current = out;
    }
    let _ = (w, h);
    Ok(Some(current))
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
    fn edits() {
        let o = Options::parse("crop=1:1;rot=90");
        assert_eq!(edit::geometry(&o, 1920, 1080).0, 1080);
        // latar putih di tepi jadi transparan, piksel tengah tetap
        let mut p = vec![255u8; 5 * 5 * 4];
        p[12 * 4..12 * 4 + 3].copy_from_slice(&[0, 0, 0]);
        edit::remove_background(&mut p, 5, 5, 30);
        assert_eq!((p[3], p[12 * 4 + 3]), (0, 255));
    }

    #[test]
    fn yuv_sizes() {
        assert_eq!(video::yuv_size("clip_640x360.yuv", 1), Some((640, 360)));
        assert_eq!(video::yuv_size("clip.yuv", 176 * 144 * 3 / 2 * 7), Some((176, 144)));
    }
}
