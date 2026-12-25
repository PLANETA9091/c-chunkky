//! Features FFI (stage F1): registry boot over JNI, decoStates/decoSetIds handshake,
//! decoRunFeature entry (one placed feature per call, exact seeding protocol).
//!
//! Java order: decoAddConfigured(name,json)* -> decoAddPlaced(name,json)* -> decoSeal
//! -> decoStates -> decoSetIds(short[]) -> per chunk: decoRunFeature(name, index, step)
//! -> apply returned ops with ensureCanWrite(3x3) semantics.

use crate::features_json::{decode_registry, FeatureRegistry};
use crate::features_place::{place_placed, DecoOp, PlaceCtx};
use crate::features_placement::BlockPos;
use crate::features_rng::WorldgenRandom;

pub struct DecoState {
    pub reg: FeatureRegistry,
    /// distinct state strings, first-appearance order (decoStates/decoSetIds handshake)
    pub states: Vec<String>,
    pub state_index: std::collections::HashMap<String, u16>,
    /// cont-218: content-addressed sid probe (FxHash -> verify -> sid). Built
    /// once at seal(); serves PlaceCtx.sid_of on the 1.5M-op write path
    /// (~15ns/op vs the ~40ns SipHash map probe).
    pub sid_table: SidTable,
    /// per-state flag byte (bit0=isAir, bit1=blocksMotion) — decoSetFlags
    /// handshake, filled by Java from the resolved BlockStates at boot; feeds
    /// the WG heightmap update-on-write (vanilla Heightmap.update semantics)
    pub state_flags: std::sync::Mutex<Vec<u8>>,
    /// placed name -> uid (vanilla topFeature identity for BiomeFilter)
    pub uid_index: std::collections::HashMap<String, u32>,
    /// cont-218: placed_fully_supported verdict memo (the registry is frozen
    /// after seal, so the walk answer per placed name is immutable; the batch
    /// delegate gate runs it 38k times/window). Mutex (DecoShared is
    /// Send+Sync — the bridge embeds DecoState); per-DecoState = per-world —
    /// no cross-registry poisoning. String-keyed (get Borrow<str>).
    pub support_memo:
        std::sync::Mutex<std::collections::HashMap<String, bool>>,
}

/// cont-218: flat open-addressing hash table over the decoStates strings.
/// Slots hold (hash, ptr, len, sid); the probe verifies len + bytes against
/// the registry string (stable storage — the strings live in DecoState.states
/// for the process lifetime), so the answer is EXACT even on hash collisions.
/// An empty table answers None (the PlaceCtx falls back to state_index —
/// identical results, mocks/tests keep the old behavior).
pub struct SidTable {
    mask: u32,
    slots: Vec<(u64, usize, u32, u16)>,
}

impl SidTable {
    pub fn build(idx: &std::collections::HashMap<String, u16>) -> Self {
        let n = idx.len();
        if n == 0 {
            return SidTable { mask: 0, slots: Vec::new() };
        }
        let cap = (n * 2).next_power_of_two();
        let mut slots = vec![(0u64, 0usize, 0u32, 0u16); cap];
        let mask = (cap - 1) as u32;
        for (s, &sid) in idx {
            let h = sid_fx(s);
            let mut i = (h as u32) & mask;
            while slots[i as usize].0 != 0 {
                i = (i + 1) & mask;
            }
            slots[i as usize] = (h ^ 0x9E37_79B9_7F4A_7C15, s.as_ptr() as usize, s.len() as u32, sid);
        }
        SidTable { mask, slots }
    }

    #[inline]
    pub fn get(&self, s: &str) -> Option<u16> {
        if self.slots.is_empty() {
            return None;
        }
        let h = sid_fx(s) ^ 0x9E37_79B9_7F4A_7C15;
        let mut i = (h as u32) & self.mask;
        loop {
            let slot = &self.slots[i as usize];
            if slot.0 == 0 {
                return None;
            }
            if slot.0 == h && slot.2 as usize == s.len() {
                let stored = unsafe {
                    std::slice::from_raw_parts(slot.1 as *const u8, slot.2 as usize)
                };
                if stored == s.as_bytes() {
                    return Some(slot.3);
                }
            }
            i = (i + 1) & self.mask;
        }
    }
}

