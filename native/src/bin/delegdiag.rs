//! cont-203 deleg-verdict forensics: why do patch_grass_forest / cave_vines
//! still ride the java delegate lane? Walks the support graph with the
//! deleg_unsupported_reason diag over the same registry the prod ctx build
//! assembles (vanilla 26.3 fallback; no pack overrides exist for these).
use crussty_chunkgen::features_json;
use crussty_chunkgen::features_place;
use crussty_chunkgen::features_vanilla_data263;
use crussty_chunkgen::worldgen;

fn prod_registry() -> features_json::FeatureRegistry {
    // prod-parity: pack assets (terralith+tectonic) WIN, vanilla 26.3 fills
    // the gaps; PACK_PROVIDER_NAMES seeded from pack block_state_provider
    // files (features_master seeding order).
    let mut assets = worldgen::Assets::new();
    // prod path format = "<ns>/worldgen/<...>.json" (the plugin strips the
    // leading "data/"): for each pack the FIRST dir under data/ is the ns.
    for root in ["tectonic", "terralith"] {
        let data = std::path::PathBuf::from(format!("/tmp/packextract/{root}/data"));
        let data_ref = data.as_path();
        for nsdir in std::fs::read_dir(data_ref).expect("pack data") {
            let nsdir = nsdir.unwrap().path();
            if !nsdir.is_dir() {
                continue;
            }
            let ns = nsdir.file_name().unwrap().to_string_lossy().to_string();
            fn walk(dir: &std::path::Path, ns: &str, assets: &mut worldgen::Assets) {
                for entry in std::fs::read_dir(dir).expect("ns walk") {
                    let entry = entry.unwrap();
                    let p = entry.path();
                    if entry.file_type().unwrap().is_dir() {
                        walk(&p, ns, assets);
                    } else if p.extension().map_or(false, |e| e == "json") {
                        let rel = p.strip_prefix(
                            std::path::Path::new(&format!("/tmp/packextract")),
                        ).ok().map(|x| x.to_string_lossy().to_string());
                        // rel = "<root>/data/<ns>/worldgen/..." -> strip "<root>/data/"
                        let rel = rel.as_deref().unwrap_or("");
                        let rel = rel
                            .split_once("/data/")
                            .map(|(_, r)| r.to_string())
                            .unwrap_or_else(|| rel.to_string());
                        assets.insert(rel, std::fs::read(&p).unwrap());
                    }
                }
            }
            walk(&nsdir, &ns, &mut assets);
        }
    }
    println!("pack files loaded: {}", assets.len());
    let mut configured: Vec<(String, String)> = Vec::new();
    let mut placed: Vec<(String, String)> = Vec::new();
    for p in assets.paths() {
        let Some((kind, rest)) = p.split_once("/worldgen/") else { continue };
        let ns = kind.to_string();
        let Some(bytes) = assets.get(p) else { continue };
        let Ok(json_text) = std::str::from_utf8(bytes) else { continue };
        if let Some(f) = rest.strip_prefix("configured_feature/") {
            if let Some(f) = f.strip_suffix(".json") {
                configured.push((format!("{ns}:{f}"), json_text.to_string()));
            }
        } else if let Some(f) = rest.strip_prefix("placed_feature/") {
            if let Some(f) = f.strip_suffix(".json") {
                placed.push((format!("{ns}:{f}"), json_text.to_string()));
            }
        }
    }
    // seed the provider alias set exactly like features_master (pack paths)
    let mut alias_set: std::collections::HashSet<String> = std::collections::HashSet::new();
    let mut provider_bodies: std::collections::HashMap<String, String> =
        std::collections::HashMap::new();
    for p in assets.paths() {
        let Some((_, rest)) = p.split_once("/worldgen/") else { continue };
        if let Some(f) = rest.strip_prefix("block_state_provider/") {
            if let Some(f) = f.strip_suffix(".json") {
                let ns = p.split('/').next().unwrap_or("").to_string();
                alias_set.insert(format!("{ns}:{f}"));
                if let Some(bytes) = assets.get(p) {
                    if let Ok(text) = std::str::from_utf8(bytes) {
                        provider_bodies.insert(format!("{ns}:{f}"), text.to_string());
                    }
                }
            }
        }
    }
    let _ = features_json::PACK_PROVIDER_NAMES.set(alias_set);
    let _ = features_json::PROVIDER_BODIES.set(provider_bodies);
    let pack_cfg: std::collections::HashSet<String> =
        configured.iter().map(|(n, _)| n.clone()).collect();
    let pack_pl: std::collections::HashSet<String> =
        placed.iter().map(|(n, _)| n.clone()).collect();
    for (n, t) in features_vanilla_data263::VANILLA_CONFIGURED_263 {
        if !pack_cfg.contains(*n) {
            configured.push(((*n).to_string(), (*t).to_string()));
        }
    }
    for (n, t) in features_vanilla_data263::VANILLA_PLACED_263 {
        if !pack_pl.contains(*n) {
            placed.push(((*n).to_string(), (*t).to_string()));
        }
    }
    // mirror features_master's cont-203 dangling-override substitution
    {
        let van_cfg: std::collections::HashSet<&str> =
            features_vanilla_data263::VANILLA_CONFIGURED_263
                .iter()
                .map(|(n, _)| *n)
                .collect();
        let van_pl: std::collections::HashMap<&str, &str> =
            features_vanilla_data263::VANILLA_PLACED_263
                .iter()
                .map(|(n, t)| (*n, *t))
                .collect();
        placed = placed
            .into_iter()
            .map(|(name, text)| {
                let dangling = crussty_chunkgen::json::parse(&text).ok().and_then(|j| {
                    j.get("feature")
                        .and_then(|v| v.as_str())
                        .map(|f| !pack_cfg.contains(f) && !van_cfg.contains(f))
                });
                if dangling == Some(true) {
                    if let Some(vt) = van_pl.get(name.as_str()) {
                        return (name.clone(), (*vt).to_string());
                    }
                }
                (name, text)
            })
            .collect();
    }
    println!(
        "registry: configured={} placed={} (pack-files {})",
        configured.len(),
        placed.len(),
        assets.len()
    );
    features_json::decode_registry(configured.into_iter(), placed.into_iter())
}

fn main() {
    let reg = prod_registry();
    for name in [
        "minecraft:patch_grass_forest",
        "minecraft:cave_vines",
        "minecraft:grass",
        "minecraft:cave_vine",
        "terralith:plains/patch_grass",
        "terralith:forest/vanilla/trees",
    ] {
        let sup = features_place::placed_fully_supported(&reg, name, 0);
        let reason = features_place::deleg_unsupported_reason(&reg, name);
        println!("[deleg-diag] {name}: supported={sup} reason={reason:?}");
    }
    // full dangling scope: minecraft:* placed names whose configured ref is
    // missing (the pack-override set the server registry never applied —
    // the java delegate lane runs VANILLA semantics for these today).
    let mut dangling = 0;
    let mut names: Vec<&String> = reg.placed.keys().filter(|n| n.starts_with("minecraft:")).collect();
    names.sort();
    for name in names {
        let missing = match reg.placed.get(name) {
            Some(def) => !reg.configured.contains_key(&def.feature),
            None => false,
        };
        if missing {
            dangling += 1;
            println!("[dangling] {name} -> {}", reg.placed.get(name).unwrap().feature);
        }
    }
    println!("[dangling] total minecraft:* dangling placed = {dangling}");
}
