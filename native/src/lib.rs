// crussty_chunkgen — vanilla-exact 1.21.8 noise-stage world generator.
// Modules:
//   assets_manifest (build.rs) — embedded vanilla worldgen JSONs
//   json        — compact JSON parser
//   rng/md5/noise — vanilla RNG + noise primitives (pre-existing, parity-checked)
//   worldgen    — asset registry + density function graph construction
//   density     — density function interpreter with vanilla cache semantics
//   nochunk     — NoiseChunk-equivalent chunk fill (cells, aquifer, deepslate)

pub mod json;
pub mod rng;
pub mod md5;
pub mod noise;
pub mod worldgen;
pub mod density;
pub mod biomes;
pub mod surface;
pub mod surface_fill;
pub mod beard;
pub mod carver;
pub mod nochunk;
pub mod pack;
pub mod features_rng;
pub mod features_math;
pub mod features_placement;
pub mod features_tree;
pub mod features_vanilla_data;
pub mod features_vanilla_data263;
pub mod features_deco;
pub mod features_json;
pub mod features_place;
pub mod features_place_ffi;
pub mod features_master;
pub mod features_jni;
pub mod deco_lane;
pub mod features_snap;
pub mod features_survive;
pub mod n263;
pub mod df263;
pub mod df263_router;
pub mod df263_pack;
pub mod vecf;
pub mod beard263;
pub mod carver263;
pub mod aquifer263;
pub mod fill263;
pub mod biome263;
pub mod sha256;
pub mod surface263;
pub mod bridge_deco;
pub mod cplugin;
pub mod ffi;
/// cont-201: the self-written SIGPROF CPU sampler (STATUS cont-200 NEXT #1) —
/// the ore candidate-path attribution tool. DEFAULT OFF (CRUS_PROF=1);
/// diagnostic-only, zero parity surface.
pub mod prof;

include!(concat!(env!("OUT_DIR"), "/assets_manifest.rs"));

/// Look up an embedded asset by path relative to assets/, e.g.
/// "minecraft/worldgen/noise_settings/overworld.json".
pub fn asset(path: &str) -> Option<&'static [u8]> {
    ASSET_PATHS
        .binary_search(&path)
        .ok()
        .map(|i| ASSET_BYTES[i])
}

pub fn abi_version() -> u32 {
    3
}
