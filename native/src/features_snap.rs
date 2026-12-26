//! 3x3 region section snapshot for the native deco path (perf pass).
//!
//! The vanilla deco queries (state_is/fluid_is/is_air/is_replaceable/...)
//! used to upcall into Java PER QUERY — 11.6K JNI calls per chunk (state_is
//! alone = 71%). The snapshot copies the 9 region chunks' section palettes +
//! bit-packed storages ONCE per section (lazy, on first touch): one JNI call
//! + one small byte[] copy, then every point query is a decode + array read.
//!
//! Exactness: the palette entries carry FLAG bits computed in Java with the
//! exact vanilla predicates (isAir/blocksMotion/fluid/leaves/replaceable/
//! solid/solidRender/faceSturdy/...), so the native answers are bit-identical
//! to the Java paths they replace. Queries the flags cannot answer
//! (wouldSurvive, exotic tags) fall back to the JNI bridge.
//!
//! Staleness: the snapshot is taken at FIRST TOUCH during THIS chunk's deco —
//! the chunk-scoped overlay (all of this chunk's feature writes) is checked
//! BEFORE the snapshot, and the region's pre-deco state never changes during
//! deco (only features write, and they go through the overlay) — the union is
//! always the live state.

use crate::features_deco::{DecoLevel, DecoLevelExt, HeightmapTy};
use crate::features_placement::BlockPos;
use std::collections::HashMap;

/// FULL pack biome -> placed-refs union (BiomeFilter native path).
/// GLOBAL (not per-ctx): the handshake runs once on pool.firstCtx() but the
/// chunk deco acquires ANY ctx from the pool — a per-ctx map would answer
/// from an empty map on the other ctxs (the 0.084% probe regression).
pub static BIOME_FULL: std::sync::LazyLock<std::sync::RwLock<HashMap<String, Vec<String>>>> =
    std::sync::LazyLock::new(|| std::sync::RwLock::new(HashMap::new()));

/// cont-191: bumped on EVERY BIOME_FULL write (seed + handshake) — uid-set
/// cache entries carrying a stale epoch are rebuilt (the handshake clears and
/// overwrites the map, so a cached set could outlive its refs otherwise).
pub static BIOME_EPOCH: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);

/// cont-200: cached CRUS_BIOMECHK gate — the raw env read was on EVERY
/// biome_has_feature_slow call (~0.2-0.5us x ~0.5M calls/window of pure
/// environ-lock overhead).
static BIOMECHK_ON: std::sync::OnceLock<bool> = std::sync::OnceLock::new();

/// cont-191: per-biome uid BITSET of placed features (BiomeFilter O(1) leg).
/// The linear `refs.iter().any(|p| p == placed)` scan cost O(refs) string
/// compares per memo MISS (284+ calls/chunk); the bitset turns the verdict
/// into one word test. Entry = (epoch, uid_len, uid_fp, bits); the (len, fp)
/// guard pins the entry to the uid_names slice that built it (a different
/// plan would index the same bits differently — fp covers first/last/mid
/// + length so cross-plan hits are effectively impossible), and the epoch
/// guard invalidates on handshake rewrites.
pub static BIOME_UID_SETS: std::sync::LazyLock<
    std::sync::RwLock<HashMap<String, (u64, usize, u64, std::sync::Arc<Vec<u64>>)>>,
> = std::sync::LazyLock::new(|| std::sync::RwLock::new(HashMap::new()));

/// uid_names fingerprint: (len, fxhash64 of first+mid+last contents) — O(1)
/// per call (indices only), computed at build time over the full slice.
fn uid_fp(uid_names: &[String]) -> (usize, u64) {
    let n = uid_names.len();
    if n == 0 {
        return (0, 0);
    }
    let mut h: u64 = 0;
    for s in [0usize, n / 2, n - 1] {
        for b in uid_names[s].as_bytes() {
            h = (h ^ *b as u64).wrapping_mul(0x100000001b3);
        }
        h = h.rotate_left(29) ^ (s as u64);
    }
    (n, h)
}



/// One section: block palette (nameIdx+flags), packed raw, biome palette.
/// cont-214c: pooled — immutable after parse (the air flag and the cell-flag
/// table are build-once caches), shared via Arc across batches through the
/// global SNAP_POOL. The load-epoch stamp moved OUT of the section into the
/// SnapRegion slot (SecSlot::stamp) — a pooled section is stamped per load.
pub struct SnapSection {
    pub sec_y: i32,
    pub bits: u32,
    pub names: Vec<Box<str>>,
    /// (nameIdx, flags) per palette entry
    pub pal: Vec<(u16, u16)>,
    pub raw: Vec<u64>,
    /// cont-176: exact stateFull string per palette entry (Java appends one
    /// per BLOCK palette entry at the payload tail). Empty = absent (old jar
    /// / malformed tail / kill-switch) — state_full falls back to the JNI
    /// upcall, legacy semantics. Cell unpack indexes BOTH pal and full:
    /// the vanilla palette is per-STATE, so full[v] is the exact props of
    /// the cell's state (bare names[] stay deduped for the name lanes).
    pub full: Vec<Box<str>>,
    pub bio_bits: u32,
    pub bio_names: Vec<Box<str>>,
    pub bio_pal: Vec<u16>,
    pub bio_raw: Vec<u64>,
    /// cont-191: section air flag — 0 = unknown, 1 = NO palette entry carries
    /// IS_AIR (the section cannot contain a single air cell), 2 = has air.
    /// Palette-scan lazily computed, Cell-owned (sections are borrowed shared);
    /// a reload rebuilds the section object, so the flag is always fresh-epoch.
    /// Feeds the ore isAdjacentToAir section-proof prune (verdict-neutral: the
    /// prune fires only when every neighbor's section PROVABLY has no air —
    /// the exact scan's answer would be false there).
    /// cont-214c: AtomicU8 (was Cell) — the section is Arc-shared across
    /// deco lanes through the pool; the flag stays build-once.
    pub air_state: std::sync::atomic::AtomicU8,
    /// cont-201: lazily materialized per-CELL flag words ([u32; 4096], ONE
    /// unpack pass per section). The first SIGPROF composition histogram put
    /// snap_flag at 4.3% of native CPU — the per-query palette unpack (bits
    /// decode inside with_snap) dominated every flag query. The array serves
    /// ANY mask in one indexed load with NO decode. Layout: low u16 = the
    /// same pal[v].1 word the per-query path read (bit 15 COLLISION_FULL
    /// stays intact — it rides the low half); high u16 = 0xFFFF iff the cell
    /// decoded (unpack OK) AND its palette entry exists — the exact None
    /// cases of the per-query path (missing section/stale epoch are handled
    /// by with_snap_idx above this layer). Sections are borrowed shared —
    /// OnceLock, rebuilt on reload (fresh section object).
    pub cell_flags: std::sync::OnceLock<std::boxed::Box<[u32; 4096]>>,
}

impl SnapSection {
    /// true = this section holds at least one air palette entry (cached).
    #[inline]
    pub fn air_any(&self) -> bool {
        use std::sync::atomic::Ordering;
        let f = self.air_state.load(Ordering::Relaxed);
        if f == 0 {
            let any = self.pal.iter().any(|&(_, fl)| fl & flags::IS_AIR != 0);
            self.air_state.store(if any { 2 } else { 1 }, Ordering::Relaxed);
            any
        } else {
            f == 2
        }
    }

    /// false = NO air palette entry (cached) — the proof side of the prune.
    #[inline]
    pub fn air_none(&self) -> bool {
        !self.air_any()
    }

    /// cont-236: per-cell decode for the survive-scope band store (the scope
    /// holds sections directly — the region's fresh()/epoch lane does not
    /// apply here). Same unpack/pal/names chain as SnapRegion::block.
    #[inline]
    pub fn cell(&self, x: i32, y: i32, z: i32) -> Option<(&str, u16)> {
        let idx = ((y & 15) as usize) << 8 | ((z & 15) as usize) << 4 | (x & 15) as usize;
        let v = unpack(&self.bits, &self.raw, idx)? as usize;
        let (ni, fl) = *self.pal.get(v)?;
        let name = self.names.get(ni as usize)?;
        Some((name, fl))
    }
}

// ---------------------------------------------------------------------------
// cont-214c: global SNAP_POOL — cross-batch reuse of parsed sections.
//
// The deco batch fetches its 3x3 neighborhood sections from Java per batch
// (~70 fetches/batch x 676 batches; each = Java palette serialization +
// JNI crossing + native parse + 16KB flag-table build). Adjacent batches
// share 8/9 of the neighborhood, and a section's Java state only changes
// when an op-apply (or a delegate feature) writes into it — so the pool
// serves the parsed section for unchanged sections and the batch only pays
// for the diff.
//
// Parity protocol (the reason this is bit-safe):
//   1. A section is immutable after parse (air flag + cell flags are
//      build-once caches, AtomicU8/OnceLock).
//   2. The Java op-apply loop calls decoSnapTakeTouched BEFORE applying —
//      the native side drops the batch's written sections from the pool
//      first; any later fetch re-serializes the mutated Java state. So a
//      pool entry can never outlive the Java state it mirrors.
//   3. Delegate features (vanilla writes through the region) bump the
//      region epoch mid-batch; the driver calls decoSnapPoolClear (whole
//      namespace flush) around delegate batches.
//   4. Namespace = zoom seed (per world) — different worlds never share.
// Kill-switch: CRUS_SNAP_POOL=0 restores the per-batch fetch verbatim.
static SNAP_POOL: std::sync::Mutex<Option<SnapPoolState>> = std::sync::Mutex::new(None);

struct SnapPoolState {
    map: std::collections::HashMap<(u64, i32, i32, i32), std::sync::Arc<SnapSection>>,
    order: std::collections::VecDeque<(u64, i32, i32, i32)>,
}

const SNAP_POOL_CAP: usize = 4096;

/// cont-214c verify mode: every pool hit re-fetches the section fresh and
/// compares content — a mismatch means the pool served a section whose Java
/// state has moved under it (a parity bug); the FRESH section wins and the
/// pool refreshes. Measurement-only (CRUS_SNAP_POOL_VERIFY=1, doubles the
/// fetch cost); the counters land in the fill263 prof stage line.
pub static SNAP_POOL_MATCH: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static SNAP_POOL_MISMATCH: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static SNAP_POOL_PUTS: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static SNAP_POOL_DROPS: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);

pub fn snap_pool_verify_on() -> bool {
    use std::sync::atomic::AtomicI8;
    use std::sync::atomic::Ordering;
    static STATE: AtomicI8 = AtomicI8::new(-1);
    let s = STATE.load(Ordering::Relaxed);
    if s >= 0 {
        return s == 1;
    }
    let on = std::env::var("CRUS_SNAP_POOL_VERIFY").as_deref() == Ok("1");
    STATE.store(if on { 1 } else { 0 }, Ordering::Relaxed);
    on
}

/// Content equality of two parsed sections (the parity surface: every field
/// the deco queries read). Names/full compared as strings; the build-once
/// caches (air flag, cell flags) are DERIVED from these fields.
pub fn snap_sections_equal_pub(a: &SnapSection, b: &SnapSection) -> bool {
    a.sec_y == b.sec_y
        && a.bits == b.bits
        && a.raw == b.raw
        && a.pal == b.pal
        && a.names.iter().map(|s| &**s).eq(b.names.iter().map(|s| &**s))
        && a.full.iter().map(|s| &**s).eq(b.full.iter().map(|s| &**s))
        && a.bio_bits == b.bio_bits
        && a.bio_pal == b.bio_pal
        && a.bio_raw == b.bio_raw
        && a.bio_names.iter().map(|s| &**s).eq(b.bio_names.iter().map(|s| &**s))
}

pub fn snap_pool_enabled() -> bool {
    use std::sync::atomic::AtomicI8;
    use std::sync::atomic::Ordering;
    static STATE: AtomicI8 = AtomicI8::new(-1);
    let s = STATE.load(Ordering::Relaxed);
    if s >= 0 {
        return s == 1;
    }
    let on = std::env::var("CRUS_SNAP_POOL").as_deref() == Ok("1");
    STATE.store(if on { 1 } else { 0 }, Ordering::Relaxed);
    on
}

pub fn snap_pool_get(ns: u64, cx: i32, cz: i32, sy: i32) -> Option<std::sync::Arc<SnapSection>> {
    let guard = SNAP_POOL.lock().unwrap();
    guard.as_ref().and_then(|p| p.map.get(&(ns, cx, cz, sy))).cloned()
}

pub fn snap_pool_put(ns: u64, cx: i32, cz: i32, sy: i32, sec: std::sync::Arc<SnapSection>) {
    SNAP_POOL_PUTS.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    let mut guard = SNAP_POOL.lock().unwrap();
    let p = guard.get_or_insert_with(|| SnapPoolState {
        map: std::collections::HashMap::new(),
        order: std::collections::VecDeque::new(),
    });
    let key = (ns, cx, cz, sy);
    if !p.map.contains_key(&key) {
        p.order.push_back(key);
    }
    p.map.insert(key, sec);
    if p.map.len() > SNAP_POOL_CAP {
        let drop_n = p.map.len() / 2;
        for _ in 0..drop_n {
            if let Some(k) = p.order.pop_front() {
                p.map.remove(&k);
            }
        }
    }
}

pub fn snap_pool_drop_keys(ns: u64, keys: &[(i32, i32, i32)]) {
    if keys.is_empty() {
        return;
    }
    let mut guard = SNAP_POOL.lock().unwrap();
    let Some(p) = guard.as_mut() else { return };
    for &(cx, cz, sy) in keys {
        if p.map.remove(&(ns, cx, cz, sy)).is_some() {
            SNAP_POOL_DROPS.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        }
    }
}

pub fn snap_pool_clear_ns(ns: u64) {
    let mut guard = SNAP_POOL.lock().unwrap();
    if let Some(p) = guard.as_mut() {
        p.map.retain(|k, _| k.0 != ns);
        p.order.retain(|k| k.0 != ns);
    }
}

/// Block palette flag bits — MUST match DecoDriver.stateFlags (Java).
pub mod flags {
    pub const IS_AIR: u16 = 1;
    pub const BLOCKS_MOTION: u16 = 2;
    pub const HAS_FLUID: u16 = 4;
    pub const LEAVES: u16 = 8;
    pub const REPLACEABLE: u16 = 16;
    pub const SOLID: u16 = 32;
    pub const SOLID_RENDER: u16 = 64;
    pub const STURDY_N: u16 = 128;
    pub const STURDY_S: u16 = 256;
    pub const STURDY_E: u16 = 512;
    pub const STURDY_W: u16 = 4096;
    pub const STURDY_UP: u16 = 8192;
    pub const STURDY_DOWN: u16 = 16384;
    pub const FLUID_WATER: u16 = 1024;
    pub const FLUID_LAVA: u16 = 2048;
    /// cont-172: BlockStateBase.isCollisionShapeFullBlock (Java-side cached
    /// flag) — the 26.3 SnowLayerBlock.canSurvive isFaceFull(collision, UP)
    /// clause. The only free bit of the u16 flag word (short on the wire).
    pub const COLLISION_FULL: u16 = 32768;
    /// 6-bit sturdy-face mask: dir order N,S,E,W,UP,DOWN = bits 7,8,9,12,13,14
    pub const STURDY_MASK: u16 =
        STURDY_N | STURDY_S | STURDY_E | STURDY_W | STURDY_UP | STURDY_DOWN;
}

/// cont-214c: a snap slot = the shared section + the epoch stamp it was
/// loaded at. The stamp replaces the old per-section epoch field (the pooled
/// section must stay immutable — the stamp lives here).
pub struct SecSlot {
    pub stamp: u64,
    pub sec: std::sync::Arc<SnapSection>,
}

pub struct SnapRegion {
    pub origin_cx: i32,
    pub origin_cz: i32,
    pub min_sec_y: i32,
    pub n_sec: usize,
    /// bumped by every vanilla delegate feature (they write via the region
    /// directly — the snapshot cannot see those writes)
    /// cont-222: AtomicU64 — the ore fast-memo validates its section against
    /// the epoch WITHOUT taking the snap RefCell borrow (per-cell hot path).
    /// Same-thread ordering only (one ctx = one worker thread); Relaxed is
    /// exactly the Cell semantics it replaces.
    pub epoch: std::sync::atomic::AtomicU64,
    /// (dcx+1)*3*nsec + (dcz+1)*nsec + (sec_y - min_sec_y)
    pub secs: Vec<Option<SecSlot>>,
}

impl SnapRegion {
    pub fn new(origin_cx: i32, origin_cz: i32, min_sec_y: i32, n_sec: usize) -> Self {
        SnapRegion {
            origin_cx,
            origin_cz,
            min_sec_y,
            n_sec,
            epoch: std::sync::atomic::AtomicU64::new(0),
            secs: (0..9 * n_sec).map(|_| None).collect(),
        }
    }

    pub fn reset(&mut self, origin_cx: i32, origin_cz: i32, min_sec_y: i32) {
        self.origin_cx = origin_cx;
        self.origin_cz = origin_cz;
        self.min_sec_y = min_sec_y;
        self.epoch.store(0, std::sync::atomic::Ordering::Relaxed);
        for s in self.secs.iter_mut() {
            *s = None;
        }
    }

    /// vanilla delegate wrote through the region — invalidate everything
    pub fn bump_epoch(&self) {
        self.epoch.store(self.epoch.load(std::sync::atomic::Ordering::Relaxed) + 1, std::sync::atomic::Ordering::Relaxed);
    }

    #[inline]
    pub fn slot(&self, cx: i32, cz: i32, sec_y: i32) -> Option<usize> {
        let dcx = cx - self.origin_cx;
        let dcz = cz - self.origin_cz;
        if !(-1..=1).contains(&dcx) || !(-1..=1).contains(&dcz) {
            return None;
        }
        let sy = sec_y - self.min_sec_y;
        if !(0..self.n_sec as i32).contains(&sy) {
            return None;
        }
        Some(((dcx + 1) as usize * 3 + (dcz + 1) as usize) * self.n_sec + sy as usize)
    }

    /// fresh (loaded at the current epoch) section, if snapshotted
    #[inline]
    fn fresh(&self, cx: i32, cz: i32, sec_y: i32) -> Option<&SnapSection> {
        let slot = self.slot(cx, cz, sec_y)?;
        let es = self.secs.get(slot)?.as_ref()?;
        if es.stamp != self.epoch.load(std::sync::atomic::Ordering::Relaxed) {
            return None; // stale (a vanilla delegate wrote after this load)
        }
        Some(es.sec.as_ref())
    }

    /// Decode the block at (x,y,z): Some((block_name, flags)); None = the
    /// section is not snapshotted (caller falls back to the bridge).
    pub fn block(&self, x: i32, y: i32, z: i32) -> Option<(&str, u16)> {
        let sec_y = y >> 4;
        let sec = self.fresh(x >> 4, z >> 4, sec_y)?;
        let idx = ((y & 15) as usize) << 8 | ((z & 15) as usize) << 4 | (x & 15) as usize;
        let v = unpack(&sec.bits, &sec.raw, idx)? as usize;
        let (ni, fl) = *sec.pal.get(v)?;
        let name = sec.names.get(ni as usize)?;
        Some((name, fl))
    }

    /// Biome name at the raw quart cell (container read; NO zoom — use
    /// biome_zoom for the vanilla BiomeManager.getBiome semantics).
    pub fn biome(&self, x: i32, y: i32, z: i32) -> Option<&str> {
        let sec_y = y >> 4;
        let sec = self.fresh(x >> 4, z >> 4, sec_y)?;
        let qi = ((y & 15) as usize >> 2) << 4 | ((z & 15) as usize >> 2) << 2 | (x & 15) as usize >> 2;
        let v = unpack(&sec.bio_bits, &sec.bio_raw, qi)? as usize;
        let ni = *sec.bio_pal.get(v)?;
        Some(&sec.bio_names[ni as usize])
    }

    /// Biome name at a QUART coordinate (container read).
    pub fn biome_at_quart(&self, qx: i32, qy: i32, qz: i32) -> Option<&str> {
        let sec_y = qy >> 2;
        let sec = self.fresh(qx >> 2, qz >> 2, sec_y)?;
        let idx = ((qy & 3) as usize) << 4 | ((qz & 3) as usize) << 2 | (qx & 3) as usize;
        let v = unpack(&sec.bio_bits, &sec.bio_raw, idx)? as usize;
        let ni = *sec.bio_pal.get(v)?;
        Some(&sec.bio_names[ni as usize])
    }

    /// Full query: does the snapshotted block at pos match ANY of ids?
    /// None = the section is not snapshotted (caller falls back).
    pub fn state_is(&self, x: i32, y: i32, z: i32, ids: &[String]) -> Option<bool> {
        let (name, _) = self.block(x, y, z)?;
        Some(ids.iter().any(|i| i == name))
    }

    /// flag-mask query at pos; None = not snapshotted
    pub fn flag(&self, x: i32, y: i32, z: i32, mask: u16) -> Option<bool> {
        let (_, f) = self.block(x, y, z)?;
        Some(f & mask != 0)
    }

    /// has-sturdy-face by dir (DecoLevel order: 0=down,1=up,2=n,3=s,4=w,5=e)
    pub fn sturdy(&self, x: i32, y: i32, z: i32, dir: u8) -> Option<bool> {
        let bit = match dir {
            0 => flags::STURDY_DOWN,
            1 => flags::STURDY_UP,
            2 => flags::STURDY_N,
            3 => flags::STURDY_S,
            4 => flags::STURDY_W,
            _ => flags::STURDY_E,
        };
        self.flag(x, y, z, bit)
    }

    /// block NAME at pos as a BORROW (hot path: the ore tag test runs per
    /// vein cell — to_string() here was a heap allocation per query).
    pub fn name_ref_at(&self, x: i32, y: i32, z: i32) -> Option<&str> {
        let (n, _) = self.block(x, y, z)?;
        Some(n)
    }

    /// cont-176: exact FULL state string ("ns:block[k=v,...]") at pos from
    /// the trailing per-state full palette. None = no full palette in the
    /// section (old jar / malformed tail) or not snapshotted — the caller
    /// falls back to the JNI stateFull upcall (legacy semantics).
    pub fn state_full_ref(&self, x: i32, y: i32, z: i32) -> Option<&str> {
        let sec_y = y >> 4;
        let sec = self.fresh(x >> 4, z >> 4, sec_y)?;
        let idx = ((y & 15) as usize) << 8 | ((z & 15) as usize) << 4 | (x & 15) as usize;
        let v = unpack(&sec.bits, &sec.raw, idx)? as usize;
        sec.full.get(v).map(|s| s.as_ref())
    }

    /// cont-176: bare block NAME at pos as a BORROW via the per-state
    /// palette (names[] is bare, pal[v].0 is the exact state's nameIdx —
    /// same string the Java stateName upcall builds). None = not
    /// snapshotted — caller falls back to the upcall.
    pub fn state_name_ref(&self, x: i32, y: i32, z: i32) -> Option<&str> {
        let sec_y = y >> 4;
        let sec = self.fresh(x >> 4, z >> 4, sec_y)?;
        let idx = ((y & 15) as usize) << 8 | ((z & 15) as usize) << 4 | (x & 15) as usize;
        let v = unpack(&sec.bits, &sec.raw, idx)? as usize;
        let (ni, _) = *sec.pal.get(v)?;
        sec.names.get(ni as usize).map(|s| s.as_ref())
    }

    /// the block NAME at pos (owned copy — no borrow lifetime leakage)
    pub fn name_at(&self, x: i32, y: i32, z: i32) -> Option<String> {
        let (n, _) = self.block(x, y, z)?;
        Some(n.to_string())
    }

    /// fluid name check: Some(match) when decidable from the flags
    pub fn fluid_is(&self, x: i32, y: i32, z: i32, ids: &[String]) -> Option<bool> {
        let (_, f) = self.block(x, y, z)?;
        if f & flags::FLUID_WATER != 0 {
            return Some(ids.iter().any(|i| i == "minecraft:water"));
        }
        if f & flags::FLUID_LAVA != 0 {
            return Some(ids.iter().any(|i| i == "minecraft:lava"));
        }
        if f & flags::HAS_FLUID != 0 {
            return Some(false); // exotic fluid — not in the vanilla id sets
        }
        Some(false)
    }
}

/// Vanilla SimpleBitStorage decode: values_per_long = 64/bits, value at
/// (idx % vpl) * bits inside long[idx / vpl]. bits == 0 => single-value
/// palette (all cells = palette entry 0, raw is empty).
#[inline]
fn unpack(bits: &u32, raw: &[u64], idx: usize) -> Option<u64> {
    if *bits == 0 {
        return Some(0);
    }
    let vpl = 64 / *bits as usize;
    let li = idx / vpl;
    let sh = (idx % vpl) * *bits as usize;
    let l = *raw.get(li)?;
    Some((l >> sh) & ((1u64 << *bits) - 1))
}

