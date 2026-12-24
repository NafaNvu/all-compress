fn main() {
    let android = std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("android");
    // Lokasi header/lib JXR: hasil vcpkg di Android, paket libjxr-dev di Linux.
    let prefix = std::env::var("JXR_PREFIX").unwrap_or_else(|_| "/usr".into());
    cc::Build::new()
        .file("csrc/jxr.c")
        .include(format!("{prefix}/include/jxrlib"))
        .define("__ANSI__", None)
        .define("DISABLE_PERF_MEASUREMENT", None)
        .warnings(false)
        .compile("acjxr");
    if android {
        println!("cargo:rustc-link-search=native={prefix}/lib");
        println!("cargo:rustc-link-lib=static=jxrglue");
        println!("cargo:rustc-link-lib=static=jpegxr");
    } else {
        println!("cargo:rustc-link-lib=jxrglue");
        println!("cargo:rustc-link-lib=jpegxr");
    }
    println!("cargo:rerun-if-changed=csrc/jxr.c");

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
