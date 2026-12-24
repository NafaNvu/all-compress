//! Kompresi dan penyuntingan video/audio.
use std::ffi::OsString;
use std::path::{Path, PathBuf};
use std::process::Command;

use crate::edit;
use crate::options::Options;
use crate::resize::{Kind, Resize};
use crate::video::{self, Info, Progress};

struct Audio {
    name: &'static str,
    encoder: &'static str,
    /// akhiran kalau hanya audio yang disimpan
    ext: &'static str,
    lossless: bool,
}

fn audio_codec(name: &str) -> Audio {
    let (name, encoder, ext, lossless) = match name {
        "mp3" => ("mp3", "libmp3lame", "mp3", false),
        "opus" => ("opus", "libopus", "ogg", false),
        "vorbis" => ("vorbis", "libvorbis", "ogg", false),
        "flac" => ("flac", "flac", "flac", true),
        "alac" => ("alac", "alac", "m4a", true),
        "pcm" => ("pcm", "pcm_s16le", "wav", true),
        "ac3" => ("ac3", "ac3", "ac3", false),
        "eac3" => ("eac3", "eac3", "eac3", false),
        "dts" => ("dts", "dca", "dts", false),
        "copy" => ("copy", "copy", "mka", true),
        _ => ("aac", "aac", "m4a", false),
    };
    Audio { name, encoder, ext, lossless }
}

fn audio_args(c: &mut Command, o: &Options, audio: &Audio, lossy_default: u32) {
    c.args(["-c:a", audio.encoder]);
    if audio.name == "copy" {
        return;
    }
    if !audio.lossless {
        let kbps = match o.int("ab") {
            // DTS butuh bitrate jauh lebih tinggi
            0 if audio.name == "dts" => 768,
            0 => lossy_default,
            k => k,
        };
        c.args(["-b:a", &format!("{kbps}k")]);
    }
    if audio.name == "dts" {
        c.args(["-strict", "-2", "-channel_layout", "stereo"]);
    }
    let rate = match o.int("ar") {
        // Opus hanya 48 kHz
        _ if audio.name == "opus" => 48000,
        0 if o.flag("norm") => 48000,
        r => r,
    };
    if rate > 0 {
        c.args(["-ar", &rate.to_string()]);
    }
    let channels = match o.int("ac") {
        0 if audio.name == "dts" => 2,
        n => n,
    };
    if channels > 0 {
        c.args(["-ac", &channels.to_string()]);
    }
    let mut filters = Vec::new();
    if o.flag("norm") {
        filters.push("loudnorm=I=-16:TP=-1.5:LRA=11".to_string());
    }
    let volume = o.int("vol");
    if volume > 0 && volume != 100 {
        filters.push(format!("volume={:.2}", f64::from(volume.min(400)) / 100.0));
    }
    if !filters.is_empty() {
        c.args(["-af", &filters.join(",")]);
    }
}

fn lossy_bitrate(quality: u8) -> u32 {
    64 + u32::from(quality) * 128 / 100
}

fn container(vcodec: &str, acodec: &str) -> &'static str {
    match vcodec {
        "vp8" | "vp9" => "webm",
        "prores" | "dnxhd" => "mov",
        "copy" => "mkv",
        _ if matches!(acodec, "vorbis" | "pcm" | "dts") => "mkv",
        _ => "mp4",
    }
}

/// Lama hasil setelah dipangkas.
fn trimmed(o: &Options, duration: f64) -> f64 {
    let start = o.num("ss").max(0.0);
    let end = match o.num("to") {
        t if t > start => t.min(if duration > 0.0 { duration } else { t }),
        _ => duration,
    };
    (end - start).max(0.0)
}

fn input_side(c: &mut Command, o: &Options, pre: &[OsString], input: &Path) {
    if o.flag("hwdec") {
        c.args(["-hwaccel", "mediacodec"]);
    }
    let start = o.num("ss");
    if start > 0.0 {
        c.args(["-ss", &start.to_string()]);
    }
    let end = o.num("to");
    if end > start.max(0.0) {
        c.args(["-t", &(end - start.max(0.0)).to_string()]);
    }
    c.args(pre).arg("-i").arg(input);
}

