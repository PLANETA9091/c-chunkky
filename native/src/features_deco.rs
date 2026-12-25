//! Features decoration layer (stage F1): level-dependent modifiers, block predicates,
//! biome-info noise, and the first native feature types. Bit-exact with vanilla 1.21.8.
//!
//! Contract: reference/features_contract.md §3-4. Level-free modifier core lives in
//! features_placement.rs (bit-pinned by ChainRef goldens); this module owns everything
//! that needs the 3x3 WorldGenRegion view. The pure variants are re-expanded here with
//! identical RNG order (re-pinned by re-running the same goldens through expand_deco).

use crate::features_placement::BlockPos;
use crate::features_rng::WorldgenRandom;
use crate::noise::ImprovedNoise;
use crate::rng::LegacyRandom;

pub use crate::features_placement::IntProvider;

// ---------------------------------------------------------------------------
// Level abstraction (the 3x3 WorldGenRegion view)
// ---------------------------------------------------------------------------

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum HeightmapTy {
    WorldSurfaceWg,
    WorldSurface,
    OceanFloorWg,
    OceanFloor,
    MotionBlocking,
    MotionBlockingNoLeaves,
}

/// The WorldGenRegion view a feature chain sees during decoration.
/// All heights are already +1 (vanilla WorldGenRegion.getHeight semantics).
pub trait DecoLevel {
    fn min_y(&self) -> i32;
    fn max_y(&self) -> i32;
    /// generator.getSeaLevel() (26.3 WorldGenerationContext); overworld default 63
    fn sea_level(&self) -> i32 {
        63
    }
    fn height(&self, ty: HeightmapTy, x: i32, z: i32) -> i32;
    /// block state id at pos (0 = air); ids are opaque, resolved by the JVM bridge
    fn state(&self, pos: BlockPos) -> u32;
    fn fluid(&self, pos: BlockPos) -> u32;
    /// BiomeFilter: does the biome at pos include the placed feature (by uid)?
    fn biome_has_feature(&self, pos: BlockPos, feature: u32) -> bool;
    /// BlockState.canSurvive(level, pos) — resolved by the JVM bridge
    fn can_survive(&self, state: &str, pos: BlockPos) -> bool;
    /// BlockState.isAir() at pos
    fn is_air(&self, pos: BlockPos) -> bool;
    /// BlockState.is(BlockTags.REPLACEABLE)
    fn is_replaceable(&self, pos: BlockPos) -> bool;
    fn is_solid(&self, pos: BlockPos) -> bool;
    /// BlockState.hasSturdyFace(direction) at pos (dir: 0..6 = down,up,north,south,west,east)
    fn has_sturdy_face(&self, pos: BlockPos, dir: u8) -> bool;
    fn is_outside_build_height(&self, y: i32) -> bool;
}

// ---------------------------------------------------------------------------
// EnvScan column fastpath (cont-60): vertical EnvironmentScanPlacement on a
// snapshot-backed level. Vanilla steps one y at a time testing the target
// (and the allowed gate after each step); on the snapshot level each step
// was 1-3 full point queries (overlay probe + palette decode per predicate).
// The fastpath compiles the predicates to a flag/name tree and answers EVERY
// predicate of a step from ONE snapshot palette decode. Bit-exact by
// construction: the fastpath only engages when the chunk overlay has NO
// entries in the scan window (then the generic loop's per-predicate overlay
// checks all fall through to the same snapshot decode), falls back to the
// generic walk on ANY precondition miss (non-vertical, non-expressible
// predicate, overlay in the window, missing snapshot) BEFORE the first leaf
// fires (the scan is side-effect-free until the hit).
// ---------------------------------------------------------------------------

/// cont-186: CRUS_NOBIOF=1 — the BiomeFilter bisect lane (wall attribution
/// only; bytes diverge by design).
static BIOF_BISECT: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
fn biof_bisect() -> bool {
    *BIOF_BISECT.get_or_init(|| std::env::var("CRUS_NOBIOF").ok().as_deref() == Some("1"))
}


/// Compiled predicate over one snapshot palette entry (flag word + name).
#[derive(Clone, Debug)]
pub enum CFast {
    Const(bool),
    Flag { mask: u16, want: bool },
    /// state_is: any-of exact block names (the snapshot palette name)
    Name(Box<[Box<str>]>),
    /// fluid_is semantics: water/lava flag membership in the id list
    Fluid(Box<[Box<str>]>),
    All(Box<[CFast]>),
    Any(Box<[CFast]>),
    Not(Box<CFast>),
}

impl CFast {
    #[inline]
    pub fn eval(&self, flags: u16, name: Option<&str>) -> bool {
        match self {
            CFast::Const(b) => *b,
            CFast::Flag { mask, want } => (flags & mask != 0) == *want,
            CFast::Name(ids) => match name {
                Some(n) => ids.iter().any(|i| i.as_ref() == n),
                None => false,
            },
            CFast::Fluid(ids) => {
                if flags & crate::features_snap::flags::FLUID_WATER != 0 {
                    ids.iter().any(|i| i.as_ref() == "minecraft:water")
                } else if flags & crate::features_snap::flags::FLUID_LAVA != 0 {
                    ids.iter().any(|i| i.as_ref() == "minecraft:lava")
                } else {
                    false
                }
            }
            CFast::All(v) => v.iter().all(|p| p.eval(flags, name)),
            CFast::Any(v) => v.iter().any(|p| p.eval(flags, name)),
            CFast::Not(p) => !p.eval(flags, name),
        }
    }
}

/// Compile a vanilla predicate to the snapshot-expressible tree. None =
/// predicate touches another position (offset != 0) or needs the bridge
/// (WouldSurvive, Unsupported) — the generic step loop handles it.
pub fn compile_cfast(p: &BlockPredicate) -> Option<CFast> {
    match p {
        BlockPredicate::True => Some(CFast::Const(true)),
        BlockPredicate::AllOf(v) => {
            let mut out = Vec::with_capacity(v.len());
            for q in v {
                out.push(compile_cfast(q)?);
            }
            Some(CFast::All(out.into_boxed_slice()))
        }
        BlockPredicate::AnyOf(v) => {
            let mut out = Vec::with_capacity(v.len());
            for q in v {
                out.push(compile_cfast(q)?);
            }
            Some(CFast::Any(out.into_boxed_slice()))
        }
        BlockPredicate::Not(q) => Some(CFast::Not(Box::new(compile_cfast(q)?))),
        BlockPredicate::MatchingBlocks { ids, off } if *off == (0, 0, 0) => {
            let mut v: Vec<Box<str>> = ids.iter().map(|s| s.as_str().into()).collect();
            v.sort_unstable();
            v.dedup();
            Some(CFast::Name(v.into_boxed_slice()))
        }
        BlockPredicate::MatchingFluids { ids, off } if *off == (0, 0, 0) => {
            let mut v: Vec<Box<str>> = ids.iter().map(|s| s.as_str().into()).collect();
            v.sort_unstable();
            v.dedup();
            Some(CFast::Fluid(v.into_boxed_slice()))
        }
        BlockPredicate::Replaceable => Some(CFast::Flag {
            mask: crate::features_snap::flags::REPLACEABLE,
            want: true,
        }),
        BlockPredicate::Solid => Some(CFast::Flag {
            mask: crate::features_snap::flags::SOLID,
            want: true,
        }),
        BlockPredicate::HasSturdyFace { offset, dir } if *offset == (0, 0, 0) => {
            // ChunkLevel::has_sturdy_face dir mapping (DecoLevel order)
            let bit = match dir {
                0 => crate::features_snap::flags::STURDY_DOWN,
                1 => crate::features_snap::flags::STURDY_UP,
                2 => crate::features_snap::flags::STURDY_N,
                3 => crate::features_snap::flags::STURDY_S,
                4 => crate::features_snap::flags::STURDY_W,
                _ => crate::features_snap::flags::STURDY_E,
            };
            Some(CFast::Flag { mask: bit, want: true })
        }
        _ => None,
    }
}

