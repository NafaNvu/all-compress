//! Video, audio, dan animasi lewat FFmpeg (executable terpisah).
use std::collections::VecDeque;
use std::ffi::OsString;
use std::io::{BufRead, BufReader};
use std::path::Path;
use std::process::{Command, Stdio};
use std::sync::{Arc, Mutex};
use std::thread;

use crate::resize::{Kind, Resize};

pub type Progress<'a> = dyn FnMut(u8) -> bool + 'a;

/// quality 1..100 -> CRF x264 38..18.
pub fn crf_for(quality: u8) -> u32 {
    let q = u32::from(quality.clamp(1, 100));
    38 - (q * 20 + 50) / 100
}

#[derive(Default, Clone, Debug, PartialEq)]
pub struct Info {
    pub width: u32,
    pub height: u32,
    pub fps: f64,
    pub codec: String,
    pub kbps: u32,
    pub duration: f64,
    pub video: bool,
    pub audio: bool,
}

/// Baca keluaran `ffmpeg -i`.
pub fn parse_info(text: &str) -> Info {
    let mut info = Info::default();
    let mut rotated = false;
    let mut in_video = false;
    for line in text.lines() {
        let l = line.trim_start();
        if let Some(d) = parse_duration(line) {
            info.duration = d;
        }
        if l.starts_with("Duration:") {
            if let Some(k) = l.split("bitrate: ").nth(1).and_then(|v| v.split_whitespace().next()) {
                info.kbps = k.parse().unwrap_or(0);
            }
        }
        if l.starts_with("Stream #") {
            in_video = false;
            if l.contains(": Audio:") {
                info.audio = true;
            }
            // sampul album tidak dihitung sebagai video
            if l.contains(": Video:") && !l.contains("(attached pic)") && !info.video {
                info.video = true;
                in_video = true;
                let rest = l.split(": Video:").nth(1).unwrap_or("");
                info.codec = rest.split_whitespace().next().unwrap_or("").trim_end_matches(',').to_string();
                for part in rest.split(", ") {
                    let first = part.split_whitespace().next().unwrap_or("");
                    if let Some((w, h)) = first.split_once('x') {
                        if let (Ok(w), Ok(h)) = (w.parse(), h.parse()) {
                            if info.width == 0 {
                                (info.width, info.height) = (w, h);
                            }
                        }
                    }
                    if let Some(v) = part.trim().strip_suffix(" fps") {
                        info.fps = v.parse().unwrap_or(0.0);
                    }
                }
            }
        }
        if in_video && (l.contains("rotation of 90") || l.contains("rotation of -90") || l.contains("rotation of 270")) {
            rotated = true;
        }
    }
    if rotated {
        std::mem::swap(&mut info.width, &mut info.height);
    }
    info
}

fn even(v: u32) -> u32 {
    (v - v % 2).max(2)
}

fn video_filter(info: &Info, resize: &Resize) -> String {
    let safe = "scale=trunc(iw/2)*2:trunc(ih/2)*2,setsar=1";
    if info.width == 0 || info.height == 0 {
        return safe.to_string();
    }
    let t = resize.target(info.width, info.height);
    if (t.width, t.height) == (info.width, info.height) {
        return safe.to_string();
    }
    let (w, h) = (even(t.width), even(t.height));
    if t.crop {
        format!("scale={w}:{h}:force_original_aspect_ratio=increase,crop={w}:{h},setsar=1")
    } else {
        format!("scale={w}:{h},setsar=1")
    }
}

/// Bitrate video (kbps) agar total mendekati target.
pub fn kbps_for_size(target_mb: f64, duration: f64, audio: bool) -> u32 {
    let total = target_mb * 8388.608 / duration.max(0.1) * 0.96;
    let audio = if audio { 128.0 } else { 0.0 };
    (total - audio).max(80.0) as u32
}

/// Sisi pendek yang masuk akal untuk bitrate tertentu.
fn side_for_kbps(kbps: u32) -> u32 {
    match kbps {
        0..=499 => 360,
        500..=999 => 480,
        1000..=2499 => 720,
        2500..=7999 => 1080,
        _ => 0,
    }
}

fn parse_duration(line: &str) -> Option<f64> {
    let t = line.trim().strip_prefix("Duration: ")?.split(',').next()?;
    let mut p = t.split(':');
    let h: f64 = p.next()?.parse().ok()?;
    let m: f64 = p.next()?.parse().ok()?;
    let s: f64 = p.next()?.parse().ok()?;
    Some(h * 3600.0 + m * 60.0 + s)
}

