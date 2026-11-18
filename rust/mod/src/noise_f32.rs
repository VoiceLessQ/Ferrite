//! 26.3 float noise volume kernels, op for op with vanilla so every float matches bit for bit.

// GradientNoise.GRADIENT as (x, y, z).
const GRADIENT: [[i32; 3]; 16] = [
    [1, 1, 0],
    [-1, 1, 0],
    [1, -1, 0],
    [-1, -1, 0],
    [1, 0, 1],
    [-1, 0, 1],
    [1, 0, -1],
    [-1, 0, -1],
    [0, 1, 1],
    [0, -1, 1],
    [0, 1, -1],
    [0, -1, -1],
    [1, 1, 0],
    [0, -1, 1],
    [-1, 1, 0],
    [0, -1, -1],
];

// Math.nextDown(1.6777216E7)
const HALF_ROUND_OFF: f64 = f64::from_bits(0x416F_FFFF_FFFF_FFFF);
const ROUND_OFF: f64 = 3.3554432E7;
// The float literal 1.0E-7F widened, as SmearedPerlinNoise.computeFudgeY adds it.
const FUDGE_EPSILON: f64 = 1.0e-7_f32 as f64;

#[inline(always)]
fn wrap(x: f64) -> f64 {
    if x >= -HALF_ROUND_OFF && x < HALF_ROUND_OFF {
        x
    } else {
        x - (x / ROUND_OFF + 0.5).floor() * ROUND_OFF
    }
}

// Mth.floor(double) on 26.3: (int) Math.floor(v).
#[inline(always)]
fn floor(v: f64) -> i32 {
    v.floor() as i32
}

#[inline(always)]
fn smoothstep(x: f32) -> f32 {
    x * x * x * (x * (x * 6.0 - 15.0) + 10.0)
}

#[inline(always)]
fn lerp(alpha: f32, p0: f32, p1: f32) -> f32 {
    p0 + alpha * (p1 - p0)
}

#[inline(always)]
fn lerp2(a1: f32, a2: f32, x00: f32, x10: f32, x01: f32, x11: f32) -> f32 {
    lerp(a2, lerp(a1, x00, x10), lerp(a1, x01, x11))
}

#[inline(always)]
fn lerp3(
    a1: f32,
    a2: f32,
    a3: f32,
    x000: f32,
    x100: f32,
    x010: f32,
    x110: f32,
    x001: f32,
    x101: f32,
    x011: f32,
    x111: f32,
) -> f32 {
    lerp(a3, lerp2(a1, a2, x000, x100, x010, x110), lerp2(a1, a2, x001, x101, x011, x111))
}

#[inline(always)]
fn fudge_y(original_y: f64, relative_y: f64, fudge_y_scale: f64) -> f64 {
    let limit = if original_y >= 0.0 && original_y < relative_y { original_y } else { relative_y };
    floor(limit / fudge_y_scale + FUDGE_EPSILON) as f64 * fudge_y_scale
}

// The per-point blend of PerlinNoise.addToVolume, given the eight corner terms of the current lattice cell.
#[inline(always)]
fn blend(ax: f32, ay: f32, az: f32, ry: f32, d: &[f32; 8], g: &[f32; 8]) -> f32 {
    let ry1 = ry - 1.0;
    lerp3(
        ax,
        ay,
        az,
        d[0] + g[0] * ry,
        d[1] + g[1] * ry,
        d[2] + g[2] * ry1,
        d[3] + g[3] * ry1,
        d[4] + g[4] * ry,
        d[5] + g[5] * ry,
        d[6] + g[6] * ry1,
        d[7] + g[7] * ry1,
    )
}

#[derive(Clone, Copy, Debug)]
pub struct Volume {
    pub size_x: i32,
    pub size_y: i32,
    pub size_z: i32,
    pub min_x: i32,
    pub min_y: i32,
    pub min_z: i32,
    pub step_x: i32,
    pub step_y: i32,
    pub step_z: i32,
}

impl Volume {
    #[inline(always)]
    pub fn block_x(&self, i: i32) -> i32 {
        self.min_x.wrapping_add(i.wrapping_mul(self.step_x))
    }

    #[inline(always)]
    pub fn block_y(&self, i: i32) -> i32 {
        self.min_y.wrapping_add(i.wrapping_mul(self.step_y))
    }

