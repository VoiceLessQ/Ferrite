//! InterpolatedFunction's block-step fill on 26.3: vanilla's floats, with a full cell's sixteen columns run side by side.

use crate::noise_f32::Volume;

#[inline(always)]
fn lerp(alpha: f32, p0: f32, p1: f32) -> f32 {
    p0 + alpha * (p1 - p0)
}

#[derive(Clone, Copy, Debug)]
pub struct Cells {
    pub size_xz: i32,
    pub size_y: i32,
    pub inv_xz: f32,
    pub inv_y: f32,
}

// The loops of InterpolatedFunction.Sampler.sampleWithBlockStep after its input fill; callers check the bounds first.
pub fn fill(cells: &Cells, cell: &[f32], cv: &Volume, counts: (i32, i32, i32), out: &mut [f32], ov: &Volume) {
    let (count_x, count_y, count_z) = counts;
    for cell_z in 0..count_z {
        let next_z = (cell_z + 1).min(cv.size_z - 1);
        for cell_x in 0..count_x {
            let next_x = (cell_x + 1).min(cv.size_x - 1);
            let mut v000 = cell[cv.index(cell_x, 0, cell_z)];
            let mut v100 = cell[cv.index(next_x, 0, cell_z)];
            let mut v001 = cell[cv.index(cell_x, 0, next_z)];
            let mut v101 = cell[cv.index(next_x, 0, next_z)];
            for cell_y in 0..count_y {
                let next_y = (cell_y + 1).min(cv.size_y - 1);
                let v010 = cell[cv.index(cell_x, next_y, cell_z)];
                let v110 = cell[cv.index(next_x, next_y, cell_z)];
                let v011 = cell[cv.index(cell_x, next_y, next_z)];
                let v111 = cell[cv.index(next_x, next_y, next_z)];
                fill_cell(cells, out, ov, cv, (cell_x, cell_y, cell_z), [v000, v100, v010, v110, v001, v101, v011, v111]);
                v000 = v010;
                v100 = v110;
                v001 = v011;
                v101 = v111;
            }
        }
    }
}

