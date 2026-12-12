//! pack263probe — ground probe for the pack-exact fill project (cont-192).
//!
//! Builds the LEGACY pack ctx exactly like the live pipeline (pack merge
//! order: 01_tectonic [overlay.26_2 active at PACK_FORMAT=121], then
//! 02_terralith [no overlay at 121], later pack wins per file), then:
//!   1. times the legacy pack fill over a WxW window (per-fill ms/ch),
//!   2. prints the window fill-bytes hash (the same rotated-sum form the CI
//!      decoab gate uses) — the parity anchor for the pack263 core,
//!   3. optionally dumps per-chunk fill bytes,
//!   4. optionally times the embedded v263 vanilla fill for scale.
//!
//! Usage: pack263probe <tectonic_root> <terralith_root> [--window W]
//!        [--dump-dir D] [--vanilla] [--vanilla-only] [--wx X --wz Z]

use crussty_chunkgen::ffi;
use std::path::Path;
use std::time::Instant;

const SEED: i64 = 3257840388504953787;
const SEA: i32 = 63;
const PACK_FORMAT: i32 = 121;
const OUT_LEN: usize = 98304;

fn collect(root: &Path, dir: &Path, out: &mut Vec<(String, Vec<u8>)>) {
    if let Ok(rd) = std::fs::read_dir(dir) {
        for e in rd.flatten() {
            let p = e.path();
            if p.is_dir() {
                collect(root, &p, out);
            } else if p.extension().map(|x| x == "json").unwrap_or(false) {
                if let Ok(rel) = p.strip_prefix(root) {
                    let rel = rel.to_string_lossy().replace('\\', "/");
                    let Some(stripped) = rel.strip_prefix("data/") else { continue };
                    if let Ok(bytes) = std::fs::read(&p) {
                        out.push((stripped.to_string(), bytes));
                    }
                }
            }
        }
    }
}

/// Active overlay dirs for one pack root at PACK_FORMAT (the plugin's
/// parseOverlays semantics: entries with min/max format covering the format).
fn active_overlays(root: &Path) -> Vec<(String, i32, i32)> {
    let mc = root.join("pack.mcmeta");
    let Ok(text) = std::fs::read_to_string(&mc) else { return Vec::new() };
    // minimal scanner: overlays.entries[].{directory,min_format,max_format}
    let mut out = Vec::new();
    let mut rest = text.as_str();
    let Some(pos) = rest.find("\"overlays\"") else { return out };
    rest = &rest[pos..];
    let Some(pos) = rest.find("\"entries\"") else { return out };
    rest = &rest[pos..];
    // each entry: { "directory": "...", "formats": [a,b], "min_format": a, "max_format": b }
    let bytes = rest.as_bytes();
    let mut i = 0;
    let mut cur_dir = String::new();
    let mut cur_min: i32 = 0;
    let mut cur_max: i32 = 0;
    let mut depth = 0i32;
    while i < bytes.len() {
        match bytes[i] {
            b'{' => depth += 1,
            b'}' => {
                depth -= 1;
                if depth == 0 && !cur_dir.is_empty() {
                    if PACK_FORMAT >= cur_min && PACK_FORMAT <= cur_max {
                        out.push((cur_dir.clone(), cur_min, cur_max));
                    }
                    cur_dir.clear();
                }
            }
            b'"' => {
                // read a string
                let start = i + 1;
                let mut j = start;
                while j < bytes.len() && bytes[j] != b'"' {
                    if bytes[j] == b'\\' { j += 1; }
                    j += 1;
                }
                let s = &rest[start..j];
                // look ahead for the colon and the value
                let after = &rest[j + 1..];
                let colon = after.find(':').map(|c| j + 1 + c).unwrap_or(j);
                let value_part = rest.get(colon + 1..).unwrap_or("");
                let vp_trim = value_part.trim_start();
                if s == "directory" {
                    cur_dir = value_part.trim_start().trim_start_matches('"').split('"').next().unwrap_or("").to_string();
                } else if s == "min_format" {
                    cur_min = vp_trim.split(|c: char| c == ',' || c == '}').next().and_then(|x| x.trim().parse::<i32>().ok()).unwrap_or(0);
                } else if s == "max_format" {
                    cur_max = vp_trim.split(|c: char| c == ',' || c == '}').next().and_then(|x| x.trim().parse::<i32>().ok()).unwrap_or(0);
                }
                i = j;
            }
            _ => {}
        }
        i += 1;
    }
    out
}

