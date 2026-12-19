//! df263.rs — Minecraft 26.3 density-function engine (cont-48).
//! Volume (buffer algebra) + point paths, bit-exact vs Paper 26.3 b218.
//! Semantics frozen from reference/dec263 (see reference/port263_design.md).

use std::collections::HashMap;
use std::sync::Arc;

use crate::n263::{
    self, gradient_dot_f32, gradient_dot_xz_f32, gradient_y, lerp3_f32, mth_floor, smoothstep,
    wrap, BlendedNoise263, Noise263, NormalNoise263, NormalNoiseParameters,
};
use crate::rng::XoroshiroPositionalRandomFactory;

// ---------------------------------------------------------------- volume model

#[derive(Clone, Debug, PartialEq)]
pub struct DensityVolume {
    pub size_x: i32,
    pub size_y: i32,
    pub size_z: i32,
    pub min_x: i32,
    pub min_y: i32,
    pub min_z: i32,
    pub step_x: i32,
    pub step_y: i32,
    pub step_z: i32,
}

impl DensityVolume {
    pub fn block_step(size: (i32, i32, i32), min: (i32, i32, i32)) -> Self {
        DensityVolume {
            size_x: size.0,
            size_y: size.1,
            size_z: size.2,
            min_x: min.0,
            min_y: min.1,
            min_z: min.2,
            step_x: 1,
            step_y: 1,
            step_z: 1,
        }
    }

    #[inline]
    pub fn index_unchecked(&self, x: i32, y: i32, z: i32) -> usize {
        (y + (x + z * self.size_x) * self.size_y) as usize
    }

    #[inline]
    pub fn block_x(&self, x: i32) -> i32 {
        self.min_x + x * self.step_x
    }

    #[inline]
    pub fn block_y(&self, y: i32) -> i32 {
        self.min_y + y * self.step_y
    }

    #[inline]
    pub fn block_z(&self, z: i32) -> i32 {
        self.min_z + z * self.step_z
    }

    #[inline]
    pub fn max_block_x(&self) -> i32 {
        self.min_x + self.size_x * self.step_x - 1
    }

    #[inline]
    pub fn max_block_y(&self) -> i32 {
        self.min_y + self.size_y * self.step_y - 1
    }

    #[inline]
    pub fn max_block_z(&self) -> i32 {
        self.min_z + self.size_z * self.step_z - 1
    }

    #[inline]
    pub fn size(&self) -> usize {
        (self.size_x * self.size_y * self.size_z) as usize
    }

    /// DensityVolume.indexOfBlock (26.3): -1 when outside / off-lattice.
    pub fn index_of_block(&self, bx: i32, by: i32, bz: i32) -> i64 {
        let rx = bx - self.min_x;
        let ry = by - self.min_y;
        let rz = bz - self.min_z;
        if self.step_x == 1 && self.step_y == 1 && self.step_z == 1 {
            if rx >= 0 && ry >= 0 && rz >= 0 && rx < self.size_x && ry < self.size_y && rz < self.size_z {
                return self.index_unchecked(rx, ry, rz) as i64;
            }
        } else if rx >= 0
            && ry >= 0
            && rz >= 0
            && rx < self.size_x * self.step_x
            && ry < self.size_y * self.step_y
            && rz < self.size_z * self.step_z
            && rx % self.step_x == 0
            && ry % self.step_y == 0
            && rz % self.step_z == 0
        {
            return self.index_unchecked(rx / self.step_x, ry / self.step_y, rz / self.step_z) as i64;
        }
        -1
    }
}

// ---------------------------------------------------------------- context

/// Buffer scratch pool (arena semantics; explicit acquire/release).
#[derive(Default)]
pub struct Scratch263 {
    pool: Vec<Vec<f32>>,
}

impl Scratch263 {
    pub fn acquire(&mut self, size: usize) -> Vec<f32> {
        match self.pool.pop() {
            Some(mut v) if v.capacity() >= size => {
                // Stale values are FINE: every sample_volume branch fully
                // assigns out[0..size] before any read (Constant fill, Noise
                // leaves, Binary/Const/Unary/Clamp/Lerp/Range per-index
                // walks, cache copy_from_slice, interpolated fill_cell, slice
                // broadcast, ShiftB explicit fill). resize only zero-fills
                // the GROWTH tail; truncation is free — steady-state pooled
                // acquires do no memset at all. (The A/B tests, oracle
                // goldens and the E2E A/B gates guard this invariant.)
                v.resize(size, 0.0);
                v
            }
            _ => vec![0.0f32; size],
        }
    }

    pub fn release(&mut self, v: Vec<f32>) {
        if self.pool.len() < 32 {
            self.pool.push(v);
        }
    }
}

struct CacheCell263 {
    volume: Option<DensityVolume>,
    buffer: Option<Vec<f32>>,
    value_key: Option<(i32, i32, i32)>,
    value: f32,
}

impl CacheCell263 {
    fn new() -> Self {
        CacheCell263 {
            volume: None,
            buffer: None,
            value_key: None,
            value: f32::NAN,
        }
    }
}

/// SamplerContext 26.3: scratch arena + optional cache cells (caches disabled in
/// EMPTY_UNCACHED -> pass-through, mirroring Java null cacheCells).
/// `beard` carries the per-chunk Beardifier (Beardifier.CONTEXT_KEY user field;
/// EMPTY == the oracle's constant(0.0) fallback — identical values).
pub struct SamplerCtx263 {
    pub scratch: Scratch263,
    caches: Option<Vec<CacheCell263>>,
    pub beard: crate::beard263::Beardifier263,
    /// Vanilla-`addToVolume` volume semantics (the reassociated gradient dot
    /// `dotXz(g,rx,rz) + gradY(g)*ry` instead of the scalar get() chain).
    /// The live 26.3 biome pipeline fills its climate buffers through
    /// PerlinNoise.addToVolume, so the biome quart grid must reproduce THAT
    /// arithmetic bit-exactly (near-tie biomes flip on 1-ULP differences;
    /// CI 41105141065: 6/144 chunks jungle<->lush_caves). Terrain fills keep
    /// the default false = scalar-get semantics (their parity gates pass).
    pub vv: bool,
    /// Cross-fill corner-cache stamp (cont-89): 0 = never engage; otherwise
    /// must equal CORNER_LIVE at sample time. Fill paths set it per fill —
    /// the cached thread-local ctx may carry a stale stamp from a previous
    /// fill, which then simply bypasses the cache.
    pub cc_gen: u64,
    /// cont-196: per-ctx FlatCache point-path memo keyed (node ptr, cx, cz).
    /// The aquifer surface scan's probe columns hit the same cell corner for
    /// every probe point (49x per column) and the FindTopSurface point path
    /// re-walks the flat subtree per call ("pure-function cheap" is false for
    /// Tectonic-scale subtrees — the pack prelim-surface tree carries several
    /// FlatCache nodes over 100+ node chains). Pure function of (node,
    /// corner) — the memo returns identical bits. Lives per ctx (per fill /
    /// strip), bounded by the fill's own column demand.
    pub flat_memo: std::collections::HashMap<(u64, i32, i32), f32>,
    /// cont-202: per-fill adaptive bail counter for the FULL-GRID corner
    /// assist (site A, the interpolated-cell path). The cont-202 counters
    /// showed the assist pass is miss-dominated over the honest window
    /// (hits 1.7M vs misses 10.5M): a >85%-miss volume still pays a full
    /// probe pass (hash + 3 atomic loads per corner) before bailing, and
    /// one fill evaluates many such volumes in a row. After
    /// CC_GRID_BAIL_LIMIT consecutive bails the rest of THIS fill skips the
    /// grid assist entirely (plain sample + warm inserts, identical values
    /// — the assist is a pure memo read); the thin-column assist (site B)
    /// is untouched, it is the designed warm-then-hit workload. Reset per
    /// fill at every ctx.cc_gen stamp site.
    /// cont-202: RESERVED for the adaptive grid-assist latch — the latch
    /// itself was REVERTED by AB (workers CPU +0.32 CPU-s; the assist's
    /// success rate is not uniform per fill). Kept as a field so a future
    /// per-node-id (not per-fill) policy can ride the same reset sites
    /// without touching the stamp-site contract again. Always 0.
    #[allow(dead_code)]
    pub cc_grid_bails: u32,
}

impl SamplerCtx263 {
    pub fn uncached() -> Self {
        SamplerCtx263 {
            scratch: Scratch263::default(),
            caches: None,
            beard: crate::beard263::Beardifier263::empty(),
            vv: false,
            cc_gen: 0,
            flat_memo: std::collections::HashMap::new(),
            cc_grid_bails: 0,
        }
    }

    pub fn cached() -> Self {
        SamplerCtx263 {
            scratch: Scratch263::default(),
            caches: Some(Vec::new()),
            beard: crate::beard263::Beardifier263::empty(),
            vv: false,
            cc_gen: 0,
            flat_memo: std::collections::HashMap::new(),
            cc_grid_bails: 0,
        }
    }

    fn cell(&mut self, id: u32) -> Option<&mut CacheCell263> {
        let caches = self.caches.as_mut()?;
        if id as usize >= caches.len() {
            // Mth.roundToward(cacheId + 1, 16) = positiveCeilDiv * 16.
            let new_size = ((id as usize + 1) / 16 + usize::from((id as usize + 1) % 16 != 0)) * 16;
            caches.resize_with(new_size, CacheCell263::new);
        }
        Some(&mut caches[id as usize])
    }

    /// CachingDensitySampler.sampleVolume (26.3).
    fn sample_volume_cached(&mut self, id: u32, input: &DfSam263, out: &mut Vec<f32>, vol: &DensityVolume) {
        if self.caches.is_none() {
            return input.sample_volume(self, out, vol);
        }
        let need_recompute = {
            let cell = self.cell(id).unwrap();
            match (&cell.buffer, &cell.volume) {
                (Some(_), Some(v)) => v != vol,
                _ => true,
            }
        };
        if need_recompute {
            let mut buf = self.scratch.acquire(vol.size());
            input.sample_volume(self, &mut buf, vol);
            let cell = self.cell(id).unwrap();
            cell.volume = Some(vol.clone());
            cell.buffer = Some(buf);
        }
        // Copy straight out of the cached cell buffer — the old path cloned
        // the whole volume buffer (393KB at full height) just to copy it into
        // `out` immediately after; every cache read paid an extra alloc+memcpy.
        let len = out.len();
        let cell = self.cell(id).unwrap();
        let buffer = cell.buffer.as_ref().unwrap();
        out.copy_from_slice(&buffer[..len]);
    }

    /// Warm the cache cell `id` if cold (no output copy) — exactly the
    /// recompute branch of sample_volume_cached. The fused ore sweep uses
    /// this to materialize the shared toggle/mask volume buffers once, then
    /// reads them via cache_volume_buffer without the per-walk 393KB copies.
    pub fn warm_volume_cache(&mut self, id: u32, input: &DfSam263, vol: &DensityVolume) {
        if self.caches.is_none() {
            return;
        }
        let need_recompute = {
            let cell = self.cell(id).unwrap();
            match (&cell.buffer, &cell.volume) {
                (Some(_), Some(v)) => v != vol,
                _ => true,
            }
        };
        if need_recompute {
            let mut buf = self.scratch.acquire(vol.size());
            input.sample_volume(self, &mut buf, vol);
            let cell = self.cell(id).unwrap();
            cell.volume = Some(vol.clone());
            cell.buffer = Some(buf);
        }
    }

    /// Read-only view of a warm cache cell's volume buffer (None when caches
    /// are disabled / the cell is cold).
    pub fn cache_volume_buffer(&self, id: u32) -> Option<&[f32]> {
        let caches = self.caches.as_ref()?;
        let cell = caches.get(id as usize)?;
        cell.buffer.as_deref()
    }

    /// CachingDensitySampler.sampleValue (26.3): volume buffer hit -> point memo -> compute.
    fn sample_value_cached(&mut self, id: u32, input: &DfSam263, x: i32, y: i32, z: i32) -> f32 {
        if self.caches.is_none() {
            return input.sample_value(self, x, y, z);
        }
        let memo_hit = {
            let cell = self.cell(id).unwrap();
            match cell.value_key {
                Some((kx, ky, kz)) if (kx, ky, kz) == (x, y, z) && !cell.value.is_nan() => Some(cell.value),
                _ => None,
            }
        };
        if let Some(v) = memo_hit {
            return v;
        }
        let buf_hit = {
            let cell = self.cell(id).unwrap();
            match (&cell.buffer, &cell.volume) {
                (Some(buffer), Some(volume)) => {
                    let index = volume.index_of_block(x, y, z);
                    if index != -1 {
                        Some(buffer[index as usize])
                    } else {
                        None
                    }
                }
                _ => None,
            }
        };
        if let Some(v) = buf_hit {
            return v;
        }
        let value = input.sample_value(self, x, y, z);
        let cell = self.cell(id).unwrap();
        cell.value_key = Some((x, y, z));
        cell.value = value;
        value
    }
}

// ---------------------------------------------------------------- helpers

#[inline]
fn mth_lerp(alpha: f32, p0: f32, p1: f32) -> f32 {
    p0 + alpha * (p1 - p0)
}

#[inline]
fn mth_clamp(value: f32, min: f32, max: f32) -> f32 {
    if value < min {
        min
    } else if value > max {
        max
    } else {
        value
    }
}

#[inline]
fn mth_floor_f32(v: f32) -> i32 {
    (v as f64).floor() as i32
}

fn floor_div(a: i32, b: i32) -> i32 {
    (a as f64 / b as f64).floor() as i32
}

#[inline]
fn floor_mod(a: i32, b: i32) -> i32 {
    a - b * floor_div(a, b)
}

// ---------------------------------------------------------------- compiled samplers

pub type SamRef = Arc<DfSam263>;

// ---- volume-sample profiling (fill263bench: prof report) ----------------
pub static PROF_ON_263: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);
/// Stage-only gate (cont-194): CRUS_FILL263_STAGE=1 arms the per-fill stage
/// timers (terrain/park/hood/surface + terr_setup/sample/walk/prefill) WITHOUT
/// the per-node prof-kind instrumentation. The per-node timers cost ~30ns per
/// node visit and inflate the wrapped stage walls 20-30x (cont-190 lesson) —
/// this gate gives the honest per-stage split at 4-6 Instant::now() per fill.
pub static PROF_STAGE_ONLY: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);

/// True when the stage timers must accumulate (per-node prof OR stage-only).
#[inline]
pub fn prof_stage_on() -> bool {
    PROF_ON_263.load(std::sync::atomic::Ordering::Relaxed)
        || PROF_STAGE_ONLY.load(std::sync::atomic::Ordering::Relaxed)
}

/// Fill-call counter for the in-server prof snapshot (per-fill means).
pub static PROF_FILLS_263: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);

/// Reset every 26.3 prof counter (JNI: crusgenstats reset). Re-arms the
/// gate from the env so a window reset keeps the env-driven mode on.
pub fn prof263_reset() {
    let on = std::env::var("CRUS_FILL263_PROF").ok().as_deref() == Some("1");
    PROF_ON_263.store(on, std::sync::atomic::Ordering::Relaxed);
    PROF_STAGE_ONLY.store(
        std::env::var("CRUS_FILL263_STAGE").ok().as_deref() == Some("1"),
        std::sync::atomic::Ordering::Relaxed,
    );
    PROF_FILLS_263.store(0, std::sync::atomic::Ordering::Relaxed);
    for k in PROF_KINDS.iter() {
        k.store(0, std::sync::atomic::Ordering::Relaxed);
    }
    PROF_INTERP_CELL.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_INTERP_FILL.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_NF_NOISE2D_NS.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_NF_NOISE2D_CALLS.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_NF_NOISE3D_NS.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_NF_NOISE3D_CALLS.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_NF_NOISE3D_FB.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_NF_SHIFT_NS.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_NF_SHIFT_CALLS.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_NF_SHIFTB_NS.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_NF_SHIFTB_CALLS.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_NF_BLEND_NS.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_NF_BLEND_CALLS.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_NF_PERLIN_NS.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_NF_PERLIN_PTS.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_NF_PERLIN_LAYERS.store(0, std::sync::atomic::Ordering::Relaxed);
    for b in PROF_PERLIN_BKT_NS.iter() {
        b.store(0, std::sync::atomic::Ordering::Relaxed);
    }
    for b in PROF_PERLIN_BKT_CALLS.iter() {
        b.store(0, std::sync::atomic::Ordering::Relaxed);
    }
    for b in PROF_PERLIN_BKT_PTS.iter() {
        b.store(0, std::sync::atomic::Ordering::Relaxed);
    }
    PROF_STAGE_TERRAIN.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_STAGE_SURFACE.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_STAGE_HOOD.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_STAGE_HOOD_COMPUTE.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_STAGE_HOOD_COMPUTED.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_BIO_SERVED_N.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_BIO_SERVED_NS.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_BIO_LIVE_N.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_BIO_LIVE_NS.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_STAGE_PARK.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_STAGE_SURF_AUX.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_STAGE_SURF_WALK.store(0, std::sync::atomic::Ordering::Relaxed);
    for c in PROF_SURF_CALLS.iter() {
        c.store(0, std::sync::atomic::Ordering::Relaxed);
    }
    PROF_STAGE_TERRAIN_SETUP.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_STAGE_TERRAIN_SAMPLE.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_STAGE_TERRAIN_WALK.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_STAGE_TERRAIN_PREFILL.store(0, std::sync::atomic::Ordering::Relaxed);
    // cont-195 fill concurrency counters
    crate::fill263::PROF_ACTIVE_MAX.store(0, std::sync::atomic::Ordering::Relaxed);
    crate::fill263::PROF_ACTIVE_SUM.store(0, std::sync::atomic::Ordering::Relaxed);
    crate::fill263::PROF_ACTIVE_N.store(0, std::sync::atomic::Ordering::Relaxed);
    // cont-194 walk-split counters
    use crate::aquifer263::*;
    PROF_WALK_BARRIER_NS.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_WALK_BARRIER_CALLS.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_WALK_FULL.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_WALK_EARLY.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_WALK_STONE.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_WALK_SKIP.store(0, std::sync::atomic::Ordering::Relaxed);
    PROF_WALK_LAVA.store(0, std::sync::atomic::Ordering::Relaxed);
    crate::aquifer263::PROF_WALK_UNIMEMO_HIT.store(0, std::sync::atomic::Ordering::Relaxed);
}

/// Per-fill mean snapshot in the fill263bench format (ms/chunk).
pub fn prof263_snapshot() -> String {
    let n = PROF_FILLS_263.load(std::sync::atomic::Ordering::Relaxed) as f64;
    let n = if n < 1.0 { 1.0 } else { n };
    let ms = |v: &std::sync::atomic::AtomicU64| {
        v.load(std::sync::atomic::Ordering::Relaxed) as f64 / 1e6 / n
    };
    // cont-214: total-ms helper for the fillBiomes grid-serve counters (the
    // values are window totals in ns, not per-fill means).
    let ns_ms = |v: &std::sync::atomic::AtomicU64| {
        v.load(std::sync::atomic::Ordering::Relaxed) as f64 / 1e6
    };
    let mut s = format!("fills={} ", PROF_FILLS_263.load(std::sync::atomic::Ordering::Relaxed));
    for (i, name) in PROF_KIND_NAMES.iter().enumerate() {
        let v = ms(&PROF_KINDS[i]);
        if v > 0.001 {
            s.push_str(&format!("{name}={v:.3}ms "));
        }
    }
    s.push_str(&format!(
        "interp_cell={:.3}ms interp_fill={:.3}ms",
        ms(&PROF_INTERP_CELL),
        ms(&PROF_INTERP_FILL)
    ));
    // Stage split (server fill path only — ffi.rs v263): the bare fill_chunk
    // vs the takeover tails the bench does NOT measure. Divided by the same
    // per-fill count.
    s.push_str(&format!(
        " | stage[terrain={:.3} surface={:.3} hood={:.3} hood_compute={:.3} ncomp={} park={:.3} bio_served={} bio_serve={:.3} bio_live={:.3} bio_live_t={:.3} spool_match={} spool_mism={} spool_puts={} spool_drops={}]",
        ms(&PROF_STAGE_TERRAIN),
        ms(&PROF_STAGE_SURFACE),
        ms(&PROF_STAGE_HOOD),
        ms(&PROF_STAGE_HOOD_COMPUTE),
        PROF_STAGE_HOOD_COMPUTED.load(std::sync::atomic::Ordering::Relaxed),
        ms(&PROF_STAGE_PARK),
        PROF_BIO_SERVED_N.load(std::sync::atomic::Ordering::Relaxed),
        ns_ms(&PROF_BIO_SERVED_NS),
        PROF_BIO_LIVE_N.load(std::sync::atomic::Ordering::Relaxed),
        ns_ms(&PROF_BIO_LIVE_NS),
        crate::features_snap::SNAP_POOL_MATCH.load(std::sync::atomic::Ordering::Relaxed),
        crate::features_snap::SNAP_POOL_MISMATCH.load(std::sync::atomic::Ordering::Relaxed),
        crate::features_snap::SNAP_POOL_PUTS.load(std::sync::atomic::Ordering::Relaxed),
        crate::features_snap::SNAP_POOL_DROPS.load(std::sync::atomic::Ordering::Relaxed)
    ));
    s.push_str(&format!(
        " surf_aux={:.3} surf_walk={:.3}",
        ms(&PROF_STAGE_SURF_AUX),
        ms(&PROF_STAGE_SURF_WALK)
    ));
    s.push_str(&format!(
        " terr_sample={:.3} terr_walk={:.3} terr_setup={:.3} terr_prefill={:.3}",
        ms(&PROF_STAGE_TERRAIN_SAMPLE),
        ms(&PROF_STAGE_TERRAIN_WALK),
        ms(&PROF_STAGE_TERRAIN_SETUP),
        ms(&PROF_STAGE_TERRAIN_PREFILL)
    ));
    // cont-195: the observed fill concurrency (mean over fills, peak)
    {
        let an = crate::fill263::PROF_ACTIVE_N.load(std::sync::atomic::Ordering::Relaxed);
        if an > 0 {
            let asum = crate::fill263::PROF_ACTIVE_SUM.load(std::sync::atomic::Ordering::Relaxed);
            let amax = crate::fill263::PROF_ACTIVE_MAX.load(std::sync::atomic::Ordering::Relaxed);
            s.push_str(&format!(
                " fillconc[mean={:.2} max={}]",
                asum as f64 / an as f64,
                amax
            ));
        }
    }
    // cont-194: the substance-walk split (raw window totals; barrier ms is
    // the per-cell barrier-tree sample share of terr_walk)
    {
        use crate::aquifer263::*;
        let b_ns = PROF_WALK_BARRIER_NS.load(std::sync::atomic::Ordering::Relaxed);
        let b_calls = PROF_WALK_BARRIER_CALLS.load(std::sync::atomic::Ordering::Relaxed);
        s.push_str(&format!(
            " walk[barrier={:.3}ms n={} full={} early={} stone={} skip={} lava={} umh={}]",
            b_ns as f64 / 1e6 / n,
            b_calls,
            PROF_WALK_FULL.load(std::sync::atomic::Ordering::Relaxed),
            PROF_WALK_EARLY.load(std::sync::atomic::Ordering::Relaxed),
            PROF_WALK_STONE.load(std::sync::atomic::Ordering::Relaxed),
            PROF_WALK_SKIP.load(std::sync::atomic::Ordering::Relaxed),
            PROF_WALK_LAVA.load(std::sync::atomic::Ordering::Relaxed),
            PROF_WALK_UNIMEMO_HIT.load(std::sync::atomic::Ordering::Relaxed)
        ));
    }
    // Cross-fill corner cache activity (cont-89): raw window totals — hits
    // must dominate on steady-state windows (each fill's 5x5x49 grid is 36%
    // new in a 2D field); box = sub-box samples taken instead of full grids.
    s.push_str(&format!(
        " cc[hits={} miss={} box={} thin_hit={} thin_miss={}]",
        PROF_CC_HIT.load(std::sync::atomic::Ordering::Relaxed),
        PROF_CC_MISS.load(std::sync::atomic::Ordering::Relaxed),
        PROF_CC_BOX.load(std::sync::atomic::Ordering::Relaxed),
        PROF_CC_THIN_HIT.load(std::sync::atomic::Ordering::Relaxed),
        PROF_CC_THIN_MISS.load(std::sync::atomic::Ordering::Relaxed)
    ));
    // Surface-rules per-cond-kind evaluation counts (raw window totals;
    // divide by fills for the per-chunk demand — tells the next walk
    // optimization which condition dominates).
    let calls: Vec<String> = crate::surface263::SR_CALL_NAMES
        .iter()
        .zip(PROF_SURF_CALLS.iter())
        .filter_map(|(name, v)| {
            let v = v.load(std::sync::atomic::Ordering::Relaxed);
            if v > 0 {
                Some(format!("{name}={v}"))
            } else {
                None
            }
        })
        .collect();
    if !calls.is_empty() {
        s.push_str(&format!(" surf_calls[{}]", calls.join(" ")));
    }
    // cont-112 spike: the noise-family internal split (see prof263_nf_snapshot).
    s.push_str(&format!(" {}", prof263_nf_snapshot()));
    // cont-204: the per-node corner-cache distribution rides the same
    // snapshot (the harness's fill263Prof log path). The server log pipeline
    // proved lossy for the multi-line tail (the first honest leg lost the
    // middle deciles + top-#0-3 of the report), so the report ALSO lands in
    // a file named by CRUS_CC_NODEDIAG_OUT (overwrite per snapshot — the
    // file always holds the latest cumulative distribution; that file is
    // the authoritative raw output).
    if node_diag_enabled() {
        let rep = cc_nodediag_report();
        s.push_str("\n");
        s.push_str(&rep);
        if let Ok(path) = std::env::var("CRUS_CC_NODEDIAG_OUT") {
            let _ = std::fs::write(&path, &rep);
        }
    }
    s
}

/// cont-112 spike: the noise-family internal split — per-fill ms per branch
/// (2D per-point stack gets, 3D column-kernel stacks, ShiftA plumbing,
/// ShiftB transposed gets, Blended) plus the perlin column-kernel share
/// (ns+pts+layers) and the plain-fallback volume-call count.
pub fn prof263_nf_snapshot() -> String {
    let n = PROF_FILLS_263.load(std::sync::atomic::Ordering::Relaxed) as f64;
    let n = if n < 1.0 { 1.0 } else { n };
    let ms = |v: &std::sync::atomic::AtomicU64| {
        v.load(std::sync::atomic::Ordering::Relaxed) as f64 / 1e6 / n
    };
    let c = |v: &std::sync::atomic::AtomicU64| v.load(std::sync::atomic::Ordering::Relaxed);
    format!(
        "nf[2d={:.3}ms n={} 3d={:.3}ms n={} fb={} shift={:.3} n={} shiftB={:.3} n={} blend={:.3} n={} perlin={:.3}ms pts={} lay={}]",
        ms(&PROF_NF_NOISE2D_NS),
        c(&PROF_NF_NOISE2D_CALLS),
        ms(&PROF_NF_NOISE3D_NS),
        c(&PROF_NF_NOISE3D_CALLS),
        c(&PROF_NF_NOISE3D_FB),
        ms(&PROF_NF_SHIFT_NS),
        c(&PROF_NF_SHIFT_CALLS),
        ms(&PROF_NF_SHIFTB_NS),
        c(&PROF_NF_SHIFTB_CALLS),
        ms(&PROF_NF_BLEND_NS),
        c(&PROF_NF_BLEND_CALLS),
        ms(&PROF_NF_PERLIN_NS),
        c(&PROF_NF_PERLIN_PTS),
        c(&PROF_NF_PERLIN_LAYERS),
    )
}

