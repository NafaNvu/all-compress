/* Decode JPEG XR (.jxr/.hdp/.wdp) menjadi PAM/PPM/PGM memakai jxrlib. */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <JXRGlue.h>

int ac_jxr_to_pnm(const char *in, const char *out)
{
    PKCodecFactory *factory = NULL;
    PKImageDecode *dec = NULL;
    PKFormatConverter *conv = NULL;
    U8 *buf = NULL;
    FILE *f = NULL;
    I32 w = 0, h = 0, y;
    int channels = 0, rc = -1, i;
    const PKPixelFormatGUID *targets[3];
    const int bytes[3] = {4, 3, 1};

    targets[0] = &GUID_PKPixelFormat32bppRGBA;
    targets[1] = &GUID_PKPixelFormat24bppRGB;
    targets[2] = &GUID_PKPixelFormat8bppGray;

    if (Failed(PKCreateCodecFactory(&factory, WMP_SDK_VERSION))) goto done;
    if (Failed(factory->CreateDecoderFromFile(in, &dec))) goto done;
    if (Failed(dec->GetSize(dec, &w, &h)) || w <= 0 || h <= 0 || (long long)w * h > 100000000LL) goto done;

    for (i = 0; i < 3 && !channels; i++) {
        if (Failed(factory->CreateFormatConverter(&conv))) goto done;
        if (!Failed(conv->Initialize(conv, dec, NULL, *targets[i])))
            channels = bytes[i];
        else {
            conv->Release(&conv);
            conv = NULL;
        }
    }
    if (!channels) goto done;

    {
        /* konversi dilakukan di tempat, jadi baris dibuat cukup lebar untuk format sumber */
        size_t stride = (size_t)w * 16;
        PKRect rect = {0, 0, 0, 0};
        rect.Width = w;
        rect.Height = h;
        buf = malloc(stride * (size_t)h);
        if (!buf || Failed(conv->Copy(conv, &rect, buf, (U32)stride))) goto done;
        f = fopen(out, "wb");
        if (!f) goto done;
        if (channels == 4)
            fprintf(f, "P7\nWIDTH %d\nHEIGHT %d\nDEPTH 4\nMAXVAL 255\nTUPLTYPE RGB_ALPHA\nENDHDR\n", (int)w, (int)h);
        else
            fprintf(f, "P%d\n%d %d\n255\n", channels == 3 ? 6 : 5, (int)w, (int)h);
        for (y = 0; y < h; y++)
            if (fwrite(buf + stride * (size_t)y, (size_t)channels, (size_t)w, f) != (size_t)w) goto done;
        rc = 0;
    }
done:
    if (f) fclose(f);
    free(buf);
    if (conv) conv->Release(&conv);
    if (dec) dec->Release(&dec);
    if (factory) factory->Release(&factory);
    return rc;
}
