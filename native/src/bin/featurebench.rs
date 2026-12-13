//! featurebench — timing bench for one packed feature run N times on a mock
//! level (everything stone, OCEAN_FLOOR_WG 200, world -64..320). Same shape
//! as oredbg but loops and prints per-run cost + the ore_prof buckets (the
//! cont-184 CRUS_ORE_TIMING gate arms the bucket timers).
//!
//! Usage: featurebench <seed> <ox> <oz> <gid> <step> <name> <runs> [packroot ...]
//! With no pack roots: the f1 probe pack (oredbg parity repro layout).
use crussty_chunkgen::features_deco::{DecoLevel, DecoLevelExt, HeightmapTy};
use crussty_chunkgen::features_placement::BlockPos;
use crussty_chunkgen::features_place_ffi::{run_feature, DecoState};
use crussty_chunkgen::worldgen::Assets;
use std::time::Instant;

struct Mock;
impl DecoLevelExt for Mock {
    fn state_is(&self, _: BlockPos, _: &[String]) -> bool { false }
    fn fluid_is(&self, _: BlockPos, _: &[String]) -> bool { false }
    fn tag_is(&self, _: BlockPos, _: &str) -> bool { true }
}
impl DecoLevel for Mock {
    fn min_y(&self) -> i32 { -64 }
    fn max_y(&self) -> i32 { 320 }
    fn height(&self, _: HeightmapTy, _: i32, _: i32) -> i32 { 200 }
    fn state(&self, _: BlockPos) -> u32 { 0 }
    fn is_air(&self, _: BlockPos) -> bool { false }
    fn fluid(&self, _: BlockPos) -> u32 { 0 }
    fn biome_has_feature(&self, _: BlockPos, _: u32) -> bool { true }
    fn can_survive(&self, _: &str, _: BlockPos) -> bool { true }
    fn is_replaceable(&self, _: BlockPos) -> bool { false }
    fn is_solid(&self, _: BlockPos) -> bool { true }
    fn has_sturdy_face(&self, _: BlockPos, _: u8) -> bool { true }
    fn is_outside_build_height(&self, y: i32) -> bool { y < -64 || y >= 320 }
}

fn collect(root: &std::path::Path, out: &mut Assets) {
    let Ok(rd) = std::fs::read_dir(root) else { return };
    for e in rd.flatten() {
        let p = e.path();
        if p.is_dir() {
            collect(&p, out);
        } else if p.extension().map(|x| x == "json").unwrap_or(false) {
            if let Ok(b) = std::fs::read(&p) {
                let rel = p.to_string_lossy().to_string();
                let rel = rel.rsplit_once("/data/").map(|(_, r)| r.to_string()).unwrap_or(rel);
                out.insert(rel, b);
            }
        }
    }
}

fn main() {
    let mut a = std::env::args().skip(1);
    let seed: i64 = a.next().unwrap().parse().unwrap();
    let ox: i32 = a.next().unwrap().parse().unwrap();
    let oz: i32 = a.next().unwrap().parse().unwrap();
    let gid: i32 = a.next().unwrap().parse().unwrap();
    let step: i32 = a.next().unwrap().parse().unwrap();
    let name = a.next().unwrap();
    let runs: u32 = a.next().unwrap().parse().unwrap();
    let roots: Vec<String> = a.collect();

    let mut assets = Assets::new();
    if roots.is_empty() {
        collect(std::path::Path::new("/home/z/my-project/c-faster/probe/datapacks/f1/crussty-f1"), &mut assets);
    } else {
        for r in &roots {
            collect(std::path::Path::new(r), &mut assets);
        }
    }
    let d = crussty_chunkgen::features_master::build_deco_ctx(&assets).expect("ctx");
    let state: &DecoState = &d.state;

    let mut out = vec![0i32; 5 * 65536];
    // warm
    for i in 0..runs.min(4) {
        let _ = run_feature(state, &Mock, seed + i as i64, ox, oz, &name, gid, step, &mut out);
    }
    let t0 = Instant::now();
    let mut wrote_total: usize = 0;
    for i in 0..runs {
        wrote_total += run_feature(state, &Mock, seed + i as i64, ox, oz, &name, gid, step, &mut out);
    }
    let el = t0.elapsed();
    println!(
        "feature={} runs={} total={:.2}ms per_run={:.1}us wrote_avg={:.1}",
        name,
        runs,
        el.as_secs_f64() * 1000.0,
        el.as_secs_f64() * 1e9 / runs as f64,
        wrote_total as f64 / runs as f64,
    );
}