/// The snapshot-side half of the fastpath (implemented by ChunkLevel —
/// the only level with a palette snapshot + the overlay column index).
pub trait EnvColScan {
    /// true when the chunk overlay has at least one entry in the (x, z)
    /// column within [y0, y1] — the fastpath must bail (overlay writes
    /// change predicate verdicts vs the snapshot).
    fn ov_window_has(&self, x: i32, z: i32, y0: i32, y1: i32) -> bool;
    /// All-compiled-predicate verdict at pos from ONE palette decode.
    /// None = the position is not snapshotted (bail to the generic walk).
    fn step_eval(&self, x: i32, y: i32, z: i32, fast: &CFast) -> Option<bool>;
    fn outside(&self, y: i32) -> bool;
}

/// Run the vertical EnvScan through the snapshot; returns:
/// None            — preconditions failed, run the generic loop instead
/// Some(None)      — scan exhausted without a hit (no leaf)
/// Some(Some(pos)) — hit (the CALLER runs leaf + the modifier chain)
pub fn env_scan_column_fast(
    level: &dyn DecoLevelExt,
    pos: BlockPos,
    dir: u8,
    max_steps: i32,
    target: &BlockPredicate,
    allowed: &Option<BlockPredicate>,
) -> Option<Option<BlockPos>> {
    use std::sync::OnceLock;
    static OFF: OnceLock<bool> = OnceLock::new();
    if *OFF.get_or_init(|| std::env::var("CRUS_DECO_NOENVFAST").ok().as_deref() == Some("1")) {
        return None;
    }
    let cols = level.env_col_scan()?;
    let step = match dir {
        1 => 1,
        _ => -1,
    };
    let ft = compile_cfast(target)?;
    let fa = match allowed {
        Some(a) => compile_cfast(a)?,
        None => CFast::Const(true),
    };
    // overlay window: origin + every stepped position (max_steps steps past
    // the origin; the final check position is origin + step*max_steps)
    let y_end = pos.y + step * max_steps;
    let (y0, y1) = if step > 0 {
        (pos.y, y_end)
    } else {
        (y_end, pos.y)
    };
    if cols.ov_window_has(pos.x, pos.z, y0, y1) {
        return None;
    }
    // origin allowed gate
    if !cols.step_eval(pos.x, pos.y, pos.z, &fa)? {
        return Some(None);
    }
    let mut cur = pos;
    let mut blocked = false;
    for _ in 0..max_steps.max(0) {
        if cols.step_eval(cur.x, cur.y, cur.z, &ft)? {
            return Some(Some(cur));
        }
        cur = BlockPos::new(cur.x, cur.y + step, cur.z);
        if cols.outside(cur.y) {
            return Some(None);
        }
        if !cols.step_eval(cur.x, cur.y, cur.z, &fa)? {
            // vanilla breaks to the FINAL check at cur
            blocked = true;
            break;
        }
    }
    let _ = blocked;
    // loop exhausted OR allowed-break: the final check at cur
    if cols.step_eval(cur.x, cur.y, cur.z, &ft)? {
        Some(Some(cur))
    } else {
        Some(None)
    }
}

// ---------------------------------------------------------------------------
// H7: per-section target classification for the ore cell loop (place_ore).
//
// The per-cell target test (rule_test_matches -> tag_is/state_is) re-decodes
// the snapshot palette cell and re-resolves tag membership for EVERY vein
// candidate; the cont-115 tag memo already collapsed the registry work to a
// per-run HashMap lookup, but the ov probe + decode + memo hash remain per
// cell per target. When a feature tests many cells of one section against a
// FIXED ruleset (the ore targets never change mid-run), each palette entry of
// that section can be classified ONCE against the ruleset -> a tiny per-entry
// verdict table; per-cell tests become a decode + O(1) index lookups.
//
// Bit-identity contract:
// - plans are built ONLY for rng-free rulesets (RandomBlockMatch rejects the
//   plan) — a Never/Always verdict therefore consumes zero RNG draws, and the
//   exact path it replaces consumes draws only through RandomBlock, so draw
//   order is preserved by construction.
// - verdicts classify the SNAPSHOT palette only; the per-cell fast probe
//   checks the chunk overlay FIRST and falls back to the exact per-cell chain
//   on any overlay hit (overlay semantics differ from the snapshot: earlier
//   features' writes answer via the live-name path).
// - a verdict of Never means the exact path provably returns false for every
//   cell in the section without consuming RNG; Always means provably true.
//   Anything else (height boundaries crossing the section) is Mixed -> the
//   exact per-cell path.
// ---------------------------------------------------------------------------

/// per-rule verdict codes (OrePlan section tables + cell_verdicts output)
pub const VD_FALSE: u8 = 0;
pub const VD_TRUE: u8 = 1;
pub const VD_MIXED: u8 = 2;

/// Compiled rng-free rule tree (RuleTest minus RandomBlock).
#[derive(Clone, Debug)]
pub enum RCls {
    True,
    /// constant-folded false
    False,
    /// RuleTest::BlockMatch — full registry key compared against the
    /// snapshot palette name (state_is string-compare semantics)
    Block(Box<str>),
    /// RuleTest::TagMatch
    Tag(Box<str>),
    /// HeightMatch — tri-state per section ([sec*16, sec*16+15])
    Height { lo: i32, hi: i32 },
    Not(Box<RCls>),
    All(Box<[RCls]>),
    Any(Box<[RCls]>),
}

/// One classified section: verdict per (palette entry, rule).
pub struct SecCls {
    pub slot: usize,
    pub epoch: u64,
    /// table[entry * rules.len() + rule] = VD_*
    pub table: Vec<u8>,
}

/// Per-feature fast verdict plan for the ore target ruleset. Lives on the
/// place_ore call frame; the section tables are built lazily by the level's
/// OreClassScan backend on first touch of each section.
pub struct OrePlan {
    pub rules: Vec<RCls>,
    pub secs: Vec<SecCls>,
    /// a classification prerequisite failed (exotic tag without a member-set
    /// fetch) — stop attempting, exact path for the rest of the run
    pub dead: bool,
    /// cont-186: last (slot, epoch, secs-index) served — consecutive vein
    /// cells overwhelmingly hit one section, so the per-cell lookup is two
    /// compares instead of two linear scans. Self-validating: the pointed
    /// entry is re-checked (retain() can shift indices), and any (slot,
    /// epoch) mismatch falls back to the scan path.
    pub memo: Option<(usize, u64, usize)>,
    /// cont-222: zero-lookup repeat memo. Holds the classified section BY
    /// ARC CLONE (content immutable post-parse; every reload bumps the
    /// region epoch, which the per-cell validation reads without taking the
    /// snap RefCell borrow) — a repeat cell costs one epoch load + one key
    /// compare, no slot lookup, no re-borrow for the unpack.
    ///
    /// cont-226: Vec of up to FAST_SLOTS entries, MRU first. The single-slot
    /// memo thrashed at vein-box section boundaries (a size-64 box spans up
    /// to 3x3 cx/cz x 2 secY — 18 distinct keys per vein): the diag leg put
    /// the miss path (~1us section_of + entry scan) at 14%% of 22k verdict
    /// calls per 16-chunk segment = cverd 193ns avg. Three MRU slots cover
    /// the alternating boundary pattern; validation is per-entry identical
    /// to the cont-222 contract (epoch + key + (slot,epoch) re-check).
    pub fast: Vec<crate::features_deco::FastSec>,
}

/// cont-226: cverd fast-memo slot count (MRU). CRUS_CVERD_FAST3=0 reverts to
/// the cont-222 single slot (the slot Vec truncates to 1).
pub const CVERD_FAST_SLOTS: usize = 3;

