//! cont-175 bisect: does the MAIN fill (v263_fill_tail on the shared state)
//! poison the NEXT fill_terrain_into on the same state? The serial lane's
//! real history is [main fill(cx,cz) -> turn_ops view fills on st].
use crussty_chunkgen::ffi::{self, build_v263_stack, Gen263State};

fn main() {
    let seed = 3257840388504953787i64;
    let _ctx = ffi::ctx_new_bridge(seed, -64, 384, 63);
    let (g, biomes, surface) = build_v263_stack(seed, -64, 384, 63).expect("stack");
    let mut shared = Gen263State { g, marks: Vec::new(), beard: Vec::new(), ops: Vec::new(), biomes, surface };
    // the main fill for (40,40) — exactly what the fill path runs on st
    let mut out = Box::new([0u16; 98304]);
    let mut marks: Vec<i64> = Vec::new();
    let beard: Vec<i32> = Vec::new();
    let gptr = &mut shared.g;
    let bio = shared.biomes.as_ref();
    let surf = shared.surface.as_ref();
    ffi::v263_fill_tail(gptr, bio, surf, 40, 40, &beard, &mut out, &mut marks);
    // now the turn_ops view fill for (39,39) on the SAME state
    let mut b1 = Box::new([0u16; 98304]);
    let _ = ffi::fill_terrain_into(&mut shared, 39, 39, &mut b1);
    // fresh state, same chunk
    let (g2, b2, s2) = build_v263_stack(seed, -64, 384, 63).expect("fresh");
    let mut fresh = Gen263State { g: g2, marks: Vec::new(), beard: Vec::new(), ops: Vec::new(), biomes: b2, surface: s2 };
    let mut bf = Box::new([0u16; 98304]);
    let _ = ffi::fill_terrain_into(&mut fresh, 39, 39, &mut bf);
    if b1 != bf {
        let d: usize = b1.iter().zip(bf.iter()).filter(|(a,b)| a!=b).count();
        println!("DIFF (39,39) after main fill(40,40): {d} voxels of 98304");
        // show the first few differing offsets with y/x/z decode
        for (i, (a, b)) in b1.iter().zip(bf.iter()).enumerate().take(12).filter(|(i,(a,b))| a!=b) {
            let y = (i / 256) as i32 - 64;
            let rem = i % 256;
            let z = rem / 16;
            let x = rem % 16;
            println!("  voxel {i} (y={y},z={z},x={x}): shared={} fresh={}", a, b);
        }
    } else {
        println!("EQUAL (39,39) after main fill(40,40)");
    }
}