    #[inline(always)]
    pub fn block_z(&self, i: i32) -> i32 {
        self.min_z.wrapping_add(i.wrapping_mul(self.step_z))
    }

    pub fn size(&self) -> usize {
        self.size_x as usize * self.size_y as usize * self.size_z as usize
    }

    // DensityVolume.indexUnchecked: Y innermost.
    #[inline(always)]
    pub fn index(&self, x: i32, y: i32, z: i32) -> usize {
        (y + (x + z * self.size_x) * self.size_y) as usize
    }
}

// One PerlinNoise, or a SmearedPerlinNoise when fudge_y_scale is set.
#[derive(Clone, Debug)]
pub struct Octave {
    pub perms: [u8; 256],
    pub offset_x: f64,
    pub offset_y: f64,
    pub offset_z: f64,
    pub fudge_y_scale: Option<f64>,
}

#[derive(Clone, Debug)]
pub struct Layer {
    pub octave: Octave,
    pub frequency: f64,
    pub amplitude: f32,
}

// NoiseStack: layers summed into the buffer in order.
#[derive(Clone, Debug, Default)]
pub struct Stack {
    pub layers: Vec<Layer>,
}

// Per-call tables for the hoisted kernel, reused across calls.
#[derive(Default)]
pub struct Scratch {
    floor_y: Vec<i32>,
    alpha_y: Vec<f32>,
    rel_y: Vec<f32>,
    runs: Vec<(usize, usize, i32)>,
    cols: Vec<(f32, f32, i32, i32)>,
    rows: Vec<(f32, f32, i32)>,
}

impl Octave {
    #[inline(always)]
    fn permute(&self, x: i32) -> i32 {
        self.perms[(x & 0xFF) as usize] as i32
    }

    #[inline(always)]
    fn grad(&self, x: i32) -> [i32; 3] {
        GRADIENT[(self.permute(x) & 15) as usize]
    }

    // The xz dot products and y gradients of the eight corners, in vanilla's 000, 100, 010, 110, 001, 101, 011, 111 order.
    #[inline(always)]
    fn corners(&self, x0: i32, x1: i32, floor_y: i32, floor_z: i32, rx: f32, rz: f32, d: &mut [f32; 8], g: &mut [f32; 8]) {
        let xy00 = self.permute(x0.wrapping_add(floor_y));
        let xy01 = self.permute(x0.wrapping_add(floor_y).wrapping_add(1));
        let xy10 = self.permute(x1.wrapping_add(floor_y));
        let xy11 = self.permute(x1.wrapping_add(floor_y).wrapping_add(1));
        let rx1 = rx - 1.0;
        let rz1 = rz - 1.0;
        let hashes = [xy00, xy10, xy01, xy11];
        let xs = [rx, rx1, rx, rx1];
        for i in 0..4 {
            let lo = self.grad(hashes[i].wrapping_add(floor_z));
            d[i] = lo[0] as f32 * xs[i] + lo[2] as f32 * rz;
            g[i] = lo[1] as f32;
            let hi = self.grad(hashes[i].wrapping_add(floor_z).wrapping_add(1));
            d[i + 4] = hi[0] as f32 * xs[i] + hi[2] as f32 * rz1;
            g[i + 4] = hi[1] as f32;
        }
    }

    // PerlinNoise.addToVolume, or SmearedPerlinNoise.addToVolume, line for line.
    pub fn add_to_volume(&self, buf: &mut [f32], v: &Volume, xz_scale: f64, y_scale: f64, amplitude: f32) {
        let mut d = [0f32; 8];
        let mut g = [0f32; 8];
        let mut index = 0usize;
        for iz in 0..v.size_z {
            let z = wrap(v.block_z(iz) as f64 * xz_scale) + self.offset_z;
            let floor_z = floor(z);
            let rz = (z - floor_z as f64) as f32;
            let az = smoothstep(rz);
            for ix in 0..v.size_x {
                let x = wrap(v.block_x(ix) as f64 * xz_scale) + self.offset_x;
                let floor_x = floor(x);
                let rx = (x - floor_x as f64) as f32;
                let x0 = self.permute(floor_x);
                let x1 = self.permute(floor_x.wrapping_add(1));
                let ax = smoothstep(rx);
                let mut last_floor_y = i32::MIN;
                for iy in 0..v.size_y {
                    let original_y = v.block_y(iy) as f64 * y_scale;
                    let y = wrap(original_y) + self.offset_y;
                    let floor_y = floor(y);
                    let (ay, ry) = match self.fudge_y_scale {
                        None => {
                            let ry = (y - floor_y as f64) as f32;
                            (smoothstep(ry), ry)
                        }
                        Some(scale) => {
                            let rel = y - floor_y as f64;
                            (smoothstep(rel as f32), (rel - fudge_y(original_y, rel, scale)) as f32)
                        }
                    };
                    if last_floor_y != floor_y {
                        self.corners(x0, x1, floor_y, floor_z, rx, rz, &mut d, &mut g);
                        last_floor_y = floor_y;
                    }
                    buf[index] += amplitude * blend(ax, ay, az, ry, &d, &g);
                    index += 1;
                }
            }
        }
    }

