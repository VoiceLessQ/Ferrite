// Style lints that fight the verbatim vanilla ports: index loops mirror
// vanilla array walks, negated float comparisons keep vanilla NaN
// semantics, JNI entry points take what Java sends, and doc lists copy
// vanilla comment layout. Correctness lints stay on.
#![allow(clippy::needless_range_loop)]
#![allow(clippy::neg_cmp_op_on_partial_ord)]
#![allow(clippy::too_many_arguments)]
#![allow(clippy::doc_lazy_continuation)]
#![allow(clippy::manual_clamp)]

mod engine;
mod ffi_guard;
mod terrain;
pub mod physics;
mod physics_jni;
pub mod cramming;
mod cramming_jni;
pub mod redstone;
mod redstone_jni;
pub mod redstone_ac;
mod redstone_ac_jni;
pub mod surface;
mod surface_jni;
pub mod xoroshiro;
pub mod perlin;
pub mod climate;
pub mod density;
pub mod noise_f32;
pub mod cell_fill;
mod noise_f32_jni;
pub use noise_f32_jni::Java_me_apika_apikaprobe_RustBridge_dfRegisterNoiseStack;
pub use noise_f32_jni::Java_me_apika_apikaprobe_RustBridge_dfStackAddToVolume;
pub use noise_f32_jni::Java_me_apika_apikaprobe_RustBridge_dfClearNoiseStacks;
pub use noise_f32_jni::Java_me_apika_apikaprobe_RustBridge_noiseAddToVolume;
pub use noise_f32_jni::Java_me_apika_apikaprobe_RustBridge_cellFill;
pub mod worldgen_state;
mod worldgen_jni;
pub mod aquifer;
mod aquifer_jni;
pub use aquifer_jni::Java_me_apika_apikaprobe_RustBridge_initAquifer;
pub use aquifer_jni::Java_me_apika_apikaprobe_RustBridge_applyAquifer;
pub use aquifer_jni::Java_me_apika_apikaprobe_RustBridge_freeAquifer;

pub use worldgen_jni::Java_me_apika_apikaprobe_RustBridge_initWorldgenState;
pub use worldgen_jni::Java_me_apika_apikaprobe_RustBridge_registerNoiseParameter;
pub use worldgen_jni::Java_me_apika_apikaprobe_RustBridge_finalizeWorldgenState;
pub use worldgen_jni::Java_me_apika_apikaprobe_RustBridge_worldgenNoiseCount;
pub use worldgen_jni::Java_me_apika_apikaprobe_RustBridge_sampleWorldgenNoise;
pub use worldgen_jni::Java_me_apika_apikaprobe_RustBridge_worldgenRootSeedLo;
pub use worldgen_jni::Java_me_apika_apikaprobe_RustBridge_worldgenRootSeedHi;
pub use worldgen_jni::Java_me_apika_apikaprobe_RustBridge_registerBiomeEntries;
pub use worldgen_jni::Java_me_apika_apikaprobe_RustBridge_queryBiomeAtTarget;
pub use worldgen_jni::Java_me_apika_apikaprobe_RustBridge_registerDensityFunction;
pub use worldgen_jni::Java_me_apika_apikaprobe_RustBridge_sampleDensityFunction;
pub use worldgen_jni::Java_me_apika_apikaprobe_RustBridge_sampleDensityRegion3DRust;
pub use worldgen_jni::Java_me_apika_apikaprobe_RustBridge_populateNoiseBufferRust;
pub use worldgen_jni::Java_me_apika_apikaprobe_RustBridge_densityFunctionCount;
pub use worldgen_jni::Java_me_apika_apikaprobe_RustBridge_dumpDensityFunction;
pub use worldgen_jni::Java_me_apika_apikaprobe_RustBridge_rootSeedsForSeed;
pub use worldgen_jni::Java_me_apika_apikaprobe_RustBridge_findBiomeAtBlockRust;
pub use worldgen_jni::Java_me_apika_apikaprobe_RustBridge_findBiomeRegionRust;
pub use worldgen_jni::Java_me_apika_apikaprobe_RustBridge_findBiomeRegion3DRust;

pub use surface_jni::Java_me_apika_apikaprobe_RustBridge_evaluateSurfaceRule;
pub use surface_jni::Java_me_apika_apikaprobe_RustBridge_evaluateSurfaceRuleBatch;

pub mod redstone_queues;
mod redstone_queues_jni;
pub use redstone_queues_jni::Java_me_apika_apikaprobe_RustBridge_benchRedstoneQueue;

pub mod nav_cache_storage;
pub mod nav_cache;
mod nav_cache_jni;
pub use nav_cache_jni::Java_me_apika_apikaprobe_RustBridge_navOnBlockChanged;
pub use nav_cache_jni::Java_me_apika_apikaprobe_RustBridge_navUpdateDoorState;
pub use nav_cache_jni::Java_me_apika_apikaprobe_RustBridge_navFillSection;
pub use nav_cache_jni::Java_me_apika_apikaprobe_RustBridge_navIsSectionCached;
pub use nav_cache_jni::Java_me_apika_apikaprobe_RustBridge_navEvictSection;
pub use nav_cache_jni::Java_me_apika_apikaprobe_RustBridge_navClearAll;
pub use nav_cache_jni::Java_me_apika_apikaprobe_RustBridge_navGetCellKind;

pub use engine::Java_me_apika_apikaprobe_RustBridge_initEngine;
pub use terrain::Java_me_apika_apikaprobe_RustBridge_computeChunkTerrain;
pub use physics_jni::Java_me_apika_apikaprobe_RustBridge_computeEntityPhysics;
pub use cramming_jni::Java_me_apika_apikaprobe_RustBridge_computeCramming;
pub use redstone_jni::Java_me_apika_apikaprobe_RustBridge_computeRedstoneBfs;
pub use redstone_ac_jni::Java_me_apika_apikaprobe_RustBridge_computeRedstoneAc;

mod ffm_bench;
pub use ffm_bench::Java_me_apika_apikaprobe_RustBridge_ffmBenchNoop;
pub use ffm_bench::Java_me_apika_apikaprobe_RustBridge_ffmBenchSum;
pub use ffm_bench::Java_me_apika_apikaprobe_RustBridge_ffmBenchFill;
