package nafa.nekolabs.compressbkp

object Formats {
    private fun set(s: String) = s.split(' ').toSet()

    val photo = set(
        "jpg jpeg jpe jif jfif jfi png apng gif webp avif heic heif hif bmp dib tif tiff jxr hdp wdp jp2 j2k jpf jpx " +
            "jpm mj2 jxl psd psb ai eps svg svgz ico icns tga dds exr hdr iff pbm pgm ppm pnm pfm pcx wbmp xbm xpm " +
            "cur dng cr2 cr3 nef arw srw orf rw2 pef raf 3fr ari bay cap data dcs dcr drf eip erf fff gpr iiq k25 " +
            "kdc mdc mef mos mrw nrw obm p1 p2 p3 p4 p5 p6 r3d raw rwl sr2 srf sti mng",
    )

    val video = set(
        "mp4 m4v mkv mov avi wmv flv f4v webm mpg mpeg mpe m1v m2v mpv m2ts mts ts m2t vob evo ogv ogg 3gp 3g2 " +
            "3gpp 3gpp2 divx xvid asf rm rmvb mxf gxf nsv yuv y4m h264 264 avc h265 265 hevc h266 vvc av1 ivf vp8 " +
            "vp9 mj2 r3d braw dnxhd mod moi tod dv dif amv dav rec wtv dvr-ms f4p f4a f4b m4a gif",
    )
}
