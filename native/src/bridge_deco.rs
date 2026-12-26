//! Bridge deco (mat3): the native deco engine runs INSIDE the C-ABI fill
//! buffer. The JNI lane keeps Java driving the vanilla decoration loop; this
//! module gives the BRIDGE ctx (ctx_new_bridge — no JVM, the c-saves
//! autoregen host) its own deterministic deco stage:
//!
//! - turn(K) = every feature rooted in chunk K, expanded by the native
//!   engine (features_master::chunk_plan + run_feature_staged) against a
//!   live 3x3 view of PURE TERRAIN (noise + surface + carver) of K's
//!   neighborhood plus K's own overlay writes (vanilla setBlock-is-live
//!   semantics through features_snap::ChunkLevel).
//! - fill(C) = terrain(C) + the canonical-order application of the op
//!   streams of all chunks C+-1 (spills land where vanilla would put them:
//!   each chunk's ops applied to every voxel of C they touch, chunks ordered
//!   canonically by (cx, cz)).
//! - DETERMINISTIC CONTRACT (documented, not hidden): the vanilla server
//!   decorates chunks in an arbitrary real-time order, so cross-chunk spill
//!   visibility during PLACEMENT is genuinely nondeterministic in vanilla.
//!   The bridge picks one deterministic point of that space: placement
//!   verdicts see pure terrain (plus the chunk's own writes); only the
//!   final block application is cross-chunk ordered. Same seed in, same
//!   buffer out — byte-identical fills, self-consistent across windows.
//! - every written block resolves through the v3 registry (base 22 frozen +
//!   surface states + the engine's sealed deco state table in
//!   first-appearance order + the FLAG_ROTATED axis variants) — a fill id
//!   outside the registry is impossible by construction, and the c-saves
//!   side names every id through the discovered registry_name table.

use crate::features_deco::{DecoLevel, DecoLevelExt, HeightmapTy};
use crate::features_master::{chunk_plan, decoration_seed, run_feature_staged};
use crate::features_placement::BlockPos;
use crate::features_snap::{flags as F, ChunkLevel, OvMap, SnapSection};
use crate::nochunk::OUT_LEN;
use std::cell::RefCell;
use std::collections::{HashMap, VecDeque};

// ---------------------------------------------------------------------------
// Kill-switch
// ---------------------------------------------------------------------------

/// CRUS_DECO_BRIDGE=0 restores the pre-mat3 bridge fill (terrain + carvers
/// only). Default ON for bridge ctxs (they have no other deco source).
#[inline]
pub fn enabled_env() -> bool {
    match std::env::var("CRUS_DECO_BRIDGE") {
        Ok(v) => v != "0",
        Err(_) => true,
    }
}

// ---------------------------------------------------------------------------
// Native block-flag table (the exact Java DecoDriver.stateFlags mirror)
// ---------------------------------------------------------------------------

/// The full flag word for a block state string ("minecraft:oak_log[axis=y]").
/// Semantics are the Java stateFlags (DecoDriver.java, verified 26.3):
/// IS_AIR | BLOCKS_MOTION_IN_HEIGHTMAP | HAS_FLUID(+water/lava) | LEAVES |
/// REPLACEABLE | isSolid | isSolidRender | 6x isFaceSturdy | collisionFull.
/// Property-dependent bits (waterlogged fluids, snow layers) read the props.
/// None = unknown block — the caller logs once and keeps the write out of
/// the heightmap bookkeeping (never a silently wrong verdict).
/// Memoized: the flag word is pure static data and the deco hot paths (WG
/// heightmap scans, inner level fallbacks) query it tens of thousands of
/// times per turn — the parse+match runs ONCE per distinct string.
pub fn block_flags(state: &str) -> Option<u16> {
    static MEMO: std::sync::LazyLock<
        std::sync::Mutex<HashMap<Box<str>, Option<u16>>>,
    > = std::sync::LazyLock::new(|| std::sync::Mutex::new(HashMap::new()));
    if let Ok(m) = MEMO.lock() {
        if let Some(v) = m.get(state) {
            return *v;
        }
    }
    let computed = block_flags_impl(state);
    if let Ok(mut m) = MEMO.lock() {
        m.insert(state.to_string().into_boxed_str(), computed);
    }
    computed
}

fn block_flags_impl(state: &str) -> Option<u16> {
    let (name, props) = match state.split_once('[') {
        Some((n, p)) => (n, p.trim_end_matches(']')),
        None => (state, ""),
    };
    let short = name.strip_prefix("minecraft:").unwrap_or(name);
    // full opaque cube: motion+solid+render+all sturdy+collision full
    const FULL: u16 = F::BLOCKS_MOTION
        | F::SOLID
        | F::SOLID_RENDER
        | F::STURDY_N
        | F::STURDY_S
        | F::STURDY_E
        | F::STURDY_W
        | F::STURDY_UP
        | F::STURDY_DOWN
        | F::COLLISION_FULL;
    let mut w = match short {
        "air" | "cave_air" | "void_air" => F::IS_AIR,
        "water" => F::HAS_FLUID | F::FLUID_WATER | F::REPLACEABLE,
        "lava" => F::HAS_FLUID | F::FLUID_LAVA | F::REPLACEABLE,
        "powder_snow" => F::REPLACEABLE,
        "ice" => FULL & !F::SOLID_RENDER,
        "snow" => {
            // snow layer: replaceable, motion-blocking, not solid (forceSolidOff),
            // collision-full only at layers=8
            let layers: u32 = props
                .split(',')
                .find_map(|kv| kv.strip_prefix("layers=").map(|v| v.parse().ok()))
                .flatten()
                .unwrap_or(1);
            let mut w = F::REPLACEABLE | F::BLOCKS_MOTION;
            if layers >= 8 {
                w |= F::COLLISION_FULL;
            }
            w
        }
        // plants / non-collision replaceables (moss carpet: thin collision, motion-blocking)
        "moss_carpet" | "pale_moss_carpet" => F::BLOCKS_MOTION,
        "short_grass" | "fern" | "dead_bush" | "hanging_roots" | "glow_lichen" | "fire"
        | "soul_fire" | "large_fern" | "tall_grass" | "small_dripleaf" | "structure_void"
        | "lily_pad" | "bubble_column" | "twisting_vines" | "twisting_vines_plant"
        | "weeping_vines" | "weeping_vines_plant" | "kelp" | "kelp_plant" | "seagrass"
        | "tall_seagrass" | "cave_vines" | "cave_vines_plant" | "brown_mushroom"
        | "red_mushroom" | "warped_roots" | "crimson_roots" | "nether_sprouts"
        | "pink_petals" | "sugar_cane" | "wheat" | "carrots" | "potatoes"
        | "beetroots" | "nether_wart" | "sweet_berry_bush" | "bush" | "cactus_flower"
        | "crimson_fungus" | "warped_fungus" | "short_dry_grass" | "tall_dry_grass"
        | "firefly_bush" | "spore_blossom" | "red_shrub" | "wildflowers" | "leaf_litter"
        | "pale_hanging_moss" | "sea_pickle" => F::REPLACEABLE,
        // attached/no-collision blocks
        "cocoa" | "big_dripleaf_stem" | "rooted_azalea" => 0,
        // small flowers
        "dandelion" | "poppy" | "blue_orchid" | "allium" | "azure_bluet" | "oxeye_daisy"
        | "cornflower" | "lily_of_the_valley" | "wither_rose" | "orange_tulip"
        | "pink_tulip" | "red_tulip" | "white_tulip" | "sunflower" | "lilac" | "rose_bush"
        | "peony" | "torchflower" | "pitcher_plant" | "open_eyeblossom" | "closed_eyeblossom" => {
            F::REPLACEABLE
        }
        // full collision but not opaque-render plants / specials
        "azalea" | "flowering_azalea" | "cactus" | "big_dripleaf" | "mangrove_propagule" => {
            FULL & !F::SOLID_RENDER
        }
        "chest" => {
            F::BLOCKS_MOTION | F::SOLID
        }
        "spawner" => FULL & !F::SOLID_RENDER,
        "mangrove_roots" => FULL & !F::SOLID_RENDER,
        "pointed_dripstone" | "sulfur_spike" => F::BLOCKS_MOTION,
        "vine" => F::REPLACEABLE,
        // logs / wood / stems / hyphae: full opaque cubes
        "oak_log" | "spruce_log" | "birch_log" | "jungle_log" | "acacia_log" | "dark_oak_log"
        | "mangrove_log" | "cherry_log" | "pale_oak_log" | "oak_wood" | "spruce_wood"
        | "birch_wood" | "jungle_wood" | "acacia_wood" | "dark_oak_wood" | "mangrove_wood"
        | "cherry_wood" | "pale_oak_wood" | "crimson_stem" | "warped_stem" | "crimson_hyphae"
        | "warped_hyphae" | "stripped_oak_log" | "stripped_spruce_log" | "stripped_birch_log"
        | "stripped_jungle_log" | "stripped_acacia_log" | "stripped_dark_oak_log"
        | "stripped_mangrove_log" | "stripped_cherry_log" | "stripped_pale_oak_log"
        | "stripped_oak_wood" | "stripped_spruce_wood" | "stripped_birch_wood"
        | "stripped_jungle_wood" | "stripped_acacia_wood" | "stripped_dark_oak_wood"
        | "stripped_mangrove_wood" | "stripped_cherry_wood" | "stripped_pale_oak_wood"
        | "stripped_crimson_stem" | "stripped_warped_stem" | "stripped_crimson_hyphae"
        | "stripped_warped_hyphae" | "bamboo_block" => FULL,
        // leaves (incl. azalea): motion+solid+sturdy+collisionFull, no occlusion
        "oak_leaves" | "spruce_leaves" | "birch_leaves" | "jungle_leaves" | "acacia_leaves"
        | "dark_oak_leaves" | "mangrove_leaves" | "cherry_leaves" | "pale_oak_leaves"
        | "azalea_leaves" | "flowering_azalea_leaves" => {
            FULL & !F::SOLID_RENDER | F::LEAVES
        }
        _ => {
            // terrain-family full cubes: stone/deepslate/ores/dirt/sand/... plus
            // the generic "_ore"/"_block" suffixes and the known surface states
            const CUBES: &[&str] = &[
                "stone",
                "bedrock",
                "grass_block",
                "dirt",
                "coarse_dirt",
                "podzol",
                "mycelium",
                "mud",
                "muddy_mangrove_roots",
                "deepslate",
                "sand",
                "gravel",
                "granite",
                "diorite",
                "andesite",
                "tuff",
                "sandstone",
                "clay",
                "copper_ore",
                "raw_copper_block",
                "deepslate_iron_ore",
                "raw_iron_block",
                "deepslate_copper_ore",
                "deepslate_gold_ore",
                "deepslate_redstone_ore",
                "deepslate_lapis_ore",
                "deepslate_diamond_ore",
                "iron_ore",
                "gold_ore",
                "redstone_ore",
                "lapis_ore",
                "diamond_ore",
                "emerald_ore",
                "mossy_cobblestone",
                "cobblestone",
                "smooth_basalt",
                "basalt",
                "blackstone",
                "netherrack",
                "dripstone_block",
                "moss_block",
                "packed_ice",
                "blue_ice",
                "frosted_ice",
                "magma_block",
                "calcite",
                "amethyst_block",
                "budding_amethyst",
                "smooth_sandstone",
                "smooth_stone",
                "infested_stone",
                "terracotta",
                "white_terracotta",
                "orange_terracotta",
                "red_terracotta",
                "brown_terracotta",
                "yellow_terracotta",
                "red_sandstone",
                "red_sand",
                "snow_block",
                "cinnabar",
                "sulfur",
                "light_gray_terracotta",
                "rooted_dirt",
                "ancient_debris",
                "infested_deepslate",
                "soul_sand",
                "pale_moss_block",
                "jack_o_lantern",
                "bee_nest",
                "creaking_heart",
                "obsidian",
                "pumpkin",
                "carved_pumpkin",
                "melon",
                "hay_block",
                "bone_block",
                "dirt_path",
            ];
            if CUBES.contains(&short) || short.ends_with("_ore") || short.ends_with("_planks") {
                FULL
            } else {
                return None;
            }
        }
    };
    // waterlogged variants carry a live fluid (mangrove roots, dripstone,
    // seagrass, glow lichen, sea pickle, sulfur spikes, dripleaf stems)
    if props
        .split(',')
        .any(|kv| kv == "waterlogged=true")
        && matches!(
            short,
            "mangrove_roots"
                | "pointed_dripstone"
                | "sulfur_spike"
                | "seagrass"
                | "tall_seagrass"
                | "glow_lichen"
                | "small_dripleaf"
                | "big_dripleaf_stem"
                | "sea_pickle"
        )
    {
        w |= F::HAS_FLUID | F::FLUID_WATER;
    }
    Some(w)
}