/// Exclusive per-kind nanos: 0 shell, 1 noise-family, 2 blended, 3 spline,
/// 4 gradient, 5 beard, 6 slice, 7 cache, 8 interpolated-shell.
pub static PROF_KINDS: [std::sync::atomic::AtomicU64; 9] = [
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
];
/// Exact internal timers of the Interpolated volume path.
pub static PROF_INTERP_CELL: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_INTERP_FILL: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);

// ---- cont-112 spike: noise-family INTERNAL split -------------------------
// Where the noise-family prof-kind goes: perlin column kernels (ns+pts),
// 2D per-point stack gets (cache_2d semantics branch), ShiftA/ShiftB
// plumbing, Blended stacks, and how often the 3D stack falls back to the
// per-point plain fill. All prof-gated; zero cost when PROF is off.
pub static PROF_NF_NOISE2D_NS: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_NF_NOISE2D_CALLS: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_NF_NOISE3D_NS: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_NF_NOISE3D_CALLS: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_NF_NOISE3D_FB: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_NF_SHIFT_NS: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_NF_SHIFT_CALLS: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_NF_SHIFTB_NS: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_NF_SHIFTB_CALLS: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_NF_BLEND_NS: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_NF_BLEND_CALLS: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_NF_PERLIN_NS: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_NF_PERLIN_PTS: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_NF_PERLIN_LAYERS: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);

/// cont-125 diagnostic: perlin kernel call histogram by vol.size() bucket —
/// ns / calls / pts per bucket, only maintained while PROF_ON_263 is set
/// (free in production). Buckets: <64, <256, <1024, <4096, <16384, <65536,
/// else. Answers where the real fill path's kernel nanos live.
pub static PROF_PERLIN_BKT_NS: [std::sync::atomic::AtomicU64; 7] = [
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
];
pub static PROF_PERLIN_BKT_CALLS: [std::sync::atomic::AtomicU64; 7] = [
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
];
pub static PROF_PERLIN_BKT_PTS: [std::sync::atomic::AtomicU64; 7] = [
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
];

#[inline]
pub fn perlin_bkt_record(sz: u64, ns: u64) {
    let b = if sz < 64 {
        0
    } else if sz < 256 {
        1
    } else if sz < 1024 {
        2
    } else if sz < 4096 {
        3
    } else if sz < 16384 {
        4
    } else if sz < 65536 {
        5
    } else {
        6
    };
    PROF_PERLIN_BKT_NS[b].fetch_add(ns, std::sync::atomic::Ordering::Relaxed);
    PROF_PERLIN_BKT_CALLS[b].fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    PROF_PERLIN_BKT_PTS[b].fetch_add(sz, std::sync::atomic::Ordering::Relaxed);
}

/// cont-125: histogram snapshot (ns per bucket + calls + ns/pt).
pub fn perlin_bkt_snapshot() -> String {
    const NAMES: [&str; 7] = ["<64", "<256", "<1k", "<4k", "<16k", "<64k", "64k+"];
    let mut s = String::from("perlin_bkt[");
    for (i, n) in NAMES.iter().enumerate() {
        let ns = PROF_PERLIN_BKT_NS[i].load(std::sync::atomic::Ordering::Relaxed);
        let calls = PROF_PERLIN_BKT_CALLS[i].load(std::sync::atomic::Ordering::Relaxed);
        let pts = PROF_PERLIN_BKT_PTS[i].load(std::sync::atomic::Ordering::Relaxed);
        let nspt = if pts > 0 { ns as f64 / pts as f64 } else { 0.0 };
        let nsms = ns as f64 / 1e6;
        s.push_str(&format!("{n}={nsms:.1}ms c={calls} ns/pt={nspt:.1} "));
    }
    s.push(']');
    s
}

/// In-server STAGE timers (ffi.rs fill path, v263): where the fill wall goes
/// beyond the bare fill_chunk terrain the bench measures. All gated by
/// PROF_ON_263 (armed by CRUS_FILL263_PROF=1 / crusgenstats reset).
/// TERRAIN = g.fill_chunk (what fill263bench measures), SURFACE =
/// apply_surface263 (stage C), HOOD = 3x3 biome-grid neighborhood build
/// (incl. center compute-on-missing), HOOD_COMPUTE = fill_biomes263 time
/// spent ON THE FLY inside clone_or_compute (cache misses — the anti-
/// invariant: concurrent fills consume grids before neighbors can clone),
/// PARK = parked _WG heightmap write.
pub static PROF_STAGE_TERRAIN: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_STAGE_SURFACE: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_STAGE_HOOD: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_STAGE_HOOD_COMPUTE: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_STAGE_HOOD_COMPUTED: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_STAGE_PARK: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
/// cont-214 fillBiomes grid-serve counters (ffi.rs): SERVED = grids served
/// from V263_GRIDS (deterministic per (cx,cz)), LIVE = computed by
/// fill_biomes263. NS = wall nanos of the serve/compute call.
pub static PROF_BIO_SERVED_N: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_BIO_SERVED_NS: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_BIO_LIVE_N: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_BIO_LIVE_NS: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
/// Surface-stage internals (surface263.rs apply_surface263): AUX = the 3
/// ore-vein sample_volume fills (copper/iron/richness) + the chunk_surface_
/// level slab; WALK = the per-column surface-rules loop (buildSurface).
pub static PROF_STAGE_SURF_AUX: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_STAGE_SURF_WALK: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
/// Terrain-stage internals (fill263): THREAD SUMS across the calling thread
/// and the strip scope threads — compare against the terrain wall exactly
/// like hood_compute (sum < wall = the strips overlap). SETUP = per-strip
/// SamplerCtx + beardifier decode + aquifer ctor + scratch acquire; SAMPLE
/// = sample_final_density (splines + interpolated cells + noise family);
/// WALK = the aquifer substance triple loop; PREFILL = the shared aquifer
/// maxSurfaceLevel prefill walk (calling thread, once per fill).
pub static PROF_STAGE_TERRAIN_SETUP: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_STAGE_TERRAIN_SAMPLE: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_STAGE_TERRAIN_WALK: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_STAGE_TERRAIN_PREFILL: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
/// Surface-rules per-cond-kind evaluation counts (surface263.rs walk;
/// summed across strips per fill under PROF, printed by prof263_snapshot
/// as surf_calls[...] — the denominator is the same fills count as the
/// stage lines). Raw window totals, not per-fill means.
pub static PROF_SURF_CALLS: [std::sync::atomic::AtomicU64;
    crate::surface263::SR_CALL_KINDS] = [
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
    std::sync::atomic::AtomicU64::new(0),
];
const _SR_CALL_KINDS_MATCH: () =
    assert!(crate::surface263::SR_CALL_KINDS == 12);

pub fn prof_surf_calls_add(calls: &[u32; crate::surface263::SR_CALL_KINDS]) {
    for (i, v) in calls.iter().enumerate() {
        if *v != 0 {
            PROF_SURF_CALLS[i].fetch_add(*v as u64, std::sync::atomic::Ordering::Relaxed);
        }
    }
}
thread_local! { static PROF_CHILD_T: std::cell::Cell<u64> = std::cell::Cell::new(0); }

// ---------------------------------------------------------------------------
// Cross-fill corner grid cache (cont-89). Interpolated corner values are pure
// functions of (tree node, world position): the beardifier sits OUTSIDE both
// 4x8 interpolated sources (final = add(min(post_processed, noodle), Beard))
// and every node underneath is position-pure — the same property the strip
// fill already relies on. Caching corners across fills removes (a) the ~1.6x
// corner duplication of 4-strip serial fills and (b) the 36-64% margin
// overlap between neighbouring chunk grids (5x5 corner grid per fill, 4x4 of
// it new). Bit-exact by construction: values enter the cache only from the
// SAME volume-path sampler (full grid or a sub-box of it — box values equal
// full-grid values by position purity, the strips theorem), and the assemble
// step copies stored f32 bits verbatim.
//
// Key = (fill generation, tree-node pointer, packed corner position). The
// generation is bumped by every Gen263 construction: a dropped tree's node
// pointers can be reused by a new tree, but the generation in the key makes
// recycled addresses alias-proof. Fills stamp their ctx with the live
// generation; interpolated_volume engages the cache only when the stamp
// still equals CORNER_LIVE (stale aux/point contexts and mid-fill tree
// rebuilds bypass — correctness first, caching best-effort).
pub const CORNER_SHARDS: usize = 64;
/// Global cache entry cap; on overflow every shard is cleared (values are
/// recomputable; the cap only bounds memory for very long runs).
pub const CORNER_CAP: u64 = 6_000_000;
/// Bumped by every Gen263 construction; the value fills stamp their
/// contexts with, and the only generation the cache accepts.
pub static CORNER_LIVE: std::sync::atomic::AtomicU64 =
    std::sync::atomic::AtomicU64::new(0);
pub static PROF_CC_HIT: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
pub static PROF_CC_MISS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
pub static PROF_CC_BOX: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
/// cont-196 thin-probe corner path (1 x n x 1 aquifer surface probes):
/// full-grid hits / miss-walks counts.
pub static PROF_CC_THIN_HIT: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
pub static PROF_CC_THIN_MISS: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);

// ---------------------------------------------------------------------------
// cont-204 DIAG: per-node corner-cache hit-rate distribution
// (CRUS_CC_NODEDIAG=1, DEFAULT OFF, diagnostic-only, no behavior change).
//
// The aggregate counters (window hits 1.71M / misses 10.42M = 14%) cannot
// separate "a few hot nodes pay for the whole table" from "hit rate ~14%
// uniform across nodes" — the cont-200 lesson (aggregate counters without a
// distribution misguide, reproduced as the cont-202 step-2 per-fill latch
// regression). The A1 policy decision (skip probe + skip warm inserts for
// hopeless node ids — which would ALSO relieve the 12M-entry eviction
// pressure) hangs on the per-node shape: if the corner mass concentrates in
// low-rate nodes, a per-node policy wins; if the rate is uniform, the lever
// is dead and the negative gets documented with numbers.
//
// Structure: a small open-addressed table keyed by node ptr (the same ptr
// the corner table keys on), per-volume (hits, misses, sub-box takes)
// updates only — three relaxed adds per volume, never per corner. Dump =
// cc_nodediag_dump(). The sub-box counter is the lossless probe-skip
// evidence: a node whose boxes == 0 across thousands of probed corners
// NEVER takes the sub-box path (its probe hit rate never clears the 85%
// bail), so skipping its probe pass is provably output-neutral and saves
// the whole probe storm.
const NODE_DIAG_SLOTS: usize = 1 << 17;
const NODE_DIAG_STRIDE: usize = 4;
struct NodeDiagTable {
    /// ptr, hits, misses, boxes quadruplets (ptr 0 = empty).
    slots: Box<[std::sync::atomic::AtomicU64]>,
}
static NODE_DIAG: std::sync::OnceLock<NodeDiagTable> = std::sync::OnceLock::new();
/// 0 = unprobed, 1 = off, 2 = on (same latch pattern as CRUS_CC_STATE).
static NODE_DIAG_STATE: std::sync::atomic::AtomicU8 = std::sync::atomic::AtomicU8::new(0);

#[inline]
fn node_diag_enabled() -> bool {
    use std::sync::atomic::Ordering;
    match NODE_DIAG_STATE.load(Ordering::Relaxed) {
        2 => true,
        1 => false,
        _ => {
            let on = std::env::var("CRUS_CC_NODEDIAG").ok().as_deref() == Some("1");
            NODE_DIAG_STATE.store(if on { 2 } else { 1 }, Ordering::Relaxed);
            on
        }
    }
}

fn node_diag_table() -> &'static NodeDiagTable {
    NODE_DIAG.get_or_init(|| NodeDiagTable {
        slots: (0..NODE_DIAG_SLOTS * NODE_DIAG_STRIDE)
            .map(|_| std::sync::atomic::AtomicU64::new(0))
            .collect::<Vec<_>>()
            .into_boxed_slice(),
    })
}

/// Resolve (or allocate) the diag slot for a node ptr.
fn node_diag_slot(t: &NodeDiagTable, node_ptr: u64) -> Option<usize> {
    use std::sync::atomic::Ordering;
    let mut h = node_ptr.wrapping_mul(0x9E37_79B9_7F4A_7C15);
    h ^= h >> 29;
    h = h.wrapping_mul(0xBF58_476D_1CE4_E5B9);
    h ^= h >> 32;
    let base = (h as usize) % NODE_DIAG_SLOTS;
    for i in 0..4 {
        let raw = (base + i) * NODE_DIAG_STRIDE;
        let cur = t.slots[raw].load(Ordering::Relaxed);
        if cur == node_ptr {
            return Some(raw);
        }
        if cur == 0 {
            if t.slots[raw]
                .compare_exchange(0, node_ptr, Ordering::AcqRel, Ordering::Relaxed)
                .is_ok()
            {
                return Some(raw);
            }
            if t.slots[raw].load(Ordering::Relaxed) == node_ptr {
                return Some(raw);
            }
        }
    }
    None // probe window exhausted — diagnostic volume dropped (not worth a rehash)
}

/// Record one volume's probe outcome under its node ptr.
fn node_diag_record(node_ptr: u64, hits: u64, misses: u64) {
    use std::sync::atomic::Ordering;
    let t = node_diag_table();
    if let Some(s) = node_diag_slot(t, node_ptr) {
        t.slots[s + 1].fetch_add(hits, Ordering::Relaxed);
        t.slots[s + 2].fetch_add(misses, Ordering::Relaxed);
    }
}

/// Record one sub-box take under its node ptr.
fn node_diag_record_box(node_ptr: u64) {
    use std::sync::atomic::Ordering;
    let t = node_diag_table();
    if let Some(s) = node_diag_slot(t, node_ptr) {
        t.slots[s + 3].fetch_add(1, Ordering::Relaxed);
    }
}

/// Print the per-node hit-rate distribution (stdout, "CC NODEDIAG" prefix).
/// Called from diagnostics bins; honest-window runs route it through the
/// same env gate. Deciles are over NODES by count; the corner shares are
/// over PROBED CORNERS (the quantities the policy would actually save).
pub fn cc_nodediag_dump() {
    use std::sync::atomic::Ordering;
    if NODE_DIAG_STATE.load(Ordering::Relaxed) != 2 {
        return;
    }
    print!("{}", cc_nodediag_report());
}

/// Build the report string (the shared body for the decoab dump and the
/// prof263_snapshot server log path).
pub fn cc_nodediag_report() -> String {
    use std::sync::atomic::Ordering;
    let mut out = String::new();
    let t = node_diag_table();
    let mut nodes: Vec<(u64, u64, u64, u64)> = Vec::new(); // ptr, hits, misses, boxes
    for s in 0..NODE_DIAG_SLOTS {
        let ptr = t.slots[s * NODE_DIAG_STRIDE].load(Ordering::Relaxed);
        if ptr != 0 {
            nodes.push((
                ptr,
                t.slots[s * NODE_DIAG_STRIDE + 1].load(Ordering::Relaxed),
                t.slots[s * NODE_DIAG_STRIDE + 2].load(Ordering::Relaxed),
                t.slots[s * NODE_DIAG_STRIDE + 3].load(Ordering::Relaxed),
            ));
        }
    }
    nodes.retain(|n| n.1 + n.2 > 0); // zero-corner slots: NaN rates poison the sort
    let total_c: u64 = nodes.iter().map(|n| n.1 + n.2).sum();
    let total_h: u64 = nodes.iter().map(|n| n.1).sum();
    let total_v: u64 = nodes.iter().map(|n| (n.1 + n.2 + 1223) / 1224).sum(); // ~volumes (grid 1225, thin 1x n x 1 varies — lower bound)
    let total_b: u64 = nodes.iter().map(|n| n.3).sum();
    out.push_str(&format!(
        "CC NODEDIAG nodes={} corners={} hits={} ({:.1}%) boxes={}\n",
        nodes.len(),
        total_c,
        total_h,
        if total_c > 0 { total_h as f64 * 100.0 / total_c as f64 } else { 0.0 },
        total_b
    ));
    if nodes.is_empty() || total_c == 0 {
        return out;
    }
    // Deciles over nodes by their own rate.
    nodes.sort_by(|a, b| {
        let ra = a.1 as f64 / (a.1 + a.2) as f64;
        let rb = b.1 as f64 / (b.1 + b.2) as f64;
        rb.partial_cmp(&ra).unwrap_or(std::cmp::Ordering::Equal) // descending
    });
    let n = nodes.len();
    for d in 0..10usize {
        let (lo, hi) = (n * d / 10, (n * (d + 1) / 10).max(n * d / 10 + 1));
        let c: u64 = nodes[lo..hi].iter().map(|x| x.1 + x.2).sum();
        let h: u64 = nodes[lo..hi].iter().map(|x| x.1).sum();
        let lo_r = if nodes[lo].1 + nodes[lo].2 > 0 { nodes[lo].1 as f64 / (nodes[lo].1 + nodes[lo].2) as f64 } else { 0.0 };
        let hi_i = (hi - 1).min(n - 1);
        let hi_r = if nodes[hi_i].1 + nodes[hi_i].2 > 0 { nodes[hi_i].1 as f64 / (nodes[hi_i].1 + nodes[hi_i].2) as f64 } else { 0.0 };
        out.push_str(&format!(
            "CC NODEDIAG decile {}: nodes={} rate[{:.1}%..{:.1}%] corners={} ({:.1}% of mass) hits={}\n",
            d,
            hi - lo,
            lo_r * 100.0,
            hi_r * 100.0,
            c,
            c as f64 * 100.0 / total_c as f64,
            h
        ));
    }
    // The policy savings candidates: probed-corner mass in near-zero nodes.
    for (label, cut) in [("<1%", 0.01f64), ("<5%", 0.05)] {
        let mut mass = 0u64;
        let mut cnt = 0usize;
        for x in &nodes {
            let tot = x.1 + x.2;
            if tot > 0 && (x.1 as f64 / tot as f64) < cut {
                mass += tot;
                cnt += 1;
            }
        }
        out.push_str(&format!(
            "CC NODEDIAG nodes with rate {label}: count={} ({:.1}%) corners={} ({:.1}% of mass)\n",
            cnt,
            cnt as f64 * 100.0 / n as f64,
            mass,
            mass as f64 * 100.0 / total_c as f64
        ));
    }
    // Top-10 by probed volume — the individual contributors, with the
    // sub-box take rate (the lossless probe-skip candidates sit at 0).
    out.push_str("CC NODEDIAG top-10 by corners:\n");
    let mut top = nodes.clone();
    top.sort_by(|a, b| (b.1 + b.2).cmp(&(a.1 + a.2)));
    for (i, x) in top.iter().take(10).enumerate() {
        let tot = x.1 + x.2;
        out.push_str(&format!(
            "CC NODEDIAG #{}: ptr={:x} corners={} rate={:.1}% boxes={} ({:.2}% of ~vols)\n",
            i,
            x.0,
            tot,
            if tot > 0 { x.1 as f64 * 100.0 / tot as f64 } else { 0.0 },
            x.3,
            if total_v > 0 { x.3 as f64 * 100.0 / total_v as f64 } else { 0.0 }
        ));
    }
    out
}

/// The corner-cache engagement predicate shared by the slowpath and the
/// cont-196 thin-probe branch (same semantics: live generation stamp or the
/// u64::MAX test sentinel).
#[inline]
fn cc_cache_engaged(ctx: &SamplerCtx263) -> bool {
    ctx.cc_gen == u64::MAX
        || (ctx.cc_gen != 0
            && ctx.cc_gen == CORNER_LIVE.load(std::sync::atomic::Ordering::Relaxed))
}

/// Lock-free open-addressing corner table (cont-89 rev2). The Mutex+HashMap
/// design measured 6-8ms/fill of machinery on the CFS-throttled CI runner
/// (17K lock+hash ops per fill, ~600ns/op under contention) — eating the
/// entire corner-eval saving. This table has a LOCK-FREE read path: a probe
/// is 2-3 Acquire loads (clean shared cachelines, ~5-15ns); inserts CAS a
/// reserve marker and publish. Entry layout (3 words):
///   k0 = (generation << 48) | node pointer  — userland ptrs are < 2^48;
///        u64::MAX = reserved-being-written, 0 = empty (gen >= 1 always)
///   k1 = packed position (26+26+12 bits)
///   v  = f32 to_bits zero-extended (validity comes from the k0/k1 match)
/// Generations make recycled node pointers alias-proof (a dropped tree's
/// addresses reused by a new tree carry a different gen in k0). Same-key
/// double inserts are benign: both values are position-pure and identical.
/// The table is never cleared — dead-generation entries become unreachable
/// dead weight; when the table fills, inserts stop (correctness unaffected,
/// the cache degrades to bypass).
pub struct CornerTable263 {
    /// k0,k1,v triplets; len = CORNER_TABLE_ENTRIES * 3.
    slots: Box<[std::sync::atomic::AtomicU64]>,
}

pub const CORNER_TABLE_ENTRIES: usize = 12_000_000;
const CORNER_PROBE_LIMIT: usize = 8;
const CORNER_RESERVED: u64 = u64::MAX;

/// cont-202 NEGATIVE RESULT (both reverted by AB, kept as documentation):
/// (1) fastrange (mul-hi ((h*CAP)>>64) replacing the 12M modulo in
/// corner_probe/corner_insert) measured wall-neutral and CPU-borderline-
/// worse (+0.15 CPU-s vs the base legs' band) over the honest AB pair —
/// the modulo is NOT the probe cost, the 3 atomic loads + cache misses
/// are; (2) the per-fill adaptive bail latch (skip the full-grid assist
/// after 3 consecutive >85%-miss volumes) REGRESSED the window (workers
/// CPU +0.32, wall +0.09 on the first pair) — the assist's success rate
/// is not uniform per fill: a fill with 3 hopeless volumes then a good
/// one pays the full plain sample + full warm inserts instead of the
/// sub-box recompute, which costs more than the wasted probe passes
/// saved. Both experiments ride the kill-switch net; the miss-dominated
/// assist stays exactly as cont-89/196 landed it.


static CORNER_TABLE: std::sync::OnceLock<CornerTable263> = std::sync::OnceLock::new();

impl CornerTable263 {
    fn new() -> Self {
        CornerTable263 {
            slots: (0..CORNER_TABLE_ENTRIES * 3)
                .map(|_| std::sync::atomic::AtomicU64::new(0))
                .collect::<Vec<_>>()
                .into_boxed_slice(),
        }
    }
    fn get() -> &'static CornerTable263 {
        CORNER_TABLE.get_or_init(CornerTable263::new)
    }
}

#[inline]
fn pack_corner_pos(x: i32, y: i32, z: i32) -> Option<i64> {
    // 26 signed bits xz (±33.5M), 12 signed bits y (±2048) — real worldgen
    // corner positions fit with a wide margin; anything else bypasses.
    if x < -(1 << 25)
        || x >= (1 << 25)
        || z < -(1 << 25)
        || z >= (1 << 25)
        || y < -(1 << 11)
        || y >= (1 << 11)
    {
        return None;
    }
    Some(
        ((x as i64 & 0x3FF_FFFF) << 38)
            | ((z as i64 & 0x3FF_FFFF) << 12)
            | (y as i64 & 0xFFF),
    )
}

#[inline]
fn corner_key0(gen: u64, ptr: u64) -> u64 {
    // u64::MAX = the test/bench sentinel (forced engagement) — it folds to
    // gen&0xFFFF == 0xFFFF in the key and must not trip the debug bound.
    debug_assert!(gen == u64::MAX || gen < (1 << 16));
    debug_assert!(ptr < (1 << 48));
    ((gen & 0xFFFF) << 48) | ptr
}

#[inline]
fn corner_probe(gen: u64, ptr: u64, pos: i64) -> Option<f32> {
    let t = CornerTable263::get();
    let my_k0 = corner_key0(gen, ptr);
    let mut h = (pos as u64).wrapping_mul(0x9E37_79B9_7F4A_7C15) ^ ptr.rotate_left(21);
    h ^= h >> 29;
    h = h.wrapping_mul(0xBF58_476D_1CE4_E5B9);
    h ^= h >> 32;
    let base = (h as usize) % CORNER_TABLE_ENTRIES;
    for i in 0..CORNER_PROBE_LIMIT {
        let s = (base + i) % CORNER_TABLE_ENTRIES;
        let k0 = t.slots[s * 3].load(std::sync::atomic::Ordering::Acquire);
        if k0 == my_k0 {
            if t.slots[s * 3 + 1].load(std::sync::atomic::Ordering::Acquire) == pos as u64 {
                return Some(f32::from_bits(
                    t.slots[s * 3 + 2].load(std::sync::atomic::Ordering::Acquire) as u32,
                ));
            }
        } else if k0 == 0 {
            // empty slot ends the run — the key would be here if present
            return None;
        }
    }
    None
}

#[inline]
fn corner_insert(gen: u64, ptr: u64, pos: i64, v: f32) {
    use std::sync::atomic::Ordering;
    let t = CornerTable263::get();
    let my_k0 = corner_key0(gen, ptr);
    let mut h = (pos as u64).wrapping_mul(0x9E37_79B9_7F4A_7C15) ^ ptr.rotate_left(21);
    h ^= h >> 29;
    h = h.wrapping_mul(0xBF58_476D_1CE4_E5B9);
    h ^= h >> 32;
    let base = (h as usize) % CORNER_TABLE_ENTRIES;
    for i in 0..CORNER_PROBE_LIMIT {
        let s = (base + i) % CORNER_TABLE_ENTRIES;
        let k0 = t.slots[s * 3].load(Ordering::Acquire);
        if k0 == my_k0 {
            // already present (benign double insert) or reserved by a twin
            return;
        }
        if k0 == 0 {
            match t.slots[s * 3].compare_exchange(
                0,
                CORNER_RESERVED,
                Ordering::AcqRel,
                Ordering::Acquire,
            ) {
                Ok(_) => {
                    t.slots[s * 3 + 1].store(pos as u64, Ordering::Release);
                    t.slots[s * 3 + 2].store(v.to_bits() as u64, Ordering::Release);
                    t.slots[s * 3].store(my_k0, Ordering::Release);
                    return;
                }
                Err(_) => continue, // lost the race — try the next slot
            }
        }
    }
    // probe window exhausted — drop the insert (the table segment here is
    // full; the value stays recomputable)
}

/// The stamp fills must put into SamplerCtx263::cc_gen to engage the cache.
/// CRUS_CORNER_CACHE=0 disables the cache entirely (the A/B kill switch:
/// the stamp becomes 0 and every fill bypasses — same code paths, cold
/// decisions, honest same-host attribution).
#[inline]
pub fn corner_live_stamp() -> u64 {
    const OFF: u64 = 0;
    if CRUS_CC_STATE.load(std::sync::atomic::Ordering::Relaxed) == 0 {
        let off = std::env::var("CRUS_CORNER_CACHE").ok().as_deref() == Some("0");
        CRUS_CC_STATE.store(if off { 1 } else { 2 }, std::sync::atomic::Ordering::Relaxed);
    }
    if CRUS_CC_STATE.load(std::sync::atomic::Ordering::Relaxed) == 1 {
        return OFF;
    }
    CORNER_LIVE.load(std::sync::atomic::Ordering::Relaxed)
}
/// 0 = unprobed, 1 = CRUS_CORNER_CACHE=0 (off), 2 = on.
static CRUS_CC_STATE: std::sync::atomic::AtomicU8 = std::sync::atomic::AtomicU8::new(0);