pub fn cverd_fast_slots() -> usize {
    static SLOTS: std::sync::OnceLock<usize> = std::sync::OnceLock::new();
    *SLOTS.get_or_init(|| {
        if std::env::var("CRUS_CVERD_FAST3").map_or(false, |v| v == "0") {
            1
        } else {
            CVERD_FAST_SLOTS
        }
    })
}

/// cont-222 fast-memo payload (see OrePlan::fast).
pub struct FastSec {
    pub cx: i32,
    pub cz: i32,
    pub sec_y: i32,
    pub slot: usize,
    pub epoch: u64,
    pub entry_i: usize,
    pub sec: std::sync::Arc<crate::features_snap::SnapSection>,
}

impl OrePlan {
    /// Compile a target ruleset. None = the fast path cannot serve it
    /// (RandomBlockMatch anywhere — RNG draw order is parity-critical — or
    /// more targets than the fixed verdict buffer).
    pub fn build(targets: &[crate::features_json::RuleTest]) -> Option<OrePlan> {
        if targets.len() > 8 {
            return None;
        }
        let mut rules = Vec::with_capacity(targets.len());
        for rt in targets {
            rules.push(compile_rcls(rt)?);
        }
        Some(OrePlan { rules, secs: Vec::new(), dead: false, memo: None, fast: Vec::new() })
    }

    /// place_ore shape: the (RuleTest, state) target list of an Ore cfg.
    pub fn build_targets(targets: &[(crate::features_json::RuleTest, String)]) -> Option<OrePlan> {
        if targets.len() > 8 {
            return None;
        }
        let mut rules = Vec::with_capacity(targets.len());
        for (rt, _) in targets {
            rules.push(compile_rcls(rt)?);
        }
        Some(OrePlan { rules, secs: Vec::new(), dead: false, memo: None, fast: Vec::new() })
    }
}

/// Tri-state classification result for one (rule, palette entry) within one
/// section: definite false / definite true / y-dependent (Mixed).
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Tri {
    F,
    T,
    M,
}

/// Evaluate a compiled rng-free rule tree against a palette entry NAME with
/// the section's y-range collapsed into a tri-state. Short-circuits like the
/// vanilla AllOf/AnyOf streams; a definite outcome here is provably the exact
/// per-cell outcome for EVERY cell of the section (the tree consumes no RNG —
/// plans are rng-free by construction — and the tag answer fn resolves through
/// the same chain the per-cell tag_is snapshot leg uses).
pub fn eval_rcls(
    cls: &RCls,
    name: &str,
    sec_lo: i32,
    sec_hi: i32,
    tag_ans: &dyn Fn(&str, &str) -> Option<bool>,
) -> Option<Tri> {
    Some(match cls {
        RCls::True => Tri::T,
        RCls::False => Tri::F,
        RCls::Block(b) => {
            if name == b.as_ref() {
                Tri::T
            } else {
                Tri::F
            }
        }
        RCls::Tag(t) => {
            if tag_ans(t, name)? {
                Tri::T
            } else {
                Tri::F
            }
        }
        RCls::Height { lo, hi } => {
            if sec_lo >= *lo && sec_hi <= *hi {
                Tri::T
            } else if sec_lo > *hi || sec_hi < *lo {
                Tri::F
            } else {
                Tri::M
            }
        }
        RCls::Not(inner) => match eval_rcls(inner, name, sec_lo, sec_hi, tag_ans)? {
            Tri::F => Tri::T,
            Tri::T => Tri::F,
            Tri::M => Tri::M,
        },
        RCls::All(v) => {
            let mut acc = Tri::T;
            for c in v.iter() {
                match eval_rcls(c, name, sec_lo, sec_hi, tag_ans)? {
                    Tri::F => return Some(Tri::F),
                    Tri::M => acc = Tri::M,
                    Tri::T => {}
                }
            }
            acc
        }
        RCls::Any(v) => {
            let mut acc = Tri::F;
            for c in v.iter() {
                match eval_rcls(c, name, sec_lo, sec_hi, tag_ans)? {
                    Tri::T => return Some(Tri::T),
                    Tri::M => acc = Tri::M,
                    Tri::F => {}
                }
            }
            acc
        }
    })
}

fn compile_rcls(rt: &crate::features_json::RuleTest) -> Option<RCls> {
    Some(match rt {
        crate::features_json::RuleTest::True => RCls::True,
        crate::features_json::RuleTest::BlockMatch(b) => RCls::Block(b.as_str().into()),
        crate::features_json::RuleTest::TagMatch(t) => RCls::Tag(t.as_str().into()),
        // RNG draw order is parity-critical: no plan for rng-bearing rules
        crate::features_json::RuleTest::RandomBlock { .. } => return None,
        crate::features_json::RuleTest::HeightMatch { lo, hi } => RCls::Height { lo: *lo, hi: *hi },
        crate::features_json::RuleTest::Not(inner) => RCls::Not(Box::new(compile_rcls(inner)?)),
        crate::features_json::RuleTest::AnyOf(v) => RCls::Any(
            v.iter().map(compile_rcls).collect::<Option<Vec<_>>>()?.into_boxed_slice(),
        ),
        crate::features_json::RuleTest::AllOf(v) => RCls::All(
            v.iter().map(compile_rcls).collect::<Option<Vec<_>>>()?.into_boxed_slice(),
        ),
    })
}

/// The snapshot-side half of the ore-class fastpath (implemented by
/// ChunkLevel — the only level with a palette snapshot + chunk overlay).
/// Default None on every other level = exact per-cell path.
pub trait OreClassScan {
    /// Fill `out[rule]` with VD_* for the ruleset `plan` was built from at
    /// `pos`. true = verdicts are final for this cell (caller skips
    /// rule_test_matches for VD_FALSE/VD_TRUE targets); false = exact per-cell
    /// path (overlay hit, unsnapshotted/stale section, classification
    /// impossible, kill-switch, mixed section).
    fn cell_verdicts(&self, plan: &mut OrePlan, pos: BlockPos, out: &mut [u8]) -> bool;
}

// ---------------------------------------------------------------------------
// Block predicates (blockpredicates package, subset by dptt census)
// ---------------------------------------------------------------------------