/// The FLAG_ROTATED axis variants of a state string (the trunk writes carry
/// the axis in op flags, not in the string — Java applies trySetValue(AXIS)).
/// Returns the [axis=x] / [axis=z] strings for log-family blocks that do not
/// already carry an axis prop (axis=y is the plain default).
pub fn axis_variants(state: &str) -> Vec<String> {
    let (name, props) = match state.split_once('[') {
        Some((n, p)) => (n, p),
        None => (state, ""),
    };
    if props.contains("axis=") {
        return Vec::new();
    }
    let short = name.strip_prefix("minecraft:").unwrap_or(name);
    let logish = short.contains("_log")
        || short.contains("_wood")
        || short.contains("_stem")
        || short.contains("_hyphae")
        || short == "bamboo_block";
    if !logish {
        return Vec::new();
    }
    vec![
        format!("{}[axis=x]", name),
        format!("{}[axis=z]", name),
    ]
}

// ---------------------------------------------------------------------------
// Native tag table (the tags the decoded 26.3 configs query)
// ---------------------------------------------------------------------------

/// Vanilla tag membership over the blocks this lane can ever see (the
/// terrain registry + the deco state table). Membership for blocks outside
/// that universe is included where it is vanilla-static and harmless.
/// None = unknown tag — the placement predicate degrades to false and the
/// tag is logged once by the arm-time coverage check.
pub fn tag_members(tag: &str) -> Option<Vec<String>> {
    const M: &[(&str, &[&str])] = &[
        (
            "minecraft:base_stone_overworld",
            &["minecraft:stone", "minecraft:granite", "minecraft:diorite", "minecraft:andesite", "minecraft:tuff"],
        ),
        (
            "minecraft:base_stone_nether",
            &["minecraft:netherrack", "minecraft:basalt", "minecraft:blackstone"],
        ),
        (
            "minecraft:features_cannot_replace",
            &[
                "minecraft:bedrock",
                "minecraft:chest",
                "minecraft:end_portal_frame",
                "minecraft:end_portal",
                "minecraft:end_gateway",
                "minecraft:reinforced_deepslate",
            ],
        ),
        (
            "minecraft:dirt",
            &[
                "minecraft:dirt",
                "minecraft:grass_block",
                "minecraft:podzol",
                "minecraft:coarse_dirt",
                "minecraft:mycelium",
                "minecraft:rooted_azalea",
                "minecraft:moss_block",
                "minecraft:mud",
                "minecraft:muddy_mangrove_roots",
            ],
        ),
        (
            "minecraft:stone_ore_replaceables",
            &["minecraft:stone", "minecraft:granite", "minecraft:diorite", "minecraft:andesite"],
        ),
        (
            "minecraft:deepslate_ore_replaceables",
            &["minecraft:deepslate", "minecraft:tuff"],
        ),
        (
            "minecraft:leaves",
            &[
                "minecraft:oak_leaves",
                "minecraft:spruce_leaves",
                "minecraft:birch_leaves",
                "minecraft:jungle_leaves",
                "minecraft:acacia_leaves",
                "minecraft:dark_oak_leaves",
                "minecraft:mangrove_leaves",
                "minecraft:cherry_leaves",
                "minecraft:pale_oak_leaves",
                "minecraft:azalea_leaves",
                "minecraft:flowering_azalea_leaves",
            ],
        ),
        (
            "minecraft:replaceable",
            &[
                "minecraft:short_grass",
                "minecraft:fern",
                "minecraft:tall_grass",
                "minecraft:large_fern",
                "minecraft:dead_bush",
                "minecraft:hanging_roots",
                "minecraft:vine",
                "minecraft:glow_lichen",
                "minecraft:water",
                "minecraft:lava",
                "minecraft:snow",
                "minecraft:powder_snow",
                "minecraft:seagrass",
                "minecraft:tall_seagrass",
                "minecraft:kelp",
                "minecraft:kelp_plant",
                "minecraft:bubble_column",
                "minecraft:twisted_vines",
                "minecraft:twisted_vines_plant",
                "minecraft:weeping_vines",
                "minecraft:weeping_vines_plant",
                "minecraft:small_dripleaf",
                "minecraft:structure_void",
                "minecraft:air",
            ],
        ),
        (
            "minecraft:flowers",
            &[
                "minecraft:dandelion",
                "minecraft:poppy",
                "minecraft:blue_orchid",
                "minecraft:allium",
                "minecraft:azure_bluet",
                "minecraft:oxeye_daisy",
                "minecraft:cornflower",
                "minecraft:lily_of_the_valley",
                "minecraft:wither_rose",
                "minecraft:orange_tulip",
                "minecraft:pink_tulip",
                "minecraft:red_tulip",
                "minecraft:white_tulip",
                "minecraft:sunflower",
                "minecraft:lilac",
                "minecraft:rose_bush",
                "minecraft:peony",
                "minecraft:torchflower",
                "minecraft:pitcher_plant",
            ],
        ),
        (
            "minecraft:saplings",
            &[
                "minecraft:oak_sapling",
                "minecraft:spruce_sapling",
                "minecraft:birch_sapling",
                "minecraft:jungle_sapling",
                "minecraft:acacia_sapling",
                "minecraft:dark_oak_sapling",
                "minecraft:cherry_sapling",
                "minecraft:mangrove_propagule",
            ],
        ),
        (
            "minecraft:logs",
            &[
                "minecraft:oak_log",
                "minecraft:spruce_log",
                "minecraft:birch_log",
                "minecraft:jungle_log",
                "minecraft:acacia_log",
                "minecraft:dark_oak_log",
                "minecraft:mangrove_log",
                "minecraft:cherry_log",
                "minecraft:pale_oak_log",
                "minecraft:oak_wood",
                "minecraft:spruce_wood",
                "minecraft:birch_wood",
                "minecraft:jungle_wood",
                "minecraft:acacia_wood",
                "minecraft:dark_oak_wood",
                "minecraft:mangrove_wood",
                "minecraft:cherry_wood",
                "minecraft:pale_oak_wood",
                "minecraft:crimson_stem",
                "minecraft:warped_stem",
                "minecraft:crimson_hyphae",
                "minecraft:warped_hyphae",
                "minecraft:stripped_oak_log",
                "minecraft:stripped_spruce_log",
                "minecraft:stripped_birch_log",
                "minecraft:stripped_jungle_log",
                "minecraft:stripped_acacia_log",
                "minecraft:stripped_dark_oak_log",
                "minecraft:stripped_mangrove_log",
                "minecraft:stripped_cherry_log",
                "minecraft:stripped_pale_oak_log",
                "minecraft:stripped_oak_wood",
                "minecraft:stripped_spruce_wood",
                "minecraft:stripped_birch_wood",
                "minecraft:stripped_jungle_wood",
                "minecraft:stripped_acacia_wood",
                "minecraft:stripped_dark_oak_wood",
                "minecraft:stripped_mangrove_wood",
                "minecraft:stripped_cherry_wood",
                "minecraft:stripped_pale_oak_wood",
                "minecraft:stripped_crimson_stem",
                "minecraft:stripped_warped_stem",
                "minecraft:stripped_crimson_hyphae",
                "minecraft:stripped_warped_hyphae",
            ],
        ),
        (
            "minecraft:moss_replaceable",
            &[
                "minecraft:stone",
                "minecraft:granite",
                "minecraft:diorite",
                "minecraft:andesite",
                "minecraft:tuff",
                "minecraft:deepslate",
                "minecraft:cave_air",
                "minecraft:air",
            ],
        ),
        (
            "minecraft:azalea_grows_on",
            &[
                "minecraft:dirt",
                "minecraft:grass_block",
                "minecraft:podzol",
                "minecraft:coarse_dirt",
                "minecraft:mycelium",
                "minecraft:rooted_azalea",
                "minecraft:moss_block",
                "minecraft:mud",
                "minecraft:muddy_mangrove_roots",
            ],
        ),
        (
            "minecraft:geode_invalid_blocks",
            &[
                "minecraft:bedrock",
                "minecraft:water",
                "minecraft:lava",
                "minecraft:chest",
            ],
        ),
        (
            "minecraft:dripstone_replaceable",
            &[
                "minecraft:dirt",
                "minecraft:stone",
                "minecraft:granite",
                "minecraft:diorite",
                "minecraft:andesite",
                "minecraft:tuff",
                "minecraft:deepslate",
                "minecraft:calcite",
                "minecraft:dripstone_block",
                "minecraft:water",
            ],
        ),
        (
            "minecraft:big_dripleaf_placeable",
            &[
                "minecraft:dirt",
                "minecraft:grass_block",
                "minecraft:podzol",
                "minecraft:coarse_dirt",
                "minecraft:mycelium",
                "minecraft:rooted_azalea",
                "minecraft:moss_block",
                "minecraft:farmland",
                "minecraft:mud",
            ],
        ),
        (
            "minecraft:snow_layer_cannot_survive_on",
            &["minecraft:ice", "minecraft:packed_ice", "minecraft:blue_ice"],
        ),
        (
            "minecraft:air",
            &["minecraft:air", "minecraft:cave_air", "minecraft:void_air"],
        ),
        (
            "minecraft:cannot_support_kelp",
            &[
                "minecraft:ice",
                "minecraft:packed_ice",
                "minecraft:blue_ice",
                "minecraft:magma_block",
            ],
        ),
        (
            "minecraft:corals",
            &[
                "minecraft:tube_coral_block",
                "minecraft:brain_coral_block",
                "minecraft:bubble_coral_block",
                "minecraft:fire_coral_block",
                "minecraft:horn_coral_block",
                "minecraft:dead_tube_coral_block",
                "minecraft:dead_brain_coral_block",
                "minecraft:dead_bubble_coral_block",
                "minecraft:dead_fire_coral_block",
                "minecraft:dead_horn_coral_block",
            ],
        ),
        (
            "minecraft:forest_rock_can_place_on",
            &[
                "minecraft:stone",
                "minecraft:granite",
                "minecraft:diorite",
                "minecraft:andesite",
                "minecraft:tuff",
                "minecraft:dirt",
                "minecraft:grass_block",
                "minecraft:podzol",
                "minecraft:coarse_dirt",
                "minecraft:mossy_cobblestone",
                "minecraft:moss_block",
            ],
        ),
        (
            "minecraft:height_specific_ore_replaceables",
            &[
                "minecraft:stone",
                "minecraft:granite",
                "minecraft:diorite",
                "minecraft:andesite",
                "minecraft:deepslate",
                "minecraft:tuff",
            ],
        ),
        (
            "minecraft:huge_brown_mushroom_can_place_on",
            &[
                "minecraft:dirt",
                "minecraft:grass_block",
                "minecraft:podzol",
                "minecraft:mycelium",
                "minecraft:coarse_dirt",
                "minecraft:rooted_dirt",
                "minecraft:moss_block",
                "minecraft:mud",
            ],
        ),
        (
            "minecraft:huge_red_mushroom_can_place_on",
            &[
                "minecraft:dirt",
                "minecraft:grass_block",
                "minecraft:podzol",
                "minecraft:mycelium",
                "minecraft:coarse_dirt",
                "minecraft:rooted_dirt",
                "minecraft:moss_block",
                "minecraft:mud",
            ],
        ),
        (
            "minecraft:ice_spike_replaceable",
            &[
                "minecraft:air",
                "minecraft:water",
                "minecraft:snow",
                "minecraft:ice",
            ],
        ),
        (
            "minecraft:lava_pool_stone_cannot_replace",
            &[
                "minecraft:bedrock",
                "minecraft:chest",
                "minecraft:end_portal_frame",
                "minecraft:end_portal",
                "minecraft:end_gateway",
                "minecraft:reinforced_deepslate",
                "minecraft:obsidian",
            ],
        ),
        (
            "minecraft:nylium",
            &["minecraft:crimson_nylium", "minecraft:warped_nylium"],
        ),
        (
            "minecraft:replaceable_by_trees",
            &[
                "minecraft:air",
                "minecraft:short_grass",
                "minecraft:fern",
                "minecraft:tall_grass",
                "minecraft:dead_bush",
                "minecraft:snow",
                "minecraft:vine",
                "minecraft:water",
                "minecraft:hanging_roots",
            ],
        ),
    ];
    M.iter()
        .find(|(t, _)| *t == tag)
        .map(|(_, members)| members.iter().map(|s| s.to_string()).collect())
}

