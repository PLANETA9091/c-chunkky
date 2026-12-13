//! suppwalk — print the placed_fully_supported walk for a feature name:
//! where the native support gate bails (the first Unsupported link).
//! Usage: suppwalk <name> [packroot ...]
use crussty_chunkgen::worldgen::Assets;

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
    let name = a.next().unwrap();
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
    let reg = &d.state.reg;
    println!("placed_fully_supported({name}) = {}", crussty_chunkgen::features_place::placed_fully_supported(reg, &name, 0));
    let mut stack = vec![(name.clone(), 0usize)];
    while let Some((n, depth)) = stack.pop() {
        if depth > 6 { continue; }
        let Some(pd) = reg.placed.get(&n) else {
            println!("{}placed {} MISSING", "  ".repeat(depth), n);
            continue;
        };
        println!("{}placed {} -> {}", "  ".repeat(depth), n, pd.feature);
        let Some(cfg) = reg.configured.get(&pd.feature) else {
            println!("{}  cfg {} MISSING", "  ".repeat(depth), pd.feature);
            continue;
        };
        let dbg = format!("{:?}", cfg);
        let unsup = dbg.matches("Unsupported").count();
        let short = if dbg.len() > 400 { format!("{}...", &dbg[..400]) } else { dbg.clone() };
        println!("{}cfg[Unsupported x{}] {}", "  ".repeat(depth + 1), unsup, short);
        // recurse into nested placed-feature names found inside the cfg debug
        if let Some(inner) = cfg_inner_name(&dbg) {
            stack.push((inner, depth + 1));
        }
    }
}

/// pull the first quoted placed-feature-looking name out of the cfg debug
fn cfg_inner_name(dbg: &str) -> Option<String> {
    let mut it = dbg.match_indices('"').filter(|(i, _)| {
        // names look like namespace:path with a colon and no spaces
        let start = *i + 1;
        if start >= dbg.len() { return false; }
        let rest = &dbg[start..];
        let end = rest.find('"').unwrap_or(0);
        let s = &rest[..end];
        s.contains(':') && !s.contains(' ') && !s.contains("minecraft:block") || (s.contains(':') && s.matches(':').count() == 1 && !s.contains(' ') && end < 80)
    });
    let (i, _) = it.next()?;
    let rest = &dbg[i + 1..];
    let end = rest.find('"')?;
    Some(rest[..end].to_string())
}
