//! cont-177 offline diag: fill N chunks through the production ChunkGen
//! (nochunk) and print the row4 taken/fallback split + fbwhy categories.

use crussty_chunkgen::nochunk::{
    ChunkGen, nsrow_mode, MT_FB_BEARD, MT_FB_BH, MT_FB_MM0, MT_FB_MIX, MT_FB_NS, MT_FB_ROWS, MT_FB_UNC,
    MT_FB_WOL, MT_ROW4_NS, MT_ROW4_ROWS, MT_ROW4_TAKEN, OUT_LEN,
};

fn main() {
    let seed = 3257840388504953787i64;
    let env: &'static crussty_chunkgen::density::Env =
        Box::leak(Box::new(crussty_chunkgen::density::Env::new(seed)));
    let chunks = [
        (0i32, 0i32),
        (1, -2),
        (3, 1),
        (-2, 3),
        (187, 187),
        (188, 186),
        (186, 188),
        (200, 210),
        (-150, 300),
        (500, -700),
        (-800, -900),
        (1000, 1500),
        (-2000, 700),
        (12345, -6789),
        (-4321, 999),
        (777, 777),
    ];
    let t0 = std::time::Instant::now();
    for &(cx, cz) in &chunks {
        let mut gen = ChunkGen::new(env);
        let mut out = [0u16; OUT_LEN];
        gen.fill(cx, cz, &mut out);
    }
    let dt = t0.elapsed();
    use std::sync::atomic::Ordering::Relaxed;
    let rows = MT_ROW4_ROWS.load(Relaxed);
    let taken = MT_ROW4_TAKEN.load(Relaxed);
    let fb = MT_FB_ROWS.load(Relaxed);
    let ns = MT_FB_NS.load(Relaxed);
    let unc = MT_FB_UNC.load(Relaxed);
    println!("nsrow_mode={}", nsrow_mode());
    println!(
        "diag: chunks={} wall={:?} row4rows={} taken={} ({:.2}%) fb={} ({:.2}%) fbwhy[beard={} bh={} unc={} ns={} mix={} wol={} mm0={}] row4ns={:.2}ms",
        chunks.len(),
        dt,
        rows,
        taken,
        taken as f64 / rows.max(1) as f64 * 100.0,
        fb,
        fb as f64 / rows.max(1) as f64 * 100.0,
        MT_FB_BEARD.load(Relaxed),
        MT_FB_BH.load(Relaxed),
        unc,
        ns,
        MT_FB_MIX.load(Relaxed),
        MT_FB_WOL.load(Relaxed),
        MT_FB_MM0.load(Relaxed),
        MT_ROW4_NS.load(Relaxed) as f64 / 1e6,
    );
}
