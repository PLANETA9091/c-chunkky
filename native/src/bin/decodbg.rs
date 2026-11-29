//! cont-161 diagnostic: decode specific features from the 26.3 table and
//! print the EXACT cfg variant + support verdict (mirrors the runtime gate).
use crussty_chunkgen::features_json::{decode_registry, FeatureCfg};
use crussty_chunkgen::features_place::placed_fully_supported;

fn main() {
    let reg = decode_registry(
        crussty_chunkgen::features_vanilla_data263::VANILLA_CONFIGURED_263
            .iter()
            .map(|(n, t)| (n.to_string(), t.to_string())),
        crussty_chunkgen::features_vanilla_data263::VANILLA_PLACED_263
            .iter()
            .map(|(n, t)| (n.to_string(), t.to_string())),
    );
    for name in [
        "minecraft:amethyst_geode",
        "minecraft:lake_lava",
        "minecraft:lake_lava_surface",
        "minecraft:lake_lava_underground",
        "minecraft:monster_room",
        "minecraft:freeze_top_layer",
    ] {
        let cfg = reg.configured.get(name);
        let placed_ok = reg.placed.contains_key(name);
        match cfg {
            Some(FeatureCfg::Unsupported(r)) => {
                println!("{name}: UNSUPPORTED ({r}) placed_known={placed_ok}")
            }
            Some(c) => println!(
                "{name}: variant={} supported={}",
                variant_name(c),
                placed_fully_supported(&reg, name, 0)
            ),
            None => println!("{name}: MISSING from registry"),
        }
    }
    // placed-side verdicts (the runtime gate runs on PLACED names)
    for name in [
        "minecraft:lake_lava_surface",
        "minecraft:lake_lava_underground",
        "minecraft:amethyst_geode",
    ] {
        match reg.placed.get(name) {
            Some(_) => println!(
                "PLACED {name}: known, placed_fully_supported={}",
                placed_fully_supported(&reg, name, 0)
            ),
            None => println!("PLACED {name}: MISSING from registry"),
        }
    }
    // 1.21.8 table for contrast (the pre-cont-161 fallback)
    let reg_old = decode_registry(
        crussty_chunkgen::features_vanilla_data::VANILLA_CONFIGURED
            .iter()
            .map(|(n, t)| (n.to_string(), t.to_string())),
        crussty_chunkgen::features_vanilla_data::VANILLA_PLACED
            .iter()
            .map(|(n, t)| (n.to_string(), t.to_string())),
    );
    for name in ["minecraft:lake_lava", "minecraft:amethyst_geode"] {
        match reg_old.configured.get(name) {
            Some(FeatureCfg::Unsupported(r)) => println!("OLD {name}: UNSUPPORTED ({r})"),
            Some(_) => println!("OLD {name}: decoded ok"),
            None => println!("OLD {name}: MISSING"),
        }
    }
}

fn variant_name(c: &FeatureCfg) -> &'static str {
    match c {
        FeatureCfg::Unsupported(_) => "Unsupported",
        FeatureCfg::Lake { .. } => "Lake",
        FeatureCfg::Geode { .. } => "Geode",
        FeatureCfg::MonsterRoom => "MonsterRoom",
        FeatureCfg::FreezeTopLayer => "FreezeTopLayer",
        _ => "other",
    }
}