/// cont-223: the per-cell flag-word table build behind cell_flags
/// (get_or_init at snap_flag). The old loop paid a FULL unpack() per cell —
/// div+mod per cell (vpl/li/sh recomputed), Option machinery, a raw.get
/// bounds check per cell, a second pal.get probe per cell: 4096 × ~10 ops
/// per section, and every write-touched section reload rebuilds it per
/// batch (cont-220 write-dominance) — the call_once_force cluster was ~4%
/// of native window CPU. This build iterates LONGS (vpl cells per long,
/// vpl is a power-of-two divisor so li/sh are shifts), hoists the raw
/// bounds check to the long scope (old semantics: raw.get(li) None =>
/// every remaining cell stays 0 — the early break reproduces exactly
/// that), and resolves the palette word through a stack LUT when the
/// packed width is narrow (b <= 8: v < 1<<b <= 256 — lut[v] == 0 for
/// indices past pal.len(), the exact pal.get(v) => None => 0 rule).
/// Bit-exact with the old loop by construction (same cells, same word
/// rule: valid = unpack Some && pal entry exists; word = (f as u32) |
/// 0xFFFF_0000).
fn build_cell_flags(bits: u32, raw: &[u64], pal: &[(u16, u16)]) -> std::boxed::Box<[u32; 4096]> {
    let mut a = std::boxed::Box::new([0u32; 4096]);
    if bits == 0 {
        // unpack() returns Some(0) for every cell; pal.get(0) decides validity
        if let Some(&(_, f)) = pal.first() {
            a.fill((f as u32) | 0xFFFF_0000);
        }
        return a;
    }
    let b = bits as usize;
    let vpl = 64 / b;
    let mask = ((1u64 << b) - 1) as usize;
    let nl = (4096usize + vpl - 1) / vpl;
    let mut lut = [0u32; 256];
    let use_lut = b <= 8 && pal.len() <= (1usize << b);
    if use_lut {
        for (i, &(_, f)) in pal.iter().enumerate() {
            lut[i] = (f as u32) | 0xFFFF_0000;
        }
    }
    let mut i = 0usize;
    for li in 0..nl {
        let Some(&l) = raw.get(li) else { break };
        let mut sh = 0usize;
        for _ in 0..vpl {
            if i >= 4096 {
                break;
            }
            let v = ((l >> sh) & (mask as u64)) as usize;
            a[i] = if use_lut {
                lut[v]
            } else {
                pal.get(v).map_or(0, |&(_, f)| (f as u32) | 0xFFFF_0000)
            };
            i += 1;
            sh += b;
        }
    }
    a
}

/// Parse the DecoDriver.decoSnapSection little-endian payload.
/// cont-221: biome-ONLY section payload (decoSnapBiome0 lane). The quart
/// ensure-fix economics (cont-220 post-mortem) proved a FULL section fetch
/// (~1-2KB, parse 3 sections, 8-15µs) costs more than the bioft upcall it
/// replaces; a biome-only payload (~200B: bits + palette names + raw) flips
/// the trade to ~1µs. Cached per batch in ChunkLevel.bio_secs — the fetch
/// happens once per (cx, cz, sec_y) per batch, every other quart read in
/// that section resolves from the map with zero JNI traffic.
pub struct BioSnap {
    pub sec_y: i32,
    pub bio_bits: u32,
    pub bio_names: Vec<Box<str>>,
    pub bio_pal: Vec<u16>,
    pub bio_raw: Vec<u64>,
}

impl BioSnap {
    /// biome NAME at the raw quart cell (container read; NO zoom).
    #[inline]
    pub fn quart(&self, qx: i32, qy: i32, qz: i32) -> Option<&str> {
        let idx = ((qy & 3) as usize) << 4 | ((qz & 3) as usize) << 2 | (qx & 3) as usize;
        let v = unpack(&self.bio_bits, &self.bio_raw, idx)? as usize;
        let ni = *self.bio_pal.get(v)? as usize;
        Some(&self.bio_names[ni])
    }
}

#[inline]
fn bio_lane_on() -> bool {
    static ON: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *ON.get_or_init(|| std::env::var("CRUS_BIO_LANE").map_or(true, |v| v != "0"))
}

/// cont-221: parse the decoSnapBiome0 payload —
/// [secY i32][bio_bits i32 (negative = absent, the parse_section
/// convention)][pal_len i32][pal u16 × len][raw_len i32][raw u64 × len]
/// [names cnt i32][u16 len + utf8 × cnt]. Block fields stay empty by
/// construction — BioSnap never serves block reads.
pub fn parse_bio_section(data: &[u8]) -> Option<BioSnap> {
    let mut p = 0usize;
    macro_rules! ri32 {
        () => {{
            if p + 4 > data.len() {
                return None;
            }
            let v = i32::from_le_bytes(data[p..p + 4].try_into().ok()?);
            p += 4;
            v
        }};
    }
    macro_rules! ru16 {
        () => {{
            if p + 2 > data.len() {
                return None;
            }
            let v = u16::from_le_bytes(data[p..p + 2].try_into().ok()?);
            p += 2;
            v
        }};
    }
    macro_rules! ru64 {
        () => {{
            if p + 8 > data.len() {
                return None;
            }
            let v = u64::from_le_bytes(data[p..p + 8].try_into().ok()?);
            p += 8;
            v
        }};
    }
    let sec_y = ri32!();
    let bits = ri32!();
    if bits < 0 {
        // out-of-range section marker (si out of bounds) — the parse_section
        // convention verbatim
        return None;
    }
    let bio_bits = bits;
    let bio_len = ri32!() as usize;
    let mut bio_pal: Vec<u16> = Vec::with_capacity(bio_len);
    for _ in 0..bio_len {
        bio_pal.push(ru16!());
    }
    let bio_raw_len = ri32!() as usize;
    let mut bio_raw = Vec::with_capacity(bio_raw_len);
    for _ in 0..bio_raw_len {
        bio_raw.push(ru64!());
    }
    let n_bio = ri32!() as usize;
    let mut bio_names: Vec<Box<str>> = Vec::with_capacity(n_bio);
    for _ in 0..n_bio {
        let l = ru16!() as usize;
        if p + l > data.len() {
            return None;
        }
        bio_names.push(std::str::from_utf8(&data[p..p + l]).ok()?.into());
        p += l;
    }
    Some(BioSnap {
        sec_y,
        bio_bits: bio_bits as u32,
        bio_names,
        bio_pal,
        bio_raw,
    })
}

pub fn parse_section(data: &[u8]) -> Option<SnapSection> {
    let mut p = 0usize;
    macro_rules! ri32 {
        () => {{
            if p + 4 > data.len() {
                return None;
            }
            let v = i32::from_le_bytes(data[p..p + 4].try_into().ok()?);
            p += 4;
            v
        }};
    }
    macro_rules! ru16 {
        () => {{
            if p + 2 > data.len() {
                return None;
            }
            let v = u16::from_le_bytes(data[p..p + 2].try_into().ok()?);
            p += 2;
            v
        }};
    }
    macro_rules! ru64 {
        () => {{
            if p + 8 > data.len() {
                return None;
            }
            let v = u64::from_le_bytes(data[p..p + 8].try_into().ok()?);
            p += 8;
            v
        }};
    }
    let sec_y = ri32!();
    let bits = ri32!();
    if bits < 0 {
        // out-of-range section marker (si out of bounds)
        return None;
    }
    let pal_len = ri32!() as usize;
    let mut names: Vec<Box<str>> = Vec::new();
    let mut pal: Vec<(u16, u16)> = Vec::with_capacity(pal_len);
    for _ in 0..pal_len {
        let ni = ru16!();
        let fl = ru16!();
        pal.push((ni, fl));
    }
    let raw_len = ri32!() as usize;
    let mut raw = Vec::with_capacity(raw_len);
    for _ in 0..raw_len {
        raw.push(ru64!());
    }
    let bio_bits = ri32!();
    let bio_len = ri32!() as usize;
    let mut bio_names: Vec<Box<str>> = Vec::new();
    let mut bio_pal: Vec<u16> = Vec::with_capacity(bio_len);
    for _ in 0..bio_len {
        bio_pal.push(ru16!());
    }
    let bio_raw_len = ri32!() as usize;
    let mut bio_raw = Vec::with_capacity(bio_raw_len);
    for _ in 0..bio_raw_len {
        bio_raw.push(ru64!());
    }
    let n_names = ri32!() as usize;
    for _ in 0..n_names {
        let l = ru16!() as usize;
        if p + l > data.len() {
            return None;
        }
        names.push(std::str::from_utf8(&data[p..p + l]).ok()?.into());
        p += l;
    }
    let n_bio = ri32!() as usize;
    for _ in 0..n_bio {
        let l = ru16!() as usize;
        if p + l > data.len() {
            return None;
        }
        bio_names.push(std::str::from_utf8(&data[p..p + l]).ok()?.into());
        p += l;
    }
    // cont-176: optional trailing per-STATE full-string palette —
    // [i32 cnt][per entry: u16 len + utf8]. Strictly tolerant: absent (old
    // jar) or malformed → full stays empty and the section parses fine
    // (state_full falls back to the JNI upcall). The count must match the
    // block palette size — the cell unpack indexes both arrays.
    let mut full: Vec<Box<str>> = Vec::new();
    if p + 4 <= data.len() {
        let fc = i32::from_le_bytes(data[p..p + 4].try_into().unwrap()) as usize;
        p += 4;
        if fc > 0 && fc == pal.len() {
            let mut v: Vec<Box<str>> = Vec::with_capacity(fc);
            let mut ok = true;
            for _ in 0..fc {
                if p + 2 > data.len() {
                    ok = false;
                    break;
                }
                let l = u16::from_le_bytes(data[p..p + 2].try_into().unwrap()) as usize;
                p += 2;
                if p + l > data.len() {
                    ok = false;
                    break;
                }
                match std::str::from_utf8(&data[p..p + l]) {
                    Ok(s) => v.push(s.into()),
                    Err(_) => {
                        ok = false;
                        break;
                    }
                }
                p += l;
            }
            if ok {
                full = v;
            }
        }
    }
    Some(SnapSection {
        sec_y,
        bits: bits as u32,
        names,
        pal,
        raw,
        full,
        bio_bits: bio_bits as u32,
        bio_names,
        bio_pal,
        bio_raw,
        air_state: std::sync::atomic::AtomicU8::new(0),
        cell_flags: std::sync::OnceLock::new(),
    })
}

// ---------------------------------------------------------------------------
// ChunkLevel: overlay (chunk-scoped) -> snapshot -> JNI bridge
// ---------------------------------------------------------------------------

/// Chunk-scoped feature-write overlay map (all of this chunk's feature
/// writes; vanilla setBlock semantics — later features read earlier writes).
/// cont-116: multiply-xor hasher for the overlay's coordinate keys — std's
/// default SipHash-1-3 spends ~30-40ns per (i32,i32,i32) probe; the ore cell
/// loop pays it on EVERY candidate (tag_is / state_is probes + the 6-neighbor
/// is_adjacent_to_air scan). Tuple Hash calls write_i32 per field; three
/// multiply-xor rotations avalanche enough for world-coord keys (collisions
/// fall back to key equality — correctness is unaffected, only clustering).
#[derive(Default)]
pub struct OvHasher(u64);
impl std::hash::Hasher for OvHasher {
    #[inline]
    fn finish(&self) -> u64 {
        self.0
    }
    #[inline]
    fn write(&mut self, _b: &[u8]) {
        // unreachable for integer keys via the tuple Hash impl; a benign
        // mix keeps the contract if a byte-typed key ever lands here
        self.0 = self.0.rotate_left(29) ^ 0x9E3779B97F4A7C15;
    }
    #[inline]
    fn write_i32(&mut self, v: i32) {
        self.0 = (self.0 ^ ((v as u64).wrapping_mul(0x9E3779B97F4A7C15))).rotate_left(29);
    }
    // cont-201: the same multiply-xor mix for the other int widths — the hot
    // memos key on (i32,i32,i32,u32) / (usize,u16) tuples; the std default
    // impls would forward every field to write() (SipHash cost again).
    #[inline]
    fn write_u32(&mut self, v: u32) {
        self.write_i32(v as i32);
    }
    #[inline]
    fn write_u16(&mut self, v: u16) {
        self.write_i32(v as i32);
    }
    #[inline]
    fn write_u8(&mut self, v: u8) {
        self.write_i32(v as i32);
    }
    #[inline]
    fn write_i16(&mut self, v: i16) {
        self.write_i32(v as i32);
    }
    #[inline]
    fn write_i8(&mut self, v: i8) {
        self.write_i32(v as i32);
    }
    #[inline]
    fn write_i64(&mut self, v: i64) {
        self.0 = (self.0
            ^ ((v as u64).wrapping_mul(0x9E3779B97F4A7C15))
            ^ ((v as u64) >> 32).wrapping_mul(0xC2B2AE3D27D4EB4F))
            .rotate_left(29);
    }
    #[inline]
    fn write_u64(&mut self, v: u64) {
        self.write_i64(v as i64);
    }
    #[inline]
    fn write_usize(&mut self, v: usize) {
        self.write_i64(v as i64);
    }
    #[inline]
    fn write_isize(&mut self, v: isize) {
        self.write_i64(v as i64);
    }
}

/// cont-201: FNV-1a for the str-keyed intern maps — std's RandomState is
/// per-process-seeded SipHash-1-3 (~30-40ns per probe); the interner only
/// ever LOOKS UP (ids come from the dense Vec side), so the hash function
/// choice is output-neutral (probe order cannot change a lookup result).
pub struct StrHasher(u64);
impl Default for StrHasher {
    fn default() -> Self {
        StrHasher(0xCBF29CE484222325) // FNV offset basis
    }
}
impl std::hash::Hasher for StrHasher {
    #[inline]
    fn finish(&self) -> u64 {
        self.0
    }
    #[inline]
    fn write(&mut self, b: &[u8]) {
        let mut h = self.0;
        for &byte in b {
            h ^= byte as u64;
            h = h.wrapping_mul(0x100000001B3);
        }
        self.0 = h;
    }
}

/// cont-201: coordinate-keyed map with the fast multiply-xor hasher — the
/// sampler showed the std SipHash memos at 14.1% of native CPU (biof_memo,
/// biome_quart_ids, gate_hm, tag_memo, ov_cols are ALL lookup-only or
/// documented order-insensitive; see each field's doc).
pub type CoordMap<K, V> = std::collections::HashMap<K, V, std::hash::BuildHasherDefault<OvHasher>>;

/// cont-202: str-keyed map with FNV-1a (StrHasher) — the st_memo per-level
/// state-flags memo (String-keyed SipHash + shared Mutex per query killed).
pub type StrMap<V> = std::collections::HashMap<Box<str>, V, std::hash::BuildHasherDefault<StrHasher>>;

/// cont-215: process-wide state-string intern pool for overlay values.
/// The deco op stream writes ~1.5M overlay entries/window; every value
/// string comes from the finite registry/cfg state set, so the pool is
/// bounded (hundreds of unique states). The overlay map stores Rc<str>
/// clones (refcount bump — no alloc/free per write, and the chunk-begin
/// clear() drops refcounts only; the string mass lives once in the pool).
/// Same string contents by construction — read-only semantics untouched.
static OV_INTERN: std::sync::RwLock<
    Option<std::collections::HashMap<Box<str>, std::sync::Arc<str>, std::hash::BuildHasherDefault<OvHasher>>>,
> = std::sync::RwLock::new(None);

/// intern a state string -> shared Arc (allocs only on the first sight of
/// the exact string; races may briefly produce duplicate Arc instances with
/// identical contents — read-side equivalence is by content, so no diverge).
/// Arc (not Rc): the overlay/ctx travels across deco lanes — values must be
/// Send+Sync (same discipline as the cont-214c AtomicU8 air_state).
#[inline]
pub(crate) fn ov_intern(state: &str) -> std::sync::Arc<str> {
    if let Ok(g) = OV_INTERN.read() {
        if let Some(m) = g.as_ref() {
            if let Some(rc) = m.get(state) {
                return rc.clone();
            }
        }
    }
    let rc: std::sync::Arc<str> = std::sync::Arc::from(state);
    if let Ok(mut g) = OV_INTERN.write() {
        let m = g.get_or_insert_with(Default::default);
        if let Some(win) = m.get(state) {
            return win.clone();
        }
        m.insert(Box::from(state), rc.clone());
    }
    rc
}

/// cont-116: OvMap with the fast coordinate hasher (cont-215: interned
/// Arc<str> values — see OV_INTERN).
pub type OvVal = std::sync::Arc<str>;
pub type OvMap = std::collections::HashMap<(i32, i32, i32), OvVal, std::hash::BuildHasherDefault<OvHasher>>;

/// cont-218: the deco-batch chunk overlay stores the decoStates SID (u16)
/// instead of the state string. The sid space IS the op stream's state space
/// (DecoOp.state — the same state_index resolution), so:
///  - the write path drops the per-op Arc<str> clone + OV_INTERN RwLock probe
///    + string hash (the value is a plain u16 store);
///  - reads map sid -> name via the DecoState.states table (identical
///    contents by construction — the sid was resolved from the very string
///    the old map would have stored);
///  - SET semantics (last write wins), unconditional remove (ops-dropped),
///    first-write column tracking — all bit-compatible with the old map.
pub type OvSid = std::collections::HashMap<(i32, i32, i32), u16, std::hash::BuildHasherDefault<OvHasher>>;

/// cont-228 (reconstructed from the deployed canon so 69e0e87e / jar
/// 3988b889, lost with sandbox recycle #48): OvCols flat index + per-store
/// y-vec pool. The legacy lane is a CoordMap<(i32, i32), Vec<i32>> per
/// column; every first-write pays a hash+probe, and freeze v3 / clear pay a
/// full-map walk. The flat lane answers the column probe from a 64x64 slot
/// grid keyed (x & 63, z & 63):
///   - the emit path gates writes to rel(-16..=31) = a 48-wide block window
///     anchored at a chunk boundary; any 48-wide window is collision-free
///     mod 64 (48 < 64), so (x&63, z&63) is injective over ALL writable
///     columns — no anchor to hold, nothing to go stale;
///   - drained column vecs land in a pool (clear() — capacity kept), so the
///     warm column set of the next chunk reuses the previous chunk's vecs
///     instead of malloc/free churn on the 1.1M-op window;
///   - `touched` holds (slot, x, z) of non-empty columns in first-touch
///     order — freeze v3 and clear walk that (slot bits alone cannot
///     reconstruct absolute coords).
/// Consumers are order-insensitive by construction (ov_window_has: exact
/// per-column predicate; freeze v3: "the raise direction is
/// order-insensitive for a single map"; drop_overlay: per-column retain),
/// so the flat iteration order vs the legacy map order is semantically
/// invisible. The legacy lane stays byte-identical — kill-switch
/// CRUS_OVCOLS_FLAT=0 keeps every store op on the CoordMap path.
pub struct OvColsFlat {
    slots: Box<[Option<Vec<i32>>]>,
    touched: Vec<(u16, i32, i32)>,
    pool: Vec<Vec<i32>>,
}

#[inline]
fn ovcols_slot(x: i32, z: i32) -> usize {
    (((x & 63) as usize) << 6) | ((z & 63) as usize)
}

impl OvColsFlat {
    fn new() -> Self {
        OvColsFlat {
            slots: std::iter::repeat(None)
                .take(4096)
                .collect::<Vec<Option<Vec<i32>>>>()
                .into_boxed_slice(),
            touched: Vec::new(),
            pool: Vec::new(),
        }
    }

    #[inline]
    fn push(&mut self, x: i32, z: i32, y: i32) {
        let s = ovcols_slot(x, z);
        if self.slots[s].is_none() {
            let mut v = self.pool.pop().unwrap_or_default();
            v.clear();
            self.slots[s] = Some(v);
            self.touched.push((s as u16, x, z));
        }
        if let Some(v) = self.slots[s].as_mut() {
            v.push(y);
        }
    }

    #[inline]
    fn window_has(&self, x: i32, z: i32, y0: i32, y1: i32) -> bool {
        self.slots[ovcols_slot(x, z)]
            .as_ref()
            .map_or(false, |v| v.iter().any(|&y| y >= y0 && y <= y1))
    }

    /// drop one y from a column (the ops-dropped prune). The conservative
    /// direction is safe either way: a stale y only makes the window probe
    /// bail (kept exact here — one linear retain, the legacy lane's shape).
    fn drop_y(&mut self, x: i32, z: i32, y: i32) {
        let s = ovcols_slot(x, z);
        let now_empty = if let Some(v) = self.slots[s].as_mut() {
            v.retain(|&yy| yy != y);
            v.is_empty()
        } else {
            false
        };
        if now_empty {
            if let Some(v) = self.slots[s].take() {
                self.pool.push(v);
            }
            if let Some(p) = self.touched.iter().position(|&(ts, _, _)| ts as usize == s) {
                self.touched.swap_remove(p);
            }
        }
    }

    /// freeze v3 walk: every (x, z, y) overlay entry (first-touch order —
    /// semantically invisible to the consumer).
    fn for_each(&self, mut f: impl FnMut(i32, i32, i32)) {
        for &(s, x, z) in &self.touched {
            if let Some(v) = self.slots[s as usize].as_ref() {
                for &y in v {
                    f(x, z, y);
                }
            }
        }
    }

    /// chunk/delegate boundary: drain every column into the pool (capacity
    /// retained), reset the grid. No allocation on the warm path.
    fn clear(&mut self) {
        for &(s, _, _) in &self.touched {
            if let Some(v) = self.slots[s as usize].take() {
                self.pool.push(v);
            }
        }
        // pool cap: keep at most the full grid — beyond that the vecs would
        // be dead weight (a chunk cannot have more non-empty columns than
        // the grid holds).
        if self.pool.len() > 4096 {
            self.pool.truncate(4096);
        }
        self.touched.clear();
    }
}

/// cont-228: the ov_cols store — flat lane (default) or the legacy CoordMap
/// lane (CRUS_OVCOLS_FLAT=0). Only the ACTIVE lane is touched; the other
/// stays empty, so clear/drop/iterate are lane-local and the legacy path is
/// byte-identical to the cont-227 canon.
pub struct OvColsStore {
    flat: OvColsFlat,
    map: CoordMap<(i32, i32), Vec<i32>>,
}

impl Default for OvColsStore {
    fn default() -> Self {
        OvColsStore::new()
    }
}

#[inline]
fn ovcols_flat_on() -> bool {
    static ON: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *ON.get_or_init(|| !std::env::var("CRUS_OVCOLS_FLAT").map_or(false, |v| v == "0"))
}

/// cont-229: state-pure last-decode slot kill-switch (CRUS_DECODE_CACHE=0
/// keeps the same-block chain pass-through — the bisect tool).
#[inline]
fn decode_cache_on() -> bool {
    static ON: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *ON.get_or_init(|| !std::env::var("CRUS_DECODE_CACHE").map_or(false, |v| v == "0"))
}

impl OvColsStore {
    pub fn new() -> Self {
        OvColsStore {
            flat: OvColsFlat::new(),
            map: Default::default(),
        }
    }

    /// first-write column push (the entry().or_default().push(y) sequence).
    #[inline]
    pub fn push(&mut self, x: i32, z: i32, y: i32) {
        if ovcols_flat_on() {
            self.flat.push(x, z, y);
        } else {
            self.map.entry((x, z)).or_default().push(y);
        }
    }

    /// the EnvScan window probe (per-column any()).
    #[inline]
    pub fn window_has(&self, x: i32, z: i32, y0: i32, y1: i32) -> bool {
        if ovcols_flat_on() {
            self.flat.window_has(x, z, y0, y1)
        } else {
            self.map
                .get(&(x, z))
                .map_or(false, |ys| ys.iter().any(|&y| y >= y0 && y <= y1))
        }
    }

    /// the ops-dropped per-column prune.
    pub fn drop_y(&mut self, x: i32, z: i32, y: i32) {
        if ovcols_flat_on() {
            self.flat.drop_y(x, z, y);
        } else if let Some(v) = self.map.get_mut(&(x, z)) {
            v.retain(|&yy| yy != y);
            if v.is_empty() {
                self.map.remove(&(x, z));
            }
        }
    }

    /// freeze v3: walk every overlay column entry.
    pub fn for_each(&self, mut f: impl FnMut(i32, i32, i32)) {
        if ovcols_flat_on() {
            self.flat.for_each(f);
        } else {
            for ((x, z), ys) in self.map.iter() {
                for &y in ys {
                    f(*x, *z, y);
                }
            }
        }
    }

    /// chunk/delegate boundary clear (drains flat vecs to the pool; the
    /// legacy lane's plain clear()).
    pub fn clear(&mut self) {
        if ovcols_flat_on() {
            self.flat.clear();
        } else {
            self.map.clear();
        }
    }
}

/// cont-218: an overlay cell's resolved state string — Reg borrows the
/// decoStates table ('a), Local clones the Arc out of the ctx-level
/// unknown-state registry. Deref<str> keeps the read call sites unchanged.
pub enum OvName<'a> {
    Reg(&'a str),
    Local(std::sync::Arc<str>),
}

impl std::ops::Deref for OvName<'_> {
    type Target = str;
    #[inline]
    fn deref(&self) -> &str {
        match self {
            OvName::Reg(s) => s,
            OvName::Local(s) => s,
        }
    }
}

/// cont-218: native-only name registry for states ABSENT from the decoStates
/// handshake table (sea_pickle/twisting_vines randomized_int variants — the
/// index_randint_variants coverage is BlockColumn-only by design). The overlay
/// stores sid | 0x8000 for those; reads map back through this table. Cleared
/// with the chunk overlay (decoChunkBegin / decoDelegateMark).
#[derive(Default)]
pub struct LocalNames {
    pub names: Vec<std::sync::Arc<str>>,
    pub index: std::collections::HashMap<std::sync::Arc<str>, u16>,
}

impl LocalNames {
    /// chunk-begin clear
    pub fn clear(&mut self) {
        self.names.clear();
        self.index.clear();
    }