#[derive(Clone, Debug)]
pub enum BlockPredicate {
    True,
    AllOf(Vec<BlockPredicate>),
    AnyOf(Vec<BlockPredicate>),
    Not(Box<BlockPredicate>),
    /// block ids resolved from the state-string table at handshake time;
    /// off = predicate offset (vanilla MatchingBlocksTest/MatchingFluidsTest)
    MatchingBlocks { ids: Vec<String>, off: (i32, i32, i32) },
    MatchingFluids { ids: Vec<String>, off: (i32, i32, i32) },
    /// BlockState.is(TagKey) via the bridge (DecoLevelExt::tag_is); sugar_cane
    /// block_column allowed-placement uses matching_block_tag(air).
    MatchingTag { tag: String, off: (i32, i32, i32) },
    Replaceable,
    Solid,
    HasSturdyFace { offset: (i32, i32, i32), dir: u8 },
    WouldSurvive { state: String },
    InsideWorldBounds,
    Unobstructed,
    /// decode kept the JSON but the engine cannot evaluate it yet
    Unsupported(&'static str),
}

pub fn pred_matches(
    pred: &BlockPredicate,
    level: &dyn DecoLevelExt,
    pos: BlockPos,
    state_at_pos: u32,
) -> Option<bool> {
    match pred {
        BlockPredicate::True => Some(true),
        BlockPredicate::AllOf(v) => {
            for p in v {
                if !pred_matches(p, level, pos, state_at_pos)? {
                    return Some(false);
                }
            }
            Some(true)
        }
        BlockPredicate::AnyOf(v) => {
            for p in v {
                if pred_matches(p, level, pos, state_at_pos)? {
                    return Some(true);
                }
            }
            Some(false)
        }
        BlockPredicate::Not(p) => pred_matches(p, level, pos, state_at_pos).map(|b| !b),
        BlockPredicate::MatchingBlocks { ids, off } => {
            // id resolution: ids are state STRINGS; equality via level.state -> String is
            // delegated: the bridge pre-resolves strings to a set of opaque ids.
            let p = BlockPos::new(pos.x + off.0, pos.y + off.1, pos.z + off.2);
            Some(level.state_is(p, ids))
        }
        BlockPredicate::MatchingFluids { ids, off } => {
            let p = BlockPos::new(pos.x + off.0, pos.y + off.1, pos.z + off.2);
            Some(level.fluid_is(p, ids))
        }
        BlockPredicate::MatchingTag { tag, off } => {
            let p = BlockPos::new(pos.x + off.0, pos.y + off.1, pos.z + off.2);
            Some(level.tag_is(p, tag))
        }
        BlockPredicate::Replaceable => Some(level.is_replaceable(pos)),
        BlockPredicate::Solid => Some(level.is_solid(pos)),
        BlockPredicate::HasSturdyFace { offset, dir } => {
            let p = BlockPos::new(pos.x + offset.0, pos.y + offset.1, pos.z + offset.2);
            Some(level.has_sturdy_face(p, *dir))
        }
        BlockPredicate::WouldSurvive { state } => {
            // cont-206: diag gate cached (cont-197 lesson — the environ lock
            // + scan per predicate eval is measurable on vegetation chains).
            static DIAG_N6: std::sync::atomic::AtomicU32 = std::sync::atomic::AtomicU32::new(0);
            static WS_DIAG: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
            if *WS_DIAG.get_or_init(|| {
                std::env::var("CRUS_DECO_BRIDGE_DEBUG").as_deref() == Ok("1")
            }) && DIAG_N6.fetch_add(1, std::sync::atomic::Ordering::Relaxed) < 40
            {
                let v = level.can_survive(state, pos);
                crate::ffi::log_warn(&format!(
                    "[ws-diag] would_survive {state} at ({},{},{}) = {v:?}",
                    pos.x, pos.y, pos.z
                ));
                return Some(v);
            }
            Some(level.can_survive(state, pos))
        }
        BlockPredicate::InsideWorldBounds => Some(true), // center-chunk origins always inside
        BlockPredicate::Unobstructed => Some(true),      // approximation: no entity blocks at gen time
        BlockPredicate::Unsupported(_) => None,
    }
}

// extension hooks on DecoLevel used by predicates (string-set form)
pub trait DecoLevelExt: DecoLevel {
    fn state_is(&self, pos: BlockPos, ids: &[String]) -> bool;
    fn fluid_is(&self, pos: BlockPos, ids: &[String]) -> bool;
    /// RuleTest.tag_match — state.is(TagKey.create(BLOCK, tag)) at pos
    fn tag_is(&self, pos: BlockPos, tag: &str) -> bool;
    /// cont-184: exact O(1) ore-gate verdict — Some(box_max) replaces the
    /// vanilla row-major early-break scan (ok == (box_max >= y0) — the same
    /// predicate over the same columns, order-free). None = the caller runs
    /// the upstream scan (levels without the per-fill height grid; ChunkLevel
    /// also returns None for the first ~32 gates per fill — the grid build
    /// only pays off once the gate count crosses the break-even).
    fn ore_gate_max(&self, _x0: i32, _z0: i32, _w: i32) -> Option<i32> {
        None
    }
    /// cont-191: section-proof ore air prune. TRUE = the level PROVES that
    /// none of the 6 neighbors of `pos` can be air (every neighbor's snapshot
    /// section carries the no-air palette flag and none is in the overlay) —
    /// the exact isAdjacentToAir scan would return false there, so the caller
    /// skips 6 cell reads. Default false = always run the exact scan (bridge
    /// levels, mocks, unsnapshotted positions — verdict-neutral by design).
    fn neighbors_air_free(&self, _pos: BlockPos) -> bool {
        false
    }
    /// Full member set of a block tag (the fetch-once registry feed —
    /// features_snap::tag_registry_is). Default None: mocks and raw levels
    /// keep the per-cell bridge semantics.
    fn tag_members(&self, tag: &str) -> Option<Vec<String>> {
        let _ = tag;
        None
    }
    /// cont-227: ov_cols batch-append window (per ore vein). begin() switches
    /// write_overlay_sid to buffer FIRST-writes into a pending vec; end()
    /// flushes them into the column index in order. Bit-identical by
    /// construction: the pending buffer holds exactly the ops the per-op
    /// chain would have pushed (first-writes only — the ov insert verdict —
    /// in chronological order), the flush runs the same
    /// entry().or_default().push() sequence under one borrow. Default no-op:
    /// mock/raw levels keep live per-op semantics. Kill-switch
    /// CRUS_OVCOLS_BATCH=0 keeps begin() a no-op on all levels.
    fn ov_cols_batch_begin(&self) {
        let _ = self;
    }
    /// cont-227: flush + close the batch window (see ov_cols_batch_begin).
    fn ov_cols_batch_end(&self) {
        let _ = self;
    }
    /// cont-230: column air-span batch — out[i] = the is_air verdict for
    /// (x, ys[i], z). The DEFAULT reproduces the per-cell is_air chain
    /// verbatim (bit-identical on every level impl); ChunkLevel overrides
    /// with the section-batched snapshot read (ONE section resolution per
    /// distinct sec_y instead of one per cell — the patch walk queries are
    /// vertical, so consecutive steps resolve the same section). State-pure:
    /// only the immutable decode fan-out is batched; the ov probes stay
    /// per-cell (ov mutates between patch columns — writes must stay live).
    fn is_air_span(&self, x: i32, z: i32, ys: &[i32], out: &mut [Option<bool>]) {
        for (i, &y) in ys.iter().enumerate() {
            out[i] = Some(self.is_air(BlockPos::new(x, y, z)));
        }
    }
    /// solidity of a block NAME (no position): used by OverlayLevel to answer
    /// is_solid for states written earlier in the same feature run (vanilla
    /// reads its own writes; our ops flush after the feature).
    fn name_is_solid(&self, name: &str) -> bool {
        let _ = name;
        false
    }
    /// record a state the engine will write at pos (OverlayLevel hook; no-op
    /// on raw levels)
    fn write_overlay(&self, pos: BlockPos, state: &str) {
        let _ = (pos, state);
    }
    /// cont-218: sid fast path for the deco batch write lane. sid = the
    /// decoStates index (the op's own sid — identical resolution), name = the
    /// same state string. Default: the legacy string overlay (OverlayLevel and
    /// raw levels — the sid is meaningless to them). ChunkLevel overrides to
    /// store the u16 sid directly (no string hashing on the 1.5M-op path).
    fn write_overlay_sid(&self, pos: BlockPos, sid: Option<u16>, name: &str) {
        let _ = sid;
        self.write_overlay(pos, name);
    }
    /// pending written state at pos, if any
    fn read_overlay(&self, pos: BlockPos) -> Option<String> {
        let _ = pos;
        None
    }
    /// cont-225: borrow-only read_overlay for the patch same-block test
    /// (full_block_name_eq lane 2). Some(bool) = the overlay answers with
    /// the exact Some(String) precondition of read_overlay; None = no
    /// overlay entry — the caller walks on to the state_full lane. The
    /// default replays the String lane of read_overlay (same Some()
    /// precondition, one materialization) — verdict-identical on every
    /// level; ChunkLevel overrides with a true borrow-only probe.
    fn read_overlay_block_eq(&self, pos: BlockPos, want: &str) -> Option<bool> {
        self.read_overlay(pos)
            .map(|s| crate::features_deco::state_block_name(&s) == want)
    }
    /// cont-225: borrow-only state_full for the patch same-block test
    /// (full_block_name_eq lane 3) — the same lanes as state_full in the
    /// same order, answering "block name at pos == want" without building
    /// the state string where the level has a borrow lane. None mirrors the
    /// state_full -> "" -> full() -> None arm (unknown state). The default
    /// replays the String state_full (one materialization,
    /// verdict-identical); ChunkLevel overrides borrow-only.
    fn state_full_block_eq(&self, pos: BlockPos, want: &str) -> Option<bool> {
        let s = self.state_full(pos);
        if s.is_empty() {
            None
        } else {
            Some(crate::features_deco::state_block_name(&s) == want)
        }
    }
    /// Debug: block registry key at pos (empty on mocks)
    fn state_name(&self, pos: BlockPos) -> String {
        let _ = pos;
        String::new()
    }
    /// FULL state string "ns:block[k=v,...]" at pos (empty when unknown).
    /// Overlay entries win over the world read (own writes are live).
    fn state_full(&self, pos: BlockPos) -> String {
        if let Some(s) = self.read_overlay(pos) {
            return s;
        }
        String::new()
    }
    /// BlockStateBase.isSolidRender at pos (PlaceOnGround decorator)
    fn is_solid_render(&self, pos: BlockPos) -> bool {
        let _ = pos;
        false
    }
    /// freeze_top_layer per-column verdict (native FreezeTopLayerFeature).
    /// (x, z) = the column; the bridge resolves y = getHeight(MOTION_BLOCKING)
    /// and evaluates the exact vanilla biome.shouldFreeze/shouldSnow checks.
    /// Packed return: (verdict & 7) | ((y + 4096) << 3) — bit0 = freeze below
    /// (ICE), bit1 = snow top, bit2 = below is a SNOWY-property block to
    /// rewrite snowy=true. None = bridge cannot answer (old jar / upcalls
    /// disabled) — the native place bails with zero ops (no RNG in this
    /// feature, so bailing can never desync a stream).
    fn freeze_checks(&self, _x: i32, _z: i32) -> Option<i32> {
        None
    }
    /// cont-172: FULLY NATIVE freeze verdicts — the Rust level computes the
    /// exact 26.3 Biome.shouldFreeze/shouldSnow semantics from its own
    /// snapshot + overlay (no Java column work at all). Packing identical to
    /// freeze_checks. Default None = the caller falls back to the bridge
    /// lane (the pre-cont-172 behavior, bit-identical).
    fn freeze_native(&self, _ox: i32, _oz: i32) -> Option<[i32; 256]> {
        None
    }
    /// cont-172: climate truth for freeze_native — per biome NAME:
    /// (climateSettings.temperature, temperatureModifier==FROZEN,
    /// hasPrecipitation). One batched JNI crossing per unique-name batch
    /// (Java caches per name); None = bridge cannot answer (old jar) — the
    /// native verdicts bail and the bridge lane takes over.
    fn freeze_climates(&self, _names: &[String]) -> Option<Vec<(f32, bool, bool)>> {
        let _ = _names;
        None
    }
    /// cont-172 freeze v2: the LIVE MOTION_BLOCKING heights for the chunk
    /// (ox, oz) — one batched crossing (the exact values the bridge batch
    /// reads). Default None = mocks/old jars keep the bridge lane.
    fn freeze_heights(&self, _ox: i32, _oz: i32) -> Option<[i32; 256]> {
        None
    }
    /// cont-198 freeze v3: the level can evaluate the freeze verdicts INLINE
    /// (mid-batch, written > 0) — the verdict computes the heights the flush
    /// WOULD produce: the live crossing base + the chunk's own un-applied op
    /// deltas (vanilla raise/rescan on the overlay writes). The concurrent
    /// deco-lane race band is unchanged (as shipped). Default false = the
    /// flush gate stays (the pre-198 semantics).
    fn freeze_inline_ok(&self) -> bool {
        false
    }
    /// cont-198 freeze v3: stage the native verdicts for the NEXT
    /// freeze_native call on this level (the inline pre-probe). false = the
    /// native pass cannot run — the caller must use the flush gate.
    fn freeze_stage_verdicts(&self, _ox: i32, _oz: i32) -> bool {
        false
    }
    /// cont-157: batched 16x16 column verdicts anchored at (ox, oz), row-major
    /// (dz outer, dx inner: index i -> column (ox + i&15, oz + i>>4)). The
    /// per-column lane costs 256 JNI crossings per freeze run — the top deco
    /// run item. Default = the exact per-column loop (old jars / mocks);
    /// the JNI bridge overrides with ONE freezeChecksBatch crossing. Same
    /// verdicts in the same order -> bit-identical ops on every level.
    fn freeze_checks_chunk(&self, ox: i32, oz: i32) -> Option<[i32; 256]> {
        let mut out = [0i32; 256];
        for (i, v) in out.iter_mut().enumerate() {
            *v = self.freeze_checks(ox + ((i & 15) as i32), oz + ((i >> 4) as i32))?;
        }
        Some(out)
    }
    /// cont-186: whether ANY freeze lane (native attempt or Java batch) is
    /// contractually available on this level. The JNI level: true (the
    /// freezeChecks mid exists; the native-first order runs as shipped). The
    /// BRIDGE deco ctx: false — there the native pass always died at the
    /// first biome_zoomed miss (surface sections unloaded on treeless
    /// windows) AFTER paying the bridge freeze_heights brute scan (256
    /// columns x full-height flag walk, ~2.3 ms per call, every call), and
    /// the preflight freeze_checks is None -> zero ops. Skipping BEFORE the
    /// native attempt reproduces those zero ops bit-exactly and keeps the
    /// ~2.3 ms/ch of dead bridge work off the wall.
    fn freeze_java_lane(&self) -> bool {
        true
    }
    /// The EnvScan column fastpath backend (ChunkLevel only — the snapshot
    /// palette + the overlay column index). Default None = generic loop.
    fn env_col_scan(&self) -> Option<&dyn EnvColScan> {
        None
    }
    /// H7 ore-class backend (ChunkLevel only). Default None = exact per-cell
    /// target tests in place_ore.
    fn ore_class(&self) -> Option<&dyn OreClassScan> {
        None
    }
    /// Fused `is_air(pos) || fluid_is(pos, ["minecraft:water"])` — the
    /// dripstone-family column-scan predicate. The default composes the two
    /// DecoLevelExt calls verbatim (bit-identical on every level); ChunkLevel
    /// fuses the overlay probe + palette decode into ONE query (H7c).
    fn is_air_or_water(&self, pos: BlockPos) -> bool {
        self.is_air(pos) || self.fluid_is(pos, &["minecraft:water".to_string()])
    }
}

/// level name of a state string ("ns:block[props]" -> "ns:block")
#[inline]
pub fn state_block_name(state: &str) -> &str {
    match state.split_once('[') {
        Some((n, _)) => n,
        None => state,
    }
}

/// OverlayLevel: wraps a DecoLevelExt and serves states written DURING the
/// current feature run (vanilla setBlock is live; our ops flush to the region
/// only after the feature returns — without the overlay, intra-feature reads
/// of own writes see stale blocks and diverge, e.g. weighted patch inners
/// re-tested by later tries).
pub struct OverlayLevel<'a> {
    inner: &'a dyn DecoLevelExt,
    ov: std::cell::RefCell<crate::features_snap::OvMap>,
}

