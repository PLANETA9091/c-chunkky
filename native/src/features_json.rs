//! Features JSON decode (stage F1): placed_feature / configured_feature -> native structs.
//! Strict vanilla-loader semantics: unknown types -> Unsupported (element skipped by the
//! server's registry loader too — parity by construction). Coverage stats in tests.

use crate::features_deco::*;
use crate::features_placement::{Anchor, FloatProv, HeightProvider as HP, IntProvider as IP, Modifier as PM};
use crate::json::{self, Json};
use std::collections::HashMap;
use std::collections::HashSet;
use std::sync::OnceLock;

// ---------------------------------------------------------------------------
// Config model
// ---------------------------------------------------------------------------

/// RuleTest (structure templatesystem) as used by ore targets.
#[derive(Clone, Debug)]
pub enum RuleTest {
    True,
    BlockMatch(String),
    TagMatch(String),
    /// RandomBlockMatchTest: state.is(block) && nextFloat() < probability
    RandomBlock { block: String, probability: f32 },
    /// 26.3 HeightMatchTest: min_inclusive <= y <= max_inclusive (no RNG)
    HeightMatch { lo: i32, hi: i32 },
    /// 26.3 NotRuleTest
    Not(Box<RuleTest>),
    /// 26.3 AnyOfRuleTest: short-circuit on first true
    AnyOf(Vec<RuleTest>),
    /// 26.3 AllOfRuleTest: short-circuit on first false
    AllOf(Vec<RuleTest>),
}

