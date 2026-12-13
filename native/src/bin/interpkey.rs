//! cont-196 diagnostic: which Interpolated node Arcs do the pack trees
//! contain? If the fill's final_density Interpolated child Arc differs from
//! the aquifer surface scan's (initial_density) child Arc, the thin-probe
//! corner inserts can never serve the fill's walk (different cache keys).

use crussty_chunkgen::df263::{DfSam263, SamRef};
use crussty_chunkgen::fill263::Gen263;
use std::sync::Arc;

fn walk(node: &SamRef, path: &str, out: &mut Vec<(u64, String)>) {
    if path.starts_with("surf") {
        let kind = match &**node {
            DfSam263::FindTopSurface { .. } => "FTS",
            DfSam263::ConstAdd { .. } => "CAdd",
            DfSam263::Interpolated { .. } => "Interp",
            DfSam263::Unary { .. } => "Unary",
            DfSam263::Cache { .. } => "Cache",
            DfSam263::Noise { .. } => "Noise",
            _ => "?",
        };
        eprintln!("  walk[{path}] = {kind}");
        out.push((std::ptr::from_ref(&**node) as u64, format!("{path} [{kind}]")));
    }
    match &**node {
        DfSam263::Interpolated { a, cell_xz, cell_y, .. } => {
            out.push((
                Arc::as_ptr(a) as u64,
                format!("{path} [INTERP cell={cell_xz}x{cell_y}]"),
            ));
            walk(a, &format!("{path}/ic"), out);
        }
        DfSam263::Binary { l, r, .. } => {
            walk(l, &format!("{path}.l"), out);
            walk(r, &format!("{path}.r"), out);
        }
        DfSam263::Lerp { alpha, first, second } => {
            walk(alpha, &format!("{path}.al"), out);
            walk(first, &format!("{path}.f"), out);
            walk(second, &format!("{path}.s"), out);
        }
        DfSam263::LerpConstFirst { alpha, second, .. } => {
            walk(alpha, &format!("{path}.al"), out);
            walk(second, &format!("{path}.s"), out);
        }
        DfSam263::LerpConstSecond { alpha, first, .. } => {
            walk(alpha, &format!("{path}.al"), out);
            walk(first, &format!("{path}.f"), out);
        }
        DfSam263::RangeChoice { a, in_range, out_of_range, .. } => {
            walk(a, &format!("{path}.rc"), out);
            walk(in_range, &format!("{path}.ri"), out);
            walk(out_of_range, &format!("{path}.ro"), out);
        }
        DfSam263::RangeChoiceConst { a, .. } => walk(a, &format!("{path}.rcc"), out),
        DfSam263::IntervalSelect { a, .. } => walk(a, &format!("{path}.is"), out),
        DfSam263::Cache { a, .. } => walk(a, &format!("{path}/cache"), out),
        DfSam263::FlatCache { a, .. } => walk(a, &format!("{path}/flat"), out),
        DfSam263::BlendDensity { a, .. } => walk(a, &format!("{path}/blend"), out),
        DfSam263::Unary { a, .. } => walk(a, &format!("{path}/u"), out),
        DfSam263::Clamp { a, .. } => walk(a, &format!("{path}/clamp"), out),
        DfSam263::Pow { a, b, .. } => {
            walk(a, &format!("{path}.pa"), out);
            walk(b, &format!("{path}.pb"), out);
        }
        DfSam263::PowConstBase { exp, .. } => walk(exp, &format!("{path}/pw"), out),
        DfSam263::PowConstExp { a, .. } => walk(a, &format!("{path}/pw"), out),
        DfSam263::ConstAdd { a, .. }
        | DfSam263::ConstSub { a, .. }
        | DfSam263::ConstMul { a, .. }
        | DfSam263::ConstDiv { a, .. }
        | DfSam263::ConstMin { a, .. }
        | DfSam263::ConstMax { a, .. }
        | DfSam263::SliceX { a, .. }
        | DfSam263::SliceY { a, .. }
        | DfSam263::SliceZ { a, .. }
        | DfSam263::SliceXz { a, .. } => walk(a, &format!("{path}/c"), out),
        DfSam263::FindTopSurface { density, upper_bound, .. } => {
            walk(density, &format!("{path}/fts.d"), out);
            walk(upper_bound, &format!("{path}/fts.ub"), out);
        }
        DfSam263::Blended { min_stack, .. } => {
            out.push((0, format!("{path} [BLENDED]")));
            let _ = min_stack;
        }
        _ => {}
    }
}

fn collect(root: &std::path::Path, dir: &std::path::Path, out: &mut Vec<(String, Vec<u8>)>) {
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

fn load_assets() -> crussty_chunkgen::worldgen::Assets {
    let mut assets = crussty_chunkgen::worldgen::Assets::new();
    for r in [
        "../agent-scratch/packs/tectonic",
        "../agent-scratch/packs/tectonic/overlay.datapack",
        "../agent-scratch/packs/tectonic/overlay.1_21_9",
        "../agent-scratch/packs/tectonic/overlay.26_2",
        "../agent-scratch/packs/terralith",
    ] {
        let root = std::path::Path::new(r);
        let mut files = Vec::new();
        collect(root, root, &mut files);
        files.sort();
        for (path, bytes) in files {
            let keep = path.contains("/worldgen/noise_settings/")
                || path.contains("/worldgen/density_function/")
                || path.contains("/worldgen/noise/")
                || path.contains("/worldgen/biome/")
                || path.ends_with("/dimension/overworld.json");
            if keep {
                assets.insert(path, bytes);
            }
        }
    }
    assets
}

fn main() {
    let assets = load_assets();
    let g = match Gen263::new_pack(3257840388504953787, -64, 384, 63, &assets) {
        Ok(g) => g,
        Err(e) => {
            eprintln!("pack build failed: {e}");
            std::process::exit(1);
        }
    };
    let mut fin = Vec::new();
    walk(&g.final_density, "final", &mut fin);
    println!("== final_density: distinct interpolated child ptrs ==");
    let mut seen = std::collections::HashSet::new();
    for (ptr, path) in &fin {
        if seen.insert(*ptr) {
            println!("  {:16x}  {}", ptr, path);
        }
    }
    println!("== aquifer surface tree structure ==");
    let kind = match &*g.aquifer_cfg.surface_level {
        DfSam263::FindTopSurface { .. } => "FindTopSurface".to_string(),
        DfSam263::Interpolated { .. } => "Interpolated".to_string(),
        DfSam263::Constant(_) => "Constant".to_string(),
        DfSam263::Cache { .. } => "Cache".to_string(),
        other => format!("{:?}", std::mem::discriminant(other)),
    };
    println!("  surface root variant: {kind}");
    let mut sfx = Vec::new();
    walk(&g.aquifer_cfg.surface_level, "surf", &mut sfx);
    for (ptr, path) in &sfx {
        println!("  {:16x}  {}", ptr, path);
    }
    println!(
        "  {:16x}  aquifer_cfg.surface_level (root ptr)",
        Arc::as_ptr(&g.aquifer_cfg.surface_level) as u64
    );
    let keys: std::collections::HashSet<u64> = fin.iter().map(|(p, _)| *p).collect();
    println!(
        "distinct interpolated child ptrs in final tree: {} (interp nodes: {})",
        keys.len(),
        fin.len()
    );
}