/// YUV mentah tidak menyimpan ukuran: ambil dari nama ("x_1280x720.yuv") atau tebak dari panjang file.
pub fn yuv_size(name: &str, len: u64) -> Option<(u32, u32)> {
    let lower = name.to_ascii_lowercase();
    for part in lower.split(|c: char| !c.is_ascii_alphanumeric()) {
        if let Some((w, h)) = part.split_once('x') {
            if let (Ok(w), Ok(h)) = (w.parse::<u32>(), h.parse::<u32>()) {
                if (16..=8192).contains(&w) && (16..=8192).contains(&h) {
                    return Some((w, h));
                }
            }
        }
    }
    [(1920, 1080), (1280, 720), (854, 480), (640, 480), (640, 360), (352, 288), (320, 240), (176, 144)]
        .into_iter()
        .find(|&(w, h)| len > 0 && len % (u64::from(w) * u64::from(h) * 3 / 2) == 0)
}

/// Argumen input tambahan (hanya untuk YUV mentah).
pub fn input_args(input: &Path, original_name: &str) -> Result<Vec<OsString>, String> {
    let is_yuv = input.extension().is_some_and(|e| e.eq_ignore_ascii_case("yuv"));
    if !is_yuv {
        return Ok(Vec::new());
    }
    let len = std::fs::metadata(input).map_err(|e| e.to_string())?.len();
    let (w, h) = yuv_size(original_name, len)
        .ok_or("ukuran YUV tidak diketahui; beri nama seperti video_1280x720.yuv")?;
    Ok(["-f", "rawvideo", "-pix_fmt", "yuv420p", "-s", &format!("{w}x{h}"), "-r", "30"]
        .iter()
        .map(OsString::from)
        .collect())
}

fn base(ffmpeg: &Path) -> Command {
    let mut c = Command::new(ffmpeg);
    c.args(["-hide_banner", "-nostdin", "-y"]);
    c
}

pub fn info(ffmpeg: &Path, pre: &[OsString], input: &Path) -> Result<Info, String> {
    let out = base(ffmpeg)
        .args(pre)
        .arg("-i")
        .arg(input)
        .output()
        .map_err(|e| format!("FFmpeg gagal dijalankan: {e}"))?;
    Ok(parse_info(&String::from_utf8_lossy(&out.stderr)))
}

/// Jalankan FFmpeg dengan laporan progres; `progress` mengembalikan false untuk membatalkan.
fn run(mut command: Command, output: &Path, progress: &mut Progress) -> Result<(), String> {
    let mut child = command
        .args(["-progress", "pipe:1", "-nostats"])
        .arg(output)
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .map_err(|e| format!("FFmpeg gagal dijalankan: {e}"))?;

    let duration = Arc::new(Mutex::new(0.0_f64));
    let tail = Arc::new(Mutex::new(VecDeque::<String>::new()));
    let stderr = child.stderr.take().expect("stderr");
    let (d, t) = (duration.clone(), tail.clone());
    let reader = thread::spawn(move || {
        let mut r = BufReader::new(stderr);
        let mut buf = Vec::new();
        while matches!(r.read_until(b'\n', &mut buf), Ok(n) if n > 0) {
            let line = String::from_utf8_lossy(&buf).trim_end().to_string();
            buf.clear();
            if let Some(s) = parse_duration(&line) {
                let mut d = d.lock().unwrap();
                if *d == 0.0 {
                    *d = s;
                }
            }
            let mut t = t.lock().unwrap();
            t.push_back(line);
            if t.len() > 4 {
                t.pop_front();
            }
        }
    });

    let mut cancelled = false;
    let mut percent = 0u8;
    let stdout = child.stdout.take().expect("stdout");
    for line in BufReader::new(stdout).lines().map_while(Result::ok) {
        if let Some(us) = line.strip_prefix("out_time_us=").and_then(|v| v.parse::<f64>().ok()) {
            let total = *duration.lock().unwrap();
            if total > 0.0 {
                percent = (us / 1e6 / total * 100.0).clamp(0.0, 99.0) as u8;
            }
        }
        if line.starts_with("progress=") && !progress(percent) {
            cancelled = true;
            let _ = child.kill();
            break;
        }
    }
    let status = child.wait().map_err(|e| e.to_string())?;
    let _ = reader.join();
    if cancelled {
        return Err("dibatalkan".into());
    }
    if !status.success() {
        let t = tail.lock().unwrap();
        return Err(t.iter().cloned().collect::<Vec<_>>().join("\n"));
    }
    progress(100);
    Ok(())
}