    /// intern `name` -> a senior-bit sid (0x8000 | slot)
    pub fn intern(&mut self, name: &str) -> u16 {
        if let Some(&sid) = self.index.get(name) {
            return sid;
        }
        let sid = 0x8000u16 | (self.names.len() as u16).min(0x7FFF);
        let arc: std::sync::Arc<str> = std::sync::Arc::from(name);
        self.names.push(arc.clone());
        self.index.insert(arc, sid);
        sid
    }
}

/// Wrapper: the per-chunk overlay over the region snapshot over the JNI
/// bridge. Replaces the per-feature OverlayLevel in the deco path.
/// cont-184: per-fill OCEAN_FLOOR_WG height grid + square-window sparse max
/// over the 3x3-chunk block area (48x48) around the owning chunk. The ore
/// vein gate re-scans up to 256 columns per vein (~20k height() reads per
/// fill measured); the grid memoizes every column once and the sparse table
/// answers "max over the vein box" in 4 array reads — ok == (max >= y0) is
/// the EXACT same predicate the row-major early-break scan computes
/// (order-free; the scan's partial gate_h max is trace-only). Built lazily
/// on the ~32nd gate of a fill (break-even: 32 gates x ~22us scan ≈ 0.7ms
/// build), dropped on any actual WG height change (see hm_update).
struct GateGrid {
    /// block coords of cell (0, 0)
    gx0: i32,
    gz0: i32,
    /// base grid: height at (gx0 + i, gz0 + j) -> cur[i + j*GN]
    cur: Vec<i32>,
    /// sparse levels k=0..=GLEV: st[k][i + j*GN] = max over the 2^k x 2^k
    /// square at (i, j); edge cells past GN-2^k are never queried (the vein
    /// box is always inside the grid) and hold i32::MIN.
    st: Vec<Vec<i32>>,
}

const GN: usize = 48;
/// vein box side = width+1 <= 17 (size 33 ore: r=8) -> floor(log2(17)) = 4
const GLEV: usize = 4;

impl GateGrid {
    /// direct build from a pre-read 48x48 base grid (cont-184: the caller
    /// copies the 3x3 chunk vecs in 9 locked slices — ~5us — instead of 2304
    /// per-column height() calls at ~250ns each).
    fn from_cur(gx0: i32, gz0: i32, cur: Vec<i32>) -> GateGrid {
        let mut st: Vec<Vec<i32>> = Vec::with_capacity(GLEV + 1);
        st.push(cur);
        for k in 1..=GLEV {
            let prev = &st[k - 1];
            let step = 1usize << (k - 1);
            let mut lvl = vec![i32::MIN; GN * GN];
            for j in 0..GN {
                for i in 0..GN {
                    if i + step < GN && j + step < GN {
                        let a = prev[i + j * GN];
                        let b = prev[i + step + j * GN];
                        let c = prev[i + (j + step) * GN];
                        let d = prev[i + step + (j + step) * GN];
                        lvl[i + j * GN] = a.max(b).max(c).max(d);
                    }
                }
            }
            st.push(lvl);
        }
        GateGrid { gx0, gz0, cur: st[0].clone(), st }
    }

    /// exact max over the w x w square at (x0, z0); w <= 17, the square must
    /// sit inside the grid (the vein box is always chunk ±8 < chunk ±16).
    fn box_max(&self, x0: i32, z0: i32, w: i32) -> i32 {
        let ix = (x0 - self.gx0) as usize;
        let iz = (z0 - self.gz0) as usize;
        let wu = w as usize;
        let k = (usize::BITS - wu.leading_zeros() - 1) as usize; // floor log2
        let step = 1usize << k;
        let off = wu - step;
        let s = &self.st[k];
        let a = s[ix + iz * GN];
        let b = s[ix + off + iz * GN];
        let c = s[ix + (iz + off) * GN];
        let d = s[ix + off + (iz + off) * GN];
        a.max(b).max(c).max(d)
    }
}

// cont-200 BIOF-ID: global biome-name interner — the quart->id grids and
// per-id bitset caches key on a dense u32 instead of String clones. Biome
// sets are fixed at pack load; ids are assigned once under the write lock.
static BIOME_INTERN: std::sync::LazyLock<
    std::sync::RwLock<(
        std::collections::HashMap<Box<str>, u32, std::hash::BuildHasherDefault<StrHasher>>,
        Vec<Box<str>>,
    ),
>> = std::sync::LazyLock::new(|| std::sync::RwLock::new((Default::default(), Vec::new())));

thread_local! {
    /// cont-224 biome_intern fast slot: a byte-copy of the last interned name
    /// (+ its id). Content-verified (a byte compare against OUR copy — no
    /// pointer trickery: a dropped section's memory can be reused by a
    /// different string and a bare (ptr,len) check would alias). One slot:
    /// quart reads in a run repeat the same biome name.
    static BIOMINTERN_SLOT: std::cell::RefCell<Option<(std::boxed::Box<[u8]>, u32)>>
        = const { std::cell::RefCell::new(None) };
}

#[inline]
fn biome_intern_memo_get(name: &str) -> Option<u32> {
    BIOMINTERN_SLOT.with(|s| {
        s.borrow().as_ref().and_then(|(bytes, id)| {
            if bytes.as_ref() == name.as_bytes() {
                Some(*id)
            } else {
                None
            }
        })
    })
}

#[inline]
fn biome_intern_memo_put(name: &str, id: u32) {
    BIOMINTERN_SLOT.with(|s| {
        *s.borrow_mut() = Some((name.as_bytes().to_vec().into_boxed_slice(), id));
    });
}

pub fn biome_intern(name: &str) -> u32 {
    // cont-224: thread-local content-verified fast path — the quart biome
    // names repeat within a run, so the byte compare against the local copy
    // replaces the RwLock read (contended on the 2-core box: ~1.8% native)
    // and the String-hash probe. Misses take the lock path verbatim.
    // Kill-switch CRUS_BIOINTERN_MEMO=0 restores the lock path.
    static MEMO_ON: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    let memo = *MEMO_ON.get_or_init(|| std::env::var("CRUS_BIOINTERN_MEMO").ok().as_deref() != Some("0"));
    if memo {
        if let Some(id) = biome_intern_memo_get(name) {
            return id;
        }
    }
    if let Ok(m) = BIOME_INTERN.read() {
        if let Some(&id) = m.0.get(name) {
            if memo {
                biome_intern_memo_put(name, id);
            }
            return id;
        }
    }
    let mut w = BIOME_INTERN.write().expect("biome intern lock");
    let next = w.1.len() as u32;
    let id = *w.0.entry(name.into()).or_insert(next);
    if id == next {
        w.1.push(name.into());
    }
    if memo {
        biome_intern_memo_put(name, id);
    }
    id
}

pub fn biome_intern_name(id: u32) -> String {
    let r = BIOME_INTERN.read().expect("biome intern lock");
    r.1.get(id as usize)
        .map(|s| s.to_string())
        .unwrap_or_default()
}

/// cont-227: 1-slot (chunk, column) tops cache for the hm_update buried
/// early-out. The cont-203 buried probe paid a CoordMap probe + Arc clone
/// + Mutex lock on EVERY emitted op (1.1M ore ops/window); veins write
/// clustered columns, so the slot (keyed chunk+column, content = the two
/// cached-arc tops) turns the probe into 3 int compares. Validity: the arc
/// identity per chunk is stable for the DecoCtx lifetime (chunk_hms
/// get-or-insert, gate_hm_arc insert-on-miss — the grid build re-inserts
/// the SAME object), the bridge lane's map arc is frozen (loader returns a
/// throwaway clone), the JNI lane's arc mutates only through the level's
/// own fall-through which refills the slot with the post-update tops.
/// Kill-switch CRUS_HM_TOPSLOT=0 restores the per-op map probe.
#[derive(Clone, Copy)]
pub struct HmTopSlot {
    cx: i32,
    cz: i32,
    idx: u16,
    ok: bool,
    ws: Option<i32>,
    of: Option<i32>,
}

pub struct ChunkLevel<'a> {
    inner: &'a dyn DecoLevelExt,
    ov: &'a std::cell::RefCell<crate::features_snap::OvSid>,
    /// cont-218: decoStates names by sid (DecoState.states) — the overlay
    /// read-back (read_overlay/state_name/flag probes) maps sid -> name
    /// exactly like the old Arc<str> values did.
    state_names: &'a [String],
    /// cont-218: the decoSetFlags handshake bytes snapshot (Arc clone of the
    /// DecoCtx-cached vector — the handshake fires once per process BEFORE the
    /// first ChunkLevel is built, so the snapshot is complete; empty vector =
    /// handshake failed = the old st_flags-closure None semantics).
    flags_snap: std::sync::Arc<Vec<u8>>,
    /// cont-218: the local unknown-state name registry (DecoCtx.chunk_ov_names)
    ov_names: &'a std::cell::RefCell<LocalNames>,
    /// (x, z) -> ys of the chunk overlay entries in that column (the
    /// EnvScan column fastpath's window probe — maintained by write_overlay,
    /// pruned by the ops-dropped removal, cleared with the overlay).
    /// cont-228: OvColsStore = flat 64x64 slot grid + pooled y-vecs
    /// (default) or the legacy CoordMap lane (CRUS_OVCOLS_FLAT=0).
    ov_cols: &'a std::cell::RefCell<crate::features_snap::OvColsStore>,
    /// cont-229: the ov CONTENT generation (DecoCtx.chunk_ov_gen — bumped on
    /// every overlay mutation: writes, drops, delegate marks, ops-dropped).
    /// The decode slot validates against it + the snap epoch: any mutator of
    /// the three-lane chain answer bumps one of the two, so a validated slot
    /// entry is provably current (the lesson-D replacement — the cont-227
    /// verdict memo had NO mutator invalidation and broke on the moss-disk
    /// class; here the verdict is recomputed per call, only the pure decode
    /// is cached).
    ov_gen: &'a std::cell::Cell<u64>,
    /// cont-229: state-pure last-decode slot — (pos, epoch, ovgen, sid) of
    /// the LAST ov-lane decode. Ov entries only: the sid -> name resolution
    /// is immutable (the decoStates/local tables are frozen), so the cached
    /// sid IS the decode; snap-lane answers are not cached (with_snap
    /// dominates their cost and the palette idx alone saves nothing).
    /// Kill-switch CRUS_DECODE_CACHE=0 keeps reads pass-through.
    decode_slot: std::cell::Cell<Option<(i32, i32, i32, u64, u64, u16)>>,
    snap: &'a std::cell::RefCell<SnapRegion>,
    /// bridge fallback loader for missing sections
    loader: &'a dyn Fn(i32, i32, i32) -> Option<std::sync::Arc<SnapSection>>,
    /// WG heightmap handshake loader: (cx, cz) -> 512 i32 (WS_WG 256 +
    /// OF_WG 256, +1 semantics) — one JNI per chunk, cached by the caller
    /// (DecoCtx.chunk_hms survives the whole chunk deco)
    hm_loader: &'a dyn Fn(i32, i32) -> Option<std::sync::Arc<std::sync::Mutex<Vec<i32>>>>,
    /// uid -> placed name (BiomeFilter) — native answer path
    uid_names: &'a [String],
    /// cont-224: per-level uid_fp memo — the (len,fp) fingerprint of the frozen
    /// per-batch uid_names slice, computed once (lines 2709/3218 recomputed it
    /// per biome_has_feature/expand_deco call: O(3 strings) per call, ~2%% of
    /// native window CPU). The slice is frozen for the level's lifetime (the
    /// decoSetIds handshake fires BEFORE the first ChunkLevel is built — same
    /// discipline as flags_snap); the global (epoch,len,fp) stamps on the
    /// uid-set caches keep validating the SETS themselves.
    uid_fp_cache: std::cell::Cell<Option<(usize, u64)>>,
    /// BiomeManager.obfuscateSeed(world seed) — the zoom fiddle seed
    zoom_seed: i64,
    /// cont-186: (quart x,y,z, uid) -> BiomeFilter verdict memo. The level
    /// lives exactly one fill and biomes are frozen pre-deco (the overlay is
    /// checked separately), so entries never invalidate. Key = the winning
    /// zoom quart (pure math — a hit skips the ensure/loader AND the name
    /// read); count-chain attempts (sulfur 1-5, patch steps) repeat quarts.
    /// cont-197: SHARED across chunks (borrowed from DecoCtx.biof_memo,
    /// capped) — the key is absolute coords, the verdict is a pure function
    /// of (quart, uid, zoom seed), biomes never change within a world, so
    /// ctx-lifetime reuse is bit-identical while border quarts repeat 4-9x
    /// across a window.
    biof_memo: &'a std::cell::RefCell<CoordMap<(i32, i32, i32, u32), bool>>,
    /// cont-200 BIOF-ID: quart -> interned biome id (the zoom result per
    /// quart; biomes frozen pre-gen so entries never invalidate). Replaces
    /// the (quart x uid) verdict memo: the verdict collapses to a bitset
    /// test on the per-biome uid table (same source of truth as the legacy
    /// slow path). Keys are absolute quarts; the level lives one fill.
    biome_quart_ids: std::cell::RefCell<CoordMap<(i32, i32, i32), u32>>,
    // cont-211 ZOOM-CELL memo — ОТБРОШЕНО (парити-брейк, decoab hash
    // d2dda5297a943a96 != 2c9a19c31e4506b5): посылка "zoom чист на
    // сдвинутую кварт-ячейку" оказалась ЛОЖЬ — дробные оффсеты d=(i&3)/4
    // меняются внутри ячейки (4 значения на ось), 8 дистанций зависят от
    // них, победитель у двух позиций одной ячейки РАЗНЫЙ. Класс
    // эквивалентности = точная позиция — мемо бесполезно. Код откачен.
    /// cont-200 BIOF-ID: interned biome id -> (epoch, len, fp, uid bitset) —
    /// the biome_uid_bits table keyed by id (no String map probe on the hot
    /// path). Epoch/fingerprint stamps invalidate exactly like the shared
    /// BIOME_UID_SETS table does.
    biome_bits_cache:
        std::cell::RefCell<CoordMap<u32, (u64, usize, u64, std::sync::Arc<Vec<u64>>)>>,
    /// cont-198 freeze v3: the staged verdicts from the inline pre-probe
    /// (run_batch_core stages the pass before running the freeze mid-batch;
    /// the real run consumes the staged verdicts — zero double compute).
    /// The level lives exactly one batch call, so the staging window is the
    /// probe -> run gap inside one call (no staleness possible).
    freeze_staged: std::cell::RefCell<Option<[i32; 256]>>,
    /// cont-221: per-batch biome-ONLY section cache (BioSnap, fetched via
    /// bio_loader = decoSnapBiome0) — the quart fallback lane resolves here
    /// instead of the full-section fetch or the Java bioft upcall. Keyed
    /// (cx, cz, sec_y); server lane only (bio_loader = None on the bridge).
    bio_secs: std::cell::RefCell<std::collections::HashMap<(i32, i32, i32), BioSnap>>,
    bio_loader: Option<&'a dyn Fn(i32, i32, i32) -> Option<BioSnap>>,
    /// cont-202: per-level memo for the st_flags closure (write_overlay 2.8%
    /// histogram bucket). The closure pays a String-keyed SipHash + a SHARED
    /// Mutex lock (contended across deco lanes) per query; the memo answers
    /// with one FNV probe. Lookup-only, PRESENT-states only: a None can turn
    /// into Some if the state registry grows mid-batch, so misses fall
    /// through uncached — output-neutral by construction.
    st_memo: std::cell::RefCell<StrMap<u8>>,
    /// CRUS_DECO_NOSNAP=1: bypass the snapshot (all queries -> the JNI
    /// bridge — the pre-snapshot semantics; bisect tool)
    no_snap: bool,
    /// CRUS_DECO_NOHANDSHAKE=1: skip the frozen WG heightmap handshake (all
    /// WG height queries -> the JNI bridge = the live region heightmaps,
    /// vanilla-exact including mid-deco updates; cont-56 bisect tool — the
    /// frozen maps diverge once an earlier feature writes into the column,
    /// e.g. tree trunks raising OCEAN_FLOOR_WG under later disks).
    no_hm: bool,
    /// cont-184 bisect: CRUS_DECO_NOHMCACHE=1 skips the per-fill WG column
    /// and Arc caches (the exact upstream read chain in the same binary).
    no_hmcache: bool,
    /// cont-184 bisect: CRUS_HM_BYPASS=1 answers WG height() with a
    /// constant (timing-only; bytes are garbage, the stage wall is the
    /// point — isolates the per-column height cost from the scan floor).
    hm_bypass: bool,
    /// cont-176: CRUS_SNAP_FULL kill-switch — serve state_full/state_name
    /// world reads from the snap palette (the exact Java strings ride the
    /// snap payload tail). "0" = both routes off (legacy upcall, A/B bisect
    /// lane); "1"/unset = both on; "2" = only the state_full route;
    /// "3" = only the state_name route (parity bisect split).
    snap_full: bool,
    /// state_name snap-route gate (CRUS_SNAP_FULL=0/3 disables; see above)
    snap_full_name: bool,
    /// written-state flags lookup: name -> bit0=isAir, bit1=blocksMotion.
    /// Fed by the decoStates/decoSetFlags handshake (one JNI at boot, zero
    /// runtime cost). None = unknown state (skip the WG-map update).
    st_flags: &'a dyn Fn(&str) -> Option<u8>,
    /// cont-186: the loader is a PURE function of (chunk, sec_y) over the
    /// turn's frozen terrain buffers — a reloaded section is byte-identical,
    /// so per-run epoch staleness is re-stamped away instead of paying the
    /// reload. flip-to-false contract: a LIVE-region loader must set this
    /// false (staleness is then semantically real).
    frozen_loader: bool,
    /// cont-184: per-fill OCEAN_FLOOR_WG column cache. The ore vein gate
    /// re-reads the same ~1-2k columns ~20k times per fill (cont-184 A/B on
    /// the sandbox window: the 404ns/read first read was polluted by the
    /// per-read counter RMW itself — the honest stage wall is ~100ns/read,
    /// and the cache lands ~0.5-0.8 ms/ch by collapsing 20k ensure_hm calls
    /// (LRU mutex + 2KB clone + Arc/Mutex alloc each) to ~2k misses/fill).
    /// WG maps are frozen pre-deco EXCEPT write_overlay -> hm_update, which
    /// invalidates the column below — so a hit is bit-identical to the
    /// pre-cache chain by construction. Owned (not borrowed): ChunkLevel is
    /// built fresh per fill/run, so the cache scope dies with the level —
    /// no cross-fill staleness.
    gate_hm: std::cell::RefCell<CoordMap<(i32, i32), i32>>,
    /// cont-184: per-fill Arc cache for the WG handshake Vecs. The miss path
    /// (hm_loader) cost ~2.6us under load: the shared hms LRU mutex (contended
    /// across lanes) + a 2KB clone + Arc/Mutex alloc — and the ore gate makes
    /// ~19k distinct-chunk-column misses per fill. Caching ONE Arc per chunk
    /// per fill collapses that to a refcount bump. SEMANTICS (bit-identical
    /// on both paths): height() reads the cached Arc; hm_update always calls
    /// the RAW loader below — bridge loader returns a throwaway clone (the
    /// mutation stays invisible: the frozen-map parity oracle, hash-pinned
    /// a335ee8e7d625638), the JNI loader returns the persistent DecoCtx Arc
    /// (the mutation lives: vanilla live-map semantics) — and in BOTH cases
    /// the cached Arc here is exactly the value the pre-cache chain served.
    gate_hm_arc: std::cell::RefCell<
        CoordMap<(i32, i32), std::sync::Arc<std::sync::Mutex<Vec<i32>>>>,
    >,
    /// cont-184: the per-fill height grid (built on the ~32nd gate) — None
    /// until then (sparse-gate fills never pay the build).
    gate_grid: std::cell::RefCell<Option<GateGrid>>,
    /// gates seen this fill (the build trigger)
    gate_n: std::cell::Cell<u32>,
    /// cont-227: 1-slot (chunk, column) tops cache for the hm_update buried
    /// early-out — see HmTopSlot.
    hm_top_slot: std::cell::Cell<Option<HmTopSlot>>,
    /// cont-227: ov_cols batch-append window flag (per ore vein) — when set,
    /// write_overlay_sid buffers first-writes into ov_cols_pending instead of
    /// touching the column index per op (see DecoLevelExt::ov_cols_batch_begin).
    ov_cols_batch: std::cell::Cell<bool>,
    /// cont-227: pending first-writes of the open batch window
    /// ((x, z, y) in chronological write order).
    ov_cols_pending: std::cell::RefCell<Vec<(i32, i32, i32)>>,
    /// cont-115 tag-answer memo, keyed (section slot, palette nameIdx) per
    /// TAG — the instance lives ONE feature run and within it the snapshot
    /// is frozen (epoch bumps only at run entry; lazy loads happen at first
    /// touch BEFORE any memo entry for that slot can exist), so (slot, ni)
    /// resolves to the same block name for the whole run. Every entry is
    /// the output of the exact pre-memo chain (matches-name -> registry ->
    /// bridge) for the (tag, block name) pair — bit-identity by
    /// construction. The hot ore cell loop (26.3: TagMatch(
    /// height_specific_ore_replaceables) + Not(TagMatch(...)) per candidate
    /// cell, ~35K+ candidates/chunk) answers with one short str compare +
    /// one int-keyed map get instead of the registry Mutex + string-hash +
    /// member-set scan.
    tag_memo: std::cell::RefCell<Vec<(String, CoordMap<(usize, u16), bool>)>>,
    /// cont-236: the survive-channel deco-start frozen band (SurvScope of
    /// the chunk scope). None = the lane runs verbatim (bridge/tests/ore).
    /// Consulted ONLY by surv_name_at/surv_flag_at (the survive_native read
    /// surface) — every other reader keeps the container chain verbatim.
    surv: Option<&'a crate::features_survive::SurvScope>,
}

impl<'a> ChunkLevel<'a> {
    /// Fetch-once tag registry over the known name, then the per-cell bridge
    /// as the last resort (no snapshot/overlay name, or the bridge has no
    /// tagMembers — the pre-registry semantics). Inherent (not a trait
    /// member): the E0407 in run 41186720423 — a trait impl can't add methods
    /// the trait doesn't declare.
    fn tag_via_registry(&self, pos: BlockPos, tag: &str, name: Option<&str>) -> bool {
        if let Some(name) = name {
            if let Some(b) = tag_registry_is(tag, name, |t| self.inner.tag_members(t)) {
                return b;
            }
        }
        self.inner.tag_is(pos, tag)
    }
    pub fn new(
        inner: &'a dyn DecoLevelExt,
        ov: &'a std::cell::RefCell<crate::features_snap::OvSid>,
        ov_cols: &'a std::cell::RefCell<crate::features_snap::OvColsStore>,
        ov_gen: &'a std::cell::Cell<u64>,
        snap: &'a std::cell::RefCell<SnapRegion>,
        loader: &'a dyn Fn(i32, i32, i32) -> Option<std::sync::Arc<SnapSection>>,
        hm_loader: &'a dyn Fn(i32, i32) -> Option<std::sync::Arc<std::sync::Mutex<Vec<i32>>>>,
        uid_names: &'a [String],
        state_names: &'a [String],
        flags_snap: std::sync::Arc<Vec<u8>>,
        ov_names: &'a std::cell::RefCell<LocalNames>,
        zoom_seed: i64,
        st_flags: &'a dyn Fn(&str) -> Option<u8>,
        frozen_loader: bool,
        biof_memo: &'a std::cell::RefCell<CoordMap<(i32, i32, i32, u32), bool>>,
        bio_loader: Option<&'a dyn Fn(i32, i32, i32) -> Option<BioSnap>>,
        // cont-236: the survive-channel deco-start frozen band; None = the
        // lane runs verbatim (bridge lane / tests / ore entry).
        surv: Option<&'a crate::features_survive::SurvScope>,
    ) -> Self {
        let no_snap = std::env::var("CRUS_DECO_NOSNAP").ok().as_deref() == Some("1");
        let no_hm = std::env::var("CRUS_DECO_NOHANDSHAKE").ok().as_deref() == Some("1");
        let no_hmcache = std::env::var("CRUS_DECO_NOHMCACHE").ok().as_deref() == Some("1");
        let hm_bypass = std::env::var("CRUS_HM_BYPASS").ok().as_deref() == Some("1");
        let sf = std::env::var("CRUS_SNAP_FULL").ok();
        let snap_full = sf.as_deref() != Some("0") && sf.as_deref() != Some("3");
        let snap_full_name = sf.as_deref() != Some("0") && sf.as_deref() != Some("2");
        ChunkLevel { inner, ov, state_names, flags_snap, ov_names, ov_cols, ov_gen, decode_slot: std::cell::Cell::new(None), snap, loader, hm_loader, uid_names, uid_fp_cache: std::cell::Cell::new(None), zoom_seed, no_snap, no_hm, no_hmcache, hm_bypass, snap_full, snap_full_name, st_flags, frozen_loader, tag_memo: std::cell::RefCell::new(Vec::new()), biof_memo, biome_quart_ids: Default::default(), biome_bits_cache: Default::default(), gate_hm: Default::default(), gate_hm_arc: Default::default(), gate_grid: Default::default(), gate_n: Default::default(), hm_top_slot: std::cell::Cell::new(None), ov_cols_batch: std::cell::Cell::new(false), ov_cols_pending: std::cell::RefCell::new(Vec::new()), freeze_staged: std::cell::RefCell::new(None), st_memo: Default::default(), bio_secs: Default::default(), bio_loader, surv }
    }