/// Arm-time tag coverage: every tag literal the decoded configs reference is
/// checked against the native table; uncovered tags are logged loudly (the
/// placement predicates would silently answer false).
pub fn audit_tag_coverage(configs: &[(String, String)]) {
    let mut seen: std::collections::BTreeSet<String> = std::collections::BTreeSet::new();
    for (name, text) in configs {
        let mut rest = text.as_str();
        while let Some(p) = rest.find("\"tag\"") {
            let tail = &rest[p..];
            if let Some(q) = tail.find("minecraft:") {
                let after = &tail[q + 10..];
                let end = after
                    .find(|c: char| !c.is_ascii_lowercase() && c != '_')
                    .unwrap_or(after.len());
                seen.insert(format!("minecraft:{}", &after[..end]));
            }
            rest = &rest[p + 5..];
        }
        let _ = name;
    }
    let unknown: Vec<&String> = seen.iter().filter(|t| tag_members(t).is_none()).collect();
    if !unknown.is_empty() {
        crate::ffi::log_warn(&format!(
            "bridge deco: tag table MISSING {} tags (predicates degrade to false): {:?}",
            unknown.len(),
            unknown
        ));
    }
}

// ---------------------------------------------------------------------------
// Climate table (freeze_native support)
// ---------------------------------------------------------------------------

/// Per biome name: (temperature, FROZEN modifier, has_precipitation) — the
/// exact data freeze_native_impl needs, read from the embedded 26.3 biome
/// blobs (the same source mat1's temps arm uses).
pub fn biome_climates(names: &[String]) -> HashMap<String, (f32, bool, bool)> {
    use crate::features_vanilla_data263::VANILLA_BIOMES_263;
    let mut out = HashMap::with_capacity(names.len());
    for n in names {
        let text = VANILLA_BIOMES_263.iter().find(|(k, _)| k == n).map(|(_, t)| *t);
        let (temp, frozen, precip) = match text.and_then(|tx| crate::json::parse(tx).ok()) {
            Some(j) => (
                j.get("temperature").and_then(|v| v.as_f64()).unwrap_or(0.5) as f32,
                match j.get("temperature_modifier") {
                    Some(crate::json::Json::Str(s)) => s == "frozen",
                    _ => false,
                },
                j.get("has_precipitation")
                    .and_then(|v| v.as_bool())
                    .unwrap_or(true),
            ),
            None => (0.5, false, true),
        };
        out.insert(n.clone(), (temp, frozen, precip));
    }
    out
}

// ---------------------------------------------------------------------------
// Small LRU (insert-order eviction)
// ---------------------------------------------------------------------------

struct Lru<K: Eq + std::hash::Hash + Copy, V> {
    cap: usize,
    map: HashMap<K, V>,
    order: VecDeque<K>,
}

impl<K: Eq + std::hash::Hash + Copy, V> Lru<K, V> {
    fn new(cap: usize) -> Self {
        Lru { cap, map: HashMap::new(), order: VecDeque::new() }
    }
    fn get(&self, k: &K) -> Option<&V> {
        self.map.get(k)
    }
    fn put(&mut self, k: K, v: V) {
        if let Some(old) = self.map.insert(k, v) {
            let _ = old; // overwrite in place, order unchanged
            return;
        }
        self.order.push_back(k);
        if self.order.len() > self.cap {
            if let Some(evict) = self.order.pop_front() {
                self.map.remove(&evict);
            }
        }
    }
    fn len(&self) -> usize {
        self.map.len()
    }
}

// ---------------------------------------------------------------------------
// BridgeDeco: per-ctx caches + the fill hook
// ---------------------------------------------------------------------------

/// One deco op in ABSOLUTE world coordinates (ops are produced relative to
/// the ROOT chunk origin; the spill application clips to the filled chunk).
#[derive(Clone, Copy, Debug)]
pub struct AbsOp {
    pub x: i32,
    pub y: i32,
    pub z: i32,
    /// index into the engine's sealed deco state table
    pub state: u16,
    pub flags: u8,
    pub aux: u16,
}

pub struct BridgeDeco {
    /// decoStates idx -> v3 registry id (the applier's id resolution)
    pub deco_id_of: Vec<u16>,
    /// registry length BEFORE the deco extension (base + surface = terrain ids)
    pub terrain_len: usize,
    /// full registry string -> id (base + surface + deco + axis variants)
    pub id_map: HashMap<String, u16>,
    /// biome climate table for freeze_native
    pub climates: HashMap<String, (f32, bool, bool)>,
    /// the read-only deco tables a turn computation needs (cont-180): plain
    /// Send+Sync data moved once from the DecoCtx at arm time, so a turn is
    /// a PURE function of (seed, root chunk, views) and background prefetch
    /// workers never borrow the ctx.
    shared: std::sync::Arc<DecoShared>,
    zoom_seed: i64,
    /// the window pool's generator signature (the ctx's v263 stack config):
    /// pooled states build lazily at the first parallel batch and fill every
    /// later window miss. Per-chunk determinism is parity-proven (cont-175):
    /// a fresh/warm state fills a chunk byte-identically to the shared serial
    /// state — 16/16 chunks @0xC0FFEE through build_v263_stack vs ctx fill.
    pool_seed: i64,
    pool_min_y: i32,
    pool_height: i32,
    pool_sea: i32,
    /// Generator states for the parallel window fills AND the background
    /// prefetch workers (cont-180): taken out of the mutex for one batch,
    /// returned after. The pool arms lazily (one build_v263_stack per
    /// thread, ~46 ms, once) and never serializes against the ctx's own
    /// fill state.
    pool: std::sync::Mutex<Vec<crate::ffi::Gen263State>>,
    // The LRU caches are Mutex'd (was RefCell) — the fill thread and the
    // background prefetch workers share them; contention is one short lock
    // per access, no computation runs under any lock.
    terrain: std::sync::Mutex<Lru<(i32, i32), std::sync::Arc<[u16; OUT_LEN]>>>,
    turns: std::sync::Mutex<Lru<(i32, i32), std::sync::Arc<Vec<AbsOp>>>>,
    grids: std::sync::Mutex<Lru<(i32, i32), std::sync::Arc<Vec<i32>>>>,
    hms: std::sync::Mutex<Lru<(i32, i32), std::sync::Arc<Vec<i32>>>>,
    pub turns_computed: std::sync::atomic::AtomicU64,
    pub ops_seen: std::sync::atomic::AtomicU64,
    logged: std::sync::atomic::AtomicBool,
    // CRUS_DECO_TAIL_DIAG=1: rolling phase-cost meters (micros + counts).
    // Pure observation — no RNG input, no ordering, no cache behavior
    // change: the fill bytes are bit-identical with and without the meters.
    diag_window_us: std::sync::atomic::AtomicU64,
    diag_region_us: std::sync::atomic::AtomicU64,
    diag_expand_us: std::sync::atomic::AtomicU64,
    diag_apply_us: std::sync::atomic::AtomicU64,
    diag_fills: std::sync::atomic::AtomicU64,
    diag_terr_fills: std::sync::atomic::AtomicU64,
    diag_loader_calls: std::sync::atomic::AtomicU64,
    diag_loader_unique: std::sync::atomic::AtomicU64,
    diag_loader_us: std::sync::atomic::AtomicU64,
    diag_win_fill_us: std::sync::atomic::AtomicU64,
    diag_win_grid_us: std::sync::atomic::AtomicU64,
    diag_prefetch_done: std::sync::atomic::AtomicU64,
    diag_plan_us: std::sync::atomic::AtomicU64,
    diag_staged_us: std::sync::atomic::AtomicU64,
    /// per-placed-feature expansion micros (CRUS_DECO_TAIL_DIAG=1 prints the
    /// top-8) — the pricing instrument for the expand-core front.
    diag_feature_us: std::sync::Mutex<HashMap<String, u64>>,
}

/// The read-only turn tables (cont-180): the bridge lane's copy of the
/// DecoCtx parts a turn computation reads. All plain data — Send+Sync.
pub struct DecoShared {
    /// the FULL registry (base + surface + deco states + axis variants)
    pub registry: std::sync::Arc<Vec<String>>,
    pub plan: crate::features_master::DecoPlan,
    pub biome_features: HashMap<String, Vec<Vec<String>>>,
    pub uid_names: Vec<String>,
    pub state: crate::features_place_ffi::DecoState,
}

const TERRAIN_CAP: usize = 160;
const TURN_CAP: usize = 256;
const GRID_CAP: usize = 160;
/// cont-184: 160 thrashed on the 12x12 regen window — the fill lanes'
/// sliding 9-chunk heightmap working set is ~(12+2)^2 = 196 keys per lane
/// (x2 lanes interleaved on the shared LRU), so the old cap evicted hot
/// keys mid-window and every eviction re-pays the wg_heightmaps compute
/// (~100-300us) on the next ensure_hm. 256 holds both lanes' windows.
const HM_CAP: usize = 256;
/// Parallel window-batch width (cont-175): the pool never exceeds this many
/// generator states (each ~46 ms to build, once); on a 2-core host k = 2,
/// on the CI runners 4. CRUS_FILL_THREADS_263 does NOT gate this pool (the
/// strip width is a different axis — the pool threads fill WHOLE chunks).
const WINDOW_POOL_THREADS: usize = 4;

