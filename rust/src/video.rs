//! Video, audio, dan animasi lewat FFmpeg (executable terpisah).
use std::collections::VecDeque;
use std::ffi::OsString;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Duration;
use std::io::{BufRead, BufReader};
use std::path::Path;
use std::process::{Command, Stdio};
use std::sync::{Arc, Mutex};
use std::thread;

use crate::resize::Resize;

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
    pub acodec: String,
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
            if l.contains(": Audio:") && !info.audio {
                info.audio = true;
                let rest = l.split(": Audio:").nth(1).unwrap_or("");
                info.acodec = rest.split_whitespace().next().unwrap_or("").trim_end_matches(',').to_string();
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

/// Encoder video butuh ukuran genap.
pub fn even_size(v: u32) -> u32 {
    (v - v % 2).max(2)
}

/// Diset dari Kotlin untuk menjeda proses FFmpeg yang sedang jalan.
pub static PAUSED: AtomicBool = AtomicBool::new(false);

/// Bitrate video (kbps) agar total mendekati target.
pub fn kbps_for_size(target_mb: f64, duration: f64, audio_kbps: u32) -> u32 {
    let total = target_mb * 8388.608 / duration.max(0.1) * 0.96;
    (total - f64::from(audio_kbps)).max(80.0) as u32
}

/// Sisi pendek yang masuk akal untuk bitrate tertentu.
pub fn side_for(kbps: u32) -> u32 {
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

pub(crate) fn base(ffmpeg: &Path) -> Command {
    let mut c = Command::new(ffmpeg);
    // Program yang dijalankan dari folder app tidak otomatis mencari library di sana
    // (libc++_shared.so), jadi lokasinya diberikan lewat LD_LIBRARY_PATH.
    if let Some(dir) = ffmpeg.parent().filter(|d| !d.as_os_str().is_empty()) {
        c.env("LD_LIBRARY_PATH", dir);
    }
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

/// Jalankan FFmpeg; progres dipetakan ke rentang `from..to` persen berdasarkan `seconds`.
pub(crate) fn run(
    mut command: Command,
    output: &Path,
    seconds: f64,
    (from, to): (u8, u8),
    progress: &mut Progress,
) -> Result<(), String> {
    let mut child = command
        .args(["-progress", "pipe:1", "-nostats"])
        .arg(output)
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .map_err(|e| format!("FFmpeg gagal dijalankan: {e}"))?;

    let duration = Arc::new(Mutex::new(seconds));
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
                if *d <= 0.0 {
                    *d = s;
                }
            }
            let mut t = t.lock().unwrap();
            t.push_back(line);
            if t.len() > 6 {
                t.pop_front();
            }
        }
    });

    let mut cancelled = false;
    let mut percent = from;
    let stdout = child.stdout.take().expect("stdout");
    for line in BufReader::new(stdout).lines().map_while(Result::ok) {
        if let Some(us) = line.strip_prefix("out_time_us=").and_then(|v| v.parse::<f64>().ok()) {
            let total = *duration.lock().unwrap();
            if total > 0.0 {
                let done = (us / 1e6 / total).clamp(0.0, 0.99);
                percent = from + (done * f64::from(to - from)) as u8;
            }
        }
        if line.starts_with("progress=") {
            if !progress(percent) {
                cancelled = true;
                let _ = child.kill();
                break;
            }
            wait_while_paused(child.id(), progress, percent);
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
    progress(to);
    Ok(())
}

fn wait_while_paused(pid: u32, progress: &mut Progress, percent: u8) {
    if !PAUSED.load(Ordering::Relaxed) {
        return;
    }
    unsafe { libc::kill(pid as libc::pid_t, libc::SIGSTOP) };
    // progress() false = dibatalkan; proses dilanjutkan supaya bisa dimatikan
    while PAUSED.load(Ordering::Relaxed) && progress(percent) {
        thread::sleep(Duration::from_millis(300));
    }
    unsafe { libc::kill(pid as libc::pid_t, libc::SIGCONT) };
}

fn scale_filter(info: &Info, resize: &Resize) -> String {
    if info.width == 0 || info.height == 0 {
        return "null".into();
    }
    let t = resize.target(info.width, info.height);
    let (w, h) = (t.width.max(1), t.height.max(1));
    if t.crop {
        format!("scale={w}:{h}:force_original_aspect_ratio=increase,crop={w}:{h}")
    } else {
        format!("scale={w}:{h}")
    }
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
    c.arg("-vf").arg(scale_filter(&size, resize));
    c.args(["-c:v", "libwebp_anim", "-loop", "0", "-q:v"]).arg(quality.to_string());
    run(c, output, size.duration, (0, 99), progress)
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

/// Jalankan filter pada gambar diam, opsional dengan watermark.
pub fn image_filter(
    ffmpeg: &Path,
    input: &Path,
    mark: &str,
    chain: &str,
    o: &crate::options::Options,
    width: u32,
    out: &Path,
) -> Result<(), String> {
    let mut c = base(ffmpeg);
    c.args(["-v", "error"]).arg("-i").arg(input);
    if mark.is_empty() {
        c.args(["-vf", chain]);
    } else {
        let graph = crate::edit::watermark_graph(o, chain, width).replace("[0:V:0]", "[0:v]");
        c.args(["-i", mark, "-filter_complex", &graph, "-map", "[v]"]);
    }
    check(c.args(["-frames:v", "1", "-update", "1"]).arg(out))
}

fn check(c: &mut Command) -> Result<(), String> {
    let out = c.output().map_err(|e| format!("FFmpeg gagal dijalankan: {e}"))?;
    if out.status.success() {
        Ok(())
    } else {
        Err(String::from_utf8_lossy(&out.stderr).trim().to_string())
    }
}

pub fn read_rgba(ffmpeg: &Path, input: &Path) -> Result<Vec<u8>, String> {
    let out = base(ffmpeg)
        .args(["-v", "error"])
        .arg("-i")
        .arg(input)
        .args(["-frames:v", "1", "-f", "rawvideo", "-pix_fmt", "rgba", "-"])
        .output()
        .map_err(|e| e.to_string())?;
    if out.status.success() {
        Ok(out.stdout)
    } else {
        Err(String::from_utf8_lossy(&out.stderr).trim().to_string())
    }
}

pub fn write_rgba(ffmpeg: &Path, pixels: &[u8], width: u32, height: u32, out: &Path) -> Result<(), String> {
    let raw = out.with_extension("raw");
    std::fs::write(&raw, pixels).map_err(|e| e.to_string())?;
    let mut c = base(ffmpeg);
    c.args(["-v", "error", "-f", "rawvideo", "-pix_fmt", "rgba", "-s", &format!("{width}x{height}")])
        .arg("-i")
        .arg(&raw)
        .args(["-frames:v", "1", "-update", "1"])
        .arg(out);
    let result = check(&mut c);
    let _ = std::fs::remove_file(&raw);
    result
}

/// Informasi lengkap seperti yang dicetak FFmpeg, tanpa baris pembuka.
pub fn metadata(ffmpeg: &Path, pre: &[OsString], input: &Path) -> Result<String, String> {
    let out = base(ffmpeg).args(pre).arg("-i").arg(input).output().map_err(|e| e.to_string())?;
    let text = String::from_utf8_lossy(&out.stderr);
    Ok(text
        .lines()
        .skip_while(|l| !l.starts_with("Input #"))
        .filter(|l| !l.contains("At least one output file"))
        .collect::<Vec<_>>()
        .join("\n"))
}