    /// cont-218: overlay sid -> the exact state string the old OvMap stored.
    /// Senior-bit sids resolve through the local unknown-state registry (the
    /// Arc clones out of the ctx-level table — refcount bump only).
    #[inline]
    fn ov_name(&self, sid: u16) -> Option<OvName<'a>> {
        if sid & 0x8000 == 0 {
            self.state_names.get(sid as usize).map(|s| OvName::Reg(s.as_str()))
        } else {
            let idx = (sid & 0x7FFF) as usize;
            self.ov_names.borrow().names.get(idx).map(|s| OvName::Local(std::sync::Arc::clone(s)))
        }
    }

    /// cont-218: the handshake flag byte by sid (bit0 isAir, bit1 blocksMotion,
    /// bit2 collision-full). None when the sid is out of the snapshot (the old
    /// st_flags-closure None semantics for unknown states).
    #[inline]
    fn flags_by_sid(&self, sid: u16) -> Option<u8> {
        self.flags_snap.get(sid as usize).copied()
    }

    /// cont-115: fused snapshot decode + memo probe for the tag test.
    /// Some(answer) = memo hit; None = fall through to the exact pre-memo
    /// chain (no snap / stale section / unsnapshotted cell / memo miss).
    fn tag_snap_probe(&self, pos: BlockPos, tag: &str) -> Option<bool> {
        if self.no_snap {
            return None;
        }
        let s = self.snap.borrow();
        let slot = s.slot(pos.x >> 4, pos.z >> 4, pos.y >> 4)?;
        let es = s.secs.get(slot)?.as_ref()?;
        if es.stamp != s.epoch.load(std::sync::atomic::Ordering::Relaxed) {
            return None; // stale — ensure() reloads, then the old chain
        }
        let sec = es.sec.as_ref();
        let idx = ((pos.y & 15) as usize) << 8 | ((pos.z & 15) as usize) << 4 | (pos.x & 15) as usize;
        let v = unpack(&sec.bits, &sec.raw, idx)? as usize;
        let (ni, _) = *sec.pal.get(v)?;
        let memo = self.tag_memo.borrow();
        for (t, m) in memo.iter() {
            if t == tag {
                return m.get(&(slot, ni)).copied();
            }
        }
        None // tag unseen this run — the caller computes + inserts
    }

    /// cont-115: memoize the tag answer for the (tag, block name) at pos.
    /// Misses are bounded by tags x sections x palette entries per run
    /// (~540 worst case, ~50 typical) — the re-decode cost is noise.
    fn tag_memo_insert(&self, pos: BlockPos, tag: &str, answer: bool) {
        if self.no_snap {
            return;
        }
        let key = {
            let s = self.snap.borrow();
            let Some(slot) = s.slot(pos.x >> 4, pos.z >> 4, pos.y >> 4) else {
                return;
            };
            let Some(es) = s.secs.get(slot).and_then(|o| o.as_ref()) else {
                return;
            };
            if es.stamp != s.epoch.load(std::sync::atomic::Ordering::Relaxed) {
                return; // stale — nothing frozen to memoize against yet
            }
            let sec = es.sec.as_ref();
            let idx = ((pos.y & 15) as usize) << 8 | ((pos.z & 15) as usize) << 4 | (pos.x & 15) as usize;
            let Some(v) = unpack(&sec.bits, &sec.raw, idx) else {
                return;
            };
            let Some(&(ni, _)) = sec.pal.get(v as usize) else {
                return;
            };
            (slot, ni)
        };
        let mut memo = self.tag_memo.borrow_mut();
        for (t, m) in memo.iter_mut() {
            if t == tag {
                m.insert(key, answer);
                return;
            }
        }
        let mut m: CoordMap<(usize, u16), bool> = Default::default();
        m.insert(key, answer);
        memo.push((tag.to_string(), m));
    }

    /// prune one overlay entry (the ops-dropped path) — the column index
    /// keeps a conservative vec: a stale y only makes the fastpath bail
    /// (safe direction), but keep it exact anyway — one linear retain.
    pub fn drop_overlay(&self, x: i32, y: i32, z: i32) {
        self.ov.borrow_mut().remove(&(x, y, z));
        self.ov_gen.set(self.ov_gen.get().wrapping_add(1));
        self.ov_cols.borrow_mut().drop_y(x, z, y);
    }

    /// WG heightmap snapshot for a region chunk (cached by the hm_loader's
    /// owner — DecoCtx.chunk_hms). None = load failed → JNI fallback.
    fn ensure_hm(&self, cx: i32, cz: i32) -> Option<std::sync::Arc<std::sync::Mutex<Vec<i32>>>> {
        (self.hm_loader)(cx, cz)
    }

    /// The live-view flag byte at pos (overlay first — the native writes —
    /// then the world-side snapshot). bit0=isAir, bit1=blocksMotion.
    /// None = neither the overlay nor the snapshot knows this pos (abort the
    /// caller's rescan — keeping the frozen value beats a wrong answer).
    fn col_flags_at(&self, x: i32, y: i32, z: i32) -> Option<u8> {
        if let Some(&st) = self.ov.borrow().get(&(x, y, z)) {
            return self.flags_by_sid(st);
        }
        // one fused decode serves both flags (was: two full block() lookups)
        self.with_snap(x, y, z, |sec, v| {
            let f = sec.pal.get(v)?.1;
            Some((f & flags::IS_AIR != 0) as u8 | (((f & flags::BLOCKS_MOTION != 0) as u8) << 1))
        })
    }

    /// vanilla Heightmap.update (1.21.8 decompile) on BOTH WG maps for a
    /// feature write. WS_WG predicate = NOT_AIR, OF_WG = blocksMotion.
    /// Called from write_overlay — the native ops are buffered until the
    /// apply phase, so the WG maps must track the overlay or every later
    /// height() in the same column diverges from vanilla (the 0.555% judge
    /// residual: disks after trees).
    fn hm_update(&self, x: i32, y: i32, z: i32, st: u8) {
        if self.no_hm || self.no_snap || y < self.min_y() || y > self.max_y() {
            return;
        }
        // cont-203 BURIED-WRITE EARLY-OUT: the vanilla per-map update rule is
        // (a) opaque write with y < first  -> no change (vanilla_hm_update's
        //     own `y <= first - 2` return; opaque at first-1 also no-change),
        // (b) non-opaque write with y != first-1 -> no change (only the
        //     top-1 rescan case matters for non-opaque).
        // When BOTH maps provably keep their tops, the whole tail of this
        // function (loader, the two Mutex locks, the gate_hm column-cache
        // invalidation, the gate_grid staleness check) is a no-op — the maps
        // cannot change, so the caches stay valid. Serve the decision from
        // the CACHED arc tops only (no loader, no lock of the live map pair
        // beyond the cached clone); ore writes 1.1M/window are ~all buried.
        // No cached arc (bridge levels, first touch) falls through to the
        // exact path. Kill-switch CRUS_HM_BURIED=0 restores the exact path.
        static BURIED: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
        let buried_on = *BURIED.get_or_init(|| {
            !std::env::var("CRUS_HM_BURIED").map_or(false, |v| v == "0")
        });
        // cont-227 1-SLOT TOPS CACHE: the buried probe paid a CoordMap probe +
        // Arc clone + Mutex lock on EVERY emitted op (1.1M ore ops/window);
        // veins write clustered columns, so the per-level 1-slot (chunk,
        // column) tops cache serves the keep-predicate from 3 int compares.
        // VALIDITY ARGUMENT (bit-identity):
        //  - the cached-arc identity per (ctx, chunk) is stable (chunk_hms
        //    get-or-insert; gate_hm_arc insert-on-miss; the gate-grid build
        //    re-inserts the SAME Arc object);
        //  - the bridge lane's cached arc is FROZEN (the loader hands the
        //    mutation a throwaway clone) — slot tops never go stale;
        //  - the JNI lane's cached arc IS the persistent arc and its ONLY
        //    mutator is this level's own fall-through below, which REFILLS
        //    the slot with the post-update tops;
        //  - DecoCtx is lane-private (the RefCell protocol would panic on any
        //    concurrent borrow — the 1:1 ctx-pool discipline), and the single
        //    out-of-run native mutator (decoOpsDropped) runs on the lane's OWN
        //    ctx during ITS apply phase — no live slot for that chunk exists
        //    mid-run. Chunk-boundary chunk_hms.clear() happens with no slot
        //    live (the level is rebuilt per batch).
        // Kill-switch CRUS_HM_TOPSLOT=0 restores the per-op map probe.
        static TOPSLOT: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
        let topslot_on = *TOPSLOT.get_or_init(|| {
            !std::env::var("CRUS_HM_TOPSLOT").map_or(false, |v| v == "0")
        });
        let cx = x >> 4;
        let cz = z >> 4;
        let idx_l = ((z & 15) as usize) * 16 + (x & 15) as usize;
        let opaque_ws = st & 1 == 0;
        let opaque_of = st & 2 != 0;
        // the vanilla per-map keep rule (unchanged from cont-203) — closure so
        // the slot path and the map-probe path share one predicate body
        let keeps = |ws: Option<i32>, of: Option<i32>| -> bool {
            let ws_keep = if opaque_ws {
                ws.map_or(false, |first| y < first)
            } else {
                ws.map_or(false, |first| y != first - 1)
            };
            let of_keep = if opaque_of {
                of.map_or(false, |first| y < first)
            } else {
                of.map_or(false, |first| y != first - 1)
            };
            ws_keep && of_keep
        };
        if buried_on && topslot_on {
            let slot = self.hm_top_slot.get();
            if slot.is_some_and(|s| s.cx == cx && s.cz == cz && s.idx as usize == idx_l) {
                let s = slot.unwrap();
                if s.ok && keeps(s.ws, s.of) {
                    return;
                }
                // slot hit but the write may move the top — fall through with
                // the slot's tops (they equal the cached-arc tops by the
                // validity argument above)
            } else {
                // slot miss: one map probe, fill the slot, evaluate
                let cached = self.gate_hm_arc.borrow().get(&(cx, cz)).cloned();
                if let Some(c) = cached {
                    let m = c.lock().unwrap();
                    let ok = m.len() >= 512;
                    let ws = m.get(idx_l).copied();
                    let of = m.get(256 + idx_l).copied();
                    drop(m);
                    self.hm_top_slot.set(Some(HmTopSlot {
                        cx,
                        cz,
                        idx: idx_l as u16,
                        ok,
                        ws,
                        of,
                    }));
                    if ok && keeps(ws, of) {
                        return;
                    }
                }
            }
        } else if buried_on {
            // legacy per-op probe (CRUS_HM_TOPSLOT=0) — the cont-203 shape
            let cached = self.gate_hm_arc.borrow().get(&(cx, cz)).cloned();
            if let Some(c) = cached {
                let m = c.lock().unwrap();
                if m.len() >= 512 {
                    let top_ws = m.get(idx_l).copied();
                    let top_of = m.get(256 + idx_l).copied();
                    if keeps(top_ws, top_of) {
                        return;
                    }
                }
            }
        }
        // cont-184: the column cache must not outlive the write — vanilla
        // reads the live map after setBlock (the 0.555% judge residual).
        self.gate_hm.borrow_mut().remove(&(x, z));
        // RAW loader on purpose (see the gate_hm_arc field doc): the bridge
        // gets a throwaway clone (mutation invisible — frozen-map parity),
        // the JNI path gets the persistent Arc (mutation lives — vanilla).
        let Some(arc) = (self.hm_loader)(x >> 4, z >> 4) else {
            return;
        };
        let min_y = self.inner.min_y();
        // grid-staleness detection on the CACHED Arc (the one the grid and
        // the column cache read): bridge — the throwaway clone changed, the
        // cached Arc did not (grid stays valid, zero rebuilds); JNI — the
        // cached Arc IS the persistent Arc, so a changed column invalidates
        // the grid (rebuilt lazily at the next gate).
        let cached = self.gate_hm_arc.borrow().get(&(cx, cz)).cloned();
        let before = cached.as_ref().map(|a| {
            let m = a.lock().unwrap();
            (
                m.get(idx_l).copied(),
                m.get(256 + idx_l).copied(),
            )
        });
        let mut hm = arc.lock().unwrap();
        if hm.len() < 512 {
            return;
        }
        Self::vanilla_hm_update(&mut hm, 0, x, z, y, opaque_ws, min_y, &|xx, yy, zz| {
            self.col_flags_at(xx, yy, zz).map(|f| f & 1 == 0)
        });
        Self::vanilla_hm_update(&mut hm, 256, x, z, y, opaque_of, min_y, &|xx, yy, zz| {
            self.col_flags_at(xx, yy, zz).map(|f| f & 2 != 0)
        });
        drop(hm);
        if let Some(c) = &cached {
            // cont-227: the after-read and the slot refill share one lock
            // scope. The fall-through is the only in-run mutator — refilling
            // with the post-update tops keeps the next op's buried probe
            // exact (bridge: the frozen arc — tops unchanged; JNI: the
            // persistent arc itself — fresh tops). cached None (first touch)
            // leaves the slot untouched — the next op re-probes, same as the
            // pre-cut chain.
            let (after, sl_ok, sl_ws, sl_of) = {
                let m = c.lock().unwrap();
                (
                    (m.get(idx_l).copied(), m.get(256 + idx_l).copied()),
                    m.len() >= 512,
                    m.get(idx_l).copied(),
                    m.get(256 + idx_l).copied(),
                )
            };
            if buried_on && topslot_on {
                self.hm_top_slot.set(Some(HmTopSlot {
                    cx,
                    cz,
                    idx: idx_l as u16,
                    ok: sl_ok,
                    ws: sl_ws,
                    of: sl_of,
                }));
            }
            if before != Some(after) {
                self.gate_grid.borrow_mut().take();
            }
        } else {
            self.gate_grid.borrow_mut().take();
        }
    }

    /// verbatim vanilla Heightmap.update: raise on opaque write at/above the
    /// top, rescan down when a non-opaque write lands exactly at top-1. The
    /// rescan aborts (value unchanged) if the probe hits unsnapshotted space.
    fn vanilla_hm_update(
        hm: &mut Vec<i32>,
        off: usize,
        x: i32,
        z: i32,
        y: i32,
        opaque: bool,
        min_y: i32,
        probe: &dyn Fn(i32, i32, i32) -> Option<bool>,
    ) {
        let idx = off + ((z & 15) as usize) * 16 + (x & 15) as usize;
        let first = hm[idx];
        if y <= first - 2 {
            return;
        }
        if opaque {
            if y >= first {
                hm[idx] = y + 1;
            }
        } else if first - 1 == y {
            let mut yy = y - 1;
            while yy >= min_y {
                match probe(x, yy, z) {
                    Some(true) => {
                        hm[idx] = yy + 1;
                        return;
                    }
                    Some(false) => yy -= 1,
                    // unsnapshotted space: abort, keep the frozen value
                    None => return,
                }
            }
            hm[idx] = min_y;
        }
    }

    /// The world-side block NAME at pos (NO overlay — can_survive semantics
    /// match the live region the JNI path reads, which cannot see the
    /// pending apply either). None = not snapshotted → the caller falls back.
    pub fn world_name_at(&self, pos: BlockPos) -> Option<String> {
        self.ensure(pos.x, pos.y, pos.z);
        self.snap.borrow().name_at(pos.x, pos.y, pos.z)
    }

    /// The world-side flag bits at pos (NO overlay). None = not snapshotted.
    pub fn world_flag_at(&self, pos: BlockPos, mask: u16) -> Option<bool> {
        self.ensure(pos.x, pos.y, pos.z);
        self.snap.borrow().flag(pos.x, pos.y, pos.z, mask)
    }

    /// cont-236: survive-channel world NAME read — the deco-start frozen
    /// band first, fallthrough to the container chain verbatim on any miss.
    /// Consulted by survive_native only (the order-sensitive channel of
    /// cont-235); every other reader keeps world_name_at verbatim.
    pub fn surv_name_at(&self, pos: BlockPos) -> Option<String> {
        if let Some(s) = self.surv {
            if let Some(n) = s.name_at(pos.x, pos.y, pos.z) {
                return Some(n);
            }
        }
        self.world_name_at(pos)
    }

    /// cont-236: survive-channel world FLAG read — frozen band first,
    /// container-chain fallthrough verbatim on any miss.
    pub fn surv_flag_at(&self, pos: BlockPos, mask: u16) -> Option<bool> {
        if let Some(s) = self.surv {
            if let Some(v) = s.flag_at(pos.x, pos.y, pos.z, mask) {
                return Some(v);
            }
        }
        self.world_flag_at(pos, mask)
    }

    /// Snapshot column scan for the FINAL heightmap types; None = a needed
    /// section is not snapshotted (caller falls back to the JNI bridge).
    fn scan_final_height(&self, ty: HeightmapTy, x: i32, z: i32) -> Option<i32> {
        debug_assert!(!matches!(
            ty,
            HeightmapTy::WorldSurfaceWg | HeightmapTy::OceanFloorWg
        ));
        let ws_wg = self.height(HeightmapTy::WorldSurfaceWg, x, z);
        let top = (ws_wg + 48).min(self.max_y() - 1);
        if top < self.min_y() {
            return None;
        }
        for y in (self.min_y()..=top).rev() {
            // cont-225: flag-word lane (cell_flags / uniform / air-proof fast
            // paths) instead of the full per-cell block() decode — the scan
            // only tests flag bits, the old path paid the unpack + palette
            // read + names fetch per y-step and fetched the NAME it never
            // used. Verdict-exact: snap_flag's Some(v) == (block()'s flag
            // word & mask) for every valid cell (cont-201 built the valid
            // half to reproduce the per-query semantics), and None stays the
            // abort-and-fall-back signal (missing/stale/unsnapshotted
            // section). ensure() happens inside with_snap_idx's slow path —
            // the same loader traffic as the old ensure() call.
            let hit = match ty {
                HeightmapTy::WorldSurface => {
                    self.snap_flag(x, y, z, flags::IS_AIR).map(|air| !air)
                }
                // 1.21.8 Heightmap.Types (decompile, src14):
                // OCEAN_FLOOR = MATERIAL_MOTION_BLOCKING = blocksMotion ONLY
                // (no fluid!), MOTION_BLOCKING = blocksMotion || fluid,
                // MOTION_BLOCKING_NO_LEAVES = (blocksMotion || fluid) && !leaves.
                HeightmapTy::OceanFloor => self.snap_flag(x, y, z, flags::BLOCKS_MOTION),
                HeightmapTy::MotionBlocking => {
                    self.snap_flag(x, y, z, flags::BLOCKS_MOTION | flags::HAS_FLUID)
                }
                HeightmapTy::MotionBlockingNoLeaves => {
                    // two masks off the same cell — snap_flag reads the same
                    // cell_flags word the old single f-word compare used
                    match self.snap_flag(x, y, z, flags::BLOCKS_MOTION | flags::HAS_FLUID) {
                        Some(true) => self.snap_flag(x, y, z, flags::LEAVES).map(|l| !l),
                        r => r,
                    }
                }
                HeightmapTy::WorldSurfaceWg | HeightmapTy::OceanFloorWg => unreachable!(),
            };
            match hit {
                Some(true) => return Some(y + 1),
                Some(false) => {}
                // unsnapshotted space: abort, keep the frozen value
                None => return None,
            }
        }
        Some(self.min_y())
    }

    /// vanilla BiomeManager.getBiome: the 8-neighbor zoom over the snapshot
    /// containers. None = a neighbor quart fell outside the snap grid
    /// (region-edge positions) — the caller falls back to the bridge.
    /// the winning zoom quart for pos — PURE math (zoom_seed + fiddled
    /// distances), no snapshot reads. cont-186: split out of biome_zoomed so
    /// the BiomeFilter memo can key on it BEFORE any ensure/loader work.
    fn biome_zoom_quart(&self, pos: BlockPos) -> Option<(i32, i32, i32)> {
        if self.no_snap {
            return None;
        }
        let i = pos.x as i64 - 2;
        let i1 = pos.y as i64 - 2;
        let i2 = pos.z as i64 - 2;
        let (i3, i4, i5) = (i >> 2, i1 >> 2, i2 >> 2);
        // cont-211 ZOOM-CELL memo probe: ОТБРОШЕНО (see the field doc) —
        // the zoom is NOT cell-pure (fractional offsets vary within a
        // cell); any cell-keyed memo answers the wrong quart for most
        // positions. The exact-pos class = the pos itself: no reuse.
        let d = (i & 3) as f64 / 4.0;
        let d1 = (i1 & 3) as f64 / 4.0;
        let d2 = (i2 & 3) as f64 / 4.0;
        let seed = self.zoom_seed;
        let mut best = f64::INFINITY;
        let mut bi = 0usize;
        for j in 0..8usize {
            let (dx, ddx) = if j & 4 == 0 { (0i64, d) } else { (1, d - 1.0) };
            let (dy, ddy) = if j & 2 == 0 { (0, d1) } else { (1, d1 - 1.0) };
            let (dz, ddz) = if j & 1 == 0 { (0, d2) } else { (1, d2 - 1.0) };
            let dist = fiddled_distance(seed, i3 + dx, i4 + dy, i5 + dz, ddx, ddy, ddz);
            if best > dist {
                best = dist;
                bi = j;
            }
        }
        let qx = i3 + if bi & 4 == 0 { 0 } else { 1 };
        let qy = i4 + if bi & 2 == 0 { 0 } else { 1 };
        let qz = i5 + if bi & 1 == 0 { 0 } else { 1 };
        Some((qx as i32, qy as i32, qz as i32))
    }

    fn biome_zoomed(&self, pos: BlockPos) -> Option<String> {
        let (qx, qy, qz) = self.biome_zoom_quart(pos)?;
        // cont-207 FIX: ensure the BIOME section is loaded before the read.
        // biome_at_quart reads fresh() (no auto-load), and the freeze path
        // asks for the TOP sections of the chunk — sections the deco features
        // below never touched, so they were never snapshotted. Every freeze
        // attempt then bailed "biome/climate miss" (once: biome=<no-biome-data>,
        // cont-207_freeze_diag leg) and the whole inline-freeze lane degraded
        // to the flushed gate lane (168 freeze-led batch boundaries/window).
        self.ensure(qx << 2, qy << 2, qz << 2);
        let snap = self.snap.borrow();
        snap.biome_at_quart(qx, qy, qz).map(|s| s.to_string())
    }

    /// ensure the section of pos is loaded (lazy snapshot; epoch-aware:
    /// stale sections reload)
    fn ensure(&self, x: i32, y: i32, z: i32) {
        if self.no_snap {
            return;
        }
        let sec_y = y >> 4;
        let cx = x >> 4;
        let cz = z >> 4;
        {
            let s = self.snap.borrow();
            let Some(slot) = s.slot(cx, cz, sec_y) else {
                return; // outside the 3x3 grid or section range
            };
            match s.secs.get(slot).and_then(|o| o.as_ref()) {
                Some(es) if es.stamp == s.epoch.load(std::sync::atomic::Ordering::Relaxed) => return, // fresh
                Some(_) if self.frozen_loader => {
                    // cont-186: the section exists and the loader is a pure
                    // function of (chunk, sec_y) over FROZEN turn buffers —
                    // a reload is byte-identical work (~10us per build, the
                    // per-run epoch model re-paid it 80-100x per fill).
                    // Re-stamp and keep.
                    let e = s.epoch.load(std::sync::atomic::Ordering::Relaxed);
                    drop(s);
                    let mut sm = self.snap.borrow_mut();
                    if let Some(es) = sm.secs[slot].as_mut() {
                        es.stamp = e;
                    }
                    return;
                }
                _ => {}
            }
        }
        if let Some(loaded) = (self.loader)(cx, cz, sec_y) {
            let mut s = self.snap.borrow_mut();
            if let Some(slot) = s.slot(cx, cz, sec_y) {
                s.secs[slot] = Some(SecSlot { stamp: s.epoch.load(std::sync::atomic::Ordering::Relaxed), sec: loaded });
            }
        }
    }

    /// FUSED snapshot cell decode: resolve the section ONCE (slot + epoch +
    /// borrow) and decode the raw cell for the closure. The old path
    /// (ensure() + snap.borrow().block()) computed the slot twice and the
    /// pillar/env_scan mass ran it per scan step. None = not snapshotted
    /// (caller falls back to the bridge — identical observable semantics).
    #[inline]
    fn with_snap<T>(
        &self,
        x: i32,
        y: i32,
        z: i32,
        mut f: impl FnMut(&SnapSection, usize) -> Option<T>,
    ) -> Option<T> {
        self.with_snap_idx(x, y, z, |sec, idx| {
            let v = unpack(&sec.bits, &sec.raw, idx)? as usize;
            f(sec, v)
        })
    }

    /// cont-201: the section-resolution HALF of with_snap — hands the closure
    /// the CELL INDEX (0..4096) instead of the decoded palette value. Flag
    /// queries (snap_flag) read the prebuilt cell_flags array directly and
    /// skip the per-query unpack entirely; value queries (names, states)
    /// keep the decode via with_snap above.
    #[inline]
    fn with_snap_idx<T>(
        &self,
        x: i32,
        y: i32,
        z: i32,
        mut f: impl FnMut(&SnapSection, usize) -> Option<T>,
    ) -> Option<T> {
        if self.no_snap {
            return None;
        }
        let sec_y = y >> 4;
        let cx = x >> 4;
        let cz = z >> 4;
        {
            let s = self.snap.borrow();
            if let Some(slot) = s.slot(cx, cz, sec_y) {
                if let Some(es) = s.secs[slot].as_ref() {
                    if es.stamp == s.epoch.load(std::sync::atomic::Ordering::Relaxed) {
                        let idx = ((y & 15) as usize) << 8
                            | ((z & 15) as usize) << 4
                            | (x & 15) as usize;
                        return f(&es.sec, idx);
                    }
                }
            }
        }
        // slow path: section missing/stale — load, then decode
        self.ensure(x, y, z);
        let s = self.snap.borrow();
        let slot = s.slot(cx, cz, sec_y)?;
        let es = s.secs.get(slot)?.as_ref()?;
        if es.stamp != s.epoch.load(std::sync::atomic::Ordering::Relaxed) {
            return None;
        }
        let idx =
            ((y & 15) as usize) << 8 | ((z & 15) as usize) << 4 | (x & 15) as usize;
        f(&es.sec, idx)
    }

    /// flag-only cell query (no name fetch — the old flag() decoded the
    /// palette name it never used)
    ///
    /// cont-201: serves from the lazily-built per-CELL flag array (ONE unpack
    /// pass per section) with NO per-query decode — the SIGPROF histogram
    /// showed the per-query palette unpack at 4.3% of native CPU. Exact
    /// semantics: the low half holds the same pal[v].1 word the per-query
    /// path read (bit 15 COLLISION_FULL rides the low half — every mask is
    /// < 1<<15 within the low u16 only when valid; see below); the valid half
    /// reproduces the per-query None cases (unpack miss / palette-entry miss);
    /// missing/stale sections stay None via with_snap_idx.
    #[inline]
    fn snap_flag(&self, x: i32, y: i32, z: i32, mask: u16) -> Option<bool> {
        self.with_snap_idx(x, y, z, |sec, idx| {
            // cont-215 uniform-section fast path: a 1-entry palette means
            // EVERY cell decodes to the same entry (vanilla PalettedContainer
            // serializes one entry only when all cells share the state; bits
            // = 0 unpacks to v=0 for every idx, and any wider bits payload
            // still carries v < pal.len() = 1 by construction). The whole
            // 4096-cell build collapses to ONE flag word — the air sections
            // (8926/window) and single-state stone sections never pay the
            // unpack pass. Exact: the built array would hold this word in
            // every cell with the valid half set (unpack OK + pal[0] exists).
            if sec.pal.len() == 1 {
                let w = (sec.pal[0].1 as u32) | 0xFFFF_0000;
                return Some((w as u16) & mask != 0);
            }
            // cont-215 air-proof fast path: NO palette entry carries IS_AIR
            // => no cell can answer true for the IS_AIR mask (the built
            // array would hold IS_AIR=0 in every valid cell). Skips the
            // 4096-cell build for multi-palette sections receiving only
            // air queries (vegetation patch scans). The flag word and the
            // air_state proof read the same pal[].1 bit — verdict identical.
            if mask == flags::IS_AIR && sec.air_none() {
                return Some(false);
            }
            let fl = sec.cell_flags.get_or_init(|| {
                build_cell_flags(sec.bits, &sec.raw, &sec.pal)
            });
            let w = fl[idx];
            if w >> 16 == 0 {
                return None;
            }
            Some((w as u16) & mask != 0)
        })
    }
}