impl BridgeDeco {
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        seed: i64,
        min_y: i32,
        height: i32,
        sea_level: i32,
        terrain_len: usize,
        deco_id_of: Vec<u16>,
        id_map: HashMap<String, u16>,
        climates: HashMap<String, (f32, bool, bool)>,
        shared: DecoShared,
    ) -> Self {
        BridgeDeco {
            zoom_seed: crate::sha256::obfuscate_seed(seed),
            pool_seed: seed,
            pool_min_y: min_y,
            pool_height: height,
            pool_sea: sea_level,
            pool: std::sync::Mutex::new(Vec::new()),
            shared: std::sync::Arc::new(shared),
            terrain_len,
            deco_id_of,
            id_map,
            climates,
            terrain: std::sync::Mutex::new(Lru::new(TERRAIN_CAP)),
            turns: std::sync::Mutex::new(Lru::new(TURN_CAP)),
            grids: std::sync::Mutex::new(Lru::new(GRID_CAP)),
            hms: std::sync::Mutex::new(Lru::new(HM_CAP)),
            turns_computed: std::sync::atomic::AtomicU64::new(0),
            ops_seen: std::sync::atomic::AtomicU64::new(0),
            logged: std::sync::atomic::AtomicBool::new(false),
            diag_window_us: std::sync::atomic::AtomicU64::new(0),
            diag_region_us: std::sync::atomic::AtomicU64::new(0),
            diag_expand_us: std::sync::atomic::AtomicU64::new(0),
            diag_apply_us: std::sync::atomic::AtomicU64::new(0),
            diag_fills: std::sync::atomic::AtomicU64::new(0),
            diag_terr_fills: std::sync::atomic::AtomicU64::new(0),
            diag_loader_calls: std::sync::atomic::AtomicU64::new(0),
            diag_loader_unique: std::sync::atomic::AtomicU64::new(0),
            diag_loader_us: std::sync::atomic::AtomicU64::new(0),
            diag_win_fill_us: std::sync::atomic::AtomicU64::new(0),
            diag_win_grid_us: std::sync::atomic::AtomicU64::new(0),
            diag_prefetch_done: std::sync::atomic::AtomicU64::new(0),
            diag_plan_us: std::sync::atomic::AtomicU64::new(0),
            diag_staged_us: std::sync::atomic::AtomicU64::new(0),
            diag_feature_us: std::sync::Mutex::new(HashMap::new()),
        }
    }

    /// Grids-only parallel batch (the cont-175 bisect lane 2: terrain on
    /// the ctx's own state, biome grids on the shared Arc read-only).
    fn window_grids_only(
        &self,
        grid_misses: Vec<(i32, i32)>,
        biomes: &std::sync::Arc<crate::biome263::BiomeState263>,
        min_y: i32,
        height: i32,
    ) -> Vec<((i32, i32), std::sync::Arc<Vec<i32>>)> {
        if grid_misses.is_empty() {
            return Vec::new();
        }
        let n = (height as usize) / 16 * 64;
        let out_grid: std::sync::Mutex<Vec<((i32, i32), std::sync::Arc<Vec<i32>>)>> =
            std::sync::Mutex::new(Vec::new());
        let k = WINDOW_POOL_THREADS
            .min(grid_misses.len())
            .min(std::thread::available_parallelism().map(|n| n.get()).unwrap_or(1));
        let mut gjobs: Vec<Vec<(i32, i32)>> = (0..k).map(|_| Vec::new()).collect();
        for (i, key) in grid_misses.iter().enumerate() {
            gjobs[i % k].push(*key);
        }
        std::thread::scope(|sc| {
            for gj in &gjobs {
                let og = &out_grid;
                let bio = biomes;
                let mny = min_y;
                let h = height;
                let n = n;
                sc.spawn(move || {
                    for (cx, cz) in gj {
                        let mut b = vec![0i32; n];
                        crate::biome263::fill_biomes263(bio, mny, h, *cx, *cz, &mut b);
                        og.lock().unwrap().push(((*cx, *cz), std::sync::Arc::new(b)));
                    }
                });
            }
        });
        out_grid.into_inner().unwrap()
    }

    /// One parallel window batch (cont-175): the deco turn pipeline's view
    /// misses are independent per chunk — pure functions of (seed, cx, cz) —
    /// so the terrain misses fill on scoped threads over the POOLED
    /// per-chunk-deterministic states and the biome grids fill straight on
    /// the shared Arc (read-only). Every batch is ONE spawn round: k = the
    /// pool width, jobs round-robined, each thread drains its job list with
    /// its own state. Kill-switch CRUS_DECO_WINDOW_SERIAL=1 keeps the legacy
    /// serial path (fill_terrain_into on the ctx's own state) for A/B.
    fn window_fills(
        &self,
        terr_misses: Vec<(i32, i32)>,
        grid_misses: Vec<(i32, i32)>,
        biomes: &std::sync::Arc<crate::biome263::BiomeState263>,
        min_y: i32,
        height: i32,
    ) -> (
        Vec<((i32, i32), std::sync::Arc<[u16; OUT_LEN]>)>,
        Vec<((i32, i32), std::sync::Arc<Vec<i32>>)>,
    ) {
        let jobs = terr_misses.len() + grid_misses.len();
        if jobs == 0 {
            return (Vec::new(), Vec::new());
        }
        let env_w = std::env::var("CRUS_DECO_WINDOW_THREADS")
            .ok()
            .and_then(|v| v.parse::<usize>().ok())
            .unwrap_or(WINDOW_POOL_THREADS);
        let k = env_w
            .min(jobs)
            .min(std::thread::available_parallelism().map(|n| n.get()).unwrap_or(1));
        let mut pool = self.pool.lock().unwrap();
        while pool.len() < k {
            match crate::ffi::build_bridge_state(
                self.pool_seed,
                self.pool_min_y,
                self.pool_height,
                self.pool_sea,
            ) {
                Some(st) => pool.push(st),
                None => {
                    crate::ffi::log_warn("window pool: build_v263_stack failed — batch degrades to fewer threads");
                    break;
                }
            }
        }
        let k = k.min(pool.len());
        let taken: Vec<crate::ffi::Gen263State> = pool.drain(..k).collect();
        drop(pool);
        if taken.is_empty() {
            crate::ffi::log_warn("window pool: no states built — batch degrades to serial on a fresh state");
            let mut st = match crate::ffi::build_bridge_state(
                self.pool_seed,
                self.pool_min_y,
                self.pool_height,
                self.pool_sea,
            ) {
                Some(st) => st,
                None => return (Vec::new(), Vec::new()),
            };
            let mut terr_out: Vec<((i32, i32), std::sync::Arc<[u16; OUT_LEN]>)> = Vec::new();
            for (cx, cz) in &terr_misses {
                let mut buf = Box::new([0u16; OUT_LEN]);
                let _ = crate::ffi::fill_terrain_into(&mut st, *cx, *cz, &mut buf);
                self.diag_terr_fills.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                terr_out.push(((*cx, *cz), std::sync::Arc::from(buf)));
            }
            let mut grid_out: Vec<((i32, i32), std::sync::Arc<Vec<i32>>)> = Vec::new();
            let n = (height as usize) / 16 * 64;
            for (cx, cz) in &grid_misses {
                let mut b = vec![0i32; n];
                crate::biome263::fill_biomes263(biomes, min_y, height, *cx, *cz, &mut b);
                grid_out.push(((*cx, *cz), std::sync::Arc::new(b)));
            }
            return (terr_out, grid_out);
        }
        let mut tjobs: Vec<Vec<(i32, i32)>> = (0..k).map(|_| Vec::new()).collect();
        for (i, key) in terr_misses.iter().enumerate() {
            tjobs[i % k].push(*key);
        }
        let mut gjobs: Vec<Vec<(i32, i32)>> = (0..k).map(|_| Vec::new()).collect();
        for (i, key) in grid_misses.iter().enumerate() {
            gjobs[i % k].push(*key);
        }
        let out_terr: std::sync::Mutex<Vec<((i32, i32), std::sync::Arc<[u16; OUT_LEN]>)>> =
            std::sync::Mutex::new(Vec::new());
        let out_grid: std::sync::Mutex<Vec<((i32, i32), std::sync::Arc<Vec<i32>>)>> =
            std::sync::Mutex::new(Vec::new());
        // the states come back through this channel — the batch pays NO
        // rebuild after the first (the pool arms once, then persists)
        let states_back: std::sync::Mutex<Vec<crate::ffi::Gen263State>> =
            std::sync::Mutex::new(Vec::new());
        let ngrid = (height as usize) / 16 * 64;
        let fill_us: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
        let grid_us: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
        std::thread::scope(|sc| {
            for (t, st) in taken.into_iter().enumerate() {
                let tj = &tjobs[t];
                let gj = &gjobs[t];
                let ot = &out_terr;
                let og = &out_grid;
                let bio = biomes;
                let mny = min_y;
                let h = height;
                let n = ngrid;
                let back = &states_back;
                let fu = &fill_us;
                let gu = &grid_us;
                sc.spawn(move || {
                    let mut st = st;
                    for (cx, cz) in tj {
                        let mut buf = Box::new([0u16; OUT_LEN]);
                        let t0 = std::time::Instant::now();
                        let _ = crate::ffi::fill_terrain_into(&mut st, *cx, *cz, &mut buf);
                        fu.fetch_add(
                            t0.elapsed().as_micros() as u64,
                            std::sync::atomic::Ordering::Relaxed,
                        );
                        ot.lock().unwrap().push(((*cx, *cz), std::sync::Arc::from(buf)));
                    }
                    for (cx, cz) in gj {
                        let mut b = vec![0i32; n];
                        let t0 = std::time::Instant::now();
                        crate::biome263::fill_biomes263(bio, mny, h, *cx, *cz, &mut b);
                        gu.fetch_add(
                            t0.elapsed().as_micros() as u64,
                            std::sync::atomic::Ordering::Relaxed,
                        );
                        og.lock().unwrap().push(((*cx, *cz), std::sync::Arc::new(b)));
                    }
                    back.lock().unwrap().push(st);
                });
            }
        });
        self.diag_win_fill_us.fetch_add(
            fill_us.load(std::sync::atomic::Ordering::Relaxed),
            std::sync::atomic::Ordering::Relaxed,
        );
        self.diag_win_grid_us.fetch_add(
            grid_us.load(std::sync::atomic::Ordering::Relaxed),
            std::sync::atomic::Ordering::Relaxed,
        );
        // every spawned thread joined inside scope() — the states are back
        self.pool.lock().unwrap().extend(states_back.into_inner().unwrap());
        let terr_out = out_terr.into_inner().unwrap();
        self.diag_terr_fills
            .fetch_add(terr_out.len() as u64, std::sync::atomic::Ordering::Relaxed);
        (
            terr_out,
            out_grid.into_inner().unwrap(),
        )
    }

    fn log_once(&self, registry_len: usize, states: usize) {
        if self.logged.load(std::sync::atomic::Ordering::Relaxed) {
            return;
        }
        self.logged.store(true, std::sync::atomic::Ordering::Relaxed);
        crate::ffi::log_warn(&format!(
            "bridge deco ACTIVE (mat3): registry {registry_len} names (base 22 frozen), {states} deco states, zoom seed {}, kill-switch CRUS_DECO_BRIDGE=0",
            self.zoom_seed
        ));
    }

    /// Terrain buffer for (cx, cz): noise + surface + carver, the exact
    /// server-side TERRAIN-status content, computed through the ctx's v263
    /// stack and cached (LRU) across the whole window workload.
    fn terrain_of(
        &self,
        cx: i32,
        cz: i32,
        st: &mut crate::ffi::Gen263State,
    ) -> std::sync::Arc<[u16; OUT_LEN]> {
        if let Some(t) = self.terrain.lock().unwrap().get(&(cx, cz)) {
            return t.clone();
        }
        let mut buf = Box::new([0u16; OUT_LEN]);
        let marks = crate::ffi::fill_terrain_into(st, cx, cz, &mut buf);
        let _ = marks;
        self.diag_terr_fills.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        let arc: std::sync::Arc<[u16; OUT_LEN]> = std::sync::Arc::from(buf);
        self.terrain.lock().unwrap().put((cx, cz), arc.clone());
        arc
    }

    /// The chunk's biome grid (fillBiomes263 wire layout), cached.
    fn grid_of(
        &self,
        cx: i32,
        cz: i32,
        b: &std::sync::Arc<crate::biome263::BiomeState263>,
        min_y: i32,
        height: i32,
    ) -> std::sync::Arc<Vec<i32>> {
        if let Some(g) = self.grids.lock().unwrap().get(&(cx, cz)) {
            return g.clone();
        }
        let n = (height as usize) / 16 * 64;
        let mut buf = vec![0i32; n];
        crate::biome263::fill_biomes263(b, min_y, height, cx, cz, &mut buf);
        let arc = std::sync::Arc::new(buf);
        self.grids.lock().unwrap().put((cx, cz), arc.clone());
        arc
    }

    /// The chunk's frozen WG heightmap pair (per-chunk cache — the scan
    /// walks the full column with the flag table, so it runs ONCE per chunk).
    fn wg_hms_of(
        &self,
        cx: i32,
        cz: i32,
        terr: &std::sync::Arc<[u16; OUT_LEN]>,
        registry: &[String],
        min_y: i32,
    ) -> std::sync::Arc<Vec<i32>> {
        if let Some(v) = self.hms.lock().unwrap().get(&(cx, cz)) {
            return v.clone();
        }
        crate::features_place::ore_prof::bump(crate::features_place::ore_prof::S_WGC);
        let v = std::sync::Arc::new(wg_heightmaps(terr, registry, min_y));
        self.hms.lock().unwrap().put((cx, cz), v.clone());
        v
    }

    /// The turn's full op stream for chunk (cx, cz), computed once and
    /// cached: chunk_plan over the 3x3 region biomes, every run expanded by
    /// the native engine against the deterministic terrain view.
    ///
    /// cont-180: the turn is a PURE function of (seed, root chunk, views) —
    /// the chunk-scoped scratch is a local (was DecoCtx's RefCells) and the
    /// shared tables come from self.shared — so the fill thread AND the
    /// background prefetch workers run the same body. `serial_views=true`
    /// provisions the 3x3 view on the caller's own state (the prefetch
    /// worker is itself the parallelism; the sync fill path batches).
    fn turn_ops(
        &self,
        cx: i32,
        cz: i32,
        st: &mut crate::ffi::Gen263State,
        serial_views: bool,
    ) -> std::sync::Arc<Vec<AbsOp>> {
        let registry: &[String] = &self.shared.registry;
        if let Some(t) = self.turns.lock().unwrap().get(&(cx, cz)) {
            return t.clone();
        }
        self.turns_computed
            .fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        if !self.logged.load(std::sync::atomic::Ordering::Relaxed) {
            self.log_once(registry.len(), self.shared.state.states.len());
        }
        let min_y = st.g.min_y;
        let height = st.g.height;
        let seed = st.g.seed;
        let biome_names: Vec<String> = st.biomes.as_ref().unwrap().src.biome_names.clone();
        let biome_names: &[String] = &biome_names;

        // ---- provision the deterministic 3x3 view -------------------------
        // cont-175: the misses fill in ONE parallel batch — scoped threads
        // over the pooled per-chunk-deterministic states (parity proven
        // 16/16 @0xC0FFEE: fresh/warm states fill a chunk byte-identically
        // to the shared serial state). The sliding 5x5 window's ~5-10 new
        // chunks per fill are the deco tail's whole cost; the batch halves
        // it on 2 cores and quarters it on 4. CRUS_DECO_WINDOW_SERIAL=1
        // keeps the legacy one-by-one path on the ctx's own state.
        let mut terr: [Option<std::sync::Arc<[u16; OUT_LEN]>>; 9] = Default::default();
        let mut grids: [Option<std::sync::Arc<Vec<i32>>>; 9] = Default::default();
        let b = st.biomes.as_ref().unwrap().clone();
        let t_window = std::time::Instant::now();
        if serial_views || std::env::var("CRUS_DECO_WINDOW_SERIAL").as_deref() == Ok("1") {
            for dz in -1i32..=1 {
                for dx in -1i32..=1 {
                    let (nx, nz) = (cx + dx, cz + dz);
                    let slot = ((dx + 1) * 3 + (dz + 1)) as usize;
                    terr[slot] = Some(self.terrain_of(nx, nz, st));
                    grids[slot] = Some(self.grid_of(nx, nz, &b, min_y, height));
                }
            }
        } else {
            let serial_terrain =
                std::env::var("CRUS_DECO_WINDOW_SERIAL").as_deref() == Ok("2");
            let mut terr_misses: Vec<(i32, i32)> = Vec::new();
            let mut grid_misses: Vec<(i32, i32)> = Vec::new();
            for dz in -1i32..=1 {
                for dx in -1i32..=1 {
                    let (nx, nz) = (cx + dx, cz + dz);
                    let slot = ((dx + 1) * 3 + (dz + 1)) as usize;
                    if serial_terrain {
                        terr[slot] = Some(self.terrain_of(nx, nz, st));
                    } else if let Some(t) = self.terrain.lock().unwrap().get(&(nx, nz)) {
                        terr[slot] = Some(t.clone());
                    } else {
                        terr_misses.push((nx, nz));
                    }
                    if let Some(g) = self.grids.lock().unwrap().get(&(nx, nz)) {
                        grids[slot] = Some(g.clone());
                    } else {
                        grid_misses.push((nx, nz));
                    }
                }
            }
            if !terr_misses.is_empty() || !grid_misses.is_empty() {
                let (tnew, gnew) = if serial_terrain {
                    (Vec::new(), self.window_grids_only(grid_misses, &b, min_y, height))
                } else {
                    self.window_fills(terr_misses, grid_misses, &b, min_y, height)
                };
                for ((kx2, kz2), v) in tnew {
                    self.terrain.lock().unwrap().put((kx2, kz2), v);
                }
                for ((kx2, kz2), v) in gnew {
                    self.grids.lock().unwrap().put((kx2, kz2), v);
                }
                for dz in -1i32..=1 {
                    for dx in -1i32..=1 {
                        let (nx, nz) = (cx + dx, cz + dz);
                        let slot = ((dx + 1) * 3 + (dz + 1)) as usize;
                        if terr[slot].is_none() {
                            if let Some(t) = self.terrain.lock().unwrap().get(&(nx, nz)) {
                                terr[slot] = Some(t.clone());
                            }
                        }
                        if grids[slot].is_none() {
                            if let Some(g) = self.grids.lock().unwrap().get(&(nx, nz)) {
                                grids[slot] = Some(g.clone());
                            }
                        }
                    }
                }
            }
        }
        self.diag_window_us.fetch_add(
            t_window.elapsed().as_micros() as u64,
            std::sync::atomic::Ordering::Relaxed,
        );
        let terr_refs: Vec<std::sync::Arc<[u16; OUT_LEN]>> =
            terr.iter().map(|t| t.clone().unwrap()).collect();
        let grid_refs: Vec<std::sync::Arc<Vec<i32>>> =
            grids.iter().map(|g| g.clone().unwrap()).collect();
        if std::env::var("CRUS_DECO_VIEW_DUMP").as_deref() == Ok("1") {
            for (si, t) in terr_refs.iter().enumerate() {
                let h: u64 = t
                    .iter()
                    .enumerate()
                    .map(|(i, &v)| (v as u64).wrapping_mul(0x9E3779B97F4A7C15).rotate_left((i % 63) as u32))
                    .fold(0u64, |a, x| a.wrapping_add(x));
                let gh: u64 = grid_refs[si]
                    .iter()
                    .map(|&v| (v as u64).wrapping_mul(0xC2B2AE3D27D4EB4F))
                    .fold(0u64, |a, x| a.wrapping_add(x));
                crate::ffi::log_warn(&format!(
                    "[view-dump] root=({cx},{cz}) slot{si} th={h:016x} gh={gh:016x}"
                ));
            }
        }

        // region biomes (the union over the 9 grids)
        let t_region = std::time::Instant::now();
        let mut region: std::collections::HashSet<&str> = Default::default();
        for g in &grid_refs {
            for &idx in g.iter() {
                if idx >= 0 && (idx as usize) < biome_names.len() {
                    region.insert(&biome_names[idx as usize]);
                }
            }
        }
        let region_vec: Vec<String> = region.iter().map(|s| (*s).to_string()).collect();
        self.diag_region_us.fetch_add(
            t_region.elapsed().as_micros() as u64,
            std::sync::atomic::Ordering::Relaxed,
        );

        // ---- per-turn chunk-scoped scratch (cont-180, decoChunkBegin
        // contract): the turn is a pure function of the root chunk, so the
        // scratch is a LOCAL — background prefetch workers compute turns
        // without borrowing the ctx, and two racing computations share
        // nothing. SnapRegion's n_sec=26 is the DecoCtx birth contract
        // (build_deco_ctx) — pinned here.
        let t_expand = std::time::Instant::now();
        let chunk_ov: RefCell<crate::features_snap::OvSid> = Default::default();
        let chunk_ov_names: RefCell<crate::features_snap::LocalNames> = Default::default();
        let chunk_ov_cols: RefCell<crate::features_snap::OvColsStore> = Default::default();
        let chunk_ov_gen: std::cell::Cell<u64> = std::cell::Cell::new(0);
        let biof_memo_local: RefCell<crate::features_snap::CoordMap<(i32, i32, i32, u32), bool>> = Default::default();
        let chunk_snap = RefCell::new(crate::features_snap::SnapRegion::new(
            cx,
            cz,
            min_y >> 4,
            26,
        ));
        let chunk_hms: RefCell<
            crate::features_snap::CoordMap<(i32, i32), Option<std::sync::Arc<std::sync::Mutex<Vec<i32>>>>>,
        > = Default::default();

        // ---- the deterministic terrain level ------------------------------
        let level = BridgeLevel::new(
            min_y,
            min_y + height,
            cx,
            cz,
            &terr_refs,
            registry,
            &chunk_ov,
            &chunk_ov_cols,
            Some(self),
            Some(&chunk_ov_names),
        );
        let registry_for_loader = registry;
        let bd_self = self;
        let bd_cx = cx;
        let bd_cz = cz;
        let bd_min_y = min_y;
        let hm_loader = |hx: i32, hz: i32| -> Option<std::sync::Arc<std::sync::Mutex<Vec<i32>>>> {
            if !(-1..=1).contains(&(hx - bd_cx)) || !(-1..=1).contains(&(hz - bd_cz)) {
                return None;
            }
            // cont-184 verdict: a chunk_hms Arc cache here (one Vec per
            // (chunk, fill), hm_update mutations persisting) CHANGED the
            // fill-bytes hash (20ad0d531ea34b86 vs a335ee8e7d625638) — the
            // fresh-clone-per-call semantics are LOAD-BEARING for the parity
            // oracle: the bridge target reads FROZEN pre-deco WG maps (the
            // mutation lands in a throwaway clone by design, the cont-56
            // frozen-map trade). The perf win lives in the ChunkLevel
            // gate_hm column cache instead: it collapses 20k ensure_hm calls
            // per fill to ~1k misses, so the per-call clone cost drops ~20x
            // with bit-identical semantics (all clones carry the same
            // unmutated LRU value; cache invalidation in hm_update is
            // conservative and re-reads the same frozen value).
            let t = &terr_refs[((hx - bd_cx + 1) * 3 + (hz - bd_cz + 1)) as usize];
            let v = bd_self.wg_hms_of(hx, hz, t, registry_for_loader, bd_min_y);
            Some(std::sync::Arc::new(std::sync::Mutex::new(v.as_ref().clone())))
        };
        let level_ref = &level;
        let min_sec = min_y >> 4;
        let loader_keys: std::cell::RefCell<std::collections::HashSet<(i32, i32, i32)>> =
            Default::default();
        let loader = |lx: i32, lz: i32, sec_y: i32| -> Option<std::sync::Arc<SnapSection>> {
            let t_load = std::time::Instant::now();
            loader_keys.borrow_mut().insert((lx, lz, sec_y));
            self.diag_loader_calls
                .fetch_add(1, std::sync::atomic::Ordering::Relaxed);
            let dcx = lx - cx;
            let dcz = lz - cz;
            if !(-1..=1).contains(&dcx) || !(-1..=1).contains(&dcz) {
                self.diag_loader_us.fetch_add(
                    t_load.elapsed().as_micros() as u64,
                    std::sync::atomic::Ordering::Relaxed,
                );
                return None;
            }
            if sec_y < min_sec || sec_y >= min_sec + (height as usize / 16) as i32 {
                self.diag_loader_us.fetch_add(
                    t_load.elapsed().as_micros() as u64,
                    std::sync::atomic::Ordering::Relaxed,
                );
                return None;
            }
            let slot = ((dcx + 1) * 3 + (dcz + 1)) as usize;
            let sec = build_snap_section(
                &terr_refs[slot],
                &grid_refs[slot],
                registry_for_loader,
                biome_names,
                sec_y,
                min_y,
            );
            self.diag_loader_us.fetch_add(
                t_load.elapsed().as_micros() as u64,
                std::sync::atomic::Ordering::Relaxed,
            );
            Some(std::sync::Arc::new(sec))
        };
        let st_flags = |name: &str| -> Option<u8> {
            block_flags(name).map(|f| (f & F::IS_AIR != 0) as u8 | (((f & F::BLOCKS_MOTION != 0) as u8) << 1))
        };
        let chunk_level = ChunkLevel::new(
            level_ref,
            &chunk_ov,
            &chunk_ov_cols,
            &chunk_ov_gen,
            &chunk_snap,
            &loader,
            &hm_loader,
            &self.shared.uid_names,
            &self.shared.state.states,
            std::sync::Arc::new(Vec::new()),
            &chunk_ov_names,
            self.zoom_seed,
            &st_flags,
            // cont-186: this loader is build_snap_section over the turn's
            // FROZEN terrain buffers — pure per (chunk, sec_y); per-run
            // epoch staleness re-stamps instead of reloading.
            true,
            // cont-197: the bridge keeps the per-call memo scope (the shared
            // ctx-level memo rides the JNI paths only).
            &biof_memo_local,
            // cont-221: the bridge/fill lane keeps the canon quart chain
            // (false-fallback semantics are baked into the decoab hash).
            None,
            // cont-236: the bridge/fill lane stays verbatim — its world reads
            // are the FROZEN turn buffers already (deterministic by build).
            None,
        );

        // ---- expand every run of the chunk plan ---------------------------
        let t_plan = std::time::Instant::now();
        let runs = chunk_plan(&self.shared.plan, &self.shared.biome_features, &region_vec);
        self.diag_plan_us.fetch_add(
            t_plan.elapsed().as_micros() as u64,
            std::sync::atomic::Ordering::Relaxed,
        );
        let deco_seed = decoration_seed(seed, cx << 4, cz << 4);
        let origin = BlockPos::new(cx << 4, min_y, cz << 4);
        let mut ops: Vec<AbsOp> = Vec::new();
        for (step, idx) in &runs {
            let Some(name) = self.shared.plan.steps.get(*step).and_then(|v| v.get(*idx)) else {
                continue;
            };
            let t_run = std::time::Instant::now();
            let staged = run_feature_staged(
                &self.shared.state,
                &chunk_level,
                deco_seed,
                None,
                origin,
                name,
                *step,
                *idx,
            );
            let run_us = t_run.elapsed().as_micros() as u64;
            if run_us > 0 {
                *self
                    .diag_feature_us
                    .lock()
                    .unwrap()
                    .entry(name.to_string())
                    .or_default() += run_us;
            }
            self.diag_staged_us
                .fetch_add(run_us, std::sync::atomic::Ordering::Relaxed);
            for op in staged {
                ops.push(AbsOp {
                    x: origin.x + op.x as i32,
                    y: op.y as i32,
                    z: origin.z + op.z as i32,
                    state: op.state,
                    flags: op.flags,
                    aux: op.aux,
                });
            }
        }
        self.diag_expand_us.fetch_add(
            t_expand.elapsed().as_micros() as u64,
            std::sync::atomic::Ordering::Relaxed,
        );
        self.diag_loader_unique.fetch_add(
            loader_keys.borrow().len() as u64,
            std::sync::atomic::Ordering::Relaxed,
        );
        self.ops_seen
            .fetch_add(ops.len() as u64, std::sync::atomic::Ordering::Relaxed);
        let arc = std::sync::Arc::new(ops);
        self.turns.lock().unwrap().put((cx, cz), arc.clone());
        arc
    }

    /// The prefetch worker's entry: one turn on the caller's OWN state with
    /// serial view provisioning (the worker is itself the parallelism). Same
    /// body, same cache, same bytes.
    fn turn_ops_serial(&self, cx: i32, cz: i32, st: &mut crate::ffi::Gen263State) {
        let _ = self.turn_ops(cx, cz, st, true);
    }

    /// CRUS_DECO_TAIL_DIAG=1: one rolling line per 64 fills — the phase split
    /// of the deco tail (window fills / region union / expansion / apply)
    /// over the accumulated meters. Observation only.
    fn diag_tick(&self) {
        if std::env::var("CRUS_DECO_TAIL_DIAG").as_deref() != Ok("1") {
            return;
        }
        let n = self.diag_fills.load(std::sync::atomic::Ordering::Relaxed);
        if n == 0 || n % 64 != 0 {
            return;
        }
        let a = |x: &std::sync::atomic::AtomicU64| x.load(std::sync::atomic::Ordering::Relaxed);
        let mut feats: Vec<(String, u64)> = self
            .diag_feature_us
            .lock()
            .unwrap()
            .iter()
            .map(|(k, v)| (k.clone(), *v))
            .collect();
        feats.sort_unstable_by(|a, b| b.1.cmp(&a.1));
        let top: Vec<String> = feats
            .iter()
            .take(8)
            .map(|(k, v)| format!("{}={:.1}ms", k.rsplit('/').next().unwrap_or(k), *v as f64 / 1000.0))
            .collect();
        crate::ffi::log_warn(&format!(
            "[tail-diag] fills={} turns={} terr-fills={} prefetch={} loader={}/{}u ({:.1} ms/ch) ops={} window={:.1} ms/ch (fill {:.1} grid {:.1}) region={:.1} ms/ch expand={:.1} ms/ch (plan {:.1} staged {:.1}) apply={:.1} ms/ch top: {}",
            n,
            a(&self.turns_computed),
            a(&self.diag_terr_fills),
            a(&self.diag_prefetch_done),
            a(&self.diag_loader_calls),
            a(&self.diag_loader_unique),
            a(&self.diag_loader_us) as f64 / n as f64 / 1000.0,
            a(&self.ops_seen),
            a(&self.diag_window_us) as f64 / n as f64 / 1000.0,
            a(&self.diag_win_fill_us) as f64 / n as f64 / 1000.0,
            a(&self.diag_win_grid_us) as f64 / n as f64 / 1000.0,
            a(&self.diag_region_us) as f64 / n as f64 / 1000.0,
            a(&self.diag_expand_us) as f64 / n as f64 / 1000.0,
            a(&self.diag_plan_us) as f64 / n as f64 / 1000.0,
            a(&self.diag_staged_us) as f64 / n as f64 / 1000.0,
            a(&self.diag_apply_us) as f64 / n as f64 / 1000.0,
            top.join(" "),
        ));
    }
}

