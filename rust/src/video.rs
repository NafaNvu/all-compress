//! Kompresi video lewat FFmpeg (executable terpisah).
use std::collections::VecDeque;
use std::io::{BufRead, BufReader, Read};
use std::path::Path;
use std::process::{Command, Stdio};
use std::sync::{Arc, Mutex};
use std::thread;

pub struct VideoOptions {
    /// 1..=100, makin tinggi makin bagus.
    pub quality: u8,
    /// Sisi pendek maksimum (720 = 720p); 0 = asli.
    pub max_short_side: u32,
}

/// quality 1..100 -> CRF x264 38..18.
pub fn crf_for(quality: u8) -> u32 {
    let q = u32::from(quality.clamp(1, 100));
    38 - (q * 20 + 50) / 100
}

fn filter(max: u32) -> String {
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

/// `progress(persen)` mengembalikan false untuk membatalkan.
pub fn compress(
    ffmpeg: &Path,
    input: &Path,
    output: &Path,
    opts: &VideoOptions,
    progress: &mut dyn FnMut(u8) -> bool,
) -> Result<(), String> {
    let mut child = Command::new(ffmpeg)
        .args(["-hide_banner", "-nostdin", "-y", "-i"])
        .arg(input)
        .args(["-map", "0:V:0", "-map", "0:a?", "-map_metadata", "0"])
        .args(["-c:v", "libx264", "-preset", "veryfast", "-crf"])
        .arg(crf_for(opts.quality).to_string())
        .args(["-pix_fmt", "yuv420p", "-vf"])
        .arg(filter(opts.max_short_side))
        .args(["-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart"])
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
    for line in BufReader::new(stdout.take(u64::MAX)).lines().map_while(Result::ok) {
        // out_time_us (mikrodetik) dikirim tiap ~0,5 detik.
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

/// Untuk format yang tidak dikenal libvips (BMP, ICO, PSD, dll): ambil frame pertama jadi PNG.
pub fn decode_to_png(ffmpeg: &Path, input: &Path, png: &Path) -> Result<(), String> {
    let out = Command::new(ffmpeg)
        .args(["-hide_banner", "-nostdin", "-v", "error", "-y", "-i"])
        .arg(input)
        .args(["-frames:v", "1", "-update", "1"])
        .arg(png)
        .output()
        .map_err(|e| format!("FFmpeg gagal dijalankan: {e}"))?;
    if out.status.success() {
        Ok(())
    } else {
        Err(format!("format tidak didukung: {}", String::from_utf8_lossy(&out.stderr).trim()))
    }
}
