//! JNI for the 26.3 float kernels: the live noise layer call, the interpolation fill, and the bench that registers copied stacks.

use std::cell::RefCell;
use std::sync::{Arc, Mutex};

use rosttasse::jni::objects::{JByteArray, JClass, JDoubleArray, JFloatArray, JIntArray, ReleaseMode};
use rosttasse::jni::sys::{jboolean, jdouble, jfloat, jint};
use rosttasse::JNIEnv;

use crate::cell_fill::{self, Cells};
use crate::noise_f32::{Layer, Octave, Scratch, Stack, Volume};

static STACKS: Mutex<Vec<Arc<Stack>>> = Mutex::new(Vec::new());

thread_local! {
    static SCRATCH: RefCell<Scratch> = RefCell::new(Scratch::default());
}

fn read_stack(
    env: &JNIEnv,
    perms: &JByteArray,
    offsets: &JDoubleArray,
    frequencies: &JDoubleArray,
    amplitudes: &JFloatArray,
    fudge_y_scales: &JDoubleArray,
) -> Option<Stack> {
    let n = env.get_array_length(frequencies).ok()? as usize;
    if n == 0
        || env.get_array_length(perms).ok()? as usize != n * 256
        || env.get_array_length(offsets).ok()? as usize != n * 3
        || env.get_array_length(amplitudes).ok()? as usize != n
        || env.get_array_length(fudge_y_scales).ok()? as usize != n
    {
        return None;
    }
    let mut p = vec![0i8; n * 256];
    let mut o = vec![0f64; n * 3];
    let mut f = vec![0f64; n];
    let mut a = vec![0f32; n];
    let mut s = vec![0f64; n];
    env.get_byte_array_region(perms, 0, &mut p).ok()?;
    env.get_double_array_region(offsets, 0, &mut o).ok()?;
    env.get_double_array_region(frequencies, 0, &mut f).ok()?;
    env.get_float_array_region(amplitudes, 0, &mut a).ok()?;
    env.get_double_array_region(fudge_y_scales, 0, &mut s).ok()?;
    let layers = (0..n)
        .map(|i| {
            let mut table = [0u8; 256];
            for (j, slot) in table.iter_mut().enumerate() {
                *slot = p[i * 256 + j] as u8;
            }
            Layer {
                octave: Octave {
                    perms: table,
                    offset_x: o[i * 3],
                    offset_y: o[i * 3 + 1],
                    offset_z: o[i * 3 + 2],
                    fudge_y_scale: (s[i] > 0.0).then_some(s[i]),
                },
                frequency: f[i],
                amplitude: a[i],
            }
        })
        .collect();
    Some(Stack { layers })
}

// Returns the stack id, or -1 when the arrays do not describe n layers.
#[no_mangle]
pub extern "system" fn Java_me_apika_apikaprobe_RustBridge_dfRegisterNoiseStack<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    perms: JByteArray<'local>,
    offsets: JDoubleArray<'local>,
    frequencies: JDoubleArray<'local>,
    amplitudes: JFloatArray<'local>,
    fudge_y_scales: JDoubleArray<'local>,
) -> jint {
    crate::ffi_guard::run(unsafe { env.unsafe_clone() }, "dfRegisterNoiseStack", -1, move || {
        let Some(stack) = read_stack(&env, &perms, &offsets, &frequencies, &amplitudes, &fudge_y_scales) else {
            return -1;
        };
        let Ok(mut stacks) = STACKS.lock() else {
            return -1;
        };
        stacks.push(Arc::new(stack));
        (stacks.len() - 1) as jint
    })
}

// Mode 0 zero-fills then runs the line-for-line mirror, 1 the hoisted kernel, 2 only crosses the boundary.
#[no_mangle]
pub extern "system" fn Java_me_apika_apikaprobe_RustBridge_dfStackAddToVolume<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jint,
    mode: jint,
    out: JFloatArray<'local>,
    size_x: jint,
    size_y: jint,
    size_z: jint,
    min_x: jint,
    min_y: jint,
    min_z: jint,
    step_x: jint,
    step_y: jint,
    step_z: jint,
    xz_scale: jdouble,
    y_scale: jdouble,
    amplitude: jfloat,
) -> jint {
    crate::ffi_guard::run(unsafe { env.unsafe_clone() }, "dfStackAddToVolume", -1, move || {
        if size_x <= 0 || size_y <= 0 || size_z <= 0 || step_x <= 0 || step_y <= 0 || step_z <= 0 || id < 0 {
            return -1;
        }
        let Some(stack) = STACKS.lock().ok().and_then(|s| s.get(id as usize).cloned()) else {
            return -1;
        };
        let v = Volume { size_x, size_y, size_z, min_x, min_y, min_z, step_x, step_y, step_z };
        let Some(size) = (size_x as usize).checked_mul(size_y as usize).and_then(|n| n.checked_mul(size_z as usize)) else {
            return -1;
        };
        match env.get_array_length(&out) {
            Ok(len) if len as usize >= size => {}
            _ => return -1,
        }
        // SAFETY: no JNI calls happen while the critical section is held.
        let Ok(mut elems) = (unsafe { env.get_array_elements_critical(&out, ReleaseMode::CopyBack) }) else {
            return -1;
        };
        let buf = &mut elems[..size];
        match mode {
            0 => {
                buf.fill(0.0);
                stack.add_to_volume(buf, &v, xz_scale, y_scale, amplitude);
            }
            1 => {
                buf.fill(0.0);
                SCRATCH.with(|s| stack.add_to_volume_hoisted(buf, &v, xz_scale, y_scale, amplitude, &mut s.borrow_mut()));
            }
            _ => {}
        }
        0
    })
}

