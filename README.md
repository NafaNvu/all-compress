# All Compress

Kompres foto dan video di Android (arm64, Android 10+).

## Build APK
Unggah seluruh isi folder ini (termasuk `.github`) ke repo GitHub. Tab **Actions** → **Build APK** →
unduh artifact `AllCompress-apk`. Build pertama lama karena semua library native dikompilasi.

## Susunan
- `rust/` mesin kompresi (libvips + FFmpeg) dan JNI
- `app/` UI Kotlin dan foreground service
- `android-deps/` library native via vcpkg (libjpeg-turbo, libwebp, libheif + libde265 + aom, x264)

## Format
- Foto masuk: JPEG, PNG/APNG, GIF, WebP, AVIF, HEIC/HEIF, BMP, TIFF, JXR, JPEG 2000, JXL, PSD/PSB, AI (berbasis PDF), SVG, ICO/CUR/ICNS, TGA, DDS, EXR, HDR, IFF, PNM/PFM, PCX, WBMP, XBM, XPM, RAW kamera (LibRaw).
- Foto keluar: JPEG, WebP, AVIF. Animasi keluar WebP.
- Video masuk: format yang dikenal FFmpeg. Audio saja (mis. F4A, M4A, OGG) jadi M4A.
- Video keluar: MP4 (H.264 + AAC).
- Belum: MNG, BRAW, EPS tanpa pratinjau TIFF, AI non-PDF. MOI hanya metadata (bukan video). DIB tanpa header file, R3D, dan sebagian RAW langka tergantung dukungan library.

## Resolusi dan preview
Preset video dan foto, rasio 16:9 / 4:3 / 1:1 / 9:16 / 3:2, custom (ukuran, persen, batas maksimum/minimum), dan mode Auto
(termasuk target ukuran dan bitrate). Preview langsung: foto hasil jadi, video cuplikan 3 detik.

## Pengaturan (0.0.4)
Tema terang/gelap/sistem, codec video (H.264, H.265, AV1, VP8, VP9, MPEG-4, MPEG-2, ProRes, DNxHR, salin), mode CRF/CBR/ABR/target/two-pass/lossless,
encoder hardware, potong/crop/putar/balik/stabilisasi/gabung, pengaturan audio, format foto, hapus metadata, watermark, warna, info media + PSNR/SSIM.
Belum ada: VMAF, batch rename file asli, hapus latar berbasis AI.

## Lisensi
FFmpeg di sini dibangun dengan x264 (GPL), jadi APK yang disebarkan harus mengikuti GPL.
