//! cont-177: wide A/B dump for the nsrow_batched fast path. Fills a spread of
//! chunk coordinates with the production Gen263 pipeline and dumps the same
//! line format as fill263golden ("fill cx cz vol_idx id" + "mark ...").
//! Run twice — CRUS_NSROW=0 and CRUS_NSROW=1 — and diff: a single line
//! difference is silent worldgen drift and must fail.
//!
//! Usage: nsrow_ab <outfile> [cx cz ...]  (defaults to the 16-chunk spread)

use crussty_chunkgen::fill263::Gen263;
use crussty_chunkgen::nochunk::OUT_LEN;

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let out_path = args
        .get(1)
        .cloned()
        .unwrap_or_else(|| "/tmp/nsrow_ab_dump.txt".into());
    let seed = 3257840388504953787i64;
    let g = Gen263::new(seed, -64, 384, 63);
    let mut chunks: Vec<(i32, i32)> = Vec::new();
    let mut i = 2usize;
    while i + 1 < args.len() {
        chunks.push((args[i].parse().unwrap(), args[i + 1].parse().unwrap()));
        i += 2;
    }
    if chunks.is_empty() {
        // golden set + window-area + wide spread (aquifer/cave/ns territory)
        chunks = vec![
            (0, 0),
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
    }
    let mut out = [0u16; OUT_LEN];
    let mut marks: Vec<i64> = Vec::new();
    let mut s = String::with_capacity(1 << 26);
    let t0 = std::time::Instant::now();
    for (cx, cz) in &chunks {
        g.fill_chunk(*cx, *cz, &[0, 0], &mut out, &mut marks);
        for z in 0..16i32 {
            for x in 0..16i32 {
                for y in (0..384i32).rev() {
                    let id = out[(y * 256 + z * 16 + x) as usize];
                    if id != 0 {
                        let vol_idx = y + (x + z * 16) * 384;
                        s.push_str(&format!("fill {cx} {cz} {vol_idx} {id}\n"));
                    }
                }
            }
        }
        for m in &marks {
            s.push_str(&format!("mark {cx} {cz} {m}\n"));
        }
        marks.clear();
    }
    let dt = t0.elapsed();
    std::fs::write(&out_path, &s).unwrap();
    eprintln!(
        "nsrow_ab done: {} chunks, {} bytes, {:?}",
        chunks.len(),
        s.len(),
        dt
    );
    // cont-177: row4 split + fbwhy counters (accumulated across the fills
    // above; prof.enabled is false offline — the bail-site counters are
    // prof-gated, so only the always-on MT_FB_ROWS/taken split prints here).
    use crussty_chunkgen::nochunk::{
        MT_FB_ROWS, MT_ROW4_ROWS, MT_ROW4_TAKEN,
    };
    eprintln!(
        "row4 split: rows={} taken={} fb={}",
        MT_ROW4_ROWS.load(std::sync::atomic::Ordering::Relaxed),
        MT_ROW4_TAKEN.load(std::sync::atomic::Ordering::Relaxed),
        MT_FB_ROWS.load(std::sync::atomic::Ordering::Relaxed),
    );
}
