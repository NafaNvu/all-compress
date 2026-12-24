use allcompress::*;
use std::path::Path;

fn main() {
    let a: Vec<String> = std::env::args().collect();
    // cli <input> <outdir> <mode 0..5> <"kunci=nilai;...">
    let modes = [Mode::Image, Mode::Video, Mode::PreviewImage, Mode::PreviewVideo, Mode::Info, Mode::SampleVideo, Mode::Merge, Mode::Metrics, Mode::Metadata];
    let req = Request {
        ffmpeg: Path::new("ffmpeg"),
        input: Path::new(&a[1]),
        name: &a[1],
        output_dir: Path::new(&a[2]),
        mode: modes[a[3].parse::<usize>().unwrap()],
        options: Options::parse(&a[4]),
    };
    match compress(&req, &mut |_| true) {
        Ok(p) => println!("OK {p}"),
        Err(e) => println!("ERR {}", e.replace('\n', " | ")),
    }
}