impl<'a> OverlayLevel<'a> {
    pub fn new(inner: &'a dyn DecoLevelExt) -> Self {
        OverlayLevel { inner, ov: std::cell::RefCell::new(crate::features_snap::OvMap::with_hasher(std::hash::BuildHasherDefault::<crate::features_snap::OvHasher>::default())) }
    }
}

#[inline]
fn is_air_name(name: &str) -> bool {
    name == "minecraft:air" || name == "minecraft:cave_air" || name == "minecraft:void_air"
}

/// blocksMotion() for the states our features write (vanilla heightmap
/// MOTION_BLOCKING predicate is blocksMotion || fluid).
#[inline]
fn blocks_motion(name: &str) -> bool {
    !matches!(
        name,
        "minecraft:poppy"
            | "minecraft:oxeye_daisy"
            | "minecraft:cornflower"
            | "minecraft:lily_of_the_valley"
            | "minecraft:dandelion"
            | "minecraft:allium"
            | "minecraft:azure_bluet"
            | "minecraft:short_grass"
            | "minecraft:fern"
            | "minecraft:air"
            | "minecraft:cave_air"
            | "minecraft:void_air"
    )
}

#[inline]
fn is_fluid_name(name: &str) -> bool {
    name == "minecraft:water" || name == "minecraft:lava"
}

