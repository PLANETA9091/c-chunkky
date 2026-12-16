// cont-206 A5-final probe: arena column-folded search vs plain RTree search.
// Isolates the fold machinery cost from the climate evaluation.
use crussty_chunkgen::biomes::BiomeSourceData;
use std::time::Instant;

fn main() {
    let src = BiomeSourceData::from_params263(include_str!("../params263_overworld.json"))
        .expect("preset parse");
    // deterministic xorshift over the quantized climate ranges
    let mut st: u64 = 0x243F_6A88_85A3_08D3;
    let mut next = move || {
        st ^= st << 13;
        st ^= st >> 7;
        st ^= st << 17;
        st
    };
    // the fill-walk shape: 16 columns x 112 depth values (one chunk)
    let mut cols: Vec<[i64; 7]> = Vec::new();
    for _ in 0..16 {
        let c = [
            (next() as i64 % 200_000) - 100_000,
            (next() as i64 % 200_000) - 100_000,
            (next() as i64 % 200_000) - 100_000,
            (next() as i64 % 200_000) - 100_000,
            0,
            (next() as i64 % 200_000) - 100_000,
            0,
        ];
        cols.push(c);
    }
    let mut tuples: Vec<[i64; 7]> = Vec::with_capacity(16 * 112);
    for c in &cols {
        for d in (-50_000..50_000).step_by(900) {
            tuples.push([c[0], c[1], c[2], c[3], d, c[5], 0]);
        }
    }
    // warm
    for v in tuples.iter().take(64) {
        let cdist = src.col_fold_dist(&[v[0], v[1], v[2], v[3], 0, v[5], 0]);
        let _ = src.find_value_fold(&cdist, v);
    }
    // plain reference (memo off via the pub force flag)
    crussty_chunkgen::biomes::SEARCH_MEMO_FORCE.store(1, std::sync::atomic::Ordering::Relaxed);
    let t0 = Instant::now();
    let mut acc = 0usize;
    for v in &tuples {
        acc ^= src.find_value(v);
    }
    let plain = t0.elapsed();
    let plain_leaf = acc;
    // folded
    let mut cdists: Vec<Vec<i64>> = Vec::with_capacity(16);
    for c in &cols {
        cdists.push(src.col_fold_dist(c));
    }
    let t_cd = Instant::now();
    for c in &cols {
        cdists.push(src.col_fold_dist(c));
    }
    let cd_time = t_cd.elapsed();
    crussty_chunkgen::biomes::SEARCH_MEMO_FORCE.store(1, std::sync::atomic::Ordering::Relaxed);
    let t1 = Instant::now();
    let mut acc2 = 0usize;
    for (i, v) in tuples.iter().enumerate() {
        acc2 ^= src.find_value_fold(&cdists[i / 112], v);
    }
    let fold = t1.elapsed();
    println!(
        "n={} plain={:?} fold={:?} cd16={:?} leaves_eq={} accs=({},{})",
        tuples.len(),
        plain,
        fold,
        cd_time,
        plain_leaf == acc2,
        plain_leaf,
        acc2
    );
    println!("per-quart: plain {:?} fold {:?}", plain / tuples.len() as u32, fold / tuples.len() as u32);
    let pr = crussty_chunkgen::biomes::FOLD_PROBE_OUT.load(std::sync::atomic::Ordering::Relaxed);
    println!("last fold call: probes={} recs={}", pr >> 32, pr & 0xFFFF_FFFF);
    println!("arena_len={} root_children={} entries_len={}", src.arena_len(), src.root_children(), src.entries_len());
}
// probe counter readout appended: last fold call's probes/recs