pub fn compress(
    ffmpeg: &Path,
    pre: &[OsString],
    input: &Path,
    dir: &Path,
    o: &Options,
    sample: Option<u32>,
    progress: &mut Progress,
) -> Result<PathBuf, String> {
    let info = video::info(ffmpeg, pre, input)?;
    if !info.video && !info.audio {
        return Err("file ini tidak berisi video atau audio yang bisa dibaca".into());
    }
    if o.flag("extract") && !info.audio {
        return Err("tidak ada audio untuk diambil".into());
    }
    let length = trimmed(o, info.duration);
    let shown = sample.map(|s| if length > 0.0 { length.min(f64::from(s)) } else { f64::from(s) });
    if !info.video || (o.flag("extract") && sample.is_none()) {
        return audio_only(ffmpeg, pre, input, dir, o, shown, length, progress);
    }
    let result = video_job(ffmpeg, pre, input, dir, o, &info, shown, length, progress);
    // pemulihan: encoder hardware sering menolak ukuran tertentu, ulangi dengan software
    match result {
        Err(e) if (o.flag("hw") || o.flag("hwdec")) && e != "dibatalkan" => {
            let mut text = o.clone();
            text.set("hw", "0");
            text.set("hwdec", "0");
            video_job(ffmpeg, pre, input, dir, &text, &info, shown, length, progress)
        }
        other => other,
    }
}

#[allow(clippy::too_many_arguments)]
fn audio_only(
    ffmpeg: &Path,
    pre: &[OsString],
    input: &Path,
    dir: &Path,
    o: &Options,
    shown: Option<f64>,
    length: f64,
    progress: &mut Progress,
) -> Result<PathBuf, String> {
    let audio = audio_codec(o.text("acodec"));
    let output = dir.join(format!("result.{}", audio.ext));
    let mut c = video::base(ffmpeg);
    input_side(&mut c, o, pre, input);
    if let Some(s) = shown {
        c.args(["-t", &s.to_string()]);
    }
    c.args(["-map", "0:a:0", "-vn", "-map_metadata", if o.flag("strip") { "-1" } else { "0" }]);
    audio_args(&mut c, o, &audio, lossy_bitrate(o.quality()));
    video::run(c, &output, shown.unwrap_or(length), (0, 99), progress)?;
    progress(100);
    Ok(output)
}