// ---------------------------------------------------------------------------
// BiomeManager.getBiome zoom (vanilla 1.18+ biome resolution): the deco biome
// queries go through reg.getBiomeManager().getBiome(pos) — a ZOOMED lookup
// over the 8 surrounding quart cells with an LCG "fertility" fiddle, NOT the
// raw container value. Reading the container directly diverges wherever the
// zoom picks a neighbor (3D biomes, quart borders — invisible on the 2D-biome
// probe, broke dptt ops by 46%).
// ---------------------------------------------------------------------------

#[inline]
fn lcg_next(left: i64, right: i64) -> i64 {
    left.wrapping_mul(left.wrapping_mul(6364136223846793005).wrapping_add(1442695040888963407))
        .wrapping_add(right)
}

#[inline]
fn fiddle(l: i64) -> f64 {
    (((l >> 24) & 1023) - 512) as f64 * 8.7890625E-4
}

#[inline]
fn fiddled_distance(seed: i64, x: i64, y: i64, z: i64, xn: f64, yn: f64, zn: f64) -> f64 {
    let mut l = lcg_next(seed, x);
    l = lcg_next(l, y);
    l = lcg_next(l, z);
    l = lcg_next(l, x);
    l = lcg_next(l, y);
    l = lcg_next(l, z);
    let f0 = fiddle(l);
    l = lcg_next(l, seed);
    let f1 = fiddle(l);
    l = lcg_next(l, seed);
    let f2 = fiddle(l);
    let sq = |v: f64| v * v;
    sq(zn + f2) + sq(yn + f1) + sq(xn + f0)
}

fn tag_matches_name(tag: &str, name: &str) -> Option<bool> {
    // the block name in the snapshot list is the FULL registry key
    // ("minecraft:stone"); the ore-replaceable sets compare short names.
    let short = name.strip_prefix("minecraft:").unwrap_or(name);
    match tag {
        "minecraft:stone_ore_replaceables" => Some(matches!(
            short,
            "stone" | "granite" | "diorite" | "andesite"
        )),
        "minecraft:deepslate_ore_replaceables" => Some(matches!(short, "deepslate" | "tuff")),
        _ => None,
    }
}

/// Process-wide tag-members registry: the first query of a tag fetches the
/// full member set through the bridge (one crossing per tag per process)
/// and every later rule-test cell answers from the cached set. The 26.3 ore
/// rule tests evaluate TagMatch(height_specific_ore_replaceables) +
/// Not(TagMatch(...)) on EVERY candidate cell — the per-cell bridge upcalls
/// were the [ore-prof] top holder (tag=4.4ms/chunk, ~2 crossings x ~3K
/// cells/chunk). None = the fetch failed (nothing cached — the caller keeps
/// the per-cell bridge, the pre-registry semantics).
pub fn tag_registry_is(
    tag: &str,
    name: &str,
    fetch: impl FnOnce(&str) -> Option<Vec<String>>,
) -> Option<bool> {
    use std::collections::{HashMap, HashSet};
    // cont-218: the member set is stored SHORT-normalized (strip_prefix at
    // fetch time), so the per-call verdict = one O(1) HashSet probe of the
    // stripped name — the old path re-stripped EVERY member on EVERY call
    // (~20 strip+compare per probe) under a Mutex. Exact by construction:
    // old verdict = exists m: strip(m) == strip(name); new = strip(name) in
    // {strip(m)} — the same predicate.
    static REG: std::sync::LazyLock<
        std::sync::RwLock<HashMap<String, HashSet<Box<str>>>>,
    > = std::sync::LazyLock::new(|| std::sync::RwLock::new(HashMap::new()));
    let short = name.strip_prefix("minecraft:").unwrap_or(name);
    // cont-225: thread-local per-tag LAST-(name,verdict) slot. Registry
    // verdicts for a (tag, name) pair are immutable once the tag's member
    // set exists (entries or_insert-once, never replaced/removed — the
    // frozen-after-seal discipline from cont-218d), so a REG-backed answer
    // can be replayed with two byte-compares instead of the SipHash
    // HashMap.get(tag) + HashSet.contains(short) pair. The slot list is
    // small (tags seen by this lane: ore replaceables x2, tree/leaves,
    // support tags — <30) so the scan is a handful of memcmps. Only
    // REG-hit verdicts are stored: a fetch-failed call (None) keeps the
    // per-call retry semantics (nothing cached), and a fetch-success
    // verdict is served from the REG entry we just inserted on the next
    // call — no store needed there.
    // cont-230: the 1-name-per-tag slot THRAISHED on alternating names —
    // the ore candidate path tests the replaceable tag for stone and
    // deepslate INTERLEAVED (every candidate = slot miss = RwLock read +
    // SipHash(tag) + SipHash(name); the window histogram priced the sip
    // cluster at ~4%). Per-tag multi-entry slots (cap 8, FIFO replace)
    // serve the alternating pair with memcmps. Same invariant as cont-225:
    // a REG-hit verdict for (tag, name) is immutable once the member set
    // exists (entries or_insert-once, never replaced/removed — frozen
    // after seal), so multi-slot replay is bit-identical. Kill-switch
    // CRUS_TAG_SLOTS=0 restores the 1-name slot verbatim.
    fn tag_slot_cap() -> usize {
        static CAP: std::sync::OnceLock<usize> = std::sync::OnceLock::new();
        *CAP.get_or_init(|| {
            if std::env::var("CRUS_TAG_SLOTS").map_or(false, |v| v == "0") {
                1
            } else {
                8
            }
        })
    }
    struct TagSlot {
        tag: Vec<u8>,
        names: Vec<Vec<u8>>,
        vs: Vec<bool>,
    }
    thread_local! {
        static TAGSLOTS: std::cell::RefCell<Vec<TagSlot>> = const { std::cell::RefCell::new(Vec::new()) };
    }
    let cap = tag_slot_cap();
    let tagb = tag.as_bytes();
    let nameb = short.as_bytes();
    if let Some(v) = TAGSLOTS.with(|m| {
        m.borrow().iter().find(|s| s.tag == tagb).and_then(|s| {
            s.names
                .iter()
                .position(|n| n == nameb)
                .map(|i| s.vs[i])
        })
    }) {
        return Some(v);
    }
    let reg = REG.read().ok()?;
    if let Some(set) = reg.get(tag) {
        let hit = set.contains(short);
        drop(reg);
        TAGSLOTS.with(|m| {
            let mut v = m.borrow_mut();
            match v.iter_mut().find(|s| s.tag == tagb) {
                Some(s) => {
                    if !s.names.iter().any(|n| n == nameb) {
                        if s.names.len() >= cap {
                            s.names.remove(0);
                            s.vs.remove(0);
                        }
                        s.names.push(nameb.to_vec());
                        s.vs.push(hit);
                    }
                }
                None => {
                    v.push(TagSlot {
                        tag: tagb.to_vec(),
                        names: vec![nameb.to_vec()],
                        vs: vec![hit],
                    });
                }
            }
        });
        return Some(hit);
    }
    drop(reg);
    let members = fetch(tag)?;
    let set: HashSet<Box<str>> = members
        .into_iter()
        .map(|m| Box::from(m.strip_prefix("minecraft:").unwrap_or(&m)))
        .collect();
    let hit = set.contains(short);
    if let Ok(mut reg) = REG.write() {
        reg.entry(tag.to_string()).or_insert(set);
    }
    Some(hit)
}

impl DecoLevel for ChunkLevel<'_> {
    fn min_y(&self) -> i32 {
        self.inner.min_y()
    }
    fn max_y(&self) -> i32 {
        self.inner.max_y()
    }
    fn height(&self, ty: HeightmapTy, x: i32, z: i32) -> i32 {
        // WG types (WORLD_SURFACE_WG/OCEAN_FLOOR_WG): the frozen pre-deco
        // heightmaps are chunk-scoped data that the block snapshot CANNOT
        // reconstruct (margin spills changed blocks but not the WG maps).
        // One JNI handshake pulls 2x256 columns per chunk (lazily, cached).
        if matches!(ty, HeightmapTy::WorldSurfaceWg | HeightmapTy::OceanFloorWg)
            && !self.no_snap
            && !self.no_hm
        {
            // cont-184 bisect tools:
            // CRUS_HM_BYPASS=1 — constant height (timing-only: isolates the
            // per-column height() cost from the scan-loop floor; the bytes
            // are garbage, the STAGE WALL is the point).
            // CRUS_DECO_NOHMCACHE=1 — skip both per-fill caches (the
            // upstream read chain, same binary/instrumentation).
            if self.hm_bypass {
                return 64;
            }
            let cached = if self.no_hmcache { None } else {
                // cont-184: per-fill column cache on the ore-gate-hot map
                // (see the gate_hm field doc). NO counters here: a per-read
                // RMW on a shared line costs more than the read it counts.
                if ty == HeightmapTy::OceanFloorWg {
                    self.gate_hm.borrow().get(&(x, z)).copied()
                } else {
                    None
                }
            };
            if let Some(v) = cached {
                return v;
            }
            // cont-184: per-fill Arc cache (see the gate_hm_arc field doc) —
            // one clone + alloc per chunk per fill instead of one per column
            // read. The cached Option is computed BEFORE the match: the
            // scrutinee temporary would hold the shared RefCell borrow
            // across the None arm's borrow_mut (panics).
            let hm = if self.no_hmcache {
                self.ensure_hm(x >> 4, z >> 4)
            } else {
                let key = (x >> 4, z >> 4);
                let cached = self.gate_hm_arc.borrow().get(&key).cloned();
                match cached {
                    Some(a) => Some(a),
                    None => {
                        let a = self.ensure_hm(x >> 4, z >> 4);
                        if let Some(ref a) = a {
                            self.gate_hm_arc.borrow_mut().insert(key, a.clone());
                        }
                        a
                    }
                }
            };
            if let Some(hm) = hm {
                let off = if ty == HeightmapTy::WorldSurfaceWg { 0 } else { 256 };
                let idx = off + ((z & 15) as usize) * 16 + (x & 15) as usize;
                if let Some(v) = hm.lock().unwrap().get(idx).copied() {
                    if ty == HeightmapTy::OceanFloorWg {
                        self.gate_hm.borrow_mut().insert((x, z), v);
                    }
                    return v;
                }
            }
            return self.inner.height(ty, x, z);
        }
        // FINAL types: the vanilla lane (WorldGenRegion.getHeight) recomputes
        // them from the blocks — a snapshot column scan with the exact flag
        // predicates is bit-identical and kills the per-column Java scan
        // (~200 getBlockState each). The scan starts at ws_wg + 48: the
        // FINAL top can only exceed the frozen WS_WG by margin feature
        // spills (vanilla tree height <= 33), and it can never sit BELOW
        // ws_wg. Above the start there is provably nothing; if a section in
        // the scan range is missing (outside the snap grid), fall back.
        if !self.no_snap {
            if let Some(h) = self.scan_final_height(ty, x, z) {
                return h;
            }
        }
        self.inner.height(ty, x, z)
    }
    fn state(&self, pos: BlockPos) -> u32 {
        self.inner.state(pos)
    }
    fn fluid(&self, pos: BlockPos) -> u32 {
        self.inner.fluid(pos)
    }
    fn biome_has_feature(&self, pos: BlockPos, feature: u32) -> bool {
        // vanilla BiomeManager.getBiome ZOOM over the snapshot containers (the
        // bridge path cost ~1.5us/call; 284 calls/chunk on dptt)
        use crate::features_place::ore_prof;
        ore_prof::bump(ore_prof::S_BIOF);
        let t0 = if crate::features_place::ore_prof::diag_on() {
            Some(std::time::Instant::now())
        } else {
            None
        };
        // cont-200 BIOF-ID: the verdict is a pure function of (biome, uid) —
        // the old (quart x uid) memo thrashed its 300k cap with full-clears
        // (window working set = quart^3 x uids >> cap) and every miss paid a
        // String clone + a per-call CRUS_BIOMECHK environ read + a String-key
        // bitset probe. Collapse: zoom (pure math) -> quart->biome-id grid ->
        // per-biome uid bitset (the same epoch-stamped table biome_uid_bits
        // builds; biomes are frozen so the id caches never invalidate).
        // Verdicts bit-identical: same bitset test as the slow path.
        let r = match self.biome_zoom_quart(pos) {
            Some((qx, qy, qz)) => match self.quart_biome_id(qx, qy, qz, pos) {
                Some(id) => match self.biome_bits_by_id(id) {
                    Some(bits) => {
                        let u = feature as usize;
                        bits.get(u / 64).is_some_and(|w| (w >> (u % 64)) & 1 != 0)
                    }
                    None => false,
                },
                // unresolvable quart (outside the snap grid even after ensure)
                // -> the inner bridge chain, exactly like the legacy branch
                None => self.inner.biome_has_feature(pos, feature),
            },
            None => self.biome_has_feature_slow(pos, feature),
        };
        if let Some(t0) = t0 {
            ore_prof::add_time(ore_prof::S_BIOFT, t0.elapsed().as_nanos() as u64);
        }
        r
    }

    fn can_survive(&self, state: &str, pos: BlockPos) -> bool {
        // Native wouldSurvive table (bytecode-verified vs 1.21.8
        // paper-1.21.8.jar). Unknown states fall back to the JNI bridge, so
        // an untabled override can never answer wrongly.
        if !self.no_snap {
            let raw = crate::features_survive::survive_native(state, pos, self);
            // cont-200: cached gate (was a raw env read per can_survive call)
            static CS_DBG: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
            if *CS_DBG.get_or_init(|| std::env::var("CRUS_DECO_BRIDGE_DEBUG").as_deref() == Ok("1")) {
                static DIAG_N7: std::sync::atomic::AtomicU32 =
                    std::sync::atomic::AtomicU32::new(0);
                if DIAG_N7.fetch_add(1, std::sync::atomic::Ordering::Relaxed) < 30 {
                    let below = BlockPos { x: pos.x, y: pos.y - 1, z: pos.z };
                    let bn = self.world_name_at(below);
                    let bf = self.world_flag_at(below, crate::features_snap::flags::STURDY_UP);
                    let raws = format!("{raw:?}");
                    crate::ffi::log_warn(&format!(
                        "[cs-diag] can_survive {state} at ({},{},{}) native={raws} below_name={bn:?} world_flag={bf:?}",
                        pos.x, pos.y, pos.z
                    ));
                }
            }
            if let Some(b) = raw {
                return b;
            }
        }
        self.inner.can_survive(state, pos)
    }
    fn is_air(&self, pos: BlockPos) -> bool {
        // empty-overlay fast path: non-writing features (regular ore veins are
        // the whole mass) otherwise pay a SipHash of the (x,y,z) triple per
        // query for nothing
        let ov = self.ov.borrow();
        if !ov.is_empty() {
            if let Some(&st) = ov.get(&(pos.x, pos.y, pos.z)) {
                if let Some(full) = self.ov_name(st) {
                    let name = crate::features_deco::state_block_name(&full);
                    return name == "minecraft:air" || name == "minecraft:cave_air"
                        || name == "minecraft:void_air";
                }
            }
        }
        drop(ov);
        self.snap_flag(pos.x, pos.y, pos.z, flags::IS_AIR)
            .unwrap_or_else(|| self.inner.is_air(pos))
    }
    fn is_replaceable(&self, pos: BlockPos) -> bool {
        // empty-overlay guard: the pillar env_scan mass queries REPLACEABLE
        // up to 64 steps per placement — the SipHash overlay probe is waste
        // while the chunk overlay is empty
        let ov = self.ov.borrow();
        if !ov.is_empty() {
            if let Some(&st) = ov.get(&(pos.x, pos.y, pos.z)) {
                if let Some(full) = self.ov_name(st) {
                    // VERBATIM OverlayLevel semantics (F2 goldens pinned them — the
                    // bare-name list is intentionally kept as-is, incl. dead branches:
                    // overlay strings carry the "minecraft:" prefix).
                    let name = crate::features_deco::state_block_name(&full);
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
            }
        }
        drop(ov);
        self.snap_flag(pos.x, pos.y, pos.z, flags::REPLACEABLE)
            .unwrap_or_else(|| self.inner.is_replaceable(pos))
    }
    fn is_solid(&self, pos: BlockPos) -> bool {
        let ov = self.ov.borrow();
        if !ov.is_empty() {
            if let Some(&st) = ov.get(&(pos.x, pos.y, pos.z)) {
                if let Some(full) = self.ov_name(st) {
                    let name = crate::features_deco::state_block_name(&full);
                    return self.inner.name_is_solid(name);
                }
            }
        }
        drop(ov);
        self.snap_flag(pos.x, pos.y, pos.z, flags::SOLID)
            .unwrap_or_else(|| self.inner.is_solid(pos))
    }
    fn has_sturdy_face(&self, pos: BlockPos, dir: u8) -> bool {
        let bit = match dir {
            0 => flags::STURDY_DOWN,
            1 => flags::STURDY_UP,
            2 => flags::STURDY_N,
            3 => flags::STURDY_S,
            4 => flags::STURDY_W,
            _ => flags::STURDY_E,
        };
        self.snap_flag(pos.x, pos.y, pos.z, bit)
            .unwrap_or_else(|| self.inner.has_sturdy_face(pos, dir))
    }
    fn is_outside_build_height(&self, y: i32) -> bool {
        self.inner.is_outside_build_height(y)
    }
}

impl crate::features_deco::EnvColScan for ChunkLevel<'_> {
    fn ov_window_has(&self, x: i32, z: i32, y0: i32, y1: i32) -> bool {
        if self.ov_cols.borrow().window_has(x, z, y0, y1) {
            return true;
        }
        // cont-227: batch-window pending writes are part of the column index —
        // a scan inside the append window must see them (the per-op chain
        // answered from the live index; ore itself never env-scans inside the
        // vein, this keeps the invariant for ANY caller by construction).
        if self.ov_cols_batch.get() {
            return self.ov_cols_pending.borrow().iter().any(|&(px, pz, py)| {
                px == x && pz == z && py >= y0 && py <= y1
            });
        }
        false
    }
    fn step_eval(&self, x: i32, y: i32, z: i32, fast: &crate::features_deco::CFast) -> Option<bool> {
        self.with_snap(x, y, z, |sec, v| {
            let (ni, f) = *sec.pal.get(v)?;
            let name = sec.names.get(ni as usize).map(|s| s.as_ref());
            Some(fast.eval(f, name))
        })
    }
    fn outside(&self, y: i32) -> bool {
        self.inner.is_outside_build_height(y)
    }
}

    fn ore_gate_max_inner(level: &ChunkLevel<'_>, x0: i32, z0: i32, w: i32) -> Option<i32> {
        if level.no_hmcache || level.hm_bypass || level.no_hm {
            return None;
        }
        let n = level.gate_n.get() + 1;
        level.gate_n.set(n);
        let mut slot = level.gate_grid.borrow_mut();
        if slot.is_none() {
            let __tb = std::time::Instant::now();
            crate::features_place::ore_prof::bump(crate::features_place::ore_prof::S_GB);
            // build from the 3x3 chunk vecs in 9 locked copies (the grid
            // area IS the 3x3 chunk area); the sparse stages add ~10us.
            // The column values are the verbatim vec entries — the exact
            // same source height() serves, +1 semantics included.
            let vcx = (x0 + w / 2) >> 4; // the vein's chunk (origins are in-chunk)
            let vcz = (z0 + w / 2) >> 4;
            let gx0 = (vcx - 1) * 16;
            let gz0 = (vcz - 1) * 16;
            let mut cur = vec![0i32; GN * GN];
            for dcx in -1..=1i32 {
                for dcz in -1..=1i32 {
                    let ccx = vcx + dcx;
                    let ccz = vcz + dcz;
                    let bi = ((ccx - (vcx - 1)) * 16) as usize;
                    let bj = ((ccz - (vcz - 1)) * 16) as usize;
                    match level.ensure_hm(ccx, ccz) {
                        Some(arc) => {
                            // cache the Arc: hm_update's grid-staleness check
                            // reads gate_hm_arc — an uncached chunk would
                            // take() the grid on every pre-cache write (the
                            // 1089-build drop loop the first build produced).
                            let _ = level
                                .gate_hm_arc
                                .borrow_mut()
                                .insert((ccx, ccz), arc.clone());
                            let m = arc.lock().unwrap();
                            for j in 0..16usize {
                                for i in 0..16usize {
                                    let v = m.get(256 + j * 16 + i).copied().unwrap_or_else(|| {
                                        crate::features_deco::DecoLevel::height(
                                            level,
                                            crate::features_deco::HeightmapTy::OceanFloorWg,
                                            ccx * 16 + i as i32,
                                            ccz * 16 + j as i32,
                                        )
                                    });
                                    cur[(bi + i) + (bj + j) * GN] = v;
                                }
                            }
                        }
                        None => {
                            for j in 0..16usize {
                                for i in 0..16usize {
                                    cur[(bi + i) + (bj + j) * GN] =
                                        crate::features_deco::DecoLevel::height(
                                            level,
                                            crate::features_deco::HeightmapTy::OceanFloorWg,
                                            ccx * 16 + i as i32,
                                            ccz * 16 + j as i32,
                                        );
                                }
                            }
                        }
                    }
                }
            }
            *slot = Some(GateGrid::from_cur(gx0, gz0, cur));
            crate::features_place::ore_prof::TIME_MUT(8).fetch_add(
                __tb.elapsed().as_nanos() as u64,
                std::sync::atomic::Ordering::Relaxed,
            );
            // the build gate falls back to the scan (the grid is up next gate)
            return None;
        }
        crate::features_place::ore_prof::bump(crate::features_place::ore_prof::S_GQ);
        let g = slot.as_ref().unwrap();
        if x0 < g.gx0 || z0 < g.gz0 || x0 + w > g.gx0 + GN as i32 || z0 + w > g.gz0 + GN as i32 {
            return None; // outside the anchored grid — scan fallback
        }
        Some(g.box_max(x0, z0, w))
    }