/// Gen263 ctor hook: a fresh tree generation — older fills' stamps stop
/// matching (bypass), and the new generation in the key makes recycled node
/// pointers alias-proof.
pub fn bump_corner_live() {
    CORNER_LIVE.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
}

/// Corner-grid sampling through the cross-fill cache. Returns false when the
/// plain full-grid sample is the cheaper/possible route (cache bypassed, cold
/// grid, oversized missing box, unpackable position) — the caller then falls
/// back to the exact pre-cache behaviour (and warms the cache afterwards).
fn corner_grid_cached(
    a: &SamRef,
    ctx: &mut SamplerCtx263,
    gen: u64,
    node_ptr: u64,
    cell_buf: &mut [f32],
    cv: &DensityVolume,
) -> bool {
    let total = (cv.size_x * cv.size_y * cv.size_z) as usize;
    // Probe pass: hit values land in a grid-layout scratch buffer; the
    // missing-corner bounding box tightens as probes come back.
    let mut hit_buf = ctx.scratch.acquire(total);
    let mut miss_count = 0usize;
    let (mut lox, mut loy, mut loz) = (cv.size_x, cv.size_y, cv.size_z);
    let (mut hix, mut hiy, mut hiz) = (-1, -1, -1);
    let mut packable = true;
    for iz in 0..cv.size_z {
        for ix in 0..cv.size_x {
            for iy in 0..cv.size_y {
                let idx = cv.index_unchecked(ix, iy, iz);
                let pos = match pack_corner_pos(
                    cv.block_x(ix),
                    cv.block_y(iy),
                    cv.block_z(iz),
                ) {
                    Some(p) => p,
                    None => {
                        packable = false;
                        break;
                    }
                };
                match corner_probe(gen, node_ptr, pos) {
                    Some(v) => hit_buf[idx] = v,
                    None => {
                        miss_count += 1;
                        lox = lox.min(ix);
                        loy = loy.min(iy);
                        loz = loz.min(iz);
                        hix = hix.max(ix);
                        hiy = hiy.max(iy);
                        hiz = hiz.max(iz);
                    }
                }
            }
            if !packable {
                break;
            }
        }
        if !packable {
            break;
        }
    }
    if !packable {
        ctx.scratch.release(hit_buf);
        return false;
    }
    PROF_CC_HIT.fetch_add((total - miss_count) as u64, std::sync::atomic::Ordering::Relaxed);
    PROF_CC_MISS.fetch_add(miss_count as u64, std::sync::atomic::Ordering::Relaxed);
    if node_diag_enabled() {
        node_diag_record(node_ptr, (total - miss_count) as u64, miss_count as u64);
    }
    if miss_count == 0 {
        cell_buf[..total].copy_from_slice(&hit_buf[..total]);
        ctx.scratch.release(hit_buf);
        return true;
    }
    // The missing box must pay for its own machinery; otherwise the plain
    // full-grid sample (one cache-friendly pass, all corners inserted) wins.
    if (miss_count as u64) * 100 > (total as u64) * 85 {
        ctx.scratch.release(hit_buf);
        return false;
    }
    // Sub-box volume over the missing corners, same steps/alignment — the
    // source's volume path on a smaller volume produces identical per-
    // position values (position purity, the strips theorem).
    let box_vol = DensityVolume {
        size_x: hix - lox + 1,
        size_y: hiy - loy + 1,
        size_z: hiz - loz + 1,
        min_x: cv.block_x(lox),
        min_y: cv.block_y(loy),
        min_z: cv.block_z(loz),
        step_x: cv.step_x,
        step_y: cv.step_y,
        step_z: cv.step_z,
    };
    PROF_CC_BOX.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    if node_diag_enabled() {
        node_diag_record_box(node_ptr);
    }
    let mut box_buf = ctx.scratch.acquire(box_vol.size());
    a.sample_volume(ctx, &mut box_buf, &box_vol);
    for iz in 0..cv.size_z {
        for ix in 0..cv.size_x {
            for iy in 0..cv.size_y {
                let idx = cv.index_unchecked(ix, iy, iz);
                let inside = ix >= lox && ix <= hix && iy >= loy && iy <= hiy && iz >= loz && iz <= hiz;
                if inside {
                    let v = box_buf[box_vol.index_unchecked(ix - lox, iy - loy, iz - loz)];
                    cell_buf[idx] = v;
                    corner_insert(
                        gen,
                        node_ptr,
                        pack_corner_pos(cv.block_x(ix), cv.block_y(iy), cv.block_z(iz)).unwrap(),
                        v,
                    );
                } else {
                    cell_buf[idx] = hit_buf[idx];
                }
            }
        }
    }
    ctx.scratch.release(box_buf);
    ctx.scratch.release(hit_buf);
    true
}

#[inline]
fn prof_now() -> u64 {
    use std::sync::atomic::AtomicU64;
    static EPOCH: AtomicU64 = AtomicU64::new(0);
    static TICK: AtomicU64 = AtomicU64::new(0);
    // monotonic micro-timer: nanos since first use via Instant elapsed
    let t = std::time::Instant::now();
    let base = EPOCH.compare_exchange(0, 1, std::sync::atomic::Ordering::Relaxed, std::sync::atomic::Ordering::Relaxed).is_ok();
    if base {
        // store nothing; we only need deltas — use a monotonic counter seeded once
    }
    let _ = &EPOCH;
    let _ = &TICK;
    // Use a cheap monotonic source: Instant elapsed since thread start is not
    // available; fall back to Instant::now() minus a lazy global epoch.
    static mut EPOCH_INST: Option<std::time::Instant> = None;
    unsafe {
        if let Some(e) = &*(&raw const EPOCH_INST) {
            t.duration_since(*e).as_nanos() as u64
        } else {
            EPOCH_INST = Some(t);
            0
        }
    }
}

impl DfSam263 {
    /// Profiling class id (see PROF_KINDS).
    pub fn prof_kind(&self) -> usize {
        match self {
            DfSam263::Noise { .. }
            | DfSam263::ShiftedXz { .. }
            | DfSam263::ShiftB { .. }
            | DfSam263::Blended { .. }
            | DfSam263::Shifted { .. }
            | DfSam263::WeirdScaled { .. } => 1,
            DfSam263::Spline { .. } => 3,
            DfSam263::Gradient { .. } => 4,
            DfSam263::Beard => 5,
            DfSam263::SliceX { .. }
            | DfSam263::SliceY { .. }
            | DfSam263::SliceZ { .. }
            | DfSam263::SliceXz { .. } => 6,
            DfSam263::Cache { .. }
            | DfSam263::FlatCache { .. } => 7,
            DfSam263::Interpolated { .. } => 8,
            _ => 0,
        }
    }
}

