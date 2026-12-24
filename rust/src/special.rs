//! Format yang tidak dibaca libvips maupun FFmpeg: diubah dulu ke PNG/PNM.
use std::ffi::CString;
use std::fs;
use std::io::{Read, Seek, SeekFrom};
use std::os::raw::{c_char, c_int};
use std::path::{Path, PathBuf};

extern "C" {
    fn ac_jxr_to_pnm(input: *const c_char, output: *const c_char) -> c_int;
}

pub const RAW_EXTENSIONS: &[&str] = &[
    "dng", "cr2", "cr3", "nef", "arw", "srw", "orf", "rw2", "pef", "raf", "3fr", "ari", "bay", "cap", "data", "dcs",
    "dcr", "drf", "eip", "erf", "fff", "gpr", "iiq", "k25", "kdc", "mdc", "mef", "mos", "mrw", "nrw", "obm", "p1",
    "p2", "p3", "p4", "p5", "p6", "r3d", "raw", "rwl", "sr2", "srf", "sti",
];

/// `None` kalau file bisa langsung diproses.
pub fn prepare(input: &Path, ext: &str, work: &Path) -> Result<Option<PathBuf>, String> {
    let out = match ext {
        "svg" | "svgz" => svg(input, work)?,
        "icns" => icns_file(input, work)?,
        "jxr" | "hdp" | "wdp" => jxr(input, work)?,
        "psb" => psb(input, work)?,
        "cur" => cur(input, work)?,
        "wbmp" => wbmp(input, work)?,
        "eps" => eps_preview(input, work)?,
        "mng" => return Err("MNG belum didukung".into()),
        // libvips mengenali RAW dari akhiran; isi file tetap dikenali LibRaw.
        e if RAW_EXTENSIONS.contains(&e) && e != "dng" => {
            let alias = work.join("camera.dng");
            let _ = fs::remove_file(&alias);
            fs::hard_link(input, &alias)
                .or_else(|_| fs::copy(input, &alias).map(|_| ()))
                .map_err(|e| e.to_string())?;
            alias
        }
        _ => return Ok(None),
    };
    Ok(Some(out))
}

fn read(input: &Path) -> Result<Vec<u8>, String> {
    let len = fs::metadata(input).map_err(|e| e.to_string())?.len();
    if len > 256 << 20 {
        return Err("file terlalu besar untuk format ini".into());
    }
    fs::read(input).map_err(|e| e.to_string())
}

fn svg(input: &Path, work: &Path) -> Result<PathBuf, String> {
    use resvg::{tiny_skia, usvg};
    let mut opts = usvg::Options::default();
    opts.fontdb_mut().load_fonts_dir("/system/fonts");
    opts.fontdb_mut().load_system_fonts();
    opts.fontdb_mut().set_sans_serif_family("Roboto");
    // svgz (gzip) ditangani usvg sendiri
    let tree = usvg::Tree::from_data(&read(input)?, &opts).map_err(|e| format!("SVG rusak: {e}"))?;
    let size = tree.size();
    let longest = size.width().max(size.height());
    // ikon kecil diperbesar ke 1024 px, gambar raksasa dibatasi 8192 px
    let scale = if longest < 1024.0 { 1024.0 / longest } else { (8192.0 / longest).min(1.0) };
    let w = ((size.width() * scale).ceil() as u32).max(1);
    let h = ((size.height() * scale).ceil() as u32).max(1);
    let mut pixmap = tiny_skia::Pixmap::new(w, h).ok_or("ukuran SVG tidak valid")?;
    resvg::render(&tree, tiny_skia::Transform::from_scale(scale, scale), &mut pixmap.as_mut());
    let out = work.join("svg.png");
    pixmap.save_png(&out).map_err(|e| e.to_string())?;
    Ok(out)
}

fn icns_file(input: &Path, work: &Path) -> Result<PathBuf, String> {
    let family = icns::IconFamily::read(fs::File::open(input).map_err(|e| e.to_string())?)
        .map_err(|e| format!("ICNS rusak: {e}"))?;
    let mut types = family.available_icons();
    types.sort_by_key(|t| std::cmp::Reverse(t.pixel_width()));
    let image = types
        .into_iter()
        .find_map(|t| family.get_icon_with_type(t).ok())
        .ok_or("tidak ada ikon yang bisa dibaca")?;
    let out = work.join("icns.png");
    image
        .write_png(fs::File::create(&out).map_err(|e| e.to_string())?)
        .map_err(|e| e.to_string())?;
    Ok(out)
}