// ---------------------------------------------------------------------------
// BridgeLevel: DecoLevelExt over the deterministic terrain view
// ---------------------------------------------------------------------------

pub struct BridgeLevel<'a> {
    min_y: i32,
    max_y: i32,
    cx: i32,
    cz: i32,
    terr: &'a [std::sync::Arc<[u16; OUT_LEN]>],
    registry: &'a [String],
    ov: &'a RefCell<crate::features_snap::OvSid>,
    ov_cols: &'a RefCell<crate::features_snap::OvColsStore>,
    bd: Option<&'a BridgeDeco>,
    /// cont-218: the local unknown-state registry backing senior-bit sids
    ov_names: Option<&'a RefCell<crate::features_snap::LocalNames>>,
}

impl<'a> BridgeLevel<'a> {
    /// cont-218: overlay sid -> the decoStates string (the sid space IS the
    /// op stream's state space; the bridge reaches the table through bd).
    #[inline]
    fn ov_name(&self, sid: u16) -> Option<std::sync::Arc<str>> {
        let bd = self.bd?;
        if sid & 0x8000 == 0 {
            bd.shared
                .state
                .states
                .get(sid as usize)
                .map(|s| std::sync::Arc::from(s.as_str()))
        } else {
            let names = self.ov_names?;
            names
                .try_borrow()
                .ok()?
                .names
                .get((sid & 0x7FFF) as usize)
                .map(std::sync::Arc::clone)
        }
    }