pub const PROF_KIND_NAMES: [&str; 9] = [
    "shell(plain ops)",
    "noise-family",
    "blended",
    "spline",
    "gradient",
    "beard",
    "slice",
    "cache",
    "interpolated-shell",
];

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum BinOp {
    Add,
    Sub,
    Mul,
    Div,
    Min,
    Max,
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum UnOp {
    Abs,
    Square,
    Cube,
    Sqrt,
    HalfNegative,
    QuarterNegative,
    Reciprocal,
    Negate,
    Squeeze,
    Log,
    Sign,
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum RoundType {
    Floor,
    Round,
    Ceil,
    Truncate,
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Axis {
    X,
    Y,
    Z,
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Tiling {
    ClampToEdge,
    Repeat,
    MirroredRepeat,
}

/// Compiled density sampler (mirrors the Java compileSampler products).
pub enum DfSam263 {
    Constant(f32),
    /// NoiseFunction.Sampler (no shifts).
    Noise {
        noise: Arc<N263>,
        xz_scale: f64,
        y_scale: f64,
    },
    /// NoiseFunction.ShiftedXzSampler (shiftY == 0; overworld usage).
    ShiftedXz {
        shift_x: SamRef,
        shift_z: SamRef,
        noise: Arc<N263>,
        xz_scale: f64,
        y_scale: f64,
    },
    Binary {
        op: BinOp,
        l: SamRef,
        r: SamRef,
        /// right.range().min() for Min / .max() for Max point shortcuts (f32 range math).
        r_bound: f32,
    },
    ConstAdd {
        a: SamRef,
        c: f32,
    },
    /// ConstSubSampler: left constant minus right sampler (c - a).
    ConstSub {
        c: f32,
        a: SamRef,
    },
    ConstMul {
        a: SamRef,
        c: f32,
    },
    /// ConstDivSampler: constant left divided by right sampler (c / a).
    ConstDiv {
        c: f32,
        a: SamRef,
    },
    ConstMin {
        a: SamRef,
        c: f32,
    },
    ConstMax {
        a: SamRef,
        c: f32,
    },
    Unary {
        op: UnOp,
        a: SamRef,
    },
    Clamp {
        a: SamRef,
        min: f32,
        max: f32,
    },
    Lerp {
        alpha: SamRef,
        first: SamRef,
        second: SamRef,
    },
    LerpConstFirst {
        alpha: SamRef,
        first: f32,
        second: SamRef,
    },
    LerpConstSecond {
        alpha: SamRef,
        first: SamRef,
        second: f32,
    },
    PowConstBase {
        base: f64,
        exp: SamRef,
    },
    PowConstExp {
        a: SamRef,
        exp: f64,
    },
    Pow {
        a: SamRef,
        b: SamRef,
    },
    RoundInt {
        ty: RoundType,
        a: SamRef,
    },
    Round {
        ty: RoundType,
        a: SamRef,
        mul: SamRef,
    },
    RangeChoice {
        a: SamRef,
        min: f32,
        max: f32,
        in_range: SamRef,
        out_of_range: SamRef,
    },
    /// RangeChoice with both branch constants (Java ConstSampler).
    RangeChoiceConst {
        a: SamRef,
        min: f32,
        max: f32,
        in_v: f32,
        out_v: f32,
    },
    IntervalSelect {
        a: SamRef,
        thresholds: Vec<f32>,
        branches: Vec<SamRef>,
    },
    Cache {
        id: u32,
        a: SamRef,
    },
    SliceX {
        a: SamRef,
        x: i32,
    },
    SliceY {
        a: SamRef,
        y: i32,
    },
    SliceZ {
        a: SamRef,
        z: i32,
    },
    SliceXz {
        a: SamRef,
        x: i32,
        z: i32,
    },
    Gradient {
        axis: Axis,
        tiling: Tiling,
        from_coord: i32,
        /// min(from,to) for clamp / range for repeat / mirrored.
        aux: i32,
        from_value: f32,
        factor: f32,
    },
    Interpolated {
        a: SamRef,
        cell_xz: i32,
        cell_y: i32,
        inv_xz: f32,
        inv_y: f32,
    },
    FindTopSurface {
        density: SamRef,
        upper_bound: SamRef,
        lower_bound: i32,
        cell_height: i32,
    },
    BlendDensity {
        a: SamRef,
    },
    /// ShiftNoiseFunction.ShiftB compiled: noise.get(z*0.25, x*0.25, 0)*4
    /// (transposed volume path).
    ShiftB {
        noise: Arc<N263>,
    },
    /// BlendedNoise 26.3 compiled tree: Lerp(clamp(main+0.5,0,1), min, max)
    /// over three FBM stacks, all f32 lerp short-circuits.
    Blended {
        min_stack: Arc<Noise263>,
        max_stack: Arc<Noise263>,
        main_stack: Arc<Noise263>,
        xz_multiplier: f64,
        y_multiplier: f64,
        main_xz_div: f64,
        main_y_div: f64,
    },
    /// ContextBoundSampler(Beardifier.CONTEXT_KEY, fallback 0.0) — the beard
    /// contribution from the ctx (EMPTY beardifier == 0.0 everywhere).
    Beard,
    Spline {
        coord: SamRef,
        locations: Vec<f32>,
        derivatives: Vec<f32>,
        values: Vec<SplineRef>,
    },
    /// Pack-router additions (cont-192, 1.21.8 pack-tree semantics — the
    /// df263 engine carries them beside the 26.3 vanilla nodes):
    ///
    /// 1.21.8 FlatCache: per 4x4 cell the value = input(cellCornerX, 0,
    /// cellCornerZ) — a pure cache whose pre-image is the CELL CORNER, not
    /// the point (unlike cache_2d -> SliceY{y=0}, whose subtree really is
    /// y-independent point-2D).
    FlatCache {
        a: SamRef,
    },
    /// 1.21.8 ShiftedNoise full form (shift_y != 0 or the 1.21.8 coord form):
    /// value = noise.get((x+sx)*xz_scale, (y+sy)*y_scale, (z+sz)*xz_scale).
    /// The 26.3 ShiftedXz applies the scale to the coordinate and adds the
    /// RAW shift — different math when xz_scale != 1, so the pack compiler
    /// routes every pack shifted_noise through this node.
    Shifted {
        shift_x: SamRef,
        shift_y: SamRef,
        shift_z: SamRef,
        noise: Arc<N263>,
        xz_scale: f64,
        y_scale: f64,
    },
    /// 1.21.8 WeirdScaledSampler: d = mapper(input);
    /// value = d * |noise.get(x/d, y/d, z/d)| (mapper tables in eval).
    WeirdScaled {
        noise: Arc<N263>,
        type_2: bool,
        a: SamRef,
    },
}

/// CubicSpline 26.3 (f32 throughout). Multi nodes carry a coord_slot: the DFS
/// pre-order index of their coordinate among all coordinates of the ROOT spline
/// (slot 0 = root coordinate). Volume path samples every slot into a buffer
/// once (BufferSplineInput); point path caches per slot (PointSplineInput).
pub enum SplineRef {
    Constant(f32),
    Multi {
        coord_slot: usize,
        coord: SamRef,
        locations: Vec<f32>,
        derivatives: Vec<f32>,
        values: Vec<SplineRef>,
    },
}

impl Clone for SplineRef {
    fn clone(&self) -> Self {
        match self {
            SplineRef::Constant(v) => SplineRef::Constant(*v),
            SplineRef::Multi {
                coord_slot,
                coord,
                locations,
                derivatives,
                values,
            } => SplineRef::Multi {
                coord_slot: *coord_slot,
                coord: coord.clone(),
                locations: locations.clone(),
                derivatives: derivatives.clone(),
                values: values.clone(),
            },
        }
    }
}

impl SplineRef {
    /// Assign DFS pre-order coordinate slots; returns next free slot.
    pub fn assign_slots(&mut self, next: usize) -> usize {
        match self {
            SplineRef::Constant(_) => next,
            SplineRef::Multi {
                coord_slot,
                coord: _,
                values,
                ..
            } => {
                *coord_slot = next;
                let mut n = next + 1;
                for v in values.iter_mut() {
                    n = v.assign_slots(n);
                }
                n
            }
        }
    }

    pub fn collect_coords(&self, coords: &mut Vec<SamRef>) {
        match self {
            SplineRef::Constant(_) => {}
            SplineRef::Multi {
                coord, values, ..
            } => {
                coords.push(coord.clone());
                for v in values {
                    v.collect_coords(coords);
                }
            }
        }
    }
}

/// Noise instance (26.3): NormalNoise / BlendedNoise stacks / plain Noise263.
pub enum N263 {
    Normal(NormalNoise263),
    Plain(Noise263),
}

impl N263 {
    #[inline]
    pub fn get(&self, x: f64, y: f64, z: f64) -> f32 {
        match self {
            N263::Normal(n) => n.get(x, y, z),
            N263::Plain(n) => n.get(x, y, z),
        }
    }

    #[inline]
    pub fn get_batch8(&self, x: &[f64; 8], y: &[f64; 8], z: &[f64; 8]) -> [f32; 8] {
        match self {
            N263::Normal(n) => n.get_batch8(x, y, z),
            N263::Plain(n) => n.get_batch8(x, y, z),
        }
    }
}

// ---------------------------------------------------------------- noise factory

/// Mirrors RandomState: root positional factory + memoized noise instances
/// (Noises.instantiate = params.create(root.fromHashOf("minecraft:<name>"))).
pub struct NoiseFactory263 {
    root: XoroshiroPositionalRandomFactory,
    cache: HashMap<String, Arc<N263>>,
}

impl NoiseFactory263 {
    pub fn new(seed: i64) -> Self {
        let mut src = crate::rng::XoroshiroRandomSource::new(seed);
        let root = src.fork_positional();
        NoiseFactory263 {
            root,
            cache: HashMap::new(),
        }
    }

    pub fn normal(&mut self, name: &str, params: NormalNoiseParameters) -> Arc<N263> {
        let key = format!("minecraft:{name}");
        if let Some(n) = self.cache.get(&key) {
            return n.clone();
        }
        let mut random = self.root.from_hash_of(&key);
        let noise = NormalNoise263::new(params, &mut random);
        let rc = Arc::new(N263::Normal(noise));
        self.cache.insert(key, rc.clone());
        rc
    }

    /// RandomState.getOrCreateRandomFactory(name) step 1:
    /// random.fromHashOf(name) — the caller forkPositional()s the result.
    pub fn root_from_hash_of(&self, name: &str) -> crate::rng::XoroshiroRandomSource {
        self.root.from_hash_of(name)
    }

    /// BlendedNoise 26.3: createFbmSet(context.createRandom("minecraft:terrain")).
    pub fn blended(
        &mut self,
        xz_scale: f64,
        y_scale: f64,
        xz_factor: f64,
        y_factor: f64,
        smear_scale_multiplier: f64,
    ) -> (Arc<Noise263>, Arc<Noise263>, Arc<Noise263>, f64, f64, f64, f64) {
        let mut random = self.root.from_hash_of("minecraft:terrain");
        let blended = BlendedNoise263::new(
            xz_scale,
            y_scale,
            xz_factor,
            y_factor,
            smear_scale_multiplier,
            &mut random,
        );
        let min_stack = Arc::new(Noise263::Stack(Box::new(blended.min_limit)));
        let max_stack = Arc::new(Noise263::Stack(Box::new(blended.max_limit)));
        let main = Arc::new(Noise263::Stack(Box::new(blended.main)));
        let xz_multiplier = 684.412 * xz_scale;
        let y_multiplier = 684.412 * y_scale;
        (
            min_stack,
            max_stack,
            main,
            xz_multiplier,
            y_multiplier,
            xz_factor,
            y_factor,
        )
    }
}

// ---------------------------------------------------------------- sampler impls

impl DfSam263 {
    #[inline]
    pub fn sample_volume(&self, ctx: &mut SamplerCtx263, out: &mut Vec<f32>, vol: &DensityVolume) {
        if !PROF_ON_263.load(std::sync::atomic::Ordering::Relaxed) {
            // hot path: single dispatch, no wrapper overhead
            return self.sample_volume_inner(ctx, out, vol);
        }
        let t0 = prof_now();
        let child_before = PROF_CHILD_T.with(|c| c.get());
        PROF_CHILD_T.with(|c| c.set(0));
        self.sample_volume_inner(ctx, out, vol);
        let total = prof_now() - t0;
        let child = PROF_CHILD_T.with(|c| c.get());
        PROF_KINDS[self.prof_kind()].fetch_add(total - child, std::sync::atomic::Ordering::Relaxed);
        PROF_CHILD_T.with(|c| c.set(child_before + total));
    }

    fn sample_volume_inner(&self, ctx: &mut SamplerCtx263, out: &mut Vec<f32>, vol: &DensityVolume) {
        match self {
            DfSam263::Constant(c) => out.fill(*c),
            DfSam263::Beard => ctx.beard.fill_volume(vol, out),
            DfSam263::Noise {
                noise,
                xz_scale,
                y_scale,
            } => {
                // NoiseFunction.Sampler volume: fill(0) then addToVolume(amplitude*get).
                // addToVolume fills index-order per point; emulate directly.
                // NOTE: the 8-wide AVX2 kernel (get_batch8) measured 2x SLOWER
                // than this scalar loop — perlin is lookup-bound (9 dependent
                // p_adj table reads per point), the SIMD arithmetic does not
                // pay for the per-lane prep. A column-state kernel (hoist the
                // x/z lattice + hashes per column, like the legacy
                // noise_col4 kernels) is the future direction; the batch
                // kernel + bit-exact tests stay in n263.rs for that work.
                if *y_scale == 0.0 {
                    let nf_t = if PROF_ON_263.load(std::sync::atomic::Ordering::Relaxed) {
                        prof_now()
                    } else {
                        0
                    };
                    // 2D noise (cache_2d semantics): the sampled y is
                    // block_y(y)*0.0 = ±0.0 for EVERY row of a column — the
                    // same value by construction (sign-of-zero only; every
                    // downstream comparison treats them equal). Evaluate
                    // once per (x,z) column, broadcast over y — vanilla's
                    // Cache2D turns 49 redundant perlin evals per column
                    // into 1, the same way. Under ctx.vv the per-point
                    // evaluation must reproduce PerlinNoise.addToVolume's
                    // split gradient dots (the live biome pipeline's
                    // arithmetic), not the scalar get() chain.
                    let by0 = vol.block_y(0) as f64 * y_scale;
                    let mut index = 0usize;
                    for z in 0..vol.size_z {
                        let bz = vol.block_z(z);
                        for x in 0..vol.size_x {
                            let bx = vol.block_x(x);
                            let v = if ctx.vv {
                                match &**noise {
                                    N263::Normal(n) => {
                                        let mut acc = 0.0f32;
                                        let mut vv_ok = true;
                                        for (layer, freq, amp) in &n.stack.layers {
                                            match layer {
                                                Noise263::Perlin(p) => {
                                                    acc += amp * perlin263_get_vv(
                                                        &p.p_adj,
                                                        bx as f64 * xz_scale * freq,
                                                        by0 * freq,
                                                        bz as f64 * xz_scale * freq,
                                                        p.base.offset_x,
                                                        p.base.offset_y,
                                                        p.base.offset_z,
                                                        None,
                                                    );
                                                }
                                                Noise263::Smeared(s) => {
                                                    acc += amp * perlin263_get_vv(
                                                        &s.perlin.p_adj,
                                                        bx as f64 * xz_scale * freq,
                                                        by0 * freq,
                                                        bz as f64 * xz_scale * freq,
                                                        s.perlin.base.offset_x,
                                                        s.perlin.base.offset_y,
                                                        s.perlin.base.offset_z,
                                                        Some(s.fudge_y_scale),
                                                    );
                                                }
                                                _ => {
                                                    vv_ok = false;
                                                    break;
                                                }
                                            }
                                        }
                                        if vv_ok { acc } else {
                                            noise.get(
                                                bx as f64 * xz_scale,
                                                by0,
                                                bz as f64 * xz_scale,
                                            )
                                        }
                                    }
                                    _ => noise.get(
                                        bx as f64 * xz_scale,
                                        by0,
                                        bz as f64 * xz_scale,
                                    ),
                                }
                            } else {
                                noise.get(bx as f64 * xz_scale, by0, bz as f64 * xz_scale)
                            };
                            for _y in 0..vol.size_y {
                                out[index] = v;
                                index += 1;
                            }
                        }
                    }
                    if nf_t != 0 {
                        PROF_NF_NOISE2D_NS
                            .fetch_add(prof_now() - nf_t, std::sync::atomic::Ordering::Relaxed);
                        PROF_NF_NOISE2D_CALLS.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                    }
                } else {
                    let nf3_t = if PROF_ON_263.load(std::sync::atomic::Ordering::Relaxed) {
                        prof_now()
                    } else {
                        0
                    };
                    // 3D: column kernels (per-column hoisted x/z prologue,
                    // bit-exact vs the plain loop); plain per-point fallback
                    // for Smeared/nested-stack shapes. ctx.vv routes to the
                    // vanilla-addToVolume kernels (the biome grid's target
                    // semantics).
                    let filled = match &**noise {
                        N263::Normal(n) => {
                            if ctx.vv {
                                stack263_fill_col_vv(
                                    &n.stack.layers,
                                    out,
                                    vol,
                                    &|b| b as f64 * xz_scale,
                                    &|b| b as f64 * y_scale,
                                    &|b| b as f64 * xz_scale,
                                )
                            } else {
                                stack263_fill_col(
                                    &n.stack.layers,
                                    out,
                                    vol,
                                    &|b| b as f64 * xz_scale,
                                    &|b| b as f64 * y_scale,
                                    &|b| b as f64 * xz_scale,
                                )
                            }
                        }
                        // N263::Plain is never constructed by the factory;
                        // anything but a Normal stack takes the plain path.
                        _ => false,
                    };
                    if !filled {
                        PROF_NF_NOISE3D_FB.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                        noise_plain_fill(noise, out, vol, *xz_scale, *y_scale);
                    }
                    if nf3_t != 0 {
                        PROF_NF_NOISE3D_NS
                            .fetch_add(prof_now() - nf3_t, std::sync::atomic::Ordering::Relaxed);
                        PROF_NF_NOISE3D_CALLS.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                    }
                }
            }
            DfSam263::ShiftedXz {
                shift_x,
                shift_z,
                noise,
                xz_scale,
                y_scale,
            } => {
                let nf_t = if PROF_ON_263.load(std::sync::atomic::Ordering::Relaxed) {
                    prof_now()
                } else {
                    0
                };
                shift_x.sample_volume(ctx, out, vol);
                let mut sz = ctx.scratch.acquire(vol.size());
                shift_z.sample_volume(ctx, &mut sz, vol);
                if *y_scale == 0.0 {
                    // 2D shifted noise (cache_2d semantics, see the Noise
                    // branch): the shift children of THIS tree are y-invariant
                    // by construction (router shift_x/shift_z wrap y_scale=0.0
                    // noises / the transposed ShiftB), so the y0 row carries
                    // the whole column. One noise.get per (x,z), broadcast.
                    let by0 = vol.block_y(0) as f64 * y_scale;
                    let mut index = 0usize;
                    for z in 0..vol.size_z {
                        let base_z = vol.block_z(z) as f64 * xz_scale;
                        for x in 0..vol.size_x {
                            let base_x = vol.block_x(x) as f64 * xz_scale;
                            let nx = base_x + out[index] as f64;
                            let nz = base_z + sz[index] as f64;
                            let v = noise.get(nx, by0, nz);
                            for _y in 0..vol.size_y {
                                out[index] = v;
                                index += 1;
                            }
                        }
                    }
                } else {
                let mut index = 0usize;
                for z in 0..vol.size_z {
                    let base_z = vol.block_z(z) as f64 * xz_scale;
                    for x in 0..vol.size_x {
                        let base_x = vol.block_x(x) as f64 * xz_scale;
                        for y in 0..vol.size_y {
                            let nx = base_x + out[index] as f64;
                            let ny = vol.block_y(y) as f64 * y_scale;
                            let nz = base_z + sz[index] as f64;
                            out[index] = noise.get(nx, ny, nz);
                            index += 1;
                        }
                    }
                }
                }
                ctx.scratch.release(sz);
                if nf_t != 0 {
                    PROF_NF_SHIFT_NS
                        .fetch_add(prof_now() - nf_t, std::sync::atomic::Ordering::Relaxed);
                    PROF_NF_SHIFT_CALLS.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                }
            }
            DfSam263::Binary { op, l, r, .. } => {
                l.sample_volume(ctx, out, vol);
                let mut rb = ctx.scratch.acquire(vol.size());
                r.sample_volume(ctx, &mut rb, vol);
                let vop = match op {
                    BinOp::Add => crate::vecf::V2::Add,
                    BinOp::Sub => crate::vecf::V2::Sub,
                    BinOp::Mul => crate::vecf::V2::Mul,
                    BinOp::Div => crate::vecf::V2::Div,
                    BinOp::Min => crate::vecf::V2::Min,
                    BinOp::Max => crate::vecf::V2::Max,
                };
                crate::vecf::map2(out, &rb, vop);
                ctx.scratch.release(rb);
            }
            DfSam263::ConstAdd { a, c } => {
                a.sample_volume(ctx, out, vol);
                crate::vecf::mapc(out, *c, crate::vecf::VC::CAdd);
            }
            DfSam263::ConstSub { c, a } => {
                a.sample_volume(ctx, out, vol);
                crate::vecf::mapc(out, *c, crate::vecf::VC::CSub);
            }
            DfSam263::ConstMul { a, c } => {
                a.sample_volume(ctx, out, vol);
                crate::vecf::mapc(out, *c, crate::vecf::VC::CMul);
            }
            DfSam263::ConstDiv { c, a } => {
                a.sample_volume(ctx, out, vol);
                crate::vecf::mapc(out, *c, crate::vecf::VC::CDiv);
            }
            DfSam263::ConstMin { a, c } => {
                a.sample_volume(ctx, out, vol);
                crate::vecf::mapc(out, *c, crate::vecf::VC::CMin);
            }
            DfSam263::ConstMax { a, c } => {
                a.sample_volume(ctx, out, vol);
                crate::vecf::mapc(out, *c, crate::vecf::VC::CMax);
            }
            DfSam263::Unary { op, a } => {
                a.sample_volume(ctx, out, vol);
                match op {
                    UnOp::Log => {
                        for v in out.iter_mut() {
                            *v = apply_unary(*op, *v);
                        }
                    }
                    UnOp::Abs => crate::vecf::map1(out, crate::vecf::V1::Abs),
                    UnOp::Square => crate::vecf::map1(out, crate::vecf::V1::Square),
                    UnOp::Cube => crate::vecf::map1(out, crate::vecf::V1::Cube),
                    UnOp::Sqrt => crate::vecf::map1(out, crate::vecf::V1::Sqrt),
                    UnOp::HalfNegative => crate::vecf::map1(out, crate::vecf::V1::HalfNegative),
                    UnOp::QuarterNegative => {
                        crate::vecf::map1(out, crate::vecf::V1::QuarterNegative)
                    }
                    UnOp::Reciprocal => crate::vecf::map1(out, crate::vecf::V1::Reciprocal),
                    UnOp::Negate => crate::vecf::map1(out, crate::vecf::V1::Negate),
                    UnOp::Squeeze => crate::vecf::map1(out, crate::vecf::V1::Squeeze),
                    UnOp::Sign => crate::vecf::map1(out, crate::vecf::V1::Sign),
                }
            }
            DfSam263::Clamp { a, min, max } => {
                a.sample_volume(ctx, out, vol);
                crate::vecf::clamp(out, *min, *max);
            }
            DfSam263::Lerp {
                alpha,
                first,
                second,
            } => {
                alpha.sample_volume(ctx, out, vol);
                let mut fb = ctx.scratch.acquire(vol.size());
                first.sample_volume(ctx, &mut fb, vol);
                let mut sb = ctx.scratch.acquire(vol.size());
                second.sample_volume(ctx, &mut sb, vol);
                crate::vecf::lerp3(out, &fb, &sb);
                ctx.scratch.release(sb);
                ctx.scratch.release(fb);
            }
            DfSam263::LerpConstFirst {
                alpha,
                first,
                second,
            } => {
                alpha.sample_volume(ctx, out, vol);
                let mut sb = ctx.scratch.acquire(vol.size());
                second.sample_volume(ctx, &mut sb, vol);
                crate::vecf::lerp_cf(out, *first, &sb);
                ctx.scratch.release(sb);
            }
            DfSam263::LerpConstSecond {
                alpha,
                first,
                second,
            } => {
                alpha.sample_volume(ctx, out, vol);
                let mut fb = ctx.scratch.acquire(vol.size());
                first.sample_volume(ctx, &mut fb, vol);
                crate::vecf::lerp_cs(out, &fb, *second);
                ctx.scratch.release(fb);
            }
            DfSam263::PowConstBase { base, exp } => {
                exp.sample_volume(ctx, out, vol);
                for v in out.iter_mut() {
                    *v = (*base).powf(*v as f64) as f32;
                }
            }
            DfSam263::PowConstExp { a, exp } => {
                a.sample_volume(ctx, out, vol);
                for v in out.iter_mut() {
                    *v = (*v as f64).powf(*exp) as f32;
                }
            }
            DfSam263::Pow { a, b } => {
                a.sample_volume(ctx, out, vol);
                let mut bb = ctx.scratch.acquire(vol.size());
                b.sample_volume(ctx, &mut bb, vol);
                for i in 0..out.len() {
                    out[i] = (out[i] as f64).powf(bb[i] as f64) as f32;
                }
                ctx.scratch.release(bb);
            }
            DfSam263::RoundInt { ty, a } => {
                a.sample_volume(ctx, out, vol);
                crate::vecf::round_ty(
                    out,
                    match ty {
                        RoundType::Floor => crate::vecf::RType::Floor,
                        RoundType::Round => crate::vecf::RType::Round,
                        RoundType::Ceil => crate::vecf::RType::Ceil,
                        RoundType::Truncate => crate::vecf::RType::Truncate,
                    },
                );
            }
            DfSam263::Round { ty, a, mul } => {
                a.sample_volume(ctx, out, vol);
                let mut mb = ctx.scratch.acquire(vol.size());
                mul.sample_volume(ctx, &mut mb, vol);
                crate::vecf::round_mul(
                    out,
                    &mb,
                    match ty {
                        RoundType::Floor => crate::vecf::RType::Floor,
                        RoundType::Round => crate::vecf::RType::Round,
                        RoundType::Ceil => crate::vecf::RType::Ceil,
                        RoundType::Truncate => crate::vecf::RType::Truncate,
                    },
                );
                ctx.scratch.release(mb);
            }
            DfSam263::RangeChoice {
                a,
                min,
                max,
                in_range,
                out_of_range,
            } => {
                in_range.sample_volume(ctx, out, vol);
                let mut ib = ctx.scratch.acquire(vol.size());
                a.sample_volume(ctx, &mut ib, vol);
                let mut ob = ctx.scratch.acquire(vol.size());
                out_of_range.sample_volume(ctx, &mut ob, vol);
                for i in 0..out.len() {
                    let v = ib[i];
                    if !(v >= *min && v < *max) {
                        out[i] = ob[i];
                    }
                }
                ctx.scratch.release(ob);
                ctx.scratch.release(ib);
            }
            DfSam263::RangeChoiceConst {
                a,
                min,
                max,
                in_v,
                out_v,
            } => {
                a.sample_volume(ctx, out, vol);
                for v in out.iter_mut() {
                    *v = if *v >= *min && *v < *max { *in_v } else { *out_v };
                }
            }
            DfSam263::IntervalSelect {
                a,
                thresholds,
                branches,
            } => {
                a.sample_volume(ctx, out, vol);
                let mut bufs = Vec::with_capacity(branches.len());
                for b in branches {
                    let mut bb = ctx.scratch.acquire(vol.size());
                    b.sample_volume(ctx, &mut bb, vol);
                    bufs.push(bb);
                }
                for i in 0..out.len() {
                    let input = out[i];
                    let mut idx = branches.len() - 1;
                    for (ti, t) in thresholds.iter().enumerate() {
                        if input < *t {
                            idx = ti;
                            break;
                        }
                    }
                    out[i] = bufs[idx][i];
                }
                for bb in bufs {
                    ctx.scratch.release(bb);
                }
            }
            DfSam263::Cache { id, a } => {
                ctx.sample_volume_cached(*id, a, out, vol);
            }
            DfSam263::FlatCache { a } => {
                // 1.21.8 FlatCache volume walk: one corner eval per 4x4 cell,
                // broadcast over the cell's whole y column (the value pre-image
                // is the corner, y=0).
                let mut index = 0usize;
                for z in 0..vol.size_z {
                    for x in 0..vol.size_x {
                        let cx = vol.block_x(x).div_euclid(4) * 4;
                        let cz = vol.block_z(z).div_euclid(4) * 4;
                        let v = a.sample_value(ctx, cx, 0, cz);
                        for _y in 0..vol.size_y {
                            out[index] = v;
                            index += 1;
                        }
                    }
                }
            }
            DfSam263::Shifted {
                shift_x,
                shift_y,
                shift_z,
                noise,
                xz_scale,
                y_scale,
            } => {
                // 1.21.8 ShiftedNoise full form over the volume. The shift
                // children sample at the BLOCK point (they are cheap trees:
                // constants or 2D noises), so scalar per-point evals keep the
                // code simple and exact; the noise get is the hot term.
                shift_x.sample_volume(ctx, out, vol);
                let mut syb = ctx.scratch.acquire(vol.size());
                shift_y.sample_volume(ctx, &mut syb, vol);
                let mut szb = ctx.scratch.acquire(vol.size());
                shift_z.sample_volume(ctx, &mut szb, vol);
                let mut index = 0usize;
                for z in 0..vol.size_z {
                    for x in 0..vol.size_x {
                        for y in 0..vol.size_y {
                            let sx = out[index] as f64;
                            let sy = syb[index] as f64;
                            let sz = szb[index] as f64;
                            out[index] = noise.get(
                                (vol.block_x(x) as f64 + sx) * xz_scale,
                                (vol.block_y(y) as f64 + sy) * y_scale,
                                (vol.block_z(z) as f64 + sz) * xz_scale,
                            );
                            index += 1;
                        }
                    }
                }
                ctx.scratch.release(syb);
                ctx.scratch.release(szb);
            }
            DfSam263::WeirdScaled { noise, type_2, a } => {
                // input volume -> per-point mapper table -> noise at (p/d),
                // value = d*|noise| (the legacy batch form, scalar here).
                a.sample_volume(ctx, out, vol);
                for index in 0..out.len() {
                    let v = out[index] as f64;
                    let d = if *type_2 {
                        if v < -0.75 {
                            0.5
                        } else if v < -0.5 {
                            0.75
                        } else if v < 0.5 {
                            1.0
                        } else if v < 0.75 {
                            2.0
                        } else {
                            3.0
                        }
                    } else {
                        if v < -0.5 {
                            0.75
                        } else if v < 0.0 {
                            1.0
                        } else if v < 0.5 {
                            1.5
                        } else {
                            2.0
                        }
                    };
                    let sy = vol.size_y as usize;
                    let sxz = vol.size_x as usize;
                    let y = index % sy;
                    let rest = index / sy;
                    let x = rest % sxz;
                    let z = rest / sxz;
                    let nv = noise.get(
                        vol.block_x(x as i32) as f64 / d,
                        vol.block_y(y as i32) as f64 / d,
                        vol.block_z(z as i32) as f64 / d,
                    );
                    out[index] = (d * (nv as f64).abs()) as f32;
                }
            }
            DfSam263::SliceX { a, x } => slice_volume_axis(a, ctx, out, vol, Axis::X, *x),
            DfSam263::SliceY { a, y } => slice_volume_axis(a, ctx, out, vol, Axis::Y, *y),
            DfSam263::SliceZ { a, z } => slice_volume_axis(a, ctx, out, vol, Axis::Z, *z),
            DfSam263::SliceXz { a, x, z } => {
                if vol.size_x == 1 && vol.size_z == 1 && vol.min_x == *x && vol.min_z == *z {
                    a.sample_volume(ctx, out, vol);
                } else {
                    let input_volume = DensityVolume {
                        size_x: 1,
                        size_y: vol.size_y,
                        size_z: 1,
                        min_x: *x,
                        min_y: vol.min_y,
                        min_z: *z,
                        step_x: vol.step_x,
                        step_y: vol.step_y,
                        step_z: vol.step_z,
                    };
                    let mut ib = ctx.scratch.acquire(input_volume.size());
                    a.sample_volume(ctx, &mut ib, &input_volume);
                    for yy in 0..vol.size_y {
                        let input = ib[input_volume.index_unchecked(0, yy, 0)];
                        let mut index = vol.index_unchecked(0, yy, 0);
                        for _z in 0..vol.size_z {
                            for _x in 0..vol.size_x {
                                out[index] = input;
                                index += vol.size_y as usize;
                            }
                        }
                    }
                    ctx.scratch.release(ib);
                }
            }
            DfSam263::Gradient {
                axis,
                tiling,
                from_coord,
                aux,
                from_value,
                factor,
            } => {
                let compute = |coordinate: i32| -> f32 {
                    match tiling {
                        Tiling::ClampToEdge => {
                            let clamped = coordinate.clamp((*from_coord).min(*aux), (*from_coord).max(*aux));
                            *from_value + (clamped - *from_coord) as f32 * *factor
                        }
                        Tiling::Repeat => {
                            let range = *aux;
                            let rel = coordinate - *from_coord;
                            *from_value + floor_mod(rel, range) as f32 * *factor
                        }
                        Tiling::MirroredRepeat => {
                            let range = *aux;
                            let rel = coordinate - *from_coord;
                            let tile_index = floor_div(rel, range);
                            let local = rel - tile_index * range;
                            if tile_index & 1 == 0 {
                                *from_value + local as f32 * *factor
                            } else {
                                *from_value + (range - local) as f32 * *factor
                            }
                        }
                    }
                };
                match axis {
                    Axis::X => {
                        for x in 0..vol.size_x {
                            let value = compute(vol.block_x(x));
                            for z in 0..vol.size_z {
                                let base = vol.index_unchecked(x, 0, z);
                                for yy in 0..vol.size_y {
                                    out[base + yy as usize] = value;
                                }
                            }
                        }
                    }
                    Axis::Y => {
                        for y in 0..vol.size_y {
                            let value = compute(vol.block_y(y));
                            for z in 0..vol.size_z {
                                for x in 0..vol.size_x {
                                    out[vol.index_unchecked(x, y, z)] = value;
                                }
                            }
                        }
                    }
                    Axis::Z => {
                        for z in 0..vol.size_z {
                            let value = compute(vol.block_z(z));
                            let base = vol.index_unchecked(0, 0, z);
                            let span = (vol.size_x * vol.size_y) as usize;
                            for i in 0..span {
                                out[base + i] = value;
                            }
                        }
                    }
                }
            }
            DfSam263::Interpolated {
                a,
                cell_xz,
                cell_y,
                inv_xz,
                inv_y,
            } => interpolated_volume(a, ctx, out, vol, *cell_xz, *cell_y, *inv_xz, *inv_y),
            DfSam263::FindTopSurface {
                density,
                upper_bound,
                lower_bound,
                cell_height,
            } => {
                // compileSampler wraps this sampler in YSampler(0): evaluate at y=0
                // slice and broadcast across every Y row of the requested volume.
                let slice = DensityVolume {
                    size_x: vol.size_x,
                    size_y: 1,
                    size_z: vol.size_z,
                    min_x: vol.min_x,
                    min_y: 0,
                    min_z: vol.min_z,
                    step_x: vol.step_x,
                    step_y: 1,
                    step_z: vol.step_z,
                };
                let mut sb = ctx.scratch.acquire(slice.size());
                upper_bound.sample_volume(ctx, &mut sb, &slice);
                if ft_batch_enabled() {
                    // cont-192 pack-column batch: the per-column top-down probe
                    // walk becomes ONE volume walk per column (1 x n x 1,
                    // y-stride = cell_height). The 2D/y-invariant subtrees
                    // broadcast along the probe column instead of re-walking
                    // per probe (the pack initial_density scan was 49 full
                    // point-walks per quart column — 7+ ms/ch on canyon
                    // regions). Point semantics preserved: the probes are
                    // cell-aligned (stride == cell_height), so interpolated
                    // children resolve on their own lattice corners either way.
                    let mut index = 0usize;
                    for z in 0..slice.size_z {
                        for x in 0..slice.size_x {
                            let ub = sb[index];
                            sb[index] = find_surface_from_batched(
                                density, ctx, slice.block_x(x), slice.block_z(z), ub,
                                *lower_bound, *cell_height,
                            ) as f32;
                            index += 1;
                        }
                    }
                } else {
                    let mut index = 0usize;
                    for z in 0..slice.size_z {
                        for x in 0..slice.size_x {
                            let ub = sb[index];
                            sb[index] = find_surface_from(
                                density, ctx, slice.block_x(x), slice.block_z(z), ub, *lower_bound, *cell_height,
                            ) as f32;
                            index += 1;
                        }
                    }
                }
                // broadcast rows (y fastest)
                let mut i = 0usize;
                for _z in 0..vol.size_z {
                    for _x in 0..vol.size_x {
                        let value = sb[vol.size_x as usize * _z as usize + _x as usize];
                        for _y in 0..vol.size_y {
                            out[i] = value;
                            i += 1;
                        }
                    }
                }
                ctx.scratch.release(sb);
            }
            DfSam263::BlendDensity { a } => a.sample_volume(ctx, out, vol),
            DfSam263::ShiftB { noise } => {
                let nf_t = if PROF_ON_263.load(std::sync::atomic::Ordering::Relaxed) {
                    prof_now()
                } else {
                    0
                };
                // Transposed volume: thin (sizeZ, sizeX, 1) buffer at (minZ, minX, 0).
                let transposed = DensityVolume {
                    size_x: vol.size_z,
                    size_y: vol.size_x,
                    size_z: 1,
                    min_x: vol.min_z,
                    min_y: vol.min_x,
                    min_z: 0,
                    step_x: vol.step_z,
                    step_y: vol.step_x,
                    step_z: 1,
                };
                let mut tb = ctx.scratch.acquire(transposed.size());
                tb.fill(0.0);
                let mut index = 0usize;
                for z in 0..transposed.size_z {
                    for x in 0..transposed.size_x {
                        for y in 0..transposed.size_y {
                            let bx = transposed.block_x(x) as f64 * 0.25;
                            let by = transposed.block_y(y) as f64 * 0.25;
                            let bz = transposed.block_z(z) as f64;
                            tb[index] += 4.0f32 * noise.get(bx, by, bz);
                            index += 1;
                        }
                    }
                }
                for z in 0..vol.size_z {
                    for x in 0..vol.size_x {
                        let value = tb[transposed.index_unchecked(z, x, 0)];
                        let base = vol.index_unchecked(x, 0, z);
                        for yy in 0..vol.size_y {
                            out[base + yy as usize] = value;
                        }
                    }
                }
                ctx.scratch.release(tb);
                if nf_t != 0 {
                    PROF_NF_SHIFTB_NS
                        .fetch_add(prof_now() - nf_t, std::sync::atomic::Ordering::Relaxed);
                    PROF_NF_SHIFTB_CALLS.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                }
            }
            DfSam263::Blended {
                min_stack,
                max_stack,
                main_stack,
                xz_multiplier,
                y_multiplier,
                main_xz_div,
                main_y_div,
            } => {
                let nf_t = if PROF_ON_263.load(std::sync::atomic::Ordering::Relaxed) {
                    prof_now()
                } else {
                    0
                };
                // 26.3 compiled BlendedNoise = NoiseFunction.Samplers: the z
                // coordinate is scaled by xzMultiplier (NOT bare z). Column
                // kernels for the three stacks (min/max at (bx, yv, bz),
                // main at the divided coords), then the per-point blend with
                // the exact short-circuit semantics. Plain per-point
                // fallback when a stack needs it (Smeared / nested).
                let ok = blended_col_fill(
                    min_stack,
                    max_stack,
                    main_stack,
                    *xz_multiplier,
                    *y_multiplier,
                    *main_xz_div,
                    *main_y_div,
                    out,
                    vol,
                );
                if !ok {
                    blended_plain_fill(
                        min_stack,
                        max_stack,
                        main_stack,
                        *xz_multiplier,
                        *y_multiplier,
                        *main_xz_div,
                        *main_y_div,
                        out,
                        vol,
                    );
                }
                if nf_t != 0 {
                    PROF_NF_BLEND_NS
                        .fetch_add(prof_now() - nf_t, std::sync::atomic::Ordering::Relaxed);
                    PROF_NF_BLEND_CALLS.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                }
            }
            DfSam263::Spline {
                coord,
                locations,
                derivatives,
                values,
            } => {
                // BufferSplineInput: slot 0 = root coordinate, DFS pre-order slots.
                let mut coords: Vec<SamRef> = Vec::new();
                coords.push(coord.clone());
                for v in values {
                    v.collect_coords(&mut coords);
                }
                let mut coord_bufs: Vec<Vec<f32>> = Vec::with_capacity(coords.len());
                for c in &coords {
                    let mut b = ctx.scratch.acquire(vol.size());
                    c.sample_volume(ctx, &mut b, vol);
                    coord_bufs.push(b);
                }
                if std::env::var("CRUS_SPLINE_DEBUG").is_ok() {
                    let mut maxslot = 0usize;
                    fn maxs(v: &SplineRef, m: &mut usize) {
                        if let SplineRef::Multi { coord_slot, values: nested, .. } = v {
                            *m = (*m).max(*coord_slot);
                            for n in nested { maxs(n, m); }
                        }
                    }
                    for v in values { maxs(v, &mut maxslot); }
                    eprintln!(
                        "[spline-debug] node={:p} coords={} maxslot={} vol=({},{},{})",
                        locations.as_ptr(), coords.len(), maxslot, vol.size_x, vol.size_y, vol.size_z
                    );
                    if coords.len() <= maxslot {
                        eprintln!("[spline-debug] *** BROKEN NODE TREE ***");
                        fn dumpv(v: &SplineRef, d: usize, out: &mut Vec<String>) {
                            match v {
                                SplineRef::Constant(_) => out.push(format!("{}const", "  ".repeat(d))),
                                SplineRef::Multi { coord_slot, values: nested, .. } => {
                                    out.push(format!("{}multi slot={coord_slot}", "  ".repeat(d)));
                                    for n in nested { dumpv(n, d + 1, out); }
                                }
                            }
                        }
                        let mut lines = Vec::new();
                        for v in values { dumpv(v, 1, &mut lines); }
                        for l in lines.iter().take(70) { eprintln!("[spline-debug] {}", l); }
                    }
                }
                for i in 0..out.len() {
                    let input = coord_bufs[0][i];
                    out[i] = spline_sample_vol(locations, derivatives, values, &coord_bufs, i, input);
                }
                for b in coord_bufs {
                    ctx.scratch.release(b);
                }
            }
        }
    }

    pub fn sample_value(&self, ctx: &mut SamplerCtx263, x: i32, y: i32, z: i32) -> f32 {
        match self {
            DfSam263::Constant(c) => *c,
            DfSam263::Beard => ctx.beard.sample_value(x, y, z),
            DfSam263::Noise {
                noise,
                xz_scale,
                y_scale,
            } => noise.get(x as f64 * xz_scale, y as f64 * y_scale, z as f64 * xz_scale),
            DfSam263::ShiftedXz {
                shift_x,
                shift_z,
                noise,
                xz_scale,
                y_scale,
            } => {
                let nx = x as f64 * xz_scale + shift_x.sample_value(ctx, x, y, z) as f64;
                let ny = y as f64 * y_scale;
                let nz = z as f64 * xz_scale + shift_z.sample_value(ctx, x, y, z) as f64;
                noise.get(nx, ny, nz)
            }
            DfSam263::Binary { op, l, r, r_bound } => {
                let lv = l.sample_value(ctx, x, y, z);
                match op {
                    BinOp::Add => lv + r.sample_value(ctx, x, y, z),
                    BinOp::Sub => lv - r.sample_value(ctx, x, y, z),
                    BinOp::Mul => {
                        if lv == 0.0 {
                            0.0
                        } else {
                            lv * r.sample_value(ctx, x, y, z)
                        }
                    }
                    BinOp::Div => {
                        if lv == 0.0 {
                            0.0
                        } else {
                            lv / r.sample_value(ctx, x, y, z)
                        }
                    }
                    BinOp::Min => {
                        if lv <= *r_bound {
                            lv
                        } else {
                            mth_f32_min(lv, r.sample_value(ctx, x, y, z))
                        }
                    }
                    BinOp::Max => {
                        if lv >= *r_bound {
                            lv
                        } else {
                            mth_f32_max(lv, r.sample_value(ctx, x, y, z))
                        }
                    }
                }
            }
            DfSam263::ConstAdd { a, c } => a.sample_value(ctx, x, y, z) + *c,
            DfSam263::ConstSub { c, a } => *c - a.sample_value(ctx, x, y, z),
            DfSam263::ConstMul { a, c } => a.sample_value(ctx, x, y, z) * *c,
            DfSam263::ConstDiv { c, a } => *c / a.sample_value(ctx, x, y, z),
            DfSam263::ConstMin { a, c } => mth_f32_min(a.sample_value(ctx, x, y, z), *c),
            DfSam263::ConstMax { a, c } => mth_f32_max(a.sample_value(ctx, x, y, z), *c),
            DfSam263::Unary { op, a } => apply_unary(*op, a.sample_value(ctx, x, y, z)),
            DfSam263::Clamp { a, min, max } => mth_clamp(a.sample_value(ctx, x, y, z), *min, *max),
            DfSam263::Lerp {
                alpha,
                first,
                second,
            } => {
                let a = alpha.sample_value(ctx, x, y, z);
                if a == 0.0 {
                    first.sample_value(ctx, x, y, z)
                } else if a == 1.0 {
                    second.sample_value(ctx, x, y, z)
                } else {
                    let f = first.sample_value(ctx, x, y, z);
                    let s = second.sample_value(ctx, x, y, z);
                    mth_lerp(a, f, s)
                }
            }
            DfSam263::LerpConstFirst {
                alpha,
                first,
                second,
            } => {
                let a = alpha.sample_value(ctx, x, y, z);
                if a == 0.0 {
                    *first
                } else if a == 1.0 {
                    second.sample_value(ctx, x, y, z)
                } else {
                    mth_lerp(a, *first, second.sample_value(ctx, x, y, z))
                }
            }
            DfSam263::LerpConstSecond {
                alpha,
                first,
                second,
            } => {
                let a = alpha.sample_value(ctx, x, y, z);
                if a == 0.0 {
                    first.sample_value(ctx, x, y, z)
                } else if a == 1.0 {
                    *second
                } else {
                    mth_lerp(a, first.sample_value(ctx, x, y, z), *second)
                }
            }
            DfSam263::PowConstBase { base, exp } => (*base).powf(exp.sample_value(ctx, x, y, z) as f64) as f32,
            DfSam263::PowConstExp { a, exp } => (a.sample_value(ctx, x, y, z) as f64).powf(*exp) as f32,
            DfSam263::Pow { a, b } => (a.sample_value(ctx, x, y, z) as f64)
                .powf(b.sample_value(ctx, x, y, z) as f64) as f32,
            DfSam263::RoundInt { ty, a } => apply_round(*ty, a.sample_value(ctx, x, y, z)),
            DfSam263::Round { ty, a, mul } => {
                let input = a.sample_value(ctx, x, y, z);
                let m = mul.sample_value(ctx, x, y, z);
                if m == 0.0 {
                    input
                } else {
                    apply_round(*ty, input / m) * m
                }
            }
            DfSam263::RangeChoice {
                a,
                min,
                max,
                in_range,
                out_of_range,
            } => {
                let v = a.sample_value(ctx, x, y, z);
                if v >= *min && v < *max {
                    in_range.sample_value(ctx, x, y, z)
                } else {
                    out_of_range.sample_value(ctx, x, y, z)
                }
            }
            DfSam263::RangeChoiceConst {
                a,
                min,
                max,
                in_v,
                out_v,
            } => {
                let v = a.sample_value(ctx, x, y, z);
                if v >= *min && v < *max {
                    *in_v
                } else {
                    *out_v
                }
            }
            DfSam263::IntervalSelect {
                a,
                thresholds,
                branches,
            } => {
                let input = a.sample_value(ctx, x, y, z);
                let mut idx = branches.len() - 1;
                for (ti, t) in thresholds.iter().enumerate() {
                    if input < *t {
                        idx = ti;
                        break;
                    }
                }
                branches[idx].sample_value(ctx, x, y, z)
            }
            DfSam263::Cache { id, a } => ctx.sample_value_cached(*id, a, x, y, z),
            DfSam263::FlatCache { a } => {
                // 1.21.8 FlatCache: the value pre-image is the CELL CORNER
                // (floorDiv(coord,4)*4, y=0) — identical for every point of
                // the cell, so the per-call recompute is pure-function cheap.
                // cont-196: NOT cheap for pack-scale flat subtrees (the
                // aquifer surface scan re-walks the same corner subtree 49x
                // per probe column). The ctx memo returns identical bits:
                // pure function of (node, corner).
                let cx = x.div_euclid(4) * 4;
                let cz = z.div_euclid(4) * 4;
                let key = (std::sync::Arc::as_ptr(a) as u64, cx, cz);
                if let Some(&v) = ctx.flat_memo.get(&key) {
                    return v;
                }
                let v = a.sample_value(ctx, cx, 0, cz);
                ctx.flat_memo.insert(key, v);
                v
            }
            DfSam263::Shifted {
                shift_x,
                shift_y,
                shift_z,
                noise,
                xz_scale,
                y_scale,
            } => {
                // 1.21.8 ShiftedNoise full form.
                let sx = shift_x.sample_value(ctx, x, y, z) as f64;
                let sy = shift_y.sample_value(ctx, x, y, z) as f64;
                let sz = shift_z.sample_value(ctx, x, y, z) as f64;
                noise.get(
                    (x as f64 + sx) * xz_scale,
                    (y as f64 + sy) * y_scale,
                    (z as f64 + sz) * xz_scale,
                )
            }
            DfSam263::WeirdScaled { noise, type_2, a } => {
                let v = a.sample_value(ctx, x, y, z) as f64;
                let d = if *type_2 {
                    if v < -0.75 {
                        0.5
                    } else if v < -0.5 {
                        0.75
                    } else if v < 0.5 {
                        1.0
                    } else if v < 0.75 {
                        2.0
                    } else {
                        3.0
                    }
                } else {
                    if v < -0.5 {
                        0.75
                    } else if v < 0.0 {
                        1.0
                    } else if v < 0.5 {
                        1.5
                    } else {
                        2.0
                    }
                };
                let nv = noise.get(
                    x as f64 / d,
                    y as f64 / d,
                    z as f64 / d,
                );
                (d * (nv as f64).abs()) as f32
            }
            DfSam263::SliceX { a, x: sx } => a.sample_value(ctx, *sx, y, z),
            DfSam263::SliceY { a, y: sy } => a.sample_value(ctx, x, *sy, z),
            DfSam263::SliceZ { a, z: sz } => a.sample_value(ctx, x, y, *sz),
            DfSam263::SliceXz { a, x: sx, z: sz } => a.sample_value(ctx, *sx, y, *sz),
            DfSam263::Gradient {
                axis,
                tiling,
                from_coord,
                aux,
                from_value,
                factor,
            } => {
                let coordinate = match axis {
                    Axis::X => x,
                    Axis::Y => y,
                    Axis::Z => z,
                };
                compute_gradient(*tiling, coordinate, *from_coord, *aux, *from_value, *factor)
            }
            DfSam263::Interpolated {
                a,
                cell_xz,
                cell_y,
                inv_xz: _,
                inv_y: _,
            } => interpolated_point(a, ctx, x, y, z, *cell_xz, *cell_y),
            DfSam263::FindTopSurface {
                density,
                upper_bound,
                lower_bound,
                cell_height,
            } => {
                let ub = upper_bound.sample_value(ctx, x, 0, z);
                find_surface_from(density, ctx, x, z, ub, *lower_bound, *cell_height) as f32
            }
            DfSam263::BlendDensity { a } => a.sample_value(ctx, x, y, z),
            DfSam263::ShiftB { noise } => {
                noise.get(z as f64 * 0.25, x as f64 * 0.25, 0.0) * 4.0
            }
            DfSam263::Blended {
                min_stack,
                max_stack,
                main_stack,
                xz_multiplier,
                y_multiplier,
                main_xz_div,
                main_y_div,
            } => {
                let min = min_stack.get(x as f64 * xz_multiplier, y as f64 * y_multiplier, z as f64 * xz_multiplier);
                let max = max_stack.get(x as f64 * xz_multiplier, y as f64 * y_multiplier, z as f64 * xz_multiplier);
                let main = main_stack.get(
                    x as f64 * xz_multiplier / main_xz_div,
                    y as f64 * y_multiplier / main_y_div,
                    z as f64 * xz_multiplier / main_xz_div,
                );
                let choice = mth_clamp(main + 0.5, 0.0, 1.0);
                if choice == 0.0 {
                    min
                } else if choice == 1.0 {
                    max
                } else {
                    mth_lerp(choice, min, max)
                }
            }
            DfSam263::Spline {
                coord,
                locations,
                derivatives,
                values,
            } => {
                let input = coord.sample_value(ctx, x, y, z);
                let mut point_cache: Vec<Option<f32>> = Vec::new();
                point_cache.push(Some(input));
                spline_sample_point(locations, derivatives, values, ctx, x, y, z, &mut point_cache, input)
            }
        }
    }
}

#[inline]
fn mth_f32_min(a: f32, b: f32) -> f32 {
    if a < b {
        a
    } else {
        b
    }
}

#[inline]
fn mth_f32_max(a: f32, b: f32) -> f32 {
    if a > b {
        a
    } else {
        b
    }
}

fn apply_unary(op: UnOp, v: f32) -> f32 {
    match op {
        UnOp::Abs => v.abs(),
        UnOp::Square => v * v,
        UnOp::Cube => v * v * v,
        UnOp::Sqrt => (v as f64).sqrt() as f32,
        UnOp::HalfNegative => {
            if v > 0.0 {
                v
            } else {
                v * 0.5
            }
        }
        UnOp::QuarterNegative => {
            if v > 0.0 {
                v
            } else {
                v * 0.25
            }
        }
        UnOp::Reciprocal => 1.0 / v,
        UnOp::Negate => -v,
        UnOp::Squeeze => {
            let clamped = mth_clamp(v, -1.0, 1.0);
            clamped / 2.0 - (clamped * clamped * clamped) / 24.0
        }
        UnOp::Log => (v as f64).ln() as f32,
        UnOp::Sign => {
            if v.is_nan() {
                f32::NAN
            } else if v == 0.0 {
                0.0
            } else if v > 0.0 {
                1.0
            } else {
                -1.0
            }
        }
    }
}

fn apply_round(ty: RoundType, v: f32) -> f32 {
    match ty {
        RoundType::Floor => (v as f64).floor() as f32,
        RoundType::Round => (v as f64).round() as f32, // Java Math.round(float): floor(v+0.5) via int; f64 round equals for in-range values
        RoundType::Ceil => (v as f64).ceil() as f32,
        RoundType::Truncate => {
            if v > 0.0 {
                (v as f64).floor() as f32
            } else {
                (v as f64).ceil() as f32
            }
        }
    }
}

fn compute_gradient(tiling: Tiling, coordinate: i32, from_coord: i32, aux: i32, from_value: f32, factor: f32) -> f32 {
    match tiling {
        Tiling::ClampToEdge => {
            let clamped = coordinate.clamp(from_coord.min(aux), from_coord.max(aux));
            from_value + (clamped - from_coord) as f32 * factor
        }
        Tiling::Repeat => from_value + floor_mod(coordinate - from_coord, aux) as f32 * factor,
        Tiling::MirroredRepeat => {
            let rel = coordinate - from_coord;
            let tile_index = floor_div(rel, aux);
            let local = rel - tile_index * aux;
            if tile_index & 1 == 0 {
                from_value + local as f32 * factor
            } else {
                from_value + (aux - local) as f32 * factor
            }
        }
    }
}

/// SliceFunction volume broadcast (X/Z thin-slice eval + broadcast; Y setRange).
fn slice_volume_axis(
    a: &DfSam263,
    ctx: &mut SamplerCtx263,
    out: &mut Vec<f32>,
    vol: &DensityVolume,
    axis: Axis,
    coord: i32,
) {
    match axis {
        Axis::X => {
            if vol.size_x == 1 && vol.min_x == coord {
                a.sample_volume(ctx, out, vol);
            } else {
                let input_volume = DensityVolume {
                    size_x: 1,
                    size_y: vol.size_y,
                    size_z: vol.size_z,
                    min_x: coord,
                    min_y: vol.min_y,
                    min_z: vol.min_z,
                    step_x: vol.step_x,
                    step_y: vol.step_y,
                    step_z: vol.step_z,
                };
                let mut ib = ctx.scratch.acquire(input_volume.size());
                a.sample_volume(ctx, &mut ib, &input_volume);
                let mut index = 0usize;
                for z in 0..vol.size_z {
                    for _x in 0..vol.size_x {
                        for y in 0..vol.size_y {
                            out[index] = ib[input_volume.index_unchecked(0, y, z)];
                            index += 1;
                        }
                    }
                }
                ctx.scratch.release(ib);
            }
        }
        Axis::Z => {
            if vol.size_z == 1 && vol.min_z == coord {
                a.sample_volume(ctx, out, vol);
            } else {
                let input_volume = DensityVolume {
                    size_x: vol.size_x,
                    size_y: vol.size_y,
                    size_z: 1,
                    min_x: vol.min_x,
                    min_y: vol.min_y,
                    min_z: coord,
                    step_x: vol.step_x,
                    step_y: vol.step_y,
                    step_z: vol.step_z,
                };
                let mut ib = ctx.scratch.acquire(input_volume.size());
                a.sample_volume(ctx, &mut ib, &input_volume);
                let mut index = 0usize;
                for _z in 0..vol.size_z {
                    for x in 0..vol.size_x {
                        for y in 0..vol.size_y {
                            out[index] = ib[input_volume.index_unchecked(x, y, 0)];
                            index += 1;
                        }
                    }
                }
                ctx.scratch.release(ib);
            }
        }
        Axis::Y => {
            if vol.size_y == 1 && vol.min_y == coord {
                a.sample_volume(ctx, out, vol);
            } else {
                let input_volume = DensityVolume {
                    size_x: vol.size_x,
                    size_y: 1,
                    size_z: vol.size_z,
                    min_x: vol.min_x,
                    min_y: coord,
                    min_z: vol.min_z,
                    step_x: vol.step_x,
                    step_y: vol.step_y,
                    step_z: vol.step_z,
                };
                let mut ib = ctx.scratch.acquire(input_volume.size());
                a.sample_volume(ctx, &mut ib, &input_volume);
                for z in 0..vol.size_z {
                    for x in 0..vol.size_x {
                        let input = ib[input_volume.index_unchecked(x, 0, z)];
                        let base = vol.index_unchecked(x, 0, z);
                        for yy in 0..vol.size_y {
                            out[base + yy as usize] = input;
                        }
                    }
                }
                ctx.scratch.release(ib);
            }
        }
    }
}

/// InterpolatedFunction.sampleWithBlockStep + fillCell (26.3, exact).
fn interpolated_volume(
    a_arc: &SamRef,
    ctx: &mut SamplerCtx263,
    out: &mut Vec<f32>,
    vol: &DensityVolume,
    cell_xz: i32,
    cell_y: i32,
    inv_xz: f32,
    inv_y: f32,
) {
    let a: &DfSam263 = a_arc;
    // Fastpath: aligned volume at cell step -> pass through.
    if (vol.step_x == cell_xz || vol.size_x == 1)
        && (vol.step_y == cell_y || vol.size_y == 1)
        && (vol.step_z == cell_xz || vol.size_z == 1)
        && floor_mod(vol.min_x, cell_xz) == 0
        && floor_mod(vol.min_y, cell_y) == 0
        && floor_mod(vol.min_z, cell_xz) == 0
    {
        // cont-196: thin lattice-aligned COLUMN probes (the aquifer-prefill
        // surface scan's 1 x n x 1 FindTopSurface probes) resolve on their
        // own lattice corners (the cont-192 batch note — a probe point IS a
        // cell corner, weights 0, value = the corner tree value), so their
        // points are cacheable under the SAME node key the full-grid fills
        // insert. Route them through the corner table: the fill's own 5x49x5
        // walk then lands as ~100% hits on the setup's warmed corners (the
        // probe positions are a superset of the chunk's cell-corner columns).
        // Misses fall back to the plain pass-through walk + insert (the same
        // box contract corner_grid_cached already provides). Kill-switch:
        // CRUS_CORNER_CACHE=0 keeps ctx.cc_gen at 0 -> bypass (below).
        if vol.size_x == 1
            && vol.size_z == 1
            && vol.step_y == cell_y
            && vol.size_y > 1
            && cc_cache_engaged(ctx)
        {
            let node_ptr = std::sync::Arc::as_ptr(a_arc) as u64;
            if corner_grid_cached(a_arc, ctx, ctx.cc_gen, node_ptr, out, vol) {
                PROF_CC_THIN_HIT.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                return;
            }
            a.sample_volume(ctx, out, vol);
            for iz in 0..vol.size_z {
                for ix in 0..vol.size_x {
                    for iy in 0..vol.size_y {
                        if let Some(pos) = pack_corner_pos(
                            vol.block_x(ix),
                            vol.block_y(iy),
                            vol.block_z(iz),
                        ) {
                            corner_insert(
                                ctx.cc_gen,
                                node_ptr,
                                pos,
                                out[vol.index_unchecked(ix, iy, iz)],
                            );
                        }
                    }
                }
            }
            PROF_CC_THIN_MISS.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
            return;
        }
        return a.sample_volume(ctx, out, vol);
    }
    debug_assert_eq!(vol.step_x, 1);
    debug_assert_eq!(vol.step_y, 1);
    debug_assert_eq!(vol.step_z, 1);
    let min_cell_x = floor_div(vol.min_x, cell_xz);
    let min_cell_y = floor_div(vol.min_y, cell_y);
    let min_cell_z = floor_div(vol.min_z, cell_xz);
    let max_cell_x = floor_div(vol.max_block_x(), cell_xz);
    let max_cell_y = floor_div(vol.max_block_y(), cell_y);
    let max_cell_z = floor_div(vol.max_block_z(), cell_xz);
    let cell_count_x = max_cell_x - min_cell_x + 1;
    let cell_count_y = max_cell_y - min_cell_y + 1;
    let cell_count_z = max_cell_z - min_cell_z + 1;
    let cell_volume = DensityVolume {
        size_x: if floor_mod(vol.max_block_x(), cell_xz) == 0 {
            cell_count_x
        } else {
            cell_count_x + 1
        },
        size_y: if floor_mod(vol.max_block_y(), cell_y) == 0 {
            cell_count_y
        } else {
            cell_count_y + 1
        },
        size_z: if floor_mod(vol.max_block_z(), cell_xz) == 0 {
            cell_count_z
        } else {
            cell_count_z + 1
        },
        min_x: min_cell_x * cell_xz,
        min_y: min_cell_y * cell_y,
        min_z: min_cell_z * cell_xz,
        step_x: cell_xz,
        step_y: cell_y,
        step_z: cell_xz,
    };

    let mut cell_buf = ctx.scratch.acquire(cell_volume.size());
    let prof_t = if PROF_ON_263.load(std::sync::atomic::Ordering::Relaxed) {
        prof_now()
    } else {
        0
    };
    // Cross-fill corner cache (cont-89): engage only when the ctx carries the
    // live generation stamp (fill paths stamp it; stale aux contexts bypass).
    // u64::MAX = test/bench sentinel — force engagement regardless of the
    // live generation (deterministic A/B in unit tests; never produced by
    // corner_live_stamp, which starts at 1).
    let cc_engaged = ctx.cc_gen == u64::MAX
        || (ctx.cc_gen != 0
            && ctx.cc_gen == CORNER_LIVE.load(std::sync::atomic::Ordering::Relaxed));
    // cont-202 ATTEMPT (REVERTED by AB): a per-fill bail latch after
    // CC_GRID_BAIL_LIMIT consecutive full-grid assist misses REGRESSED the
    // honest window (workers CPU +0.32 CPU-s, wall +0.09 ms/ch on the first
    // AB pair): the assist's success rate is not uniform per fill — a fill
    // with 3 hopeless volumes then 1 good one loses the sub-box recompute
    // and pays the full plain sample + full warm inserts instead, and that
    // costs MORE than the wasted probe passes saved. The miss-dominated
    // assist stays as-is; fastrange (below) is the kept part of this edit.
    let cached = cc_engaged
        && corner_grid_cached(
            a_arc,
            ctx,
            ctx.cc_gen,
            std::sync::Arc::as_ptr(a_arc) as u64,
            &mut cell_buf,
            &cell_volume,
        );
    if !cached {
        a.sample_volume(ctx, &mut cell_buf, &cell_volume);
        if cc_engaged {
            // Warm the cache: every corner of the grid is now exact.
            let node_ptr = std::sync::Arc::as_ptr(a_arc) as u64;
            for iz in 0..cell_volume.size_z {
                for ix in 0..cell_volume.size_x {
                    for iy in 0..cell_volume.size_y {
                        if let Some(pos) = pack_corner_pos(
                            cell_volume.block_x(ix),
                            cell_volume.block_y(iy),
                            cell_volume.block_z(iz),
                        ) {
                            corner_insert(
                                ctx.cc_gen,
                                node_ptr,
                                pos,
                                cell_buf[cell_volume.index_unchecked(ix, iy, iz)],
                            );
                        }
                    }
                }
            }
        }
    }
    if prof_t != 0 {
        PROF_INTERP_CELL.fetch_add(prof_now() - prof_t, std::sync::atomic::Ordering::Relaxed);
    }
    let prof_t2 = if PROF_ON_263.load(std::sync::atomic::Ordering::Relaxed) {
        prof_now()
    } else {
        0
    };

    let fill_done = std::cell::Cell::new(false);
    // Trilinear dispatch: the vanilla cell shape (4x8x4) at full alignment
    // fills a whole 4x4xz column block per cell — vectorize 16 (x,z) lanes
    // (AVX-512) / 8 (AVX2) with gathers from the corner grid and scatters to
    // the y-contiguous output. Bit-exact by construction: mth_lerp is a
    // plain mul+add pair (no FMA contraction, same as scalar), and the
    // per-lane y chain repeats the scalar's incremental adds in lockstep.
    // Clipped cells (slab volumes) and forced-scalar A/B runs take the
    // scalar reference loop below.
    let vec_w = crate::vecf::enabled_width();
    let full_cells = cell_xz == 4
        && cell_y == 8
        && cell_volume.size_x >= 5
        && cell_volume.size_z >= 5
        && vol.size_y >= 8;
    for cell_z in 0..cell_count_z {
        let next_cell_z = (cell_z + 1).min(cell_volume.size_z - 1);
        for cell_x in 0..cell_count_x {
            let next_cell_x = (cell_x + 1).min(cell_volume.size_x - 1);
            let mut v000 = cell_buf[cell_volume.index_unchecked(cell_x, 0, cell_z)];
            let mut v100 = cell_buf[cell_volume.index_unchecked(next_cell_x, 0, cell_z)];
            let mut v001 = cell_buf[cell_volume.index_unchecked(cell_x, 0, next_cell_z)];
            let mut v101 = cell_buf[cell_volume.index_unchecked(next_cell_x, 0, next_cell_z)];
            for cell_yy in 0..cell_count_y {
                let next_cell_y = (cell_yy + 1).min(cell_volume.size_y - 1);
                let v010 = cell_buf[cell_volume.index_unchecked(cell_x, next_cell_y, cell_z)];
                let v110 = cell_buf[cell_volume.index_unchecked(next_cell_x, next_cell_y, cell_z)];
                let v011 = cell_buf[cell_volume.index_unchecked(cell_x, next_cell_y, next_cell_z)];
                let v111 = cell_buf[cell_volume.index_unchecked(next_cell_x, next_cell_y, next_cell_z)];
                let cell_output_x = cell_volume.block_x(cell_x) - vol.min_x;
                let cell_output_y = cell_volume.block_y(cell_yy) - vol.min_y;
                let cell_output_z = cell_volume.block_z(cell_z) - vol.min_z;
                let full = full_cells
                    && cell_output_x >= 0
                    && cell_output_y >= 0
                    && cell_output_z >= 0
                    && cell_output_x + 4 <= vol.size_x
                    && cell_output_y + 8 <= vol.size_y
                    && cell_output_z + 4 <= vol.size_z
                    ;
                if full && vec_w == 3 {
                    #[cfg(target_arch = "x86_64")]
                    unsafe {
                        fill_cell_v16(
                            out, vol, cell_output_x, cell_output_y, cell_output_z,
                            inv_xz, inv_y, v000, v100, v010, v110, v001, v101, v011, v111,
                        );
                    }
                    #[cfg(not(target_arch = "x86_64"))]
                    {
                        let _ = (inv_xz, inv_y);
                        fill_cell(
                            out, vol, &cell_volume, cell_x, cell_yy, cell_z, v000, v100, v010,
                            v110, v001, v101, v011, v111, cell_xz, cell_y, inv_xz, inv_y,
                        );
                    }
                } else if full && vec_w == 2 {
                    #[cfg(target_arch = "x86_64")]
                    unsafe {
                        fill_cell_v8(
                            out, vol, cell_output_x, cell_output_y, cell_output_z,
                            inv_xz, inv_y, v000, v100, v010, v110, v001, v101, v011, v111,
                        );
                    }
                    #[cfg(not(target_arch = "x86_64"))]
                    {
                        let _ = (inv_xz, inv_y);
                        fill_cell(
                            out, vol, &cell_volume, cell_x, cell_yy, cell_z, v000, v100, v010,
                            v110, v001, v101, v011, v111, cell_xz, cell_y, inv_xz, inv_y,
                        );
                    }
                } else {
                    fill_cell(
                        out, vol, &cell_volume, cell_x, cell_yy, cell_z, v000, v100, v010, v110,
                        v001, v101, v011, v111, cell_xz, cell_y, inv_xz, inv_y,
                    );
                }
                v000 = v010;
                v100 = v110;
                v001 = v011;
                v101 = v111;
            }
        }
    }
    if prof_t2 != 0 {
        PROF_INTERP_FILL.fetch_add(prof_now() - prof_t2, std::sync::atomic::Ordering::Relaxed);
    }
    ctx.scratch.release(cell_buf);
}

/// Vectorized trilinear cell fill — 16 (x,z) lanes (AVX-512), the FULL 4x8x4
/// vanilla cell in one pass. Bit-exact vs fill_cell: all 16 blocks share the
/// cell's 8 OUTER corners (the block position enters only through the
/// per-lane alpha_x/alpha_z), the lerps are plain mul+add (no FMA), and the
/// per-lane y chain repeats the scalar's incremental adds in lockstep
/// (including the `v_0_ + step*0.0` start add). No gathers: the corners are
/// scalar splats; the only memory traffic is the y-contiguous scatter.
#[cfg(target_arch = "x86_64")]
#[allow(clippy::too_many_arguments)]
#[target_feature(enable = "avx512f")]
unsafe fn fill_cell_v16(
    out: &mut [f32],
    vol: &DensityVolume,
    ox: i32,
    oy: i32,
    oz: i32,
    inv_xz: f32,
    inv_y: f32,
    v000: f32,
    v100: f32,
    v010: f32,
    v110: f32,
    v001: f32,
    v101: f32,
    v011: f32,
    v111: f32,
) {
    use std::arch::x86_64::*;
    let osx = vol.size_x as i32;
    let osy = vol.size_y as i32;
    // lane = lz*4 + lx (z-major, x-minor)
    let lx: [i32; 16] = [0, 1, 2, 3, 0, 1, 2, 3, 0, 1, 2, 3, 0, 1, 2, 3];
    let lz: [i32; 16] = [0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3];
    let vlx = _mm512_loadu_si512(lx.as_ptr() as *const __m512i);
    let vlz = _mm512_loadu_si512(lz.as_ptr() as *const __m512i);
    let az = _mm512_mul_ps(_mm512_cvtepi32_ps(vlz), _mm512_set1_ps(inv_xz));
    let ax = _mm512_mul_ps(_mm512_cvtepi32_ps(vlx), _mm512_set1_ps(inv_xz));
    // mth_lerp(alpha, p0, p1) = p0 + alpha*(p1 - p0) — plain mul+add, no FMA.
    #[inline(always)]
    unsafe fn vlerp(a: __m512, p0: __m512, p1: __m512) -> __m512 {
        _mm512_add_ps(p0, _mm512_mul_ps(a, _mm512_sub_ps(p1, p0)))
    }
    let s = |v: f32| _mm512_set1_ps(v);
    let v00_ = vlerp(az, s(v000), s(v001));
    let v01_ = vlerp(az, s(v010), s(v011));
    let v10_ = vlerp(az, s(v100), s(v101));
    let v11_ = vlerp(az, s(v110), s(v111));
    let v0_ = vlerp(ax, v00_, v10_);
    let v1_ = vlerp(ax, v01_, v11_);
    let step = _mm512_mul_ps(_mm512_sub_ps(v1_, v0_), _mm512_set1_ps(inv_y));
    // scalar starts `v_0_ + value_step * y0` with y0 = 0 — keep the mul+add
    // (−0.0 + +0.0 rounds to +0.0; dropping the add would flip that bit).
    let mut val = _mm512_add_ps(v0_, _mm512_mul_ps(step, _mm512_set1_ps(0.0)));
    // out column base per lane: oy + ((ox+lx) + (oz+lz)*osx)*osy; y stride 1.
    let out_idx = _mm512_add_epi32(
        _mm512_set1_epi32(oy + (ox + oz * osx) * osy),
        _mm512_add_epi32(
            _mm512_mullo_epi32(vlx, _mm512_set1_epi32(osy)),
            _mm512_mullo_epi32(vlz, _mm512_set1_epi32(osx * osy)),
        ),
    );
    let ob = out.as_mut_ptr();
    for k in 0..8i32 {
        _mm512_i32scatter_ps(ob, _mm512_add_epi32(out_idx, _mm512_set1_epi32(k)), val, 4);
        val = _mm512_add_ps(val, step);
    }
}

/// Vectorized trilinear cell fill — 8 (x,z) lanes (AVX2), two z-row groups
/// per 4x8x4 cell. Same bit-exactness contract as fill_cell_v16.
#[cfg(target_arch = "x86_64")]
#[allow(clippy::too_many_arguments)]
#[target_feature(enable = "avx2")]
unsafe fn fill_cell_v8(
    out: &mut [f32],
    vol: &DensityVolume,
    ox: i32,
    oy: i32,
    oz: i32,
    inv_xz: f32,
    inv_y: f32,
    v000: f32,
    v100: f32,
    v010: f32,
    v110: f32,
    v001: f32,
    v101: f32,
    v011: f32,
    v111: f32,
) {
    use std::arch::x86_64::*;
    let osx = vol.size_x as i32;
    let osy = vol.size_y as i32;
    let lx: [i32; 8] = [0, 1, 2, 3, 0, 1, 2, 3];
    let lz: [i32; 8] = [0, 0, 0, 0, 1, 1, 1, 1];
    let vlx = _mm256_loadu_si256(lx.as_ptr() as *const __m256i);
    let vlz = _mm256_loadu_si256(lz.as_ptr() as *const __m256i);
    let az_v = _mm256_mul_ps(_mm256_cvtepi32_ps(vlz), _mm256_set1_ps(inv_xz));
    let ax = _mm256_mul_ps(_mm256_cvtepi32_ps(vlx), _mm256_set1_ps(inv_xz));
    let out_base = _mm256_set1_epi32(oy + (ox + oz * osx) * osy);
    let out_row = _mm256_add_epi32(
        _mm256_mullo_epi32(vlx, _mm256_set1_epi32(osy)),
        _mm256_mullo_epi32(vlz, _mm256_set1_epi32(osx * osy)),
    );
    #[inline(always)]
    unsafe fn vlerp8(a: __m256, p0: __m256, p1: __m256) -> __m256 {
        _mm256_add_ps(p0, _mm256_mul_ps(a, _mm256_sub_ps(p1, p0)))
    }
    let s = |v: f32| _mm256_set1_ps(v);
    // two lane groups: z-rows {0,1} then {2,3} — each group spans TWO
    // z-rows, so the group offset is zr*2 (az and store base alike).
    for zr in 0..2i32 {
        let az = _mm256_add_ps(az_v, _mm256_set1_ps((zr * 2) as f32 * inv_xz));
        let v00_ = vlerp8(az, s(v000), s(v001));
        let v01_ = vlerp8(az, s(v010), s(v011));
        let v10_ = vlerp8(az, s(v100), s(v101));
        let v11_ = vlerp8(az, s(v110), s(v111));
        let v0_ = vlerp8(ax, v00_, v10_);
        let v1_ = vlerp8(ax, v01_, v11_);
        let step = _mm256_mul_ps(_mm256_sub_ps(v1_, v0_), _mm256_set1_ps(inv_y));
        let mut val = _mm256_add_ps(v0_, _mm256_mul_ps(step, _mm256_set1_ps(0.0)));
        let oi = _mm256_add_epi32(
            out_base,
            _mm256_add_epi32(out_row, _mm256_set1_epi32(zr * 2 * osx * osy)),
        );
        // AVX2 has NO scatter (that is AVX512F+VL) — store lanes scalar. The
        // adds stay vectorized (the hot part); stores are 8 per level.
        let idx_arr: [i32; 8] = std::mem::transmute::<__m256i, [i32; 8]>(oi);
        for k in 0..8i32 {
            let arr: [f32; 8] = std::mem::transmute::<__m256, [f32; 8]>(val);
            for lane in 0..8usize {
                out[(idx_arr[lane] + k) as usize] = arr[lane];
            }
            val = _mm256_add_ps(val, step);
        }
    }
}
#[allow(clippy::too_many_arguments)]
fn fill_cell(
    out: &mut Vec<f32>,
    out_vol: &DensityVolume,
    cell_volume: &DensityVolume,
    cell_x: i32,
    cell_y: i32,
    cell_z: i32,
    v000: f32,
    v100: f32,
    v010: f32,
    v110: f32,
    v001: f32,
    v101: f32,
    v011: f32,
    v111: f32,
    cell_xz: i32,
    cell_size_y: i32,
    inv_xz: f32,
    inv_y: f32,
) {
    let cell_output_x = cell_volume.block_x(cell_x) - out_vol.min_x;
    let cell_output_y = cell_volume.block_y(cell_y) - out_vol.min_y;
    let cell_output_z = cell_volume.block_z(cell_z) - out_vol.min_z;
    let x0 = (-cell_output_x).max(0);
    let y0 = (-cell_output_y).max(0);
    let z0 = (-cell_output_z).max(0);
    let x1 = (cell_xz).min(out_vol.size_x - cell_output_x) - 1;
    let y1 = (cell_size_y).min(out_vol.size_y - cell_output_y) - 1;
    let z1 = (cell_xz).min(out_vol.size_z - cell_output_z) - 1;

    for z in z0..=z1 {
        let output_z = cell_output_z + z;
        let alpha_z = z as f32 * inv_xz;
        let v00_ = mth_lerp(alpha_z, v000, v001);
        let v01_ = mth_lerp(alpha_z, v010, v011);
        let v10_ = mth_lerp(alpha_z, v100, v101);
        let v11_ = mth_lerp(alpha_z, v110, v111);
        for x in x0..=x1 {
            let output_x = cell_output_x + x;
            let alpha_x = x as f32 * inv_xz;
            let v_0_ = mth_lerp(alpha_x, v00_, v10_);
            let v_1_ = mth_lerp(alpha_x, v01_, v11_);
            let value_step = (v_1_ - v_0_) * inv_y;
            let mut value = v_0_ + value_step * y0 as f32;
            let mut output_index = out_vol.index_unchecked(output_x, cell_output_y + y0, output_z);
            for _y in y0..=y1 {
                out[output_index] = value;
                output_index += 1;
                value += value_step;
            }
        }
    }
}

/// InterpolatedFunction.sampleValue (point path).
fn interpolated_point(a: &DfSam263, ctx: &mut SamplerCtx263, x: i32, y: i32, z: i32, cell_xz: i32, cell_y: i32) -> f32 {
    let x_in_cell = floor_mod(x, cell_xz);
    let y_in_cell = floor_mod(y, cell_y);
    let z_in_cell = floor_mod(z, cell_xz);
    if x_in_cell == 0 && y_in_cell == 0 && z_in_cell == 0 {
        return a.sample_value(ctx, x, y, z);
    }
    // The 8 cell-corner values MUST come from the inner sampler's POINT
    // path: Java's interpolated point sampler evaluates the inner function
    // at the corners directly (DensitySampler.sampleValue). A 2x2x2 volume
    // pass would run the inner's VOLUME path — for FindTopSurface that path
    // is per-(x,z)-block over a sizeY==1 volume (Java throws on sizeY != 1)
    // and yields different numbers. chunk_surface_level = interpolated(
    // FindTopSurface, 16, 1) makes this exact distinction observable.
    let (x0, y0, z0) = (x - x_in_cell, y - y_in_cell, z - z_in_cell);
    let (x1, y1, z1) = (x0 + cell_xz, y0 + cell_y, z0 + cell_xz);
    let v000 = a.sample_value(ctx, x0, y0, z0);
    let v100 = a.sample_value(ctx, x1, y0, z0);
    let v010 = a.sample_value(ctx, x0, y1, z0);
    let v110 = a.sample_value(ctx, x1, y1, z0);
    let v001 = a.sample_value(ctx, x0, y0, z1);
    let v101 = a.sample_value(ctx, x1, y0, z1);
    let v011 = a.sample_value(ctx, x0, y1, z1);
    let v111 = a.sample_value(ctx, x1, y1, z1);
    n263::lerp3_f32(
        x_in_cell as f32 / cell_xz as f32,
        y_in_cell as f32 / cell_y as f32,
        z_in_cell as f32 / cell_xz as f32,
        v000,
        v100,
        v010,
        v110,
        v001,
        v101,
        v011,
        v111,
    )
}

/// CRUS_PACK263_FT_BATCH=1 — the column-batched find_top_surface volume
/// path (cont-192 experiment; parity-instrumented against the point walk).
fn ft_batch_enabled() -> bool {
    static ON: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *ON.get_or_init(|| std::env::var("CRUS_PACK263_FT_BATCH").as_deref() == Ok("1"))
}

fn find_surface_from_batched(
    density: &DfSam263,
    ctx: &mut SamplerCtx263,
    x: i32,
    z: i32,
    upper_bound: f32,
    lower_bound: i32,
    cell_height: i32,
) -> i32 {
    let top_y = mth_floor_f32(upper_bound / cell_height as f32) * cell_height;
    if top_y <= lower_bound {
        return lower_bound;
    }
    let n = ((top_y - lower_bound) / cell_height + 1) as usize;
    let probe = DensityVolume {
        size_x: 1,
        size_y: n as i32,
        size_z: 1,
        min_x: x,
        min_y: lower_bound,
        min_z: z,
        step_x: 1,
        step_y: cell_height,
        step_z: 1,
    };
    let mut pb = ctx.scratch.acquire(probe.size());
    density.sample_volume(ctx, &mut pb, &probe);
    // top-down: first probe > 0 wins (index n-1 == top_y)
    let mut result = lower_bound;
    for k in (0..n).rev() {
        if pb[k] > 0.0 {
            result = lower_bound + (k as i32) * cell_height;
            break;
        }
    }
    ctx.scratch.release(pb);
    result
}

/// cont-196: the aquifer-prefill surface scan as ONE union lattice walk.
/// The per-column batched probes (1 x n x 1 each, 324 of them per fill) each
/// pay the full tree dispatch for a 49-point column — the dispatch, not the
/// per-point math, dominates (182-node Tectonic prelim-surface tree). This
/// walks the tree ONCE over the union lattice (every probe point of every
/// column = (qx, lower + k*cell, qz) — step (quart, cell, quart)), then
/// replicates the top-down scan per column verbatim. Bit-exact: the union
/// points are exactly the probe points, the per-point values are position-
/// pure, and the scan loop is the same code shape. Returns false when the
/// root is not the recognized FindTopSurface form (caller falls back to the
/// generic volume sample).
pub fn find_top_surface_union_prefill(
    root: &SamRef,
    ctx: &mut SamplerCtx263,
    out: &mut [f32],
    qvol: &DensityVolume,
) -> bool {
    let DfSam263::FindTopSurface {
        density,
        upper_bound,
        lower_bound,
        cell_height,
    } = &**root
    else {
        return false;
    };
    // upper_bound slice at y=0 (same as the FindTopSurface volume branch).
    let slice = DensityVolume {
        size_x: qvol.size_x,
        size_y: 1,
        size_z: qvol.size_z,
        min_x: qvol.min_x,
        min_y: 0,
        min_z: qvol.min_z,
        step_x: qvol.step_x,
        step_y: 1,
        step_z: qvol.step_z,
    };
    let mut sb = ctx.scratch.acquire(slice.size());
    upper_bound.sample_volume(ctx, &mut sb, &slice);
    // per-column n (same shape as find_surface_from_batched) + max for the
    // union lattice height.
    let cols = (slice.size_x * slice.size_z) as usize;
    let mut tops = vec![i32::MIN; cols];
    let mut max_n = 0usize;
    for i in 0..cols {
        let top_y = mth_floor_f32(sb[i] / *cell_height as f32) * *cell_height;
        tops[i] = top_y;
        if top_y > *lower_bound {
            let n = ((top_y - lower_bound) / cell_height + 1) as usize;
            max_n = max_n.max(n);
        }
    }
    if max_n == 0 {
        // every column degenerates to lower_bound
        for v in out.iter_mut() {
            *v = *lower_bound as f32;
        }
        ctx.scratch.release(sb);
        return true;
    }
    let union = DensityVolume {
        size_x: qvol.size_x,
        size_y: max_n as i32,
        size_z: qvol.size_z,
        min_x: qvol.min_x,
        min_y: *lower_bound,
        min_z: qvol.min_z,
        step_x: qvol.step_x,
        step_y: *cell_height,
        step_z: qvol.step_z,
    };
    let mut ub = ctx.scratch.acquire(union.size());
    density.sample_volume(ctx, &mut ub, &union);
    // per-column top-down scan (verbatim find_surface_from_batched tail)
    for z in 0..qvol.size_z {
        for x in 0..qvol.size_x {
            let col = (z * qvol.size_x + x) as usize;
            let top_y = tops[col];
            let base = col * max_n;
            let mut result = *lower_bound;
            if top_y > *lower_bound {
                let n = ((top_y - lower_bound) / cell_height + 1) as usize;
                for k in (0..n).rev() {
                    if ub[base + k] > 0.0 {
                        result = lower_bound + (k as i32) * cell_height;
                        break;
                    }
                }
            }
            out[col] = result as f32;
        }
    }
    ctx.scratch.release(ub);
    ctx.scratch.release(sb);
    true
}

fn find_surface_from(
    density: &DfSam263,
    ctx: &mut SamplerCtx263,
    x: i32,
    z: i32,
    upper_bound: f32,
    lower_bound: i32,
    cell_height: i32,
) -> i32 {
    let top_y = mth_floor_f32(upper_bound / cell_height as f32) * cell_height;
    if top_y <= lower_bound {
        return lower_bound;
    }
    let mut probe_y = top_y;
    while probe_y >= lower_bound {
        if density.sample_value(ctx, x, probe_y, z) > 0.0 {
            return probe_y;
        }
        probe_y -= cell_height;
    }
    lower_bound
}

// ---- spline plumbing ----

#[inline]
fn spline_eval_vol(
    locations: &[f32],
    derivatives: &[f32],
    values: &[SplineRef],
    coord_bufs: &[Vec<f32>],
    i: usize,
    input: f32,
) -> f32 {
    let start = find_interval_start(locations, input);
    let last_index = locations.len() as i32 - 1;
    if start < 0 {
        let value = spline_value_vol(values, 0, coord_bufs, i);
        return linear_extend(input, locations, value, derivatives, 0);
    } else if start == last_index {
        let value = spline_value_vol(values, last_index as usize, coord_bufs, i);
        return linear_extend(input, locations, value, derivatives, last_index as usize);
    }
    let x1 = locations[start as usize];
    let x2 = locations[start as usize + 1];
    let t = (input - x1) / (x2 - x1);
    let y1 = spline_value_vol(values, start as usize, coord_bufs, i);
    let y2 = spline_value_vol(values, start as usize + 1, coord_bufs, i);
    let d1 = derivatives[start as usize];
    let d2 = derivatives[start as usize + 1];
    let aa = d1 * (x2 - x1) - (y2 - y1);
    let b = -d2 * (x2 - x1) + (y2 - y1);
    mth_lerp(t, y1, y2) + t * (1.0 - t) * mth_lerp(t, aa, b)
}

fn spline_value_vol(values: &[SplineRef], index: usize, coord_bufs: &[Vec<f32>], i: usize) -> f32 {
    match &values[index] {
        SplineRef::Constant(v) => *v,
        SplineRef::Multi {
            coord_slot,
            locations,
            derivatives,
            values: nested,
            ..
        } => {
            let input = coord_bufs[*coord_slot][i];
            spline_eval_vol(locations, derivatives, nested, coord_bufs, i, input)
        }
    }
}

#[allow(clippy::too_many_arguments)]
fn spline_sample_vol(
    locations: &[f32],
    derivatives: &[f32],
    values: &[SplineRef],
    coord_bufs: &[Vec<f32>],
    i: usize,
    input: f32,
) -> f32 {
    spline_eval_vol(locations, derivatives, values, coord_bufs, i, input)
}

fn linear_extend(input: f32, locations: &[f32], value: f32, derivatives: &[f32], index: usize) -> f32 {
    let derivative = derivatives[index];
    if derivative == 0.0 {
        value
    } else {
        value + derivative * (input - locations[index])
    }
}

fn find_interval_start(locations: &[f32], input: f32) -> i32 {
    // Mth.binarySearch(0, len, i -> input < locations[i]) - 1
    let mut lo = 0i32;
    let mut hi = locations.len() as i32;
    while lo < hi {
        let mid = (lo + hi) / 2;
        if input < locations[mid as usize] {
            hi = mid;
        } else {
            lo = mid + 1;
        }
    }
    lo - 1
}

/// Point path for splines: per-point coordinate cache (PointSplineInput).
fn spline_sample_point(
    locations: &[f32],
    derivatives: &[f32],
    values: &[SplineRef],
    ctx: &mut SamplerCtx263,
    x: i32,
    y: i32,
    z: i32,
    cache: &mut Vec<Option<f32>>,
    input: f32,
) -> f32 {
    let start = find_interval_start(locations, input);
    let last_index = locations.len() as i32 - 1;
    if start < 0 {
        let value = spline_value_point(values, 0, ctx, x, y, z, cache);
        return linear_extend(input, locations, value, derivatives, 0);
    } else if start == last_index {
        let value = spline_value_point(values, last_index as usize, ctx, x, y, z, cache);
        return linear_extend(input, locations, value, derivatives, last_index as usize);
    }
    let x1 = locations[start as usize];
    let x2 = locations[start as usize + 1];
    let t = (input - x1) / (x2 - x1);
    let y1 = spline_value_point(values, start as usize, ctx, x, y, z, cache);
    let y2 = spline_value_point(values, start as usize + 1, ctx, x, y, z, cache);
    let d1 = derivatives[start as usize];
    let d2 = derivatives[start as usize + 1];
    let aa = d1 * (x2 - x1) - (y2 - y1);
    let b = -d2 * (x2 - x1) + (y2 - y1);
    mth_lerp(t, y1, y2) + t * (1.0 - t) * mth_lerp(t, aa, b)
}

fn spline_value_point(
    values: &[SplineRef],
    index: usize,
    ctx: &mut SamplerCtx263,
    x: i32,
    y: i32,
    z: i32,
    cache: &mut Vec<Option<f32>>,
) -> f32 {
    match &values[index] {
        SplineRef::Constant(v) => *v,
        SplineRef::Multi {
            coord_slot,
            coord,
            locations,
            derivatives,
            values: nested,
        } => {
            let slot = *coord_slot;
            while cache.len() <= slot {
                cache.push(None);
            }
            if let Some(v) = cache[slot] {
                return v;
            }
            let input = coord.sample_value(ctx, x, y, z);
            cache[slot] = Some(input);
            spline_sample_point(locations, derivatives, nested, ctx, x, y, z, cache, input)
        }
    }
}


// ---------------------------------------------------------------------------
// Column kernels: per-column hoisted x/z prologue for the noise leaves.
//
// The coordinate maps are MONOMORPHIZED generics (TX/TY/TZ) instead of
// `&dyn Fn` trait objects: every caller passes a trivial linear closure,
// and the dyn dispatch was an indirect call + vtable load per lattice
// point (and per column for x/z). Monomorphization inlines them to 2-3
// arithmetic ops — bit-exact by identity (same expression, now direct).
//   * layer accumulation order unchanged (layer passes add amp*v in the
//     same sequence the scalar accumulator would; 0.0 + (-0.0) == +0.0 both
//     ways),
//   * coordinate chains unchanged: (raw*node_scale)*freq per layer,
//     (raw*node_scale)/div for Blended main,
//   * mul by 1.0 (freq for direct perlin) is an IEEE identity.
// ---------------------------------------------------------------------------

/// cont-125 Y-CHAIN HOIST: the per-point y coordinate chain (wrap -> floor
/// -> frac -> [smear fudge] -> smoothstep) is column-INVARIANT — it depends
/// only on (y, ty, freq, off_y, smear_fudge). The column kernels recomputed
/// it once per (x-column, y): 25-256x redundant f64 work per call and a
/// ~25-cycle serial f64 chain gating the p_adj loads at EVERY point.
/// Hoisted into per-call tables evaluated once. BIT-EXACT: identical
/// expressions on identical inputs — the y-loop reads the same (fy, ry, sy)
/// bits the inline chain produced. Volumes taller than PERLIN_Y_TAB_MAX
/// take the original inline chain (never hit by production: height <= 384).
const PERLIN_Y_TAB_MAX: usize = 512;

/// The per-point y coordinate chain shared by both column kernels.
#[allow(clippy::too_many_arguments)]
#[inline(always)]
fn perlin_y_chain<TY: Fn(i32) -> f64 + Copy>(
    ty: TY,
    vol: &DensityVolume,
    y: i32,
    freq: f64,
    off_y: f64,
    smear_fudge: Option<f64>,
) -> (i32, f32, f32) {
    let wy = wrap(ty(vol.block_y(y)) * freq) + off_y;
    let fy = mth_floor(wy);
    let rel_y_f64 = wy - fy as f64;
    // plain Perlin: ry == original (f32); Smeared: the dots use
    // the FUDGED f32 y while smoothstep uses the UNfudged cast
    // (sample_and_lerp's original_relative_y == relative_y as f32
    // of the pre-fudge double) — both exactly as scalar get().
    let (ry, sy) = match smear_fudge {
        None => {
            let ry = rel_y_f64 as f32;
            (ry, smoothstep(ry))
        }
        Some(fudge_scale) => {
            let original_y = ty(vol.block_y(y)) * freq;
            let fudge_limit = if original_y >= 0.0 && original_y < rel_y_f64 {
                original_y
            } else {
                rel_y_f64
            };
            let fudge = (fudge_limit / fudge_scale + 1.0e-7f32 as f64).floor() * fudge_scale;
            let ry = (rel_y_f64 - fudge) as f32;
            (ry, smoothstep(rel_y_f64 as f32))
        }
    };
    (fy, ry, sy)
}

/// cont-127 Y-PAIR INTERLEAVE kill-switch (CRUS_YX2=0 -> x1 y-loop).
/// The pair form processes two independent points per iteration to overlap
/// the serial p_adj-load chain; bit-exactness is by construction (identical
/// per-point arithmetic on identical inputs, disjoint output indices).
fn y_x2_enabled() -> bool {
    static V: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *V.get_or_init(|| std::env::var("CRUS_YX2").as_deref() != Ok("0"))
}

/// The hoisted y-loop, x1 form: one point per iteration, exactly the shape
/// cont-125 shipped. Factored out so the x2 A/B and the unit tests share
/// the shipped arithmetic 1:1.
#[allow(clippy::too_many_arguments)]
#[inline(always)]
fn col_y_hoisted_x1_plain(
    p: &[u16; 256],
    x0: usize,
    x1: usize,
    fy_tab: &[i32; PERLIN_Y_TAB_MAX],
    ry_tab: &[f32; PERLIN_Y_TAB_MAX],
    sy_tab: &[f32; PERLIN_Y_TAB_MAX],
    ny: usize,
    fz: i32,
    rz: f32,
    rz1: f32,
    rx: f32,
    rx1: f32,
    sx: f32,
    sz: f32,
    amp: f32,
    out: &mut [f32],
    mut index: usize,
) {
    for y in 0..ny {
        let ry = ry_tab[y];
        perlin_col_point_plain(
            p,
            x0,
            x1,
            fy_tab[y],
            fz,
            rx,
            rx1,
            ry,
            ry - 1.0f32,
            rz,
            rz1,
            sx,
            sy_tab[y],
            sz,
            amp,
            out,
            index,
        );
        index += 1;
    }
}

/// The hoisted y-loop, x2 form (cont-127): two independent point chains per
/// iteration. Same `perlin_col_point_plain` call per point as x1 — the only
/// change is the INTERLEAVE of two latency-bound chains; stores hit disjoint
/// indices, so the result is bit-identical regardless of execution order.
#[allow(clippy::too_many_arguments)]
#[inline(always)]
fn col_y_hoisted_x2_plain(
    p: &[u16; 256],
    x0: usize,
    x1: usize,
    fy_tab: &[i32; PERLIN_Y_TAB_MAX],
    ry_tab: &[f32; PERLIN_Y_TAB_MAX],
    sy_tab: &[f32; PERLIN_Y_TAB_MAX],
    ny: usize,
    fz: i32,
    rz: f32,
    rz1: f32,
    rx: f32,
    rx1: f32,
    sx: f32,
    sz: f32,
    amp: f32,
    out: &mut [f32],
    mut index: usize,
) {
    let mut y = 0usize;
    while y + 2 <= ny {
        let ra = ry_tab[y];
        perlin_col_point_plain(
            p, x0, x1, fy_tab[y], fz, rx, rx1, ra, ra - 1.0f32, rz, rz1, sx,
            sy_tab[y], sz, amp, out, index,
        );
        let rb = ry_tab[y + 1];
        perlin_col_point_plain(
            p, x0, x1, fy_tab[y + 1], fz, rx, rx1, rb, rb - 1.0f32, rz, rz1, sx,
            sy_tab[y + 1], sz, amp, out, index + 1,
        );
        index += 2;
        y += 2;
    }
    if y < ny {
        let r = ry_tab[y];
        perlin_col_point_plain(
            p, x0, x1, fy_tab[y], fz, rx, rx1, r, r - 1.0f32, rz, rz1, sx,
            sy_tab[y], sz, amp, out, index,
        );
    }
}

/// The hoisted y-loop, x1 form (vv split-dot point arithmetic).
#[allow(clippy::too_many_arguments)]
#[inline(always)]
fn col_y_hoisted_x1_vv(
    p: &[u16; 256],
    x0: usize,
    x1: usize,
    fy_tab: &[i32; PERLIN_Y_TAB_MAX],
    ry_tab: &[f32; PERLIN_Y_TAB_MAX],
    sy_tab: &[f32; PERLIN_Y_TAB_MAX],
    ny: usize,
    fz: i32,
    rz: f32,
    rz1: f32,
    rx: f32,
    rx1: f32,
    sx: f32,
    sz: f32,
    amp: f32,
    out: &mut [f32],
    mut index: usize,
) {
    for y in 0..ny {
        let ry = ry_tab[y];
        perlin_col_point_vv(
            p,
            x0,
            x1,
            fy_tab[y],
            fz,
            rx,
            rx1,
            ry,
            ry - 1.0f32,
            rz,
            rz1,
            sx,
            sy_tab[y],
            sz,
            amp,
            out,
            index,
        );
        index += 1;
    }
}

/// The hoisted y-loop, x2 form (vv split-dot point arithmetic).
#[allow(clippy::too_many_arguments)]
#[inline(always)]
fn col_y_hoisted_x2_vv(
    p: &[u16; 256],
    x0: usize,
    x1: usize,
    fy_tab: &[i32; PERLIN_Y_TAB_MAX],
    ry_tab: &[f32; PERLIN_Y_TAB_MAX],
    sy_tab: &[f32; PERLIN_Y_TAB_MAX],
    ny: usize,
    fz: i32,
    rz: f32,
    rz1: f32,
    rx: f32,
    rx1: f32,
    sx: f32,
    sz: f32,
    amp: f32,
    out: &mut [f32],
    mut index: usize,
) {
    let mut y = 0usize;
    while y + 2 <= ny {
        let ra = ry_tab[y];
        perlin_col_point_vv(
            p, x0, x1, fy_tab[y], fz, rx, rx1, ra,
            ra - 1.0f32, rz, rz1, sx, sy_tab[y], sz, amp, out, index,
        );
        let rb = ry_tab[y + 1];
        perlin_col_point_vv(
            p, x0, x1, fy_tab[y + 1], fz, rx, rx1, rb,
            rb - 1.0f32, rz, rz1, sx, sy_tab[y + 1], sz, amp, out, index + 1,
        );
        index += 2;
        y += 2;
    }
    if y < ny {
        let r = ry_tab[y];
        perlin_col_point_vv(
            p, x0, x1, fy_tab[y], fz, rx, rx1, r,
            r - 1.0f32, rz, rz1, sx, sy_tab[y], sz, amp, out, index,
        );
    }
}

/// One y-point of the plain (scalar-get-association) column kernel: the
/// p_adj chain + eight gradient dots + trilerp + amplitude accumulate.
/// Factored so the hoisted and fallback y-loops share the exact same
/// arithmetic (inlined at both sites).
#[allow(clippy::too_many_arguments)]
#[inline(always)]
fn perlin_col_point_plain(
    p: &[u16; 256],
    x0: usize,
    x1: usize,
    fy: i32,
    fz: i32,
    rx: f32,
    rx1: f32,
    ry: f32,
    ry1: f32,
    rz: f32,
    rz1: f32,
    sx: f32,
    sy: f32,
    sz: f32,
    amp: f32,
    out: &mut [f32],
    index: usize,
) {
    let xy00 = p[(x0.wrapping_add(fy as usize)) & 0xFF] as usize;
    let xy01 = xy00 >> 8;
    let z000 = p[(xy00.wrapping_add(fz as usize)) & 0xFF] as usize;
    let z001 = p[(xy01.wrapping_add(fz as usize)) & 0xFF] as usize;
    let d000 = gradient_dot_f32(z000 & 15, rx, ry, rz);
    let d001 = gradient_dot_f32(z000 >> 8 & 15, rx, ry, rz1);
    let d010 = gradient_dot_f32(z001 & 15, rx, ry1, rz);
    let d011 = gradient_dot_f32(z001 >> 8 & 15, rx, ry1, rz1);
    let xy10 = p[(x1.wrapping_add(fy as usize)) & 0xFF] as usize;
    let xy11 = xy10 >> 8;
    let z100 = p[(xy10.wrapping_add(fz as usize)) & 0xFF] as usize;
    let z101 = p[(xy11.wrapping_add(fz as usize)) & 0xFF] as usize;
    let d100 = gradient_dot_f32(z100 & 15, rx1, ry, rz);
    let d101 = gradient_dot_f32(z100 >> 8 & 15, rx1, ry, rz1);
    let d110 = gradient_dot_f32(z101 & 15, rx1, ry1, rz);
    let d111 = gradient_dot_f32(z101 >> 8 & 15, rx1, ry1, rz1);
    out[index] += amp * lerp3_f32(
        sx, sy, sz, d000, d100, d010, d110, d001, d101, d011, d111,
    );
}

/// One y-point of the vv (vanilla addToVolume split-dot) column kernel.
#[allow(clippy::too_many_arguments)]
#[inline(always)]
fn perlin_col_point_vv(
    p: &[u16; 256],
    x0: usize,
    x1: usize,
    fy: i32,
    fz: i32,
    rx: f32,
    rx1: f32,
    ry: f32,
    ry1: f32,
    rz: f32,
    rz1: f32,
    sx: f32,
    sy: f32,
    sz: f32,
    amp: f32,
    out: &mut [f32],
    index: usize,
) {
    let xy00 = p[(x0.wrapping_add(fy as usize)) & 0xFF] as usize;
    let xy01 = xy00 >> 8;
    let z000 = p[(xy00.wrapping_add(fz as usize)) & 0xFF] as usize;
    let z001 = p[(xy01.wrapping_add(fz as usize)) & 0xFF] as usize;
    let xy10 = p[(x1.wrapping_add(fy as usize)) & 0xFF] as usize;
    let xy11 = xy10 >> 8;
    let z100 = p[(xy10.wrapping_add(fz as usize)) & 0xFF] as usize;
    let z101 = p[(xy11.wrapping_add(fz as usize)) & 0xFF] as usize;
    // THE VV DIFFERENCE vs perlin263_fill_col: the split dots.
    let d000 = gradient_dot_xz_f32(z000 & 15, rx, rz) + gradient_y(z000 & 15) * ry;
    let d001 =
        gradient_dot_xz_f32(z000 >> 8 & 15, rx, rz1) + gradient_y(z000 >> 8 & 15) * ry;
    let d010 = gradient_dot_xz_f32(z001 & 15, rx, rz) + gradient_y(z001 & 15) * ry1;
    let d011 =
        gradient_dot_xz_f32(z001 >> 8 & 15, rx, rz1) + gradient_y(z001 >> 8 & 15) * ry1;
    let d100 = gradient_dot_xz_f32(z100 & 15, rx1, rz) + gradient_y(z100 & 15) * ry;
    let d101 =
        gradient_dot_xz_f32(z100 >> 8 & 15, rx1, rz1) + gradient_y(z100 >> 8 & 15) * ry;
    let d110 = gradient_dot_xz_f32(z101 & 15, rx1, rz) + gradient_y(z101 & 15) * ry1;
    let d111 =
        gradient_dot_xz_f32(z101 >> 8 & 15, rx1, rz1) + gradient_y(z101 >> 8 & 15) * ry1;
    out[index] += amp * lerp3_f32(
        sx, sy, sz, d000, d100, d010, d110, d001, d101, d011, d111,
    );
}

/// PerlinNoise263 column fill, add-with-amplitude mode.
/// `tx/ty/tz` map raw volume coords to the stack-level input (node scale);
/// the lattice coordinate is `wrap(t(r) * freq) + offset`.
#[allow(clippy::too_many_arguments)]
fn perlin263_fill_col<TX: Fn(i32) -> f64 + Copy, TY: Fn(i32) -> f64 + Copy, TZ: Fn(i32) -> f64 + Copy>(
    p: &[u16; 256],
    freq: f64,
    off_x: f64,
    off_y: f64,
    off_z: f64,
    amp: f32,
    out: &mut [f32],
    vol: &DensityVolume,
    tx: TX,
    ty: TY,
    tz: TZ,
    // SmearedPerlin fudge-y scale (None = plain Perlin).
    smear_fudge: Option<f64>,
) {
    let nf_t = if PROF_ON_263.load(std::sync::atomic::Ordering::Relaxed) {
        prof_now()
    } else {
        0
    };
    let nf_pts = vol.size() as u64;
    let size_y = vol.size_y as usize;
    let mut fy_tab = [0i32; PERLIN_Y_TAB_MAX];
    let mut ry_tab = [0f32; PERLIN_Y_TAB_MAX];
    let mut sy_tab = [0f32; PERLIN_Y_TAB_MAX];
    let hoisted = size_y <= PERLIN_Y_TAB_MAX;
    if hoisted {
        for (yi, y) in (0..vol.size_y).enumerate() {
            let (fy, ry, sy) = perlin_y_chain(ty, vol, y, freq, off_y, smear_fudge);
            fy_tab[yi] = fy;
            ry_tab[yi] = ry;
            sy_tab[yi] = sy;
        }
    }
    let mut index = 0usize;
    for z in 0..vol.size_z {
        let wz = wrap(tz(vol.block_z(z)) * freq) + off_z;
        let fz = mth_floor(wz);
        let rz = (wz - fz as f64) as f32;
        let rz1 = rz - 1.0f32;
        let sz = smoothstep(rz);
        for x in 0..vol.size_x {
            let wx = wrap(tx(vol.block_x(x)) * freq) + off_x;
            let fx = mth_floor(wx);
            let rx = (wx - fx as f64) as f32;
            let rx1 = rx - 1.0f32;
            let sx = smoothstep(rx);
            let x0 = p[(fx & 0xFF) as usize] as usize;
            let x1 = x0 >> 8;
            if hoisted {
                // cont-127: y-pair interleave (CRUS_YX2=0 -> x1). Both forms
                // share the shipped per-point arithmetic 1:1 (see the
                // col_y_hoisted_* fns and their to_bits A/B test).
                if y_x2_enabled() {
                    col_y_hoisted_x2_plain(
                        p, x0, x1, &fy_tab, &ry_tab, &sy_tab, size_y, fz, rz, rz1,
                        rx, rx1, sx, sz, amp, out, index,
                    );
                    index += size_y;
                } else {
                    col_y_hoisted_x1_plain(
                        p, x0, x1, &fy_tab, &ry_tab, &sy_tab, size_y, fz, rz, rz1,
                        rx, rx1, sx, sz, amp, out, index,
                    );
                    index += size_y;
                }
            } else {
                for y in 0..vol.size_y {
                    let (fy, ry, sy) = perlin_y_chain(ty, vol, y, freq, off_y, smear_fudge);
                    perlin_col_point_plain(
                        p,
                        x0,
                        x1,
                        fy,
                        fz,
                        rx,
                        rx1,
                        ry,
                        ry - 1.0f32,
                        rz,
                        rz1,
                        sx,
                        sy,
                        sz,
                        amp,
                        out,
                        index,
                    );
                    index += 1;
                }
            }
        }
    }
    if nf_t != 0 {
        let nf_ns = prof_now() - nf_t;
        PROF_NF_PERLIN_NS.fetch_add(nf_ns, std::sync::atomic::Ordering::Relaxed);
        PROF_NF_PERLIN_PTS.fetch_add(nf_pts, std::sync::atomic::Ordering::Relaxed);
        PROF_NF_PERLIN_LAYERS.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        perlin_bkt_record(nf_pts, nf_ns);
    }
}

/// Vanilla `PerlinNoise.addToVolume` single-point evaluation: the scalar
/// coordinate chain, but the gradient dots use the VOLUME kernel's split
/// form `dotXz(g, rx, rz) + gradY(g) * ry` (a different f32 association
/// than NoiseGradients.dot's `gx*rx + gy*ry + gz*rz`). Used for the
/// y_scale=0 noise shortcut under ctx.vv and by the (a)-style tests.
#[allow(clippy::too_many_arguments)]
pub(crate) fn perlin263_get_vv(
    p: &[u16; 256],
    x: f64,
    y: f64,
    z: f64,
    off_x: f64,
    off_y: f64,
    off_z: f64,
    smear_fudge: Option<f64>,
) -> f32 {
    let wx = wrap(x) + off_x;
    let fx = mth_floor(wx);
    let rx = (wx - fx as f64) as f32;
    let rx1 = rx - 1.0f32;
    let sx = smoothstep(rx);
    let wy = wrap(y) + off_y;
    let fy = mth_floor(wy);
    let rel_y_f64 = wy - fy as f64;
    let (ry, sy) = match smear_fudge {
        None => {
            let ry = rel_y_f64 as f32;
            (ry, smoothstep(ry))
        }
        Some(fudge_scale) => {
            let fudge_limit = if y >= 0.0 && y < rel_y_f64 { y } else { rel_y_f64 };
            let fudge =
                (fudge_limit / fudge_scale + 1.0e-7f32 as f64).floor() * fudge_scale;
            let ry = (rel_y_f64 - fudge) as f32;
            (ry, smoothstep(rel_y_f64 as f32))
        }
    };
    let ry1 = ry - 1.0f32;
    let wz = wrap(z) + off_z;
    let fz = mth_floor(wz);
    let rz = (wz - fz as f64) as f32;
    let rz1 = rz - 1.0f32;
    let sz = smoothstep(rz);
    let x0 = p[(fx & 0xFF) as usize] as usize;
    let x1 = x0 >> 8;
    let xy00 = p[(x0.wrapping_add(fy as usize)) & 0xFF] as usize;
    let xy01 = xy00 >> 8;
    let z000 = p[(xy00.wrapping_add(fz as usize)) & 0xFF] as usize;
    let z001 = p[(xy01.wrapping_add(fz as usize)) & 0xFF] as usize;
    let xy10 = p[(x1.wrapping_add(fy as usize)) & 0xFF] as usize;
    let xy11 = xy10 >> 8;
    let z100 = p[(xy10.wrapping_add(fz as usize)) & 0xFF] as usize;
    let z101 = p[(xy11.wrapping_add(fz as usize)) & 0xFF] as usize;
    let d000 = gradient_dot_xz_f32(z000 & 15, rx, rz) + gradient_y(z000 & 15) * ry;
    let d001 = gradient_dot_xz_f32(z000 >> 8 & 15, rx, rz1) + gradient_y(z000 >> 8 & 15) * ry;
    let d010 = gradient_dot_xz_f32(z001 & 15, rx, rz) + gradient_y(z001 & 15) * ry1;
    let d011 = gradient_dot_xz_f32(z001 >> 8 & 15, rx, rz1) + gradient_y(z001 >> 8 & 15) * ry1;
    let d100 = gradient_dot_xz_f32(z100 & 15, rx1, rz) + gradient_y(z100 & 15) * ry;
    let d101 = gradient_dot_xz_f32(z100 >> 8 & 15, rx1, rz1) + gradient_y(z100 >> 8 & 15) * ry;
    let d110 = gradient_dot_xz_f32(z101 & 15, rx1, rz) + gradient_y(z101 & 15) * ry1;
    let d111 = gradient_dot_xz_f32(z101 >> 8 & 15, rx1, rz1) + gradient_y(z101 >> 8 & 15) * ry1;
    lerp3_f32(sx, sy, sz, d000, d100, d010, d110, d001, d101, d011, d111)
}

/// Vanilla `PerlinNoise.addToVolume` column kernel: the scalar perlin263
/// column prologue, but the eight corner dots use the VOLUME split form
/// `dotXz(g, rx, rz) + gradY(g) * ry` (PerlinNoise.java addToVolume — the
/// live biome pipeline's actual arithmetic; the scalar get() chain it
/// replaces associates the f32 sum differently and drifts by 1 ULP, which
/// flips near-tie biomes at the dump gate).
#[allow(clippy::too_many_arguments)]
fn perlin263_fill_col_vv<TX: Fn(i32) -> f64 + Copy, TY: Fn(i32) -> f64 + Copy, TZ: Fn(i32) -> f64 + Copy>(
    p: &[u16; 256],
    freq: f64,
    off_x: f64,
    off_y: f64,
    off_z: f64,
    amp: f32,
    out: &mut [f32],
    vol: &DensityVolume,
    tx: TX,
    ty: TY,
    tz: TZ,
    // SmearedPerlin fudge-y scale (None = plain Perlin).
    smear_fudge: Option<f64>,
) {
    let nf_t = if PROF_ON_263.load(std::sync::atomic::Ordering::Relaxed) {
        prof_now()
    } else {
        0
    };
    let nf_pts = vol.size() as u64;
    // cont-125 y-chain hoist — same column-invariance as the plain kernel.
    let size_y = vol.size_y as usize;
    let mut fy_tab = [0i32; PERLIN_Y_TAB_MAX];
    let mut ry_tab = [0f32; PERLIN_Y_TAB_MAX];
    let mut sy_tab = [0f32; PERLIN_Y_TAB_MAX];
    let hoisted = size_y <= PERLIN_Y_TAB_MAX;
    if hoisted {
        for (yi, y) in (0..vol.size_y).enumerate() {
            let (fy, ry, sy) = perlin_y_chain(ty, vol, y, freq, off_y, smear_fudge);
            fy_tab[yi] = fy;
            ry_tab[yi] = ry;
            sy_tab[yi] = sy;
        }
    }
    let mut index = 0usize;
    for z in 0..vol.size_z {
        let wz = wrap(tz(vol.block_z(z)) * freq) + off_z;
        let fz = mth_floor(wz);
        let rz = (wz - fz as f64) as f32;
        let rz1 = rz - 1.0f32;
        let sz = smoothstep(rz);
        for x in 0..vol.size_x {
            let wx = wrap(tx(vol.block_x(x)) * freq) + off_x;
            let fx = mth_floor(wx);
            let rx = (wx - fx as f64) as f32;
            let rx1 = rx - 1.0f32;
            let sx = smoothstep(rx);
            let x0 = p[(fx & 0xFF) as usize] as usize;
            let x1 = x0 >> 8;
            if hoisted {
                // cont-127: y-pair interleave (CRUS_YX2=0 -> x1), same
                // contract as the plain kernel above.
                if y_x2_enabled() {
                    col_y_hoisted_x2_vv(
                        p, x0, x1, &fy_tab, &ry_tab, &sy_tab, size_y, fz, rz, rz1,
                        rx, rx1, sx, sz, amp, out, index,
                    );
                    index += size_y;
                } else {
                    col_y_hoisted_x1_vv(
                        p, x0, x1, &fy_tab, &ry_tab, &sy_tab, size_y, fz, rz, rz1,
                        rx, rx1, sx, sz, amp, out, index,
                    );
                    index += size_y;
                }
            } else {
                for y in 0..vol.size_y {
                    let (fy, ry, sy) = perlin_y_chain(ty, vol, y, freq, off_y, smear_fudge);
                    perlin_col_point_vv(
                        p,
                        x0,
                        x1,
                        fy,
                        fz,
                        rx,
                        rx1,
                        ry,
                        ry - 1.0f32,
                        rz,
                        rz1,
                        sx,
                        sy,
                        sz,
                        amp,
                        out,
                        index,
                    );
                    index += 1;
                }
            }
        }
    }
    if nf_t != 0 {
        let nf_ns = prof_now() - nf_t;
        PROF_NF_PERLIN_NS.fetch_add(nf_ns, std::sync::atomic::Ordering::Relaxed);
        PROF_NF_PERLIN_PTS.fetch_add(nf_pts, std::sync::atomic::Ordering::Relaxed);
        PROF_NF_PERLIN_LAYERS.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        perlin_bkt_record(nf_pts, nf_ns);
    }
}

/// NoiseStack263 column fill — vanilla-addToVolume semantics (ctx.vv).
/// Returns false when a layer needs the plain per-point path.
fn stack263_fill_col_vv<TX: Fn(i32) -> f64 + Copy, TY: Fn(i32) -> f64 + Copy, TZ: Fn(i32) -> f64 + Copy>(
    layers: &[(Noise263, f64, f32)],
    out: &mut [f32],
    vol: &DensityVolume,
    tx: TX,
    ty: TY,
    tz: TZ,
) -> bool {
    for (noise, _, _) in layers {
        match noise {
            Noise263::Perlin(_) | Noise263::Smeared(_) => {}
            _ => return false,
        }
    }
    out.fill(0.0);
    for (noise, freq, amp) in layers {
        match noise {
            Noise263::Perlin(p) => perlin263_fill_col_vv(
                &p.p_adj,
                *freq,
                p.base.offset_x,
                p.base.offset_y,
                p.base.offset_z,
                *amp,
                out,
                vol,
                tx,
                ty,
                tz,
                None,
            ),
            Noise263::Smeared(s) => perlin263_fill_col_vv(
                &s.perlin.p_adj,
                *freq,
                s.perlin.base.offset_x,
                s.perlin.base.offset_y,
                s.perlin.base.offset_z,
                *amp,
                out,
                vol,
                tx,
                ty,
                tz,
                Some(s.fudge_y_scale),
            ),
            _ => return false,
        }
    }
    true
}

/// NoiseStack263 column fill. Returns false when a layer needs the plain
/// per-point path (Smeared fudge-y / nested stacks) — the caller falls back.
fn stack263_fill_col<TX: Fn(i32) -> f64 + Copy, TY: Fn(i32) -> f64 + Copy, TZ: Fn(i32) -> f64 + Copy>(
    layers: &[(Noise263, f64, f32)],
    out: &mut [f32],
    vol: &DensityVolume,
    tx: TX,
    ty: TY,
    tz: TZ,
) -> bool {
    for (noise, _, _) in layers {
        match noise {
            Noise263::Perlin(_) | Noise263::Smeared(_) => {}
            _ => return false,
        }
    }
    out.fill(0.0);
    for (noise, freq, amp) in layers {
        match noise {
            Noise263::Perlin(p) => perlin263_fill_col(
                &p.p_adj,
                *freq,
                p.base.offset_x,
                p.base.offset_y,
                p.base.offset_z,
                *amp,
                out,
                vol,
                tx,
                ty,
                tz,
                None,
            ),
            Noise263::Smeared(s) => perlin263_fill_col(
                &s.perlin.p_adj,
                *freq,
                s.perlin.base.offset_x,
                s.perlin.base.offset_y,
                s.perlin.base.offset_z,
                *amp,
                out,
                vol,
                tx,
                ty,
                tz,
                Some(s.fudge_y_scale),
            ),
            _ => return false,
        }
    }
    true
}

/// Plain per-point 3D fill for the Noise leaf (fallback + A/B reference).
fn noise_plain_fill(noise: &N263, out: &mut [f32], vol: &DensityVolume, xz_scale: f64, y_scale: f64) {
    let mut index = 0usize;
    for z in 0..vol.size_z {
        let bz = vol.block_z(z);
        for x in 0..vol.size_x {
            let bx = vol.block_x(x);
            for y in 0..vol.size_y {
                let by = vol.block_y(y);
                out[index] = noise.get(bx as f64 * xz_scale, by as f64 * y_scale, bz as f64 * xz_scale);
                index += 1;
            }
        }
    }
}
/// Plain per-point BlendedNoise fill (fallback + A/B reference).
#[allow(clippy::too_many_arguments)]
fn blended_plain_fill(
    min_stack: &Noise263,
    max_stack: &Noise263,
    main_stack: &Noise263,
    xz_multiplier: f64,
    y_multiplier: f64,
    main_xz_div: f64,
    main_y_div: f64,
    out: &mut [f32],
    vol: &DensityVolume,
) {
    let mut index = 0usize;
    for z in 0..vol.size_z {
        let bz = vol.block_z(z) as f64 * xz_multiplier;
        for x in 0..vol.size_x {
            let bx = vol.block_x(x) as f64 * xz_multiplier;
            let bxm = bx / main_xz_div;
            let bzm = bz / main_xz_div;
            for y in 0..vol.size_y {
                let by = vol.block_y(y);
                let yv = by as f64 * y_multiplier;
                let ymv = yv / main_y_div;
                let min = min_stack.get(bx, yv, bz);
                let max = max_stack.get(bx, yv, bz);
                let main = main_stack.get(bxm, ymv, bzm);
                let choice = mth_clamp(main + 0.5, 0.0, 1.0);
                out[index] = if choice == 0.0 {
                    min
                } else if choice == 1.0 {
                    max
                } else {
                    mth_lerp(choice, min, max)
                };
                index += 1;
            }
        }
    }
}

/// Thread-local scratch buffers for blended_col_fill. Each call allocated
/// 3 x vol.size() f32 (>= 393KB at the 98k volume) — past the malloc mmap
/// threshold, so EVERY call paid mmap+munmap and first-touch page faults
/// before the kernel could start. stack263_fill_col fills(0.0) and then
/// accumulates over the full volume, so reused buffers are stateless:
/// values are identical bit-for-bit, only the allocator churn is gone.
thread_local! {
    static BLENDED_SCRATCH: std::cell::RefCell<[Vec<f32>; 3]> =
        const { std::cell::RefCell::new([Vec::new(), Vec::new(), Vec::new()]) };
}

/// BlendedNoise column fill: the three stacks into thread-local scratch
/// buffers, then the exact per-point blend. Returns false when a stack needs
/// the plain path.
#[allow(clippy::too_many_arguments)]
fn blended_col_fill(
    min_stack: &Noise263,
    max_stack: &Noise263,
    main_stack: &Noise263,
    xz_multiplier: f64,
    y_multiplier: f64,
    main_xz_div: f64,
    main_y_div: f64,
    out: &mut [f32],
    vol: &DensityVolume,
) -> bool {
    let bxz = xz_multiplier;
    let bym = y_multiplier;
    let mdiv = main_xz_div;
    let mydiv = main_y_div;
    let size = vol.size();
    let ok = BLENDED_SCRATCH.with(|s| {
        let mut s = s.borrow_mut();
        for b in s.iter_mut() {
            if b.len() < size {
                b.resize(size, 0.0);
            }
        }
        let [minb, maxb, mainb] = &mut *s;
        let Noise263::Stack(s_min) = min_stack else {
            return false;
        };
        if !stack263_fill_col(
            &s_min.layers,
            minb.as_mut_slice(),
            vol,
            &|b| b as f64 * bxz,
            &|b| b as f64 * bym,
            &|b| b as f64 * bxz,
        ) {
            return false;
        }
        let Noise263::Stack(s_max) = max_stack else {
            return false;
        };
        if !stack263_fill_col(
            &s_max.layers,
            maxb.as_mut_slice(),
            vol,
            &|b| b as f64 * bxz,
            &|b| b as f64 * bym,
            &|b| b as f64 * bxz,
        ) {
            return false;
        }
        let Noise263::Stack(s_main) = main_stack else {
            return false;
        };
        if !stack263_fill_col(
            &s_main.layers,
            mainb.as_mut_slice(),
            vol,
            &|b| (b as f64 * bxz) / mdiv,
            &|b| (b as f64 * bym) / mydiv,
            &|b| (b as f64 * bxz) / mdiv,
        ) {
            return false;
        }
        for i in 0..out.len() {
            let min = minb[i];
            let max = maxb[i];
            let main = mainb[i];
            let choice = mth_clamp(main + 0.5, 0.0, 1.0);
            out[i] = if choice == 0.0 {
                min
            } else if choice == 1.0 {
                max
            } else {
                mth_lerp(choice, min, max)
            };
        }
        true
    });
    ok
}

// ---------------------------------------------------------------------------
// Pointwise fusion: flat stack program for index-independent subtrees.
//
// The tree-walk sample_volume materializes a full-volume buffer at EVERY
// pointwise node (binary ops, const ops, unary, clamp, lerp, range choice,
// round, interval select) — memory-bound passes over 98k+ f32 per node.
// FuseProg compiles the pointwise spine once, materializes only barrier
// leaves (noise family, interpolated, cache, slices, gradient, spline, ...),
// then runs ONE pass over indices with a register stack. Per-index op order
// is identical to the buffer path (each step a separate f32 op, no FMA
// contraction — Rust never enables fp-contract), so results are bit-exact.
// ---------------------------------------------------------------------------

const FUSE_MAX_STACK: usize = 48;
const FUSE_MAX_BRANCHES: usize = 16;

/// One flat program step. Stack effects: PushConst/Load push 1; the n-ary
/// ops pop their operands in reverse push order and push 1.
#[derive(Clone, Debug)]
pub enum FuseOp {
    PushConst(f32),
    Load(usize),
    Add,
    Sub,
    Mul,
    Div,
    Min,
    Max,
    ConstAdd(f32),
    ConstSub(f32),
    ConstMul(f32),
    ConstDiv(f32),
    ConstMin(f32),
    ConstMax(f32),
    Unary(UnOp),
    Clamp(f32, f32),
    /// pops second, first, alpha (alpha pushed first).
    Lerp,
    /// pops second, alpha (const first).
    LerpConstFirst(f32),
    /// pops first, alpha (const second).
    LerpConstSecond(f32),
    PowConstBase(f64),
    PowConstExp(f64),
    Pow,
    RoundInt(RoundType),
    /// pops mul, a (a pushed first): if mul==0 { a } else { round(a/mul)*mul }.
    Round(RoundType),
    /// pops out_of_range, in_range, a (a pushed first).
    RangeChoice(f32, f32),
    RangeChoiceConst { min: f32, max: f32, in_v: f32, out_v: f32 },
    /// pops branches in reverse push order, then a (a pushed FIRST).
    IntervalSelect(Arc<Vec<f32>>),
}

/// Compiled pointwise spine of a DfSam263 subtree. Barrier leaves are kept
/// as shared SamRefs and materialized into slot buffers once per volume.
pub struct FuseProg {
    pub ops: Vec<FuseOp>,
    pub slots: Vec<SamRef>,
}

impl FuseProg {
    /// Compile a subtree into a flat program. Returns None when the subtree
    /// exceeds the fixed stack/branch budget (caller falls back to the walk).
    pub fn compile(root: &SamRef) -> Option<FuseProg> {
        let mut ops = Vec::new();
        let mut slots: Vec<SamRef> = Vec::new();
        let mut depth = 0usize;
        Self::compile_into(root, &mut ops, &mut slots, &mut depth)?;
        Some(FuseProg { ops, slots })
    }

    fn compile_into(
        node: &SamRef,
        ops: &mut Vec<FuseOp>,
        slots: &mut Vec<SamRef>,
        depth: &mut usize,
    ) -> Option<()> {
        // +1 per stack push; bail out if the fixed budget would overflow.
        macro_rules! push {
            ($op:expr) => {{
                *depth += 1;
                if *depth > FUSE_MAX_STACK {
                    return None;
                }
                ops.push($op);
            }};
        }
        // pop `$pop` operands (net after the op's own push of 1).
        macro_rules! pop_net {
            ($op:expr, $pop:expr) => {{
                *depth = depth.saturating_sub($pop);
                ops.push($op);
            }};
        }
        match &**node {
            DfSam263::Constant(c) => push!(FuseOp::PushConst(*c)),
            DfSam263::Binary { op, l, r, .. } => {
                Self::compile_into(l, ops, slots, depth)?;
                Self::compile_into(r, ops, slots, depth)?;
                pop_net!(
                    match op {
                        BinOp::Add => FuseOp::Add,
                        BinOp::Sub => FuseOp::Sub,
                        BinOp::Mul => FuseOp::Mul,
                        BinOp::Div => FuseOp::Div,
                        BinOp::Min => FuseOp::Min,
                        BinOp::Max => FuseOp::Max,
                    },
                    1
                );
            }
            DfSam263::ConstAdd { a, c } => {
                Self::compile_into(a, ops, slots, depth)?;
                pop_net!(FuseOp::ConstAdd(*c), 0);
            }
            DfSam263::ConstSub { c, a } => {
                Self::compile_into(a, ops, slots, depth)?;
                pop_net!(FuseOp::ConstSub(*c), 0);
            }
            DfSam263::ConstMul { a, c } => {
                Self::compile_into(a, ops, slots, depth)?;
                pop_net!(FuseOp::ConstMul(*c), 0);
            }
            DfSam263::ConstDiv { c, a } => {
                Self::compile_into(a, ops, slots, depth)?;
                pop_net!(FuseOp::ConstDiv(*c), 0);
            }
            DfSam263::ConstMin { a, c } => {
                Self::compile_into(a, ops, slots, depth)?;
                pop_net!(FuseOp::ConstMin(*c), 0);
            }
            DfSam263::ConstMax { a, c } => {
                Self::compile_into(a, ops, slots, depth)?;
                pop_net!(FuseOp::ConstMax(*c), 0);
            }
            DfSam263::Unary { op, a } => {
                Self::compile_into(a, ops, slots, depth)?;
                pop_net!(FuseOp::Unary(*op), 0);
            }
            DfSam263::Clamp { a, min, max } => {
                Self::compile_into(a, ops, slots, depth)?;
                pop_net!(FuseOp::Clamp(*min, *max), 0);
            }
            DfSam263::Lerp { alpha, first, second } => {
                Self::compile_into(alpha, ops, slots, depth)?;
                Self::compile_into(first, ops, slots, depth)?;
                Self::compile_into(second, ops, slots, depth)?;
                pop_net!(FuseOp::Lerp, 2);
            }
            DfSam263::LerpConstFirst { alpha, first, second } => {
                Self::compile_into(alpha, ops, slots, depth)?;
                Self::compile_into(second, ops, slots, depth)?;
                pop_net!(FuseOp::LerpConstFirst(*first), 1);
            }
            DfSam263::LerpConstSecond { alpha, first, second } => {
                Self::compile_into(alpha, ops, slots, depth)?;
                Self::compile_into(first, ops, slots, depth)?;
                pop_net!(FuseOp::LerpConstSecond(*second), 1);
            }
            DfSam263::PowConstBase { base, exp } => {
                Self::compile_into(exp, ops, slots, depth)?;
                pop_net!(FuseOp::PowConstBase(*base), 0);
            }
            DfSam263::PowConstExp { a, exp } => {
                Self::compile_into(a, ops, slots, depth)?;
                pop_net!(FuseOp::PowConstExp(*exp), 0);
            }
            DfSam263::Pow { a, b } => {
                Self::compile_into(a, ops, slots, depth)?;
                Self::compile_into(b, ops, slots, depth)?;
                pop_net!(FuseOp::Pow, 1);
            }
            DfSam263::RoundInt { ty, a } => {
                Self::compile_into(a, ops, slots, depth)?;
                pop_net!(FuseOp::RoundInt(*ty), 0);
            }
            DfSam263::Round { ty, a, mul } => {
                Self::compile_into(a, ops, slots, depth)?;
                Self::compile_into(mul, ops, slots, depth)?;
                pop_net!(FuseOp::Round(*ty), 1);
            }
            DfSam263::RangeChoice { a, min, max, in_range, out_of_range } => {
                Self::compile_into(a, ops, slots, depth)?;
                Self::compile_into(in_range, ops, slots, depth)?;
                Self::compile_into(out_of_range, ops, slots, depth)?;
                pop_net!(FuseOp::RangeChoice(*min, *max), 2);
            }
            DfSam263::RangeChoiceConst { a, min, max, in_v, out_v } => {
                Self::compile_into(a, ops, slots, depth)?;
                pop_net!(
                    FuseOp::RangeChoiceConst { min: *min, max: *max, in_v: *in_v, out_v: *out_v },
                    0
                );
            }
            DfSam263::IntervalSelect { a, thresholds, branches } => {
                if branches.is_empty() || branches.len() > FUSE_MAX_BRANCHES {
                    return None;
                }
                Self::compile_into(a, ops, slots, depth)?;
                for b in branches {
                    Self::compile_into(b, ops, slots, depth)?;
                }
                // op pops (branches.len()+1), pushes 1 -> net -= branches.len()
                *depth = depth.saturating_sub(branches.len());
                ops.push(FuseOp::IntervalSelect(Arc::new(thresholds.clone())));
            }
            // ---- barriers: materialize into a slot buffer, Load per index ----
            _ => {
                let slot = slots.len();
                slots.push(node.clone());
                push!(FuseOp::Load(slot));
            }
        }
        Some(())
    }

    /// Run the flat program over a volume. Bit-exact vs the tree walk: every
    /// slot is materialized through the unmodified tree path (cache cells,
    /// sub-volumes, ctx state all behave identically), then one pass per
    /// index applies the same f32 op sequence the buffer loops would.
    pub fn run(&self, ctx: &mut SamplerCtx263, out: &mut Vec<f32>, vol: &DensityVolume) {
        let n = vol.size();
        let mut slot_bufs: Vec<Vec<f32>> = Vec::with_capacity(self.slots.len());
        for s in &self.slots {
            let mut b = ctx.scratch.acquire(n);
            s.sample_volume(ctx, &mut b, vol);
            slot_bufs.push(b);
        }
        let slot_ptrs: Vec<*const f32> = slot_bufs.iter().map(|b| b.as_ptr()).collect();
        let mut stack = [0f32; FUSE_MAX_STACK];
        let base = out.as_mut_ptr();
        for i in 0..n {
            let mut sp = 0usize;
            for op in &self.ops {
                match op {
                    FuseOp::PushConst(c) => {
                        stack[sp] = *c;
                        sp += 1;
                    }
                    FuseOp::Load(s) => {
                        stack[sp] = unsafe { *(*slot_ptrs.as_ptr().add(*s)).add(i) };
                        sp += 1;
                    }
                    FuseOp::Add => {
                        sp -= 1;
                        let r = stack[sp];
                        sp -= 1;
                        stack[sp] = stack[sp] + r;
                        sp += 1;
                    }
                    FuseOp::Sub => {
                        sp -= 1;
                        let r = stack[sp];
                        sp -= 1;
                        stack[sp] = stack[sp] - r;
                        sp += 1;
                    }
                    FuseOp::Mul => {
                        sp -= 1;
                        let r = stack[sp];
                        sp -= 1;
                        stack[sp] = stack[sp] * r;
                        sp += 1;
                    }
                    FuseOp::Div => {
                        sp -= 1;
                        let r = stack[sp];
                        sp -= 1;
                        stack[sp] = stack[sp] / r;
                        sp += 1;
                    }
                    FuseOp::Min => {
                        sp -= 1;
                        let r = stack[sp];
                        sp -= 1;
                        let l = stack[sp];
                        stack[sp] = if r < l { r } else { l };
                        sp += 1;
                    }
                    FuseOp::Max => {
                        sp -= 1;
                        let r = stack[sp];
                        sp -= 1;
                        let l = stack[sp];
                        stack[sp] = if r > l { r } else { l };
                        sp += 1;
                    }
                    FuseOp::ConstAdd(c) => {
                        sp -= 1;
                        stack[sp] = stack[sp] + *c;
                        sp += 1;
                    }
                    FuseOp::ConstSub(c) => {
                        sp -= 1;
                        stack[sp] = *c - stack[sp];
                        sp += 1;
                    }
                    FuseOp::ConstMul(c) => {
                        sp -= 1;
                        stack[sp] = stack[sp] * *c;
                        sp += 1;
                    }
                    FuseOp::ConstDiv(c) => {
                        sp -= 1;
                        stack[sp] = *c / stack[sp];
                        sp += 1;
                    }
                    FuseOp::ConstMin(c) => {
                        sp -= 1;
                        let v = stack[sp];
                        stack[sp] = if *c < v { *c } else { v };
                        sp += 1;
                    }
                    FuseOp::ConstMax(c) => {
                        sp -= 1;
                        let v = stack[sp];
                        stack[sp] = if *c > v { *c } else { v };
                        sp += 1;
                    }
                    FuseOp::Unary(u) => {
                        sp -= 1;
                        stack[sp] = apply_unary(*u, stack[sp]);
                        sp += 1;
                    }
                    FuseOp::Clamp(min, max) => {
                        sp -= 1;
                        stack[sp] = mth_clamp(stack[sp], *min, *max);
                        sp += 1;
                    }
                    FuseOp::Lerp => {
                        sp -= 1;
                        let sb = stack[sp];
                        sp -= 1;
                        let fb = stack[sp];
                        sp -= 1;
                        let a = stack[sp];
                        stack[sp] = if a == 0.0 {
                            fb
                        } else if a == 1.0 {
                            sb
                        } else {
                            mth_lerp(a, fb, sb)
                        };
                        sp += 1;
                    }
                    FuseOp::LerpConstFirst(f) => {
                        sp -= 1;
                        let sb = stack[sp];
                        sp -= 1;
                        let a = stack[sp];
                        stack[sp] = if a == 0.0 {
                            *f
                        } else if a == 1.0 {
                            sb
                        } else {
                            mth_lerp(a, *f, sb)
                        };
                        sp += 1;
                    }
                    FuseOp::LerpConstSecond(s2) => {
                        sp -= 1;
                        let fb = stack[sp];
                        sp -= 1;
                        let a = stack[sp];
                        stack[sp] = if a == 0.0 {
                            fb
                        } else if a == 1.0 {
                            *s2
                        } else {
                            mth_lerp(a, fb, *s2)
                        };
                        sp += 1;
                    }
                    FuseOp::PowConstBase(b) => {
                        sp -= 1;
                        stack[sp] = (*b).powf(stack[sp] as f64) as f32;
                        sp += 1;
                    }
                    FuseOp::PowConstExp(exp) => {
                        sp -= 1;
                        stack[sp] = (stack[sp] as f64).powf(*exp) as f32;
                        sp += 1;
                    }
                    FuseOp::Pow => {
                        sp -= 1;
                        let b = stack[sp] as f64;
                        sp -= 1;
                        stack[sp] = (stack[sp] as f64).powf(b) as f32;
                        sp += 1;
                    }
                    FuseOp::RoundInt(ty) => {
                        sp -= 1;
                        stack[sp] = apply_round(*ty, stack[sp]);
                        sp += 1;
                    }
                    FuseOp::Round(ty) => {
                        sp -= 1;
                        let m = stack[sp];
                        sp -= 1;
                        let a = stack[sp];
                        stack[sp] = if m == 0.0 {
                            a
                        } else {
                            apply_round(*ty, a / m) * m
                        };
                        sp += 1;
                    }
                    FuseOp::RangeChoice(min, max) => {
                        sp -= 1;
                        let ob = stack[sp];
                        sp -= 1;
                        let ir = stack[sp];
                        sp -= 1;
                        let a = stack[sp];
                        stack[sp] = if a >= *min && a < *max { ir } else { ob };
                        sp += 1;
                    }
                    FuseOp::RangeChoiceConst { min, max, in_v, out_v } => {
                        sp -= 1;
                        let a = stack[sp];
                        stack[sp] = if a >= *min && a < *max { *in_v } else { *out_v };
                        sp += 1;
                    }
                    FuseOp::IntervalSelect(thresholds) => {
                        let nb = thresholds.len() + 1;
                        let mut vals = [0f32; FUSE_MAX_BRANCHES + 1];
                        for k in (0..nb).rev() {
                            sp -= 1;
                            vals[k] = stack[sp];
                        }
                        sp -= 1;
                        let input = stack[sp];
                        let mut picked = nb - 1;
                        for (ti, t) in thresholds.iter().enumerate() {
                            if input < *t {
                                picked = ti;
                                break;
                            }
                        }
                        stack[sp] = vals[picked];
                        sp += 1;
                    }
                }
            }
            debug_assert_eq!(sp, 1);
            unsafe {
                *base.add(i) = stack[0];
            }
        }
        for b in slot_bufs {
            ctx.scratch.release(b);
        }
    }
}

#[cfg(test)]
mod col_kernel_tests {
    use super::*;
    use crate::df263_router::NoiseParams263;
    use crate::n263::Normalization;

    fn np(p: (f64, i32, i32, &'static [f64])) -> NormalNoiseParameters {
        NormalNoiseParameters {
            base_amplitude: p.0,
            base_octave: p.1,
            octave_count: p.2,
            normalize: Normalization::Enabled,
            amplitude_modifiers: p.3.to_vec(),
        }
    }

    fn volumes() -> Vec<DensityVolume> {
        vec![
            // full block volume
            DensityVolume::block_step((16, 384, 16), (16 * 3, -64, 16 * 7)),
            // cell lattice (4/8/4 strided)
            DensityVolume {
                size_x: 5,
                size_y: 49,
                size_z: 5,
                min_x: 48,
                min_y: -64,
                min_z: 112,
                step_x: 4,
                step_y: 8,
                step_z: 4,
            },
            // z-strip
            DensityVolume::block_step((16, 384, 3), (16 * 3, -64, 16 * 7)),
            // single column
            DensityVolume::block_step((1, 384, 1), (-17, -64, 42)),
        ]
    }

    /// Column kernels vs the plain per-point loop: bit-exact on real noise
    /// stacks (the two heaviest lattice noises + a 16-octave one).
    #[test]
    fn col_kernel_bit_exact_vs_plain_normal_noise() {
        let mut factory = NoiseFactory263::new(3257840388504953787);
        let cases = vec![
            ("continentalness", np(NoiseParams263::CONTINENTALNESS)),
            ("cave_cheese", np(NoiseParams263::CAVE_CHEESE)),
            ("jagged", np(NoiseParams263::JAGGED)),
        ];
        for (vi, vol) in volumes().iter().enumerate() {
            for (name, p) in &cases {
                let n = factory.normal(name, p.clone());
                let mut plain = vec![0f32; vol.size()];
                let mut col = vec![0f32; vol.size()];
                noise_plain_fill(&n, &mut plain, vol, 1.0, 1.0);
                let ok = match &*n {
                    N263::Normal(nn) => stack263_fill_col(
                        &nn.stack.layers,
                        &mut col,
                        vol,
                        &|b| b as f64,
                        &|b| b as f64,
                        &|b| b as f64,
                    ),
                    _ => false,
                };
                assert!(ok, "{name} volume #{vi}: col kernel refused");
                let bad = plain
                    .iter()
                    .zip(col.iter())
                    .position(|(a, b)| a.to_bits() != b.to_bits());
                assert!(
                    bad.is_none(),
                    "{name} volume #{vi}: diverged at {bad:?} (plain {:08x} col {:08x})",
                    plain[bad.unwrap_or(0)].to_bits(),
                    col[bad.unwrap_or(0)].to_bits()
                );
            }
        }
    }

    /// cont-127: the y-pair interleave (x2) vs the x1 hoisted loop — to_bits
    /// parity through the SHIPPED loop helpers, both point forms (plain +
    /// vv), on every perlin/smeared layer of the real noise stacks and every
    /// test volume (odd size_y exercises the single-tail-point branch).
    #[test]
    fn col_y_hoisted_x2_bit_exact_vs_x1() {
        let mut factory = NoiseFactory263::new(3257840388504953787);
        let cases = vec![
            ("continentalness", np(NoiseParams263::CONTINENTALNESS)),
            ("cave_cheese", np(NoiseParams263::CAVE_CHEESE)),
            ("jagged", np(NoiseParams263::JAGGED)),
        ];
        for (vi, vol) in volumes().iter().enumerate() {
            for (name, prm) in &cases {
                let n = factory.normal(name, prm.clone());
                let nn = match &*n {
                    N263::Normal(nn) => nn,
                    _ => panic!("{name}: not a Normal stack"),
                };
                let size_y = vol.size_y as usize;
                assert!(size_y <= PERLIN_Y_TAB_MAX);
                let mut fy_tab = [0i32; PERLIN_Y_TAB_MAX];
                let mut ry_tab = [0f32; PERLIN_Y_TAB_MAX];
                let mut sy_tab = [0f32; PERLIN_Y_TAB_MAX];
                for (li, (noise, freq, amp)) in nn.stack.layers.iter().enumerate() {
                    let (p_tab, smear, off) = match noise {
                        Noise263::Perlin(p) => (&p.p_adj, None, &p.base),
                        Noise263::Smeared(s) => {
                            (&s.perlin.p_adj, Some(s.fudge_y_scale), &s.perlin.base)
                        }
                        _ => continue, // nested stacks route elsewhere
                    };
                    for (yi, y) in (0..vol.size_y).enumerate() {
                        let (fy, ry, sy) =
                            perlin_y_chain(&|b| b as f64, vol, y, *freq, off.offset_y, smear);
                        fy_tab[yi] = fy;
                        ry_tab[yi] = ry;
                        sy_tab[yi] = sy;
                    }
                    let mut out1 = vec![0f32; vol.size()];
                    let mut out2 = vec![0f32; vol.size()];
                    let mut index = 0usize;
                    for z in 0..vol.size_z {
                        let wz = wrap(vol.block_z(z) as f64 * *freq) + off.offset_z;
                        let fz = mth_floor(wz);
                        let rz = (wz - fz as f64) as f32;
                        let rz1 = rz - 1.0f32;
                        let sz = smoothstep(rz);
                        for x in 0..vol.size_x {
                            let wx = wrap(vol.block_x(x) as f64 * *freq) + off.offset_x;
                            let fx = mth_floor(wx);
                            let rx = (wx - fx as f64) as f32;
                            let rx1 = rx - 1.0f32;
                            let sx = smoothstep(rx);
                            let x0 = p_tab[(fx & 0xFF) as usize] as usize;
                            let x1 = x0 >> 8;
                            col_y_hoisted_x1_plain(
                                p_tab, x0, x1, &fy_tab, &ry_tab, &sy_tab, size_y, fz,
                                rz, rz1, rx, rx1, sx, sz, *amp, &mut out1, index,
                            );
                            col_y_hoisted_x2_plain(
                                p_tab, x0, x1, &fy_tab, &ry_tab, &sy_tab, size_y, fz,
                                rz, rz1, rx, rx1, sx, sz, *amp, &mut out2, index,
                            );
                            index += size_y;
                        }
                    }
                    let bad = out1
                        .iter()
                        .zip(out2.iter())
                        .position(|(a, b)| a.to_bits() != b.to_bits());
                    assert!(
                        bad.is_none(),
                        "{name} volume #{vi} layer #{li}: plain x1!=x2 at {bad:?}"
                    );
                    // vv form: same A/B through the split-dot point fn.
                    let mut out3 = vec![0f32; vol.size()];
                    let mut out4 = vec![0f32; vol.size()];
                    let mut index = 0usize;
                    for z in 0..vol.size_z {
                        let wz = wrap(vol.block_z(z) as f64 * *freq) + off.offset_z;
                        let fz = mth_floor(wz);
                        let rz = (wz - fz as f64) as f32;
                        let rz1 = rz - 1.0f32;
                        let sz = smoothstep(rz);
                        for x in 0..vol.size_x {
                            let wx = wrap(vol.block_x(x) as f64 * *freq) + off.offset_x;
                            let fx = mth_floor(wx);
                            let rx = (wx - fx as f64) as f32;
                            let rx1 = rx - 1.0f32;
                            let sx = smoothstep(rx);
                            let x0 = p_tab[(fx & 0xFF) as usize] as usize;
                            let x1 = x0 >> 8;
                            col_y_hoisted_x1_vv(
                                p_tab, x0, x1, &fy_tab, &ry_tab, &sy_tab, size_y, fz,
                                rz, rz1, rx, rx1, sx, sz, *amp, &mut out3, index,
                            );
                            col_y_hoisted_x2_vv(
                                p_tab, x0, x1, &fy_tab, &ry_tab, &sy_tab, size_y, fz,
                                rz, rz1, rx, rx1, sx, sz, *amp, &mut out4, index,
                            );
                            index += size_y;
                        }
                    }
                    let bad = out3
                        .iter()
                        .zip(out4.iter())
                        .position(|(a, b)| a.to_bits() != b.to_bits());
                    assert!(
                        bad.is_none(),
                        "{name} volume #{vi} layer #{li}: vv x1!=x2 at {bad:?}"
                    );
                }
            }
        }
    }

    /// BlendedNoise (base_3d): column path vs the plain per-point path.
    #[test]
    fn col_kernel_bit_exact_vs_plain_blended() {
        let mut factory = NoiseFactory263::new(3257840388504953787);
        let (min_s, max_s, main_s, xzm, ym, mxd, myd) =
            factory.blended(0.25, 0.125, 80.0, 160.0, 8.0);
        for (vi, vol) in volumes().iter().enumerate() {
            let mut plain = vec![0f32; vol.size()];
            let mut col = vec![0f32; vol.size()];
            blended_plain_fill(&min_s, &max_s, &main_s, xzm, ym, mxd, myd, &mut plain, vol);
            let ok = blended_col_fill(
                &min_s, &max_s, &main_s, xzm, ym, mxd, myd, &mut col, vol,
            );
            assert!(ok, "blended volume #{vi}: col kernel refused");
            let bad = plain
                .iter()
                .zip(col.iter())
                .position(|(a, b)| a.to_bits() != b.to_bits());
            assert!(
                bad.is_none(),
                "blended volume #{vi}: diverged at {bad:?} (plain {:08x} col {:08x})",
                plain[bad.unwrap_or(0)].to_bits(),
                col[bad.unwrap_or(0)].to_bits()
            );
        }
    }
}

#[cfg(test)]
mod trilinear_kernel_tests {
    use super::*;

    /// Bit-exactness of the vectorized trilinear cell fill vs the scalar
    /// fill_cell over synthetic corner grids: varied magnitudes, signs, and
    /// zeros (no NaN/inf — the contract covers finite densities). Runs every
    /// cell of a full 4x8x4-tiled volume, all 128 outputs per cell compared
    /// by bits.
    #[test]
    fn fill_cell_vector_bit_exact_vs_scalar() {
        if !cfg!(target_arch = "x86_64") {
            return;
        }
        let avx512 = std::arch::is_x86_feature_detected!("avx512f");
        let avx2 = std::arch::is_x86_feature_detected!("avx2");
        if !avx512 && !avx2 {
            return;
        }
        // cell grid with +1 planes on every axis: 5 x (4*8+1) x 5 corners
        let csx = 5i32;
        let csy = 4 * 8 + 1;
        let csz = 5i32;
        let mut cell_buf = vec![0f32; (csx * csy * csz) as usize];
        for (i, v) in cell_buf.iter_mut().enumerate() {
            // Knuth LCG bit patterns -> varied magnitudes/signs (finite)
            let b = (i as u32).wrapping_mul(2654435761).wrapping_add(0x1234_5678);
            *v = f32::from_bits(b & 0x4F7F_FFFF);
        }
        let idx = |x: i32, y: i32, z: i32| {
            (y + (x + z * csx) * csy) as usize
        };
        // out volume 16 x 32 x 16 at min 0 (four y-bands), cell grid covers it
        let vol = DensityVolume {
            size_x: 16,
            size_y: 32,
            size_z: 16,
            min_x: 0,
            min_y: 0,
            min_z: 0,
            step_x: 1,
            step_y: 1,
            step_z: 1,
        };
        let cell_volume = DensityVolume {
            size_x: csx,
            size_y: csy,
            size_z: csz,
            min_x: 0,
            min_y: 0,
            min_z: 0,
            step_x: 4,
            step_y: 8,
            step_z: 4,
        };
        let inv_xz = 1.0f32 / 4.0;
        let inv_y = 1.0f32 / 8.0;
        let mut bad = 0usize;
        for cz in 0..4i32 {
            for cx in 0..4i32 {
                for cy in 0..4i32 {
                    let mut scalar_out = vec![0f32; (16 * 32 * 16) as usize];
                    let mut vec_out = vec![0f32; (16 * 32 * 16) as usize];
                    let nx = (cx + 1).min(csx - 1);
                    // grid y-indices: band cy has corner PLANES cy and cy+1
                    let ny = cy + 1;
                    let c000 = cell_buf[idx(cx, cy, cz)];
                    let c100 = cell_buf[idx(nx, cy, cz)];
                    let c001 = cell_buf[idx(cx, cy, cz + 1)];
                    let c101 = cell_buf[idx(nx, cy, cz + 1)];
                    let c010 = cell_buf[idx(cx, ny, cz)];
                    let c110 = cell_buf[idx(nx, ny, cz)];
                    let c011 = cell_buf[idx(cx, ny, cz + 1)];
                    let c111 = cell_buf[idx(nx, ny, cz + 1)];
                    fill_cell(
                        &mut scalar_out, &vol, &cell_volume, cx, cy, cz,
                        c000, c100, c010, c110, c001, c101, c011, c111,
                        4, 8, inv_xz, inv_y,
                    );
                    if avx512 {
                        unsafe {
                            fill_cell_v16(
                                &mut vec_out, &vol, cx * 4, cy * 8, cz * 4,
                                inv_xz, inv_y, c000, c100, c010, c110, c001, c101, c011, c111,
                            );
                        }
                    } else {
                        unsafe {
                            fill_cell_v8(
                                &mut vec_out, &vol, cx * 4, cy * 8, cz * 4,
                                inv_xz, inv_y, c000, c100, c010, c110, c001, c101, c011, c111,
                            );
                        }
                    }
                    for i in 0..(16 * 32 * 16) as usize {
                        if scalar_out[i].to_bits() != vec_out[i].to_bits() {
                            if bad < 8 {
                                let sy = 32usize;
                                let sx = 16usize;
                                let y = i % sy;
                                let xz = i / sy;
                                let x = xz % sx;
                                let z = xz / sx;
                                panic!(
                                    "trilinear kernel diff cell({cx},{cy},{cz}) at (x={x},y={y},z={z}): scalar={:08x} vec={:08x}",
                                    scalar_out[i].to_bits(), vec_out[i].to_bits()
                                );
                            }
                            bad += 1;
                        }
                    }
                }
            }
        }
        assert_eq!(bad, 0, "trilinear kernel bit-parity failures: {bad}");
    }
}
