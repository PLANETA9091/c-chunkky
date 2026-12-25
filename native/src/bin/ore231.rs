//! cont-231 offline ore-stage attribution on the canon window (3000,3000)
//! 24x24 — the honest-window region. CRUS_ORE_TIMING=1 fills the ore_prof
//! TIMES slots; this bin drains and prints them (the server JNI dump is
//! cadence-gated and did not fire on the diag leg).
use crussty_chunkgen::ffi;

fn main() {
    let seed = 3257840388504953787i64;
    let id = ffi::ctx_new_bridge(seed, -64, 384, 63);
    assert!(id > 0);
    let base = 3000i32;
    let w = 24usize;
    let mut out = Box::new([0u16; 98304]);
    let mut h: u64 = 0;
    let t0 = std::time::Instant::now();
    for dz in 0..w as i32 {
        for dx in 0..w as i32 {
            let rc =
                unsafe { ffi::crussty_chunkgen_fill(id, base + dx, base + dz, out.as_mut_ptr(), 98304) };
            assert_eq!(rc, 0);
            for (i, &v) in out.iter().enumerate() {
                h = h
                    .wrapping_add((v as u64)
                        .wrapping_mul(0x9E3779B97F4A7C15)
                        .rotate_left((i % 63) as u32));
            }
        }
    }
    let wall = t0.elapsed();
    println!("fill-bytes hash: {h:016x}");
    println!("window wall: {:.0} ms ({:.2} ms/ch)", wall.as_millis(), wall.as_millis() as f64 / (w * w) as f64);

    let c = crussty_chunkgen::features_place::ore_prof::drain();
    println!(
        "[ore-prof] tag={} nodes={} hm={} air={} cverd={} cells={} (calls)",
        c[0], c[1], c[2], c[3], c[4], c[5]
    );
    let ot = crussty_chunkgen::features_place::ore_prof::drain_times();
    let cs = crussty_chunkgen::features_place::ore_prof::drain_cand_split();
    println!(
        "[ore-prof t] tag={:.2} nodes={:.2} hm={:.2} air={:.2} cverd={:.2} (ms)",
        ot[0] as f64 / 1e6, ot[1] as f64 / 1e6, ot[2] as f64 / 1e6, ot[3] as f64 / 1e6, ot[4] as f64 / 1e6
    );
    println!(
        "[ore-prof t2] gateq={:.2} orebody={:.2} bplan={:.2} gridb={:.2} s9={:.2} wgc={:.2} cverdb={:.2} bioft={:.2} boxw={:.2} itern={} (ms)",
        ot[5] as f64 / 1e6, ot[6] as f64 / 1e6, ot[7] as f64 / 1e6, ot[8] as f64 / 1e6,
        ot[9] as f64 / 1e6, ot[10] as f64 / 1e6, ot[11] as f64 / 1e6, ot[13] as f64 / 1e6,
        ot[14] as f64 / 1e6, ot[15]
    );
    println!(
        "[ore-prof cand] pre={:.2} post={:.2} (ms)",
        cs[0] as f64 / 1e6, cs[1] as f64 / 1e6
    );
    use crussty_chunkgen::features_place::ore_prof::{CVERD_FAST_HIT, CVERD_FAST_MISS};
    println!(
        "[ore-prof fast] hit={} miss={} (fast-slot verdicts)",
        CVERD_FAST_HIT.load(std::sync::atomic::Ordering::Relaxed),
        CVERD_FAST_MISS.load(std::sync::atomic::Ordering::Relaxed)
    );
    ffi::ctx_free(id);
}