/// process-wide empty table (mocks/tests: state_index fallback answers, the
/// legacy semantics verbatim)
pub static EMPTY_SID: SidTable = SidTable { mask: 0, slots: Vec::new() };

/// FxHash-64 over bytes (the same multiplier family as OvHasher — no SipHash).
#[inline]
fn sid_fx(s: &str) -> u64 {
    const M: u64 = 0x517C_C1B7_2722_0A95;
    let mut h = 0u64;
    for b in s.as_bytes() {
        h = (h.rotate_left(5) ^ (*b as u64)).wrapping_mul(M);
    }
    h
}

impl DecoState {
    /// uid_order = the featuresPerStep flattened order (DecoCtx.uid_names):
    /// BiomeFilter uids must live in the SAME space the bridge maps back to
    /// names (JniLevel receives exactly this slice).
    pub fn seal(mut reg: FeatureRegistry, uid_order: &[String]) -> Self {
        let mut states = Vec::new();
        let mut idx = std::collections::HashMap::new();
        // deterministic order: sorted configured names (JSON maps are ordered in our parser)
        let mut cfg_names: Vec<&String> = reg.configured.keys().collect();
        cfg_names.sort();
        for name in cfg_names {
            index_states_cfg(&reg.configured[name], &mut states, &mut idx);
        }
        let mut uid_index = std::collections::HashMap::new();
        for (i, n) in uid_order.iter().enumerate() {
            uid_index.insert(n.clone(), i as u32);
        }
        // flags arrive via decoSetFlags after the Java side resolves the
        // states; until then the update-on-write is a no-op (unknown state)
        let state_flags = std::sync::Mutex::new(vec![0u8; states.len()]);
        let sid_table = SidTable::build(&idx);
        DecoState {
            reg,
            states,
            state_index: idx,
            sid_table,
            state_flags,
            uid_index,
            support_memo: Default::default(),
        }
    }
}

fn note(s: &str, states: &mut Vec<String>, idx: &mut std::collections::HashMap<String, u16>) {
    if !s.starts_with("ROTATED\0") && !idx.contains_key(s) {
        idx.insert(s.to_string(), states.len() as u16);
        states.push(s.to_string());
    }
    if let Some(inner) = s.strip_prefix("ROTATED\0") {
        note(inner, states, idx);
    }
}

