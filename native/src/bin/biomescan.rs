//! Offline biome scan for the merged pack: sample the surface biome name at
//! a chunk grid over a coordinate range, so the freeze-check smoke can target
//! windows that actually contain freeze_top_layer biomes. Run:
//!   biomescan <assets_root> [step] [x0] [x1] [z0] [z1]
//! (chunk coords; step = grid stride in chunks; default 64 / -1536..1536)
use crussty_chunkgen::biome263::{BiomeState263, fill_biomes263};
use crussty_chunkgen::fill263::Gen263;
use crussty_chunkgen::json::parse;
use crussty_chunkgen::worldgen::Assets;
use std::collections::HashMap;
use std::path::Path;

fn collect(root: &Path, dir: &Path, files: &mut Vec<(String, Vec<u8>)>) {
    let Ok(rd) = std::fs::read_dir(dir) else { return };
    let mut ents: Vec<_> = rd.filter_map(|e| e.ok()).collect();
    ents.sort_by_key(|e| e.file_name());
    for e in ents {
        let p = e.path();
        if p.is_dir() {
            collect(root, &p, files);
        } else if let Ok(rel) = p.strip_prefix(root) {
            let rel = rel.to_string_lossy().replace('\\', "/");
                    let Some(key) = rel.strip_prefix("data/") else { return };
            if key.contains("/worldgen/biome/")
                || key.contains("/worldgen/density_function/")
                || key.contains("/worldgen/noise/")
                || key.contains("/worldgen/noise_settings/")
                || key.ends_with("/dimension/overworld.json")
            {
                if let Ok(b) = std::fs::read(&p) {
                    files.push((key.to_string(), b));
                }
            }
        }
    }
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let root = args.get(1).cloned().unwrap_or_else(|| "/tmp/dpx".into());
    let step: i32 = args.get(2).and_then(|s| s.parse().ok()).unwrap_or(64);
    let x0: i32 = args.get(3).and_then(|s| s.parse().ok()).unwrap_or(-1536);
    let x1: i32 = args.get(4).and_then(|s| s.parse().ok()).unwrap_or(1536);
    let z0: i32 = args.get(5).and_then(|s| s.parse().ok()).unwrap_or(-1536);
    let z1: i32 = args.get(6).and_then(|s| s.parse().ok()).unwrap_or(1536);
    let seed: i64 = 3257840388504953787;

    let mut assets = Assets::new(); // embedded vanilla base + pack overlay
    let mut files = Vec::new();
    collect(Path::new(&root), Path::new(&root), &mut files);
    for (k, b) in files {
        assets.insert(k, b);
    }
    let src = crussty_chunkgen::biomes::BiomeSourceData::from_assets(&assets)
        .expect("biome source parse");
    println!(
        "biome names: {} (from {})",
        src.biome_names.len(),
        root
    );
    let g = Gen263::new(seed, -64, 384, 63);
    let st = BiomeState263 {
        src,
        climate: g.climate.clone(),
        y_invariant: [true, true, true, true, false, true],
    };
    // surface biome ~ quart (x>>2, surface-ish y, z>>2): sample at world y=80
    // (the top-band quart of most terrain) — freeze runs at the column top,
    // the biome AT the top quart is what matters; scan 2 quart-y bands.
    let mut counts: HashMap<String, u32> = HashMap::new();
    let mut freeze_cells: Vec<(i32, i32, String)> = Vec::new();
    for cx in (x0..=x1).step_by(step.max(1) as usize) {
        for cz in (z0..=z1).step_by(step.max(1) as usize) {
            let wx = cx * 16;
            let wz = cz * 16;
            let mut buf = vec![0i32; 24 * 64];
            fill_biomes263(&st, -64, 384, wx >> 4, wz >> 4, &mut buf);
            // buf: sections*64, index = sy*64 + qx*16 + qy*4 + qz (per
            // Neighborhood263 doc). Take the top sections' middle quarts.
            let sections = 24;
            let mut best = String::new();
            for sy in (0..sections).rev() {
                let qi = sy * 64 + 8 * 16 + 2 * 4 + 8; // mid quart of section
                let id = buf[qi.min(buf.len() - 1)];
                let name = st.src.biome_names.get(id as usize).cloned().unwrap_or_default();
                if !name.is_empty() && name != "minecraft:air" {
                    best = name;
                    break;
                }
            }
            *counts.entry(best.clone()).or_default() += 1;
            if best.contains("snow") || best.contains("frozen") || best.contains("frost")
                || best.contains("glacier") || best.contains("shattered_glacier")
                || best.contains("emerald_peaks") || best.contains("jade_cliffs")
                || best.contains("alpine") || best.contains("highland")
            {
                freeze_cells.push((cx, cz, best));
            }
        }
    }
    let mut ranked: Vec<(String, u32)> = counts.into_iter().collect();
    ranked.sort_by(|a, b| b.1.cmp(&a.1));
    println!("top biomes on the grid:");
    for (n, c) in ranked.iter().take(18) {
        println!("  {c:4} {n}");
    }
    println!("freeze-biome cells ({}):", freeze_cells.len());
    for (cx, cz, n) in freeze_cells.iter().take(24) {
        println!("  chunk ({cx},{cz}) {n}");
    }
    // parse JSON helper silence
    let _ = parse("{}");
}