#[derive(Clone, Debug)]
pub enum StateSrc {
    Simple(String),
    Weighted(Vec<(u32, String)>),
    /// RuleBasedBlockStateProvider: first matching rule wins, else fallback.
    /// Rules are (if_true predicate, then provider); getState draws RNG only
    /// through the picked provider (weighted/rotated/noise leaves).
    RuleBased {
        fallback: Box<StateSrc>,
        rules: Vec<(BlockPredicate, StateSrc)>,
    },
    /// RandomizedIntStateProvider: source provider, then property=<values
    /// provider> set on the sampled state (cave_vines age 23..25).
    RandomizedInt {
        source: Box<StateSrc>,
        property: String,
        values: &'static IP,
    },
    Unsupported(&'static str),
}

/// "ns:block[a=1,b=2]" -> set/replace one property value (keeps the
/// canonical property order; appends when absent).
pub fn state_set_prop(state: &str, prop: &str, val: &str) -> String {
    let Some(open) = state.find('[') else {
        return format!("{state}[{prop}={val}]");
    };
    let name = &state[..open];
    let body = &state[open + 1..state.len() - 1];
    for kv in body.split(',') {
        if let Some(eq) = kv.split_once('=') {
            if eq.0 == prop {
                return format!("{name}[{}]", body.replacen(kv, &format!("{prop}={val}"), 1));
            }
        }
    }
    format!("{name}[{body},{prop}={val}]")
}

#[derive(Clone, Debug)]
pub enum FeatureCfg {
    NoOp,
    SimpleBlock {
        place: StateSrc,
        ticks: bool,
    },
    ReplaceBlock {
        targets: Vec<(BlockPredicate, StateSrc)>,
    },
    /// minecraft:ore — BulkSectionAccess writes (raw, no heightmap updates)
    Ore {
        discard: f32,
        size: i32,
        targets: Vec<(RuleTest, String)>,
    },
    /// minecraft:scattered_ore — region setBlock flags=2
    ScatteredOre {
        discard: f32,
        size: i32,
        targets: Vec<(RuleTest, String)>,
    },
    RandomSelector {
        entries: Vec<(f32, String)>,
        default: String,
    },
    SimpleRandomSelector {
        entries: Vec<String>,
    },
    // 26.3 rename: WeightedRandomSelectorFeature (WeightedList<PlacedFeature>);
    // terralith seagrass family rides it. One nextInt(totalWeight) draw, then
    // the accumulated-weight lookup (Flat/Compact selector semantics agree).
    WeightedRandomSelector {
        entries: Vec<(u32, String)>,
    },
    RandomBoolSelector {
        chance: f32,
        if_true: String,
        if_false: String,
    },
    /// minecraft:random_patch — 2 draws per axis per try (X, Y, Z), inner
    /// placed feature placed with the SAME rng stream (no reseed, vanilla).
    /// `inner` = synthetic registry id registered at decode time.
    RandomPatch {
        tries: i32,
        xz_spread: i32,
        y_spread: i32,
        inner: String,
    },
    /// minecraft:disk — radius IntProvider sampled ONCE; x-outer/z-inner
    /// column scan with dx²+dz²<=r² mask; per-column top-down target test;
    /// RuleBased provider per placed block; markAboveForPostProcessing on
    /// the first hit of each consecutive run.
    Disk {
        provider: StateSrc,
        target: BlockPredicate,
        radius: IP,
        half_height: i32,
    },
    /// minecraft:tree (stage F5) — full trunk/foliage/root/decorator engine
    Tree(TreeCfg),
    /// minecraft:fallen_tree (26.3 new type) — stump + horizontal log with
    /// ground-gap tolerance; decorators over {stump} and the log set.
    FallenTree {
        trunk: StateSrc,
        log_length: IP,
        stump_decos: Vec<TreeDeco>,
        log_decos: Vec<TreeDeco>,
    },
    /// minecraft:speleothem (26.3: the 1.21.8 pointed_dripstone feature was
    /// renamed/generalized). Stalactite/stalagmite column + base patch.
    Speleothem {
        base_block: String,
        pointed_block: String,
        /// replaceable_blocks holder-set tag (WITHOUT the '#')
        replaceable_tag: String,
        chance_taller: f32,
        chance_dir_spread: f32,
        chance_r2: f32,
        chance_r3: f32,
    },
    /// minecraft:large_dripstone — big column with wind offset + shrink-on-
    /// embed base search.
    LargeDripstone {
        replaceable_tag: String,
        search_range: i32,
        column_radius: IP,
        height_scale: FloatProv,
        max_radius_ratio: f32,
        stalactite_bluntness: FloatProv,
        stalagmite_bluntness: FloatProv,
        wind_speed: FloatProv,
        min_radius_for_wind: i32,
        min_bluntness_for_wind: f32,
    },
    /// minecraft:speleothem_cluster (26.3 renamed dripstone_cluster).
    SpeleothemCluster {
        base_block: String,
        pointed_block: String,
        replaceable_tag: String,
        search_range: i32,
        height: IP,
        radius: IP,
        max_diff: i32,
        height_deviation: i32,
        layer_thickness: IP,
        density: FloatProv,
        wetness: FloatProv,
        chance_at_max: f32,
        max_edge: i32,
        max_center_bias: i32,
    },
    /// minecraft:vegetation_patch / waterlogged_vegetation_patch
    VegetationPatch(VegetationPatchCfg),
    // --- batch-1 simple types (dptt delegate killers) --------------------
    /// ReplaceBlobsFeature: radius sampled x3 (xr,yr,zr), target scan from
    /// the clamped origin downward, withinManhattan iterate + replace.
    NetherrackReplaceBlobs {
        radius: IP,
        state: String,
        target_block: String,
    },
    Seagrass {
        probability: f32,
    },
    Spring {
        valid_blocks: Vec<String>,
        requires_block_below: bool,
        rock_count: i32,
        hole_count: i32,
        state: String,
    },
    BlockPile {
        state_provider: StateSrc,
    },
    Kelp,
    MonsterRoom,
    /// deleg-ports-3: minecraft:lake (LakeFeature, 26.3). 16x16x8 ellipsoid
    /// fluid body + barrier shell around the owning-chunk origin. Native only
    /// for LAVA fluids — the water branch adds the biome shouldFreeze ice cap
    /// which has no native accessor (stays on the delegate lane there).
    Lake {
        /// resolved fluid state string ("minecraft:lava[level=0]")
        fluid: String,
        /// resolved barrier state string ("minecraft:stone")
        barrier: String,
        /// vanilla configs use `minecraft:true` — decode-gated (Unsupported
        /// otherwise; the predicate is level/state free in that case)
        can_place: BlockPredicate,
        can_replace_air_or_fluid: BlockPredicate,
        can_replace_barrier: BlockPredicate,
    },
    /// minecraft:freeze_top_layer (26.3 class SnowAndFreezeFeature) — 16x16
    /// column pass over the owning chunk: ice-on-water + snow-on-top with the
    /// grass_block/mycelium snowy=true rewrite. NO RNG.
    FreezeTopLayer,
    /// deleg-ports-3: minecraft:geode (GeodeFeature, 26.3) — amethyst geode.
    /// Blocks-only; the shell noise rides NormalNoise.createParity(-4, 1.0)
    /// seeded from the WORLD seed (features_place::world_seed_static, fed by
    /// the decoDecoSeed crossing).
    Geode {
        filling: StateSrc,
        inner_layer: StateSrc,
        alternate_inner_layer: StateSrc,
        middle_layer: StateSrc,
        outer_layer: StateSrc,
        /// the 4 bud/cluster default states (decode-gated to the amethyst set)
        inner_placements: Vec<String>,
        /// "state.is(set)" compiled to a MatchingTag/MatchingBlocks predicate
        cannot_replace: BlockPredicate,
        invalid_blocks: BlockPredicate,
        use_potential_placements_chance: f64,
        use_alternate_layer0_chance: f64,
        placements_require_layer0_alternate: bool,
        outer_wall_distance: IP,
        distribution_points: IP,
        point_offset: IP,
        min_gen_offset: i32,
        max_gen_offset: i32,
        noise_multiplier: f64,
        invalid_blocks_threshold: i32,
        crack_generate_chance: f64,
        crack_base_size: f64,
        crack_point_offset: i32,
        layer_filling: f64,
        layer_inner: f64,
        layer_middle: f64,
        layer_outer: f64,
    },
    UnderwaterMagma {
        floor_search_range: i32,
        placement_radius: i32,
        prob: f32,
    },
    // --- batch-2 (dptt census round 2) ---------------------------------
    /// minecraft:flower == RandomPatchFeature (registered twice in vanilla;
    /// identical class + codec). Decoded as RandomPatch by the alias arm.
    /// minecraft:vines — single vine attach (no RNG); face = first sturdy
    /// neighbor in Direction.values() order minus DOWN.
    Vines,
    /// minecraft:block_column — layered column from origin along direction.
    BlockColumn {
        /// vanilla Direction ordinal (0=down 1=up 2=north 3=south 4=west 5=east)
        direction: u8,
        layers: Vec<(IP, StateSrc)>,
        prioritize_tip: bool,
        allowed: BlockPredicate,
    },
    /// minecraft:root_system — climb the column, place the tree placed-feature,
    /// rooted-dirt disks + hanging roots.
    RootSystem {
        tree_feature: String,
        allowed_tree_position: BlockPredicate,
        required_vertical_space_for_tree: i32,
        allowed_vertical_water_for_tree: i32,
        root_column_max_height: i32,
        root_radius: i32,
        root_placement_attempts: i32,
        root_replaceable_tag: String,
        root_state: &'static StateSrc,
        hanging_root_radius: i32,
        hanging_root_placement_attempts: i32,
        hanging_roots_vertical_span: i32,
        hanging_root_state: &'static StateSrc,
    },
    /// minecraft:multiface_growth (glow lichen family) — validDirections =
    /// [UP if ceiling, DOWN if floor, N,S,W,E if wall]; can_be_placed_on is
    /// a plain block holder-set (tag sets stay Unsupported — delegate-safe).
    MultifaceGrowth {
        block: String,
        search_range: i32,
        can_floor: bool,
        can_ceiling: bool,
        can_wall: bool,
        chance: f32,
        can_place_on: Vec<String>,
    },
    Unsupported(&'static str),
}

#[derive(Clone, Debug)]
pub struct PlacedDef {
    pub feature: String,
    pub placement: Vec<Mod>,
}

// ---------------------------------------------------------------------------
// Tree + vegetation-patch configs (stage F5)
// ---------------------------------------------------------------------------

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TrunkTy {
    Straight,
    Forking,
    Bending,
    Fancy,
    Giant,
    MegaJungle,
    DarkOak,
    UpwardsBranching,
    Cherry,
}

#[derive(Clone, Debug)]
pub struct TrunkCfg {
    pub ty: TrunkTy,
    pub base: i32,
    pub h_rand_a: i32,
    pub h_rand_b: i32,
    /// bending: min_height_for_leaves (default 1) + bend_length
    pub bend_min_leaves: i32,
    pub bend_length: IP,
    /// upwards_branching
    pub ub_extra_branch_steps: IP,
    pub ub_place_branch_prob: f32,
    pub ub_extra_branch_length: IP,
    pub ub_can_grow_through: GrowSet,
    /// cherry
    pub ch_branch_count: IP,
    pub ch_branch_hor_len: IP,
    pub ch_branch_start_off: IP,
    pub ch_branch_end_off: IP,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum FoliageTy {
    Blob,
    Fancy,
    Bush,
    Spruce,
    Pine,
    MegaPine,
    Acacia,
    MegaJungle,
    DarkOak,
    RandomSpread,
    Cherry,
}

#[derive(Clone, Debug)]
pub struct FoliageCfg {
    pub ty: FoliageTy,
    pub radius: IP,
    pub offset: IP,
    /// blob/fancy/bush/megajungle: fixed int "height"
    pub fixed_height: i32,
    /// spruce: trunk_height; pine: height; megapine: crown_height;
    /// random_spread: foliage_height; cherry: height
    pub prov_height: IP,
    pub leaf_attempts: i32,
    /// cherry floats
    pub wide_bottom_hole: f32,
    pub corner_hole: f32,
    pub hanging_leaves: f32,
    pub hanging_ext: f32,
}

/// TwoLayers / ThreeLayers feature size + optional min_clipped_height.
#[derive(Clone, Copy, Debug)]
pub enum MinSize {
    TwoLayers { limit: i32, lower: i32, upper: i32 },
    ThreeLayers { limit: i32, lower: i32, middle: i32, upper: i32, upper_limit: i32 },
}

#[derive(Clone, Debug)]
pub enum GrowSet {
    Tag(String),
    Blocks(Vec<String>),
}

#[derive(Clone, Debug)]
pub struct RootCfg {
    pub trunk_offset_y: IP,
    pub root_provider: StateSrc,
    pub above_root: Option<(StateSrc, f32)>,
    pub max_root_width: i32,
    pub max_root_length: i32,
    pub random_skew_chance: f32,
    pub can_grow_through: GrowSet,
    pub muddy_roots_in: GrowSet,
    pub muddy_roots_provider: StateSrc,
}

#[derive(Clone, Debug)]
pub enum TreeDeco {
    LeaveVine(f32),
    TrunkVine,
    Beehive(f32),
    Cocoa(f32),
    AlterGround(StateSrc),
    AttachedToLogs { probability: f32, provider: StateSrc, dirs: Vec<u8> },
    AttachedToLeaves {
        probability: f32,
        excl_xz: i32,
        excl_y: i32,
        provider: StateSrc,
        req_empty: i32,
        dirs: Vec<u8>,
    },
    PlaceOnGround { tries: i32, radius: i32, height: i32, provider: StateSrc },
    PaleMoss { leaves: f32, trunk: f32, ground: f32 },
    CreakingHeart(f32),
}

#[derive(Clone, Debug)]
pub struct TreeCfg {
    pub trunk_provider: StateSrc,
    pub trunk_placer: TrunkCfg,
    pub foliage_provider: StateSrc,
    pub foliage_placer: FoliageCfg,
    pub root_placer: Option<RootCfg>,
    pub dirt_provider: StateSrc,
    pub minimum_size: MinSize,
    pub min_clipped: Option<i32>,
    pub decorators: Vec<TreeDeco>,
    pub ignore_vines: bool,
    pub force_dirt: bool,
}

#[derive(Clone, Debug)]
pub struct VegetationPatchCfg {
    /// replaceable block tag (without the '#')
    pub replaceable: String,
    pub ground_state: StateSrc,
    /// inner PLACED feature ref (name resolved in the registry)
    pub vegetation_feature: String,
    /// true = ceiling (dir UP), false = floor (dir DOWN)
    pub ceiling: bool,
    pub depth: IP,
    pub extra_bottom_chance: f32,
    pub vertical_range: i32,
    pub vegetation_chance: f32,
    pub xz_radius: IP,
    pub extra_edge_chance: f32,
    /// waterlogged_vegetation_patch variant
    pub waterlogged: bool,
}

// batch-1 simple configured-feature types (dptt delegate killers)
pub struct FeatureRegistry {
    pub placed: HashMap<String, PlacedDef>,
    pub configured: HashMap<String, FeatureCfg>,
    pub unsupported_placed: usize,
    pub unsupported_configured: usize,
    pub total_placed: usize,
    pub total_configured: usize,
}

// ---------------------------------------------------------------------------
// Decoders
// ---------------------------------------------------------------------------

fn decode_int_provider(j: &Json) -> Option<IP> {
    if let Some(v) = j.as_i64() {
        return Some(IP::Constant(v as i32));
    }
    let obj = j.get("type")?.as_str()?;
    match obj {
        "minecraft:constant" => j.get("value").and_then(|v| v.as_i64()).map(|v| IP::Constant(v as i32)),
        "minecraft:uniform" => {
            let lo = j.get("min_inclusive").and_then(|v| v.as_i64())?;
            let hi = j.get("max_inclusive").and_then(|v| v.as_i64())?;
            Some(IP::Uniform { lo: lo as i32, hi: hi as i32 })
        }
        "minecraft:weighted_list" => {
            // vanilla WeightedListInt: nextInt(totalWeight) + linear walk, the
            // entry "data" is ITSELF an IntProvider (uniform object, int, ...)
            let dist = j.get("distribution")?.as_arr()?;
            let mut entries: Vec<(&'static IP, u32)> = Vec::new();
            for e in dist {
                let d = decode_int_provider(e.get("data")?)?;
                let w = e.get("weight").and_then(|v| v.as_i64())?;
                if w <= 0 {
                    return None;
                }
                entries.push((Box::leak(Box::new(d)), w as u32));
            }
            if entries.is_empty() {
                return None;
            }
            Some(IP::WeightedList { entries: entries.leak() })
        }
        "minecraft:biased_to_bottom" => {
            // BiasedToBottomInt: min + nextInt(nextInt(range+1) + 1) (nested)
            let lo = j.get("min_inclusive").and_then(|v| v.as_i64())?;
            let hi = j.get("max_inclusive").and_then(|v| v.as_i64())?;
            Some(IP::BiasedToBottom { lo: lo as i32, hi: hi as i32 })
        }
        "minecraft:clamped" => {
            // vanilla ClampedInt: inner sample then clamp (ALWAYS draws through
            // the inner provider, even when the value is already in range);
            // 26.3 renamed the inner field value -> source; bounds written
            // min/max in the legacy loader and min_inclusive/max_inclusive in
            // the 26.3 vanilla data — accept both
            let inner = decode_int_provider(j.get("value").or_else(|| j.get("source"))?)?;
            let lo = j
                .get("min_inclusive")
                .or_else(|| j.get("min"))
                .and_then(|v| v.as_i64())? as i32;
            let hi = j
                .get("max_inclusive")
                .or_else(|| j.get("max"))
                .and_then(|v| v.as_i64())? as i32;
            Some(IP::Clamped { inner: Box::leak(Box::new(inner)), lo, hi })
        }
        "minecraft:clamped_normal" => {
            // ClampedNormalInt: (int) clamp(mean + deviation * nextGaussian)
            let mean = j.get("mean").and_then(|v| v.as_f64())? as f32;
            let dev = j.get("deviation").and_then(|v| v.as_f64())? as f32;
            let lo = j.get("min_inclusive").and_then(|v| v.as_i64())? as i32;
            let hi = j.get("max_inclusive").and_then(|v| v.as_i64())? as i32;
            Some(IP::ClampedNormal { mean, deviation: dev, lo, hi })
        }
        // 26.3 TrapezoidInt — the ONLY int provider on min/max field names
        "minecraft:trapezoid" => {
            let lo = j.get("min").and_then(|v| v.as_i64())? as i32;
            let hi = j.get("max").and_then(|v| v.as_i64())? as i32;
            let plateau = j.get("plateau").and_then(|v| v.as_i64()).unwrap_or(0) as i32;
            Some(IP::Trapezoid { lo, hi, plateau })
        }
        "minecraft:very_biased_to_bottom" => {
            let lo = j.get("min_inclusive").and_then(|v| v.as_i64())? as i32;
            let hi = j.get("max_inclusive").and_then(|v| v.as_i64())? as i32;
            Some(IP::VeryBiasedToBottom { lo, hi })
        }
        _ => None,
    }
}

fn decode_height(j: &Json) -> Option<HP> {
    if let Some(a) = j.get("absolute").and_then(|v| v.as_i64()) {
        return Some(HP::Abs(a as i32));
    }
    if let Some(a) = j.get("above_bottom").and_then(|v| v.as_i64()) {
        return Some(HP::AboveBottom(a as i32));
    }
    if let Some(a) = j.get("below_top").and_then(|v| v.as_i64()) {
        return Some(HP::BelowTop(a as i32));
    }
    if let Some(a) = j.get("relative_to_sea_level").and_then(|v| v.as_i64()) {
        return Some(HP::SeaLevel(a as i32));
    }
    let t = j.get("type")?.as_str()?;
    match t {
        "minecraft:uniform" => {
            let lo = decode_anchor_val(j.get("min_inclusive")?)?;
            let hi = decode_anchor_val(j.get("max_inclusive")?)?;
            Some(HP::Uniform { lo, hi })
        }
        "minecraft:trapezoid" => {
            let lo = decode_anchor_val(j.get("min_inclusive")?)?;
            let hi = decode_anchor_val(j.get("max_inclusive")?)?;
            // vanilla default plateau = 0 (triangle)
            let plateau = j.get("plateau").and_then(|v| v.as_i64()).unwrap_or(0) as i32;
            Some(HP::Trapezoid { lo, hi, plateau })
        }
        // 26.3 ConstantHeight explicit form: {"type":"constant","value":<anchor>}
        "minecraft:constant" => decode_height(j.get("value")?),
        // 26.3 BiasedToBottomHeight / VeryBiasedToBottomHeight (inner >= 1, default 1)
        ty @ ("minecraft:biased_to_bottom" | "minecraft:very_biased_to_bottom") => {
            let lo = decode_anchor_val(j.get("min_inclusive")?)?;
            let hi = decode_anchor_val(j.get("max_inclusive")?)?;
            let inner = j.get("inner").and_then(|v| v.as_i64()).unwrap_or(1) as i32;
            if ty == "minecraft:biased_to_bottom" {
                Some(HP::BiasedToBottom { lo, hi, inner })
            } else {
                Some(HP::VeryBiasedToBottom { lo, hi, inner })
            }
        }
        // 26.3 WeightedListHeight: entries {data: <HeightProvider or anchor>, weight}
        "minecraft:weighted_list" => {
            let dist = j.get("distribution")?.as_arr()?;
            let mut entries: Vec<(&'static HP, u32)> = Vec::new();
            for e in dist {
                let d = decode_height(e.get("data")?)?;
                let w = e.get("weight").and_then(|v| v.as_i64())?;
                if w <= 0 {
                    return None;
                }
                entries.push((Box::leak(Box::new(d)), w as u32));
            }
            if entries.is_empty() {
                return None;
            }
            Some(HP::WeightedList { entries: entries.leak() })
        }
        _ => None,
    }
}

fn decode_anchor(j: &Json) -> Option<HP> {
    // anchor is itself a height-provider-shaped object or int
    if let Some(v) = j.as_i64() {
        return Some(HP::Abs(v as i32));
    }
    decode_height(j)
}

/// anchor object/int -> typed Anchor (26.3: bounds keep above_bottom/below_top/
/// relative_to_sea_level semantics; resolving happens at sample time)
fn decode_anchor_val(j: &Json) -> Option<Anchor> {
    if let Some(v) = j.as_i64() {
        return Some(Anchor::Abs(v as i32));
    }
    if let Some(v) = j.get("absolute").and_then(|v| v.as_i64()) {
        return Some(Anchor::Abs(v as i32));
    }
    if let Some(v) = j.get("above_bottom").and_then(|v| v.as_i64()) {
        return Some(Anchor::AboveBottom(v as i32));
    }
    if let Some(v) = j.get("below_top").and_then(|v| v.as_i64()) {
        return Some(Anchor::BelowTop(v as i32));
    }
    if let Some(v) = j.get("relative_to_sea_level").and_then(|v| v.as_i64()) {
        return Some(Anchor::SeaLevel(v as i32));
    }
    None
}

/// Provider-registry names (vanilla 26.3 + pack block_state_provider assets).
/// A bare string state-provider reference matching one of these is a NAMED
/// provider, not a block shorthand — see decode_state_provider.
pub static PROVIDER_ALIAS_NAMES: OnceLock<HashSet<String>> = OnceLock::new();
pub static PACK_PROVIDER_NAMES: OnceLock<HashSet<String>> = OnceLock::new();

const VANILLA_PROVIDER_ALIASES: &[&str] = &[
    "minecraft:cave_vines_body",
    "minecraft:cave_vines_head",
    "minecraft:flower_flower_forest",
    "minecraft:flower_meadow",
    "minecraft:flower_plain",
    "minecraft:mangrove_propagule",
    "minecraft:podzol_beneath_tree",
    "minecraft:soil_beneath_tree",
];

fn provider_aliases() -> &'static HashSet<String> {
    PROVIDER_ALIAS_NAMES.get_or_init(|| {
        VANILLA_PROVIDER_ALIASES.iter().map(|s| s.to_string()).collect()
    })
}

/// cont-196: named-provider body resolution. The pack provider JSONs are
/// seeded by features_master (PROVIDER_BODIES) next to PACK_PROVIDER_NAMES;
/// the vanilla 26.3 provider entries resolve through the embedded manifest.
/// Returns the provider definition text for a bare-string reference.
pub static PROVIDER_BODIES: OnceLock<HashMap<String, String>> = OnceLock::new();

pub fn provider_ref_json(s: &str) -> Option<String> {
    if let Some(map) = PROVIDER_BODIES.get() {
        if let Some(body) = map.get(s) {
            return Some(body.clone());
        }
    }
    // embedded-manifest fallback (vanilla provider entries)
    let (ns, name) = s.split_once(':')?;
    if name.contains('/') || ns.is_empty() {
        return None;
    }
    let path = format!("{ns}/worldgen/block_state_provider/{name}.json");
    crate::asset(&path).and_then(|b| String::from_utf8(b.to_vec()).ok())
}

/// cont-199 modes:
///   0/unset = OFF (blanket Java fallback, bit-exact by construction)
///   1       = full resolve — vanilla aliases AND pack providers go native
///             (previously-skipped terralith content gets placed; region_diff
///             FAIL vs skip-world, parked pending judge-CI)
///   2       = VANILLA-ONLY whitelist — provider_ref_json resolves only for
///             names NOT in PACK_PROVIDER_NAMES (the vanilla
///             block_state_provider registry entries: cave_vines_body/head,
///             flower_*, soil/wood beneath tree). The pack provider refs stay
///             Unsupported -> those features keep the exact PR=0 canon output
///             (skip/delegate), while cave_vines leaves the Java delegate for
///             its native port (cont-198 region_diff verdict: cave_vines/
///             patch_grass ports = parity-exact, 0 deleg diffs). Output
///             identical to canon by construction; lane time drops.
fn prov_resolve_mode() -> u8 {
    static ON: std::sync::OnceLock<u8> = std::sync::OnceLock::new();
    *ON.get_or_init(|| match std::env::var("CRUS_PROV_RESOLVE").ok().as_deref() {
        Some("0") => 0u8,
        Some("1") => 1u8,
        Some("2") => 2u8,
        // cont-203: mode 2 (the cave_vines body/head whitelist) is the
        // DEFAULT — the cont-198 region_diff verdict proved the cave_vines
        // native port parity-exact vs its java delegate (0 deleg diffs), and
        // the deleg hop costs ~0.9s lane/window (76 runs x ~11.7ms). The
        // blanket fallback (old default 0) stays reachable via =0.
        _ => 2u8,
    })
}

fn prov_resolve_enabled() -> bool {
    prov_resolve_mode() != 0
}

fn decode_state_provider(j: &Json) -> Option<StateSrc> {
    // RuleBasedBlockStateProvider wrapper: {"fallback": provider, "rules":
    // [{"if_true": predicate, "then": provider}]} (no "type" key). Only used
    // by disk features today; a wrapper with empty rules == its fallback.
    if j.get("fallback").is_some() || j.get("rules").is_some() {
        let fb = decode_state_provider(j.get("fallback")?)?;
        let mut rules = Vec::new();
        if let Some(arr) = j.get("rules").and_then(|v| v.as_arr()) {
            for e in arr {
                let pred = decode_predicate(e.get("if_true")?)?;
                let then = decode_state_provider(e.get("then")?)?;
                rules.push((pred, then));
            }
        }
        return Some(StateSrc::RuleBased { fallback: Box::new(fb), rules });
    }
    // 26.3 flat block-state shorthand (BlockState codec, no provider wrapper):
    // {"id": "ns:block", "properties": {...}} or a bare "ns:block" string.
    // 26.3 ALSO introduced a NAMED provider registry (vanilla
    // data/minecraft/worldgen/block_state_provider/*.json + pack dirs): a
    // bare string may reference a named PROVIDER (flower_plain,
    // soil_beneath_tree, terralith:fungal_cave_patch, ...) instead of a
    // block. Treating those as block ids made the native emit bogus ops that
    // the Java deco lane dropped ("state parse failed 'minecraft:flower_plain'"
    // x472/window) — a silent parity break. Known provider-registry names
    // route the whole feature to the Java deco fallback (bit-exact by
    // construction); the pack side is seeded by features_master from the
    // scanned worldgen/block_state_provider/ assets.
    if j.as_str().is_some() && j.get("id").is_none() {
        if let Some(s) = j.as_str() {
            // cont-196: resolve NAMED provider references natively — the
            // provider definition (weighted list of states for cave_vines_body/
            // head, flower_*, the pack soil/fungal patches) decodes through the
            // same typed arms below and unblocks the feature. Unresolvable
            // refs keep the Java deco fallback (bit-exact by construction).
            // Kill-switch CRUS_PROV_RESOLVE=0 restores the blanket fallback.
            // cont-199 mode 2 = deleg-port whitelist: ONLY the cave_vines
            // body/head provider entries resolve (the cont-198 region_diff
            // verdict: the cave_vines native port = parity-exact vs its Java
            // delegate, 0 deleg diffs). Every other named provider keeps the
            // exact PR=0 canon behavior (Unsupported -> skip/delegate), so the
            // world output is identical to canon by construction while the
            // cave_vines delegate hop (76 runs/window x ~9.8ms lane each)
            // moves into the native batch.
            if prov_resolve_mode() == 2 {
                if s == "minecraft:cave_vines_body" || s == "minecraft:cave_vines_head" {
                    if let Some(body) = provider_ref_json(s) {
                        if let Some(parsed) =
                            crate::json::parse(&body).ok().as_ref().and_then(decode_state_provider)
                        {
                            if !matches!(parsed, StateSrc::Unsupported(_)) {
                                return Some(parsed);
                            }
                        }
                    }
                }
            } else if prov_resolve_enabled() {
                if let Some(body) = provider_ref_json(s) {
                    if let Some(parsed) =
                        crate::json::parse(&body).ok().as_ref().and_then(decode_state_provider)
                    {
                        if !matches!(parsed, StateSrc::Unsupported(_)) {
                            return Some(parsed);
                        }
                    }
                }
            }
            if provider_aliases().contains(s) {
                return Some(StateSrc::Unsupported("state_provider"));
            }
            if let Some(pk) = PACK_PROVIDER_NAMES.get() {
                if pk.contains(s) {
                    return Some(StateSrc::Unsupported("state_provider"));
                }
            }
        }
    }
    if j.get("id").and_then(|v| v.as_str()).is_some() || j.as_str().is_some() {
        return Some(StateSrc::Simple(state_string(j)?));
    }
    let t = j.get("type")?.as_str()?;
    match t {
        "minecraft:simple_state_provider" => {
            let s = j.get("state")?;
            Some(StateSrc::Simple(state_string(s)?))
        }
        // 26.3 renamed weighted_state_provider -> weighted (same entries shape)
        "minecraft:weighted_state_provider" | "minecraft:weighted_list_state_provider" | "minecraft:weighted" => {
            // WeightedStateProvider codec field = "entries" (1.21.8)
            let arr = j
                .get("entries")
                .or_else(|| j.get("distribution"))?
                .as_arr()?;
            let mut v = Vec::new();
            for e in arr {
                let w = e.get("weight").and_then(|x| x.as_i64())? as u32;
                let s = state_string(e.get("data")?)?;
                v.push((w, s));
            }
            Some(StateSrc::Weighted(v))
        }
        // 26.3 renamed rotated_block_provider -> rotated (same shape)
        "minecraft:rotated_block_provider" | "minecraft:rotated_state_provider" | "minecraft:rotated" => {
            // RotatedBlockProvider codec: BlockState.CODEC.fieldOf("state")
            let s = j.get("state")?;
            Some(StateSrc::Simple(format!("ROTATED\0{}", state_string(s)?)))
        }
        // 26.3 renamed randomized_int_state_provider -> randomized_int
        "minecraft:randomized_int_state_provider" | "minecraft:randomized_int" => {
            // RandomizedIntStateProvider: source + property + IntProvider
            let src = decode_state_provider(j.get("source")?)?;
            let prop = j.get("property")?.as_str()?.to_string();
            let vals = decode_int_provider(j.get("values")?)?;
            Some(StateSrc::RandomizedInt {
                source: Box::new(src),
                property: prop,
                values: Box::leak(Box::new(vals)),
            })
        }
        _ => Some(StateSrc::Unsupported("state_provider")),
    }
}

/// canonical "ns:block[k=v,...]" string from a vanilla state JSON
pub fn state_string(j: &Json) -> Option<String> {
    // 1.21.8: {"Name": ..., "Properties": {...}}; 26.3 flat state:
    // {"id": ..., "properties": {...}} or a bare "ns:block" string
    let name = j
        .get("Name")
        .and_then(|v| v.as_str())
        .or_else(|| j.get("id").and_then(|v| v.as_str()))
        .or_else(|| j.as_str())?;
    let props = j
        .get("Properties")
        .or_else(|| j.get("properties"));
    if let Some(props) = props {
        let mut kv = Vec::new();
        if let Some(obj) = props.as_obj() {
            for (k, v) in obj {
                kv.push(format!("{}={}", k, v.as_str()?));
            }
        }
        if kv.is_empty() {
            return Some(name.to_string());
        }
        return Some(format!("{}[{}]", name, kv.join(",")));
    }
    Some(name.to_string())
}

/// Vanilla holder-set id resolution (ResourceLocation.parse default-namespace
/// semantics): an id WITHOUT ':' resolves to "minecraft:<id>". Packs write
/// bare ids ("water", "air") into matching_blocks/matching_fluids; the
/// snapshot/bridge block keys are full registry keys ("minecraft:water") —
/// without this normalization a bare id could NEVER match (vanilla does),
/// silently dropping every water/air hit (terralith pillar filters, ...).
fn normalize_block_id(id: String) -> String {
    if id.contains(':') {
        id
    } else {
        format!("minecraft:{id}")
    }
}

/// RuleTest codec (ore targets + replace_single_block targets):
/// always_true / block_match / tag_match / random_block_match /
/// random_blockstate_match / blockstate_match.
fn decode_rule_test(j: &Json) -> Option<RuleTest> {
    let t = j.get("predicate_type").or_else(|| j.get("type"))?.as_str()?;
    Some(match t {
        "minecraft:always_true" => RuleTest::True,
        "minecraft:block_match" => RuleTest::BlockMatch(normalize_block_id(j.get("block")?.as_str()?.to_string())),
        "minecraft:tag_match" => RuleTest::TagMatch(j.get("tag")?.as_str()?.to_string()),
        "minecraft:random_block_match" => RuleTest::RandomBlock {
            block: normalize_block_id(j.get("block")?.as_str()?.to_string()),
            probability: j.get("probability")?.as_f64()? as f32,
        },
        // 26.3 ore targets: composite + height rule tests
        "minecraft:height_match" => RuleTest::HeightMatch {
            lo: j.get("min_inclusive")?.as_i64()? as i32,
            hi: j.get("max_inclusive")?.as_i64()? as i32,
        },
        "minecraft:not" => RuleTest::Not(Box::new(decode_rule_test(j.get("rule")?)?)),
        "minecraft:any_of" | "minecraft:all_of" => {
            let arr = j.get("rules")?.as_arr()?;
            let mut rules = Vec::new();
            for e in arr {
                rules.push(decode_rule_test(e)?);
            }
            if t == "minecraft:any_of" {
                RuleTest::AnyOf(rules)
            } else {
                RuleTest::AllOf(rules)
            }
        }
        _ => return None,
    })
}

fn decode_offset(j: &Json) -> (i32, i32, i32) {
    match j.get("offset").and_then(|v| v.as_arr()) {
        Some(a) if a.len() == 3 => (
            a[0].as_i64().unwrap_or(0) as i32,
            a[1].as_i64().unwrap_or(0) as i32,
            a[2].as_i64().unwrap_or(0) as i32,
        ),
        _ => (0, 0, 0),
    }
}

fn decode_predicate(j: &Json) -> Option<BlockPredicate> {
    // vanilla rule-test / block-predicate JSON key = "predicate_type" (the
    // blockpredicates codec field); "type" accepted for leniency
    let t = j.get("predicate_type").or_else(|| j.get("type"))?.as_str()?;
    Some(match t {
        "minecraft:true" => BlockPredicate::True,
        "minecraft:all_of" => {
            let mut v = Vec::new();
            for e in j.get("predicates")?.as_arr()? {
                v.push(decode_predicate(e)?);
            }
            BlockPredicate::AllOf(v)
        }
        "minecraft:any_of" => {
            let mut v = Vec::new();
            for e in j.get("predicates")?.as_arr()? {
                v.push(decode_predicate(e)?);
            }
            BlockPredicate::AnyOf(v)
        }
        "minecraft:not" => BlockPredicate::Not(Box::new(decode_predicate(j.get("predicate")?)?)),
        "minecraft:matching_blocks" => {
            // "blocks" may be a single string or a list (ExtraCodecs fast paths)
            let mut v = Vec::new();
            if let Some(s) = j.get("blocks").and_then(|x| x.as_str()) {
                v.push(normalize_block_id(s.to_string()));
            } else {
                for e in j.get("blocks")?.as_arr()? {
                    v.push(normalize_block_id(state_string(e)?));
                }
            }
            BlockPredicate::MatchingBlocks { ids: v, off: decode_offset(j) }
        }
        "minecraft:matching_fluids" => {
            let mut v = Vec::new();
            if let Some(s) = j.get("fluids").and_then(|x| x.as_str()) {
                v.push(normalize_block_id(s.to_string()));
            } else {
                for e in j.get("fluids")?.as_arr()? {
                    v.push(normalize_block_id(state_string(e)?));
                }
            }
            BlockPredicate::MatchingFluids { ids: v, off: decode_offset(j) }
        }
        "minecraft:replaceable" => BlockPredicate::Replaceable,
        "minecraft:solid" => BlockPredicate::Solid,
        "minecraft:has_sturdy_face" => {
            let dir = match j.get("direction").and_then(|v| v.as_str())? {
                "down" => 0,
                "up" => 1,
                "north" => 2,
                "south" => 3,
                "west" => 4,
                "east" => 5,
                _ => return None,
            };
            let off = j.get("offset").and_then(|v| v.as_arr());
            let (ox, oy, oz) = match off {
                Some(a) if a.len() == 3 => (
                    a[0].as_i64()? as i32,
                    a[1].as_i64()? as i32,
                    a[2].as_i64()? as i32,
                ),
                _ => (0, 0, 0),
            };
            BlockPredicate::HasSturdyFace { offset: (ox, oy, oz), dir }
        }
        "minecraft:matching_block_tag" => {
            let tag = j.get("tag").and_then(|v| v.as_str())?.to_string();
            BlockPredicate::MatchingTag { tag, off: decode_offset(j) }
        }
        "minecraft:would_survive" => {
            let s = state_string(j.get("state")?)?;
            BlockPredicate::WouldSurvive { state: s }
        }
        "minecraft:inside_world_bounds" => BlockPredicate::InsideWorldBounds,
        "minecraft:unobstructed" => BlockPredicate::Unobstructed,
        _ => BlockPredicate::Unsupported("predicate"),
    })
}

fn decode_heightmap_ty(s: &str) -> Option<HeightmapTy> {
    Some(match s {
        "WORLD_SURFACE_WG" => HeightmapTy::WorldSurfaceWg,
        "WORLD_SURFACE" => HeightmapTy::WorldSurface,
        "OCEAN_FLOOR_WG" => HeightmapTy::OceanFloorWg,
        "OCEAN_FLOOR" => HeightmapTy::OceanFloor,
        "MOTION_BLOCKING" => HeightmapTy::MotionBlocking,
        "MOTION_BLOCKING_NO_LEAVES" => HeightmapTy::MotionBlockingNoLeaves,
        _ => return None,
    })
}

pub fn decode_placement_modifier(j: &Json) -> Mod {
    let t = match j.get("type").and_then(|v| v.as_str()) {
        Some(t) => t.to_string(),
        None => return Mod::Unsupported("modifier:no-type"),
    };
    match t.as_str() {
        "minecraft:count" => match decode_int_provider(j.get("count").unwrap_or(&Json::Num(1.0))) {
            Some(p) => Mod::Pure(PM::Count(p)),
            None => Mod::Unsupported("count-provider"),
        },
        "minecraft:in_square" => Mod::Pure(PM::InSquare),
        "minecraft:rarity_filter" => match j.get("chance").and_then(|v| v.as_i64()) {
            Some(c) => Mod::Pure(PM::RarityFilter { chance: c as i32 }),
            None => Mod::Unsupported("rarity"),
        },
        "minecraft:random_offset" => {
            let xz = j.get("xz_spread").and_then(decode_int_provider);
            let y = j.get("y_spread").and_then(decode_int_provider);
            match (xz, y) {
                (Some(xz), Some(y)) => Mod::Pure(PM::RandomOffset { xz, y }),
                _ => Mod::Unsupported("random_offset-provider"),
            }
        }
        // 26.3 renamed random_offset -> offset with three separate providers
        // (x, y, z fields); draw order x -> y -> z (OffsetPlacement.modify)
        "minecraft:offset" => {
            let x = j.get("x").and_then(decode_int_provider);
            let y = j.get("y").and_then(decode_int_provider);
            let z = j.get("z").and_then(decode_int_provider);
            match (x, y, z) {
                (Some(x), Some(y), Some(z)) => Mod::Pure(PM::Offset3 { x, y, z }),
                _ => Mod::Unsupported("offset-provider"),
            }
        }
        // 26.3 RandomChancePlacement: nextFloat() < chance (float 0..1)
        "minecraft:random_chance" => match j.get("chance").and_then(|v| v.as_f64()) {
            Some(c) => Mod::Pure(PM::RandomChance(c as f32)),
            None => Mod::Unsupported("chance"),
        },
        // 26.3 FixedPlacement: positions = [[x,y,z], ...] int triples; only
        // positions inside the origin chunk pass (chunk filter at expand time)
        "minecraft:fixed_placement" => {
            let Some(arr) = j.get("positions").and_then(|v| v.as_arr()) else {
                return Mod::Unsupported("fixed-positions");
            };
            let mut out: Vec<(i32, i32, i32)> = Vec::new();
            for e in arr {
                let Some(tri) = e.as_arr() else {
                    return Mod::Unsupported("fixed-triple");
                };
                if tri.len() != 3 {
                    return Mod::Unsupported("fixed-triple");
                }
                let (Some(x), Some(y), Some(z)) = (
                    tri[0].as_i64(),
                    tri[1].as_i64(),
                    tri[2].as_i64(),
                ) else {
                    return Mod::Unsupported("fixed-triple");
                };
                out.push((x as i32, y as i32, z as i32));
            }
            Mod::Pure(PM::Fixed(out.leak()))
        }
        // 26.3 CuboidPlacement: y_size first, then xz_size twice
        "minecraft:cuboid" => {
            let xz = j.get("xz_size").and_then(decode_int_provider);
            let y = j.get("y_size").and_then(decode_int_provider);
            let include_edges = j.get("include_edges").and_then(|v| v.as_bool()).unwrap_or(true);
            let include_interior = j.get("include_interior").and_then(|v| v.as_bool()).unwrap_or(true);
            match (xz, y) {
                (Some(xz), Some(y)) => Mod::Pure(PM::Cuboid { xz, y, include_edges, include_interior }),
                _ => Mod::Unsupported("cuboid-provider"),
            }
        }
        "minecraft:height_range" => match j.get("height").and_then(decode_height) {
            Some(h) => Mod::Pure(PM::HeightRange(h)),
            None => Mod::Unsupported("height_range"),
        },
        "minecraft:heightmap" => match j.get("heightmap").and_then(|v| v.as_str()).and_then(decode_heightmap_ty) {
            Some(ty) => Mod::Heightmap { ty },
            None => Mod::Unsupported("heightmap-ty"),
        },
        "minecraft:biome" => Mod::BiomeFilter { feature: 0 },
        "minecraft:block_predicate_filter" => match j.get("predicate").map(decode_predicate) {
            Some(Some(p)) => Mod::PredFilter(p),
            _ => Mod::Unsupported("predicate"),
        },
        "minecraft:surface_water_depth_filter" => match j.get("max_water_depth").and_then(|v| v.as_i64()) {
            Some(m) => Mod::SurfaceWaterDepth { max: m as i32 },
            None => Mod::Unsupported("water-depth"),
        },
        "minecraft:surface_relative_threshold_filter" => {
            let Some(ty) = j.get("heightmap").and_then(|v| v.as_str()).and_then(decode_heightmap_ty) else {
                return Mod::Unsupported("srt-heightmap");
            };
            let min = j.get("min_inclusive").and_then(|v| v.as_i64()).map(|v| v as i32).unwrap_or(i32::MIN);
            let max = j.get("max_inclusive").and_then(|v| v.as_i64()).map(|v| v as i32).unwrap_or(i32::MAX);
            Mod::SurfaceRelativeThreshold { ty, min, max }
        }
        "minecraft:environment_scan" => {
            let dir = match j.get("direction_of_search").and_then(|v| v.as_str()) {
                Some("up") => 1,
                Some("down") => 0,
                _ => return Mod::Unsupported("envscan-dir"),
            };
            let steps = j.get("max_steps").and_then(|v| v.as_i64()).unwrap_or(0) as i32;
            let target = match j.get("target_condition").map(decode_predicate) {
                Some(Some(p)) => p,
                _ => return Mod::Unsupported("envscan-target"),
            };
            let allowed = match j.get("allowed_search_condition").map(decode_predicate) {
                Some(Some(p)) => Some(p),
                Some(None) => return Mod::Unsupported("envscan-allowed"),
                None => None,
            };
            Mod::EnvScan { dir, max_steps: steps, target, allowed }
        }
        "minecraft:noise_based_count" => {
            let ratio = j.get("noise_to_count_ratio").and_then(|v| v.as_i64());
            let factor = j.get("noise_factor").and_then(|v| v.as_f64());
            let offset = j.get("noise_offset").and_then(|v| v.as_f64()).unwrap_or(0.0);
            match (ratio, factor) {
                (Some(r), Some(f)) => Mod::NoiseBasedCount { ratio: r as i32, factor: f, offset },
                _ => Mod::Unsupported("noise-count"),
            }
        }
        // 26.3 NoiseThresholdCountPlacement: BIOME_INFO_NOISE(x/200, z/200) threshold
        "minecraft:noise_threshold_count" => {
            let nl = j.get("noise_level").and_then(|v| v.as_f64());
            let b = j.get("below_noise").and_then(|v| v.as_i64());
            let a = j.get("above_noise").and_then(|v| v.as_i64());
            match (nl, b, a) {
                (Some(nl), Some(b), Some(a)) => Mod::NoiseThresholdCount {
                    noise_level: nl,
                    below: b as i32,
                    above: a as i32,
                },
                _ => Mod::Unsupported("noise-threshold"),
            }
        }
        // 26.3 CountOnEveryLayerPlacement (deprecated, 8 vanilla uses)
        "minecraft:count_on_every_layer" => {
            match decode_int_provider(j.get("count").unwrap_or(&Json::Num(1.0))) {
                Some(p) => Mod::CountOnEveryLayer(p),
                None => Mod::Unsupported("coe-count"),
            }
        }
        _ => Mod::Unsupported("modifier"),
    }
}

/// random_patch body shared by random_patch + flower (same vanilla class).
fn decode_random_patch(name: &str, cfg: &Json, reg: &mut FeatureRegistry) -> FeatureCfg {
    let tries = cfg.get("tries").and_then(|v| v.as_i64()).unwrap_or(128) as i32;
    let xz_spread = cfg.get("xz_spread").and_then(|v| v.as_i64()).unwrap_or(7) as i32;
    let y_spread = cfg.get("y_spread").and_then(|v| v.as_i64()).unwrap_or(3) as i32;
    let Some(fj) = cfg.get("feature") else {
        return FeatureCfg::Unsupported("patch-feature");
    };
    // vanilla: the inner is a PLACED feature — a string ref or an
    // inline {feature, placement} object. A string ref resolves
    // through reg.placed at place time (place_placed by name); inline
    // objects register under synthetic $-names and are NOT in any
    // biome's feature list (no FeatureSorter uid, BiomeFilter would
    // fail in vanilla too — parity by construction).
    if let Some(s) = fj.as_str() {
        return FeatureCfg::RandomPatch { tries, xz_spread, y_spread, inner: s.to_string() };
    }
    let inner = format!("{name}$/inner");
    if !decode_inline_placed(&inner, fj, reg) {
        return FeatureCfg::Unsupported("patch-inner");
    }
    FeatureCfg::RandomPatch { tries, xz_spread, y_spread, inner }
}

/// BlockColumnConfiguration: direction (defaults UP), layers, allowed_placement
/// predicate, prioritizeTip (defaults true).
fn decode_block_column(cfg: &Json) -> FeatureCfg {
    let dir = match cfg.get("direction").and_then(|v| v.as_str()).unwrap_or("up") {
        "down" => 0,
        "up" => 1,
        "north" => 2,
        "south" => 3,
        "west" => 4,
        "east" => 5,
        _ => return FeatureCfg::Unsupported("bc-dir"),
    };
    let Some(arr) = cfg.get("layers").and_then(|v| v.as_arr()) else {
        return FeatureCfg::Unsupported("bc-layers");
    };
    let mut layers = Vec::new();
    for l in arr {
        let Some(hp) = l
            .get("height")
            .and_then(decode_int_provider)
            .or_else(|| l.get("height").and_then(|v| v.as_i64()).map(|v| IP::Constant(v as i32)))
        else {
            return FeatureCfg::Unsupported("bc-height");
        };
        let Some(sp) = l.get("provider").and_then(decode_state_provider) else {
            return FeatureCfg::Unsupported("bc-provider");
        };
        layers.push((hp, sp));
    }
    if layers.is_empty() {
        return FeatureCfg::Unsupported("bc-layers");
    }
    let Some(allowed) = cfg.get("allowed_placement").and_then(decode_predicate) else {
        return FeatureCfg::Unsupported("bc-allowed");
    };
    if matches!(allowed, BlockPredicate::Unsupported(_)) {
        return FeatureCfg::Unsupported("bc-allowed-unsupported");
    }
    FeatureCfg::BlockColumn {
        direction: dir,
        layers,
        prioritize_tip: cfg.get("prioritize_tip").and_then(|v| v.as_bool()).unwrap_or(true),
        allowed,
    }
}

/// RootSystemConfiguration. treeFeature = placed ref (string or inline object;
/// terralith uses inline {feature, placement: []}).
fn decode_root_system(name: &str, cfg: &Json, reg: &mut FeatureRegistry) -> FeatureCfg {
    let tree = if let Some(s) = cfg.get("feature").and_then(|v| v.as_str()) {
        s.to_string()
    } else {
        let inner = format!("{name}$/tree");
        let Some(fj) = cfg.get("feature") else {
            return FeatureCfg::Unsupported("rs-tree");
        };
        if !decode_inline_placed(&inner, fj, reg) {
            return FeatureCfg::Unsupported("rs-tree");
        }
        inner
    };
    let Some(allowed_tree_position) = cfg.get("allowed_tree_position").and_then(decode_predicate) else {
        return FeatureCfg::Unsupported("rs-atp");
    };
    if matches!(allowed_tree_position, BlockPredicate::Unsupported(_)) {
        return FeatureCfg::Unsupported("rs-atp-unsupported");
    }
    let Some(root_state) = cfg.get("root_state_provider").and_then(decode_state_provider) else {
        return FeatureCfg::Unsupported("rs-root-state");
    };
    let Some(hanging_root_state) = cfg.get("hanging_root_state_provider").and_then(decode_state_provider)
    else {
        return FeatureCfg::Unsupported("rs-hang-state");
    };
    let Some(rr) = cfg.get("root_replaceable").and_then(|v| v.as_str()).map(|s| s.trim_start_matches('#').to_string()) else {
        return FeatureCfg::Unsupported("rs-repl");
    };
    FeatureCfg::RootSystem {
        tree_feature: tree,
        allowed_tree_position,
        required_vertical_space_for_tree: cfg.get("required_vertical_space_for_tree").and_then(|v| v.as_i64()).unwrap_or(1) as i32,
        allowed_vertical_water_for_tree: cfg.get("allowed_vertical_water_for_tree").and_then(|v| v.as_i64()).unwrap_or(0) as i32,
        root_column_max_height: cfg.get("root_column_max_height").and_then(|v| v.as_i64()).unwrap_or(20) as i32,
        root_radius: cfg.get("root_radius").and_then(|v| v.as_i64()).unwrap_or(2) as i32,
        root_placement_attempts: cfg.get("root_placement_attempts").and_then(|v| v.as_i64()).unwrap_or(12) as i32,
        root_replaceable_tag: rr,
        root_state: Box::leak(Box::new(root_state)),
        hanging_root_radius: cfg.get("hanging_root_radius").and_then(|v| v.as_i64()).unwrap_or(1) as i32,
        hanging_root_placement_attempts: cfg.get("hanging_root_placement_attempts").and_then(|v| v.as_i64()).unwrap_or(20) as i32,
        hanging_roots_vertical_span: cfg.get("hanging_roots_vertical_span").and_then(|v| v.as_i64()).unwrap_or(3) as i32,
        hanging_root_state: Box::leak(Box::new(hanging_root_state)),
    }
}

/// deleg-ports-3: minecraft:geode decode (GeodeFeature codec). Strict: any
/// field outside the native surface -> None (the caller maps that to
/// Unsupported, keeping the feature on the vanilla delegate lane).
fn decode_geode(cfg: &Json) -> Option<FeatureCfg> {
    let bad = || None;
    let src_of = |key: &str| -> Option<StateSrc> {
        match cfg.get("blocks").and_then(|b| b.get(key)).map(decode_state_provider) {
            Some(Some(s)) if !matches!(s, StateSrc::Unsupported(_)) => Some(s),
            _ => None,
        }
    };
    let filling = src_of("filling_provider")?;
    let inner_layer = src_of("inner_layer_provider")?;
    let alternate_inner_layer = src_of("alternate_inner_layer_provider")?;
    let middle_layer = src_of("middle_layer_provider")?;
    let outer_layer = src_of("outer_layer_provider")?;
    // inner_placements: crystal states. The amethyst family is the vanilla
    // shape (facing+waterlogged); packs may also list plain blocks
    // (terralith boulders: andesite) — the native writer probes the state
    // table for the property form and falls back to the bare block.
    #[allow(dead_code)]
    const BUD_SET: [&str; 4] = [
        "minecraft:small_amethyst_bud",
        "minecraft:medium_amethyst_bud",
        "minecraft:large_amethyst_bud",
        "minecraft:amethyst_cluster",
    ];
    let placement_arr = cfg
        .get("blocks")
        .and_then(|b| b.get("inner_placements"))
        .and_then(|v| v.as_arr())?;
    let mut inner_placements = Vec::with_capacity(placement_arr.len());
    for p in placement_arr {
        // 26.3 packs write a bare state string; 1.21.8-era packs (terralith
        // mega_geode) write a full {Name, Properties} state object. The
        // native crystal writer derives facing/waterlogged ONLY when the
        // block actually has those properties (vanilla hasProperty checks;
        // terralith boulders put plain andesite here) — the name is all the
        // decode needs; a missing name stays on the delegate lane.
        let norm = match p.as_str() {
            Some(s) => normalize_block_id(s.to_string()),
            None => match p
                .get("Name")
                .and_then(|v| v.as_str())
                .or_else(|| p.get("id").and_then(|v| v.as_str()))
            {
                Some(s) => normalize_block_id(s.to_string()),
                None => return bad(),
            },
        };
        if norm.is_empty() {
            return bad();
        }
        inner_placements.push(norm);
    }
    // holder-set fields: "#tag" -> MatchingTag; block(s) -> MatchingBlocks
    let holder_set = |key: &str| -> Option<BlockPredicate> {
        let v = cfg.get("blocks").and_then(|b| b.get(key))?;
        if let Some(s) = v.as_str() {
            if let Some(tag) = s.strip_prefix('#') {
                return Some(BlockPredicate::MatchingTag {
                    tag: tag.to_string(),
                    off: (0, 0, 0),
                });
            }
            return Some(BlockPredicate::MatchingBlocks {
                ids: vec![normalize_block_id(s.to_string())],
                off: (0, 0, 0),
            });
        }
        let arr = v.as_arr()?;
        let mut ids = Vec::with_capacity(arr.len());
        for e in arr {
            ids.push(normalize_block_id(e.as_str()?.to_string()));
        }
        Some(BlockPredicate::MatchingBlocks { ids, off: (0, 0, 0) })
    };
    let cannot_replace = holder_set("cannot_replace")?;
    let invalid_blocks = holder_set("invalid_blocks")?;
    // crack + layers sub-objects (codec defaults per the 26.3 records)
    let crack = cfg.get("crack").cloned().unwrap_or(Json::Obj(Vec::new()));
    let layers = cfg.get("layers").cloned().unwrap_or(Json::Obj(Vec::new()));
    let f64_of = |j: &Json, k: &str, d: f64| -> Option<f64> {
        match j.get(k) {
            Some(v) => v.as_f64(),
            None => Some(d),
        }
    };
    Some(FeatureCfg::Geode {
        filling,
        inner_layer,
        alternate_inner_layer,
        middle_layer,
        outer_layer,
        inner_placements,
        cannot_replace,
        invalid_blocks,
        use_potential_placements_chance: f64_of(cfg, "use_potential_placements_chance", 0.35)?,
        use_alternate_layer0_chance: f64_of(cfg, "use_alternate_layer0_chance", 0.0)?,
        placements_require_layer0_alternate: match cfg.get("placements_require_layer0_alternate") {
            Some(Json::Bool(b)) => *b,
            Some(v) => v.as_i64()? != 0,
            None => true,
        },
        outer_wall_distance: cfg
            .get("outer_wall_distance")
            .and_then(decode_int_provider)
            .unwrap_or(IP::Uniform { lo: 4, hi: 5 }),
        distribution_points: cfg
            .get("distribution_points")
            .and_then(decode_int_provider)
            .unwrap_or(IP::Uniform { lo: 3, hi: 4 }),
        point_offset: cfg
            .get("point_offset")
            .and_then(decode_int_provider)
            .unwrap_or(IP::Uniform { lo: 1, hi: 2 }),
        min_gen_offset: cfg.get("min_gen_offset").and_then(|v| v.as_i64()).unwrap_or(-16) as i32,
        max_gen_offset: cfg.get("max_gen_offset").and_then(|v| v.as_i64()).unwrap_or(16) as i32,
        noise_multiplier: f64_of(cfg, "noise_multiplier", 0.05)?,
        // required field (fieldOf — no codec default)
        invalid_blocks_threshold: cfg.get("invalid_blocks_threshold")?.as_i64()? as i32,
        crack_generate_chance: f64_of(&crack, "generate_crack_chance", 1.0)?,
        crack_base_size: f64_of(&crack, "base_crack_size", 2.0)?,
        crack_point_offset: crack
            .get("crack_point_offset")
            .and_then(|v| v.as_i64())
            .unwrap_or(2) as i32,
        layer_filling: f64_of(&layers, "filling", 1.7)?,
        layer_inner: f64_of(&layers, "inner_layer", 2.2)?,
        layer_middle: f64_of(&layers, "middle_layer", 3.2)?,
        layer_outer: f64_of(&layers, "outer_layer", 4.2)?,
    })
}

pub fn decode_configured_feature(name: &str, j: &Json, reg: &mut FeatureRegistry) -> FeatureCfg {
    let t = match j.get("type").and_then(|v| v.as_str()) {
        Some(t) => t,
        None => return FeatureCfg::Unsupported("cf:no-type"),
    };
    // Pack inline placed objects write the fields at the TOP level
    // ({"type": "...", "to_place": {...}} — no config wrapper); vanilla
    // blobs use {"type", "config"}. Prefer the wrapper, fall back to the
    // object itself so inline srs/wrs/rp entries decode (26.3 packs lean
    // on them heavily — seagrass family, dappled trees).
    let cfg = j
        .get("config")
        .cloned()
        .unwrap_or_else(|| j.clone());
    match t {
        "minecraft:no_op" => FeatureCfg::NoOp,
        "minecraft:simple_block" => {
            let place = match cfg.get("to_place").map(decode_state_provider) {
                Some(Some(p)) => p,
                _ => return FeatureCfg::Unsupported("simple_block-place"),
            };
            let ticks = match cfg.get("schedule_tick") {
                Some(crate::json::Json::Bool(b)) => *b,
                Some(v) => v.as_i64().unwrap_or(0) != 0,
                None => false,
            };
            FeatureCfg::SimpleBlock { place, ticks }
        }
        "minecraft:replace_single_block" => {
            let mut targets = Vec::new();
            match cfg.get("targets").and_then(|v| v.as_arr()) {
                Some(arr) => {
                    for e in arr {
                        let pred = match e.get("target").map(decode_rule_test) {
                            Some(Some(rt)) => match rt {
                                RuleTest::True => BlockPredicate::True,
                                RuleTest::BlockMatch(b) => BlockPredicate::MatchingBlocks { ids: vec![normalize_block_id(b)], off: (0, 0, 0) },
                                _ => return FeatureCfg::Unsupported("replace-target"),
                            },
                            _ => return FeatureCfg::Unsupported("replace-target"),
                        };
                        // vanilla ReplaceBlockFeature: "state" is a PLAIN
                        // BlockState (not a provider)
                        let st = match e.get("state").map(state_string) {
                            Some(Some(s)) => StateSrc::Simple(s),
                            _ => return FeatureCfg::Unsupported("replace-state"),
                        };
                        targets.push((pred, st));
                    }
                    FeatureCfg::ReplaceBlock { targets }
                }
                None => FeatureCfg::Unsupported("replace-targets"),
            }
        }
        "minecraft:random_selector" => {
            // default + entries: placed features — string refs OR inline
            // {"feature": ref|inline-cfg, "placement": [...]} objects; inline
            // objects register under synthetic $-names (same protocol as the
            // random_patch inner — uid extension happens at master build).
            let default = match cfg.get("default") {
                Some(v) if v.as_str().is_some() => v.as_str().unwrap().to_string(),
                Some(v) if v.get("feature").is_some() => {
                    let inner = format!("{name}$def");
                    if !decode_inline_placed(&inner, v, reg) {
                        return FeatureCfg::Unsupported("rs-default");
                    }
                    inner
                }
                _ => return FeatureCfg::Unsupported("rs-default"),
            };
            let mut entries = Vec::new();
            match cfg.get("features").and_then(|v| v.as_arr()) {
                Some(arr) => {
                    for (i, e) in arr.iter().enumerate() {
                        let c = e.get("chance").and_then(|v| v.as_f64());
                        let f = e.get("feature");
                        match (c, f) {
                            (Some(c), Some(fj)) => {
                                let fname = if let Some(s) = fj.as_str() {
                                    s.to_string()
                                } else if fj.get("feature").is_some() {
                                    let inner = format!("{name}$e{i}");
                                    if !decode_inline_placed(&inner, fj, reg) {
                                        return FeatureCfg::Unsupported("rs-entry");
                                    }
                                    inner
                                } else {
                                    return FeatureCfg::Unsupported("rs-entry");
                                };
                                entries.push((c as f32, fname));
                            }
                            _ => return FeatureCfg::Unsupported("rs-entry"),
                        }
                    }
                    FeatureCfg::RandomSelector { entries, default }
                }
                None => FeatureCfg::Unsupported("rs-features"),
            }
        }
        "minecraft:simple_random_selector" => {
            // entries: placed features — string refs OR placed objects
            // ({"feature": ref|inline-cfg, "placement": [...]}).
            let mut entries = Vec::new();
            match cfg.get("features").and_then(|v| v.as_arr()) {
                Some(arr) => {
                    for (i, e) in arr.iter().enumerate() {
                        match e.as_str() {
                            Some(s) => entries.push(s.to_string()),
                            None => {
                                if e.get("feature").is_some() {
                                    let inner = format!("{name}$e{i}");
                                    if !decode_inline_placed(&inner, e, reg) {
                                        return FeatureCfg::Unsupported("srs-entry");
                                    }
                                    entries.push(inner);
                                } else {
                                    return FeatureCfg::Unsupported("srs-entry");
                                }
                            }
                        }
                    }
                    FeatureCfg::SimpleRandomSelector { entries }
                }
                None => FeatureCfg::Unsupported("srs-features"),
            }
        }
        "minecraft:weighted_random_selector" => {
            // 26.3 WeightedRandomSelectorFeature codec: WeightedList entries =
            // [{"data": placed-ref | inline placed object, "weight": int}, ..].
            // One nextInt(totalWeight) draw per place (see place side).
            let mut entries: Vec<(u32, String)> = Vec::new();
            match cfg.get("features").and_then(|v| v.as_arr()) {
                Some(arr) => {
                    for (i, e) in arr.iter().enumerate() {
                        let Some(w) = e.get("weight").and_then(|v| v.as_i64()) else {
                            return FeatureCfg::Unsupported("wrs-weight");
                        };
                        let data = match e.get("data") {
                            Some(d) if d.as_str().is_some() => d.as_str().unwrap().to_string(),
                            Some(d) if d.get("feature").is_some() => {
                                let inner = format!("{name}$w{i}");
                                if !decode_inline_placed(&inner, d, reg) {
                                    return FeatureCfg::Unsupported("wrs-entry");
                                }
                                inner
                            }
                            _ => return FeatureCfg::Unsupported("wrs-entry"),
                        };
                        entries.push((w.max(0) as u32, data));
                    }
                    FeatureCfg::WeightedRandomSelector { entries }
                }
                None => FeatureCfg::Unsupported("wrs-features"),
            }
        }
        "minecraft:random_boolean_selector" => {
            // vanilla codec keys: feature_true / feature_false (if_true/if_false
            // were the decomposed-class field names, not the registry form);
            // each side: string ref OR placed object (ref or inline)
            let mut side = |key: &str, suffix: &str| -> Option<String> {
                let v = cfg.get(key)?;
                if let Some(s) = v.as_str() {
                    return Some(s.to_string());
                }
                if v.get("feature").is_some() {
                    let inner = format!("{name}{suffix}");
                    if !decode_inline_placed(&inner, v, reg) {
                        return None;
                    }
                    return Some(inner);
                }
                None
            };
            let if_true = side("feature_true", "$t").or_else(|| side("if_true", "$t"));
            let if_false = side("feature_false", "$f").or_else(|| side("if_false", "$f"));
            match (if_true, if_false) {
                (Some(t), Some(f)) => FeatureCfg::RandomBoolSelector { chance: 0.5, if_true: t, if_false: f },
                _ => FeatureCfg::Unsupported("rbs"),
            }
        }
        "minecraft:ore" | "minecraft:scattered_ore" => {
            let Some(size) = cfg.get("size").and_then(|v| v.as_i64()) else {
                return FeatureCfg::Unsupported("ore-size");
            };
            let discard = cfg
                .get("discard_chance_on_air_exposure")
                .and_then(|v| v.as_f64())
                .unwrap_or(0.0) as f32;
            let mut targets = Vec::new();
            let mut bad = false;
            if let Some(arr) = cfg.get("targets").and_then(|v| v.as_arr()) {
                for e in arr {
                    let rt = match e.get("target").map(decode_rule_test) {
                        Some(Some(rt)) => rt,
                        _ => {
                            bad = true;
                            break;
                        }
                    };
                    match e.get("state").map(state_string) {
                        Some(Some(st)) => targets.push((rt, st)),
                        _ => {
                            bad = true;
                            break;
                        }
                    }
                }
            } else {
                bad = true;
            }
            if bad {
                return FeatureCfg::Unsupported("ore-targets");
            }
            if t == "minecraft:ore" {
                FeatureCfg::Ore { discard, size: size as i32, targets }
            } else {
                FeatureCfg::ScatteredOre { discard, size: size as i32, targets }
            }
        }
        "minecraft:random_patch" | "minecraft:flower" => {
            // NOTE: minecraft:flower registers the SAME RandomPatchFeature
            // class + RandomPatchConfiguration codec as random_patch (vanilla
            // Feature.java static init: FLOWER = new RandomPatchFeature(...))
            return decode_random_patch(name, &cfg, reg);
        }
        "minecraft:disk" => {
            let Some(Some(radius)) = cfg.get("radius").map(decode_int_provider) else {
                return FeatureCfg::Unsupported("disk-radius");
            };
            let Some(half_height) = cfg.get("half_height").and_then(|v| v.as_i64()) else {
                return FeatureCfg::Unsupported("disk-half");
            };
            let Some(Some(target)) = cfg.get("target").map(decode_predicate) else {
                return FeatureCfg::Unsupported("disk-target");
            };
            if matches!(target, BlockPredicate::Unsupported(_)) {
                return FeatureCfg::Unsupported("disk-target-unsupported");
            }
            let Some(Some(provider)) = cfg.get("state_provider").map(decode_state_provider) else {
                return FeatureCfg::Unsupported("disk-provider");
            };
            FeatureCfg::Disk {
                provider,
                target,
                radius,
                half_height: half_height as i32,
            }
        }
        "minecraft:tree" => decode_tree_cfg(&cfg),
        "minecraft:fallen_tree" => {
            // FallenTreeFeature (26.3): trunk_provider + log_length IntProvider
            // (0..16) + stump/log decorator lists. Decorators limited to the
            // natively supported set — anything else delegates the feature.
            let Some(Some(trunk)) = cfg.get("trunk_provider").map(decode_state_provider) else {
                return FeatureCfg::Unsupported("ft-trunk");
            };
            if matches!(trunk, StateSrc::Unsupported(_)) {
                return FeatureCfg::Unsupported("ft-trunk-unsupported");
            }
            let Some(Some(log_length)) = cfg.get("log_length").map(decode_int_provider) else {
                return FeatureCfg::Unsupported("ft-len");
            };
            let Some(stump_decos) = decode_fallen_tree_decos(cfg.get("stump_decorators")) else {
                return FeatureCfg::Unsupported("ft-stump-decos");
            };
            let Some(log_decos) = decode_fallen_tree_decos(cfg.get("log_decorators")) else {
                return FeatureCfg::Unsupported("ft-log-decos");
            };
            FeatureCfg::FallenTree {
                trunk,
                log_length,
                stump_decos,
                log_decos,
            }
        }
        "minecraft:speleothem" => {
            // 26.3 SpeleothemFeature: base/pointed BlockStates, replaceable
            // tag holder-set (#-prefixed), 4 optional chance floats.
            let Some(Some(base)) = cfg.get("base_block").map(state_string) else {
                return FeatureCfg::Unsupported("sp-base");
            };
            let Some(Some(pointed)) = cfg.get("pointed_block").map(state_string) else {
                return FeatureCfg::Unsupported("sp-pointed");
            };
            let Some(rt) = cfg
                .get("replaceable_blocks")
                .and_then(|v| v.as_str())
            else {
                return FeatureCfg::Unsupported("sp-replaceable");
            };
            FeatureCfg::Speleothem {
                base_block: crate::features_deco::state_block_name(&base).to_string(),
                pointed_block: crate::features_deco::state_block_name(&pointed).to_string(),
                replaceable_tag: rt.trim_start_matches('#').to_string(),
                chance_taller: cfg
                    .get("chance_of_taller_generation")
                    .and_then(|v| v.as_f64())
                    .unwrap_or(0.2) as f32,
                chance_dir_spread: cfg
                    .get("chance_of_directional_spread")
                    .and_then(|v| v.as_f64())
                    .unwrap_or(0.7) as f32,
                chance_r2: cfg
                    .get("chance_of_spread_radius2")
                    .and_then(|v| v.as_f64())
                    .unwrap_or(0.5) as f32,
                chance_r3: cfg
                    .get("chance_of_spread_radius3")
                    .and_then(|v| v.as_f64())
                    .unwrap_or(0.5) as f32,
            }
        }
        "minecraft:large_dripstone" => {
            let Some(rt) = cfg.get("replaceable_blocks").and_then(|v| v.as_str()) else {
                return FeatureCfg::Unsupported("ld-replaceable");
            };
            let Some(Some(column_radius)) = cfg.get("column_radius").map(decode_int_provider)
            else {
                return FeatureCfg::Unsupported("ld-radius");
            };
            let Some(Some(height_scale)) =
                cfg.get("height_scale").map(decode_float_provider)
            else {
                return FeatureCfg::Unsupported("ld-height");
            };
            let Some(Some(stalactite_bluntness)) =
                cfg.get("stalactite_bluntness").map(decode_float_provider)
            else {
                return FeatureCfg::Unsupported("ld-stalblunt");
            };
            let Some(Some(stalagmite_bluntness)) =
                cfg.get("stalagmite_bluntness").map(decode_float_provider)
            else {
                return FeatureCfg::Unsupported("ld-stagblunt");
            };
            let Some(Some(wind_speed)) = cfg.get("wind_speed").map(decode_float_provider)
            else {
                return FeatureCfg::Unsupported("ld-wind");
            };
            FeatureCfg::LargeDripstone {
                replaceable_tag: rt.trim_start_matches('#').to_string(),
                search_range: cfg
                    .get("floor_to_ceiling_search_range")
                    .and_then(|v| v.as_i64())
                    .unwrap_or(30) as i32,
                column_radius,
                height_scale,
                max_radius_ratio: cfg
                    .get("max_column_radius_to_cave_height_ratio")
                    .and_then(|v| v.as_f64())
                    .unwrap_or(0.0) as f32,
                stalactite_bluntness,
                stalagmite_bluntness,
                wind_speed,
                min_radius_for_wind: cfg
                    .get("min_radius_for_wind")
                    .and_then(|v| v.as_i64())
                    .unwrap_or(0) as i32,
                min_bluntness_for_wind: cfg
                    .get("min_bluntness_for_wind")
                    .and_then(|v| v.as_f64())
                    .unwrap_or(0.0) as f32,
            }
        }
        // cont-196: legacy-name alias — pre-26.3 packs (TerraliLith at pack
        // format 121) still emit "minecraft:dripstone_cluster"; the 26.3
        // codec accepts both names for the same SpeleothemClusterFeature
        // (the embedded vanilla manifest is already on the new name). Without
        // the alias the feature parsed Unsupported and DELEGATED to Java
        // (206us/run, the largest deleg-names entry of the honest window).
        "minecraft:dripstone_cluster" | "minecraft:speleothem_cluster" => {
            // 26.3 renamed dripstone_cluster; exact codec fields per the
            // SpeleothemClusterFeature decompile.
            let Some(Some(base)) = cfg.get("base_block").map(state_string) else {
                return FeatureCfg::Unsupported("sc-base");
            };
            let Some(Some(pointed)) = cfg.get("pointed_block").map(state_string) else {
                return FeatureCfg::Unsupported("sc-pointed");
            };
            let Some(rt) = cfg.get("replaceable_blocks").and_then(|v| v.as_str()) else {
                return FeatureCfg::Unsupported("sc-replaceable");
            };
            let Some(Some(height)) = cfg.get("height").map(decode_int_provider) else {
                return FeatureCfg::Unsupported("sc-height");
            };
            let Some(Some(radius)) = cfg.get("radius").map(decode_int_provider) else {
                return FeatureCfg::Unsupported("sc-radius");
            };
            let Some(Some(layer_thickness)) = cfg
                .get("speleothem_block_layer_thickness")
                .or_else(|| cfg.get("dripstone_block_layer_thickness"))
                .map(decode_int_provider)
            else {
                return FeatureCfg::Unsupported("sc-layer");
            };
            let Some(Some(density)) = cfg.get("density").map(decode_float_provider) else {
                return FeatureCfg::Unsupported("sc-density");
            };
            let Some(Some(wetness)) = cfg.get("wetness").map(decode_float_provider) else {
                return FeatureCfg::Unsupported("sc-wetness");
            };
            FeatureCfg::SpeleothemCluster {
                base_block: crate::features_deco::state_block_name(&base).to_string(),
                pointed_block: crate::features_deco::state_block_name(&pointed).to_string(),
                replaceable_tag: rt.trim_start_matches('#').to_string(),
                search_range: cfg
                    .get("floor_to_ceiling_search_range")
                    .and_then(|v| v.as_i64())
                    .unwrap_or(12) as i32,
                height,
                radius,
                max_diff: cfg
                    .get("max_stalagmite_stalactite_height_diff")
                    .and_then(|v| v.as_i64())
                    .unwrap_or(0) as i32,
                height_deviation: cfg
                    .get("height_deviation")
                    .and_then(|v| v.as_i64())
                    .unwrap_or(1) as i32,
                layer_thickness,
                density,
                wetness,
                chance_at_max: cfg
                    .get("chance_of_speleothem_at_max_distance_from_center")
                    .or_else(|| {
                        cfg.get("chance_of_dripstone_column_at_max_distance_from_center")
                    })
                    .and_then(|v| v.as_f64())
                    .unwrap_or(0.0) as f32,
                max_edge: cfg
                    .get("max_distance_from_edge_affecting_chance_of_speleothem")
                    .or_else(|| {
                        cfg.get("max_distance_from_edge_affecting_chance_of_dripstone_column")
                    })
                    .and_then(|v| v.as_i64())
                    .unwrap_or(1) as i32,
                max_center_bias: cfg
                    .get("max_distance_from_center_affecting_height_bias")
                    .and_then(|v| v.as_i64())
                    .unwrap_or(1) as i32,
            }
        }
        "minecraft:vegetation_patch" | "minecraft:waterlogged_vegetation_patch" => {
            decode_vegetation_patch_cfg(&cfg, t.ends_with("waterlogged_vegetation_patch"))
        }
        // --- batch-1 simple types (dptt delegate killers) -------------------
        "minecraft:netherrack_replace_blobs" => {
            // ReplaceSphereConfiguration: radius IntProvider, target + replace
            // plain states. ReplaceBlobsFeature consumes NO rng before the
            // target scan (a failed scan draws nothing).
            let Some(Some(radius)) = cfg.get("radius").map(decode_int_provider) else {
                return FeatureCfg::Unsupported("rb-radius");
            };
            let Some(Some(state)) = cfg.get("state").map(state_string) else {
                return FeatureCfg::Unsupported("rb-state");
            };
            let Some(Some(target)) = cfg.get("target").map(state_string) else {
                return FeatureCfg::Unsupported("rb-target");
            };
            FeatureCfg::NetherrackReplaceBlobs {
                radius,
                state,
                target_block: crate::features_deco::state_block_name(&target).to_string(),
            }
        }
        "minecraft:seagrass" => {
            let p = cfg.get("probability").and_then(|v| v.as_f64()).unwrap_or(0.3) as f32;
            FeatureCfg::Seagrass { probability: p }
        }
        "minecraft:spring_feature" => {
            let Some(arr) = cfg.get("valid_blocks").and_then(|v| v.as_arr()) else {
                return FeatureCfg::Unsupported("spring-valid");
            };
            let mut valid = Vec::new();
            for e in arr {
                let Some(s) = e.as_str() else {
                    return FeatureCfg::Unsupported("spring-valid");
                };
                valid.push(s.to_string());
            }
            let Some(Some(state)) = cfg.get("state").map(state_string) else {
                return FeatureCfg::Unsupported("spring-state");
            };
            FeatureCfg::Spring {
                valid_blocks: valid,
                requires_block_below: cfg.get("requires_block_below").and_then(|v| v.as_bool()).unwrap_or(false),
                rock_count: cfg.get("rock_count").and_then(|v| v.as_i64()).unwrap_or(4) as i32,
                hole_count: cfg.get("hole_count").and_then(|v| v.as_i64()).unwrap_or(1) as i32,
                state,
            }
        }
        "minecraft:block_pile" => {
            let Some(Some(sp)) = cfg.get("state_provider").map(decode_state_provider) else {
                return FeatureCfg::Unsupported("pile-state");
            };
            FeatureCfg::BlockPile { state_provider: sp }
        }
        "minecraft:kelp" => FeatureCfg::Kelp,
        "minecraft:monster_room" => FeatureCfg::MonsterRoom,
        // --- deleg-ports-3: lake + geode (vanilla delegate killers) ---------
        "minecraft:lake" => {
            // LakeFeature codec: fluid/barrier are BlockStateProviders; the
            // vanilla JSON writes plain states. Simple providers only — the
            // state draw must consume NO rng (weighted/rotated would desync
            // the stream ordering documented in place_lake).
            let fluid = match cfg.get("fluid").map(decode_state_provider) {
                Some(Some(crate::features_json::StateSrc::Simple(s))) => s,
                _ => return FeatureCfg::Unsupported("lake-fluid"),
            };
            let barrier = match cfg.get("barrier").map(decode_state_provider) {
                Some(Some(crate::features_json::StateSrc::Simple(s))) => s,
                _ => return FeatureCfg::Unsupported("lake-barrier"),
            };
            // the water branch ends with the biome shouldFreeze ice cap (no
            // native biome accessor) — keep water lakes on the delegate lane
            if crate::features_deco::state_block_name(&fluid) != "minecraft:lava" {
                return FeatureCfg::Unsupported("lake-water-freeze");
            }
            let bad_pred = |why: &'static str| -> FeatureCfg {
                // helper: predicates must decode to something evaluable
                FeatureCfg::Unsupported(why)
            };
            let Some(Some(can_place)) = cfg.get("can_place_feature").map(decode_predicate) else {
                return bad_pred("lake-can-place");
            };
            if matches!(can_place, BlockPredicate::Unsupported(_)) {
                return bad_pred("lake-can-place-unsup");
            }
            let Some(Some(can_replace_air_or_fluid)) =
                cfg.get("can_replace_with_air_or_fluid").map(decode_predicate)
            else {
                return bad_pred("lake-repl-aof");
            };
            if matches!(can_replace_air_or_fluid, BlockPredicate::Unsupported(_)) {
                return bad_pred("lake-repl-aof-unsup");
            }
            let Some(Some(can_replace_barrier)) =
                cfg.get("can_replace_with_barrier").map(decode_predicate)
            else {
                return bad_pred("lake-repl-bar");
            };
            if matches!(can_replace_barrier, BlockPredicate::Unsupported(_)) {
                return bad_pred("lake-repl-bar-unsup");
            }
            FeatureCfg::Lake {
                fluid,
                barrier,
                can_place,
                can_replace_air_or_fluid,
                can_replace_barrier,
            }
        }
        "minecraft:geode" => decode_geode(&cfg).unwrap_or(FeatureCfg::Unsupported("geode")),
        "minecraft:freeze_top_layer" => FeatureCfg::FreezeTopLayer,
        "minecraft:underwater_magma" => FeatureCfg::UnderwaterMagma {
            floor_search_range: cfg.get("floor_search_range").and_then(|v| v.as_i64()).unwrap_or(5) as i32,
            placement_radius: cfg.get("placement_radius_around_floor").and_then(|v| v.as_i64()).unwrap_or(1) as i32,
            prob: cfg.get("placement_probability_per_valid_position").and_then(|v| v.as_f64()).unwrap_or(0.5) as f32,
        },
        // --- batch-2 (dptt census round 2) ---------------------------------
        "minecraft:vines" => FeatureCfg::Vines,
        "minecraft:block_column" => decode_block_column(&cfg),
        "minecraft:root_system" => decode_root_system(name, &cfg, reg),
        // --- batch-3 (cont-58): multiface growth (glow lichen) -------------
        "minecraft:multiface_growth" => {
            // "block" defaults to glow_lichen (codec optional field — the
            // terralith highlands/dark/flora lichens omit it)
            let block = cfg
                .get("block")
                .and_then(|v| v.as_str())
                .unwrap_or("minecraft:glow_lichen")
                .to_string();
            let can_place_on = match cfg.get("can_be_placed_on") {
                Some(v) => {
                    if let Some(s) = v.as_str() {
                        // "#tag" holder sets cannot be resolved natively —
                        // keep the feature on the vanilla delegate lane
                        if s.starts_with('#') {
                            return FeatureCfg::Unsupported("multiface-tag-set");
                        }
                        vec![normalize_block_id(s.to_string())]
                    } else if let Some(arr) = v.as_arr() {
                        let mut ids = Vec::with_capacity(arr.len());
                        for e in arr {
                            let Some(s) = e.as_str() else {
                                return FeatureCfg::Unsupported("multiface-set-elem");
                            };
                            if s.starts_with('#') {
                                return FeatureCfg::Unsupported("multiface-tag-set");
                            }
                            ids.push(normalize_block_id(s.to_string()));
                        }
                        ids
                    } else {
                        return FeatureCfg::Unsupported("multiface-set");
                    }
                }
                None => return FeatureCfg::Unsupported("multiface-set"),
            };
            FeatureCfg::MultifaceGrowth {
                block,
                search_range: cfg.get("search_range").and_then(|v| v.as_i64()).unwrap_or(0) as i32,
                can_floor: cfg.get("can_place_on_floor").and_then(|v| v.as_bool()).unwrap_or(false),
                can_ceiling: cfg.get("can_place_on_ceiling").and_then(|v| v.as_bool()).unwrap_or(false),
                can_wall: cfg.get("can_place_on_wall").and_then(|v| v.as_bool()).unwrap_or(false),
                chance: cfg.get("chance_of_spreading").and_then(|v| v.as_f64()).unwrap_or(0.5) as f32,
                can_place_on,
            }
        }
        _ => FeatureCfg::Unsupported("cf-type"),
    }
}

// ---------------------------------------------------------------------------
// Tree + vegetation-patch decoders
// ---------------------------------------------------------------------------

fn decode_grow_set(j: &Json) -> Option<GrowSet> {
    if let Some(s) = j.as_str() {
        return if let Some(tag) = s.strip_prefix('#') {
            Some(GrowSet::Tag(tag.to_string()))
        } else {
            Some(GrowSet::Blocks(vec![s.to_string()]))
        };
    }
    let arr = j.as_arr()?;
    let mut v = Vec::new();
    for e in arr {
        v.push(e.as_str()?.to_string());
    }
    Some(GrowSet::Blocks(v))
}

fn decode_dirs(j: &Json) -> Option<Vec<u8>> {
    // Direction 3D data order: 0=down 1=up 2=north 3=south 4=west 5=east
    let arr = j.as_arr()?;
    let mut v = Vec::new();
    for e in arr {
        v.push(match e.as_str()? {
            "down" => 0,
            "up" => 1,
            "north" => 2,
            "south" => 3,
            "west" => 4,
            "east" => 5,
            _ => return None,
        });
    }
    if v.is_empty() {
        return None; // vanilla nonEmptyList
    }
    Some(v)
}

fn ip(j: &Json) -> Option<IP> {
    decode_int_provider(j)
}

fn trunk_parts(c: &Json) -> Option<(i32, i32, i32)> {
    Some((
        c.get("base_height")?.as_i64()? as i32,
        c.get("height_rand_a")?.as_i64()? as i32,
        c.get("height_rand_b")?.as_i64()? as i32,
    ))
}

fn foliage_parts(c: &Json) -> Option<(IP, IP)> {
    Some((ip(c.get("radius")?)?, ip(c.get("offset")?)?))
}

/// Fallen-tree decorator lists: only the natively supported subset
/// (trunk_vine / attached_to_logs). Anything else -> None (delegate).
/// A missing key is treated as an empty list (the vanilla codec requires the
/// field, so a miss means the data was hand-written — harmless default).
fn decode_fallen_tree_decos(v: Option<&Json>) -> Option<Vec<TreeDeco>> {
    let Some(arr) = v.and_then(|d| d.as_arr()) else {
        return Some(Vec::new());
    };
    let mut out = Vec::with_capacity(arr.len());
    for d in arr {
        let dt = d.get("type").and_then(|x| x.as_str()).unwrap_or("");
        match dt {
            "minecraft:trunk_vine" => out.push(TreeDeco::TrunkVine),
            "minecraft:attached_to_logs" => {
                let (Some(prob), Some(provider), Some(dirs)) = (
                    d.get("probability").and_then(|x| x.as_f64()),
                    decode_state_provider(d.get("block_provider")?),
                    d.get("directions").and_then(decode_dirs),
                ) else {
                    return None;
                };
                if matches!(provider, StateSrc::Unsupported(_)) {
                    return None;
                }
                out.push(TreeDeco::AttachedToLogs {
                    probability: prob as f32,
                    provider,
                    dirs,
                });
            }
            _ => return None,
        }
    }
    Some(out)
}

fn decode_float_provider(j: &Json) -> Option<FloatProv> {
    let t = j.get("type")?.as_str()?;
    match t {
        "minecraft:uniform" => Some(FloatProv::Uniform {
            lo: j.get("min_inclusive")?.as_f64()? as f32,
            hi: j.get("max_exclusive")?.as_f64()? as f32,
        }),
        "minecraft:clamped_normal" => Some(FloatProv::ClampedNormal {
            mean: j.get("mean")?.as_f64()? as f32,
            dev: j.get("deviation")?.as_f64()? as f32,
            min: j.get("min")?.as_f64()? as f32,
            max: j.get("max")?.as_f64()? as f32,
        }),
        "minecraft:constant" => {
            let v = j.get("value")?.as_f64()? as f32;
            Some(FloatProv::Uniform { lo: v, hi: v })
        }
        _ => None,
    }
}

fn decode_tree_cfg(c: &Json) -> FeatureCfg {
    let bad = |why: &'static str| FeatureCfg::Unsupported(why);
    let tp = match c.get("trunk_placer") {
        Some(p) => p,
        None => return bad("tree-trunk-placer"),
    };
    let ty = match tp.get("type").and_then(|v| v.as_str()).unwrap_or("") {
        "minecraft:straight_trunk_placer" => TrunkTy::Straight,
        "minecraft:forking_trunk_placer" => TrunkTy::Forking,
        "minecraft:bending_trunk_placer" => TrunkTy::Bending,
        "minecraft:fancy_trunk_placer" => TrunkTy::Fancy,
        "minecraft:giant_trunk_placer" => TrunkTy::Giant,
        "minecraft:mega_jungle_trunk_placer" => TrunkTy::MegaJungle,
        "minecraft:dark_oak_trunk_placer" => TrunkTy::DarkOak,
        "minecraft:upwards_branching_trunk_placer" => TrunkTy::UpwardsBranching,
        "minecraft:cherry_trunk_placer" => TrunkTy::Cherry,
        _ => return bad("tree-trunk-ty"),
    };
    let (base, ha, hb) = match trunk_parts(tp) {
        Some(v) => v,
        None => return bad("tree-trunk-parts"),
    };
    let mut trunk = TrunkCfg {
        ty,
        base,
        h_rand_a: ha,
        h_rand_b: hb,
        bend_min_leaves: tp.get("min_height_for_leaves").and_then(|v| v.as_i64()).unwrap_or(1) as i32,
        bend_length: IP::Constant(1),
        ub_extra_branch_steps: IP::Constant(1),
        ub_place_branch_prob: 0.0,
        ub_extra_branch_length: IP::Constant(0),
        ub_can_grow_through: GrowSet::Blocks(vec![]),
        ch_branch_count: IP::Constant(0),
        ch_branch_hor_len: IP::Constant(0),
        ch_branch_start_off: IP::Constant(0),
        ch_branch_end_off: IP::Constant(0),
    };
    match ty {
        TrunkTy::Bending => {
            match ip(tp.get("bend_length").unwrap_or(&Json::Null)) {
                Some(b) => trunk.bend_length = b,
                None => return bad("tree-bend-len"),
            }
        }
        TrunkTy::UpwardsBranching => {
            let Some(steps) = ip(tp.get("extra_branch_steps").unwrap_or(&Json::Null)) else {
                return bad("tree-ub-steps");
            };
            let Some(prob) = tp.get("place_branch_per_log_probability").and_then(|v| v.as_f64()) else {
                return bad("tree-ub-prob");
            };
            let Some(len) = ip(tp.get("extra_branch_length").unwrap_or(&Json::Null)) else {
                return bad("tree-ub-len");
            };
            let Some(grow) = tp.get("can_grow_through").and_then(decode_grow_set) else {
                return bad("tree-ub-grow");
            };
            trunk.ub_extra_branch_steps = steps;
            trunk.ub_place_branch_prob = prob as f32;
            trunk.ub_extra_branch_length = len;
            trunk.ub_can_grow_through = grow;
        }
        TrunkTy::Cherry => {
            let (Some(cnt), Some(hl), Some(so), Some(eo)) = (
                ip(tp.get("branch_count").unwrap_or(&Json::Null)),
                ip(tp.get("branch_horizontal_length").unwrap_or(&Json::Null)),
                ip(tp.get("branch_start_offset_from_top").unwrap_or(&Json::Null)),
                ip(tp.get("branch_end_offset_from_top").unwrap_or(&Json::Null)),
            ) else {
                return bad("tree-ch-fields");
            };
            // secondBranchStartOffsetFromTop = UniformInt.of(min, max-1) — the
            // engine derives it from the primary uniform's bounds
            if !matches!(so, IP::Uniform { .. }) {
                return bad("tree-ch-start-uniform");
            }
            trunk.ch_branch_count = cnt;
            trunk.ch_branch_hor_len = hl;
            trunk.ch_branch_start_off = so;
            trunk.ch_branch_end_off = eo;
        }
        _ => {}
    }
    let fp = match c.get("foliage_placer") {
        Some(p) => p,
        None => return bad("tree-foliage-placer"),
    };
    let fty = match fp.get("type").and_then(|v| v.as_str()).unwrap_or("") {
        "minecraft:blob_foliage_placer" => FoliageTy::Blob,
        "minecraft:fancy_foliage_placer" => FoliageTy::Fancy,
        "minecraft:bush_foliage_placer" => FoliageTy::Bush,
        "minecraft:spruce_foliage_placer" => FoliageTy::Spruce,
        "minecraft:pine_foliage_placer" => FoliageTy::Pine,
        "minecraft:mega_pine_foliage_placer" => FoliageTy::MegaPine,
        "minecraft:acacia_foliage_placer" => FoliageTy::Acacia,
        "minecraft:jungle_foliage_placer" | "minecraft:mega_jungle_foliage_placer" => FoliageTy::MegaJungle,
        "minecraft:dark_oak_foliage_placer" => FoliageTy::DarkOak,
        "minecraft:random_spread_foliage_placer" => FoliageTy::RandomSpread,
        "minecraft:cherry_foliage_placer" => FoliageTy::Cherry,
        _ => return bad("tree-foliage-ty"),
    };
    let (radius, offset) = match foliage_parts(fp) {
        Some(v) => v,
        None => return bad("tree-foliage-parts"),
    };
    let mut fol = FoliageCfg {
        ty: fty,
        radius,
        offset,
        fixed_height: fp.get("height").and_then(|v| v.as_i64()).unwrap_or(0) as i32,
        prov_height: IP::Constant(0),
        leaf_attempts: fp.get("leaf_placement_attempts").and_then(|v| v.as_i64()).unwrap_or(0) as i32,
        wide_bottom_hole: fp.get("wide_bottom_layer_hole_chance").and_then(|v| v.as_f64()).unwrap_or(0.0) as f32,
        corner_hole: fp.get("corner_hole_chance").and_then(|v| v.as_f64()).unwrap_or(0.0) as f32,
        hanging_leaves: fp.get("hanging_leaves_chance").and_then(|v| v.as_f64()).unwrap_or(0.0) as f32,
        hanging_ext: fp.get("hanging_leaves_extension_chance").and_then(|v| v.as_f64()).unwrap_or(0.0) as f32,
    };
    match fty {
        FoliageTy::Spruce | FoliageTy::Pine | FoliageTy::MegaPine | FoliageTy::RandomSpread | FoliageTy::Cherry => {
            let key = match fty {
                FoliageTy::Spruce => "trunk_height",
                FoliageTy::MegaPine => "crown_height",
                FoliageTy::RandomSpread => "foliage_height",
                _ => "height",
            };
            match ip(fp.get(key).unwrap_or(&Json::Null)) {
                Some(h) => fol.prov_height = h,
                None => return bad("tree-fol-height"),
            }
        }
        _ => {}
    }
    if matches!(fty, FoliageTy::RandomSpread) && fol.leaf_attempts <= 0 {
        return bad("tree-fol-attempts");
    }
    let Some(Some(trunk_provider)) = c.get("trunk_provider").map(decode_state_provider) else {
        return bad("tree-trunk-provider");
    };
    let Some(Some(foliage_provider)) = c.get("foliage_provider").map(decode_state_provider) else {
        return bad("tree-foliage-provider");
    };
    let Some(Some(dirt_provider)) = c
        .get("dirt_provider")
        // 26.3 renamed dirt_provider -> below_trunk_provider (TreeConfiguration)
        .or_else(|| c.get("below_trunk_provider"))
        .map(decode_state_provider)
    else {
        return bad("tree-dirt-provider");
    };
    let ms = match c.get("minimum_size") {
        Some(m) => m,
        None => return bad("tree-minsize"),
    };
    let (minimum_size, min_clipped) = match ms.get("type").and_then(|v| v.as_str()).unwrap_or("") {
        "minecraft:two_layers_feature_size" => {
            let mc = ms.get("min_clipped_height").and_then(|v| v.as_i64()).map(|v| v as i32);
            (
                MinSize::TwoLayers {
                    limit: ms.get("limit").and_then(|v| v.as_i64()).unwrap_or(1) as i32,
                    lower: ms.get("lower_size").and_then(|v| v.as_i64()).unwrap_or(0) as i32,
                    upper: ms.get("upper_size").and_then(|v| v.as_i64()).unwrap_or(1) as i32,
                },
                mc,
            )
        }
        "minecraft:three_layers_feature_size" => {
            let mc = ms.get("min_clipped_height").and_then(|v| v.as_i64()).map(|v| v as i32);
            (
                MinSize::ThreeLayers {
                    limit: ms.get("limit").and_then(|v| v.as_i64()).unwrap_or(1) as i32,
                    lower: ms.get("lower_size").and_then(|v| v.as_i64()).unwrap_or(0) as i32,
                    middle: ms.get("middle_size").and_then(|v| v.as_i64()).unwrap_or(1) as i32,
                    upper: ms.get("upper_size").and_then(|v| v.as_i64()).unwrap_or(1) as i32,
                    upper_limit: ms.get("upper_limit").and_then(|v| v.as_i64()).unwrap_or(1) as i32,
                },
                mc,
            )
        }
        _ => return bad("tree-minsize-ty"),
    };
    let mut root_placer = None;
    if let Some(rp) = c.get("root_placer") {
        let rty = rp.get("type").and_then(|v| v.as_str()).unwrap_or("");
        if rty != "minecraft:mangrove_root_placer" {
            return bad("tree-root-ty");
        }
        let Some(off) = ip(rp.get("trunk_offset_y").unwrap_or(&Json::Null)) else {
            return bad("tree-root-off");
        };
        let Some(root_provider) = decode_state_provider(rp.get("root_provider").unwrap_or(&Json::Null)) else {
            return bad("tree-root-provider");
        };
        let above_root = match rp.get("above_root_placement") {
            Some(a) => {
                let Some(p) = decode_state_provider(a.get("above_root_provider").unwrap_or(&Json::Null)) else {
                    return bad("tree-root-above-provider");
                };
                let Some(ch) = a.get("above_root_placement_chance").and_then(|v| v.as_f64()) else {
                    return bad("tree-root-above-chance");
                };
                Some((p, ch as f32))
            }
            None => None,
        };
        let mp = match rp.get("mangrove_root_placement") {
            Some(m) => m,
            None => return bad("tree-root-mangrove"),
        };
        let Some(can_grow_through) = mp.get("can_grow_through").and_then(decode_grow_set) else {
            return bad("tree-root-grow");
        };
        let Some(muddy_roots_in) = mp.get("muddy_roots_in").and_then(decode_grow_set) else {
            return bad("tree-root-muddy");
        };
        let Some(muddy_roots_provider) = decode_state_provider(mp.get("muddy_roots_provider").unwrap_or(&Json::Null))
        else {
            return bad("tree-root-muddy-provider");
        };
        root_placer = Some(RootCfg {
            trunk_offset_y: off,
            root_provider,
            above_root,
            max_root_width: mp.get("max_root_width").and_then(|v| v.as_i64()).unwrap_or(8) as i32,
            max_root_length: mp.get("max_root_length").and_then(|v| v.as_i64()).unwrap_or(15) as i32,
            random_skew_chance: mp.get("random_skew_chance").and_then(|v| v.as_f64()).unwrap_or(0.0) as f32,
            can_grow_through,
            muddy_roots_in,
            muddy_roots_provider,
        });
    }
    let mut decorators = Vec::new();
    if let Some(arr) = c.get("decorators").and_then(|v| v.as_arr()) {
        for d in arr {
            let dt = d.get("type").and_then(|v| v.as_str()).unwrap_or("");
            let dec = match dt {
                "minecraft:leave_vine" => match d.get("probability").and_then(|v| v.as_f64()) {
                    Some(p) => TreeDeco::LeaveVine(p as f32),
                    None => return bad("tree-dec-leavevine"),
                },
                "minecraft:trunk_vine" => TreeDeco::TrunkVine,
                "minecraft:beehive" => match d.get("probability").and_then(|v| v.as_f64()) {
                    Some(p) => TreeDeco::Beehive(p as f32),
                    None => return bad("tree-dec-beehive"),
                },
                "minecraft:cocoa" => match d.get("probability").and_then(|v| v.as_f64()) {
                    Some(p) => TreeDeco::Cocoa(p as f32),
                    None => return bad("tree-dec-cocoa"),
                },
                "minecraft:alter_ground" => {
                    match decode_state_provider(d.get("provider").unwrap_or(&Json::Null)) {
                        Some(p) => TreeDeco::AlterGround(p),
                        None => return bad("tree-dec-alterground"),
                    }
                }
                "minecraft:attached_to_logs" => {
                    let (Some(prob), Some(provider), Some(dirs)) = (
                        d.get("probability").and_then(|v| v.as_f64()),
                        decode_state_provider(d.get("block_provider").unwrap_or(&Json::Null)),
                        d.get("directions").and_then(decode_dirs),
                    ) else {
                        return bad("tree-dec-atl");
                    };
                    TreeDeco::AttachedToLogs { probability: prob as f32, provider, dirs }
                }
                "minecraft:attached_to_leaves" => {
                    let (Some(prob), Some(excl_xz), Some(excl_y), Some(provider), Some(req_empty), Some(dirs)) = (
                        d.get("probability").and_then(|v| v.as_f64()),
                        d.get("exclusion_radius_xz").and_then(|v| v.as_i64()),
                        d.get("exclusion_radius_y").and_then(|v| v.as_i64()),
                        decode_state_provider(d.get("block_provider").unwrap_or(&Json::Null)),
                        d.get("required_empty_blocks").and_then(|v| v.as_i64()),
                        d.get("directions").and_then(decode_dirs),
                    ) else {
                        return bad("tree-dec-atlv");
                    };
                    TreeDeco::AttachedToLeaves {
                        probability: prob as f32,
                        excl_xz: excl_xz as i32,
                        excl_y: excl_y as i32,
                        provider,
                        req_empty: req_empty as i32,
                        dirs,
                    }
                }
                "minecraft:place_on_ground" => {
                    let (Some(tries), Some(radius), Some(height), Some(provider)) = (
                        d.get("tries").and_then(|v| v.as_i64()),
                        d.get("radius").and_then(|v| v.as_i64()),
                        d.get("height").and_then(|v| v.as_i64()),
                        decode_state_provider(d.get("block_state_provider").unwrap_or(&Json::Null)),
                    ) else {
                        return bad("tree-dec-pog");
                    };
                    TreeDeco::PlaceOnGround { tries: tries as i32, radius: radius as i32, height: height as i32, provider }
                }
                "minecraft:pale_moss" => {
                    let (Some(leaves), Some(trunk), Some(ground)) = (
                        d.get("leaves_probability").and_then(|v| v.as_f64()),
                        d.get("trunk_probability").and_then(|v| v.as_f64()),
                        d.get("ground_probability").and_then(|v| v.as_f64()),
                    ) else {
                        return bad("tree-dec-palemoss");
                    };
                    TreeDeco::PaleMoss { leaves: leaves as f32, trunk: trunk as f32, ground: ground as f32 }
                }
                "minecraft:creaking_heart" => match d.get("probability").and_then(|v| v.as_f64()) {
                    Some(p) => TreeDeco::CreakingHeart(p as f32),
                    None => return bad("tree-dec-creaking"),
                },
                _ => return bad("tree-dec-ty"),
            };
            decorators.push(dec);
        }
    }
    FeatureCfg::Tree(TreeCfg {
        trunk_provider,
        trunk_placer: trunk,
        foliage_provider,
        foliage_placer: fol,
        root_placer,
        dirt_provider,
        minimum_size,
        min_clipped,
        decorators,
        ignore_vines: c.get("ignore_vines").and_then(|v| v.as_bool()).unwrap_or(false),
        force_dirt: c.get("force_dirt").and_then(|v| v.as_bool()).unwrap_or(false),
    })
}

fn decode_vegetation_patch_cfg(c: &Json, waterlogged: bool) -> FeatureCfg {
    let Some(tag) = c.get("replaceable").and_then(|v| v.as_str()) else {
        return FeatureCfg::Unsupported("vp-replaceable");
    };
    let Some(tag) = tag.strip_prefix('#') else {
        return FeatureCfg::Unsupported("vp-replaceable-tag");
    };
    let Some(Some(ground_state)) = c.get("ground_state").map(decode_state_provider) else {
        return FeatureCfg::Unsupported("vp-ground");
    };
    // vegetation_feature: a PLACED feature ref (string or {"feature": ...})
    let vf = match c.get("vegetation_feature") {
        Some(v) => match v.as_str() {
            Some(s) => s.to_string(),
            None => match v.get("feature").and_then(|f| f.as_str()) {
                Some(s) => s.to_string(),
                None => return FeatureCfg::Unsupported("vp-veg"),
            },
        },
        None => return FeatureCfg::Unsupported("vp-veg"),
    };
    let ceiling = match c.get("surface").and_then(|v| v.as_str()) {
        Some("ceiling") => true,
        Some("floor") => false,
        _ => return FeatureCfg::Unsupported("vp-surface"),
    };
    let (Some(depth), Some(vr), Some(xz_radius)) = (
        c.get("depth").and_then(decode_int_provider),
        c.get("vertical_range").and_then(|v| v.as_i64()),
        c.get("xz_radius").and_then(decode_int_provider),
    ) else {
        return FeatureCfg::Unsupported("vp-fields");
    };
    FeatureCfg::VegetationPatch(VegetationPatchCfg {
        replaceable: tag.to_string(),
        ground_state,
        vegetation_feature: vf,
        ceiling,
        depth,
        extra_bottom_chance: c.get("extra_bottom_block_chance").and_then(|v| v.as_f64()).unwrap_or(0.0) as f32,
        vertical_range: vr as i32,
        vegetation_chance: c.get("vegetation_chance").and_then(|v| v.as_f64()).unwrap_or(0.0) as f32,
        xz_radius,
        extra_edge_chance: c.get("extra_edge_column_chance").and_then(|v| v.as_f64()).unwrap_or(0.0) as f32,
        waterlogged,
    })
}

/// Decode an inline placed-feature JSON, registering it (and any nested inline
/// configured feature) into the registry under synthetic `$`-names. `fj` is a
/// placed feature: a plain string ref, or {"feature": ref|inline-cfg,
/// "placement": [...]}. Returns success.
pub fn decode_inline_placed(name: &str, fj: &Json, reg: &mut FeatureRegistry) -> bool {
    if let Some(s) = fj.as_str() {
        reg.placed.insert(name.to_string(), PlacedDef { feature: s.to_string(), placement: Vec::new() });
        return true;
    }
    let feature = match fj.get("feature") {
        Some(o) if o.as_str().is_some() => o.as_str().unwrap().to_string(),
        Some(o) if o.get("type").and_then(|v| v.as_str()).is_some() => {
            let cfg_name = format!("{name}$/cfg");
            let cfg = decode_configured_feature(&cfg_name, o, reg);
            if matches!(cfg, FeatureCfg::Unsupported(_)) {
                return false;
            }
            reg.configured.insert(cfg_name.clone(), cfg);
            cfg_name
        }
        _ => return false,
    };
    let mut placement = Vec::new();
    if let Some(arr) = fj.get("placement").and_then(|v| v.as_arr()) {
        for e in arr {
            let m = decode_placement_modifier(e);
            if matches!(m, Mod::Unsupported(_)) {
                return false;
            }
            placement.push(m);
        }
    }
    reg.placed.insert(name.to_string(), PlacedDef { feature, placement });
    true
}

pub fn decode_registry(
    configured: impl Iterator<Item = (String, String)>, // name -> json text
    placed: impl Iterator<Item = (String, String)>,
) -> FeatureRegistry {
    let mut reg = FeatureRegistry {
        placed: HashMap::new(),
        configured: HashMap::new(),
        unsupported_placed: 0,
        unsupported_configured: 0,
        total_placed: 0,
        total_configured: 0,
    };
    for (name, text) in configured {
        reg.total_configured += 1;
        match json::parse(&text) {
            Ok(j) => {
                let cfg = decode_configured_feature(&name, &j, &mut reg);
                if matches!(cfg, FeatureCfg::Unsupported(_)) {
                    reg.unsupported_configured += 1;
                }
                reg.configured.insert(name, cfg);
            }
            Err(_) => {
                reg.unsupported_configured += 1;
            }
        }
    }
    for (name, text) in placed {
        reg.total_placed += 1;
        match json::parse(&text) {
            Ok(j) => {
                // placed features carry a string configured-ref OR an inline
                // configured object; the inline form registers under
                // synthetic $-names via decode_inline_placed (same protocol
                // as random_patch inners). Previously inline objects were
                // DROPPED here, which forced every such placed feature into
                // the hybrid delegate (Terralith split/*, ~77 entries).
                let inline = j.get("feature").and_then(|v| v.as_str()).is_none()
                    && j.get("feature").is_some();
                // CRUS_DECO_NO_INLINE=1: A/B gate — inline placed stay dropped
                // (delegate), restoring the pre-cont56 registry shape.
                if inline && std::env::var("CRUS_DECO_NO_INLINE").as_deref() != Ok("1") {
                    if !decode_inline_placed(name.as_str(), &j, &mut reg) {
                        reg.unsupported_placed += 1;
                    }
                    continue;
                }
                let feature = match j.get("feature").and_then(|v| v.as_str()) {
                    Some(f) => f.to_string(),
                    None => {
                        reg.unsupported_placed += 1;
                        continue;
                    }
                };
                let mut placement = Vec::new();
                let mut bad = false;
                if let Some(arr) = j.get("placement").and_then(|v| v.as_arr()) {
                    for e in arr {
                        let m = decode_placement_modifier(e);
                        if matches!(m, Mod::Unsupported(_)) {
                            bad = true;
                        }
                        placement.push(m);
                    }
                }
                if bad {
                    reg.unsupported_placed += 1;
                }
                reg.placed.insert(name, PlacedDef { feature, placement });
            }
            Err(_) => {
                reg.unsupported_placed += 1;
            }
        }
    }
    reg
}

#[cfg(test)]
mod tests {
    use super::*;