    // Same floats as add_to_volume; the row, column and lattice work runs once per call or per run of equal floor_y.
    #[inline(always)]
    fn add_hoisted_body(&self, buf: &mut [f32], v: &Volume, xz_scale: f64, y_scale: f64, amplitude: f32, s: &mut Scratch) {
        let (sx, sy, sz) = (v.size_x as usize, v.size_y as usize, v.size_z as usize);
        s.floor_y.clear();
        s.alpha_y.clear();
        s.rel_y.clear();
        s.runs.clear();
        for iy in 0..v.size_y {
            let original_y = v.block_y(iy) as f64 * y_scale;
            let y = wrap(original_y) + self.offset_y;
            let floor_y = floor(y);
            let (ay, ry) = match self.fudge_y_scale {
                None => {
                    let ry = (y - floor_y as f64) as f32;
                    (smoothstep(ry), ry)
                }
                Some(scale) => {
                    let rel = y - floor_y as f64;
                    (smoothstep(rel as f32), (rel - fudge_y(original_y, rel, scale)) as f32)
                }
            };
            s.floor_y.push(floor_y);
            s.alpha_y.push(ay);
            s.rel_y.push(ry);
        }
        let mut start = 0usize;
        for iy in 1..=sy {
            if iy == sy || s.floor_y[iy] != s.floor_y[start] {
                s.runs.push((start, iy, s.floor_y[start]));
                start = iy;
            }
        }
        s.cols.clear();
        for ix in 0..v.size_x {
            let x = wrap(v.block_x(ix) as f64 * xz_scale) + self.offset_x;
            let floor_x = floor(x);
            let rx = (x - floor_x as f64) as f32;
            s.cols.push((rx, smoothstep(rx), self.permute(floor_x), self.permute(floor_x.wrapping_add(1))));
        }
        s.rows.clear();
        for iz in 0..v.size_z {
            let z = wrap(v.block_z(iz) as f64 * xz_scale) + self.offset_z;
            let floor_z = floor(z);
            let rz = (z - floor_z as f64) as f32;
            s.rows.push((rz, smoothstep(rz), floor_z));
        }
        let mut d = [0f32; 8];
        let mut g = [0f32; 8];
        for iz in 0..sz {
            let (rz, az, floor_z) = s.rows[iz];
            for ix in 0..sx {
                let (rx, ax, x0, x1) = s.cols[ix];
                let base = (ix + iz * sx) * sy;
                for &(lo, hi, floor_y) in &s.runs {
                    self.corners(x0, x1, floor_y, floor_z, rx, rz, &mut d, &mut g);
                    let out = &mut buf[base + lo..base + hi];
                    for ((o, &ay), &ry) in out.iter_mut().zip(&s.alpha_y[lo..hi]).zip(&s.rel_y[lo..hi]) {
                        *o += amplitude * blend(ax, ay, az, ry, &d, &g);
                    }
                }
            }
        }
    }

    #[cfg(target_arch = "x86_64")]
    #[target_feature(enable = "avx2")]
    unsafe fn add_hoisted_avx2(&self, buf: &mut [f32], v: &Volume, xz_scale: f64, y_scale: f64, amplitude: f32, s: &mut Scratch) {
        self.add_hoisted_body(buf, v, xz_scale, y_scale, amplitude, s)
    }

