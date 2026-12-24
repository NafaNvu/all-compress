use allcompress::*;
use std::path::Path;

fn main() {
    let a: Vec<String> = std::env::args().collect();
    // cli <input> <outdir> <mode 0..3> <quality> <max> <format 0..2>
    let input = Path::new(&a[1]);
    let req = Request {
        ffmpeg: Path::new("ffmpeg"),
        input,
        name: &a[1],
        output_dir: Path::new(&a[2]),
        mode: [Mode::Image, Mode::Video, Mode::PreviewImage, Mode::PreviewVideo][a[3].parse::<usize>().unwrap()],
        quality: a[4].parse().unwrap(),
        max_size: a[5].parse().unwrap(),
        image_format: ImageFormat::from_id(a[6].parse().unwrap()),
    };
    match compress(&req, &mut |_| true) {
        Ok(p) => println!("OK {} {}", p.display(), std::fs::metadata(&p).unwrap().len()),
        Err(e) => println!("ERR {}", e.replace('\n', " | ")),
    }
}