    /// cont-58: bare ids in matching_blocks/matching_fluids/block_match MUST
    /// resolve to the minecraft namespace (vanilla ResourceLocation.parse
    /// default-namespace semantics). Regression: terralith pillar filters
    /// wrote ["minecraft:air", "water"] — "water" never matched the snapshot
    /// block key "minecraft:water", silently dropping water hits vs vanilla.
    #[test]
    fn bare_ids_normalize_to_minecraft() {
        let j = crate::json::parse(
            r#"{"type":"minecraft:matching_blocks","blocks":["minecraft:air","water"],"offset":[-1,-4,0]}"#,
        )
        .expect("parse");
        let p = decode_predicate(&j).expect("decode");
        match p {
            BlockPredicate::MatchingBlocks { ids, off } => {
                assert_eq!(ids, vec!["minecraft:air".to_string(), "minecraft:water".to_string()]);
                assert_eq!(off, (-1, -4, 0));
            }
            _ => panic!("wrong predicate"),
        }
        // single-string form + fluids
        let j2 = crate::json::parse(
            r#"{"type":"minecraft:matching_fluids","fluids":"lava"}"#,
        )
        .expect("parse");
        match decode_predicate(&j2).expect("decode") {
            BlockPredicate::MatchingFluids { ids, .. } => {
                assert_eq!(ids, vec!["minecraft:lava".to_string()]);
            }
            _ => panic!("wrong predicate"),
        }
        // already-namespaced ids pass through untouched
        let j3 = crate::json::parse(
            r#"{"type":"minecraft:block_match","block":"terralith:crypt_stone"}"#,
        )
        .expect("parse");
        match decode_rule_test(&j3).expect("decode") {
            RuleTest::BlockMatch(b) => assert_eq!(b, "terralith:crypt_stone"),
            _ => panic!("wrong rule test"),
        }
    }