impl DecoLevel for OverlayLevel<'_> {
    fn min_y(&self) -> i32 { self.inner.min_y() }
    fn max_y(&self) -> i32 { self.inner.max_y() }
    fn height(&self, ty: HeightmapTy, x: i32, z: i32) -> i32 {
        // Paper 1.21.8: ChunkStatus CARVERS/FEATURES register FINAL_HEIGHTMAPS
        // (OCEAN_FLOOR/WORLD_SURFACE/MOTION_BLOCKING/MB_NO_LEAVES) for setBlock
        // updates. The WG maps (WORLD_SURFACE_WG/OCEAN_FLOOR_WG) are NOT
        // updated by decoration writes — they stay frozen at their pre-
        // decoration (surface) values (vanilla trace: WS_WG(1616,1750)=102
        // AFTER a cornflower@102, whose update r=true only hit the FINAL
        // WORLD_SURFACE map). So overlay writes must NOT reach WG reads:
        // vanilla placements reading WS_WG/OCEAN_FLOOR_WG see the frozen map.
        let base = self.inner.height(ty, x, z);
        match ty {
            HeightmapTy::WorldSurfaceWg | HeightmapTy::OceanFloorWg => return base,
            HeightmapTy::WorldSurface
            | HeightmapTy::OceanFloor
            | HeightmapTy::MotionBlocking
            | HeightmapTy::MotionBlockingNoLeaves => {}
        }
        let mut h = base;
        for ((ox, oy, oz), st) in self.ov.borrow().iter() {
            if *ox != x || *oz != z {
                continue;
            }
            let name = state_block_name(st);
            let blocking = match ty {
                HeightmapTy::WorldSurfaceWg | HeightmapTy::WorldSurface => {
                    !is_air_name(name)
                }
                HeightmapTy::OceanFloorWg | HeightmapTy::OceanFloor => {
                    !is_air_name(name) && !is_fluid_name(name)
                }
                HeightmapTy::MotionBlocking | HeightmapTy::MotionBlockingNoLeaves => {
                    blocks_motion(name) || is_fluid_name(name)
                }
            };
            if blocking && oy + 1 > h {
                h = oy + 1;
            }
        }
        h
    }
    fn state(&self, pos: BlockPos) -> u32 { self.inner.state(pos) }
    fn fluid(&self, pos: BlockPos) -> u32 { self.inner.fluid(pos) }
    fn biome_has_feature(&self, pos: BlockPos, feature: u32) -> bool {
        self.inner.biome_has_feature(pos, feature)
    }
    fn can_survive(&self, state: &str, pos: BlockPos) -> bool {
        self.inner.can_survive(state, pos)
    }
    fn is_air(&self, pos: BlockPos) -> bool {
        if let Some(st) = self.ov.borrow().get(&(pos.x, pos.y, pos.z)) {
            return is_air_name(state_block_name(st));
        }
        self.inner.is_air(pos)
    }
    fn is_replaceable(&self, pos: BlockPos) -> bool {
        if let Some(st) = self.ov.borrow().get(&(pos.x, pos.y, pos.z)) {
            // BlockTags.REPLACEABLE for the states our features write: the
            // small flowers ARE replaceable (a later patch try may overwrite
            // an earlier flower), everything else (ore/bone/grass_block/
            // andesite/tuff/disk material) is not.
            let name = state_block_name(st);
            return matches!(
                name,
                "poppy"
                    | "oxeye_daisy"
                    | "cornflower"
                    | "lily_of_the_valley"
                    | "dandelion"
                    | "allium"
                    | "azure_bluet"
                    | "short_grass"
                    | "fern"
            );
        }
        self.inner.is_replaceable(pos)
    }
    fn is_solid(&self, pos: BlockPos) -> bool {
        if let Some(st) = self.ov.borrow().get(&(pos.x, pos.y, pos.z)) {
            return self.inner.name_is_solid(state_block_name(st));
        }
        self.inner.is_solid(pos)
    }
    fn has_sturdy_face(&self, pos: BlockPos, dir: u8) -> bool {
        self.inner.has_sturdy_face(pos, dir)
    }
    fn is_outside_build_height(&self, y: i32) -> bool {
        self.inner.is_outside_build_height(y)
    }
}

impl DecoLevelExt for OverlayLevel<'_> {
    fn state_is(&self, pos: BlockPos, ids: &[String]) -> bool {
        if let Some(st) = self.ov.borrow().get(&(pos.x, pos.y, pos.z)) {
            // BlockState.is(Block) ignores properties
            let name = state_block_name(st);
            return ids.iter().any(|i| i == name);
        }
        self.inner.state_is(pos, ids)
    }
    fn fluid_is(&self, pos: BlockPos, ids: &[String]) -> bool {
        if self.ov.borrow().contains_key(&(pos.x, pos.y, pos.z)) {
            return false; // feature writes are never fluids
        }
        self.inner.fluid_is(pos, ids)
    }
    fn tag_is(&self, pos: BlockPos, tag: &str) -> bool {
        // Overlay entries MUST be tag-tested against their own name, not the
        // stale world block: ore_replace writes andesite/tuff, which DO match
        // stone/deepslate_ore_replaceables, while our ore/flower/bone writes
        // never match any queried tag. Delegating shifted the ore_gold
        // discard-draw stream wherever an earlier write covered a candidate.
        if let Some(st) = self.ov.borrow().get(&(pos.x, pos.y, pos.z)) {
            let name = state_block_name(st);
            return match tag {
                "minecraft:stone_ore_replaceables" => {
                    matches!(name, "stone" | "granite" | "diorite" | "andesite")
                }
                "minecraft:deepslate_ore_replaceables" => matches!(name, "deepslate" | "tuff"),
                _ => false,
            };
        }
        self.inner.tag_is(pos, tag)
    }
    fn name_is_solid(&self, name: &str) -> bool { self.inner.name_is_solid(name) }
    fn write_overlay(&self, pos: BlockPos, state: &str) {
        self.ov
            .borrow_mut()
            .insert((pos.x, pos.y, pos.z), crate::features_snap::ov_intern(state));
    }
    fn read_overlay(&self, pos: BlockPos) -> Option<String> {
        self.ov
            .borrow()
            .get(&(pos.x, pos.y, pos.z))
            .map(|rc| String::from(&**rc))
    }
    fn state_name(&self, pos: BlockPos) -> String {
        if let Some(st) = self.ov.borrow().get(&(pos.x, pos.y, pos.z)) {
            return String::from(&**st);
        }
        self.inner.state_name(pos)
    }
    fn freeze_checks(&self, x: i32, z: i32) -> Option<i32> {
        // freeze_top_layer writes never feed its own verdicts (no self-read),
        // so the raw inner bridge view is exact
        self.inner.freeze_checks(x, z)
    }
}