#[allow(clippy::too_many_arguments)]
fn video_job(
    ffmpeg: &Path,
    pre: &[OsString],
    input: &Path,
    dir: &Path,
    o: &Options,
    info: &Info,
    shown: Option<f64>,
    length: f64,
    progress: &mut Progress,
) -> Result<PathBuf, String> {
    let vcodec = match o.text("vcodec") {
        "" => "h264",
        v => v,
    };
    let copy = vcodec == "copy";
    let mute = o.flag("mute") || o.text("acodec") == "none" || !info.audio;
    let audio = audio_codec(match o.text("acodec") {
        "" | "auto" | "none" => {
            if matches!(vcodec, "vp8" | "vp9") {
                "opus"
            } else if copy {
                "copy"
            } else {
                "aac"
            }
        }
        a if matches!(vcodec, "vp8" | "vp9") && !matches!(a, "opus" | "vorbis" | "copy") => "opus",
        a => a,
    });
    let ext = container(vcodec, audio.name);
    let output = dir.join(format!("result.{ext}"));
    let seconds = shown.unwrap_or(length);
    let audio_kbps = if mute { 0 } else if o.int("ab") > 0 { o.int("ab") } else { 128 };

    // ukuran dan filter
    let known = info.width > 0 && info.height > 0;
    let (gw, gh, mut filters) = edit::geometry(o, info.width, info.height);
    if o.flag("stab") {
        filters.insert(0, "deshake".into());
    }
    let mut resize = o.resize();
    let mode = match o.text("rc") {
        // nilai dari mode Auto "Target ukuran/bitrate"
        _ if o.num("mb") > 0.0 => "size",
        _ if o.int("kbps") > 0 && o.text("rc") != "cbr" => "abr",
        "" => "crf",
        m => m,
    };
    let mut kbps = o.int("kbps");
    if mode == "size" {
        let mb = o.num("mb");
        if mb <= 0.0 || length <= 0.0 {
            return Err("target ukuran butuh angka MB dan video dengan durasi".into());
        }
        kbps = video::kbps_for_size(mb, length, audio_kbps);
        if resize.kind == Kind::Original {
            let side = video::side_for(kbps);
            if side > 0 {
                resize = Resize { kind: Kind::Box, width: side * 16 / 9, height: side, follow_orientation: true, ..resize };
            }
        }
    }
    let t = resize.target(gw.max(1), gh.max(1));
    let (w, h) = if known {
        (video::even_size(t.width), video::even_size(t.height))
    } else {
        (0, 0)
    };
    if known && (t.width, t.height) != (gw, gh) {
        if t.crop {
            filters.push(format!("scale={w}:{h}:force_original_aspect_ratio=increase,crop={w}:{h}"));
        } else {
            filters.push(format!("scale={w}:{h}"));
        }
    } else {
        filters.push("scale=trunc(iw/2)*2:trunc(ih/2)*2".into());
    }
    filters.extend(edit::look(o));
    let fps = o.num("fps");
    if fps > 0.0 {
        filters.push(format!("fps={fps}"));
    }
    filters.push("setsar=1".into());
    let chain = filters.join(",");

    let hardware = o.flag("hw") && matches!(vcodec, "h264" | "h265");
    let lossless = o.flag("lossless") && matches!(vcodec, "h264" | "h265" | "vp9" | "av1");
    // encoder tanpa mode kualitas butuh bitrate: taksir dari ukuran gambar
    if kbps == 0 && (hardware || mode != "crf") {
        let pixels = f64::from(w.max(640)) * f64::from(h.max(360));
        let fps = if fps > 0.0 { fps } else if info.fps > 0.0 { info.fps } else { 30.0 };
        kbps = (pixels * fps * (0.03 + f64::from(o.quality()) * 0.0015) / 1000.0) as u32;
    }
    let two_pass = o.flag("twopass") && !hardware && !lossless && sample_free(shown) && kbps > 0
        && matches!(vcodec, "h264" | "h265" | "vp8" | "vp9" | "av1" | "mpeg4" | "mpeg2");

    let build = |pass: u8| -> Command {
        let mut c = video::base(ffmpeg);
        input_side(&mut c, o, pre, input);
        let mark = o.text("wm");
        if !copy && !mark.is_empty() {
            c.args(["-i", mark]);
        }
        if let Some(s) = shown {
            c.args(["-t", &s.to_string()]);
        }
        c.args(["-map_metadata", if o.flag("strip") { "-1" } else { "0" }]);
        if copy {
            c.args(["-map", "0:V:0", "-c:v", "copy"]);
        } else {
            if mark.is_empty() {
                c.args(["-map", "0:V:0", "-vf", &chain]);
            } else {
                c.args(["-filter_complex", &edit::watermark_graph(o, &chain, w.max(320)), "-map", "[v]"]);
            }
            video_codec(&mut c, o, vcodec, hardware, lossless, mode, kbps);
            if pass > 0 {
                let log = dir.join("pass").to_string_lossy().into_owned();
                if vcodec == "h265" {
                    c.args(["-x265-params", &format!("pass={pass}:stats={log}")]);
                } else {
                    c.args(["-pass", &pass.to_string(), "-passlogfile", &log]);
                }
            }
        }
        let threads = o.int("threads");
        if threads > 0 {
            c.args(["-threads", &threads.to_string()]);
        }
        if pass == 1 {
            c.args(["-an", "-f", "null"]);
        } else {
            if mute {
                c.arg("-an");
            } else {
                c.args(["-map", "0:a?"]);
                audio_args(&mut c, o, &audio, 128);
            }
            if matches!(ext, "mp4" | "mov") {
                c.args(["-movflags", "+faststart"]);
            }
        }
        c
    };

    if two_pass {
        video::run(build(1), Path::new("-"), seconds, (0, 50), progress)?;
        video::run(build(2), &output, seconds, (50, 99), progress)?;
    } else {
        video::run(build(0), &output, seconds, (0, 99), progress)?;
    }
    progress(100);
    Ok(output)
}

