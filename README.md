# All Compress (`nafa.nekolabs.compressbkp`)

Kompres foto dan video di Android (arm64, Android 10+).

## Build APK
Unggah seluruh isi folder ini (termasuk `.github`) ke repo GitHub. Tab **Actions** → **Build APK** →
unduh artifact `AllCompress-apk`. Build pertama lama karena semua library native dikompilasi.

## Susunan
- `rust/` mesin kompresi (libvips + FFmpeg) dan JNI
- `app/` UI Kotlin dan foreground service
- `android-deps/` library native via vcpkg (libjpeg-turbo, libwebp, libheif + libde265 + aom, x264)

## Format
- Masuk: format video yang dikenal FFmpeg; JPEG, PNG, WebP, GIF, TIFF, HEIC, AVIF, lalu BMP dan lainnya lewat FFmpeg.
- Keluar: video MP4 (H.264 + AAC); foto JPEG, WebP, atau AVIF. GIF/WebP animasi hanya ke WebP.
- Belum: RAW kamera (DNG/CR2/NEF), SVG, keluaran HEIC.

## Lisensi
FFmpeg di sini dibangun dengan x264 (GPL), jadi APK yang disebarkan harus mengikuti GPL.