    #[allow(clippy::too_many_arguments)]
    pub fn new(
        min_y: i32,
        max_y: i32,
        cx: i32,
        cz: i32,
        terr: &'a [std::sync::Arc<[u16; OUT_LEN]>],
        registry: &'a [String],
        ov: &'a RefCell<crate::features_snap::OvSid>,
        ov_cols: &'a RefCell<crate::features_snap::OvColsStore>,
        bd: Option<&'a BridgeDeco>,
        ov_names: Option<&'a RefCell<crate::features_snap::LocalNames>>,
    ) -> Self {
        BridgeLevel { min_y, max_y, cx, cz, terr, registry, ov, ov_cols, bd, ov_names }
    }

    #[inline]
    fn slot(&self, x: i32, z: i32) -> Option<usize> {
        let dcx = (x >> 4) - self.cx;
        let dcz = (z >> 4) - self.cz;
        if !(-1..=1).contains(&dcx) || !(-1..=1).contains(&dcz) {
            return None;
        }
        Some(((dcx + 1) * 3 + (dcz + 1)) as usize)
    }

    /// fill id at a world position (terrain only — the overlay lives one
    /// level up in ChunkLevel)
    #[inline]
    fn id_at(&self, x: i32, y: i32, z: i32) -> Option<u16> {
        if y < self.min_y || y >= self.max_y {
            return None;
        }
        let t = self.terr.get(self.slot(x, z)?)?;
        Some(t[((y - self.min_y) as usize) * 256 + ((z & 15) as usize) * 16 + (x & 15) as usize])
    }

    #[inline]
    fn name_at(&self, x: i32, y: i32, z: i32) -> Option<&'a str> {
        self.registry.get(self.id_at(x, y, z)? as usize).map(|s| s.as_str())
    }

    #[inline]
    fn flag_at(&self, x: i32, y: i32, z: i32, mask: u16) -> Option<bool> {
        let name = self.name_at(x, y, z)?;
        Some(block_flags(name)? & mask != 0)
    }

    /// column scan with the exact heightmap predicate; +1 semantics
    fn scan_height(&self, ty: HeightmapTy, x: i32, z: i32) -> i32 {
        let mut hit = self.min_y;
        for y in (self.min_y..self.max_y).rev() {
            let Some(name) = self.name_at(x, y, z) else { break };
            let f = match block_flags(name) {
                Some(f) => f,
                None => continue,
            };
            let blocking = match ty {
                HeightmapTy::WorldSurfaceWg | HeightmapTy::WorldSurface => {
                    f & F::IS_AIR == 0
                }
                HeightmapTy::OceanFloorWg | HeightmapTy::OceanFloor => {
                    f & F::IS_AIR == 0 && f & (F::FLUID_WATER | F::FLUID_LAVA) == 0
                }
                HeightmapTy::MotionBlocking | HeightmapTy::MotionBlockingNoLeaves => {
                    (f & F::BLOCKS_MOTION != 0 || f & (F::FLUID_WATER | F::FLUID_LAVA) != 0)
                        && (ty != HeightmapTy::MotionBlockingNoLeaves || f & F::LEAVES == 0)
                }
            };
            if blocking {
                hit = y + 1;
                break;
            }
        }
        hit
    }
}

impl<'a> DecoLevel for BridgeLevel<'a> {
    fn min_y(&self) -> i32 {
        self.min_y
    }
    fn max_y(&self) -> i32 {
        self.max_y
    }
    fn height(&self, ty: HeightmapTy, x: i32, z: i32) -> i32 {
        if self.slot(x, z).is_none() {
            return self.min_y;
        }
        self.scan_height(ty, x, z)
    }
    fn state(&self, _pos: BlockPos) -> u32 {
        0
    }
    fn fluid(&self, _pos: BlockPos) -> u32 {
        0
    }
    fn biome_has_feature(&self, _pos: BlockPos, _feature: u32) -> bool {
        false // ChunkLevel answers from the snap containers; this is the edge fallback
    }
    fn can_survive(&self, _state: &str, _pos: BlockPos) -> bool {
        false // features_survive::survive_native covers the real states via ChunkLevel
    }
    fn is_air(&self, pos: BlockPos) -> bool {
        self.flag_at(pos.x, pos.y, pos.z, F::IS_AIR).unwrap_or(false)
    }
    fn is_replaceable(&self, pos: BlockPos) -> bool {
        self.flag_at(pos.x, pos.y, pos.z, F::REPLACEABLE).unwrap_or(false)
    }
    fn is_solid(&self, pos: BlockPos) -> bool {
        self.flag_at(pos.x, pos.y, pos.z, F::SOLID).unwrap_or(false)
    }
    fn has_sturdy_face(&self, pos: BlockPos, dir: u8) -> bool {
        let bit = match dir {
            0 => F::STURDY_DOWN,
            1 => F::STURDY_UP,
            2 => F::STURDY_N,
            3 => F::STURDY_S,
            4 => F::STURDY_W,
            _ => F::STURDY_E,
        };
        self.flag_at(pos.x, pos.y, pos.z, bit).unwrap_or(false)
    }
    fn is_outside_build_height(&self, y: i32) -> bool {
        y < self.min_y || y >= self.max_y
    }
}

impl<'a> DecoLevelExt for BridgeLevel<'a> {
    fn state_is(&self, pos: BlockPos, ids: &[String]) -> bool {
        match self.name_at(pos.x, pos.y, pos.z) {
            Some(n) => ids.iter().any(|i| i == n),
            None => false,
        }
    }
    fn fluid_is(&self, pos: BlockPos, ids: &[String]) -> bool {
        let Some(name) = self.name_at(pos.x, pos.y, pos.z) else {
            return false;
        };
        let Some(f) = block_flags(name) else {
            return false;
        };
        if f & F::FLUID_WATER != 0 {
            ids.iter().any(|i| i == "minecraft:water")
        } else if f & F::FLUID_LAVA != 0 {
            ids.iter().any(|i| i == "minecraft:lava")
        } else {
            false
        }
    }
    fn tag_is(&self, pos: BlockPos, tag: &str) -> bool {
        match self.name_at(pos.x, pos.y, pos.z) {
            Some(n) => tag_members(tag)
                .map(|m| m.iter().any(|s| s == n))
                .unwrap_or(false),
            None => false,
        }
    }
    fn tag_members(&self, tag: &str) -> Option<Vec<String>> {
        tag_members(tag)
    }
    fn name_is_solid(&self, name: &str) -> bool {
        block_flags(name).map(|f| f & F::SOLID != 0).unwrap_or(false)
    }
    fn state_name(&self, pos: BlockPos) -> String {
        self.name_at(pos.x, pos.y, pos.z).unwrap_or("").to_string()
    }
    fn is_solid_render(&self, pos: BlockPos) -> bool {
        self.flag_at(pos.x, pos.y, pos.z, F::SOLID_RENDER).unwrap_or(false)
    }
    /// cont-186: the bridge deco ctx has NO Java region — no freezeChecks
    /// mid, and the native pass's own prerequisites die at the first
    /// biome_zoomed miss on treeless windows (surface sections never
    /// loaded). The shipped behavior here has always been zero freeze ops
    /// (the native attempt bailed after paying the freeze_heights brute
    /// scan); declaring the lane unavailable skips straight to that same
    /// zero-op bail with none of the dead work.
    fn freeze_java_lane(&self) -> bool {
        false
    }
    /// freeze_native support: the LIVE MOTION_BLOCKING heights of the turn's
    /// center chunk (terrain + the chunk overlay so far).
    fn freeze_heights(&self, _ox: i32, _oz: i32) -> Option<[i32; 256]> {
        let mut out = [self.min_y; 256];
        for z in 0..16i32 {
            for x in 0..16i32 {
                let (wx, wz) = (self.cx * 16 + x, self.cz * 16 + z);
                let mut h = self.min_y;
                for y in (self.min_y..self.max_y).rev() {
                    let blocking = {
                        let ovhit = self
                            .ov
                            .borrow()
                            .get(&(wx, y, wz))
                            .and_then(|&st| self.ov_name(st))
                            .map(|full| {
                                let n = crate::features_deco::state_block_name(&full);
                                block_flags(n)
                                    .map(|f| f & F::BLOCKS_MOTION != 0 || f & (F::FLUID_WATER | F::FLUID_LAVA) != 0)
                                    .unwrap_or(false)
                            });
                        match ovhit {
                            Some(b) => b,
                            None => self
                                .flag_at(wx, y, wz, F::BLOCKS_MOTION)
                                .unwrap_or(false)
                                || self.flag_at(wx, y, wz, F::FLUID_WATER)
                                    .unwrap_or(false)
                                || self.flag_at(wx, y, wz, F::FLUID_LAVA).unwrap_or(false),
                        }
                    };
                    if blocking {
                        h = y + 1;
                        break;
                    }
                }
                out[(z * 16 + x) as usize] = h;
            }
        }
        Some(out)
    }
    fn freeze_climates(&self, names: &[String]) -> Option<Vec<(f32, bool, bool)>> {
        // the ctx climate table (built from the embedded 26.3 biome blobs at
        // arm time) — freeze_native resolves the exact vanilla verdicts from
        // it + the snapshot containers
        let bd = self.bd?;
        Some(
            names
                .iter()
                .map(|n| bd.climates.get(n).copied().unwrap_or((0.5, false, true)))
                .collect(),
        )
    }
}

// ---------------------------------------------------------------------------
// Snap section + WG heightmaps from the terrain buffers
// ---------------------------------------------------------------------------