// One live PerlinNoise or SmearedPerlinNoise layer added into a DensityBuffer's array; -1 means nothing was written.
#[no_mangle]
pub extern "system" fn Java_me_apika_apikaprobe_RustBridge_noiseAddToVolume<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    perms: JByteArray<'local>,
    offset_x: jdouble,
    offset_y: jdouble,
    offset_z: jdouble,
    smeared: jboolean,
    fudge_y_scale: jdouble,
    values: JFloatArray<'local>,
    size_x: jint,
    size_y: jint,
    size_z: jint,
    min_x: jint,
    min_y: jint,
    min_z: jint,
    step_x: jint,
    step_y: jint,
    step_z: jint,
    xz_scale: jdouble,
    y_scale: jdouble,
    amplitude: jfloat,
) -> jint {
    crate::ffi_guard::run(unsafe { env.unsafe_clone() }, "noiseAddToVolume", -1, move || {
        if size_x <= 0 || size_y <= 0 || size_z <= 0 || step_x <= 0 || step_y <= 0 || step_z <= 0 {
            return -1;
        }
        let Some(size) = (size_x as usize).checked_mul(size_y as usize).and_then(|n| n.checked_mul(size_z as usize)) else {
            return -1;
        };
        match (env.get_array_length(&perms), env.get_array_length(&values)) {
            (Ok(256), Ok(len)) if len as usize >= size => {}
            _ => return -1,
        }
        let mut raw = [0i8; 256];
        if env.get_byte_array_region(&perms, 0, &mut raw).is_err() {
            return -1;
        }
        let mut table = [0u8; 256];
        for (slot, &b) in table.iter_mut().zip(raw.iter()) {
            *slot = b as u8;
        }
        let octave = Octave {
            perms: table,
            offset_x,
            offset_y,
            offset_z,
            fudge_y_scale: (smeared != 0).then_some(fudge_y_scale),
        };
        let v = Volume { size_x, size_y, size_z, min_x, min_y, min_z, step_x, step_y, step_z };
        // SAFETY: no JNI calls happen while the critical section is held.
        let Ok(mut elems) = (unsafe { env.get_array_elements_critical(&values, ReleaseMode::CopyBack) }) else {
            return -1;
        };
        let buf = &mut elems[..size];
        SCRATCH.with(|s| octave.add_to_volume_hoisted(buf, &v, xz_scale, y_scale, amplitude, &mut s.borrow_mut()));
        0
    })
}

thread_local! {
    static CELLS: RefCell<Vec<f32>> = const { RefCell::new(Vec::new()) };
}

fn volume_at(d: &[i32]) -> Option<Volume> {
    let v = Volume {
        size_x: d[0],
        size_y: d[1],
        size_z: d[2],
        min_x: d[3],
        min_y: d[4],
        min_z: d[5],
        step_x: d[6],
        step_y: d[7],
        step_z: d[8],
    };
    let ok = v.size_x > 0 && v.size_y > 0 && v.size_z > 0 && v.step_x > 0 && v.step_y > 0 && v.step_z > 0;
    let fits = (v.size_x as usize).checked_mul(v.size_y as usize).and_then(|n| n.checked_mul(v.size_z as usize));
    (ok && fits.is_some_and(|n| n <= i32::MAX as usize)).then_some(v)
}

// InterpolatedFunction's fill; dims: cell volume (9), cell counts (3), block volume (9), cell sizes (2); -1 writes nothing.
#[no_mangle]
pub extern "system" fn Java_me_apika_apikaprobe_RustBridge_cellFill<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    cell: JFloatArray<'local>,
    out: JFloatArray<'local>,
    dims: JIntArray<'local>,
    inv_xz: jfloat,
    inv_y: jfloat,
) -> jint {
    crate::ffi_guard::run(unsafe { env.unsafe_clone() }, "cellFill", -1, move || {
        let mut d = [0i32; 23];
        if env.get_array_length(&dims).ok() != Some(23) || env.get_int_array_region(&dims, 0, &mut d).is_err() {
            return -1;
        }
        let (Some(cv), Some(ov)) = (volume_at(&d[0..9]), volume_at(&d[12..21])) else {
            return -1;
        };
        let counts = (d[9], d[10], d[11]);
        let cells = Cells { size_xz: d[21], size_y: d[22], inv_xz, inv_y };
        let counts_ok = (1..=cv.size_x).contains(&counts.0) && (1..=cv.size_y).contains(&counts.1) && (1..=cv.size_z).contains(&counts.2);
        if !counts_ok || cells.size_xz <= 0 || cells.size_y <= 0 {
            return -1;
        }
        match (env.get_array_length(&cell), env.get_array_length(&out)) {
            (Ok(cl), Ok(ol)) if cl as usize >= cv.size() && ol as usize >= ov.size() => {}
            _ => return -1,
        }
        CELLS.with(|c| {
            let mut buf = c.borrow_mut();
            buf.resize(cv.size(), 0.0);
            if env.get_float_array_region(&cell, 0, &mut buf[..]).is_err() {
                return -1;
            }
            // SAFETY: no JNI calls happen while the critical section is held.
            let Ok(mut elems) = (unsafe { env.get_array_elements_critical(&out, ReleaseMode::CopyBack) }) else {
                return -1;
            };
            cell_fill::fill(&cells, &buf[..], &cv, counts, &mut elems[..ov.size()], &ov);
            0
        })
    })
}

#[no_mangle]
pub extern "system" fn Java_me_apika_apikaprobe_RustBridge_dfClearNoiseStacks<'local>(_env: JNIEnv<'local>, _class: JClass<'local>) {
    crate::ffi_guard::run(unsafe { _env.unsafe_clone() }, "dfClearNoiseStacks", (), move || {
        if let Ok(mut stacks) = STACKS.lock() {
            stacks.clear();
        }
    })
}