fn jxr(input: &Path, work: &Path) -> Result<PathBuf, String> {
    let out = work.join("jxr.pnm");
    let c = |p: &Path| CString::new(p.to_string_lossy().as_bytes()).map_err(|_| "path tidak valid".to_string());
    let (src, dst) = (c(input)?, c(&out)?);
    if unsafe { ac_jxr_to_pnm(src.as_ptr(), dst.as_ptr()) } != 0 {
        return Err("JPEG XR tidak bisa dibaca".into());
    }
    Ok(out)
}

/// WBMP tipe 0: header 00 00, lebar, tinggi, lalu 1 bit per piksel (1 = putih).
fn wbmp(input: &Path, work: &Path) -> Result<PathBuf, String> {
    let data = read(input)?;
    let bad = || "WBMP rusak".to_string();
    let mut i = 2;
    let mut number = || -> Result<usize, String> {
        let mut v = 0usize;
        loop {
            let b = *data.get(i).ok_or_else(bad)?;
            i += 1;
            v = (v << 7) | usize::from(b & 0x7f);
            if v > 65_535 {
                return Err(bad());
            }
            if b & 0x80 == 0 {
                return Ok(v);
            }
        }
    };
    let (w, h) = (number()?, number()?);
    let row = w.div_ceil(8);
    let bits = data.get(i..i + row * h).ok_or_else(bad)?;
    let mut out_data = format!("P5\n{w} {h}\n255\n").into_bytes();
    for y in 0..h {
        for x in 0..w {
            out_data.push(if bits[y * row + x / 8] & (0x80 >> (x % 8)) != 0 { 255 } else { 0 });
        }
    }
    let out = work.join("wbmp.pnm");
    fs::write(&out, out_data).map_err(|e| e.to_string())?;
    Ok(out)
}

/// CUR sama dengan ICO kecuali byte tipe.
fn cur(input: &Path, work: &Path) -> Result<PathBuf, String> {
    let mut data = read(input)?;
    if data.len() < 6 || data[2] != 2 {
        return Err("CUR rusak".into());
    }
    data[2] = 1;
    let out = work.join("cursor.ico");
    fs::write(&out, data).map_err(|e| e.to_string())?;
    Ok(out)
}

/// EPS hanya bisa dipakai kalau menyimpan pratinjau TIFF (header biner DOS).
fn eps_preview(input: &Path, work: &Path) -> Result<PathBuf, String> {
    let data = read(input)?;
    let le = |i: usize| data.get(i..i + 4).map(|b| u32::from_le_bytes(b.try_into().unwrap()) as usize);
    if data.starts_with(&[0xC5, 0xD0, 0xD3, 0xC6]) {
        if let (Some(start), Some(len)) = (le(20), le(24)) {
            if len > 0 {
                if let Some(tiff) = data.get(start..start.saturating_add(len)) {
                    let out = work.join("eps.tiff");
                    fs::write(&out, tiff).map_err(|e| e.to_string())?;
                    return Ok(out);
                }
            }
        }
    }
    Err("EPS tanpa pratinjau belum didukung (butuh Ghostscript)".into())
}