    /// Decode the REAL dptt packs (Tectonic+Terralith) and report vanilla-subset coverage.
    /// Packs extracted to /tmp/dptt_packs (see worklog); test skips gracefully if absent.
    #[test]
    fn real_pack_coverage() {
        let root = std::path::Path::new("/tmp/dptt_packs");
        if !root.exists() {
            eprintln!("packs not extracted — skipping");
            return;
        }
        let mut configured: Vec<(String, String)> = Vec::new();
        let mut placed: Vec<(String, String)> = Vec::new();
        for pack in ["tectonic", "terralith"] {
            for kind_dir in ["configured_feature", "placed_feature"] {
                let base = root.join(pack).join("data").join(pack).join("worldgen").join(kind_dir);
                if kind_dir == "configured_feature" {
                    collect_json(&base, &mut configured);
                } else {
                    collect_json(&base, &mut placed);
                }
            }
        }
        eprintln!("collected: {} configured, {} placed files", configured.len(), placed.len());
        assert!(configured.len() > 400, "too few configured files found");
        assert!(placed.len() > 500, "too few placed files found");
        let n_cfg = configured.len();
        let n_pl = placed.len();
        let reg = decode_registry(configured.into_iter(), placed.into_iter());
        eprintln!(
            "CONFIGURED: {}/{} decoded, {} unsupported",
            reg.total_configured - reg.unsupported_configured,
            reg.total_configured,
            reg.unsupported_configured
        );
        eprintln!(
            "PLACED: {}/{} fully supported ({} with some unsupported modifier)",
            reg.total_placed - reg.unsupported_placed,
            reg.total_placed,
            reg.unsupported_placed
        );
        // F1 scope: only 5 configured types are natively placeable; every FILE must still
        // classify (Unsupported is a valid classification). Assert supported F1 subset:
        let supported_cfg = reg.configured.values()
            .filter(|c| !matches!(c, FeatureCfg::Unsupported(_)))
            .count();
        eprintln!("F1 supported configured: {}", supported_cfg);
        assert!(supported_cfg >= 50, "F1 configured subset unexpectedly small: {}", supported_cfg);
        assert!(reg.total_placed == n_pl, "registry drop");
        assert!(reg.total_configured == n_cfg, "registry drop");
        // spot-check a known decoded feature
        let ice = reg.placed.get("tectonic:underground_river/ice");
        assert!(ice.is_some(), "tectonic:underground_river/ice must decode");
    }