impl DecoLevelExt for ChunkLevel<'_> {
    /// cont-230: column air-span batch (the patch walk hot path). Per-cell
    /// chain reproduced exactly: ov probe (final verdict when hit — writes
    /// from earlier patch columns are live) -> snapshot flag (ONE
    /// with_snap_idx resolution per distinct sec_y of the span; the cont-215
    /// uniform/air-none fast paths and the cont-201 flag array are the same
    /// per-section reads the per-cell path does) -> inner fallback per
    /// unresolvable cell. The span always fills out[i] = Some(verdict).
    fn is_air_span(&self, x: i32, z: i32, ys: &[i32], out: &mut [Option<bool>]) {
        if ys.len() > 64 {
            // oversized span: keep the verbatim per-cell chain
            for (i, &y) in ys.iter().enumerate() {
                out[i] = Some(self.is_air(BlockPos::new(x, y, z)));
            }
            return;
        }
        // 1) ov probes: one borrow, per-cell FxHash probe (same as the
        //    per-cell chain; the empty-overlay fast path rides along).
        let mut ov_hit: [Option<bool>; 64] = [None; 64];
        let ov_verdicts: bool;
        {
            let ov = self.ov.borrow();
            ov_verdicts = !ov.is_empty();
            if ov_verdicts {
                for (i, &y) in ys.iter().enumerate() {
                    if let Some(&st) = ov.get(&(x, y, z)) {
                        if let Some(full) = self.ov_name(st) {
                            let name = crate::features_deco::state_block_name(&full);
                            ov_hit[i] = Some(
                                name == "minecraft:air"
                                    || name == "minecraft:cave_air"
                                    || name == "minecraft:void_air",
                            );
                        }
                    }
                }
            }
        }
        // 2) snapshot side: group ys by sec_y (the span is vertical — 1-4
        //    distinct sections), ONE resolution per group.
        let mut groups: [(i32, usize); 8] = [(i32::MAX, usize::MAX); 8];
        let mut ng = 0usize;
        for (i, &y) in ys.iter().enumerate() {
            let sy = y >> 4;
            match groups[..ng].iter().position(|&(g, _)| g == sy) {
                Some(gi) => groups[gi].1 = i, // representative stays the first
                None => {
                    if ng < 8 {
                        groups[ng] = (sy, i);
                        ng += 1;
                    }
                }
            }
        }
        // per group: resolve the section once, fill every cell of the group
        for &(sy, rep) in &groups[..ng] {
            let y_rep = ys[rep];
            let _ = self.with_snap_idx(x, y_rep, z, |sec, _idx| {
                for (i, &y) in ys.iter().enumerate() {
                    if (y >> 4) != sy {
                        continue;
                    }
                    let idx =
                        ((y & 15) as usize) << 8 | ((z & 15) as usize) << 4 | (x & 15) as usize;
                    // exact snap_flag(IS_AIR) semantics per cell
                    if sec.pal.len() == 1 {
                        let w = (sec.pal[0].1 as u32) | 0xFFFF_0000;
                        out[i] = Some((w as u16) & flags::IS_AIR != 0);
                    } else if sec.air_none() {
                        out[i] = Some(false);
                    } else {
                        let fl = sec
                            .cell_flags
                            .get_or_init(|| build_cell_flags(sec.bits, &sec.raw, &sec.pal));
                        let w = fl[idx];
                        if w >> 16 == 0 {
                            out[i] = None; // invalid half: per-cell falls to inner
                        } else {
                            out[i] = Some((w as u16) & flags::IS_AIR != 0);
                        }
                    }
                }
                None::<bool>
            });
        }
        // 3) per-cell final: ov verdict > snap verdict > inner fallback
        for (i, &y) in ys.iter().enumerate() {
            if let Some(v) = ov_hit[i] {
                out[i] = Some(v);
            } else if out[i].is_none() {
                out[i] = Some(self.inner.is_air(BlockPos::new(x, y, z)));
            }
        }
    }

    /// cont-184: exact O(1) ore-gate verdict via the per-fill height grid
    /// (see GateGrid). The grid is anchored at the FIRST gate's chunk
    /// (the vein origins of one fill all live in the owning chunk) and
    /// covers chunk ±16 blocks — every vein box is chunk ±8, so a query
    /// outside the grid cannot happen; a stray one falls back to the scan.
    fn ore_gate_max(&self, x0: i32, z0: i32, w: i32) -> Option<i32> {
        let __t = std::time::Instant::now();
        let __r = ore_gate_max_inner(self, x0, z0, w);
        crate::features_place::ore_prof::TIME_MUT(5).fetch_add(
            __t.elapsed().as_nanos() as u64,
            std::sync::atomic::Ordering::Relaxed,
        );
        __r
    }

    fn freeze_checks_chunk(&self, ox: i32, oz: i32) -> Option<[i32; 256]> {
        // cont-162: forward to the inner ChunkLevel batch lane (one JNI
        // crossing + the biome-cap column skip) instead of the trait-default
        // 256-crossing loop. The snapshot layer owns nothing the freeze batch
        // needs (the batch is its own live-region reader/writer — verdict
        // semantics identical to the per-column lane, cont-157).
        self.inner.freeze_checks_chunk(ox, oz)
    }

    /// cont-191: the section-proof air prune (see neighbors_air_free_impl).
    fn neighbors_air_free(&self, pos: BlockPos) -> bool {
        self.neighbors_air_free_impl(pos)
    }

    fn is_solid_render(&self, pos: BlockPos) -> bool {
        // snapshot SOLID_RENDER flag (free palette lookup): the geode RAW-op
        // gate needs the OLD state's opacity at emit time; the JNI upcall
        // (~1us) would eat the RAW-op apply savings.
        let ov = self.ov.borrow();
        if !ov.is_empty() && ov.contains_key(&(pos.x, pos.y, pos.z)) {
            drop(ov);
            // a newer feature write lives here: the live state decides (the
            // vanilla read is live); the rare upcall is confined to overlay
            // positions.
            return self.inner.is_solid_render(pos);
        }
        drop(ov);
        self.snap_flag(pos.x, pos.y, pos.z, flags::SOLID_RENDER)
            .unwrap_or_else(|| self.inner.is_solid_render(pos))
    }
    fn state_is(&self, pos: BlockPos, ids: &[String]) -> bool {
        {
            let ov = self.ov.borrow();
            if !ov.is_empty() {
                if let Some(&st) = ov.get(&(pos.x, pos.y, pos.z)) {
                    if let Some(full) = self.ov_name(st) {
                        let name = crate::features_deco::state_block_name(&full);
                        return ids.iter().any(|i| i == name);
                    }
                }
            }
        }
        self.with_snap(pos.x, pos.y, pos.z, |sec, v| {
            let (ni, _) = *sec.pal.get(v)?;
            let name = sec.names.get(ni as usize)?;
            Some(ids.iter().any(|i| i == name.as_ref()))
        })
        .unwrap_or_else(|| self.inner.state_is(pos, ids))
    }
    fn fluid_is(&self, pos: BlockPos, ids: &[String]) -> bool {
        {
            let ov = self.ov.borrow();
            if !ov.is_empty() && ov.contains_key(&(pos.x, pos.y, pos.z)) {
                return false; // feature writes are never fluids
            }
        }
        // flag-only decode (the old SnapRegion.fluid_is never used the name)
        self.with_snap(pos.x, pos.y, pos.z, |sec, v| {
            let f = sec.pal.get(v)?.1;
            if f & flags::FLUID_WATER != 0 {
                Some(ids.iter().any(|i| i == "minecraft:water"))
            } else if f & flags::FLUID_LAVA != 0 {
                Some(ids.iter().any(|i| i == "minecraft:lava"))
            } else {
                Some(false)
            }
        })
        .unwrap_or_else(|| self.inner.fluid_is(pos, ids))
    }
    /// H7c: fused dripstone column-scan predicate. VERBATIM composition of
    /// is_air + fluid_is(["minecraft:water"]) on this level: the overlay
    /// branch keeps is_air's air-name set and fluid_is's "feature writes are
    /// never fluids" answer; the snapshot branch is one decode of
    /// (IS_AIR | FLUID_WATER); the bridge branch composes the two inner calls
    /// exactly like the separate queries would.
    fn is_air_or_water(&self, pos: BlockPos) -> bool {
        let ov = self.ov.borrow();
        if !ov.is_empty() {
            if let Some(&st) = ov.get(&(pos.x, pos.y, pos.z)) {
                if let Some(full) = self.ov_name(st) {
                    let name = crate::features_deco::state_block_name(&full);
                    return name == "minecraft:air"
                        || name == "minecraft:cave_air"
                        || name == "minecraft:void_air";
                }
            }
        }
        drop(ov);
        match self.with_snap(pos.x, pos.y, pos.z, |sec, v| {
            let f = sec.pal.get(v)?.1;
            Some(f & flags::IS_AIR != 0 || f & flags::FLUID_WATER != 0)
        }) {
            Some(b) => b,
            // unsnapshotted: BOTH separate calls fall to the bridge
            None => {
                self.inner.is_air(pos)
                    || self.inner.fluid_is(pos, &["minecraft:water".to_string()])
            }
        }
    }
    /// cont-172: FULL state string for the freeze bit4 (snowy) rewrite — the
    /// trait default returns "" (unknown), which silently drops the
    /// below.setValue(SNOWY, true) op in the native lane. Overlay states
    /// carry full strings; snapshot palette names are BARE block names, so
    /// the exact props come from the Java stateFull upcall (rare: only the
    /// snow-verdict columns).
    fn state_full(&self, pos: BlockPos) -> String {
        if let Some(&st) = self.ov.borrow().get(&(pos.x, pos.y, pos.z)) {
            if let Some(full) = self.ov_name(st) {
                return String::from(&*full);
            }
        }
        // cont-176: the snap palette carries the exact Java stateFull string
        // per palette entry (per-STATE — the vanilla palette has one entry
        // per distinct state) — a local unpack + palette read replaces the
        // per-block JNI upcall. Not snapshotted / no full palette / old jar
        // -> the legacy upcall. Stale sections reload in with_snap (same
        // freshness discipline as every other snap lane).
        if self.snap_full {
            if let Some(s) = self.with_snap(pos.x, pos.y, pos.z, |sec, v| {
                sec.full.get(v).map(|s| s.to_string())
            }) {
                return s;
            }
        }
        self.inner.state_full(pos)
    }
    fn tag_is(&self, pos: BlockPos, tag: &str) -> bool {
        {
            let ov = self.ov.borrow();
            if !ov.is_empty() {
                if let Some(&st) = ov.get(&(pos.x, pos.y, pos.z)) {
                    // The chunk-scoped overlay holds PRIOR features' writes too —
                    // those must answer with the real region semantics (vanilla
                    // reads the live BlockState: andesite written by an earlier
                    // ore DOES match stone_ore_replaceables for a later vein).
                    // The old per-feature bare-name lists only ever saw the
                    // current feature's re-visits; for cross-feature reads they'd
                    // answer false where vanilla answers true (the dptt 2.128%
                    // missing-ore divergence).
                    if let Some(full) = self.ov_name(st) {
                        let name = crate::features_deco::state_block_name(&full);
                        return match tag_matches_name(tag, name) {
                            Some(b) => b,
                            None => self.tag_via_registry(pos, tag, Some(name)),
                        };
                    }
                }
            }
        }
        // cont-115 fast path: fused decode + per-run memo (zero string/
        // lock work per candidate on the hot path)
        if let Some(b) = self.tag_snap_probe(pos, tag) {
            return b;
        }
        self.ensure(pos.x, pos.y, pos.z);
        // world blocks can match exotic tags — the known ore sets answer
        // natively, everything else goes through the fetch-once tag registry
        // (one bridge crossing per tag per process instead of per cell) and
        // falls back to the exact bridge path when the registry can't answer
        if let Some(name) = self.snap.borrow().name_ref_at(pos.x, pos.y, pos.z) {
            let b = match tag_matches_name(tag, name) {
                Some(b) => b,
                None => self.tag_via_registry(pos, tag, Some(name)),
            };
            self.tag_memo_insert(pos, tag, b);
            return b;
        }
        self.tag_via_registry(pos, tag, None)
    }
    fn name_is_solid(&self, name: &str) -> bool {
        self.inner.name_is_solid(name)
    }
    /// cont-218: the hot deco write lane — the sid arrives pre-resolved from
    /// PlaceCtx (the same state_index lookup that produced the op's sid), so
    /// the overlay store is a plain u16 insert and the flags/hm bookkeeping
    /// reads the handshake snapshot by sid (no string hash, no Mutex, no
    /// Arc clone). The name rides along for the unknown-state fallback and
    /// keeps the trait shape.
    fn write_overlay_sid(&self, pos: BlockPos, sid: Option<u16>, name: &str) {
        // cont-202: the column index keeps SET semantics — consumers are
        // ov_window_has (any()) and the freeze rescan (per-y ov-first probe,
        // documented order-insensitive; drop_overlay retains exact y), so a
        // re-write of an already-tracked cell adds nothing but rescan
        // duplicate probes. Push only on the FIRST write of the cell.
        let stored = sid.unwrap_or_else(|| self.ov_names.borrow_mut().intern(name));
        let first = self
            .ov
            .borrow_mut()
            .insert((pos.x, pos.y, pos.z), stored)
            .is_none();
        // cont-229: any overlay mutation (first write OR overwrite — SET
        // semantics change the content either way) invalidates the decode
        // slot generation. One relaxed Cell store on the emit path —
        // lane-private, no atomic contention by construction.
        self.ov_gen.set(self.ov_gen.get().wrapping_add(1));
        if first {
            // cont-227: inside the per-vein batch window the first-write goes
            // to the pending buffer (flushed in order at window close — the
            // same entry().or_default().push() sequence, one borrow); outside
            // it lands in the column index directly. SET semantics unchanged:
            // only first-writes are tracked either way.
            if self.ov_cols_batch.get() {
                self.ov_cols_pending
                    .borrow_mut()
                    .push((pos.x, pos.z, pos.y));
            } else {
                // cont-228: the store serves the entry().or_default().push(y)
                // sequence from the flat slot grid (or the legacy map lane
                // under CRUS_OVCOLS_FLAT=0).
                self.ov_cols
                    .borrow_mut()
                    .push(pos.x, pos.z, pos.y);
            }
        }
        // OLD semantics: hm_update ran ONLY when st_flags_cached(name) answered
        // Some — unknown states (the old OvMap stored their raw string, the
        // closure returned None) never touched the heightmaps.
        if let Some(s) = sid {
            if let Some(st) = self.flags_by_sid(s) {
                self.hm_update(pos.x, pos.y, pos.z, st);
            }
        }
    }
    /// cont-227: open the per-vein append window (CRUS_OVCOLS_BATCH=0 = no-op).
    fn ov_cols_batch_begin(&self) {
        static ON: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
        let on = *ON.get_or_init(|| {
            !std::env::var("CRUS_OVCOLS_BATCH").map_or(false, |v| v == "0")
        });
        if on {
            self.ov_cols_batch.set(true);
        }
    }
    /// cont-227: flush + close the append window. The flush performs the exact
    /// per-op sequence (entry().or_default().push(y)) over the pending buffer
    /// under one borrow; the buffer holds only first-writes in chronological
    /// order, so the final column index is bit-identical to the per-op chain.
    fn ov_cols_batch_end(&self) {
        if !self.ov_cols_batch.get() {
            return;
        }
        self.ov_cols_batch.set(false);
        let pending = std::mem::take(&mut *self.ov_cols_pending.borrow_mut());
        if pending.is_empty() {
            return;
        }
        let mut cols = self.ov_cols.borrow_mut();
        for (x, z, y) in pending {
            cols.push(x, z, y);
        }
    }
    /// legacy string entry (rare: mock levels, the geode test writes) — the
    /// sid resolves by linear scan over the decoStates table (position IS the
    /// sid by construction; unknown -> the local registry, exactly like the
    /// hot path).
    fn write_overlay(&self, pos: BlockPos, state: &str) {
        let sid = self
            .state_names
            .iter()
            .position(|s| s == state)
            .map(|i| i as u16);
        self.write_overlay_sid(pos, sid, state);
    }

    fn read_overlay(&self, pos: BlockPos) -> Option<String> {
        self.ov
            .borrow()
            .get(&(pos.x, pos.y, pos.z))
            .and_then(|&st| self.ov_name(st).map(|n| String::from(&*n)))
    }
    /// cont-225: borrow-only read_overlay for the place_ground same-block
    /// test — the String variant allocated one heap copy per patch depth
    /// step per column just to compare block names. Same map, same
    /// resolution: Some(bool) = the chunk overlay answers (ov hit AND
    /// ov_name hit — identical precondition to a Some(String) read_overlay);
    /// None = no overlay entry / unresolvable sid (the caller keeps walking
    /// the full() chain).
    fn read_overlay_block_eq(&self, pos: BlockPos, want: &str) -> Option<bool> {
        // cont-229: validated last-decode slot (ov-lane only — the sid ->
        // name resolution is immutable, so the cached sid IS the decode).
        // The verdict is recomputed against `want` per call (lesson D).
        if decode_cache_on() {
            if let Some((sx, sy, sz, se, sg, st)) = self.decode_slot.get() {
                if (sx, sy, sz) == (pos.x, pos.y, pos.z)
                    && se == self.snap.borrow().epoch.load(std::sync::atomic::Ordering::Relaxed)
                    && sg == self.ov_gen.get()
                {
                    if let Some(n) = self.ov_name(st) {
                        return Some(crate::features_deco::state_block_name(&n) == want);
                    }
                }
            }
        }
        let hit = self
            .ov
            .borrow()
            .get(&(pos.x, pos.y, pos.z))
            .and_then(|&st| self.ov_name(st).map(|n| (st, crate::features_deco::state_block_name(&n) == want)));
        if let Some((st, b)) = hit {
            if decode_cache_on() {
                self.decode_slot.set(Some((
                    pos.x,
                    pos.y,
                    pos.z,
                    self.snap.borrow().epoch.load(std::sync::atomic::Ordering::Relaxed),
                    self.ov_gen.get(),
                    st,
                )));
            }
            return Some(b);
        }
        None
    }
    /// cont-225: borrow-only state_full for the same-block test — the exact
    /// three lanes of state_full in the same order (ov read-back, snap full
    /// palette, JNI fallback), each answering "block name at pos == want"
    /// without materializing the state string. None mirrors the old
    /// `state_full -> "" -> full() -> None` arm (the JNI fallback returned
    /// an empty string = unknown state).
    fn state_full_block_eq(&self, pos: BlockPos, want: &str) -> Option<bool> {
        // cont-229: validated last-decode slot (ov-lane only). A validated
        // entry proves ov[pos] is STILL that sid (every mutation bumps
        // ov_gen; the snap epoch covers delegate/chunk events), so the
        // ov-lane answer is exact without the map probe. The verdict is
        // recomputed per call (lesson D — the cont-227 memo cached it and
        // broke on the moss-disk class).
        if decode_cache_on() {
            if let Some((sx, sy, sz, se, sg, st)) = self.decode_slot.get() {
                if (sx, sy, sz) == (pos.x, pos.y, pos.z)
                    && se == self.snap.borrow().epoch.load(std::sync::atomic::Ordering::Relaxed)
                    && sg == self.ov_gen.get()
                {
                    if let Some(n) = self.ov_name(st) {
                        return Some(crate::features_deco::state_block_name(&n) == want);
                    }
                }
            }
        }
        let ov_hit = self.ov.borrow().get(&(pos.x, pos.y, pos.z)).copied();
        if let Some(st) = ov_hit {
            if let Some(full) = self.ov_name(st) {
                if decode_cache_on() {
                    self.decode_slot.set(Some((
                        pos.x,
                        pos.y,
                        pos.z,
                        self.snap.borrow().epoch.load(std::sync::atomic::Ordering::Relaxed),
                        self.ov_gen.get(),
                        st,
                    )));
                }
                return Some(crate::features_deco::state_block_name(&full) == want);
            }
        }
        if self.snap_full {
            if let Some(b) = self.with_snap(pos.x, pos.y, pos.z, |sec, v| {
                sec.full
                    .get(v)
                    .map(|s| crate::features_deco::state_block_name(s) == want)
            }) {
                return Some(b);
            }
        }
        let full = self.inner.state_full(pos);
        if full.is_empty() {
            None
        } else {
            Some(crate::features_deco::state_block_name(&full) == want)
        }
    }
    fn state_name(&self, pos: BlockPos) -> String {
        if let Some(&st) = self.ov.borrow().get(&(pos.x, pos.y, pos.z)) {
            if let Some(full) = self.ov_name(st) {
                return String::from(&*full);
            }
        }
        // cont-176: the snap names[] entry of the cell's own palette slot is
        // the exact bare key the stateName upcall builds (same staleness
        // discipline as the flag/name lanes).
        if self.snap_full_name {
            if let Some(s) = self.with_snap(pos.x, pos.y, pos.z, |sec, v| {
                let (ni, _) = *sec.pal.get(v)?;
                sec.names.get(ni as usize).map(|s| s.to_string())
            }) {
                return s;
            }
        }
        self.inner.state_name(pos)
    }
    fn env_col_scan(&self) -> Option<&dyn crate::features_deco::EnvColScan> {
        Some(self)
    }
    fn ore_class(&self) -> Option<&dyn crate::features_deco::OreClassScan> {
        Some(self)
    }
    fn freeze_checks(&self, x: i32, z: i32) -> Option<i32> {
        self.inner.freeze_checks(x, z)
    }
    fn freeze_java_lane(&self) -> bool {
        self.inner.freeze_java_lane()
    }
    fn freeze_native(&self, ox: i32, oz: i32) -> Option<[i32; 256]> {
        if let Some(v) = self.freeze_staged.borrow_mut().take() {
            return Some(v);
        }
        self.freeze_native_impl(ox, oz)
    }
    /// cont-198 freeze v3: the inline pre-probe. The pass is pure (no RNG,
    /// bail-before-op), so staging it here and consuming the verdicts in the
    /// real run is bit-identical — and a None staging (structural miss) tells
    /// the batch core to take the flushed gate path instead of letting the
    /// bridge lane read the un-flushed region mid-batch.
    fn freeze_stage_verdicts(&self, ox: i32, oz: i32) -> bool {
        match self.freeze_native_impl(ox, oz) {
            Some(v) => {
                *self.freeze_staged.borrow_mut() = Some(v);
                true
            }
            None => false,
        }
    }
    fn freeze_inline_ok(&self) -> bool {
        // freeze v3 (cont-198): the inline lane needs the snapshot + the WG
        // handshake machinery (the delta rescan probes ov->snap; no_hm = the
        // emulated maps are off = the delta base is unreliable).
        !self.no_snap && !self.no_hm
    }
}

// ---------------------------------------------------------------------------
// cont-172: native freeze_top_layer verdicts — the exact 26.3 semantics
// computed from the snapshot + overlay; ZERO Java column work per freeze
// run (the pre-172 lane spent 1.32 ms/ch inside freezeChecksBatch: 256
// live-region getBiome + biomeCap + shouldFreeze/shouldSnow + setBlock).
//
// Bytecode truth (paper-26.3 b222, javap):
//   SnowAndFreezeFeature.place: y = getHeight(MOTION_BLOCKING, x, z);
//     biome = getBiome(top); shouldFreeze(below, false) -> ICE@below (flag 2);
//     shouldSnow(top) -> SNOW@top (flag 2); below.hasProperty(SNOWY) ->
//     below.setValue(SNOWY, true) -> setBlock (flag 2). Column order =
//     dx inner, dz outer (i&15 = dx, i>>4 = dz) — the packed-index order.
//   Biome.shouldFreeze(l, p, false):
//     !warmEnoughToRain(p, l.getSeaLevel()) && l.isInsideBuildHeight(p.Y)
//     && l.getBrightness(BLOCK, p) < 10
//     && fluidState.is(Fluids.WATER) && blockState.getBlock() instanceof LiquidBlock
//   Biome.shouldSnow(l, p):
//     getPrecipitationAt(p, sea) == SNOW && isInsideBuildHeight && light < 10
//     && (state.isAir() || state.is(Blocks.SNOW)) && canSurvive(SNOW, p)
//   getPrecipitationAt(p, y): !hasPrecipitation -> NONE;
//     coldEnoughToSnow(p, y) (= !warmEnoughToRain) -> SNOW else RAIN
//   warmEnoughToRain(p, y): getTemperature(p, y) >= 0.15f
//   getHeightAdjustedTemperature(p, y):
//     modified = temperatureModifier.modifyTemperature(p, baseTemperature)
//     if p.Y > y + 17: modified - ((n*8f + p.Y) - (y+17)) * 0.05f / 40.0f,
//       n = TEMPERATURE_NOISE.get((float)p.X / 8f, (float)p.Z / 8f)
//   TemperatureModifier.FROZEN: frozen(X*0.05, Z*0.05)*7.0 + info(X*0.2, Z*0.2)
//     < 0.3 && info(X*0.09, Z*0.09) < 0.8 -> 0.2f else base
//   SnowLayerBlock.canSurvive(state, l, p): below = l.getBlockState(p.below())
//     !below.is(CANNOT_SUPPORT_SNOW_LAYER) && ( below.is(SUPPORT_OVERRIDE_SNOW_LAYER)
//     || Block.isFaceFull(below.getCollisionShape(l, p.below()), UP)
//     || (below.is(Blocks.SNOW) && below.getValue(LAYERS) == 8) )
//
// Java-lane parity contract (DecoDriver.freezeChecksBatch — the pre-172
// reference that passed the judge):
//   * biomeCap skip: base temperature >= 0.15 -> packed 32768 (column
//     skipped BEFORE the shouldFreeze/shouldSnow reads — the vanilla checks
//     use the HEIGHT-ADJUSTED temperature, the cap uses the BASE one; the
//     skip is the observed Java behavior and we replicate it, not vanilla's
//     uncapped path).
//   * the ICE write happens BEFORE the shouldSnow canSurvive read of the
//     below block (frozen lakes get no snow) — replicated via the overlay
//     write at verdict time (own writes are live for this run).
// Assumptions (kill-switch CRUS_FREEZE_NATIVE=0 -> the exact bridge lane):
//   * light: WorldGenRegion.getBrightness(BLOCK, p) during decoration reads
//     no computed light data (light initializes at the LIGHT status, after
//     FEATURES) -> 0 < 10 holds. The Java lane runs the same query today.
//   * climate truth (base temperature / FROZEN modifier / hasPrecipitation)
//     arrives via ONE batched freezeClimates crossing per unique-name batch
//     and is cached process-wide (static per biome id).
//   * collision-full: the decoSnapSection handshake carries the new
//     COLLISION_FULL bit (isCollisionShapeFullBlock — Java-side cached
//     flag); overlay-written states resolve through the tag path, and any
//     inconclusive answer bails to the exact bridge lane.
// Every structural miss (heightmap scan, biome zoom, climate fetch, tag
// fetch) returns None BEFORE any op is produced — freeze consumes no RNG,
// so bailing cannot desync the stream.
// ---------------------------------------------------------------------------