// ---------------------------------------------------------------------------
// Biome.BIOME_INFO_NOISE (PerlinNoise(LegacyRandomSource(-1698467423379765010), List.of(0)))
// ---------------------------------------------------------------------------

pub struct BiomeInfoNoise {
    imp: ImprovedNoise,
}

impl BiomeInfoNoise {
    pub fn new() -> Self {
        let mut lcg = LegacyRandom::new(-1698467423379765010);
        // useNewFactory ctor: forkPositional() -> LegacyPositionalRandomFactory(nextLong())
        let factory_seed = lcg.next_long();
        // factory.fromHashOf("octave_0") = LegacyRandomSource(name.hashCode() ^ seed)
        let seed = (java_string_hash("octave_0") as i64) ^ factory_seed;
        let mut srng = LegacyRandom::new(seed);
        BiomeInfoNoise {
            imp: ImprovedNoise::new_legacy(&mut srng),
        }
    }
    /// PerlinNoise.getValue(x, 0, z) with firstOctave=0, amplitudes=[1.0]:
    /// input_factor=1, value_factor=1, single octave -> improved.noise(wrap(x), wrap(y), wrap(z))
    #[inline]
    pub fn value(&self, x: f64, z: f64) -> f64 {
        self.imp.noise(wrap_coord(x), 0.0, wrap_coord(z))
    }
}

impl Default for BiomeInfoNoise {
    fn default() -> Self {
        Self::new()
    }
}

/// Global BIOME_INFO_NOISE (fixed vanilla seed — world-independent).
pub fn biome_info_noise() -> &'static BiomeInfoNoise {
    static NOISE: std::sync::OnceLock<BiomeInfoNoise> = std::sync::OnceLock::new();
    NOISE.get_or_init(BiomeInfoNoise::new)
}

#[inline]
fn wrap_coord(v: f64) -> f64 {
    v - (v / 3.3554432E7).floor() * 3.3554432E7
}

pub fn java_string_hash(s: &str) -> i32 {
    let mut h: i32 = 0;
    for c in s.encode_utf16() {
        h = h.wrapping_mul(31).wrapping_add(c as i32);
    }
    h
}

// ---------------------------------------------------------------------------
// Full modifier set
// ---------------------------------------------------------------------------

