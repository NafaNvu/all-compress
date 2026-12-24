//! Video, audio, dan animasi lewat FFmpeg (executable terpisah).
use std::collections::VecDeque;
use std::ffi::OsString;
use std::io::{BufRead, BufReader};
use std::path::Path;
use std::process::{Command, Stdio};
use std::sync::{Arc, Mutex};
use std::thread;

pub type Progress<'a> = dyn FnMut(u8) -> bool + 'a;

/// quality 1..100 -> CRF x264 38..18.
pub fn crf_for(quality: u8) -> u32 {
    let q = u32::from(quality.clamp(1, 100));
    38 - (q * 20 + 50) / 100
}

fn video_filter(max: u32) -> String {
    let even = "scale=trunc(iw/2)*2:trunc(ih/2)*2";
    if max == 0 {
        even.to_string()
    } else {
        format!("scale=w='if(gt(iw,ih),-2,min({max},iw))':h='if(gt(iw,ih),min({max},ih),-2)',{even}")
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

/// (ada video, ada audio). Sampul album tidak dihitung sebagai video.
fn probe(ffmpeg: &Path, pre: &[OsString], input: &Path) -> Result<(bool, bool), String> {
    let out = base(ffmpeg)
        .args(pre)
        .arg("-i")
        .arg(input)
        .output()
        .map_err(|e| format!("FFmpeg gagal dijalankan: {e}"))?;
    let text = String::from_utf8_lossy(&out.stderr);
    let streams = |kind: &str| {
        text.lines()
            .any(|l| l.trim_start().starts_with("Stream #") && l.contains(kind) && !l.contains("(attached pic)"))
    };
    Ok((streams(": Video:"), streams(": Audio:")))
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

/// Video -> MP4 (H.264 + AAC). File tanpa gambar -> M4A. Mengembalikan akhiran hasil.
pub fn compress(
    ffmpeg: &Path,
    pre: &[OsString],
    input: &Path,
    dir: &Path,
    quality: u8,
    max_short_side: u32,
    progress: &mut Progress,
) -> Result<std::path::PathBuf, String> {
    let (video, audio) = probe(ffmpeg, pre, input)?;
    if !video && !audio {
        return Err("file ini tidak berisi video atau audio yang bisa dibaca".into());
    }
    let output = dir.join(if video { "result.mp4" } else { "result.m4a" });
    let mut c = base(ffmpeg);
    c.args(pre).arg("-i").arg(input).args(["-map_metadata", "0"]);
    if video {
        c.args(["-map", "0:V:0", "-map", "0:a?", "-c:v", "libx264", "-preset", "veryfast", "-crf"])
            .arg(crf_for(quality).to_string())
            .args(["-pix_fmt", "yuv420p", "-vf"])
            .arg(video_filter(max_short_side))
            .args(["-c:a", "aac", "-b:a", "128k"]);
    } else {
        let kbps = 64 + u32::from(quality.clamp(1, 100)) * 128 / 100;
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
    max_side: u32,
    progress: &mut Progress,
) -> Result<(), String> {
    let mut c = base(ffmpeg);
    c.arg("-i").arg(input).args(["-map", "0:v:0", "-an"]);
    if max_side > 0 {
        c.arg("-vf").arg(format!(
            "scale=w='min({max_side},iw)':h='min({max_side},ih)':force_original_aspect_ratio=decrease"
        ));
    }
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
