// decoab — the mat3 deco tail's cost decomposition, no production changes.
//
// Three passes over the SAME window (seed/coords mirror mat3probe):
//   A  fresh bridge ctx, deco ON,  first pass  -> whole pipeline (terrain +
//      window misses + turns + apply)
//   B  same ctx, deco ON,  second pass          -> own terrain + apply only
//      (turns and views are LRU-hot; turn_ops short-circuits on the cache)
//   C  fresh ctx, CRUS_DECO_BRIDGE=0            -> terrain-only floor
// Derived (per chunk):
//   deco compute (turns + window) = A - B
//   apply + tail overhead         = B - C
// The fill-bytes hash of every pass is the pre/post-refactor parity gate
// (identical hash = identical fills).
// Run: cargo run --profile relfast --bin decoab [bx bz [n]]
use crussty_chunkgen::ffi;
use std::time::Instant;

fn fill_window(id: i64, bx: i32, bz: i32, n: i32) -> f64 {
    let t = Instant::now();
    let mut out = Box::new([0u16; 98304]);
    let mut h: u64 = 0;
    for dz in 0..n {
        for dx in 0..n {
            let rc =
                unsafe { ffi::crussty_chunkgen_fill(id, bx + dx, bz + dz, out.as_mut_ptr(), 98304) };
            assert_eq!(rc, 0);
            // fill-bytes parity hash: fold every output into a rotated sum
            for (i, &v) in out.iter().enumerate() {
                h = h
                    .wrapping_add((v as u64)
                        .wrapping_mul(0x9E3779B97F4A7C15)
                        .rotate_left((i % 63) as u32));
            }
        }
    }
    println!("fill-bytes hash: {h:016x}");
    let oc = crussty_chunkgen::features_place::ore_prof::drain();
    println!(
        "ore_prof calls (cumulative): tag={} nodes={} hm={} air={} cverd={} cells={} ore={} bplan={} gq={} gb={} wgc={} cverdb={} biof={}",
        oc[0], oc[1], oc[2], oc[3], oc[4], oc[5], oc[6], oc[7], oc[8], oc[9], oc[10], oc[11], oc[12]
    );
    let ot = crussty_chunkgen::features_place::ore_prof::drain_times();
    if ot.iter().any(|&t| t > 0) {
        println!(
            "ore_prof stage ns (diag): tag={} nodes={} hm={} air={} cverd={} ore={} bplan={} gq_t={} build_t={} cverdb_t={} biof={} biof_t={}",
            ot[0], ot[1], ot[2], ot[3], ot[4], ot[6], ot[7], ot[5], ot[8], ot[11], ot[12], ot[13]
        );
        println!(
            "ore_prof cverd-fast: hit={} miss={} (cont-222 zero-lookup repeat memo coverage)",
            crussty_chunkgen::features_place::ore_prof::CVERD_FAST_HIT.load(std::sync::atomic::Ordering::Relaxed),
            crussty_chunkgen::features_place::ore_prof::CVERD_FAST_MISS.load(std::sync::atomic::Ordering::Relaxed),
        );
    }
    t.elapsed().as_secs_f64() * 1e3
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let bx: i32 = args.get(1).and_then(|s| s.parse().ok()).unwrap_or(40);
    let bz: i32 = args.get(2).and_then(|s| s.parse().ok()).unwrap_or(40);
    let n: i32 = args.get(3).and_then(|s| s.parse().ok()).unwrap_or(16);
    let seed: i64 = 3257840388504953787;
    let per = (n * n) as f64;
    println!(
        "cores: {} (window pool width caps at 4)",
        std::thread::available_parallelism().map(|x| x.get()).unwrap_or(1)
    );

    std::env::remove_var("CRUS_DECO_BRIDGE");
    let id = ffi::ctx_new_bridge(seed, -64, 384, 63);
    assert!(id > 0, "ctx_new failed");
    let a = fill_window(id, bx, bz, n);
    // cont-204: the COLD pass dump IS the honest single-fill regime (each
    // fill once, fresh world) — the decision regime for the A1 per-node
    // policy. The cumulative dump below mixes in the hot repeat pass where
    // every node lands 33-66% (regime mismatch, useless for the policy).
    println!("CC NODEDIAG --- after pass A (cold, single-fill regime) ---");
    crussty_chunkgen::df263::cc_nodediag_dump();
    let b = fill_window(id, bx, bz, n);
    ffi::ctx_free(id);
    std::env::set_var("CRUS_DECO_BRIDGE", "0");
    let id2 = ffi::ctx_new_bridge(seed, -64, 384, 63);
    let c = fill_window(id2, bx, bz, n);
    ffi::ctx_free(id2);
    std::env::remove_var("CRUS_DECO_BRIDGE");

    println!("A cold deco (whole pipeline): {a:.0} ms ({:.1} ms/ch)", a / per);
    println!("B hot deco (own terrain + apply): {b:.0} ms ({:.1} ms/ch)", b / per);
    println!("C terrain-only floor: {c:.0} ms ({:.1} ms/ch)", c / per);
    println!("=> deco compute (turns + window fills): {:.1} ms/ch", (a - b) / per);
    println!("=> apply + tail overhead: {:.1} ms/ch", (b - c) / per);
    // cont-204: per-node corner-cache hit-rate distribution (prints only with
    // CRUS_CC_NODEDIAG=1; DEFAULT OFF — a no-op line otherwise).
    crussty_chunkgen::df263::cc_nodediag_dump();
}