fn load_assets(roots: &[String]) -> crussty_chunkgen::worldgen::Assets {
    let mut assets = crussty_chunkgen::worldgen::Assets::new();
    let mut nfiles = 0usize;
    for r in roots {
        let root = Path::new(r);
        let mut order = vec![root.to_path_buf()];
        for (ov, min, max) in active_overlays(root) {
            let p = root.join(&ov);
            if p.is_dir() {
                eprintln!("pack {r}: overlay {ov} active (formats {min}..{max})");
                order.push(p);
            } else {
                eprintln!("pack {r}: overlay {ov} declared but missing on disk");
            }
        }
        for dir in &order {
            let mut files = Vec::new();
            collect(dir, dir, &mut files);
            files.sort();
            let mut n = 0;
            for (path, bytes) in files {
                let keep = path.contains("/worldgen/noise_settings/")
                    || path.contains("/worldgen/density_function/")
                    || path.contains("/worldgen/noise/")
                    || path.contains("/worldgen/biome/")
                    || path.ends_with("/dimension/overworld.json");
                if keep {
                    assets.insert(path, bytes);
                    n += 1;
                }
            }
            eprintln!("pack root {}: {} worldgen jsons", dir.display(), n);
            nfiles += n;
        }
    }
    eprintln!("merged assets: {nfiles} files");
    assets
}

fn fill_window(id: i64, coords: &[(i32, i32)], buf: &mut [u16; OUT_LEN]) -> f64 {
    let t = Instant::now();
    for &(cx, cz) in coords {
        unsafe { ffi::crussty_chunkgen_fill(id, cx, cz, buf.as_mut_ptr(), OUT_LEN) };
    }
    t.elapsed().as_secs_f64() * 1000.0
}

