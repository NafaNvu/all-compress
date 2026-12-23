fn main() {
    let android = std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("android");
    // Android: libvips dan semua codec-nya ditautkan statis (hasil vcpkg).
    pkg_config::Config::new()
        .statik(android)
        .probe("vips")
        .expect("libvips tidak ditemukan (cek PKG_CONFIG_LIBDIR)");
    if android {
        // Library C++ (libheif, aom) memakai libc++_shared.so yang ikut dikemas di APK.
        println!("cargo:rustc-link-arg=-lc++_shared");
        println!("cargo:rustc-link-arg=-Wl,--no-undefined");
        println!("cargo:rustc-link-arg=-Wl,-z,max-page-size=16384");
    }
}
