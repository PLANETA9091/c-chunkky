//! cont-175 bisect: fill_terrain_into on a SHARED state with fill history
//! (warmed by a prior window) vs on a FRESH state — direct history
//! dependence test for the terrain view itself.
use crussty_chunkgen::ffi::{self, build_v263_stack, Gen263State};

fn main() {
    let seed = 3257840388504953787i64;
    // arm the bridge pin (FILL_FORCE_SERIAL) exactly like the real lane
    let _ctx = ffi::ctx_new_bridge(seed, -64, 384, 63);
    let (g, biomes, surface) = build_v263_stack(seed, -64, 384, 63).expect("stack");
    let mut shared = Gen263State { g, marks: Vec::new(), beard: Vec::new(), ops: Vec::new(), biomes, surface };
    // warm history: fill the 4x4 window at +34..+38 (the pipeline's prior fills)
    let mut buf = Box::new([0u16; 98304]);
    for cz in 34..38 { for cx in 34..38 {
        let _ = ffi::fill_terrain_into(&mut shared, cx, cz, &mut buf);
    }}
    let mut diffs = 0usize;
    for cz in 40..44 { for cx in 40..44 {
        let mut b1 = Box::new([0u16; 98304]);
        let _ = ffi::fill_terrain_into(&mut shared, cx, cz, &mut b1);
        let (g2, b2, s2) = build_v263_stack(seed, -64, 384, 63).expect("fresh stack");
        let mut fresh = Gen263State { g: g2, marks: Vec::new(), beard: Vec::new(), ops: Vec::new(), biomes: b2, surface: s2 };
        let mut bf = Box::new([0u16; 98304]);
        let _ = ffi::fill_terrain_into(&mut fresh, cx, cz, &mut bf);
        if b1 != bf {
            let d: usize = b1.iter().zip(bf.iter()).filter(|(a,b)| a!=b).count();
            diffs += 1;
            println!("DIFF ({cx},{cz}): {d} voxels");
        }
    }}
    println!("chunks=16 diff_chunks={diffs}");
}