    fn collect_json(dir: &std::path::Path, out: &mut Vec<(String, String)>) {
        let Ok(rd) = std::fs::read_dir(dir) else { return };
        for e in rd.flatten() {
            let p = e.path();
            if p.is_dir() {
                collect_json(&p, out);
            } else if p.extension().map(|x| x == "json").unwrap_or(false) {
                if let Ok(text) = std::fs::read_to_string(&p) {
                    let rel = p.to_string_lossy();
                    let name = rel.rsplit_once("/worldgen/").map(|(_, r)| r)
                        .unwrap_or(&rel)
                        .trim_end_matches(".json")
                        .to_string();
                    let name = name
                        .trim_start_matches("configured_feature/")
                        .trim_start_matches("placed_feature/")
                        .to_string();
                    let name = format!("{}:{}", pack_ns(&rel), name);
                    out.push((name, text));
                }
            }
        }
    }

    fn pack_ns(rel: &str) -> String {
        // .../data/<ns>/worldgen/... -> <ns>
        let parts: Vec<&str> = rel.split('/').collect();
        if let Some(i) = parts.iter().position(|&p| p == "data") {
            return parts.get(i + 1).map(|s| s.to_string()).unwrap_or_default();
        }
        String::new()
    }
}

/// cont-56c: the 26.3 vanilla feature set (flat-schema JSONs normalized to
/// the legacy {type,config} shape by scripts/extract_features263.py) parsed
/// through the SAME strict loader. This test MEASURES schema drift: every
/// Unsupported entry is a 26.3 dialect item the F-263 dialect layer must
/// learn. Baseline numbers are printed, not asserted — the worklist drives
/// the next iterations; totals are asserted so regeneration breakage is loud.
#[test]
fn vanilla263_registry_parses() {
    let reg = decode_registry(
        crate::features_vanilla_data263::VANILLA_CONFIGURED_263
            .iter()
            .map(|(n, t)| (n.to_string(), t.to_string())),
        crate::features_vanilla_data263::VANILLA_PLACED_263
            .iter()
            .map(|(n, t)| (n.to_string(), t.to_string())),
    );
    assert_eq!(reg.total_configured, 234, "26.3 configured feature count");
    assert_eq!(reg.total_placed, 273, "26.3 placed feature count");

    let mut bad_cfg: Vec<String> = reg
        .configured
        .iter()
        .filter_map(|(n, c)| match c {
            FeatureCfg::Unsupported(r) => Some(format!("{n}: {r}")),
            _ => None,
        })
        .collect();
    bad_cfg.sort();
    println!(
        "26.3 configured unsupported {}/{}:",
        reg.unsupported_configured, reg.total_configured
    );
    for b in &bad_cfg {
        println!("  {b}");
    }
    let mut bad_pl: Vec<String> = reg
        .placed
        .iter()
        .filter_map(|(n, p)| {
            let r = p
                .placement
                .iter()
                .find_map(|m| match m {
                    Mod::Unsupported(r) => Some(*r),
                    _ => None,
                })
                .or_else(|| {
                    if p.feature.is_empty() {
                        Some("feature-ref-missing")
                    } else {
                        None
                    }
                })?;
            Some(format!("{n}: {r}"))
        })
        .collect();
    bad_pl.sort();
    println!(
        "26.3 placed unsupported {}/{}:",
        reg.unsupported_placed, reg.total_placed
    );
    for b in &bad_pl {
        println!("  {b}");
    }
}