fn index_states_cfg(
    cfg: &crate::features_json::FeatureCfg,
    states: &mut Vec<String>,
    idx: &mut std::collections::HashMap<String, u16>,
) {
    use crate::features_json::{FeatureCfg as FC, StateSrc as SS};
    match cfg {
        FC::SimpleBlock { place, .. } => index_state_src(place, states, idx),
        FC::ReplaceBlock { targets } => {
            for (_, src) in targets {
                index_state_src(src, states, idx);
            }
        }
        FC::Ore { targets, .. } | FC::ScatteredOre { targets, .. } => {
            for (_, st) in targets {
                note(st, states, idx);
            }
        }
        FC::Disk { provider, .. } => index_state_src(provider, states, idx),
        FC::Tree(t) => index_tree_states(t, states, idx),
        FC::VegetationPatch(v) => index_state_src(&v.ground_state, states, idx),
        FC::NetherrackReplaceBlobs { state, .. } => note(state, states, idx),
        FC::Spring { state, .. } => note(state, states, idx),
        FC::BlockPile { state_provider } => index_state_src(state_provider, states, idx),
        FC::Seagrass { .. } => {
            note("minecraft:seagrass", states, idx);
            note("minecraft:tall_seagrass[half=lower]", states, idx);
            note("minecraft:tall_seagrass[half=upper]", states, idx);
        }
        FC::Kelp => {
            for age in 20..=23 {
                note(&format!("minecraft:kelp[age={age}]"), states, idx);
            }
            note("minecraft:kelp_plant", states, idx);
        }
        FC::MonsterRoom => {
            note("minecraft:cave_air", states, idx);
            note("minecraft:cobblestone", states, idx);
            note("minecraft:mossy_cobblestone", states, idx);
            note("minecraft:spawner", states, idx);
            for facing in ["north", "south", "east", "west"] {
                note(
                    &format!("minecraft:chest[facing={facing},type=single,waterlogged=false]"),
                    states,
                    idx,
                );
            }
        }
        FC::FreezeTopLayer => {
            // SnowAndFreezeFeature writes; the snowy-rewrite target states
            // are registered explicitly (the rewrite op only fires when the
            // rewritten state is in the table — features_place.rs)
            note("minecraft:ice", states, idx);
            note("minecraft:snow", states, idx);
            note("minecraft:grass_block[snowy=true]", states, idx);
            note("minecraft:mycelium[snowy=true]", states, idx);
        }
        FC::UnderwaterMagma { .. } => {
            note("minecraft:magma_block", states, idx);
        }
        FC::Vines => {
            // one face set, others false — canonical property order (block def):
            // east, north, south, up, west
            for face in ["east", "north", "south", "up", "west"] {
                let mut kv = Vec::new();
                for f in ["east", "north", "south", "up", "west"] {
                    kv.push(format!("{f}={}", if f == face { "true" } else { "false" }));
                }
                note(&format!("minecraft:vine[{}]", kv.join(",")), states, idx);
            }
        }
        FC::BlockColumn { layers, .. } => {
            for (_hp, sp) in layers {
                index_state_src(sp, states, idx);
                // RandomizedInt result variants (cave_vines age 23..25 etc.)
                index_randint_variants(sp, states, idx);
            }
        }
        FC::RootSystem { root_state, hanging_root_state, .. } => {
            index_state_src(root_state, states, idx);
            index_state_src(hanging_root_state, states, idx);
        }
        FC::FallenTree { trunk, stump_decos, log_decos, .. } => {
            index_state_src(trunk, states, idx);
            for d in stump_decos.iter().chain(log_decos.iter()) {
                if let crate::features_json::TreeDeco::AttachedToLogs { provider, .. } = d {
                    index_state_src(provider, states, idx);
                }
            }
        }
        FC::Speleothem { base_block, pointed_block, .. } => {
            note(base_block, states, idx);
            // every thickness/direction/waterlogged combination the column
            // builder can write (canonical alphabetical property order)
            for th in ["base", "frustum", "middle", "tip", "tip_merge"] {
                for td in ["down", "up"] {
                    for wl in ["false", "true"] {
                        note(
                            &format!("{pointed_block}[thickness={th},tip_direction={td},waterlogged={wl}]"),
                            states,
                            idx,
                        );
                    }
                }
            }
        }
        FC::SpeleothemCluster { base_block, pointed_block, .. } => {
            note("minecraft:water", states, idx);
            note(base_block, states, idx);
            for th in ["base", "frustum", "middle", "tip", "tip_merge"] {
                for td in ["down", "up"] {
                    for wl in ["false", "true"] {
                        note(
                            &format!("{pointed_block}[thickness={th},tip_direction={td},waterlogged={wl}]"),
                            states,
                            idx,
                        );
                    }
                }
            }
        }
        FC::LargeDripstone { .. } => {
            note("minecraft:dripstone_block", states, idx);
        }
        _ => {}
    }
}