/// Process-lifetime frozen-seed noise set for the FROZEN temperature
/// modifier (vanilla TEMPERATURE_NOISE / FROZEN_TEMPERATURE_NOISE /
/// BIOME_INFO_NOISE statics — LegacyRandomSource(1234/3456/2345),
/// world-seed INDEPENDENT; the same triples the surface engines use).
static FREEZE_TEMP_NOISES: std::sync::LazyLock<crate::surface::TempNoises> =
    std::sync::LazyLock::new(crate::surface::temp_noises);

/// climate cache keyed by biome name: (base temperature, FROZEN modifier,
/// hasPrecipitation) — static per biome id for the whole process.
static FREEZE_CLIMATES: std::sync::RwLock<Option<std::collections::HashMap<String, (f32, bool, bool)>>> =
    std::sync::RwLock::new(None);

impl<'a> ChunkLevel<'a> {
    /// cont-200: interned biome id of the zoom quart (biomes frozen; the
    /// id cache lives for the level = one fill, keys are absolute quarts).
    /// Mirrors the legacy resolve order: quart from the snapshot containers,
    /// ensure() on the unsnapshotted first touch, unresolvable -> None.
    fn quart_biome_id(&self, qx: i32, qy: i32, qz: i32, pos: BlockPos) -> Option<u32> {
        if let Some(&id) = self.biome_quart_ids.borrow().get(&(qx, qy, qz)) {
            return Some(id);
        }
        // cont-221: the biome-only lane (server lane — bio_loader present).
        // The quart's section is often NOT block-loaded: the canon chain
        // ensure(pos)'d the wrong section and fell to the Java bioft upcall
        // (30801/window). A BioSnap fetch (~200B, ~1µs) resolves the quart
        // from the SAME live-region container the upcall would read —
        // verdict-identical, one fetch per (cx, cz, sec_y) per batch.
        // Kill-switch: CRUS_BIO_LANE=0.
        if self.bio_loader.is_some() && bio_lane_on() {
            let key = (qx >> 2, qz >> 2, qy >> 2);
            if let Some(name) = {
                let m = self.bio_secs.borrow();
                m.get(&key).and_then(|b| b.quart(qx, qy, qz).map(|n| n.to_string()))
            } {
                let id = biome_intern(&name);
                self.biome_quart_ids.borrow_mut().insert((qx, qy, qz), id);
                return Some(id);
            }
            if let Some(bio) = (self.bio_loader.unwrap())(key.0, key.1, key.2) {
                let hit = bio.quart(qx, qy, qz).map(|n| n.to_string());
                self.bio_secs.borrow_mut().insert(key, bio);
                if let Some(name) = hit {
                    let id = biome_intern(&name);
                    self.biome_quart_ids.borrow_mut().insert((qx, qy, qz), id);
                    return Some(id);
                }
            }
        }
        let loaded = {
            let s = self.snap.borrow();
            s.biome_at_quart(qx, qy, qz).is_some()
        };
        if !loaded {
            self.ensure(pos.x, pos.y, pos.z);
        }
        let name = {
            let s = self.snap.borrow();
            s.biome_at_quart(qx, qy, qz).map(|b| b.to_string())?
        };
        let id = biome_intern(&name);
        self.biome_quart_ids.borrow_mut().insert((qx, qy, qz), id);
        Some(id)
    }

    /// cont-224: the once-per-level uid fingerprint (see uid_fp_cache).
    #[inline]
    fn uid_fp_cached(&self) -> (usize, u64) {
        if let Some(v) = self.uid_fp_cache.get() {
            return v;
        }
        let v = uid_fp(self.uid_names);
        self.uid_fp_cache.set(Some(v));
        v
    }

    /// cont-200: uid bitset by interned biome id — the same (epoch, len, fp)
    /// stamped table biome_uid_bits builds, keyed by id to skip the String
    /// map probe. Rebuilds always go through biome_uid_bits (one source of
    /// truth); a missing bits table (unknown biome) answers false exactly
    /// like biome_uid_bits -> None did.
    fn biome_bits_by_id(&self, id: u32) -> Option<std::sync::Arc<Vec<u64>>> {
        let ep = BIOME_EPOCH.load(std::sync::atomic::Ordering::Relaxed);
        let (len, fp) = self.uid_fp_cached();
        if let Some(&(e, l, f, ref bits)) = self.biome_bits_cache.borrow().get(&id) {
            if e == ep && l == len && f == fp {
                return Some(bits.clone());
            }
        }
        let name = biome_intern_name(id);
        let arc = self.biome_uid_bits(&name)?;
        self.biome_bits_cache
            .borrow_mut()
            .insert(id, (ep, len, fp, arc.clone()));
        Some(arc)
    }

    /// 26.3 getTemperature(pos=(x,y,z), queryY=seaLevel): FROZEN modifier +
    /// the height-adjust term for y > sea+17. Same f64/f32 op sequence as
    /// the judge-proven surface263 get_temperature (the noises are the same
    /// frozen-seed statics).
    fn freeze_temperature(&self, x: i32, z: i32, y: i32, base: f32, frozen_mod: bool) -> f32 {
        let tn = &*FREEZE_TEMP_NOISES;
        let mut f = base;
        if frozen_mod {
            let d1 = tn.frozen.value((x as f64) * 0.05, (z as f64) * 0.05, false);
            let d2 = tn.biome_info.value((x as f64) * 0.2, (z as f64) * 0.2, false);
            if d1 * 7.0 + d2 < 0.3
                && tn.biome_info.value((x as f64) * 0.09, (z as f64) * 0.09, false) < 0.8
            {
                f = 0.2f32;
            }
        }
        let sea = self.sea_level();
        let i = sea + 17;
        if y > i {
            let n = tn.temperature.value(
                ((x as f32) / 8.0f32) as f64,
                ((z as f32) / 8.0f32) as f64,
                false,
            );
            let n8 = (n * 8.0f64) as f32;
            let adj = ((n8 + y as f32) - i as f32) * 0.05f32 / 40.0f32;
            f -= adj;
        }
        f
    }

    /// climate for a biome name — cache-first, one batched bridge crossing
    /// per unseen batch. None = the bridge cannot answer (old jar / unknown
    /// biome) — the caller bails to the bridge lane.
    fn freeze_climate(&self, name: &str) -> Option<(f32, bool, bool)> {
        if let Ok(m) = FREEZE_CLIMATES.read() {
            if let Some(m) = m.as_ref() {
                if let Some(v) = m.get(name) {
                    return Some(*v);
                }
            }
        }
        // batch: send every cached name + the miss (climates are static; a
        // handful of crossings serve the whole process)
        let mut names: Vec<String> = Vec::new();
        if let Ok(m) = FREEZE_CLIMATES.read() {
            if let Some(m) = m.as_ref() {
                names = m.keys().cloned().collect();
            }
        }
        if !names.iter().any(|n| n == name) {
            names.push(name.to_string());
        }
        let got = self.inner.freeze_climates(&names)?;
        if got.len() != names.len() {
            return None;
        }
        let mut want = None;
        let mut fetched: Vec<(String, (f32, bool, bool))> = Vec::with_capacity(names.len());
        for (n, v) in names.iter().zip(got) {
            // NaN base = the Java side could not resolve the name
            if v.0.is_nan() {
                if n == name {
                    return None;
                }
                continue;
            }
            if n == name {
                want = Some(v);
            }
            fetched.push((n.clone(), v));
        }
        if let Ok(mut m) = FREEZE_CLIMATES.write() {
            let m = m.get_or_insert_with(std::collections::HashMap::new);
            for (n, v) in fetched {
                m.entry(n).or_insert(v);
            }
        }
        want
    }

    /// name + flag word of a block: pending writes of THIS verdict pass
    /// first (the intra-pass ICE-before-snow ordering), then the overlay,
    /// then the snapshot (fresh at run entry — prior features' flushes are
    /// in). None = unsnapshotted — the caller bails to the bridge lane.
    /// Pending writes are NOT applied to the overlay here — they land only
    /// after the whole 256-column pass resolves (the emit loop re-produces
    /// them at op production), so a mid-pass bail leaves zero residue.
    fn freeze_state(
        &self,
        pos: BlockPos,
        pending: &std::collections::HashMap<(i32, i32, i32), String>,
    ) -> Option<(String, u16)> {
        if let Some(st) = pending.get(&(pos.x, pos.y, pos.z)) {
            // pending states only need name-level semantics here (ice/snow
            // are never fluids; the tag path answers support questions)
            return Some((crate::features_deco::state_block_name(st).to_string(), 0));
        }
        {
            let ov = self.ov.borrow();
            if let Some(&st) = ov.get(&(pos.x, pos.y, pos.z)) {
                // overlay states only carry the isAir/blocksMotion handshake
                // bits; the collision-full clause is answered by the tag
                // path (and the inconclusive case bails to the bridge)
                // cont-172: the handshake byte now carries bit2 =
                // isCollisionFullBlock — translate the byte's bits onto the
                // flag-word positions the canSurvive chain reads
                // (e.g. snow ON deco-written leaves)
                let (name, bits): (std::string::String, u16) = match self.flags_by_sid(st) {
                    Some(b) => {
                        let mut w = 0u16;
                        if b & 1 != 0 {
                            w |= flags::IS_AIR;
                        }
                        if b & 2 != 0 {
                            w |= flags::BLOCKS_MOTION;
                        }
                        if b & 4 != 0 {
                            w |= flags::COLLISION_FULL;
                        }
                        (self.ov_name(st).map(|n| String::from(&*n)).unwrap_or_default(), w)
                    }
                    None => (String::new(), 0),
                };
                return Some((crate::features_deco::state_block_name(&name).to_string(), bits));
            }
        }
        self.ensure(pos.x, pos.y, pos.z);
        let s = self.snap.borrow();
        let slot = s.slot(pos.x >> 4, pos.z >> 4, pos.y >> 4)?;
        let es = s.secs.get(slot)?.as_ref()?;
        if es.stamp != s.epoch.load(std::sync::atomic::Ordering::Relaxed) {
            return None;
        }
        let sec = es.sec.as_ref();
        let idx =
            ((pos.y & 15) as usize) << 8 | ((pos.z & 15) as usize) << 4 | (pos.x & 15) as usize;
        let v = unpack(&sec.bits, &sec.raw, idx)? as usize;
        let (ni, f) = *sec.pal.get(v)?;
        let name = sec.names.get(ni as usize)?.to_string();
        Some((name, f))
    }

    /// 26.3 SnowLayerBlock.canSurvive(SNOW, level, pos) from the snapshot:
    /// below = the block under the snow; None = a tag could not be fetched
    /// (the caller falls back to the exact can_survive bridge).
    fn freeze_can_survive_snow(
        &self,
        below: BlockPos,
        below_name: &str,
        below_flags: u16,
    ) -> Option<bool> {
        let cannot = "minecraft:cannot_support_snow_layer";
        let support = "minecraft:support_override_snow_layer";
        let cannot_hit = match tag_matches_name(cannot, below_name) {
            Some(b) => b,
            None => tag_registry_is(cannot, below_name, |t| self.inner.tag_members(t))?,
        };
        if cannot_hit {
            return Some(false);
        }
        let support_hit = match tag_matches_name(support, below_name) {
            Some(b) => b,
            None => tag_registry_is(support, below_name, |t| self.inner.tag_members(t))?,
        };
        if support_hit {
            return Some(true);
        }
        // Block.isFaceFull(below.getCollisionShape(l, p.below()), UP) — the
        // Java-side cached isCollisionShapeFullBlock flag (colliding shapes
        // with a full UP face but a non-full body do not exist in the
        // vanilla registry; the flag is the exact observed semantics).
        if below_flags & flags::COLLISION_FULL != 0 {
            return Some(true);
        }
        // below.is(Blocks.SNOW) && below.getValue(LAYERS) == 8 — the palette
        // names are bare block names (no props), but every reachable case is
        // already answered: snow[layers=8] is a FULL collision cube (the
        // clause above), and a lighter snow layer never carries fluid nor
        // blocks motion, so it can never be the MOTION_BLOCKING top block
        // this verdict reads. A snow below here is therefore either layers=8
        // (answered true by COLLISION_FULL) or unreachable.
        Some(false)
    }

    /// the native verdict pass — packing identical to freezeChecksBatch:
    /// (verdict & 7) | ((y + 4096) << 3); cap==0 columns pack 32768.
    pub fn freeze_native_impl(&self, ox: i32, oz: i32) -> Option<[i32; 256]> {
        static FREEZE_T: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
        static FREEZE_N: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
        let t0 = std::time::Instant::now();
        let r = self.freeze_native_pass(ox, oz);
        let dt = t0.elapsed().as_nanos() as u64;
        FREEZE_T.fetch_add(dt, std::sync::atomic::Ordering::Relaxed);
        let n = FREEZE_N.fetch_add(1, std::sync::atomic::Ordering::Relaxed) + 1;
        if n % 200 == 0 {
            let g = |c: &std::sync::atomic::AtomicU64| {
                c.load(std::sync::atomic::Ordering::Relaxed) as f64 / 1e6
            };
            eprintln!(
                "[crussty] [freeze-t] n={} total={:.2}ms (per run: total={:.1}us)",
                n, g(&FREEZE_T), g(&FREEZE_T) * 1e3 / n as f64,
            );
        }
        r
    }

    fn freeze_native_pass(&self, ox: i32, oz: i32) -> Option<[i32; 256]> {
        fn bail_logged() -> &'static std::sync::atomic::AtomicBool {
            static BAIL_LOGGED: std::sync::atomic::AtomicBool =
                std::sync::atomic::AtomicBool::new(false);
            &BAIL_LOGGED
        }
        macro_rules! freeze_bail {
            ($reason:expr) => {{
                if !bail_logged().swap(true, std::sync::atomic::Ordering::Relaxed) {
                    crate::ffi::log_warn(&format!("[freeze-diag] native bail once: {} (chunk {},{})", $reason, ox, oz));
                }
                return None;
            }};
        }
        // cont-200: cached kill-switch + diag gates (were raw env reads per
        // freeze attempt call)
        static FN_KILL: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
        if *FN_KILL.get_or_init(|| std::env::var("CRUS_FREEZE_NATIVE").map_or(false, |v| v == "0")) {
            freeze_bail!("kill-switch CRUS_FREEZE_NATIVE=0");
        }
        let min_y = self.min_y();
        let max_y = self.max_y();
        static FD_DIAG: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
        let diag = *FD_DIAG.get_or_init(|| std::env::var("CRUS_FREEZE_DIAG").map_or(false, |v| v == "1"));
        let mut distinct: std::collections::HashSet<String> = std::collections::HashSet::new();
        let mut out = [0i32; 256];
        // freeze v2: ONE crossing for the live MOTION_BLOCKING heights
        // the Java side takes CHUNK coords (getChunk) — the origin is blocks
        let Some(h) = self.inner.freeze_heights(ox >> 4, oz >> 4) else {
            freeze_bail!("freeze_heights bridge miss (old jar)");
        };
        let mut heights: [Option<i32>; 256] = {
            let mut a = [None; 256];
            for i in 0..256 {
                a[i] = Some(h[i]);
            }
            a
        };
        // freeze v3 (cont-198): the chunk's own UN-APPLIED op deltas — the
        // vanilla Heightmap.update raise/rescan for every overlay write on
        // each column, on top of the live base. This is what the flush
        // WOULD produce for our ops, so the verdict is exact for our writes
        // without the flush boundary. The concurrent-lane race band is
        // unchanged (the live base reads the same races as the gate lane).
        // The rescan probes ov-first (our writes) then the snapshot (the
        // pre-deco world) — the flushed + concurrent blocks between them
        // ride the same race band as the live-region gate lane.
        if !self.no_snap && !self.no_hm {
            let mut pending: Vec<(i32, i32, i32, u8)> = Vec::new();
            // cont-228: the store's for_each walk (flat touched-list or the
            // legacy map iteration — both semantically order-free here).
            self.ov_cols.borrow().for_each(|x, z, y| {
                let Some(&st) = (self.ov.borrow().get(&(x, y, z))) else {
                    return;
                };
                let Some(f) = self.flags_by_sid(st) else {
                    return;
                };
                pending.push((x, y, z, f));
            });
            // op-production order is per-write; the raise direction is
            // order-insensitive for a single map, and rescan correctness is
            // preserved because the probe resolves ov-first.
            for (x, y, z, f) in pending {
                let idx = ((z & 15) as usize) * 16 + (x & 15) as usize;
                let Some(first) = heights[idx] else {
                    continue;
                };
                // u8 st_flags: bit0 = IS_AIR, bit1 = BLOCKS_MOTION (the same
                // word hm_update uses for the WS/OF maps). MB predicate =
                // motion | fluid; the u8 word has no fluid bit — a pure
                // fluid write (waterlogged air) rides the race band, every
                // solid/leaf/motion write is exact.
                let opaque_mb = f & 2 != 0;
                // vanilla raise: counting write at/above the top
                if opaque_mb {
                    if y >= first {
                        heights[idx] = Some(y + 1);
                    }
                } else if first - 1 == y {
                    // non-counting write landed exactly at top-1: rescan down
                    let min_y = self.inner.min_y();
                    let mut yy = y - 1;
                    let mut settled = false;
                    while yy >= min_y {
                        match self.col_flags_at(x, yy, z) {
                            Some(cf) => {
                                if cf & 3 != 0 {
                                    heights[idx] = Some(yy + 1);
                                    settled = true;
                                    break;
                                }
                                yy -= 1;
                            }
                            // unsnapshotted space: keep the base value
                            None => break,
                        }
                    }
                    let _ = settled;
                }
            }
        }
        // intra-pass write shadow: the ICE/SNOW verdicts of THIS pass must be
        // visible to later reads (vanilla setBlock is live) without touching
        // the real overlay — the emit loop applies the writes at op
        // production only after the whole pass resolved.
        let mut pending: std::collections::HashMap<(i32, i32, i32), String> =
            std::collections::HashMap::new();
        // cont-191: per-quart biome+climate memo — the 256 columns of one
        // pass span a handful of 4x4x4 zoom cells and climates are static per
        // biome; ~95% of columns bail on the biomeCap BEFORE any state read,
        // so the biome_zoomed String churn + climate HashMap probe per column
        // WERE the pass cost. Key (qx, qy, qz) — the y quart rides the key
        // (top y varies per column). None is cached too: a bail column bails
        // identically on every memo hit.
        let mut bcache: HashMap<(i32, i32, i32), Option<(String, (f32, bool, bool))>> =
            HashMap::new();
        for i in 0..256usize {
            let x = ox + ((i & 15) as i32);
            let z = oz + ((i >> 4) as i32);
            // cont-172 freeze v2: y = the LIVE MOTION_BLOCKING height from
            // ONE batched crossing (freezeHeights — the exact same values
            // the Java bridge batch reads: no stale-scan risk, no ceiling
            // heuristics, O(1) per column on the Java side).
            let Some(y) = heights[i] else {
                freeze_bail!("freeze_heights miss");
            };
            let top = BlockPos::new(x, y, z);
            let key = (x >> 2, y >> 2, z >> 2);
            let got = match bcache.get(&key) {
                Some(v) => v.clone(),
                None => {
                    let b = self.biome_zoomed(top);
                    let v = match b {
                        Some(bn) => match self.freeze_climate(&bn) {
                            Some(c) => Some((bn, c)),
                            None => None,
                        },
                        None => None,
                    };
                    bcache.insert(key, v.clone());
                    v
                }
            };
            let Some((biome, (base, frozen_mod, precip))) = got else {
                // cont-207: name the miss (biome data vs climate resolution) —
                // the bail is once-per-process, so the format! leak is once.
                let bname = self.biome_zoomed(top).map(|s| s.to_string()).unwrap_or_else(|| "<no-biome-data>".to_string());
                freeze_bail!(format!("biome/climate miss (zoom/climate) biome={}", bname));
            };
            // biomeCap skip (the Java lane): base >= 0.15 -> 32768
            if !(base < 0.15f32) {
                continue;
            }
            // warmEnoughToRain(top, sea) — the height-ADJUSTED temperature
            let warm = self.freeze_temperature(x, z, y, base, frozen_mod) >= 0.15f32;
            let below = BlockPos::new(x, y - 1, z);
            let mut verdict: u32 = 0;
            // shouldFreeze(below, false)
            if !warm
                && below.y >= min_y
                && below.y < max_y
                && self
                    .freeze_state(below, &pending)
                    .map_or(false, |(name, f)| {
                        f & flags::FLUID_WATER != 0
                            && (name == "minecraft:water" || name == "minecraft:lava")
                    })
            {
                verdict |= 1;
                // vanilla ordering: the ICE write lands BEFORE the
                // shouldSnow canSurvive read of the same below block
                pending.insert((below.x, below.y, below.z), "minecraft:ice".to_string());
            }
            // shouldSnow(top): getPrecipitationAt == SNOW && inside &&
            // light < 10 (assumed: no computed light during decoration) &&
            // (isAir || isSnow) && canSurvive
            if precip && !warm && y >= min_y && y < max_y {
                let (top_name, top_flags) = match self.freeze_state(top, &pending) {
                    Some(v) => v,
                    None => freeze_bail!("freeze_state(top) miss"),
                };
                if top_flags & flags::IS_AIR != 0 || top_name == "minecraft:snow" {
                    let (below_name, below_flags) = match self.freeze_state(below, &pending) {
                        Some(v) => v,
                        None => freeze_bail!("freeze_state(below) miss"),
                    };
                    let Some(survive) = self.freeze_can_survive_snow(below, &below_name, below_flags) else {
                        freeze_bail!("can_survive tag fetch miss");
                    };
                    if survive {
                        verdict |= 2;
                        pending.insert((top.x, top.y, top.z), "minecraft:snow".to_string());
                        // below.hasProperty(SNOWY) post-writes -> bit4 (the
                        // emit loop performs the rewrite read + op). Palette
                        // names are bare block names, so the SNOWY-property
                        // blocks are matched by name: grass_block/mycelium
                        // are the only vanilla SNOWY carriers.
                        if below_name.starts_with("minecraft:grass_block")
                            || below_name.starts_with("minecraft:mycelium")
                        {
                            verdict |= 4;
                        }
                    }
                }
            }
            out[i] = (verdict as i32) | ((y + 4096) << 3);
            if diag && base < 0.15f32 {
                let braw = self
                    .freeze_state(below, &pending)
                    .unwrap_or(("<miss>".into(), 0))
                    .0;
                let bkey = format!("{braw}|{biome}|v={verdict}");
                if distinct.insert(bkey.clone()) {
                    let (top_name, top_flags) = self
                        .freeze_state(top, &pending)
                        .unwrap_or(("<miss>".into(), 0));
                    let bflags = self
                        .freeze_state(below, &pending)
                        .unwrap_or(("<miss>".into(), 0))
                        .1;
                    let survive = self
                        .freeze_can_survive_snow(below, &bkey, bflags)
                        .map_or(false, |b| b);
                    crate::ffi::log_warn(&format!(
                        "[freeze-diag] sample ({x},{y},{z}) biome={biome} base={base} frozen={frozen_mod} precip={precip} warm={warm} top='{top_name}' tf={top_flags:x} below='{bkey}' bf={bflags:x} survive={survive} verdict={verdict}"
                    ));
                }
            }
        }
        Some(out)
    }
}

// ---------------------------------------------------------------------------
// H7: OreClassScan backend — per-section target classification.
// ---------------------------------------------------------------------------

/// cont-186 cell_verdicts switches. MEMO (default ON): the one-pass
/// memo-first section-table lookup; CRUS_CVERD_MEMO=0 restores the legacy
/// double scan (kill-switch). NOOV (default OFF): bisect lane only — skips
/// the overlay probe so its wall delta prices the overlay share; bytes
/// diverge with a non-empty overlay, never a gate lane.
static CVERD_MEMO: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
fn cverd_memo() -> bool {
    *CVERD_MEMO
        .get_or_init(|| std::env::var("CRUS_CVERD_MEMO").map(|v| v != "0").unwrap_or(true))
}
static CVERD_NOOV: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
fn cverd_noov() -> bool {
    *CVERD_NOOV.get_or_init(|| std::env::var("CRUS_CVERD_NOOV").ok().as_deref() == Some("1"))
}

/// cont-194: the uniform-section fast path gate (default ON, CRUS_CVERD_UNIF=0
/// restores the per-cell unpack verbatim for the A/B baseline).
fn cverd_unif() -> bool {
    static UNIF: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *UNIF.get_or_init(|| std::env::var("CRUS_CVERD_UNIF").ok().as_deref() != Some("0"))
}