// InterpolatedFunction.Sampler.fillCell; corners in vanilla's 000, 100, 010, 110, 001, 101, 011, 111 order.
#[inline(always)]
fn fill_cell(c: &Cells, out: &mut [f32], ov: &Volume, cv: &Volume, at: (i32, i32, i32), v: [f32; 8]) {
    let [v000, v100, v010, v110, v001, v101, v011, v111] = v;
    let cox = cv.block_x(at.0) - ov.min_x;
    let coy = cv.block_y(at.1) - ov.min_y;
    let coz = cv.block_z(at.2) - ov.min_z;
    let x0 = 0.max(-cox);
    let y0 = 0.max(-coy);
    let z0 = 0.max(-coz);
    let x1 = c.size_xz.min(ov.size_x - cox) - 1;
    let y1 = c.size_y.min(ov.size_y - coy) - 1;
    let z1 = c.size_xz.min(ov.size_z - coz) - 1;
    if c.size_xz == 4 && c.size_y == 8 && x0 == 0 && y0 == 0 && z0 == 0 && x1 == 3 && y1 == 7 && z1 == 3 {
        let mut value = [0f32; 16];
        let mut step = [0f32; 16];
        let mut base = [0usize; 16];
        for z in 0..4 {
            let az = z as f32 * c.inv_xz;
            let v00 = lerp(az, v000, v001);
            let v01 = lerp(az, v010, v011);
            let v10 = lerp(az, v100, v101);
            let v11 = lerp(az, v110, v111);
            for x in 0..4 {
                let ax = x as f32 * c.inv_xz;
                let v_0 = lerp(ax, v00, v10);
                let v_1 = lerp(ax, v01, v11);
                let s = (v_1 - v_0) * c.inv_y;
                let lane = (z * 4 + x) as usize;
                step[lane] = s;
                value[lane] = v_0 + s * 0.0;
                base[lane] = ov.index(cox + x, coy, coz + z);
            }
        }
        // Every lane writes eight floats from its base; the clipping above keeps them inside the output volume.
        let ptr = out.as_mut_ptr();
        for y in 0..8 {
            for lane in 0..16 {
                // SAFETY: base[lane] + y < ov.size() <= out.len(), checked by the caller before fill.
                unsafe { *ptr.add(base[lane] + y) = value[lane] };
            }
            for lane in 0..16 {
                value[lane] += step[lane];
            }
        }
        return;
    }
    for z in z0..=z1 {
        let oz = coz + z;
        let az = z as f32 * c.inv_xz;
        let v00 = lerp(az, v000, v001);
        let v01 = lerp(az, v010, v011);
        let v10 = lerp(az, v100, v101);
        let v11 = lerp(az, v110, v111);
        for x in x0..=x1 {
            let ox = cox + x;
            let ax = x as f32 * c.inv_xz;
            let v_0 = lerp(ax, v00, v10);
            let v_1 = lerp(ax, v01, v11);
            let s = (v_1 - v_0) * c.inv_y;
            let mut value = v_0 + s * y0 as f32;
            let mut idx = ov.index(ox, coy + y0, oz);
            for _ in y0..=y1 {
                out[idx] = value;
                idx += 1;
                value += s;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::xoroshiro::Xoroshiro128PlusPlus;

    // InterpolatedFunction.Sampler.fillCell as vanilla writes it, one point at a time, for the fast path to match.
    fn reference(c: &Cells, cell: &[f32], cv: &Volume, counts: (i32, i32, i32), out: &mut [f32], ov: &Volume) {
        for cell_z in 0..counts.2 {
            let next_z = (cell_z + 1).min(cv.size_z - 1);
            for cell_x in 0..counts.0 {
                let next_x = (cell_x + 1).min(cv.size_x - 1);
                let mut v = [
                    cell[cv.index(cell_x, 0, cell_z)],
                    cell[cv.index(next_x, 0, cell_z)],
                    0.0,
                    0.0,
                    cell[cv.index(cell_x, 0, next_z)],
                    cell[cv.index(next_x, 0, next_z)],
                    0.0,
                    0.0,
                ];
                for cell_y in 0..counts.1 {
                    let next_y = (cell_y + 1).min(cv.size_y - 1);
                    v[2] = cell[cv.index(cell_x, next_y, cell_z)];
                    v[3] = cell[cv.index(next_x, next_y, cell_z)];
                    v[6] = cell[cv.index(cell_x, next_y, next_z)];
                    v[7] = cell[cv.index(next_x, next_y, next_z)];
                    let cox = cv.block_x(cell_x) - ov.min_x;
                    let coy = cv.block_y(cell_y) - ov.min_y;
                    let coz = cv.block_z(cell_z) - ov.min_z;
                    for z in 0.max(-coz)..=c.size_xz.min(ov.size_z - coz) - 1 {
                        let az = z as f32 * c.inv_xz;
                        let (v00, v01) = (lerp(az, v[0], v[4]), lerp(az, v[2], v[6]));
                        let (v10, v11) = (lerp(az, v[1], v[5]), lerp(az, v[3], v[7]));
                        for x in 0.max(-cox)..=c.size_xz.min(ov.size_x - cox) - 1 {
                            let ax = x as f32 * c.inv_xz;
                            let (v_0, v_1) = (lerp(ax, v00, v10), lerp(ax, v01, v11));
                            let s = (v_1 - v_0) * c.inv_y;
                            let y0 = 0.max(-coy);
                            let mut value = v_0 + s * y0 as f32;
                            for y in y0..=c.size_y.min(ov.size_y - coy) - 1 {
                                out[ov.index(cox + x, coy + y, coz + z)] = value;
                                value += s;
                            }
                        }
                    }
                    v[0] = v[2];
                    v[1] = v[3];
                    v[4] = v[6];
                    v[5] = v[7];
                }
            }
        }
    }

    // The cell volume vanilla builds for a block volume, plus the cell counts.
    fn cell_volume(ov: &Volume, c: &Cells) -> (Volume, (i32, i32, i32)) {
        let fd = |a: i32, b: i32| a.div_euclid(b);
        let (max_x, max_y, max_z) = (ov.min_x + ov.size_x - 1, ov.min_y + ov.size_y - 1, ov.min_z + ov.size_z - 1);
        let (min_cx, min_cy, min_cz) = (fd(ov.min_x, c.size_xz), fd(ov.min_y, c.size_y), fd(ov.min_z, c.size_xz));
        let count = (fd(max_x, c.size_xz) - min_cx + 1, fd(max_y, c.size_y) - min_cy + 1, fd(max_z, c.size_xz) - min_cz + 1);
        let extra = |m: i32, s: i32, n: i32| if m.rem_euclid(s) == 0 { n } else { n + 1 };
        let cv = Volume {
            size_x: extra(max_x, c.size_xz, count.0),
            size_y: extra(max_y, c.size_y, count.1),
            size_z: extra(max_z, c.size_xz, count.2),
            min_x: min_cx * c.size_xz,
            min_y: min_cy * c.size_y,
            min_z: min_cz * c.size_xz,
            step_x: c.size_xz,
            step_y: c.size_y,
            step_z: c.size_xz,
        };
        (cv, count)
    }

    #[test]
    fn fill_matches_reference_bits() {
        let mut rng = Xoroshiro128PlusPlus::new(0x0ce1_1f11, 0x5eed);
        let shapes = [
            (Cells { size_xz: 4, size_y: 8, inv_xz: 0.25, inv_y: 0.125 }, Volume { size_x: 16, size_y: 384, size_z: 16, min_x: 1600, min_y: -64, min_z: -2400, step_x: 1, step_y: 1, step_z: 1 }),
            (Cells { size_xz: 4, size_y: 8, inv_xz: 0.25, inv_y: 0.125 }, Volume { size_x: 1, size_y: 384, size_z: 1, min_x: 1601, min_y: -64, min_z: -2397, step_x: 1, step_y: 1, step_z: 1 }),
            (Cells { size_xz: 4, size_y: 8, inv_xz: 0.25, inv_y: 0.125 }, Volume { size_x: 7, size_y: 21, size_z: 5, min_x: -3, min_y: 5, min_z: 13, step_x: 1, step_y: 1, step_z: 1 }),
            (Cells { size_xz: 8, size_y: 4, inv_xz: 0.125, inv_y: 0.25 }, Volume { size_x: 16, size_y: 128, size_z: 16, min_x: -32, min_y: 0, min_z: 64, step_x: 1, step_y: 1, step_z: 1 }),
        ];
        for (c, ov) in &shapes {
            let (cv, counts) = cell_volume(ov, c);
            for _ in 0..6 {
                let cell: Vec<f32> = (0..cv.size()).map(|_| ((rng.next_long() >> 40) as f32) / 1.0e6).collect();
                let mut a = vec![f32::NAN; ov.size()];
                let mut b = a.clone();
                reference(c, &cell, &cv, counts, &mut a, ov);
                fill(c, &cell, &cv, counts, &mut b, ov);
                for i in 0..a.len() {
                    assert_eq!(a[i].to_bits(), b[i].to_bits(), "shape {ov:?} index {i}");
                }
            }
        }
    }
}