/// The WG heightmap pair (WS_WG 256 + OF_WG 256, +1 semantics) of a PRE-DECO
/// terrain buffer — the frozen maps vanilla decorations read.
pub fn wg_heightmaps(terr: &[u16; OUT_LEN], registry: &[String], min_y: i32) -> Vec<i32> {
    // cont-184: the per-registry flags LUT. block_flags(name) is pure static
    // data, but the old loop paid a String clone + a global-Mutex memo hash
    // PER SCANNED BLOCK (~30ns x ~115k blocks = 3.4ms per chunk measured —
    // the wg_heightmaps computes were the single largest deco-tail cost via
    // the ore gate). One pass over the few hundred registry names replaces
    // it; 0xFFFF = the old `continue` (no registry name / unknown flags —
    // never a silently wrong verdict, same contract as the memo None).
    let mut lut = vec![0xFFFFu16; registry.len()];
    for (i, name) in registry.iter().enumerate() {
        if let Some(f) = block_flags(name) {
            lut[i] = f;
        }
    }
    let mut out = vec![min_y; 512];
    for z in 0..16usize {
        for x in 0..16usize {
            let mut ws = min_y;
            let mut of = min_y;
            for y in (min_y..min_y + 384).rev() {
                let id = terr[((y - min_y) as usize) * 256 + z * 16 + x] as usize;
                if id >= lut.len() {
                    continue;
                }
                let f = lut[id];
                if f == 0xFFFF {
                    continue;
                }
                if ws == min_y && f & F::IS_AIR == 0 {
                    ws = y + 1;
                }
                if of == min_y
                    && (f & F::BLOCKS_MOTION != 0 || f & (F::FLUID_WATER | F::FLUID_LAVA) != 0)
                {
                    of = y + 1;
                }
                if ws != min_y && of != min_y {
                    break;
                }
            }
            out[z * 16 + x] = ws;
            out[256 + z * 16 + x] = of;
        }
    }
    out
}

/// ceil(lg2 n), the snap storage width (the unpack side handles bits 1..).
fn bits_for(n: usize) -> u32 {
    let mut b = 1u32;
    while (1usize << b) < n {
        b += 1;
    }
    b
}

/// 1.16+ no-straddle packing (SimpleBitStorage decode semantics: values never
/// cross long boundaries).
fn pack_nostraddle(entries: &[u8], bits: u32) -> Vec<u64> {
    let per = (64 / bits as usize).max(1);
    entries
        .chunks(per)
        .map(|c| {
            let mut v: u64 = 0;
            for (i, e) in c.iter().enumerate() {
                v |= (*e as u64) << (i * bits as usize);
            }
            v
        })
        .collect()
}

/// Build a SnapSection from a terrain buffer + biome grid: the same payload
/// shape the JNI DecoDriver.decoSnapSection wire carries (palette names +
/// computed flag words + packed storage; biome palette + packed quart cells).
pub fn build_snap_section(
    terr: &[u16; OUT_LEN],
    grid: &[i32],
    registry: &[String],
    biome_names: &[String],
    sec_y: i32,
    min_y: i32,
) -> SnapSection {
    let base = (((sec_y * 16) - min_y) * 256) as usize; // section base in the fill buffer
    let mut pal: Vec<(u16, u16)> = Vec::new();
    let mut names: Vec<Box<str>> = Vec::new();
    let mut name_idx: HashMap<u16, u16> = HashMap::new();
    let mut entries = Vec::with_capacity(4096);
    for dy in 0..16usize {
        for z in 0..16usize {
            for x in 0..16usize {
                let id = terr[base + dy * 256 + z * 16 + x];
                let ni = match name_idx.get(&id) {
                    Some(ni) => *ni,
                    None => {
                        let name = registry
                            .get(id as usize)
                            .cloned()
                            .unwrap_or_else(|| "minecraft:air".to_string());
                        let ni = names.len() as u16;
                        names.push(name.into_boxed_str());
                        let fl = block_flags(&names[ni as usize]).unwrap_or(u16::MAX);
                        pal.push((ni, fl));
                        name_idx.insert(id, ni);
                        ni
                    }
                };
                entries.push(ni as u8);
            }
        }
    }
    let bits = if pal.len() <= 1 { 0 } else { bits_for(pal.len()) };
    let raw: Vec<u64> = if bits == 0 {
        Vec::new()
    } else {
        pack_nostraddle(&entries, bits)
    };
    // biome quart cells: grid layout sy*64 + x*16 + y*4 + z -> snap quart
    // index (qy<<4 | qz<<2 | qx); sections beyond the grid clamp to its last
    // entry (the loader bounds calls to the world height anyway)
    let nsec_g = grid.len() / 64;
    let g0 = ((sec_y - (min_y >> 4)).clamp(0, nsec_g as i32 - 1) as usize) * 64;
    let mut bio_pal: Vec<u16> = Vec::new();
    let mut bio_seen: HashMap<i32, u16> = HashMap::new();
    let mut bentries = [0u8; 64];
    for qy in 0..4usize {
        for qz in 0..4usize {
            for qx in 0..4usize {
                let g = grid[g0 + qx * 16 + qy * 4 + qz];
                let pi = match bio_seen.get(&g) {
                    Some(p) => *p,
                    None => {
                        let ni = biome_names
                            .get(g as usize)
                            .map(|s| s.as_str())
                            .unwrap_or("minecraft:plains");
                        let pi = bio_pal.len() as u16;
                        let name_idx = biome_names
                            .iter()
                            .position(|s| s == ni)
                            .unwrap_or(0) as u16;
                        bio_pal.push(name_idx);
                        bio_seen.insert(g, pi);
                        pi
                    }
                };
                bentries[(qy << 4) | (qz << 2) | qx] = pi as u8;
            }
        }
    }
    let bio_bits = if bio_pal.len() <= 1 { 0 } else { bits_for(bio_pal.len()) };
    let bio_raw: Vec<u64> = if bio_bits == 0 {
        Vec::new()
    } else {
        pack_nostraddle(&bentries, bio_bits)
    };
    SnapSection {
        sec_y,
        bits,
        names,
        pal,
        raw,
        full: Vec::new(),
        bio_bits,
        bio_names: biome_names.iter().map(|s| s.as_str().into()).collect(),
        bio_pal,
        bio_raw,
        air_state: std::sync::atomic::AtomicU8::new(0),
        cell_flags: std::sync::OnceLock::new(),
    }
}

// ---------------------------------------------------------------------------
// The fill hook: apply the canonical 3x3 turn streams to the fill buffer
// ---------------------------------------------------------------------------

/// The mat3 deco tail of the bridge fill: run the turns of C+-1 in canonical
/// (cx, cz) order and apply every op that lands inside C. Called from
/// ffi::fill for bridge ctxs with an armed BridgeDeco.
///
/// cont-180: the DecoCtx is gone from this path — the turn tables live in
/// BridgeDeco.shared (plain Send+Sync) and the chunk-scoped scratch is a
/// per-turn local, so background prefetch workers share the same code.
pub fn deco_tail(ctx: &mut crate::ffi::Ctx, cx: i32, cz: i32, out: &mut [u16; OUT_LEN]) {
    use crate::features_place::{FLAG_POSTPROC, FLAG_TICK};
    const AUX_TICK_ONLY: u16 = 32;
    let crate::ffi::Ctx { v263, registry, bridge_deco, .. } = ctx;
    let (Some(st), Some(_reg), Some(bd)) =
        (v263.as_mut(), registry.as_ref(), bridge_deco.as_ref())
    else {
        return;
    };
    if !enabled_env() {
        return;
    }
    bd.log_once(bd.shared.registry.len(), bd.shared.state.states.len());
    let min_y = st.g.min_y;
    let height = st.g.height;
    // canonical 3x3 order (cx, cz) ascending — one deterministic point of
    // the vanilla order space
    let mut order: Vec<(i32, i32)> = Vec::with_capacity(9);
    for dz in -1i32..=1 {
        for dx in -1i32..=1 {
            order.push((cx + dx, cz + dz));
        }
    }
    order.sort_unstable();
    for (kx, kz) in order {
        let ops = bd.turn_ops(kx, kz, st, false);
        if std::env::var("CRUS_DECO_OPS_DUMP").as_deref() == Ok("1") {
            let h: u64 = ops
                .iter()
                .map(|o| {
                    (o.x as u64)
                        .wrapping_mul(0x9E3779B97F4A7C15)
                        ^ (o.y as u64).rotate_left(17)
                        ^ (o.z as u64).rotate_left(31)
                        ^ (o.state as u64).rotate_left(7)
                        ^ (o.flags as u64).rotate_left(41)
                })
                .fold(0u64, |a, x| a.wrapping_add(x));
            crate::ffi::log_warn(&format!(
                "[ops-dump] root=({kx},{kz}) n={} h={h:016x}",
                ops.len()
            ));
        }
        // cont-200: cached gate (was a raw env read per apply call) + a
        // per-fill rotated-state cache — the FLAG_ROTATED rewrite did
        // set_prop (String parse + rebuild) + a String-keyed id_map probe
        // PER OP; rotated states repeat within a fill, so a local
        // (state, axis) -> id cache removes the repeat work (parity-neutral:
        // same resolutions, memoized).
        static APPLY_DBG: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
        let dbg = *APPLY_DBG.get_or_init(|| std::env::var("CRUS_DECO_BRIDGE_DEBUG").as_deref() == Ok("1"));
        let mut rot_cache: std::collections::HashMap<(u16, u8), Option<u16>> = Default::default();
        if dbg {
            let deep: Vec<(i32, u16)> = ops
                .iter()
                .filter(|o| o.y <= min_y + 1)
                .map(|o| (o.y, o.state))
                .collect();
            let mut applied = 0;
            for o in ops.iter() {
                let lx = o.x - (cx << 4);
                let lz = o.z - (cz << 4);
                if o.y <= min_y + 1 && lx >= 0 && lx < 16 && lz >= 0 && lz < 16 && o.y >= min_y {
                    applied += 1;
                }
            }
            crate::ffi::log_warn(&format!(
                "[deep-diag] fill({cx},{cz}) root=({kx},{kz}) ops<=y+1: {} applied-in-C: {} states={:?}",
                deep.len(),
                applied,
                &deep[..deep.len().min(6)]
            ));
        }
        let mut dbg_lines: Vec<String> = Vec::new();
        let t_apply = std::time::Instant::now();
        for op in ops.iter() {
            if dbg && dbg_lines.len() < 40 {
                let name = bd
                    .shared
                    .state
                    .states
                    .get(op.state as usize)
                    .cloned()
                    .unwrap_or_else(|| format!("<oob {}>", op.state));
                let is_tree = {
                    let b = name.split('[').next().unwrap_or(&name);
                    b.ends_with("_log") || b.ends_with("_leaves")
                };
                if is_tree {
                    dbg_lines.push(format!(
                        "op@({},{},{}) root=({kx},{kz}) {name} flags={:#x} aux={:#x} y-in={}[{}..{}]",
                        op.x,
                        op.y,
                        op.z,
                        op.flags,
                        op.aux,
                        op.y >= min_y && op.y < min_y + height,
                        min_y,
                        min_y + height
                    ));
                }
            }
            if op.flags & FLAG_POSTPROC != 0 && op.state == 0 {
                continue; // markAboveForPostProcessing marker, not a block write
            }
            if op.flags & FLAG_TICK != 0 && op.aux & AUX_TICK_ONLY != 0 {
                continue; // fluid tick schedule, no write
            }
            let lx = op.x - (cx << 4);
            let lz = op.z - (cz << 4);
            if lx < 0 || lx >= 16 || lz < 0 || lz >= 16 {
                continue; // belongs to another chunk's fill
            }
            if op.y < min_y || op.y >= min_y + height {
                continue;
            }
            // resolve the fill id: table string, with the FLAG_ROTATED axis
            // rewrite (Java applies trySetValue(AXIS) from the flag bits)
            let mut id = bd.deco_id_of.get(op.state as usize).copied();
            if op.flags & crate::features_place::FLAG_ROTATED != 0 {
                let ck = (op.state, ((op.flags >> 2) & 3) as u8);
                id = *rot_cache.entry(ck).or_insert_with(|| {
                    let Some(s) = bd.shared.state.states.get(op.state as usize) else {
                        return None;
                    };
                    let axis = ["x", "y", "z"][ck.1 as usize];
                    let final_s = crate::features_tree::set_prop(s, "axis", axis);
                    bd.id_map.get(&final_s).copied()
                });
            }
            let Some(id) = id else {
                if dbg && dbg_lines.len() < 24 {
                    dbg_lines.push(format!(
                        "op SKIPPED (no id) state={} flags={:#x}",
                        op.state, op.flags
                    ));
                }
                continue;
            };
            let idx = ((op.y - min_y) as usize) * 256 + (lz as usize) * 16 + (lx as usize);
            out[idx] = id;
        }
        if dbg && !dbg_lines.is_empty() {
            crate::ffi::log_warn(&format!(
                "bridge deco ops for fill ({cx},{cz}) root=({kx},{kz}): {} total ops, sample:\n  {}",
                ops.len(),
                dbg_lines.join("\n  ")
            ));
        }
        let apply_us = t_apply.elapsed().as_micros() as u64;
        bd.diag_apply_us
            .fetch_add(apply_us, std::sync::atomic::Ordering::Relaxed);
    }
    bd.diag_fills
        .fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    bd.diag_tick();
    prefetch_next(bd, cx, cz);
}