/// cont-222: the zero-lookup repeat-memo gate (default ON, CRUS_CVERD_FAST=0
/// restores the per-cell section_of path for the A/B baseline).
fn cverd_fast() -> bool {
    static FAST: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *FAST.get_or_init(|| std::env::var("CRUS_CVERD_FAST").ok().as_deref() != Some("0"))
}

impl ChunkLevel<'_> {
    /// cont-202: the st_flags closure memo (see st_memo). Some = the exact
    /// closure answer; None = uncached fall-through (unknown state, never
    /// cached — the registry can grow mid-batch).
    #[inline]
    fn st_flags_cached(&self, name: &str) -> Option<u8> {
        if let Some(f) = self.st_memo.borrow().get(name) {
            return Some(*f);
        }
        let f = (self.st_flags)(name)?;
        self.st_memo
            .borrow_mut()
            .insert(Box::from(name), f);
        Some(f)
    }

    /// cont-191: the biome's placed-feature bitset (cache-first). None = no
    /// BIOME_FULL entry for the biome (the verdict semantics of the old
    /// `.map(...).unwrap_or(false)` chain — absent biome answers false).
    fn biome_uid_bits(&self, biome: &str) -> Option<std::sync::Arc<Vec<u64>>> {
        let ep = BIOME_EPOCH.load(std::sync::atomic::Ordering::Relaxed);
        let (len, fp) = self.uid_fp_cached();
        if let Ok(m) = BIOME_UID_SETS.read() {
            if let Some(&(e, l, f, ref bits)) = m.get(biome) {
                if e == ep && l == len && f == fp {
                    return Some(bits.clone());
                }
            }
        }
        let refs = BIOME_FULL.read().ok()?.get(biome)?.clone();
        let mut bits = vec![0u64; len.div_ceil(64)];
        for (uid, name) in self.uid_names.iter().enumerate() {
            if refs.iter().any(|p| p == name) {
                bits[uid / 64] |= 1u64 << (uid % 64);
            }
        }
        let arc = std::sync::Arc::new(bits);
        if let Ok(mut m) = BIOME_UID_SETS.write() {
            m.entry(biome.to_string())
                .or_insert((ep, len, fp, arc.clone()));
        }
        Some(arc)
    }

    /// cont-191: the pre-cont-186 biome_has_feature body (inherent, so the
    /// trait impl stays a thin instrumented wrapper). The refs scan is now an
    /// O(1) bitset test (biome_uid_bits) — same verdicts by construction
    /// (set membership == linear any()).
    fn biome_has_feature_slow(&self, pos: BlockPos, feature: u32) -> bool {
        if let Some(biome) = self.biome_zoomed(pos) {
            let native = match self.biome_uid_bits(&biome) {
                Some(bits) => {
                    let u = feature as usize;
                    bits.get(u / 64).is_some_and(|w| (w >> (u % 64)) & 1 != 0)
                }
                None => false,
            };
            let Some(placed) = self.uid_names.get(feature as usize) else {
                return false;
            };
            if *BIOMECHK_ON.get_or_init(|| {
                std::env::var("CRUS_BIOMECHK").ok().as_deref() == Some("1")
            }) {
                let java = self.inner.biome_has_feature(pos, feature);
                let native = {
                    // the diag lane keeps the exact legacy scan for the A/B
                    let bf = BIOME_FULL.read().unwrap();
                    bf.get(biome.as_str())
                        .map(|refs| refs.iter().any(|p| p == placed))
                        .unwrap_or(false)
                };
                static LOGGED: std::sync::atomic::AtomicU32 =
                    std::sync::atomic::AtomicU32::new(0);
                if java != native {
                    let n = LOGGED.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                    if n < 12 {
                        crate::ffi::log_warn(&format!(
                            "[biomechk] ({},{},{}) snap_biome={} placed={} native={} java={} bf_has_entry={}"
                            , pos.x, pos.y, pos.z, biome, placed, native, java, {
                                let bf = BIOME_FULL.read().unwrap();
                                bf.contains_key(biome.as_str())
                            }
                        ));
                    }
                }
                return java;
            }
            return native;
        }
        self.inner.biome_has_feature(pos, feature)
    }

    /// cont-191: the ore isAdjacentToAir section-proof. TRUE = every one of
    /// the 6 neighbors is PROVABLY non-air: its snapshot section is fresh AND
    /// carries the no-air palette flag, and the position is not in the
    /// overlay (an overlay cell may be a written air). Sections are resolved
    /// WITHOUT ensure() — an unsnapshotted neighbor means "cannot prove" and
    /// the caller runs the exact scan (verdict-neutral: the proof path can
    /// only fire where the exact scan's answer would be false).
    fn neighbors_air_free_impl(&self, pos: BlockPos) -> bool {
        const NEIGH: [(i32, i32, i32); 6] = [
            (0, -1, 0),
            (0, 1, 0),
            (0, 0, -1),
            (0, 0, 1),
            (-1, 0, 0),
            (1, 0, 0),
        ];
        {
            let ov = self.ov.borrow();
            if !ov.is_empty() {
                for (dx, dy, dz) in NEIGH {
                    if ov.contains_key(&(pos.x + dx, pos.y + dy, pos.z + dz)) {
                        return false;
                    }
                }
            }
        }
        let s = self.snap.borrow();
        for (dx, dy, dz) in NEIGH {
            let (px, py, pz) = (pos.x + dx, pos.y + dy, pos.z + dz);
            let Some(slot) = s.slot(px >> 4, pz >> 4, py >> 4) else {
                return false;
            };
            let Some(es) = s.secs.get(slot).and_then(|o| o.as_ref()) else {
                return false;
            };
            if es.stamp != s.epoch.load(std::sync::atomic::Ordering::Relaxed) || !es.sec.air_none() {
                return false;
            }
        }
        true
    }

    /// slot + fresh section for pos (loads lazily through ensure, epoch-aware).
    /// The Ref keeps the snap borrow alive for the caller (classify reads the
    /// section while the cell_verdicts frame runs).
    fn section_of(&self, x: i32, y: i32, z: i32) -> Option<(usize, std::cell::Ref<'_, std::sync::Arc<SnapSection>>)> {
        let sec_y = y >> 4;
        let (cx, cz) = (x >> 4, z >> 4);
        {
            let s = self.snap.borrow();
            if let Some(slot) = s.slot(cx, cz, sec_y) {
                if let Some(es) = s.secs[slot].as_ref() {
                    if es.stamp == s.epoch.load(std::sync::atomic::Ordering::Relaxed) {
                        return Some((slot, std::cell::Ref::map(s, |r| {
                            &r.secs[slot].as_ref().unwrap().sec
                        })));
                    }
                }
            }
        }
        self.ensure(x, y, z);
        let s = self.snap.borrow();
        let slot = s.slot(cx, cz, sec_y)?;
        let fresh = s
            .secs
            .get(slot)?
            .as_ref()
            .map(|es| es.stamp == s.epoch.load(std::sync::atomic::Ordering::Relaxed))
            .unwrap_or(false);
        if !fresh {
            return None;
        }
        Some((slot, std::cell::Ref::map(s, |r| &r.secs[slot].as_ref().unwrap().sec)))
    }

    /// Classify every palette entry of one section against the plan's rules.
    /// Tag answers resolve through the EXACT per-cell chain (tag_matches_name
    /// -> tag_registry_is over inner.tag_members) — bit-identical to the
    /// tag_is snapshot leg by construction. false = a prerequisite failed
    /// (exotic tag with no fetchable member set): the plan goes dead and the
    /// per-cell exact path takes over (pre-H7 semantics).
    fn classify_section(
        &self,
        plan: &mut crate::features_deco::OrePlan,
        slot: usize,
        epoch: u64,
        sec: &SnapSection,
    ) -> bool {
        use crate::features_deco::{VD_FALSE, VD_MIXED, VD_TRUE};
        let nrules = plan.rules.len();
        let pal_len = sec.pal.len();
        let sec_lo = sec.sec_y * 16;
        let sec_hi = sec_lo + 15;
        let tag_ans = |tag: &str, name: &str| -> Option<bool> {
            match tag_matches_name(tag, name) {
                Some(b) => Some(b),
                None => tag_registry_is(tag, name, |t| self.inner.tag_members(t)),
            }
        };
        let mut table = vec![VD_MIXED; pal_len * nrules];
        for (ri, cls) in plan.rules.iter().enumerate() {
            for v in 0..pal_len {
                let Some(&(ni, _)) = sec.pal.get(v) else { continue };
                let Some(name) = sec.names.get(ni as usize).map(|s| s.as_ref()) else {
                    continue; // stays Mixed -> exact path for cells on it
                };
                let tri = match crate::features_deco::eval_rcls(
                    cls,
                    name,
                    sec_lo,
                    sec_hi,
                    &tag_ans,
                ) {
                    Some(t) => t,
                    None => return false, // tag member fetch failed — plan dead
                };
                table[v * nrules + ri] = match tri {
                    crate::features_deco::Tri::F => VD_FALSE,
                    crate::features_deco::Tri::T => VD_TRUE,
                    crate::features_deco::Tri::M => VD_MIXED,
                };
            }
        }
        plan.secs.push(crate::features_deco::SecCls { slot, epoch, table });
        true
    }
}

impl crate::features_deco::OreClassScan for ChunkLevel<'_> {
    fn cell_verdicts(
        &self,
        plan: &mut crate::features_deco::OrePlan,
        pos: BlockPos,
        out: &mut [u8],
    ) -> bool {
        use crate::features_deco::VD_MIXED;
        if plan.dead || plan.rules.is_empty() || out.len() != plan.rules.len() {
            return false;
        }
        // overlay first: overlay cells answer through the live-name chain
        // (tag_is/state_is overlay branches), which the snapshot palette
        // classification cannot see — exact path for the whole cell.
        //
        // cont-186 bisect lane: CRUS_CVERD_NOOV=1 skips the probe entirely —
        // the wall delta IS the overlay share; bytes diverge when the overlay
        // is non-empty (bisect lane only, never a gate lane).
        if !cverd_noov() {
            {
                let ov = self.ov.borrow();
                if !ov.is_empty() && ov.contains_key(&(pos.x, pos.y, pos.z)) {
                    return false;
                }
            }
        }
        let idx =
            ((pos.y & 15) as usize) << 8 | ((pos.z & 15) as usize) << 4 | (pos.x & 15) as usize;
        // cont-222 zero-lookup repeat memo: same (cx,cz,secY) + epoch unchanged
        // => the same section object (content immutable post-parse; every
        // reload bumps the region epoch, and the memo entry is re-checked
        // against (slot, epoch) so a retain() shift can never alias) => the
        // verdict table built at (slot, epoch) stays valid. The cell then
        // costs ONE epoch load + key compare + the unpack — no slot lookup,
        // no snap-region re-borrow for the section body. Kill-switch
        // CRUS_CVERD_FAST=0 restores the section_of path per cell.
        //
        // cont-226: up to cverd_fast_slots() MRU-ordered slots (see OrePlan::
        // fast doc) — the single slot thrashed at vein-box section boundaries
        // (a big vein box spans several cx/cz x secY keys); every entry is
        // validated with the same cont-222 contract, so an extra slot can
        // never serve a stale verdict.
        let epoch_now = self.snap.borrow().epoch.load(std::sync::atomic::Ordering::Relaxed);
        if cverd_fast() && !plan.fast.is_empty() {
            let cxq = pos.x >> 4;
            let czq = pos.z >> 4;
            let syq = pos.y >> 4;
            let hit = plan.fast.iter().position(|fm| {
                fm.epoch == epoch_now
                    && fm.cx == cxq
                    && fm.cz == czq
                    && fm.sec_y == syq
                    && plan
                        .secs
                        .get(fm.entry_i)
                        .is_some_and(|e| e.slot == fm.slot && e.epoch == fm.epoch)
            });
            if let Some(i) = hit {
                if crate::features_place::ore_prof::diag_on() {
                    crate::features_place::ore_prof::CVERD_FAST_HIT.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                }
                if i != 0 {
                    plan.fast.swap(0, i); // cont-226: MRU promote
                }
                let fm = &plan.fast[0];
                let v = if fm.sec.pal.len() == 1 && cverd_unif() {
                    0usize
                } else {
                    let Some(v0) = unpack(&fm.sec.bits, &fm.sec.raw, idx) else {
                        return false;
                    };
                    let v0 = v0 as usize;
                    if v0 >= fm.sec.pal.len() {
                        return false; // corrupt storage — exact path
                    }
                    v0
                };
                let entry = &plan.secs[fm.entry_i];
                let nr = out.len();
                for (ri, o) in out.iter_mut().enumerate() {
                    *o = entry.table[v * nr + ri];
                }
                if out.contains(&VD_MIXED) {
                    return false; // boundary section — whole cell takes the exact path
                }
                return true;
            }
        }
        let Some((slot, sec)) = self.section_of(pos.x, pos.y, pos.z) else {
            if crate::features_place::ore_prof::diag_on() {
                crate::features_place::ore_prof::CVERD_FAST_MISS.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
            }
            return false;
        };
        // cont-194 uniform-section fast path: a single-entry palette makes the
        // decoded value 0 for EVERY cell — skip the per-cell bitfield unpack
        // (and the corrupt-storage bail, unreachable for len==1: 0 < 1).
        // pal.len()==0 keeps the exact path (empty table would panic below).
        // CRUS_CVERD_UNIF=0 restores the per-cell unpack verbatim.
        let v = if sec.pal.len() == 1 && cverd_unif() {
            0usize
        } else {
            let Some(v0) = unpack(&sec.bits, &sec.raw, idx) else {
                return false;
            };
            let v = v0 as usize;
            if v >= sec.pal.len() {
                return false; // corrupt storage — exact path (matches block()'s bail)
            }
            v
        };
        // cont-214c: the section identity = the region epoch at load — the
        // section_of freshness check guarantees it equals the current epoch.
        // (section_of may have ensure()d a load and bumped the epoch — this
        // read is the canonical one for the memo below.)
        let epoch = self.snap.borrow().epoch.load(std::sync::atomic::Ordering::Relaxed);
        if crate::features_place::ore_prof::diag_on() {
            crate::features_place::ore_prof::CVERD_FAST_MISS.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        }
        // cont-186: memo-first one-pass lookup (kill-switch CRUS_CVERD_MEMO=0
        // restores the legacy double scan). The memo is self-validating — the
        // pointed entry is re-checked because retain() below can shift
        // indices — and any (slot, epoch) mismatch falls back to the scan.
        let entry_i = if cverd_memo() {
            if let Some((ms, me, mi)) = plan.memo {
                if ms == slot
                    && me == epoch
                    && plan
                        .secs
                        .get(mi)
                        .is_some_and(|e| e.slot == slot && e.epoch == epoch)
                {
                    Some(mi)
                } else {
                    None
                }
            } else {
                None
            }
            .or_else(|| plan.secs.iter().position(|e| e.slot == slot && e.epoch == epoch))
        } else {
            plan.secs.iter().position(|e| e.slot == slot && e.epoch == epoch)
        };
        let entry_i = match entry_i {
            Some(i) => i,
            None => {
                plan.secs.retain(|e| e.slot != slot);
                // cont-186: the once-per-(plan,section) build wall goes to
                // S_CVERDB (diag-gated) — S_CVERD lumped it with the per-cell
                // reads, hiding whether the level-level table cache matters.
                let t = std::time::Instant::now();
                let built = self.classify_section(plan, slot, epoch, &**sec);
                crate::features_place::ore_prof::add_time(
                    crate::features_place::ore_prof::S_CVERDB,
                    t.elapsed().as_nanos() as u64,
                );
                if !built {
                    plan.dead = true;
                    return false;
                }
                plan.secs.len() - 1
            }
        };
        plan.memo = Some((slot, epoch, entry_i));
        // cont-222: arm the zero-lookup repeat memo for the next cells of
        // this (cx,cz,secY) run. cont-226: MRU front insert, capped at
        // cverd_fast_slots() (1 with CRUS_CVERD_FAST3=0 — cont-222 behavior).
        if cverd_fast() {
            plan.fast.insert(
                0,
                crate::features_deco::FastSec {
                    cx: pos.x >> 4,
                    cz: pos.z >> 4,
                    sec_y: pos.y >> 4,
                    slot,
                    epoch,
                    entry_i,
                    sec: sec.clone(),
                },
            );
            plan.fast.truncate(crate::features_deco::cverd_fast_slots());
        }
        let Some(entry) = plan.secs.get(entry_i) else {
            return false;
        };
        let nr = out.len();
        for (ri, o) in out.iter_mut().enumerate() {
            *o = entry.table[v * nr + ri];
        }
        if out.contains(&VD_MIXED) {
            return false; // boundary section — whole cell takes the exact path
        }
        true
    }
}

/// Snapshot-level tests: parse + decode round-trip.
#[cfg(test)]
mod tests {
    use super::*;

    fn build_payload() -> Vec<u8> {
        // one section: secY=5, bits=4, 2 palette entries, 4096 blocks packed
        let mut buf = Vec::new();
        buf.extend_from_slice(&5i32.to_le_bytes());
        buf.extend_from_slice(&4i32.to_le_bytes());
        buf.extend_from_slice(&2i32.to_le_bytes());
        buf.extend_from_slice(&0u16.to_le_bytes());
        buf.extend_from_slice(&(flags::SOLID | flags::STURDY_UP).to_le_bytes());
        buf.extend_from_slice(&1u16.to_le_bytes());
        buf.extend_from_slice(&flags::IS_AIR.to_le_bytes());
        let vpl = 64 / 4;
        let raw_len = 4096 / vpl;
        buf.extend_from_slice(&(raw_len as i32).to_le_bytes());
        for i in 0..raw_len {
            let mut l = 0u64;
            for k in 0..vpl {
                let v = if (i * vpl + k) % 7 == 0 { 1 } else { 0 };
                l |= (v as u64) << (k * 4);
            }
            buf.extend_from_slice(&l.to_le_bytes());
        }
        // biomes: bits=0 (single value), 1 palette entry
        buf.extend_from_slice(&0i32.to_le_bytes());
        buf.extend_from_slice(&1i32.to_le_bytes());
        buf.extend_from_slice(&0u16.to_le_bytes());
        buf.extend_from_slice(&0i32.to_le_bytes()); // raw len 0
        // block names
        buf.extend_from_slice(&2i32.to_le_bytes());
        for s in ["minecraft:stone", "minecraft:air"] {
            buf.extend_from_slice(&(s.len() as u16).to_le_bytes());
            buf.extend_from_slice(s.as_bytes());
        }
        // biome names
        buf.extend_from_slice(&1i32.to_le_bytes());
        let s = "minecraft:plains";
        buf.extend_from_slice(&(s.len() as u16).to_le_bytes());
        buf.extend_from_slice(s.as_bytes());
        buf
    }

    #[test]
    fn parse_and_decode() {
        let payload = build_payload();
        let sec = parse_section(&payload).expect("parse");
        assert_eq!(sec.sec_y, 5);
        assert_eq!(sec.pal.len(), 2);
        let mut reg = SnapRegion::new(0, 0, 0, 24);
        reg.secs[(1 * 3 + 1) * 24 + 5] = Some(SecSlot { stamp: 0, sec: std::sync::Arc::new(sec) });
        // air at multiples of 7 (v=1 -> palette entry 1 = air)
        let (n, f) = reg.block(1, 5 * 16 + 0, 0).unwrap();
        assert_eq!(n, "minecraft:stone");
        assert_eq!(f & flags::SOLID, flags::SOLID);
        let (n, f) = reg.block(0, 5 * 16 + 0, 0).unwrap();
        assert_eq!(n, "minecraft:air");
        assert_eq!(f & flags::IS_AIR, flags::IS_AIR);
        let (n, f) = reg.block(15, 5 * 16 + 15, 15).unwrap();
        assert_eq!(n, "minecraft:air");
        assert!(f & flags::IS_AIR != 0);
        // biome from a zero-bit container
        assert_eq!(reg.biome(3, 90, 4), Some("minecraft:plains"));
        // out of region
        assert!(reg.block(16, 80, 0).is_none());
    }

    /// cont-176: the trailing per-state full palette parses, indexes by the
    /// same cell unpack the flags/name lanes use, and a v1 payload (no tail)
    /// degrades to None (the JNI upcall fallback — legacy semantics).
    #[test]
    fn parse_section_full_palette() {
        // v1 payload: full empty
        let sec = parse_section(&build_payload()).expect("parse v1");
        assert!(sec.full.is_empty());
        let mut reg = SnapRegion::new(0, 0, 0, 24);
        reg.secs[(1 * 3 + 1) * 24 + 5] = Some(SecSlot { stamp: 0, sec: std::sync::Arc::new(sec) });
        assert!(reg.state_full_ref(0, 5 * 16, 0).is_none());

        // v2 payload = v1 + [i32 cnt][u16 len + utf8] per palette entry
        let mut p2 = build_payload();
        let fulls = [
            "minecraft:stone",
            "minecraft:oak_leaves[distance=7,persistent=true]",
        ];
        p2.extend_from_slice(&(fulls.len() as i32).to_le_bytes());
        for s in fulls {
            p2.extend_from_slice(&(s.len() as u16).to_le_bytes());
            p2.extend_from_slice(s.as_bytes());
        }
        let sec = parse_section(&p2).expect("parse v2");
        assert_eq!(sec.full.len(), 2);
        assert_eq!(sec.full[0].as_ref(), "minecraft:stone");
        let mut reg = SnapRegion::new(0, 0, 0, 24);
        reg.secs[(1 * 3 + 1) * 24 + 5] = Some(SecSlot { stamp: 0, sec: std::sync::Arc::new(sec) });
        // cell v=1 iff idx%7==0: (0,80,0)→idx 0→v=1→air-full; (1,80,0)→idx 1→v=0→stone
        assert_eq!(reg.state_full_ref(0, 5 * 16, 0).unwrap(), "minecraft:oak_leaves[distance=7,persistent=true]");
        assert_eq!(reg.state_full_ref(1, 5 * 16, 0).unwrap(), "minecraft:stone");
        // idx = y<<8|z<<4|x; v=1 iff idx%7==0 → (x=4,y_local=1,z=3): 308%7==0
        assert_eq!(reg.state_full_ref(4, 5 * 16 + 1, 3).unwrap(), "minecraft:oak_leaves[distance=7,persistent=true]");
        // bare name lanes via the per-state palette slot
        assert_eq!(reg.state_name_ref(0, 5 * 16, 0).unwrap(), "minecraft:air");
        assert_eq!(reg.state_name_ref(1, 5 * 16, 0).unwrap(), "minecraft:stone");
        // out of region
        assert!(reg.state_full_ref(16, 80, 0).is_none());
        assert!(reg.state_name_ref(16, 80, 0).is_none());
    }

    /// malformed / mismatched tail degrades to the legacy lane (full empty,
    /// parse still Ok) — a poisoned tail never breaks the section.
    #[test]
    fn parse_section_full_tail_tolerant() {
        // count mismatch (pal.len() == 2)
        let mut p = build_payload();
        p.extend_from_slice(&3i32.to_le_bytes());
        let sec = parse_section(&p).expect("parse");
        assert!(sec.full.is_empty());

        // entry length beyond the data
        let mut p = build_payload();
        p.extend_from_slice(&2i32.to_le_bytes());
        p.extend_from_slice(&400u16.to_le_bytes());
        let sec = parse_section(&p).expect("parse");
        assert!(sec.full.is_empty());

        // truncated count header
        let mut p = build_payload();
        p.extend_from_slice(&[0x02, 0x00]);
        let sec = parse_section(&p).expect("parse");
        assert!(sec.full.is_empty());

        // zero count (explicit absent marker)
        let mut p = build_payload();
        p.extend_from_slice(&0i32.to_le_bytes());
        let sec = parse_section(&p).expect("parse");
        assert!(sec.full.is_empty());
    }

    /// tag_registry_is: fetch-once (the bridge is hit exactly once per tag),
    /// membership answers match the fetched set, failed fetches stay
    /// uncached (None every time) and the minecraft: prefix is stripped on
    /// both sides.
    #[test]
    fn tag_registry_fetch_once_and_membership() {
        use std::sync::atomic::{AtomicU32, Ordering};
        static CALLS: AtomicU32 = AtomicU32::new(0);
        let fetch = |_tag: &str| -> Option<Vec<String>> {
            CALLS.fetch_add(1, Ordering::SeqCst);
            Some(vec![
                "minecraft:stone".to_string(),
                "minecraft:deepslate".to_string(),
                "minecraft:granite".to_string(),
            ])
        };
        let uniq = format!("test:tag_{}", std::process::id());
        assert_eq!(tag_registry_is(&uniq, "minecraft:stone", fetch), Some(true));
        assert_eq!(
            tag_registry_is(&uniq, "minecraft:tuff", |t: &str| {
                let _ = t;
                unreachable!("cached tags must not re-fetch");
            }),
            Some(false)
        );
        assert_eq!(CALLS.load(Ordering::SeqCst), 1);
        // failed fetch: None, nothing cached — next call re-fetches
        let uniq2 = format!("test:fail_{}", std::process::id());
        assert_eq!(tag_registry_is(&uniq2, "minecraft:stone", |_| None), None);
        assert_eq!(
            tag_registry_is(&uniq2, "minecraft:stone", |_| Some(vec![])),
            Some(false)
        );
    }
}
