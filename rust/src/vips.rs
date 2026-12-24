//! Binding minimal ke libvips (hanya fungsi yang dipakai).
use std::ffi::{CStr, CString};
use std::os::raw::{c_char, c_int, c_void};
use std::path::Path;
use std::ptr;
use std::sync::Once;

use crate::resize::Resize;

#[repr(C)]
struct VipsImage {
    _private: [u8; 0],
}

const VIPS_SIZE_DOWN: c_int = 2;
const VIPS_SIZE_BOTH: c_int = 0;
const VIPS_SIZE_FORCE: c_int = 3;
const VIPS_CROP_CENTRE: c_int = 1;
const NO_LIMIT: c_int = 10_000_000; // VIPS_MAX_COORD

extern "C" {
    fn vips_init(argv0: *const c_char) -> c_int;
    fn vips_cache_set_max(max: c_int);
    fn vips_concurrency_set(threads: c_int);
    fn vips_image_new_from_file(name: *const c_char, ...) -> *mut VipsImage;
    fn vips_image_get_width(image: *mut VipsImage) -> c_int;
    fn vips_image_get_height(image: *mut VipsImage) -> c_int;
    fn vips_image_get_orientation(image: *mut VipsImage) -> c_int;
    fn vips_image_hasalpha(image: *mut VipsImage) -> c_int;
    fn vips_image_get_page_height(image: *mut VipsImage) -> c_int;
    fn vips_image_get_n_pages(image: *mut VipsImage) -> c_int;
    fn vips_thumbnail(filename: *const c_char, out: *mut *mut VipsImage, width: c_int, ...) -> c_int;
    fn vips_image_write_to_file(image: *mut VipsImage, name: *const c_char, ...) -> c_int;
    fn vips_error_buffer() -> *const c_char;
    fn vips_error_clear();
    fn g_object_unref(object: *mut c_void);
}

fn init() {
    static INIT: Once = Once::new();
    INIT.call_once(|| unsafe {
        vips_init(c"allcompress".as_ptr());
        // Nama file sementara dipakai ulang, jadi cache operasi dimatikan.
        vips_cache_set_max(0);
    });
}

fn last_error() -> String {
    unsafe {
        let msg = CStr::from_ptr(vips_error_buffer()).to_string_lossy().trim().to_string();
        vips_error_clear();
        msg
    }
}

struct Image(*mut VipsImage);
impl Drop for Image {
    fn drop(&mut self) {
        unsafe { g_object_unref(self.0.cast()) }
    }
}

fn cstr(s: &str) -> Result<CString, String> {
    CString::new(s).map_err(|_| "nama file tidak valid".to_string())
}

/// Jumlah halaman/frame; Err kalau libvips tidak bisa membaca file ini.
fn pages(path: &str) -> Result<i32, String> {
    let p = cstr(path)?;
    unsafe {
        let img = vips_image_new_from_file(p.as_ptr(), ptr::null::<c_char>());
        if img.is_null() {
            return Err(last_error());
        }
        let img = Image(img);
        Ok(vips_image_get_n_pages(img.0))
    }
}

/// Animasi (GIF/WebP/JXL dengan banyak frame)?
pub fn is_animated(input: &Path) -> bool {
    init();
    let ext = input.extension().and_then(|e| e.to_str()).unwrap_or("").to_ascii_lowercase();
    matches!(ext.as_str(), "gif" | "webp" | "jxl")
        && input.to_str().and_then(|p| pages(p).ok()).is_some_and(|n| n > 1)
}

pub fn has_alpha(input: &Path) -> bool {
    init();
    let Some(Ok(p)) = input.to_str().map(cstr) else { return false };
    unsafe {
        let img = vips_image_new_from_file(p.as_ptr(), ptr::null::<c_char>());
        if img.is_null() {
            last_error();
            return false;
        }
        let img = Image(img);
        vips_image_hasalpha(img.0) != 0
    }
}

/// Batas thread libvips (0 = otomatis).
pub fn set_threads(threads: u32) {
    init();
    unsafe { vips_concurrency_set(threads.min(64) as c_int) }
}

/// Ukuran (lebar, tinggi) setelah rotasi EXIF; untuk animasi ukuran satu frame.
pub fn dimensions(input: &Path) -> Result<(u32, u32), String> {
    init();
    let p = cstr(input.to_str().ok_or("path bukan UTF-8")?)?;
    unsafe {
        let img = vips_image_new_from_file(p.as_ptr(), ptr::null::<c_char>());
        if img.is_null() {
            return Err(last_error());
        }
        let img = Image(img);
        let (mut w, mut h) = (vips_image_get_width(img.0), vips_image_get_height(img.0));
        if vips_image_get_n_pages(img.0) > 1 {
            h = h.min(vips_image_get_page_height(img.0));
        }
        if vips_image_get_orientation(img.0) >= 5 {
            std::mem::swap(&mut w, &mut h);
        }
        Ok((w.max(1) as u32, h.max(1) as u32))
    }
}

pub fn convert(input: &Path, output: &Path, resize: &Resize, save_opts: &str) -> Result<(), String> {
    init();
    // libvips membaca "[...]" di akhir nama sebagai opsi; Kotlin memberi nama sementara yang aman.
    let mut src = input.to_str().ok_or("path bukan UTF-8")?.to_string();
    let (sw, sh) = dimensions(input)?;
    let t = resize.target(sw, sh);
    if is_animated(input) {
        src.push_str("[n=-1]");
    }
    let unchanged = (t.width, t.height) == (sw, sh);
    let (width, height, size, crop) = if unchanged {
        (NO_LIMIT, NO_LIMIT, VIPS_SIZE_DOWN, 0)
    } else if t.crop {
        (t.width as c_int, t.height as c_int, VIPS_SIZE_BOTH, VIPS_CROP_CENTRE)
    } else {
        (t.width as c_int, t.height as c_int, VIPS_SIZE_FORCE, 0)
    };
    let src = cstr(&src)?;
    let dst = cstr(&format!("{}{}", output.to_str().ok_or("path bukan UTF-8")?, save_opts))?;
    unsafe {
        let mut out: *mut VipsImage = ptr::null_mut();
        // vips_thumbnail sekaligus memutar gambar sesuai EXIF.
        let rc = vips_thumbnail(
            src.as_ptr(),
            &mut out,
            width,
            c"height".as_ptr(),
            height,
            c"size".as_ptr(),
            size,
            c"crop".as_ptr(),
            crop,
            ptr::null::<c_char>(),
        );
        if rc != 0 {
            return Err(last_error());
        }
        let out = Image(out);
        if vips_image_write_to_file(out.0, dst.as_ptr(), ptr::null::<c_char>()) != 0 {
            return Err(last_error());
        }
    }
    Ok(())
}
