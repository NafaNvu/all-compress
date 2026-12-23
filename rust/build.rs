fn main() {
    let android = std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("android");
    // Android: libvips dan semua codec-nya ditautkan statis (hasil vcpkg).
    pkg_config::Config::new()
        .statik(android)
        .probe("vips")
        .expect("libvips tidak ditemukan (cek PKG_CONFIG_LIBDIR)");
    if android {
        // Lewat linker (clang NDK) supaya lokasi libc++ ditemukan otomatis.
        for lib in ["-lc++_static", "-lc++abi"] {
            println!("cargo:rustc-link-arg={lib}");
        }
        println!("cargo:rustc-link-arg=-Wl,--no-undefined");
        println!("cargo:rustc-link-arg=-Wl,-z,max-page-size=16384");
    }
}