/// cont-180: the background prefetch. After fill(C) applies, the next fill
/// of a row-major dx-inner scan (the store heal shape) needs the root column
/// (cx+2, cz-1..=cz+1) — 3 turns, each a pure function of its root chunk.
/// A detached worker computes the MISSING ones with its own pooled generator
/// state (serial view provisioning — the worker is itself the parallelism)
/// and puts them into the shared turns cache. A needed turn that is not
/// ready in time simply falls back to the synchronous path — correctness
/// never depends on the prefetch, and the fill bytes are unaffected (same
/// pure computation, same canonical apply).
/// DEFAULT OFF, OPT-IN via CRUS_DECO_PREFETCH=1: measured on a 2-core host
/// the lane REGRESSES the cold heal wall (12x12 window 58.9 -> 87.6 ms/ch) —
/// the CPU is saturated by the fill thread + the window batches themselves,
/// and moving work between threads cannot create cycles. The lane stays for
/// hosts with more cores than the fill rate needs (4-core verdict pending
/// on CI) and as the seam for future turn-level parallelism.
fn prefetch_next(bd: &std::sync::Arc<BridgeDeco>, cx: i32, cz: i32) {
    if std::env::var("CRUS_DECO_PREFETCH").as_deref() != Ok("1") {
        return;
    }
    let roots: Vec<(i32, i32)> = [cz - 1, cz, cz + 1]
        .iter()
        .map(|&kz| (cx + 2, kz))
        .filter(|k| bd.turns.lock().unwrap().get(k).is_none())
        .collect();
    if roots.is_empty() {
        return;
    }
    let bd2 = std::sync::Arc::clone(bd);
    let taken = bd.pool.lock().unwrap().pop();
    // spawn failure drops the closure with the pooled state inside — the
    // pool just rebuilds one state (~46 ms, once) on a later batch; the
    // sync path always covers the next fill's misses.
    let _ = std::thread::Builder::new()
        .name("crussty-deco-prefetch".into())
        .spawn(move || {
            let mut owned = match taken {
                Some(s) => s,
                None => match crate::ffi::build_bridge_state(
                    bd2.pool_seed,
                    bd2.pool_min_y,
                    bd2.pool_height,
                    bd2.pool_sea,
                ) {
                    Some(s) => s,
                    None => return,
                },
            };
            let done = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
                for (kx, kz) in &roots {
                    bd2.turn_ops_serial(*kx, *kz, &mut owned);
                }
                roots.len() as u64
            }))
            .unwrap_or(0);
            bd2.diag_prefetch_done
                .fetch_add(done, std::sync::atomic::Ordering::Relaxed);
            bd2.pool.lock().unwrap().push(owned);
        });
}

// ---------------------------------------------------------------------------
// Tests
// ---------------------------------------------------------------------------

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn flags_cover_base_registry() {
        for n in crate::ffi::BASE_REGISTRY {
            assert!(block_flags(n).is_some(), "flag table missing {n}");
        }
    }

    #[test]
    fn flags_cover_surface_and_deco_states() {
        // a real bridge ctx arms the full registry (surface + deco states)
        let id = crate::ffi::ctx_new_bridge(0xC0FFEE, -64, 384, 63);
        assert!(id > 0, "bridge ctx build");
        let (reg, _terrain_len) = crate::ffi::registry_parts(id);
        assert!(reg.len() > 40, "registry grew past the surface states: {}", reg.len());
        let mut missing: Vec<String> = Vec::new();
        for n in &reg {
            if block_flags(n).is_none() {
                missing.push(n.clone());
            }
        }
        assert!(missing.is_empty(), "flag table missing: {missing:?}");
        crate::ffi::ctx_free(id);
    }

    #[test]
    fn core_tags_resolved() {
        for t in [
            "minecraft:base_stone_overworld",
            "minecraft:dirt",
            "minecraft:logs",
            "minecraft:leaves",
            "minecraft:replaceable",
            "minecraft:features_cannot_replace",
            "minecraft:stone_ore_replaceables",
            "minecraft:deepslate_ore_replaceables",
        ] {
            assert!(tag_members(t).is_some(), "tag table missing {t}");
        }
    }

    #[test]
    fn snap_section_roundtrip() {
        let reg = vec![
            "minecraft:air".to_string(),
            "minecraft:stone".to_string(),
            "minecraft:deepslate".to_string(),
        ];
        let mut terr: Box<[u16; OUT_LEN]> = Box::new([0u16; OUT_LEN]);
        terr[((125 + 64) * 256 + 8 * 16 + 5) as usize] = 2; // deepslate at (5,125,8)
        let grid = vec![0i32; 24 * 64];
        let sec = build_snap_section(
            &terr,
            &grid,
            &reg,
            &["minecraft:plains".to_string()],
            7,
            -64,
        );
        // local decode mirror of features_snap::unpack (SnapRegion.block)
        let dec = |x: i32, y: i32, z: i32| -> (&str, u16) {
            let idx = ((y & 15) as usize) << 8 | ((z & 15) as usize) << 4 | (x & 15) as usize;
            let v = if sec.bits == 0 {
                0usize
            } else {
                let vpl = 64 / sec.bits as usize;
                ((sec.raw[idx / vpl] >> ((idx % vpl) * sec.bits as usize))
                    & ((1u64 << sec.bits) - 1)) as usize
            };
            let (ni, fl) = sec.pal[v];
            (sec.names[ni as usize].as_ref(), fl)
        };
        let (name, fl) = dec(5, 125, 8);
        assert_eq!(name, "minecraft:deepslate", "deepslate cell must roundtrip");
        assert!(fl & F::IS_AIR == 0);
        let (n0, f0) = dec(0, 120, 0);
        assert_eq!(n0, "minecraft:air", "air cell must roundtrip");
        assert!(f0 & F::IS_AIR != 0);
        let (n1, _) = dec(1, 113, 15);
        assert_eq!(n1, "minecraft:air", "air cell (cross-long) must roundtrip");
    }

    #[test]
    fn bridge_deco_fill_gates() {
        // the WG heightmap park/take handoff is a global keyed map — bridge
        // fill tests serialize (see ffi::BRIDGE_FILL_TEST_LOCK)
        let _serial = crate::ffi::BRIDGE_FILL_TEST_LOCK
            .lock()
            .unwrap_or_else(|p| p.into_inner());
        // ON lane: trees land in the window, the fills are byte-deterministic
        // (the campaign baseline seed + the tree-proven savanna window)
        let id = crate::ffi::ctx_new_bridge(3257840388504953787, -64, 384, 63);
        assert!(id > 0);
        let (reg, terrain_len) = crate::ffi::registry_parts(id);
        let log_names: Vec<(usize, &str)> = reg
            .iter()
            .enumerate()
            .filter(|(_, n)| {
                let b = n.split('[').next().unwrap_or(n);
                b.ends_with("_log") && !b.contains("stripped")
            })
            .map(|(i, n)| (i, n.as_str()))
            .collect();
        assert!(!log_names.is_empty(), "registry carries tree logs");
        let mut first: HashMap<(i32, i32), Vec<u8>> = HashMap::new();
        let mut chunks_with_trunk = 0usize;
        for cx in 40..48 {
            for cz in 40..48 {
                let mut buf: Box<[u16; OUT_LEN]> = vec![0u16; OUT_LEN].into_boxed_slice().try_into().unwrap();
                let rc =
                    unsafe { crate::ffi::crussty_chunkgen_fill(id, cx, cz, buf.as_mut_ptr(), OUT_LEN) };
                assert_eq!(rc, 0);
                let bytes: Vec<u8> = buf.iter().map(|v| *v as u8).collect();
                first.insert((cx, cz), bytes.clone());
                let trunk = buf
                    .iter()
                    .filter(|v| log_names.iter().any(|(i, _)| *i == **v as usize))
                    .count();
                if trunk >= 3 {
                    chunks_with_trunk += 1;
                }
            }
        }
        assert!(
            chunks_with_trunk >= 6,
            "expected trees in the 8x8 savanna window, got {chunks_with_trunk} chunks with trunks"
        );
        // determinism: the same fills reproduce byte-identical buffers
        for cx in 40..44 {
            for cz in 40..44 {
                let mut buf: Box<[u16; OUT_LEN]> = vec![0u16; OUT_LEN].into_boxed_slice().try_into().unwrap();
                let rc =
                    unsafe { crate::ffi::crussty_chunkgen_fill(id, cx, cz, buf.as_mut_ptr(), OUT_LEN) };
                assert_eq!(rc, 0);
                let bytes: Vec<u8> = buf.iter().map(|v| *v as u8).collect();
                if bytes != first[&(cx, cz)] {
                    let reg = crate::ffi::registry_parts(id).0;
                    let mut shown = 0;
                    let mut diffs = 0;
                    for (i, (a, b)) in bytes.iter().zip(first[&(cx, cz)].iter()).enumerate() {
                        if a != b {
                            diffs += 1;
                            if shown >= 12 {
                                continue;
                            }
                            shown += 1;
                            let y = (i / 256 / 2) as i32;
                            let rem = (i / 2) % 256;
                            let (z, x) = ((rem / 16) as i32, (rem % 16) as i32);
                            let na = reg.get(*a as usize).map(|s| s.as_str()).unwrap_or("?");
                            let nb = reg.get(*b as usize).map(|s| s.as_str()).unwrap_or("?");
                            crate::ffi::log_warn(&format!(
                                "[det-diag] fill({cx},{cz}) diff at world ({},{},{}) u16[{}]: pass1={a} ({na}) pass2={b} ({nb})",
                                cx * 16 + x,
                                -64 + y,
                                cz * 16 + z,
                                i / 2
                            ));
                        }
                    }
                    let mut by_y: Vec<(i32, usize)> = Vec::new();
                    for (i, (a, b)) in bytes.iter().zip(first[&(cx, cz)].iter()).enumerate() {
                        if a != b {
                            let y = (i / 256 / 2) as i32 - 64;
                            match by_y.iter_mut().find(|(yy, _)| *yy == y) {
                                Some(e) => e.1 += 1,
                                None => by_y.push((y, 1)),
                            }
                        }
                    }
                    by_y.sort();
                    crate::ffi::log_warn(&format!(
                        "[det-hist] fill({cx},{cz}) diffs by y: {:?}",
                        &by_y[..by_y.len().min(28)]
                    ));
                    for probe in ["minecraft:bedrock", "minecraft:grass_block", "minecraft:lava", "minecraft:water", "minecraft:copper_ore", "minecraft:oak_log", "minecraft:air"] {
                        let id = reg.iter().position(|n| n == probe);
                        if let Some(id) = id {
                            let c1 = bytes.chunks(2).filter(|c| c[0] as usize == id && c[1] == 0).count();
                            let c2 = first[&(cx, cz)].chunks(2).filter(|c| c[0] as usize == id && c[1] == 0).count();
                            crate::ffi::log_warn(&format!(
                                "[det-id] {probe}: pass1={c1} pass2={c2}"
                            ));
                        }
                    }
                    panic!(
                        "fill({cx},{cz}) nondeterministic: {diffs} differing u16 (hist above)"
                    );
                }
                assert_eq!(bytes, first[&(cx, cz)], "fill({cx},{cz}) nondeterministic");
            }
        }
        crate::ffi::ctx_free(id);

        // OFF lane (kill-switch): one chunk writes NO deco id
        std::env::set_var("CRUS_DECO_BRIDGE", "0");
        let id = crate::ffi::ctx_new_bridge(3257840388504953787, -64, 384, 63);
        assert!(id > 0);
        let (reg, terrain_len) = crate::ffi::registry_parts(id);
        let deco_ids: Vec<usize> = (terrain_len..reg.len()).collect();
        let mut buf: Box<[u16; OUT_LEN]> = vec![0u16; OUT_LEN].into_boxed_slice().try_into().unwrap();
        let rc = unsafe { crate::ffi::crussty_chunkgen_fill(id, 40, 40, buf.as_mut_ptr(), OUT_LEN) };
        assert_eq!(rc, 0);
        assert!(
            !buf.iter().any(|v| deco_ids.contains(&(*v as usize))),
            "kill-switch lane still wrote deco ids"
        );
        std::env::remove_var("CRUS_DECO_BRIDGE");
        crate::ffi::ctx_free(id);
    }
}
