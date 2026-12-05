// mat3probe — the bridge deco tail's honest price + material yield.
//
// Fills a 16x16 window through the C-ABI path (the c-saves contract) and
// reports: registry size, cold vs steady ms/chunk, trees (log columns) per
// chunk, leaves/decor mass, and the deco id spread. Run:
//   CRUS_DECO_BRIDGE=1 cargo run --profile relfast --bin mat3probe [cx cz]
use crussty_chunkgen::ffi;
use std::time::Instant;

fn count_cols(out: &[u16; 98304], ids: &[usize]) -> usize {
    // distinct (x,z) columns containing any of the ids (all y — savanna
    // surfaces sit anywhere from ~64 to ~200 in this seed window)
    let mut cols = [[false; 16]; 16];
    for (i, &v) in out.iter().enumerate() {
        if ids.contains(&(v as usize)) {
            let rem = i % 256;
            let z = rem / 16;
            let x = rem % 16;
            cols[z][x] = true;
        }
    }
    cols.iter().flatten().filter(|b| **b).count()
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let bx: i32 = args.get(1).and_then(|s| s.parse().ok()).unwrap_or(40);
    let bz: i32 = args.get(2).and_then(|s| s.parse().ok()).unwrap_or(40);
    let seed: i64 = 3257840388504953787;
    let t0 = Instant::now();
    let id = ffi::ctx_new_bridge(seed, -64, 384, 63);
    assert!(id > 0, "ctx_new failed");
    println!("ctx build: {:.1?}", t0.elapsed());
    let (reg, terrain_len) = ffi::registry_parts(id);
    println!(
        "registry: {} names (terrain {} + deco {}), biome table {}",
        reg.len(),
        terrain_len,
        reg.len() - terrain_len,
        ffi::ctx_biome_names_of(id).map(|v| v.len()).unwrap_or(0)
    );
    let log_ids: Vec<usize> = reg
        .iter()
        .enumerate()
        .filter(|(_, n)| {
            let b = n.split('[').next().unwrap_or(n);
            b.ends_with("_log") && !b.contains("stripped")
        })
        .map(|(i, _)| i)
        .collect();
    let leaf_ids: Vec<usize> = reg
        .iter()
        .enumerate()
        .filter(|(_, n)| n.split('[').next().unwrap_or(n).ends_with("_leaves"))
        .map(|(i, _)| i)
        .collect();
    let deco_ids: Vec<usize> = (terrain_len..reg.len()).collect();
    println!("tree logs in registry: {} ids, leaves: {} ids", log_ids.len(), leaf_ids.len());

    let n = 16;
    let mut cold_ms = 0f64;
    let mut t_all = Instant::now();
    let mut tree_chunks = 0usize;
    let mut total_log_cols = 0usize;
    let mut total_leaf = 0usize;
    let mut total_deco = 0usize;
    for dz in 0..n {
        for dx in 0..n {
            let (cx, cz) = (bx + dx, bz + dz);
            let t = Instant::now();
            let mut out = Box::new([0u16; 98304]);
            let rc = unsafe { ffi::crussty_chunkgen_fill(id, cx, cz, out.as_mut_ptr(), 98304) };
            assert_eq!(rc, 0);
            let ms = t.elapsed().as_secs_f64() * 1e3;
            if (dx + dz) == 0 {
                cold_ms = ms;
            }
            let log_cols = count_cols(&out, &log_ids);
            let leaf = out.iter().filter(|v| leaf_ids.contains(&(**v as usize))).count();
            let deco = out.iter().filter(|v| deco_ids.contains(&(**v as usize))).count();
            total_log_cols += log_cols;
            total_leaf += leaf;
            total_deco += deco;
            if log_cols > 0 {
                tree_chunks += 1;
            }
        }
    }
    let wall = t_all.elapsed().as_secs_f64() * 1e3;
    println!(
        "fill window {n}x{n} at ({bx},{bz}): wall {wall:.0} ms, avg {:.1} ms/ch (cold first {:.1})",
        wall / (n * n) as f64,
        cold_ms
    );
    println!(
        "material yield: {tree_chunks}/{} chunks with trees, {total_log_cols} log columns, {total_leaf} leaf blocks, {total_deco} deco blocks total",
        n * n
    );
    // ground-truth check: terrain-only ctx (deco off) reads the disputed column
    std::env::set_var("CRUS_DECO_BRIDGE", "0");
    let id2 = ffi::ctx_new_bridge(seed, -64, 384, 63);
    let mut terr = Box::new([0u16; 98304]);
    let rc = unsafe { ffi::crussty_chunkgen_fill(id2, 39, 39, terr.as_mut_ptr(), 98304) };
    assert_eq!(rc, 0);
    let idx = |y: i32, z: i32, x: i32| -> usize { ((y + 64) * 256 + (z & 15) * 16 + (x & 15)) as usize };
    let (wx, wz) = (629i32, 628i32);
    let mut surf = i32::MIN;
    for y in (0..320i32).rev() {
        if terr[idx(y, wz, wx)] != 0 {
            surf = y;
            break;
        }
    }
    println!(
        "ground truth (39,39) col ({wx},{wz}): surface y={surf}, block@125={:?} block@126={:?} block@190={:?}",
        reg.get(terr[idx(125, wz, wx)] as usize),
        reg.get(terr[idx(126, wz, wx)] as usize),
        reg.get(terr[idx(190, wz, wx)] as usize)
    );
    ffi::ctx_free(id2);
    std::env::remove_var("CRUS_DECO_BRIDGE");
}