fn window_hash(id: i64, coords: &[(i32, i32)], buf: &mut [u16; OUT_LEN]) -> (u64, usize) {
    let mut h: u64 = 0;
    for &(cx, cz) in coords {
        unsafe { ffi::crussty_chunkgen_fill(id, cx, cz, buf.as_mut_ptr(), OUT_LEN) };
        for (i, &v) in buf.iter().enumerate() {
            h = h
                .wrapping_add((v as u64)
                    .wrapping_mul(0x9E3779B97F4A7C15)
                    .rotate_left((i % 63) as u32));
        }
    }
    (h, buf.len())
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let mut roots: Vec<String> = Vec::new();
    let mut window = 12usize;
    let mut dump_dir = String::new();
    let mut vanilla = false;
    let mut vanilla_only = false;
    let mut wx = 3000i32;
    let mut wz = 3000i32;
    let mut pack263 = false;
    let mut i = 1;
    while i < args.len() {
        match args[i].as_str() {
            "--window" => { window = args[i + 1].parse().unwrap(); i += 1; }
            "--dump-dir" => { dump_dir = args[i + 1].clone(); i += 1; }
            "--vanilla" => vanilla = true,
            "--pack263" => pack263 = true,
            "--vanilla-only" => vanilla_only = true,
            "--wx" => { wx = args[i + 1].parse().unwrap(); i += 1; }
            "--wz" => { wz = args[i + 1].parse().unwrap(); i += 1; }
            other => roots.push(other.to_string()),
        }
        i += 1;
    }

    let mut coords = Vec::new();
    for dx in 0..window as i32 {
        for dz in 0..window as i32 {
            coords.push((wx + dx, wz + dz));
        }
    }
    let mut buf = Box::new([0u16; OUT_LEN]);
    let mut buf263 = Box::new([0u16; OUT_LEN]);

    if pack263 {
        // pack-exact v263 fill (density+aquifer only; surface None) vs the
        // legacy pack fill — the phase-1 parity instrument (cont-192).
        let assets263 = load_assets(&roots);
        let mut g = match crussty_chunkgen::fill263::Gen263::new_pack(SEED, -64, 384, SEA, &assets263) {
            Ok(g) => g,
            Err(e) => {
                eprintln!("pack router build FAILED: {e}");
                std::process::exit(1);
            }
        };
        let assets = load_assets(&roots);
        let lctx = match ffi::ctx_new_assets(SEED, SEA, assets) {
            Ok(id) => id,
            Err(e) => {
                eprintln!("legacy ctx FAILED: {e}");
                std::process::exit(1);
            }
        };
        // arm env-driven prof gates (CRUS_FILL263_STAGE / CRUS_FILL263_PROF)
        crussty_chunkgen::df263::prof263_reset();

        // warm both
        let mut marks = Vec::new();
        for &(cx, cz) in &coords {
            unsafe { ffi::crussty_chunkgen_fill(lctx, cx, cz, buf.as_mut_ptr(), OUT_LEN) };
            crussty_chunkgen::ffi::v263_fill_tail(&mut g, None, None, cx, cz, &[], &mut buf263, &mut marks);
            marks.clear();
        }
        // timed: legacy
        let t = Instant::now();
        for &(cx, cz) in &coords {
            unsafe { ffi::crussty_chunkgen_fill(lctx, cx, cz, buf.as_mut_ptr(), OUT_LEN) };
        }
        let ms_legacy = t.elapsed().as_secs_f64() * 1000.0;
        // timed: pack263 (per-chunk wall kept for the histogram)
        let mut per_chunk_ms: Vec<(f64, i32, i32)> = Vec::with_capacity(coords.len());
        let t0_all = Instant::now();
        for &(cx, cz) in &coords {
            let t0 = Instant::now();
            crussty_chunkgen::ffi::v263_fill_tail(&mut g, None, None, cx, cz, &[], &mut buf263, &mut marks);
            per_chunk_ms.push((t0.elapsed().as_secs_f64() * 1000.0, cx, cz));
            marks.clear();
        }
        let ms_pack263 = t0_all.elapsed().as_secs_f64() * 1000.0;
        println!(
            "legacy pack fill:      {:.3} ms/ch (serial, warm)",
            ms_legacy / coords.len() as f64
        );
        println!(
            "pack263 v263 fill:     {:.3} ms/ch (serial, warm)",
            ms_pack263 / coords.len() as f64
        );
        // Honest per-stage split (cont-194): CRUS_FILL263_STAGE=1 arms ONLY
        // the per-fill stage timers — no per-node instrumentation, no timer
        // inflation. Print when armed and at least one stage fired.
        {
            use crussty_chunkgen::df263::PROF_STAGE_TERRAIN;
            if PROF_STAGE_TERRAIN.load(std::sync::atomic::Ordering::Relaxed) > 0 {
                crussty_chunkgen::df263::PROF_FILLS_263.store(
                    coords.len() as u64,
                    std::sync::atomic::Ordering::Relaxed,
                );
                println!("  {}", crussty_chunkgen::df263::prof263_snapshot());
                crussty_chunkgen::df263::prof263_reset();
            }
        }
        // per-chunk wall histogram + top-N heaviest (where the window CPU sits)
        {
            let mut v = per_chunk_ms.clone();
            v.sort_by(|a, b| a.0.partial_cmp(&b.0).unwrap());
            let n = v.len();
            let pick = |q: f64| v[((n as f64 - 1.0) * q).round() as usize].0;
            println!(
                "per-chunk wall: p10={:.2} p50={:.2} p90={:.2} p99={:.2} max={:.2} ms",
                pick(0.10),
                pick(0.50),
                pick(0.90),
                pick(0.99),
                v[n - 1].0
            );
            println!("top-12 heaviest chunks (ms cx cz):");
            for (ms, cx, cz) in v.iter().rev().take(12) {
                println!("  {ms:7.2}  ({cx},{cz})");
            }
        }

        // per-kind exclusive prof (6-chunk avg) — where the pack263 wall sits
        {
            use crussty_chunkgen::df263::{
                PROF_INTERP_CELL, PROF_INTERP_FILL, PROF_KINDS, PROF_KIND_NAMES, PROF_ON_263,
            };
            PROF_ON_263.store(true, std::sync::atomic::Ordering::Relaxed);
            for &(cx, cz) in coords.iter().take(6) {
                crussty_chunkgen::ffi::v263_fill_tail(&mut g, None, None, cx, cz, &[], &mut buf263, &mut marks);
                marks.clear();
            }
            PROF_ON_263.store(false, std::sync::atomic::Ordering::Relaxed);
            let ms = |v: &std::sync::atomic::AtomicU64| {
                v.load(std::sync::atomic::Ordering::Relaxed) as f64 / 1e6 / 6.0
            };
            println!("== pack263 per-kind exclusive ms/chunk (6-chunk avg) ==");
            for (i, name) in PROF_KIND_NAMES.iter().enumerate() {
                let v = ms(&PROF_KINDS[i]);
                if v > 0.001 {
                    println!("  {v:7.3}  {name}");
                }
            }
            println!("  {:7.3}  interp: cell-grid sample", ms(&PROF_INTERP_CELL));
            println!("  {:7.3}  interp: trilinear fill", ms(&PROF_INTERP_FILL));
            crussty_chunkgen::df263::PROF_FILLS_263.store(6, std::sync::atomic::Ordering::Relaxed);
            println!("  {}", crussty_chunkgen::df263::prof263_nf_snapshot());
            // stage timers (per-fill, NOT timer-inflated) — the honest fill split
            crussty_chunkgen::df263::PROF_FILLS_263.store(6, std::sync::atomic::Ordering::Relaxed);
            println!("  {}", crussty_chunkgen::df263::prof263_snapshot());
            crussty_chunkgen::df263::prof263_reset();
        }

        // block diff over the window (fresh fills for both)
        let mut total = 0usize;
        let mut exact = 0usize;
        let mut air_flip = 0usize;
        let mut fluid_flip = 0usize;
        let mut stone_flip = 0usize;
        let mut other = 0usize;
        for &(cx, cz) in &coords {
            unsafe { ffi::crussty_chunkgen_fill(lctx, cx, cz, buf.as_mut_ptr(), OUT_LEN) };
            crussty_chunkgen::ffi::v263_fill_tail(&mut g, None, None, cx, cz, &[], &mut buf263, &mut marks);
            marks.clear();
            for i in 0..OUT_LEN {
                let l = buf[i];
                let p = buf263[i];
                total += 1;
                if l == p {
                    exact += 1;
                } else if (l == 0) != (p == 0) {
                    air_flip += 1;
                } else if matches!(l, 3 | 17) || matches!(p, 3 | 17) {
                    fluid_flip += 1;
                } else if l == 1 || p == 1 {
                    stone_flip += 1;
                } else {
                    other += 1;
                }
            }
        }
        println!(
            "pack263 vs legacy: exact {}/{} = {:.2}%  (air-flip {} fluid-flip {} stone-flip {} other {})",
            exact,
            total,
            exact as f64 * 100.0 / total as f64,
            air_flip,
            fluid_flip,
            stone_flip,
            other
        );
        // window hashes
        let (hl, _) = window_hash(lctx, &coords, &mut buf);
        let mut h2: u64 = 0;
        for &(cx, cz) in &coords {
            crussty_chunkgen::ffi::v263_fill_tail(&mut g, None, None, cx, cz, &[], &mut buf263, &mut marks);
            marks.clear();
            for (i, &v) in buf263.iter().enumerate() {
                h2 = h2
                    .wrapping_add((v as u64)
                        .wrapping_mul(0x9E3779B97F4A7C15)
                        .rotate_left((i % 63) as u32));
            }
        }
        println!("legacy window fill-bytes hash: {hl:016x}");
        println!("pack263 window fill-bytes hash: {h2:016x}");
        if !dump_dir.is_empty() {
            let _ = std::fs::create_dir_all(&dump_dir);
            for &(cx, cz) in &coords {
                unsafe { ffi::crussty_chunkgen_fill(lctx, cx, cz, buf.as_mut_ptr(), OUT_LEN) };
                let bytes: &[u8] = unsafe {
                    std::slice::from_raw_parts(buf.as_ptr() as *const u8, OUT_LEN * 2)
                };
                let _ = std::fs::write(format!("{dump_dir}/legacy_{}_{}.bin", cx, cz), bytes);
                crussty_chunkgen::ffi::v263_fill_tail(&mut g, None, None, cx, cz, &[], &mut buf263, &mut marks);
                marks.clear();
                let bytes: &[u8] = unsafe {
                    std::slice::from_raw_parts(buf263.as_ptr() as *const u8, OUT_LEN * 2)
                };
                let _ = std::fs::write(format!("{dump_dir}/pack263_{}_{}.bin", cx, cz), bytes);
            }
            println!("dumped legacy+pack263 dumps to {dump_dir}");
        }
        unsafe { ffi::ctx_free(lctx) };
        return;
    }

    if vanilla || vanilla_only {
        let vctx = ffi::ctx_new(SEED, -64, 384, SEA);
        fill_window(vctx, &coords, &mut buf); // warm
        let ms = fill_window(vctx, &coords, &mut buf);
        println!(
            "v263 vanilla fill (embedded): {:.3} ms/ch (serial, warm)",
            ms / coords.len() as f64
        );
        let (h, _) = window_hash(vctx, &coords, &mut buf);
        println!("vanilla window fill-bytes hash: {h:016x}");
        unsafe { ffi::ctx_free(vctx) };
        if vanilla_only { return; }
    }

    if roots.is_empty() {
        eprintln!("usage: pack263probe <tectonic_root> <terralith_root> [--window W] [--dump-dir D] [--vanilla]");
        std::process::exit(2);
    }
    let assets = load_assets(&roots);

    let ctx = match ffi::ctx_new_assets(SEED, SEA, assets) {
        Ok(id) => id,
        Err(e) => {
            eprintln!("ctx_new_assets FAILED: {e}");
            std::process::exit(1);
        }
    };
    eprintln!("legacy pack ctx = {ctx}");

    fill_window(ctx, &coords, &mut buf); // warm
    let ms = fill_window(ctx, &coords, &mut buf);
    println!(
        "legacy pack fill: {} chunks in {:.1}ms = {:.3} ms/ch (serial, warm)",
        coords.len(), ms, ms / coords.len() as f64
    );
    let (h, _) = window_hash(ctx, &coords, &mut buf);
    println!("legacy window fill-bytes hash: {h:016x}");

    if !dump_dir.is_empty() {
        let _ = std::fs::create_dir_all(&dump_dir);
        for &(cx, cz) in &coords {
            unsafe { ffi::crussty_chunkgen_fill(ctx, cx, cz, buf.as_mut_ptr(), OUT_LEN) };
            let bytes: &[u8] = unsafe {
                std::slice::from_raw_parts(buf.as_ptr() as *const u8, OUT_LEN * 2)
            };
            let p = format!("{dump_dir}/legacy_{}_{}.bin", cx, cz);
            let _ = std::fs::write(&p, bytes);
        }
        println!("dumped {} chunk dumps to {}", coords.len(), dump_dir);
    }

    unsafe { ffi::ctx_free(ctx) };
}