pub struct VideoOptions {
    pub quality: u8,
    pub resize: Resize,
    /// 0 = pakai kualitas (CRF).
    pub kbps: u32,
    pub target_mb: f64,
    /// Hanya sekian detik pertama (preview).
    pub seconds: Option<u32>,
}

/// Video -> MP4 (H.264 + AAC). File tanpa gambar -> M4A.
pub fn compress(
    ffmpeg: &Path,
    pre: &[OsString],
    input: &Path,
    dir: &Path,
    opts: &VideoOptions,
    progress: &mut Progress,
) -> Result<std::path::PathBuf, String> {
    let info = info(ffmpeg, pre, input)?;
    if !info.video && !info.audio {
        return Err("file ini tidak berisi video atau audio yang bisa dibaca".into());
    }
    let output = dir.join(if info.video { "result.mp4" } else { "result.m4a" });
    let mut c = base(ffmpeg);
    c.args(pre).arg("-i").arg(input).args(["-map_metadata", "0"]);
    if let Some(s) = opts.seconds {
        c.arg("-t").arg(s.to_string());
    }
    if info.video {
        let mut resize = opts.resize;
        let mut kbps = opts.kbps;
        if opts.target_mb > 0.0 && info.duration > 0.0 {
            kbps = kbps_for_size(opts.target_mb, info.duration, info.audio);
        }
        if kbps > 0 && resize.kind == Kind::Original && side_for_kbps(kbps) > 0 {
            let side = side_for_kbps(kbps);
            resize = Resize { kind: Kind::Box, width: side * 16 / 9, height: side, follow_orientation: true, ..resize };
        }
        c.args(["-map", "0:V:0", "-map", "0:a?", "-c:v", "libx264", "-preset", "veryfast"]);
        if kbps > 0 {
            c.args(["-b:v", &format!("{kbps}k"), "-maxrate", &format!("{}k", kbps * 3 / 2)])
                .args(["-bufsize", &format!("{}k", kbps * 2)]);
        } else {
            c.arg("-crf").arg(crf_for(opts.quality).to_string());
        }
        c.args(["-pix_fmt", "yuv420p", "-vf"])
            .arg(video_filter(&info, &resize))
            .args(["-c:a", "aac", "-b:a", "128k"]);
    } else {
        let kbps = 64 + u32::from(opts.quality.clamp(1, 100)) * 128 / 100;
        c.args(["-map", "0:a:0", "-c:a", "aac", "-b:a", &format!("{kbps}k")]);
    }
    c.args(["-movflags", "+faststart"]);
    run(c, &output, progress)?;
    Ok(output)
}

/// APNG / urutan AVIF / HEIF -> WebP animasi.
pub fn animation_to_webp(
    ffmpeg: &Path,
    input: &Path,
    output: &Path,
    quality: u8,
    resize: &Resize,
    progress: &mut Progress,
) -> Result<(), String> {
    let size = info(ffmpeg, &[], input)?;
    let mut c = base(ffmpeg);
    c.arg("-i").arg(input).args(["-map", "0:v:0", "-an"]);
    c.arg("-vf").arg(video_filter(&size, resize));
    c.args(["-c:v", "libwebp_anim", "-loop", "0", "-q:v"]).arg(quality.to_string());
    run(c, output, progress)
}

/// Satu frame ke file gambar (preview, atau decode format yang tidak dibaca libvips).
pub fn frame(ffmpeg: &Path, pre: &[OsString], input: &Path, out: &Path, seek: f32) -> Result<(), String> {
    let result = base(ffmpeg)
        .args(["-v", "error", "-ss", &seek.to_string()])
        .args(pre)
        .arg("-i")
        .arg(input)
        .args(["-map", "0:v:0", "-frames:v", "1", "-update", "1"])
        .arg(out)
        .output()
        .map_err(|e| format!("FFmpeg gagal dijalankan: {e}"))?;
    if result.status.success() && out.exists() {
        Ok(())
    } else {
        Err(format!("format tidak didukung: {}", String::from_utf8_lossy(&result.stderr).trim()))
    }
}