fn sample_free(shown: Option<f64>) -> bool {
    shown.is_none()
}

fn video_codec(c: &mut Command, o: &Options, vcodec: &str, hardware: bool, lossless: bool, mode: &str, kbps: u32) {
    let quality = o.quality();
    let crf = video::crf_for(quality);
    let speed = match o.text("speed") {
        "cepat" => 0,
        "lambat" => 2,
        _ => 1,
    };
    let preset = ["ultrafast", "veryfast", "medium"][speed];
    let encoder = match (vcodec, hardware) {
        ("h264", true) => "h264_mediacodec",
        ("h265", true) => "hevc_mediacodec",
        ("h265", false) => "libx265",
        ("av1", _) => "libaom-av1",
        ("vp8", _) => "libvpx",
        ("vp9", _) => "libvpx-vp9",
        ("mpeg4", _) => "mpeg4",
        ("mpeg2", _) => "mpeg2video",
        ("prores", _) => "prores_ks",
        ("dnxhd", _) => "dnxhd",
        _ => "libx264",
    };
    c.args(["-c:v", encoder]);
    match encoder {
        "libx264" | "libx265" => {
            c.args(["-preset", preset]);
            if o.flag("lowram") {
                c.args(["-rc-lookahead", "10"]);
            }
        }
        "libaom-av1" => {
            c.args(["-cpu-used", ["8", "7", "5"][speed], "-row-mt", "1", "-usage", "realtime"]);
        }
        "libvpx" | "libvpx-vp9" => {
            c.args(["-deadline", "realtime", "-cpu-used", ["8", "5", "2"][speed]]);
        }
        _ => {}
    }
    match encoder {
        "prores_ks" => {
            // profil: proxy, LT, standar, HQ
            c.args(["-profile:v", &(u32::from(quality) / 26).min(3).to_string(), "-pix_fmt", "yuv422p10le"]);
            return;
        }
        "dnxhd" => {
            let profile = if quality >= 75 { "dnxhr_hq" } else if quality >= 45 { "dnxhr_sq" } else { "dnxhr_lb" };
            c.args(["-profile:v", profile, "-pix_fmt", "yuv422p"]);
            return;
        }
        _ => c.args(["-pix_fmt", "yuv420p"]),
    };
    if encoder == "libx265" {
        c.args(["-tag:v", "hvc1"]);
    }
    if lossless && !hardware {
        match encoder {
            "libx265" => c.args(["-x265-params", "lossless=1"]),
            "libvpx-vp9" => c.args(["-lossless", "1"]),
            "libaom-av1" => c.args(["-crf", "0", "-b:v", "0"]),
            _ => c.args(["-crf", "0"]),
        };
    } else if mode == "cbr" {
        let k = format!("{kbps}k");
        c.args(["-b:v", &k, "-minrate", &k, "-maxrate", &k, "-bufsize", &format!("{}k", kbps * 2)]);
    } else if kbps > 0 {
        c.args(["-b:v", &format!("{kbps}k")]);
        if !hardware {
            c.args(["-maxrate", &format!("{}k", kbps * 3 / 2), "-bufsize", &format!("{}k", kbps * 2)]);
        }
    } else {
        match encoder {
            "libx264" => c.args(["-crf", &crf.to_string()]),
            // skala CRF tiap encoder berbeda
            "libx265" => c.args(["-crf", &(crf + 2).to_string()]),
            "libaom-av1" | "libvpx-vp9" => c.args(["-crf", &(crf + 10).to_string(), "-b:v", "0"]),
            "libvpx" => c.args(["-crf", &(crf - 10).max(4).to_string(), "-b:v", "20M"]),
            _ => c.args(["-q:v", &(2 + (100 - u32::from(quality)) * 29 / 99).to_string()]),
        };
    }
}