#[derive(Clone, Debug)]
pub enum Mod {
    /// level-free core (InSquare/Count/Rarity/RandomOffset/HeightRange) — same RNG order
    Pure(crate::features_placement::Modifier),
    Heightmap {
        ty: HeightmapTy,
    },
    BiomeFilter {
        feature: u32,
    },
    PredFilter(BlockPredicate),
    SurfaceWaterDepth {
        max: i32,
    },
    /// SurfaceRelativeThresholdFilter: height(type) within [min, max] (no RNG).
    /// min/max are absolute; i32::MIN/MAX = unbounded.
    SurfaceRelativeThreshold {
        ty: HeightmapTy,
        min: i32,
        max: i32,
    },
    EnvScan {
        /// 0=down 1=up (only directions used by dptt packs); max_steps; target; allowed
        dir: u8,
        max_steps: i32,
        target: BlockPredicate,
        allowed: Option<BlockPredicate>,
    },
    NoiseBasedCount {
        ratio: i32,
        factor: f64,
        offset: f64,
    },
    /// 26.3 CountOnEveryLayerPlacement (deprecated but data-used): per-layer
    /// surface scan, MOTION_BLOCKING start, do-while while any found
    CountOnEveryLayer(IntProvider),
    /// 26.3 NoiseThresholdCountPlacement: BIOME_INFO_NOISE(x/200, z/200)
    NoiseThresholdCount { noise_level: f64, below: i32, above: i32 },
    Unsupported(&'static str),
}

fn pure_expand_one(
    m: &crate::features_placement::Modifier,
    rng: &mut WorldgenRandom,
    pos: BlockPos,
    out: &mut Vec<BlockPos>,
    min_y: i32,
    gen_depth: i32,
    sea_level: i32,
) {
    // mirrors features_placement::expand_rec single-variant bodies (bit-pinned there)
    match *m {
        crate::features_placement::Modifier::InSquare => {
            let x = rng.next_int_bound(16) + pos.x;
            let z = rng.next_int_bound(16) + pos.z;
            out.push(BlockPos::new(x, pos.y, z));
        }
        crate::features_placement::Modifier::Count(p) => {
            let n = p.sample(rng).max(0);
            for _ in 0..n {
                out.push(pos);
            }
        }
        crate::features_placement::Modifier::RarityFilter { chance } => {
            if rng.next_f32() < 1.0 / (chance as f32) {
                out.push(pos);
            }
        }
        crate::features_placement::Modifier::RandomOffset { xz, y } => {
            let x = pos.x + xz.sample(rng);
            let ny = pos.y + y.sample(rng);
            let z = pos.z + xz.sample(rng);
            if crate::features_place::draw_trace_on() {
                eprintln!("[off] {} {} {} -> {} {} {}", pos.x, pos.y, pos.z, x, ny, z);
            }
            out.push(BlockPos::new(x, ny, z));
        }
        crate::features_placement::Modifier::HeightRange(hp) => {
            let h = hp.sample(rng, min_y, gen_depth, sea_level);
            out.push(BlockPos::new(pos.x, h, pos.z));
        }
        // mirrors of the 26.3 additions in features_placement::expand_rec
        crate::features_placement::Modifier::Offset3 { x, y, z } => {
            let nx = pos.x + x.sample(rng);
            let ny = pos.y + y.sample(rng);
            let nz = pos.z + z.sample(rng);
            out.push(BlockPos::new(nx, ny, nz));
        }
        crate::features_placement::Modifier::RandomChance(chance) => {
            if rng.next_f32() < chance {
                out.push(pos);
            }
        }
        crate::features_placement::Modifier::Fixed(positions) => {
            let cx = pos.x >> 4;
            let cz = pos.z >> 4;
            for &(px, py, pz) in positions {
                if (px >> 4) == cx && (pz >> 4) == cz {
                    out.push(BlockPos::new(px, py, pz));
                }
            }
        }
        crate::features_placement::Modifier::Cuboid { xz, y, include_edges, include_interior } => {
            let height = y.sample(rng);
            let width = xz.sample(rng);
            let length = xz.sample(rng);
            for x in 0..=width {
                for yy in 0..=height {
                    for z in 0..=length {
                        if (include_edges || x != 0 && x != width || yy != 0 && yy != height)
                            && (include_edges || z != 0 && z != length || yy != 0 && yy != height)
                            && (include_edges || x != 0 && x != width || z != 0 && z != length)
                            && (include_interior || x == 0 || x == width || yy == 0 || yy == height || z == 0 || z == length)
                        {
                            out.push(BlockPos::new(pos.x + x, pos.y + yy, pos.z + z));
                        }
                    }
                }
            }
        }
    }
}

/// Depth-first expansion over the full modifier set (lazy flatMap semantics):
/// each position runs the WHOLE modifier chain and the LEAF action (the
/// configured feature body — which draws RNG) BEFORE the next position is
/// pulled. Vanilla: stream.forEach(pos -> configuredFeature.place(..)) with
/// lazy flatMap pulls. `top_uid` = uid of the placed feature being placed
/// (vanilla topFeature).
pub fn expand_deco(
    mods: &[Mod],
    idx: usize,
    level: &dyn DecoLevelExt,
    rng: &mut WorldgenRandom,
    pos: BlockPos,
    leaf: &mut dyn FnMut(BlockPos, &mut WorldgenRandom) -> bool,
    top_uid: u32,
) {
    if idx == mods.len() {
        if crate::features_place::draw_trace_on() {
            eprintln!("[leaf] uid={top_uid} {} {} {}", pos.x, pos.y, pos.z);
        }
        leaf(pos, rng);
        return;
    }
    match &mods[idx] {
        Mod::Pure(m) => {
            let gen_depth = level.max_y() - level.min_y() + 1;
            let mut next = Vec::new();
            pure_expand_one(m, rng, pos, &mut next, level.min_y(), gen_depth, level.sea_level());
            for p in next {
                expand_deco(mods, idx + 1, level, rng, p, leaf, top_uid);
            }
        }
        Mod::Heightmap { ty } => {
            let h = level.height(*ty, pos.x, pos.z);
            if crate::features_place::draw_trace_on() {
                eprintln!("[hm] {} {} {} ty={ty:?} h={h} -> {}", pos.x, pos.y, pos.z, h > level.min_y());
            }
            if h > level.min_y() {
                expand_deco(mods, idx + 1, level, rng, BlockPos::new(pos.x, h, pos.z), leaf, top_uid);
            }
        }
        Mod::BiomeFilter { .. } => {
            // vanilla BiomeFilter reads PlacementContext.topFeature — the placed
            // feature currently being placed (passed through the expansion)
            //
            // cont-186 bisect lane: CRUS_NOBIOF=1 passes the filter unconditionally
            // — the wall delta IS the filter leg (bytes diverge: wrong-biome
            // placements; bisect lane only, never a gate lane).
            let ok = !biof_bisect() && level.biome_has_feature(pos, top_uid);
            if crate::features_place::draw_trace_on() {
                eprintln!("[biomef] {} {} {} uid={top_uid} -> {ok}", pos.x, pos.y, pos.z);
            }
            if ok {
                expand_deco(mods, idx + 1, level, rng, pos, leaf, top_uid);
            }
        }
        Mod::PredFilter(p) => {
            let st = level.state(pos);
            if pred_matches(p, level, pos, st) == Some(true) {
                expand_deco(mods, idx + 1, level, rng, pos, leaf, top_uid);
            }
        }
        Mod::SurfaceWaterDepth { max } => {
            let of = level.height(HeightmapTy::OceanFloor, pos.x, pos.z);
            let ws = level.height(HeightmapTy::WorldSurface, pos.x, pos.z);
            if crate::features_place::draw_trace_on() {
                eprintln!("[swd] {} {} {} of={of} ws={ws} max={max} -> {}", pos.x, pos.y, pos.z, ws - of <= *max);
            }
            if ws - of <= *max {
                expand_deco(mods, idx + 1, level, rng, pos, leaf, top_uid);
            }
        }
        Mod::SurfaceRelativeThreshold { ty, min, max } => {
            let h = level.height(*ty, pos.x, pos.z);
            if h >= *min && h <= *max {
                expand_deco(mods, idx + 1, level, rng, pos, leaf, top_uid);
            }
        }
        Mod::EnvScan { dir, max_steps, target, allowed } => {
            // Column fastpath: vertical scans on the snapshot level with
            // flag/name-expressible predicates and no overlay entries in the
            // scan window. Bit-exact fallback to the generic loop on any
            // precondition miss (before the first leaf fires).
            if let Some(hit) =
                env_scan_column_fast(level, pos, *dir, *max_steps, target, allowed)
            {
                if let Some(hp) = hit {
                    leaf(hp, rng);
                    expand_deco(mods, idx + 1, level, rng, hp, leaf, top_uid);
                }
                return;
            }
            // vanilla EnvironmentScanPlacement: allowed(origin) gate, then step loop
            let allowed_ok = |level: &dyn DecoLevelExt, p: BlockPos| -> bool {
                match allowed {
                    Some(a) => {
                        let st = level.state(p);
                        pred_matches(a, level, p, st) == Some(true)
                    }
                    None => true,
                }
            };
            if !allowed_ok(level, pos) {
                return;
            }
            let step = match dir {
                1 => (0, 1),
                _ => (0, -1),
            };
            let mut cur = pos;
            for _ in 0..*max_steps {
                let st = level.state(cur);
                if pred_matches(target, level, cur, st) == Some(true) {
                    leaf(cur, rng);
                    expand_deco(mods, idx + 1, level, rng, cur, leaf, top_uid);
                    return;
                }
                cur = BlockPos::new(cur.x, cur.y + step.1, cur.z);
                if level.is_outside_build_height(cur.y) {
                    return;
                }
                if !allowed_ok(level, cur) {
                    break;
                }
            }
            let st = level.state(cur);
            if pred_matches(target, level, cur, st) == Some(true) {
                leaf(cur, rng);
                expand_deco(mods, idx + 1, level, rng, cur, leaf, top_uid);
            }
        }
        Mod::NoiseBasedCount { ratio, factor, offset } => {
            // RepeatingPlacement: n = ceil((BIOME_INFO_NOISE(x/factor, z/factor)+offset)*ratio)
            let v = biome_info_noise().value(pos.x as f64 / factor, pos.z as f64 / factor);
            let n = ((v + offset) * (*ratio as f64)).ceil() as i64;
            for _ in 0..n.max(0) {
                expand_deco(mods, idx + 1, level, rng, pos, leaf, top_uid);
            }
        }
        Mod::CountOnEveryLayer(ip) => {
            // 26.3 modify(): do-while over layers; per layer ONE count draw
            // then per-attempt x/z draws; MOTION_BLOCKING start height
            let min_y = level.min_y();
            let mut layer = 0i32;
            loop {
                let mut found_any = false;
                let n = ip.sample(rng).max(0);
                for _ in 0..n {
                    let x = rng.next_int_bound(16) + pos.x;
                    let z = rng.next_int_bound(16) + pos.z;
                    let start_y = level.height(HeightmapTy::MotionBlocking, x, z);
                    let y = find_on_ground_y(level, x, start_y, z, layer, min_y);
                    if y != i32::MAX {
                        found_any = true;
                        expand_deco(mods, idx + 1, level, rng, BlockPos::new(x, y, z), leaf, top_uid);
                    }
                }
                if !found_any {
                    break;
                }
                layer += 1;
            }
        }
        Mod::NoiseThresholdCount { noise_level, below, above } => {
            // 26.3 count(): BIOME_INFO_NOISE(x/200.0, z/200.0) threshold
            let v = biome_info_noise().value(pos.x as f64 / 200.0, pos.z as f64 / 200.0);
            let n = if v < *noise_level { below } else { above };
            for _ in 0..(*n).max(0) {
                expand_deco(mods, idx + 1, level, rng, pos, leaf, top_uid);
            }
        }
        Mod::Unsupported(_) => {}
    }
}

/// 26.3 findOnGroundYPosition: walk down from the MOTION_BLOCKING surface;
/// the Nth (layerToPlaceOn) non-bedrock ground under an empty cell wins.
/// isEmpty = isAir || WATER || LAVA. Returns Integer.MAX_VALUE when exhausted.
fn find_on_ground_y(
    level: &dyn DecoLevelExt,
    x: i32,
    start_y: i32,
    z: i32,
    layer_to_place_on: i32,
    min_y: i32,
) -> i32 {
    let is_empty = |level: &dyn DecoLevelExt, p: BlockPos| -> bool {
        if level.is_air(p) {
            return true;
        }
        let n = level.state_name(p);
        n == "minecraft:water" || n == "minecraft:lava"
    };
    let mut current_empty = is_empty(level, BlockPos::new(x, start_y, z));
    let mut current_layer = 0i32;
    let mut y = start_y;
    while y >= min_y + 1 {
        let below = BlockPos::new(x, y - 1, z);
        let below_empty = is_empty(level, below);
        if !below_empty && current_empty && level.state_name(below) != "minecraft:bedrock" {
            if current_layer == layer_to_place_on {
                return y; // vanilla: currentPos.getY() + 1 where setY(y-1)
            }
            current_layer += 1;
        }
        current_empty = below_empty;
        y -= 1;
    }
    i32::MAX
}