/// enumerate every state string a tree can write: providers + leaf distance
/// variants (1..7) + waterlogged variants + decorator fixed states
fn index_tree_states(
    t: &crate::features_json::TreeCfg,
    states: &mut Vec<String>,
    idx: &mut std::collections::HashMap<String, u16>,
) {
    use crate::features_json::StateSrc as SS;
    let mut all: Vec<(&SS, bool)> = vec![
        (&t.trunk_provider, false),
        (&t.foliage_provider, true),
        (&t.dirt_provider, false),
    ];
    if let Some(rp) = &t.root_placer {
        all.push((&rp.root_provider, true));
        all.push((&rp.muddy_roots_provider, true));
        if let Some((ap, _)) = &rp.above_root {
            all.push((ap, true));
        }
    }
    for d in &t.decorators {
        match d {
            crate::features_json::TreeDeco::AlterGround(p)
            | crate::features_json::TreeDeco::AttachedToLogs { provider: p, .. }
            | crate::features_json::TreeDeco::AttachedToLeaves { provider: p, .. }
            | crate::features_json::TreeDeco::PlaceOnGround { provider: p, .. } => {
                all.push((p, false));
            }
            _ => {}
        }
    }
    for (src, is_leaf) in all {
        let mut variants: Vec<String> = Vec::new();
        collect_state_src(src, &mut variants);
        for v in variants {
            note(&v, states, idx);
            if is_leaf {
                for d in 1..=7 {
                    note(&crate::features_tree::set_prop(&v, "distance", &d.to_string()), states, idx);
                }
            }
            // waterlogged=true write variant (root/leaf fluid override)
            note(
                &crate::features_tree::set_prop(&v, "waterlogged", "true"),
                states,
                idx,
            );
        }
    }
    // fixed decorator states
    for s in [
        "minecraft:vine[north=true,east=false,south=false,west=false,up=false]",
        "minecraft:vine[north=false,east=true,south=false,west=false,up=false]",
        "minecraft:vine[north=false,east=false,south=true,west=false,up=false]",
        "minecraft:vine[north=false,east=false,south=false,west=true,up=false]",
        "minecraft:vine[north=false,east=false,south=false,west=false,up=true]",
        "minecraft:bee_nest[facing=south,honey_level=0]",
        "minecraft:pale_hanging_moss[tip=false]",
        "minecraft:pale_hanging_moss[tip=true]",
        "minecraft:creaking_heart[creaking_heart_state=dormant,natural=true]",
    ] {
        note(s, states, idx);
    }
    for age in 0..3 {
        for facing in ["north", "east", "south", "west"] {
            note(
                &format!("minecraft:cocoa[age={},facing={}]", age, facing),
                states,
                idx,
            );
        }
    }
}

fn collect_state_src(
    src: &crate::features_json::StateSrc,
    out: &mut Vec<String>,
) {
    use crate::features_json::StateSrc as SS;
    match src {
        SS::Simple(s) => {
            match s.strip_prefix("ROTATED\0") {
                Some(inner) => out.push(inner.to_string()),
                None => out.push(s.clone()),
            }
        }
        SS::Weighted(list) => {
            for (_, s) in list {
                collect_state_src(&SS::Simple(s.clone()), out);
            }
        }
        SS::RuleBased { fallback, rules } => {
            collect_state_src(fallback, out);
            for (_, then) in rules {
                collect_state_src(then, out);
            }
        }
        SS::RandomizedInt { source, .. } => collect_state_src(source, out),
        SS::Unsupported(_) => {}
    }
}

fn index_state_src(
    src: &crate::features_json::StateSrc,
    states: &mut Vec<String>,
    idx: &mut std::collections::HashMap<String, u16>,
) {
    use crate::features_json::StateSrc as SS;
    match src {
        SS::Simple(s) => note(s, states, idx),
        SS::Weighted(list) => {
            for (_, s) in list {
                note(s, states, idx);
            }
        }
        SS::RuleBased { fallback, rules } => {
            index_state_src(fallback, states, idx);
            for (_, then) in rules {
                index_state_src(then, states, idx);
            }
        }
        SS::RandomizedInt { source, .. } => index_state_src(source, states, idx),
        SS::Unsupported(_) => {}
    }
}