/// Gabungkan beberapa video berurutan; ukuran mengikuti video pertama.
pub fn merge(
    ffmpeg: &Path,
    inputs: &[PathBuf],
    dir: &Path,
    o: &Options,
    progress: &mut Progress,
) -> Result<PathBuf, String> {
    let infos = inputs.iter().map(|p| video::info(ffmpeg, &[], p)).collect::<Result<Vec<_>, _>>()?;
    let first = infos.first().ok_or("tidak ada video")?;
    if infos.iter().any(|i| !i.video || i.width == 0) {
        return Err("semua file yang digabung harus video".into());
    }
    let t = o.resize().target(first.width, first.height);
    let (w, h) = (video::even_size(t.width), video::even_size(t.height));
    let fps = if o.num("fps") > 0.0 { o.num("fps") } else if first.fps > 0.0 { first.fps } else { 30.0 };
    let with_audio = !o.flag("mute") && infos.iter().any(|i| i.audio);
    let mut c = video::base(ffmpeg);
    for input in inputs {
        c.arg("-i").arg(input);
    }
    let mut graph = String::new();
    let mut pads = String::new();
    for (n, i) in infos.iter().enumerate() {
        graph += &format!(
            "[{n}:V:0]scale={w}:{h}:force_original_aspect_ratio=decrease,pad={w}:{h}:(ow-iw)/2:(oh-ih)/2,setsar=1,fps={fps},format=yuv420p[v{n}];"
        );
        pads += &format!("[v{n}]");
        if with_audio {
            if i.audio {
                graph += &format!("[{n}:a:0]aformat=sample_rates=48000:channel_layouts=stereo[a{n}];");
            } else {
                // video tanpa suara diisi hening selama durasinya
                graph += &format!("anullsrc=r=48000:cl=stereo,atrim=duration={:.3}[a{n}];", i.duration);
            }
            pads += &format!("[a{n}]");
        }
    }
    graph += &format!("{pads}concat=n={}:v=1:a={}[v]{}", inputs.len(), u8::from(with_audio), if with_audio { "[a]" } else { "" });
    c.args(["-filter_complex", &graph, "-map", "[v]", "-c:v", "libx264", "-preset", "veryfast", "-crf"])
        .arg(video::crf_for(o.quality()).to_string());
    if with_audio {
        c.args(["-map", "[a]", "-c:a", "aac", "-b:a", "160k"]);
    }
    c.args(["-movflags", "+faststart"]);
    let output = dir.join("result.mp4");
    video::run(c, &output, infos.iter().map(|i| i.duration).sum(), (0, 99), progress)?;
    progress(100);
    Ok(output)
}

/// (PSNR dB, SSIM) hasil terhadap aslinya, untuk `seconds` detik pertama.
pub fn metrics(ffmpeg: &Path, original: &Path, result: &Path, seconds: u32) -> Result<(f64, f64), String> {
    let measure = |filter: &str, key: &str| -> Result<f64, String> {
        let size = video::info(ffmpeg, &[], result)?;
        let graph = format!(
            "[0:v]setpts=PTS-STARTPTS[d];[1:v]scale={}:{},setpts=PTS-STARTPTS[r];[d][r]{filter}",
            size.width, size.height
        );
        let mut c = video::base(ffmpeg);
        c.arg("-i").arg(result).args(["-t", &seconds.to_string()]).arg("-i").arg(original);
        let out = c
            .args(["-lavfi", &graph, "-f", "null", "-"])
            .output()
            .map_err(|e| e.to_string())?;
        let text = String::from_utf8_lossy(&out.stderr);
        let value = text.rsplit(key).next().and_then(|v| v.split_whitespace().next()).unwrap_or("");
        match value {
            "inf" => Ok(99.0),
            v => v.parse().map_err(|_| "metrik tidak tersedia".to_string()),
        }
    };
    Ok((measure("psnr", "average:")?, measure("ssim", "All:")?))
}