    pub fn add_to_volume_hoisted(&self, buf: &mut [f32], v: &Volume, xz_scale: f64, y_scale: f64, amplitude: f32, s: &mut Scratch) {
        #[cfg(target_arch = "x86_64")]
        if std::arch::is_x86_feature_detected!("avx2") {
            // SAFETY: avx2 was detected at runtime.
            return unsafe { self.add_hoisted_avx2(buf, v, xz_scale, y_scale, amplitude, s) };
        }
        self.add_hoisted_body(buf, v, xz_scale, y_scale, amplitude, s)
    }
}

impl Stack {
    // NoiseStack.addToVolume: each layer at its own frequency and amplitude.
    pub fn add_to_volume(&self, buf: &mut [f32], v: &Volume, xz_scale: f64, y_scale: f64, amplitude: f32) {
        for layer in &self.layers {
            let f = layer.frequency;
            layer.octave.add_to_volume(buf, v, xz_scale * f, y_scale * f, amplitude * layer.amplitude);
        }
    }

    pub fn add_to_volume_hoisted(&self, buf: &mut [f32], v: &Volume, xz_scale: f64, y_scale: f64, amplitude: f32, s: &mut Scratch) {
        for layer in &self.layers {
            let f = layer.frequency;
            layer.octave.add_to_volume_hoisted(buf, v, xz_scale * f, y_scale * f, amplitude * layer.amplitude, s);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::xoroshiro::Xoroshiro128PlusPlus;

    fn octave(rng: &mut Xoroshiro128PlusPlus, fudge_y_scale: Option<f64>) -> Octave {
        let mut perms = [0u8; 256];
        for (i, p) in perms.iter_mut().enumerate() {
            *p = i as u8;
        }
        for i in 0..256 {
            let j = i + (rng.next_long() as u64 % (256 - i) as u64) as usize;
            perms.swap(i, j);
        }
        let unit = |r: &mut Xoroshiro128PlusPlus| (r.next_long() as u64 >> 11) as f64 / (1u64 << 53) as f64;
        Octave {
            perms,
            offset_x: unit(rng) * 256.0,
            offset_y: unit(rng) * 256.0,
            offset_z: unit(rng) * 256.0,
            fudge_y_scale,
        }
    }

    // BlendedNoise fudge scales: limit 684.412 and main 4.277575, each halved per octave.
    fn fudge_ladder() -> Vec<Option<f64>> {
        let mut out = vec![None];
        for k in 0..16 {
            out.push(Some(684.412 / (1u32 << k) as f64));
        }
        for k in 0..8 {
            out.push(Some(4.277575000000001 / (1u32 << k) as f64));
        }
        out
    }

    // The hoisted kernel must reproduce the line-for-line mirror bit for bit, on plain and smeared octaves.
    #[test]
    fn hoisted_matches_mirror_bits() {
        let mut rng = Xoroshiro128PlusPlus::new(0x5eed_1234, 0x0dd_ba11);
        let volumes = [
            Volume { size_x: 5, size_y: 49, size_z: 5, min_x: 1600, min_y: -64, min_z: -2400, step_x: 4, step_y: 8, step_z: 4 },
            Volume { size_x: 16, size_y: 24, size_z: 16, min_x: -32, min_y: -8, min_z: 48, step_x: 1, step_y: 1, step_z: 1 },
            Volume { size_x: 5, size_y: 1, size_z: 5, min_x: 30_000_000, min_y: 0, min_z: -30_000_000, step_x: 4, step_y: 8, step_z: 4 },
        ];
        let scales = [(1.0, 0.6666666666666666), (171.103, 85.5515), (2.1387875, 0.534696875), (0.0001, 1500.0)];
        let mut scratch = Scratch::default();
        for fudge in fudge_ladder() {
            let smeared = fudge.is_some();
            for _ in 0..4 {
                let oct = octave(&mut rng, fudge);
                for v in &volumes {
                    for &(xz, y) in &scales {
                        for freq in [1.0, 0.5, 1.0 / 128.0, 1.0 / 32768.0] {
                            let mut a = vec![0.25f32; v.size()];
                            let mut b = a.clone();
                            oct.add_to_volume(&mut a, v, xz * freq, y * freq, 0.7);
                            oct.add_to_volume_hoisted(&mut b, v, xz * freq, y * freq, 0.7, &mut scratch);
                            for i in 0..a.len() {
                                assert_eq!(a[i].to_bits(), b[i].to_bits(), "smeared={smeared} v={v:?} xz={xz} y={y} f={freq} i={i}");
                            }
                        }
                    }
                }
            }
        }
    }
}
