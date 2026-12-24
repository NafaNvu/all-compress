//! Potong, putar, balik, warna, dan lain-lain sebagai filter FFmpeg (dipakai foto dan video).
use crate::options::Options;

/// Ukuran setelah dipotong dan diputar, beserta filternya.
pub fn geometry(o: &Options, width: u32, height: u32) -> (u32, u32, Vec<String>) {
    let (mut w, mut h) = (width.max(1), height.max(1));
    let mut filters = Vec::new();
    // crop = "lebar:tinggi" rasio, dipotong di tengah
    if let Some((a, b)) = o.text("crop").split_once(':') {
        if let (Ok(a), Ok(b)) = (a.parse::<u32>(), b.parse::<u32>()) {
            if a > 0 && b > 0 {
                let ratio = f64::from(a) / f64::from(b);
                let (cw, ch) = if f64::from(w) / f64::from(h) > ratio {
                    ((f64::from(h) * ratio).round() as u32, h)
                } else {
                    (w, (f64::from(w) / ratio).round() as u32)
                };
                (w, h) = (cw.max(2), ch.max(2));
                filters.push(format!("crop={w}:{h}"));
            }
        }
    }
    match o.int("rot") {
        90 => {
            filters.push("transpose=1".into());
            std::mem::swap(&mut w, &mut h);
        }
        180 => filters.push("hflip,vflip".into()),
        270 => {
            filters.push("transpose=2".into());
            std::mem::swap(&mut w, &mut h);
        }
        _ => {}
    }
    if o.flag("hflip") {
        filters.push("hflip".into());
    }
    if o.flag("vflip") {
        filters.push("vflip".into());
    }
    (w, h, filters)
}

/// Warna, penajaman, pengurangan noise.
pub fn look(o: &Options) -> Vec<String> {
    let mut filters = Vec::new();
    let brightness = o.num("bright").clamp(-100.0, 100.0) / 200.0;
    let value = |key: &str| if o.text(key).is_empty() { 100.0 } else { o.num(key).clamp(0.0, 300.0) };
    let (contrast, saturation) = (value("contrast") / 100.0, value("sat") / 100.0);
    if brightness != 0.0 || contrast != 1.0 || saturation != 1.0 {
        filters.push(format!("eq=brightness={brightness:.3}:contrast={contrast:.2}:saturation={saturation:.2}"));
    }
    match o.int("denoise") {
        1 => filters.push("hqdn3d=2:1.5:3:3".into()),
        2 => filters.push("hqdn3d=6:4:8:6".into()),
        _ => {}
    }
    match o.int("sharp") {
        1 => filters.push("unsharp=5:5:0.6".into()),
        2 => filters.push("unsharp=5:5:1.4".into()),
        _ => {}
    }
    filters
}

/// Overlay watermark (input ke-1) selebar 30% gambar. `wmpos`: 0 kanan bawah, 1 kiri bawah, 2 kanan atas, 3 kiri atas, 4 tengah.
pub fn watermark_graph(o: &Options, chain: &str, width: u32) -> String {
    let mark = (width * 3 / 10).max(16);
    let margin = (width / 40).max(4);
    let position = match o.int("wmpos") {
        1 => format!("{margin}:H-h-{margin}"),
        2 => format!("W-w-{margin}:{margin}"),
        3 => format!("{margin}:{margin}"),
        4 => "(W-w)/2:(H-h)/2".into(),
        _ => format!("W-w-{margin}:H-h-{margin}"),
    };
    format!("[0:V:0]{chain}[base];[1:v]scale={mark}:-1[mark];[base][mark]overlay={position}[v]")
}

/// Hapus latar polos: flood fill dari tepi pada piksel RGBA yang mirip warna pojok.
pub fn remove_background(pixels: &mut [u8], width: usize, height: usize, tolerance: u32) {
    if width == 0 || height == 0 || pixels.len() < width * height * 4 {
        return;
    }
    let key = [pixels[0], pixels[1], pixels[2]];
    let limit = tolerance * tolerance * 3;
    let mut seen = vec![false; width * height];
    let mut stack: Vec<usize> = Vec::new();
    for x in 0..width {
        stack.extend([x, (height - 1) * width + x]);
    }
    for y in 0..height {
        stack.extend([y * width, y * width + width - 1]);
    }
    while let Some(i) = stack.pop() {
        if std::mem::replace(&mut seen[i], true) {
            continue;
        }
        let distance: u32 = (0..3).map(|c| u32::from(pixels[i * 4 + c].abs_diff(key[c])).pow(2)).sum();
        if distance > limit {
            continue;
        }
        pixels[i * 4 + 3] = 0;
        let (x, y) = (i % width, i / width);
        if x > 0 {
            stack.push(i - 1);
        }
        if x + 1 < width {
            stack.push(i + 1);
        }
        if y > 0 {
            stack.push(i - width);
        }
        if y + 1 < height {
            stack.push(i + width);
        }
    }
}