/// PSB (dokumen besar Photoshop): baca gambar gabungan, 8/16-bit, Gray atau RGB(A).
fn psb(input: &Path, work: &Path) -> Result<PathBuf, String> {
    let bad = |_| "PSB rusak".to_string();
    let mut f = std::io::BufReader::new(fs::File::open(input).map_err(|e| e.to_string())?);
    let mut head = [0u8; 26];
    f.read_exact(&mut head).map_err(bad)?;
    let be16 = |i: usize| u16::from_be_bytes([head[i], head[i + 1]]);
    let be32 = |i: usize| u32::from_be_bytes([head[i], head[i + 1], head[i + 2], head[i + 3]]);
    if &head[..4] != b"8BPS" || be16(4) != 2 {
        return Err("bukan file PSB".into());
    }
    let channels = be16(12) as usize;
    let (h, w) = (be32(14) as usize, be32(18) as usize);
    let (depth, mode) = (be16(22), be16(24));
    let used = match mode {
        1 => 1,
        3 => 3,
        _ => return Err("mode warna PSB ini belum didukung".into()),
    };
    if !(depth == 8 || depth == 16) || channels < used || channels > 56 || w == 0 || h == 0 || w.saturating_mul(h) > 100_000_000 {
        return Err("PSB ini belum didukung (terlalu besar atau 32-bit)".into());
    }
    // color mode data (4), image resources (4), layer info (8 pada PSB)
    for width in [4usize, 4, 8] {
        let mut b = [0u8; 8];
        f.read_exact(&mut b[8 - width..]).map_err(bad)?;
        let skip = i64::try_from(u64::from_be_bytes(b)).map_err(|_| "PSB rusak")?;
        f.seek(SeekFrom::Current(skip)).map_err(bad)?;
    }
    let mut c = [0u8; 2];
    f.read_exact(&mut c).map_err(bad)?;
    let rle = match u16::from_be_bytes(c) {
        0 => false,
        1 => true,
        _ => return Err("kompresi PSB ini belum didukung".into()),
    };
    let mut lengths = vec![0u8; if rle { channels * h * 4 } else { 0 }];
    f.read_exact(&mut lengths).map_err(bad)?;
    let step = if depth == 16 { 2 } else { 1 };
    let row = w * step;
    let mut pixels = vec![0u8; w * h * used];
    let mut line = Vec::with_capacity(row);
    for ch in 0..used {
        for y in 0..h {
            line.clear();
            if rle {
                let i = (ch * h + y) * 4;
                let n = u32::from_be_bytes(lengths[i..i + 4].try_into().unwrap()) as usize;
                if n > row * 2 + 16 {
                    return Err("PSB rusak".into());
                }
                let mut packed = vec![0u8; n];
                f.read_exact(&mut packed).map_err(bad)?;
                unpack_bits(&packed, row, &mut line);
            } else {
                line.resize(row, 0);
                f.read_exact(&mut line).map_err(bad)?;
            }
            line.resize(row, 0);
            for x in 0..w {
                // 16-bit big endian: ambil byte teratas
                pixels[(y * w + x) * used + ch] = line[x * step];
            }
        }
    }
    let out = work.join("psb.pnm");
    let mut data = format!("P{}\n{w} {h}\n255\n", if used == 3 { 6 } else { 5 }).into_bytes();
    data.extend_from_slice(&pixels);
    fs::write(&out, data).map_err(|e| e.to_string())?;
    Ok(out)
}

/// Dekompresi PackBits.
fn unpack_bits(src: &[u8], limit: usize, out: &mut Vec<u8>) {
    let mut i = 0;
    while i < src.len() && out.len() < limit {
        let n = src[i] as i8;
        i += 1;
        if n >= 0 {
            let end = (i + n as usize + 1).min(src.len());
            out.extend_from_slice(&src[i..end]);
            i = end;
        } else if n != -128 && i < src.len() {
            out.extend(std::iter::repeat(src[i]).take(1 + (-(n as i16)) as usize));
            i += 1;
        }
    }
}

/// Animasi yang hanya bisa dibaca FFmpeg: APNG, urutan AVIF/HEIF.
pub fn ffmpeg_animation(input: &Path, ext: &str) -> bool {
    let mut head = vec![0u8; 64 * 1024];
    let n = fs::File::open(input).and_then(|mut f| f.read(&mut head)).unwrap_or(0);
    head.truncate(n);
    match ext {
        "png" | "apng" => head.windows(4).any(|w| w == b"acTL"),
        "avif" | "heic" | "heif" | "hif" => {
            head.get(4..8) == Some(b"ftyp") && {
                let size = u32::from_be_bytes(head[..4].try_into().unwrap()) as usize;
                let brands = &head[8..size.clamp(8, head.len())];
                brands.chunks(4).any(|b| b == b"avis" || b == b"msf1" || b == b"hevs")
            }
        }
        _ => false,
    }
}
