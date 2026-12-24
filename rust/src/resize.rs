//! Aturan resolusi, dipakai foto dan video.

#[derive(Clone, Copy, PartialEq, Debug, Default)]
pub enum Kind {
    #[default]
    Original,
    /// Kotak `width` x `height`; salah satunya boleh 0 (tanpa batas).
    Box,
    Percent,
}

#[derive(Clone, Copy, PartialEq, Debug, Default)]
pub enum Fit {
    /// Muat di dalam kotak, rasio asli terjaga.
    #[default]
    Inside,
    /// Penuhi kotak lalu potong tengah.
    Crop,
    /// Paksa persis, rasio boleh berubah.
    Stretch,
}

#[derive(Clone, Copy, PartialEq, Debug, Default)]
pub struct Resize {
    pub kind: Kind,
    pub width: u32,
    pub height: u32,
    pub percent: u32,
    pub fit: Fit,
    pub upscale: bool,
    /// Kotak preset diputar mengikuti orientasi sumber.
    pub follow_orientation: bool,
    /// Sisi pendek hasil tidak boleh di bawah ini (selama sumbernya cukup besar).
    pub min_side: u32,
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Target {
    pub width: u32,
    pub height: u32,
    pub crop: bool,
}

const MAX_SIDE: f64 = 16384.0;

impl Resize {
    pub fn target(&self, sw: u32, sh: u32) -> Target {
        let (sw_f, sh_f) = (f64::from(sw.max(1)), f64::from(sh.max(1)));
        let same = Target { width: sw, height: sh, crop: false };
        let (mut bw, mut bh) = (f64::from(self.width), f64::from(self.height));
        if self.follow_orientation && bw > 0.0 && bh > 0.0 && (sh > sw) != (bh > bw) {
            std::mem::swap(&mut bw, &mut bh);
        }
        let (mut w, mut h, mut crop) = match self.kind {
            Kind::Original => return same,
            Kind::Percent => {
                let s = f64::from(self.percent.max(1)) / 100.0;
                let s = if self.upscale { s } else { s.min(1.0) };
                (sw_f * s, sh_f * s, false)
            }
            Kind::Box if bw <= 0.0 && bh <= 0.0 => return same,
            Kind::Box => {
                let rx = if bw > 0.0 { bw / sw_f } else { f64::INFINITY };
                let ry = if bh > 0.0 { bh / sh_f } else { f64::INFINITY };
                let both = bw > 0.0 && bh > 0.0;
                match self.fit {
                    Fit::Crop if both => {
                        // tanpa upscale: kecilkan kotaknya, rasionya tetap
                        let need = rx.max(ry);
                        let k = if !self.upscale && need > 1.0 { 1.0 / need } else { 1.0 };
                        (bw * k, bh * k, true)
                    }
                    Fit::Stretch if both => {
                        if self.upscale {
                            (bw, bh, false)
                        } else {
                            (bw.min(sw_f), bh.min(sh_f), false)
                        }
                    }
                    _ => {
                        let s = rx.min(ry);
                        let s = if self.upscale { s } else { s.min(1.0) };
                        (sw_f * s, sh_f * s, false)
                    }
                }
            }
        };
        let floor = f64::from(self.min_side).min(sw_f.min(sh_f));
        if floor > 0.0 && w.min(h) < floor {
            let k = floor / w.min(h);
            w *= k;
            h *= k;
        }
        let over = w.max(h) / MAX_SIDE;
        if over > 1.0 {
            w /= over;
            h /= over;
        }
        let (width, height) = ((w.round() as u32).max(1), (h.round() as u32).max(1));
        if width == sw && height == sh {
            crop = false;
        }
        Target { width, height, crop }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn boxed(w: u32, h: u32, fit: Fit) -> Resize {
        Resize { kind: Kind::Box, width: w, height: h, fit, follow_orientation: true, ..Default::default() }
    }

    fn size(t: Target) -> (u32, u32) {
        (t.width, t.height)
    }

    #[test]
    fn rules() {
        assert_eq!(size(boxed(1280, 720, Fit::Inside).target(1920, 1080)), (1280, 720));
        // video tegak: preset ikut diputar
        assert_eq!(size(boxed(1280, 720, Fit::Inside).target(1080, 1920)), (720, 1280));
        // tidak memperbesar
        assert_eq!(size(boxed(3840, 2160, Fit::Inside).target(640, 480)), (640, 480));
        assert_eq!(size(boxed(1080, 1080, Fit::Crop).target(1920, 1080)), (1080, 1080));
        assert_eq!(size(boxed(2048, 2048, Fit::Crop).target(1920, 1080)), (1080, 1080));
        assert_eq!(size(boxed(640, 640, Fit::Stretch).target(1920, 1080)), (640, 640));
        assert_eq!(size(boxed(0, 540, Fit::Inside).target(1920, 1080)), (960, 540));
        let half = Resize { kind: Kind::Percent, percent: 50, ..Default::default() };
        assert_eq!(size(half.target(1000, 600)), (500, 300));
    }
}