/// RandomizedIntStateProvider emits source-state + property=<value> variants;
/// index every (leaf state x value) combination the provider can produce.
fn index_randint_variants(
    src: &crate::features_json::StateSrc,
    states: &mut Vec<String>,
    idx: &mut std::collections::HashMap<String, u16>,
) {
    use crate::features_json::StateSrc as SS;
    let SS::RandomizedInt { source, property, values } = src else {
        return;
    };
    let mut leaves: Vec<String> = Vec::new();
    collect_leaves(source, &mut leaves);
    for v in randint_values(values) {
        for leaf in &leaves {
            note(
                &crate::features_json::state_set_prop(leaf, property, &v.to_string()),
                states,
                idx,
            );
        }
    }
}

fn collect_leaves(src: &crate::features_json::StateSrc, out: &mut Vec<String>) {
    use crate::features_json::StateSrc as SS;
    match src {
        SS::Simple(s) => out.push(s.clone()),
        SS::Weighted(list) => {
            for (_, s) in list {
                out.push(s.clone());
            }
        }
        SS::RuleBased { fallback, rules } => {
            collect_leaves(fallback, out);
            for (_, then) in rules {
                collect_leaves(then, out);
            }
        }
        SS::RandomizedInt { source, .. } => collect_leaves(source, out),
        SS::Unsupported(_) => {}
    }
}

fn randint_values(v: &crate::features_placement::IntProvider) -> Vec<i32> {
    use crate::features_placement::IntProvider as IP;
    match v {
        IP::Constant(v) => vec![*v],
        IP::Uniform { lo, hi } if hi - lo <= 64 => (*lo..=*hi).collect(),
        IP::BiasedToBottom { lo, hi } if hi - lo <= 64 => (*lo..=*hi).collect(),
        IP::WeightedList { entries } => {
            let mut out = Vec::new();
            for (p, _) in entries.iter() {
                out.extend(randint_values(p));
            }
            out
        }
        IP::Clamped { inner, lo, hi } => randint_values(inner)
            .into_iter()
            .map(|v| v.clamp(*lo, *hi))
            .collect(),
        _ => Vec::new(),
    }
}

/// ops -> caller buffer layout: 6 i32 per op [x, y, z, stateIdx, flags, aux]
pub fn run_feature(
    state: &DecoState,
    level: &dyn crate::features_deco::DecoLevelExt,
    seed: i64,
    chunk_block_x: i32,
    chunk_block_z: i32,
    name: &str,
    index: i32,
    step: i32,
    out: &mut [i32],
) -> usize {
    let mut rng = WorldgenRandom::new();
    let deco = rng.set_decoration_seed(seed, chunk_block_x, chunk_block_z);
    rng.set_feature_seed(deco, index, step);
    // overlay: intra-feature reads must see the feature's own writes (vanilla
    // setBlock is live; ops flush to the region after the feature returns)
    let overlay = crate::features_deco::OverlayLevel::new(level);
    let ctx = PlaceCtx {
        reg: &state.reg,
        level: &overlay,
        center_x: chunk_block_x,
        center_z: chunk_block_z,
        state_index: &state.state_index,
        uid_index: &state.uid_index,
        sid_table: &state.sid_table,
        uid_slot: std::cell::Cell::new(None),
            sid_slot: std::cell::Cell::new(None),
        ore_plan_slot: std::cell::RefCell::new(None),
        };
    let mut ops: Vec<DecoOp> = Vec::new();
    place_placed(&ctx, name, &mut rng, BlockPos::new(chunk_block_x, level.min_y(), chunk_block_z), &mut ops, 0);
    // resolve state strings -> table indices
    let mut n = 0;
    for op in &ops {
        if n * 6 + 5 >= out.len() {
            break;
        }
        out[n * 6] = op.x as i32;
        out[n * 6 + 1] = op.y as i32;
        out[n * 6 + 2] = op.z as i32;
        out[n * 6 + 3] = op.state as i32;
        out[n * 6 + 4] = op.flags as i32;
        out[n * 6 + 5] = op.aux as i32;
        n += 1;
    }
    n
}
